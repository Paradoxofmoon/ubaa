package cn.edu.ubaa.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cn.edu.ubaa.api.ConnectionMode
import cn.edu.ubaa.model.dto.BykcChosenCourseDto
import cn.edu.ubaa.model.dto.BykcCourseDto
import cn.edu.ubaa.model.dto.CourseClass
import cn.edu.ubaa.model.dto.JudgeAssignmentSummaryDto
import cn.edu.ubaa.model.dto.SpocAssignmentSummaryDto
import cn.edu.ubaa.model.dto.UserInfo
import cn.edu.ubaa.ui.common.util.rememberPlatformImagePicker
import cn.edu.ubaa.ui.screens.attendance.AttendanceScreen
import cn.edu.ubaa.ui.screens.attendance.AttendanceViewModel
import cn.edu.ubaa.ui.screens.balance.BalanceAlertUiState
import cn.edu.ubaa.ui.screens.bus.BusScreen
import cn.edu.ubaa.ui.screens.bus.BusViewModel
import cn.edu.ubaa.ui.screens.bykc.BykcChosenCoursesScreen
import cn.edu.ubaa.ui.screens.bykc.BykcChosenCoursesUiState
import cn.edu.ubaa.ui.screens.bykc.BykcCourseDetailScreen
import cn.edu.ubaa.ui.screens.bykc.BykcCourseDetailUiState
import cn.edu.ubaa.ui.screens.bykc.BykcCourseFilters
import cn.edu.ubaa.ui.screens.bykc.BykcCoursesScreen
import cn.edu.ubaa.ui.screens.bykc.BykcCoursesUiState
import cn.edu.ubaa.ui.screens.bykc.BykcHomeScreen
import cn.edu.ubaa.ui.screens.bykc.BykcStatisticsScreen
import cn.edu.ubaa.ui.screens.bykc.BykcViewModel
import cn.edu.ubaa.ui.screens.card.CardScreen
import cn.edu.ubaa.ui.screens.card.CardUiState
import cn.edu.ubaa.ui.screens.card.CardViewModel
import cn.edu.ubaa.ui.screens.cgyy.CgyyHomeScreen
import cn.edu.ubaa.ui.screens.cgyy.CgyyLockCodeScreen
import cn.edu.ubaa.ui.screens.cgyy.CgyyOrdersScreen
import cn.edu.ubaa.ui.screens.cgyy.CgyyReserveFormScreen
import cn.edu.ubaa.ui.screens.cgyy.CgyyReservePickerScreen
import cn.edu.ubaa.ui.screens.cgyy.CgyyViewModel
import cn.edu.ubaa.ui.screens.cgyy.CgyyWebViewReserveScreen
import cn.edu.ubaa.ui.screens.classroom.ClassroomQueryScreen
import cn.edu.ubaa.ui.screens.classroom.ClassroomViewModel
import cn.edu.ubaa.ui.screens.electricity.ElectricityScreen
import cn.edu.ubaa.ui.screens.electricity.ElectricityUiState
import cn.edu.ubaa.ui.screens.electricity.ElectricityViewModel
import cn.edu.ubaa.ui.screens.evaluation.EvaluationScreen
import cn.edu.ubaa.ui.screens.evaluation.EvaluationViewModel
import cn.edu.ubaa.ui.screens.exam.ExamScreen
import cn.edu.ubaa.ui.screens.exam.ExamViewModel
import cn.edu.ubaa.ui.screens.grade.GradeScreen
import cn.edu.ubaa.ui.screens.grade.GradeViewModel
import cn.edu.ubaa.ui.screens.judge.JudgeAssignmentDetailScreen
import cn.edu.ubaa.ui.screens.judge.JudgeAssignmentsScreen
import cn.edu.ubaa.ui.screens.judge.JudgeViewModel
import cn.edu.ubaa.ui.screens.libbook.LibBookBookingsScreen
import cn.edu.ubaa.ui.screens.libbook.LibBookHomeScreen
import cn.edu.ubaa.ui.screens.libbook.LibBookReserveScreen
import cn.edu.ubaa.ui.screens.libbook.LibBookViewModel
import cn.edu.ubaa.ui.screens.menu.AboutScreen
import cn.edu.ubaa.ui.screens.menu.AdvancedFeaturesScreen
import cn.edu.ubaa.ui.screens.menu.HomeScreen
import cn.edu.ubaa.ui.screens.menu.HomeTodoItem
import cn.edu.ubaa.ui.screens.menu.HomeTodoSource
import cn.edu.ubaa.ui.screens.menu.MyScreen
import cn.edu.ubaa.ui.screens.menu.RegularFeaturesScreen
import cn.edu.ubaa.ui.screens.menu.SettingsScreen
import cn.edu.ubaa.ui.screens.network.CampusNetScreen
import cn.edu.ubaa.ui.screens.network.CampusNetUiState
import cn.edu.ubaa.ui.screens.network.CampusNetViewModel
import cn.edu.ubaa.ui.screens.nfc.CampusCardReaderScreen
import cn.edu.ubaa.ui.screens.schedule.CourseDetailScreen
import cn.edu.ubaa.ui.screens.schedule.ScheduleScreen
import cn.edu.ubaa.ui.screens.schedule.ScheduleUiState
import cn.edu.ubaa.ui.screens.schedule.ScheduleViewModel
import cn.edu.ubaa.ui.screens.schedule.TodayScheduleState
import cn.edu.ubaa.ui.screens.signin.SigninScreen
import cn.edu.ubaa.ui.screens.signin.SigninViewModel
import cn.edu.ubaa.ui.screens.spoc.SpocAssignmentDetailScreen
import cn.edu.ubaa.ui.screens.spoc.SpocAssignmentsScreen
import cn.edu.ubaa.ui.screens.spoc.SpocViewModel
import cn.edu.ubaa.ui.screens.sport.SportScreen
import cn.edu.ubaa.ui.screens.ygdk.YgdkClockinFormScreen
import cn.edu.ubaa.ui.screens.ygdk.YgdkHomeScreen
import cn.edu.ubaa.ui.screens.ygdk.YgdkUiState
import cn.edu.ubaa.ui.screens.ygdk.YgdkViewModel

