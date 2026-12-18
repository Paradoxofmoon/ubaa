package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.ConnectionMode
import cn.edu.ubaa.api.network.platformLog
import cn.edu.ubaa.model.dto.CgyyClickWordCaptchaDto
import cn.edu.ubaa.model.dto.CgyySportOrderSubmitRequest
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.Url
import kotlin.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal data class LocalCgyyApiEnvelope(
    val data: JsonElement?,
    val message: String,
    val raw: JsonObject,
)

internal class LocalCgyyClient(
    private val username: String,
    private val signer: LocalCgyySigner = LocalCgyySigner(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val ssoCookieName: String = DEFAULT_SSO_COOKIE_NAME,
    private val referrerUrl: String = DEFAULT_REFERRER_URL,
    private val venueLabel: String = "研讨室",
    private val reservationRoleId: Int? = 3,
    private val sportVenue: Boolean = false,
) {
  private val json = Json { ignoreUnknownKeys = true }
  private val loginMutex = Mutex()

  private var accessToken: String? = null

  suspend fun getVenueSites(): JsonArray {
    return if (sportVenue) {
      // 运动场（venue-server）：跟网页同款公开接口 venue_information → data.siteList（只含可预约站点）
      val data =
          requestJson(
                  operation = "list_sites",
                  method = HttpMethod.Get,
                  path = "/api/front/website/venue_information",
                  params = mapOf("isNeedSearchVenue" to 1, "resourceType" to 1),
              )
              .data
      data.asSportSiteArray()
    } else {
      val params =
          if (reservationRoleId == null) {
            mapOf("page" to -1, "size" to -1)
          } else {
            mapOf("page" to -1, "size" to -1, "reservationRoleId" to reservationRoleId)
          }
      requestJson(
              operation = "list_sites",
              method = HttpMethod.Get,
              path = "/api/front/website/venues",
              params = params,
          )
          .data
          .asVenueSiteArray()
    }
  }

  suspend fun getPurposeTypesRaw(): JsonElement? =
      requestJson(
              operation = "list_purpose_types",
              method = HttpMethod.Get,
              path = "/api/codes",
          )
          .data

  /** 运动场（venue-server）体育分类字典：codeKeys=campus,sport_type（羽毛球/乒乓球/游泳/台球等）。 */
  suspend fun getSportPurposeTypesRaw(): JsonElement? =
      requestJson(
              operation = "list_sport_types",
              method = HttpMethod.Get,
              path = "/api/front/website/codes/code_keys",
              params = mapOf("codeKeys" to "campus,sport_type"),
          )
          .data

  suspend fun getReservationDayInfo(searchDate: String, venueSiteId: Int): JsonObject =
      requestJson(
              operation = "get_day_info",
              method = HttpMethod.Get,
              path = "/api/reservation/day/info",
              params = mapOf("searchDate" to searchDate, "venueSiteId" to venueSiteId),
          )
          .data
          ?.jsonObject
          ?: throw LocalCgyyApiException(
              "${venueLabel}可用性响应为空",
              "day_info_failed",
              HttpStatusCode.BadGateway,
          )

  suspend fun createReservationOrder(
      venueSiteId: Int,
      reservationDate: String,
      weekStartDate: String,
      reservationOrderJson: String,
      token: String,
  ): LocalCgyyApiEnvelope =
      requestJson(
          operation = "create_reservation_order",
          method = HttpMethod.Post,
          path = "/api/reservation/order/info",
          form =
              mapOf(
                  "venueSiteId" to venueSiteId,
                  "reservationDate" to reservationDate,
                  "weekStartDate" to weekStartDate,
                  "reservationOrderJson" to reservationOrderJson,
                  "token" to token,
              ),
      )

  suspend fun getCaptcha(): LocalCgyyCaptchaChallenge {
    val now = localCgyyNowMillis()
    val data =
        requestJson(
                operation = "get_captcha",
                method = HttpMethod.Get,
                path = "/api/captcha/get",
                params =
                    mapOf(
                        "captchaType" to "blockPuzzle",
                        "clientUid" to "slider-$now",
                        "ts" to now,
                    ),
            )
            .data
            ?.jsonObject
            ?: throw LocalCgyyApiException("验证码响应为空", "captcha_error", HttpStatusCode.BadGateway)
    val success = data["success"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
    if (!success) {
      throw LocalCgyyApiException(
          data["repMsg"]?.jsonPrimitive?.contentOrNull ?: "获取验证码失败",
          "captcha_error",
          HttpStatusCode.BadGateway,
      )
    }
    val repData =
        data["repData"]?.jsonObject
            ?: throw LocalCgyyApiException("验证码数据缺失", "captcha_error", HttpStatusCode.BadGateway)
    return LocalCgyyCaptchaChallenge(
        secretKey = repData.requireString("secretKey"),
        token = repData.requireString("token"),
        originalImageBase64 = repData.requireString("originalImageBase64"),
        jigsawImageBase64 = repData.requireString("jigsawImageBase64"),
    )
  }

  suspend fun verifyCaptcha(pointJson: String, token: String): JsonObject {
    val data =
        requestJson(
                operation = "verify_captcha",
                method = HttpMethod.Post,
                path = "/api/captcha/check",
                form = mapOf("pointJson" to pointJson, "token" to token),
            )
            .data
            ?.jsonObject
            ?: throw LocalCgyyApiException("验证码校验响应为空", "captcha_error", HttpStatusCode.BadGateway)
    val success = data["success"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
    if (!success) {
      throw LocalCgyyApiException(
          data["repMsg"]?.jsonPrimitive?.contentOrNull ?: "验证码校验失败",
          "captcha_error",
          HttpStatusCode.BadGateway,
      )
    }
    return data
  }

  suspend fun submitReservationOrder(
      venueSiteId: Int,
      reservationDate: String,
      reservationOrderJson: String,
      weekStartDate: String,
      phone: String,
      theme: String,
      purposeType: Int,
      joinerNum: Int,
      activityContent: String,
      joiners: String,
      captchaVerification: String,
      token: String,
      isPhilosophySocialSciences: Int,
      isOffSchoolJoiner: Int,
  ): LocalCgyyApiEnvelope =
      requestJson(
          operation = "submit_reservation_order",
          method = HttpMethod.Post,
          path = "/api/reservation/order/submit",
          form =
              mapOf(
                  "venueSiteId" to venueSiteId,
                  "reservationDate" to reservationDate,
                  "reservationOrderJson" to reservationOrderJson,
                  "weekStartDate" to weekStartDate,
                  "phone" to phone,
                  "theme" to theme,
                  "purposeType" to purposeType,
                  "joinerNum" to joinerNum,
                  "activityContent" to activityContent,
                  "joiners" to joiners,
                  "isPhilosophySocialSciences" to isPhilosophySocialSciences,
                  "isOffSchoolJoiner" to isOffSchoolJoiner,
                  "captchaVerification" to captchaVerification,
                  "token" to token,
              ),
      )

  /** 运动场点选验证码（clickWord）：图片背景 + 待点字列表。 */
  suspend fun getClickWordCaptcha(): CgyyClickWordCaptchaDto {
    val now = localCgyyNowMillis()
    val data =
        requestJson(
                operation = "get_click_word_captcha",
                method = HttpMethod.Get,
                path = "/api/captcha/get",
                params =
                    mapOf(
                        "captchaType" to "clickWord",
                        "clientUid" to "point-$now",
                        "ts" to now,
                    ),
            )
            .data
            ?.jsonObject
            ?: throw LocalCgyyApiException("验证码响应为空", "captcha_error", HttpStatusCode.BadGateway)
    val success = data["success"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
    if (!success) {
      throw LocalCgyyApiException(
          data["repMsg"]?.jsonPrimitive?.contentOrNull ?: "获取验证码失败",
          "captcha_error",
          HttpStatusCode.BadGateway,
      )
    }
    val repData =
        data["repData"]?.jsonObject
            ?: throw LocalCgyyApiException("验证码数据缺失", "captcha_error", HttpStatusCode.BadGateway)
    val wordList =
        repData["wordList"]
            ?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }
            .orEmpty()
    return CgyyClickWordCaptchaDto(
        secretKey = repData.requireString("secretKey"),
        token = repData.requireString("token"),
        originalImageBase64 = repData.requireString("originalImageBase64"),
        wordList = wordList,
    )
  }

  /** 运动场点选验证码校验：POST /api/captcha/check。成功返回 token（下单用 captchaToken）。 */
  suspend fun checkClickWordCaptcha(pointJson: String, token: String): String {
    val data =
        requestJson(
                operation = "check_click_word_captcha",
                method = HttpMethod.Post,
                path = "/api/captcha/check",
                form =
                    mapOf("captchaType" to "clickWord", "pointJson" to pointJson, "token" to token),
            )
            .data
            ?.jsonObject
            ?: throw LocalCgyyApiException("验证码校验响应为空", "captcha_error", HttpStatusCode.BadGateway)
    val repCode = data["repCode"]?.jsonPrimitive?.contentOrNull
    val success = data["success"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
    val ok = repCode == "0000" || success
    if (!ok) {
      throw LocalCgyyApiException(
          data["repMsg"]?.jsonPrimitive?.contentOrNull ?: "验证码校验失败",
          "captcha_error",
          HttpStatusCode.BadGateway,
      )
    }
    // captchaVerification 由客户端用 secretKey 对 token+"---"+pointJson 自算，服务器不返回
    val echoedToken = data["repData"]?.jsonObject?.get("token")?.jsonPrimitive?.contentOrNull
    return echoedToken ?: token
  }

  /** 运动场下单提交：venue-server /api/reservation/order/submit（网页同款字段 + orderPin）。 */
  suspend fun submitSportOrder(request: CgyySportOrderSubmitRequest): LocalCgyyApiEnvelope =
      requestJson(
          operation = "submit_sport_order",
          method = HttpMethod.Post,
          path = "/api/reservation/order/submit",
          form =
              mapOf(
                  "venueSiteId" to request.venueSiteId,
                  "reservationDate" to request.reservationDate,
                  "weekStartDate" to request.weekStartDate,
                  "reservationOrderJson" to request.reservationOrderJson,
                  "reservationType" to request.reservationType,
                  "orderPrice" to formatFormNumber(request.orderPrice),
                  "orderPin" to request.orderPin,
                  "phone" to request.phone,
                  "buddyUids" to request.buddyUids,
                  "buddyIds" to request.buddyIds,
                  "captchaVerification" to request.captchaVerification,
                  "captchaToken" to request.captchaToken,
              ),
      )

  /** 同伴列表：venue-server /api/buddies（正确分页参数是 page=0&size=20）。 */
  suspend fun getBuddies(page: Int, size: Int): JsonElement? =
      requestJson(
              operation = "list_buddies",
              method = HttpMethod.Get,
              path = "/api/buddies",
              params = mapOf("page" to page, "size" to size),
          )
          .data

  /** 添加同伴：POST /api/buddies，表单 buddyType=1&userUid=<学号>。 */
  suspend fun addBuddy(userUid: String, buddyType: Int) {
    requestJson(
        operation = "add_buddy",
        method = HttpMethod.Post,
        path = "/api/buddies",
        form = mapOf("buddyType" to buddyType, "userUid" to userUid),
    )
  }

  /** 删除同伴：POST /api/buddies/del/{id}。 */
  suspend fun deleteBuddy(buddyId: Int) {
    requestJson(
        operation = "delete_buddy",
        method = HttpMethod.Post,
        path = "/api/buddies/del/$buddyId",
    )
  }

  /** 订单支付：POST /api/venue/finances/order/pay（payType=13 航财通·校园付，isApp=0 返回二维码）。 */
  suspend fun paySportOrder(tradeNo: String, payType: Int): JsonElement? =
      requestJson(
              operation = "pay_sport_order",
              method = HttpMethod.Post,
              path = "/api/venue/finances/order/pay",
              form = mapOf("payType" to payType, "venueTradeNo" to tradeNo, "isApp" to 0),
          )
          .data

  /** 订单取消（运动场）：POST /api/venue/finances/order/cancel（venueTradeNo）。 */
  suspend fun cancelSportOrder(tradeNo: String): LocalCgyyApiEnvelope =
      requestJson(
          operation = "cancel_sport_order",
          method = HttpMethod.Post,
          path = "/api/venue/finances/order/cancel",
          form =
              mapOf(
                  "venueTradeNo" to tradeNo,
                  "cardNo" to "",
                  "outTradeNo" to "",
                  "remark" to "",
              ),
      )

  /** 入场验票「预约码」视图（venue-server /api/vip/code/view，动态码到期需重拉）。网页参数同款：qrRgb=RGB逗号元组。 */
  suspend fun getVenueEntryCode(): JsonObject? =
      requestJson(
              operation = "get_venue_entry_code",
              method = HttpMethod.Get,
              path = "/api/vip/code/view",
              params =
                  mapOf("isNeedReservation" to 1, "isNeedVipCard" to 1, "qrRgb" to "10,45,103"),
          )
          .data
          ?.jsonObject

  suspend fun getMineOrders(page: Int, size: Int): JsonObject =
      requestJson(
              operation = "list_orders",
              method = HttpMethod.Get,
              path = "/api/orders/mine",
              params = mapOf("page" to page, "size" to size),
          )
          .data
          ?.jsonObject ?: buildJsonObject {}

  suspend fun getOrderDetail(orderId: Int): JsonObject =
      requestJson(
              operation = "get_order_detail",
              method = HttpMethod.Get,
              path = "/api/orders/$orderId",
          )
          .data
          ?.jsonObject ?: buildJsonObject {}

  suspend fun cancelOrder(orderId: Int): LocalCgyyApiEnvelope =
      requestJson(
          operation = "cancel_order",
          method = HttpMethod.Post,
          path = "/api/orders/new/cancel/$orderId",
      )

  suspend fun getLockCode(): JsonElement? =
      requestJson(
              operation = "get_lock_code",
              method = HttpMethod.Get,
              path = "/api/orders/lock/code",
          )
          .data

  private suspend fun requestJson(
      operation: String,
      method: HttpMethod,
      path: String,
      params: Map<String, Any?> = emptyMap(),
      form: Map<String, Any?> = emptyMap(),
      extraHeaders: Map<String, String> = emptyMap(),
      includeAuthorization: Boolean = true,
      allowRetry: Boolean = true,
  ): LocalCgyyApiEnvelope {
    if (includeAuthorization) {
      ensureBusinessLogin()
    }

    val timestamp = localCgyyNowMillis()
    val pathOnly = normalizePath(path)
    val requestParams =
        if (method == HttpMethod.Get) signer.addNoCacheIfMissing(params, timestamp) else params
    val signSource = if (method == HttpMethod.Get) requestParams else form
    val sign = signer.sign(pathOnly, signSource, timestamp)

    val response =
        LocalUpstreamClientProvider.shared().request(buildUrl(pathOnly)) {
          this.method = method
          header(HttpHeaders.Accept, "application/json, text/plain, */*")
          header(
              HttpHeaders.Referrer,
              localCgyyUpstreamUrl(referrerUrl),
          )
          header("app-key", signer.appKey)
          header("timestamp", timestamp.toString())
          header("sign", sign)
          if (includeAuthorization) {
            header("cgAuthorization", requireNotNull(accessToken) { "CGYY access token missing" })
          }
          extraHeaders.forEach { (key, value) -> header(key, value) }

          requestParams.forEach { (key, value) ->
            if (method == HttpMethod.Get && value != null) {
              parameter(key, value.toString())
            }
          }
          if (method != HttpMethod.Get) {
            val parameters =
                Parameters.build {
                  form.forEach { (key, value) -> if (value != null) append(key, value.toString()) }
                }
            setBody(FormDataContent(parameters))
          }
        }

    val body = response.bodyAsText()
    if (operation == "submit_sport_order") {
      // 诊断：运动场下单响应（无论成败）都打印 HTTP 状态与响应体头部。
      // 走 platformLog：debug 可见，release（platformLogEnabled=false）不再输出。
      platformLog(
          "GRAB",
          "UBAA_GRAB submit http status=${response.status} len=${body.length} head=${body.take(300)}",
      )
    }
    if (operation == "get_venue_entry_code") {
      // 诊断：预约码响应（无论成败）都打印 HTTP 状态与完整响应体（仅 debug）。
      platformLog(
          "GRAB",
          "UBAA_GRAB entrycode http status=${response.status} len=${body.length} body=$body",
      )
    }
    if (isLoginRedirect(response, body)) {
      accessToken = null
      if (!allowRetry) {
        throw LocalCgyyApiException(
            "${venueLabel}系统登录状态失效",
            "unauthenticated",
            HttpStatusCode.Unauthorized,
        )
      }
      ensureBusinessLogin(forceRefresh = true)
      return requestJson(
          operation = operation,
          method = method,
          path = path,
          params = params,
          form = form,
          extraHeaders = extraHeaders,
          includeAuthorization = includeAuthorization,
          allowRetry = false,
      )
    }

    val raw =
        runCatching { json.parseToJsonElement(body).jsonObject }
            .getOrElse {
              throw LocalCgyyApiException(
                  "${venueLabel}系统返回了非 JSON 响应",
                  "cgyy_error",
                  HttpStatusCode.BadGateway,
              )
            }
    val code = raw["code"]?.jsonPrimitive?.intOrNull
    if (code != 200) {
      if (operation == "submit_sport_order") {
        // 诊断：运动场下单失败时打印完整原始响应（含 data.repCode/repMsg 真实业务原因；仅 debug）。
        platformLog("GRAB", "UBAA_GRAB non200 op=$operation path=$pathOnly code=$code raw=$raw")
      }
      throw LocalCgyyApiException(
          raw["message"]?.jsonPrimitive?.contentOrNull ?: "${venueLabel}系统请求失败",
          "cgyy_error",
          HttpStatusCode.BadGateway,
      )
    }
    return LocalCgyyApiEnvelope(
        data = raw["data"],
        message = raw["message"]?.jsonPrimitive?.contentOrNull ?: "OK",
        raw = raw,
    )
  }

  private suspend fun ensureBusinessLogin(forceRefresh: Boolean = false) {
    LocalAuthSessionStore.get()
        ?: throw LocalCgyyApiException("登录状态已失效", "unauthenticated", HttpStatusCode.Unauthorized)
    if (!forceRefresh && !accessToken.isNullOrBlank()) return

    loginMutex.withLock {
      if (!forceRefresh && !accessToken.isNullOrBlank()) return@withLock
      accessToken = null

      // CGYY 和 SSO 都可以直连，不需要走 WebVPN。使用 DIRECT cookie 的客户端处理 SSO 重定向链。
      val cgyyDirectClient =
          LocalUpstreamClientProvider.newClient(
              cookieStorage = LocalCookieStore.storage(ConnectionMode.DIRECT),
              followRedirects = true,
          )
      try {
        cgyyDirectClient.get(localCgyyUpstreamUrl("${baseUrl}sso/manageLogin"))
      } finally {
        cgyyDirectClient.close()
      }

      val storage = LocalCookieStore.storage(ConnectionMode.DIRECT)
      val ssoToken =
          storage
              .get(Url(localCgyyUpstreamUrl(baseUrl)))
              .firstOrNull { it.name == ssoCookieName }
              ?.value
              ?.takeIf { it.isNotBlank() }
              ?: throw LocalCgyyApiException(
                  "未获取到预约系统 SSO Token",
                  "unauthenticated",
                  HttpStatusCode.Unauthorized,
              )

      val loginResponse =
          requestJson(
              operation = "business_login",
              method = HttpMethod.Post,
              path = "/api/login",
              extraHeaders = mapOf("Sso-Token" to ssoToken),
              includeAuthorization = false,
              allowRetry = false,
          )
      accessToken =
          loginResponse.data
              ?.jsonObject
              ?.get("token")
              ?.jsonObject
              ?.get("access_token")
              ?.jsonPrimitive
              ?.contentOrNull
              ?: throw LocalCgyyApiException(
                  "${venueLabel}登录成功但未返回 access_token",
                  "unauthenticated",
                  HttpStatusCode.Unauthorized,
              )
    }
  }

  private fun isLoginRedirect(response: HttpResponse, body: String): Boolean {
    val finalUrl = response.call.request.url.toString()
    if (response.status == HttpStatusCode.Unauthorized) return true
    if (localIsSsoUrl(finalUrl)) return true
    return body.contains("name=\"execution\"") && body.contains("username_password")
  }

  private fun buildUrl(path: String): String =
      localCgyyUpstreamUrl("$baseUrl${path.removePrefix("/")}")

  private fun normalizePath(path: String): String = if (path.startsWith("/")) path else "/$path"

  private fun JsonObject.requireString(key: String): String =
      this[key]?.jsonPrimitive?.contentOrNull
          ?: throw LocalCgyyApiException("响应缺少字段: $key", "cgyy_error", HttpStatusCode.BadGateway)

  private fun JsonElement?.asVenueSiteArray(): JsonArray {
    val content =
        when (this) {
          null -> emptyList()
          is JsonObject -> this["content"]?.jsonArray.orEmpty()
          is JsonArray -> this
          else -> emptyList()
        }
    return JsonArray(
        content.flatMap { venueElement ->
          val venue = venueElement.jsonObject
          val venueId = venue["id"]?.jsonPrimitive?.intOrNull ?: return@flatMap emptyList()
          val venueName = venue["venueName"]?.jsonPrimitive?.contentOrNull.orEmpty()
          val campusName = venue["campusName"]?.jsonPrimitive?.contentOrNull.orEmpty()
          venue["siteList"]
              ?.jsonArray
              ?.mapNotNull { siteElement ->
                val site = siteElement.jsonObject
                val siteId =
                    site["id"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                        ?: return@mapNotNull null
                buildJsonObject {
                  put("id", JsonPrimitive(siteId))
                  put("venueId", JsonPrimitive(venueId))
                  put(
                      "siteName",
                      JsonPrimitive(site["siteName"]?.jsonPrimitive?.contentOrNull.orEmpty()),
                  )
                  put("venueName", JsonPrimitive(venueName))
                  put("campusName", JsonPrimitive(campusName))
                }
              }
              .orEmpty()
        }
    )
  }

  /** 运动场（venue-server）场地列表：data.content 里每个元素本身就是场地（扁平结构）。 */
  private fun JsonElement?.asFlatVenueSiteArray(): JsonArray {
    val content =
        when (this) {
          null -> emptyList()
          is JsonObject -> this["content"]?.jsonArray.orEmpty()
          is JsonArray -> this
          else -> emptyList()
        }
    return JsonArray(
        content.mapNotNull { siteElement ->
          val site = siteElement.jsonObject
          val venueName = site["venueName"]?.jsonPrimitive?.contentOrNull.orEmpty()
          if (venueName !in SPORT_VENUE_NAMES) return@mapNotNull null
          val siteId = site["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
          buildJsonObject {
            put("id", JsonPrimitive(siteId))
            put("siteName", JsonPrimitive(site["siteName"]?.jsonPrimitive?.contentOrNull.orEmpty()))
            put("venueName", JsonPrimitive(venueName))
            put(
                "campusName",
                JsonPrimitive(site["campusName"]?.jsonPrimitive?.contentOrNull.orEmpty()),
            )
            // 场馆类型（游泳/羽毛球/乒乓球等），用于原生"先选项目，再选场馆"的分类筛选
            site["venueTypeStr"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let {
              put("venueTypeStr", JsonPrimitive(it))
            }
            // 保留"是否支持预约"标记（用于原生过滤掉不可订场的场馆）
            val isSupportRaw = site["isSupportReservation"]
            val isSupport =
                when {
                  isSupportRaw == null -> null
                  isSupportRaw.jsonPrimitive.isString ->
                      isSupportRaw.jsonPrimitive.content in setOf("1", "true", "True")
                  else -> isSupportRaw.jsonPrimitive.booleanOrNull
                }
            if (isSupport != null) {
              put("isSupportReservation", JsonPrimitive(isSupport))
            }
          }
        }
    )
  }

  /** 运动场（venue-server）网页公开接口 venue_information 的站点列表：data.siteList → 扁平站点。 */
  private fun JsonElement?.asSportSiteArray(): JsonArray {
    val siteList =
        when (this) {
          null -> emptyList()
          is JsonObject -> this["siteList"]?.jsonArray.orEmpty()
          is JsonArray -> this
          else -> emptyList()
        }
    return JsonArray(
        siteList.mapNotNull { siteElement ->
          val site = siteElement.jsonObject
          val venueName = site["venueName"]?.jsonPrimitive?.contentOrNull.orEmpty()
          if (venueName !in SPORT_VENUE_NAMES) return@mapNotNull null
          val siteId = site["siteId"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
          buildJsonObject {
            put("id", JsonPrimitive(siteId))
            put("siteName", JsonPrimitive(site["siteName"]?.jsonPrimitive?.contentOrNull.orEmpty()))
            put("venueName", JsonPrimitive(venueName))
            put(
                "campusName",
                JsonPrimitive(site["campusName"]?.jsonPrimitive?.contentOrNull.orEmpty()),
            )
            // 体育分类 id（羽毛球=156/乒乓球=155/游泳=159/台球=174/其他=173），用于原生分类筛选
            site["sportType"]?.jsonPrimitive?.intOrNull?.let { put("sportType", JsonPrimitive(it)) }
            // 保留"是否支持预约"标记（公开列表本就可约；仍保留字段用于过滤逻辑）
            val isSupportRaw = site["isSupportReservation"]
            val isSupport =
                when {
                  isSupportRaw == null -> null
                  isSupportRaw.jsonPrimitive.isString ->
                      isSupportRaw.jsonPrimitive.content in setOf("1", "true", "True")
                  else -> isSupportRaw.jsonPrimitive.booleanOrNull
                }
            if (isSupport != null) {
              put("isSupportReservation", JsonPrimitive(isSupport))
            }
          }
        }
    )
  }

  companion object {
    const val DEFAULT_BASE_URL = "https://cgyy.buaa.edu.cn/venue-zhjs-server/"
    const val DEFAULT_SSO_COOKIE_NAME = "sso_buaa_zhjs_token"
    const val DEFAULT_REFERRER_URL = "https://cgyy.buaa.edu.cn/venue-zhjs/mobileReservation"

    /** 运动场（venue-server）专项配置。 */
    const val SPORT_BASE_URL = "https://cgyy.buaa.edu.cn/venue-server/"
    const val SPORT_SSO_COOKIE_NAME = "sso_buaa_token"
    const val SPORT_REFERRER_URL = "https://cgyy.buaa.edu.cn/venue/mobileReservation"

    /** 体育场馆 venueName 白名单（过滤掉会议中心/教室/文艺馆/党课教学点等非体育场馆）。 */
    val SPORT_VENUE_NAMES =
        setOf(
            "综合馆",
            "体育馆主馆",
            "体育馆训练馆(副馆)",
            "北航体育馆",
            "游泳馆",
            "室外场地",
            "小型体育场地",
        )
  }
}

private fun formatFormNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

private fun localCgyyNowMillis(): Long = Clock.System.now().toEpochMilliseconds()
