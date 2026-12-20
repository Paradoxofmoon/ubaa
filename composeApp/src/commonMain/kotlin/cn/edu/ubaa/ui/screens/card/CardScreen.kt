package cn.edu.ubaa.ui.screens.card

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.api.network.platformLog
import cn.edu.ubaa.ui.common.components.InlineNotice
import cn.edu.ubaa.ui.common.components.NoticeKind
import cn.edu.ubaa.ui.common.components.PayChannelDialog
import cn.edu.ubaa.ui.common.components.PayLoginRequiredDialog
import cn.edu.ubaa.ui.common.components.PayNoticeBar
import cn.edu.ubaa.ui.common.components.rememberPayLaunch
import cn.edu.ubaa.ui.common.util.formatMoney
import cn.edu.ubaa.ui.component.SchemeTriggerWebView
import cn.edu.ubaa.ui.icons.LocalAppIcons

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun CardScreen(
    uiState: CardUiState,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onAmountChange: (String) -> Unit,
    onBeginRecharge: () -> Unit,
    onChoosePayChannel: (String) -> Unit,
    onDismissPayChannel: () -> Unit,
    onClearPendingPay: () -> Unit,
    onThresholdInputChange: (String) -> Unit,
    onSaveThreshold: () -> Unit,
    onClearThreshold: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val cashierUrl = uiState.pendingCashierUrl
  val channel = uiState.pendingChannel
  // 真正「准备拉起」：下单成功且用户已选完渠道。弹窗待选期间不 start，避免残留「正在拉起…」提示。
  val payReady = cashierUrl != null && !uiState.payChannelPending
  // 支付唤起状态统一收口：阶段、捕获到的 scheme、收银台落登录页、「再试一次」
  val pay = rememberPayLaunch(if (payReady) cashierUrl else null, channel)
  // 新一轮下单进入「选支付方式」时清掉上一轮残留的支付提示（已唤起/失败）
  LaunchedEffect(uiState.payChannelPending) { if (uiState.payChannelPending) pay.reset() }
  // 用户选完支付方式后，用不可见 WebView 加载真实收银台页(cashier.cc-pay.cn)，
  // 并注入 JS 自动点击用户选定的支付方式(微信/支付宝)，由收银台页 JS 触发 scheme 唤起支付 App。
  if (payReady) {
    SchemeTriggerWebView(
        cashierUrl = cashierUrl,
        channel = channel ?: "wx",
        modifier = Modifier.size(1.dp),
        onDiagnose = { msg ->
          platformLog("CARDPAY", msg.take(200))
          pay.onDiagnose(msg)
        },
        onSchemeTriggered = pay::onSchemeTriggered,
        onLoginRequired = pay::onLoginRequired,
        onConsumed = {
          // 只清 WebView；支付状态留到用户确认结果，否则提示条消失、无法重放同一笔订单
          onClearPendingPay()
        },
        onTimeout = pay::onTimeout,
    )
  }

  // 支付方式弹窗：下单成功 → 选微信/支付宝 → 才拉起收银台（与校园网/校车/场馆一致）
  if (uiState.payChannelPending && cashierUrl != null) {
    PayChannelDialog(
        onChooseWx = { onChoosePayChannel("wx") },
        onChooseAli = { onChoosePayChannel("ali") },
        onDismiss = {
          pay.reset()
          onDismissPayChannel()
        },
    )
  }
  PayLoginRequiredDialog(
      pay = pay,
      onDismiss = {
        pay.reset()
        onClearPendingPay()
      },
  )

  val pullRefreshState =
      rememberPullRefreshState(refreshing = uiState.isRefreshing, onRefresh = onRefresh)

  Box(modifier = modifier.fillMaxSize().pullRefresh(pullRefreshState)) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      item { Spacer(modifier = Modifier.height(16.dp)) }

      when {
        uiState.isLoading -> {
          item {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
                contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator()
            }
          }
        }
        else -> {
          item {
            BalanceCard(
                title = "卡余额",
                amount = uiState.balance,
                icon = LocalAppIcons.current.AccountBalanceWallet,
            )
          }

          // 余额提醒阈值设置
          item {
            BalanceThresholdCard(
                thresholdYuan = uiState.thresholdYuan,
                input = uiState.thresholdInput,
                onInputChange = onThresholdInputChange,
                onSave = onSaveThreshold,
                onClear = onClearThreshold,
            )
          }

          if (uiState.error != null) {
            item {
              // 与其它页面统一的错误条：失败原因 + （余额都没拿到时）重试
              InlineNotice(
                  kind = NoticeKind.Error,
                  text = uiState.error,
                  actionLabel = if (uiState.balance.isBlank()) "重试" else null,
                  onAction = if (uiState.balance.isBlank()) onRetry else null,
              )
            }
          }

          item { Spacer(modifier = Modifier.height(8.dp)) }

          item {
            RechargeSection(
                uiState = uiState,
                onAmountChange = onAmountChange,
                onBeginRecharge = onBeginRecharge,
            )
          }
        }
      }

      // 底部给悬浮支付提示条留出空间，避免最后一块内容被遮住
      item { Spacer(modifier = Modifier.height(if (pay.notice() != null) 96.dp else 16.dp)) }
    }

    PullRefreshIndicator(
        refreshing = uiState.isRefreshing,
        state = pullRefreshState,
        modifier = Modifier.align(Alignment.TopCenter),
    )

    // 支付唤起状态：统一底部悬浮提示条（正在拉起 / 已唤起可「再试一次」 / 未成功）
    PayNoticeBar(
        pay = pay,
        onDismiss = onClearPendingPay,
        modifier = Modifier.align(Alignment.BottomCenter),
    )
  }
}