/**
 * 主屏内容区的渲染分发：从 MainAppScreen 拆出来的「屏幕 → 页面」映射 + 各页面「ViewModel → 屏幕回调」的接线。
 *
 * MainAppScreen 只保留状态编排、导航和全局顶栏/底栏；具体某个页面渲染什么、回调接到哪个 ViewModel 都在这个文件里。按业务域分成三组：
 * - [HomeGroupRoute]：首页、功能宫格、我的/设置/关于
 * - [StudyGroupRoute]：课表、考试、成绩、博雅、空教室、SPOC、希冀
 * - [LifeGroupRoute]：研讨室/场馆、校车、评教、阳光打卡、图书馆、校园卡、校园网、电费
 *
 * 新增页面：在 [MainRouteDeps] 加字段 → 在 MainAppScreen 组装 → 在对应分组里加分支。
 */
internal class MainRouteDeps(
    // 导航
    val navigateTo: (AppScreen) -> Unit,
    val navigateBack: () -> Unit,
    // 首页 / 菜单
    val todayScheduleState: TodayScheduleState,
    val homeIsRefreshing: Boolean,
    val homeTodoItems: List<HomeTodoItem>,
    val homeTodoLoading: Boolean,
    val homeTodoLoadingSources: List<HomeTodoSource>,
    val homeTodoFailedSources: List<HomeTodoSource>,
    val signingTodoId: String?,
    val onRetrySchedule: () -> Unit,
    val onRefreshHome: () -> Unit,
    val onTodoClick: (HomeTodoItem) -> Unit,
    val onSigninTodoClick: (String) -> Unit,
    val balanceAlert: BalanceAlertUiState,
    val onBalanceAlertGoCard: () -> Unit,
    val onBalanceAlertDismiss: () -> Unit,
    val regularGridState: LazyGridState,
    val advancedGridState: LazyGridState,
    val userInfo: UserInfo?,
    val connectionMode: ConnectionMode,
    val availableConnectionModes: List<ConnectionMode>,
    val onConnectionModeSelected: (ConnectionMode) -> Unit,
    // 学习
    val scheduleViewModel: ScheduleViewModel,
    val scheduleUiState: ScheduleUiState,
    val selectedCourse: CourseClass?,
    val onScheduleCourseClick: (CourseClass) -> Unit,
    val examViewModel: ExamViewModel?,
    val gradeViewModel: GradeViewModel?,
    val signinViewModel: SigninViewModel,
    val attendanceViewModel: AttendanceViewModel?,
    val bykcViewModel: BykcViewModel,
    val bykcCoursesState: BykcCoursesUiState,
    val bykcDetailState: BykcCourseDetailUiState,
    val bykcChosenState: BykcChosenCoursesUiState,
    val bykcCourseFilters: BykcCourseFilters,
    val bykcCoursesListState: LazyListState,
    val selectedBykcCourseId: Long?,
    val selectedBykcCourseSnapshot: BykcCourseDto?,
    val onBykcCourseClick: (BykcCourseDto) -> Unit,
    val onBykcChosenCourseClick: (BykcChosenCourseDto) -> Unit,
    val onBykcFiltersChange: (BykcCourseFilters) -> Unit,
    val classroomViewModel: ClassroomViewModel?,
    val spocViewModel: SpocViewModel,
    val selectedSpocAssignmentId: String?,
    val onSpocAssignmentClick: (SpocAssignmentSummaryDto) -> Unit,
    val judgeViewModel: JudgeViewModel,
    val selectedJudgeCourseId: String?,
    val selectedJudgeAssignmentId: String?,
    val onJudgeAssignmentClick: (JudgeAssignmentSummaryDto) -> Unit,
    // 生活
    val cgyyViewModel: CgyyViewModel?,
    val sportViewModel: CgyyViewModel?,
    val busViewModel: BusViewModel?,
    val evaluationViewModel: EvaluationViewModel?,
    val ygdkViewModel: YgdkViewModel?,
    val ygdkUiState: YgdkUiState,
    val libBookViewModel: LibBookViewModel?,
    val cardViewModel: CardViewModel?,
    val cardUiState: CardUiState,
    val campusNetViewModel: CampusNetViewModel?,
    val campusNetUiState: CampusNetUiState,
    val electricityViewModel: ElectricityViewModel?,
    val electricityUiState: ElectricityUiState,
)

