package cn.edu.ubaa.ui.screens.spoc

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.SpocApi
import cn.edu.ubaa.model.dto.SpocAssignmentDetailDto
import cn.edu.ubaa.model.dto.SpocAssignmentSummaryDto
import cn.edu.ubaa.model.dto.SpocAssignmentsResponse
import cn.edu.ubaa.model.dto.SpocSubmissionStatus
import cn.edu.ubaa.ui.common.state.Loadable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

enum class SpocSortField {
  START_TIME,
  DUE_TIME,
}

data class SpocUiState(
    val assignments: Loadable<SpocAssignmentsResponse> = Loadable(),
    val visibleAssignments: List<SpocAssignmentSummaryDto> = emptyList(),
    val isDetailLoading: Boolean = false,
    val assignmentDetail: SpocAssignmentDetailDto? = null,
    val detailError: String? = null,
    val searchQuery: String = "",
    val sortField: SpocSortField = SpocSortField.DUE_TIME,
    val sortAscending: Boolean = true,
    val showExpired: Boolean = false,
    val showOnlyUnsubmitted: Boolean = false,
) {
  /**
   * 兼容旧调用方（如首页待办的 SPOC 错误提示）：列表错误已统一由 [assignments] 的 Loadable 承载， 这里只做只读转发，不再单独维护一份永远为 null 的字段。
   */
  val error: String?
    get() = assignments.error
}

