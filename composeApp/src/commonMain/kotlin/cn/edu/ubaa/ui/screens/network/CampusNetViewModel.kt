package cn.edu.ubaa.ui.screens.network

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.ZfwApi
import cn.edu.ubaa.api.feature.ZfwLoginResult
import cn.edu.ubaa.api.feature.ZfwPayPageData
import cn.edu.ubaa.api.feature.ZfwPayResult
import cn.edu.ubaa.api.local.ensureCcpaySession
import cn.edu.ubaa.api.storage.CredentialStore
import cn.edu.ubaa.model.dto.TrafficData
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 「校园网」一个页面搞定：先登录深澜自助服务门户，登录后同屏显示剩余流量并支持充值。
 *
 * 之前是「校园网（查流量）」+「校园网充值」两个入口、两个 ViewModel：查流量时没登录还要跳去充值页登录， 用户得在两个页面之间来回。现在登录态只存在于这个 ViewModel
 * 里，流量与充值共用同一份会话。
 */
data class CampusNetUiState(
    // ---- 登录 ----
    val username: String = "",
    val password: String = "",
    val captcha: String = "",
    val captchaImageBase64: String? = null,
    val isLoadingCaptcha: Boolean = false,
    val isLoggingIn: Boolean = false,
    val needsSms: Boolean = false,
    val smsCode: String = "",
    val smsMessage: String? = null,
    val smsRemainSeconds: Int? = null,
    val isLoggedIn: Boolean = false,
    // ---- 流量 ----
    val traffic: TrafficData = TrafficData(),
    val isTrafficLoading: Boolean = false,
    val isTrafficRefreshing: Boolean = false,
    val trafficError: String? = null,
    // ---- 充值 ----
    val cardNo: String = "",
    val amount: String = "",
    val payCaptcha: String = "",
    val payCaptchaImageBase64: String? = null,
    val isLoadingPayCaptcha: Boolean = false,
    val isSubmittingPay: Boolean = false,
    val pendingCashierUrl: String? = null,
    val pendingChannel: String = "wx",
    val payChannelPending: Boolean = false,
    // ---- 通用 ----
    val error: String? = null,
    val notice: String? = null,
)

