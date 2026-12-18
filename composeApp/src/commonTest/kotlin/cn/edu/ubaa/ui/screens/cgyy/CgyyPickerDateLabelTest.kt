package cn.edu.ubaa.ui.screens.cgyy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate

class CgyyPickerDateLabelTest {

  private val today = LocalDate(2026, 12, 18) // 周五

  @Test
  fun `today is labeled as today`() {
    assertEquals("12-18 今天", formatCompactDateLabel("2026-12-18", today))
    assertEquals("今天", dateWeekdaySuffix("2026-12-18", today))
  }

  @Test
  fun `other dates are labeled with weekday`() {
    assertEquals("12-19 周六", formatCompactDateLabel("2026-12-19", today))
    assertEquals("12-20 周日", formatCompactDateLabel("2026-12-20", today))
    assertEquals("12-21 周一", formatCompactDateLabel("2026-12-21", today))
    assertEquals("12-17 周四", formatCompactDateLabel("2026-12-17", today))
  }

  @Test
  fun `date time strings use only the date part`() {
    assertEquals("12-18 今天", formatCompactDateLabel("2026-12-18 08:00:00", today))
  }

  @Test
  fun `invalid calendar date keeps day part without suffix`() {
    assertEquals("13-40", formatCompactDateLabel("2026-13-40", today))
    assertEquals("", dateWeekdaySuffix("2026-13-40", today))
  }

  @Test
  fun `short strings are returned unchanged`() {
    assertEquals("12-18", formatCompactDateLabel("12-18", today))
    assertEquals("", dateWeekdaySuffix("12-18", today))
  }
}
