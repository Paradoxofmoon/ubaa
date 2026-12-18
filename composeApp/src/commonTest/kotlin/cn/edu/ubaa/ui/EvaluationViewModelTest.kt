package cn.edu.ubaa.ui

import cn.edu.ubaa.api.feature.EvaluationService
import cn.edu.ubaa.api.feature.EvaluationServiceBackend
import cn.edu.ubaa.model.evaluation.EvaluationCourse
import cn.edu.ubaa.model.evaluation.EvaluationCoursesResponse
import cn.edu.ubaa.model.evaluation.EvaluationProgress
import cn.edu.ubaa.model.evaluation.EvaluationResult
import cn.edu.ubaa.ui.screens.evaluation.EvaluationViewModel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
class EvaluationViewModelTest {
  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `duplicate submit clicks while submitting are ignored`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedEvaluationBackend()
    backend.loadScript +=
        0L to Result.success(response(listOf(course("1", "高等数学"), course("2", "大学物理"))))
    backend.submitDelayMs = 100
    val viewModel = EvaluationViewModel(EvaluationService { backend })

    viewModel.loadPendingCourses()
    advanceUntilIdle()
    assertEquals(2, viewModel.uiState.value.courses.size)

    viewModel.submitEvaluations()
    viewModel.submitEvaluations()
    runCurrent()

    assertTrue(viewModel.uiState.value.isSubmitting)
    // 连点被忽略：只有第一门课进入了提交
    assertEquals(1, backend.submitCalls.size)

    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isSubmitting)
    assertEquals(2, backend.submitCalls.size)
    assertEquals(2, state.submissionResults.size)
    assertEquals(2, state.progressCurrent)
    assertEquals(2, state.progressTotal)
  }

  @Test
  fun `stale course list response does not overwrite newer load`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedEvaluationBackend()
    backend.loadScript += 300L to Result.success(response(listOf(course("old", "旧课程"))))
    backend.loadScript += 10L to Result.success(response(listOf(course("new", "新课程"))))
    val viewModel = EvaluationViewModel(EvaluationService { backend })

    viewModel.loadPendingCourses()
    runCurrent()
    viewModel.loadPendingCourses()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertEquals(listOf("new"), state.courses.map { it.first.id })
  }

  @Test
  fun `resetLoadedState cancels in-flight submission and discards late result`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedEvaluationBackend()
    backend.loadScript += 0L to Result.success(response(listOf(course("1", "高等数学"))))
    backend.submitDelayMs = 300
    val viewModel = EvaluationViewModel(EvaluationService { backend })

    viewModel.loadPendingCourses()
    advanceUntilIdle()
    viewModel.submitEvaluations()
    runCurrent()
    assertTrue(viewModel.uiState.value.isSubmitting)

    viewModel.resetLoadedState()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isSubmitting)
    assertTrue(state.submissionResults.isEmpty())
    assertTrue(state.courses.isEmpty())
    assertEquals(1, backend.submitCalls.size)
  }

  private fun createViewModel(backend: EvaluationServiceBackend): EvaluationViewModel =
      EvaluationViewModel(EvaluationService { backend })

  private fun setMainDispatcher(scheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
  }

  private fun course(id: String, name: String, evaluated: Boolean = false): EvaluationCourse =
      EvaluationCourse(
          id = id,
          kcmc = name,
          bpmc = "老师",
          isEvaluated = evaluated,
          rwid = "rw-$id",
          wjid = "wj-$id",
          kcdm = "kcdm-$id",
          bpdm = null,
          pjrdm = null,
          pjrmc = null,
          xnxq = null,
      )

  private fun response(courses: List<EvaluationCourse>): EvaluationCoursesResponse =
      EvaluationCoursesResponse(
          courses = courses,
          progress =
              EvaluationProgress(
                  totalCourses = courses.size,
                  evaluatedCourses = courses.count { it.isEvaluated },
                  pendingCourses = courses.count { !it.isEvaluated },
              ),
      )

  /** 脚本化返回（延迟、结果）；延迟用 [delaySwallowingCancellation] 模拟吞取消。 */
  private class ScriptedEvaluationBackend : EvaluationServiceBackend {
    val loadScript = mutableListOf<Pair<Long, Result<EvaluationCoursesResponse>>>()
    val submitCalls = mutableListOf<String>()
    var submitDelayMs = 0L

    override suspend fun getAllEvaluations(): Result<EvaluationCoursesResponse> {
      val script =
          loadScript.removeFirstOrNull()
              ?: (0L to
                  Result.success(
                      EvaluationCoursesResponse(emptyList(), EvaluationProgress(0, 0, 0))
                  ))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }

    override suspend fun submitEvaluations(
        courses: List<EvaluationCourse>
    ): List<EvaluationResult> {
      courses.forEach { submitCalls += it.id }
      if (submitDelayMs > 0) delaySwallowingCancellation(submitDelayMs)
      return courses.map { EvaluationResult(success = true, message = "ok", courseName = it.kcmc) }
    }
  }
}
