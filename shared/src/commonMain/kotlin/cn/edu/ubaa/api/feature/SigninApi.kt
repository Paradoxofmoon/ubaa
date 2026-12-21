package cn.edu.ubaa.api.feature

import cn.edu.ubaa.api.ConnectionRuntime
import cn.edu.ubaa.model.dto.*
import kotlinx.coroutines.CancellationException

interface SigninApiBackend {
  suspend fun getTodayClasses(): Result<SigninStatusResponse>

  suspend fun performSignin(courseId: String): Result<SigninActionResponse>

  /** 扫码签到提交（2026-12 签名协议）：需要企微 OAuth code。 默认实现回落到 [performSignin]（忽略 code），方便不关心签到的 mock 后端不实现。 */
  suspend fun performSigninWithCode(
      courseId: String,
      wecomOAuthCode: String,
  ): Result<SigninActionResponse> = performSignin(courseId)

  /** 考勤查询：学期列表（iClass 8347 App 接口，复用签到模块的业务会话）。 */
  suspend fun getAttendanceTerms(): Result<List<AttendanceTermDto>>

  /** 考勤查询：某学期的课程列表。 */
  suspend fun getAttendanceCourses(termCode: String): Result<List<AttendanceCourseDto>>

  /** 考勤查询：某门课程的考勤明细（每次课一行）。 */
  suspend fun getAttendanceDetail(courseId: String): Result<List<AttendanceRecordDto>>
}

/** 课堂签到 API 服务。 用于查询今日可签到的课堂及执行签到动作。 */
class SigninApi(
    private val backendProvider: () -> SigninApiBackend = {
      ConnectionRuntime.apiFactory().signinApi()
    },
    /** 企微 OAuth code 的获取方式；默认走 `qywx` 原生链路（测试可注入假实现）。 */
    private val wecomCodeProvider: suspend (username: String, password: String) -> String =
        { u, p ->
          cn.edu.ubaa.api.local.IclassScanSignin.fetchWecomOAuthCode(u, p)
        },
) {
  internal constructor(
      backend: SigninApiBackend,
      wecomCodeProvider: suspend (String, String) -> String,
  ) : this({ backend }, wecomCodeProvider)

  internal constructor(
      backend: SigninApiBackend
  ) : this({ backend }, { _, _ -> error("wecom code provider not configured") })

  private fun currentBackend(): SigninApiBackend = backendProvider()

  /**
   * 获取今日所有有签到任务的课堂列表。
   *
   * @return 签到状态响应，包含课堂列表。
   */
  suspend fun getTodayClasses(): Result<SigninStatusResponse> {
    return currentBackend().getTodayClasses()
  }

  /**
   * 执行课堂签到。
   *
   * @param courseId 课程 ID。
   * @return 签到操作执行结果。
   */
  suspend fun performSignin(courseId: String): Result<SigninActionResponse> {
    return currentBackend().performSignin(courseId)
  }

  /** 签到提交（2026-12 签名协议，需要企微 OAuth code）。 */
  suspend fun performSigninWithCode(
      courseId: String,
      wecomOAuthCode: String,
  ): Result<SigninActionResponse> = currentBackend().performSigninWithCode(courseId, wecomOAuthCode)

  /**
   * 完整签到（层 3）：用统一认证账号密码走企微原生链路拿 OAuth code → `get_sign_secret` → HMAC 签名 → 提交。
   *
   * 失败时会带上人类可读的消息（`Result.failure` 的 `message`）。
   */
  suspend fun performSigninWithWecom(
      courseId: String,
      username: String,
      password: String,
  ): Result<SigninActionResponse> {
    val code =
        try {
          wecomCodeProvider(username, password)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          val classified = cn.edu.ubaa.api.local.IclassScanSignin.classify(e)
          // 用户消息在前，排障摘要（stage: detail）附在后面——detail 不含密码/令牌。
          return Result.failure(
              IllegalStateException(
                  "${classified.userMessage()}（${classified.shortDiagnostic()}）",
                  classified,
              )
          )
        }
    return currentBackend().performSigninWithCode(courseId, code)
  }

  /** 考勤查询：学期列表（是否当前学期见 [AttendanceTermDto.current]）。 */
  suspend fun getAttendanceTerms(): Result<List<AttendanceTermDto>> =
      currentBackend().getAttendanceTerms()

  /** 考勤查询：某学期的课程列表。学期代码来自 [AttendanceTermDto.code]。 */
  suspend fun getAttendanceCourses(termCode: String): Result<List<AttendanceCourseDto>> =
      currentBackend().getAttendanceCourses(termCode)

  /** 考勤查询：某门课程的考勤明细（每次课一行）。课程 ID 来自 [AttendanceCourseDto.courseId]。 */
  suspend fun getAttendanceDetail(courseId: String): Result<List<AttendanceRecordDto>> =
      currentBackend().getAttendanceDetail(courseId)
}
