package cn.edu.ubaa.ui.screens.exam

import cn.edu.ubaa.model.dto.Exam
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDateTime

class ExamTimelineFormatTest {

  private val now = LocalDateTime(2026, 6, 15, 12, 0)

  @Test
  fun `exam finishing later today is not finished`() {
    assertFalse(isExamFinished(exam(date = "2026-06-15", endTime = "14:00"), now))
  }

  @Test
  fun `exam that ended earlier today is finished`() {
    assertTrue(isExamFinished(exam(date = "2026-06-15", endTime = "10:30"), now))
  }

  @Test
  fun `exam on a past date is finished even without end time`() {
    assertTrue(isExamFinished(exam(date = "2026-06-14", endTime = null), now))
  }

  @Test
  fun `exam on a future date is not finished`() {
    assertFalse(isExamFinished(exam(date = "2026-06-16", endTime = "09:00"), now))
  }

  @Test
  fun `exam with missing or malformed date is treated as not finished`() {
    assertFalse(isExamFinished(exam(date = null), now))
    assertFalse(isExamFinished(exam(date = ""), now))
    assertFalse(isExamFinished(exam(date = "待定"), now))
  }

  @Test
  fun `end time falls back to end of day when missing or malformed`() {
    assertFalse(isExamFinished(exam(date = "2026-06-15", endTime = null), now))
    assertFalse(isExamFinished(exam(date = "2026-06-15", endTime = "下午"), now))
    assertTrue(
        isExamFinished(
            exam(date = "2026-06-15", endTime = "8:00"),
            LocalDateTime(2026, 6, 15, 9, 0),
        )
    )
    assertTrue(
        isExamFinished(
            exam(date = "2026-06-15", endTime = "2026-06-15 10:00"),
            now,
        )
    )
  }

  @Test
  fun `date group key normalizes loose formats and keeps undated exams separate`() {
    assertEquals("2026-06-15", examDateGroupKey(exam(date = "2026-06-15")))
    assertEquals("2026-06-15", examDateGroupKey(exam(date = "2026-6-15")))
    assertEquals("2026-06-15", examDateGroupKey(exam(date = "2026/06/15 09:00")))
    assertEquals("2026-06-15", examDateGroupKey(exam(date = "2026年6月15日")))
    assertEquals(UNDATED_EXAM_KEY, examDateGroupKey(exam(date = null)))
    assertEquals(UNDATED_EXAM_KEY, examDateGroupKey(exam(date = "   ")))
  }

  @Test
  fun `short date label trims year and hides undated key`() {
    assertEquals("06-15", shortExamDateLabel("2026-06-15"))
    assertNull(shortExamDateLabel(UNDATED_EXAM_KEY))
    assertNull(shortExamDateLabel(""))
    assertEquals("2026/06/15", shortExamDateLabel("2026/06/15"))
  }

  @Test
  fun `upcoming keys sort ascending with undated last`() {
    assertEquals(
        listOf("2026-06-14", "2026-06-15", "2026-06-20", UNDATED_EXAM_KEY),
        sortExamDateKeys(
            listOf(UNDATED_EXAM_KEY, "2026-06-20", "2026-06-14", "2026-06-15"),
            descending = false,
        ),
    )
  }

  @Test
  fun `finished keys sort descending with undated still last`() {
    assertEquals(
        listOf("2026-06-20", "2026-06-15", "2026-06-14", UNDATED_EXAM_KEY),
        sortExamDateKeys(
            listOf(UNDATED_EXAM_KEY, "2026-06-14", "2026-06-20", "2026-06-15"),
            descending = true,
        ),
    )
  }

  @Test
  fun `clock time parser handles padded and unpadded values`() {
    assertEquals(14, parseExamClockTime("14:00")?.hour)
    assertEquals(30, parseExamClockTime("2026-06-15 10:30:00")?.minute)
    assertEquals(8, parseExamClockTime("8:00")?.hour)
    assertNull(parseExamClockTime(""))
    assertNull(parseExamClockTime("later"))
  }

  private fun exam(date: String?, endTime: String? = "23:00"): Exam =
      Exam(courseName = "软件工程", examDate = date, endTime = endTime)
}
