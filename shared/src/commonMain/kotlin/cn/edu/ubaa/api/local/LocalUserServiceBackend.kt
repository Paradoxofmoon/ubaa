package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.api.auth.UserServiceBackend
import cn.edu.ubaa.api.auth.toUserFacingApiException
import cn.edu.ubaa.api.auth.userFacingMessageForCode
import cn.edu.ubaa.model.dto.UserInfo
import cn.edu.ubaa.model.dto.UserInfoResponse
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

internal class LocalUserServiceBackend : UserServiceBackend {
  private val json = Json { ignoreUnknownKeys = true }

  override suspend fun getUserInfo(): Result<UserInfo> {
    return try {
      val response =
          LocalUpstreamClientProvider.shared()
              .get(localUpstreamUrl("https://uc.buaa.edu.cn/api/uc/userinfo"))
      val body = response.bodyAsText()
      if (isUcSessionExpired(response, body)) {
        clearLocalConnectionSession()
        return Result.failure(localUnauthenticatedApiException())
      }
      if (response.status != HttpStatusCode.OK) {
        return Result.failure(
            ApiCallException(
                message = userFacingMessageForCode("user_info_failed", response.status),
                status = response.status,
                code = "user_info_failed",
            )
        )
      }

      val payload = json.decodeFromString<UserInfoResponse>(body)
      val info = payload.data
      if (payload.code != 0 || info == null) {
        return Result.failure(
            ApiCallException(
                message =
                    userFacingMessageForCode(
                        "user_info_failed",
                        HttpStatusCode.InternalServerError,
                    ),
                status = HttpStatusCode.InternalServerError,
                code = "user_info_failed",
            )
        )
      }

      Result.success(info)
    } catch (e: Exception) {
      Result.failure(e.toUserFacingApiException("用户信息查询失败，请稍后重试"))
    }
  }

  private fun isUcSessionExpired(response: HttpResponse, body: String): Boolean =
      LocalLoginPageDetector.isSessionExpired(
          status = response.status,
          finalUrl = response.call.request.url.toString(),
          body = body,
      )
}

/**
 * 清理本地登录会话。 [clearCookies] 为 true 时连带清除全部模式下的 cookie（仅注销/切换模式等需要彻底退出时使用）。
 *
 * 会话过期恢复路径默认**保留 cookie**：SSO（sso.buaa.edu.cn）的 TGC 等 cookie 生命周期远长于业务会话， 保留它们才能在下次 preload/login
 * 时命中 3xx 直达，实现免验证码的无感自动重登； 若被一并清掉，重登只能走账号密码 + 图形验证码，用户被迫手动登录。
 */
