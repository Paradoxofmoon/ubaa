package cn.edu.ubaa.api

import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.api.core.DefaultApiFactory
import cn.edu.ubaa.api.local.LocalAuthSession
import cn.edu.ubaa.api.local.LocalAuthSessionStore
import cn.edu.ubaa.api.local.LocalConnectionSessionValidationState
import cn.edu.ubaa.api.local.LocalCookieStore
import cn.edu.ubaa.api.local.LocalUpstreamClientProvider
import cn.edu.ubaa.api.local.resolveLocalBusinessAuthenticationFailure
import cn.edu.ubaa.api.local.validateLocalConnectionSession
import cn.edu.ubaa.model.dto.UserData
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class LocalConnectionSessionValidationTest {
  @BeforeTest
  fun setup() {
    runTest { localConnectionTestMutex.lock() }
    ConnectionModeStore.settings = MapSettings()
    LocalAuthSessionStore.settings = MapSettings()
    LocalCookieStore.settings = MapSettings()
    ConnectionRuntime.clearSelectedMode()
    ConnectionModeStore.save(ConnectionMode.DIRECT)
    ConnectionRuntime.resolveSelectedMode()
    ConnectionRuntime.apiFactoryProvider = { DefaultApiFactory }
    LocalUpstreamClientProvider.reset()
    LocalAuthSessionStore.save(
        LocalAuthSession(
            username = "22373333",
            user = UserData(name = "Test User", schoolid = "22373333"),
            authenticatedAt = "2026-04-20T08:00:00Z",
            lastActivity = "2026-04-20T08:30:00Z",
        )
    )
  }

  @AfterTest
  fun tearDown() {
    LocalUpstreamClientProvider.reset()
    LocalAuthSessionStore.clearAllScopes()
    LocalCookieStore.clearAllScopes()
    ConnectionRuntime.clearSelectedMode()
    ConnectionRuntime.apiFactoryProvider = { DefaultApiFactory }
    localConnectionTestMutex.unlock()
  }

  @Test
  fun `validate returns valid and preserves authenticatedAt for valid json`() = runTest {
    useMockUpstream(
        MockEngine { request ->
          assertEquals("https://uc.buaa.edu.cn/api/uc/status", request.url.toString())
          respondJson(
              """{"code":0,"data":{"name":"Test User","schoolid":"22373333","username":"22373333"}}"""
          )
        }
    )

    val result = validateLocalConnectionSession()

    val valid = assertIs<LocalConnectionSessionValidationState.Valid>(result)
    assertEquals("22373333", valid.session.username)
    assertEquals("Test User", valid.session.user.name)
    assertEquals("2026-04-20T08:00:00Z", valid.session.authenticatedAt)
    assertEquals("22373333", LocalAuthSessionStore.get()?.username)
  }

  @Test
  fun `validate returns invalid for non json html body`() = runTest {
    useMockUpstream(
        MockEngine {
          respond(
              content =
                  ByteReadChannel("<!DOCTYPE html><html><body>统一身份认证登录</body></html>"),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, "text/html"),
          )
        }
    )

    val result = validateLocalConnectionSession()

    assertEquals(LocalConnectionSessionValidationState.Invalid, result)
    assertEquals("22373333", LocalAuthSessionStore.get()?.username)
  }

  @Test
  fun `validate returns invalid for malformed json body instead of throwing`() = runTest {
    useMockUpstream(
        MockEngine {
          respondJson("""{"code":0,"data":{"name":"Test User"""") // 截断的 JSON
        }
    )

    val result = validateLocalConnectionSession()

    assertEquals(LocalConnectionSessionValidationState.Invalid, result)
  }

  @Test
  fun `validate returns invalid for json with unexpected field types`() = runTest {
    val responses = ArrayDeque(listOf("""{"code":0,"data":"unexpected"}""", """{"data":null}"""))
    useMockUpstream(
        MockEngine {
          respondJson(responses.removeFirst())
        }
    )

    assertEquals(
        LocalConnectionSessionValidationState.Invalid,
        validateLocalConnectionSession(),
    )
    assertEquals(
        LocalConnectionSessionValidationState.Invalid,
        validateLocalConnectionSession(),
    )
  }

  @Test
  fun `validate returns transient error on server error and invalid on unauthorized`() = runTest {
    val responses = ArrayDeque(listOf(HttpStatusCode.ServiceUnavailable, HttpStatusCode.Unauthorized))
    useMockUpstream(
        MockEngine {
          respond(
              content = ByteReadChannel("upstream error"),
              status = responses.removeFirst(),
          )
        }
    )

    assertEquals(
        LocalConnectionSessionValidationState.TransientError,
        validateLocalConnectionSession(),
    )
    assertEquals(
        LocalConnectionSessionValidationState.Invalid,
        validateLocalConnectionSession(),
    )
  }

  @Test
  fun `validate rethrows cancellation instead of converting it to invalid`() = runTest {
    useMockUpstream(
        MockEngine {
          throw CancellationException("cancelled by caller")
        }
    )

    assertFailsWith<CancellationException> { validateLocalConnectionSession() }
  }

  @Test
  fun `resolveLocalBusinessAuthenticationFailure rethrows cancellation`() = runTest {
    useMockUpstream(
        MockEngine {
          throw CancellationException("cancelled by caller")
        }
    )

    assertFailsWith<CancellationException> {
      resolveLocalBusinessAuthenticationFailure("evaluation_error")
    }
  }

  @Test
  fun `resolveLocalBusinessAuthenticationFailure clears session on non json validation body`() =
      runTest {
        useMockUpstream(
            MockEngine {
              respond(
                  content = ByteReadChannel("<html><body>网关错误页</body></html>"),
                  status = HttpStatusCode.OK,
                  headers = headersOf(HttpHeaders.ContentType, "text/html"),
              )
            }
        )

        val error = resolveLocalBusinessAuthenticationFailure("evaluation_error")

        assertEquals("unauthenticated", error.code)
        assertEquals("登录状态已失效，请重新登录", error.message)
        assertNull(LocalAuthSessionStore.get())
      }

  @Test
  fun `resolveLocalBusinessAuthenticationFailure keeps session on transient validation error`() =
      runTest {
        useMockUpstream(
            MockEngine {
              respond(
                  content = ByteReadChannel("upstream error"),
                  status = HttpStatusCode.ServiceUnavailable,
              )
            }
        )

        val error = resolveLocalBusinessAuthenticationFailure("evaluation_error")

        val apiError = assertIs<ApiCallException>(error)
        assertEquals("evaluation_error", apiError.code)
        assertEquals("评教服务暂时不可用，请稍后重试", apiError.message)
        assertEquals("22373333", LocalAuthSessionStore.get()?.username)
      }

  private fun useMockUpstream(engine: MockEngine) {
    LocalUpstreamClientProvider.clientFactory = { followRedirects ->
      HttpClient(engine) {
        this.followRedirects = followRedirects
        install(HttpCookies) { storage = LocalCookieStore.storage(ConnectionMode.DIRECT) }
      }
    }
  }

  private fun MockRequestHandleScope.respondJson(
      body: String,
      status: HttpStatusCode = HttpStatusCode.OK,
  ) =
      respond(
          content = ByteReadChannel(body),
          status = status,
          headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
}
