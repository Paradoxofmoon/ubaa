package cn.edu.ubaa.ui.screens.network

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.model.dto.TrafficData
import cn.edu.ubaa.ui.common.components.InfoRow
import cn.edu.ubaa.ui.common.components.InlineNotice
import cn.edu.ubaa.ui.common.components.NoticeKind
import cn.edu.ubaa.ui.common.components.PageSection
import cn.edu.ubaa.ui.common.components.PayLaunchPhase
import cn.edu.ubaa.ui.common.components.rememberPayLaunch
import cn.edu.ubaa.ui.component.SchemeTriggerWebView
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 「校园网」：一个页面完成登录 → 看流量 → 充值。
 *
 * 之前是两个入口两个页面，查流量没登录还得跳去充值页登录；现在共用同一份登录态。
 */
@Composable
fun CampusNetScreen(
    uiState: CampusNetUiState,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onCaptchaChange: (String) -> Unit,
    onSmsCodeChange: (String) -> Unit,
    onLogin: () -> Unit,
    onSubmitSms: () -> Unit,
    onRefreshCaptcha: () -> Unit,
    onLogout: () -> Unit,
    onRefreshTraffic: () -> Unit,
    onAmountChange: (String) -> Unit,
    onPayCaptchaChange: (String) -> Unit,
    onRefreshPayCaptcha: () -> Unit,
    onSubmitPay: () -> Unit,
    onChoosePayChannel: (String) -> Unit,
    onClearPendingPay: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
  var showChannelPicker by remember { mutableStateOf(false) }
  val pay = rememberPayLaunch(uiState.pendingCashierUrl)

  if (uiState.pendingCashierUrl != null && !uiState.payChannelPending) {
    SchemeTriggerWebView(
        cashierUrl = uiState.pendingCashierUrl,
        channel = uiState.pendingChannel,
        onDiagnose = pay::onDiagnose,
        onSchemeTriggered = pay::onSchemeTriggered,
        onLoginRequired = pay::onLoginRequired,
        onConsumed = {
          // 只清 WebView；pay 状态要留到用户确认支付结果，否则「再试一次」会随状态丢失而失效
          onClearPendingPay()
        },
    )
  }
  if (uiState.payChannelPending) {
    showChannelPicker = true
  }
  if (showChannelPicker) {
    AlertDialog(
        onDismissRequest = {
          showChannelPicker = false
          onClearPendingPay()
        },
        title = { Text("选择支付方式") },
        text = { Text("充值单已提交，选择用哪个 App 完成支付。") },
        confirmButton = {
          TextButton(
              onClick = {
                showChannelPicker = false
                onChoosePayChannel("wx")
              }
          ) {
            Text("微信支付")
          }
        },
        dismissButton = {
          TextButton(
              onClick = {
                showChannelPicker = false
                onChoosePayChannel("ali")
              }
          ) {
            Text("支付宝")
          }
        },
    )
  }

  Box(modifier = modifier.fillMaxSize()) {
    Column(
        modifier =
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                // 底部留出悬浮提示条的高度，避免最后一块内容被遮住
                .padding(bottom = if (pay.notice(uiState.pendingChannel) != null) 72.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // 顶部提示：登录结果 / 错误
      uiState.error?.let {
        InlineNotice(
            kind = NoticeKind.Error,
            text = it,
            actionLabel = "知道了",
            onAction = onDismissMessage,
        )
      }
      uiState.notice?.let {
        InlineNotice(
            kind = NoticeKind.Success,
            text = it,
            actionLabel = "知道了",
            onAction = onDismissMessage,
        )
      }

      if (!uiState.isLoggedIn) {
        LoginSection(
            uiState = uiState,
            onUsernameChange = onUsernameChange,
            onPasswordChange = onPasswordChange,
            onCaptchaChange = onCaptchaChange,
            onSmsCodeChange = onSmsCodeChange,
            onLogin = onLogin,
            onSubmitSms = onSubmitSms,
            onRefreshCaptcha = onRefreshCaptcha,
        )
      } else {
        TrafficSection(uiState = uiState, onRefresh = onRefreshTraffic)
        RechargeSection(
            uiState = uiState,
            onAmountChange = onAmountChange,
            onPayCaptchaChange = onPayCaptchaChange,
            onRefreshPayCaptcha = onRefreshPayCaptcha,
            onSubmitPay = onSubmitPay,
            onLogout = onLogout,
        )
      }

      Spacer(Modifier.height(8.dp))
    }

    // 支付进度条：悬浮在屏幕底部，不随页面滚动。之前放在滚动内容末尾，
    // 登录后的页面比屏幕高，用户根本看不到「再试一次」，等于没有反馈。
    pay.notice(uiState.pendingChannel)?.let { notice ->
      Surface(
          color = MaterialTheme.colorScheme.surface,
          tonalElevation = 3.dp,
          modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
      ) {
        Box(Modifier.fillMaxWidth()) {
          InlineNotice(
              kind = notice.kind,
              text = notice.text,
              actionLabel = notice.actionLabel,
              onAction = {
                if (pay.phase == PayLaunchPhase.Launched) {
                  pay.retry()
                } else {
                  pay.reset()
                  onClearPendingPay()
                }
              },
          )
        }
      }
    }
  }
}

@Composable
private fun LoginSection(
    uiState: CampusNetUiState,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onCaptchaChange: (String) -> Unit,
    onSmsCodeChange: (String) -> Unit,
    onLogin: () -> Unit,
    onSubmitSms: () -> Unit,
    onRefreshCaptcha: () -> Unit,
) {
  PageSection(
      title = "登录校园网",
      subtitle = "用统一身份认证账号登录自助服务门户，登录后可看流量并充值",
  ) {
    OutlinedTextField(
        value = uiState.username,
        onValueChange = onUsernameChange,
        label = { Text("学号 / 账号") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = uiState.password,
        onValueChange = onPasswordChange,
        label = { Text("密码") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    CaptchaRow(
        captchaBase64 = uiState.captchaImageBase64,
        isLoading = uiState.isLoadingCaptcha,
        onRefresh = onRefreshCaptcha,
        value = uiState.captcha,
        onValueChange = onCaptchaChange,
        label = "验证码",
    )

    if (uiState.needsSms) {
      InlineNotice(
          kind = NoticeKind.Info,
          text = uiState.smsMessage ?: "需要短信验证，请填写收到的验证码",
      )
      OutlinedTextField(
          value = uiState.smsCode,
          onValueChange = onSmsCodeChange,
          label = { Text("短信验证码") },
          singleLine = true,
          keyboardOptions =
              KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
          modifier = Modifier.fillMaxWidth(),
      )
      Button(
          onClick = onSubmitSms,
          enabled = !uiState.isLoggingIn && uiState.smsCode.isNotBlank(),
          modifier = Modifier.fillMaxWidth().height(48.dp),
      ) {
        if (uiState.isLoggingIn) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
          Text("提交短信验证")
        }
      }
    } else {
      Button(
          onClick = onLogin,
          enabled =
              !uiState.isLoggingIn &&
                  uiState.username.isNotBlank() &&
                  uiState.password.isNotBlank() &&
                  uiState.captcha.isNotBlank(),
          modifier = Modifier.fillMaxWidth().height(48.dp),
      ) {
        if (uiState.isLoggingIn) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
          Text("登录")
        }
      }
    }
  }
}

@Composable
private fun TrafficSection(uiState: CampusNetUiState, onRefresh: () -> Unit) {
  val trafficState = uiState.traffic
  val traffic = trafficState.data
  PageSection(
      title = "流量概览",
      subtitle = traffic?.settleDate?.let { "结算日 $it" },
  ) {
    if (trafficState.isLoading) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text("正在查询流量…", style = MaterialTheme.typography.bodySmall)
      }
    } else if (trafficState.error != null && traffic == null) {
      InlineNotice(
          kind = NoticeKind.Error,
          text = trafficState.error,
          actionLabel = "重试",
          onAction = onRefresh,
      )
    } else if (traffic == null) {
      InlineNotice(kind = NoticeKind.Info, text = "暂时没有查到流量数据，可稍后刷新。")
    } else {
      if (trafficState.error != null) {
        InlineNotice(
            kind = NoticeKind.Warning,
            text = trafficState.error,
            actionLabel = "重试",
            onAction = onRefresh,
        )
      }
      InfoRow(
          label = "免费流量剩余",
          value = "${formatGb(traffic.freeTrafficRemaining)} GB",
          emphasize = true,
      )
      if (traffic.freeTrafficTotal > 0) {
        InfoRow(label = "本月额度", value = "${formatGb(traffic.freeTrafficTotal)} GB")
      }
      traffic.usedTraffic?.let { InfoRow(label = "已用流量", value = "${formatGb(it)} GB") }
      traffic.usedSeconds?.let { InfoRow(label = "已用时长", value = formatSeconds(it)) }
      traffic.giftTrafficRemaining?.let { InfoRow(label = "赠送流量剩余", value = "${formatGb(it)} GB") }
      // 计费流量：优先显示「剩余」，门户只给总额时退回显示总额，都没有则显式说明未提供
      val paidRemaining = traffic.paidTrafficRemaining
      val paidTotal = traffic.paidTraffic
      when {
        paidRemaining != null -> InfoRow(label = "计费流量剩余", value = "${formatGb(paidRemaining)} GB")
        paidTotal != null -> InfoRow(label = "计费流量", value = "${formatGb(paidTotal)} GB")
        else -> InfoRow(label = "计费流量剩余", value = "门户未提供")
      }
      traffic.billingPolicy?.let { InfoRow(label = "计费策略", value = it) }
      OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("刷新流量") }
    }
  }
}

