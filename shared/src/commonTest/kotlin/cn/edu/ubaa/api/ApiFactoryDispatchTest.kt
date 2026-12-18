package cn.edu.ubaa.api

import cn.edu.ubaa.api.auth.AuthService
import cn.edu.ubaa.api.auth.AuthServiceBackend
import cn.edu.ubaa.api.auth.UserServiceBackend
import cn.edu.ubaa.api.core.ApiFactory
import cn.edu.ubaa.api.core.DefaultApiFactory
import cn.edu.ubaa.api.feature.BusApiBackend
import cn.edu.ubaa.api.feature.BykcApiBackend
import cn.edu.ubaa.api.feature.CardApi
import cn.edu.ubaa.api.feature.CardApiBackend
import cn.edu.ubaa.api.feature.CgyyApiBackend
import cn.edu.ubaa.api.feature.ClassroomApiBackend
import cn.edu.ubaa.api.feature.EvaluationService
import cn.edu.ubaa.api.feature.EvaluationServiceBackend
import cn.edu.ubaa.api.feature.GradeApi
import cn.edu.ubaa.api.feature.GradeApiBackend
import cn.edu.ubaa.api.feature.JudgeApiBackend
import cn.edu.ubaa.api.feature.LibBookApiBackend
import cn.edu.ubaa.api.feature.NetworkApi
import cn.edu.ubaa.api.feature.NetworkApiBackend
import cn.edu.ubaa.api.feature.ScheduleApi
import cn.edu.ubaa.api.feature.ScheduleApiBackend
import cn.edu.ubaa.api.feature.SigninApiBackend
import cn.edu.ubaa.api.feature.SpocApiBackend
import cn.edu.ubaa.api.feature.YgdkApiBackend
import cn.edu.ubaa.api.feature.ZfwApiBackend
import cn.edu.ubaa.api.feature.ZfwLoginResult
import cn.edu.ubaa.api.local.LocalAuthServiceBackend
import cn.edu.ubaa.api.local.LocalBykcApiBackend
import cn.edu.ubaa.api.local.LocalCardApiBackend
import cn.edu.ubaa.api.local.LocalCgyyApiBackend
import cn.edu.ubaa.api.local.LocalClassroomApiBackend
import cn.edu.ubaa.api.local.LocalEvaluationServiceBackend
import cn.edu.ubaa.api.local.LocalGradeApiBackend
import cn.edu.ubaa.api.local.LocalJudgeApiBackend
import cn.edu.ubaa.api.local.LocalLibBookApiBackend
import cn.edu.ubaa.api.local.LocalNetworkApiBackend
import cn.edu.ubaa.api.local.LocalScheduleApiBackend
import cn.edu.ubaa.api.local.LocalSigninApiBackend
import cn.edu.ubaa.api.local.LocalSpocApiBackend
import cn.edu.ubaa.api.local.LocalUserServiceBackend
import cn.edu.ubaa.api.local.LocalYgdkApiBackend
import cn.edu.ubaa.model.dto.BusBuyResultDto
import cn.edu.ubaa.model.dto.BusIndexPageDto
import cn.edu.ubaa.model.dto.BusSessionUserDto
import cn.edu.ubaa.model.dto.BusShiftsResponse
import cn.edu.ubaa.model.dto.BusTicketDetailDto
import cn.edu.ubaa.model.dto.CaptchaInfo
import cn.edu.ubaa.model.dto.CardBalanceData
import cn.edu.ubaa.model.dto.LoginPreloadResponse
import cn.edu.ubaa.model.dto.TrafficData
import cn.edu.ubaa.model.evaluation.EvaluationCoursesResponse
import com.russhwolf.settings.MapSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ApiFactoryDispatchTest {
  @BeforeTest
  fun setup() {
    ConnectionRuntime.apiFactoryProvider = { DefaultApiFactory }
    ConnectionModeStore.settings = MapSettings()
    ConnectionRuntime.clearSelectedMode()
  }

  @AfterTest
  fun tearDown() {
    ConnectionRuntime.apiFactoryProvider = { DefaultApiFactory }
    ConnectionRuntime.clearSelectedMode()
  }

  @Test
  fun `auth service default constructor delegates to connection runtime api factory`() = runTest {
    val backend = FakeAuthServiceBackend()
    ConnectionRuntime.apiFactoryProvider = {
      FakeApiFactory(
          authBackend = backend,
      )
    }

    val result = AuthService().preloadLoginState()

    assertTrue(result.isSuccess)
    assertEquals(1, backend.preloadCalls)
  }

  @Test
  fun `auth service created before mode selection resolves backend lazily from current mode`() =
      runTest {
        val relayBackend = FakeAuthServiceBackend()
        val localBackend = FakeAuthServiceBackend()
        ConnectionRuntime.apiFactoryProvider = {
          FakeApiFactory(
              authBackend =
                  when (ConnectionRuntime.currentMode()) {
                    ConnectionMode.DIRECT -> localBackend
                    else -> relayBackend
                  }
          )
        }

        val service = AuthService()

        ConnectionModeStore.save(ConnectionMode.DIRECT)
        ConnectionRuntime.resolveSelectedMode()

        val result = service.preloadLoginState()

        assertTrue(result.isSuccess)
        assertEquals(0, relayBackend.preloadCalls)
        assertEquals(1, localBackend.preloadCalls)
      }

  @Test
  fun `schedule api default constructor delegates to connection runtime api factory`() = runTest {
    val backend = FakeScheduleApiBackend()
    ConnectionRuntime.apiFactoryProvider = {
      FakeApiFactory(
          scheduleBackend = backend,
      )
    }

    val result = ScheduleApi().getTerms()

    assertTrue(result.isSuccess)
    assertEquals(1, backend.getTermsCalls)
  }

  @Test
  fun `grade api default constructor delegates to connection runtime api factory`() = runTest {
    val backend = FakeGradeApiBackend()
    ConnectionRuntime.apiFactoryProvider = {
      FakeApiFactory(
          gradeBackend = backend,
      )
    }

    val result = GradeApi().getGrades("2025-2026-1")

    assertTrue(result.isSuccess)
    assertEquals(1, backend.getGradesCalls)
  }

  @Test
  fun `schedule api created before mode selection resolves backend lazily from current mode`() =
      runTest {
        val relayBackend = FakeScheduleApiBackend()
        val localBackend = FakeScheduleApiBackend()
        ConnectionRuntime.apiFactoryProvider = {
          FakeApiFactory(
              scheduleBackend =
                  when (ConnectionRuntime.currentMode()) {
                    ConnectionMode.DIRECT -> localBackend
                    else -> relayBackend
                  }
          )
        }

        val api = ScheduleApi()

        ConnectionModeStore.save(ConnectionMode.DIRECT)
        ConnectionRuntime.resolveSelectedMode()

        val result = api.getTerms()

        assertTrue(result.isSuccess)
        assertEquals(0, relayBackend.getTermsCalls)
        assertEquals(1, localBackend.getTermsCalls)
      }

  @Test
  fun `card api default constructor delegates to connection runtime api factory`() = runTest {
    val backend = FakeCardApiBackend()
    ConnectionRuntime.apiFactoryProvider = {
      FakeApiFactory(
          cardBackend = backend,
      )
    }

    val result = CardApi().getBalance()

    assertTrue(result.isSuccess)
    assertEquals(1, backend.getBalanceCalls)
  }

  @Test
  fun `network api default constructor delegates to connection runtime api factory`() = runTest {
    val backend = FakeNetworkApiBackend()
    ConnectionRuntime.apiFactoryProvider = {
      FakeApiFactory(
          networkBackend = backend,
      )
    }

    val result = NetworkApi().getTraffic()

    assertTrue(result.isSuccess)
    assertEquals(1, backend.getTrafficCalls)
  }

  @Test
  fun `evaluation service default constructor delegates to connection runtime api factory`() =
      runTest {
        val backend = FakeEvaluationServiceBackend()
        ConnectionRuntime.apiFactoryProvider = {
          FakeApiFactory(
              evaluationBackend = backend,
          )
        }

        val result = EvaluationService().getAllEvaluations()

        assertTrue(result.isSuccess)
        assertEquals(1, backend.getAllEvaluationsCalls)
      }

  @Test
  fun `default api factory routes webvpn supported services to local backends`() {
    ConnectionModeStore.save(ConnectionMode.WEBVPN)
    ConnectionRuntime.resolveSelectedMode()

    assertTrue(DefaultApiFactory.authService() is LocalAuthServiceBackend)
    assertTrue(DefaultApiFactory.userService() is LocalUserServiceBackend)
    assertTrue(DefaultApiFactory.scheduleApi() is LocalScheduleApiBackend)
    assertTrue(DefaultApiFactory.signinApi() is LocalSigninApiBackend)
    assertTrue(DefaultApiFactory.spocApi() is LocalSpocApiBackend)
    assertTrue(DefaultApiFactory.judgeApi() is LocalJudgeApiBackend)
    assertTrue(DefaultApiFactory.bykcApi() is LocalBykcApiBackend)
    assertTrue(DefaultApiFactory.cgyyApi() is LocalCgyyApiBackend)
    assertTrue(DefaultApiFactory.ygdkApi() is LocalYgdkApiBackend)
    assertTrue(DefaultApiFactory.classroomApi() is LocalClassroomApiBackend)
    assertTrue(DefaultApiFactory.evaluationService() is LocalEvaluationServiceBackend)
    assertTrue(DefaultApiFactory.gradeApi() is LocalGradeApiBackend)
    assertTrue(DefaultApiFactory.libBookApi() is LocalLibBookApiBackend)
    assertTrue(DefaultApiFactory.cardApi() is LocalCardApiBackend)
    assertTrue(DefaultApiFactory.networkApi() is LocalNetworkApiBackend)
  }

  @Test
  fun `default api factory reuses local backends within selected mode`() {
    ConnectionModeStore.save(ConnectionMode.DIRECT)
    ConnectionRuntime.resolveSelectedMode()
    val directBackends =
        listOf(
            DefaultApiFactory.authService() to DefaultApiFactory.authService(),
            DefaultApiFactory.userService() to DefaultApiFactory.userService(),
            DefaultApiFactory.scheduleApi() to DefaultApiFactory.scheduleApi(),
            DefaultApiFactory.signinApi() to DefaultApiFactory.signinApi(),
            DefaultApiFactory.spocApi() to DefaultApiFactory.spocApi(),
            DefaultApiFactory.judgeApi() to DefaultApiFactory.judgeApi(),
            DefaultApiFactory.bykcApi() to DefaultApiFactory.bykcApi(),
            DefaultApiFactory.cgyyApi() to DefaultApiFactory.cgyyApi(),
            DefaultApiFactory.ygdkApi() to DefaultApiFactory.ygdkApi(),
            DefaultApiFactory.classroomApi() to DefaultApiFactory.classroomApi(),
            DefaultApiFactory.evaluationService() to DefaultApiFactory.evaluationService(),
            DefaultApiFactory.gradeApi() to DefaultApiFactory.gradeApi(),
            DefaultApiFactory.libBookApi() to DefaultApiFactory.libBookApi(),
            DefaultApiFactory.cardApi() to DefaultApiFactory.cardApi(),
            DefaultApiFactory.networkApi() to DefaultApiFactory.networkApi(),
        )

    directBackends.forEach { (first, second) -> assertSame(first, second) }

    ConnectionModeStore.save(ConnectionMode.WEBVPN)
    ConnectionRuntime.resolveSelectedMode()
    val webVpnBackends =
        listOf(
            DefaultApiFactory.authService() to DefaultApiFactory.authService(),
            DefaultApiFactory.userService() to DefaultApiFactory.userService(),
            DefaultApiFactory.scheduleApi() to DefaultApiFactory.scheduleApi(),
            DefaultApiFactory.signinApi() to DefaultApiFactory.signinApi(),
            DefaultApiFactory.spocApi() to DefaultApiFactory.spocApi(),
            DefaultApiFactory.judgeApi() to DefaultApiFactory.judgeApi(),
            DefaultApiFactory.bykcApi() to DefaultApiFactory.bykcApi(),
            DefaultApiFactory.cgyyApi() to DefaultApiFactory.cgyyApi(),
            DefaultApiFactory.ygdkApi() to DefaultApiFactory.ygdkApi(),
            DefaultApiFactory.classroomApi() to DefaultApiFactory.classroomApi(),
            DefaultApiFactory.evaluationService() to DefaultApiFactory.evaluationService(),
            DefaultApiFactory.gradeApi() to DefaultApiFactory.gradeApi(),
            DefaultApiFactory.libBookApi() to DefaultApiFactory.libBookApi(),
            DefaultApiFactory.cardApi() to DefaultApiFactory.cardApi(),
            DefaultApiFactory.networkApi() to DefaultApiFactory.networkApi(),
        )

    webVpnBackends.forEach { (first, second) -> assertSame(first, second) }
    directBackends.zip(webVpnBackends).forEach { (direct, webVpn) ->
      assertTrue(direct.first !== webVpn.first)
    }
  }

  /**
   * 两种模式必须各自持有后端实例：深澜 Cookie、希冀/教室/班车/评教的会话激活标记都只在建立它的模式下有效。
   *
   * resetSession 走的是「就地清状态」（backend.clearCache()），不重建实例；这里把这两条语义一起钉住， 避免以后有人把「模式隔离」简化成共享一套实例。
   */
  @Test
  fun `session reset keeps per-mode isolation while clearing state in place`() {
    ConnectionModeStore.save(ConnectionMode.DIRECT)
    ConnectionRuntime.resolveSelectedMode()
    val directAuth = DefaultApiFactory.authService()

    ConnectionModeStore.save(ConnectionMode.WEBVPN)
    ConnectionRuntime.resolveSelectedMode()
    val webVpnAuth = DefaultApiFactory.authService()

    ConnectionRuntime.resetSession()

    ConnectionModeStore.save(ConnectionMode.DIRECT)
    ConnectionRuntime.resolveSelectedMode()
    assertSame(directAuth, DefaultApiFactory.authService(), "resetSession 就地清理状态，不重建实例")

    ConnectionModeStore.save(ConnectionMode.WEBVPN)
    ConnectionRuntime.resolveSelectedMode()
    assertSame(webVpnAuth, DefaultApiFactory.authService())
    assertTrue(
        DefaultApiFactory.authService() !== directAuth,
        "resetSession 之后两种模式仍各自持有独立实例",
    )
  }
}

