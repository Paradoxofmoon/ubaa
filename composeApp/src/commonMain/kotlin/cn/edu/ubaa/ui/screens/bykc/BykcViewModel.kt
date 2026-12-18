package cn.edu.ubaa.ui.screens.bykc

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.BykcApi
import cn.edu.ubaa.model.dto.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 博雅课程列表 UI 状态。 */
data class BykcCoursesUiState(
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val courses: List<BykcCourseDto> = emptyList(),
    val total: Int = 0,
    val totalPages: Int = 0,
    val currentPage: Int = 0,
    val pageSize: Int = 20,
    val hasMorePages: Boolean = false,
    val error: String? = null,
    val profile: BykcUserProfileDto? = null,
)

/** 博雅课程详情 UI 状态。 */
data class BykcCourseDetailUiState(
    val isLoading: Boolean = false,
    val course: BykcCourseDetailDto? = null,
    val error: String? = null,
    /** 是否正在执行操作（如选课或签到）。 */
    val operationInProgress: Boolean = false,
    /** 操作执行结果的消息提示。 */
    val operationMessage: String? = null,
)

/** 已选博雅课程列表 UI 状态。 */
data class BykcChosenCoursesUiState(
    val isLoading: Boolean = false,
    val courses: List<BykcChosenCourseDto> = emptyList(),
    val error: String? = null,
)

/** 博雅修读统计 UI 状态。 */
data class BykcStatisticsUiState(
    val isLoading: Boolean = false,
    val statistics: BykcStatisticsDto? = null,
    val error: String? = null,
)

