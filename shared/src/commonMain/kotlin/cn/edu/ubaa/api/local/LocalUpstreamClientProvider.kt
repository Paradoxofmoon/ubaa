package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.ConnectionMode
import cn.edu.ubaa.api.ConnectionRuntime
import cn.edu.ubaa.api.ResettableSharedInstance
import cn.edu.ubaa.api.core.getDefaultEngine
import cn.edu.ubaa.api.network.RedactingHttpLogger
import cn.edu.ubaa.api.network.platformLogEnabled
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.get
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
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
    // 自定义 logger 脱敏 URL query 后走 platformLog("HTTP", ...)；release（platformLogEnabled=false）下关闭，
    // 避免含学号等查询参数的 URL 进入日志。
    install(Logging) {
      logger = RedactingHttpLogger()
      level = if (platformLogEnabled) LogLevel.INFO else LogLevel.NONE
    }
    install(HttpCookies) { storage = cookieStorage }
    install(HttpTimeout) {
      requestTimeoutMillis = 30_000
      connectTimeoutMillis = 10_000
      socketTimeoutMillis = 30_000
    }
  }
}
