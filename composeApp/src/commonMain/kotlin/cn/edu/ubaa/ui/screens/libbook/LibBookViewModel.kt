package cn.edu.ubaa.ui.screens.libbook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.LibBookApi
import cn.edu.ubaa.model.dto.LibBookAreaDetailDto
import cn.edu.ubaa.model.dto.LibBookAreaDto
import cn.edu.ubaa.model.dto.LibBookBookingsResponse
import cn.edu.ubaa.model.dto.LibBookLibraryDto
import cn.edu.ubaa.model.dto.LibBookReserveRequest
import cn.edu.ubaa.model.dto.LibBookSeatDto
import cn.edu.ubaa.model.dto.LibBookTimeSlotDto
import cn.edu.ubaa.model.dto.cancelBlockedMessage
import cn.edu.ubaa.ui.common.state.Loadable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 图书馆预约 UI 状态。
 *
 * 「楼馆 → 分区 → 分区详情/时段 → 座位」是四条各自可加载、但由选中态串起来的数据链：
 * - [libraries]、[areas]、[seats] 各自用 [Loadable] 表达数据 + 加载阶段 + 错误；
 * - [areaDetail] 不是独立加载：它由分区加载链写入，承载可选日期/时段（选中态的来源），因此不进 Loadable；
 * - 选中态（[selectedLibraryId] 等）与数据分开存，便于把「旧选择已失效」回退到新列表里的合法项；
 * - 刷新已有数据时 Loadable 走 `Refreshing` 并保留旧列表，界面据此继续显示加载中的占位。
 */
data class LibBookUiState(
    val libraries: Loadable<List<LibBookLibraryDto>> = Loadable(),
    val areas: Loadable<List<LibBookAreaDto>> = Loadable(),
    val isSubmitting: Boolean = false,
    val areaDetail: LibBookAreaDetailDto? = null,
    val seats: Loadable<List<LibBookSeatDto>> = Loadable(),
    val bookings: Loadable<LibBookBookingsResponse> = Loadable(),
    val selectedLibraryId: String? = null,
    val selectedStoreyId: String? = null,
    val selectedAreaId: String? = null,
    val selectedDay: String = "",
    val selectedSlotId: String? = null,
    val selectedSeatId: String? = null,
    val actionMessage: String? = null,
    val cancelingBookingId: String? = null,
)

