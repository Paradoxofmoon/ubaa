package cn.edu.ubaa.api

import cn.edu.ubaa.api.local.LocalAuthServiceBackend
import cn.edu.ubaa.api.local.LocalAuthSessionStore
import cn.edu.ubaa.api.local.LocalCookieStore
import cn.edu.ubaa.api.local.LocalUpstreamClientProvider
import cn.edu.ubaa.api.local.localUpstreamUrl
import cn.edu.ubaa.api.storage.CredentialStore
import com.russhwolf.settings.MapSettings
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue

/**
 * Phase 0：端到端验证「用 UBAA 现有登录态 + 真二维码文本能否签到成功」。
 *
 * 目的不是交付功能，而是**证明可行再动手写正式代码**。判定标准（交接包 §3.1）：
 *
 * | 现象                                | 判定                                                     |
 * |-----------------------------------|--------------------------------------------------------|
 * | `STATUS=0`                        | 完全打通，Phase 1 继续                                        |
 * | body 为空 / 仅 `\r\n`                | 鉴权可能 OK，但二维码已过期（signId 无效 / timestamp 超时），换一张课上实时二维码重试 |
 * | `ERRCODE=110` / 「用户未登录」 / 302 SSO | **cookie 鉴权不通过 → 转方案 A（WebView 兜底）**                   |
 * | 其他 JSON 报错                        | 协议通了，按业务文案处理                                           |
 *
 * 运行方式：
 *
 * ```
 * # local.properties 里配置 testuser / testpasswd
 * $env:UBAA_REAL_SIGNIN_TEST="true"
 * # 实测教室大屏二维码（2026-12-18）：:8081 + courseSchedId + timestamp
 * $env:UBAA_REAL_QR_TEXT="http://iclass.buaa.edu.cn:8081/app/course/stu_scan_sign.action?courseSchedId=2547463&timestamp=1797591086583"
 * .\gradlew.bat :shared:jvmTest --tests "*LocalQrSigninRealIntegrationTest*"
 * ```
 *
 * 二维码文本也可以放文件，用 `UBAA_REAL_QR_FILE` 指向（`zbarimg 图片` 的输出）。
 *
 * 合规：只提交本人现场扫到的教室真码；**写入请求只发一次，不重试**（二维码一次性/有时效，重试无意义且可能触发风控）。
 */
class LocalQrSigninRealIntegrationTest {
  private val json = Json { ignoreUnknownKeys = true }

  private val webBase = "https://iclass.buaa.edu.cn:8346/eschool/"
  private val signPath = "app/course/stu_scan_sign.action"

  @Test
  fun `eschool endpoints accept our cookie - auth probe without qr code`() = runTest {
    assumeTrue(System.getenv("UBAA_REAL_SIGNIN_TEST") == "true")
    val credentials = loadRealSigninCredentials()
    val session = loginAndResolveUserId(credentials)

    println("PHASE0 probe: cookieNames=${session.cookieNames.joinToString(",")}")
    assertTrue(
        session.cookieNames.any { it.contains("sso_buaa_token", ignoreCase = true) },
        "shared client 里应存在 sso_buaa_token；实际=${session.cookieNames}",
    )

    // 探针 1：学期列表（GET /eschool/...，需要 cookie 会话）
    val termsResponse =
        LocalUpstreamClientProvider.shared().get(
            localUpstreamUrl("${webBase}app/course/get_base_school_year.action")
        ) {
          parameter("userId", session.userId)
          parameter("type", "2")
          header(HttpHeaders.UserAgent, MOBILE_UA)
          header(HttpHeaders.Accept, ACCEPT_JSON)
          header(HttpHeaders.Referrer, "https://iclass.buaa.edu.cn:8346/")
        }
    val termsBody = termsResponse.bodyAsText()
    println("PHASE0 probe terms: status=${termsResponse.status.value} bodyLen=${termsBody.length}")
    assertTrue(termsBody.isNotBlank(), "学期列表不应为空体")

    // 探针 2：考勤明细（POST /eschool/...，body 必须为空——带 FormData 会返回「用户未登录」）
    // 用逆向报告里 2026 秋的真实 courseId 做探针，只读不写
    val detailResponse =
        LocalUpstreamClientProvider.shared().post(
            localUpstreamUrl("${webBase}app/my/get_my_course_sign_detail.action")
        ) {
          parameter("id", session.userId)
          parameter("courseId", PROBE_COURSE_ID)
          header(HttpHeaders.UserAgent, MOBILE_UA)
          header(HttpHeaders.Accept, ACCEPT_JSON)
          header(HttpHeaders.Referrer, "https://iclass.buaa.edu.cn:8346/")
        }
    val detailBody = detailResponse.bodyAsText()
    println(
        "PHASE0 probe sign_detail: status=${detailResponse.status.value} bodyLen=${detailBody.length} head=${detailBody.take(120)}"
    )

    val notLoggedIn =
        detailBody.contains("用户未登录") ||
            detailBody.contains("\"ERRCODE\":\"110\"") ||
            detailResponse.status.value in 300..399
    assertTrue(
        !notLoggedIn,
        "cookie 鉴权未通过：考勤明细返回「用户未登录」/302。Phase 0 判定 → 转方案 A（WebView）",
    )
  }

