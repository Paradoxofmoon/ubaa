package cn.edu.ubaa.ui

import cn.edu.ubaa.api.feature.SigninApi
import cn.edu.ubaa.api.feature.SigninApiBackend
import cn.edu.ubaa.model.dto.AttendanceCourseDto
import cn.edu.ubaa.model.dto.AttendanceRecordDto
import cn.edu.ubaa.model.dto.AttendanceTermDto
import cn.edu.ubaa.ui.common.state.Loadable
import cn.edu.ubaa.ui.screens.attendance.AttendanceViewModel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
class AttendanceViewModelTest {
  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `first load picks current term and loads its courses`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedAttendanceBackend()
    backend.termScript +=
        0L to
            Result.success(listOf(term("202520261"), term("2026202701", current = true)))
    backend.courseScript += 0L to Result.success(listOf(course("c1", "软物质科学导论")))
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("2026202701", state.selectedTermCode)
    assertEquals("2026202701", state.selectedTerm?.code)
    assertEquals(listOf("c1"), state.courses.data?.map { it.courseId })
    assertEquals(listOf("2026202701"), backend.courseCalls)
    assertTrue(viewModel.hasLoaded())
  }

  @Test
  fun `switching term discards stale courses response`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedAttendanceBackend()
    backend.termScript +=
        0L to Result.success(listOf(term("A", current = true), term("B")))
    backend.courseScript += 300L to Result.success(listOf(course("a1")))
    backend.courseScript += 10L to Result.success(listOf(course("b1")))
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    runCurrent()
    viewModel.selectTerm("B")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("B", state.selectedTermCode)
    assertEquals(listOf("b1"), state.courses.data?.map { it.courseId })
    assertEquals(listOf("A", "B"), backend.courseCalls)
  }

  @Test
  fun `expanding course loads detail once and caches it`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedAttendanceBackend()
    backend.termScript += 0L to Result.success(listOf(term("A", current = true)))
    backend.courseScript += 0L to Result.success(listOf(course("c1")))
    backend.detailScript +=
        Triple(0L, "c1", Result.success(listOf(record("cs1", "2026-12-18", "18:50", "21:25", "1"))))
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    advanceUntilIdle()

    viewModel.toggleCourse("c1")
    advanceUntilIdle()
    assertEquals("c1", viewModel.uiState.value.expandedCourseId)
    assertEquals(1, viewModel.uiState.value.details["c1"]?.data?.size)
    assertEquals(Loadable.Phase.Ready, viewModel.uiState.value.details["c1"]?.phase)

    // 收起后再展开：命中缓存，不重复请求
    viewModel.toggleCourse("c1")
    assertNull(viewModel.uiState.value.expandedCourseId)
    viewModel.toggleCourse("c1")
    advanceUntilIdle()
    assertEquals(listOf("c1"), backend.detailCalls)
    assertEquals(1, viewModel.uiState.value.details["c1"]?.data?.size)
  }

  @Test
  fun `course reload failure keeps old courses visible`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedAttendanceBackend()
    backend.termScript += 0L to Result.success(listOf(term("A", current = true)))
    backend.courseScript += 0L to Result.success(listOf(course("c1")))
    backend.courseScript += 0L to Result.failure(IllegalStateException("网络错误"))
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    advanceUntilIdle()
    viewModel.reloadCourses()
    advanceUntilIdle()

    val courses = viewModel.uiState.value.courses
    assertEquals(listOf("c1"), courses.data?.map { it.courseId })
    assertEquals(Loadable.Phase.Failed, courses.phase)
    assertEquals("网络错误", courses.error)
  }

  @Test
  fun `term load failure is visible when no data`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedAttendanceBackend()
    backend.termScript += 0L to Result.failure(IllegalStateException("学期接口挂了"))
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(Loadable.Phase.Failed, state.terms.phase)
    assertEquals("学期接口挂了", state.terms.error)
    assertNull(state.terms.data)
    assertNull(state.selectedTermCode)
    assertFalse(state.courses.hasData)
  }

  @Test
  fun `reset cancels in-flight loads and clears state`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedAttendanceBackend()
    backend.termScript += 0L to Result.success(listOf(term("A", current = true)))
    backend.courseScript += 300L to Result.success(listOf(course("a1")))
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    runCurrent()
    viewModel.resetLoadedState()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(Loadable.Phase.Idle, state.terms.phase)
    assertNull(state.terms.data)
    assertNull(state.courses.data)
    assertNull(state.selectedTermCode)
    assertFalse(viewModel.hasLoaded())
  }

  @Test
  fun `switching term discards late detail from previous term`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedAttendanceBackend()
    backend.termScript += 0L to Result.success(listOf(term("A", current = true)))
    backend.courseScript += 0L to Result.success(listOf(course("c1")))
    backend.detailScript +=
        Triple(300L, "c1", Result.success(listOf(record("old", "2026-12-01", "08:00", "09:35", "0"))))
    backend.courseScript += 0L to Result.success(emptyList())
    val viewModel = createViewModel(backend)

    viewModel.ensureLoaded()
    advanceUntilIdle()
    viewModel.toggleCourse("c1")
    runCurrent() // 明细请求在途（300ms，吞取消后仍会返回）
    viewModel.selectTerm("B")
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("B", state.selectedTermCode)
    assertNull(state.expandedCourseId)
    assertNull(state.details["c1"], "切学期后旧学期的明细响应不能写回来")
  }

  private fun createViewModel(backend: SigninApiBackend): AttendanceViewModel =
      AttendanceViewModel(SigninApi { backend })

  private fun setMainDispatcher(scheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
  }

  private fun term(code: String, name: String = code, current: Boolean = false) =
      AttendanceTermDto(code = code, name = name, current = current)

  private fun course(id: String, name: String = "课程$id") =
      AttendanceCourseDto(courseId = id, courseName = name, teacherName = "老师")

  private fun record(id: String, date: String, start: String, end: String, status: String) =
      AttendanceRecordDto(
          courseSchedId = id,
          date = date,
          startTime = start,
          endTime = end,
          signStatus = status,
      )

  /** 脚本化后端：延迟用 [delaySwallowingCancellation] 模拟「已取消仍返回旧结果」。 */
  private class ScriptedAttendanceBackend : SigninApiBackend {
    val termScript = mutableListOf<Pair<Long, Result<List<AttendanceTermDto>>>>()
    val courseScript = mutableListOf<Pair<Long, Result<List<AttendanceCourseDto>>>>()
    val detailScript =
        mutableListOf<Triple<Long, String, Result<List<AttendanceRecordDto>>>>()
    val courseCalls = mutableListOf<String>()
    val detailCalls = mutableListOf<String>()
    var termCalls = 0
      private set

    override suspend fun getAttendanceTerms(): Result<List<AttendanceTermDto>> {
      termCalls++
      val (delayMs, result) = termScript.removeFirstOrNull() ?: (0L to Result.success(emptyList()))
      if (delayMs > 0) delaySwallowingCancellation(delayMs)
      return result
    }

    override suspend fun getAttendanceCourses(
        termCode: String
    ): Result<List<AttendanceCourseDto>> {
      courseCalls += termCode
      val (delayMs, result) =
          courseScript.removeFirstOrNull() ?: (0L to Result.success(emptyList()))
      if (delayMs > 0) delaySwallowingCancellation(delayMs)
      return result
    }

    override suspend fun getAttendanceDetail(
        courseId: String
    ): Result<List<AttendanceRecordDto>> {
      detailCalls += courseId
      val (delayMs, _, result) =
          detailScript.removeFirstOrNull() ?: Triple(0L, "", Result.success(emptyList()))
      if (delayMs > 0) delaySwallowingCancellation(delayMs)
      return result
    }

    override suspend fun getTodayClasses() = error("unused")

    override suspend fun performSignin(courseId: String) = error("unused")
  }
}
