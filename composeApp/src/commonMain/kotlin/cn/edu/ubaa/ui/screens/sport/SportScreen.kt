package cn.edu.ubaa.ui.screens.sport

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import cn.edu.ubaa.ui.common.components.InlineNotice
import cn.edu.ubaa.ui.common.components.LoadingBlock
import cn.edu.ubaa.ui.common.components.NoticeKind
import cn.edu.ubaa.ui.common.components.PayChannelDialog
import cn.edu.ubaa.ui.common.components.PayLaunchNoticeDialog
import cn.edu.ubaa.ui.common.components.PayLoginRequiredDialog
import cn.edu.ubaa.ui.common.components.rememberPayLaunch
import cn.edu.ubaa.ui.component.SchemeTriggerWebView
import cn.edu.ubaa.ui.icons.LocalAppIcons
import cn.edu.ubaa.ui.screens.cgyy.CgyyEntryCodeScreen
import cn.edu.ubaa.ui.screens.cgyy.CgyyEntryCodeViewModel
import cn.edu.ubaa.ui.screens.cgyy.CgyyViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SportScreen(
    viewModel: CgyyViewModel,
    modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsState()
  val initialError = uiState.initialError
  val dayInfoError = uiState.dayInfoError
  var showTimePicker by remember { mutableStateOf(false) }
  var showCompanionPicker by remember { mutableStateOf(false) }
  var showGrab by remember { mutableStateOf(false) }
  var showEntryCode by remember { mutableStateOf(false) }
  val grabViewModel: SportGrabViewModel = viewModel(key = "sport-grab") { SportGrabViewModel() }

  Box(modifier = modifier.fillMaxSize()) {
    if (showGrab) {
      // 抢场预选/智能抢场（全屏模式，隐藏正常订场流程）
      SportGrabScreen(
          viewModel = grabViewModel,
          currentSite = uiState.sites.firstOrNull { it.id == uiState.selectedSiteId },
          onExit = { showGrab = false },
      )
    } else if (showEntryCode) {
      // 入场验票「预约码」：独立全屏页（网页同款 /venue/mobile/membership-code），点开才请求
      val entryCodeViewModel = remember { CgyyEntryCodeViewModel() }
      CgyyEntryCodeScreen(
          viewModel = entryCodeViewModel,
          onExit = { showEntryCode = false },
      )
    } else {
      Column(modifier = Modifier.fillMaxSize()) {
        when {
          uiState.isInitialLoading && uiState.sites.isEmpty() ->
              Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                LoadingBlock(text = "正在加载场馆…")
              }
          initialError != null && uiState.sites.isEmpty() ->
              Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                InlineNotice(
                    kind = NoticeKind.Error,
                    text = initialError,
                    actionLabel = "重试",
                    onAction = viewModel::loadInitialData,
                )
              }
          else -> {
            // 抢场预选入口：提前预选第 4 天，开抢日自动锁定/降级
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                  "智能抢场：提前预选第4天，开抢自动锁定",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              TextButton(
                  onClick = {
                    val site = uiState.sites.firstOrNull { it.id == uiState.selectedSiteId }
                    if (site != null) {
                      grabViewModel.openPreSelect(
                          site,
                          uiState.selectedDate,
                          uiState.dayInfo?.availableDates.orEmpty(),
                      )
                    }
                    showGrab = true
                  },
              ) {
                Icon(
                    LocalAppIcons.current.Target,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("抢场")
              }
            }
            SportCategorySelector(
                purposeTypes = uiState.purposeTypes,
                selected = uiState.purposeType,
                onSelect = viewModel::selectSportCategory,
            )
            SportSiteSelector(
                sites = uiState.sites,
                selectedSiteId = uiState.selectedSiteId,
                onSelectSite = viewModel::selectSite,
            )

            SportTimeEntry(
                date = uiState.selectedDate,
                selections = uiState.selections,
                isLoading = uiState.isDayInfoLoading && uiState.dayInfo == null,
                error = dayInfoError,
                onOpen = { showTimePicker = true },
                onRetry = viewModel::refreshReserveData,
            )

            uiState.actionMessage?.let { msg ->
              Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                InlineNotice(kind = NoticeKind.Warning, text = msg)
              }
            }

            SportCompanionEntry(
                buddies = uiState.buddies.content,
                selectedBuddyIds = uiState.selectedBuddyIds,
                isBuddiesLoading = uiState.isBuddiesLoading,
                buddyError = uiState.buddyError,
                onOpen = { showCompanionPicker = true },
                onRefresh = viewModel::loadBuddies,
            )

            val totalFee =
                uiState.dayInfo?.let { info ->
                  uiState.selections.sumOf { sel ->
                    info.spaces
                        .firstOrNull { it.spaceId == sel.spaceId }
                        ?.slots
                        ?.firstOrNull { it.timeId == sel.timeId }
                        ?.orderFee ?: 0.0
                  }
                } ?: 0.0

            SportSubmitBar(
                phone = uiState.phone,
                onPhoneChange = viewModel::updatePhone,
                totalFee = totalFee.takeIf { it > 0 },
                selectedCount = uiState.selections.size,
                isSubmitting = uiState.isSubmitting,
                onSubmit = { clientX, clientY ->
                  viewModel.submitReservation(clientX = clientX, clientY = clientY)
                },
            )

            // 入场验票「预约码」：放底部，避免与顶部抢场入口挤占空间
            TextButton(
                onClick = { showEntryCode = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            ) {
              Icon(
                  LocalAppIcons.current.QrCode,
                  contentDescription = null,
                  modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("预约码（入场验票）")
            }
          }
        }
      }

      uiState.clickWordCaptcha?.let { captcha ->
        uiState.captchaImage?.let { image ->
          SportClickWordCaptchaOverlay(
              captcha = captcha,
              image = image,
              points = uiState.captchaPoints,
              isLoading = uiState.isCaptchaLoading,
              error = uiState.captchaError,
              onTap = viewModel::onCaptchaTap,
              onRefresh = viewModel::refreshClickWordCaptcha,
              onDismiss = viewModel::dismissClickWordCaptcha,
          )
        }
      }

      // 场馆支付：cc-pay 收银台 → 隐藏 WebView 自动唤起微信/支付宝（复用校车/电费同款机制）
      // 真正「准备拉起」：收银台就绪 + 已选渠道 + cc-pay 会话后台预热完成；否则不 start，避免残留「正在拉起…」
      val payCashierUrl = uiState.payCashierUrl
      val payReady = payCashierUrl != null && !uiState.payChannelPending && uiState.ccpayReady
      val pay = rememberPayLaunch(if (payReady) payCashierUrl else null, uiState.payChannel)
      // 新一轮下单进入「选支付方式」时清掉上一轮残留的支付提示（已唤起/失败）
      LaunchedEffect(uiState.payChannelPending) { if (uiState.payChannelPending) pay.reset() }
      if (payReady && payCashierUrl != null) {
        SchemeTriggerWebView(
            cashierUrl = payCashierUrl,
            channel = uiState.payChannel,
            onDiagnose = pay::onDiagnose,
            onSchemeTriggered = pay::onSchemeTriggered,
            onLoginRequired = pay::onLoginRequired,
            // 只清 WebView；pay 状态留到用户确认结果，否则「再试一次」失效
            onConsumed = viewModel::clearVenuePay,
            onTimeout = pay::onTimeout,
        )
      }
      // 支付唤起反馈：首次唤起可能只打开微信不进支付页，这里可重放同一笔订单的 scheme
      PayLaunchNoticeDialog(
          pay = pay,
          onDismiss = {
            pay.reset()
            viewModel.clearVenuePay()
          },
      )
      PayLoginRequiredDialog(
          pay = pay,
          onDismiss = {
            pay.reset()
            viewModel.clearVenuePay()
          },
      )
      if (uiState.payChannelPending && payCashierUrl != null) {
        PayChannelDialog(
            onChooseWx = { viewModel.chooseVenuePayChannel("wx") },
            onChooseAli = { viewModel.chooseVenuePayChannel("ali") },
            onDismiss = {
              pay.reset()
              viewModel.clearVenuePay()
            },
        )
      }
      // 无 cc-pay 收银台时才退回航财通·校园付扫码
      if (payCashierUrl == null) {
        uiState.payResult?.let { pay ->
          SportPayDialog(
              pay = pay,
              payError = uiState.payError,
              isPaying = uiState.isPaying,
              onDismiss = viewModel::dismissPayResult,
          )
        }
      }

      if (showTimePicker) {
        SportTimePickerScreen(
            dayInfo = uiState.dayInfo,
            selections = uiState.selections,
            selectedDate = uiState.selectedDate,
            dates = uiState.dayInfo?.availableDates.orEmpty(),
            onSelectDate = viewModel::selectDate,
            onToggleSlot = viewModel::toggleSlot,
            onDone = { showTimePicker = false },
        )
      }

      if (showCompanionPicker) {
        SportCompanionPickerScreen(
            buddies = uiState.buddies.content,
            selectedBuddyIds = uiState.selectedBuddyIds,
            addBuddyUid = uiState.addBuddyUid,
            isAddingBuddy = uiState.isAddingBuddy,
            isBuddiesLoading = uiState.isBuddiesLoading,
            buddyError = uiState.buddyError,
            buddyAddTick = uiState.buddyAddTick,
            onToggle = viewModel::toggleBuddy,
            onDelete = viewModel::deleteBuddy,
            onUidChange = viewModel::updateAddBuddyUid,
            onAdd = viewModel::addBuddyByUid,
            onRefresh = viewModel::loadBuddies,
            onDone = { showCompanionPicker = false },
        )
      }
    }
  }
}
