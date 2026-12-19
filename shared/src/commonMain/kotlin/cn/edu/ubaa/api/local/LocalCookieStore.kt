package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.ConnectionMode
import cn.edu.ubaa.api.ConnectionRuntime
import cn.edu.ubaa.api.ModeScopedSessionStore
import com.russhwolf.settings.Settings
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.request.get
import io.ktor.http.Cookie
import io.ktor.http.Url
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal object LocalCookieStore {
  private const val KEY_LOCAL_COOKIES = "local_connection_cookies"
  private var _settings: Settings? = null
  var settings: Settings
    get() = _settings ?: Settings().also { _settings = it }
    set(value) {
      _settings = value
    }

  private val json = Json { ignoreUnknownKeys = true }

  /**
   * 全进程共享的 cookie 存储锁。
   *
   * 同一个模式下可能同时存在多个 [PersistentLocalCookieStorage] 实例（共享 client、每次新建的 no-redirect client、 各后端自建的
   * client 等）。cookie 的「读-改-写」必须由同一把锁串行化，否则两个实例并发写入时会互相覆盖、丢登录态。
   */
  private val mutex = Mutex()

  internal suspend fun <T> withCookieLock(block: suspend () -> T): T = mutex.withLock { block() }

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
 * 供隐藏收银台 WebView 使用：把当前会话的 cc-pay cookie 以 `.cc-pay.cn` 域 cookie 的形式注入 （字符串带 `Domain=.cc-pay.cn;
 * Path=/` 属性），返回 `(注入 URL, Set-Cookie 文本)` 列表。
 *
 * 为什么需要它：WebView 的 CookieManager 会跨会话保留旧 cookie。若历史上访问过 cc-pay 登录/收银台页面， 里面可能残留一个过期的
 * `connect.sid`（域 `.cc-pay.cn`）；只按 cashier 主机注入新值时旧 cookie 不会被覆盖， 浏览器会把两个同名 `connect.sid`
 * 一起发出去，服务端读到前面那个过期的就把页面踢回登录页 （表现：「校园支付需要重新登录」/ 收银台一直停在 pass.cc-pay.cn/login，永远唤不起支付 App）。 带同名
 * `.cc-pay.cn` 域属性写入会把旧值覆盖成新值；host-only 注入仍保留（同值，不冲突）。
 */
fun buildCcpayWebViewDomainCookies(): List<Pair<String, String>> {
  val mode = ConnectionRuntime.currentMode() ?: ConnectionMode.DIRECT
  val records = LocalCookieStore.load(mode)
  val result = mutableListOf<Pair<String, String>>()
  for (record in records) {
    val cookie = record.cookie
    val domain = (cookie.domain ?: "").lowercase().trimStart('.')
    val name = cookie.name
    val value = cookie.value
    if (name.isBlank() || value.isBlank()) continue
    if (domain == "cc-pay.cn" || domain.endsWith(".cc-pay.cn")) {
      result += "https://cc-pay.cn" to "$name=$value; Domain=.cc-pay.cn; Path=/"
    }
  }
  return result.distinctBy { it.second.substringBefore("=") }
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
  override suspend fun addCookie(requestUrl: Url, cookie: Cookie) {
    LocalCookieStore.withCookieLock {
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
      LocalCookieStore.withCookieLock {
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
    LocalCookieStore.withCookieLock { LocalCookieStore.clear(mode) }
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