private class FakeApiFactory(
    private val authBackend: AuthServiceBackend = FakeAuthServiceBackend(),
    private val userBackend: UserServiceBackend = FakeUserServiceBackend(),
    private val scheduleBackend: ScheduleApiBackend = FakeScheduleApiBackend(),
    private val signinBackend: SigninApiBackend = FakeSigninApiBackend(),
    private val spocBackend: SpocApiBackend = FakeSpocApiBackend(),
    private val judgeBackend: JudgeApiBackend = FakeJudgeApiBackend(),
    private val bykcBackend: BykcApiBackend = FakeBykcApiBackend(),
    private val cgyyBackend: CgyyApiBackend = FakeCgyyApiBackend(),
    private val ygdkBackend: YgdkApiBackend = FakeYgdkApiBackend(),
    private val classroomBackend: ClassroomApiBackend = FakeClassroomApiBackend(),
    private val evaluationBackend: EvaluationServiceBackend = FakeEvaluationServiceBackend(),
    private val gradeBackend: GradeApiBackend = FakeGradeApiBackend(),
    private val libBookBackend: LibBookApiBackend = FakeLibBookApiBackend(),
    private val cardBackend: CardApiBackend = FakeCardApiBackend(),
    private val networkBackend: NetworkApiBackend = FakeNetworkApiBackend(),
    private val zfwBackend: ZfwApiBackend = FakeZfwApiBackend(),
    private val busBackend: BusApiBackend = FakeBusApiBackend(),
) : ApiFactory {
  override fun authService(): AuthServiceBackend = authBackend

  override fun userService(): UserServiceBackend = userBackend

  override fun scheduleApi(): ScheduleApiBackend = scheduleBackend

  override fun signinApi(): SigninApiBackend = signinBackend

  override fun spocApi(): SpocApiBackend = spocBackend

  override fun judgeApi(): JudgeApiBackend = judgeBackend

  override fun bykcApi(): BykcApiBackend = bykcBackend

  override fun cgyyApi(): CgyyApiBackend = cgyyBackend

  override fun sportVenueApi(): CgyyApiBackend = cgyyBackend

  override fun ygdkApi(): YgdkApiBackend = ygdkBackend

  override fun classroomApi(): ClassroomApiBackend = classroomBackend

  override fun evaluationService(): EvaluationServiceBackend = evaluationBackend

  override fun gradeApi(): GradeApiBackend = gradeBackend

  override fun libBookApi(): LibBookApiBackend = libBookBackend

  override fun cardApi(): CardApiBackend = cardBackend

  override fun networkApi(): NetworkApiBackend = networkBackend

  override fun zfwApi(): ZfwApiBackend = zfwBackend

  override fun busApi(): BusApiBackend = busBackend
}

