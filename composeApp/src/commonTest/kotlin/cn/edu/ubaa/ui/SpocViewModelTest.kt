package cn.edu.ubaa.ui

import cn.edu.ubaa.api.feature.SpocApi
import cn.edu.ubaa.model.dto.SpocAssignmentDetailDto
import cn.edu.ubaa.model.dto.SpocAssignmentSummaryDto
import cn.edu.ubaa.model.dto.SpocAssignmentsResponse
import cn.edu.ubaa.model.dto.SpocSubmissionStatus
import cn.edu.ubaa.ui.screens.spoc.SpocSortField
import cn.edu.ubaa.ui.screens.spoc.SpocViewModel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
import kotlinx.datetime.LocalDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class SpocViewModelTest {
  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `load assignments success updates ui state`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignments())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertNull(state.assignments.error)
    assertEquals(3, state.assignments.data?.assignments?.size)
    assertEquals(listOf("a1", "a2"), state.visibleAssignments.map { it.assignmentId })
  }

  @Test
  fun `load assignments failure exposes error`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel =
        createViewModel(
            object : SpocApi() {
              override suspend fun getAssignments(): Result<SpocAssignmentsResponse> {
                return Result.failure(IllegalStateException("network failed"))
              }
            }
        )

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()

    assertEquals("network failed", viewModel.uiState.value.assignments.error)
    // 兼容属性：MainAppScreen 首页待办通过 uiState.error 判断 SPOC 错误，必须与 Loadable 同步。
    assertEquals("network failed", viewModel.uiState.value.error)
  }

  @Test
  fun `stale assignments response does not overwrite newer refresh`() = runTest {
    setMainDispatcher(testScheduler)
    val api = ScriptedSpocApi()
    api.assignmentsScript += 300L to Result.success(spocAssignments("旧作业"))
    api.assignmentsScript += 10L to Result.success(spocAssignments("新作业"))
    val viewModel = createViewModel(api)

    viewModel.ensureAssignmentsLoaded()
    runCurrent()
    viewModel.ensureAssignmentsLoaded(forceRefresh = true)
    advanceUntilIdle()

    assertEquals(listOf("新作业"), viewModel.uiState.value.visibleAssignments.map { it.title })
  }

  @Test
  fun `stale detail response does not overwrite newer detail`() = runTest {
    setMainDispatcher(testScheduler)
    val api = ScriptedSpocApi()
    api.detailScript += 300L to Result.success(spocDetail("a1", "旧作业详情"))
    api.detailScript += 10L to Result.success(spocDetail("a2", "新作业详情"))
    val viewModel = createViewModel(api)

    viewModel.loadAssignmentDetail("a1")
    runCurrent()
    viewModel.loadAssignmentDetail("a2")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("a2", state.assignmentDetail?.assignmentId)
    assertEquals("新作业详情", state.assignmentDetail?.title)
    assertTrue(!state.isDetailLoading)
    assertNull(state.detailError)
  }

  @Test
  fun `clear detail discards in-flight detail response`() = runTest {
    setMainDispatcher(testScheduler)
    val api = ScriptedSpocApi()
    api.detailScript += 300L to Result.success(spocDetail("a1", "旧作业详情"))
    val viewModel = createViewModel(api)

    viewModel.loadAssignmentDetail("a1")
    runCurrent()
    viewModel.clearAssignmentDetail()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertNull(state.assignmentDetail)
    assertNull(state.detailError)
    assertTrue(!state.isDetailLoading)
  }

  @Test
  fun `resetLoadedState cancels in-flight assignments load and discards late response`() = runTest {
    setMainDispatcher(testScheduler)
    val api = ScriptedSpocApi()
    api.assignmentsScript += 300L to Result.success(spocAssignments("旧作业"))
    val viewModel = createViewModel(api)

    viewModel.ensureAssignmentsLoaded()
    runCurrent()
    viewModel.resetLoadedState()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(cn.edu.ubaa.ui.common.state.Loadable.Phase.Idle, state.assignments.phase)
    assertNull(state.assignments.data)
    assertTrue(state.visibleAssignments.isEmpty())
    assertTrue(!viewModel.hasAssignmentsLoaded())
  }

  @Test
  fun `default state hides expired assignments`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignments())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()

    assertEquals(
        listOf("a1", "a2"),
        viewModel.uiState.value.visibleAssignments.map { it.assignmentId },
    )
  }

  @Test
  fun `show expired exposes expired assignments`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignments())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()
    viewModel.setShowExpired(true)

    assertEquals(
        listOf("a3", "a1", "a2"),
        viewModel.uiState.value.visibleAssignments.map { it.assignmentId },
    )
  }

  @Test
  fun `show only unsubmitted keeps unsubmitted assignments`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignments())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()
    viewModel.setShowOnlyUnsubmitted(true)

    assertEquals(listOf("a1"), viewModel.uiState.value.visibleAssignments.map { it.assignmentId })
  }

  @Test
  fun `search query matches course name`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignments())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()
    viewModel.setSearchQuery("数据")

    assertEquals(listOf("a2"), viewModel.uiState.value.visibleAssignments.map { it.assignmentId })
  }

  @Test
  fun `search query matches assignment title`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignments())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()
    viewModel.setSearchQuery("实验")

    assertEquals(listOf("a2"), viewModel.uiState.value.visibleAssignments.map { it.assignmentId })
  }

  @Test
  fun `sort by start time reorders visible assignments`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignments())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()
    viewModel.setSortField(SpocSortField.START_TIME)

    assertEquals(
        listOf("a2", "a1"),
        viewModel.uiState.value.visibleAssignments.map { it.assignmentId },
    )
  }

  @Test
  fun `toggle sort direction reverses order`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignments())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()
    viewModel.toggleSortDirection()

    assertEquals(
        listOf("a2", "a1"),
        viewModel.uiState.value.visibleAssignments.map { it.assignmentId },
    )
  }

  @Test
  fun `load assignment detail success stores detail`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignmentsAndDetail())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()
    viewModel.loadAssignmentDetail("a1")
    advanceUntilIdle()

    val detail = viewModel.uiState.value.assignmentDetail
    assertEquals("a1", detail?.assignmentId)
    assertEquals("请提交 PDF", detail?.contentPlainText)
    assertNull(viewModel.uiState.value.detailError)
  }

  @Test
  fun `clear assignment detail resets detail state`() = runTest {
    setMainDispatcher(testScheduler)
    val viewModel = createViewModel(apiWithAssignmentsAndDetail())

    viewModel.ensureAssignmentsLoaded()
    advanceUntilIdle()
    viewModel.loadAssignmentDetail("a1")
    advanceUntilIdle()
    viewModel.clearAssignmentDetail()

    val state = viewModel.uiState.value
    assertNull(state.assignmentDetail)
    assertNull(state.detailError)
    assertTrue(!state.isDetailLoading)
  }

  @Test
  fun `does not fetch assignments before ensureAssignmentsLoaded`() = runTest {
    setMainDispatcher(testScheduler)
    val api = CountingSpocApi(apiWithAssignments())
    createViewModel(api)

    advanceUntilIdle()

    assertEquals(0, api.assignmentCalls)
  }

  private fun createViewModel(api: SpocApi): SpocViewModel {
    return SpocViewModel(api, nowProvider = { FIXED_NOW })
  }

  private fun spocAssignments(title: String): SpocAssignmentsResponse =
      SpocAssignmentsResponse(
          termCode = "2025-20262",
          termName = "2026年春季学期",
          assignments =
              listOf(
                  SpocAssignmentSummaryDto(
                      assignmentId = "a1",
                      courseId = "c1",
                      courseName = "操作系统",
                      teacherName = "牛虹婷",
                      title = title,
                      startTime = "2026-03-15 08:00:00",
                      dueTime = "2026-03-18 18:00:00",
                      score = "100",
                      submissionStatus = SpocSubmissionStatus.UNSUBMITTED,
                      submissionStatusText = "未提交",
                  )
              ),
      )

  private fun spocDetail(assignmentId: String, title: String): SpocAssignmentDetailDto =
      SpocAssignmentDetailDto(
          assignmentId = assignmentId,
          courseId = "c1",
          courseName = "操作系统",
          teacherName = "牛虹婷",
          title = title,
          startTime = "2026-03-15 08:00:00",
          dueTime = "2026-03-18 18:00:00",
          score = "100",
          submissionStatus = SpocSubmissionStatus.UNSUBMITTED,
          submissionStatusText = "未提交",
          contentPlainText = "请提交 PDF",
          contentHtml = "<p>请提交 PDF</p>",
          submittedAt = null,
      )

  /** 脚本化返回（延迟、结果）；延迟用 [delaySwallowingCancellation] 模拟吞取消。 */
  private class ScriptedSpocApi : SpocApi() {
    val assignmentsScript = mutableListOf<Pair<Long, Result<SpocAssignmentsResponse>>>()
    val detailScript = mutableListOf<Pair<Long, Result<SpocAssignmentDetailDto>>>()

    override suspend fun getAssignments(): Result<SpocAssignmentsResponse> {
      val script =
          assignmentsScript.removeFirstOrNull()
              ?: (0L to
                  Result.success(
                      SpocAssignmentsResponse(
                          termCode = "",
                          termName = "",
                          assignments = emptyList(),
                      )
                  ))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }

    override suspend fun getAssignmentDetail(
        assignmentId: String
    ): Result<SpocAssignmentDetailDto> {
      val script =
          detailScript.removeFirstOrNull()
              ?: (0L to Result.failure(IllegalStateException("未配置详情响应")))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }
  }

  private fun setMainDispatcher(testScheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
  }

  private fun apiWithAssignments(): SpocApi {
    return object : SpocApi() {
      override suspend fun getAssignments(): Result<SpocAssignmentsResponse> {
        return Result.success(
            SpocAssignmentsResponse(
                termCode = "2025-20262",
                termName = "2026年春季学期",
                assignments =
                    listOf(
                        SpocAssignmentSummaryDto(
                            assignmentId = "a1",
                            courseId = "c1",
                            courseName = "操作系统",
                            teacherName = "牛虹婷",
                            title = "第一次大作业",
                            startTime = "2026-03-15 08:00:00",
                            dueTime = "2026-03-18 18:00:00",
                            score = "100",
                            submissionStatus = SpocSubmissionStatus.UNSUBMITTED,
                            submissionStatusText = "未提交",
                        ),
                        SpocAssignmentSummaryDto(
                            assignmentId = "a2",
                            courseId = "c2",
                            courseName = "数据结构",
                            teacherName = "张老师",
                            title = "实验报告",
                            startTime = "2026-03-14 09:00:00",
                            dueTime = "2026-03-20 20:00:00",
                            score = "80",
                            submissionStatus = SpocSubmissionStatus.SUBMITTED,
                            submissionStatusText = "已提交",
                        ),
                        SpocAssignmentSummaryDto(
                            assignmentId = "a3",
                            courseId = "c3",
                            courseName = "编译原理",
                            teacherName = "李老师",
                            title = "过期作业",
                            startTime = "2026-03-10 08:00:00",
                            dueTime = "2026-03-16 12:00:00",
                            score = "60",
                            submissionStatus = SpocSubmissionStatus.UNSUBMITTED,
                            submissionStatusText = "未提交",
                        ),
                    ),
            )
        )
      }
    }
  }

  private fun apiWithAssignmentsAndDetail(): SpocApi {
    return object : SpocApi() {
      override suspend fun getAssignments(): Result<SpocAssignmentsResponse> =
          apiWithAssignments().getAssignments()

      override suspend fun getAssignmentDetail(
          assignmentId: String
      ): Result<SpocAssignmentDetailDto> {
        return Result.success(
            SpocAssignmentDetailDto(
                assignmentId = assignmentId,
                courseId = "c1",
                courseName = "操作系统",
                teacherName = "牛虹婷",
                title = "第一次大作业",
                startTime = "2026-03-15 08:00:00",
                dueTime = "2026-03-18 18:00:00",
                score = "100",
                submissionStatus = SpocSubmissionStatus.UNSUBMITTED,
                submissionStatusText = "未提交",
                contentPlainText = "请提交 PDF",
                contentHtml = "<p>请提交 PDF</p>",
                submittedAt = null,
            )
        )
      }
    }
  }

  companion object {
    private val FIXED_NOW = LocalDateTime.parse("2026-03-17T12:00:00")
  }

  private class CountingSpocApi(private val delegate: SpocApi) : SpocApi() {
    var assignmentCalls = 0
      private set

    override suspend fun getAssignments(): Result<SpocAssignmentsResponse> {
      assignmentCalls++
      return delegate.getAssignments()
    }

    override suspend fun getAssignmentDetail(
        assignmentId: String
    ): Result<SpocAssignmentDetailDto> {
      return delegate.getAssignmentDetail(assignmentId)
    }
  }
}
