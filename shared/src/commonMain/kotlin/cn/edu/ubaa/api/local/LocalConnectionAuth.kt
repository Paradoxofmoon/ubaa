package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.ConnectionMode
import cn.edu.ubaa.api.ConnectionRuntime
import cn.edu.ubaa.api.ModeScopedSessionStore
import cn.edu.ubaa.api.ResettableSharedInstance
import cn.edu.ubaa.api.SessionExpiredNotifier
import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.api.auth.AuthServiceBackend
import cn.edu.ubaa.api.auth.CaptchaRequiredClientException
import cn.edu.ubaa.api.auth.LoginStatsReporter
import cn.edu.ubaa.api.auth.SessionStatusResponse
import cn.edu.ubaa.api.auth.UserServiceBackend
import cn.edu.ubaa.api.auth.toUserFacingApiException
import cn.edu.ubaa.api.auth.userFacingMessageForCode
import cn.edu.ubaa.api.core.getDefaultEngine
import cn.edu.ubaa.api.network.platformLog
import cn.edu.ubaa.model.dto.CaptchaInfo
import cn.edu.ubaa.model.dto.LoginPreloadResponse
import cn.edu.ubaa.model.dto.LoginRequest
import cn.edu.ubaa.model.dto.LoginResponse
import cn.edu.ubaa.model.dto.LoginStatsSuccessMode
import cn.edu.ubaa.model.dto.UserData
import cn.edu.ubaa.model.dto.UserInfo
import cn.edu.ubaa.model.dto.UserInfoResponse
import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.Url
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.date.GMTDate
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    val stored = settings.getStringOrNull(ModeScopedSessionStore.scopedKey(KEY_LOCAL_AUTH_SESSION))
    return stored?.let { json.decodeFromString<LocalAuthSession>(it) }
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

internal object LocalCookieStore {
  private const val KEY_LOCAL_COOKIES = "local_connection_cookies"
  private var _settings: Settings? = null
  var settings: Settings
    get() = _settings ?: Settings().also { _settings = it }
    set(value) {
      _settings = value
    }

  private val json = Json { ignoreUnknownKeys = true }

  fun storage(
      mode: ConnectionMode = ConnectionRuntime.currentMode() ?: ConnectionMode.DIRECT
  ): PersistentLocalCookieStorage = PersistentLocalCookieStorage(mode)

  fun clear(mode: ConnectionMode = ConnectionRuntime.currentMode() ?: ConnectionMode.DIRECT) {
    settings.remove(ModeScopedSessionStore.scopedKey(KEY_LOCAL_COOKIES, mode))
  }

  fun clearAllScopes() {
    ConnectionMode.entries.forEach { mode ->
      settings.remove(ModeScopedSessionStore.scopedKey(KEY_LOCAL_COOKIES, mode))
    }
  }

  internal fun load(mode: ConnectionMode): MutableList<StoredCookieRecord> {
    val stored = settings.getStringOrNull(ModeScopedSessionStore.scopedKey(KEY_LOCAL_COOKIES, mode))
    if (stored.isNullOrBlank()) {
      return mutableListOf()
    }
    return runCatching { json.decodeFromString<List<StoredCookieRecord>>(stored).toMutableList() }
        .getOrElse { mutableListOf() }
  }

  internal fun save(mode: ConnectionMode, records: List<StoredCookieRecord>) {
    if (records.isEmpty()) {
      clear(mode)
      return
    }
    settings.putString(
        ModeScopedSessionStore.scopedKey(KEY_LOCAL_COOKIES, mode),
        json.encodeToString(records),
    )
  }
}

@Serializable
internal data class StoredCookieRecord(
    val cookie: Cookie,
    val createdAtEpochMillis: Long,
)

/**
 * 供 composeApp 的收银台 WebView 使用：从当前登录会话的 cookie 持久层提取 cc-pay 域(含子域) 的 cookie，拼成可注入的 "name=value;
 * name=value" 字符串。返回空串表示无可注入 cookie。
 */