private class FakeBusApiBackend : BusApiBackend {
  override suspend fun getIndexPage(): Result<BusIndexPageDto> = Result.success(BusIndexPageDto())

  override suspend fun getSessionUser(): Result<BusSessionUserDto> =
      Result.success(BusSessionUserDto())

  override suspend fun searchShifts(
      origin: String,
      terminal: String,
      date: String,
  ): Result<BusShiftsResponse> = Result.success(BusShiftsResponse())

  override suspend fun getTicketDetail(
      date: String,
      shiftsNumber: String,
  ): Result<BusTicketDetailDto> = Result.success(BusTicketDetailDto())

  override suspend fun getCaptchaImage(): Result<ByteArray> = Result.success(ByteArray(0))

  override suspend fun buyTicket(
      date: String,
      shiftsNumber: String,
      checkStr: String,
      csrfToken: String,
  ): Result<BusBuyResultDto> = Result.success(BusBuyResultDto())
}

private class FakeAuthServiceBackend : AuthServiceBackend {
  var preloadCalls = 0
    private set

  override fun hasPersistedSession(): Boolean = false

  override fun applyStoredSession() = Unit

  override fun clearStoredSession() = Unit

  override suspend fun preloadLoginState(): Result<LoginPreloadResponse> {
    preloadCalls++
    return Result.success(
        LoginPreloadResponse(
            captchaRequired = true,
            captcha = CaptchaInfo(id = "captcha", imageUrl = "test"),
        )
    )
  }

