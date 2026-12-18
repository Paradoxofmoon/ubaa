package cn.edu.ubaa.ui.screens.schedule

import cn.edu.ubaa.api.feature.ScheduleApi
import cn.edu.ubaa.api.feature.ScheduleApiBackend
import cn.edu.ubaa.api.storage.ScheduleCacheStore
import cn.edu.ubaa.api.storage.ScheduleSnapshotStore
import cn.edu.ubaa.model.dto.ExamArrangementData
import cn.edu.ubaa.model.dto.Term
import cn.edu.ubaa.model.dto.TodayClass
import cn.edu.ubaa.model.dto.Week
import cn.edu.ubaa.model.dto.WeeklySchedule
import cn.edu.ubaa.repository.TermRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext

/**
 * ScheduleViewModel 过期回写与加载态归属的竞态测试。
 *
 * 所有慢响应都通过 [delayIgnoringCancellation] 模拟 shared 网络层的真实行为： CancellationException 被吞成
 * Result.failure（或继续返回旧结果）， 用来验证 ViewModel 的代际校验能挡住「已取消/已过期但仍在回调」的响应。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleViewModelRaceTest {
  @BeforeTest
  fun setUp() {
    ScheduleCacheStore.clear()
    ScheduleSnapshotStore.clear()
  }

  @AfterTest
  fun tearDown() {
    ScheduleCacheStore.clear()
    ScheduleSnapshotStore.clear()
    Dispatchers.resetMain()
  }

  @Test
  fun `switching term discards stale weeks response and keeps new selection`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = sampleTerm("2024-2025-1", selected = false)
    val termB = sampleTerm("2025-2026-2", selected = true)
    val weeksA = listOf(sampleWeek(termA.itemCode, serialNumber = 1, curWeek = true))
    val weeksB = listOf(sampleWeek(termB.itemCode, serialNumber = 3, curWeek = true))
    val backend =
        FakeScheduleBackend().apply {
          weeksHandler = { term ->
            if (term == termA.itemCode) {
              delayIgnoringCancellation(300)
              Result.success(weeksA)
            } else {
              Result.success(weeksB)
            }
          }
        }
    val viewModel = createViewModel(backend)

    viewModel.selectTerm(termA)
    runCurrent()
    viewModel.selectTerm(termB)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(termB, state.selectedTerm)
    assertEquals(weeksB, state.weeks)
    assertEquals(3, state.selectedWeek?.serialNumber)
    assertEquals(termB.itemCode, state.selectedWeek?.term)
    assertEquals(termB.itemCode, state.weeklySchedule?.code)
    assertEquals("${termB.itemCode}-3", state.weeklySchedule?.name)
    assertNull(state.error)
    assertFalse(state.isLoading)
    assertEquals(listOf(termA.itemCode, termB.itemCode), backend.weekRequests)
  }

  @Test
  fun `switching term during background reconcile discards old term schedule`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = sampleTerm("2024-2025-1", selected = false)
    val termB = sampleTerm("2025-2026-2", selected = true)
    val weekA1 = sampleWeek(termA.itemCode, serialNumber = 1, curWeek = true)
    val weekB1 = sampleWeek(termB.itemCode, serialNumber = 1, curWeek = true)
    val backend =
        FakeScheduleBackend().apply {
          weeksHandler = { term ->
            Result.success(if (term == termA.itemCode) listOf(weekA1) else listOf(weekB1))
          }
          weeklyHandler = { term, week ->
            if (term == termA.itemCode) {
              delayIgnoringCancellation(300)
              Result.success(sampleSchedule(term, week, name = "旧学期-$term-$week"))
            } else {
              Result.success(sampleSchedule(term, week))
            }
          }
        }
    val viewModel = createViewModel(backend)

    viewModel.selectTerm(termA)
    runCurrent()
    // 此时 A 学期正在后台核对当前周课表（慢、吞取消）；切到 B 学期。
    viewModel.selectTerm(termB)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(termB, state.selectedTerm)
    assertEquals(listOf(weekB1), state.weeks)
    assertEquals(weekB1, state.selectedWeek)
    assertEquals(termB.itemCode, state.weeklySchedule?.code)
    assertEquals("${termB.itemCode}-1", state.weeklySchedule?.name)
    assertNull(state.error)
    assertFalse(state.isLoading)
  }

  @Test
  fun `old term refreshAllWeeks cannot overwrite new term schedule with same week serial`() =
      runTest {
        setMainDispatcher(testScheduler)
        val termA = sampleTerm("2024-2025-1", selected = false)
        val termB = sampleTerm("2025-2026-2", selected = true)
        val weekA1 = sampleWeek(termA.itemCode, serialNumber = 1, curWeek = true)
        val weekA2 = sampleWeek(termA.itemCode, serialNumber = 2)
        val weekA3 = sampleWeek(termA.itemCode, serialNumber = 3)
        val weekB2 = sampleWeek(termB.itemCode, serialNumber = 2, curWeek = true)
        // 缓存里 A 学期第 1 周是旧数据 → 后台核对发现变动，触发 refreshAllWeeks。
        ScheduleCacheStore.updateWeeklySchedule(
            termA,
            weekA1,
            sampleSchedule(termA.itemCode, 1, name = "旧缓存A1"),
        )

        var a2Calls = 0
        val backend =
            FakeScheduleBackend().apply {
              weeksHandler = { term ->
                Result.success(
                    if (term == termA.itemCode) listOf(weekA1, weekA2, weekA3) else listOf(weekB2)
                )
              }
              weeklyHandler = { term, week ->
                if (term == termA.itemCode && week == 2) {
                  a2Calls++
                  if (a2Calls == 1) {
                    // 邻近周检测：快
                    Result.success(sampleSchedule(term, week, name = "A2-nearby"))
                  } else {
                    // refreshAllWeeks 里的慢请求：吞掉取消后仍会返回
                    delayIgnoringCancellation(300)
                    Result.success(sampleSchedule(term, week, name = "A2-refresh"))
                  }
                } else {
                  Result.success(sampleSchedule(term, week, name = "$term-$week"))
                }
              }
            }
        val viewModel = createViewModel(backend)

        viewModel.selectTerm(termA)
        runCurrent()
        // 此时 A 学期的 refreshAllWeeks 正卡在第 2 周（慢、吞取消）；切到 B 学期（当前周也是第 2 周）。
        viewModel.selectTerm(termB)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(termB, state.selectedTerm)
        assertEquals(listOf(weekB2), state.weeks)
        assertEquals(weekB2, state.selectedWeek)
        // 旧实现只比较周序号（2 == 2），会把 A 学期的课表写进 B 学期的展示态。
        assertEquals(termB.itemCode, state.weeklySchedule?.code)
        assertEquals("${termB.itemCode}-2", state.weeklySchedule?.name)
        assertNull(state.error)
        assertFalse(state.isLoading)
      }

  @Test
  fun `switching week discards stale schedule response`() = runTest {
    setMainDispatcher(testScheduler)
    val term = sampleTerm("2025-2026-2", selected = true)
    val week1 = sampleWeek(term.itemCode, serialNumber = 1, curWeek = true)
    val week3 = sampleWeek(term.itemCode, serialNumber = 3)
    val week5 = sampleWeek(term.itemCode, serialNumber = 5)
    var slowWeek: Int? = null
    val backend =
        FakeScheduleBackend().apply {
          weeksHandler = { Result.success(listOf(week1, week3, week5)) }
          weeklyHandler = { t, w ->
            if (w == slowWeek) {
              delayIgnoringCancellation(300)
              Result.success(sampleSchedule(t, w, name = "旧调度-$t-$w"))
            } else {
              Result.success(sampleSchedule(t, w))
            }
          }
        }
    val viewModel = createViewModel(backend)

    viewModel.selectTerm(term)
    advanceUntilIdle()
    assertEquals(week1, viewModel.uiState.value.selectedWeek)

    // 清缓存避免周课表直接命中缓存；放慢第 3 周响应。
    ScheduleCacheStore.clear()
    slowWeek = 3
    viewModel.selectWeek(week3)
    runCurrent()
    viewModel.selectWeek(week5)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(week5, state.selectedWeek)
    assertEquals(term.itemCode, state.weeklySchedule?.code)
    assertEquals("${term.itemCode}-5", state.weeklySchedule?.name)
    assertNull(state.error)
    assertFalse(state.isLoading)
  }

  @Test
  fun `resetLoadedState cancels in-flight loads and discards late responses`() = runTest {
    setMainDispatcher(testScheduler)
    val term = sampleTerm("2025-2026-2", selected = true)
    val week = sampleWeek(term.itemCode, serialNumber = 4, curWeek = true)
    val todayClass = TodayClass(bizName = "高等数学", place = "A101", time = "08:00", shortName = "高数")
    var termAttempts = 0
    val backend =
        FakeScheduleBackend().apply {
          termsHandler = {
            termAttempts++
            delayIgnoringCancellation(300)
            // 首次请求（会被 reset 取消）失败，避免 TermRepository 缓存干扰后续「重新加载」断言。
            if (termAttempts == 1) {
              Result.failure(IllegalStateException("旧请求失败"))
            } else {
              Result.success(listOf(term))
            }
          }
          weeksHandler = { Result.success(listOf(week)) }
          todayHandler = {
            delayIgnoringCancellation(300)
            Result.success(listOf(todayClass))
          }
        }
    val viewModel = createViewModel(backend)

    viewModel.loadTerms()
    viewModel.loadTodaySchedule()
    viewModel.ensureCurrentWeekLoaded()
    runCurrent()
    assertTrue(viewModel.uiState.value.isLoading)
    assertTrue(viewModel.todayScheduleState.value.isLoading)
    assertTrue(viewModel.hasTodayLoaded())
    assertEquals(1, backend.termCalls)

    viewModel.resetLoadedState()

    assertEquals(ScheduleUiState(), viewModel.uiState.value)
    assertEquals(TodayScheduleState(), viewModel.todayScheduleState.value)
    assertFalse(viewModel.hasTodayLoaded())
    assertFalse(viewModel.hasCurrentWeekLoaded())

    advanceUntilIdle()

    // 旧请求即使吞掉取消在 300ms 后返回，也不能写回任何状态或加载标记。
    assertEquals(ScheduleUiState(), viewModel.uiState.value)
    assertEquals(TodayScheduleState(), viewModel.todayScheduleState.value)
    assertFalse(viewModel.hasTodayLoaded())
    assertFalse(viewModel.hasCurrentWeekLoaded())
    assertEquals(1, backend.termCalls)

    // 重置后重新加载仍正常工作（ensureScheduleLoaded 会真正重新发起请求，而不是被旧标记拦住）。
    viewModel.ensureScheduleLoaded()
    viewModel.ensureTodayLoaded()
    viewModel.ensureCurrentWeekLoaded()
    advanceUntilIdle()

    assertEquals(2, backend.termCalls)
    assertTrue(viewModel.hasTodayLoaded())
    assertTrue(viewModel.hasCurrentWeekLoaded())
    assertEquals(listOf(term), viewModel.uiState.value.terms)
    assertEquals(term, viewModel.uiState.value.selectedTerm)
    assertEquals(week, viewModel.uiState.value.selectedWeek)
    assertEquals(listOf(todayClass), viewModel.todayScheduleState.value.todayClasses)
    assertNull(viewModel.uiState.value.error)
    assertNull(viewModel.todayScheduleState.value.error)
  }

  @Test
  fun `stale failure does not clear loading or overwrite error of newer week selection`() =
      runTest {
        setMainDispatcher(testScheduler)
        val term = sampleTerm("2025-2026-2", selected = true)
        val week1 = sampleWeek(term.itemCode, serialNumber = 1, curWeek = true)
        val week2 = sampleWeek(term.itemCode, serialNumber = 2)
        val week3 = sampleWeek(term.itemCode, serialNumber = 3)
        val backend =
            FakeScheduleBackend().apply {
              weeksHandler = { Result.success(listOf(week1, week2, week3)) }
              weeklyHandler = { t, w ->
                when (w) {
                  // 第 2 周旧请求：100ms 后失败且吞掉取消
                  2 -> {
                    delayIgnoringCancellation(100)
                    Result.failure(IllegalStateException("第2周加载失败"))
                  }
                  // 第 3 周新请求：300ms 后成功且吞掉取消
                  3 -> {
                    delayIgnoringCancellation(300)
                    Result.success(sampleSchedule(t, w))
                  }
                  else -> Result.success(sampleSchedule(t, w))
                }
              }
            }
        val viewModel = createViewModel(backend)
        viewModel.selectTerm(term)
        advanceUntilIdle()

        ScheduleCacheStore.clear()
        viewModel.selectWeek(week2)
        runCurrent()
        viewModel.selectWeek(week3)
        runCurrent()
        advanceTimeBy(150)
        runCurrent()

        // 第 2 周的旧请求失败后：不能写 error，也不能把第 3 周仍在进行的加载态结束掉。
        assertTrue(viewModel.uiState.value.isLoading)
        assertNull(viewModel.uiState.value.error)
        assertEquals(week3, viewModel.uiState.value.selectedWeek)

        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(week3, state.selectedWeek)
        assertEquals("${term.itemCode}-3", state.weeklySchedule?.name)
        assertFalse(state.isLoading)
        assertNull(state.error)
      }

  @Test
  fun `stale term failure does not surface error after switching to another term`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = sampleTerm("2024-2025-1", selected = false)
    val termB = sampleTerm("2025-2026-2", selected = true)
    val weekB = sampleWeek(termB.itemCode, serialNumber = 2, curWeek = true)
    val backend =
        FakeScheduleBackend().apply {
          weeksHandler = { term ->
            if (term == termA.itemCode) {
              delayIgnoringCancellation(300)
              Result.failure(IllegalStateException("旧学期周次失败"))
            } else {
              Result.success(listOf(weekB))
            }
          }
        }
    val viewModel = createViewModel(backend)

    viewModel.selectTerm(termA)
    runCurrent()
    viewModel.selectTerm(termB)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(termB, state.selectedTerm)
    assertEquals(listOf(weekB), state.weeks)
    assertEquals(weekB, state.selectedWeek)
    assertEquals("${termB.itemCode}-2", state.weeklySchedule?.name)
    assertNull(state.error)
    assertFalse(state.isLoading)
  }

  @Test
  fun `normal load shows current week and writes cache`() = runTest {
    setMainDispatcher(testScheduler)
    val termOld = sampleTerm("2024-2025-1", selected = false)
    val termCur = sampleTerm("2025-2026-2", selected = true)
    val week1 = sampleWeek(termCur.itemCode, serialNumber = 1)
    val week2 = sampleWeek(termCur.itemCode, serialNumber = 2, curWeek = true)
    val week3 = sampleWeek(termCur.itemCode, serialNumber = 3)
    val backend =
        FakeScheduleBackend().apply {
          termsHandler = { Result.success(listOf(termOld, termCur)) }
          weeksHandler = { Result.success(listOf(week1, week2, week3)) }
        }
    val viewModel = createViewModel(backend)

    viewModel.ensureScheduleLoaded()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(listOf(termOld, termCur), state.terms)
    assertEquals(termCur, state.selectedTerm)
    assertEquals(listOf(week1, week2, week3), state.weeks)
    assertEquals(week2, state.selectedWeek)
    assertEquals(termCur.itemCode, state.weeklySchedule?.code)
    assertEquals("${termCur.itemCode}-2", state.weeklySchedule?.name)
    assertFalse(state.isLoading)
    assertNull(state.error)

    val cache = ScheduleCacheStore.load()
    assertEquals(listOf(termOld, termCur), cache.terms)
    assertEquals(listOf(week1, week2, week3), cache.weeksByTerm[termCur.itemCode])
    assertNotNull(cache.scheduleByTermWeek[ScheduleCacheStore.termWeekKey(termCur, week2)])
  }

  @Test
  fun `normal week switch loads selected week schedule`() = runTest {
    setMainDispatcher(testScheduler)
    val term = sampleTerm("2025-2026-2", selected = true)
    val week1 = sampleWeek(term.itemCode, serialNumber = 1, curWeek = true)
    val week2 = sampleWeek(term.itemCode, serialNumber = 2)
    val backend =
        FakeScheduleBackend().apply { weeksHandler = { Result.success(listOf(week1, week2)) } }
    val viewModel = createViewModel(backend)
    viewModel.selectTerm(term)
    advanceUntilIdle()

    ScheduleCacheStore.clear()
    viewModel.selectWeek(week2)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(week2, state.selectedWeek)
    assertEquals(term.itemCode, state.weeklySchedule?.code)
    assertEquals("${term.itemCode}-2", state.weeklySchedule?.name)
    assertFalse(state.isLoading)
    assertNull(state.error)
    assertNotNull(
        ScheduleCacheStore.load().scheduleByTermWeek[ScheduleCacheStore.termWeekKey(term, week2)]
    )
  }

  @Test
  fun `cache fallback keeps cached schedule visible when term request fails`() = runTest {
    setMainDispatcher(testScheduler)
    val term = sampleTerm("2025-2026-2", selected = true)
    val week = sampleWeek(term.itemCode, serialNumber = 2, curWeek = true)
    val cachedSchedule = sampleSchedule(term.itemCode, 2, name = "缓存课表")
    ScheduleCacheStore.updateTerms(listOf(term))
    ScheduleCacheStore.updateWeeks(term, listOf(week))
    ScheduleCacheStore.updateWeeklySchedule(term, week, cachedSchedule)
    val backend =
        FakeScheduleBackend().apply {
          termsHandler = { Result.failure(IllegalStateException("学期接口挂了")) }
        }
    val viewModel = createViewModel(backend)

    viewModel.loadTerms()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(listOf(term), state.terms)
    assertEquals(term, state.selectedTerm)
    assertEquals(listOf(week), state.weeks)
    assertEquals(week, state.selectedWeek)
    assertEquals(cachedSchedule, state.weeklySchedule)
    assertFalse(state.isLoading)
    assertNull(state.error)
    assertTrue(backend.weekRequests.isEmpty())
  }

  @Test
  fun `terms failure without cache surfaces error`() = runTest {
    setMainDispatcher(testScheduler)
    val backend =
        FakeScheduleBackend().apply {
          termsHandler = { Result.failure(IllegalStateException("学期接口挂了")) }
        }
    val viewModel = createViewModel(backend)

    viewModel.ensureScheduleLoaded()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertEquals("学期接口挂了", state.error)
    assertTrue(state.terms.isEmpty())
    assertNull(state.selectedTerm)
  }

  private fun setMainDispatcher(testScheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
  }

  private fun createViewModel(backend: FakeScheduleBackend): ScheduleViewModel =
      ScheduleViewModel(
          scheduleApi = ScheduleApi { backend },
          termRepository = TermRepository(ScheduleApi { backend }),
      )
}

/** 可脚本化的课表后端：每个接口都可单独替换行为（延迟、失败、按调用次序变化）。 */
private class FakeScheduleBackend : ScheduleApiBackend {
  var termsHandler: suspend () -> Result<List<Term>> = { Result.success(listOf(sampleTerm())) }
  var weeksHandler: suspend (String) -> Result<List<Week>> = { term ->
    Result.success(listOf(sampleWeek(term, serialNumber = 1, curWeek = true)))
  }
  var weeklyHandler: suspend (String, Int) -> Result<WeeklySchedule> = { term, week ->
    Result.success(sampleSchedule(term, week))
  }
  var todayHandler: suspend () -> Result<List<TodayClass>> = { Result.success(emptyList()) }

