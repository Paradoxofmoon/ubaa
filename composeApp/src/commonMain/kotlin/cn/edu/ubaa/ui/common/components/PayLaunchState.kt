package cn.edu.ubaa.ui.common.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
 * prepay_id 还没索引好 / 进程冷启动）， 收银台自身会在几秒后重新加载同一收银台页并再点一次——用户体感就是「第一次失败、第二次莫名成功」。
 *
 * 两个硬约束决定了这里的实现方式：
 * 1. **重试必须复用同一笔订单**：cc-pay 的旧订单未关闭时开新单会失败，所以「再试一次」只能重放 已捕获的 scheme（同一 prepay_id），绝不能重新加载收银台或重新下单。
 * 2. **重试要在收银台 WebView 被清理之后仍然可用**：`onConsumed` 一到就会卸载隐藏 WebView， 但用户可能几秒后才意识到「微信没开」。因此 scheme
 *    与阶段状态必须独立于 WebView 生命周期保存。
 *
 * 各支付页用法：
 *
 * ```
 * val pay = rememberPayLaunch(cashierUrl)
 * if (cashierUrl != null) {
 *   SchemeTriggerWebView(..., onDiagnose = pay::onDiagnose,
 *       onSchemeTriggered = pay::onSchemeTriggered, onLoginRequired = pay::onLoginRequired,
 *       onConsumed = { onClearPendingPay() })   // 只清 WebView，不要清 pay
 * }
 * pay.notice(channel)?.let { InlineNotice(...) }   // 独立于 WebView 渲染
 * ```
 */
@Stable
class PayLaunchState internal constructor(private val opener: (String) -> Boolean) {
  var phase by mutableStateOf(PayLaunchPhase.Idle)
    private set

  /** 最近一次捕获到的支付 scheme；用于「再试一次」直接重放同一笔订单。 */
  var lastScheme by mutableStateOf<String?>(null)
    private set

  /** 本轮选中的支付渠道（wx / ali）。 */
  var channel: String? by mutableStateOf(null)
    private set

  /** 收银台落到了 cc-pay 登录页（校园支付 SSO 会话不可用，此时必然唤不起支付 App）。 */
  var loginRequired by mutableStateOf(false)
    private set

  /** 新一轮支付开始（收银台地址就绪）。 */
  fun start(channel: String? = null) {
    phase = PayLaunchPhase.Launching
    lastScheme = null
    loginRequired = false
    this.channel = channel
  }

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

  /** 用户点「没反应？再试一次」：重放同一 scheme（同一笔订单），不重新下单。 */
  fun retry() {
    val scheme = lastScheme ?: return
    phase = if (opener(scheme)) PayLaunchPhase.Launched else PayLaunchPhase.Failed
  }

  /**
   * 兜底超时：收银台 WebView 一直等不到结果、已被清理。
   *
   * 只在仍停在 [PayLaunchPhase.Launching] 时降级为失败。若已经是「已唤起」或用户已手动重试过， 就不能再改回失败——否则用户正在支付 App
   * 里操作，回到本页却看到「没能打开」。
   */
  fun onTimeout() {
    if (phase == PayLaunchPhase.Launching) phase = PayLaunchPhase.Failed
  }

  fun dismissLoginRequired() {
    loginRequired = false
  }

  /** 用户主动结束这次支付（关闭提示条）。 */
  fun reset() {
    phase = PayLaunchPhase.Idle
    lastScheme = null
    loginRequired = false
    channel = null
  }

  /**
   * 是否还能重放同一笔订单的 scheme。
   *
   * 捕获到 scheme 且没有因登录态失效而作废时，[PayLaunchPhase.Launched] 与 [PayLaunchPhase.Failed] 都允许重试：
   * 自动重拉达到上限时状态是 Failed，但 scheme 还在——此时需要「再试一次」把同一笔订单再拉起， 不能只给「知道了」把 scheme
   * 一起清掉（否则只能重新下单，可能撞上「旧单未关闭」）。
   */
  val canRetry: Boolean
    get() =
        !loginRequired &&
            lastScheme != null &&
            (phase == PayLaunchPhase.Launched || phase == PayLaunchPhase.Failed)

  /**
   * 提示条内容。
   * - [PayLaunchPhase.Launched]：已唤起但支付 App 可能没进支付页 → 提供「没反应？再试一次」；
   * - [PayLaunchPhase.Failed] 且已捕获 scheme（如自动重拉达到上限）→ 仍提供「再试一次」重放同一笔订单；
   * - 其它失败（页面加载失败 / 未能定位支付方式 / 收银台落登录页）→ 保持普通失败提示。
   *
   * 重试都复用同一笔订单，不会因为「旧单未关闭」而下单失败。
   *
   * @param channel wx / ali；省略时用本轮 [start] 记住的渠道——收银台清理后页面上的 pendingChannel 会被重置为 null/"wx"，
   *   若每次都用页面上的值，支付宝订单的提示条会被显示成「微信」。
   */
  fun notice(channel: String? = null): PayNotice? {
    val effectiveChannel = channel ?: this.channel
    val base = payLaunchNotice(phase, effectiveChannel) ?: return null
    return when {
      !canRetry -> base
      phase == PayLaunchPhase.Launched -> base.copy(actionLabel = "没反应？再试一次")
      else ->
          base.copy(
              text =
                  "没能打开${payAppName(effectiveChannel)}。可点「再试一次」重放同一笔订单，或改用微信小程序缴费。",
              actionLabel = "再试一次",
          )
    }
  }
}

/**
 * 记住一次支付唤起过程的状态。
 *
 * 状态不随 [cashierUrl] 消失而销毁：收银台 WebView 被清理后，「再试一次」仍需重放同一笔订单。 新的收银台地址到来时才重置为「正在拉起」。
 *
 * @param cashierUrl 当前收银台地址；null 表示本轮支付已结束（状态保留，直到调用 [PayLaunchState.reset]）。
 * @param channel 本轮选中的支付渠道（wx / ali），会被 [PayLaunchState] 记住，供提示条在收银台清理后仍显示正确的支付 App。
 */
@Composable
fun rememberPayLaunch(cashierUrl: String?, channel: String? = null): PayLaunchState {
  val opener = rememberPayOpener()
  val state = remember { PayLaunchState(opener) }
  // 渠道放在 key 里：场馆/抢场先拿到收银台 URL、再弹渠道选择，选完后 channel 变化需要重新记下；
  // 同时把「重新加载」重置成同一笔订单刚开始的状态（尚未拉起，无副作用）。
  LaunchedEffect(cashierUrl, channel) { if (cashierUrl != null) state.start(channel) }
  return state
}
