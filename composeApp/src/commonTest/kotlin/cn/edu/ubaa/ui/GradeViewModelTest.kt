package cn.edu.ubaa.ui

import cn.edu.ubaa.model.dto.Grade
import cn.edu.ubaa.model.dto.GradeData
import cn.edu.ubaa.model.dto.Term
import cn.edu.ubaa.ui.common.state.Loadable
import cn.edu.ubaa.ui.screens.grade.GradeDataSource
import cn.edu.ubaa.ui.screens.grade.GradeTermsSource
import cn.edu.ubaa.ui.screens.grade.GradeViewModel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
class GradeViewModelTest {
  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `force refresh keeps existing grades visible and exposes refresh state`() = runTest {
    setMainDispatcher(testScheduler)
    val termsSource = FakeGradeTermsSource(listOf(sampleTerm()))
    val gradeSource =
        FakeGradeDataSource(
            mutableMapOf(
                "2025-2026-1" to
                    mutableListOf(
                        GradeData(
                            termCode = "2025-2026-1",
                            grades = listOf(Grade(courseName = "高等数学", score = "90")),
                        ),
                        GradeData(
                            termCode = "2025-2026-1",
                            grades = listOf(Grade(courseName = "高等数学", score = "95")),
                        ),
                    )
            )
        )
    val viewModel = GradeViewModel(gradeSource = gradeSource, termsSource = termsSource)

    viewModel.ensureLoaded()
    advanceUntilIdle()

    assertEquals("90", viewModel.uiState.value.gradeData.data?.grades?.singleOrNull()?.score)

    viewModel.ensureLoaded(forceRefresh = true)
    runCurrent()

    assertFalse(viewModel.uiState.value.gradeData.isLoading)
    assertTrue(viewModel.uiState.value.gradeData.isRefreshing)
    assertEquals("90", viewModel.uiState.value.gradeData.data?.grades?.singleOrNull()?.score)

    advanceUntilIdle()

    assertFalse(viewModel.uiState.value.gradeData.isRefreshing)
    assertEquals("95", viewModel.uiState.value.gradeData.data?.grades?.singleOrNull()?.score)
    assertEquals(listOf(false, true), termsSource.forceRefreshRequests)
  }

  @Test
  fun `loads all term grades concurrently`() = runTest {
    setMainDispatcher(testScheduler)
    val terms =
        listOf(
            sampleTerm("2025-2026-1", selected = true),
            sampleTerm("2024-2025-2"),
            sampleTerm("2024-2025-1"),
        )
    val gradeSource = ConcurrentTrackingGradeDataSource(terms.map { it.itemCode }.toSet())
    val viewModel =
        GradeViewModel(gradeSource = gradeSource, termsSource = FakeGradeTermsSource(terms))

    viewModel.ensureLoaded()
    runCurrent()

    assertEquals(3, gradeSource.maxConcurrentRequests)

    advanceUntilIdle()

    assertEquals(terms.map { it.itemCode }.toSet(), viewModel.uiState.value.termGrades.keys)
    assertFalse(viewModel.uiState.value.isSummaryLoading)
    assertEquals("2025-2026-1", viewModel.uiState.value.gradeData.data?.termCode)
    assertEquals(Loadable.Phase.Ready, viewModel.uiState.value.gradeData.phase)
  }

  @Test
  fun `terms failure surfaces error in gradeData`() = runTest {
    setMainDispatcher(testScheduler)
    val termsSource =
        ScriptedGradeTermsSource(listOf(0L to Result.failure(IllegalStateException("学期接口挂了"))))
    val viewModel =
        GradeViewModel(gradeSource = ScriptedGradeDataSource(emptyMap()), termsSource = termsSource)

    viewModel.ensureLoaded()
    advanceUntilIdle()

    val gradeData = viewModel.uiState.value.gradeData
    assertTrue(gradeData.phase == Loadable.Phase.Failed)
    assertEquals("学期接口挂了", gradeData.error)
    assertFalse(gradeData.isLoading)
    assertNull(gradeData.data)
    assertTrue(viewModel.uiState.value.terms.isEmpty())
  }

  @Test
  fun `empty term list leaves page idle instead of spinning`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel =
        GradeViewModel(
            gradeSource = ScriptedGradeDataSource(emptyMap()),
            termsSource = ScriptedGradeTermsSource(listOf(0L to Result.success(emptyList()))),
        )

