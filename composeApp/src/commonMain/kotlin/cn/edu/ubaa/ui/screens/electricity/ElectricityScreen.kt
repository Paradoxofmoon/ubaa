package cn.edu.ubaa.ui.screens.electricity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.api.network.DebugFileSink
import cn.edu.ubaa.api.network.platformLog
import cn.edu.ubaa.ui.common.components.EmptyState
import cn.edu.ubaa.ui.common.components.InfoRow
import cn.edu.ubaa.ui.common.components.InlineNotice
import cn.edu.ubaa.ui.common.components.LoadingBlock
import cn.edu.ubaa.ui.common.components.NoticeKind
import cn.edu.ubaa.ui.common.components.PageSection
import cn.edu.ubaa.ui.common.components.PayLaunchPhase
import cn.edu.ubaa.ui.common.components.classifyPayDiagnostic
import cn.edu.ubaa.ui.common.components.payLaunchNotice
import cn.edu.ubaa.ui.common.util.formatMoney
import cn.edu.ubaa.ui.common.util.rememberPayOpener
import cn.edu.ubaa.ui.component.SchemeTriggerWebView
import cn.edu.ubaa.ui.icons.LocalAppIcons

/** 电费购电原生 UI（无状态）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ElectricityScreen(
    uiState: ElectricityUiState,
    onCampusSelect: (String) -> Unit,
    onBuildingSelect: (String) -> Unit,
    onFloorSelect: (String) -> Unit,
    onRoomSelect: (String) -> Unit,
    onMeterSelect: (ElectricityMeter) -> Unit,
    onUseMeterForPay: () -> Unit,
    onMeterNumberChange: (String) -> Unit,
    onHistorySelect: (String) -> Unit,
    onHistoryRemove: (String) -> Unit,
    onQueryMeter: () -> Unit,
    onPowerChange: (String) -> Unit,
    onSubmitPay: (ElectricityPayWay) -> Unit,
    onContinuePendingPay: (ElectricityPayWay) -> Unit,
    onCancelPendingPay: () -> Unit,
    onClearPendingPay: () -> Unit,
    onRetryTree: () -> Unit,
    modifier: Modifier = Modifier,
) {
  var selectedTab by remember { mutableIntStateOf(0) }

  val cashierUrl = uiState.pendingCashierUrl
  val channel = uiState.pendingChannel
  var payPhase by
      remember(cashierUrl) {
        mutableStateOf(if (cashierUrl != null) PayLaunchPhase.Launching else PayLaunchPhase.Idle)
      }
  val payLog = remember { StringBuilder() }
  var payLoginRequired by remember(cashierUrl) { mutableStateOf(false) }
  val openPayScheme = rememberPayOpener()

  // 隐藏 WebView 负责加载收银台并自动点支付渠道；技术细节只落文件与日志，不再糊到用户界面上。
  if (cashierUrl != null) {
    SchemeTriggerWebView(
        cashierUrl = cashierUrl,
        channel = channel ?: "wx",
        onDiagnose = { msg ->
          platformLog("ELECPAY", msg)
          if (payLog.length < 4000) payLog.append(msg).append('\n')
          DebugFileSink.write("elec_pay_status.txt", payLog.toString())
          classifyPayDiagnostic(msg)?.let { payPhase = it }
          if (msg.contains("pass.cc-pay.cn/login") || msg.contains("pass.cc-pay.cn/signIn")) {
            payLoginRequired = true
          }
        },
        onConsumed = {
          payPhase = PayLaunchPhase.Idle
          onClearPendingPay()
        },
    )
  }

  Column(modifier = modifier.fillMaxSize()) {
    TabRow(selectedTabIndex = selectedTab) {
      Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("用电查询") })
      Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("电费缴费") })
    }

    Box(Modifier.weight(1f)) {
      when (selectedTab) {
        0 ->
            QueryPanel(
                uiState = uiState,
                onCampusSelect = onCampusSelect,
                onBuildingSelect = onBuildingSelect,
                onFloorSelect = onFloorSelect,
                onRoomSelect = onRoomSelect,
                onMeterSelect = onMeterSelect,
                onUseMeterForPay = {
                  selectedTab = 1
                  onUseMeterForPay()
                },
                onRetry = onRetryTree,
            )
        1 ->
            PayPanel(
                uiState = uiState,
                onMeterNumberChange = onMeterNumberChange,
                onHistorySelect = onHistorySelect,
                onHistoryRemove = onHistoryRemove,
                onQueryMeter = onQueryMeter,
                onPowerChange = onPowerChange,
                onSubmitPay = onSubmitPay,
                onContinuePendingPay = onContinuePendingPay,
                onCancelPendingPay = onCancelPendingPay,
            )
      }
    }

    PayStatusTray(
        phase = payPhase,
        channel = channel,
        onDismiss = {
          payPhase = PayLaunchPhase.Idle
          onClearPendingPay()
        },
    )
  }

  // 校园支付登录态失效（学校统一身份认证故障）→ 引导改走微信小程序完成缴费
  if (payLoginRequired) {
    AlertDialog(
        onDismissRequest = { payLoginRequired = false },
        title = { Text("校园支付需要重新登录") },
        text = {
          Text("学校统一身份认证（SSO）当前无法完成登录，App 内暂时无法唤起微信支付。\n\n" + "可改用微信「北京航空航天大学」小程序完成电费缴纳，或稍后在本页重试。")
        },
        confirmButton = {
          TextButton(
              onClick = {
                payLoginRequired = false
                openPayScheme("weixin://dl/business/?appid=$BUAA_MINI_PROGRAM_APPID")
              }
          ) {
            Text("打开微信小程序")
          }
        },
        dismissButton = { TextButton(onClick = { payLoginRequired = false }) { Text("稍后重试") } },
    )
  }
}

/** 底部支付状态条：把「正在拉起微信 / 已唤起 / 未成功」做成一条明确的进度反馈。 */
@Composable
private fun PayStatusTray(
    phase: PayLaunchPhase,
    channel: String?,
    onDismiss: () -> Unit,
) {
  val notice = payLaunchNotice(phase, channel) ?: return
  Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
      InlineNotice(
          kind = notice.kind,
          text = notice.text,
          actionLabel = notice.actionLabel,
          onAction = onDismiss,
      )
    }
  }
}

