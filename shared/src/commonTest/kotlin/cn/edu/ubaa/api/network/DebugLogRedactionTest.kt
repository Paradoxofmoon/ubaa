package cn.edu.ubaa.api.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DebugLogRedactionTest {
  // 与测试中一致的 iclass loginName（base64 编码的学号），用于断言日志里不出现该值。
  private val studentLoginName = "Rjc1QkJDMUMxNzVENkY0NkZCNzFDMEM5RjYwNzg4RDg="

  @AfterTest
  fun resetLogFlag() {
    platformLogEnabled = true
  }

  @Test
  fun `redactUrlForLog strips query and fragment`() {
    assertEquals(
        "https://iclass.buaa.edu.cn:8347/app/user/login.action",
        redactUrlForLog(
            "https://iclass.buaa.edu.cn:8347/app/user/login.action?phone=$studentLoginName&userLevel=1"
        ),
    )
    assertEquals(
        "https://sso.buaa.edu.cn/login",
        redactUrlForLog("https://sso.buaa.edu.cn/login?service=x&ticket=ST-123"),
    )
    assertEquals("https://host.example/path", redactUrlForLog("https://host.example/path#frag"))
    assertEquals("https://host.example/path", redactUrlForLog("https://host.example/path?a=1#frag"))
    assertEquals("https://host.example/path", redactUrlForLog("https://host.example/path"))
    assertNull(redactUrlForLog(null))
  }

  @Test
  fun `redactUrlsInLogText redacts every embedded url query and keeps the rest`() {
    val message =
        "REQUEST: https://iclass.buaa.edu.cn:8347/app/user/login.action?phone=$studentLoginName&userLevel=1\nMETHOD: Get"

    val redacted = redactUrlsInLogText(message)

    assertEquals(
        "REQUEST: https://iclass.buaa.edu.cn:8347/app/user/login.action?<redacted>\nMETHOD: Get",
        redacted,
    )
    assertFalse(redacted.contains(studentLoginName))
    assertFalse(redacted.contains("phone="))
    assertFalse(redacted.contains("userLevel="))
    assertTrue(redacted.contains("METHOD: Get"))
  }

  @Test
  fun `redactUrlsInLogText handles multiple urls and fragments`() {
    val redacted =
        redactUrlsInLogText(
            "one https://a.example/x?token=t1 two http://b.example/y?stuNo=22373333#frag end"
        )

    assertEquals(
        "one https://a.example/x?<redacted> two http://b.example/y?<redacted> end",
        redacted,
    )
  }

  @Test
  fun `redactUrlsInLogText leaves text without urls untouched`() {
    val text = "what? nothing here; user?name=keep; 200 OK"
    assertEquals(text, redactUrlsInLogText(text))
    assertEquals("", redactUrlsInLogText(""))
    assertEquals(
        "GET https://a.example/ok 200",
        redactUrlsInLogText("GET https://a.example/ok 200"),
    )
  }

  @Test
  fun `redactUrlsInLogText redacts urls inside exception messages`() {
    val redacted =
        redactUrlsInLogText(
            "java.net.SocketTimeoutException: timeout calling https://sso.buaa.edu.cn/login?service=https%3A%2F%2Fapp&ticket=ST-1"
        )

    assertTrue(redacted.contains("java.net.SocketTimeoutException: timeout calling"))
    assertTrue(redacted.contains("https://sso.buaa.edu.cn/login?<redacted>"))
    assertFalse(redacted.contains("ticket="))
    assertFalse(redacted.contains("ST-1"))
  }

  @Test
  fun `summarizeUrlForLog only logs scheme and length for data urls`() {
    val dataUrl = "data:image/png;base64," + "A".repeat(200)

    val summary = summarizeUrlForLog(dataUrl)

    assertTrue(summary.startsWith("scheme=data"), summary)
    assertTrue(summary.contains("len=${dataUrl.length}"), summary)
    assertFalse(summary.contains("AAAA"), "base64 payload must not be logged: $summary")
  }

  @Test
  fun `summarizeUrlForLog strips query and truncates long http urls`() {
    val summary =
        summarizeUrlForLog("https://zfw.buaa.edu.cn/login?captchaId=secret&token=$studentLoginName")

    assertFalse(summary.contains("captchaId"), summary)
    assertFalse(summary.contains(studentLoginName), summary)
    assertTrue(summary.startsWith("https://zfw.buaa.edu.cn/login"), summary)
    assertTrue(summary.contains("(len="), summary)

    val longSummary =
        summarizeUrlForLog("https://zfw.buaa.edu.cn/" + "p".repeat(200) + "?x=1", maxLength = 40)
    assertTrue(longSummary.endsWith("… (len=${"https://zfw.buaa.edu.cn/".length + 200 + 4})"))
    assertEquals("blank", summarizeUrlForLog("   "))
  }

  @Test
  fun `redacting logger uses HTTP tag and redacts query`() {
    val captured = mutableListOf<Pair<String, String>>()
    val logger = RedactingHttpLogger { tag, message -> captured += tag to message }

    logger.log(
        "REQUEST: https://iclass.buaa.edu.cn:8347/app/user/login.action?phone=$studentLoginName\nMETHOD: Get"
    )

    val (tag, message) = captured.single()
    assertEquals("HTTP", tag)
    assertFalse(message.contains(studentLoginName), message)
    assertFalse(message.contains("phone="), message)
    assertTrue(message.contains("METHOD: Get"), message)
  }

  @Test
  fun `redacting logger is silent when platform logging is disabled`() {
    platformLogEnabled = false
    val captured = mutableListOf<Pair<String, String>>()
    val logger = RedactingHttpLogger { tag, message -> captured += tag to message }

    logger.log(
        "REQUEST: https://iclass.buaa.edu.cn:8347/app/user/login.action?phone=$studentLoginName"
    )

    assertTrue(captured.isEmpty(), "release must not emit HTTP logs")
  }

  @Test
  fun `ktor info logging via redacting logger keeps method and status but drops query and headers`() =
      runTest {
        val captured = mutableListOf<Pair<String, String>>()
        val engine = MockEngine {
          respond(
              content = ByteReadChannel("""{"STATUS":0}"""),
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        val client =
            HttpClient(engine) {
              install(Logging) {
                logger = RedactingHttpLogger { tag, message -> captured += tag to message }
                level = LogLevel.INFO
              }
            }
        try {
          client.get("https://iclass.buaa.edu.cn:8347/app/user/login.action") {
            parameter("phone", studentLoginName)
            parameter("userLevel", "1")
            header("sessionId", "session-secret")
          }
        } finally {
          client.close()
        }

        val all = captured.joinToString("\n") { it.second }
        assertTrue(captured.isNotEmpty(), "INFO logging should emit something")
        assertTrue(captured.all { it.first == "HTTP" }, "all Ktor logs must use the HTTP tag: $all")
        assertTrue(
            all.contains("https://iclass.buaa.edu.cn:8347/app/user/login.action"),
            "request url without query should stay visible for debugging: $all",
        )
        assertTrue(all.contains("METHOD: GET"), "request method should stay visible: $all")
        assertTrue(all.contains("RESPONSE: 200 OK"), "response status should stay visible: $all")
        assertTrue(
            all.contains("FROM: https://iclass.buaa.edu.cn:8347/app/user/login.action?<redacted>"),
            "FROM url should also be redacted: $all",
        )
        assertFalse(all.contains(studentLoginName), "query value leaked: $all")
        assertFalse(all.contains("phone="), "query name leaked: $all")
        assertFalse(all.contains("userLevel="), "query name leaked: $all")
        assertFalse(all.contains("session-secret"), "header value leaked at INFO: $all")
      }
}
