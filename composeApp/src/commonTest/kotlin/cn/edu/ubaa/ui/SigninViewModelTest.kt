package cn.edu.ubaa.ui

import cn.edu.ubaa.api.feature.SigninApi
import cn.edu.ubaa.api.feature.SigninApiBackend
import cn.edu.ubaa.api.storage.CredentialStore
import cn.edu.ubaa.model.dto.SigninActionResponse
import cn.edu.ubaa.model.dto.SigninClassDto
import cn.edu.ubaa.model.dto.SigninStatusResponse
import cn.edu.ubaa.ui.common.state.Loadable
import cn.edu.ubaa.ui.screens.signin.SigninViewModel
import com.russhwolf.settings.MapSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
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
class SigninViewModelTest {
  @BeforeTest
  fun setUp() {
    CredentialStore.settings = MapSettings()
    CredentialStore.saveCredentials("22373333", "secret-password")
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `duplicate signin clicks while request in flight are ignored`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedSigninBackend()
    backend.signinScript +=
        100L to Result.success(SigninActionResponse(code = 0, success = true, message = "ok"))
    val viewModel = createViewModel(backend)

    viewModel.performSignin("c1")
    viewModel.performSignin("c1")
    runCurrent()

    assertEquals(listOf("c1"), backend.signinCalls)
    assertEquals("c1", viewModel.uiState.value.signingInCourseId)
    assertNull(viewModel.uiState.value.signinResult)

    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("签到成功", state.signinResult)
    assertNull(state.signingInCourseId)
    assertEquals(1, backend.signinCalls.size)

    // 上一笔完成后允许再次签到
    viewModel.performSignin("c1")
    advanceUntilIdle()
    assertEquals(2, backend.signinCalls.size)
  }

  @Test
  fun `stale classes response does not overwrite newer refresh`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedSigninBackend()
    backend.classScript += 300L to Result.success(status(listOf(signinClass("old", "旧课程"))))
    backend.classScript += 10L to Result.success(status(listOf(signinClass("new", "新课程"))))
    val viewModel = createViewModel(backend)

    viewModel.ensureTodayLoaded()
    runCurrent()
    viewModel.ensureTodayLoaded(forceRefresh = true)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(listOf("new"), state.classes.data?.map { it.courseId })
    assertEquals(Loadable.Phase.Ready, state.classes.phase)
  }

  @Test
  fun `resetLoadedState cancels in-flight classes load and discards late response`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedSigninBackend()
    backend.classScript += 300L to Result.success(status(listOf(signinClass("old", "旧课程"))))
    val viewModel = createViewModel(backend)

    viewModel.ensureTodayLoaded()
    runCurrent()
    viewModel.resetLoadedState()
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(Loadable.Phase.Idle, state.classes.phase)
    assertNull(state.classes.data)
    assertFalse(state.classes.isLoading)
    assertFalse(viewModel.hasTodayLoaded())
  }

  @Test
  fun `signin success triggers forced refresh of today classes`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedSigninBackend()
    backend.classScript +=
        0L to Result.success(status(listOf(signinClass("c1", "高等数学"), signinClass("c2", "大学物理"))))
    backend.classScript += 0L to Result.success(status(listOf(signinClass("c2", "大学物理"))))
    backend.signinScript +=
        0L to Result.success(SigninActionResponse(code = 0, success = true, message = "ok"))
    val viewModel = createViewModel(backend)

    viewModel.ensureTodayLoaded()
    advanceUntilIdle()
    assertEquals(2, viewModel.uiState.value.classes.data?.size)

    viewModel.performSignin("c1")
    advanceUntilIdle()

    assertEquals(2, backend.classCalls)
    assertEquals(listOf("c2"), viewModel.uiState.value.classes.data?.map { it.courseId })
    assertEquals("签到成功", viewModel.uiState.value.signinResult)
    assertTrue(viewModel.hasTodayLoaded())
  }

  @Test
  fun `perform signin without saved credentials asks to remember password`() = runTest {
    setMainDispatcher(testScheduler)
    val backend = ScriptedSigninBackend()
    CredentialStore.settings = MapSettings() // 清空凭据
    val viewModel = createViewModel(backend)

    viewModel.performSignin("c1")
    advanceUntilIdle()

    assertTrue(backend.signinCalls.isEmpty(), "无凭据时不应发起签到请求")
    val message = viewModel.uiState.value.signinResult.orEmpty()
    assertTrue(message.contains("记住密码"), "message=$message")
    assertNull(viewModel.uiState.value.signingInCourseId)
  }

  private fun createViewModel(backend: SigninApiBackend): SigninViewModel =
      SigninViewModel(
          SigninApi(
              backendProvider = { backend },
              wecomCodeProvider = { _, _ -> "fake-wecom-code" },
          )
      )

  private fun setMainDispatcher(scheduler: TestCoroutineScheduler) {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
  }

  private fun signinClass(courseId: String, courseName: String): SigninClassDto =
      SigninClassDto(
          courseId = courseId,
          courseName = courseName,
          classBeginTime = "08:00",
          classEndTime = "09:35",
          signStatus = 0,
      )

  private fun status(classes: List<SigninClassDto>): SigninStatusResponse =
      SigninStatusResponse(code = 0, message = "ok", data = classes)

  /** 脚本化返回（延迟、结果），延迟用 [delaySwallowingCancellation] 模拟吞取消。 */
  private class ScriptedSigninBackend : SigninApiBackend {
    val classScript = mutableListOf<Pair<Long, Result<SigninStatusResponse>>>()
    val signinScript = mutableListOf<Pair<Long, Result<SigninActionResponse>>>()
    val signinCalls = mutableListOf<String>()
    var classCalls = 0
      private set

    override suspend fun getTodayClasses(): Result<SigninStatusResponse> {
      classCalls++
      val script =
          classScript.removeFirstOrNull() ?: (0L to Result.success(SigninStatusResponse(0, "ok")))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }

    val signinWithCodeCalls = mutableListOf<Pair<String, String>>()

    override suspend fun performSigninWithCode(
        courseId: String,
        wecomOAuthCode: String,
    ): Result<SigninActionResponse> {
      signinWithCodeCalls += courseId to wecomOAuthCode
      return performSignin(courseId)
    }

    override suspend fun performSignin(courseId: String): Result<SigninActionResponse> {
      signinCalls += courseId
      val script =
          signinScript.removeFirstOrNull()
              ?: (0L to Result.success(SigninActionResponse(0, true, "ok")))
      if (script.first > 0) delaySwallowingCancellation(script.first)
      return script.second
    }

    override suspend fun getAttendanceTerms() = error("unused")

    override suspend fun getAttendanceCourses(termCode: String) = error("unused")

    override suspend fun getAttendanceDetail(courseId: String) = error("unused")
  }
}
