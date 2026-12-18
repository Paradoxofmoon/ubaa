package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.ConnectionMode
import cn.edu.ubaa.api.ConnectionRuntime
import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.api.auth.AuthServiceBackend
import cn.edu.ubaa.api.auth.CaptchaRequiredClientException
import cn.edu.ubaa.api.auth.LoginStatsReporter
import cn.edu.ubaa.api.auth.SessionStatusResponse
import cn.edu.ubaa.api.auth.toUserFacingApiException
import cn.edu.ubaa.api.auth.userFacingMessageForCode
import cn.edu.ubaa.api.network.platformLog
import cn.edu.ubaa.api.network.redactUrlForLog
import cn.edu.ubaa.model.dto.CaptchaInfo
import cn.edu.ubaa.model.dto.LoginPreloadResponse
import cn.edu.ubaa.model.dto.LoginRequest
import cn.edu.ubaa.model.dto.LoginResponse
import cn.edu.ubaa.model.dto.LoginStatsSuccessMode
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.Url
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

private suspend fun reportLocalLoginSuccess(username: String, successMode: LoginStatsSuccessMode) {
  val connectionMode = ConnectionRuntime.currentMode() ?: ConnectionMode.DIRECT
  LoginStatsReporter.reportSuccess(username, successMode, connectionMode)
}

internal class LocalAuthServiceBackend : AuthServiceBackend {
  override fun hasPersistedSession(): Boolean = LocalAuthSessionStore.get() != null

  override fun applyStoredSession() = Unit

  override fun clearStoredSession() {
    clearLocalConnectionSession()
  }

  override suspend fun preloadLoginState(): Result<LoginPreloadResponse> {
    val noRedirectClient = LocalUpstreamClientProvider.newNoRedirectClient()
    return try {
      val response = noRedirectClient.get(loginUrl())
      if (response.status.value in 300..399) {
        activateUcLogin()
        return when (val validation = validateLocalConnectionSession()) {
          is LocalConnectionSessionValidationState.Valid -> {
            reportLocalLoginSuccess(
                validation.session.username.ifBlank { validation.session.user.schoolid },
                LoginStatsSuccessMode.PRELOAD_AUTO,
            )
            Result.success(
                LoginPreloadResponse(
                    captchaRequired = false,
                    userData = validation.session.user,
                )
            )
          }
          LocalConnectionSessionValidationState.Invalid,
          LocalConnectionSessionValidationState.TransientError ->
              Result.success(LoginPreloadResponse(captchaRequired = false))
        }
      }

      if (response.status != HttpStatusCode.OK) {
        return Result.success(LoginPreloadResponse(captchaRequired = false))
      }

      val loginPageHtml = response.bodyAsText()
      val execution = LocalCasParser.extractExecution(loginPageHtml).takeIf { it.isNotBlank() }
      val captchaInfo = LocalCasParser.detectCaptcha(loginPageHtml, captchaUrl())
      val hydratedCaptcha =
          captchaInfo?.let { info -> info.withBase64Image(fetchCaptchaImage(info.id)) }

      Result.success(
          LoginPreloadResponse(
              captchaRequired = hydratedCaptcha != null,
              captcha = hydratedCaptcha,
              execution = execution,
          )
      )
    } catch (e: Exception) {
      Result.failure(e.toUserFacingApiException("登录状态加载失败，请稍后重试"))
    } finally {
      noRedirectClient.close()
    }
  }