/** 校园网（流量查询 + 充值）统一 ViewModel，数据源都是 zfw.buaa.edu.cn 的同一个登录态。 */
class CampusNetViewModel(
    private val zfwApi: ZfwApi = ZfwApi(),
) : ViewModel() {
  private val _state = MutableStateFlow(CampusNetUiState())
  val state: StateFlow<CampusNetUiState> = _state.asStateFlow()

  private var payPageData: ZfwPayPageData? = null

  init {
    _state.value =
        _state.value.copy(
            username = CredentialStore.getUsername().orEmpty(),
            password = CredentialStore.getPassword().orEmpty(),
        )
    loadCaptcha()
  }

  // ===== 登录 =====

  fun onUsernameChange(value: String) {
    _state.value = _state.value.copy(username = value)
  }

  fun onPasswordChange(value: String) {
    _state.value = _state.value.copy(password = value)
  }

  fun onCaptchaChange(value: String) {
    _state.value = _state.value.copy(captcha = value)
  }

  fun onSmsCodeChange(value: String) {
    _state.value = _state.value.copy(smsCode = value)
  }

  fun refreshCaptcha() = loadCaptcha()

  fun login() = performLogin()

  fun submitSms() {
    val current = _state.value
    if (current.smsCode.isBlank()) {
      _state.value = current.copy(error = "请输入短信验证码")
      return
    }
    performLogin(current.smsCode)
  }

  /** 退出登录：清掉本地登录态，回到登录表单（深澜的会话在服务端，本地放弃即可）。 */
  fun logout() {
    payPageData = null
    _state.value =
        CampusNetUiState(
            username = CredentialStore.getUsername().orEmpty(),
            password = CredentialStore.getPassword().orEmpty(),
            captchaImageBase64 = _state.value.captchaImageBase64,
        )
    loadCaptcha()
  }

  private fun performLogin(smsCode: String? = null) {
    val current = _state.value
    if (current.username.isBlank() || current.password.isBlank()) {
      _state.value = current.copy(error = "请输入账号和密码")
      return
    }
    if (current.captcha.isBlank()) {
      _state.value = current.copy(error = "请输入验证码")
      return
    }

    _state.value =
        current.copy(
            isLoggingIn = true,
            error = null,
            needsSms = false,
            smsMessage = null,
            smsRemainSeconds = null,
        )

    viewModelScope.launch {
      zfwApi
          .login(
              username = current.username,
              password = current.password,
              captcha = current.captcha,
              smsCode = smsCode,
          )
          .onSuccess { result ->
            when (result) {
              is ZfwLoginResult.Success -> {
                _state.value =
                    _state.value.copy(
                        isLoggingIn = false,
                        isLoggedIn = true,
                        error = null,
                        notice = "登录成功",
                    )
                loadPayPage()
                loadTraffic()
              }
              is ZfwLoginResult.NeedSms -> {
                _state.value =
                    _state.value.copy(
                        isLoggingIn = false,
                        needsSms = true,
                        smsMessage = result.message,
                        smsRemainSeconds = result.remainSeconds,
                        error = null,
                    )
              }
            }
          }
          .onFailure { error ->
            _state.value =
                _state.value.copy(
                    isLoggingIn = false,
                    error = error.message ?: "登录失败，请稍后重试",
                )
          }
    }
  }

  @OptIn(ExperimentalEncodingApi::class)
  private fun loadCaptcha() {
    _state.value = _state.value.copy(isLoadingCaptcha = true)
    viewModelScope.launch {
      runCatching { zfwApi.fetchCaptcha() }
          .onSuccess { (bytes, _) ->
            _state.value =
                _state.value.copy(
                    isLoadingCaptcha = false,
                    captchaImageBase64 = Base64.encode(bytes),
                    captcha = "",
                )
          }
          .onFailure { error ->
            _state.value =
                _state.value.copy(
                    isLoadingCaptcha = false,
                    error = error.message ?: "验证码加载失败",
                )
          }
    }
  }

  // ===== 流量 =====

  fun refreshTraffic() = loadTraffic()

  private fun loadTraffic() {
    if (!_state.value.isLoggedIn) return
    val hasData = _state.value.traffic.hasAnyData()
    _state.value =
        _state.value.copy(
            isTrafficLoading = !hasData,
            isTrafficRefreshing = hasData,
            trafficError = null,
        )
    viewModelScope.launch {
      zfwApi
          .getTraffic()
          .onSuccess { data ->
            _state.value =
                _state.value.copy(
                    isTrafficLoading = false,
                    isTrafficRefreshing = false,
                    traffic = data,
                    trafficError = null,
                )
          }
          .onFailure { error ->
            _state.value =
                _state.value.copy(
                    isTrafficLoading = false,
                    isTrafficRefreshing = false,
                    trafficError = error.message ?: "流量加载失败",
                )
          }
    }
  }

  // ===== 充值 =====

  fun onAmountChange(value: String) {
    _state.value = _state.value.copy(amount = value)
  }

  fun onPayCaptchaChange(value: String) {
    _state.value = _state.value.copy(payCaptcha = value)
  }

  fun refreshPayCaptcha() = loadPayCaptcha()

  private fun loadPayPage() {
    viewModelScope.launch {
      zfwApi
          .fetchPayPage()
          .onSuccess { pageData ->
            payPageData = pageData
            _state.value = _state.value.copy(cardNo = pageData.cardNo)
            loadPayCaptcha()
          }
          .onFailure { error ->
            _state.value = _state.value.copy(error = error.message ?: "加载充值信息失败")
          }
    }
  }

  @OptIn(ExperimentalEncodingApi::class)
  private fun loadPayCaptcha() {
    _state.value = _state.value.copy(isLoadingPayCaptcha = true)
    viewModelScope.launch {
      zfwApi
          .fetchPayCaptcha()
          .onSuccess { bytes ->
            _state.value =
                _state.value.copy(
                    isLoadingPayCaptcha = false,
                    payCaptchaImageBase64 = Base64.encode(bytes),
                    payCaptcha = "",
                )
          }
          .onFailure { error ->
            _state.value =
                _state.value.copy(
                    isLoadingPayCaptcha = false,
                    error = error.message ?: "缴费验证码加载失败",
                )
          }
    }
  }

  /** 提交充值；成功后把收银台地址交给隐藏 WebView 唤起支付 App。 */
  fun submitPay() {
    val current = _state.value
    val pageData = payPageData
    if (pageData == null) {
      _state.value = current.copy(error = "充值信息未加载，请重新登录")
      return
    }
    if (current.amount.isBlank()) {
      _state.value = current.copy(error = "请输入充值金额")
      return
    }
    val amountValue = current.amount.toDoubleOrNull()
    if (amountValue == null || amountValue <= 0) {
      _state.value = current.copy(error = "金额必须是大于 0 的数字")
      return
    }
    if (current.payCaptcha.isBlank()) {
      _state.value = current.copy(error = "请输入充值验证码")
      return
    }

    _state.value = current.copy(isSubmittingPay = true, error = null)
    viewModelScope.launch {
      zfwApi
          .submitPay(amount = current.amount, captcha = current.payCaptcha, payPageData = pageData)
          .onSuccess { result ->
            when (result) {
              is ZfwPayResult.Success -> {
                val cashierUrl = result.cashierUrl.takeIf { it.isNotBlank() }
                _state.value =
                    _state.value.copy(
                        isSubmittingPay = false,
                        pendingCashierUrl = cashierUrl,
                        payChannelPending = cashierUrl != null,
                        notice = if (cashierUrl != null) null else "充值已提交",
                        error = null,
                    )
                if (cashierUrl != null) {
                  viewModelScope.launch {
                    runCatching { withTimeout(15_000) { ensureCcpaySession() } }
                  }
                }
              }
              is ZfwPayResult.Failure -> {
                _state.value = _state.value.copy(isSubmittingPay = false, error = result.message)
                loadPayCaptcha()
              }
            }
          }
          .onFailure { error ->
            _state.value =
                _state.value.copy(
                    isSubmittingPay = false,
                    error = error.message ?: "充值提交失败，请稍后重试",
                )
          }
    }
  }

  fun choosePayChannel(channel: String) {
    val current = _state.value
    if (current.pendingCashierUrl.isNullOrBlank()) return
    _state.value =
        current.copy(
            pendingChannel = if (channel == "ali") "ali" else "wx",
            payChannelPending = false,
        )
  }

  fun clearPendingPay() {
    _state.value =
        _state.value.copy(
            pendingCashierUrl = null,
            pendingChannel = "wx",
            payChannelPending = false,
            payCaptcha = "",
        )
    loadPayCaptcha()
  }

  fun clearError() {
    _state.value = _state.value.copy(error = null, notice = null)
  }

  /** 连接模式切换等场景：丢掉当前状态重新开始（保留已保存的账号密码）。 */
  fun resetLoadedState() {
    logout()
  }

  private fun TrafficData.hasAnyData(): Boolean =
      freeTrafficTotal > 0.0 ||
          freeTrafficRemaining > 0.0 ||
          giftTrafficTotal != null ||
          giftTrafficRemaining != null ||
          paidTraffic != null ||
          paidTrafficRemaining != null ||
          usedTraffic != null ||
          settleDate != null
}
