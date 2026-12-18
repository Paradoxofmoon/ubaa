package cn.edu.ubaa.ui.screens.exam

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.ScheduleApi
import cn.edu.ubaa.model.dto.ExamArrangementData
import cn.edu.ubaa.model.dto.Term
import cn.edu.ubaa.repository.GlobalTermRepository
import cn.edu.ubaa.repository.TermRepository
import cn.edu.ubaa.ui.common.state.Loadable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ExamViewModel(
    private val scheduleApi: ScheduleApi = ScheduleApi(),
    private val termRepository: TermRepository = GlobalTermRepository.instance,
) : ViewModel() {
  private var loadedOnce = false

  /** 学期列表加载代际；旧一轮的学期响应（含其后的考试加载）据此丢弃。 */
  private var termsGeneration = 0

  /** 按学期加载考试安排的代际；快速切学期时旧学期响应据此丢弃。 */
  private var examGeneration = 0

  private var termsJob: Job? = null
  private var examsJob: Job? = null

  private val _uiState = MutableStateFlow(ExamUiState())
  val uiState: StateFlow<ExamUiState> = _uiState.asStateFlow()

  fun ensureLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && loadedOnce) return
    loadTerms(forceRefresh)
  }

  /** 整页「重试」：学期列表已加载时只重拉当前选中学期（可能是用户切到的非默认学期）的考试， 不重置选择；只有学期列表为空/缺失时才重新拉学期。 */
  fun retry() {
    val current = _uiState.value
    val selectedTerm = current.selectedTerm
    if (current.terms.isEmpty() || selectedTerm == null) {
      loadTerms(forceRefresh = true)
    } else {
      loadExams(selectedTerm.itemCode)
    }
  }

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    loadedOnce = false
    termsJob?.cancel()
    termsJob = null
    examsJob?.cancel()
    examsJob = null
    termsGeneration++
    examGeneration++
    _uiState.value = ExamUiState()
  }

  fun loadTerms(forceRefresh: Boolean = false) {
    loadedOnce = true
    // 新一轮学期加载：取消在途的学期/考试请求；服务器选中的学期会接管当前选择。
    termsJob?.cancel()
    examsJob?.cancel()
    examsJob = null
    val generation = ++termsGeneration
    examGeneration++
    _uiState.value = _uiState.value.copy(examData = _uiState.value.examData.startLoading())
    termsJob =
        viewModelScope.launch {
          termRepository
              .getTerms(forceRefresh)
              .onSuccess { terms ->
                if (generation != termsGeneration) return@onSuccess
                val previousSelectedTerm = _uiState.value.selectedTerm
                // 刷新时优先保留用户当前选中的学期（仍在列表里），不把用户拉回服务器默认学期；
                // 首次进入/切换连接模式后没有当前选择，才回退到服务器选中项。
                val selectedTerm =
                    previousSelectedTerm?.takeIf { previous ->
                      terms.any { it.itemCode == previous.itemCode }
                    } ?: terms.find { it.selected } ?: terms.firstOrNull()
                // 选中学期没变（如手动刷新）才保留旧考试数据用于「刷新失败保留数据」；换了学期则清掉旧学期数据。
                val keepOldExamData =
                    selectedTerm != null && selectedTerm.itemCode == previousSelectedTerm?.itemCode
                _uiState.value =
                    _uiState.value.copy(
                        terms = terms,
                        selectedTerm = selectedTerm,
                        examData = if (keepOldExamData) _uiState.value.examData else Loadable(),
                    )
                selectedTerm?.let { loadExams(it.itemCode) }
              }
              .onFailure { exception ->
                if (generation != termsGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        examData = _uiState.value.examData.failure(exception.message ?: "加载学期信息失败")
                    )
              }
        }
  }

  fun selectTerm(term: Term) {
    if (_uiState.value.selectedTerm != term) {
      // 切换到另一个学期：旧学期的考试数据不再属于当前选择，清空后进入 Loading（与原界面转圈、失败整页报错一致）。
      _uiState.value = _uiState.value.copy(selectedTerm = term, examData = Loadable())
      loadExams(term.itemCode)
    }
  }

  private fun loadExams(termCode: String) {
    // 切学期会取消上一学期的请求；旧响应即使吞掉取消返回，也会因代际不匹配被丢弃。
    examsJob?.cancel()
    val generation = ++examGeneration
    examsJob =
        viewModelScope.launch {
          _uiState.value = _uiState.value.copy(examData = _uiState.value.examData.startLoading())

          scheduleApi
              .getExamArrangement(termCode)
              .onSuccess { examData ->
                if (generation != examGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(examData = _uiState.value.examData.success(examData))
              }
              .onFailure { exception ->
                if (generation != examGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        examData = _uiState.value.examData.failure(exception.message ?: "加载考试信息失败")
                    )
              }
        }
  }
}

data class ExamUiState(
    val terms: List<Term> = emptyList(),
    val selectedTerm: Term? = null,
    val examData: Loadable<ExamArrangementData> = Loadable(),
)