  override suspend fun login(
      username: String,
      password: String,
      captcha: String?,
      execution: String?,
  ): Result<LoginResponse> {
    val noRedirectClient = LocalUpstreamClientProvider.newNoRedirectClient()
    return try {
      val loginPageResponse = noRedirectClient.get(loginUrl())
      if (
          loginPageResponse.status != HttpStatusCode.OK &&
              loginPageResponse.status.value !in 300..399
      ) {
        return Result.failure(ApiCallException("登录失败，请稍后重试"))
      }

      if (loginPageResponse.status.value in 300..399) {
        activateUcLogin()
      } else {
        val loginPageHtml = loginPageResponse.bodyAsText()
        LocalCasParser.extractTipText(loginPageHtml)?.let { tip ->
          return Result.failure(ApiCallException(tip))
        }

        val actualExecution =
            execution?.takeIf { it.isNotBlank() } ?: LocalCasParser.extractExecution(loginPageHtml)
        val request =
            LoginRequest(
                username = username,
                password = password,
                captcha = captcha,
                execution = actualExecution,
            )
        val captchaInfo = LocalCasParser.detectCaptcha(loginPageHtml, captchaUrl())
        if (captchaInfo != null && captcha.isNullOrBlank()) {
          return Result.failure(
              CaptchaRequiredClientException(
                  captchaInfo.withBase64Image(fetchCaptchaImage(captchaInfo.id)),
                  actualExecution,
                  "需要验证码验证",
              )
          )
        }

        val parameters =
            if (captchaInfo != null || !captcha.isNullOrBlank()) {
              LocalCasParser.buildCaptchaLoginParameters(request, actualExecution)
            } else {
              LocalCasParser.buildCasLoginParameters(loginPageHtml, request)
            }
        val submitResponse =
            noRedirectClient.post(loginUrl()) { setBody(FormDataContent(parameters)) }
        // Location 可能带 CAS ticket（一次性凭证），日志只保留主机+路径，不记录 query 与响应正文。
        platformLog(
            "LOGIN",
            "CAS post: status=${submitResponse.status} location=${redactUrlForLog(submitResponse.headers[HttpHeaders.Location])}",
        )
        followRedirectsAndCheckError(submitResponse, noRedirectClient)
        val activateStatus = activateUcLogin()
        platformLog("LOGIN", "uc activate: $activateStatus")
      }

      when (val validation = validateLocalConnectionSession()) {
        is LocalConnectionSessionValidationState.Valid -> {
          reportLocalLoginSuccess(
              validation.session.username.ifBlank { validation.session.user.schoolid },
              LoginStatsSuccessMode.MANUAL,
          )
          // WEBVPN 模式下额外建立直连 SSO 会话，供 CGYY 等可直连的子系统使用
          if (ConnectionRuntime.currentMode() == ConnectionMode.WEBVPN) {
            establishDirectSsoSession(username, password)
          }
          Result.success(
              LoginResponse(
                  user = validation.session.user,
                  accessToken = "",
                  refreshToken = "",
                  accessTokenExpiresAt = "",
                  refreshTokenExpiresAt = "",
              )
          )
        }
        LocalConnectionSessionValidationState.Invalid ->
            Result.failure(
                ApiCallException(
                    message =
                        userFacingMessageForCode("unauthenticated", HttpStatusCode.Unauthorized),
                    status = HttpStatusCode.Unauthorized,
                    code = "unauthenticated",
                )
            )
        LocalConnectionSessionValidationState.TransientError ->
            Result.failure(
                ApiCallException(
                    message = "认证服务响应超时，请稍后重试",
                    status = HttpStatusCode.ServiceUnavailable,
                    code = "auth_upstream_timeout",
                )
            )
      }
    } catch (e: Exception) {
      Result.failure(e.toUserFacingApiException("登录失败，请稍后重试"))
    } finally {
      noRedirectClient.close()
    }
  }