    viewModel.ensureLoaded()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.gradeData.isLoading)
    assertFalse(state.gradeData.isRefreshing)
    assertEquals(Loadable.Phase.Idle, state.gradeData.phase)
    assertNull(state.gradeData.data)
    assertNull(state.gradeData.error)
    assertTrue(state.terms.isEmpty())
  }

  @Test
  fun `refresh failure keeps previous grades but exposes error`() = runTest {
    setMainDispatcher(testScheduler)
    val terms = listOf(sampleTerm())
    val termsSource =
        ScriptedGradeTermsSource(
            listOf(
                0L to Result.success(terms),
                0L to Result.failure(IllegalStateException("刷新失败")),
            )
        )
    val gradeSource =
        ScriptedGradeDataSource(
            mapOf(
                "2025-2026-1" to
                    listOf(
                        0L to
                            Result.success(
                                GradeData(
                                    termCode = "2025-2026-1",
                                    grades = listOf(Grade(courseName = "高等数学", score = "90")),
                                )
                            )
                    )
            )
        )
    val viewModel = GradeViewModel(gradeSource = gradeSource, termsSource = termsSource)

    viewModel.ensureLoaded()
    advanceUntilIdle()
    assertEquals("90", viewModel.uiState.value.gradeData.data?.grades?.singleOrNull()?.score)

    viewModel.ensureLoaded(forceRefresh = true)
    advanceUntilIdle()

    val gradeData = viewModel.uiState.value.gradeData
    assertEquals(Loadable.Phase.Failed, gradeData.phase)
    assertEquals("刷新失败", gradeData.error)
    assertFalse(gradeData.isRefreshing)
    // Loadable 失败保留旧数据，界面据 error 展示失败态。
    assertEquals("90", gradeData.data?.grades?.singleOrNull()?.score)
  }

  @Test
  fun `selecting a cached term uses cache without refetching`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = sampleTerm("2025-2026-1", selected = true)
    val termB = sampleTerm("2024-2025-2")
    val gradeSource =
        ScriptedGradeDataSource(
            mapOf(
                termA.itemCode to
                    listOf(
                        0L to
                            Result.success(
                                GradeData(termCode = termA.itemCode, grades = emptyList())
                            )
                    ),
                termB.itemCode to
                    listOf(
                        0L to
                            Result.success(
                                GradeData(termCode = termB.itemCode, grades = emptyList())
                            )
                    ),
            )
        )
    val viewModel =
        GradeViewModel(
            gradeSource = gradeSource,
            termsSource =
                ScriptedGradeTermsSource(listOf(0L to Result.success(listOf(termA, termB)))),
        )

    viewModel.ensureLoaded()
    advanceUntilIdle()
    assertEquals(setOf(termA.itemCode, termB.itemCode), viewModel.uiState.value.termGrades.keys)
    val requestCountBeforeSelect = gradeSource.requestedTermCodes.size

    viewModel.selectTerm(termB)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(termB, state.selectedTerm)
    assertEquals(termB.itemCode, state.gradeData.data?.termCode)
    assertEquals(Loadable.Phase.Ready, state.gradeData.phase)
    assertEquals(requestCountBeforeSelect, gradeSource.requestedTermCodes.size)
  }

  @Test
  fun `selecting an uncached term loads only that term and caches it`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = sampleTerm("2025-2026-1", selected = true)
    val termB = sampleTerm("2024-2025-2")
    val gradeSource =
        ScriptedGradeDataSource(
            mapOf(
                termA.itemCode to
                    listOf(
                        0L to
                            Result.success(
                                GradeData(termCode = termA.itemCode, grades = emptyList())
                            )
                    ),
                termB.itemCode to
                    listOf(
                        // 首轮汇总时 B 失败 → 缓存里没有 B；切到 B 时按需重拉成功。
                        0L to Result.failure(IllegalStateException("B 首次加载失败")),
                        0L to
                            Result.success(
                                GradeData(termCode = termB.itemCode, grades = emptyList())
                            ),
                    ),
            )
        )
    val viewModel =
        GradeViewModel(
            gradeSource = gradeSource,
            termsSource =
                ScriptedGradeTermsSource(listOf(0L to Result.success(listOf(termA, termB)))),
        )

    viewModel.ensureLoaded()
    advanceUntilIdle()
    assertEquals(setOf(termA.itemCode), viewModel.uiState.value.termGrades.keys)
    assertFalse(viewModel.uiState.value.isSummaryLoading)

    viewModel.selectTerm(termB)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(termB, state.selectedTerm)
    assertEquals(termB.itemCode, state.gradeData.data?.termCode)
    assertEquals(Loadable.Phase.Ready, state.gradeData.phase)
    assertEquals(setOf(termA.itemCode, termB.itemCode), state.termGrades.keys)
  }

  @Test
  fun `stale term selection response does not overwrite newer selection`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = sampleTerm("2025-2026-1", selected = true)
    val termB = sampleTerm("2024-2025-2")
    val termC = sampleTerm("2024-2025-1")
    val gradeSource =
        ScriptedGradeDataSource(
            mapOf(
                termA.itemCode to
                    listOf(
                        0L to
                            Result.success(
                                GradeData(termCode = termA.itemCode, grades = emptyList())
                            )
                    ),
                // B 的响应慢且吞掉取消（真实网络层 catch Exception 的典型行为）
                termB.itemCode to
                    listOf(
                        300L to
                            Result.success(
                                GradeData(termCode = termB.itemCode, grades = emptyList())
                            )
                    ),
                termC.itemCode to
                    listOf(
                        10L to
                            Result.success(
                                GradeData(termCode = termC.itemCode, grades = emptyList())
                            )
                    ),
            )
        )
    val viewModel =
        GradeViewModel(
            gradeSource = gradeSource,
            termsSource = ScriptedGradeTermsSource(listOf(0L to Result.success(listOf(termA)))),
        )

    viewModel.ensureLoaded()
    advanceUntilIdle()

    viewModel.selectTerm(termB)
    runCurrent()
    viewModel.selectTerm(termC)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(termC, state.selectedTerm)
    assertEquals(termC.itemCode, state.gradeData.data?.termCode)
    assertEquals(Loadable.Phase.Ready, state.gradeData.phase)
    assertNull(state.gradeData.error)
  }

  @Test
  fun `rapid refresh ignores slower older response`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = sampleTerm("2025-2026-1", selected = true)
    val termsSource =
        ScriptedGradeTermsSource(
            listOf(
                0L to Result.success(listOf(termA)),
                // 第 1 次强制刷新：响应慢且吞掉取消
                300L to Result.success(listOf(termA)),
                // 第 2 次强制刷新：立即返回
                0L to Result.success(listOf(termA)),
            )
        )
    val gradeSource =
        ScriptedGradeDataSource(
            mapOf(
                termA.itemCode to
                    listOf(
                        0L to
                            Result.success(
                                GradeData(
                                    termCode = termA.itemCode,
                                    grades = listOf(Grade(score = "90")),
                                )
                            ),
                        0L to
                            Result.success(
                                GradeData(
                                    termCode = termA.itemCode,
                                    grades = listOf(Grade(score = "91")),
                                )
                            ),
                        0L to
                            Result.success(
                                GradeData(
                                    termCode = termA.itemCode,
                                    grades = listOf(Grade(score = "92")),
                                )
                            ),
                    )
            )
        )
    val viewModel = GradeViewModel(gradeSource = gradeSource, termsSource = termsSource)

    viewModel.ensureLoaded()
    advanceUntilIdle()
    assertEquals("90", viewModel.uiState.value.gradeData.data?.grades?.singleOrNull()?.score)

    viewModel.ensureLoaded(forceRefresh = true)
    runCurrent()
    viewModel.ensureLoaded(forceRefresh = true)
    advanceUntilIdle()

    // 旧刷新（90 之后的那次）在 300ms 后才回来，不能覆盖新刷新的 91。
    assertEquals("91", viewModel.uiState.value.gradeData.data?.grades?.singleOrNull()?.score)
    assertEquals(Loadable.Phase.Ready, viewModel.uiState.value.gradeData.phase)
  }

  @Test
  fun `switching term during full load keeps new term data when background term fails`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = sampleTerm("2025-2026-1", selected = true)
    val termB = sampleTerm("2024-2025-2")
    val gradeSource =
        ScriptedGradeDataSource(
            mapOf(
                termA.itemCode to
                    listOf(
                        0L to
                            Result.success(
                                GradeData(termCode = termA.itemCode, grades = emptyList())
                            )
                    ),
                termB.itemCode to
                    listOf(
                        // 全量加载里的 B：慢且失败
                        300L to Result.failure(IllegalStateException("B 汇总失败")),
                        // 切到 B 后的按需加载：快速成功
                        10L to
                            Result.success(
                                GradeData(termCode = termB.itemCode, grades = emptyList())
                            ),
                    ),
            )
        )
    val viewModel =
        GradeViewModel(
            gradeSource = gradeSource,
            termsSource =
                ScriptedGradeTermsSource(listOf(0L to Result.success(listOf(termA, termB)))),
        )

    viewModel.ensureLoaded()
    runCurrent()
    assertEquals(termA, viewModel.uiState.value.selectedTerm)
    assertTrue(viewModel.uiState.value.isSummaryLoading)

    viewModel.selectTerm(termB)
    runCurrent()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(termB, state.selectedTerm)
    assertEquals(termB.itemCode, state.gradeData.data?.termCode)
    assertEquals(Loadable.Phase.Ready, state.gradeData.phase)
    assertNull(state.gradeData.error)
    assertFalse(state.isSummaryLoading)
  }

  @Test
  fun `resetLoadedState cancels in-flight load and discards late responses`() = runTest {
    setMainDispatcher(testScheduler)
    val termA = sampleTerm("2025-2026-1", selected = true)
    val gradeSource =
        ScriptedGradeDataSource(
            mapOf(
                termA.itemCode to
                    listOf(
                        0L to
                            Result.success(
                                GradeData(termCode = termA.itemCode, grades = emptyList())
                            )
                    )
            )
        )
    val viewModel =
        GradeViewModel(
            gradeSource = gradeSource,
            // 学期接口慢且吞掉取消：reset 之后旧响应仍会回来
            termsSource = ScriptedGradeTermsSource(listOf(300L to Result.success(listOf(termA)))),
        )

    viewModel.ensureLoaded()
    runCurrent()
    viewModel.resetLoadedState()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(Loadable.Phase.Idle, state.gradeData.phase)
    assertTrue(state.terms.isEmpty())
    assertNull(state.selectedTerm)
    assertTrue(gradeSource.requestedTermCodes.isEmpty())
    assertFalse(state.gradeData.isLoading)
  }

  private fun setMainDispatcher(testScheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
  }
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