/** 微信「北京航空航天大学」小程序 AppID（电费缴费等服务的官方入口）。 */
private const val BUAA_MINI_PROGRAM_APPID = "wxf68a40a9f57c8f3f"

// ===== 查询 tab =====

@Composable
private fun QueryPanel(
    uiState: ElectricityUiState,
    onCampusSelect: (String) -> Unit,
    onBuildingSelect: (String) -> Unit,
    onFloorSelect: (String) -> Unit,
    onRoomSelect: (String) -> Unit,
    onMeterSelect: (ElectricityMeter) -> Unit,
    onUseMeterForPay: () -> Unit,
    onRetry: () -> Unit,
) {
  Column(
      modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    if (uiState.isLoadingTree) {
      LoadingBlock(text = "正在加载楼宇数据…")
    } else if (uiState.error != null && uiState.meters.isEmpty()) {
      InlineNotice(
          kind = NoticeKind.Error,
          text = uiState.error,
          actionLabel = "重试",
          onAction = onRetry,
      )
    } else {
      PageSection(title = "选择电表", subtitle = "依次选择校区 → 楼宇 → 楼层 → 房间 → 电表") {
        CascadeDropdown(
            label = "校区",
            options = uiState.campuses,
            selected = uiState.selectedCampus,
            onSelect = onCampusSelect,
        )
        CascadeDropdown(
            label = "楼宇",
            options = uiState.buildings,
            selected = uiState.selectedBuilding,
            enabled = uiState.selectedCampus != null,
            onSelect = onBuildingSelect,
        )
        CascadeDropdown(
            label = "楼层",
            options = uiState.floors,
            selected = uiState.selectedFloor,
            enabled = uiState.selectedBuilding != null,
            onSelect = onFloorSelect,
        )
        CascadeDropdown(
            label = "房间",
            options = uiState.rooms,
            selected = uiState.selectedRoom,
            enabled = uiState.selectedFloor != null,
            onSelect = onRoomSelect,
        )
        CascadeDropdown(
            label = "电表",
            options = uiState.meterOptions,
            selected = uiState.selectedMeter,
            enabled = uiState.selectedRoom != null,
            optionLabel = { "地址: ${it.address} (序列号: ${it.meterNo})" },
            onSelect = onMeterSelect,
        )
      }

      uiState.selectedMeter?.let { meter ->
        PageSection(title = "选中的电表") {
          InfoRow(label = "购电表号", value = meter.identityNo, emphasize = true)
          InfoRow(label = "安装地址", value = meter.address)
          Button(onClick = onUseMeterForPay, modifier = Modifier.fillMaxWidth()) { Text("用此表号去缴费") }
        }
      }
          ?: EmptyState(
              title = "还没选电表",
              description = "选到具体房间后，这里会显示购电表号和地址。",
          )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> CascadeDropdown(
    label: String,
    options: List<T>,
    selected: T?,
    enabled: Boolean = true,
    optionLabel: (T) -> String = { it.toString() },
    onSelect: (T) -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    OutlinedButton(
        onClick = { expanded = true },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            selected?.let(optionLabel) ?: "请选择",
            style = MaterialTheme.typography.bodyLarge,
            color =
                if (selected == null) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurface,
        )
      }
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      options.forEach { option ->
        DropdownMenuItem(
            text = { Text(optionLabel(option)) },
            onClick = {
              onSelect(option)
              expanded = false
            },
        )
      }
    }
  }
}

// ===== 缴费 tab =====