  @Test
  fun `scanned qr text submits signin end to end`() = runTest {
    assumeTrue(System.getenv("UBAA_REAL_SIGNIN_TEST") == "true")
    val rawQr = loadRealQrText()
    if (rawQr.isNullOrBlank()) {
      println("PHASE0 qr: 未提供 UBAA_REAL_QR_TEXT / UBAA_REAL_QR_FILE，跳过提交（这不是失败）")
      return@runTest
    }
    val credentials = loadRealSigninCredentials()
    val session = loginAndResolveUserId(credentials)

    val submitUrl = buildSubmitUrl(rawQr, session.userId)
    println("PHASE0 qr: submitUrl=${maskSignId(submitUrl)}")

    // 写入类请求：只发一次，绝不重试
    val response: HttpResponse =
        LocalUpstreamClientProvider.shared().post(localUpstreamUrl(submitUrl)) {
          header(HttpHeaders.UserAgent, MOBILE_UA)
          header(HttpHeaders.Accept, ACCEPT_JSON)
          header(HttpHeaders.Referrer, "https://iclass.buaa.edu.cn:8346/")
          // 刻意不设置 body：网页版用 axios params，body 为 null
        }
    val body = response.bodyAsText()
    println(
        "PHASE0 qr: status=${response.status.value} bodyLen=${body.length} body=${body.take(200)}"
    )

    when {
      body.isBlank() -> {
        // 空体 = 服务端查不到该 signId：鉴权可能是好的，只是码已过期
        println("PHASE0 判定：空体 → signId 无效或已过期；请换一张课上实时二维码重跑")
      }
      body.contains("用户未登录") || body.contains("\"ERRCODE\":\"110\"") -> {
        error("PHASE0 判定：cookie 鉴权不通过（用户未登录）→ 应转方案 A（WebView 兜底）")
      }
      response.status.value in 300..399 -> {
        error("PHASE0 判定：302 重定向（多为跳 SSO）→ cookie 鉴权不通过 → 转方案 A")
      }
      else -> {
        val parsed = parseStatus(body)
        println("PHASE0 判定：收到 JSON 响应 STATUS=$parsed → 协议通路存在")
        if (parsed == "0") println("PHASE0 判定：STATUS=0 → 完全打通，Phase 1 继续")
      }
    }
  }

  // ===== Phase 0 专用最小实现（Phase 1 会把它们移进 IclassQrSigninProtocol） =====

