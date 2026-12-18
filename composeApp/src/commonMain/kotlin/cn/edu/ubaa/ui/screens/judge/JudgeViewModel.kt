package cn.edu.ubaa.ui.screens.judge

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.JudgeApi
import cn.edu.ubaa.model.dto.JudgeAssignmentDetailDto
import cn.edu.ubaa.model.dto.JudgeAssignmentDetailKeyDto
import cn.edu.ubaa.model.dto.JudgeAssignmentSummaryDto
import cn.edu.ubaa.model.dto.JudgeAssignmentsResponse
import cn.edu.ubaa.model.dto.JudgeSubmissionStatus
import cn.edu.ubaa.ui.common.state.Loadable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

enum class JudgeSortField {
  START_TIME,
  DUE_TIME,
}

data class JudgeUiState(
    val assignments: Loadable<JudgeAssignmentsResponse> = Loadable(),
    val visibleAssignments: List<JudgeAssignmentSummaryDto> = emptyList(),
    val isEnrichingAssignments: Boolean = false,
    val isDetailLoading: Boolean = false,
    val assignmentDetail: JudgeAssignmentDetailDto? = null,
    val detailError: String? = null,
    val searchQuery: String = "",
    val sortField: JudgeSortField = JudgeSortField.DUE_TIME,
    val sortAscending: Boolean = true,
    val showExpired: Boolean = false,
    val showOnlyUnfinished: Boolean = true,
)

