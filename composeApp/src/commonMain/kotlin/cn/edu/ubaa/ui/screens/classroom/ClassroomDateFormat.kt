package cn.edu.ubaa.ui.screens.classroom

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime

/**
 * 把 `yyyy-MM-dd` 日期转成 Material3 DatePicker 使用的 UTC 零点毫秒值。
 *
 * 解析失败返回 null（DatePicker 不预选日期），避免把脏数据传给日期选择器。
 */
internal fun classroomDateToUtcMillis(date: String): Long? =
    runCatching { LocalDate.parse(date.trim()) }
        .getOrNull()
        ?.atStartOfDayIn(TimeZone.UTC)
        ?.toEpochMilliseconds()

/** 把 DatePicker 返回的 UTC 零点毫秒值转回 `yyyy-MM-dd` 日期文本。 */
internal fun classroomUtcMillisToDate(millis: Long): String =
    Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.UTC).date.toString()
