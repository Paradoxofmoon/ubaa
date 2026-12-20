package cn.edu.ubaa.api

import cn.edu.ubaa.api.local.IclassScanSignin
import cn.edu.ubaa.api.local.IclassWecomException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 企微链路的错误分类（`IclassWecomException.userMessage()`）与 classify 的兜底。 */
class IclassWecomErrorTest {
  @Test
  fun `each stage maps to a distinct user message`() {
    val messages =
        IclassWecomException.Stage.entries.map {
          IclassWecomException(it, "detail").userMessage()
        }
    assertEquals(messages.size, messages.toSet().size, "四个阶段的用户提示不应相同: $messages")
    messages.forEach { assertTrue(it.isNotBlank(), "提示不能为空") }
  }

  @Test
  fun `classify keeps a wecom exception as is`() {
    val original = IclassWecomException(IclassWecomException.Stage.LOGIN, "bad password")
    val classified = IclassScanSignin.classify(original)
    assertEquals(original, classified)
  }

  @Test
  fun `classify wraps unknown exception as config stage with detail`() {
    val classified = IclassScanSignin.classify(RuntimeException("connect timeout"))
    assertEquals(IclassWecomException.Stage.CONFIG, classified.stage)
    assertTrue(classified.detail.contains("connect timeout"))
    assertTrue(classified.userMessage().isNotBlank())
  }
}
