package cn.edu.ubaa.api.feature

import cn.edu.ubaa.api.ConnectionRuntime
import cn.edu.ubaa.model.dto.*

interface SigninApiBackend {
  suspend fun getTodayClasses(): Result<SigninStatusResponse>

  suspend fun performSignin(courseId: String): Result<SigninActionResponse>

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
    }
) {
  internal constructor(backend: SigninApiBackend) : this({ backend })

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
