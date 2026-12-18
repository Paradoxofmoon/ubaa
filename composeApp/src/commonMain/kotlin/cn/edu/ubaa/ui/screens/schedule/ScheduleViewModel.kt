package cn.edu.ubaa.ui.screens.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.ScheduleApi
import cn.edu.ubaa.api.storage.ScheduleCacheStore
import cn.edu.ubaa.api.storage.ScheduleSnapshotStore
import cn.edu.ubaa.api.storage.nearbyWeekSerials
import cn.edu.ubaa.model.dto.*
import cn.edu.ubaa.repository.GlobalTermRepository
import cn.edu.ubaa.repository.TermRepository
import kotlin.time.Clock
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** 课程表相关业务逻辑的 ViewModel。 负责拉取学期列表、周次列表、周课表详情以及今日课表摘要。 */
class ScheduleViewModel(
    private val scheduleApi: ScheduleApi = ScheduleApi(),
    private val termRepository: TermRepository = GlobalTermRepository.instance,
) : ViewModel() {
  /** 启动核对只检测当前周 ± 此半径的邻近周，不全量拉取。 */
  private companion object {
    const val NEARBY_WEEKS_RADIUS = 3
  }

  private var todayLoadedOnce = false
  private var scheduleLoadedOnce = false
  private var currentWeekLoadedOnce = false

  // 各数据源自增的代际：切换学期/周次/重置后旧代际的回调一律丢弃。
  // 网络层可能把 CancellationException 吞成 Result.failure（甚至继续返回旧结果），
  // 所以仅取消 Job 不够，回调里必须再核对代际。
  private var todayGeneration = 0
  private var termsGeneration = 0
  private var weeksGeneration = 0
  private var weekGeneration = 0
  private var currentWeekGeneration = 0

  // 课表页的学期/周次/周课表三个加载源共用同一套 isLoading/error。
  // 每次前台加载开始都领取新令牌，只有令牌仍是最新的加载才能结束加载态或写入 error，
  // 避免先发起的旧请求完成时，把仍在加载的新请求的 isLoading 置 false 或覆盖其错误归属。
  private var foregroundToken = 0L

  private var todayJob: Job? = null
  private var termsJob: Job? = null
  private var weeksJob: Job? = null
  private var weekJob: Job? = null
  private var currentWeekJob: Job? = null

  private val _uiState = MutableStateFlow(ScheduleUiState())
  /** 周课表选择与展示的状态流。 */
  val uiState: StateFlow<ScheduleUiState> = _uiState.asStateFlow()

  private val _todayScheduleState = MutableStateFlow(TodayScheduleState())
  /** 今日课表简要摘要的状态流。 */
  val todayScheduleState: StateFlow<TodayScheduleState> = _todayScheduleState.asStateFlow()

  fun ensureTodayLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && todayLoadedOnce) return
    loadTodaySchedule()
  }

  internal fun hasTodayLoaded(): Boolean = todayLoadedOnce

  fun ensureCurrentWeekLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && currentWeekLoadedOnce) return
    loadCurrentWeek(forceRefresh)
  }

  internal fun hasCurrentWeekLoaded(): Boolean = currentWeekLoadedOnce

  fun ensureScheduleLoaded(forceRefresh: Boolean = false) {
    if (!forceRefresh && scheduleLoadedOnce) return
    loadTerms(forceRefresh)
  }

  /** 重置内部加载标记与 UI 状态，用于连接模式切换等场景。 */
  fun resetLoadedState() {
    todayLoadedOnce = false
    scheduleLoadedOnce = false
    currentWeekLoadedOnce = false
    // 取消所有在途请求，并自增全部代际：即使旧请求吞掉取消继续返回，也不再被接受。
    todayJob?.cancel()
    todayJob = null
    termsJob?.cancel()
    termsJob = null
    weeksJob?.cancel()
    weeksJob = null
    weekJob?.cancel()
    weekJob = null
    currentWeekJob?.cancel()
    currentWeekJob = null
    todayGeneration++
    termsGeneration++
    weeksGeneration++
    weekGeneration++
    currentWeekGeneration++
    foregroundToken++
    _uiState.value = ScheduleUiState()
    _todayScheduleState.value = TodayScheduleState()
  }

  /** 加载今日的课程安排摘要：先展示本地缓存，再后台核对更新（服务器慢/挂掉也能立刻看到）。 */
  fun loadTodaySchedule() {
    todayLoadedOnce = true
    todayJob?.cancel()
    todayJob = null
    val generation = ++todayGeneration
    todayJob =
        viewModelScope.launch {
          val today = todayString()
          val cache = ScheduleCacheStore.load()
          val cachedToday =
              cache.todayClasses.takeIf { it.isNotEmpty() && cache.todayDate == today }
          if (generation != todayGeneration) return@launch
          if (cachedToday != null) {
            // 缓存命中：立即展示，不显示加载态
            _todayScheduleState.value =
                TodayScheduleState(isLoading = false, todayClasses = cachedToday, error = null)
          } else {
            _todayScheduleState.value =
                _todayScheduleState.value.copy(isLoading = true, error = null)
          }
          val result = scheduleApi.getTodaySchedule()
          if (generation != todayGeneration) return@launch
          result
              .onSuccess {
                _todayScheduleState.value =
                    TodayScheduleState(isLoading = false, todayClasses = it, error = null)
                // 落盘今日课表快照（桌面小组件）+ 本地缓存；写入失败不影响展示，保留 runCatching。
                runCatching {
                  ScheduleSnapshotStore.save(today, it)
                  ScheduleCacheStore.updateToday(today, it, savedAtEpochMs = nowEpochMs())
                }
              }
              .onFailure {
                if (cachedToday != null) {
                  // 有缓存兜底：静默失败，保留缓存展示
                  _todayScheduleState.value =
                      TodayScheduleState(
                          isLoading = false,
                          todayClasses = cachedToday,
                          error = null,
                      )
                } else {
                  _todayScheduleState.value =
                      _todayScheduleState.value.copy(
                          isLoading = false,
                          error = it.message ?: "加载今日课表失败",
                      )
                }
              }
        }
  }

  private fun loadCurrentWeek(forceRefresh: Boolean = false) {
    currentWeekJob?.cancel()
    currentWeekJob = null
    val generation = ++currentWeekGeneration
    currentWeekJob =
        viewModelScope.launch {
          // 缓存优先：先用缓存的学期/周次推断当前周
          val cache = ScheduleCacheStore.load()
          val cachedCurrentWeek =
              cache.terms
                  .takeIf { it.isNotEmpty() }
                  ?.find { it.selected }
                  ?.let { selected ->
                    cache.weeksByTerm[selected.itemCode].orEmpty().find { it.curWeek }
                  }
          if (generation == currentWeekGeneration && cachedCurrentWeek != null) {
            currentWeekLoadedOnce = true
            _uiState.value = _uiState.value.copy(currentWeek = cachedCurrentWeek)
          }
          // 后台核对更新
          val termsResult = termRepository.getTerms(forceRefresh)
          if (generation != currentWeekGeneration) return@launch
          termsResult.onSuccess { terms ->
            val selectedTerm = terms.find { it.selected } ?: terms.firstOrNull() ?: return@onSuccess
            val weeksResult = scheduleApi.getWeeks(selectedTerm.itemCode)
            if (generation != currentWeekGeneration) return@onSuccess
            weeksResult.onSuccess { weeks ->
              if (generation != currentWeekGeneration) return@onSuccess
              val currentWeek = weeks.find { it.curWeek } ?: weeks.firstOrNull()
              currentWeekLoadedOnce = currentWeek != null
              _uiState.value = _uiState.value.copy(currentWeek = currentWeek)
            }
          }
        }
  }

  /** 加载学期列表：先展示缓存（含缓存的周次与课表），再后台核对更新。 */
  fun loadTerms(forceRefresh: Boolean = false) {
    scheduleLoadedOnce = true
    // 新一轮全量加载接管选中态：取消上一轮学期/周次/周课表加载，避免旧响应回写。
    termsJob?.cancel()
    termsJob = null
    weeksJob?.cancel()
    weeksJob = null
    weekJob?.cancel()
    weekJob = null
    val termGen = ++termsGeneration
    val weeksGen = ++weeksGeneration
    val weekGen = ++weekGeneration
    val token = ++foregroundToken
    termsJob =
        viewModelScope.launch {
          val cache = ScheduleCacheStore.load()
          val cachedTerms = cache.terms.takeIf { it.isNotEmpty() }
          if (termGen != termsGeneration) return@launch
          if (cachedTerms != null) {
            val current = _uiState.value
            val ownsSelection = weeksGen == weeksGeneration && weekGen == weekGeneration
            if (ownsSelection) {
              // 缓存命中：一次性展示缓存里的学期/周次/当前周课表
              val cachedSelected = cachedTerms.find { it.selected } ?: cachedTerms.first()
              val cachedWeeks = cache.weeksByTerm[cachedSelected.itemCode].orEmpty()
              val cachedWeek = cachedWeeks.find { it.curWeek } ?: cachedWeeks.firstOrNull()
              val cachedSchedule =
                  cachedWeek?.let {
                    cache.scheduleByTermWeek[ScheduleCacheStore.termWeekKey(cachedSelected, it)]
                  }
              _uiState.value =
                  current.copy(
                      isLoading = if (token == foregroundToken) false else current.isLoading,
                      error = if (token == foregroundToken) null else current.error,
                      terms = cachedTerms,
                      selectedTerm = cachedSelected,
                      weeks = cachedWeeks,
                      selectedWeek = cachedWeek,
                      weeklySchedule = cachedSchedule,
                  )
            } else {
              // 本轮启动后用户已手动切周/切学期：只补学期列表，不覆盖用户的选择。
              _uiState.value =
                  current.copy(
                      isLoading = if (token == foregroundToken) false else current.isLoading,
                      error = if (token == foregroundToken) null else current.error,
                      terms = cachedTerms,
                  )
            }
          } else if (token == foregroundToken) {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
          }
          reconcileTerms(
              termGen,
              weeksGen,
              weekGen,
              token,
              forceRefresh,
              hadCache = cachedTerms != null,
          )
        }
  }

  private suspend fun reconcileTerms(
      termGen: Int,
      weeksGen: Int,
      weekGen: Int,
      token: Long,
      forceRefresh: Boolean,
      hadCache: Boolean,
  ) {
    val result = termRepository.getTerms(forceRefresh)
    if (termGen != termsGeneration) return
    result
        .onSuccess { terms ->
          if (termGen != termsGeneration) return@onSuccess
          val current = _uiState.value
          // 用户在学期回包前已切周/切学期：只更新学期列表，不接管选中态（选中态归更新的选择管）。
          val ownsSelection = weeksGen == weeksGeneration && weekGen == weekGeneration
          val selectedTerm = terms.find { it.selected } ?: terms.firstOrNull()
          _uiState.value =
              current.copy(
                  isLoading = if (token == foregroundToken) false else current.isLoading,
                  error = if (token == foregroundToken) null else current.error,
                  terms = terms,
                  selectedTerm = if (ownsSelection) selectedTerm else current.selectedTerm,
              )
          // 缓存写入失败不影响主流程（下次仍可重新拉取），保留 runCatching。
          runCatching { ScheduleCacheStore.updateTerms(terms, savedAtEpochMs = nowEpochMs()) }
          if (ownsSelection) {
            selectedTerm?.let {
              reconcileWeeks(
                  it,
                  weeksGen,
                  weekGen,
                  token,
                  hadCache = ScheduleCacheStore.load().weeksByTerm.containsKey(it.itemCode),
              )
            }
          }
        }
        .onFailure { exception ->
          if (termGen != termsGeneration || token != foregroundToken) return@onFailure
          val current = _uiState.value
          _uiState.value =
              if (hadCache) {
                // 有缓存兜底：静默失败
                current.copy(isLoading = false)
              } else {
                current.copy(isLoading = false, error = exception.message ?: "加载学期信息失败")
              }
        }
  }

  /** 切换选中的学期。 */
  fun selectTerm(term: Term) {
    _uiState.value =
        _uiState.value.copy(selectedTerm = term, selectedWeek = null, weeklySchedule = null)
    loadWeeks(term)
  }

  /** 加载指定学期的教学周次：先展示缓存，再后台核对更新。 */
  fun loadWeeks(term: Term) {
    // 切换/重载周次接管学期侧的在途加载：取消旧任务并作废旧代际，避免旧学期回包写入选中态。
    termsJob?.cancel()
    termsJob = null
    termsGeneration++
    weeksJob?.cancel()
    weeksJob = null
    weekJob?.cancel()
    weekJob = null
    val weeksGen = ++weeksGeneration
    val weekGen = ++weekGeneration
    val token = ++foregroundToken
    weeksJob =
        viewModelScope.launch {
          val cache = ScheduleCacheStore.load()
          val cachedWeeks = cache.weeksByTerm[term.itemCode].orEmpty()
          if (weeksGen != weeksGeneration) return@launch
          if (cachedWeeks.isNotEmpty()) {
            val current = _uiState.value
            val ownsWeek = weekGen == weekGeneration
            val cachedWeek = cachedWeeks.find { it.curWeek } ?: cachedWeeks.first()
            val cachedSchedule =
                if (ownsWeek) {
                  cache.scheduleByTermWeek[ScheduleCacheStore.termWeekKey(term, cachedWeek)]
                } else {
                  null
                }
            _uiState.value =
                current.copy(
                    isLoading = if (token == foregroundToken) false else current.isLoading,
                    error = if (token == foregroundToken) null else current.error,
                    weeks = cachedWeeks,
                    selectedWeek = if (ownsWeek) cachedWeek else current.selectedWeek,
                    weeklySchedule =
                        if (ownsWeek && cachedSchedule != null) cachedSchedule
                        else current.weeklySchedule,
                )
          } else if (token == foregroundToken) {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
          }
          reconcileWeeks(term, weeksGen, weekGen, token, hadCache = cachedWeeks.isNotEmpty())
        }
  }

  private suspend fun reconcileWeeks(
      term: Term,
      weeksGen: Int,
      weekGen: Int,
      token: Long,
      hadCache: Boolean,
  ) {
    val result = scheduleApi.getWeeks(term.itemCode)
    if (weeksGen != weeksGeneration) return
    result
        .onSuccess { weeks ->
          if (weeksGen != weeksGeneration) return@onSuccess
          val current = _uiState.value
          val ownsWeek = weekGen == weekGeneration
          val serverSelectedWeek = weeks.find { it.curWeek } ?: weeks.firstOrNull()
          val selectedWeek =
              if (ownsWeek) {
                serverSelectedWeek
              } else {
                // 用户已手动切周：保留其选择（仅当仍在新周列表内），避免周列表回包覆盖切换。
                current.selectedWeek?.takeIf { selected ->
                  weeks.any { it.term == selected.term && it.serialNumber == selected.serialNumber }
                }
              }
          _uiState.value =
              current.copy(
                  isLoading = if (token == foregroundToken) false else current.isLoading,
                  error = if (token == foregroundToken) null else current.error,
                  weeks = weeks,
                  selectedWeek = selectedWeek,
              )
          // 缓存写入失败不影响主流程（下次仍可重新拉取），保留 runCatching。
          runCatching { ScheduleCacheStore.updateWeeks(term, weeks, savedAtEpochMs = nowEpochMs()) }
          if (serverSelectedWeek != null) {
            reconcileNearbyWeeks(term, weeks, serverSelectedWeek, weeksGen, weekGen)
          }
        }
        .onFailure { exception ->
          if (weeksGen != weeksGeneration || token != foregroundToken) return@onFailure
          val current = _uiState.value
          _uiState.value =
              if (hadCache) {
                current.copy(isLoading = false)
              } else {
                current.copy(isLoading = false, error = exception.message ?: "加载周信息失败")
              }
        }
  }

  /**
   * 启动核对：只检测当前周 ± [NEARBY_WEEKS_RADIUS] 的邻近周，不全量拉取。 每拉取一周先写入缓存（扩大缓存覆盖），再与旧缓存比对； 任一邻近周数据有变动 → 触发
   * [refreshAllWeeks] 全量刷新该学期所有周。 手动逐周浏览仍由 [loadWeeklySchedule] 负责（浏览过的周都会记录）。
   */
  private suspend fun reconcileNearbyWeeks(
      term: Term,
      weeks: List<Week>,
      selectedWeek: Week,
      weeksGen: Int,
      weekGen: Int,
  ) {
    var changed = false

    // 1) 当前周：必须核对并展示，避免周列表不完整时漏掉当前周
    val selectedSchedule =
        scheduleApi.getWeeklySchedule(term.itemCode, selectedWeek.serialNumber).getOrNull()
    if (weeksGen != weeksGeneration) return
    if (selectedSchedule != null) {
      val cached =
          ScheduleCacheStore.load()
              .scheduleByTermWeek[ScheduleCacheStore.termWeekKey(term, selectedWeek)]
      if (cached != null && cached != selectedSchedule) {
        changed = true
      }
      // 缓存写入失败不影响主流程，保留 runCatching。
      runCatching {
        ScheduleCacheStore.updateWeeklySchedule(
            term,
            selectedWeek,
            selectedSchedule,
            savedAtEpochMs = nowEpochMs(),
        )
      }
      // 后台核对只允许把「当前学期 + 当前选中周」的结果写回展示态；用户已切走则只更新缓存。
      if (isCurrentWeekSelection(term, selectedWeek, weeksGen, weekGen)) {
        _uiState.value = _uiState.value.copy(weeklySchedule = selectedSchedule)
      }
    }

    // 2) 邻近周：只用于「检测变动」，发现变动才全量刷新
    val totalWeeks = weeks.maxOfOrNull { it.serialNumber } ?: weeks.size
    val nearby =
        nearbyWeekSerials(selectedWeek.serialNumber, totalWeeks, NEARBY_WEEKS_RADIUS) -
            selectedWeek.serialNumber
    for (serial in nearby) {
      val week = weeks.firstOrNull { it.serialNumber == serial } ?: continue
      val schedule = scheduleApi.getWeeklySchedule(term.itemCode, week.serialNumber).getOrNull()
      if (weeksGen != weeksGeneration) return
      if (schedule != null) {
        val cached =
            ScheduleCacheStore.load().scheduleByTermWeek[ScheduleCacheStore.termWeekKey(term, week)]
        if (cached != null && cached != schedule) {
          changed = true
        }
        // 缓存写入失败不影响主流程，保留 runCatching。
        runCatching {
          ScheduleCacheStore.updateWeeklySchedule(
              term,
              week,
              schedule,
              savedAtEpochMs = nowEpochMs(),
          )
        }
      }
    }

    if (changed) {
      refreshAllWeeks(term, weeks, weeksGen, weekGen)
    }
  }

  /** 全量刷新：重新拉取该学期所有周并写入缓存（仅检测到变动时触发）。 */
  private suspend fun refreshAllWeeks(term: Term, weeks: List<Week>, weeksGen: Int, weekGen: Int) {
    for (week in weeks) {
      val schedule = scheduleApi.getWeeklySchedule(term.itemCode, week.serialNumber).getOrNull()
      // 学期已切走/重置：立即停止后续请求，旧学期课表不得回写。
      if (weeksGen != weeksGeneration) return
      if (schedule == null) continue
      // 缓存写入失败不影响主流程，保留 runCatching。
      runCatching {
        ScheduleCacheStore.updateWeeklySchedule(
            term,
            week,
            schedule,
            savedAtEpochMs = nowEpochMs(),
        )
      }
      // 只有仍属于当前学期、当前选中周（且用户没有在核对期间切走）的结果才允许回写展示态。
      if (isCurrentWeekSelection(term, week, weeksGen, weekGen)) {
        _uiState.value = _uiState.value.copy(weeklySchedule = schedule)
      }
    }
  }

  /**
   * 后台核对结果能否写回 [ScheduleUiState.weeklySchedule]：必须仍是同一轮周次加载、用户未切走周次，
   * 且当前选中的学期/周次正是该结果对应的学期/周次（不能只比周序号）。
   */
  private fun isCurrentWeekSelection(term: Term, week: Week, weeksGen: Int, weekGen: Int): Boolean {
    if (weeksGen != weeksGeneration || weekGen != weekGeneration) return false
    val state = _uiState.value
    val selectedTerm = state.selectedTerm ?: return false
    val selectedWeek = state.selectedWeek ?: return false
    return selectedTerm.itemCode == term.itemCode &&
        selectedWeek.term == week.term &&
        selectedWeek.serialNumber == week.serialNumber
  }

  /** 切换选中的周次。 */
  fun selectWeek(week: Week) {
    _uiState.value = _uiState.value.copy(selectedWeek = week)
    _uiState.value.selectedTerm?.let { loadWeeklySchedule(it, week) }
  }

  /** 加载指定学期和周次的完整排课表：先展示缓存，再后台核对更新。 */
  fun loadWeeklySchedule(term: Term, week: Week) {
    weekJob?.cancel()
    weekJob = null
    val weekGen = ++weekGeneration
    val token = ++foregroundToken
    weekJob =
        viewModelScope.launch {
          val key = ScheduleCacheStore.termWeekKey(term, week)
          val cachedSchedule = ScheduleCacheStore.load().scheduleByTermWeek[key]
          if (weekGen != weekGeneration) return@launch
          if (cachedSchedule != null) {
            val current = _uiState.value
            _uiState.value =
                current.copy(
                    isLoading = if (token == foregroundToken) false else current.isLoading,
                    error = if (token == foregroundToken) null else current.error,
                    weeklySchedule = cachedSchedule,
                )
          } else if (token == foregroundToken) {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
          }
          val result = scheduleApi.getWeeklySchedule(term.itemCode, week.serialNumber)
          if (weekGen != weekGeneration) return@launch
          result
              .onSuccess { schedule ->
                val current = _uiState.value
                _uiState.value =
                    current.copy(
                        isLoading = if (token == foregroundToken) false else current.isLoading,
                        weeklySchedule = schedule,
                    )
                // 缓存写入失败不影响主流程，保留 runCatching。
                runCatching {
                  ScheduleCacheStore.updateWeeklySchedule(
                      term,
                      week,
                      schedule,
                      savedAtEpochMs = nowEpochMs(),
                  )
                }
              }
              .onFailure { exception ->
                if (token != foregroundToken) return@onFailure
                val current = _uiState.value
                _uiState.value =
                    if (cachedSchedule != null) {
                      current.copy(isLoading = false)
                    } else {
                      current.copy(isLoading = false, error = exception.message ?: "加载课程表失败")
                    }
              }
        }
  }

  /** 清空错误提示。 */
  fun clearError() {
    _uiState.value = _uiState.value.copy(error = null)
    _todayScheduleState.value = _todayScheduleState.value.copy(error = null)
  }

  private fun nowEpochMs(): Long = Clock.System.now().toEpochMilliseconds()

  private fun todayString(): String =
      Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
}

/** 周课表界面 UI 状态。 */
data class ScheduleUiState(
    val isLoading: Boolean = false,
    val terms: List<Term> = emptyList(),
    val weeks: List<Week> = emptyList(),
    val currentWeek: Week? = null,
    val selectedTerm: Term? = null,
    val selectedWeek: Week? = null,
    val weeklySchedule: WeeklySchedule? = null,
    val error: String? = null,
)

/** 今日摘要界面 UI 状态。 */
data class TodayScheduleState(
    val isLoading: Boolean = false,
    val todayClasses: List<TodayClass> = emptyList(),
    val error: String? = null,
)
