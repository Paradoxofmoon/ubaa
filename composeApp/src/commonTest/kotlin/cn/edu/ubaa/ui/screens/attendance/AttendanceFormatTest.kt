package cn.edu.ubaa.ui.screens.attendance

import cn.edu.ubaa.model.dto.AttendanceRecordDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDateTime

class AttendanceFormatTest {
  private val now = LocalDateTime(2026, 12, 18, 20, 0)

  private fun record(
      status: String,
      date: String = "2026-12-18",
      start: String = "18:50",
      end: String = "21:25",
  ) = AttendanceRecordDto("cs", date, start, end, status)

  @Test
  fun `status 1 is signed regardless of class time`() {
    assertEquals(
        AttendanceRecordStatus.Signed,
        attendanceRecordStatus(record("1", date = "2027-01-01"), now),
    )
  }

  @Test
  fun `past class with status 0 is missed`() {
    assertEquals(
        AttendanceRecordStatus.Missed,
        attendanceRecordStatus(record("0", end = "19:35"), now),
    )
  }

  @Test
  fun `future class with status 0 is pending`() {
    assertEquals(
        AttendanceRecordStatus.Pending,
        attendanceRecordStatus(record("0", date = "2026-12-25"), now),
    )
  }

  @Test
  fun `class ending exactly now counts as missed`() {
    assertEquals(
        AttendanceRecordStatus.Missed,
        attendanceRecordStatus(record("0", end = "20:00"), now),
    )
  }

  @Test
  fun `unknown sign status stays unknown`() {
    assertEquals(
        AttendanceRecordStatus.Unknown,
        attendanceRecordStatus(record("2"), now),
    )
  }

  @Test
  fun `status 0 with unparseable time falls back to pending`() {
    assertEquals(
        AttendanceRecordStatus.Pending,
        attendanceRecordStatus(record("0", date = "", start = "", end = ""), now),
    )
  }

  @Test
  fun `blank end time falls back to start time`() {
    assertEquals(
        AttendanceRecordStatus.Missed,
        attendanceRecordStatus(
            record("0", start = "18:50", end = ""),
            LocalDateTime(2026, 12, 18, 19, 30),
        ),
    )
  }

  @Test
  fun `summary counts signed missed pending and keeps unknown in total`() {
    val records =
        listOf(
            record("1", date = "2026-12-11"),
            record("0", date = "2026-12-04"),
            record("0", date = "2026-12-25", end = "21:25"),
            record("2", date = "2026-11-27"),
        )

    assertEquals(
        AttendanceSummary(signed = 1, missed = 1, pending = 1, total = 4),
        summarizeAttendance(records, now),
    )
  }

  @Test
  fun `display sort puts newest class first`() {
    val records =
        listOf(
            record("1", date = "2026-12-04", start = "08:00"),
            record("1", date = "2026-12-18", start = "18:50"),
            record("1", date = "2026-12-11", start = "08:00"),
        )

    assertEquals(
        listOf("2026-12-18", "2026-12-11", "2026-12-04"),
        sortAttendanceRecordsForDisplay(records).map { it.date },
    )
  }

  @Test
  fun `time range formatting handles missing and equal ends`() {
    assertEquals("18:50–21:25", formatAttendanceTimeRange(record("1")))
    assertEquals("18:50", formatAttendanceTimeRange(record("1", end = "")))
    assertEquals("18:50", formatAttendanceTimeRange(record("1", start = "18:50", end = "18:50")))
    assertEquals("时间未知", formatAttendanceTimeRange(record("1", start = "", end = "")))
  }

  @Test
  fun `status labels`() {
    assertEquals("已签到", attendanceStatusLabel(AttendanceRecordStatus.Signed))
    assertEquals("未签到", attendanceStatusLabel(AttendanceRecordStatus.Missed))
    assertEquals("待签到", attendanceStatusLabel(AttendanceRecordStatus.Pending))
    assertEquals("未知", attendanceStatusLabel(AttendanceRecordStatus.Unknown))
  }
}
