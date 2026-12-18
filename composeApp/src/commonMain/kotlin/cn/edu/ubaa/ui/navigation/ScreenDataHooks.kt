package cn.edu.ubaa.ui.navigation

import cn.edu.ubaa.ui.screens.attendance.AttendanceViewModel
import cn.edu.ubaa.ui.screens.balance.BalanceAlertViewModel
import cn.edu.ubaa.ui.screens.bus.BusViewModel
import cn.edu.ubaa.ui.screens.bykc.BykcViewModel
import cn.edu.ubaa.ui.screens.card.CardViewModel
import cn.edu.ubaa.ui.screens.cgyy.CgyyViewModel
import cn.edu.ubaa.ui.screens.evaluation.EvaluationViewModel
import cn.edu.ubaa.ui.screens.exam.ExamViewModel
import cn.edu.ubaa.ui.screens.grade.GradeViewModel
import cn.edu.ubaa.ui.screens.judge.JudgeViewModel
import cn.edu.ubaa.ui.screens.libbook.LibBookViewModel
import cn.edu.ubaa.ui.screens.network.CampusNetViewModel
import cn.edu.ubaa.ui.screens.schedule.ScheduleViewModel
import cn.edu.ubaa.ui.screens.signin.SigninViewModel
import cn.edu.ubaa.ui.screens.spoc.SpocViewModel
import cn.edu.ubaa.ui.screens.ygdk.YgdkViewModel

/**
 * 进入某个屏幕 / 下拉刷新该屏幕时，需要触发的数据加载。
 *
 * 之前这两个 `when (currentScreen)` 直接写在 MainAppScreen 主体里，加起来一百多行， 加一个页面要在两处分别补分支。现在收敛到这个文件：屏幕 →
 * 数据加载的一一对应只在这里维护， MainAppScreen 只负责组装依赖（[ScreenDataDeps]）并调用。
 */
internal class ScreenDataDeps(
    val homeEnter: () -> Unit,
    val homeRefresh: () -> Unit,
    val balanceAlert: BalanceAlertViewModel?,
    val schedule: ScheduleViewModel,
    val exam: ExamViewModel?,
    val grade: GradeViewModel?,
    val bykc: BykcViewModel,
    val bykcAllCourses: () -> Boolean,
    val signin: SigninViewModel,
    val attendance: AttendanceViewModel?,
    val cgyy: CgyyViewModel?,
    val sport: CgyyViewModel?,
    val bus: BusViewModel?,
    val evaluation: EvaluationViewModel?,
    val spoc: SpocViewModel,
    val judge: JudgeViewModel,
    val libBook: LibBookViewModel?,
    val card: CardViewModel?,
    val campusNet: CampusNetViewModel?,
    val ygdk: YgdkViewModel?,
)

/** 首次进入某屏时的加载（各 ViewModel 内部自带「只加载一次」判断）。 */
internal fun onEnterScreen(screen: AppScreen, deps: ScreenDataDeps) {
  when (screen) {
    AppScreen.HOME -> {
      deps.homeEnter()
      deps.balanceAlert?.checkOnHomeEntered()
    }
    AppScreen.SCHEDULE -> deps.schedule.ensureScheduleLoaded()
    AppScreen.EXAM -> deps.exam?.ensureLoaded()
    AppScreen.GRADE -> deps.grade?.ensureLoaded()
    AppScreen.BYKC_COURSES -> {
      deps.bykc.ensureProfileLoaded()
      deps.bykc.ensureCoursesLoaded(includeExpired = deps.bykcAllCourses())
    }
    AppScreen.BYKC_CHOSEN -> deps.bykc.ensureChosenCoursesLoaded()
    AppScreen.BYKC_STATISTICS -> deps.bykc.ensureStatisticsLoaded()
    AppScreen.SIGNIN -> deps.signin.ensureTodayLoaded()
    AppScreen.ATTENDANCE -> deps.attendance?.ensureLoaded()
    AppScreen.CGYY_HOME,
    AppScreen.CGYY_RESERVE_PICKER,
    AppScreen.CGYY_RESERVE_FORM -> deps.cgyy?.ensureInitialDataLoaded()
    AppScreen.CGYY_ORDERS -> {
      deps.cgyy?.ensureInitialDataLoaded()
      deps.cgyy?.ensureOrdersLoaded()
    }
    AppScreen.CGYY_LOCK_CODE -> {
      deps.cgyy?.ensureInitialDataLoaded()
      deps.cgyy?.ensureLockCodeLoaded(forceRefresh = true)
    }
    AppScreen.SPORT_HOME -> deps.sport?.ensureInitialDataLoaded()
    AppScreen.BUS_HOME -> deps.bus?.loadInitialData()
    AppScreen.EVALUATION -> deps.evaluation?.ensureLoaded()
    AppScreen.SPOC_ASSIGNMENTS,
    AppScreen.SPOC_ASSIGNMENT_DETAIL -> deps.spoc.ensureAssignmentsLoaded()
    AppScreen.JUDGE_ASSIGNMENTS,
    AppScreen.JUDGE_ASSIGNMENT_DETAIL -> deps.judge.ensureAssignmentsLoaded()
    AppScreen.LIBBOOK_HOME,
    AppScreen.LIBBOOK_RESERVE -> deps.libBook?.ensureInitialLoaded()
    AppScreen.LIBBOOK_BOOKINGS -> deps.libBook?.ensureBookingsLoaded()
    AppScreen.CARD -> deps.card?.ensureLoaded()
    AppScreen.NETWORK,
    AppScreen.ZFW -> Unit
    AppScreen.ELECTRICITY -> Unit
    AppScreen.YGDK_HOME,
    AppScreen.YGDK_FORM -> deps.ygdk?.ensureLoaded()
    else -> Unit
  }
}

