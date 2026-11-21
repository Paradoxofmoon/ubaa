package cn.edu.ubaa.ui.screens.card

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.api.feature.CardPayWay
import cn.edu.ubaa.api.network.platformLog
import cn.edu.ubaa.ui.common.components.InlineNotice
import cn.edu.ubaa.ui.common.components.PayLaunchPhase
import cn.edu.ubaa.ui.common.components.classifyPayDiagnostic
import cn.edu.ubaa.ui.common.components.payLaunchNotice
import cn.edu.ubaa.ui.common.util.formatMoney
import cn.edu.ubaa.ui.common.util.rememberPayOpener
import cn.edu.ubaa.ui.component.SchemeTriggerWebView
import cn.edu.ubaa.ui.icons.LocalAppIcons

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun CardScreen(
    uiState: CardUiState,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadPayWays: () -> Unit,
    onAmountChange: (String) -> Unit,
    onBeginRecharge: (String) -> Unit,
    onClearPendingPay: () -> Unit,
    onThresholdInputChange: (String) -> Unit,
    onSaveThreshold: () -> Unit,
    onClearThreshold: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val cashierUrl = uiState.pendingCashierUrl
  val channel = uiState.pendingChannel
  var payPhase by
      remember(cashierUrl) {
        mutableStateOf(if (cashierUrl != null) PayLaunchPhase.Launching else PayLaunchPhase.Idle)
      }
  // 捕获收银台抛出的支付 scheme：微信没起来时用它「再试一次」，同时把前 60 字符显示出来便于定位
  var lastScheme by remember(cashierUrl) { mutableStateOf<String?>(null) }
  // 收银台落到 cc-pay 登录页 = 校园支付 SSO 会话不可用，此时不可能唤起微信，必须明确告诉用户
  var payLoginRequired by remember(cashierUrl) { mutableStateOf(false) }
  val openPayScheme = rememberPayOpener()
  // 用户点"确认支付"后，用不可见 WebView 加载真实收银台页(cashier.cc-pay.cn)，
  // 并注入 JS 自动点击用户选定的支付方式(微信/支付宝)，由收银台页 JS 触发 scheme 唤起支付 App。
  if (cashierUrl != null) {
    SchemeTriggerWebView(
        cashierUrl = cashierUrl,
        channel = channel ?: "wx",
        modifier = Modifier.size(1.dp),
        onDiagnose = { msg ->
          platformLog("CARDPAY", msg.take(200))
          if (msg.contains("pass.cc-pay.cn/login") || msg.contains("pass.cc-pay.cn/signIn")) {
            payLoginRequired = true
          }
          classifyPayDiagnostic(msg)?.let { payPhase = it }
        },
        onSchemeTriggered = { scheme ->
          lastScheme = scheme
          payPhase = PayLaunchPhase.Launched
        },
        onConsumed = {
          payPhase = PayLaunchPhase.Idle
          onClearPendingPay()
        },
    )
  }

  if (payLoginRequired) {
    AlertDialog(
        onDismissRequest = { payLoginRequired = false },
        title = { Text("校园支付需要重新登录") },
        text = { Text("收银台跳到了校园支付登录页，App 内无法完成这次充值。\n\n" + "可先退出重进 App 触发自动登录，或改用微信小程序充值。") },
        confirmButton = {
          TextButton(
              onClick = {
                payLoginRequired = false
                openPayScheme("weixin://dl/business/?appid=wxf68a40a9f57c8f3f")
              }
          ) {
            Text("打开微信小程序")
          }
        },
        dismissButton = {
          TextButton(
              onClick = {
                payLoginRequired = false
                onClearPendingPay()
              }
          ) {
            Text("关闭")
          }
        },
    )
  }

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
              Card(
                  modifier = Modifier.fillMaxWidth(),
                  colors =
                      CardDefaults.cardColors(
                          containerColor = MaterialTheme.colorScheme.errorContainer
                      ),
              ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(uiState.error, color = MaterialTheme.colorScheme.onErrorContainer)
                  if (uiState.balance.isBlank()) {
                    Button(onClick = onRetry) { Text("重试") }
                  }
                }
              }
            }
          }

          item { Spacer(modifier = Modifier.height(8.dp)) }

          item {
            RechargeSection(
                uiState = uiState,
                onLoadPayWays = onLoadPayWays,
                onAmountChange = onAmountChange,
                onBeginRecharge = onBeginRecharge,
            )
          }
        }
      }

      item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    PullRefreshIndicator(
        refreshing = uiState.isRefreshing,
        state = pullRefreshState,
        modifier = Modifier.align(Alignment.TopCenter),
    )

    // 支付唤起状态：只给用户三态反馈，技术细节走日志（见 PayLaunchFeedback）
    payLaunchNotice(payPhase, channel)?.let { notice ->
      Box(
          modifier =
              Modifier.align(Alignment.TopCenter)
                  .fillMaxWidth()
                  .padding(
                      top = if (uiState.isRefreshing) 64.dp else 16.dp,
                      start = 12.dp,
                      end = 12.dp,
                  )
      ) {
        InlineNotice(
            kind = notice.kind,
            text = notice.text,
            actionLabel =
                if (payPhase == PayLaunchPhase.Launched) "没反应？再试一次" else notice.actionLabel,
            detail = if (payPhase == PayLaunchPhase.Launched) lastScheme?.take(60) else null,
            onAction = {
              if (payPhase == PayLaunchPhase.Launched) {
                lastScheme?.let(openPayScheme)
              } else {
                payPhase = PayLaunchPhase.Idle
                onClearPendingPay()
              }
            },
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RechargeSection(
    uiState: CardUiState,
    onLoadPayWays: () -> Unit,
    onAmountChange: (String) -> Unit,
    onBeginRecharge: (String) -> Unit,
) {
  var selectedPayWay by remember { mutableStateOf<String?>(null) }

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

      // 支付方式
      if (uiState.isLoadingPayWays) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          Text("加载支付方式...", style = MaterialTheme.typography.bodySmall)
        }
      } else if (uiState.payWays.isEmpty()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text("选择支付方式", style = MaterialTheme.typography.bodySmall)
          TextButton(onClick = onLoadPayWays) { Text("加载") }
        }
      } else {
        Text("选择支付方式", style = MaterialTheme.typography.titleSmall)
        FlowRowForPayWays(
            payWays = uiState.payWays,
            selectedPayWay = selectedPayWay,
            onSelect = { selectedPayWay = it },
        )
      }

      Button(
          onClick = {
            val way = selectedPayWay ?: return@Button
            onBeginRecharge(way)
          },
          enabled = uiState.amount.isNotBlank() && selectedPayWay != null && !uiState.isRecharging,
          modifier = Modifier.fillMaxWidth().height(48.dp),
      ) {
        if (uiState.isRecharging) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
          Text("确认充值")
        }
      }
    }
  }
}

@Composable
private fun FlowRowForPayWays(
    payWays: List<CardPayWay>,
    selectedPayWay: String?,
    onSelect: (String) -> Unit,
) {
  Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    payWays.forEach { way ->
      val selected = way.id == selectedPayWay
      Row(
          modifier =
              Modifier.fillMaxWidth()
                  .clip(MaterialTheme.shapes.small)
                  .background(
                      if (selected) MaterialTheme.colorScheme.secondaryContainer
                      else MaterialTheme.colorScheme.surfaceVariant
                  )
                  .clickable { onSelect(way.id) }
                  .padding(horizontal = 16.dp, vertical = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(way.text.ifBlank { way.name }, style = MaterialTheme.typography.bodyLarge)
        if (selected) {
          Icon(
              LocalAppIcons.current.CheckCircle,
              contentDescription = "已选择",
              tint = MaterialTheme.colorScheme.primary,
          )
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
