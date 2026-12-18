package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.ConnectionMode
import cn.edu.ubaa.api.ModeScopedSessionStore
import cn.edu.ubaa.api.SessionExpiredNotifier
import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.api.auth.userFacingMessageForCode
import cn.edu.ubaa.api.network.platformLog
import cn.edu.ubaa.model.dto.UserData
import cn.edu.ubaa.model.dto.UserInfoResponse
import com.russhwolf.settings.Settings
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.date.GMTDate
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class LocalAuthSession(
    val username: String,
    val user: UserData,
    val authenticatedAt: String,
    val lastActivity: String,
)

object LocalAuthSessionStore {
  private const val KEY_LOCAL_AUTH_SESSION = "local_auth_session"
  private var _settings: Settings? = null
  var settings: Settings
    get() = _settings ?: Settings().also { _settings = it }
    set(value) {
      _settings = value
    }

  private val json = Json { ignoreUnknownKeys = true }

  fun save(session: LocalAuthSession) {
    settings.putString(
        ModeScopedSessionStore.scopedKey(KEY_LOCAL_AUTH_SESSION),
        json.encodeToString(session),
    )
  }

  fun get(): LocalAuthSession? {
    val key = ModeScopedSessionStore.scopedKey(KEY_LOCAL_AUTH_SESSION)
    val stored = settings.getStringOrNull(key) ?: return null
    return runCatching { json.decodeFromString<LocalAuthSession>(stored) }
        .getOrElse {
          // 本地会话数据损坏（旧版本结构、手工写入等）时清理并视为未登录，避免启动/请求时直接抛出崩溃。
          settings.remove(key)
          null
        }
  }

  fun clear() {
    settings.remove(ModeScopedSessionStore.scopedKey(KEY_LOCAL_AUTH_SESSION))
  }

  fun clearAllScopes() {
    ConnectionMode.entries.forEach { mode ->
      settings.remove(ModeScopedSessionStore.scopedKey(KEY_LOCAL_AUTH_SESSION, mode))
    }
  }
}

private val localConnectionAuthJson = Json { ignoreUnknownKeys = true }

internal sealed interface LocalConnectionSessionValidationState {
  data class Valid(val session: LocalAuthSession) : LocalConnectionSessionValidationState

  data object Invalid : LocalConnectionSessionValidationState

  /** 服务端暂时不可用（5xx），不应清除会话。 */
  data object TransientError : LocalConnectionSessionValidationState
}

internal suspend fun validateLocalConnectionSession(): LocalConnectionSessionValidationState {
  val response =
      LocalUpstreamClientProvider.shared().get(localUcStatusUrl()) {
        header(HttpHeaders.Accept, "application/json, text/javascript, */*; q=0.01")
        header("X-Requested-With", "XMLHttpRequest")
      }
  if (response.status != HttpStatusCode.OK) {
    platformLog("LOGIN", "validate: status=${response.status}")
    return if (response.status.value in 500..599) {
      LocalConnectionSessionValidationState.TransientError
    } else {
      LocalConnectionSessionValidationState.Invalid
    }
  }

  val body = response.bodyAsText()
  // 响应体包含姓名/学号等个人信息，日志只记录长度，不记录正文。
  platformLog("LOGIN", "validate bodyLen=${body.length}")
  if (!body.trimStart().startsWith("{")) {
    return LocalConnectionSessionValidationState.Invalid
  }

  // 响应体形如 JSON 但结构变化/字段类型不符/被截断时，一律视为会话无效，而不是把解码异常抛给上层。
  val payload =
      try {
        localConnectionAuthJson.decodeFromString<UserInfoResponse>(body)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        return LocalConnectionSessionValidationState.Invalid
      }
  val user = payload.data ?: return LocalConnectionSessionValidationState.Invalid
  if (payload.code != 0) {
    return LocalConnectionSessionValidationState.Invalid
  }

  val session =
      LocalAuthSession(
          username = user.schoolid ?: user.username ?: "",
          user = UserData(name = user.name.orEmpty(), schoolid = user.schoolid.orEmpty()),
          authenticatedAt = LocalAuthSessionStore.get()?.authenticatedAt ?: nowIsoString(),
          lastActivity = nowIsoString(),
      )
  LocalAuthSessionStore.save(session)
  return LocalConnectionSessionValidationState.Valid(session)
}

internal suspend fun resolveLocalBusinessAuthenticationFailure(
    fallbackCode: String,
    fallbackStatus: HttpStatusCode = HttpStatusCode.BadGateway,
): ApiCallException {
  val validation =
      try {
        validateLocalConnectionSession()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
  return if (validation == LocalConnectionSessionValidationState.Invalid) {
    clearLocalConnectionSession()
    localUnauthenticatedApiException()
  } else {
    ApiCallException(
        message = userFacingMessageForCode(fallbackCode, fallbackStatus),
        status = fallbackStatus,
        code = fallbackCode,
    )
  }
}

private fun localUcStatusUrl(): String = localUpstreamUrl("https://uc.buaa.edu.cn/api/uc/status")

internal fun clearLocalConnectionSession(clearCookies: Boolean = false) {
  LocalAuthSessionStore.clear()
  if (clearCookies) {
    LocalCookieStore.clearAllScopes()
  }
  LocalUpstreamClientProvider.reset()
}

internal fun localUnauthenticatedApiException(): ApiCallException {
  // 通知 App 层：本地会话已确认失效，需要同步 UI 登录态并尝试静默恢复
  SessionExpiredNotifier.notifySessionExpired()
  return ApiCallException(
      message = userFacingMessageForCode("unauthenticated", HttpStatusCode.Unauthorized),
      status = HttpStatusCode.Unauthorized,
      code = "unauthenticated",
  )
}

private fun nowIsoString(): String = Instant.fromEpochMilliseconds(nowMillis()).toString()

internal fun nowMillis(): Long = GMTDate().timestamp