@Composable
private fun PayPanel(
    uiState: ElectricityUiState,
    onMeterNumberChange: (String) -> Unit,
    onHistorySelect: (String) -> Unit,
    onHistoryRemove: (String) -> Unit,
    onQueryMeter: () -> Unit,
    onPowerChange: (String) -> Unit,
    onSubmitPay: (ElectricityPayWay) -> Unit,
    onContinuePendingPay: (ElectricityPayWay) -> Unit,
    onCancelPendingPay: () -> Unit,
) {
  var selectedPayWay by remember { mutableStateOf<ElectricityPayWay?>(null) }
  Column(
      modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    PageSection(title = "购电表号", subtitle = "输入表号，或点历史记录快速填入") {
      OutlinedTextField(
          value = uiState.meterNumber,
          onValueChange = onMeterNumberChange,
          label = { Text("购电表号") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          modifier = Modifier.fillMaxWidth(),
      )
      if (uiState.meterHistory.isNotEmpty()) {
        uiState.meterHistory.forEach { num ->
          AssistChip(
              onClick = { onHistorySelect(num) },
              label = { Text(num) },
              leadingIcon = {
                Icon(
                    LocalAppIcons.current.History,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
              },
              trailingIcon = {
                Icon(
                    LocalAppIcons.current.Close,
                    contentDescription = "删除",
                    modifier = Modifier.size(16.dp).clickable { onHistoryRemove(num) },
                )
              },
              modifier = Modifier.fillMaxWidth(),
          )
        }
      }
      Button(
          onClick = onQueryMeter,
          enabled = uiState.meterNumber.isNotBlank() && !uiState.isLoadingMeter,
          modifier = Modifier.fillMaxWidth(),
      ) {
        if (uiState.isLoadingMeter) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
          Text("查询电表")
        }
      }
    }

    if (uiState.error != null && uiState.meterInfo == null) {
      InlineNotice(kind = NoticeKind.Error, text = uiState.error)
    }

    val info = uiState.meterInfo
    if (info == null) {
      EmptyState(
          title = "先查询一个电表",
          description = "查到余额后，就能在这里直接选电量、拉起微信完成充值。",
      )
      return@Column
    }

    PageSection(title = "电表现状") {
      InfoRow(label = "用电地址", value = info.address ?: "未知")
      InfoRow(label = "剩余电量", value = "${info.remain} 度", emphasize = true)
      InfoRow(label = "电价", value = "${info.price} 元/度")
      InfoRow(label = "读数时间", value = info.readingTime ?: "未知")
    }

    if (uiState.hasPendingOrder) {
      PageSection(title = "未完成订单") {
        InlineNotice(
            kind = NoticeKind.Warning,
            text = "这笔充值还没完成，可以先继续支付，或删掉重新下单。",
        )
        InfoRow(label = "流水号", value = info.serial.orEmpty().ifBlank { "—" })
        PayWaySelector(
            payWays = uiState.payWays,
            selectedPayWay = selectedPayWay,
            onSelect = { selectedPayWay = it },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
              onClick = { selectedPayWay?.let(onContinuePendingPay) },
              enabled = selectedPayWay != null && !uiState.isSubmitting,
              modifier = Modifier.weight(1f),
          ) {
            Text("继续支付")
          }
          OutlinedButton(onClick = onCancelPendingPay, modifier = Modifier.weight(1f)) {
            Text("删除订单")
          }
        }
      }
    } else {
      PageSection(title = "购电量与支付") {
        OutlinedTextField(
            value = uiState.power,
            onValueChange = onPowerChange,
            label = { Text("购电量（度）") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "请输入整数，系统会按表计倍率自动调整实际下发电量。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (uiState.computedPower != null && uiState.computedMoney != null) {
          InfoRow(label = "下发电量", value = "${uiState.computedPower} 度")
          InfoRow(
              label = "应付金额",
              value = "¥${formatMoney(uiState.computedMoney)}",
              emphasize = true,
          )
        }

        PayWaySelector(
            payWays = uiState.payWays,
            selectedPayWay = selectedPayWay,
            onSelect = { selectedPayWay = it },
        )

        Button(
            onClick = { selectedPayWay?.let(onSubmitPay) },
            enabled =
                !uiState.isSubmitting &&
                    (uiState.computedPower ?: 0) >= 1 &&
                    selectedPayWay != null,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
          if (uiState.isSubmitting) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          } else {
            Text("确认支付")
          }
        }
      }
    }
  }
}

/** 支付渠道选择器，与校园卡一致(微信/支付宝)。 */
@Composable
private fun PayWaySelector(
    payWays: List<ElectricityPayWay>,
    selectedPayWay: ElectricityPayWay?,
    onSelect: (ElectricityPayWay) -> Unit,
) {
  if (payWays.isEmpty()) return
  Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
        "选择支付方式",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    payWays.forEach { way ->
      val selected = way.channel == selectedPayWay?.channel
      Row(
          modifier =
              Modifier.fillMaxWidth()
                  .clip(MaterialTheme.shapes.small)
                  .background(
                      if (selected) MaterialTheme.colorScheme.secondaryContainer
                      else MaterialTheme.colorScheme.surfaceVariant
                  )
                  .clickable { onSelect(way) }
                  .padding(horizontal = 16.dp, vertical = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(way.text, style = MaterialTheme.typography.bodyLarge)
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