/** 希冀作业查询模块 ViewModel。 */
@OptIn(ExperimentalTime::class)
class JudgeViewModel(
    private val judgeApi: JudgeApi = JudgeApi(),
    private val userKey: String? = null,
    private val nowProvider: () -> LocalDateTime = {
      Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    },
) : ViewModel() {
  private var assignmentsLoadedOnce = false
  private var assignmentLoadVersion = 0
  private var assignmentDetailGeneration = 0
  private var assignmentDetailEnrichmentJob: Job? = null
  private var assignmentsJob: Job? = null
  private var assignmentDetailJob: Job? = null
  private val assignmentDetailCache = mutableMapOf<String, JudgeAssignmentDetailDto>()
  private val _uiState = MutableStateFlow(JudgeUiState())
  val uiState: StateFlow<JudgeUiState> = _uiState.asStateFlow()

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
    assignmentDetailEnrichmentJob?.cancel()
    assignmentDetailEnrichmentJob = null
    assignmentDetailJob?.cancel()
    assignmentDetailJob = null
    // 在途请求即使吞掉取消继续返回，也会因版本/代际不匹配被丢弃。
    assignmentLoadVersion++
    assignmentDetailGeneration++
    assignmentDetailCache.clear()
    _uiState.value = JudgeUiState()
  }

  fun loadAssignments(refresh: Boolean = false) {
    assignmentsLoadedOnce = true
    assignmentLoadVersion++
    val loadVersion = assignmentLoadVersion
    val includeExpired = _uiState.value.showExpired
    assignmentsJob?.cancel()
    assignmentDetailEnrichmentJob?.cancel()
    assignmentDetailCache.clear()
    assignmentsJob =
        viewModelScope.launch {
          _uiState.value =
              _uiState.value.copy(
                  assignments = _uiState.value.assignments.startLoading(),
                  isEnrichingAssignments = false,
              )

          judgeApi
              .getAssignments(includeExpired = includeExpired, userKey = userKey)
              .onSuccess { response ->
                // 连点刷新/切换「显示已过期」时，旧列表响应后到不能覆盖新一轮列表与补全状态。
                if (loadVersion != assignmentLoadVersion) return@onSuccess
                val currentState = _uiState.value
                val shouldEnrichAssignments =
                    response.assignments.any { it.needsDetailEnrichment() }
                _uiState.value =
                    currentState.copy(
                        assignments = currentState.assignments.success(response),
                        isEnrichingAssignments = shouldEnrichAssignments,
                        visibleAssignments =
                            buildVisibleAssignments(response.assignments, currentState),
                    )
                startAssignmentDetailEnrichment(response.assignments, loadVersion)
              }
              .onFailure { exception ->
                if (loadVersion != assignmentLoadVersion) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        assignments =
                            _uiState.value.assignments.failure(exception.message ?: "加载希冀作业失败"),
                        isEnrichingAssignments = false,
                    )
              }
        }
  }

  fun setSearchQuery(query: String) {
    updateVisibleAssignments { copy(searchQuery = query) }
  }

  fun setSortField(field: JudgeSortField) {
    updateVisibleAssignments { copy(sortField = field) }
  }

  fun toggleSortDirection() {
    updateVisibleAssignments { copy(sortAscending = !sortAscending) }
  }

  fun setShowExpired(enabled: Boolean) {
    val shouldRefresh = enabled && !_uiState.value.showExpired
    updateVisibleAssignments {
      copy(
          showExpired = enabled,
          showOnlyUnfinished = if (enabled) false else showOnlyUnfinished,
      )
    }
    if (shouldRefresh) {
      loadAssignments(refresh = true)
    }
  }

  fun setShowOnlyUnfinished(enabled: Boolean) {
    updateVisibleAssignments { copy(showOnlyUnfinished = enabled && !showExpired) }
  }

  fun loadAssignmentDetail(courseId: String, assignmentId: String) {
    // 快速切换详情：取消上一条详情请求，旧响应即使后到也不会覆盖当前详情/缓存。
    assignmentDetailJob?.cancel()
    assignmentDetailJob = null
    assignmentDetailGeneration++
    assignmentDetailCache[detailCacheKey(courseId, assignmentId)]?.let { cachedDetail ->
      _uiState.value =
          _uiState.value.copy(
              isDetailLoading = false,
              assignmentDetail = cachedDetail,
              detailError = null,
          )
      return
    }

    val generation = assignmentDetailGeneration
    assignmentDetailJob =
        viewModelScope.launch {
          _uiState.value =
              _uiState.value.copy(
                  isDetailLoading = true,
                  assignmentDetail = null,
                  detailError = null,
              )

          judgeApi
              .getAssignmentDetail(courseId, assignmentId)
              .onSuccess { detail ->
                if (generation != assignmentDetailGeneration) return@onSuccess
                assignmentDetailCache[detailCacheKey(detail.courseId, detail.assignmentId)] = detail
                _uiState.value =
                    _uiState.value.copy(
                        isDetailLoading = false,
                        assignmentDetail = detail,
                        detailError = null,
                    )
              }
              .onFailure { exception ->
                if (generation != assignmentDetailGeneration) return@onFailure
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
    assignmentDetailJob?.cancel()
    assignmentDetailJob = null
    assignmentDetailGeneration++
    _uiState.value =
        _uiState.value.copy(
            isDetailLoading = false,
            assignmentDetail = null,
            detailError = null,
        )
  }

  private fun updateVisibleAssignments(transform: JudgeUiState.() -> JudgeUiState) {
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

  private fun startAssignmentDetailEnrichment(
      summaries: List<JudgeAssignmentSummaryDto>,
      loadVersion: Int,
  ) {
    assignmentDetailEnrichmentJob?.cancel()
    val summariesToEnrich = summaries.filter { it.needsDetailEnrichment() }
    if (summariesToEnrich.isEmpty()) {
      _uiState.value = _uiState.value.copy(isEnrichingAssignments = false)
      return
    }

    assignmentDetailEnrichmentJob =
        viewModelScope.launch {
          summariesToEnrich.enrichDetailsInBatches(loadVersion)

          if (loadVersion == assignmentLoadVersion) {
            val currentState = _uiState.value
            _uiState.value =
                currentState.copy(
                    isEnrichingAssignments = false,
                    visibleAssignments =
                        buildVisibleAssignments(
                            currentState.assignments.data?.assignments.orEmpty(),
                            currentState,
                        ),
                )
          }
        }
  }

  private suspend fun List<JudgeAssignmentSummaryDto>.enrichDetailsInBatches(loadVersion: Int) {
    val keys =
        map { summary ->
              JudgeAssignmentDetailKeyDto(
                  courseId = summary.courseId,
                  assignmentId = summary.assignmentId,
              )
            }
            .distinct()
    for (chunk in keys.chunked(JUDGE_DETAIL_ENRICHMENT_BATCH_SIZE)) {
      if (loadVersion != assignmentLoadVersion) return
      val batchResult = judgeApi.getAssignmentDetails(chunk)
      val details = batchResult.getOrNull()?.details.orEmpty()
      details.forEach { detail ->
        assignmentDetailCache[detailCacheKey(detail.courseId, detail.assignmentId)] = detail
        applyEnrichedAssignmentDetail(detail, loadVersion)
      }
      val loadedKeys = details.map { detailCacheKey(it.courseId, it.assignmentId) }.toSet()
      val missingKeys =
          if (batchResult.isFailure) {
            chunk
          } else {
            chunk.filter { key -> detailCacheKey(key.courseId, key.assignmentId) !in loadedKeys }
          }
      missingKeys.forEach { key ->
        if (loadVersion != assignmentLoadVersion) return
        val detail =
            judgeApi.getAssignmentDetail(key.courseId, key.assignmentId).getOrNull()
                ?: return@forEach
        assignmentDetailCache[detailCacheKey(detail.courseId, detail.assignmentId)] = detail
        applyEnrichedAssignmentDetail(detail, loadVersion)
      }
    }
  }

  private fun applyEnrichedAssignmentDetail(
      detail: JudgeAssignmentDetailDto,
      loadVersion: Int,
  ) {
    if (loadVersion != assignmentLoadVersion) return
    _uiState.update { currentState ->
      val currentAssignments = currentState.assignments.data?.assignments.orEmpty()
      val updatedAssignments =
          currentAssignments.map { assignment ->
            if (
                assignment.courseId == detail.courseId &&
                    assignment.assignmentId == detail.assignmentId
            ) {
              detail.toSummary()
            } else {
              assignment
            }
          }
      val response =
          JudgeAssignmentsResponse(
              assignments = updatedAssignments,
              historicalCutoffCourseIds =
                  currentState.assignments.data?.historicalCutoffCourseIds.orEmpty(),
          )
      currentState.copy(
          assignments = currentState.assignments.success(response),
          visibleAssignments = buildVisibleAssignments(response.assignments, currentState),
      )
    }
  }

  private fun buildVisibleAssignments(
      assignments: List<JudgeAssignmentSummaryDto>,
      state: JudgeUiState,
  ): List<JudgeAssignmentSummaryDto> {
    val query = state.searchQuery.trim().lowercase()

    return assignments
        .asSequence()
        .filter { assignment ->
          query.isBlank() ||
              assignment.courseName.lowercase().contains(query) ||
              assignment.title.lowercase().contains(query)
        }
        .filter { assignment -> !state.showOnlyUnfinished || assignment.isUnfinished() }
        .filter { assignment -> state.showExpired || !isExpired(assignment) }
        .sortedWith(compareAssignments(state.sortField, state.sortAscending))
        .toList()
  }

  private fun compareAssignments(
      sortField: JudgeSortField,
      ascending: Boolean,
  ): Comparator<JudgeAssignmentSummaryDto> {
    val comparator =
        Comparator<JudgeAssignmentSummaryDto> { left, right ->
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
      assignment: JudgeAssignmentSummaryDto,
      sortField: JudgeSortField,
  ): String? =
      when (sortField) {
        JudgeSortField.START_TIME -> assignment.startTime
        JudgeSortField.DUE_TIME -> assignment.dueTime
      }

  private fun isExpired(assignment: JudgeAssignmentSummaryDto): Boolean {
    val dueTime = parseDateTime(assignment.dueTime) ?: return false
    return dueTime < nowProvider()
  }

  private fun parseDateTime(value: String?): LocalDateTime? {
    val normalized = value?.trim()?.takeIf { it.isNotEmpty() }?.replace(" ", "T") ?: return null
    return runCatching { LocalDateTime.parse(normalized) }.getOrNull()
  }

  private fun JudgeAssignmentSummaryDto.isUnfinished(): Boolean =
      submissionStatus == JudgeSubmissionStatus.UNSUBMITTED ||
          submissionStatus == JudgeSubmissionStatus.PARTIAL

  private fun JudgeAssignmentSummaryDto.needsDetailEnrichment(): Boolean =
      startTime.isNullOrBlank() ||
          dueTime.isNullOrBlank() ||
          submissionStatus == JudgeSubmissionStatus.UNKNOWN

  private fun JudgeAssignmentDetailDto.toSummary(): JudgeAssignmentSummaryDto =
      JudgeAssignmentSummaryDto(
          courseId = courseId,
          courseName = courseName,
          assignmentId = assignmentId,
          title = title,
          startTime = startTime,
          dueTime = dueTime,
          maxScore = maxScore,
          myScore = myScore,
          totalProblems = totalProblems,
          submittedCount = submittedCount,
          submissionStatus = submissionStatus,
          submissionStatusText = submissionStatusText,
      )

  private fun detailCacheKey(courseId: String, assignmentId: String): String =
      "$courseId:$assignmentId"

  companion object {
    private const val JUDGE_DETAIL_ENRICHMENT_BATCH_SIZE = 12
  }
}
