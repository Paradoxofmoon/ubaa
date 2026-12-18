package cn.edu.ubaa.ui.screens.ygdk

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.YgdkApi
import cn.edu.ubaa.api.storage.YgdkReminderStore
import cn.edu.ubaa.model.dto.YgdkClockinSubmitRequest
import cn.edu.ubaa.model.dto.YgdkOverviewResponse
import cn.edu.ubaa.model.dto.YgdkRecordDto
import cn.edu.ubaa.ui.common.util.PickedImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime

const val YGDK_FORM_HINT = "所有内容选填，未填则自动生成合理内容，自动填充全透明图片"

data class YgdkFormState(
    val itemId: Int? = null,
    val startTime: String = "",
    val endTime: String = "",
    val place: String = "",
    val shareToSquare: Boolean = false,
    val photo: PickedImage? = null,
)

data class YgdkUiState(
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isSubmitting: Boolean = false,
    val overview: YgdkOverviewResponse? = null,
    val records: List<YgdkRecordDto> = emptyList(),
    val page: Int = 1,
    val pageSize: Int = 20,
    val hasMore: Boolean = false,
    val loadError: String? = null,
    val submitMessage: String? = null,
    val form: YgdkFormState = YgdkFormState(),
    val homeReminderEnabled: Boolean = true,
)

