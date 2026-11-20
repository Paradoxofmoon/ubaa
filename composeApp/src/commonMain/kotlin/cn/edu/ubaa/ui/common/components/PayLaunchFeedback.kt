package cn.edu.ubaa.ui.common.components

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
      message.contains("未能自动定位支付方式") || message.contains("页面加载失败") -> PayLaunchPhase.Failed
      else -> null
    }

/** 眼中的支付 App 名称。 */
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
