package cn.edu.ubaa.ui.screens.ygdk

import cn.edu.ubaa.model.dto.YgdkOverviewResponse
import cn.edu.ubaa.model.dto.YgdkRecordDto
import cn.edu.ubaa.model.dto.YgdkTermSummaryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class YgdkDisplayFormatTest {

  @Test
  fun `null overview shows zero term count`() {
    assertEquals("本学期认定次数 0 次", (null as YgdkOverviewResponse?).summaryText())
    assertNull((null as YgdkOverviewResponse?).weeklySummaryText())
  }

  @Test
  fun `term target is only shown when positive`() {
    assertEquals("本学期认定次数 3 / 8", overview(termCount = 3, termTarget = 8).summaryText())
    assertEquals("本学期认定次数 3 次", overview(termCount = 3, termTarget = 0).summaryText())
    assertEquals("本学期认定次数 3 次", overview(termCount = 3, termTarget = null).summaryText())
  }

  @Test
  fun `weekly summary hides zero target and missing count`() {
    assertEquals(
        "本周打卡 2 / 4",
        overview(weekCount = 2, weekTarget = 4).weeklySummaryText(),
    )
    assertEquals(
        "本周打卡 2 次",
        overview(weekCount = 2, weekTarget = 0).weeklySummaryText(),
    )
    assertEquals(
        "本周打卡 2 次",
        overview(weekCount = 2, weekTarget = null).weeklySummaryText(),
    )
    assertNull(overview(weekCount = null, weekTarget = 4).weeklySummaryText())
  }

  @Test
  fun `record time shows full start and end clock part`() {
    assertEquals(
        "2026-12-18 08:00 - 09:00",
        record(startTime = "2026-12-18 08:00", endTime = "2026-12-18 09:00").displayTimeText(),
    )
    assertEquals(
        "2026-12-18 08:00 - 09:00",
        record(startTime = "2026-12-18 08:00", endTime = "09:00").displayTimeText(),
    )
  }

  @Test
  fun `record time falls back to start or undecided`() {
    assertEquals(
        "2026-12-18 08:00",
        record(startTime = "2026-12-18 08:00", endTime = null).displayTimeText(),
    )
    assertEquals("时间待定", record(startTime = null, endTime = null).displayTimeText())
    assertEquals("时间待定", record(startTime = "  ", endTime = null).displayTimeText())
  }

  @Test
  fun `duplicate record ids are removed while keeping order`() {
    val records =
        listOf(
            record(id = 3).copy(place = "a"),
            record(id = 1).copy(place = "b"),
            record(id = 3).copy(place = "c"),
        )
    assertEquals(listOf("a", "b"), records.dedupeByRecordId().map { it.place })
  }

  private fun overview(
      termCount: Int = 0,
      termTarget: Int? = null,
      weekCount: Int? = null,
      weekTarget: Int? = null,
  ): YgdkOverviewResponse =
      YgdkOverviewResponse(
          summary =
              YgdkTermSummaryDto(
                  termCount = termCount,
                  termTarget = termTarget,
                  weekCount = weekCount,
                  weekTarget = weekTarget,
              ),
          classifyId = 1,
          classifyName = "跑步",
      )

  private fun record(
      id: Int = 1,
      startTime: String? = null,
      endTime: String? = null,
  ): YgdkRecordDto =
      YgdkRecordDto(recordId = id, startTime = startTime, endTime = endTime)
}
