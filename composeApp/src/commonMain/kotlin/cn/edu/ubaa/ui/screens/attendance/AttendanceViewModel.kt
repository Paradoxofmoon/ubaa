package cn.edu.ubaa.ui.screens.attendance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.SigninApi
import cn.edu.ubaa.model.dto.AttendanceCourseDto
import cn.edu.ubaa.model.dto.AttendanceRecordDto
import cn.edu.ubaa.model.dto.AttendanceTermDto
import cn.edu.ubaa.ui.common.state.Loadable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 考勤查询 UI 状态。
 *
 * @property terms 学期列表。
 * @property selectedTermCode 当前选中的学期代码。
 * @property courses 选中学期的课程列表。
 * @property expandedCourseId 当前展开的课程（同时最多展开一门，避免一次性拉十几门课的明细）。
 * @property details 每门课已加载的考勤明细（按 courseId 缓存；刷新/切学期/重置时清空）。
 */
data class AttendanceUiState(
    val terms: Loadable<List<AttendanceTermDto>> = Loadable(),
    val selectedTermCode: String? = null,
    val courses: Loadable<List<AttendanceCourseDto>> = Loadable(),
    val expandedCourseId: String? = null,
    val details: Map<String, Loadable<List<AttendanceRecordDto>>> = emptyMap(),
) {
  val selectedTerm: AttendanceTermDto?
    get() = terms.data?.firstOrNull { it.code == selectedTermCode }
}

/**
 * 考勤查询（iClass）：学期 → 课程 → 某门课的每次课考勤明细。
 *
 * 竞态处理与其它页面一致：每次加载带代际号，切换学期/展开课程/重置后旧响应一律丢弃
 * （shared 网络层会把 CancellationException 吞成旧结果继续回调，只靠 cancel 不够）。
 */