@Composable
internal fun MainRouteContent(screen: AppScreen, deps: MainRouteDeps) {
  when (screen) {
    AppScreen.HOME,
    AppScreen.REGULAR,
    AppScreen.ADVANCED,
    AppScreen.CAMPUS_CARD_READER,
    AppScreen.MY,
    AppScreen.SETTINGS,
    AppScreen.ABOUT -> HomeGroupRoute(screen, deps)
    AppScreen.SCHEDULE,
    AppScreen.EXAM,
    AppScreen.GRADE,
    AppScreen.COURSE_DETAIL,
    AppScreen.BYKC_HOME,
    AppScreen.BYKC_COURSES,
    AppScreen.BYKC_DETAIL,
    AppScreen.BYKC_CHOSEN,
    AppScreen.BYKC_STATISTICS,
    AppScreen.SIGNIN,
    AppScreen.ATTENDANCE,
    AppScreen.CLASSROOM_QUERY,
    AppScreen.SPOC_ASSIGNMENTS,
    AppScreen.SPOC_ASSIGNMENT_DETAIL,
    AppScreen.JUDGE_ASSIGNMENTS,
    AppScreen.JUDGE_ASSIGNMENT_DETAIL -> StudyGroupRoute(screen, deps)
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
    AppScreen.LIBBOOK_HOME,
    AppScreen.LIBBOOK_RESERVE,
    AppScreen.LIBBOOK_BOOKINGS,
    AppScreen.CARD,
    AppScreen.NETWORK,
    AppScreen.ZFW,
    AppScreen.ELECTRICITY -> LifeGroupRoute(screen, deps)
  }
}

