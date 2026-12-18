package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.auth.ApiCallException
import cn.edu.ubaa.api.auth.toUserFacingApiException
import cn.edu.ubaa.api.auth.userFacingMessageForCode
import cn.edu.ubaa.api.feature.CgyyApiBackend
import cn.edu.ubaa.api.network.platformLog
import cn.edu.ubaa.api.network.redactUrlsInLogText
import cn.edu.ubaa.model.dto.CgyyBuddyDto
import cn.edu.ubaa.model.dto.CgyyBuddyListResponse
import cn.edu.ubaa.model.dto.CgyyClickWordCaptchaDto
import cn.edu.ubaa.model.dto.CgyyClickWordCheckResult
import cn.edu.ubaa.model.dto.CgyyDayInfoResponse
import cn.edu.ubaa.model.dto.CgyyEntryCodeView
import cn.edu.ubaa.model.dto.CgyyEntryOrderView
import cn.edu.ubaa.model.dto.CgyyLockCodeResponse
import cn.edu.ubaa.model.dto.CgyyOrderDto
import cn.edu.ubaa.model.dto.CgyyOrderPayResult
import cn.edu.ubaa.model.dto.CgyyOrdersPageResponse
import cn.edu.ubaa.model.dto.CgyyPurposeTypeDto
import cn.edu.ubaa.model.dto.CgyyReservationSubmitRequest
import cn.edu.ubaa.model.dto.CgyyReservationSubmitResponse
import cn.edu.ubaa.model.dto.CgyySlotStatusDto
import cn.edu.ubaa.model.dto.CgyySpaceAvailabilityDto
import cn.edu.ubaa.model.dto.CgyySportOrderSubmitRequest
import cn.edu.ubaa.model.dto.CgyySportOrderSubmitResponse
import cn.edu.ubaa.model.dto.CgyyTimeSlotDto
import cn.edu.ubaa.model.dto.CgyyVenueSiteDto
import io.ktor.client.request.get
import io.ktor.client.request.request
import io.ktor.http.HttpStatusCode
import kotlin.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal class LocalCgyyApiBackend(
    private val captchaSolver: LocalCgyyCaptchaSolver = DefaultLocalCgyyCaptchaSolver(),
    private val sportVenue: Boolean = false,
) : CgyyApiBackend {
  private val json = Json { ignoreUnknownKeys = true }
  private val clientMutex = Mutex()
  private val clientCache = mutableMapOf<String, LocalCgyyClient>()

  private val venueLabel = if (sportVenue) "运动场地" else "研讨室"
  private val reservationRoleId: Int? = if (sportVenue) null else 3
  private val baseUrl =
      if (sportVenue) LocalCgyyClient.SPORT_BASE_URL else LocalCgyyClient.DEFAULT_BASE_URL
  private val ssoCookieName =
      if (sportVenue) LocalCgyyClient.SPORT_SSO_COOKIE_NAME
      else LocalCgyyClient.DEFAULT_SSO_COOKIE_NAME
  private val referrerUrl =
      if (sportVenue) LocalCgyyClient.SPORT_REFERRER_URL else LocalCgyyClient.DEFAULT_REFERRER_URL

  internal fun clearCache() {
    clientCache.clear()
  }

  override suspend fun getVenueSites(): Result<List<CgyyVenueSiteDto>> =
      execute("${venueLabel}场地列表加载失败，请稍后重试") { _, client ->
        client.getVenueSites().map { mapVenueSite(it.jsonObject) }
      }

  override suspend fun getPurposeTypes(): Result<List<CgyyPurposeTypeDto>> =
      execute("${venueLabel}活动类型加载失败，请稍后重试") { _, client ->
        if (sportVenue) {
          // 运动场体育分类：网页同款 code_keys sport_type 字典（羽毛球/乒乓球/游泳/台球等）
          val dynamic =
              runCatching { parseSportPurposeTypes(client.getSportPurposeTypesRaw()) }.getOrNull()
          dynamic?.takeIf { it.isNotEmpty() } ?: fallbackSportPurposeTypes()
        } else {
          val dynamic = runCatching { parsePurposeTypes(client.getPurposeTypesRaw()) }.getOrNull()
          dynamic?.takeIf { it.isNotEmpty() } ?: fallbackPurposeTypes()
        }
      }

  override suspend fun getDayInfo(
      venueSiteId: Int,
      date: String,
  ): Result<CgyyDayInfoResponse> =
      execute("${venueLabel}可预约信息加载失败，请稍后重试") { _, client ->
        mapDayInfo(
            venueSiteId = venueSiteId,
            reservationDate = date,
            raw = client.getReservationDayInfo(date, venueSiteId),
        )
      }

  override suspend fun submitReservation(
      request: CgyyReservationSubmitRequest
  ): Result<CgyyReservationSubmitResponse> =
      execute("${venueLabel}预约提交失败，请稍后重试") { _, client ->
        validateRequest(request)

        val dayInfo = getDayInfo(request.venueSiteId, request.reservationDate).getOrThrow()
        val reservationToken =
            dayInfo.reservationToken
                ?: throw LocalCgyyApiException(
                    "预约上下文 token 缺失，请刷新后重试",
                    "reservation_token_missing",
                    HttpStatusCode.BadRequest,
                )
        val selectedSpaceId = request.selections.first().spaceId
        val selectedSpace =
            dayInfo.spaces.firstOrNull { it.spaceId == selectedSpaceId }
                ?: throw LocalCgyyApiException(
                    "所选房间不存在或已失效",
                    "reservation_invalid",
                    HttpStatusCode.BadRequest,
                )
        if (request.selections.any { it.spaceId != selectedSpaceId }) {
          throw LocalCgyyApiException(
              "同次预约只能选择同一房间的时段",
              "reservation_invalid",
              HttpStatusCode.BadRequest,
          )
        }

        request.selections.forEach { selection ->
          val slot =
              selectedSpace.slots.firstOrNull { it.timeId == selection.timeId }
                  ?: throw LocalCgyyApiException(
                      "所选时段不存在或已失效",
                      "reservation_invalid",
                      HttpStatusCode.BadRequest,
                  )
          if (!slot.isReservable) {
            throw LocalCgyyApiException(
                "所选时段已不可预约，请刷新后重试",
                "reservation_invalid",
                HttpStatusCode.BadRequest,
            )
          }
        }

        val reservationOrderJson = json.encodeToString(request.selections)
        client.createReservationOrder(
            venueSiteId = request.venueSiteId,
            reservationDate = request.reservationDate,
            weekStartDate = request.reservationDate,
            reservationOrderJson = reservationOrderJson,
            token = reservationToken,
        )

        var lastCaptchaError: Exception? = null
        repeat(3) { attempt ->
          try {
            val challenge = client.getCaptcha()
            val solved = captchaSolver.solve(challenge)
            client.verifyCaptcha(solved.pointJson, challenge.token)
            val submitResponse =
                client.submitReservationOrder(
                    venueSiteId = request.venueSiteId,
                    reservationDate = request.reservationDate,
                    reservationOrderJson = reservationOrderJson,
                    weekStartDate = request.reservationDate,
                    phone = request.phone.trim(),
                    theme = request.theme.trim(),
                    purposeType = request.purposeType,
                    joinerNum = request.joinerNum,
                    activityContent = request.activityContent.trim(),
                    joiners = request.joiners.trim(),
                    captchaVerification = solved.captchaVerification,
                    token = reservationToken,
                    isPhilosophySocialSciences = if (request.isPhilosophySocialSciences) 1 else 0,
                    isOffSchoolJoiner = if (request.isOffSchoolJoiner) 1 else 0,
                )
            val order =
                submitResponse.data?.jsonObject?.get("orderInfo")?.jsonObject?.let(::mapOrder)
            return@execute CgyyReservationSubmitResponse(
                success = true,
                message = submitResponse.message.ifBlank { "预约成功" },
                order = order,
            )
          } catch (error: Exception) {
            lastCaptchaError = error
            if (attempt == 2) {
              throw LocalCgyyApiException(
                  error.message ?: "验证码识别失败，请稍后重试",
                  "captcha_error",
                  HttpStatusCode.BadGateway,
              )
            }
          }
        }

        error("unreachable")
      }

  override suspend fun getMyOrders(page: Int, size: Int): Result<CgyyOrdersPageResponse> =
      execute("${venueLabel}预约列表加载失败，请稍后重试") { _, client ->
        val data = client.getMineOrders(page, size)
        CgyyOrdersPageResponse(
            content = data["content"]?.jsonArray?.map { mapOrder(it.jsonObject) } ?: emptyList(),
            totalElements = data["totalElements"]?.jsonPrimitive?.intOrNull ?: 0,
            totalPages = data["totalPages"]?.jsonPrimitive?.intOrNull ?: 0,
            size = data["size"]?.jsonPrimitive?.intOrNull ?: size,
            number = data["number"]?.jsonPrimitive?.intOrNull ?: page,
        )
      }

  override suspend fun getOrderDetail(orderId: Int): Result<CgyyOrderDto> =
      execute("${venueLabel}预约详情加载失败，请稍后重试") { _, client ->
        mapOrder(client.getOrderDetail(orderId))
      }

  override suspend fun cancelOrder(orderId: Int): Result<CgyyReservationSubmitResponse> =
      execute("${venueLabel}预约取消失败，请稍后重试") { _, client ->
        val response = client.cancelOrder(orderId)
        CgyyReservationSubmitResponse(
            success = true,
            message = response.message.ifBlank { "取消成功" },
            order = null,
        )
      }

  override suspend fun cancelSportOrder(tradeNo: String): Result<CgyyReservationSubmitResponse> {
    if (!sportVenue) {
      return Result.failure(UnsupportedOperationException("cancelSportOrder 仅支持运动场"))
    }
    return execute("${venueLabel}订单取消失败，请稍后重试") { _, client ->
      val response = client.cancelSportOrder(tradeNo)
      CgyyReservationSubmitResponse(
          success = true,
          message = response.message.ifBlank { "取消成功" },
          order = null,
      )
    }
  }

  override suspend fun getLockCode(): Result<CgyyLockCodeResponse> =
      execute("${venueLabel}门锁密码加载失败，请稍后重试") { _, client ->
        CgyyLockCodeResponse(rawData = client.getLockCode())
      }

  /** 运动场点选验证码（clickWord）：图片背景 + 待点字列表。 */
  override suspend fun getClickWordCaptcha(): Result<CgyyClickWordCaptchaDto> =
      execute("${venueLabel}验证码获取失败，请稍后重试") { _, client -> client.getClickWordCaptcha() }

  /** 运动场点选验证码校验：成功返回 token（captchaVerification 由调用方用 secretKey 自算）。 */
  override suspend fun checkClickWordCaptcha(
      pointJson: String,
      token: String,
  ): Result<CgyyClickWordCheckResult> =
      execute("${venueLabel}验证码校验失败，请稍后重试") { _, client ->
        val resolvedToken = client.checkClickWordCaptcha(pointJson, token)
        CgyyClickWordCheckResult(captchaVerification = "", captchaToken = resolvedToken)
      }

  /** 运动场下单（venue-server order/submit，含 orderPin/验证码/订单金额等）。 */
  override suspend fun submitSportOrder(
      request: CgyySportOrderSubmitRequest
  ): Result<CgyySportOrderSubmitResponse> =
      execute("${venueLabel}预约提交失败，请稍后重试") { _, client ->
        val envelope = client.submitSportOrder(request)
        // 服务端静默拒绝（反机器人/参数校验失败）时返回 code==200 但 data==null（JsonNull），需容错
        val data = if (envelope.data is JsonNull) null else envelope.data?.jsonObject
        // venue-server 业务失败走非 200，由 requestJson 抛异常；此处 code==200。
        // 成功 = data 含 id/tradeNo（实抓结构），或同验证码协议的 data.repCode=="0000"；
        // 若 code==200 但业务失败（data.success=false / repCode!=0000 / 无订单字段 / data==null），如实上报失败。
        val repCode = data?.get("repCode")?.jsonPrimitive?.contentOrNull
        val innerMsg = data?.get("repMsg")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val hasOrder = data?.get("id") != null || data?.get("tradeNo") != null
        val response =
            CgyySportOrderSubmitResponse(
                success = hasOrder || repCode == "0000",
                message =
                    innerMsg
                        ?: if (data == null) {
                          "预约被系统拒绝（未返回订单信息）"
                        } else {
                          envelope.message.takeIf { it.isNotBlank() }
                        },
                orderId = data?.get("id")?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
                tradeNo = data?.get("tradeNo")?.jsonPrimitive?.contentOrNull,
            )
        if (!response.success) {
          // 诊断：code==200 但业务失败（如"该时段已被预约"藏在 repMsg）时打印原始响应。
          // 走 platformLog：debug 可见，release（platformLogEnabled=false）不再输出。
          platformLog(
              "GRAB",
              "UBAA_GRAB submit business-fail repCode=$repCode innerMsg=$innerMsg envelopeMsg=${envelope.message} raw=${envelope.raw}",
          )
        }
        response
      }

  override suspend fun getBuddies(page: Int, size: Int): Result<CgyyBuddyListResponse> =
      execute("${venueLabel}同伴列表加载失败，请稍后重试") { _, client ->
        mapBuddyList(client.getBuddies(page, size))
      }

  override suspend fun addBuddy(
      userUid: String,
      buddyType: Int,
  ): Result<CgyyBuddyListResponse> =
      execute("${venueLabel}同伴添加失败，请稍后重试") { _, client ->
        client.addBuddy(userUid, buddyType)
        mapBuddyList(client.getBuddies(0, 20))
      }

  override suspend fun deleteBuddy(buddyId: Int): Result<CgyyBuddyListResponse> =
      execute("${venueLabel}同伴删除失败，请稍后重试") { _, client ->
        client.deleteBuddy(buddyId)
        mapBuddyList(client.getBuddies(0, 20))
      }

  override suspend fun paySportOrder(
      tradeNo: String,
      payType: Int,
  ): Result<CgyyOrderPayResult> =
      execute("${venueLabel}支付发起失败，请稍后重试") { _, client ->
        mapPayResult(client.paySportOrder(tradeNo, payType))
      }

  override suspend fun getVenueEntryCode(): Result<CgyyEntryCodeView> =
      execute("${venueLabel}预约码获取失败，请稍后重试") { _, client ->
        mapEntryCode(client.getVenueEntryCode())
      }

  private suspend fun currentClient(username: String): LocalCgyyClient =
      clientMutex.withLock {
        clientCache.getOrPut(username) {
          LocalCgyyClient(
              username = username,
              baseUrl = baseUrl,
              ssoCookieName = ssoCookieName,
              referrerUrl = referrerUrl,
              venueLabel = venueLabel,
              reservationRoleId = reservationRoleId,
              sportVenue = sportVenue,
          )
        }
      }

  private suspend fun <T> execute(
      defaultMessage: String,
      block: suspend (String, LocalCgyyClient) -> T,
  ): Result<T> {
    val session =
        LocalAuthSessionStore.get() ?: return Result.failure(localUnauthenticatedApiException())
    val username = session.user.schoolid.ifBlank { session.username }
    if (username.isBlank()) return Result.failure(localUnauthenticatedApiException())
    return try {
      Result.success(block(username, currentClient(username)))
    } catch (error: Exception) {
      if (defaultMessage.contains("预约提交") || defaultMessage.contains("预约码")) {
        // 诊断：下单/预约码失败异常类型（网络/IO/非JSON 等），说明为何兜底文案。
        // 异常 message 可能内嵌带 query 的 URL，先脱敏；并走 platformLog 以便 release 关闭输出。
        platformLog(
            "GRAB",
            "UBAA_GRAB ${if (defaultMessage.contains("预约码")) "entrycode" else "submit"} " +
                "exception ${error::class.simpleName}: " +
                redactUrlsInLogText(error.message.orEmpty()).take(200),
        )
      }
      Result.failure(mapFailure(error, defaultMessage))
    }
  }

  private suspend fun mapFailure(error: Exception, defaultMessage: String): Exception =
      when (error) {
        is LocalCgyyApiException ->
            if (error.code == "unauthenticated") {
              resolveLocalBusinessAuthenticationFailure("cgyy_error")
            } else {
              // 运动场（venue-server）失败应显示"场馆预约"文案，而不是研讨室文案
              val mappedCode =
                  if (sportVenue && error.code == "cgyy_error") "cgyy_venue_error" else error.code
              val mapped = userFacingMessageForCode(mappedCode, error.status)
              // 优先展示服务器原始报错（如"该时段已被预约"），仅当无有效原始消息时才用通用文案
              val raw = error.message?.takeIf { it.isNotBlank() && !it.startsWith(venueLabel) }
              ApiCallException(
                  message = raw ?: mapped,
                  status = error.status,
                  code = error.code,
              )
            }
        is ApiCallException -> error
        else -> error.toUserFacingApiException(defaultMessage)
      }

  private fun validateRequest(request: CgyyReservationSubmitRequest) {
    if (request.selections.isEmpty()) {
      throw LocalCgyyApiException("请至少选择一个时段", "invalid_request", HttpStatusCode.BadRequest)
    }
    if (request.phone.isBlank()) {
      throw LocalCgyyApiException("请填写联系电话", "invalid_request", HttpStatusCode.BadRequest)
    }
    // 运动场订场无需活动主题/内容/参与人数等审批字段
    if (sportVenue) return
    if (request.theme.isBlank()) {
      throw LocalCgyyApiException("请填写活动主题", "invalid_request", HttpStatusCode.BadRequest)
    }
    if (request.joinerNum <= 0) {
      throw LocalCgyyApiException("参与人数必须大于 0", "invalid_request", HttpStatusCode.BadRequest)
    }
    if (request.activityContent.isBlank()) {
      throw LocalCgyyApiException("请填写活动内容", "invalid_request", HttpStatusCode.BadRequest)
    }
    if (request.joiners.isBlank()) {
      throw LocalCgyyApiException("请填写参与人说明", "invalid_request", HttpStatusCode.BadRequest)
    }
  }

  private fun mapVenueSite(raw: JsonObject): CgyyVenueSiteDto =
      CgyyVenueSiteDto(
          id = raw["id"]?.jsonPrimitive?.intOrNull ?: 0,
          siteName = raw.string("siteName"),
          venueName = raw.string("venueName"),
          campusName = raw.string("campusName"),
          seatCount = raw["seatCount"]?.jsonPrimitive?.intOrNull,
          reservationSpaceCount = raw["reservationSpaceCount"]?.jsonPrimitive?.intOrNull,
          siteTelephone = raw["siteTelephone"]?.jsonPrimitive?.contentOrNull,
          openStartDate = raw["openStartDate"]?.jsonPrimitive?.contentOrNull,
          openEndDate = raw["openEndDate"]?.jsonPrimitive?.contentOrNull,
          isSupportReservation = raw["isSupportReservation"]?.jsonPrimitive?.booleanOrNull,
          venueTypeStr = raw["venueTypeStr"]?.jsonPrimitive?.contentOrNull,
          sportType = raw["sportType"]?.jsonPrimitive?.intOrNull,
      )

  private fun mapBuddyList(data: JsonElement?): CgyyBuddyListResponse {
    val obj = data?.jsonObject ?: return CgyyBuddyListResponse()
    val content =
        (obj["content"] as? JsonArray).orEmpty().mapNotNull { element ->
          (element as? JsonObject)?.let(::mapBuddy)
        }
    return CgyyBuddyListResponse(
        content = content,
        totalElements = obj["totalElements"]?.jsonPrimitive?.intOrNull ?: content.size,
    )
  }

  private fun mapBuddy(raw: JsonObject): CgyyBuddyDto =
      CgyyBuddyDto(
          id = raw["id"]?.jsonPrimitive?.intOrNull ?: 0,
          userUid = raw["userUid"]?.jsonPrimitive?.contentOrNull,
          name = raw["name"]?.jsonPrimitive?.contentOrNull,
          userPhone = raw["userPhone"]?.jsonPrimitive?.contentOrNull,
          buddyType = raw["buddyType"]?.jsonPrimitive?.intOrNull,
          userId = raw["userId"]?.jsonPrimitive?.intOrNull,
          userRoleId = raw["userRoleId"]?.jsonPrimitive?.intOrNull,
          gmtCreate = raw["gmtCreate"]?.jsonPrimitive?.contentOrNull,
          nameInitial = raw["nameInitial"]?.jsonPrimitive?.contentOrNull,
      )

  private fun mapPayResult(data: JsonElement?): CgyyOrderPayResult {
    val obj = data?.jsonObject ?: return CgyyOrderPayResult()
    return CgyyOrderPayResult(
        tradeNo = obj["tradeNo"]?.jsonPrimitive?.contentOrNull,
        payCode = obj["payCode"]?.jsonPrimitive?.contentOrNull,
        schoolPayUrl = obj["schoolPayUrl"]?.jsonPrimitive?.contentOrNull,
        payUrl = obj["payUrl"]?.jsonPrimitive?.contentOrNull,
        scanTip = obj["scanTip"]?.jsonPrimitive?.contentOrNull,
        payFee = obj["payFee"]?.jsonPrimitive?.doubleOrNull,
        payType = obj["payType"]?.jsonPrimitive?.intOrNull,
        remainSecond = obj["remainSecond"]?.jsonPrimitive?.intOrNull,
    )
  }

  private fun mapEntryCode(data: JsonElement?): CgyyEntryCodeView {
    val obj = data?.jsonObject ?: return CgyyEntryCodeView()
    // 注意：服务端对缺省字段返回 JSON null（JsonNull），不能用 ?.jsonPrimitive/.jsonObject（会抛异常）
    fun text(key: String): String? = (obj[key] as? JsonPrimitive)?.contentOrNull
    fun bool(key: String): Boolean {
      val primitive = obj[key] as? JsonPrimitive ?: return false
      // 服务端 isDynamicCode 发整数 1（不是 "true"），booleanOrNull 只认 true/false
      return primitive.booleanOrNull ?: (primitive.contentOrNull == "1")
    }
    val orderView = obj["orderView"] as? JsonObject
    return CgyyEntryCodeView(
        qrCode = text("qrCode")?.takeIf { it.isNotBlank() && it != "null" },
        isDynamicCode = bool("isDynamicCode"),
        dueDate = text("dueDate"),
        currDate = text("currDate"),
        orderView =
            if (orderView != null) {
              CgyyEntryOrderView(
                  campusName = (orderView["campusName"] as? JsonPrimitive)?.contentOrNull,
                  venueName = (orderView["venueName"] as? JsonPrimitive)?.contentOrNull,
                  siteName = (orderView["siteName"] as? JsonPrimitive)?.contentOrNull,
                  reservationDate = (orderView["reservationDate"] as? JsonPrimitive)?.contentOrNull,
                  reservationDateDetail =
                      (orderView["reservationDateDetail"] as? JsonPrimitive)?.contentOrNull,
                  orderName = (orderView["orderName"] as? JsonPrimitive)?.contentOrNull,
              )
            } else {
              null
            },
    )
  }

  private fun mapDayInfo(
      venueSiteId: Int,
      reservationDate: String,
      raw: JsonObject,
  ): CgyyDayInfoResponse {
    val timeSlots =
        (raw["spaceTimeInfo"] as? JsonArray)?.mapNotNull { element ->
          val slot = element as? JsonObject ?: return@mapNotNull null
          val id = slot["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
          val begin = slot["beginTime"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
          val end = slot["endTime"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
          CgyyTimeSlotDto(id = id, beginTime = begin, endTime = end, label = "$begin-$end")
        } ?: emptyList()
    val timeSlotIds = timeSlots.map { it.id }.toSet()
    val reservationDateSpaceInfo = raw["reservationDateSpaceInfo"] as? JsonObject
    val dateKey =
        when {
          reservationDateSpaceInfo?.containsKey(reservationDate) == true -> reservationDate
          else -> reservationDateSpaceInfo?.keys?.firstOrNull() ?: reservationDate
        }
    val spaces =
        (reservationDateSpaceInfo?.get(dateKey) as? JsonArray)
            ?.mapNotNull { element ->
              val space = element as? JsonObject ?: return@mapNotNull null
              CgyySpaceAvailabilityDto(
                  spaceId = space["id"]?.jsonPrimitive?.intOrNull ?: 0,
                  spaceName = space.string("spaceName"),
                  venueSiteId = space["venueSiteId"]?.jsonPrimitive?.intOrNull ?: venueSiteId,
                  venueSpaceGroupId = space["venueSpaceGroupId"]?.jsonPrimitive?.intOrNull,
                  slots =
                      timeSlots.mapNotNull { slot ->
                        val rawSlot =
                            space[slot.id.toString()] as? JsonObject ?: return@mapNotNull null
                        mapSlot(slot.id, rawSlot)
                      },
              )
            }
            ?.sortedBy { it.spaceName } ?: emptyList()
    return CgyyDayInfoResponse(
        venueSiteId = venueSiteId,
        reservationDate = dateKey,
        availableDates = mapAvailableDates(raw, localCgyyTodayString()),
        timeSlots = timeSlots,
        spaces =
            spaces.map { space ->
              space.copy(
                  slots = space.slots.filter { it.timeId in timeSlotIds }.sortedBy { it.timeId }
              )
            },
        reservationToken = raw["token"]?.jsonPrimitive?.contentOrNull,
        reservationTotalNum = raw["reservationTotalNum"]?.jsonPrimitive?.intOrNull,
        orderParamViewPhone =
            (raw["orderParamView"] as? JsonObject)?.get("phone")?.jsonPrimitive?.contentOrNull,
    )
  }

  /** 日期列表：优先按 advanceReservationDays（网页端 3 天即 当天+advance）生成；否则退回原生列表字段。 */
  private fun mapAvailableDates(raw: JsonObject, baseDate: String): List<String> =
      runCatching {
            val advance = raw["advanceReservationDays"]?.jsonPrimitive?.intOrNull ?: 0
            if (advance > 0 && baseDate.isNotBlank()) {
              val start = LocalDate.parse(baseDate)
              (0 until advance).map { start.plus(it, DateTimeUnit.DAY).toString() }
            } else {
              raw["ableReservationDateList"]?.jsonArray?.toStringList()
                  ?: raw["reservationDateList"]?.jsonArray?.toStringList().orEmpty()
            }
          }
          .getOrElse {
            raw["ableReservationDateList"]?.jsonArray?.toStringList()
                ?: raw["reservationDateList"]?.jsonArray?.toStringList().orEmpty()
          }

  private fun mapSlot(timeId: Int, raw: JsonObject): CgyySlotStatusDto {
    val reservationStatus = raw["reservationStatus"]?.jsonPrimitive?.intOrNull ?: 0
    val tradeNo = raw["tradeNo"]?.jsonPrimitive?.contentOrNull
    val orderId = raw["orderId"]?.jsonPrimitive?.intOrNull
    val takeUp = raw["takeUp"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
    return CgyySlotStatusDto(
        timeId = timeId,
        reservationStatus = reservationStatus,
        isReservable =
            reservationStatus == 1 && tradeNo == null && orderId == null && takeUp != true,
        startDate = raw["startDate"]?.jsonPrimitive?.contentOrNull,
        endDate = raw["endDate"]?.jsonPrimitive?.contentOrNull,
        tradeNo = tradeNo,
        orderId = orderId,
        useNum = raw["useNum"]?.jsonPrimitive?.intOrNull,
        alreadyNum = raw["alreadyNum"]?.jsonPrimitive?.intOrNull,
        takeUp = takeUp,
        takeUpExplain = raw["takeUpExplain"]?.jsonPrimitive?.contentOrNull,
        orderFee = raw["orderFee"]?.jsonPrimitive?.doubleOrNull,
    )
  }

  private fun mapOrder(raw: JsonObject): CgyyOrderDto {
    val purposeType = raw["purposeType"]?.jsonPrimitive?.intOrNull
    return CgyyOrderDto(
        id = raw["id"]?.jsonPrimitive?.intOrNull ?: 0,
        tradeNo = raw["tradeNo"]?.jsonPrimitive?.contentOrNull,
        venueSiteId = raw["venueSiteId"]?.jsonPrimitive?.intOrNull,
        reservationDate = raw["reservationDate"]?.jsonPrimitive?.contentOrNull,
        reservationDateDetail = raw["reservationDateDetail"]?.jsonPrimitive?.contentOrNull,
        venueSpaceName = raw["venueSpaceName"]?.jsonPrimitive?.contentOrNull,
        campusName = raw["campusName"]?.jsonPrimitive?.contentOrNull,
        venueName = raw["venueName"]?.jsonPrimitive?.contentOrNull,
        siteName = raw["siteName"]?.jsonPrimitive?.contentOrNull,
        reservationStartDate = raw["reservationStartDate"]?.jsonPrimitive?.contentOrNull,
        reservationEndDate = raw["reservationEndDate"]?.jsonPrimitive?.contentOrNull,
        phone = raw["phone"]?.jsonPrimitive?.contentOrNull,
        orderStatus = raw["orderStatus"]?.jsonPrimitive?.intOrNull,
        payStatus = raw["payStatus"]?.jsonPrimitive?.intOrNull,
        checkStatus = raw["checkStatus"]?.jsonPrimitive?.intOrNull,
        theme = raw["theme"]?.jsonPrimitive?.contentOrNull,
        purposeType = purposeType,
        purposeTypeName = purposeType?.let(::purposeTypeName),
        joinerNum = raw["joinerNum"]?.jsonPrimitive?.intOrNull,
        activityContent = raw["activityContent"]?.jsonPrimitive?.contentOrNull,
        joiners = raw["joiners"]?.jsonPrimitive?.contentOrNull,
        checkContent = raw["checkContent"]?.jsonPrimitive?.contentOrNull,
        handleReason = raw["handleReason"]?.jsonPrimitive?.contentOrNull,
        remark = raw["remark"]?.jsonPrimitive?.contentOrNull,
    )
  }

  private fun parsePurposeTypes(raw: JsonElement?): List<CgyyPurposeTypeDto> {
    val results = linkedMapOf<Int, String>()

    fun traverse(element: JsonElement?) {
      when (element) {
        null -> Unit
        is JsonArray -> element.forEach(::traverse)
        is JsonObject -> {
          val name = element["name"]?.jsonPrimitive?.contentOrNull
          val key =
              element["key"]?.jsonPrimitive?.intOrNull
                  ?: element["value"]?.jsonPrimitive?.intOrNull
                  ?: element["id"]?.jsonPrimitive?.intOrNull
          if (key != null && !name.isNullOrBlank() && name.contains("类")) {
            if (key !in results) {
              results[key] = name
            }
          }
          element.values.forEach(::traverse)
        }
        else -> Unit
      }
    }

    traverse(raw)
    return results.entries.map { CgyyPurposeTypeDto(it.key, it.value) }.sortedBy { it.key }
  }

  private fun fallbackPurposeTypes(): List<CgyyPurposeTypeDto> =
      listOf(
          CgyyPurposeTypeDto(1, "导学活动类"),
          CgyyPurposeTypeDto(2, "学业支持类（串讲、答疑、学习小组讨论等）"),
          CgyyPurposeTypeDto(3, "学术研讨类（竞赛、答辩、展示等小组讨论）"),
          CgyyPurposeTypeDto(4, "党建活动类"),
          CgyyPurposeTypeDto(5, "工作会议类（单位工作例会、学生组织工作会议等）"),
          CgyyPurposeTypeDto(6, "团队建设类（班级、社团、学生会等学生组织团建）"),
          CgyyPurposeTypeDto(7, "培训面试类（梦拓、学生组织培训及面试等）"),
          CgyyPurposeTypeDto(8, "博雅课程类"),
          CgyyPurposeTypeDto(9, "讲座、沙龙研讨类"),
          CgyyPurposeTypeDto(10, "其他特色活动类"),
      )

  private fun parsePurposeTypeName(raw: JsonObject): CgyyPurposeTypeDto? =
      raw["id"]?.jsonPrimitive?.intOrNull?.let { id ->
        raw["codename"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let {
          CgyyPurposeTypeDto(id, it)
        }
      }

  /** 运动场（venue-server）体育分类解析：data.sport_type → {id, codename}，按网页 ordernum 排序。 */
  private fun parseSportPurposeTypes(raw: JsonElement?): List<CgyyPurposeTypeDto> {
    val rawSportTypes =
        when (raw) {
          null -> emptyList()
          is JsonObject -> raw["sport_type"]?.jsonArray.orEmpty()
          is JsonArray -> raw
          else -> emptyList()
        }
    val withOrder =
        rawSportTypes.mapNotNull { element ->
          val obj = element.jsonObject
          val dto = parsePurposeTypeName(obj) ?: return@mapNotNull null
          val orderNum = obj["ordernum"]?.jsonPrimitive?.intOrNull
          orderNum to dto
        }
    return withOrder.sortedWith(compareBy({ it.first ?: Int.MAX_VALUE }, { it.second.key })).map {
      it.second
    }
  }

  private fun fallbackSportPurposeTypes(): List<CgyyPurposeTypeDto> =
      listOf(
          CgyyPurposeTypeDto(156, "羽毛球"),
          CgyyPurposeTypeDto(155, "乒乓球"),
          CgyyPurposeTypeDto(159, "游泳"),
          CgyyPurposeTypeDto(174, "台球"),
          CgyyPurposeTypeDto(173, "其他"),
      )

  private fun purposeTypeName(key: Int): String? =
      fallbackPurposeTypes().firstOrNull { it.key == key }?.name

  private fun JsonArray.toStringList(): List<String> = mapNotNull {
    it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank)
  }

  private fun JsonObject.string(key: String): String =
      this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
}

private fun localCgyyTodayString(): String {
  val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
  val month = (now.month.ordinal + 1).toString().padStart(2, '0')
  val day = now.day.toString().padStart(2, '0')
  return "${now.year}-$month-$day"
}
