package cn.edu.ubaa.ui.screens.grade

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.GradeApi
import cn.edu.ubaa.model.dto.GradeData
import cn.edu.ubaa.model.dto.Term
import cn.edu.ubaa.repository.GlobalTermRepository
import cn.edu.ubaa.repository.TermRepository
import cn.edu.ubaa.ui.common.state.Loadable
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal interface GradeDataSource {
  suspend fun getGrades(termCode: String): Result<GradeData>
}

internal interface GradeTermsSource {
  suspend fun getTerms(forceRefresh: Boolean): Result<List<Term>>
}

private class ApiGradeDataSource(private val gradeApi: GradeApi = GradeApi()) : GradeDataSource {
  override suspend fun getGrades(termCode: String): Result<GradeData> = gradeApi.getGrades(termCode)
}

private class RepositoryGradeTermsSource(
    private val termRepository: TermRepository = GlobalTermRepository.instance
) : GradeTermsSource {
  override suspend fun getTerms(forceRefresh: Boolean): Result<List<Term>> =
      termRepository.getTerms(forceRefresh)
}

class GradeViewModel
internal constructor(
    private val gradeSource: GradeDataSource = ApiGradeDataSource(),
    private val termsSource: GradeTermsSource = RepositoryGradeTermsSource(),
) : ViewModel() {
  private var loadedOnce = false

  /** 每轮全量加载（学期 + 各学期成绩）自增；旧轮次的回调据此丢弃，避免过期结果覆盖新状态。 */
  private var termsGeneration = 0

  /** 每次切换选中学期自增；全量加载据此判断当前选中学期是否仍归它管，按需加载据此丢弃过期结果。 */
  private var selectionGeneration = 0

  private var termsJob: Job? = null
  private var selectedGradesJob: Job? = null

  private val _uiState = MutableStateFlow(GradeUiState())
  val uiState: StateFlow<GradeUiState> = _uiState.asStateFlow()

  fun ensureLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && loadedOnce) return
    loadTerms(forceRefresh)
  }

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    loadedOnce = false
    termsJob?.cancel()
    termsJob = null
    selectedGradesJob?.cancel()
    selectedGradesJob = null
    // 在途请求即使吞掉取消继续返回，也会因代际不匹配被丢弃。
    termsGeneration++
    selectionGeneration++
    _uiState.value = GradeUiState()
  }

  fun loadTerms(forceRefresh: Boolean = false) {
    loadedOnce = true
    // 新一轮全量加载接管当前选中学期：取消上一轮全量加载与在途的按需加载，避免旧响应回写。
    termsJob?.cancel()
    selectedGradesJob?.cancel()
    selectedGradesJob = null
    selectionGeneration++
    val generation = ++termsGeneration

    val current = _uiState.value
    val hasExistingContent = current.gradeData.data != null
    _uiState.value =
        current.copy(
            gradeData =
                when {
                  // 没有旧数据（或强制刷新）时才展示加载态：有数据走 Refreshing，没数据走 Loading。
                  !hasExistingContent || forceRefresh -> current.gradeData.startLoading()
                  else -> current.gradeData.copy(phase = Loadable.Phase.Ready, error = null)
                },
            isSummaryLoading = false,
            termGrades = if (hasExistingContent) current.termGrades else emptyMap(),
        )

    termsJob =
        viewModelScope.launch {
          termsSource
              .getTerms(forceRefresh)
              .onSuccess { terms ->
                if (generation != termsGeneration) return@onSuccess
                // 学期列表确定后，服务器选中的学期接管当前选中态：作废在途的按需加载并重新计代。
                selectedGradesJob?.cancel()
                selectedGradesJob = null
                val selectionEpoch = ++selectionGeneration
                val selectedTerm = terms.find { it.selected } ?: terms.firstOrNull()
                val latest = _uiState.value
                if (selectedTerm == null) {
                  _uiState.value =
                      latest.copy(
                          terms = terms,
                          selectedTerm = null,
                          gradeData =
                              if (latest.gradeData.data != null) {
                                latest.gradeData.copy(phase = Loadable.Phase.Ready, error = null)
                              } else {
                                // 没有任何学期可展示：回到初始态（界面为空，不保留伪造的加载/错误）。
                                Loadable()
                              },
                      )
                  return@onSuccess
                }
                _uiState.value = latest.copy(terms = terms, selectedTerm = selectedTerm)
                loadAllGrades(generation, selectionEpoch, terms, selectedTerm)
              }
              .onFailure { exception ->
                if (generation != termsGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        gradeData =
                            _uiState.value.gradeData.failure(exception.message ?: "加载学期信息失败"),
                        isSummaryLoading = false,
                    )
              }
        }
  }

  fun selectTerm(term: Term) {
    val current = _uiState.value
    if (current.selectedTerm == term) return
    // 切换学期：作废上一次按需加载，避免旧学期响应后到覆盖新学期成绩。
    selectedGradesJob?.cancel()
    selectedGradesJob = null
    val generation = ++selectionGeneration
    val cachedGradeData = current.termGrades[term.itemCode]
    _uiState.value =
        current.copy(
            selectedTerm = term,
            gradeData =
                if (cachedGradeData != null) {
                  Loadable.ready(cachedGradeData)
                } else {
                  Loadable(data = null, phase = Loadable.Phase.Loading)
                },
        )
    if (cachedGradeData == null) {
      loadGrades(term.itemCode, generation)
    }
  }

  /**
   * 加载所有学期成绩：先加载选中学期，再逐学期补拉用于「全部成绩」汇总。
   *
   * [selectionEpoch] 是全量加载开始时选中学期的代际。用户中途切换学期后，本轮只负责填充 [GradeUiState.termGrades] 汇总缓存与
   * [GradeUiState.isSummaryLoading]，不再改写当前选中学期的 [GradeUiState.gradeData]（归按需加载管）。
   */
  private suspend fun loadAllGrades(
      generation: Int,
      selectionEpoch: Int,
      terms: List<Term>,
      selectedTerm: Term,
  ) = coroutineScope {
    _uiState.value = _uiState.value.copy(isSummaryLoading = terms.size > 1)
    val orderedTerms =
        listOf(selectedTerm) + terms.filterNot { it.itemCode == selectedTerm.itemCode }
    val requests =
        orderedTerms.map { term -> term to async { gradeSource.getGrades(term.itemCode) } }
    val selectedRequest = requests.first()
    val remainingRequests = requests.drop(1)

    val selectedResult = selectedRequest.second.await()
    if (generation != termsGeneration) return@coroutineScope
    val ownsSelectedTerm = selectionEpoch == selectionGeneration
    val selectedGradeData = selectedResult.getOrNull()
    if (selectedGradeData == null) {
      remainingRequests.forEach { (_, request) -> request.cancel() }
      val exception = selectedResult.exceptionOrNull()
      _uiState.value =
          if (ownsSelectedTerm) {
            _uiState.value.copy(
                gradeData = _uiState.value.gradeData.failure(exception?.message ?: "加载成绩信息失败"),
                isSummaryLoading = false,
            )
          } else {
            // 选中学期已切走：旧选中学期失败不能覆盖新学期成绩/错误，只收尾汇总加载标记。
            _uiState.value.copy(isSummaryLoading = false)
          }
      return@coroutineScope
    }

    _uiState.value =
        _uiState.value.copy(
            isSummaryLoading = remainingRequests.isNotEmpty(),
            gradeData =
                if (ownsSelectedTerm) {
                  _uiState.value.gradeData.success(selectedGradeData)
                } else {
                  _uiState.value.gradeData
                },
            termGrades =
                _uiState.value.termGrades + (selectedRequest.first.itemCode to selectedGradeData),
        )

    remainingRequests.forEachIndexed { index, (term, request) ->
      val result = request.await()
      if (generation != termsGeneration) return@coroutineScope
      val gradeData = result.getOrNull()
      if (gradeData == null) {
        // 其余学期只用于汇总：失败不覆盖当前选中学期的成绩与错误，直接收尾。
        _uiState.value = _uiState.value.copy(isSummaryLoading = false)
        return@coroutineScope
      }
      _uiState.value =
          _uiState.value.copy(
              isSummaryLoading = index < remainingRequests.lastIndex,
              termGrades = _uiState.value.termGrades + (term.itemCode to gradeData),
          )
    }
    _uiState.value = _uiState.value.copy(isSummaryLoading = false)
  }

  private fun loadGrades(termCode: String, generation: Int) {
    selectedGradesJob =
        viewModelScope.launch {
          _uiState.value = _uiState.value.copy(gradeData = _uiState.value.gradeData.startLoading())

          gradeSource
              .getGrades(termCode)
              .onSuccess { gradeData ->
                if (generation != selectionGeneration) return@onSuccess
                _uiState.value =
                    _uiState.value.copy(
                        gradeData = _uiState.value.gradeData.success(gradeData),
                        termGrades = _uiState.value.termGrades + (termCode to gradeData),
                    )
              }
              .onFailure { exception ->
                if (generation != selectionGeneration) return@onFailure
                _uiState.value =
                    _uiState.value.copy(
                        gradeData =
                            _uiState.value.gradeData.failure(exception.message ?: "加载成绩信息失败")
                    )
              }
        }
  }
}

/**
 * 成绩页 UI 状态。
 *
 * [gradeData] 是「当前选中学期成绩」这一条异步加载的完整状态（数据 + Loading/Refreshing/Failed + 错误）。 [isSummaryLoading]
 * 是另一条独立的数据轴：其余学期成绩正在后台补拉，用于「全部成绩」汇总卡片显示「统计中」； 这些补拉失败是静默的（不影响当前学期展示），且 [termGrades]
 * 会按学期增量填充，因此不塞进单个 Loadable。
 */
data class GradeUiState(
    val gradeData: Loadable<GradeData> = Loadable(),
    val isSummaryLoading: Boolean = false,
    val terms: List<Term> = emptyList(),
    val selectedTerm: Term? = null,
    val termGrades: Map<String, GradeData> = emptyMap(),
)
