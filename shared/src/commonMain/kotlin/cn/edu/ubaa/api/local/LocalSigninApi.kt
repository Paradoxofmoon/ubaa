package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.ConnectionMode
import cn.edu.ubaa.api.ConnectionRuntime
import cn.edu.ubaa.api.SIGNIN_LOGIN_REDIRECT_LIMIT
import cn.edu.ubaa.api.SIGNIN_MY_CENTER_URL
import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.api.auth.userFacingMessageForCode
import cn.edu.ubaa.api.extractSigninLoginNameFromUrl
import cn.edu.ubaa.api.feature.SigninApiBackend
import cn.edu.ubaa.api.resolveSigninRedirectUrl
import cn.edu.ubaa.model.dto.AttendanceCourseDto
import cn.edu.ubaa.model.dto.AttendanceRecordDto
import cn.edu.ubaa.model.dto.AttendanceTermDto
import cn.edu.ubaa.model.dto.SigninActionResponse
import cn.edu.ubaa.model.dto.SigninClassDto
import cn.edu.ubaa.model.dto.SigninStatusResponse
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal class LocalSigninApiBackend : SigninApiBackend {
  private val json = Json { ignoreUnknownKeys = true }
  private val sessionMutex = Mutex()
  private val sessionCache = mutableMapOf<String, LocalSigninSession>()
  private var loginLastError: String? = null

  internal fun clearCache() {
    sessionCache.clear()
  }

  /** 兼容 iclass 返回的 STATUS/stuSignStatus 等字段可能为字符串或整数的情况。 */
  private fun jsonStringValue(element: JsonElement?, key: String): String? {
    val obj = element?.jsonObject ?: return null
    val prim = obj[key]?.jsonPrimitive ?: return null
    prim.contentOrNull?.let {
      return it
    }
    prim.intOrNull?.let {
      return it.toString()
    }
    prim.longOrNull?.let {
      return it.toString()
    }
    return null
  }

  private fun isStatusSuccess(jsonResponse: JsonObject): Boolean {
    val status = jsonStringValue(jsonResponse, "STATUS")
    return status == "0" || status == "200" || status == "success"
  }

  /**
   * 拉取今日签到课堂。
   *
   * 失败必须对调用方可见（返回 [Result.failure]，而不是伪装成"今日没有课"的空列表成功）：
   * - 未登录：沿用 [localUnauthenticatedApiException]；
   * - iclass 登录失败 / HTTP 非 200 / 网络异常 / 响应无法解析：失败；
   * - iclass 业务状态非成功（STATUS 既不是 0/200/success，也不是 2）：先作废会话并重新登录一次再重试， 仍失败则失败；
   * - STATUS=2 表示当前没有签到课程：按成功返回空列表；
   * - 取消异常（CancellationException）照常向上抛出，不伪装成失败结果。
   */
  override suspend fun getTodayClasses(): Result<SigninStatusResponse> {
    return getTodayClasses(allowRetry = true)
  }

  private suspend fun getTodayClasses(allowRetry: Boolean): Result<SigninStatusResponse> {
    val authSession =
        LocalAuthSessionStore.get() ?: return Result.failure(localUnauthenticatedApiException())
    val signinSession =
        try {
          currentSession(authSession.studentId())
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          null
        } ?: return retryTodayClassesOrFail(authSession, allowRetry)

    return try {
      fetchTodayClasses(authSession, signinSession, allowRetry)
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      retryTodayClassesOrFail(authSession, allowRetry)
    }
  }

  private suspend fun fetchTodayClasses(
      authSession: LocalAuthSession,
      signinSession: LocalSigninSession,
      allowRetry: Boolean,
  ): Result<SigninStatusResponse> {
    val response =
        LocalUpstreamClientProvider.shared().get(
            localUpstreamUrl(
                "https://iclass.buaa.edu.cn:8347/app/course/get_stu_course_sched.action"
            )
        ) {
          header("sessionId", signinSession.sessionId)
          parameter("id", signinSession.userId)
          parameter("dateStr", currentSigninDate())
        }
    if (response.status != HttpStatusCode.OK) {
      return retryTodayClassesOrFail(authSession, allowRetry)
    }

    val payload =
        try {
          json.parseToJsonElement(response.bodyAsText()).jsonObject
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          // 响应不是 JSON 对象（例如被网关/登录页拦截返回 HTML），失败可见并允许重新登录重试一次。
          return retryTodayClassesOrFail(authSession, allowRetry)
        }

    val status = jsonStringValue(payload, "STATUS")
    if (status == STATUS_NO_SIGNIN_CLASSES) {
      return Result.success(
          SigninStatusResponse(code = 200, message = "今日无签到课程", data = emptyList())
      )
    }
    if (isStatusSuccess(payload)) {
      return parseTodayClasses(payload) ?: retryTodayClassesOrFail(authSession, allowRetry)
    }
    if (status == null && payload["result"] is JsonArray) {
      // 个别网关/兼容响应不返回 STATUS，只返回 result 数组，保持兼容。
      return parseTodayClasses(payload) ?: retryTodayClassesOrFail(authSession, allowRetry)
    }
    return retryTodayClassesOrFail(authSession, allowRetry)
  }

  /** 解析签到课堂列表；结构不符合预期（result 既不是数组也不是 null）时返回 null 表示失败。 */
  private fun parseTodayClasses(payload: JsonObject): Result<SigninStatusResponse>? {
    val resultElement = payload["result"]
    val classes =
        when {
          resultElement == null || resultElement is JsonNull -> emptyList()
          resultElement !is JsonArray -> return null
          else ->
              resultElement.mapNotNull { element ->
                if (element is JsonObject) runCatching { mapSigninClass(element) }.getOrNull()
                else null
              }
        }
    return Result.success(SigninStatusResponse(code = 200, message = "获取成功", data = classes))
  }

  /** 失败收口：允许重试时作废 iclass 会话并重新登录一次，再重新拉取；重试仍失败（或不允许重试）则返回失败。 */
  private suspend fun retryTodayClassesOrFail(
      authSession: LocalAuthSession,
      allowRetry: Boolean,
  ): Result<SigninStatusResponse> {
    if (allowRetry) {
      invalidateSession(authSession.studentId())
      val refreshed =
          try {
            currentSession(authSession.studentId())
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            null
          }
      if (refreshed != null) {
        return getTodayClasses(allowRetry = false)
      }
    }
    return Result.failure(signinLoadFailedApiException())
  }

  /**
   * 扫码签到提交。`wecomOAuthCode` 必须是由企微 OAuth 授权链换到的 code（`get_sign_secret` 校验）。 没有企微环境拿不到它——因此该函数在普通
   * SSO 会话下会返回「需要企业微信授权」类失败。
   */
  override suspend fun performSignin(courseId: String): Result<SigninActionResponse> {
    return performSignin(courseId, null, allowRetry = true)
  }

  /** 带企微 OAuth code 的签到提交（由上层企微流程提供 code）。 */
  internal suspend fun performSigninWithCode(
      courseId: String,
      wecomOAuthCode: String,
  ): Result<SigninActionResponse> = performSignin(courseId, wecomOAuthCode, allowRetry = true)

  /**
   * 扫码签到提交（2026-12 起的签名协议，见 [IclassScanSignProtocol]）。
   *
   * 流程：企业微信 OAuth code → `get_sign_secret.action` → `taskid` + `signSecret` →
   * `HMAC-SHA256(signSecret, "JYDSIGN" + taskid + nonce + "stu_scan_sign")` → `POST
   * stu_scan_sign.action?courseSchedId=&timestamp=&id=&taskid=&nonce=&signature=`。
   *
   * 企微 OAuth code 是硬前置条件（服务端会向企微校验），没有企微环境时无法取得。
   */
  private suspend fun performSignin(
      courseId: String,
      wecomOAuthCode: String?,
      allowRetry: Boolean,
  ): Result<SigninActionResponse> {
    val authSession =
        LocalAuthSessionStore.get() ?: return Result.failure(localUnauthenticatedApiException())
    val signinSession =
        try {
          currentSession(authSession.studentId())
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {}
    if (signinSession == null) {
      val error = loginLastError ?: "iclass 登录失败"
      loginLastError = null
      return Result.success(SigninActionResponse(code = 400, success = false, message = error))
    }
    // 显式声明非空类型：Kotlin 在后续 try/lambda 内不保证 smart cast 仍生效（CI 曾报 Unresolved sessionId）。
    val session: LocalSigninSession = signinSession
    val sessionId = session.sessionId
    val signinUserId = session.userId

    return try {
      val timestamp =
          LocalUpstreamClientProvider.shared()
              .get(localSigninCheckinUrl("app/common/get_timestamp.action"))
              .bodyAsText()
              .let(json::parseToJsonElement)
              .jsonObject["timestamp"]
              ?.jsonPrimitive
              ?.content
      if (timestamp.isNullOrBlank()) {
        return Result.success(
            SigninActionResponse(code = 400, success = false, message = "获取服务器时间失败")
        )
      }

      // 0) 没有企微 OAuth code 时，签名材料换不到，直接给出可读的失败原因（不发送无效请求）。
      if (wecomOAuthCode.isNullOrBlank()) {
        return Result.success(
            SigninActionResponse(
                code = 400,
                success = false,
                message = "需要企业微信授权：请在智慧北航 App 或企业微信内打开 iClass 完成签到",
            )
        )
      }

      // 1) 换签名材料：get_sign_secret.action?code=<企微 oauth code>
      val secretResponse =
          LocalUpstreamClientProvider.shared().submitForm(
              url = localIclassAppUrl(IclassScanSignProtocol.SIGN_SECRET_PATH),
              formParameters = Parameters.build {},
          ) {
            header("sessionId", sessionId)
            header(HttpHeaders.Accept, "application/json")
            parameter("code", wecomOAuthCode)
          }
      val secretPayload =
          try {
            json.parseToJsonElement(secretResponse.bodyAsText()).jsonObject
          } catch (_: Exception) {
            JsonObject(emptyMap())
          }
      val taskid = jsonStringValue(secretPayload, "taskid")
      val signSecret = jsonStringValue(secretPayload, "signSecret")
      if (taskid.isNullOrBlank() || signSecret.isNullOrBlank()) {
        val raw = jsonStringValue(secretPayload, "ERRMSG") ?: "未能获取签到签名（需要企业微信授权）"
        return Result.success(
            SigninActionResponse(code = 400, success = false, message = sanitizeIclassError(raw))
        )
      }

      // 2) 计算签名 + 3) 提交
      val nonce = IclassScanSignProtocol.randomNonce()
      val signature = IclassScanSignProtocol.sign(signSecret, taskid, nonce)
      val response =
          LocalUpstreamClientProvider.shared().submitForm(
              url = localIclassAppUrl(IclassScanSignProtocol.SCAN_SIGN_PATH),
              formParameters = Parameters.build {},
          ) {
            header("sessionId", sessionId)
            parameter("courseSchedId", courseId)
            parameter("timestamp", timestamp)
            parameter("id", signinUserId)
            parameter("taskid", taskid)
            parameter("nonce", nonce)
            parameter("signature", signature)
          }
      val payload = json.parseToJsonElement(response.bodyAsText()).jsonObject
      val success =
          isStatusSuccess(payload) &&
              jsonStringValue(payload["result"]?.jsonObject, "stuSignStatus") == "1"
      val rawMessage = jsonStringValue(payload, "ERRMSG")
      if (!success) {
        if (allowRetry && rawMessage?.contains("登录") == true) {
          invalidateSession(authSession.studentId())
          val refreshed =
              try {
                currentSession(authSession.studentId())
              } catch (e: CancellationException) {
                throw e
              } catch (_: Exception) {}
          if (refreshed != null) return performSignin(courseId, wecomOAuthCode, allowRetry = false)
        }
      }
      Result.success(
          SigninActionResponse(
              code = if (success) 200 else 400,
              success = success,
              message = sanitizeLocalSigninMessage(success, rawMessage),
          )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      Result.success(SigninActionResponse(code = 400, success = false, message = "签到失败，请稍后重试"))
    }
  }

  // ===== 考勤查询（iClass 8347 App 接口，复用同一 iClass 业务会话） =====

  override suspend fun getAttendanceTerms(): Result<List<AttendanceTermDto>> =
      attendanceGet(
          url = "https://iclass.buaa.edu.cn:8347/app/course/get_base_school_year.action",
          configure = { session ->
            parameter("userId", session.userId)
            parameter("type", "2")
          },
      ) { payload ->
        parseAttendancePayload(payload) { parseAttendanceTermList(it) }
      }

  override suspend fun getAttendanceCourses(termCode: String): Result<List<AttendanceCourseDto>> =
      attendanceGet(
          url = "https://iclass.buaa.edu.cn:8347/app/choosecourse/get_myall_course.action",
          configure = { session ->
            parameter("user_type", "1")
            parameter("id", session.userId)
            parameter("xq_code", termCode)
          },
      ) { payload ->
        parseAttendancePayload(payload) { parseAttendanceCourseList(it) }
      }

  override suspend fun getAttendanceDetail(courseId: String): Result<List<AttendanceRecordDto>> =
      attendanceGet(
          url = "https://iclass.buaa.edu.cn:8347/app/my/get_my_course_sign_detail.action",
          configure = { session ->
            parameter("id", session.userId)
            parameter("courseId", courseId)
            // 该接口的参考实现把 sessionId 放在查询参数上；请求头也照常带一份，两种校验方式都兼容。
            parameter("sessionId", session.sessionId)
          },
      ) { payload ->
        parseAttendancePayload(payload) { parseAttendanceRecordList(it) }
      }

  /**
   * 考勤查询通用请求：复用签到模块的 iClass 业务会话（`sessionId` 请求头），失败语义与 [getTodayClasses] 一致： 未登录返回
   * unauthenticated；HTTP 非 200 / 非 JSON / 业务状态非成功时作废会话并重新登录一次后重试， 仍失败返回
   * [signinLoadFailedApiException]；`STATUS=2`（无数据）按空列表成功；取消异常透传。
   */
  private suspend fun <T> attendanceGet(
      url: String,
      allowRetry: Boolean = true,
      configure: HttpRequestBuilder.(LocalSigninSession) -> Unit,
      parse: (JsonObject) -> Result<T>,
  ): Result<T> {
    val authSession =
        LocalAuthSessionStore.get() ?: return Result.failure(localUnauthenticatedApiException())
    val signinSession =
        try {
          currentSession(authSession.studentId())
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          null
        }
    if (signinSession == null) {
      return retryAttendanceOrFail(authSession, url, allowRetry, configure, parse)
    }
    return try {
      val response =
          LocalUpstreamClientProvider.shared().get(localUpstreamUrl(url)) {
            header("sessionId", signinSession.sessionId)
            header(HttpHeaders.Accept, "application/json")
            this.configure(signinSession)
          }
      if (response.status != HttpStatusCode.OK) {
        return retryAttendanceOrFail(authSession, url, allowRetry, configure, parse)
      }
      val payload =
          try {
            json.parseToJsonElement(response.bodyAsText()).jsonObject
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            return retryAttendanceOrFail(authSession, url, allowRetry, configure, parse)
          }
      val status = jsonStringValue(payload, "STATUS")
      when {
        status == STATUS_NO_SIGNIN_CLASSES -> parse(JsonObject(emptyMap()))
        isStatusSuccess(payload) -> parse(payload)
        status == null && payload["result"] is JsonArray -> parse(payload)
        else -> retryAttendanceOrFail(authSession, url, allowRetry, configure, parse)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      retryAttendanceOrFail(authSession, url, allowRetry, configure, parse)
    }
  }

  private suspend fun <T> retryAttendanceOrFail(
      authSession: LocalAuthSession,
      url: String,
      allowRetry: Boolean,
      configure: HttpRequestBuilder.(LocalSigninSession) -> Unit,
      parse: (JsonObject) -> Result<T>,
  ): Result<T> {
    if (allowRetry) {
      invalidateSession(authSession.studentId())
      val refreshed =
          try {
            currentSession(authSession.studentId())
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            null
          }
      if (refreshed != null) {
        return attendanceGet(url, allowRetry = false, configure = configure, parse = parse)
      }
    }
    return Result.failure(signinLoadFailedApiException())
  }

  /**
   * 获取（必要时建立）某学生的 iclass 会话。
   *
   * 会话缓存与登录过程都在 [sessionMutex] 保护下：并发调用只会登录一次，后到者复用先到者写入的会话， 避免重复登录和缓存写入竞争。
   */
  private suspend fun currentSession(studentId: String): LocalSigninSession? =
      sessionMutex.withLock {
        sessionCache[studentId]?.let {
          return@withLock it
        }
        login()?.also { sessionCache[studentId] = it }
      }

  private suspend fun invalidateSession(studentId: String) {
    sessionMutex.withLock { sessionCache.remove(studentId) }
  }

  private suspend fun login(): LocalSigninSession? {
    loginLastError = null
    val loginName = resolveLoginName() ?: return null
    val response =
        LocalUpstreamClientProvider.shared().get(
            localUpstreamUrl("https://iclass.buaa.edu.cn:8347/app/user/login.action")
        ) {
          parameter("password", "")
          parameter("phone", loginName)
          parameter("userLevel", "1")
          parameter("verificationType", "2")
          parameter("verificationUrl", "")
        }
    if (response.status != HttpStatusCode.OK) {
      return null
    }

    val payload =
        try {
          json.parseToJsonElement(response.bodyAsText()).jsonObject
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          return null
        }
    if (!isStatusSuccess(payload)) {
      loginLastError = jsonStringValue(payload, "ERRMSG")?.takeIf { it.isNotBlank() } ?: "登录失败"
      return null
    }

    val result = payload["result"] as? JsonObject ?: return null
    val userId = jsonStringValue(result, "id")?.takeIf { it.isNotBlank() } ?: return null
    val sessionId = jsonStringValue(result, "sessionId")?.takeIf { it.isNotBlank() } ?: return null
    return LocalSigninSession(userId = userId, sessionId = sessionId)
  }

  private suspend fun resolveLoginName(): String? {
    val client = LocalUpstreamClientProvider.newNoRedirectClient()
    return try {
      // 参考 UBAANext：保持原始 URL 不变，仅在发请求时做 VPN 包装
      var rawUrl = SIGNIN_MY_CENTER_URL
      extractSigninLoginNameFromUrl(rawUrl)?.let {
        return it
      }
      repeat(SIGNIN_LOGIN_REDIRECT_LIMIT) {
        val response = client.get(localUpstreamUrl(rawUrl))
        val finalUrl = LocalWebVpnSupport.fromWebVpnUrl(response.call.request.url.toString())
        extractSigninLoginNameFromUrl(finalUrl)?.let {
          return it
        }

        val location =
            response.headers[HttpHeaders.Location]?.let(LocalWebVpnSupport::fromWebVpnUrl)
        location?.let {
          extractSigninLoginNameFromUrl(it)?.let { loginName ->
            return loginName
          }
        }
        if (response.status.value !in 300..399 || location.isNullOrBlank()) {
          return null
        }
        rawUrl = resolveSigninRedirectUrl(finalUrl, location) ?: return null
        extractSigninLoginNameFromUrl(rawUrl)?.let { loginName ->
          return loginName
        }
      }
      null
    } finally {
      client.close()
    }
  }
}

private data class LocalSigninSession(
    val userId: String,
    val sessionId: String,
)

/** iclass 查询今日课堂时的业务状态：2 表示当前没有签到课程（正常返回空列表）。 */
private const val STATUS_NO_SIGNIN_CLASSES = "2"

private fun signinLoadFailedApiException(): ApiCallException =
    ApiCallException(
        message = userFacingMessageForCode("signin_load_failed", HttpStatusCode.BadGateway),
        status = HttpStatusCode.BadGateway,
        code = "signin_load_failed",
    )

/**
 * iClass App 接口（`/app/...`）的地址：直连走 8346（与登录/考勤一致的 App 前端），WebVPN 走 8347 网关。
 *
 * 注意：两个出口的前缀后缀不同（直连 8346 不需要 /eschool），由 [localUpstreamUrl] 统一包装。
 */
private fun localIclassAppUrl(path: String): String =
    localUpstreamUrl(
        when (ConnectionRuntime.currentMode()) {
          ConnectionMode.WEBVPN -> "https://iclass.buaa.edu.cn:8347$path"
          else -> "https://iclass.buaa.edu.cn:8346$path"
        }
    )

private fun sanitizeIclassError(raw: String): String =
    when {
      "企业微信" in raw && "code" in raw -> "需要企业微信授权（企业微信 OAuth code）"
      "企业微信" in raw -> "企业微信授权失败，请在智慧北航/企业微信中重新打开"
      "用户不存在" in raw -> "签到账号不存在，请联系管理员"
      else -> raw
    }

// 8347（WebVPN/iclass https）的签到提交入口没有 /eschool 前缀，端口和路径需要一起选择。
private fun localSigninCheckinUrl(directPath: String, webVpnPath: String = directPath): String {
  val upstreamUrl =
      when (ConnectionRuntime.currentMode()) {
        ConnectionMode.WEBVPN -> "https://iclass.buaa.edu.cn:8347/$webVpnPath"
        else -> "http://iclass.buaa.edu.cn:8081/$directPath"
      }
  return localUpstreamUrl(upstreamUrl)
}

private fun mapSigninClass(element: JsonElement): SigninClassDto {
  val payload = element.jsonObject
  return SigninClassDto(
      courseId = payload["id"]?.jsonPrimitive?.content ?: "",
      courseName = payload["courseName"]?.jsonPrimitive?.content ?: "",
      classBeginTime = payload["classBeginTime"]?.jsonPrimitive?.content ?: "",
      classEndTime = payload["classEndTime"]?.jsonPrimitive?.content ?: "",
      signStatus = flexibleIntValue(payload, "signStatus"),
  )
}

/** 兼容字段可能为字符串或整数的情况，统一返回 Int。 */
private fun flexibleIntValue(obj: JsonObject, key: String): Int {
  val prim = obj[key]?.jsonPrimitive ?: return 0
  prim.intOrNull?.let {
    return it
  }
  prim.contentOrNull?.toIntOrNull()?.let {
    return it
  }
  return 0
}

private fun LocalAuthSession.studentId(): String = user.schoolid.ifBlank { username }

private fun currentSigninDate(): String {
  val date = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
  return buildString {
    append(date.year)
    append(date.month.ordinal.plus(1).toString().padStart(2, '0'))
    append(date.day.toString().padStart(2, '0'))
  }
}

internal fun sanitizeLocalSigninMessage(success: Boolean, rawMessage: String?): String {
  if (success) return rawMessage?.takeIf { it.isNotBlank() } ?: "签到成功"
  val message = rawMessage.orEmpty()
  return when {
    "已签到" in message -> "您今天已经签到过了"
    "未开始" in message -> "当前还未到签到时间"
    "不是上课时间" in message -> "当前不是上课时间，无法签到"
    "已结束" in message -> "本次签到已结束"
    "范围" in message -> "当前不在可签到范围内"
    "用户不存在" in message -> "签到账号不存在，请联系管理员"
    "课程" in message && "不存在" in message -> "未找到对应课程，请刷新后重试"
    else -> "签到失败，请稍后重试"
  }
}