  override suspend fun getAuthStatus(): Result<SessionStatusResponse> {
    val storedSession =
        LocalAuthSessionStore.get()
            ?: return Result.failure(
                ApiCallException(
                    message =
                        userFacingMessageForCode("unauthenticated", HttpStatusCode.Unauthorized),
                    status = HttpStatusCode.Unauthorized,
                    code = "unauthenticated",
                )
            )

    return try {
      when (val validation = validateLocalConnectionSession()) {
        is LocalConnectionSessionValidationState.Valid -> {
          val refreshed = validation.session.copy(authenticatedAt = storedSession.authenticatedAt)
          LocalAuthSessionStore.save(refreshed)
          Result.success(
              SessionStatusResponse(
                  user = refreshed.user,
                  lastActivity = refreshed.lastActivity,
                  authenticatedAt = refreshed.authenticatedAt,
              )
          )
        }
        LocalConnectionSessionValidationState.Invalid -> {
          clearStoredSession()
          Result.failure(
              ApiCallException(
                  message =
                      userFacingMessageForCode("unauthenticated", HttpStatusCode.Unauthorized),
                  status = HttpStatusCode.Unauthorized,
                  code = "unauthenticated",
              )
          )
        }
        LocalConnectionSessionValidationState.TransientError ->
            Result.failure(
                ApiCallException(
                    message = "认证服务响应超时，请稍后重试",
                    status = HttpStatusCode.ServiceUnavailable,
                    code = "auth_upstream_timeout",
                )
            )
      }
    } catch (e: Exception) {
      val wrapped = e.toUserFacingApiException("认证服务响应超时，请稍后重试")
      if (wrapped is ApiCallException && wrapped.code == null) {
        Result.failure(
            ApiCallException(
                message = wrapped.message ?: "认证服务响应超时，请稍后重试",
                status = wrapped.status,
                code = "auth_upstream_timeout",
            )
        )
      } else {
        Result.failure(wrapped)
      }
    }
  }

  override suspend fun logout(): Result<Unit> {
    return try {
      runCatching { LocalUpstreamClientProvider.shared().get(logoutUrl()) }
      // 注销必须彻底：连 cookie（SSO TGC 等）一起清除，否则下次启动会被旧会话静默拉回登录态
      clearLocalConnectionSession(clearCookies = true)
      Result.success(Unit)
    } catch (e: Exception) {
      clearLocalConnectionSession(clearCookies = true)
      Result.failure(e.toUserFacingApiException("注销时出现异常，本地登录状态已清除"))
    }
  }

  /**
   * 激活 uc.buaa.edu.cn 会话。
   *
   * 学校侧现在 `uc/api/login?target=...` 会 302 到 `sso.buaa.edu.cn/login?service=...`，再由 CAS 带 ticket 跳回，
   * 才真正写入 uc 会话 cookie。之前这里只发一次 GET 且不跟随重定向，导致 uc 会话从未建立、 `uc/status` 恒返回
   * `{"code":10600}`（表现为登录后立刻"登录态已失效"）。
   *
   * 另外重定向里出现 `http://sso.buaa.edu.cn/...`，Secure 的 CAS TGC cookie 在 http 下不会被带上， 因此统一把 buaa.edu.cn
   * 的 http 跳转升级为 https。
   */
  private suspend fun activateUcLogin(): String {
    val client = LocalUpstreamClientProvider.shared()
    var url = localUcActivateUrl()
    var hops = 0
    var lastStatus = HttpStatusCode.OK
    while (hops < 6) {
      val response = client.get(url)
      lastStatus = response.status
      val location = response.headers[HttpHeaders.Location]
      if (response.status.value !in 300..399 || location.isNullOrBlank()) break
      url = upgradeBuaaHttps(resolveRedirectUrl(response.call.request.url, location))
      hops++
    }
    // 跳转链中的 URL 可能带 ticket / service 参数，只记录主机与路径。
    return "status=$lastStatus hops=$hops url=${redactUrlForLog(url)}"
  }

  /** buaa.edu.cn 域内把 http 升级为 https，避免 Secure cookie 在重定向链上丢失。 */
  private fun upgradeBuaaHttps(url: String): String {
    if (!url.startsWith("http://")) return url
    val hostPart = url.removePrefix("http://").substringBefore('/')
    if (!hostPart.endsWith("buaa.edu.cn")) return url
    return "https://" + url.removePrefix("http://")
  }

