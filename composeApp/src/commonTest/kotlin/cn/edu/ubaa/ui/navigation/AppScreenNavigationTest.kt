package cn.edu.ubaa.ui.navigation

import cn.edu.ubaa.ui.common.components.BottomNavTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 导航元数据的一致性约束：新增页面时最容易漏掉的几处（标题、底部 Tab 归属、底部导航可见性）在这里钉死。
 */
class AppScreenNavigationTest {

  @Test
  fun `每个页面都有顶栏标题`() {
    AppScreen.entries.forEach { screen ->
      val title = appScreenTitle(screen)
      assertTrue(title.isNotBlank(), "$screen 缺少顶栏标题")
    }
  }

  @Test
  fun `每个页面都属于某个底部 Tab，侧边栏三页除外`() {
    AppScreen.entries.forEach { screen ->
      val tab = appScreenBottomTab(screen)
      if (screen in setOf(AppScreen.MY, AppScreen.SETTINGS, AppScreen.ABOUT)) {
        assertNull(tab, "$screen 不应改变底部 Tab 高亮")
      } else {
        assertTrue(tab != null, "$screen 缺少底部 Tab 归属")
      }
    }
  }

  @Test
  fun `一级页面自映射，功能子页映射到对应 Tab`() {
    assertEquals(BottomNavTab.HOME, appScreenBottomTab(AppScreen.HOME))
    assertEquals(BottomNavTab.REGULAR, appScreenBottomTab(AppScreen.REGULAR))
    assertEquals(BottomNavTab.ADVANCED, appScreenBottomTab(AppScreen.ADVANCED))

    assertEquals(BottomNavTab.REGULAR, appScreenBottomTab(AppScreen.CARD))
    assertEquals(BottomNavTab.REGULAR, appScreenBottomTab(AppScreen.NETWORK))
    assertEquals(BottomNavTab.ADVANCED, appScreenBottomTab(AppScreen.SPORT_HOME))
    assertEquals(BottomNavTab.ADVANCED, appScreenBottomTab(AppScreen.BUS_HOME))
    assertEquals(BottomNavTab.ADVANCED, appScreenBottomTab(AppScreen.CAMPUS_CARD_READER))
  }

  @Test
  fun `除一级页面外全部隐藏底部导航`() {
    AppScreen.entries.forEach { screen ->
      val hidden = screen in AppScreenGroups.bottomNavHidden
      assertEquals(screen !in AppScreenGroups.root, hidden, "$screen 底部导航可见性不符合约定")
    }
    assertTrue(AppScreenGroups.bottomNavHidden.isNotEmpty())
    assertNotEquals(
        AppScreenGroups.bottomNavHidden,
        AppScreenGroups.root,
        "隐藏集合与一级页面集合不应相同",
    )
  }

  @Test
  fun `导航栈：重复进入同屏不压栈，返回可回滚，setRoot 清栈`() {
    val nav = NavigationController()
    assertEquals(AppScreen.HOME, nav.currentScreen)

    nav.navigateTo(AppScreen.CARD)
    nav.navigateTo(AppScreen.CARD)
    assertEquals(listOf(AppScreen.HOME, AppScreen.CARD), nav.navStack.toList())

    nav.navigateTo(AppScreen.SCHEDULE)
    assertEquals(AppScreen.SCHEDULE, nav.currentScreen)
    assertTrue(nav.navigateBack())
    assertEquals(AppScreen.CARD, nav.currentScreen)

    nav.setRoot(AppScreen.ADVANCED)
    assertEquals(listOf(AppScreen.ADVANCED), nav.navStack.toList())
    assertTrue(!nav.navigateBack(), "根页面没有可回退的页面")
  }
}