  override suspend fun login(
      username: String,
      password: String,
      captcha: String?,
      execution: String?,
  ) = error("unused")

  override suspend fun getAuthStatus() = error("unused")

  override suspend fun logout(): Result<Unit> = Result.success(Unit)
}

private class FakeUserServiceBackend : UserServiceBackend {
  override suspend fun getUserInfo() = error("unused")
}

private class FakeScheduleApiBackend : ScheduleApiBackend {
  var getTermsCalls = 0
    private set

  override suspend fun getTerms(): Result<List<cn.edu.ubaa.model.dto.Term>> {
    getTermsCalls++
    return Result.success(emptyList())
  }

  override suspend fun getWeeks(termCode: String) = error("unused")

  override suspend fun getWeeklySchedule(termCode: String, week: Int) = error("unused")

  override suspend fun getTodaySchedule() = error("unused")

  override suspend fun getExamArrangement(termCode: String) = error("unused")
}

private class FakeGradeApiBackend : GradeApiBackend {
  var getGradesCalls = 0
    private set

  override suspend fun getGrades(termCode: String): Result<cn.edu.ubaa.model.dto.GradeData> {
    getGradesCalls++
    return Result.success(cn.edu.ubaa.model.dto.GradeData(termCode = termCode))
  }
}

private class FakeSigninApiBackend : SigninApiBackend {
  override suspend fun getTodayClasses() = error("unused")