/** 下拉刷新 / 连接模式切换后强制刷新当前屏。 */
internal fun onRefreshScreen(screen: AppScreen, deps: ScreenDataDeps) {
  when (screen) {
    AppScreen.HOME -> {
      deps.homeRefresh()
      deps.balanceAlert?.checkOnHomeEntered()
    }
    AppScreen.SCHEDULE -> deps.schedule.ensureScheduleLoaded(forceRefresh = true)
    AppScreen.EXAM -> deps.exam?.ensureLoaded(forceRefresh = true)
    AppScreen.GRADE -> deps.grade?.ensureLoaded(forceRefresh = true)
    AppScreen.BYKC_COURSES -> {
      deps.bykc.ensureProfileLoaded(forceRefresh = true)
      deps.bykc.ensureCoursesLoaded(
          includeExpired = deps.bykcAllCourses(),
          forceRefresh = true,
      )
    }
    AppScreen.BYKC_CHOSEN -> deps.bykc.ensureChosenCoursesLoaded(forceRefresh = true)
    AppScreen.BYKC_STATISTICS -> deps.bykc.ensureStatisticsLoaded(forceRefresh = true)
    AppScreen.SIGNIN -> deps.signin.ensureTodayLoaded(forceRefresh = true)
    AppScreen.ATTENDANCE -> deps.attendance?.loadTerms()
    AppScreen.CGYY_HOME,
    AppScreen.CGYY_RESERVE_PICKER,
    AppScreen.CGYY_RESERVE_FORM -> deps.cgyy?.ensureInitialDataLoaded(forceRefresh = true)
    AppScreen.CGYY_ORDERS -> {
      deps.cgyy?.ensureInitialDataLoaded(forceRefresh = true)
      deps.cgyy?.ensureOrdersLoaded(forceRefresh = true)
    }
    AppScreen.SPORT_HOME -> deps.sport?.ensureInitialDataLoaded(forceRefresh = true)
    AppScreen.BUS_HOME -> deps.bus?.loadInitialData(forceRefresh = true)
    AppScreen.EVALUATION -> deps.evaluation?.ensureLoaded(forceRefresh = true)
    AppScreen.SPOC_ASSIGNMENTS -> deps.spoc.ensureAssignmentsLoaded(forceRefresh = true)
    AppScreen.JUDGE_ASSIGNMENTS -> deps.judge.ensureAssignmentsLoaded(forceRefresh = true)
    AppScreen.LIBBOOK_HOME,
    AppScreen.LIBBOOK_RESERVE -> deps.libBook?.ensureInitialLoaded(forceRefresh = true)
    AppScreen.LIBBOOK_BOOKINGS -> deps.libBook?.ensureBookingsLoaded(forceRefresh = true)
    AppScreen.CARD -> deps.card?.ensureLoaded(forceRefresh = true)
    AppScreen.NETWORK,
    AppScreen.ZFW -> deps.campusNet?.refreshTraffic()
    AppScreen.ELECTRICITY -> Unit
    AppScreen.YGDK_HOME,
    AppScreen.YGDK_FORM -> deps.ygdk?.ensureLoaded(forceRefresh = true)
    else -> Unit
  }
}