class AttendanceViewModel(
    private val signinApi: SigninApi = SigninApi(),
) : ViewModel() {
  private var loadedOnce = false

  private var termsGeneration = 0
  private var coursesGeneration = 0
  private val detailGenerations = mutableMapOf<String, Int>()

  private var termsJob: Job? = null
  private var coursesJob: Job? = null
  private val detailJobs = mutableMapOf<String, Job>()

  private val _uiState = MutableStateFlow(AttendanceUiState())
  val uiState: StateFlow<AttendanceUiState> = _uiState.asStateFlow()

  /** 首次进入时加载；已加载过则复用（下拉刷新/重试走 [loadTerms]）。 */
  fun ensureLoaded() {
    if (!loadedOnce) loadTerms()
  }

  internal fun hasLoaded(): Boolean = loadedOnce

  /** 加载/刷新学期列表，成功后自动加载当前学期（或保留的原选中学期）的课程。 */
  fun loadTerms() {
    loadedOnce = true
    termsJob?.cancel()
    val generation = ++termsGeneration
    // 学期列表刷新后课程与明细都可能失效：取消在途课程/明细请求并清空明细缓存（展开态收起）。
    coursesJob?.cancel()
    coursesGeneration++
    invalidateAllDetails()
    _uiState.value =
        _uiState.value.copy(
            terms = _uiState.value.terms.startLoading(),
            expandedCourseId = null,
            details = emptyMap(),
        )
    termsJob =
        viewModelScope.launch {
          signinApi
              .getAttendanceTerms()
              .onSuccess { terms ->
                if (generation != termsGeneration) return@onSuccess
                if (terms.isEmpty()) {
                  _uiState.value =
                      _uiState.value.copy(
                          terms = _uiState.value.terms.success(emptyList()),
                          selectedTermCode = null,
                          courses = Loadable.ready(emptyList()),
                      )
                  return@onSuccess
                }
                val previousCode =
                    _uiState.value.selectedTermCode?.takeIf { code -> terms.any { it.code == code } }
                val selected =
                    previousCode
                        ?: terms.firstOrNull { it.current }?.code
                        ?: terms.first().code
                _uiState.value =
                    _uiState.value.copy(
                        terms = _uiState.value.terms.success(terms),
                        selectedTermCode = selected,
                    )
                loadCourses(selected)
              }
              .onFailure { error ->
                if (generation != termsGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        terms = _uiState.value.terms.failure(error.message ?: "学期列表加载失败")
                    )
              }
        }
  }

  /** 重试当前学期的课程列表（保留学期选择）。 */
  fun reloadCourses() {
    val termCode = _uiState.value.selectedTermCode ?: return
    loadCourses(termCode)
  }

  /** 切换学期：清空旧的课程展开/明细缓存并加载新学期课程；旧响应按代际丢弃。 */
  fun selectTerm(termCode: String) {
    val current = _uiState.value
    if (current.selectedTermCode == termCode) return
    coursesJob?.cancel()
    coursesGeneration++
    invalidateAllDetails()
    _uiState.value =
        current.copy(selectedTermCode = termCode, expandedCourseId = null, details = emptyMap())
    loadCourses(termCode)
  }

  /** 点课程卡片：展开/收起；首次展开（或上次失败）时加载该课程考勤明细。 */
  fun toggleCourse(courseId: String) {
    val current = _uiState.value
    if (current.expandedCourseId == courseId) {
      _uiState.value = current.copy(expandedCourseId = null)
      return
    }
    _uiState.value = current.copy(expandedCourseId = courseId)
    val detail = current.details[courseId]
    if (detail == null || (!detail.hasData && detail.error != null)) {
      loadDetail(courseId)
    }
  }

  /** 加载某门课的考勤明细（带代际校验，避免旧课程的明细写回）。 */
  fun loadDetail(courseId: String) {
    detailJobs[courseId]?.cancel()
    val generation = (detailGenerations[courseId] ?: 0) + 1
    detailGenerations[courseId] = generation
    detailJobs[courseId] =
        viewModelScope.launch {
          updateDetail(courseId) { it.startLoading() }
          signinApi
              .getAttendanceDetail(courseId)
              .onSuccess { records ->
                if (generation != detailGenerations[courseId]) return@onSuccess
                updateDetail(courseId) { it.success(records) }
              }
              .onFailure { error ->
                if (generation != detailGenerations[courseId]) return@onFailure
                updateDetail(courseId) { it.failure(error.message ?: "考勤明细加载失败") }
              }
        }
  }

  /** 重置内部标记与状态（连接模式切换等场景）；取消所有在途请求并推进代际。 */
  fun resetLoadedState() {
    loadedOnce = false
    termsJob?.cancel()
    termsJob = null
    coursesJob?.cancel()
    coursesJob = null
    invalidateAllDetails()
    termsGeneration++
    coursesGeneration++
    _uiState.value = AttendanceUiState()
  }

  private fun loadCourses(termCode: String) {
    coursesJob?.cancel()
    val generation = ++coursesGeneration
    coursesJob =
        viewModelScope.launch {
          _uiState.value = _uiState.value.copy(courses = _uiState.value.courses.startLoading())
          signinApi
              .getAttendanceCourses(termCode)
              .onSuccess { courses ->
                if (generation != coursesGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(courses = _uiState.value.courses.success(courses))
              }
              .onFailure { error ->
                if (generation != coursesGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        courses =
                            _uiState.value.courses.failure(error.message ?: "课程列表加载失败")
                    )
              }
        }
  }

  private fun updateDetail(
      courseId: String,
      transform: (Loadable<List<AttendanceRecordDto>>) -> Loadable<List<AttendanceRecordDto>>,
  ) {
    val current = _uiState.value
    val updated = transform(current.details[courseId] ?: Loadable())
    _uiState.value = current.copy(details = current.details + (courseId to updated))
  }

  private fun cancelAllDetailJobs() {
    detailJobs.values.forEach { it.cancel() }
    detailJobs.clear()
  }

  /** 作废所有在途/已缓存的明细请求：取消任务并推进每门课的代际，旧响应（即使吞掉取消）不会写回。 */
  private fun invalidateAllDetails() {
    cancelAllDetailJobs()
    detailGenerations.keys.toList().forEach { key ->
      detailGenerations[key] = (detailGenerations[key] ?: 0) + 1
    }
  }
}