/** SPOC 作业查询模块 ViewModel。 */
@OptIn(ExperimentalTime::class)
class SpocViewModel(
    private val spocApi: SpocApi = SpocApi(),
    private val nowProvider: () -> LocalDateTime = {
      Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    },
) : ViewModel() {
  private var assignmentsLoadedOnce = false
  private var assignmentsGeneration = 0
  private var detailGeneration = 0
  private var assignmentsJob: Job? = null
  private var detailJob: Job? = null
  private val _uiState = MutableStateFlow(SpocUiState())
  val uiState: StateFlow<SpocUiState> = _uiState.asStateFlow()

  fun ensureAssignmentsLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && assignmentsLoadedOnce) return
    loadAssignments(refresh = forceRefresh)
  }

  internal fun hasAssignmentsLoaded(): Boolean = assignmentsLoadedOnce

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    assignmentsLoadedOnce = false
    assignmentsJob?.cancel()
    assignmentsJob = null
    detailJob?.cancel()
    detailJob = null
    assignmentsGeneration++
    detailGeneration++
    _uiState.value = SpocUiState()
  }

  fun loadAssignments(refresh: Boolean = false) {
    assignmentsLoadedOnce = true
    // 连续刷新：取消上一轮列表请求，旧响应即使吞掉取消返回也会因代际不匹配被丢弃。
    assignmentsJob?.cancel()
    val generation = ++assignmentsGeneration
    assignmentsJob =
        viewModelScope.launch {
          _uiState.value =
              _uiState.value.copy(assignments = _uiState.value.assignments.startLoading())

          spocApi
              .getAssignments()
              .onSuccess { response ->
                if (generation != assignmentsGeneration) return@onSuccess
                val currentState = _uiState.value
                _uiState.value =
                    currentState.copy(
                        assignments = currentState.assignments.success(response),
                        visibleAssignments =
                            buildVisibleAssignments(response.assignments, currentState),
                    )
              }
              .onFailure { exception ->
                if (generation != assignmentsGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        assignments =
                            _uiState.value.assignments.failure(exception.message ?: "加载 SPOC 作业失败")
                    )
              }
        }
  }

  fun setSearchQuery(query: String) {
    updateVisibleAssignments { copy(searchQuery = query) }
  }

  fun setSortField(field: SpocSortField) {
    updateVisibleAssignments { copy(sortField = field) }
  }

  fun toggleSortDirection() {
    updateVisibleAssignments { copy(sortAscending = !sortAscending) }
  }

  fun setShowExpired(enabled: Boolean) {
    updateVisibleAssignments { copy(showExpired = enabled) }
  }

  fun setShowOnlyUnsubmitted(enabled: Boolean) {
    updateVisibleAssignments { copy(showOnlyUnsubmitted = enabled) }
  }

  fun loadAssignmentDetail(assignmentId: String) {
    // 快速切换详情：取消上一条详情请求，旧响应即使后到也不会覆盖当前详情。
    detailJob?.cancel()
    val generation = ++detailGeneration
    detailJob =
        viewModelScope.launch {
          _uiState.value =
              _uiState.value.copy(
                  isDetailLoading = true,
                  assignmentDetail = null,
                  detailError = null,
              )

          spocApi
              .getAssignmentDetail(assignmentId)
              .onSuccess { detail ->
                if (generation != detailGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(
                        isDetailLoading = false,
                        assignmentDetail = detail,
                        detailError = null,
                    )
              }
              .onFailure { exception ->
                if (generation != detailGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        isDetailLoading = false,
                        assignmentDetail = null,
                        detailError = exception.message ?: "加载作业详情失败",
                    )
              }
        }
  }

  fun clearAssignmentDetail() {
    // 关闭详情时作废在途请求，避免关闭后旧详情又写回来。
    detailJob?.cancel()
    detailJob = null
    detailGeneration++
    _uiState.value =
        _uiState.value.copy(
            isDetailLoading = false,
            assignmentDetail = null,
            detailError = null,
        )
  }

  private fun updateVisibleAssignments(transform: SpocUiState.() -> SpocUiState) {
    val nextState = _uiState.value.transform()
    _uiState.value =
        nextState.copy(
            visibleAssignments =
                buildVisibleAssignments(
                    nextState.assignments.data?.assignments.orEmpty(),
                    nextState,
                )
        )
  }

  private fun buildVisibleAssignments(
      assignments: List<SpocAssignmentSummaryDto>,
      state: SpocUiState,
  ): List<SpocAssignmentSummaryDto> {
    val query = state.searchQuery.trim().lowercase()

    return assignments
        .asSequence()
        .filter { assignment ->
          query.isBlank() ||
              assignment.courseName.lowercase().contains(query) ||
              assignment.title.lowercase().contains(query)
        }
        .filter { assignment ->
          !state.showOnlyUnsubmitted ||
              assignment.submissionStatus == SpocSubmissionStatus.UNSUBMITTED
        }
        .filter { assignment -> state.showExpired || !isExpired(assignment) }
        .sortedWith(compareAssignments(state.sortField, state.sortAscending))
        .toList()
  }

  private fun compareAssignments(
      sortField: SpocSortField,
      ascending: Boolean,
  ): Comparator<SpocAssignmentSummaryDto> {
    val comparator =
        Comparator<SpocAssignmentSummaryDto> { left, right ->
          val leftTime = parseDateTime(resolveSortValue(left, sortField))
          val rightTime = parseDateTime(resolveSortValue(right, sortField))
          when {
            leftTime == null && rightTime == null ->
                compareValuesBy(left, right, { it.courseName }, { it.title })
            leftTime == null -> 1
            rightTime == null -> -1
            else -> {
              val timeComparison = leftTime.compareTo(rightTime)
              if (timeComparison != 0) {
                timeComparison
              } else {
                compareValuesBy(left, right, { it.courseName }, { it.title })
              }
            }
          }
        }
    return if (ascending) comparator else comparator.reversed()
  }

  private fun resolveSortValue(
      assignment: SpocAssignmentSummaryDto,
      sortField: SpocSortField,
  ): String? =
      when (sortField) {
        SpocSortField.START_TIME -> assignment.startTime
        SpocSortField.DUE_TIME -> assignment.dueTime
      }

  private fun isExpired(assignment: SpocAssignmentSummaryDto): Boolean {
    val dueTime = parseDateTime(assignment.dueTime) ?: return false
    return dueTime < nowProvider()
  }

  private fun parseDateTime(value: String?): LocalDateTime? {
    val normalized = value?.trim()?.takeIf { it.isNotEmpty() }?.replace(" ", "T") ?: return null
    return runCatching { LocalDateTime.parse(normalized) }.getOrNull()
  }
}