/** 首页 / 功能宫格 / 我的、设置、关于 / 校园卡读取器。 */
@Composable
private fun HomeGroupRoute(screen: AppScreen, deps: MainRouteDeps) {
  when (screen) {
    AppScreen.HOME ->
        HomeScreen(
            todayClasses = deps.todayScheduleState.todayClasses,
            isLoading = deps.todayScheduleState.isLoading,
            isRefreshing = deps.homeIsRefreshing,
            error = deps.todayScheduleState.error,
            todoItems = deps.homeTodoItems,
            todoLoading = deps.homeTodoLoading,
            todoLoadingSources = deps.homeTodoLoadingSources,
            todoFailedSources = deps.homeTodoFailedSources,
            signingTodoId = deps.signingTodoId,
            onRetrySchedule = deps.onRetrySchedule,
            onRefresh = deps.onRefreshHome,
            onTodoClick = deps.onTodoClick,
            onSigninTodoClick = deps.onSigninTodoClick,
            balanceAlertVisible = deps.balanceAlert.bannerVisible,
            balanceAlertBalanceYuan = deps.balanceAlert.bannerBalanceYuan,
            balanceAlertThresholdYuan = deps.balanceAlert.thresholdYuan,
            onBalanceAlertGoCard = deps.onBalanceAlertGoCard,
            onBalanceAlertDismiss = deps.onBalanceAlertDismiss,
        )
    AppScreen.REGULAR ->
        RegularFeaturesScreen(
            onScheduleClick = { deps.navigateTo(AppScreen.SCHEDULE) },
            onExamClick = { deps.navigateTo(AppScreen.EXAM) },
            onGradeClick = { deps.navigateTo(AppScreen.GRADE) },
            onBykcClick = { deps.navigateTo(AppScreen.BYKC_HOME) },
            onClassroomClick = { deps.navigateTo(AppScreen.CLASSROOM_QUERY) },
            onAttendanceClick = { deps.navigateTo(AppScreen.ATTENDANCE) },
            onSpocClick = { deps.navigateTo(AppScreen.SPOC_ASSIGNMENTS) },
            onJudgeClick = { deps.navigateTo(AppScreen.JUDGE_ASSIGNMENTS) },
            onLibBookClick = { deps.navigateTo(AppScreen.LIBBOOK_HOME) },
            onCardClick = { deps.navigateTo(AppScreen.CARD) },
            onNetworkClick = { deps.navigateTo(AppScreen.NETWORK) },
            onElectricityClick = { deps.navigateTo(AppScreen.ELECTRICITY) },
            gridState = deps.regularGridState,
        )
    AppScreen.ADVANCED ->
        AdvancedFeaturesScreen(
            onCgyyClick = { deps.navigateTo(AppScreen.CGYY_HOME) },
            onVenueClick = { deps.navigateTo(AppScreen.SPORT_HOME) },
            onBusClick = { deps.navigateTo(AppScreen.BUS_HOME) },
            onEvaluationClick = { deps.navigateTo(AppScreen.EVALUATION) },
            onYgdkClick = { deps.navigateTo(AppScreen.YGDK_HOME) },
            onCardReaderClick = { deps.navigateTo(AppScreen.CAMPUS_CARD_READER) },
            gridState = deps.advancedGridState,
        )
    AppScreen.CAMPUS_CARD_READER -> CampusCardReaderScreen()
    AppScreen.MY -> MyScreen(userInfo = deps.userInfo)
    AppScreen.SETTINGS ->
        SettingsScreen(
            currentMode = deps.connectionMode,
            availableModes = deps.availableConnectionModes,
            onModeSelected = deps.onConnectionModeSelected,
            signinViewModel = deps.signinViewModel,
        )
    AppScreen.ABOUT -> AboutScreen()
    else -> Unit
  }
}