  @OptIn(ExperimentalEncodingApi::class)
  private suspend fun fetchCaptchaImage(captchaId: String): String? {
    val response = LocalUpstreamClientProvider.shared().get("${captchaUrl()}?captchaId=$captchaId")
    if (response.status != HttpStatusCode.OK) {
      return null
    }
    val bytes = response.body<ByteArray>()
    return "data:image/jpeg;base64,${Base64.encode(bytes)}"
  }

  private suspend fun followRedirectsAndCheckError(
      initialResponse: HttpResponse,
      noRedirectClient: HttpClient,
  ) {
    var currentResponse = initialResponse
    var passwordExpiryIgnored = false
    while (true) {
      while (currentResponse.status.value in 300..399) {
        val location = currentResponse.headers[HttpHeaders.Location] ?: break
        currentResponse =
            noRedirectClient.get(resolveRedirectUrl(currentResponse.call.request.url, location))
      }

      val bodyText = runCatching { currentResponse.bodyAsText() }.getOrNull().orEmpty()
      if (LocalCasParser.isIgnorablePasswordExpiryPage(bodyText)) {
        if (passwordExpiryIgnored) {
          throw ApiCallException("登录失败，请稍后重试")
        }
        val execution = LocalCasParser.extractExecution(bodyText)
        if (execution.isBlank()) {
          throw ApiCallException("登录失败，请稍后重试")
        }
        passwordExpiryIgnored = true
        currentResponse =
            noRedirectClient.post(stripQuery(currentResponse.call.request.url.toString())) {
              setBody(
                  FormDataContent(LocalCasParser.buildIgnorePasswordExpiryParameters(execution))
              )
            }
        continue
      }

      val finalUrl = currentResponse.call.request.url.toString()
      if ("exception.message=" in finalUrl) {
        throw ApiCallException(finalUrl.substringAfter("exception.message=").substringBefore("&"))
      }
      val loginError =
          LocalCasParser.findLoginError(bodyText) ?: LocalCasParser.extractTipText(bodyText)
      if (currentResponse.status == HttpStatusCode.Unauthorized || !loginError.isNullOrBlank()) {
        throw ApiCallException(loginError ?: "账号或密码错误，请重试")
      }
      if (bodyText.contains("input name=\"execution\"")) {
        throw ApiCallException("账号或密码错误，请重试")
      }
      return
    }
  }

  private fun stripQuery(url: String): String = url.substringBefore("?")

  private fun resolveRedirectUrl(currentUrl: Url, location: String): String {
    if (location.startsWith("http://") || location.startsWith("https://")) {
      return localUpstreamUrl(location)
    }
    if (location.startsWith("//")) {
      return "${currentUrl.protocol.name}:$location"
    }
    val authority =
        "${currentUrl.protocol.name}://${currentUrl.host}${if (currentUrl.specifiedPort != currentUrl.protocol.defaultPort) ":${currentUrl.specifiedPort}" else ""}"
    if (location.startsWith("/")) {
      return "$authority$location"
    }
    val basePath = currentUrl.encodedPath.substringBeforeLast('/', "")
    val separator = if (basePath.endsWith("/")) "" else "/"
    val relativePath = "$basePath$separator$location"
    return "$authority$relativePath"
  }