@Composable
private fun RechargeSection(
    uiState: CampusNetUiState,
    onAmountChange: (String) -> Unit,
    onPayCaptchaChange: (String) -> Unit,
    onRefreshPayCaptcha: () -> Unit,
    onSubmitPay: () -> Unit,
    onLogout: () -> Unit,
) {
  PageSection(title = "充值", subtitle = "充值到当前登录账号，支付完成后自动到账") {
    if (uiState.cardNo.isNotBlank()) {
      InfoRow(label = "充值账号", value = uiState.cardNo)
    }
    OutlinedTextField(
        value = uiState.amount,
        onValueChange = onAmountChange,
        label = { Text("充值金额（元）") },
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    CaptchaRow(
        captchaBase64 = uiState.payCaptchaImageBase64,
        isLoading = uiState.isLoadingPayCaptcha,
        onRefresh = onRefreshPayCaptcha,
        value = uiState.payCaptcha,
        onValueChange = onPayCaptchaChange,
        label = "充值验证码",
    )
    Button(
        onClick = onSubmitPay,
        enabled =
            !uiState.isSubmittingPay &&
                uiState.amount.isNotBlank() &&
                uiState.payCaptcha.isNotBlank(),
        modifier = Modifier.fillMaxWidth().height(48.dp),
    ) {
      if (uiState.isSubmittingPay) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
      } else {
        Text("立即充值")
      }
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
      TextButton(onClick = onLogout) { Text("退出登录") }
    }
  }
}