private class FakeGradeTermsSource(private val terms: List<Term>) : GradeTermsSource {
  val forceRefreshRequests = mutableListOf<Boolean>()

  override suspend fun getTerms(forceRefresh: Boolean): Result<List<Term>> {
    forceRefreshRequests += forceRefresh
    return Result.success(terms)
  }
}

/** 按调用顺序依次返回 (延迟, 结果)；延迟使用 [delayIgnoringCancellation] 模拟吞取消。 */
private class ScriptedGradeTermsSource(
    private val responses: List<Pair<Long, Result<List<Term>>>>
) : GradeTermsSource {
  val forceRefreshRequests = mutableListOf<Boolean>()
  private var index = 0

  override suspend fun getTerms(forceRefresh: Boolean): Result<List<Term>> {
    forceRefreshRequests += forceRefresh
    val (delayMs, result) =
        responses.getOrElse(index.coerceAtMost(responses.lastIndex)) { responses.last() }
    index++
    if (delayMs > 0) delayIgnoringCancellation(delayMs)
    return result
  }
}

private class FakeGradeDataSource(
    private val gradeDataByTerm: MutableMap<String, MutableList<GradeData>>
) : GradeDataSource {
  override suspend fun getGrades(termCode: String): Result<GradeData> {
    delay(100)
    val queue = gradeDataByTerm.getValue(termCode)
    return Result.success(queue.removeAt(0))
  }
}