fun buildCcpayCookieHeader(): String {
  val mode = ConnectionRuntime.currentMode() ?: ConnectionMode.DIRECT
  val records = LocalCookieStore.load(mode)
  val parts = mutableListOf<String>()
  for (record in records) {
    val cookie = record.cookie
    val domain = (cookie.domain ?: "").lowercase()
    // 覆盖 pass/mall/cashier.cc-pay.cn 三域（domain 形如 ".cc-pay.cn" 或 "xxx.cc-pay.cn"）
    if (".cc-pay.cn" in domain || domain.endsWith(".cc-pay.cn") || domain == "cc-pay.cn") {
      val name = cookie.name
      val value = cookie.value
      if (name.isNotBlank() && value.isNotBlank()) {
        parts += "$name=$value"
      }
    }
  }
  return parts.distinct().joinToString("; ")
}

/**
 * 供 composeApp 的场馆(buaa cgyy) WebView 使用：从当前登录会话的 cookie 持久层提取 cgyy 预约相关域的 SSO cookie，返回 `(注入域名URL,
 * "name=value")` 列表， 用于向 WebView 按域注入登录态，使其免重登。
 */
fun buildBuaaEduCnDomainCookies(): List<Pair<String, String>> {
  val mode = ConnectionRuntime.currentMode() ?: ConnectionMode.DIRECT
  val records = LocalCookieStore.load(mode)
  val result = mutableListOf<Pair<String, String>>()
  // 注入目标：cgyy 站点域（WebView 实际加载 https://cgyy.buaa.edu.cn/venue/mobileReservation）
  // 关键：cgyy 页面靠 cookie 里的 sso_buaa_token 判断登录态，必须落在 cgyy.buaa.edu.cn 域上，
  //       否则 WebView 收不到 token → 判定未登录 → 重定向到 SSO 登录页（表现为"闪标题后空白"）。
  val cgyyTarget = "https://cgyy.buaa.edu.cn"
  for (record in records) {
    val cookie = record.cookie
    val domain = (cookie.domain ?: "").lowercase().trimStart('.')
    val name = cookie.name
    val value = cookie.value
    if (name.isBlank() || value.isBlank()) continue
    // cgyy 登录态相关的 buaa 会话 cookie（sso_buaa_token / sso_buaa_zhjs_token / _zte_* 等）
    // 一律注入 cgyy 站点域。注意不要按 name 含 "sso" 就把 token 塞到 sso.buaa.edu.cn——
    // 那是发 token 的登录域，不是 WebView 的目标域，会导致 token 永远到不了 cgyy 页面。
    if (domain.endsWith("buaa.edu.cn") || name.startsWith("sso_")) {
      result += cgyyTarget to "$name=$value"
    }
  }
  // 去重（同 注入域名+name）
  return result.distinctBy { it.first + "|" + it.second.substringBefore("=") }
}

internal class PersistentLocalCookieStorage(private val mode: ConnectionMode) : CookiesStorage {
  private val mutex = Mutex()

  override suspend fun addCookie(requestUrl: Url, cookie: Cookie) {
    mutex.withLock {
      val records = LocalCookieStore.load(mode)
      val normalized =
          cookie.copy(
              domain = (cookie.domain ?: requestUrl.host).lowercase(),
              path = cookie.path ?: defaultCookiePath(requestUrl.encodedPath),
          )
      val key = cookieKey(normalized)
      records.removeAll { cookieKey(it.cookie) == key }
      if ((normalized.maxAge ?: -1L) != 0L) {
        records += StoredCookieRecord(normalized, nowMillis())
      }
      LocalCookieStore.save(mode, records)
    }
  }

