package cn.edu.ubaa.ui.screens.bykc

import kotlin.test.Test
import kotlin.test.assertEquals

class BykcTextFormatTest {

  @Test
  fun `blank description becomes empty text`() {
    assertEquals("", bykcDescriptionToPlainText(""))
    assertEquals("", bykcDescriptionToPlainText("   \n\t "))
  }

  @Test
  fun `line breaks and paragraphs are preserved`() {
    assertEquals(
        "第一行\n第二行\n\n第三段",
        bykcDescriptionToPlainText("第一行<br/>第二行<p>第三段</p>"),
    )
  }

  @Test
  fun `tags are stripped and common entities decoded`() {
    assertEquals(
        "A & B < C \"D\" 'E' 空格",
        bykcDescriptionToPlainText(
            "<div class=\"x\">A &amp; B &lt; C &quot;D&quot; &#39;E&#39;&nbsp;空格</div>"
        ),
    )
  }

  @Test
  fun `double escaped entities decode only once`() {
    assertEquals("&lt;b&gt;", bykcDescriptionToPlainText("&amp;lt;b&amp;gt;"))
  }

  @Test
  fun `consecutive blank lines collapse and surrounding whitespace is trimmed`() {
    assertEquals("一\n\n二", bykcDescriptionToPlainText("  一<br><br><br><br>二  "))
  }

  @Test
  fun `plain text without markup is unchanged`() {
    assertEquals("课程简介 1+1=2", bykcDescriptionToPlainText("课程简介 1+1=2"))
  }
}