  /** WEBVPN 模式下额外建立直连 SSO 会话，供 CGYY 等可直连的子系统使用。 */
  private suspend fun establishDirectSsoSession(username: String, password: String) {
    val directClient =
        LocalUpstreamClientProvider.newClient(
            cookieStorage = LocalCookieStore.storage(ConnectionMode.DIRECT),
            followRedirects = false,
        )
    try {
      val directLoginUrl = "https://sso.buaa.edu.cn/login"
      val loginPageResponse = directClient.get(directLoginUrl)
      if (loginPageResponse.status.value in 300..399) {
        // 已有直连会话，跟随重定向激活即可
        followRedirectsAndCheckError(loginPageResponse, directClient)
        directClient.get(
            "https://uc.buaa.edu.cn/api/login?target=https%3A%2F%2Fuc.buaa.edu.cn%2F%23%2Fuser%2Flogin"
        )
        return
      }
      if (loginPageResponse.status != HttpStatusCode.OK) return

      val loginPageHtml = loginPageResponse.bodyAsText()
      val execution =
          LocalCasParser.extractExecution(loginPageHtml).takeIf { it.isNotBlank() } ?: return
      val request = LoginRequest(username = username, password = password, execution = execution)
      val parameters = LocalCasParser.buildCasLoginParameters(loginPageHtml, request)
      val submitResponse =
          directClient.post(directLoginUrl) { setBody(FormDataContent(parameters)) }
      followRedirectsAndCheckError(submitResponse, directClient)
      directClient.get(
          "https://uc.buaa.edu.cn/api/login?target=https%3A%2F%2Fuc.buaa.edu.cn%2F%23%2Fuser%2Flogin"
      )
    } catch (_: Exception) {
      // 直连 SSO 会话建立失败不影响主登录流程
    } finally {
      directClient.close()
    }
  }

  private fun loginUrl(): String = localUpstreamUrl("https://sso.buaa.edu.cn/login")

  private fun captchaUrl(): String = localUpstreamUrl("https://sso.buaa.edu.cn/captcha")

  private fun logoutUrl(): String = localUpstreamUrl("https://sso.buaa.edu.cn/logout")
}

private fun localUcActivateUrl(): String =
    localUpstreamUrl(
        "https://uc.buaa.edu.cn/api/login?target=https%3A%2F%2Fuc.buaa.edu.cn%2F%23%2Fuser%2Flogin"
    )

private fun CaptchaInfo.withBase64Image(encodedImage: String?): CaptchaInfo =
    copy(base64Image = encodedImage ?: base64Image)

internal object LocalCasParser {
  private val executionRegex =
      Regex(
          """<input[^>]*name=["']execution["'][^>]*value=["']([^"']+)["'][^>]*>""",
          RegexOption.IGNORE_CASE,
      )
  private val tipRegex =
      Regex(
          """<div[^>]*class=["'][^"']*tip-text[^"']*["'][^>]*>([\s\S]*?)</div>""",
          RegexOption.IGNORE_CASE,
      )
  private val captchaRegex =
      Regex("""config\.captcha\s*=\s*\{\s*type:\s*['"]([^'"]+)['"],\s*id:\s*['"]([^'"]+)['"]""")
  private val inputRegex = Regex("""<input\b([^>]*)>""", RegexOption.IGNORE_CASE)
  private val attrRegex = Regex("""([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=\s*["']([^"']*)["']""")

  fun extractExecution(html: String): String =
      executionRegex.find(html)?.groupValues?.getOrNull(1).orEmpty()

  fun detectCaptcha(html: String, captchaUrlBase: String): CaptchaInfo? {
    val match = captchaRegex.find(html) ?: return null
    val type = match.groupValues[1]
    val id = match.groupValues[2]
    return CaptchaInfo(id = id, type = type, imageUrl = "$captchaUrlBase?captchaId=$id")
  }

  fun extractTipText(html: String): String? =
      tipRegex.find(html)?.groupValues?.getOrNull(1)?.stripHtml()?.trim()?.takeIf {
        it.isNotBlank()
      }

