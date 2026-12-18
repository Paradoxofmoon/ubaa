package cn.edu.ubaa.ui.navigation

import cn.edu.ubaa.ui.common.components.BottomNavTab

/** 应用程序所有的屏幕页面定义。 */
enum class AppScreen {
  HOME,
  REGULAR,
  ADVANCED,
  MY,
  SETTINGS,
  ABOUT,
  SCHEDULE,
  EXAM,
  GRADE,
  COURSE_DETAIL,
  BYKC_HOME,
  BYKC_COURSES,
  BYKC_DETAIL,
  BYKC_CHOSEN,
  BYKC_STATISTICS,
  SIGNIN,
  ATTENDANCE,
  CGYY_HOME,
  CGYY_RESERVE_PICKER,
  CGYY_RESERVE_FORM,
  CGYY_ORDERS,
  CGYY_LOCK_CODE,
  CGYY_WEBVIEW_RESERVE,
  SPORT_HOME,
  BUS_HOME,
  CLASSROOM_QUERY,
  EVALUATION,
  SPOC_ASSIGNMENTS,
  SPOC_ASSIGNMENT_DETAIL,
  JUDGE_ASSIGNMENTS,
  JUDGE_ASSIGNMENT_DETAIL,
  LIBBOOK_HOME,
  LIBBOOK_RESERVE,
  LIBBOOK_BOOKINGS,
  CARD,
  NETWORK,
  ZFW,
  ELECTRICITY,
  YGDK_HOME,
  YGDK_FORM,
  CAMPUS_CARD_READER,
}

/**
 * 屏幕分组：用于「什么时候该保留某个 ViewModel」「哪些屏是全屏/根级」这类判断。
 *
 * 之前这些集合散落在 MainAppScreen 的主体里，加一个页面容易漏改；现在集中在这里，按分组增删即可。
 */
object AppScreenGroups {
  /** 底部导航的一级页面。 */
  val root: Set<AppScreen> = setOf(AppScreen.HOME, AppScreen.REGULAR, AppScreen.ADVANCED)

  /**
   * 不显示底部导航的页面：除三个一级页面外全部隐藏。
   *
   * 之前这份「隐藏名单」是在 MainAppScreen 里手写的 30 多项 listOf，新增的 SPORT_HOME、BUS_HOME、CAMPUS_CARD_READER
   * 都漏了——这些页面底部还显示着 tab 栏，与同级的 CGYY / LIBBOOK / CARD 表现不一致。改为从枚举推导，新增页面自动生效。
   */
  val bottomNavHidden: Set<AppScreen> = AppScreen.entries.toSet() - root

  /** 不显示全局顶栏的全屏页面（网页类，避免与页面自带返回键重叠）。 */
  val fullScreen: Set<AppScreen> = setOf(AppScreen.SCHEDULE, AppScreen.CGYY_WEBVIEW_RESERVE)

  val cgyy: Set<AppScreen> =
      setOf(
          AppScreen.CGYY_HOME,
          AppScreen.CGYY_RESERVE_PICKER,
          AppScreen.CGYY_RESERVE_FORM,
          AppScreen.CGYY_ORDERS,
          AppScreen.CGYY_LOCK_CODE,
      )

  val sport: Set<AppScreen> = setOf(AppScreen.SPORT_HOME)

  val libBook: Set<AppScreen> =
      setOf(AppScreen.LIBBOOK_HOME, AppScreen.LIBBOOK_RESERVE, AppScreen.LIBBOOK_BOOKINGS)

  val ygdk: Set<AppScreen> = setOf(AppScreen.YGDK_HOME, AppScreen.YGDK_FORM)
}

/**
 * 屏幕所属的底部 Tab（决定进入该屏 / 回退到该屏时高亮哪个 tab；null 表示不改动当前高亮）。
 *
 * 之前 `navigateTo` 和 `navigateBack` 里各有一份 30 多行的 when 映射，加一个页面要改两处、还漏过 BUS_HOME /
 * CAMPUS_CARD_READER；现在只维护这一份。
 */
