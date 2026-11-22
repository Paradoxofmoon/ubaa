package cn.edu.ubaa.ui.screens.exam

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.ScheduleApi
import cn.edu.ubaa.model.dto.ExamArrangementData
import cn.edu.ubaa.model.dto.Term
import cn.edu.ubaa.repository.GlobalTermRepository
import cn.edu.ubaa.repository.TermRepository
import cn.edu.ubaa.ui.common.state.Loadable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ExamViewModel(
    private val scheduleApi: ScheduleApi = ScheduleApi(),
    private val termRepository: TermRepository = GlobalTermRepository.instance,
) : ViewModel() {
  private var loadedOnce = false

  private val _uiState = MutableStateFlow(ExamUiState())
  val uiState: StateFlow<ExamUiState> = _uiState.asStateFlow()

  fun ensureLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && loadedOnce) return
    loadTerms(forceRefresh)
  }

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    loadedOnce = false
    _uiState.value = ExamUiState()
  }

  fun loadTerms(forceRefresh: Boolean = false) {
    loadedOnce = true
    viewModelScope.launch {
      _uiState.value = _uiState.value.copy(examData = _uiState.value.examData.startLoading())

      termRepository
          .getTerms(forceRefresh)
          .onSuccess { terms ->
            val selectedTerm = terms.find { it.selected } ?: terms.firstOrNull()
            _uiState.value =
                _uiState.value.copy(
                    terms = terms,
                    selectedTerm = selectedTerm,
                )
            selectedTerm?.let { loadExams(it.itemCode) }
          }
          .onFailure { exception ->
            _uiState.value =
                _uiState.value.copy(
                    examData = _uiState.value.examData.failure(exception.message ?: "加载学期信息失败")
                )
          }
    }
  }

  fun selectTerm(term: Term) {
    if (_uiState.value.selectedTerm != term) {
      _uiState.value = _uiState.value.copy(selectedTerm = term)
      loadExams(term.itemCode)
    }
  }

  private fun loadExams(termCode: String) {
    viewModelScope.launch {
      _uiState.value = _uiState.value.copy(examData = _uiState.value.examData.startLoading())

      scheduleApi
          .getExamArrangement(termCode)
          .onSuccess { examData ->
            _uiState.value =
                _uiState.value.copy(examData = _uiState.value.examData.success(examData))
          }
          .onFailure { exception ->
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