  override suspend fun performSignin(courseId: String) = error("unused")

  override suspend fun getAttendanceTerms() = error("unused")

  override suspend fun getAttendanceCourses(termCode: String) = error("unused")

  override suspend fun getAttendanceDetail(courseId: String) = error("unused")
}

private class FakeSpocApiBackend : SpocApiBackend {
  override suspend fun getAssignments() = error("unused")

  override suspend fun getAssignmentDetail(assignmentId: String) = error("unused")
}

private class FakeJudgeApiBackend : JudgeApiBackend {
  override suspend fun getAssignments(includeExpired: Boolean, userKey: String?) = error("unused")

  override suspend fun getAssignmentDetail(courseId: String, assignmentId: String) = error("unused")

  override suspend fun getAssignmentDetails(
      keys: List<cn.edu.ubaa.model.dto.JudgeAssignmentDetailKeyDto>
  ) = error("unused")
}

private class FakeLibBookApiBackend : LibBookApiBackend {
  override suspend fun getLibraries(day: String) = error("unused")

  override suspend fun getAreas(premisesId: String, storeyId: String?, day: String) =
      error("unused")

  override suspend fun getAreaDetail(areaId: String) = error("unused")

  override suspend fun getSeats(areaId: String, day: String, startTime: String, endTime: String) =
      error("unused")

  override suspend fun reserve(request: cn.edu.ubaa.model.dto.LibBookReserveRequest) =
      error("unused")

  override suspend fun getBookings(page: Int, limit: Int) = error("unused")

  override suspend fun cancelBooking(bookingId: String) = error("unused")
}