  /**
   * 把扫到的二维码文本转成要提交的 8346 网页接口 URL。
   *
   * 实测（2026-12-18 教室大屏二维码）文本形如：
   * `http://iclass.buaa.edu.cn:8081/app/course/stu_scan_sign.action?courseSchedId=2547463&timestamp=1797591086583`
   * 只取 `stu_scan_sign.action` 之后的路径与 query（丢弃二维码里的 scheme/host/port，防钓鱼）， 拼到固定基址 [webBase] 后追加
   * `id=<本人userId>`，保持原有参数顺序；同时兼容旧的 `signId` 参数格式。
   */
  private fun buildSubmitUrl(rawText: String, userId: String): String {
    val trimmed = rawText.trim()
    val index = trimmed.lowercase().indexOf(signPath)
    require(index >= 0) { "这不是签到二维码：未找到 $signPath" }
    val suffix = trimmed.substring(index)
    val query = suffix.substringAfter('?', "")
    val hasSignId = Regex("(^|&)signId=", RegexOption.IGNORE_CASE).containsMatchIn(query)
    val hasCourseSchedId =
        Regex("(^|&)courseSchedId=", RegexOption.IGNORE_CASE).containsMatchIn(query)
    val hasTimestamp = Regex("(^|&)timestamp=", RegexOption.IGNORE_CASE).containsMatchIn(query)
    require(hasSignId || (hasCourseSchedId && hasTimestamp)) {
      "二维码不完整：需要 signId，或 courseSchedId + timestamp（实际 query=$query）"
    }
    val separator = if (suffix.contains('?')) '&' else '?'
    return webBase + suffix + separator + "id=" + userId
  }

