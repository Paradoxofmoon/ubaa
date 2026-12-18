package cn.edu.ubaa.ui

import cn.edu.ubaa.api.feature.BykcApi
import cn.edu.ubaa.api.feature.BykcApiBackend
import cn.edu.ubaa.model.dto.BykcChosenCourseDto
import cn.edu.ubaa.model.dto.BykcCourseDetailDto
import cn.edu.ubaa.model.dto.BykcCourseDto
import cn.edu.ubaa.model.dto.BykcCourseStatus
import cn.edu.ubaa.model.dto.BykcCoursesResponse
import cn.edu.ubaa.model.dto.BykcStatisticsDto
import cn.edu.ubaa.model.dto.BykcSuccessResponse
import cn.edu.ubaa.model.dto.BykcUserProfileDto
import cn.edu.ubaa.ui.screens.bykc.BykcViewModel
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
class BykcViewModelTest {
  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `refresh while load-more is in flight discards stale page`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedBykcBackend()
    backend.courseScript +=
        0L to
            Result.success(
                coursesResponse(page = 1, totalPages = 2, courses = listOf(courseDto(1, "旧一")))
            )
    // 在途的「加载更多」第 2 页：慢且吞掉取消
    backend.courseScript +=
        300L to
            Result.success(
                coursesResponse(page = 2, totalPages = 2, courses = listOf(courseDto(2, "旧二")))
            )
    // 期间的刷新：重新加载第 1 页
    backend.courseScript +=
        10L to
            Result.success(
                coursesResponse(page = 1, totalPages = 1, courses = listOf(courseDto(3, "新一")))
            )
    val viewModel = BykcViewModel(BykcApi { backend })

    viewModel.loadCourses()
    advanceUntilIdle()
    assertEquals(listOf(1L), viewModel.coursesState.value.courses.map { it.id })
    assertTrue(viewModel.coursesState.value.hasMorePages)

    viewModel.loadMoreCourses()
    runCurrent()
    assertTrue(viewModel.coursesState.value.isLoadingMore)

    viewModel.loadCourses()
    advanceUntilIdle()

