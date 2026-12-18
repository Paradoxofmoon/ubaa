package cn.edu.ubaa.ui.screens.classroom

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime

class ClassroomDateFormatTest {

  @Test
  fun `date picker millis round trips to the same calendar date`() {
    val millis = classroomDateToUtcMillis("2026-04-13")
    assertNotNull(millis)
    assertEquals("2026-04-13", classroomUtcMillisToDate(millis))
  }

  @Test
  fun `conversion uses utc midnight rather than local midnight`() {
    val expected = LocalDate(2026, 4, 13).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    assertEquals(expected, classroomDateToUtcMillis("2026-04-13"))
    assertEquals("2026-04-13", classroomUtcMillisToDate(expected))
  }

  @Test
  fun `invalid or blank date has no picker selection`() {
    assertNull(classroomDateToUtcMillis(""))
    assertNull(classroomDateToUtcMillis("2026-13-40"))
    assertNull(classroomDateToUtcMillis("not-a-date"))
  }

  @Test
  fun `date string survives a round trip through local date time`() {
    val millis = classroomDateToUtcMillis("2025-12-31")!!
    val date =
        kotlin.time.Instant.fromEpochMilliseconds(millis)
            .toLocalDateTime(TimeZone.UTC)
            .date
            .toString()
    assertEquals("2025-12-31", date)
  }
}