  private fun parseStatus(body: String): String? =
      runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            val status = obj["STATUS"]?.jsonPrimitive
            status?.contentOrNull ?: status?.intOrNull?.toString()
          }
          .getOrNull()

  /** 日志脱敏：签到码的时效参数（signId / timestamp）不写入日志。 */
  private fun maskSignId(url: String): String =
      url.replace(Regex("signId=[^&]*"), "signId=***")
          .replace(Regex("timestamp=[^&]*"), "timestamp=***")

  // ===== 复用现有真实集成测试的登录/解析流程 =====

  private data class RealCredentials(val username: String, val password: String)

  private data class RealSession(
      val userId: String,
      val sessionId: String,
      val cookieNames: List<String>,
  )

  private suspend fun loginAndResolveUserId(credentials: RealCredentials): RealSession {
    ConnectionModeStore.settings = MapSettings()
    LocalAuthSessionStore.settings = MapSettings()
    LocalCookieStore.settings = MapSettings()
    CredentialStore.settings = MapSettings()
    ConnectionRuntime.clearSelectedMode()
    ConnectionRuntime.switchMode(ConnectionMode.DIRECT)
    ConnectionRuntime.apiFactoryProvider = { cn.edu.ubaa.api.core.DefaultApiFactory }
    LocalUpstreamClientProvider.reset()

    val loginResult =
        LocalAuthServiceBackend().login(credentials.username, credentials.password, null, null)
    assertTrue(loginResult.isSuccess, loginResult.exceptionOrNull()?.message.orEmpty())

    val loginName = resolveRealIclassLoginName()
    val payload = performIclassAppLogin(loginName)
    val result = payload["result"]?.jsonObject
    val userId = result?.get("id")?.jsonPrimitive?.content.orEmpty()
    val sessionId = result?.get("sessionId")?.jsonPrimitive?.content.orEmpty()
    assertTrue(userId.isNotBlank(), "iclass app login 应返回 user id")

    // 只记录 cookie 名字，不打印值
    val cookieNames = LocalCookieStore.load(ConnectionMode.DIRECT).map { it.cookie.name }.distinct()

    return RealSession(userId = userId, sessionId = sessionId, cookieNames = cookieNames)
  }

  private suspend fun resolveRealIclassLoginName(): String {
    val client = LocalUpstreamClientProvider.newNoRedirectClient()
    try {
      var currentUrl = localUpstreamUrl("https://iclass.buaa.edu.cn:8346/?type=jumpMyCenter")
      repeat(8) { step ->
        val response = client.get(currentUrl)
        val finalUrl =
            cn.edu.ubaa.api.local.LocalWebVpnSupport.fromWebVpnUrl(
                response.call.request.url.toString()
            )
        val location =
            response.headers[HttpHeaders.Location]?.let(
                cn.edu.ubaa.api.local.LocalWebVpnSupport::fromWebVpnUrl
            )
        println(
            "PHASE0 jump step=$step status=${response.status.value} hasLoginNameFinal=${extractSigninLoginNameFromUrl(finalUrl) != null} hasLoginNameLocation=${location?.let(::extractSigninLoginNameFromUrl) != null}"
        )
        extractSigninLoginNameFromUrl(finalUrl)?.let {
          return it
        }
        location?.let {
          extractSigninLoginNameFromUrl(it)?.let { found ->
            return found
          }
        }
        if (response.status.value !in 300..399 || location.isNullOrBlank()) {
          val body = response.bodyAsText()
          extractSigninLoginNameFromUrl(body)?.let {
            return it
          }
          error("iclass MyCenter jump 未暴露 loginName")
        }
        currentUrl = resolveRedirectUrl(response.call.request.url, location)
      }
      error("iclass MyCenter jump 超过重定向上限")
    } finally {
      client.close()
    }
  }

  private fun resolveRedirectUrl(currentUrl: io.ktor.http.Url, location: String): String {
    if (location.startsWith("http://") || location.startsWith("https://")) {
      return localUpstreamUrl(location)
    }
    val scheme = currentUrl.protocol.name
    val authority = buildString {
      append(scheme)
      append("://")
      append(currentUrl.host)
      if (currentUrl.specifiedPort > 0) {
        append(':')
        append(currentUrl.specifiedPort)
      }
    }
    return when {
      location.startsWith("/") -> "$authority$location"
      else -> "$authority/$location"
    }
  }

  private suspend fun performIclassAppLogin(loginName: String) =
      json
          .parseToJsonElement(
              LocalUpstreamClientProvider.shared()
                  .get(localUpstreamUrl("https://iclass.buaa.edu.cn:8347/app/user/login.action")) {
                    parameter("password", "")
                    parameter("phone", loginName)
                    parameter("userLevel", "1")
                    parameter("verificationType", "2")
                    parameter("verificationUrl", "")
                  }
                  .bodyAsText()
          )
          .jsonObject

  private fun loadRealQrText(): String? {
    System.getenv("UBAA_REAL_QR_TEXT")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?.let {
          return it
        }
    val file = System.getenv("UBAA_REAL_QR_FILE")?.takeIf { it.isNotBlank() } ?: return null
    return runCatching { Files.readString(Path.of(file)).trim() }.getOrNull()
  }

  private fun loadRealSigninCredentials(): RealCredentials {
    val propertiesPath =
        listOf(Path.of("local.properties"), Path.of("../local.properties"))
            .firstOrNull(Files::exists) ?: Path.of("local.properties")
    assumeTrue(
        "local.properties is required for real local signin test",
        Files.exists(propertiesPath),
    )
    val properties = Properties()
    Files.newInputStream(propertiesPath).use(properties::load)
    val username = properties.getProperty("testuser").orEmpty().trim()
    val password = properties.getProperty("testpasswd").orEmpty().trim()
    assumeTrue(
        "testuser/testpasswd are required for real local signin test",
        username.isNotBlank() && password.isNotBlank(),
    )
    return RealCredentials(username, password)
  }

  private companion object {
    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 12; ELS-AN00) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"
    const val ACCEPT_JSON = "application/json, text/plain, */*"

    /** 逆向报告里的 2026 秋真实 courseId（高分子化学与物理），仅用于只读探针。 */
    const val PROBE_COURSE_ID = "96096"
  }
}

/** 从 URL 里提取 iClass 的 loginName 参数。 */
internal fun extractSigninLoginNameFromUrl(url: String): String? {
  val marker = "loginName="
  val index = url.indexOf(marker, ignoreCase = true)
  if (index < 0) return null
  val rest = url.substring(index + marker.length)
  val value = rest.substringBefore('&').substringBefore('#').substringBefore('?')
  return value.takeIf { it.isNotBlank() }
}