class YgdkViewModel(
    private val ygdkApi: YgdkApi = YgdkApi(),
    private val userKey: String = "",
) : ViewModel() {
  private var loadedOnce = false
  private var overviewLoadedOnce = false
  private var recordsGeneration = 0
  private var overviewGeneration = 0
  private var refreshJob: Job? = null
  private var loadMoreJob: Job? = null
  private var overviewJob: Job? = null
  private val reminderUserKey = userKey.ifBlank { "default" }
  private val _uiState = MutableStateFlow(YgdkUiState())
  val uiState: StateFlow<YgdkUiState> = _uiState.asStateFlow()

  init {
    _uiState.value =
        _uiState.value.copy(
            homeReminderEnabled = YgdkReminderStore.isEnabled(reminderUserKey),
        )
  }

  fun ensureLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && loadedOnce) return
    refreshAll()
  }

  fun refreshAll(onComplete: (() -> Unit)? = null) {
    loadedOnce = true
    overviewLoadedOnce = true
    // 全量刷新会把分页重置为第 1 页：取消在途的「加载更多」与上一轮刷新，
    // 旧分页响应即使吞掉取消返回，也会因 recordsGeneration 不匹配被丢弃，不能追加到新列表。
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    loadMoreJob = null
    overviewJob?.cancel()
    overviewJob = null
    val generation = ++recordsGeneration
    overviewGeneration++
    val pageSize = _uiState.value.pageSize
    refreshJob =
        viewModelScope.launch {
          val current = _uiState.value
          _uiState.value = current.copy(isLoading = true, isLoadingMore = false, loadError = null)
          val overviewResult = ygdkApi.getOverview()
          val recordsResult = ygdkApi.getRecords(page = 1, size = pageSize)
          if (generation != recordsGeneration) return@launch
          val nextOverview = overviewResult.getOrNull() ?: current.overview
          val nextRecords = recordsResult.getOrNull()?.content ?: current.records
          val nextHasMore = recordsResult.getOrNull()?.hasMore ?: current.hasMore
          val error =
              overviewResult.exceptionOrNull()?.message ?: recordsResult.exceptionOrNull()?.message
          _uiState.value =
              _uiState.value.copy(
                  isLoading = false,
                  overview = nextOverview,
                  records = nextRecords,
                  page = 1,
                  hasMore = nextHasMore,
                  loadError = error,
              )
          onComplete?.invoke()
        }
  }

  fun ensureOverviewLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && overviewLoadedOnce) return
    refreshOverviewOnly()
  }

  internal fun hasOverviewLoaded(): Boolean = overviewLoadedOnce

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    loadedOnce = false
    overviewLoadedOnce = false
    refreshJob?.cancel()
    refreshJob = null
    loadMoreJob?.cancel()
    loadMoreJob = null
    overviewJob?.cancel()
    overviewJob = null
    recordsGeneration++
    overviewGeneration++
    _uiState.value = YgdkUiState(homeReminderEnabled = YgdkReminderStore.isEnabled(reminderUserKey))
  }

  fun refreshOverviewOnly() {
    overviewLoadedOnce = true
    overviewJob?.cancel()
    val generation = ++overviewGeneration
    overviewJob =
        viewModelScope.launch {
          val current = _uiState.value
          _uiState.value = current.copy(isLoading = true, loadError = null)
          ygdkApi
              .getOverview()
              .onSuccess { overview ->
                if (generation != overviewGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(
                        isLoading = false,
                        overview = overview,
                        loadError = null,
                    )
              }
              .onFailure {
                if (generation != overviewGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        isLoading = false,
                        loadError = it.message ?: "加载阳光打卡失败",
                    )
              }
        }
  }

  fun setHomeReminderEnabled(enabled: Boolean) {
    YgdkReminderStore.setEnabled(reminderUserKey, enabled)
    _uiState.value = _uiState.value.copy(homeReminderEnabled = enabled)
  }

  fun markHomeReminderWeekDone(weekKey: String) {
    YgdkReminderStore.markWeekDone(reminderUserKey, weekKey)
  }

  fun markHomeReminderTermDone(termKey: String) {
    YgdkReminderStore.markTermDone(reminderUserKey, termKey)
  }

  fun isHomeReminderWeekDone(weekKey: String): Boolean =
      YgdkReminderStore.isWeekDone(reminderUserKey, weekKey)

  fun isHomeReminderTermDone(termKey: String): Boolean =
      YgdkReminderStore.isTermDone(reminderUserKey, termKey)

  fun loadMoreRecords() {
    val current = _uiState.value
    if (current.isLoading || current.isLoadingMore || !current.hasMore) return
    val generation = recordsGeneration
    val nextPage = current.page + 1
    // 先同步标记 loading，避免连点触发两次「加载更多」。
    _uiState.value = current.copy(isLoadingMore = true, loadError = null)
    loadMoreJob =
        viewModelScope.launch {
          ygdkApi
              .getRecords(page = nextPage, size = current.pageSize)
              .onSuccess { page ->
                // 期间若发生全量刷新（page 归 1），旧分页结果直接丢弃，不能追加到新列表或写回旧页码。
                if (generation != recordsGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(
                        isLoadingMore = false,
                        records = _uiState.value.records + page.content,
                        page = nextPage,
                        hasMore = page.hasMore,
                    )
              }
              .onFailure {
                if (generation != recordsGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        isLoadingMore = false,
                        loadError = it.message ?: "加载记录失败",
                    )
              }
        }
  }

  fun updateItemId(itemId: Int?) {
    _uiState.value = _uiState.value.copy(form = _uiState.value.form.copy(itemId = itemId))
  }

  fun updateStartTime(value: String) {
    _uiState.value = _uiState.value.copy(form = _uiState.value.form.copy(startTime = value))
  }

  fun updateEndTime(value: String) {
    _uiState.value = _uiState.value.copy(form = _uiState.value.form.copy(endTime = value))
  }

  fun updatePlace(value: String) {
    _uiState.value = _uiState.value.copy(form = _uiState.value.form.copy(place = value))
  }

  fun setShareToSquare(enabled: Boolean) {
    _uiState.value = _uiState.value.copy(form = _uiState.value.form.copy(shareToSquare = enabled))
  }

  fun setPhoto(image: PickedImage) {
    _uiState.value = _uiState.value.copy(form = _uiState.value.form.copy(photo = image))
  }

  fun clearPhoto() {
    _uiState.value = _uiState.value.copy(form = _uiState.value.form.copy(photo = null))
  }

  fun clearSubmitMessage() {
    _uiState.value = _uiState.value.copy(submitMessage = null)
  }

  fun showMessage(message: String) {
    _uiState.value = _uiState.value.copy(submitMessage = message)
  }

  fun submitClockin(onSuccess: (() -> Unit)? = null) {
    // 防重：同一时间只允许一个打卡提交在途，重复点击直接忽略。
    if (_uiState.value.isSubmitting) return
    val current = _uiState.value
    val validationError = validateForm(current.form)
    if (validationError != null) {
      _uiState.value = current.copy(submitMessage = validationError)
      return
    }

    // 先同步置 isSubmitting，避免同一帧内连点两次都通过防重判断。
    _uiState.value = _uiState.value.copy(isSubmitting = true, submitMessage = null)
    viewModelScope.launch {
      val result =
          ygdkApi.submitClockin(
              YgdkClockinSubmitRequest(
                  itemId = current.form.itemId,
                  startTime = current.form.startTime.ifBlank { null },
                  endTime = current.form.endTime.ifBlank { null },
                  place = current.form.place.ifBlank { null },
                  shareToSquare = current.form.shareToSquare,
                  photo =
                      current.form.photo?.let {
                        cn.edu.ubaa.model.dto.YgdkPhotoUpload(
                            bytes = it.bytes,
                            fileName = it.fileName,
                            mimeType = it.mimeType,
                        )
                      },
              )
          )
      result
          .onSuccess { response ->
            _uiState.value =
                _uiState.value.copy(
                    isSubmitting = false,
                    submitMessage = response.message,
                    form = YgdkFormState(),
                    overview =
                        _uiState.value.overview?.let { overview ->
                          response.summary?.let { summary -> overview.copy(summary = summary) }
                              ?: overview
                        },
                )
            refreshAll(onComplete = onSuccess)
          }
          .onFailure { error ->
            _uiState.value =
                _uiState.value.copy(
                    isSubmitting = false,
                    submitMessage = error.message ?: "打卡失败",
                )
          }
    }
  }

  private fun validateForm(form: YgdkFormState): String? {
    val startTime = form.startTime.trim()
    val endTime = form.endTime.trim()
    if (startTime.isBlank() && endTime.isBlank()) return null
    if (startTime.isBlank() || endTime.isBlank()) return "开始时间和结束时间需要同时填写"
    val start = startTime.parseFormDateTime() ?: return "开始时间格式错误，请使用 yyyy-MM-dd HH:mm"
    val end = endTime.parseFormDateTime() ?: return "结束时间格式错误，请使用 yyyy-MM-dd HH:mm"
    if (start.date != end.date) return "当前仅支持同一天内的一小时打卡"
    if (end.toString() <= start.toString()) return "结束时间必须晚于开始时间"
    return null
  }
}

private fun String.parseFormDateTime(): LocalDateTime? {
  return runCatching { LocalDateTime.parse(trim().replace(' ', 'T')) }.getOrNull()
}
