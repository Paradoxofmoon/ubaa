package cn.edu.ubaa.ui

import cn.edu.ubaa.api.feature.LibBookApi
import cn.edu.ubaa.model.dto.LibBookAreaDetailDto
import cn.edu.ubaa.model.dto.LibBookAreaDto
import cn.edu.ubaa.model.dto.LibBookBookingDto
import cn.edu.ubaa.model.dto.LibBookBookingsResponse
import cn.edu.ubaa.model.dto.LibBookCancelResponse
import cn.edu.ubaa.model.dto.LibBookLibraryDto
import cn.edu.ubaa.model.dto.LibBookReserveRequest
import cn.edu.ubaa.model.dto.LibBookReserveResponse
import cn.edu.ubaa.model.dto.LibBookSeatDto
import cn.edu.ubaa.model.dto.LibBookStoreyDto
import cn.edu.ubaa.model.dto.LibBookTimeSlotDto
import cn.edu.ubaa.ui.common.state.Loadable
import cn.edu.ubaa.ui.screens.libbook.LibBookViewModel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class LibBookViewModelTest {
  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `initial load selects first library area slot and loads seats`() = runTest {
    setMainDispatcher(testScheduler)
    val api = FakeLibBookApi()
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("9", state.selectedLibraryId)
    assertEquals("10", state.selectedStoreyId)
    assertEquals("8", state.selectedAreaId)
    assertEquals("seg-1", state.selectedSlotId)
    assertEquals(2, state.seats.data?.size)
    assertEquals(Loadable.Phase.Ready, state.libraries.phase)
    assertEquals(Loadable.Phase.Ready, state.areas.phase)
    assertEquals(Loadable.Phase.Ready, state.seats.phase)
    assertEquals(1, api.librariesCalls)
    assertEquals(1, api.areasCalls)
    assertEquals(1, api.seatsCalls)
  }

  @Test
  fun `submit reservation refreshes seats and bookings`() = runTest {
    setMainDispatcher(testScheduler)
    val api = FakeLibBookApi()
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    advanceUntilIdle()
    viewModel.selectSeat("101")
    viewModel.submitReservation()
    advanceUntilIdle()

    assertEquals(1, api.reserveCalls)
    assertEquals(2, api.seatsCalls)
    assertEquals(1, api.bookingsCalls)
    assertEquals("预约成功", viewModel.uiState.value.actionMessage)
    assertEquals(null, viewModel.uiState.value.selectedSeatId)
  }

  @Test
  fun `cancel booking refreshes bookings`() = runTest {
    setMainDispatcher(testScheduler)
    val api = FakeLibBookApi()
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.loadBookings()
    advanceUntilIdle()
    viewModel.cancelBooking("b1")
    advanceUntilIdle()

    assertEquals(1, api.cancelCalls)
    assertEquals(2, api.bookingsCalls)
    assertTrue(viewModel.uiState.value.actionMessage?.contains("取消") == true)
  }

  @Test
  fun `cancel ended booking is blocked locally without api call`() = runTest {
    setMainDispatcher(testScheduler)
    val api =
        FakeLibBookApi(
            bookings =
                listOf(
                    LibBookBookingDto(
                        id = "b-ended",
                        nameMerge = "一层 / 002",
                        status = "8",
                        statusName = "已结束",
                    )
                )
        )
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.loadBookings()
    advanceUntilIdle()
    viewModel.cancelBooking("b-ended")
    advanceUntilIdle()

    assertEquals(0, api.cancelCalls)
    assertEquals(1, api.bookingsCalls)
    assertEquals("该预约已结束或已取消，无需取消", viewModel.uiState.value.actionMessage)
  }

  @Test
  fun `areas failure is exposed and retry recovers`() = runTest {
    setMainDispatcher(testScheduler)
    val api = configurableApi()
    api.areasFailuresRemaining = 1
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    advanceUntilIdle()

    val failed = viewModel.uiState.value
    assertEquals(Loadable.Phase.Ready, failed.libraries.phase)
    assertEquals(Loadable.Phase.Failed, failed.areas.phase)
    assertEquals("分区接口失败", failed.areas.error)
    assertNull(failed.selectedAreaId)
    assertEquals(Loadable.Phase.Idle, failed.seats.phase)

    viewModel.refreshReserveData()
    advanceUntilIdle()

    val recovered = viewModel.uiState.value
    assertEquals(Loadable.Phase.Ready, recovered.areas.phase)
    assertEquals("8", recovered.selectedAreaId)
    assertEquals(Loadable.Phase.Ready, recovered.seats.phase)
    assertEquals(2, recovered.seats.data?.size)
  }

  @Test
  fun `area detail failure is exposed on seats and retry recovers`() = runTest {
    setMainDispatcher(testScheduler)
    val api = configurableApi()
    api.detailFailuresRemaining = 1
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    advanceUntilIdle()

    val failed = viewModel.uiState.value
    assertEquals(Loadable.Phase.Ready, failed.areas.phase)
    assertEquals("8", failed.selectedAreaId)
    assertNull(failed.areaDetail)
    assertEquals(Loadable.Phase.Failed, failed.seats.phase)
    assertEquals("分区详情失败", failed.seats.error)
    assertNull(failed.selectedSlotId)

    viewModel.refreshReserveData()
    advanceUntilIdle()

    val recovered = viewModel.uiState.value
    assertNotNull(recovered.areaDetail)
    assertEquals("seg-8", recovered.selectedSlotId)
    assertEquals(Loadable.Phase.Ready, recovered.seats.phase)
    assertEquals(2, recovered.seats.data?.size)
  }

  @Test
  fun `area without time slots shows no-slot message without fetching seats`() = runTest {
    setMainDispatcher(testScheduler)
    val api =
        configurableApi(
            detailsByArea = mapOf("8" to detail("8", slotIds = emptyList())),
        )
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertNotNull(state.areaDetail)
    assertNull(state.selectedSlotId)
    assertNull(state.selectedSeatId)
    assertEquals(Loadable.Phase.Failed, state.seats.phase)
    assertEquals("当前分区暂无可预约时段", state.seats.error)
    assertTrue(state.seats.data.isNullOrEmpty())
    assertEquals(0, api.seatsCalls)
  }

  @Test
  fun `selecting another area resets seats and loads that areas detail`() = runTest {
    setMainDispatcher(testScheduler)
    val api = configurableApi()
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    advanceUntilIdle()

    viewModel.selectSeat("101")
    viewModel.selectArea("20")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("20", state.selectedAreaId)
    assertEquals("20", state.areaDetail?.id)
    assertEquals("seg-20", state.selectedSlotId)
    assertNull(state.selectedSeatId)
    assertEquals(listOf("201", "202"), state.seats.data?.map { it.id })
    assertEquals(listOf("seg-20"), state.areaDetail?.timeSlots?.map { it.id })
  }

  @Test
  fun `stale area chain does not overwrite newly selected area`() = runTest {
    setMainDispatcher(testScheduler)
    val api =
        configurableApi(
            detailDelays = mapOf("8" to 300L, "20" to 10L),
        )
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    runCurrent()
    // 初始加载已选中分区 8，但它的详情要 300ms 后才回来。
    assertEquals("8", viewModel.uiState.value.selectedAreaId)
    assertEquals(Loadable.Phase.Loading, viewModel.uiState.value.seats.phase)

    viewModel.selectArea("20")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("20", state.selectedAreaId)
    assertEquals("20", state.areaDetail?.id)
    assertEquals("seg-20", state.selectedSlotId)
    assertEquals(listOf("201", "202"), state.seats.data?.map { it.id })
    // 旧分区的详情后到被丢弃，不能再触发旧分区的座位请求。
    assertEquals(listOf("8", "20"), api.detailRequests)
    assertEquals(listOf("20"), api.seatRequests)
  }

  @Test
  fun `stale library areas do not overwrite newer library selection`() = runTest {
    setMainDispatcher(testScheduler)
    val api =
        configurableApi(
            areasDelayLibraryIds = mapOf("9" to 300L, "10" to 10L),
        )
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    runCurrent()
    assertEquals("9", viewModel.uiState.value.selectedLibraryId)
    assertEquals(Loadable.Phase.Loading, viewModel.uiState.value.areas.phase)

    viewModel.selectLibrary("10")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("10", state.selectedLibraryId)
    assertEquals("20", state.selectedStoreyId)
    assertEquals(listOf("20"), state.areas.data?.map { it.id })
    assertEquals("20", state.selectedAreaId)
    assertEquals("20", state.areaDetail?.id)
    assertEquals(listOf("201", "202"), state.seats.data?.map { it.id })
    // 旧楼馆的分区响应后到被丢弃，不能把选中态拉回 8。
    assertEquals(listOf("9", "10"), api.areaRequestLibraryIds)
    assertEquals(listOf("20"), api.detailRequests)
  }

  @Test
  fun `resetLoadedState cancels in-flight load and discards late responses`() = runTest {
    setMainDispatcher(testScheduler)
    val api = configurableApi()
    api.librariesDelayMs = 300
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    runCurrent()
    viewModel.resetLoadedState()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(Loadable.Phase.Idle, state.libraries.phase)
    assertNull(state.libraries.data)
    assertEquals(Loadable.Phase.Idle, state.areas.phase)
    assertEquals(Loadable.Phase.Idle, state.seats.phase)
    assertNull(state.selectedLibraryId)
    assertEquals(0, api.areasCalls)
  }

  @Test
  fun `submit success does not refresh seats for an area the user already left`() = runTest {
    setMainDispatcher(testScheduler)
    val api = configurableApi()
    api.reserveDelayMs = 100
    val viewModel = LibBookViewModel(api, currentDateProvider = { "2026-05-08" })

    viewModel.ensureInitialLoaded()
    advanceUntilIdle()
    viewModel.selectSeat("101")
    viewModel.submitReservation()
    runCurrent()
    assertTrue(viewModel.uiState.value.isSubmitting)

    // 提交在途时切到另一个分区
    viewModel.selectArea("20")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(1, api.reserveCalls)
    assertEquals("预约成功", state.actionMessage)
    assertFalse(state.isSubmitting)
    assertEquals("20", state.selectedAreaId)
    assertEquals("20", state.areaDetail?.id)
    assertEquals(listOf("201", "202"), state.seats.data?.map { it.id })
    // 首次加载请求过分区 8 的座位；提交成功时用户已切到 20，不得再为旧分区 8 补拉一次座位。
    assertEquals(listOf("8", "20"), api.seatRequests)
    assertEquals(1, api.bookingsCalls)
  }

  private fun setMainDispatcher(scheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
  }

  private fun configurableApi(
      detailsByArea: Map<String, LibBookAreaDetailDto>? = null,
      detailDelays: Map<String, Long> = emptyMap(),
      areasDelayLibraryIds: Map<String, Long> = emptyMap(),
  ): ConfigurableLibBookApi =
      ConfigurableLibBookApi(
          libraries =
              listOf(
                  LibBookLibraryDto(
                      id = "9",
                      name = "学院路校区图书馆",
                      freeNum = 12,
                      totalNum = 100,
                      storeys = listOf(LibBookStoreyDto("10", "一层", 5, 30)),
                  ),
                  LibBookLibraryDto(
                      id = "10",
                      name = "沙河校区图书馆",
                      freeNum = 8,
                      totalNum = 80,
                      storeys = listOf(LibBookStoreyDto("20", "二层", 3, 20)),
                  ),
              ),
          areasByLibrary =
              mapOf(
                  "9" to listOf(area("8", "一层西阅学空间")),
                  "10" to listOf(area("20", "二层东阅学空间")),
              ),
          detailsByArea =
              detailsByArea
                  ?: mapOf(
                      "8" to detail("8"),
                      "20" to detail("20"),
                  ),
          seatsByArea =
              mapOf(
                  "8" to listOf(seat("101"), seat("102")),
                  "20" to listOf(seat("201"), seat("202")),
              ),
          areasDelayLibraryIds = areasDelayLibraryIds,
          detailDelays = detailDelays,
      )
}