    val state = viewModel.coursesState.value
    // 旧分页 (id=2) 在 300ms 后才回来，不能追加到刷新后的新列表，也不能把页码写回 2。
    assertEquals(listOf(3L), state.courses.map { it.id })
    assertEquals(1, state.currentPage)
    assertFalse(state.isLoadingMore)
    assertFalse(state.hasMorePages)
    assertNull(state.error)
  }

  @Test
  fun `stale course detail does not overwrite newer detail`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedBykcBackend()
    backend.detailScript += 300L to Result.success(courseDetail(1, "旧课程"))
    backend.detailScript += 10L to Result.success(courseDetail(2, "新课程"))
    val viewModel = BykcViewModel(BykcApi { backend })

    viewModel.loadCourseDetail(1)
    runCurrent()
    viewModel.loadCourseDetail(2)
    advanceUntilIdle()

    val state = viewModel.courseDetailState.value
    assertFalse(state.isLoading)
    assertEquals(2L, state.course?.id)
    assertEquals("新课程", state.course?.courseName)
    assertNull(state.error)
  }

  @Test
  fun `duplicate select clicks on same course are ignored while in flight`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedBykcBackend()
    backend.selectDelayMs = 100
    val viewModel = BykcViewModel(BykcApi { backend })
    val completions = mutableListOf<Pair<Boolean, String>>()

    viewModel.selectCourse(1) { ok, message -> completions += ok to message }
    viewModel.selectCourse(1) { ok, message -> completions += ok to message }
    runCurrent()

    assertEquals(listOf(1L), backend.selectCalls)
    assertTrue(viewModel.courseDetailState.value.operationInProgress)

    advanceUntilIdle()

    assertEquals(listOf(1L), backend.selectCalls)
    assertEquals(listOf(true to "选课成功"), completions)
    assertFalse(viewModel.courseDetailState.value.operationInProgress)

    // 上一笔完成后允许再次操作
    viewModel.selectCourse(1) { ok, message -> completions += ok to message }
    advanceUntilIdle()
    assertEquals(listOf(1L, 1L), backend.selectCalls)
    assertEquals(2, completions.size)
  }

  @Test
  fun `profile load failure is retried on next ensure`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedBykcBackend()
    backend.profileScript += 0L to Result.failure(IllegalStateException("资料接口失败"))
    backend.profileScript += 0L to Result.success(profile("测试同学"))
    val viewModel = BykcViewModel(BykcApi { backend })

    viewModel.ensureProfileLoaded()
    advanceUntilIdle()
    assertNull(viewModel.coursesState.value.profile)

    // 失败后 loadedOnce 已复位：下次 ensure 会重试并成功
    viewModel.ensureProfileLoaded()
    advanceUntilIdle()
    assertEquals("测试同学", viewModel.coursesState.value.profile?.realName)
    assertEquals(2, backend.profileCalls)
  }

  @Test
  fun `resetLoadedState cancels in-flight courses load and discards late response`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedBykcBackend()
    backend.courseScript +=
        300L to
            Result.success(
                coursesResponse(page = 1, totalPages = 1, courses = listOf(courseDto(1, "旧一")))
            )
    val viewModel = BykcViewModel(BykcApi { backend })

    viewModel.loadCourses()
    runCurrent()
    viewModel.resetLoadedState()
    advanceUntilIdle()

    val state = viewModel.coursesState.value
    assertTrue(state.courses.isEmpty())
    assertFalse(state.isLoading)
    assertNull(state.error)
  }

  private fun setMainDispatcher(scheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
  }

  private fun courseDto(id: Long, name: String): BykcCourseDto =
      BykcCourseDto(id = id, courseName = name, status = BykcCourseStatus.AVAILABLE)

  private fun courseDetail(id: Long, name: String): BykcCourseDetailDto =
      BykcCourseDetailDto(id = id, courseName = name, status = BykcCourseStatus.AVAILABLE)

  private fun coursesResponse(
      page: Int,
      totalPages: Int,
      courses: List<BykcCourseDto>,
  ): BykcCoursesResponse =
      BykcCoursesResponse(
          courses = courses,
          total = courses.size,
          totalPages = totalPages,
          currentPage = page,
          pageSize = 20,
      )

  private fun profile(name: String): BykcUserProfileDto =
      BykcUserProfileDto(id = 1, employeeId = "20250001", realName = name)

  /** 脚本化返回（延迟、结果）；延迟用 [delaySwallowingCancellation] 模拟吞取消。 */
  private class ScriptedBykcBackend : BykcApiBackend {
    val courseScript = mutableListOf<Pair<Long, Result<BykcCoursesResponse>>>()
    val detailScript = mutableListOf<Pair<Long, Result<BykcCourseDetailDto>>>()
    val profileScript = mutableListOf<Pair<Long, Result<BykcUserProfileDto>>>()
    val selectCalls = mutableListOf<Long>()
    var selectDelayMs = 0L
    var profileCalls = 0
      private set

    override suspend fun getProfile(): Result<BykcUserProfileDto> {
      profileCalls++
      val script =
          profileScript.removeFirstOrNull()
              ?: (0L to Result.success(BykcUserProfileDto(1, "20250001", "测试")))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }

    override suspend fun getCourses(
        page: Int,
        size: Int,
        all: Boolean,
    ): Result<BykcCoursesResponse> {
      val script =
          courseScript.removeFirstOrNull()
              ?: (0L to Result.success(BykcCoursesResponse(courses = emptyList(), total = 0)))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }

    override suspend fun getCourseDetail(courseId: Long): Result<BykcCourseDetailDto> {
      val script =
          detailScript.removeFirstOrNull()
              ?: (0L to
                  Result.success(
                      BykcCourseDetailDto(courseId, "课程", status = BykcCourseStatus.AVAILABLE)
                  ))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }

    override suspend fun getChosenCourses(): Result<List<BykcChosenCourseDto>> =
        Result.success(emptyList())

    override suspend fun getStatistics(): Result<BykcStatisticsDto> =
        Result.success(BykcStatisticsDto(totalValidCount = 0, categories = emptyList()))

    override suspend fun selectCourse(courseId: Long): Result<BykcSuccessResponse> {
      selectCalls += courseId
      if (selectDelayMs > 0) delaySwallowingCancellation(selectDelayMs)
      return Result.success(BykcSuccessResponse("选课成功"))
    }

    override suspend fun deselectCourse(courseId: Long): Result<BykcSuccessResponse> =
        Result.success(BykcSuccessResponse("退选成功"))

    override suspend fun signCourse(
        courseId: Long,
        lat: Double?,
        lng: Double?,
        signType: Int,
    ): Result<BykcSuccessResponse> = Result.success(BykcSuccessResponse("签到成功"))
  }
}
