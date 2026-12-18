package cn.edu.ubaa.model.dto

import kotlinx.serialization.Serializable

/**
 * 课堂签到信息 DTO。
 *
 * @property courseId 课程 ID。
 * @property courseName 课程名称。
 * @property classBeginTime 课堂开始时间。
 * @property classEndTime 课堂结束时间。
 * @property signStatus 签到状态：0 代表未签到，1 代表已签到。
 */
@Serializable
data class SigninClassDto(
    val courseId: String,
    val courseName: String,
    val classBeginTime: String,
    val classEndTime: String,
    val signStatus: Int, // 0: 未签到, 1: 已签到
)

/**
 * 签到状态查询 API 响应。
 *
 * @property code 业务状态码。
 * @property message 提示消息。
 * @property data 签到课程列表。
 */
@Serializable
data class SigninStatusResponse(
    val code: Int,
    val message: String,
    val data: List<SigninClassDto> = emptyList(),
)

/**
 * 签到动作执行结果响应。
 *
 * @property code 状态码。
 * @property success 是否成功。
 * @property message 响应描述。
 */
@Serializable
data class SigninActionResponse(val code: Int, val success: Boolean, val message: String)

/**
 * 考勤查询：一个学期。
 *
 * @property code 学期代码（如 `2026202701`），查询课程/考勤时的 `xq_code`。
 * @property name 学期名称（如「2026年秋季」）。
 * @property beginDate 开始日期（`yyyy-MM-dd`，上游缺失时为空串）。
 * @property endDate 结束日期（`yyyy-MM-dd`，上游缺失时为空串）。
 * @property current 是否为当前学期（上游 `yearStatus == "1"`）。
 */
@Serializable
data class AttendanceTermDto(
    val code: String,
    val name: String,
    val beginDate: String = "",
    val endDate: String = "",
    val current: Boolean = false,
)

/**
 * 考勤查询：一门课程。
 *
 * @property courseId 课程 ID，查询考勤明细时使用。
 * @property courseName 课程名称。
 * @property teacherName 教师姓名（可能为空）。
 */
@Serializable
data class AttendanceCourseDto(
    val courseId: String,
    val courseName: String,
    val teacherName: String = "",
)

/**
 * 考勤查询：一次课的签到明细。
 *
 * @property courseSchedId 排课 ID（`courseSchedId`）。
 * @property date 上课日期（`yyyy-MM-dd`，已归一化；无法解析时保留原值）。
 * @property startTime 开始时间（`HH:mm`，已归一化；缺失为空串）。
 * @property endTime 结束时间（`HH:mm`，已归一化；缺失为空串）。
 * @property signStatus 签到状态原始值：`1` 已签到、`0` 未签到，其他值原样保留由界面兜底展示。
 */
@Serializable
data class AttendanceRecordDto(
    val courseSchedId: String,
    val date: String,
    val startTime: String,
    val endTime: String,
    val signStatus: String,
)
