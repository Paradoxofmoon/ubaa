package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.model.dto.AttendanceCourseDto
import cn.edu.ubaa.model.dto.AttendanceRecordDto
import cn.edu.ubaa.model.dto.AttendanceTermDto
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 考勤查询（iClass 8347 App 接口）的响应解析与归一化。
 *
 * 协议来自对 8347 App 接口的实测与开源实现交叉核对：
 * - 学期：`GET app/course/get_base_school_year.action?userId=<uid>&type=2`（请求头 `sessionId`）
 * - 课程：`GET app/choosecourse/get_myall_course.action?user_type=1&id=<uid>&xq_code=<学期code>`（请求头
 *   `sessionId`）
 * - 明细：`GET app/my/get_my_course_sign_detail.action?id=<uid>&courseId=<courseId>`（请求头/查询参数
 *   `sessionId`）
 *
 * 上游字段可能是字符串或数字，日期/时间格式也不统一（如 `teachTime=20261218`、`classBeginTime=18:50:00` 或带日期前缀）， 因此在
 * [mapAttendanceRecord] 里统一归一化为 `yyyy-MM-dd` / `HH:mm`，界面不再各自处理脏格式。
 */

/** 把已通过 `STATUS` 校验的响应体收敛成列表结果；`result` 结构不符合预期时返回可见的失败。 */
internal fun <T> parseAttendancePayload(
    payload: JsonObject,
    parseList: (JsonObject) -> List<T>?,
): Result<List<T>> {
  val list = parseList(payload) ?: return Result.failure(attendanceParseFailedException())
  return Result.success(list)
}

internal fun attendanceParseFailedException(): ApiCallException =
    ApiCallException(
        message = "考勤数据解析失败，请稍后重试",
        status = HttpStatusCode.BadGateway,
        code = "attendance_parse_failed",
    )

/** 解析学期列表；`null` 表示 `result` 结构不符合预期（既不是数组也不是空）。 */
internal fun parseAttendanceTermList(payload: JsonObject): List<AttendanceTermDto>? {
  val result = payload["result"]
  if (result == null || result is JsonNull) return emptyList()
  if (result !is JsonArray) return null
  return result.mapNotNull { element -> (element as? JsonObject)?.let(::mapAttendanceTerm) }
}

/** 解析课程列表；`null` 表示 `result` 结构不符合预期。 */
internal fun parseAttendanceCourseList(payload: JsonObject): List<AttendanceCourseDto>? {
  val result = payload["result"]
  if (result == null || result is JsonNull) return emptyList()
  if (result !is JsonArray) return null
  // 上游偶尔会给同一门课返回多条（平行班等），按 courseId 去重，避免列表 key 重复。
  return result
      .mapNotNull { element -> (element as? JsonObject)?.let(::mapAttendanceCourse) }
      .distinctBy { it.courseId }
}

/** 解析考勤明细；`null` 表示 `result` 结构不符合预期。 */
internal fun parseAttendanceRecordList(payload: JsonObject): List<AttendanceRecordDto>? {
  val result = payload["result"]
  if (result == null || result is JsonNull) return emptyList()
  if (result !is JsonArray) return null
  return result.mapNotNull { element -> (element as? JsonObject)?.let(::mapAttendanceRecord) }
}

internal fun mapAttendanceTerm(obj: JsonObject): AttendanceTermDto? {
  val code = attendanceString(obj, "code", "xq_code", "xqCode")
  if (code.isEmpty()) return null
  val flag = attendanceString(obj, "yearStatus", "year_status", "isCurrent", "current")
  return AttendanceTermDto(
      code = code,
      name = attendanceString(obj, "name", "xq_name", "xqName").ifEmpty { code },
      beginDate = normalizeAttendanceDate(attendanceString(obj, "beginDate", "begin_date")),
      endDate = normalizeAttendanceDate(attendanceString(obj, "endDate", "end_date")),
      current = flag == "1" || flag.equals("true", ignoreCase = true),
  )
}

internal fun mapAttendanceCourse(obj: JsonObject): AttendanceCourseDto? {
  val id = attendanceString(obj, "course_id", "courseId")
  if (id.isEmpty()) return null
  return AttendanceCourseDto(
      courseId = id,
      courseName = attendanceString(obj, "course_name", "courseName").ifEmpty { "未知课程" },
      teacherName = attendanceString(obj, "teacher_name", "teacherName", "teacher"),
  )
}

internal fun mapAttendanceRecord(obj: JsonObject): AttendanceRecordDto? {
  val schedId =
      attendanceString(obj, "courseSchedId", "course_sched_id", "courseSchedID", "schedId")
  val rawDate = attendanceString(obj, "teachTime", "teach_time", "classDate", "date")
  val rawStart = attendanceString(obj, "classBeginTime", "class_begin_time", "startTime")
  val rawEnd = attendanceString(obj, "classEndTime", "class_end_time", "endTime")
  val status = attendanceString(obj, "signStatus", "sign_status")
  if (schedId.isEmpty() && rawDate.isEmpty() && rawStart.isEmpty()) return null
  return AttendanceRecordDto(
      courseSchedId = schedId,
      date = normalizeAttendanceDate(rawDate.ifEmpty { rawStart }),
      startTime = normalizeAttendanceTime(rawStart),
      endTime = normalizeAttendanceTime(rawEnd),
      signStatus = status,
  )
}

/** 取对象里第一个非空原始值（字符串/数字都可）；`JsonNull` 视为缺失。 */
private fun attendanceString(obj: JsonObject, vararg keys: String): String {
  for (key in keys) {
    val prim = obj[key] as? JsonPrimitive ?: continue
    val value = prim.contentOrNull?.trim().orEmpty()
    if (value.isNotEmpty()) return value
  }
  return ""
}

/** 归一化日期为 `yyyy-MM-dd`：支持 `2026-12-18`、`20261218`、`2026/12/18`、带时间的字符串。无法识别时保留原值。 */
internal fun normalizeAttendanceDate(raw: String): String {
  val trimmed = raw.trim()
  if (trimmed.isEmpty()) return ""
  val digits = trimmed.filter { it.isDigit() }
  if (digits.length >= 8) {
    return "${digits.substring(0, 4)}-${digits.substring(4, 6)}-${digits.substring(6, 8)}"
  }
  val parts = trimmed.substringBefore(' ').split('-', '/', '.')
  if (parts.size == 3) {
    val year = parts[0].trim().toIntOrNull()
    val month = parts[1].trim().toIntOrNull()
    val day = parts[2].trim().toIntOrNull()
    if (
        year != null &&
            month != null &&
            day != null &&
            year in 1900..3000 &&
            month in 1..12 &&
            day in 1..31
    ) {
      return "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
    }
  }
  return trimmed
}

/** 归一化时间为 `HH:mm`：支持 `18:50`、`18:50:00`、`9:5`、`2026-12-18 18:50:00`。无法识别时保留原值。 */
internal fun normalizeAttendanceTime(raw: String): String {
  val trimmed = raw.trim()
  if (trimmed.isEmpty()) return ""
  val timePart = trimmed.substringAfterLast(' ').trim()
  val parts = timePart.split(':')
  if (parts.size >= 2) {
    val hour = parts[0].trim().toIntOrNull()
    val minute = parts[1].trim().toIntOrNull()
    if (hour != null && minute != null && hour in 0..23 && minute in 0..59) {
      return "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"
    }
  }
  return timePart
}
