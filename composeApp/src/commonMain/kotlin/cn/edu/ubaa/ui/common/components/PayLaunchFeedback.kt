package cn.edu.ubaa.ui.common.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/**
 * 支付唤起阶段。
 *
 * 收银台是「1dp 隐藏 WebView + 注入 JS 自动点支付渠道」，用户看不到中间过程，所以必须给明确的三态反馈： 正在拉起 → 已唤起 → 没成功。技术诊断（页面 URL、JS
 * 报错）只进日志文件，不上屏。
 */
enum class PayLaunchPhase {
  Idle,
  Launching,
  Launched,
  Failed,
}

/** 支付反馈文案。 */
data class PayNotice(
    val kind: NoticeKind,
    val text: String,
    val actionLabel: String? = null,
)

/** 把 SchemeTriggerWebView 的诊断消息归类成用户能理解的状态；无法归类时返回 null（不打扰用户）。 */
fun classifyPayDiagnostic(message: String): PayLaunchPhase? =
    when {
      message.contains("唤起支付scheme") -> PayLaunchPhase.Launched
      // 第一次拉起失败、正在自动重拉收银台：回到「拉起中」，让用户知道系统在自己重试
      message.contains("自动重新加载收银台") -> PayLaunchPhase.Launching
      message.contains("自动重试已达上限") -> PayLaunchPhase.Failed
      message.contains("未能自动定位支付方式") || message.contains("页面加载失败") -> PayLaunchPhase.Failed
      else -> null
    }

/** 渠道对应的支付 App 名称（wx / ali）。 */
fun payAppName(channel: String?): String = if (channel == "ali") "支付宝" else "微信"

/** 阶段 → 提示条内容。 */
fun payLaunchNotice(phase: PayLaunchPhase, channel: String?): PayNotice? {
  val app = payAppName(channel)
  return when (phase) {
    PayLaunchPhase.Idle -> null
    PayLaunchPhase.Launching -> PayNotice(NoticeKind.Info, "正在拉起${app}…")
    PayLaunchPhase.Launched -> PayNotice(NoticeKind.Success, "已唤起${app}，请在${app}内完成支付，完成后回到本页查看结果。")
    PayLaunchPhase.Failed -> PayNotice(NoticeKind.Error, "没能打开${app}。可返回重试，或改用微信小程序缴费。", "知道了")
  }
}

/**
 * 弹窗形态的支付唤起反馈，供没有合适内联位置放提示条的页面（场馆预约、抢场）复用。
 *
 * 只在「已唤起」和「失败」两个阶段弹：这两态才需要用户决策。主按钮文案与动作由 [PayLaunchState.notice] 决定： 捕获到 scheme 时（含自动重拉达到上限后的
 * Failed）给的是 **重放同一笔订单 scheme** 的「再试一次」，不会重新下单； 没有 scheme 可重放时才是「知道了」。
 */
@Composable
fun PayLaunchNoticeDialog(
    pay: PayLaunchState,
    channel: String? = null,
    onDismiss: () -> Unit,
) {
  if (pay.phase != PayLaunchPhase.Launched && pay.phase != PayLaunchPhase.Failed) return
  val notice = pay.notice(channel) ?: return
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text(if (pay.phase == PayLaunchPhase.Launched) "支付已发起" else "支付未打开") },
      text = { Text(notice.text) },
      confirmButton = {
        TextButton(onClick = { if (pay.canRetry) pay.retry() else onDismiss() }) {
          Text(notice.actionLabel ?: "确定")
        }
      },
      dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
  )
}