internal fun appScreenBottomTab(screen: AppScreen): BottomNavTab? =
    when (screen) {
      AppScreen.HOME -> BottomNavTab.HOME
      AppScreen.REGULAR,
      AppScreen.SCHEDULE,
      AppScreen.EXAM,
      AppScreen.GRADE,
      AppScreen.COURSE_DETAIL,
      AppScreen.CLASSROOM_QUERY,
      AppScreen.ATTENDANCE,
      AppScreen.SPOC_ASSIGNMENTS,
      AppScreen.SPOC_ASSIGNMENT_DETAIL,
      AppScreen.JUDGE_ASSIGNMENTS,
      AppScreen.JUDGE_ASSIGNMENT_DETAIL,
      AppScreen.LIBBOOK_HOME,
      AppScreen.LIBBOOK_RESERVE,
      AppScreen.LIBBOOK_BOOKINGS,
      AppScreen.CARD,
      AppScreen.NETWORK,
      AppScreen.ZFW,
      AppScreen.ELECTRICITY -> BottomNavTab.REGULAR
      AppScreen.ADVANCED,
      AppScreen.BYKC_HOME,
      AppScreen.BYKC_COURSES,
      AppScreen.BYKC_DETAIL,
      AppScreen.BYKC_CHOSEN,
      AppScreen.BYKC_STATISTICS,
      AppScreen.SIGNIN,
      AppScreen.CGYY_HOME,
      AppScreen.CGYY_RESERVE_PICKER,
      AppScreen.CGYY_RESERVE_FORM,
      AppScreen.CGYY_ORDERS,
      AppScreen.CGYY_LOCK_CODE,
      AppScreen.CGYY_WEBVIEW_RESERVE,
      AppScreen.SPORT_HOME,
      AppScreen.BUS_HOME,
      AppScreen.EVALUATION,
      AppScreen.YGDK_HOME,
      AppScreen.YGDK_FORM,
      AppScreen.CAMPUS_CARD_READER -> BottomNavTab.ADVANCED
      AppScreen.MY,
      AppScreen.SETTINGS,
      AppScreen.ABOUT -> null
    }

/**
 * 顶栏标题。
 *
 * @param gradeTermName 成绩页当前学期名（没有选中学期时回落为「成绩查询」）。
 */
fun appScreenTitle(screen: AppScreen, gradeTermName: String? = null): String =
    when (screen) {
      AppScreen.HOME -> "首页"
      AppScreen.REGULAR -> "普通功能"
      AppScreen.ADVANCED -> "高级功能"
      AppScreen.MY -> "我的"
      AppScreen.SETTINGS -> "设置"
      AppScreen.ABOUT -> "关于"
      AppScreen.SCHEDULE -> "课程表"
      AppScreen.EXAM -> "考试查询"
      AppScreen.GRADE -> gradeTermName ?: "成绩查询"
      AppScreen.COURSE_DETAIL -> "课程详情"
      AppScreen.BYKC_HOME -> "博雅课程"
      AppScreen.BYKC_COURSES -> "选择课程"
      AppScreen.BYKC_DETAIL -> "课程详情"
      AppScreen.BYKC_CHOSEN -> "我的课程"
      AppScreen.BYKC_STATISTICS -> "课程统计"
      AppScreen.SIGNIN -> "课程签到"
      AppScreen.ATTENDANCE -> "考勤查询"
      AppScreen.CGYY_HOME -> "研讨室预约"
      AppScreen.CGYY_RESERVE_PICKER -> "预约研讨室"
      AppScreen.CGYY_RESERVE_FORM -> "填写预约信息"
      AppScreen.CGYY_ORDERS -> "我的预约"
      AppScreen.CGYY_LOCK_CODE -> "查看密码"
      AppScreen.CGYY_WEBVIEW_RESERVE -> "网页预约场馆"
      AppScreen.SPORT_HOME -> "场馆预约"
      AppScreen.BUS_HOME -> "智慧校车"
      AppScreen.CLASSROOM_QUERY -> "空教室查询"
      AppScreen.EVALUATION -> "自动评教"
      AppScreen.SPOC_ASSIGNMENTS -> "SPOC作业"
      AppScreen.SPOC_ASSIGNMENT_DETAIL -> "作业详情"
      AppScreen.JUDGE_ASSIGNMENTS -> "希冀作业"
      AppScreen.JUDGE_ASSIGNMENT_DETAIL -> "作业详情"
      AppScreen.LIBBOOK_HOME -> "图书馆座位"
      AppScreen.LIBBOOK_RESERVE -> "预约座位"
      AppScreen.LIBBOOK_BOOKINGS -> "我的座位预约"
      AppScreen.CARD -> "校园卡"
      // 查询与充值已合并为一页（校园网）
      AppScreen.NETWORK,
      AppScreen.ZFW -> "校园网"
      AppScreen.ELECTRICITY -> "电费充值"
      AppScreen.YGDK_HOME -> "阳光打卡"
      AppScreen.YGDK_FORM -> "新增打卡"
      AppScreen.CAMPUS_CARD_READER -> "校园卡读取器"
    }
