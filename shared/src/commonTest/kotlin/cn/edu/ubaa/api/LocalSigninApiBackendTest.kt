package cn.edu.ubaa.api

import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.api.core.DefaultApiFactory
import cn.edu.ubaa.api.feature.SigninApi
import cn.edu.ubaa.api.local.IclassScanSignProtocol
import cn.edu.ubaa.api.local.LocalAuthSession
import cn.edu.ubaa.api.local.LocalAuthSessionStore
import cn.edu.ubaa.api.local.LocalCookieStore
import cn.edu.ubaa.api.local.LocalSigninApiBackend
import cn.edu.ubaa.api.local.LocalUpstreamClientProvider
import cn.edu.ubaa.api.local.LocalWebVpnSupport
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
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

class LocalSigninApiBackendTest {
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
    LocalAuthSessionStore.save(
        LocalAuthSession(
            username = "22373333",
            user = UserData(name = "Test User", schoolid = "22373333"),
            authenticatedAt = "2026-04-20T08:00:00Z",
            lastActivity = "2026-04-20T08:30:00Z",
        )
    )
    LocalUpstreamClientProvider.reset()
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
  fun `signin api uses direct upstream backend to fetch today classes`() = runTest {
    val expectedDate = currentSigninDate()
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          assertEquals(loginName, request.url.parameters["phone"])
          assertEquals("1", request.url.parameters["userLevel"])
          assertEquals("2", request.url.parameters["verificationType"])
          respond(
              content =
                  ByteReadChannel(
                      """{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}"""
                  ),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        request.url.toString() ==
            "https://iclass.buaa.edu.cn:8347/app/course/get_stu_course_sched.action?id=user-1&dateStr=$expectedDate" -> {
          assertEquals("session-1", request.headers["sessionId"])
          respond(
              content =
                  ByteReadChannel(
                      """
                      {
                        "STATUS": 0,
                        "result": [
                          {
                            "id": "course-1",
                            "courseName": "软件工程",
                            "classBeginTime": "08:00",
                            "classEndTime": "09:40",
                            "signStatus": 0
                          }
                        ]
                      }
                      """
                          .trimIndent()
                  ),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isSuccess)
    assertEquals("course-1", result.getOrNull()?.data?.singleOrNull()?.courseId)
    assertEquals("软件工程", result.getOrNull()?.data?.singleOrNull()?.courseName)
  }

  @Test
  fun `signin api follows iclass my center redirect chain before app login`() = runTest {
    val expectedDate = currentSigninDate()
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    val visitedJumpUrls = mutableListOf<String>()
    var appLoginRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" &&
            request.url.parameters["loginName"] == null -> {
          visitedJumpUrls += request.url.toString()
          if (visitedJumpUrls.size > 1) {
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
          } else {
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://sso.buaa.edu.cn/login?service=https%3A%2F%2Ficlass.buaa.edu.cn%3A8346%2F%3Ftype%3DjumpMyCenter",
                    ),
            )
          }
        }
        request.url.host == "sso.buaa.edu.cn" && request.url.encodedPath == "/login" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/cas-login?ticket=ST-test",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.encodedPath == "/cas-login" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers = headersOf(HttpHeaders.Location, "/?type=jumpMyCenter#/MyCenter"),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          assertEquals(loginName, request.url.parameters["phone"])
          appLoginRequests++
          respond(
              content =
                  ByteReadChannel(
                      """{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}"""
                  ),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        request.url.toString() ==
            "https://iclass.buaa.edu.cn:8347/app/course/get_stu_course_sched.action?id=user-1&dateStr=$expectedDate" ->
            respond(
                content = ByteReadChannel("""{"STATUS":0,"result":[]}"""),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isSuccess, result.exceptionOrNull()?.message.orEmpty())
    assertEquals(2, visitedJumpUrls.size)
    assertEquals(1, appLoginRequests)
  }

  @Test
  fun `signin api uses direct upstream backend to perform signin`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          assertEquals(loginName, request.url.parameters["phone"])
          respond(
              content =
                  ByteReadChannel(
                      """{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}"""
                  ),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        request.url.toString() ==
            "http://iclass.buaa.edu.cn:8081/app/common/get_timestamp.action" ->
            respond(
                content = ByteReadChannel("""{"timestamp":"1713600000"}"""),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.encodedPath == "/app/course/get_sign_secret.action" -> {
          assertEquals("wecom-code-1", request.url.parameters["code"])
          respond(
              content =
                  ByteReadChannel(
                      """{"STATUS":"0","taskid":"task-1","signSecret":"0123456789abcdef0123456789abcdef"}"""
                  ),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.encodedPath == "/app/course/stu_scan_sign.action" -> {
          val nonce = request.url.parameters["nonce"] ?: error("missing nonce")
          assertEquals("task-1", request.url.parameters["taskid"])
          assertEquals(8, nonce.length)
          assertEquals(
              IclassScanSignProtocol.sign("0123456789abcdef0123456789abcdef", "task-1", nonce),
              request.url.parameters["signature"],
          )
          assertEquals("1713600000", request.url.parameters["timestamp"])
          assertEquals("course-1", request.url.parameters["courseSchedId"])
          respond(
              content =
                  ByteReadChannel("""{"STATUS":0,"ERRMSG":"签到成功","result":{"stuSignStatus":1}}"""),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result =
        (DefaultApiFactory.signinApi() as LocalSigninApiBackend).performSigninWithCode(
            "course-1",
            "wecom-code-1",
        )

    assertTrue(result.isSuccess)
    assertEquals(true, result.getOrNull()?.success)
    assertEquals("签到成功", result.getOrNull()?.message)
  }

  @Test
  fun `perform signin without wecom oauth code reports authorization required`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.toString() ==
            "http://iclass.buaa.edu.cn:8081/app/common/get_timestamp.action" ->
            respond(
                content = ByteReadChannel("""{"timestamp":"1713600000"}"""),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().performSignin("course-1")

    assertTrue(result.isSuccess)
    assertEquals(false, result.getOrNull()?.success)
    assertTrue(
        result.getOrNull()?.message?.contains("企业微信") == true,
        "message=${result.getOrNull()?.message}",
    )
  }

  @Test
  fun `signin api reuses app session across repeated direct calls`() = runTest {
    val expectedDate = currentSigninDate()
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var loginRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          assertEquals(loginName, request.url.parameters["phone"])
          loginRequests++
          respond(
              content =
                  ByteReadChannel(
                      """{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}"""
                  ),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        request.url.toString() ==
            "https://iclass.buaa.edu.cn:8347/app/course/get_stu_course_sched.action?id=user-1&dateStr=$expectedDate" -> {
          assertEquals("session-1", request.headers["sessionId"])
          respond(
              content = ByteReadChannel("""{"STATUS":0,"result":[]}"""),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        request.url.toString() ==
            "http://iclass.buaa.edu.cn:8081/app/common/get_timestamp.action" ->
            respond(
                content = ByteReadChannel("""{"timestamp":"1713600000"}"""),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.encodedPath == "/app/course/get_sign_secret.action" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","taskid":"task-1","signSecret":"0123456789abcdef0123456789abcdef"}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.encodedPath == "/app/course/stu_scan_sign.action" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":0,"ERRMSG":"签到成功","result":{"stuSignStatus":1}}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val classes = SigninApi().getTodayClasses()
    val signin =
        (DefaultApiFactory.signinApi() as LocalSigninApiBackend).performSigninWithCode(
            "course-1",
            "wecom-code-1",
        )

    assertTrue(classes.isSuccess, classes.exceptionOrNull()?.message.orEmpty())
    assertTrue(signin.isSuccess, signin.exceptionOrNull()?.message.orEmpty())
    assertEquals(true, signin.getOrNull()?.success)
    assertEquals(1, loginRequests)
  }

  @Test
  fun `signin api handles string STATUS and signStatus from iclass server`() = runTest {
    val expectedDate = currentSigninDate()
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","result":{"id":"user-1","sessionId":"session-1"}}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.toString() ==
            "https://iclass.buaa.edu.cn:8347/app/course/get_stu_course_sched.action?id=user-1&dateStr=$expectedDate" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","result":[{"id":"c1","courseName":"软件工程","classBeginTime":"08:00","classEndTime":"09:40","signStatus":"1"}]}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isSuccess, result.exceptionOrNull()?.message.orEmpty())
    val course = result.getOrNull()?.data?.singleOrNull()
    assertEquals("c1", course?.courseId)
    assertEquals(1, course?.signStatus, "signStatus string \"1\" should be parsed as int 1")
  }

  @Test
  fun `perform signin handles string STATUS and stuSignStatus`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","result":{"id":"user-1","sessionId":"session-1"}}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.toString() ==
            "http://iclass.buaa.edu.cn:8081/app/common/get_timestamp.action" ->
            respond(
                content = ByteReadChannel("""{"timestamp":"1713600000"}"""),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.encodedPath == "/app/course/get_sign_secret.action" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","taskid":"task-1","signSecret":"0123456789abcdef0123456789abcdef"}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.encodedPath == "/app/course/stu_scan_sign.action" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","ERRMSG":"签到成功","result":{"stuSignStatus":"1"}}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result =
        (DefaultApiFactory.signinApi() as LocalSigninApiBackend).performSigninWithCode(
            "course-1",
            "wecom-code-1",
        )

    assertTrue(result.isSuccess)
    assertEquals(
        true,
        result.getOrNull()?.success,
        "string STATUS \"0\" + stuSignStatus \"1\" should be success",
    )
    assertEquals("签到成功", result.getOrNull()?.message)
  }

  @Test
  fun `signin retries on session expired error message`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var signinRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","result":{"id":"user-1","sessionId":"session-1"}}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.toString() ==
            "http://iclass.buaa.edu.cn:8081/app/common/get_timestamp.action" ->
            respond(
                content = ByteReadChannel("""{"timestamp":"1713600000"}"""),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.encodedPath == "/app/course/get_sign_secret.action" -> {
          signinRequests++
          if (signinRequests == 1) {
            respond(
                content = ByteReadChannel("""{"STATUS":"1","ERRMSG":"请重新登录","result":{}}"""),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
          } else {
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","taskid":"task-1","signSecret":"0123456789abcdef0123456789abcdef"}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
          }
        }
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.encodedPath == "/app/course/stu_scan_sign.action" ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","ERRMSG":"签到成功","result":{"stuSignStatus":"1"}}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result =
        (DefaultApiFactory.signinApi() as LocalSigninApiBackend).performSigninWithCode(
            "course-1",
            "wecom-code-1",
        )

    assertTrue(result.isSuccess)
    assertEquals(true, result.getOrNull()?.success, "should succeed after retry")
    assertEquals("签到成功", result.getOrNull()?.message)
    assertEquals(2, signinRequests, "should have retried once")
  }

  @Test
  fun `webvpn signin uses iclass 8347 endpoint for timestamp and submit`() = runTest {
    ConnectionModeStore.save(ConnectionMode.WEBVPN)
    ConnectionRuntime.resolveSelectedMode()
    LocalAuthSessionStore.save(
        LocalAuthSession(
            username = "22373333",
            user = UserData(name = "Test User", schoolid = "22373333"),
            authenticatedAt = "2026-04-20T08:00:00Z",
            lastActivity = "2026-04-20T08:30:00Z",
        )
    )
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    val observedUpstreamUrls = mutableListOf<String>()
    val engine = MockEngine { request ->
      val upstreamUrl = LocalWebVpnSupport.fromWebVpnUrl(request.url.toString())
      observedUpstreamUrls += upstreamUrl
      when {
        upstreamUrl == "https://iclass.buaa.edu.cn:8346/?type=jumpMyCenter" ||
            upstreamUrl == "https://iclass.buaa.edu.cn:8346?type=jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        upstreamUrl.startsWith("https://iclass.buaa.edu.cn:8347/app/user/login.action") -> {
          assertEquals(loginName, request.url.parameters["phone"])
          respond(
              content =
                  ByteReadChannel(
                      """{"STATUS":"0","result":{"id":"user-1","sessionId":"session-1"}}"""
                  ),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        upstreamUrl == "https://iclass.buaa.edu.cn:8347/app/common/get_timestamp.action" ->
            respond(
                content = ByteReadChannel("""{"timestamp":"1713600000"}"""),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        upstreamUrl.startsWith(
            "https://iclass.buaa.edu.cn:8347/app/course/get_sign_secret.action"
        ) ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","taskid":"task-1","signSecret":"0123456789abcdef0123456789abcdef"}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        upstreamUrl.startsWith("https://iclass.buaa.edu.cn:8347/app/course/stu_scan_sign.action") ->
            respond(
                content =
                    ByteReadChannel(
                        """{"STATUS":"0","ERRMSG":"签到成功","result":{"stuSignStatus":"1"}}"""
                    ),
                status = HttpStatusCode.OK,
                headers =
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        else -> error("Unexpected url: ${request.url} upstream=$upstreamUrl")
      }
    }
    useMockUpstream(engine)

    val result =
        (DefaultApiFactory.signinApi() as LocalSigninApiBackend).performSigninWithCode(
            "course-1",
            "wecom-code-1",
        )

    assertTrue(result.isSuccess, result.exceptionOrNull()?.message.orEmpty())
    assertEquals(
        true,
        result.getOrNull()?.success,
        "response=${result.getOrNull()} observed=$observedUpstreamUrls",
    )
    assertTrue(
        observedUpstreamUrls.any {
          it == "https://iclass.buaa.edu.cn:8347/app/common/get_timestamp.action"
        },
        "timestamp should use iclass 8347 in webvpn mode",
    )
    assertTrue(
        observedUpstreamUrls.any {
          it.startsWith("https://iclass.buaa.edu.cn:8347/app/course/stu_scan_sign.action")
        },
        "signin submit should use iclass 8347 app path in webvpn mode",
    )
    assertTrue(
        observedUpstreamUrls.any {
          it.startsWith("https://iclass.buaa.edu.cn:8347/app/course/get_sign_secret.action")
        },
        "sign secret should use iclass 8347 app path in webvpn mode",
    )
  }

  @Test
  fun `today classes http error is reported as failure after one relogin retry`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var loginRequests = 0
    var classRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          loginRequests++
          respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
        }
        request.url.encodedPath == "/app/course/get_stu_course_sched.action" -> {
          classRequests++
          respond(
              content = ByteReadChannel("server error"),
              status = HttpStatusCode.InternalServerError,
          )
        }
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isFailure, "HTTP 500 must not be reported as an empty success")
    val error = assertIs<ApiCallException>(result.exceptionOrNull())
    assertEquals("signin_load_failed", error.code)
    assertEquals("签到信息加载失败，请稍后重试", error.message)
    assertEquals(2, classRequests, "should retry the classes request once after relogin")
    assertEquals(2, loginRequests, "should relogin once before the retry")
  }

  @Test
  fun `today classes malformed json is reported as failure after one relogin retry`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var loginRequests = 0
    var classRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          loginRequests++
          respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
        }
        request.url.encodedPath == "/app/course/get_stu_course_sched.action" -> {
          classRequests++
          respond(
              content = ByteReadChannel("<html>统一身份认证</html>"),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
          )
        }
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isFailure, "non-JSON body must not be reported as an empty success")
    val error = assertIs<ApiCallException>(result.exceptionOrNull())
    assertEquals("signin_load_failed", error.code)
    assertEquals(2, classRequests)
    assertEquals(2, loginRequests)
  }

  @Test
  fun `today classes network exception is reported as failure`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var classRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" ->
            respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
        request.url.encodedPath == "/app/course/get_stu_course_sched.action" -> {
          classRequests++
          throw IllegalStateException("network down")
        }
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isFailure, "network exception must not be reported as an empty success")
    val error = assertIs<ApiCallException>(result.exceptionOrNull())
    assertEquals("signin_load_failed", error.code)
    assertEquals(2, classRequests)
  }

  @Test
  fun `today classes status 2 returns empty list success without relogin`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var loginRequests = 0
    var classRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          loginRequests++
          respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
        }
        request.url.encodedPath == "/app/course/get_stu_course_sched.action" -> {
          classRequests++
          respondJson("""{"STATUS":2,"ERRMSG":"当前没有签到课程"}""")
        }
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isSuccess, result.exceptionOrNull()?.message.orEmpty())
    assertEquals(emptyList(), result.getOrNull()?.data)
    assertEquals(1, classRequests, "STATUS=2 is a normal empty result and must not retry")
    assertEquals(1, loginRequests)
  }

  @Test
  fun `today classes retries once after relogin and succeeds with new session`() = runTest {
    val expectedDate = currentSigninDate()
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var loginRequests = 0
    var classRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          loginRequests++
          respondJson(
              """{"STATUS":0,"result":{"id":"user-1","sessionId":"session-$loginRequests"}}"""
          )
        }
        request.url.encodedPath == "/app/course/get_stu_course_sched.action" -> {
          classRequests++
          if (classRequests == 1) {
            assertEquals("session-1", request.headers["sessionId"])
            respondJson("""{"STATUS":1,"ERRMSG":"请重新登录"}""")
          } else {
            assertEquals("session-2", request.headers["sessionId"])
            respondJson(
                """
                {
                  "STATUS": 0,
                  "result": [
                    {
                      "id": "course-1",
                      "courseName": "软件工程",
                      "classBeginTime": "08:00",
                      "classEndTime": "09:40",
                      "signStatus": 0
                    }
                  ]
                }
                """
                    .trimIndent()
            )
          }
        }
        else -> error("Unexpected url: ${request.url} date=$expectedDate")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isSuccess, result.exceptionOrNull()?.message.orEmpty())
    assertEquals("course-1", result.getOrNull()?.data?.singleOrNull()?.courseId)
    assertEquals(2, classRequests)
    assertEquals(2, loginRequests)
  }

  @Test
  fun `today classes still failing after one relogin retry is reported as failure`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var loginRequests = 0
    var classRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          loginRequests++
          respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
        }
        request.url.encodedPath == "/app/course/get_stu_course_sched.action" -> {
          classRequests++
          respondJson("""{"STATUS":1,"ERRMSG":"请重新登录"}""")
        }
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isFailure)
    val error = assertIs<ApiCallException>(result.exceptionOrNull())
    assertEquals("signin_load_failed", error.code)
    assertEquals("签到信息加载失败，请稍后重试", error.message)
    assertEquals(2, classRequests, "must retry only once")
    assertEquals(2, loginRequests, "must relogin only once")
  }

  @Test
  fun `today classes login failure is reported as failure without calling classes`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var loginRequests = 0
    var classRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          loginRequests++
          respondJson("""{"STATUS":1,"ERRMSG":"用户不存在"}""")
        }
        request.url.encodedPath == "/app/course/get_stu_course_sched.action" -> {
          classRequests++
          respondJson("""{"STATUS":0,"result":[]}""")
        }
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    val result = SigninApi().getTodayClasses()

    assertTrue(result.isFailure, "iclass login failure must not be reported as an empty success")
    val error = assertIs<ApiCallException>(result.exceptionOrNull())
    assertEquals("signin_load_failed", error.code)
    assertEquals(0, classRequests)
    assertEquals(2, loginRequests, "should retry the iclass login once before giving up")
  }

  @Test
  fun `concurrent today classes calls share a single iclass login`() = runTest {
    val expectedDate = currentSigninDate()
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    var loginRequests = 0
    var classRequests = 0
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" -> {
          loginRequests++
          // 让第一个协程在登录请求上挂起，制造第二个协程进入的并发窗口。
          delay(50)
          respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
        }
        request.url.encodedPath == "/app/course/get_stu_course_sched.action" -> {
          classRequests++
          respondJson(
              """{"STATUS":0,"result":[{"id":"course-1","courseName":"软件工程","classBeginTime":"08:00","classEndTime":"09:40","signStatus":0}]}"""
          )
        }
        else -> error("Unexpected url: ${request.url} date=$expectedDate")
      }
    }
    useMockUpstream(engine)

    val api = SigninApi()
    val first = async { api.getTodayClasses() }
    val second = async { api.getTodayClasses() }
    val results = listOf(first.await(), second.await())

    assertTrue(
        results.all { it.isSuccess },
        results.map { it.exceptionOrNull()?.message }.toString(),
    )
    assertEquals(1, loginRequests, "concurrent callers must share a single iclass login")
    assertEquals(2, classRequests)
  }

  @Test
  fun `today classes cancellation is rethrown instead of becoming a failure result`() = runTest {
    val loginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
    val engine = MockEngine { request ->
      when {
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8346 &&
            request.url.parameters["type"] == "jumpMyCenter" ->
            respond(
                content = ByteReadChannel(""),
                status = HttpStatusCode.Found,
                headers =
                    headersOf(
                        HttpHeaders.Location,
                        "https://iclass.buaa.edu.cn:8346/?loginName=$loginName&type=jumpMyCenter#/MyCenter",
                    ),
            )
        request.url.host == "iclass.buaa.edu.cn" &&
            request.url.port == 8347 &&
            request.url.encodedPath == "/app/user/login.action" ->
            respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
        request.url.encodedPath == "/app/course/get_stu_course_sched.action" ->
            throw CancellationException("cancelled by caller")
        else -> error("Unexpected url: ${request.url}")
      }
    }
    useMockUpstream(engine)

    assertFailsWith<CancellationException> { SigninApi().getTodayClasses() }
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

  private fun useMockUpstream(engine: MockEngine) {
    LocalUpstreamClientProvider.clientFactory = { followRedirects ->
      HttpClient(engine) {
        this.followRedirects = followRedirects
        install(HttpCookies) { storage = LocalCookieStore.storage(ConnectionMode.DIRECT) }
      }
    }
  }

  private fun currentSigninDate(): String {
    val date = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    return buildString {
      append(date.year)
      append(date.month.ordinal.plus(1).toString().padStart(2, '0'))
      append(date.day.toString().padStart(2, '0'))
    }
  }
}
