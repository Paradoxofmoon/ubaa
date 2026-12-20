package cn.edu.ubaa.ui.screens.signin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.SigninApi
import cn.edu.ubaa.api.storage.CredentialStore
import cn.edu.ubaa.model.dto.SigninClassDto
import cn.edu.ubaa.ui.common.state.Loadable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 课堂签到模块 UI 状态。 */
data class SigninUiState(
    val classes: Loadable<List<SigninClassDto>> = Loadable(),
    /** 签到操作的结果提示（如“签到成功”）。 */
    val signinResult: String? = null,
    /** 当前正在执行签到的课程 ID（用于显示局部加载状态）。 */
    val signingInCourseId: String? = null,
)

/** 管理课堂签到功能的 ViewModel。 */
class SigninViewModel(
    private val signinApi: SigninApi = SigninApi(),
) : ViewModel() {
  private var loadedOnce = false

  /** 今日课堂列表的加载代际：签到成功触发的强制刷新会取消旧的列表请求。 */
  private var classesGeneration = 0

  /** 签到动作代际：reset 后旧签到回调不能回写状态。 */
  private var signinGeneration = 0

  private var classesJob: Job? = null
  private var signinJob: Job? = null

  private val _uiState = MutableStateFlow(SigninUiState())
  /** 签到状态流。 */
  val uiState: StateFlow<SigninUiState> = _uiState.asStateFlow()

  fun ensureTodayLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && loadedOnce) return
    loadTodayClasses()
  }

  internal fun hasTodayLoaded(): Boolean = loadedOnce

  /** 拉取今日所有可签到的课堂。 */
  fun loadTodayClasses() {
    loadedOnce = true
    // 取消上一轮列表请求：旧响应即使吞掉取消返回，也会因代际不匹配被丢弃。
    classesJob?.cancel()
    val generation = ++classesGeneration
    classesJob =
        viewModelScope.launch {
          _uiState.value = _uiState.value.copy(classes = _uiState.value.classes.startLoading())
          signinApi
              .getTodayClasses()
              .onSuccess { result ->
                if (generation != classesGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(classes = _uiState.value.classes.success(result.data))
              }
              .onFailure {
                if (generation != classesGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        classes = _uiState.value.classes.failure(it.message ?: "加载课程失败")
                    )
              }
        }
  }

  /** 提交签到请求。同一时间只允许一个签到请求在途，重复点击直接忽略。 */
  fun performSignin(courseId: String) {
    if (_uiState.value.signingInCourseId != null) return
    val generation = ++signinGeneration
    _uiState.value = _uiState.value.copy(signingInCourseId = courseId, signinResult = null)
    // 层 3：用保存的统一认证凭据走企微原生链路（需要「记住密码」才拿得到明文密码）。
    val username = CredentialStore.getUsername().orEmpty()
    val password = CredentialStore.getPassword().orEmpty()
    if (username.isBlank() || password.isBlank()) {
      _uiState.value =
          _uiState.value.copy(
              signingInCourseId = null,
              signinResult = "签到需要先在设置里开启「记住密码」（用企微授权换签到签名）",
          )
      return
    }
    signinJob =
        viewModelScope.launch {
          signinApi
              .performSigninWithWecom(courseId, username, password)
              .onSuccess { response ->
                if (generation != signinGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(
                        signingInCourseId = null,
                        signinResult =
                            if (response.success) "签到成功" else "签到失败: ${response.message}",
                    )
                if (response.success) {
                  loadedOnce = false
                  ensureTodayLoaded(forceRefresh = true)
                }
              }
              .onFailure {
                if (generation != signinGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        signingInCourseId = null,
                        signinResult = "签到异常: ${it.message}",
                    )
              }
        }
  }

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    loadedOnce = false
    classesJob?.cancel()
    classesJob = null
    signinJob?.cancel()
    signinJob = null
    classesGeneration++
    signinGeneration++
    _uiState.value = SigninUiState()
  }

  /** 清除当前的签到结果提示。 */
  fun clearSigninResult() {
    _uiState.value = _uiState.value.copy(signinResult = null)
  }
}