/** 验证码：左边图片点一下刷新，右边输入框。 */
@OptIn(ExperimentalEncodingApi::class)
@Composable
private fun CaptchaRow(
    captchaBase64: String?,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
  val imageBytes =
      remember(captchaBase64) {
        captchaBase64?.takeIf { it.isNotBlank() }?.let { Base64.decode(it) }
      }
  Row(verticalAlignment = Alignment.CenterVertically) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.size(width = 120.dp, height = 48.dp).clickable { onRefresh() },
    ) {
      Box(contentAlignment = Alignment.Center) {
        when {
          isLoading ->
              CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          imageBytes != null ->
              AsyncImage(
                  model =
                      ImageRequest.Builder(LocalPlatformContext.current)
                          .data(imageBytes)
                          .memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                          .diskCachePolicy(coil3.request.CachePolicy.DISABLED)
                          .build(),
                  contentDescription = "验证码，点击刷新",
                  modifier = Modifier.fillMaxSize(),
                  contentScale = ContentScale.FillWidth,
              )
          else ->
              Text(
                  "点击刷新",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
        }
      }
    }
    Spacer(Modifier.width(8.dp))
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.weight(1f),
    )
  }
}

/** 秒 → 「X 小时 Y 分」/「Y 分」。 */
private fun formatSeconds(seconds: Long): String {
  if (seconds <= 0) return "0 分"
  val hours = seconds / 3600
  val minutes = (seconds % 3600) / 60
  return if (hours > 0) "${hours} 小时 ${minutes} 分" else "${minutes} 分"
}

private fun formatGb(value: Double): String {
  val rounded = kotlin.math.round(value * 100) / 100.0
  return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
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
