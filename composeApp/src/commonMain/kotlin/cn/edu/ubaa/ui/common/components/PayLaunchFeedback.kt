package cn.edu.ubaa.ui.common.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.ui.common.util.rememberPayOpener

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
    PayLaunchPhase.Failed -> PayNotice(NoticeKind.Error, "没能打开${app}。可返回重试，或改用微信小程序支付。", "知道了")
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

/**
 * 统一的「选择支付方式」弹窗：点支付 → 下单成功 → 选微信 / 支付宝 → 隐藏收银台 WebView 拉起对应 App。
 *
 * 校园卡、校园网、电费、校车、场馆预约/抢场六处支付入口共用，避免每处各写一份（文案、按钮样式、取消语义各不相同）。 调用方在 [onDismiss] 里做「放弃本轮支付」的清理（清
 * pending 收银台，并按需 `pay.reset()`），不要在这里假设具体 ViewModel。
 *
 * @param description 弹窗正文；默认文案适用于「订单已提交」的常规支付。
 */
@Composable
fun PayChannelDialog(
    onChooseWx: () -> Unit,
    onChooseAli: () -> Unit,
    onDismiss: () -> Unit,
    description: String = "订单已提交，选择用哪个 App 完成支付。",
) {
  AlertDialog(
      onDismissRequest = onDismiss,
      title = { Text("选择支付方式") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
              text = description,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          FilledTonalButton(
              onClick = onChooseWx,
              modifier = Modifier.fillMaxWidth().height(48.dp),
          ) {
            Text("微信支付")
          }
          FilledTonalButton(
              onClick = onChooseAli,
              modifier = Modifier.fillMaxWidth().height(48.dp),
          ) {
            Text("支付宝支付")
          }
        }
      },
      confirmButton = {},
      dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
  )
}

/** 微信「北京航空航天大学」小程序 AppID（校园卡/电费/校园网等缴费的官方入口）。 */
private const val PAY_MINI_PROGRAM_APPID = "wxf68a40a9f57c8f3f"

/**
 * 统一的「校园支付需要重新登录」弹窗：收银台落到 `pass.cc-pay.cn` 登录页时给用户一个出口 （打开微信小程序完成支付 /
 * 稍后回到本页重试），而不是让页面干等到超时再说「没能打开微信」。
 *
 * 六处支付入口都接 [PayLaunchState.loginRequired]，任一入口触发都弹同一份文案，避免只有校园卡/电费有提示。 关闭（点「稍后重试」/ 点外部 / 去小程序）时会调用
 * [onDismiss]，各页在这里成对清理 `pay.reset()` 与 pending 收银台， 避免关闭后还残留「没能打开微信…」的失败提示条。
 *
 * @param onDismiss 关闭弹窗后的清理动作（重置 pay 状态 + 清 pending 收银台）。
 */
@Composable
fun PayLoginRequiredDialog(pay: PayLaunchState, onDismiss: () -> Unit = {}) {
  if (!pay.loginRequired) return
  val openPayScheme = rememberPayOpener()
  val close: () -> Unit = {
    pay.dismissLoginRequired()
    onDismiss()
  }
  AlertDialog(
      onDismissRequest = close,
      title = { Text("校园支付需要重新登录") },
      text = {
        Text(
            "收银台跳到了校园支付登录页（校园支付 SSO 会话不可用），App 内暂时无法完成这次支付。\n\n" +
                "可退出重进 App 触发自动登录后重试，或改用微信「北京航空航天大学」小程序完成缴费。"
        )
      },
      confirmButton = {
        TextButton(
            onClick = {
              pay.dismissLoginRequired()
              openPayScheme("weixin://dl/business/?appid=$PAY_MINI_PROGRAM_APPID")
              onDismiss()
            }
        ) {
          Text("打开微信小程序")
        }
      },
      dismissButton = { TextButton(onClick = close) { Text("稍后重试") } },
  )
}

/**
 * 统一的底部悬浮支付提示条（正在拉起 → 已唤起 → 未成功）：`Surface` 贴底 + [InlineNotice]。
 *
 * 校园网、校园卡、电费、校车四处「有底部空间」的支付页共用；不再各自在顶部/底部拼不同的提示。 「已唤起 / 自动重拉失败」时给的是重放同一笔订单 scheme 的「再试一次」，不会重新下单。
 *
 * @param onDismiss 用户点「知道了」等结束提示后的清理（清 pending 收银台）；重试分支不会调用它。
 */
@Composable
fun PayNoticeBar(pay: PayLaunchState, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
  val notice = pay.notice() ?: return
  Surface(
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 3.dp,
      modifier = modifier.fillMaxWidth(),
  ) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
      InlineNotice(
          kind = notice.kind,
          text = notice.text,
          actionLabel = notice.actionLabel,
          onAction = {
            if (pay.canRetry) {
              pay.retry()
            } else {
              pay.reset()
              onDismiss()
            }
          },
      )
    }
  }
}
