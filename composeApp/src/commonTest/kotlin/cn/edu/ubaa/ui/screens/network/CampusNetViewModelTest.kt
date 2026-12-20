package cn.edu.ubaa.ui.screens.network

import cn.edu.ubaa.api.feature.ZfwApi
import cn.edu.ubaa.api.feature.ZfwApiBackend
import cn.edu.ubaa.api.feature.ZfwLoginResult
import cn.edu.ubaa.api.feature.ZfwPayPageData
import cn.edu.ubaa.api.feature.ZfwPayResult
import cn.edu.ubaa.api.storage.CredentialStore
import cn.edu.ubaa.model.dto.TrafficData
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * 「校园网」合并页的 ViewModel 测试：登录 → 流量 → 充值这条主链路，以及各失败分支。
 *
 * 之前这个页面没有测试（合并前的两个旧 ViewModel 也没有），改登录/充值流程时只能靠真机点。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CampusNetViewModelTest {

  private val dispatcher = StandardTestDispatcher()
  private lateinit var backend: FakeZfwBackend

  @BeforeTest
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    CredentialStore.clear()
    backend = FakeZfwBackend()
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun viewModel() = CampusNetViewModel(ZfwApi { backend })

  private fun CampusNetViewModel.fillLoginForm() {
    onUsernameChange("22373333")
    onPasswordChange("secret")
    onCaptchaChange("1234")
  }

  @Test
  fun `进入页面先加载验证码且处于未登录状态`() =
      runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.isLoggedIn)
        assertNotNull(state.captchaImageBase64)
        assertFalse(state.isLoggingIn)
        assertEquals(null, state.error)
      }

  @Test
  fun `登录成功后同屏加载流量与充值信息`() =
      runTest(dispatcher) {
        backend.traffic =
            Result.success(
                TrafficData(
                    freeTrafficTotal = 20.0,
                    freeTrafficRemaining = 8.5,
                    usedTraffic = 11.5,
                    settleDate = "2026-12-01",
                )
            )
        val vm = viewModel()
        advanceUntilIdle()

        vm.fillLoginForm()
        vm.login()
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.isLoggedIn)
        assertEquals(8.5, state.traffic.data?.freeTrafficRemaining)
        assertEquals("2026-12-01", state.traffic.data?.settleDate)
        assertEquals("20250101", state.cardNo)
        assertNotNull(state.payCaptchaImageBase64)
      }

  @Test
  fun `需要短信验证时不进入已登录状态`() =
      runTest(dispatcher) {
        backend.loginResult = ZfwLoginResult.NeedSms("请输入短信验证码", 60)
        val vm = viewModel()
        advanceUntilIdle()

        vm.fillLoginForm()
        vm.login()
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.isLoggedIn)
        assertTrue(state.needsSms)
        assertEquals(60, state.smsRemainSeconds)
      }

  @Test
  fun `流量加载失败不影响登录态并给出错误`() =
      runTest(dispatcher) {
        backend.traffic = Result.failure(IllegalStateException("网络不可用"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.fillLoginForm()
        vm.login()
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(state.isLoggedIn)
        assertEquals("网络不可用", state.traffic.error)
      }

  @Test
  fun `充值金额非法时不提交`() =
      runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.fillLoginForm()
        vm.login()
        advanceUntilIdle()

        vm.onAmountChange("0")
        vm.onPayCaptchaChange("abcd")
        vm.submitPay()
        advanceUntilIdle()

        assertTrue(vm.state.value.error.orEmpty().contains("金额"))
        assertEquals(0, backend.submitCount)
      }

  @Test
  fun `提交成功把收银台地址交给隐藏 WebView`() =
      runTest(dispatcher) {
        backend.payResult = ZfwPayResult.Success("https://cashier.cc-pay.cn/cashier?id=1", null)
        val vm = viewModel()
        advanceUntilIdle()
        vm.fillLoginForm()
        vm.login()
        advanceUntilIdle()

        vm.onAmountChange("10")
        vm.onPayCaptchaChange("abcd")
        vm.submitPay()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals("https://cashier.cc-pay.cn/cashier?id=1", state.pendingCashierUrl)
        assertTrue(state.payChannelPending)
        assertEquals(1, backend.submitCount)
      }

  @Test
  fun `选完渠道才允许拉起收银台，取消后清理待支付状态`() =
      runTest(dispatcher) {
        backend.payResult = ZfwPayResult.Success("https://cashier.cc-pay.cn/cashier?id=1", null)
        val vm = viewModel()
        advanceUntilIdle()
        vm.fillLoginForm()
        vm.login()
        advanceUntilIdle()

        vm.onAmountChange("10")
        vm.onPayCaptchaChange("abcd")
        vm.submitPay()
        advanceUntilIdle()
        assertTrue(vm.state.value.payChannelPending)

        vm.choosePayChannel("ali")
        val chosen = vm.state.value
        assertEquals("ali", chosen.pendingChannel)
        assertFalse(chosen.payChannelPending)
        assertEquals("https://cashier.cc-pay.cn/cashier?id=1", chosen.pendingCashierUrl)

        vm.clearPendingPay()
        val cleared = vm.state.value
        assertNull(cleared.pendingCashierUrl)
        assertFalse(cleared.payChannelPending)
        assertFalse(cleared.ccpayReady, "清掉收银台时 cc-pay 预热标记也要复位")
        assertEquals("wx", cleared.pendingChannel)
      }

  @Test
  fun `退出登录回到未登录态并保留已保存的账号`() =
      runTest(dispatcher) {
        CredentialStore.saveCredentials("22373333", "secret")
        val vm = viewModel()
        advanceUntilIdle()
        vm.fillLoginForm()
        vm.login()
        advanceUntilIdle()
        assertTrue(vm.state.value.isLoggedIn)

        vm.logout()
        advanceUntilIdle()

        val state = vm.state.value
        assertFalse(state.isLoggedIn)
        assertEquals("22373333", state.username)
      }

  private class FakeZfwBackend : ZfwApiBackend {
    var loginResult: ZfwLoginResult = ZfwLoginResult.Success()
    var traffic: Result<TrafficData> = Result.success(TrafficData())
    var payResult: ZfwPayResult = ZfwPayResult.Success("https://cashier", null)
    var submitCount = 0

    override suspend fun fetchCaptcha(): Pair<ByteArray, String> = ByteArray(4) to "captcha-id"

    override suspend fun login(
        username: String,
        password: String,
        captcha: String,
        smsCode: String?,
    ): Result<ZfwLoginResult> = Result.success(loginResult)

    override suspend fun getTraffic(): Result<TrafficData> = traffic

    override suspend fun fetchPayPage(): Result<ZfwPayPageData> =
        Result.success(
            ZfwPayPageData(
                cardNo = "20250101",
                productId = "1",
                csrfParam = "_csrf",
                csrfToken = "t",
            )
        )

    override suspend fun fetchPayCaptcha(): Result<ByteArray> = Result.success(ByteArray(4))

    override suspend fun submitPay(
        amount: String,
        captcha: String,
        payPageData: ZfwPayPageData,
    ): Result<ZfwPayResult> {
      submitCount++
      return Result.success(payResult)
    }
  }
}
