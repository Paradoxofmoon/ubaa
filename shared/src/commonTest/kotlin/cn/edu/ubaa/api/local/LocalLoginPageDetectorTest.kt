package cn.edu.ubaa.api.local

import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 登录页 / 会话失效判定的规格测试：宽严两档的差别必须被钉住，否则各接口的失败形态会漂移。 */
class LocalLoginPageDetectorTest {

  private val casLoginHtml =
      """
      <!DOCTYPE html>
      <html><body>
        <form id="pwdFromId" method="post">
        <input name="execution" value="e1s1"/>
          <input name="username"/>
        </form>
      </body></html>
      """
          .trimIndent()

  @Test
  fun `CAS 登录页同时满足宽严两档`() {
    assertTrue(LocalLoginPageDetector.looksLikeHtml(casLoginHtml))
    assertTrue(LocalLoginPageDetector.hasLoginMarker(casLoginHtml))
    assertTrue(LocalLoginPageDetector.isLoginPage(casLoginHtml))
    assertTrue(LocalLoginPageDetector.isLoginPageStrict(casLoginHtml))
  }

  @Test
  fun `普通 HTML 页面只满足宽判定`() {
    val body = "<!DOCTYPE html><html><body>维护中</body></html>"

    assertTrue(LocalLoginPageDetector.isLoginPage(body))
    assertFalse(LocalLoginPageDetector.isLoginPageStrict(body))
  }

  @Test
  fun `JSON 里出现统一身份认证字样只满足宽判定`() {
    val body = """{"message":"统一身份认证失败"}"""

    assertTrue(LocalLoginPageDetector.isLoginPage(body))
    assertFalse(LocalLoginPageDetector.isLoginPageStrict(body))
    assertTrue(LocalLoginPageDetector.hasLoginMarker(body))
  }

  @Test
  fun `纯 JSON 不算登录页`() {
    val body = """{"code":0,"data":{"name":"张三"}}"""

    assertFalse(LocalLoginPageDetector.isLoginPage(body))
    assertFalse(LocalLoginPageDetector.isLoginPageStrict(body))
    assertFalse(LocalLoginPageDetector.hasLoginMarker(body))
  }

  @Test
  fun `正文里出现 html 字样不算 HTML 文档`() {
    val body = """{"note":"请勿修改 <html> 标签"}"""

    assertFalse(LocalLoginPageDetector.looksLikeHtml(body))
  }

  @Test
  fun `401 直接判会话失效`() {
    assertTrue(
        LocalLoginPageDetector.isSessionExpired(
            status = HttpStatusCode.Unauthorized,
            finalUrl = "https://bykc.buaa.edu.cn/sscv/courses",
            body = """{"code":0}""",
        )
    )
  }

  @Test
  fun `落到 SSO 域直接判会话失效`() {
    assertTrue(
        LocalLoginPageDetector.isSessionExpired(
            status = HttpStatusCode.OK,
            finalUrl = "https://sso.buaa.edu.cn/login?service=x",
            body = "",
        )
    )
  }

  @Test
  fun `严判定下普通页面不算会话失效`() {
    assertEquals(
        false,
        LocalLoginPageDetector.isSessionExpired(
            status = HttpStatusCode.OK,
            finalUrl = "https://bykc.buaa.edu.cn/sscv/courses",
            body = "<!DOCTYPE html><html><body>课表</body></html>",
            strict = true,
        ),
    )
  }

  @Test
  fun `宽判定下普通页面也不算会话失效`() {
    assertFalse(
        LocalLoginPageDetector.isSessionExpired(
            status = HttpStatusCode.OK,
            finalUrl = "https://pass.cc-pay.cn/api/campus_card/balance",
            body = """{"success":true}""",
        )
    )
  }
}
