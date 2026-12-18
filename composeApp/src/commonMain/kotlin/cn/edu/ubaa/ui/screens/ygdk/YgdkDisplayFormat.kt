package cn.edu.ubaa.ui.screens.ygdk

import cn.edu.ubaa.model.dto.YgdkOverviewResponse
import cn.edu.ubaa.model.dto.YgdkRecordDto

/** 学期认定次数摘要；目标数缺失或非正数时只展示次数，不拼出 `x / 0`。 */
internal fun YgdkOverviewResponse?.summaryText(): String {
  val summary = this?.summary
  val count = summary?.termCount ?: 0
  val target = summary?.termTarget
  return if (target != null && target > 0) "本学期认定次数 $count / $target" else "本学期认定次数 $count 次"
}

/** 本周打卡摘要；周目标缺失或非正数时不拼出 `x / 0`；周次数缺失时返回 null（不显示该行）。 */
internal fun YgdkOverviewResponse?.weeklySummaryText(): String? {
  val summary = this?.summary ?: return null
  val weekCount = summary.weekCount ?: return null
  val weekTarget = summary.weekTarget
  return if (weekTarget != null && weekTarget > 0) "本周打卡 $weekCount / $weekTarget"
  else "本周打卡 $weekCount 次"
}

/**
 * 打卡记录时间展示：开始、结束都在时展示为 `开始 - 结束时间`（结束只取时分）； 只有开始时间时展示开始时间；否则视为时间待定。
 */
internal fun YgdkRecordDto.displayTimeText(): String {
  val start = startTime?.trim().orEmpty()
  val end = endTime?.trim().orEmpty()
  return when {
    start.isNotEmpty() && end.isNotEmpty() -> "$start - ${end.substringAfter(' ', end)}"
    start.isNotEmpty() -> start
    else -> "时间待定"
  }
}

/** 列表展示用去重：分页期间若服务端数据前移导致同一条记录跨页重复，避免 LazyColumn key 冲突。 */
internal fun List<YgdkRecordDto>.dedupeByRecordId(): List<YgdkRecordDto> =
    distinctBy { it.recordId }