private suspend fun delayIgnoringCancellation(ms: Long) {
  try {
    withContext(NonCancellable) { delay(ms) }
  } catch (_: CancellationException) {
    // 模拟真实网络层把取消吞成旧结果：旧响应仍会在自己的时刻回来。
  }
}

private fun area(id: String, name: String): LibBookAreaDto =
    LibBookAreaDto(id = id, name = name, areaName = "学院路", freeNum = 2, totalNum = 10)

private fun detail(id: String, slotIds: List<String> = listOf("seg-$id")): LibBookAreaDetailDto =
    LibBookAreaDetailDto(
        id = id,
        name = "分区$id",
        availableDates = listOf("2026-05-08"),
        timeSlots = slotIds.map { LibBookTimeSlotDto(it, "08:00", "23:00") },
    )

private fun seat(id: String): LibBookSeatDto =
    LibBookSeatDto(id = id, no = id, status = "1", statusName = "空闲")

private class FakeLibBookApi(
    private val bookings: List<LibBookBookingDto> =
        listOf(LibBookBookingDto(id = "b1", nameMerge = "一层 / 101", statusName = "已预约"))
) : LibBookApi() {
  var librariesCalls = 0
  var areasCalls = 0
  var seatsCalls = 0
  var reserveCalls = 0
  var bookingsCalls = 0
  var cancelCalls = 0

  override suspend fun getLibraries(day: String): Result<List<LibBookLibraryDto>> {
    librariesCalls++
    return Result.success(
        listOf(
            LibBookLibraryDto(
                id = "9",
                name = "学院路校区图书馆",
                freeNum = 12,
                totalNum = 100,
                storeys = listOf(LibBookStoreyDto("10", "一层", 5, 30)),
            )
        )
    )
  }

  override suspend fun getAreas(
      premisesId: String,
      storeyId: String?,
      day: String,
  ): Result<List<LibBookAreaDto>> {
    areasCalls++
    return Result.success(
        listOf(
            LibBookAreaDto(
                id = "8",
                name = "一层西阅学空间",
                areaName = "学院路",
                freeNum = 2,
                totalNum = 10,
            )
        )
    )
  }

  override suspend fun getAreaDetail(areaId: String): Result<LibBookAreaDetailDto> =
      Result.success(
          LibBookAreaDetailDto(
              id = areaId,
              name = "一层西阅学空间",
              availableDates = listOf("2026-05-08"),
              timeSlots = listOf(LibBookTimeSlotDto("seg-1", "08:00", "23:00")),
          )
      )

  override suspend fun getSeats(
      areaId: String,
      day: String,
      startTime: String,
      endTime: String,
  ): Result<List<LibBookSeatDto>> {
    seatsCalls++
    return Result.success(
        listOf(
            LibBookSeatDto(id = "101", no = "101", status = "1", statusName = "空闲"),
            LibBookSeatDto(id = "102", no = "102", status = "2", statusName = "已占用"),
        )
    )
  }

  override suspend fun reserve(request: LibBookReserveRequest): Result<LibBookReserveResponse> {
    reserveCalls++
    return Result.success(LibBookReserveResponse(true, "预约成功"))
  }

  override suspend fun getBookings(page: Int, limit: Int): Result<LibBookBookingsResponse> {
    bookingsCalls++
    return Result.success(
        LibBookBookingsResponse(
            bookings = bookings,
            page = page,
            limit = limit,
            total = bookings.size,
        )
    )
  }

  override suspend fun cancelBooking(bookingId: String): Result<LibBookCancelResponse> {
    cancelCalls++
    return Result.success(LibBookCancelResponse(success = true, message = "取消成功"))
  }
}

