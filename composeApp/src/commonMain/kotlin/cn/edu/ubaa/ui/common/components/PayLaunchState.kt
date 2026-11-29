package cn.edu.ubaa.ui.common.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cn.edu.ubaa.ui.common.util.rememberPayOpener
import cn.edu.ubaa.ui.component.SchemeTriggerWebView

/**
 * 一次支付唤起过程的统一状态。
 *
 * 背景：收银台是「1dp 隐藏 WebView + 注入 JS 自动点支付渠道」，用户看不到中间过程。微信 WAP 支付在 **首次唤起**时有概率只打开微信却不进支付页（微信侧刚生成的
 * prepay_id 还没索引好 / 进程冷启动）， 收银台自身会在 5 秒后重新加载并再点一次——用户体感就是「第一次失败、第二次莫名成功」。
 *
 * 所以每个支付页都必须做到两件事，缺一不可：
 * 1. 明确告诉用户当前在哪个阶段（而不是静默无反应）；
 * 2. 唤起后提供「没反应？再试一次」，让用户不必等收银台的 5 秒自动重试。
 *
 * 这个类把这些接线收敛到一处，各支付页只需 [rememberPayLaunch] + [PayLaunchState.notice] 两行。
 */
@Stable
class PayLaunchState
internal constructor(
    private val opener: (String) -> Boolean,
    cashierUrl: String?,
) {
  var phase by
      mutableStateOf(if (cashierUrl != null) PayLaunchPhase.Launching else PayLaunchPhase.Idle)
    private set

  /** 最近一次捕获到的支付 scheme；用于「再试一次」直接重放。 */
  var lastScheme by mutableStateOf<String?>(null)
    private set

  /** 收银台落到了 cc-pay 登录页（校园支付 SSO 会话不可用，此时必然唤不起支付 App）。 */
  var loginRequired by mutableStateOf(false)
    private set

  /** 接 [SchemeTriggerWebView] 的 onDiagnose。 */
  fun onDiagnose(message: String) {
    classifyPayDiagnostic(message)?.let { phase = it }
  }

  /** 接 [SchemeTriggerWebView] 的 onSchemeTriggered。 */
  fun onSchemeTriggered(scheme: String) {
    lastScheme = scheme
    phase = PayLaunchPhase.Launched
  }

  /** 接 [SchemeTriggerWebView] 的 onLoginRequired。 */
  fun onLoginRequired() {
    loginRequired = true
    phase = PayLaunchPhase.Failed
  }

  /** 用户点「没反应？再试一次」：直接把上次的 scheme 重放一次。 */
  fun retry() {
    val scheme = lastScheme ?: return
    phase = if (opener(scheme)) PayLaunchPhase.Launched else PayLaunchPhase.Failed
  }

  fun dismissLoginRequired() {
    loginRequired = false
  }

  fun reset() {
    phase = PayLaunchPhase.Idle
  }

  /**
   * 提示条内容。Launched 阶段额外给出「没反应？再试一次」，因为这是首次唤起失败最常见、也最容易自救的时机。
   *
   * @param channel wx / ali
   */
  fun notice(channel: String?): PayNotice? =
      payLaunchNotice(phase, channel)?.let { base ->
        if (phase == PayLaunchPhase.Launched) base.copy(actionLabel = "没反应？再试一次") else base
      }
}

/**
 * 记住一次支付唤起过程的状态。
 *
 * @param cashierUrl 收银台地址；变化时重置为「正在拉起」。
 * @param channel 支付渠道（wx / ali），仅用于文案。
 */
@Composable
fun rememberPayLaunch(cashierUrl: String?, channel: String?): PayLaunchState {
  val opener = rememberPayOpener()
  return remember(cashierUrl) { PayLaunchState(opener, cashierUrl) }
}