/** 课表、考试、成绩、博雅、空教室、SPOC、希冀。 */
@Composable
private fun StudyGroupRoute(screen: AppScreen, deps: MainRouteDeps) {
  when (screen) {
    AppScreen.SCHEDULE ->
        ScheduleScreen(
            terms = deps.scheduleUiState.terms,
            weeks = deps.scheduleUiState.weeks,
            weeklySchedule = deps.scheduleUiState.weeklySchedule,
            selectedTerm = deps.scheduleUiState.selectedTerm,
            selectedWeek = deps.scheduleUiState.selectedWeek,
            isLoading = deps.scheduleUiState.isLoading,
            error = deps.scheduleUiState.error,
            onTermSelected = { deps.scheduleViewModel.selectTerm(it) },
            onWeekSelected = { deps.scheduleViewModel.selectWeek(it) },
            onNavigateBack = deps.navigateBack,
            onCourseClick = deps.onScheduleCourseClick,
        )
    AppScreen.EXAM -> deps.examViewModel?.let { ExamScreen(viewModel = it) }
    AppScreen.GRADE -> deps.gradeViewModel?.let { GradeScreen(viewModel = it) }
    AppScreen.COURSE_DETAIL -> deps.selectedCourse?.let { CourseDetailScreen(course = it) }
    AppScreen.BYKC_HOME ->
        BykcHomeScreen(
            onSelectCourseClick = { deps.navigateTo(AppScreen.BYKC_COURSES) },
            onMyCoursesClick = { deps.navigateTo(AppScreen.BYKC_CHOSEN) },
            onStatisticsClick = {
              deps.bykcViewModel.ensureStatisticsLoaded()
              deps.navigateTo(AppScreen.BYKC_STATISTICS)
            },
        )
    AppScreen.BYKC_STATISTICS -> BykcStatisticsScreen(viewModel = deps.bykcViewModel)
    AppScreen.SIGNIN -> SigninScreen(viewModel = deps.signinViewModel)
    AppScreen.ATTENDANCE -> deps.attendanceViewModel?.let { AttendanceScreen(viewModel = it) }
    AppScreen.BYKC_COURSES ->
        BykcCoursesScreen(
            courses = deps.bykcCoursesState.courses,
            isLoading = deps.bykcCoursesState.isLoading,
            isLoadingMore = deps.bykcCoursesState.isLoadingMore,
            hasMorePages = deps.bykcCoursesState.hasMorePages,
            filters = deps.bykcCourseFilters,
            error = deps.bykcCoursesState.error,
            listState = deps.bykcCoursesListState,
            onCourseClick = deps.onBykcCourseClick,
            onFiltersChange = deps.onBykcFiltersChange,
            onRefresh = {
              deps.bykcViewModel.loadCourses(
                  includeExpired = deps.bykcCourseFilters.requiresAllCourses()
              )
            },
            onLoadMore = {
              deps.bykcViewModel.loadMoreCourses(
                  includeExpired = deps.bykcCourseFilters.requiresAllCourses()
              )
            },
        )
    AppScreen.BYKC_DETAIL ->
        BykcCourseDetailScreen(
            course = deps.bykcDetailState.course,
            listSnapshot = deps.selectedBykcCourseSnapshot,
            isLoading = deps.bykcDetailState.isLoading,
            error = deps.bykcDetailState.error,
            operationInProgress = deps.bykcDetailState.operationInProgress,
            operationMessage = deps.bykcDetailState.operationMessage,
            onSelectClick = {
              deps.selectedBykcCourseId?.let { deps.bykcViewModel.selectCourse(it) { _, _ -> } }
            },
            onDeselectClick = {
              deps.selectedBykcCourseId?.let { deps.bykcViewModel.deselectCourse(it) { _, _ -> } }
            },
            onSignInClick = {
              deps.selectedBykcCourseId?.let {
                deps.bykcViewModel.signCourse(it, null, null, 1) { _, _ -> }
              }
            },
            onSignOutClick = {
              deps.selectedBykcCourseId?.let {
                deps.bykcViewModel.signCourse(it, null, null, 2) { _, _ -> }
              }
            },
            onRetry = {
              deps.selectedBykcCourseId?.let { deps.bykcViewModel.loadCourseDetail(it) }
            },
            onClearMessage = { deps.bykcViewModel.clearOperationMessage() },
        )
    AppScreen.BYKC_CHOSEN ->
        BykcChosenCoursesScreen(
            courses = deps.bykcChosenState.courses,
            isLoading = deps.bykcChosenState.isLoading,
            error = deps.bykcChosenState.error,
            onCourseClick = deps.onBykcChosenCourseClick,
            onRefresh = { deps.bykcViewModel.loadChosenCourses() },
        )
    AppScreen.CLASSROOM_QUERY ->
        deps.classroomViewModel?.let {
          ClassroomQueryScreen(viewModel = it, onBackClick = deps.navigateBack)
        }
    AppScreen.SPOC_ASSIGNMENTS ->
        SpocAssignmentsScreen(
            viewModel = deps.spocViewModel,
            onAssignmentClick = deps.onSpocAssignmentClick,
        )
    AppScreen.SPOC_ASSIGNMENT_DETAIL ->
        SpocAssignmentDetailScreen(
            viewModel = deps.spocViewModel,
            onRetry = {
              deps.selectedSpocAssignmentId?.let { assignmentId ->
                deps.spocViewModel.loadAssignmentDetail(assignmentId)
              }
            },
        )
    AppScreen.JUDGE_ASSIGNMENTS ->
        JudgeAssignmentsScreen(
            viewModel = deps.judgeViewModel,
            onAssignmentClick = deps.onJudgeAssignmentClick,
        )
    AppScreen.JUDGE_ASSIGNMENT_DETAIL ->
        JudgeAssignmentDetailScreen(
            viewModel = deps.judgeViewModel,
            onRetry = {
              val courseId = deps.selectedJudgeCourseId
              val assignmentId = deps.selectedJudgeAssignmentId
              if (courseId != null && assignmentId != null) {
                deps.judgeViewModel.loadAssignmentDetail(courseId, assignmentId)
              }
            },
        )
    else -> Unit
  }
}

