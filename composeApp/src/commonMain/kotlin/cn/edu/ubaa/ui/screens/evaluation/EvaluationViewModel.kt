package cn.edu.ubaa.ui.screens.evaluation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.EvaluationService
import cn.edu.ubaa.model.evaluation.EvaluationCourse
import cn.edu.ubaa.model.evaluation.EvaluationProgress
import cn.edu.ubaa.model.evaluation.EvaluationResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 自动评教业务逻辑 ViewModel。 负责管理待评教课程列表、处理用户选择以及执行分批次评教提交。 */
class EvaluationViewModel(
    private val evaluationService: EvaluationService = EvaluationService(),
) : ViewModel() {
  private var loadedOnce = false

  /** 课程列表加载代际；旧一轮列表响应据此丢弃，避免覆盖新结果。 */
  private var loadGeneration = 0

  /** 提交代际；reset 后在途提交即使吞掉取消继续返回，也不能再写状态。 */
  private var submitGeneration = 0

  private var loadJob: Job? = null
  private var submitJob: Job? = null

  private val _uiState = MutableStateFlow(EvaluationUiState())
  /** 评教界面的 UI 状态流。 */
  val uiState: StateFlow<EvaluationUiState> = _uiState.asStateFlow()

  fun ensureLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && loadedOnce) return
    loadPendingCourses()
  }

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    loadedOnce = false
    loadJob?.cancel()
    loadJob = null
    submitJob?.cancel()
    submitJob = null
    loadGeneration++
    submitGeneration++
    _uiState.value = EvaluationUiState()
  }

  /** 加载当前用户的评教课程列表（包括已评教和未评教）。 未评教课程默认全选，已评教课程不可选。 */
  fun loadPendingCourses() {
    loadedOnce = true
    // 取消上一轮列表加载；旧响应后到不能覆盖新列表或清空提交结果。
    loadJob?.cancel()
    val generation = ++loadGeneration
    loadJob =
        viewModelScope.launch {
          val current = _uiState.value
          _uiState.value =
              current.copy(
                  isLoading = true,
                  error = null,
                  // 提交在途时保留已产出的结果，避免刷新把进度结果清空。
                  submissionResults =
                      if (current.isSubmitting) current.submissionResults else emptyList(),
              )
          evaluationService
              .getAllEvaluations()
              .onSuccess { response ->
                if (generation != loadGeneration) return@onSuccess
                val courses = response.courses
                _uiState.value =
                    _uiState.value.copy(
                        isLoading = false,
                        // 未评教的课程默认选中，已评教的课程不选中（且不可选）
                        courses = courses.map { it to !it.isEvaluated },
                        progress = response.progress,
                        error = if (courses.isEmpty()) "暂无评教课程" else null,
                    )
              }
              .onFailure { error ->
                if (generation != loadGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        isLoading = false,
                        error = error.message ?: "评教列表加载失败",
                    )
              }
        }
  }

  /**
   * 切换指定课程的选中状态。 注意：已评教的课程不可切换。
   *
   * @param course 需要切换状态的课程对象。
   */
  fun toggleCourseSelection(course: EvaluationCourse) {
    // 已评教的课程不可选中
    if (course.isEvaluated) return

    val currentCourses = _uiState.value.courses.toMutableList()
    val index = currentCourses.indexOfFirst { it.first.id == course.id }
    if (index != -1) {
      val (c, selected) = currentCourses[index]
      currentCourses[index] = c to !selected
      _uiState.value = _uiState.value.copy(courses = currentCourses)
    }
  }

  /** 提交选中课程的评教任务。 采用逐个提交的方式，以便在前端展示精确的进度条。重复点击会直接忽略。 */
  fun submitEvaluations() {
    // 防重：一轮提交流程未结束时忽略新的提交请求，避免两轮并行交叉写进度/结果。
    if (_uiState.value.isSubmitting) return
    val selectedCourses =
        _uiState.value.courses.filter { it.second && !it.first.isEvaluated }.map { it.first }
    if (selectedCourses.isEmpty()) return

    submitJob?.cancel()
    val generation = ++submitGeneration
    // 先同步置 isSubmitting，避免同一帧内连点两次都通过防重判断。
    _uiState.value =
        _uiState.value.copy(
            isSubmitting = true,
            submissionResults = emptyList(),
            progressCurrent = 0,
            progressTotal = selectedCourses.size,
        )
    submitJob =
        viewModelScope.launch {
          val results = mutableListOf<EvaluationResult>()

          selectedCourses.forEachIndexed { index, course ->
            // 逐个提交以更新进度
            val batchResult = evaluationService.submitEvaluations(listOf(course))
            if (generation != submitGeneration) return@launch
            results.addAll(batchResult)

            _uiState.value =
                _uiState.value.copy(
                    progressCurrent = index + 1,
                    submissionResults = results.toList(), // 实时更新结果列表（可选）
                )
          }

          if (generation != submitGeneration) return@launch
          _uiState.value = _uiState.value.copy(isSubmitting = false, submissionResults = results)
        }
  }

  /** 清空评教结果并重置部分状态。 通常在用户关闭结果对话框后调用。 */
  fun clearResults() {
    _uiState.value =
        _uiState.value.copy(submissionResults = emptyList(), progressCurrent = 0, progressTotal = 0)
  }
}

/**
 * 自动评教界面的 UI 状态数据类。
 *
 * @property isLoading 是否正在加载课程列表。
 * @property isSubmitting 是否正在执行评教提交。
 * @property courses 课程列表及其选中状态。
 * @property progress 评教进度信息。
 * @property submissionResults 评教提交后的结果列表。
 * @property progressCurrent 当前已处理的课程数量。
 * @property progressTotal 需要处理的总课程数量。
 * @property error 错误信息提示。
 */
data class EvaluationUiState(
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val courses: List<Pair<EvaluationCourse, Boolean>> = emptyList(),
    val progress: EvaluationProgress = EvaluationProgress(0, 0, 0),
    val submissionResults: List<EvaluationResult> = emptyList(),
    val progressCurrent: Int = 0,
    val progressTotal: Int = 0,
    val error: String? = null,
)
