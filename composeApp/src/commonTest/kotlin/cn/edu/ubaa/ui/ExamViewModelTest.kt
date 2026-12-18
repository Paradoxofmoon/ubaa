package cn.edu.ubaa.ui

import cn.edu.ubaa.api.feature.ScheduleApi
import cn.edu.ubaa.api.feature.ScheduleApiBackend
import cn.edu.ubaa.model.dto.Exam
import cn.edu.ubaa.model.dto.ExamArrangementData
import cn.edu.ubaa.model.dto.Term
import cn.edu.ubaa.model.dto.TodayClass
import cn.edu.ubaa.model.dto.Week
import cn.edu.ubaa.model.dto.WeeklySchedule
import cn.edu.ubaa.repository.TermRepository
import cn.edu.ubaa.ui.common.state.Loadable
import cn.edu.ubaa.ui.screens.exam.ExamViewModel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ExamViewModelTest {
  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `switching term ignores slower previous exam response`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = term("2025-2026-1", selected = true)
    val termB = term("2024-2025-2")
    val backend =
        ScriptedExamBackend(
            termsResults = mutableListOf(0L to Result.success(listOf(termA, termB))),
            examResults =
                mutableMapOf(
                    termA.itemCode to
                        mutableListOf(
                            300L to
                                Result.success(
                                    ExamArrangementData(arranged = listOf(Exam("旧学期考试")))
                                )
                        ),
                    termB.itemCode to
                        mutableListOf(
                            50L to
                                Result.success(
                                    ExamArrangementData(arranged = listOf(Exam("新学期考试")))
                                )
                        ),
                ),
        )
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    runCurrent()
    assertEquals(termA, viewModel.uiState.value.selectedTerm)
    assertTrue(viewModel.uiState.value.examData.isLoading)

    viewModel.selectTerm(termB)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(termB, state.selectedTerm)
    assertEquals("新学期考试", state.examData.data?.arranged?.singleOrNull()?.courseName)
    assertEquals(Loadable.Phase.Ready, state.examData.phase)
    assertNull(state.examData.error)
  }

  @Test
  fun `stale terms response does not overwrite newer refresh`() = runTest {
    setMainDispatcher(testScheduler)
    val oldTerm = term("2024-2025-1", selected = true)
    val newTerm = term("2025-2026-2", selected = true)
    val backend =
        ScriptedExamBackend(
            termsResults =
                mutableListOf(
                    300L to Result.success(listOf(oldTerm)),
                    0L to Result.success(listOf(newTerm)),
                ),
            examResults =
                mutableMapOf(
                    oldTerm.itemCode to mutableListOf(0L to Result.success(ExamArrangementData())),
                    newTerm.itemCode to
                        mutableListOf(
                            0L to
                                Result.success(
                                    ExamArrangementData(arranged = listOf(Exam("新学期考试")))
                                )
                        ),
                ),
        )
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    runCurrent()
    viewModel.ensureLoaded(forceRefresh = true)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(newTerm, state.selectedTerm)
    assertEquals(listOf(newTerm), state.terms)
    assertEquals("新学期考试", state.examData.data?.arranged?.singleOrNull()?.courseName)
  }

  @Test
  fun `resetLoadedState cancels in-flight load and discards late response`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = term("2025-2026-1", selected = true)
    val backend =
        ScriptedExamBackend(
            termsResults = mutableListOf(300L to Result.success(listOf(termA))),
            examResults =
                mutableMapOf(
                    termA.itemCode to
                        mutableListOf(
                            0L to
                                Result.success(ExamArrangementData(arranged = listOf(Exam("旧考试"))))
                        )
                ),
        )
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    runCurrent()
    viewModel.resetLoadedState()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(Loadable.Phase.Idle, state.examData.phase)
    assertTrue(state.terms.isEmpty())
    assertNull(state.selectedTerm)
    assertFalse(state.examData.isLoading)
    assertTrue(backend.examRequests.isEmpty())
  }

  @Test
  fun `retry after non-default term failure reloads that term without resetting selection`() =
      runTest {
        setMainDispatcher(testScheduler)
        val termA = term("2025-2026-1", selected = true)
        val termB = term("2024-2025-2")
        val backend =
            ScriptedExamBackend(
                termsResults = mutableListOf(0L to Result.success(listOf(termA, termB))),
                examResults =
                    mutableMapOf(
                        termA.itemCode to
                            mutableListOf(
                                0L to
                                    Result.success(
                                        ExamArrangementData(arranged = listOf(Exam("A考试")))
                                    )
                            ),
                        termB.itemCode to
                            mutableListOf(
                                0L to Result.failure(IllegalStateException("B考试接口失败")),
                                0L to
                                    Result.success(
                                        ExamArrangementData(arranged = listOf(Exam("B考试")))
                                    ),
                            ),
                    ),
            )
        val viewModel = createViewModel(backend)

        viewModel.ensureLoaded()
        advanceUntilIdle()
        assertEquals(termA, viewModel.uiState.value.selectedTerm)
        assertEquals(
            "A考试",
            viewModel.uiState.value.examData.data?.arranged?.firstOrNull()?.courseName,
        )

        viewModel.selectTerm(termB)
        advanceUntilIdle()
        val failed = viewModel.uiState.value
        assertEquals(termB, failed.selectedTerm)
        assertEquals(Loadable.Phase.Failed, failed.examData.phase)
        // 切学期后旧学期数据已清空，失败走整页错误
        assertNull(failed.examData.data)
        assertEquals("B考试接口失败", failed.examData.error)
        assertEquals(listOf(termA.itemCode, termB.itemCode), backend.examRequests)

        viewModel.retry()
        advanceUntilIdle()

        val recovered = viewModel.uiState.value
        // 重试只重拉当前选中的 B，不重新 loadTerms、不重置回服务器默认 A
        assertEquals(termB, recovered.selectedTerm)
        assertEquals("B考试", recovered.examData.data?.arranged?.firstOrNull()?.courseName)
        assertEquals(Loadable.Phase.Ready, recovered.examData.phase)
        assertNull(recovered.examData.error)
        assertEquals(listOf(termA.itemCode, termB.itemCode, termB.itemCode), backend.examRequests)
      }

  @Test
  fun `refresh failure keeps old exam data and retry reloads current term`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = term("2025-2026-1", selected = true)
    val backend =
        ScriptedExamBackend(
            termsResults =
                mutableListOf(
                    0L to Result.success(listOf(termA)),
                    0L to Result.success(listOf(termA)),
                ),
            examResults =
                mutableMapOf(
                    termA.itemCode to
                        mutableListOf(
                            0L to
                                Result.success(ExamArrangementData(arranged = listOf(Exam("A考试")))),
                            0L to Result.failure(IllegalStateException("A考试接口失败")),
                            0L to
                                Result.success(
                                    ExamArrangementData(arranged = listOf(Exam("A考试-新")))
                                ),
                        )
                ),
        )
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    advanceUntilIdle()
    assertEquals("A考试", viewModel.uiState.value.examData.data?.arranged?.firstOrNull()?.courseName)

    // 下拉刷新：重新拉学期（仍是 A）再刷新 A 的考试；考试接口失败
    viewModel.ensureLoaded(forceRefresh = true)
    advanceUntilIdle()

    val failed = viewModel.uiState.value
    assertEquals(termA, failed.selectedTerm)
    assertEquals(Loadable.Phase.Failed, failed.examData.phase)
    assertEquals("A考试接口失败", failed.examData.error)
    // 旧数据保留：界面据此显示列表 + 顶部提示，而不是整页错误
    assertEquals("A考试", failed.examData.data?.arranged?.firstOrNull()?.courseName)

    viewModel.retry()
    advanceUntilIdle()

    val recovered = viewModel.uiState.value
    assertEquals("A考试-新", recovered.examData.data?.arranged?.firstOrNull()?.courseName)
    assertEquals(Loadable.Phase.Ready, recovered.examData.phase)
    assertNull(recovered.examData.error)
    assertEquals(
        listOf(termA.itemCode, termA.itemCode, termA.itemCode),
        backend.examRequests,
    )
  }

  @Test
  fun `refresh keeps user selected non-default term`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = term("2025-2026-1", selected = true)
    val termB = term("2024-2025-2")
    val backend =
        ScriptedExamBackend(
            termsResults =
                mutableListOf(
                    0L to Result.success(listOf(termA, termB)),
                    // 第二次拉学期时服务器仍默认 A
                    0L to Result.success(listOf(termA, termB)),
                ),
            examResults =
                mutableMapOf(
                    termA.itemCode to
                        mutableListOf(
                            0L to
                                Result.success(ExamArrangementData(arranged = listOf(Exam("A考试"))))
                        ),
                    termB.itemCode to
                        mutableListOf(
                            0L to
                                Result.success(ExamArrangementData(arranged = listOf(Exam("B考试")))),
                            0L to
                                Result.success(
                                    ExamArrangementData(arranged = listOf(Exam("B考试-刷新")))
                                ),
                        ),
                ),
        )
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    advanceUntilIdle()
    viewModel.selectTerm(termB)
    advanceUntilIdle()
    assertEquals("B考试", viewModel.uiState.value.examData.data?.arranged?.firstOrNull()?.courseName)

    viewModel.ensureLoaded(forceRefresh = true)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    // 刷新（如下拉）不把用户拉回服务器默认 A，仍按 B 重拉
    assertEquals(termB, state.selectedTerm)
    assertEquals("B考试-刷新", state.examData.data?.arranged?.firstOrNull()?.courseName)
    assertEquals(Loadable.Phase.Ready, state.examData.phase)
    assertEquals(listOf(termA.itemCode, termB.itemCode, termB.itemCode), backend.examRequests)
  }

  private fun createViewModel(backend: ScheduleApiBackend): ExamViewModel =
      ExamViewModel(
          scheduleApi = ScheduleApi { backend },
          termRepository = TermRepository(ScheduleApi { backend }),
      )

  private fun setMainDispatcher(scheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
  }

  private fun term(itemCode: String, selected: Boolean = false): Term =
      Term(itemCode = itemCode, itemName = itemCode, selected = selected, itemIndex = 0)

  /** 按调用顺序脚本化返回（延迟、结果）；延迟用 [delaySwallowingCancellation] 模拟吞取消。 */
  private class ScriptedExamBackend(
      private val termsResults: MutableList<Pair<Long, Result<List<Term>>>>,
      private val examResults:
          MutableMap<String, MutableList<Pair<Long, Result<ExamArrangementData>>>>,
  ) : ScheduleApiBackend {
    val examRequests = mutableListOf<String>()
    private var termsIndex = 0

    override suspend fun getTerms(): Result<List<Term>> {
      val script = termsResults.getOrElse(termsIndex) { termsResults.last() }
      termsIndex++
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }

    override suspend fun getWeeks(termCode: String): Result<List<Week>> =
        Result.success(emptyList())

    override suspend fun getWeeklySchedule(termCode: String, week: Int): Result<WeeklySchedule> =
        Result.success(WeeklySchedule(arrangedList = emptyList(), code = termCode, name = "课表"))

    override suspend fun getTodaySchedule(): Result<List<TodayClass>> = Result.success(emptyList())

    override suspend fun getExamArrangement(termCode: String): Result<ExamArrangementData> {
      examRequests += termCode
      val queue = examResults[termCode] ?: return Result.success(ExamArrangementData())
      val script = queue.removeFirstOrNull() ?: return Result.success(ExamArrangementData())
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }
  }
}