@Composable
private fun RechargeSection(
    uiState: CardUiState,
    onAmountChange: (String) -> Unit,
    onBeginRecharge: () -> Unit,
) {
  Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(
            LocalAppIcons.current.AddCard,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Text("校园卡充值", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      }

      OutlinedTextField(
          value = uiState.amount,
          onValueChange = onAmountChange,
          label = { Text("充值金额（元）") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          modifier = Modifier.fillMaxWidth(),
      )

      Text(
          "充值金额需在 1~90000 元之间（开放时段 04:00~23:00）",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Button(
          onClick = onBeginRecharge,
          enabled = uiState.amount.isNotBlank() && !uiState.isRecharging,
          modifier = Modifier.fillMaxWidth().height(48.dp),
      ) {
        if (uiState.isRecharging) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
          Text("立即充值")
        }
      }
    }
  }
}

@Composable
private fun BalanceCard(
    title: String,
    amount: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
  Card(
      modifier = modifier.fillMaxWidth(),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
      shape = MaterialTheme.shapes.medium,
  ) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
        )
      }
      Text(
          text = amount,
          style = MaterialTheme.typography.headlineLarge,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

/** 余额提醒阈值设置卡片：设置/清除阈值（元）。低于阈值时首页横幅提醒（每天一次）。 */
@Composable
private fun BalanceThresholdCard(
    thresholdYuan: Double?,
    input: String,
    onInputChange: (String) -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit,
) {
  Card(
      modifier = Modifier.fillMaxWidth(),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
      shape = MaterialTheme.shapes.medium,
  ) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
          text = "余额提醒",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
          text =
              if (thresholdYuan != null) {
                "已开启：余额低于 ¥${formatMoney(thresholdYuan)} 时，进入 App 首页自动检测并横幅提醒（每天一次）"
              } else {
                "未开启。设置阈值后，登录进入首页会静默检测校园卡余额，低于阈值时横幅提醒。"
              },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            modifier = Modifier.weight(1f),
            label = { Text("阈值（元）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
        )
        Button(onClick = onSave, enabled = input.isNotBlank()) { Text("保存") }
        if (thresholdYuan != null) {
          TextButton(onClick = onClear) { Text("关闭提醒") }
        }
      }
    }
  }
}