@OptIn(ExperimentalTime::class)
class LibBookViewModel(
    private val libBookApi: LibBookApi = LibBookApi(),
    private val currentDateProvider: () -> String = {
      val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
      val month = (now.month.ordinal + 1).toString().padStart(2, '0')
      val day = now.day.toString().padStart(2, '0')
      "${now.year}-$month-$day"
    },
) : ViewModel() {
  private var initialLoadedOnce = false
  private var bookingsLoadedOnce = false

  /**
   * 链路代际：每次「重新选择/重新加载」自增并取消对应在途 Job，回调回来时代际不匹配就丢弃。 网络层可能把取消吞成失败/旧结果（catch Exception），所以只靠
   * Job.cancel 不够，必须配合代际校验。
   */
  private var librariesGeneration = 0
  private var areasGeneration = 0
  private var detailGeneration = 0
  private var seatsGeneration = 0
  private var bookingsGeneration = 0
  private var resetGeneration = 0

  private var librariesJob: Job? = null
  private var areasJob: Job? = null
  private var detailJob: Job? = null
  private var seatsJob: Job? = null
  private var bookingsJob: Job? = null

  private val _uiState = MutableStateFlow(LibBookUiState(selectedDay = currentDateProvider()))
  val uiState: StateFlow<LibBookUiState> = _uiState.asStateFlow()

  fun ensureInitialLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && initialLoadedOnce) return
    loadLibraries()
  }

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    initialLoadedOnce = false
    bookingsLoadedOnce = false
    librariesJob?.cancel()
    librariesJob = null
    areasJob?.cancel()
    areasJob = null
    detailJob?.cancel()
    detailJob = null
    seatsJob?.cancel()
    seatsJob = null
    bookingsJob?.cancel()
    bookingsJob = null
    librariesGeneration++
    areasGeneration++
    detailGeneration++
    seatsGeneration++
    bookingsGeneration++
    resetGeneration++
    _uiState.value = LibBookUiState(selectedDay = _uiState.value.selectedDay)
  }

  fun ensureBookingsLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && bookingsLoadedOnce) return
    loadBookings()
  }

  fun loadLibraries() {
    initialLoadedOnce = true
    // 刷新楼馆会重新解析选中项并重走分区/座位链：先作废旧链。
    librariesJob?.cancel()
    cancelReserveSelectionChain()
    val generation = ++librariesGeneration
    val day = _uiState.value.selectedDay.ifBlank { currentDateProvider() }
    librariesJob =
        viewModelScope.launch {
          val current = _uiState.value
          _uiState.value =
              current.copy(
                  libraries = current.libraries.startLoading(),
                  areas = current.areas.copy(error = null),
                  seats = current.seats.copy(error = null),
                  actionMessage = null,
              )
          libBookApi
              .getLibraries(day)
              .onSuccess { libraries ->
                if (generation != librariesGeneration) return@onSuccess
                val latest = _uiState.value
                val libraryId =
                    latest.selectedLibraryId?.takeIf { id -> libraries.any { it.id == id } }
                        ?: libraries.firstOrNull()?.id
                val storeyId = resolveStoreyId(libraries, libraryId, latest.selectedStoreyId)
                _uiState.value =
                    latest.copy(
                        libraries = latest.libraries.success(libraries),
                        selectedLibraryId = libraryId,
                        selectedStoreyId = storeyId,
                        selectedDay = day,
                    )
                if (libraryId != null) {
                  loadAreas(libraryId, storeyId, day)
                }
              }
              .onFailure { exception ->
                if (generation != librariesGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        libraries = _uiState.value.libraries.failure(exception.message ?: "加载楼馆失败")
                    )
              }
        }
  }

  fun selectLibrary(libraryId: String) {
    val libraries = _uiState.value.libraries.data.orEmpty()
    val storeyId = resolveStoreyId(libraries, libraryId, null)
    cancelReserveSelectionChain()
    _uiState.value =
        _uiState.value.copy(
            selectedLibraryId = libraryId,
            selectedStoreyId = storeyId,
            selectedAreaId = null,
            selectedSlotId = null,
            selectedSeatId = null,
            areas = Loadable(),
            areaDetail = null,
            seats = Loadable(),
            actionMessage = null,
        )
    loadAreas(libraryId, storeyId, _uiState.value.selectedDay.ifBlank { currentDateProvider() })
  }

  fun selectStorey(storeyId: String?) {
    val libraryId = _uiState.value.selectedLibraryId ?: return
    cancelReserveSelectionChain()
    _uiState.value =
        _uiState.value.copy(
            selectedStoreyId = storeyId,
            selectedAreaId = null,
            selectedSlotId = null,
            selectedSeatId = null,
            areaDetail = null,
            // 旧分区的座位不再属于当前选择；分区列表保留给 loadAreas 做 Refreshing（界面仍显示加载中）。
            seats = Loadable(),
            actionMessage = null,
        )
    loadAreas(libraryId, storeyId, _uiState.value.selectedDay.ifBlank { currentDateProvider() })
  }

  fun selectArea(areaId: String) {
    // 作废当前分区详情/座位链（旧分区的响应不能回写到新分区）。
    cancelDetailAndSeats()
    _uiState.value =
        _uiState.value.copy(
            selectedAreaId = areaId,
            selectedSlotId = null,
            selectedSeatId = null,
            seats = Loadable(),
            actionMessage = null,
        )
    loadAreaDetailAndSeats(areaId)
  }

  fun selectSeat(seatId: String) {
    val selected = _uiState.value.seats.data.orEmpty().firstOrNull { it.id == seatId } ?: return
    if (!selected.isAvailable) {
      _uiState.value = _uiState.value.copy(actionMessage = "该座位当前不可预约")
      return
    }
    _uiState.value =
        _uiState.value.copy(
            selectedSeatId = if (_uiState.value.selectedSeatId == seatId) null else seatId,
            actionMessage = null,
        )
  }

  fun submitReservation() {
    val current = _uiState.value
    if (current.isSubmitting) return
    val areaId = current.selectedAreaId ?: return setActionMessage("请先选择分区")
    val seatId = current.selectedSeatId ?: return setActionMessage("请先选择可预约座位")
    val slot = current.selectedSlot ?: return setActionMessage("请先选择预约时段")
    val day = current.selectedDay.ifBlank { currentDateProvider() }
    val resetAtStart = resetGeneration
    viewModelScope.launch {
      _uiState.value = _uiState.value.copy(isSubmitting = true, actionMessage = null)
      libBookApi
          .reserve(
              LibBookReserveRequest(
                  areaId = areaId,
                  seatId = seatId,
                  day = day,
                  segment = slot.id,
                  startTime = slot.start,
                  endTime = slot.end,
              )
          )
          .onSuccess {
            if (resetAtStart != resetGeneration) return@onSuccess
            _uiState.value =
                _uiState.value.copy(
                    isSubmitting = false,
                    selectedSeatId = null,
                    actionMessage = it.message,
                )
            // 仅在用户仍停留在这个分区/时段时刷新座位；期间切走则由新选择的加载链负责。
            val latest = _uiState.value
            if (latest.selectedAreaId == areaId && latest.selectedSlotId == slot.id) {
              loadSeats(areaId, day, slot)
            }
            loadBookings()
          }
          .onFailure {
            if (resetAtStart != resetGeneration) return@onFailure
            _uiState.value =
                _uiState.value.copy(
                    isSubmitting = false,
                    actionMessage = it.message ?: "预约失败",
                )
          }
    }
  }

  fun loadBookings(page: Int = 1, limit: Int = 20) {
    bookingsLoadedOnce = true
    bookingsJob?.cancel()
    val generation = ++bookingsGeneration
    bookingsJob =
        viewModelScope.launch {
          _uiState.value = _uiState.value.copy(bookings = _uiState.value.bookings.startLoading())
          libBookApi
              .getBookings(page, limit)
              .onSuccess {
                if (generation != bookingsGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(
                        bookings = _uiState.value.bookings.success(it),
                    )
              }
              .onFailure {
                if (generation != bookingsGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        bookings = _uiState.value.bookings.failure(it.message ?: "加载预约记录失败"),
                    )
              }
        }
  }

  fun cancelBooking(bookingId: String) {
    val current = _uiState.value
    if (current.cancelingBookingId == bookingId) return
    val booking = current.bookings.data?.bookings.orEmpty().firstOrNull { it.id == bookingId }
    val blockedMessage =
        booking?.cancelBlockedMessage() ?: if (bookingId.isBlank()) "预约记录不存在或已失效，请刷新后重试" else null
    if (blockedMessage != null) {
      setActionMessage(blockedMessage)
      return
    }
    val resetAtStart = resetGeneration
    _uiState.value = current.copy(cancelingBookingId = bookingId, actionMessage = null)
    viewModelScope.launch {
      libBookApi
          .cancelBooking(bookingId)
          .onSuccess {
            if (resetAtStart != resetGeneration) return@onSuccess
            _uiState.value =
                _uiState.value.copy(
                    cancelingBookingId = null,
                    actionMessage = it.message,
                )
            loadBookings(
                _uiState.value.bookings.data?.page ?: 1,
                _uiState.value.bookings.data?.limit ?: 20,
            )
          }
          .onFailure {
            if (resetAtStart != resetGeneration) return@onFailure
            _uiState.value =
                _uiState.value.copy(
                    cancelingBookingId = null,
                    actionMessage = it.message ?: "取消预约失败",
                )
          }
    }
  }

  fun refreshReserveData() {
    val current = _uiState.value
    val areaId = current.selectedAreaId
    val slot = current.selectedSlot
    when {
      areaId != null && slot != null -> loadSeats(areaId, current.selectedDay, slot)
      areaId != null -> loadAreaDetailAndSeats(areaId)
      current.selectedLibraryId != null ->
          loadAreas(current.selectedLibraryId, current.selectedStoreyId, current.selectedDay)
      else -> loadLibraries()
    }
  }

  fun clearActionMessage() {
    _uiState.value = _uiState.value.copy(actionMessage = null)
  }

  private fun loadAreas(libraryId: String, storeyId: String?, day: String) {
    // 分区列表换了，旧分区详情/座位链一律作废。
    areasJob?.cancel()
    cancelDetailAndSeats()
    val generation = ++areasGeneration
    areasJob =
        viewModelScope.launch {
          _uiState.value = _uiState.value.copy(areas = _uiState.value.areas.startLoading())
          libBookApi
              .getAreas(libraryId, storeyId, day)
              .onSuccess { areas ->
                if (generation != areasGeneration) return@onSuccess
                val areaId =
                    _uiState.value.selectedAreaId?.takeIf { id -> areas.any { it.id == id } }
                        ?: areas.firstOrNull()?.id
                _uiState.value =
                    _uiState.value.copy(
                        areas = _uiState.value.areas.success(areas),
                        selectedAreaId = areaId,
                        selectedSeatId = null,
                    )
                if (areaId != null) {
                  loadAreaDetailAndSeats(areaId)
                }
              }
              .onFailure { exception ->
                if (generation != areasGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        areas = _uiState.value.areas.failure(exception.message ?: "加载分区失败")
                    )
              }
        }
  }

  private fun loadAreaDetailAndSeats(areaId: String) {
    detailJob?.cancel()
    seatsJob?.cancel()
    seatsJob = null
    val generation = ++detailGeneration
    // 新分区详情即将加载：旧座位链（若在途）作废，失败/成功都不能再写。
    seatsGeneration++
    detailJob =
        viewModelScope.launch {
          _uiState.value = _uiState.value.copy(seats = _uiState.value.seats.startLoading())
          libBookApi
              .getAreaDetail(areaId)
              .onSuccess { detail ->
                if (generation != detailGeneration) return@onSuccess
                val day =
                    detail.availableDates.firstOrNull()
                        ?: _uiState.value.selectedDay.ifBlank { currentDateProvider() }
                val slot = detail.timeSlots.firstOrNull()
                _uiState.value =
                    _uiState.value.copy(
                        areaDetail = detail,
                        selectedDay = day,
                        selectedSlotId = slot?.id,
                        selectedSeatId = null,
                        // 该分区没有可预约时段：不是座位接口失败，但同样以「无可展示座位」的错误态呈现给界面。
                        seats =
                            if (slot == null) {
                              Loadable(
                                  data = emptyList(),
                                  phase = Loadable.Phase.Failed,
                                  error = "当前分区暂无可预约时段",
                              )
                            } else {
                              Loadable(data = null, phase = Loadable.Phase.Loading)
                            },
                    )
                if (slot != null) {
                  loadSeats(areaId, day, slot)
                }
              }
              .onFailure { exception ->
                if (generation != detailGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        seats = _uiState.value.seats.failure(exception.message ?: "加载分区信息失败")
                    )
              }
        }
  }

  private fun loadSeats(areaId: String, day: String, slot: LibBookTimeSlotDto) {
    seatsJob?.cancel()
    val generation = ++seatsGeneration
    seatsJob =
        viewModelScope.launch {
          _uiState.value = _uiState.value.copy(seats = _uiState.value.seats.startLoading())
          libBookApi
              .getSeats(areaId, day, slot.start, slot.end)
              .onSuccess { seats ->
                if (generation != seatsGeneration) return@onSuccess
                val selectedSeatId =
                    _uiState.value.selectedSeatId?.takeIf { id ->
                      seats.any { it.id == id && it.isAvailable }
                    }
                _uiState.value =
                    _uiState.value.copy(
                        seats = _uiState.value.seats.success(seats),
                        selectedSeatId = selectedSeatId,
                    )
              }
              .onFailure { exception ->
                if (generation != seatsGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        seats = _uiState.value.seats.failure(exception.message ?: "加载座位失败")
                    )
              }
        }
  }

  private fun setActionMessage(message: String) {
    _uiState.value = _uiState.value.copy(actionMessage = message)
  }

  /** 作废并取消「分区 → 分区详情 → 座位」整条选中链（重新选馆/选层/刷新楼馆时调用）。 */
  private fun cancelReserveSelectionChain() {
    areasJob?.cancel()
    areasJob = null
    areasGeneration++
    cancelDetailAndSeats()
  }

  /** 作废并取消分区详情与座位加载。 */
  private fun cancelDetailAndSeats() {
    detailJob?.cancel()
    detailJob = null
    seatsJob?.cancel()
    seatsJob = null
    detailGeneration++
    seatsGeneration++
  }

  private fun resolveStoreyId(
      libraries: List<LibBookLibraryDto>,
      libraryId: String?,
      preferredStoreyId: String?,
  ): String? {
    val storeys = libraries.firstOrNull { it.id == libraryId }?.storeys.orEmpty()
    if (storeys.isEmpty()) return null
    return preferredStoreyId?.takeIf { id -> storeys.any { it.id == id } } ?: storeys.first().id
  }
}

val LibBookUiState.selectedLibrary: LibBookLibraryDto?
  get() = libraries.data.orEmpty().firstOrNull { it.id == selectedLibraryId }

val LibBookUiState.selectedArea: LibBookAreaDto?
  get() = areas.data.orEmpty().firstOrNull { it.id == selectedAreaId }

val LibBookUiState.selectedSlot: LibBookTimeSlotDto?
  get() = areaDetail?.timeSlots?.firstOrNull { it.id == selectedSlotId }

val LibBookUiState.selectedSeat: LibBookSeatDto?
  get() = seats.data.orEmpty().firstOrNull { it.id == selectedSeatId }
