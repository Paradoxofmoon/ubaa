package cn.edu.ubaa.ui.screens.card

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.balance.BalanceAlertStore
import cn.edu.ubaa.api.feature.CardApi
import cn.edu.ubaa.ui.common.util.formatMoney
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 校园卡界面 UI 状态。 */
data class CardUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val balance: String = "",
    val error: String? = null,
    // ---- 充值状态 ----
    val amount: String = "",
    val isRecharging: Boolean = false,
    // 下单成功、等待用户在弹窗里选支付方式（微信/支付宝）时：收银台地址已就绪，但暂不渲染 WebView
    val payChannelPending: Boolean = false,
    // 待用的真实收银台地址 + 用户选定的支付渠道(用于注入脚本自动点支付)
    val pendingCashierUrl: String? = null,
    val pendingChannel: String? = null,
    // ---- 余额提醒阈值 ----
    val thresholdYuan: Double? = null,
    val thresholdInput: String = "",
)

/** 校园卡余额查询 + 充值 ViewModel。 */
class CardViewModel(
    private val cardApi: CardApi = CardApi(),
) : ViewModel() {
  private var loadedOnce = false

  private val _state = MutableStateFlow(CardUiState())
  val state: StateFlow<CardUiState> = _state.asStateFlow()

  init {
    _state.update { it.copy(thresholdYuan = BalanceAlertStore.getThresholdYuan()) }
  }

  /** 首次加载或按需刷新余额。 */
  fun ensureLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && loadedOnce) return
    loadBalance()
  }

  /** 下拉刷新入口。 */
  fun refresh() {
    loadBalance()
  }

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    loadedOnce = false
    _state.value = CardUiState()
  }

  private fun loadBalance() {
    loadedOnce = true
    viewModelScope.launch {
      val current = _state.value
      _state.value =
          current.copy(
              isLoading = current.balance.isBlank() && !current.isRefreshing,
              isRefreshing = current.balance.isNotBlank(),
              error = null,
          )

      cardApi
          .getBalance()
          .onSuccess { data ->
            _state.value =
                _state.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    balance = "¥ ${formatMoney(data.balance.toDoubleOrNull() ?: 0.0)}",
                    error = null,
                )
          }
          .onFailure { error ->
            _state.value =
                _state.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    error = error.message ?: "加载校园卡余额失败",
                )
          }
    }
  }

  // ===== 充值 =====

  fun onAmountChange(value: String) {
    _state.value = _state.value.copy(amount = value)
  }

  /**
   * 发起充值：校验金额 → 下单拿收银台地址 → 进入「选择支付方式」弹窗。
   *
   * 订单创建与支付渠道无关（渠道在收银台页点选），因此先下单、再由用户在弹窗里选微信/支付宝， 选定后才渲染隐藏收银台 WebView 自动唤起——与校园网/校车/场馆的支付流程保持一致。
   */
  fun beginRecharge() {
    val amount = _state.value.amount
    if (amount.isBlank()) {
      _state.value = _state.value.copy(error = "请输入充值金额")
      return
    }
    val amountValue = amount.toDoubleOrNull()
    if (amountValue == null || amountValue < 1 || amountValue > 90000) {
      _state.value = _state.value.copy(error = "充值金额需在 1~90000 元之间")
      return
    }
    _state.value =
        _state.value.copy(
            isRecharging = true,
            error = null,
            pendingCashierUrl = null,
            pendingChannel = null,
            payChannelPending = false,
        )
    viewModelScope.launch {
      cardApi
          .beginRecharge(amount)
          .onSuccess { result ->
            val cashierUrl = result.cashierUrl?.takeIf { it.isNotBlank() }
            _state.value =
                _state.value.copy(
                    isRecharging = false,
                    pendingCashierUrl = cashierUrl,
                    payChannelPending = cashierUrl != null,
                    error = if (cashierUrl == null) "未获取到收银台地址" else null,
                )
          }
          .onFailure { error ->
            _state.value =
                _state.value.copy(isRecharging = false, error = error.message ?: "充值失败，请稍后重试")
          }
    }
  }

  /** 用户在弹窗里选定支付渠道（wx / ali）：记下渠道并结束「待选」态，隐藏收银台 WebView 随即拉起支付。 */
  fun choosePayChannel(channel: String) {
    val current = _state.value
    if (current.pendingCashierUrl.isNullOrBlank()) return
    _state.value =
        current.copy(
            pendingChannel = if (channel == "ali") "ali" else "wx",
            payChannelPending = false,
        )
  }

  /** 取消本轮支付（弹窗点取消/点外部）：放弃收银台，金额保留可重新发起。 */
  fun dismissPayChannel() {
    clearPendingPay()
  }

  /** 支付已处理完成后清理。 */
  fun clearPendingPay() {
    _state.value =
        _state.value.copy(
            pendingCashierUrl = null,
            pendingChannel = null,
            payChannelPending = false,
        )
  }

  /** 清空错误提示。 */
  fun clearError() {
    _state.value = _state.value.copy(error = null)
  }

  // ===== 余额提醒阈值 =====

  /** 阈值输入变化：仅允许数字与小数点。 */
  fun onThresholdInputChange(value: String) {
    val filtered = value.filter { it.isDigit() || it == '.' }
    _state.update { it.copy(thresholdInput = filtered, error = null) }
  }

  /** 保存余额提醒阈值（元，>0）。null 语义由清除按钮承担。 */
  fun saveBalanceThreshold() {
    val value = _state.value.thresholdInput.toDoubleOrNull()
    if (value == null || value <= 0.0) {
      _state.update { it.copy(error = "阈值需为大于 0 的金额（元）") }
      return
    }
    BalanceAlertStore.setThresholdYuan(value)
    _state.update { it.copy(thresholdYuan = value, thresholdInput = "", error = null) }
  }

  /** 清除阈值 = 关闭余额提醒。 */
  fun clearBalanceThreshold() {
    BalanceAlertStore.setThresholdYuan(null)
    _state.update { it.copy(thresholdYuan = null, thresholdInput = "", error = null) }
  }
}
