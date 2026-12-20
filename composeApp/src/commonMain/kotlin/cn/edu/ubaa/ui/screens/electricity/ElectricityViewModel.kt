package cn.edu.ubaa.ui.screens.electricity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.local.ensureCcpaySession
import cn.edu.ubaa.api.local.extractCashierUrl
import cn.edu.ubaa.api.network.DebugFileSink
import cn.edu.ubaa.api.network.platformLog
import cn.edu.ubaa.api.storage.MeterNumberStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 电费购电 UI 状态。 */
data class ElectricityUiState(
    // ---- 电表查询 tab ----
    val isLoadingTree: Boolean = false,
    val meters: List<ElectricityMeter> = emptyList(),
    val campuses: List<String> = emptyList(),
    val buildings: List<String> = emptyList(),
    val floors: List<String> = emptyList(),
    val rooms: List<String> = emptyList(),
    val meterOptions: List<ElectricityMeter> = emptyList(),
    val selectedCampus: String? = null,
    val selectedBuilding: String? = null,
    val selectedFloor: String? = null,
    val selectedRoom: String? = null,
    val selectedMeter: ElectricityMeter? = null,
    // ---- 电费缴费 tab ----
    val meterNumber: String = "",
    val meterHistory: List<String> = emptyList(),
    val isLoadingMeter: Boolean = false,
    val meterInfo: ElectricityMeterInfo? = null,
    val power: String = "",
    val computedPower: Int? = null,
    val computedMoney: Double? = null,
    val isSubmitting: Boolean = false,
    val payUrl: String? = null,
    // ---- cc-pay 收银台支付(复用校园卡隐藏WebView自动唤起) ----
    val pendingCashierUrl: String? = null,
    val pendingChannel: String? = null,
    // 收银台地址已就绪、等待用户在弹窗里选支付方式（微信/支付宝）时：暂不渲染 WebView
    val payChannelPending: Boolean = false,
    // ---- 公共 ----
    val error: String? = null,
) {
  val hasPendingOrder: Boolean
    get() = meterInfo?.payUrl != null
}

/**
 * 电费后端抽象：把 HTTP 客户端包一层，仅为了在测试里替换查询（loadMeterTree/queryMeter）与支付调用； 生产实现 [ElectricityApiBackend]
 * 原样转发到 [ElectricityApi]，不改变任何请求/支付语义。
 */
internal interface ElectricityBackend {
  suspend fun fetchMeterTree(refresh: Boolean = false): List<ElectricityMeter>

  suspend fun fetchMeterInfo(meterId: String): ElectricityMeterInfo

  suspend fun submitPay(meterId: Int, writePower: Int): ElectricityPayResult

  suspend fun cancelPay(id: Int, serial: String)

  fun close()
}

private class ElectricityApiBackend(private val api: ElectricityApi) : ElectricityBackend {
  override suspend fun fetchMeterTree(refresh: Boolean): List<ElectricityMeter> =
      api.fetchMeterTree(refresh)

  override suspend fun fetchMeterInfo(meterId: String): ElectricityMeterInfo =
      api.fetchMeterInfo(meterId)

  override suspend fun submitPay(meterId: Int, writePower: Int): ElectricityPayResult =
      api.submitPay(meterId, writePower)

  override suspend fun cancelPay(id: Int, serial: String) = api.cancelPay(id, serial)

  override fun close() = api.close()
}

