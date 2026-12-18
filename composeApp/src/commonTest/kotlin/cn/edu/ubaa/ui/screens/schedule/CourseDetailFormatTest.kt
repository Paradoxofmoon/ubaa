package cn.edu.ubaa.ui.screens.schedule

import kotlin.test.Test
import kotlin.test.assertEquals

class CourseDetailFormatTest {

  @Test
  fun `weekday numbers map to chinese labels`() {
    assertEquals(
        listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日"),
        (1..7).map(::courseDayOfWeekLabel),
    )
  }

  @Test
  fun `out of range weekday is reported as unknown`() {
    assertEquals("未知", courseDayOfWeekLabel(0))
    assertEquals("未知", courseDayOfWeekLabel(8))
    assertEquals("未知", courseDayOfWeekLabel(-1))
  }

  @Test
  fun `single section omits range dash`() {
    assertEquals("第3节", courseSectionRangeLabel(3, 3))
  }

  @Test
  fun `multiple sections show inclusive range`() {
    assertEquals("第1-2节", courseSectionRangeLabel(1, 2))
    assertEquals("第9-11节", courseSectionRangeLabel(9, 11))
  }
}