private class FakeBykcApiBackend : BykcApiBackend {
  override suspend fun getProfile() = error("unused")

  override suspend fun getCourses(page: Int, size: Int, all: Boolean) = error("unused")

  override suspend fun getCourseDetail(courseId: Long) = error("unused")

  override suspend fun getChosenCourses() = error("unused")

  override suspend fun getStatistics() = error("unused")

  override suspend fun selectCourse(courseId: Long) = error("unused")

  override suspend fun deselectCourse(courseId: Long) = error("unused")

  override suspend fun signCourse(courseId: Long, lat: Double?, lng: Double?, signType: Int) =
      error("unused")
}

private class FakeCgyyApiBackend : CgyyApiBackend {
  override suspend fun getVenueSites() = error("unused")

  override suspend fun getPurposeTypes() = error("unused")

  override suspend fun getDayInfo(venueSiteId: Int, date: String) = error("unused")

  override suspend fun submitReservation(
      request: cn.edu.ubaa.model.dto.CgyyReservationSubmitRequest
  ) = error("unused")

  override suspend fun getMyOrders(page: Int, size: Int) = error("unused")

  override suspend fun getOrderDetail(orderId: Int) = error("unused")

  override suspend fun cancelOrder(orderId: Int) = error("unused")

  override suspend fun getLockCode() = error("unused")
}

private class FakeYgdkApiBackend : YgdkApiBackend {
  override suspend fun getOverview() = error("unused")

  override suspend fun getRecords(page: Int, size: Int) = error("unused")

  override suspend fun submitClockin(request: cn.edu.ubaa.model.dto.YgdkClockinSubmitRequest) =
      error("unused")
}

private class FakeClassroomApiBackend : ClassroomApiBackend {
  override suspend fun queryClassrooms(xqid: Int, date: String) = error("unused")
}

private class FakeEvaluationServiceBackend : EvaluationServiceBackend {
  var getAllEvaluationsCalls = 0
    private set

  override suspend fun getAllEvaluations(): Result<EvaluationCoursesResponse> {
    getAllEvaluationsCalls++
    return Result.success(
        EvaluationCoursesResponse(
            courses = emptyList(),
            progress = cn.edu.ubaa.model.evaluation.EvaluationProgress(0, 0, 0),
        )
    )
  }

  override suspend fun submitEvaluations(
      courses: List<cn.edu.ubaa.model.evaluation.EvaluationCourse>
  ) = emptyList<cn.edu.ubaa.model.evaluation.EvaluationResult>()
}

private class FakeCardApiBackend : CardApiBackend {
  var getBalanceCalls = 0
    private set

  override suspend fun getBalance(): Result<CardBalanceData> {
    getBalanceCalls++
    return Result.success(CardBalanceData(balance = "1234.56", unclaimedAmount = "50.00"))
  }

  override suspend fun beginRecharge(
      amount: String,
      payWayId: String,
  ): Result<cn.edu.ubaa.api.feature.CardRechargeResult> = error("unused")
}

private class FakeNetworkApiBackend : NetworkApiBackend {
  var getTrafficCalls = 0
    private set

  override suspend fun getTraffic(): Result<TrafficData> {
    getTrafficCalls++
    return Result.success(TrafficData(freeTrafficTotal = 30.0, freeTrafficRemaining = 20.0))
  }
}

private class FakeZfwApiBackend : ZfwApiBackend {
  var fetchCaptchaCalls = 0
    private set

  var loginCalls = 0
    private set

  override suspend fun fetchCaptcha(): Pair<ByteArray, String> {
    fetchCaptchaCalls++
    return ByteArray(0) to ""
  }

  override suspend fun login(
      username: String,
      password: String,
      captcha: String,
      smsCode: String?,
  ): Result<ZfwLoginResult> {
    loginCalls++
    return Result.success(ZfwLoginResult.Success())
  }

  override suspend fun getTraffic(): Result<TrafficData> = error("unused")

  override suspend fun fetchPayPage(): Result<cn.edu.ubaa.api.feature.ZfwPayPageData> =
      error("unused")

  override suspend fun fetchPayCaptcha(): Result<ByteArray> = error("unused")

  override suspend fun submitPay(
      amount: String,
      captcha: String,
      payPageData: cn.edu.ubaa.api.feature.ZfwPayPageData,
  ): Result<cn.edu.ubaa.api.feature.ZfwPayResult> = error("unused")
}
