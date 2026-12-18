package cn.edu.ubaa.api

import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.api.core.DefaultApiFactory
import cn.edu.ubaa.api.feature.SigninApi
import cn.edu.ubaa.api.local.LocalAuthSession
import cn.edu.ubaa.api.local.LocalAuthSessionStore
import cn.edu.ubaa.api.local.LocalCookieStore
import cn.edu.ubaa.api.local.LocalUpstreamClientProvider
import cn.edu.ubaa.api.local.normalizeAttendanceDate
import cn.edu.ubaa.api.local.normalizeAttendanceTime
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
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * 考勤查询（iClass 8347 App 接口）后端测试：
 * - 学期 / 课程 / 考勤明细的请求参数与响应解析（含字段类型容错、日期时间归一化、课程去重）
 * - `STATUS=2`（无数据）按空列表成功；未登录（无本地会话）返回 unauthenticated
 * - 业务/鉴权失败会作废 iClass 会话并重新登录一次后重试；仍失败返回失败
 * - 响应结构异常可见失败；取消异常透传
 *
 * 接口协议依据：8347 `get_base_school_year.action` / `get_myall_course.action` / `get_my_course_sign_detail.action`
 * （见手头逆向报告 §2.1-2.3 与开源实现交叉核对）。
 */
class LocalAttendanceApiBackendTest {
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
  fun `attendance terms courses and detail parse through iclass app api`() = runTest {
    val engine =
        MockEngine { request ->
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
                            "https://iclass.buaa.edu.cn:8346/?loginName=$LOGIN_NAME&type=jumpMyCenter#/MyCenter",
                        ),
                )
            request.url.port == 8347 &&
                request.url.encodedPath == "/app/user/login.action" -> {
              assertEquals(LOGIN_NAME, request.url.parameters["phone"])
              respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
            }
            request.url.port == 8347 &&
                request.url.encodedPath == "/app/course/get_base_school_year.action" -> {
              assertEquals("user-1", request.url.parameters["userId"])
              assertEquals("2", request.url.parameters["type"])
              assertEquals("session-1", request.headers["sessionId"])
              respondJson(
                  """
                  {
                    "STATUS": "0",
                    "result": [
                      {"code":"2026202701","name":"2026年秋季","yearStatus":"1","beginDate":"2026-09-07","endDate":"2027-01-17"},
                      {"code":"202520261","name":"2025年秋季","yearStatus":"0"}
                    ]
                  }
                  """
                      .trimIndent()
              )
            }
            request.url.port == 8347 &&
                request.url.encodedPath == "/app/choosecourse/get_myall_course.action" -> {
              assertEquals("1", request.url.parameters["user_type"])
              assertEquals("user-1", request.url.parameters["id"])
              assertEquals("2026202701", request.url.parameters["xq_code"])
              assertEquals("session-1", request.headers["sessionId"])
              respondJson(
                  """
                  {
                    "STATUS": "0",
                    "result": [
                      {"course_id":"97792","course_name":"软物质科学导论","teacher_name":"张三"},
                      {"course_id":"97792","course_name":"软物质科学导论","teacher_name":"张三"},
                      {"course_id":"","course_name":"脏数据"},
                      {"course_id":"96096","course_name":"","teacher_name":""}
                    ]
                  }
                  """
                      .trimIndent()
              )
            }
            request.url.port == 8347 &&
                request.url.encodedPath == "/app/my/get_my_course_sign_detail.action" -> {
              assertEquals("user-1", request.url.parameters["id"])
              assertEquals("97792", request.url.parameters["courseId"])
              assertEquals("session-1", request.url.parameters["sessionId"])
              assertEquals("session-1", request.headers["sessionId"])
              respondJson(
                  """
                  {
                    "STATUS": "0",
                    "result": [
                      {"courseSchedId":"cs-2","teachTime":"2026-12-18","classBeginTime":"2026-12-18 18:50:00","classEndTime":"2026-12-18 21:25:00","signStatus":"1"},
                      {"courseSchedId":"cs-1","teachTime":"20261211","classBeginTime":"8:00:00","classEndTime":"9:35","signStatus":0},
                      {"courseSchedId":"cs-0","teachTime":"2026-12-04 00:00:00","classBeginTime":"","classEndTime":"","signStatus":"2"}
                    ]
                  }
                  """
                      .trimIndent()
              )
            }
            else -> error("Unexpected url: ${request.url}")
          }
        }
    useMockUpstream(engine)

    val api = SigninApi()
    val terms = api.getAttendanceTerms()
    assertTrue(terms.isSuccess, terms.exceptionOrNull()?.message.orEmpty())
    val termList = terms.getOrThrow()
    assertEquals(listOf("2026202701", "202520261"), termList.map { it.code })
    assertEquals("2026年秋季", termList[0].name)
    assertTrue(termList[0].current)
    assertEquals("2026-09-07", termList[0].beginDate)
    assertEquals("2027-01-17", termList[0].endDate)
    assertEquals(false, termList[1].current)
    assertEquals("", termList[1].beginDate)

    val courses = api.getAttendanceCourses("2026202701")
    assertTrue(courses.isSuccess, courses.exceptionOrNull()?.message.orEmpty())
    val courseList = courses.getOrThrow()
    assertEquals(listOf("97792", "96096"), courseList.map { it.courseId }, "重复课程应去重、缺 id 的记录应丢弃")
    assertEquals("软物质科学导论", courseList[0].courseName)
    assertEquals("张三", courseList[0].teacherName)
    assertEquals("未知课程", courseList[1].courseName)

    val detail = api.getAttendanceDetail("97792")
    assertTrue(detail.isSuccess, detail.exceptionOrNull()?.message.orEmpty())
    val records = detail.getOrThrow()
    assertEquals(listOf("cs-2", "cs-1", "cs-0"), records.map { it.courseSchedId })
    assertEquals("2026-12-18", records[0].date)
    assertEquals("18:50", records[0].startTime)
    assertEquals("21:25", records[0].endTime)
    assertEquals("1", records[0].signStatus)
    // 无分隔符日期 / 未补零时间
    assertEquals("2026-12-11", records[1].date)
    assertEquals("08:00", records[1].startTime)
    assertEquals("09:35", records[1].endTime)
    assertEquals("0", records[1].signStatus)
    // 带时间的 teachTime 归一化；时间缺失保持空串；未知状态原样保留
    assertEquals("2026-12-04", records[2].date)
    assertEquals("", records[2].startTime)
    assertEquals("", records[2].endTime)
    assertEquals("2", records[2].signStatus)
  }

  @Test
  fun `attendance status 2 means empty data success`() = runTest {
    val engine =
        MockEngine { request ->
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
                            "https://iclass.buaa.edu.cn:8346/?loginName=$LOGIN_NAME&type=jumpMyCenter#/MyCenter",
                        ),
                )
            request.url.port == 8347 &&
                request.url.encodedPath == "/app/user/login.action" ->
                respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
            request.url.encodedPath == "/app/course/get_base_school_year.action" ->
                respondJson("""{"STATUS":"2"}""")
            request.url.encodedPath == "/app/choosecourse/get_myall_course.action" ->
                respondJson("""{"STATUS":"2"}""")
            request.url.encodedPath == "/app/my/get_my_course_sign_detail.action" ->
                respondJson("""{"STATUS":"2"}""")
            else -> error("Unexpected url: ${request.url}")
          }
        }
    useMockUpstream(engine)

    val api = SigninApi()
    assertTrue(api.getAttendanceTerms().getOrThrow().isEmpty())
    assertTrue(api.getAttendanceCourses("2026202701").getOrThrow().isEmpty())
    assertTrue(api.getAttendanceDetail("97792").getOrThrow().isEmpty())
  }

  @Test
  fun `attendance re-login once and retry on auth failure`() = runTest {
    var loginCalls = 0
    var termsCalls = 0
    val engine =
        MockEngine { request ->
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
                            "https://iclass.buaa.edu.cn:8346/?loginName=$LOGIN_NAME&type=jumpMyCenter#/MyCenter",
                        ),
                )
            request.url.port == 8347 &&
                request.url.encodedPath == "/app/user/login.action" -> {
              loginCalls++
              respondJson(
                  """{"STATUS":0,"result":{"id":"user-1","sessionId":"session-$loginCalls"}}"""
              )
            }
            request.url.encodedPath == "/app/course/get_base_school_year.action" -> {
              termsCalls++
              val session = request.headers["sessionId"]
              if (session == "session-1") {
                respondJson("""{"STATUS":"1","ERRCODE":"110","ERRMSG":"用户未登录"}""")
              } else {
                respondJson(
                    """{"STATUS":"0","result":[{"code":"2026202701","name":"2026年秋季","yearStatus":"1"}]}"""
                )
              }
            }
            else -> error("Unexpected url: ${request.url}")
          }
        }
    useMockUpstream(engine)

    val result = SigninApi().getAttendanceTerms()
    assertTrue(result.isSuccess, result.exceptionOrNull()?.message.orEmpty())
    assertEquals(listOf("2026202701"), result.getOrThrow().map { it.code })
    assertEquals(2, loginCalls, "鉴权失败后应作废会话并重新登录一次")
    assertEquals(2, termsCalls, "应重试一次（新 session）")
  }

  @Test
  fun `attendance malformed result fails visibly`() = runTest {
    val engine =
        MockEngine { request ->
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
                            "https://iclass.buaa.edu.cn:8346/?loginName=$LOGIN_NAME&type=jumpMyCenter#/MyCenter",
                        ),
                )
            request.url.port == 8347 &&
                request.url.encodedPath == "/app/user/login.action" ->
                respondJson("""{"STATUS":0,"result":{"id":"user-1","sessionId":"session-1"}}""")
            request.url.encodedPath == "/app/course/get_base_school_year.action" ->
                respondJson("""{"STATUS":"0","result":"oops"}""")
            else -> error("Unexpected url: ${request.url}")
          }
        }
    useMockUpstream(engine)

    val result = SigninApi().getAttendanceTerms()
    assertTrue(result.isFailure)
    val error = result.exceptionOrNull()
    assertIs<ApiCallException>(error)
    assertEquals("attendance_parse_failed", error.code)
  }

  @Test
  fun `attendance without local auth session returns unauthenticated`() = runTest {
    LocalAuthSessionStore.clear()
    val engine = MockEngine { error("should not request: ${it.url}") }
    useMockUpstream(engine)

    val result = SigninApi().getAttendanceTerms()
    assertTrue(result.isFailure)
    val error = result.exceptionOrNull()
    assertIs<ApiCallException>(error)
    assertEquals("unauthenticated", error.code)
  }

  @Test
  fun `attendance date and time normalization tolerates loose upstream formats`() {
    assertEquals("2026-12-18", normalizeAttendanceDate("2026-12-18"))
    assertEquals("2026-12-18", normalizeAttendanceDate("20261218"))
    assertEquals("2026-12-08", normalizeAttendanceDate("2026/12/8"))
    assertEquals("2026-12-18", normalizeAttendanceDate("2026-12-18 00:00:00"))
    assertEquals("", normalizeAttendanceDate(""))
    assertEquals("未知日期", normalizeAttendanceDate("未知日期"))

    assertEquals("18:50", normalizeAttendanceTime("18:50"))
    assertEquals("09:05", normalizeAttendanceTime("9:5"))
    assertEquals("18:50", normalizeAttendanceTime("18:50:00"))
    assertEquals("18:50", normalizeAttendanceTime("2026-12-18 18:50:00"))
    assertEquals("", normalizeAttendanceTime(""))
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

  private companion object {
    const val LOGIN_NAME = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="
  }
}