/** 管理博雅课程功能模块状态的 ViewModel。 负责课程浏览、选课退选、签到以及统计数据的拉取。 */
class BykcViewModel(
    private val bykcApi: BykcApi = BykcApi(),
) : ViewModel() {
  private var profileLoadedOnce = false
  private var chosenLoadedOnce = false
  private var statisticsLoadedOnce = false
  private var coursesLoadedOnce = false
  private var loadedCoursesIncludeExpired: Boolean? = null

  /** reset 代际：操作回调/资料加载据此丢弃 reset 之后的旧回调。 */
  private var resetGeneration = 0

  /** 列表代际：loadCourses 会自增；在途的 loadMoreCourses / 旧列表响应据此丢弃。 */
  private var coursesGeneration = 0
  private var detailGeneration = 0
  private var chosenGeneration = 0
  private var statisticsGeneration = 0

  private var coursesJob: Job? = null
  private var detailJob: Job? = null
  private var chosenJob: Job? = null
  private var statisticsJob: Job? = null

  /** 正在执行选课/退选/签到的课程 ID：同一课程操作进行中忽略重复点击。 */
  private val inFlightOperations = mutableSetOf<Long>()

  private val _coursesState = MutableStateFlow(BykcCoursesUiState())
  /** 课程列表状态流。 */
  val coursesState: StateFlow<BykcCoursesUiState> = _coursesState.asStateFlow()

  private val _courseDetailState = MutableStateFlow(BykcCourseDetailUiState())
  /** 课程详情状态流。 */
  val courseDetailState: StateFlow<BykcCourseDetailUiState> = _courseDetailState.asStateFlow()

  private val _chosenCoursesState = MutableStateFlow(BykcChosenCoursesUiState())
  /** 已选课程状态流。 */
  val chosenCoursesState: StateFlow<BykcChosenCoursesUiState> = _chosenCoursesState.asStateFlow()

  private val _statisticsState = MutableStateFlow(BykcStatisticsUiState())
  /** 统计数据状态流。 */
  val statisticsState: StateFlow<BykcStatisticsUiState> = _statisticsState.asStateFlow()

  fun ensureProfileLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && profileLoadedOnce) return
    loadProfile()
  }

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    profileLoadedOnce = false
    chosenLoadedOnce = false
    statisticsLoadedOnce = false
    coursesLoadedOnce = false
    loadedCoursesIncludeExpired = null
    coursesJob?.cancel()
    coursesJob = null
    detailJob?.cancel()
    detailJob = null
    chosenJob?.cancel()
    chosenJob = null
    statisticsJob?.cancel()
    statisticsJob = null
    resetGeneration++
    coursesGeneration++
    detailGeneration++
    chosenGeneration++
    statisticsGeneration++
    _coursesState.value = BykcCoursesUiState()
    _courseDetailState.value = BykcCourseDetailUiState()
    _chosenCoursesState.value = BykcChosenCoursesUiState()
    _statisticsState.value = BykcStatisticsUiState()
  }

  fun ensureCoursesLoaded(includeExpired: Boolean = false, forceRefresh: Boolean = false) {
    if (!forceRefresh && coursesLoadedOnce && loadedCoursesIncludeExpired == includeExpired) {
      return
    }
    loadCourses(includeExpired = includeExpired)
  }

  fun ensureChosenCoursesLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && chosenLoadedOnce) return
    loadChosenCourses()
  }

  internal fun hasChosenCoursesLoaded(): Boolean = chosenLoadedOnce

  fun ensureStatisticsLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && statisticsLoadedOnce) return
    loadStatistics()
  }

  /** 加载用户的博雅修读次数统计。 */
  fun loadStatistics() {
    statisticsLoadedOnce = true
    statisticsJob?.cancel()
    val generation = ++statisticsGeneration
    statisticsJob =
        viewModelScope.launch {
          _statisticsState.value = _statisticsState.value.copy(isLoading = true, error = null)
          bykcApi
              .getStatistics()
              .onSuccess {
                if (generation != statisticsGeneration) return@onSuccess
                _statisticsState.value =
                    _statisticsState.value.copy(isLoading = false, statistics = it)
              }
              .onFailure {
                if (generation != statisticsGeneration) return@onFailure
                _statisticsState.value =
                    _statisticsState.value.copy(
                        isLoading = false,
                        error = it.message ?: "加载统计信息失败",
                    )
              }
        }
  }

  /**
   * 加载用户的博雅基本资料（仅用于展示）。
   *
   * 失败保持静默（不打扰用户）；但失败后不再把 [profileLoadedOnce] 留在 true，下次 `ensureProfileLoaded()`
   * 会重试，避免一次网络抖动后资料永久缺失且无重试入口。
   */
  fun loadProfile() {
    profileLoadedOnce = true
    val resetAtStart = resetGeneration
    viewModelScope.launch {
      bykcApi
          .getProfile()
          .onSuccess {
            if (resetAtStart != resetGeneration) return@onSuccess
            _coursesState.value = _coursesState.value.copy(profile = it)
          }
          .onFailure { if (resetAtStart == resetGeneration) profileLoadedOnce = false }
    }
  }

  /**
   * 加载（或重新加载）博雅课程列表。
   *
   * @param page 页码。
   * @param size 每页数量。
   * @param includeExpired 是否包含已过期课程。
   */
  fun loadCourses(page: Int = 1, size: Int = 20, includeExpired: Boolean = false) {
    coursesLoadedOnce = true
    loadedCoursesIncludeExpired = includeExpired
    // 重新加载列表：取消在途的上一轮列表/加载更多，并推进代际（旧分页响应不能再追加到新列表）。
    coursesJob?.cancel()
    val generation = ++coursesGeneration
    coursesJob =
        viewModelScope.launch {
          _coursesState.value =
              _coursesState.value.copy(
                  isLoading = true,
                  isLoadingMore = false,
                  error = null,
              )
          bykcApi
              .getCourses(page, size, includeExpired)
              .onSuccess { resp ->
                if (generation != coursesGeneration) return@onSuccess
                _coursesState.value =
                    _coursesState.value.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        courses = resp.courses,
                        total = resp.total,
                        totalPages = resp.totalPages,
                        currentPage = resp.currentPage,
                        pageSize = resp.pageSize,
                        hasMorePages = resp.currentPage < resp.totalPages,
                    )
              }
              .onFailure {
                if (generation != coursesGeneration) return@onFailure
                _coursesState.value =
                    _coursesState.value.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        error = it.message ?: "加载课程列表失败",
                    )
              }
        }
  }

  /** 分页加载更多课程。 */
  fun loadMoreCourses(includeExpired: Boolean = false) {
    val current = _coursesState.value
    if (
        current.isLoading ||
            current.isLoadingMore ||
            current.currentPage < 1 ||
            current.courses.isEmpty() ||
            !current.hasMorePages
    ) {
      return
    }
    // 记录发起分页时的列表代际：期间若 loadCourses 重新加载（page 归 1），本次旧分页结果直接丢弃。
    val generation = coursesGeneration
    val nextPage = current.currentPage + 1
    _coursesState.value = current.copy(isLoadingMore = true)
    coursesJob =
        viewModelScope.launch {
          bykcApi
              .getCourses(nextPage, current.pageSize, includeExpired)
              .onSuccess { resp ->
                if (generation != coursesGeneration) return@onSuccess
                val latest = _coursesState.value
                _coursesState.value =
                    latest.copy(
                        isLoadingMore = false,
                        courses = latest.courses + resp.courses,
                        total = resp.total,
                        totalPages = resp.totalPages,
                        currentPage = resp.currentPage,
                        pageSize = resp.pageSize,
                        hasMorePages = resp.currentPage < resp.totalPages,
                        error = null,
                    )
              }
              .onFailure {
                if (generation != coursesGeneration) return@onFailure
                val latest = _coursesState.value
                _coursesState.value =
                    latest.copy(isLoadingMore = false, error = it.message ?: "加载更多失败")
              }
        }
  }

  /** 获取指定课程的详细数据。 */
  fun loadCourseDetail(courseId: Long) {
    // 快速切换课程详情：取消上一条请求，旧响应后到不覆盖当前课程。
    detailJob?.cancel()
    val generation = ++detailGeneration
    detailJob =
        viewModelScope.launch {
          _courseDetailState.value = BykcCourseDetailUiState(isLoading = true)
          bykcApi
              .getCourseDetail(courseId)
              .onSuccess {
                if (generation != detailGeneration) return@onSuccess
                _courseDetailState.value = BykcCourseDetailUiState(isLoading = false, course = it)
              }
              .onFailure {
                if (generation != detailGeneration) return@onFailure
                _courseDetailState.value =
                    BykcCourseDetailUiState(isLoading = false, error = it.message ?: "详情加载失败")
              }
        }
  }

  /** 获取当前已报名的课程列表。 */
  fun loadChosenCourses() {
    chosenLoadedOnce = true
    chosenJob?.cancel()
    val generation = ++chosenGeneration
    chosenJob =
        viewModelScope.launch {
          _chosenCoursesState.value = _chosenCoursesState.value.copy(isLoading = true, error = null)
          bykcApi
              .getChosenCourses()
              .onSuccess {
                if (generation != chosenGeneration) return@onSuccess
                _chosenCoursesState.value =
                    _chosenCoursesState.value.copy(isLoading = false, courses = it)
              }
              .onFailure {
                if (generation != chosenGeneration) return@onFailure
                _chosenCoursesState.value =
                    _chosenCoursesState.value.copy(
                        isLoading = false,
                        error = it.message ?: "加载已选失败",
                    )
              }
        }
  }

  /** 选课操作。成功后会自动刷新关联的状态；同一课程操作在途时忽略重复点击。 */
  fun selectCourse(courseId: Long, onComplete: (Boolean, String) -> Unit) {
    runCourseOperation(
        courseId = courseId,
        failureMessage = "选课失败",
        onComplete = onComplete,
        execute = { bykcApi.selectCourse(courseId) },
        afterSuccess = {
          loadCourseDetail(courseId)
          loadChosenCourses()
          loadCourses(includeExpired = loadedCoursesIncludeExpired ?: false)
        },
    )
  }

  /** 退选操作；同一课程操作在途时忽略重复点击。 */
  fun deselectCourse(courseId: Long, onComplete: (Boolean, String) -> Unit) {
    runCourseOperation(
        courseId = courseId,
        failureMessage = "退选失败",
        onComplete = onComplete,
        execute = { bykcApi.deselectCourse(courseId) },
        afterSuccess = {
          loadCourseDetail(courseId)
          loadChosenCourses()
          loadCourses(includeExpired = loadedCoursesIncludeExpired ?: false)
        },
    )
  }

  /** 签到/签退操作；同一课程操作在途时忽略重复点击。 */
  fun signCourse(
      courseId: Long,
      lat: Double?,
      lng: Double?,
      signType: Int,
      onComplete: (Boolean, String) -> Unit,
  ) {
    runCourseOperation(
        courseId = courseId,
        failureMessage = "签到失败",
        onComplete = onComplete,
        execute = { bykcApi.signCourse(courseId, lat, lng, signType) },
        afterSuccess = {
          loadCourseDetail(courseId)
          loadChosenCourses()
        },
    )
  }

  /**
   * 选课/退选/签到共用执行骨架：
   * - 同一课程操作在途时忽略重复点击（[inFlightOperations] 以课程 ID 去重）；
   * - reset 之后旧回调不写状态、不触发 onComplete/后续刷新；
   * - 结束（含异常/取消）后释放该课程的操作锁。
   */
  private fun runCourseOperation(
      courseId: Long,
      failureMessage: String,
      onComplete: (Boolean, String) -> Unit,
      execute: suspend () -> Result<BykcSuccessResponse>,
      afterSuccess: () -> Unit = {},
  ) {
    if (!inFlightOperations.add(courseId)) return
    val resetAtStart = resetGeneration
    viewModelScope.launch {
      try {
        _courseDetailState.value = _courseDetailState.value.copy(operationInProgress = true)
        execute()
            .onSuccess { result ->
              if (resetAtStart != resetGeneration) return@onSuccess
              _courseDetailState.value =
                  _courseDetailState.value.copy(
                      operationInProgress = false,
                      operationMessage = result.message,
                  )
              onComplete(true, result.message)
              afterSuccess()
            }
            .onFailure {
              if (resetAtStart != resetGeneration) return@onFailure
              _courseDetailState.value =
                  _courseDetailState.value.copy(
                      operationInProgress = false,
                      operationMessage = it.message,
                  )
              onComplete(false, it.message ?: failureMessage)
            }
      } finally {
        inFlightOperations.remove(courseId)
      }
    }
  }

  /** 清除当前的操作提示消息。 */
  fun clearOperationMessage() {
    _courseDetailState.value = _courseDetailState.value.copy(operationMessage = null)
  }
}