  val weekRequests = mutableListOf<String>()
  var termCalls = 0
    private set

  override suspend fun getTerms(): Result<List<Term>> {
    termCalls++
    return termsHandler()
  }

  override suspend fun getWeeks(termCode: String): Result<List<Week>> {
    weekRequests += termCode
    return weeksHandler(termCode)
  }

  override suspend fun getWeeklySchedule(termCode: String, week: Int): Result<WeeklySchedule> =
      weeklyHandler(termCode, week)

  override suspend fun getTodaySchedule(): Result<List<TodayClass>> = todayHandler()

  override suspend fun getExamArrangement(termCode: String): Result<ExamArrangementData> =
      Result.success(ExamArrangementData())
}

/**
 * 模拟真实网络层：取消被 `catch (e: Exception)` 吞掉后仍按原节奏返回旧结果。
 *
 * 用来验证 ViewModel 的代际校验能挡住「已取消/已过期但仍在回调」的响应。
 */
private suspend fun delayIgnoringCancellation(ms: Long) {
  try {
    withContext(NonCancellable) { delay(ms) }
  } catch (_: CancellationException) {
    // 吞掉取消：后续仍按旧请求的结果回调
  }
}

private fun sampleTerm(
    itemCode: String = "2025-2026-2",
    selected: Boolean = true,
): Term =
    Term(
        itemCode = itemCode,
        itemName = itemCode,
        selected = selected,
        itemIndex = 1,
    )

private fun sampleWeek(
    term: String,
    serialNumber: Int,
    curWeek: Boolean = false,
): Week =
    Week(
        startDate = "2026-03-23",
        endDate = "2026-03-29",
        term = term,
        curWeek = curWeek,
        serialNumber = serialNumber,
        name = "第${serialNumber}周",
    )

private fun sampleSchedule(term: String, week: Int, name: String = "$term-$week"): WeeklySchedule =
    WeeklySchedule(arrangedList = emptyList(), code = term, name = name)
