package cn.edu.ubaa.ui.screens.attendance

import cn.edu.ubaa.model.dto.AttendanceRecordDto
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** 一次考勤记录在界面上的状态。 */
internal enum class AttendanceRecordStatus {
  /** 已签到。 */
  Signed,
  /** 未签到（课程已结束且 signStatus=0）。 */
  Missed,
  /** 待签到（课程尚未结束且 signStatus=0）。 */
  Pending,
  /** 其他/无法判断（上游返回了未知状态值或时间无法解析）。 */
  Unknown,
}

/**
 * 结合当前时间判断一条考勤记录的状态。
 *
 * 之所以不直接看 `signStatus`：明细里包含整学期的所有排课（含未来的课），未来课程的 `signStatus` 也是 `0`，
 * 直接当「未签到」会满屏红色。这里用课程结束时间区分「未签到」和「待签到」。
 */
internal fun attendanceRecordStatus(
    record: AttendanceRecordDto,
    now: LocalDateTime,
): AttendanceRecordStatus {
  val raw = record.signStatus.trim()
  if (raw == "1") return AttendanceRecordStatus.Signed
  if (raw == "0") {
    val end = attendanceRecordEnd(record) ?: return AttendanceRecordStatus.Pending
    return if (end <= now) AttendanceRecordStatus.Missed else AttendanceRecordStatus.Pending
  }
  return AttendanceRecordStatus.Unknown
}

internal fun attendanceStatusLabel(status: AttendanceRecordStatus): String =
    when (status) {
      AttendanceRecordStatus.Signed -> "已签到"
      AttendanceRecordStatus.Missed -> "未签到"
      AttendanceRecordStatus.Pending -> "待签到"
      AttendanceRecordStatus.Unknown -> "未知"
    }

/** 课程结束时间（优先 `endTime`，缺失时退回 `startTime`）；无法解析时为 null。 */
internal fun attendanceRecordEnd(record: AttendanceRecordDto): LocalDateTime? {
  val date = parseAttendanceRecordDate(record.date) ?: return null
  val time =
      parseAttendanceRecordTime(record.endTime) ?: parseAttendanceRecordTime(record.startTime)
  return time?.let { LocalDateTime(date, it) }
}

internal fun parseAttendanceRecordDate(value: String): LocalDate? =
    runCatching { LocalDate.parse(value.trim()) }.getOrNull()

internal fun parseAttendanceRecordTime(value: String): LocalTime? {
  val parts = value.trim().split(':')
  if (parts.size < 2) return null
  val hour = parts[0].trim().toIntOrNull() ?: return null
  val minute = parts[1].trim().toIntOrNull() ?: return null
  return runCatching { LocalTime(hour, minute) }.getOrNull()
}

/** 考勤汇总：已签到 / 未签到 / 待签到的次数（总数含未知状态）。 */
internal data class AttendanceSummary(
    val signed: Int,
    val missed: Int,
    val pending: Int,
    val total: Int,
)

internal fun summarizeAttendance(
    records: List<AttendanceRecordDto>,
    now: LocalDateTime,
): AttendanceSummary {
  var signed = 0
  var missed = 0
  var pending = 0
  records.forEach { record ->
    when (attendanceRecordStatus(record, now)) {
      AttendanceRecordStatus.Signed -> signed++
      AttendanceRecordStatus.Missed -> missed++
      AttendanceRecordStatus.Pending -> pending++
      AttendanceRecordStatus.Unknown -> Unit
    }
  }
  return AttendanceSummary(
      signed = signed,
      missed = missed,
      pending = pending,
      total = records.size,
  )
}

/** 展示顺序：新的课在前（日期、开始时间倒序；同时间按 courseSchedId 倒序保持稳定）。 */
internal fun sortAttendanceRecordsForDisplay(
    records: List<AttendanceRecordDto>
): List<AttendanceRecordDto> =
    records.sortedWith(
        compareByDescending<AttendanceRecordDto> { it.date }
            .thenByDescending { it.startTime }
            .thenByDescending { it.courseSchedId }
    )

/** 时间区间文案：`18:50–21:25`；只有一端时显示一端，都没有时提示「时间未知」。 */
internal fun formatAttendanceTimeRange(record: AttendanceRecordDto): String =
    when {
      record.startTime.isNotBlank() &&
          record.endTime.isNotBlank() &&
          record.endTime != record.startTime -> "${record.startTime}–${record.endTime}"
      record.startTime.isNotBlank() -> record.startTime
      record.endTime.isNotBlank() -> record.endTime
      else -> "时间未知"
    }

@OptIn(ExperimentalTime::class)
internal fun currentAttendanceNow(): LocalDateTime =
    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
