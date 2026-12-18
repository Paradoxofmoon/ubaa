package cn.edu.ubaa.ui.screens.classroom

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.edu.ubaa.api.feature.ClassroomApi
import cn.edu.ubaa.model.dto.ClassroomInfo
import cn.edu.ubaa.model.dto.ClassroomQueryResponse
import cn.edu.ubaa.ui.common.state.Loadable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** 教室查询状态（统一用 Loadable：Idle / Loading / Ready / Failed）。 */
typealias ClassroomUiState = Loadable<ClassroomQueryResponse>

/** 教室查询模块的 ViewModel。 负责校区选择、日期选择以及在结果中进行模糊搜索过滤。 */
class ClassroomViewModel(private val api: ClassroomApi = ClassroomApi()) : ViewModel() {
  private var queryJob: Job? = null
  private var queryGeneration = 0

  private val _uiState = MutableStateFlow(Loadable<ClassroomQueryResponse>())
  /** 核心查询状态流。 */
  val uiState: StateFlow<ClassroomUiState> = _uiState.asStateFlow()

  private val _xqid = MutableStateFlow(1) // 1: 学院路, 2: 沙河, 3: 杭州
  /** 当前选中的校区 ID。 */
  val xqid: StateFlow<Int> = _xqid.asStateFlow()

  private val _date = MutableStateFlow(getCurrentDate())
  /** 当前选中的查询日期。 */
  val date: StateFlow<String> = _date.asStateFlow()

  private val _searchQuery = MutableStateFlow("")
  /** 当前的搜索关键字流。 */
  val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

  private val _selectedBuilding = MutableStateFlow<String?>(null)
  /** 当前选中的楼栋。null 表示展示全部楼栋。 */
  val selectedBuilding: StateFlow<String?> = _selectedBuilding.asStateFlow()

  /** 当前查询结果中的可选楼栋列表。 */
  val availableBuildings: StateFlow<List<String>> =
      _uiState
          .map { state -> state.data?.let { sortBuildings(it.d.list) } ?: emptyList() }
          .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  /** 根据楼栋与搜索关键字过滤后的教室数据流。 */
  val filteredData: StateFlow<Map<String, List<ClassroomInfo>>> =
      combine(_uiState, _selectedBuilding, _searchQuery) { state, selectedBuilding, query ->
            val data = state.data ?: return@combine emptyMap()
            val allData = data.d.list
            val buildingFilteredData =
                selectedBuilding?.let { building ->
                  allData[building]?.let { listOfClassroom -> mapOf(building to listOfClassroom) }
                      ?: emptyMap()
                } ?: allData
            if (query.isBlank()) {
              buildingFilteredData
            } else {
              buildingFilteredData
                  .mapValues { (_, list) -> list.filter { it.name.contains(query, true) } }
                  .filter { (building, list) ->
                    building.contains(query, true) || list.isNotEmpty()
                  }
            }
          }
          .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

  /** 更新搜索关键字。 */
  fun setSearchQuery(query: String) {
    _searchQuery.value = query
  }

  /** 切换楼栋筛选；再次点击当前楼栋会恢复到全部楼栋。 */
  fun toggleBuilding(building: String) {
    _selectedBuilding.value = if (_selectedBuilding.value == building) null else building
  }

  /** 切换校区并自动重新查询。 */
  fun setXqid(id: Int) {
    _xqid.value = id
    _selectedBuilding.value = null
    query()
  }

  /** 切换日期并自动重新查询。 */
  fun setDate(date: String) {
    _date.value = date
    _selectedBuilding.value = null
    query()
  }

  /** 执行查询动作。 */
  fun query() {
    // 快速切校区/日期：取消上一轮查询；旧响应即使吞掉取消返回，也会因代际不匹配被丢弃。
    queryJob?.cancel()
    val generation = ++queryGeneration
    val xqid = _xqid.value
    val date = _date.value
    queryJob =
        viewModelScope.launch {
          _uiState.value = _uiState.value.startLoading()
          api.queryClassrooms(xqid, date)
              .onSuccess {
                if (generation != queryGeneration) return@onSuccess
                _uiState.value = _uiState.value.success(it)
                if (_selectedBuilding.value !in it.d.list.keys) {
                  _selectedBuilding.value = null
                }
              }
              .onFailure { e ->
                if (generation != queryGeneration) return@onFailure
                _uiState.value = _uiState.value.failure(e.message ?: "未知错误")
              }
        }
  }

