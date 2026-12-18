package cn.edu.ubaa.ui.screens.cgyy

import kotlin.time.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 日期选择条的紧凑标签：`yyyy-MM-dd` → `MM-dd 今天/周X`。
 *
 * 不足 10 位或日期非法时降级为可读文本（不抛异常、不留尾随空格）。
 */
internal fun formatCompactDateLabel(date: String, today: LocalDate = currentCgyyDate()): String {
  if (date.length < 10) return date
  val dateOnly = date.take(10)
  val dayPart = dateOnly.takeLast(5)
  val suffix = dateWeekdaySuffix(dateOnly, today)
  return if (suffix.isEmpty()) dayPart else "$dayPart $suffix"
}

/** 今天返回「今天」，其它合法日期返回周几，无法解析返回空串。 */
internal fun dateWeekdaySuffix(date: String, today: LocalDate = currentCgyyDate()): String {
  val dateOnly = date.take(10)
  val parsedDate = runCatching { LocalDate.parse(dateOnly) }.getOrNull() ?: return ""
  if (dateOnly == today.toString()) return "今天"
  return when (parsedDate.dayOfWeek) {
    DayOfWeek.MONDAY -> "周一"
    DayOfWeek.TUESDAY -> "周二"
    DayOfWeek.WEDNESDAY -> "周三"
    DayOfWeek.THURSDAY -> "周四"
    DayOfWeek.FRIDAY -> "周五"
    DayOfWeek.SATURDAY -> "周六"
    DayOfWeek.SUNDAY -> "周日"
  }
}

private fun currentCgyyDate(): LocalDate =
    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
