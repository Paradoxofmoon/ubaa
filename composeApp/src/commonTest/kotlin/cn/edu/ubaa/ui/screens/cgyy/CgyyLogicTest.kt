package cn.edu.ubaa.ui.screens.cgyy

import cn.edu.ubaa.model.dto.CgyyVenueSiteDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 场馆预约的纯逻辑：时段相邻判断与可预约场馆过滤。
 *
 * 这两段逻辑原先埋在 1000 行的 ViewModel 私有方法里，没有测试；抽成顶层函数后可以直接钉住行为。
 */
class CgyyLogicTest {

  private val orderedTimeIds = mapOf(101 to 0, 102 to 1, 103 to 2)

  @Test
  fun `相邻时段返回 true`() {
    assertTrue(areAdjacent(101, 102, orderedTimeIds))
    assertTrue(areAdjacent(102, 103, orderedTimeIds))
  }

  @Test
  fun `不相邻或跨一个时段返回 false`() {
    assertFalse(areAdjacent(101, 103, orderedTimeIds))
    assertFalse(areAdjacent(103, 101, orderedTimeIds))
  }

  @Test
  fun `未知时段或缺少顺序表返回 false`() {
    assertFalse(areAdjacent(101, 999, orderedTimeIds))
    assertFalse(areAdjacent(101, 102, null))
  }

  @Test
  fun `只保留明确支持或未标注的场馆`() {
    val sites =
        listOf(
            site(id = 1, support = true),
            site(id = 2, support = null),
            site(id = 3, support = false),
        )

    assertEquals(listOf(1, 2), sites.filterReservable().map { it.id })
  }

  private fun site(id: Int, support: Boolean?) =
      CgyyVenueSiteDto(
          id = id,
          siteName = "场地$id",
          venueName = "场馆",
          campusName = "学院路",
          isSupportReservation = support,
      )
}
