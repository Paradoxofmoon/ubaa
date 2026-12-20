package cn.edu.ubaa.ui

import cn.edu.ubaa.api.feature.CardApi
import cn.edu.ubaa.api.feature.CardRechargeResult
import cn.edu.ubaa.ui.screens.card.CardViewModel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * 校园卡充值流程：点「立即充值」→ 下单成功 → 停在「选择支付方式」弹窗（payChannelPending）→ 选微信/支付宝才设置 pendingChannel；取消只清收银台、保留金额。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CardViewModelTest {
  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `begin recharge waits for channel choice then sets channel`() = runTest {
    setMainDispatcher(testScheduler)
    val api = FakeCardApi { Result.success(CardRechargeResult(cashierUrl = CASHIER)) }
    val viewModel = CardViewModel(api)

    viewModel.onAmountChange("50")
    viewModel.beginRecharge()
    advanceUntilIdle()

    var state = viewModel.state.value
    assertEquals(CASHIER, state.pendingCashierUrl)
    assertTrue(state.payChannelPending, "下单成功应停在「选择支付方式」弹窗，选完渠道才拉起收银台")
    assertNull(state.pendingChannel)
    assertFalse(state.isRecharging)
    assertNull(state.error)

    viewModel.choosePayChannel("ali")
    state = viewModel.state.value
    assertEquals("ali", state.pendingChannel)
    assertFalse(state.payChannelPending)
    assertEquals(CASHIER, state.pendingCashierUrl)

    // 取消本轮支付：收银台/渠道清空，金额保留可重新发起
    viewModel.dismissPayChannel()
    state = viewModel.state.value
    assertNull(state.pendingCashierUrl)
    assertNull(state.pendingChannel)
    assertFalse(state.payChannelPending)
    assertEquals("50", state.amount)
  }

  @Test
  fun `invalid amount does not create order`() = runTest {
    setMainDispatcher(testScheduler)
    var calls = 0
    val api = FakeCardApi {
      calls++
      Result.success(CardRechargeResult(cashierUrl = CASHIER))
    }
    val viewModel = CardViewModel(api)

    viewModel.onAmountChange("0")
    viewModel.beginRecharge()
    assertEquals("充值金额需在 1~90000 元之间", viewModel.state.value.error)
    assertEquals(0, calls)

    viewModel.onAmountChange("")
    viewModel.beginRecharge()
    assertEquals("请输入充值金额", viewModel.state.value.error)
    assertEquals(0, calls)
    assertNull(viewModel.state.value.pendingCashierUrl)
    assertFalse(viewModel.state.value.payChannelPending)
  }

  @Test
  fun `recharge failure surfaces error and does not open channel dialog`() = runTest {
    setMainDispatcher(testScheduler)
    val api = FakeCardApi { Result.failure(IllegalStateException("下单失败")) }
    val viewModel = CardViewModel(api)

    viewModel.onAmountChange("20")
    viewModel.beginRecharge()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("下单失败", state.error)
    assertFalse(state.isRecharging)
    assertNull(state.pendingCashierUrl)
    assertFalse(state.payChannelPending)
  }

  @Test
  fun `missing cashier url fails visibly instead of opening dialog`() = runTest {
    setMainDispatcher(testScheduler)
    val api = FakeCardApi { Result.success(CardRechargeResult(cashierUrl = "  ")) }
    val viewModel = CardViewModel(api)

    viewModel.onAmountChange("20")
    viewModel.beginRecharge()
    advanceUntilIdle()

    val state = viewModel.state.value
    assertEquals("未获取到收银台地址", state.error)
    assertNull(state.pendingCashierUrl)
    assertFalse(state.payChannelPending)
  }

  @Test
  fun `choose channel without cashier url is ignored`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = CardViewModel(FakeCardApi { error("should not request") })

    viewModel.choosePayChannel("ali")

    val state = viewModel.state.value
    assertNull(state.pendingChannel)
    assertFalse(state.payChannelPending)
  }

  private fun setMainDispatcher(scheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
  }

  private class FakeCardApi(
      private val onRecharge: suspend (String) -> Result<CardRechargeResult>,
  ) : CardApi() {
    override suspend fun beginRecharge(amount: String): Result<CardRechargeResult> =
        onRecharge(amount)
  }

  private companion object {
    const val CASHIER = "https://cashier.cc-pay.cn/cashier?id=tx-1"
  }
}