/** 电费购电 ViewModel。直连 shsd.buaa.edu.cn，不依赖 shared ApiFactory。 */
class ElectricityViewModel
internal constructor(
    private val api: ElectricityBackend,
    /** cc-pay 会话预热（生产 = ensureCcpaySession；测试注入空实现，避免发真实请求）。 */
    private val ensurePaySession: suspend () -> Unit = { ensureCcpaySession() },
) : ViewModel() {
  /** 生产入口：直连 shsd.buaa.edu.cn。 */
  constructor() : this(ElectricityApiBackend(ElectricityApi()))

  private var meterTreeJob: Job? = null
  private var meterTreeGeneration = 0
  private var meterQueryJob: Job? = null
  private var meterQueryGeneration = 0

  private val _state = MutableStateFlow(ElectricityUiState())
  val state: StateFlow<ElectricityUiState> = _state.asStateFlow()

  init {
    _state.value = _state.value.copy(meterHistory = MeterNumberStore.getAll())
    loadMeterTree()
  }

  fun clearError() {
    _state.value = _state.value.copy(error = null)
  }

  // ===== 查询 tab =====

  fun loadMeterTree() {
    // 重复/并发加载：取消上一轮，旧响应即使吞掉取消返回也因代际不匹配被丢弃。
    meterTreeJob?.cancel()
    val generation = ++meterTreeGeneration
    _state.value = _state.value.copy(isLoadingTree = true, error = null)
    meterTreeJob =
        viewModelScope.launch {
          runCatching { api.fetchMeterTree() }
              .onSuccess { meters ->
                if (generation != meterTreeGeneration) return@onSuccess
                val campuses = meters.map { it.campus }.distinct().sorted()
                _state.value =
                    _state.value.copy(
                        isLoadingTree = false,
                        meters = meters,
                        campuses = campuses,
                    )
              }
              .onFailure { e ->
                if (generation != meterTreeGeneration) return@onFailure
                _state.value =
                    _state.value.copy(
                        isLoadingTree = false,
                        error = e.message ?: "用电查询数据加载失败",
                    )
              }
        }
  }

  fun onCampusSelect(campus: String) {
    val buildings =
        _state.value.meters.filter { it.campus == campus }.map { it.building }.distinct().sorted()
    _state.value =
        _state.value.copy(
            selectedCampus = campus,
            buildings = buildings,
            floors = emptyList(),
            rooms = emptyList(),
            meterOptions = emptyList(),
            selectedBuilding = null,
            selectedFloor = null,
            selectedRoom = null,
            selectedMeter = null,
        )
  }

  fun onBuildingSelect(building: String) {
    val s = _state.value
    val floors =
        s.meters
            .filter { it.campus == s.selectedCampus && it.building == building }
            .map { it.floor }
            .distinct()
            .sorted()
    _state.value =
        s.copy(
            selectedBuilding = building,
            floors = floors,
            rooms = emptyList(),
            meterOptions = emptyList(),
            selectedFloor = null,
            selectedRoom = null,
            selectedMeter = null,
        )
  }

  fun onFloorSelect(floor: String) {
    val s = _state.value
    val rooms =
        s.meters
            .filter {
              it.campus == s.selectedCampus &&
                  it.building == s.selectedBuilding &&
                  it.floor == floor
            }
            .map { it.room }
            .distinct()
            .sorted()
    _state.value =
        s.copy(
            selectedFloor = floor,
            rooms = rooms,
            meterOptions = emptyList(),
            selectedRoom = null,
            selectedMeter = null,
        )
  }

  fun onRoomSelect(room: String) {
    val s = _state.value
    val meterOptions =
        s.meters.filter {
          it.campus == s.selectedCampus &&
              it.building == s.selectedBuilding &&
              it.floor == s.selectedFloor &&
              it.room == room
        }
    _state.value = s.copy(selectedRoom = room, meterOptions = meterOptions, selectedMeter = null)
  }

  fun onMeterSelect(meter: ElectricityMeter) {
    _state.value = _state.value.copy(selectedMeter = meter)
  }

  /** 把查询到电表的 identityNo 填入缴费 tab 并自动查询。 */
  fun useSelectedMeterForPay() {
    val identityNo = _state.value.selectedMeter?.identityNo ?: return
    onMeterNumberChange(identityNo)
    queryMeter()
  }

  // ===== 缴费 tab =====

  fun onMeterNumberChange(value: String) {
    // 表号变了：作废在途查询并清掉 loading，旧表号的响应不能再写回 meterInfo（否则后续下单会针对错误表号）。
    meterQueryJob?.cancel()
    meterQueryJob = null
    meterQueryGeneration++
    _state.value =
        _state.value.copy(
            meterNumber = value,
            isLoadingMeter = false,
            meterInfo = null,
            payUrl = null,
            pendingCashierUrl = null,
            pendingChannel = null,
            payChannelPending = false,
            power = "",
            computedPower = null,
            computedMoney = null,
        )
  }

  fun onHistorySelect(num: String) {
    onMeterNumberChange(num)
    queryMeter()
  }

  fun onHistoryRemove(num: String) {
    MeterNumberStore.remove(num)
    _state.value = _state.value.copy(meterHistory = MeterNumberStore.getAll())
  }

  /** 查询电表信息（余额、电价、倍率）。连续查询/切换表号时只保留最新一次的结果。 */
  fun queryMeter() {
    val number = _state.value.meterNumber.trim()
    if (number.isBlank()) {
      _state.value = _state.value.copy(error = "请输入购电表号")
      return
    }
    meterQueryJob?.cancel()
    val generation = ++meterQueryGeneration
    _state.value = _state.value.copy(isLoadingMeter = true, error = null, meterInfo = null)
    meterQueryJob =
        viewModelScope.launch {
          runCatching { api.fetchMeterInfo(number) }
              .onSuccess { info ->
                if (generation != meterQueryGeneration) return@onSuccess
                MeterNumberStore.add(number)
                _state.value =
                    _state.value.copy(
                        isLoadingMeter = false,
                        meterInfo = info,
                        meterHistory = MeterNumberStore.getAll(),
                    )
              }
              .onFailure { e ->
                if (generation != meterQueryGeneration) return@onFailure
                _state.value =
                    _state.value.copy(isLoadingMeter = false, error = e.message ?: "查询电表失败")
              }
        }
  }

  fun onPowerChange(value: String) {
    val info = _state.value.meterInfo
    if (info == null) {
      _state.value = _state.value.copy(power = value)
      return
    }
    val pwr = value.toIntOrNull()
    if (pwr == null) {
      _state.value = _state.value.copy(power = value, computedPower = null, computedMoney = null)
      return
    }
    compute(pwr)
  }

  private fun compute(requestedPower: Int) {
    val info = _state.value.meterInfo ?: return
    val ct = if (info.ct > 0) info.ct else 1
    val writePower = requestedPower / ct
    val actualPower = writePower * ct
    val money = actualPower * info.price
    _state.value =
        _state.value.copy(
            power = actualPower.toString(),
            computedPower = writePower,
            computedMoney = money,
        )
  }

  /**
   * 确认支付：先建 cc-pay 会话，再创建订单（渠道无关），解析收银台地址后进入「选择支付方式」弹窗； 用户在弹窗里选完微信/支付宝才渲染隐藏收银台 WebView
   * 自动唤起——与校园网/校车/场馆流程一致。
   */
  fun submitPay() {
    val s = _state.value
    val info = s.meterInfo ?: return
    val writePower = s.computedPower ?: s.power.toIntOrNull()
    if (writePower == null || writePower < 1) {
      _state.value = s.copy(error = "购电量必须是大于 0 的整数")
      return
    }

    _state.value =
        s.copy(
            isSubmitting = true,
            error = null,
            pendingCashierUrl = null,
            pendingChannel = null,
            payChannelPending = false,
        )
    viewModelScope.launch {
      runCatching {
            // 1. 建立 cc-pay 会话(复用校园卡同一套 CAS SSO)，避免跳出去重新登录
            ensurePaySession()
            // 2. 下单，拿到原始 payUrl(pass.cc-pay.cn/login?backUrl=...cashier?id=xxx)
            when (val result = api.submitPay(info.id, writePower)) {
              is ElectricityPayResult.Success -> {
                // 3. 解析真正的收银台地址
                val cashierUrl = extractCashierUrl(result.payUrl) ?: result.payUrl
                platformLog("ELECPAY", "submitPay raw=${result.payUrl} resolved=$cashierUrl")
                DebugFileSink.write(
                    "elec_pay_url.txt",
                    "raw=${result.payUrl}\nresolved=$cashierUrl",
                )
                cashierUrl
              }
              is ElectricityPayResult.Failure -> throw ElectricityException(result.message)
            }
          }
          .onSuccess { cashierUrl ->
            _state.value =
                _state.value.copy(
                    isSubmitting = false,
                    pendingCashierUrl = cashierUrl,
                    pendingChannel = null,
                    payChannelPending = cashierUrl.isNotBlank(),
                    error = if (cashierUrl.isBlank()) "未获取到收银台地址" else null,
                )
          }
          .onFailure { e ->
            _state.value =
                _state.value.copy(isSubmitting = false, error = e.message ?: "下单失败，请稍后重试")
          }
    }
  }

  /** 用户在弹窗里选定支付渠道（wx / ali）：记下渠道并结束「待选」态，隐藏收银台 WebView 随即拉起支付。 */
  fun choosePayChannel(channel: String) {
    val current = _state.value
    if (current.pendingCashierUrl.isNullOrBlank()) return
    _state.value =
        current.copy(
            pendingChannel = if (channel == "ali") "ali" else "wx",
            payChannelPending = false,
        )
  }

  /** 取消本轮支付（弹窗点取消/点外部）：放弃收银台；未完成订单仍保留在「未完成订单」里可继续支付。 */
  fun dismissPayChannel() {
    clearPendingPay()
  }

  /** 清理隐藏 WebView 支付状态(支付已处理完成)。 */
  fun clearPendingPay() {
    _state.value =
        _state.value.copy(
            pendingCashierUrl = null,
            pendingChannel = null,
            payChannelPending = false,
        )
  }

  /** 继续支付未完成订单：解析收银台地址后进入「选择支付方式」弹窗，选完渠道才拉起收银台。 */
  fun continuePendingPay() {
    val url = _state.value.meterInfo?.payUrl
    if (url == null) return
    _state.value =
        _state.value.copy(
            isSubmitting = true,
            error = null,
            pendingCashierUrl = null,
            pendingChannel = null,
            payChannelPending = false,
        )
    viewModelScope.launch {
      runCatching {
            // 建立 cc-pay 会话 + 解析收银台地址
            ensurePaySession()
            val cashierUrl = extractCashierUrl(url) ?: url
            platformLog("ELECPAY", "continuePay raw=$url resolved=$cashierUrl")
            DebugFileSink.write("elec_pay_url.txt", "raw=$url\nresolved=$cashierUrl")
            cashierUrl
          }
          .onSuccess { cashierUrl ->
            _state.value =
                _state.value.copy(
                    isSubmitting = false,
                    pendingCashierUrl = cashierUrl,
                    pendingChannel = null,
                    payChannelPending = cashierUrl.isNotBlank(),
                    error = if (cashierUrl.isBlank()) "未获取到收银台地址" else null,
                )
          }
          .onFailure { e ->
            _state.value =
                _state.value.copy(isSubmitting = false, error = e.message ?: "继续支付失败，请稍后重试")
          }
    }
  }

  /** 取消未完成订单。 */
  fun cancelPendingPay() {
    val info = _state.value.meterInfo ?: return
    val serial = info.serial ?: return
    viewModelScope.launch {
      runCatching { api.cancelPay(info.id, serial) }
          .onSuccess { _ ->
            _state.value = _state.value.copy(meterInfo = null)
            queryMeter()
          }
          .onFailure { e -> _state.value = _state.value.copy(error = e.message ?: "取消订单失败") }
    }
  }

  override fun onCleared() {
    api.close()
  }
}
