package cn.edu.ubaa.ui.common.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 支付唤起状态机。
 *
 * 重点钉住两条业务硬约束：
 * 1. 「再试一次」必须**重放同一笔订单的 scheme**，不能触发任何重新下单/重新加载收银台的路径 （cc-pay 旧订单未关闭时开新单会失败）；
 * 2. 收银台 WebView 被清理后（cashierUrl 变 null）状态仍保留，否则用户看到「微信没开」时已无路可走。
 */
class PayLaunchStateTest {

  private val opened = mutableListOf<String>()
  private val state = PayLaunchState { opened.add(it) }

  @Test
  fun `初始为空闲，不产生提示`() {
    assertEquals(PayLaunchPhase.Idle, state.phase)
    assertNull(state.notice("wx"))
    assertNull(state.lastScheme)
  }

  @Test
  fun `开始新一轮支付进入正在拉起`() {
    state.start()

    assertEquals(PayLaunchPhase.Launching, state.phase)
    assertEquals(NoticeKind.Info, state.notice("wx")?.kind)
  }

  @Test
  fun `捕获 scheme 后进入已唤起并提示可重试`() {
    state.start()
    state.onSchemeTriggered("weixin://wap/pay?prepayid%3Dabc")

    assertEquals(PayLaunchPhase.Launched, state.phase)
    assertEquals("weixin://wap/pay?prepayid%3Dabc", state.lastScheme)
    assertEquals("没反应？再试一次", state.notice("wx")?.actionLabel)
  }

  @Test
  fun `重试重放同一个 scheme 而不是开新单`() {
    state.start()
    state.onSchemeTriggered("weixin://wap/pay?prepayid%3Dabc")

    state.retry()
    state.retry()

    assertEquals(
        listOf("weixin://wap/pay?prepayid%3Dabc", "weixin://wap/pay?prepayid%3Dabc"),
        opened,
        "两次重试都必须复用同一笔订单的 scheme",
    )
    assertEquals(PayLaunchPhase.Launched, state.phase)
  }

  @Test
  fun `没有捕获到 scheme 时重试不发任何唤起`() {
    state.start()

    state.retry()

    assertTrue(opened.isEmpty())
    assertEquals(PayLaunchPhase.Launching, state.phase)
  }

  @Test
  fun `唤起失败时重试降级为失败态`() {
    val failing = PayLaunchState { false }
    failing.start()
    failing.onSchemeTriggered("weixin://wap/pay?prepayid%3Dabc")

    failing.retry()

    assertEquals(PayLaunchPhase.Failed, failing.phase)
  }

  @Test
  fun `收银台落登录页直接进入失败态`() {
    state.start()
    state.onLoginRequired()

    assertEquals(PayLaunchPhase.Failed, state.phase)
    assertTrue(state.loginRequired)
  }

  @Test
  fun `收银台 WebView 清理后状态与 scheme 仍保留`() {
    state.start()
    state.onSchemeTriggered("weixin://wap/pay?prepayid%3Dabc")

    // 模拟 onConsumed 之后 cashierUrl 变 null：rememberPayLaunch 不会调用 start()，
    // 因此这里不做任何重置，状态必须原样保留。
    assertFalse(opened.isNotEmpty())

    state.retry()
    assertEquals(listOf("weixin://wap/pay?prepayid%3Dabc"), opened)
  }

  @Test
  fun `重置后回到空闲并清掉旧 scheme`() {
    state.start()
    state.onSchemeTriggered("weixin://wap/pay?prepayid%3Dabc")

    state.reset()

    assertEquals(PayLaunchPhase.Idle, state.phase)
    assertNull(state.lastScheme)
    assertNull(state.notice("wx"))
  }

  @Test
  fun `兜底超时只把正在拉起降级为失败`() {
    state.start()
    state.onTimeout()

    assertEquals(PayLaunchPhase.Failed, state.phase)
    assertFalse(state.canRetry, "没捕获到 scheme 时没有可重放的订单")

    // 已唤起后超时不能把状态改回失败（用户可能正在支付 App 里操作）
    val launched = PayLaunchState { true }
    launched.start()
    launched.onSchemeTriggered("weixin://wap/pay?prepayid%3Dabc")
    launched.onTimeout()
    assertEquals(PayLaunchPhase.Launched, launched.phase)
  }

  @Test
  fun `自动重拉达上限进入失败态但仍保留再试一次`() {
    state.start()
    state.onSchemeTriggered("weixin://wap/pay?prepayid%3Dabc")
    state.onDiagnose("自动重试已达上限，可点「再试一次」重放同一笔订单")

    assertEquals(PayLaunchPhase.Failed, state.phase)
    assertTrue(state.canRetry)
    val notice = state.notice("wx")!!
    assertEquals(NoticeKind.Error, notice.kind)
    assertEquals("再试一次", notice.actionLabel)
    assertTrue(notice.text.contains("再试一次"))

    state.retry()
    assertEquals(listOf("weixin://wap/pay?prepayid%3Dabc"), opened, "重试仍复用同一笔订单")
  }

  @Test
  fun `收银台落登录页后不可重试`() {
    state.start()
    state.onSchemeTriggered("weixin://wap/pay?prepayid%3Dabc")
    state.onLoginRequired()

    assertFalse(state.canRetry)
    assertEquals("知道了", state.notice("wx")?.actionLabel)
  }

  @Test
  fun `没有 scheme 的失败只给知道了`() {
    state.start()
    state.onDiagnose("页面加载失败: -2 tcp")

    assertEquals(PayLaunchPhase.Failed, state.phase)
    assertFalse(state.canRetry)
    assertEquals("知道了", state.notice("wx")?.actionLabel)
  }

  @Test
  fun `记住本轮渠道，收银台清理后提示条仍显示正确的支付 App`() {
    val ali = PayLaunchState { true }
    ali.start("ali")
    ali.onSchemeTriggered("alipays://platformapi/startapp?appId=20000067")

    assertEquals("ali", ali.channel)
    // 收银台被清理后页面上的 pendingChannel 会被重置为 "wx"/null，调用方不再传 channel
    val notice = ali.notice()!!
    assertTrue(notice.text.contains("支付宝"), "支付宝订单不能显示成微信：${notice.text}")
    assertFalse(notice.text.contains("微信"))

    // 显式参数仍然优先（兼容旧调用方）
    assertTrue(ali.notice("wx")!!.text.contains("微信"))

    ali.reset()
    assertNull(ali.channel)
    assertNull(ali.notice())
  }

  @Test
  fun `自动重拉达上限的失败文案使用记住的渠道`() {
    val ali = PayLaunchState { true }
    ali.start("ali")
    ali.onSchemeTriggered("alipays://platformapi/startapp?appId=20000067")
    ali.onDiagnose("自动重试已达上限，可点「再试一次」重放同一笔订单")

    val notice = ali.notice()!!
    assertEquals("再试一次", notice.actionLabel)
    assertTrue(notice.text.contains("没能打开支付宝"), notice.text)
    assertFalse(notice.text.contains("没能打开微信"), notice.text)
  }

  @Test
  fun `开始新一轮支付会更新记住的渠道`() {
    val fresh = PayLaunchState { true }
    fresh.start("wx")
    assertTrue(fresh.notice()!!.text.contains("正在拉起微信"))

    fresh.start("ali")
    assertTrue(fresh.notice()!!.text.contains("正在拉起支付宝"))
  }
}