/** 可配置的图书馆 API 假实现：支持按馆/分区设置延迟、按次数注入失败，并记录请求序列。 */
private class ConfigurableLibBookApi(
    private val libraries: List<LibBookLibraryDto>,
    private val areasByLibrary: Map<String, List<LibBookAreaDto>>,
    private val detailsByArea: Map<String, LibBookAreaDetailDto>,
    private val seatsByArea: Map<String, List<LibBookSeatDto>>,
    private val areasDelayLibraryIds: Map<String, Long> = emptyMap(),
    private val detailDelays: Map<String, Long> = emptyMap(),
) : LibBookApi() {
  var librariesDelayMs = 0L
  var areasFailuresRemaining = 0
  var detailFailuresRemaining = 0
  var reserveDelayMs = 0L

  var librariesCalls = 0
    private set

  var areasCalls = 0
    private set

  var seatsCalls = 0
    private set

  var reserveCalls = 0
    private set

  var bookingsCalls = 0
    private set

  val areaRequestLibraryIds = mutableListOf<String>()
  val detailRequests = mutableListOf<String>()
  val seatRequests = mutableListOf<String>()

  override suspend fun getLibraries(day: String): Result<List<LibBookLibraryDto>> {
    librariesCalls++
    if (librariesDelayMs > 0) delayIgnoringCancellation(librariesDelayMs)
    return Result.success(libraries)
  }

  override suspend fun getAreas(
      premisesId: String,
      storeyId: String?,
      day: String,
  ): Result<List<LibBookAreaDto>> {
    areasCalls++
    areaRequestLibraryIds += premisesId
    val delayMs = areasDelayLibraryIds[premisesId] ?: 0L
    if (delayMs > 0) delayIgnoringCancellation(delayMs)
    if (areasFailuresRemaining > 0) {
      areasFailuresRemaining--
      return Result.failure(IllegalStateException("分区接口失败"))
    }
    return Result.success(areasByLibrary[premisesId].orEmpty())
  }

  override suspend fun getAreaDetail(areaId: String): Result<LibBookAreaDetailDto> {
    detailRequests += areaId
    val delayMs = detailDelays[areaId] ?: 0L
    if (delayMs > 0) delayIgnoringCancellation(delayMs)
    if (detailFailuresRemaining > 0) {
      detailFailuresRemaining--
      return Result.failure(IllegalStateException("分区详情失败"))
    }
    return Result.success(
        detailsByArea[areaId] ?: return Result.failure(IllegalStateException("未配置分区 $areaId 的详情"))
    )
  }

  override suspend fun getSeats(
      areaId: String,
      day: String,
      startTime: String,
      endTime: String,
  ): Result<List<LibBookSeatDto>> {
    seatsCalls++
    seatRequests += areaId
    return Result.success(seatsByArea[areaId].orEmpty())
  }

  override suspend fun reserve(request: LibBookReserveRequest): Result<LibBookReserveResponse> {
    reserveCalls++
    if (reserveDelayMs > 0) delay(reserveDelayMs)
    return Result.success(LibBookReserveResponse(true, "预约成功"))
  }

  override suspend fun getBookings(page: Int, limit: Int): Result<LibBookBookingsResponse> {
    bookingsCalls++
    return Result.success(
        LibBookBookingsResponse(bookings = emptyList(), page = page, limit = limit)
    )
  }

  override suspend fun cancelBooking(bookingId: String): Result<LibBookCancelResponse> =
      Result.success(LibBookCancelResponse(success = true, message = "取消成功"))
}