  fun findLoginError(html: String): String? {
    if (html.isBlank()) return null
    extractTipText(html)?.let {
      return it
    }
    val candidates =
        listOf(
            Regex(
                """<div[^>]*id=["']errorDiv["'][^>]*>([\s\S]*?)</div>""",
                RegexOption.IGNORE_CASE,
            ),
            Regex(
                """<div[^>]*class=["'][^"']*errors[^"']*["'][^>]*>([\s\S]*?)</div>""",
                RegexOption.IGNORE_CASE,
            ),
            Regex(
                """<p[^>]*class=["'][^"']*errors[^"']*["'][^>]*>([\s\S]*?)</p>""",
                RegexOption.IGNORE_CASE,
            ),
            Regex(
                """<span[^>]*class=["'][^"']*errors[^"']*["'][^>]*>([\s\S]*?)</span>""",
                RegexOption.IGNORE_CASE,
            ),
        )
    return candidates
        .asSequence()
        .mapNotNull { it.find(html)?.groupValues?.getOrNull(1)?.stripHtml()?.trim() }
        .firstOrNull { it.isNotBlank() }
  }

  fun isIgnorablePasswordExpiryPage(html: String): Boolean {
    if (html.isBlank() || extractExecution(html).isBlank()) return false
    return html.contains("continueForm", ignoreCase = true) ||
        html.contains("ignoreAndContinue", ignoreCase = true) ||
        html.contains("账号存在安全风险") ||
        html.contains("密码过期")
  }

  fun buildIgnorePasswordExpiryParameters(execution: String): Parameters =
      Parameters.build {
        append("execution", execution)
        append("_eventId", "ignoreAndContinue")
      }

  fun buildCasLoginParameters(html: String, request: LoginRequest): Parameters {
    val inputs = inputRegex.findAll(html).map { parseAttributes(it.groupValues[1]) }.toList()
    val presentNames = mutableSetOf<String>()
    return Parameters.build {
      inputs.forEach { attrs ->
        val name = attrs["name"]?.trim().orEmpty()
        if (name.isBlank()) return@forEach
        val type = attrs["type"]?.trim()?.lowercase().orEmpty()
        val value = attrs["value"].orEmpty()
        when (name) {
          "username",
          "password" -> {
            presentNames += name
          }
          else -> {
            when (type) {
              "submit",
              "button",
              "image" -> Unit
              "checkbox" -> {
                presentNames += name
                if ("checked" in attrs) {
                  append(name, value.ifBlank { "on" })
                }
              }
              else -> {
                presentNames += name
                if (type == "hidden" || value.isNotBlank()) {
                  append(name, value)
                }
              }
            }
          }
        }
      }
      append("username", request.username)
      append("password", request.password)
      append("submit", "登录")
      request.captcha
          ?.takeIf { it.isNotBlank() }
          ?.let { captchaValue ->
            if (inputs.any { it["name"] == "captcha" }) append("captcha", captchaValue)
            if (inputs.any { it["name"] == "captchaResponse" })
                append("captchaResponse", captchaValue)
          }
      if (!presentNames.contains("_eventId")) append("_eventId", "submit")
      if (!presentNames.contains("execution")) append("execution", request.execution.orEmpty())
      if (!presentNames.contains("type")) append("type", "username_password")
    }
  }

  fun buildCaptchaLoginParameters(
      request: LoginRequest,
      execution: String = request.execution.orEmpty(),
  ): Parameters =
      Parameters.build {
        val captcha = request.captcha.orEmpty()
        append("username", request.username)
        append("password", request.password)
        append("captcha", captcha)
        append("captchaResponse", captcha)
        append("execution", execution)
        append("_eventId", "submit")
        append("submit", "登录")
        append("type", "username_password")
      }

  private fun parseAttributes(attributes: String): Map<String, String> {
    val values = linkedMapOf<String, String>()
    attrRegex.findAll(attributes).forEach { match ->
      values[match.groupValues[1]] = match.groupValues[2]
    }
    if (Regex("""\bchecked\b""", RegexOption.IGNORE_CASE).containsMatchIn(attributes)) {
      values["checked"] = "checked"
    }
    return values
  }

  private fun String.stripHtml(): String = replace(Regex("<[^>]+>"), " ")
}
