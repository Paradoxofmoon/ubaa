package cn.edu.ubaa.api.local

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 深澜门户「产品信息」表的流量解析。
 *
 * 回归背景：列序号写死时，学校一旦调整列顺序，「计费流量剩余」就会解析为空、界面上那一行静默消失。 这里用两份 HTML 固件钉住行为：正常列序 + 列序被学校调整过。
 */
class ZfwTrafficParsingTest {

  private val backend = LocalZfwApiBackend()

  /**
   * @param headerSeq 表头文案 → 该文案所在的 data-col-seq（模拟学校调整后的列序）
   * @param cells 数据行：data-col-seq → 单元格文本
   */
  private fun htmlWith(headerSeq: Map<String, Int>, cells: Map<Int, String>): String {
    val headers =
        headerSeq.entries.joinToString("") { (label, seq) ->
          """<th data-col-seq="$seq">$label</th>"""
        }
    val cellsHtml =
        cells.entries.joinToString("") { (seq, value) -> """<td data-col-seq="$seq">$value</td>""" }
    return """
      <table class="kv-grid-table">
        <thead><tr>$headers</tr></thead>
        <tbody><tr data-key="row-1">$cellsHtml</tr></tbody>
      </table>
    """
        .trimIndent()
  }

  private val standardHeaders =
      mapOf(
          "计费策略" to 2,
          "已用流量" to 3,
          "已用时长" to 4,
          "免费流量剩余" to 6,
          "计费流量剩余" to 7,
          "结算日期" to 12,
      )

  @Test
  fun `标准列序下解析出免费与计费流量`() {
    val html =
        htmlWith(
            standardHeaders,
            mapOf(
                2 to "预付费",
                3 to "12.500G",
                4 to "3小时20分",
                6 to "30.000G",
                7 to "45.000G",
                12 to "2026-12-01",
            ),
        )

    val data = backend.extractTrafficData(html)

    assertEquals(30.0, data.freeTrafficRemaining)
    assertEquals(45.0, data.paidTrafficRemaining)
    assertEquals(12.5, data.usedTraffic)
    assertEquals("预付费", data.billingPolicy)
    assertEquals("2026-12-01", data.settleDate)
  }

  @Test
  fun `学校调整列序后仍按表头取到计费流量`() {
    // 门户在中间插了两列，「计费流量剩余」从 7 挪到了 9
    val headers =
        mapOf(
            "计费策略" to 2,
            "已用流量" to 3,
            "已用时长" to 4,
            "免费流量剩余" to 6,
            "计费流量剩余" to 9,
            "结算日期" to 12,
        )
    val html =
        htmlWith(
            headers,
            mapOf(
                2 to "预付费",
                3 to "12.500G",
                6 to "30.000G",
                9 to "45.000G",
                12 to "2026-12-01",
            ),
        )

    val data = backend.extractTrafficData(html)

    assertEquals(30.0, data.freeTrafficRemaining)
    assertEquals(45.0, data.paidTrafficRemaining, "应按表头解析，而不是写死列号 7")
  }

  @Test
  fun `门户没有下发计费流量时返回 null 而不是 0`() {
    val html =
        htmlWith(
            standardHeaders,
            mapOf(
                3 to "12.500G",
                6 to "30.000G",
                12 to "2026-12-01",
            ),
        )

    val data = backend.extractTrafficData(html)

    assertNull(data.paidTrafficRemaining)
  }
}