/** 研讨室/场馆、校车、评教、阳光打卡、图书馆、校园卡、校园网、电费。 */
@Composable
private fun LifeGroupRoute(screen: AppScreen, deps: MainRouteDeps) {
  when (screen) {
    AppScreen.CGYY_HOME ->
        CgyyHomeScreen(
            onReserveClick = { deps.navigateTo(AppScreen.CGYY_RESERVE_PICKER) },
            onOrdersClick = {
              deps.cgyyViewModel?.ensureOrdersLoaded()
              deps.navigateTo(AppScreen.CGYY_ORDERS)
            },
            onLockCodeClick = { deps.navigateTo(AppScreen.CGYY_LOCK_CODE) },
        )
    AppScreen.CGYY_RESERVE_PICKER ->
        deps.cgyyViewModel?.let {
          CgyyReservePickerScreen(
              viewModel = it,
              onNext = { deps.navigateTo(AppScreen.CGYY_RESERVE_FORM) },
          )
        }
    AppScreen.CGYY_RESERVE_FORM ->
        deps.cgyyViewModel?.let {
          CgyyReserveFormScreen(
              viewModel = it,
              onBackToSelection = deps.navigateBack,
              onSubmitSuccess = { deps.navigateTo(AppScreen.CGYY_ORDERS) },
          )
        }
    AppScreen.CGYY_ORDERS -> deps.cgyyViewModel?.let { CgyyOrdersScreen(viewModel = it) }
    AppScreen.CGYY_LOCK_CODE -> deps.cgyyViewModel?.let { CgyyLockCodeScreen(viewModel = it) }
    AppScreen.CGYY_WEBVIEW_RESERVE -> CgyyWebViewReserveScreen(onBackClick = deps.navigateBack)
    AppScreen.SPORT_HOME ->
        deps.sportViewModel?.let { vm -> SportScreen(viewModel = vm) }
            ?: Box(modifier = Modifier.fillMaxSize())
    AppScreen.BUS_HOME ->
        deps.busViewModel?.let { vm -> BusScreen(viewModel = vm) }
            ?: Box(modifier = Modifier.fillMaxSize())
    AppScreen.EVALUATION -> deps.evaluationViewModel?.let { EvaluationScreen(viewModel = it) }
    AppScreen.YGDK_HOME ->
        deps.ygdkViewModel?.let { viewModel ->
          YgdkHomeScreen(
              uiState = deps.ygdkUiState,
              onRefresh = { viewModel.refreshAll() },
              onLoadMore = { viewModel.loadMoreRecords() },
              onAddClick = { deps.navigateTo(AppScreen.YGDK_FORM) },
              onHomeReminderEnabledChange = { enabled ->
                viewModel.setHomeReminderEnabled(enabled)
              },
              onMessageConsumed = { viewModel.clearSubmitMessage() },
          )
        }
    AppScreen.YGDK_FORM ->
        deps.ygdkViewModel?.let { viewModel ->
          YgdkClockinFormScreen(
              uiState = deps.ygdkUiState,
              imagePicker =
                  rememberPlatformImagePicker(
                      onImagePicked = { viewModel.setPhoto(it) },
                      onError = { viewModel.showMessage(it) },
                  ),
              onItemSelected = { viewModel.updateItemId(it) },
              onStartTimeChange = { viewModel.updateStartTime(it) },
              onEndTimeChange = { viewModel.updateEndTime(it) },
              onPlaceChange = { viewModel.updatePlace(it) },
              onShareChange = { viewModel.setShareToSquare(it) },
              onClearPhoto = { viewModel.clearPhoto() },
              onSubmit = { viewModel.submitClockin { deps.navigateBack() } },
          )
        }
    AppScreen.LIBBOOK_HOME ->
        LibBookHomeScreen(
            onReserveClick = { deps.navigateTo(AppScreen.LIBBOOK_RESERVE) },
            onBookingsClick = {
              deps.libBookViewModel?.ensureBookingsLoaded()
              deps.navigateTo(AppScreen.LIBBOOK_BOOKINGS)
            },
        )
    AppScreen.LIBBOOK_RESERVE ->
        deps.libBookViewModel?.let {
          LibBookReserveScreen(
              viewModel = it,
              onSubmitSuccess = { deps.navigateTo(AppScreen.LIBBOOK_BOOKINGS) },
          )
        }
    AppScreen.LIBBOOK_BOOKINGS ->
        deps.libBookViewModel?.let { LibBookBookingsScreen(viewModel = it) }
    AppScreen.CARD ->
        deps.cardViewModel?.let { viewModel ->
          CardScreen(
              uiState = deps.cardUiState,
              onRefresh = { viewModel.refresh() },
              onRetry = { viewModel.refresh() },
              onAmountChange = viewModel::onAmountChange,
              onBeginRecharge = viewModel::beginRecharge,
              onChoosePayChannel = viewModel::choosePayChannel,
              onDismissPayChannel = viewModel::dismissPayChannel,
              onClearPendingPay = { viewModel.clearPendingPay() },
              onThresholdInputChange = viewModel::onThresholdInputChange,
              onSaveThreshold = viewModel::saveBalanceThreshold,
              onClearThreshold = viewModel::clearBalanceThreshold,
          )
        }
    AppScreen.NETWORK,
    AppScreen.ZFW ->
        deps.campusNetViewModel?.let { viewModel ->
          CampusNetScreen(
              uiState = deps.campusNetUiState,
              onUsernameChange = viewModel::onUsernameChange,
              onPasswordChange = viewModel::onPasswordChange,
              onCaptchaChange = viewModel::onCaptchaChange,
              onSmsCodeChange = viewModel::onSmsCodeChange,
              onLogin = viewModel::login,
              onSubmitSms = viewModel::submitSms,
              onRefreshCaptcha = viewModel::refreshCaptcha,
              onLogout = viewModel::logout,
              onRefreshTraffic = viewModel::refreshTraffic,
              onAmountChange = viewModel::onAmountChange,
              onPayCaptchaChange = viewModel::onPayCaptchaChange,
              onRefreshPayCaptcha = viewModel::refreshPayCaptcha,
              onSubmitPay = viewModel::submitPay,
              onChoosePayChannel = viewModel::choosePayChannel,
              onClearPendingPay = viewModel::clearPendingPay,
              onDismissMessage = viewModel::clearError,
          )
        }
    AppScreen.ELECTRICITY ->
        deps.electricityViewModel?.let { viewModel ->
          ElectricityScreen(
              uiState = deps.electricityUiState,
              onCampusSelect = viewModel::onCampusSelect,
              onBuildingSelect = viewModel::onBuildingSelect,
              onFloorSelect = viewModel::onFloorSelect,
              onRoomSelect = viewModel::onRoomSelect,
              onMeterSelect = viewModel::onMeterSelect,
              onUseMeterForPay = viewModel::useSelectedMeterForPay,
              onMeterNumberChange = viewModel::onMeterNumberChange,
              onHistorySelect = viewModel::onHistorySelect,
              onHistoryRemove = viewModel::onHistoryRemove,
              onQueryMeter = viewModel::queryMeter,
              onPowerChange = viewModel::onPowerChange,
              onSubmitPay = viewModel::submitPay,
              onContinuePendingPay = viewModel::continuePendingPay,
              onChoosePayChannel = viewModel::choosePayChannel,
              onDismissPayChannel = viewModel::dismissPayChannel,
              onCancelPendingPay = viewModel::cancelPendingPay,
              onClearPendingPay = viewModel::clearPendingPay,
              onRetryTree = viewModel::loadMeterTree,
          )
        }
    else -> Unit
  }
}