/** 按学期脚本依次返回 (延迟, 结果)；延迟使用 [delayIgnoringCancellation] 模拟吞取消。 */
private class ScriptedGradeDataSource(
    private val responses: Map<String, List<Pair<Long, Result<GradeData>>>>
) : GradeDataSource {
  val requestedTermCodes = mutableListOf<String>()
  private val cursors = mutableMapOf<String, Int>()

  override suspend fun getGrades(termCode: String): Result<GradeData> {
    requestedTermCodes += termCode
    val queue =
        responses[termCode] ?: return Result.failure(IllegalStateException("未配置 $termCode 的响应"))
    val index = cursors.getOrDefault(termCode, 0).coerceAtMost(queue.lastIndex)
    cursors[termCode] = index + 1
    val (delayMs, result) = queue[index]
    if (delayMs > 0) delayIgnoringCancellation(delayMs)
    return result
  }
}

private class ConcurrentTrackingGradeDataSource(private val expectedTermCodes: Set<String>) :
    GradeDataSource {
  private var activeRequests = 0
  var maxConcurrentRequests = 0
    private set

  override suspend fun getGrades(termCode: String): Result<GradeData> {
    require(termCode in expectedTermCodes)
    activeRequests += 1
    maxConcurrentRequests = maxOf(maxConcurrentRequests, activeRequests)
    delay(100)
    activeRequests -= 1
    return Result.success(GradeData(termCode = termCode, grades = emptyList()))
  }
}

private fun sampleTerm(
    itemCode: String = "2025-2026-1",
    selected: Boolean = true,
): Term =
    Term(
        itemCode = itemCode,
        itemName = itemCode,
        selected = selected,
        itemIndex = 0,
    )