  override suspend fun get(requestUrl: Url): List<Cookie> =
      mutex.withLock {
        val now = nowMillis()
        val records = LocalCookieStore.load(mode)
        val active = mutableListOf<StoredCookieRecord>()
        val result = mutableListOf<Cookie>()
        records.forEach { record ->
          val cookie = record.cookie
          if (isExpired(cookie, record.createdAtEpochMillis, now)) {
            return@forEach
          }
          active += record
          if (!domainMatches(requestUrl.host, cookie.domain ?: requestUrl.host)) return@forEach
          if (!pathMatches(requestUrl.encodedPath, cookie.path ?: "/")) return@forEach
          if (cookie.secure && !requestUrl.protocol.name.equals("https", ignoreCase = true))
              return@forEach
          result += cookie.copy(expires = cookie.expires?.timestamp?.let(::GMTDate))
        }
        LocalCookieStore.save(mode, active)
        result
      }

  suspend fun clear() {
    mutex.withLock { LocalCookieStore.clear(mode) }
  }

  override fun close() = Unit

  private fun isExpired(cookie: Cookie, createdAt: Long, now: Long): Boolean {
    val expiresAt = cookie.expires?.timestamp
    if (expiresAt != null && expiresAt <= now) {
      return true
    }
    val maxAge = cookie.maxAge
    return maxAge != null && maxAge >= 0 && now >= createdAt + maxAge * 1000L
  }

  private fun cookieKey(cookie: Cookie): String =
      "${cookie.domain.orEmpty()}|${cookie.path.orEmpty()}|${cookie.name}"

  private fun defaultCookiePath(requestPath: String): String {
    val normalizedRequestPath = requestPath.ifBlank { "/" }
    if (!normalizedRequestPath.startsWith("/")) return "/"
    if (normalizedRequestPath == "/") return "/"
    val lastSlash = normalizedRequestPath.lastIndexOf('/')
    return if (lastSlash <= 0) "/" else normalizedRequestPath.substring(0, lastSlash)
  }

  private fun domainMatches(host: String, domain: String): Boolean {
    val normalizedHost = host.lowercase()
    val normalizedDomain = domain.trimStart('.').lowercase()
    return normalizedHost == normalizedDomain || normalizedHost.endsWith(".$normalizedDomain")
  }

  private fun pathMatches(requestPath: String, cookiePath: String): Boolean {
    val normalizedRequestPath = requestPath.ifBlank { "/" }
    val normalizedCookiePath = if (cookiePath.endsWith("/")) cookiePath else "$cookiePath/"
    return normalizedRequestPath.startsWith(normalizedCookiePath.removeSuffix("/"))
  }
}

internal object LocalUpstreamClientProvider {
  private fun currentCookieMode(): ConnectionMode =
      ConnectionRuntime.currentMode() ?: ConnectionMode.DIRECT

  internal var clientFactory: (Boolean) -> HttpClient = { followRedirects ->
    buildLocalUpstreamClient(
        followRedirects = followRedirects,
        cookieStorage = LocalCookieStore.storage(currentCookieMode()),
    )
  }
  internal var libBookClientFactory: (Boolean) -> HttpClient = { followRedirects ->
    buildLocalUpstreamClient(
        followRedirects = followRedirects,
        cookieStorage = LocalCookieStore.storage(currentCookieMode()),
        engine = getLibBookHttpClientEngine(),
    )
  }
  internal var isolatedClientFactory: (Boolean, CookiesStorage) -> HttpClient =
      { followRedirects, cookieStorage ->
        buildLocalUpstreamClient(followRedirects = followRedirects, cookieStorage = cookieStorage)
      }

  private val sharedClient =
      ResettableSharedInstance(factory = { clientFactory(true) }, disposer = HttpClient::close)
  private val libBookSharedClient =
      ResettableSharedInstance(
          factory = { libBookClientFactory(true) },
          disposer = HttpClient::close,
      )

  fun shared(): HttpClient = sharedClient.getOrCreate()

  fun libBookShared(): HttpClient = libBookSharedClient.getOrCreate()

