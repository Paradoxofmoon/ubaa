@file:OptIn(kotlin.time.ExperimentalTime::class)

package cn.edu.ubaa.ui.screens.exam

import cn.edu.ubaa.model.dto.Exam
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

internal const val UNDATED_EXAM_KEY = "待定"

internal fun currentExamLocalDateTime(): LocalDateTime =
    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())

/**
 * 考试是否已结束。
 *
 * 按考试日期 + 结束时间（缺省 23:59）判断；日期缺失或无法解析时视为未结束， 避免格式异常把考试误归入「已结束」。
 */
internal fun isExamFinished(exam: Exam, now: LocalDateTime): Boolean {
  val examDate = parseExamDate(exam.examDate) ?: return false
  val endTime = parseExamClockTime(exam.endTime) ?: LocalTime(23, 59)
  return when {
    now.date > examDate -> true
    now.date < examDate -> false
    else -> now.time > endTime
  }
}

/**
 * 日期分组键：取 `examDate` 的日期部分并归一化为 `yyyy-MM-dd`；缺失/空白归为 [UNDATED_EXAM_KEY]。
 *
 * 归一化后 `2026-6-15` 与 `2026-06-15` 会落到同一组，排序也按真实日期而不是字符串字典序。
 */
internal fun examDateGroupKey(exam: Exam): String {
  val raw = exam.examDate?.substringBefore(" ")?.trim().orEmpty()
  if (raw.isEmpty()) return UNDATED_EXAM_KEY
  return parseExamDate(raw)?.toString() ?: raw
}

/** 时间线左侧的短日期（`MM-dd`）；「待定」或无法识别的日期不显示日期标签。 */
internal fun shortExamDateLabel(dateKey: String): String? {
  if (dateKey.isBlank() || dateKey == UNDATED_EXAM_KEY) return null
  val parts = dateKey.split("-")
  return if (parts.size >= 3) "${parts[1]}-${parts[2]}" else dateKey
}

/**
 * 考试日期分组排序。
 *
 * `descending = false` 用于未结束考试（升序），`descending = true` 用于已结束考试（降序）； 「待定」始终排在最后，不会被当成最大/最小日期。
 */
internal fun sortExamDateKeys(keys: Collection<String>, descending: Boolean): List<String> {
  val dated = keys.filter { it != UNDATED_EXAM_KEY }.sorted()
  val ordered = if (descending) dated.reversed() else dated
  return if (UNDATED_EXAM_KEY in keys) ordered + UNDATED_EXAM_KEY else ordered
}

internal fun parseExamDate(raw: String?): LocalDate? {
  val text = raw?.trim().orEmpty()
  if (text.isEmpty()) return null
  runCatching { LocalDate.parse(text) }
      .getOrNull()
      ?.let {
        return it
      }
  val match = FLEXIBLE_EXAM_DATE_PATTERN.find(text) ?: return null
  val (year, month, day) = match.destructured
  return runCatching { LocalDate(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
}

/** 解析考试结束时间：兼容 `HH:mm`、`HH:mm:ss`、`yyyy-MM-dd HH:mm` 以及未补零的 `8:00`。 */
internal fun parseExamClockTime(raw: String?): LocalTime? {
  val text = raw?.trim().orEmpty().substringAfter(' ').trim()
  if (text.isEmpty()) return null
  runCatching { LocalTime.parse(text) }
      .getOrNull()
      ?.let {
        return it
      }
  val parts = text.split(':')
  if (parts.size < 2) return null
  val hour = parts[0].toIntOrNull() ?: return null
  val minute = parts[1].toIntOrNull() ?: return null
  return runCatching { LocalTime(hour, minute) }.getOrNull()
}

private val FLEXIBLE_EXAM_DATE_PATTERN = Regex("""(\d{4})\D+(\d{1,2})\D+(\d{1,2})""")