  @OptIn(ExperimentalTime::class)
  private fun getCurrentDate(): String {
    val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    return "${now.year}-${(now.month.ordinal + 1).toString().padStart(2, '0')}-${now.day.toString().padStart(2, '0')}"
  }
}

internal fun sortBuildings(allData: Map<String, List<ClassroomInfo>>): List<String> {
  val analysis = analyzeBuildingFloorIds(allData)
  return if (analysis.canUseFloorIdOrdering) {
    analysis.entries
        .sortedWith(
            compareBy<BuildingFloorAnalysisEntry> { it.floorId }
                .thenComparator { left, right -> naturalCompare(left.name, right.name) }
        )
        .map { it.name }
  } else {
    allData.keys.sortedWith(::naturalCompare)
  }
}

internal fun analyzeBuildingFloorIds(
    allData: Map<String, List<ClassroomInfo>>
): BuildingFloorAnalysis {
  val entries =
      allData.map { (building, classrooms) ->
        val floorIds = classrooms.map { it.floorid.trim() }.filter { it.isNotEmpty() }.toSet()
        BuildingFloorAnalysisEntry(
            name = building,
            floorIds = floorIds,
            floorId = floorIds.singleOrNull(),
        )
      }

  val canUseFloorIdOrdering =
      entries.isNotEmpty() &&
          entries.all { it.floorIds.size == 1 && it.floorId != null } &&
          entries.mapNotNull { it.floorId }.distinct().size == entries.size

  return BuildingFloorAnalysis(entries = entries, canUseFloorIdOrdering = canUseFloorIdOrdering)
}

internal data class BuildingFloorAnalysis(
    val entries: List<BuildingFloorAnalysisEntry>,
    val canUseFloorIdOrdering: Boolean,
)

internal data class BuildingFloorAnalysisEntry(
    val name: String,
    val floorIds: Set<String>,
    val floorId: String?,
)

internal fun naturalCompare(left: String, right: String): Int {
  val leftParts = splitNaturalParts(left)
  val rightParts = splitNaturalParts(right)
  val maxSize = maxOf(leftParts.size, rightParts.size)
  for (index in 0 until maxSize) {
    val leftPart = leftParts.getOrNull(index) ?: return -1
    val rightPart = rightParts.getOrNull(index) ?: return 1
    val result =
        when {
          leftPart is NaturalPart.Number && rightPart is NaturalPart.Number ->
              leftPart.value.compareTo(rightPart.value)
          leftPart is NaturalPart.Text && rightPart is NaturalPart.Text ->
              leftPart.value.compareTo(rightPart.value)
          leftPart is NaturalPart.Number -> -1
          else -> 1
        }
    if (result != 0) return result
  }
  return 0
}

internal fun splitNaturalParts(value: String): List<NaturalPart> {
  if (value.isEmpty()) return emptyList()

  val parts = mutableListOf<NaturalPart>()
  val buffer = StringBuilder()
  var digitMode = value.first().isDigit()

  fun flush() {
    if (buffer.isEmpty()) return
    val text = buffer.toString()
    parts +=
        if (digitMode) {
          NaturalPart.Number(text.toIntOrNull() ?: Int.MAX_VALUE)
        } else {
          NaturalPart.Text(text)
        }
    buffer.clear()
  }

  value.forEach { char ->
    val isDigit = char.isDigit()
    if (buffer.isNotEmpty() && isDigit != digitMode) {
      flush()
      digitMode = isDigit
    } else if (buffer.isEmpty()) {
      digitMode = isDigit
    }
    buffer.append(char)
  }
  flush()

  return parts
}

internal sealed interface NaturalPart {
  data class Number(val value: Int) : NaturalPart

  data class Text(val value: String) : NaturalPart
}