  fun newNoRedirectClient(): HttpClient = clientFactory(false)

  fun newLibBookNoRedirectClient(): HttpClient = libBookClientFactory(false)

  fun newClient(
      cookieStorage: CookiesStorage,
      followRedirects: Boolean = true,
  ): HttpClient = isolatedClientFactory(followRedirects, cookieStorage)

  fun reset() {
    sharedClient.reset()
    libBookSharedClient.reset()
    clientFactory = { followRedirects ->
      buildLocalUpstreamClient(
          followRedirects = followRedirects,
          cookieStorage = LocalCookieStore.storage(currentCookieMode()),
      )
    }
    libBookClientFactory = { followRedirects ->
      buildLocalUpstreamClient(
          followRedirects = followRedirects,
          cookieStorage = LocalCookieStore.storage(currentCookieMode()),
          engine = getLibBookHttpClientEngine(),
      )
    }
    isolatedClientFactory = { followRedirects, cookieStorage ->
      buildLocalUpstreamClient(followRedirects = followRedirects, cookieStorage = cookieStorage)
    }
  }
}

private fun buildLocalUpstreamClient(
    followRedirects: Boolean,
    cookieStorage: CookiesStorage,
    engine: HttpClientEngine = getDefaultEngine(),
): HttpClient {
  return HttpClient(engine) {
    this.followRedirects = followRedirects
    install(ContentNegotiation) {
      json(
          Json {
            ignoreUnknownKeys = true
            isLenient = true
          }
      )
    }
    install(Logging) { level = LogLevel.INFO }
    install(HttpCookies) { storage = cookieStorage }
    install(HttpTimeout) {
      requestTimeoutMillis = 30_000
      connectTimeoutMillis = 10_000
      socketTimeoutMillis = 30_000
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
  platformLog("LOGIN", "validate body=${body.take(200)}")
  if (!body.trimStart().startsWith("{")) {
    return LocalConnectionSessionValidationState.Invalid
  }

  val payload = localConnectionAuthJson.decodeFromString<UserInfoResponse>(body)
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
  val validation = runCatching { validateLocalConnectionSession() }.getOrNull()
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
        platformLog(
            "LOGIN",
            "CAS post: status=${submitResponse.status} location=${submitResponse.headers[HttpHeaders.Location]} body=${runCatching { submitResponse.bodyAsText() }.getOrNull()?.take(120)}",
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
    return "status=$lastStatus hops=$hops url=$url"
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

private fun localUcStatusUrl(): String = localUpstreamUrl("https://uc.buaa.edu.cn/api/uc/status")

private fun localUcActivateUrl(): String =
    localUpstreamUrl(
        "https://uc.buaa.edu.cn/api/login?target=https%3A%2F%2Fuc.buaa.edu.cn%2F%23%2Fuser%2Flogin"
    )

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

  private fun isUcSessionExpired(response: HttpResponse, body: String): Boolean {
    if (response.status == HttpStatusCode.Unauthorized) return true
    if (localIsSsoUrl(response.call.request.url.toString())) return true
    val trimmed = body.trimStart()
    return trimmed.startsWith("<!DOCTYPE html", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true) ||
        body.contains("input name=\"execution\"") ||
        body.contains("统一身份认证", ignoreCase = true)
  }
}

/**
 * 清理本地登录会话。 [clearCookies] 为 true 时连带清除全部模式下的 cookie（仅注销/切换模式等需要彻底退出时使用）。
 *
 * 会话过期恢复路径默认**保留 cookie**：SSO（sso.buaa.edu.cn）的 TGC 等 cookie 生命周期远长于业务会话， 保留它们才能在下次 preload/login
 * 时命中 3xx 直达，实现免验证码的无感自动重登； 若被一并清掉，重登只能走账号密码 + 图形验证码，用户被迫手动登录。
 */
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

private fun nowMillis(): Long = GMTDate().timestamp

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
