package cn.edu.ubaa.api.local

import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 企微（i 北航）原生协议客户端：拿企微 OAuth code，供 `get_sign_secret` 使用。
 *
 * 协议本身由 [IclassWecomProtocol] 编码；这里只负责 HTTP 往返与状态机。 全部状态（device / 密钥 / 序列号）都放在调用方传入的
 * [IclassWecomSession] 里，本对象无状态。
 */
internal class IclassWecomClient(
    private val post:
        suspend (url: String, headers: Map<String, String>, body: ByteArray) -> ByteArray,
    private val get: suspend (url: String, headers: Map<String, String>) -> ByteArray,
) {
  /** 拉取企微配置：`corp_id` + RSA 公钥（PEM DER）。 */
  suspend fun loadConfig(): IclassWecomConfig {
    val body =
        try {
          // qywx 的 client_corp_conf 只接受 GET：POST 会返回 HTML 错误页（2026-12-21 实测）。
          get(IclassWecomProtocol.CONFIG_URL, emptyMap()).decodeToString()
        } catch (e: Exception) {
          throw IclassWecomException(
              IclassWecomException.Stage.CONFIG,
              "企微配置请求失败: ${e.message}",
          )
        }
    val json = Json { ignoreUnknownKeys = true }.parseToJsonElement(body).jsonObject
    val corpId =
        json["corp_id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            ?: throw IclassWecomException(
                IclassWecomException.Stage.CONFIG,
                "企微配置缺少 corp_id",
            )
    val certificateInfo =
        json["login_type"]?.jsonObject?.get("certificateinfo")?.jsonPrimitive?.contentOrNull
            ?: throw IclassWecomException(
                IclassWecomException.Stage.CONFIG,
                "企微配置缺少 certificateinfo",
            )
    return IclassWecomConfig(
        corpId = corpId,
        publicKeyDer = decodeCorpRsaPublicKey(certificateInfo),
    )
  }

  /**
   * RSA 登录：命令 5006 `ad_domain_login_task`。
   *
   * @return `user_id` + `tgt` + `tgt_key`（16 字节 AES 密钥）。
   */
  suspend fun loginWithPassword(
      config: IclassWecomConfig,
      username: String,
      password: String,
  ): IclassWecomLogin {
    val device =
        IclassWecomProtocol.DeviceInfo(
            userId = 0,
            corpId = config.corpId,
            deviceId = IclassWecomProtocol.newDeviceId(),
        )
    val responseKey = ByteArray(16) { Random.nextInt(1, 256).toByte() }
    val plain =
        IclassWecomProtocol.ByteArrayBuilder()
            .also {
              it.bytes(IclassWecomProtocol.uint(1, device.corpId))
              it.bytes(IclassWecomProtocol.blob(2, username.trim()))
              it.bytes(IclassWecomProtocol.blob(3, password))
              it.bytes(IclassWecomProtocol.blob(4, responseKey))
              it.bytes(IclassWecomProtocol.blob(6, device.cliInfo()))
              it.bytes(IclassWecomProtocol.uint(7, unixSeconds()))
            }
            .toByteArray()
    val encrypted = IclassWecomProtocol.rsaEncryptChunked(plain, config.publicKeyDer)
    val body = IclassWecomProtocol.blob(1, encrypted)
    val reply =
        unkey(device, IclassWecomProtocol.CMD_AD_DOMAIN_LOGIN_TASK, "ad_domain_login_task", body)
    val clear = IclassWecomProtocol.aesDecrypt(responseKey, reply)
    val login =
        IclassWecomProtocol.parseFields(clear).let { outer ->
          val inner =
              outer.blob(1)
                  ?: throw IclassWecomException(IclassWecomException.Stage.LOGIN, "登录响应缺少 data")
          IclassWecomProtocol.parseFields(inner)
        }
    val userId =
        login.uint(1)
            ?: throw IclassWecomException(IclassWecomException.Stage.LOGIN, "登录响应缺少 user_id")
    val tgt =
        login.blob(2) ?: throw IclassWecomException(IclassWecomException.Stage.LOGIN, "登录响应缺少 tgt")
    val tgtKey =
        login.blob(3)
            ?: throw IclassWecomException(IclassWecomException.Stage.LOGIN, "登录响应缺少 tgt_key")
    return IclassWecomLogin(
        device = device.copy(userId = userId),
        tgt = tgt,
        tgtKey = tgtKey,
    )
  }

  /** 用 ticket 换会话：`get_st`(3004) → `get_hkey`(10) → `check_login_status`(2251)。 */
  suspend fun exchange(login: IclassWecomLogin): IclassWecomSession {
    val device = login.device
    val stReply = getSt(device, login)
    val st = IclassWecomProtocol.parseFields(stReply)
    val sessionKey =
        st.blob(1)
            ?: throw IclassWecomException(
                IclassWecomException.Stage.SESSION,
                "get_st 缺少 session_key",
            )
    val sessionTicket = st.blob(3) ?: ByteArray(0)
    val hkey =
        getHkey(
            device,
            sessionKey,
            st.blob(2)
                ?: throw IclassWecomException(IclassWecomException.Stage.SESSION, "get_st 缺少 st"),
        )
    val session =
        IclassWecomSession(
            device = device,
            tgt = login.tgt,
            tgtKey = login.tgtKey,
            sessionKey = sessionKey,
            hkey = hkey,
            sessionTicket = sessionTicket,
        )
    checkLoginStatus(session)
    return session
  }

  /** 命令 131 `check_oauth2`：提交企微 authorize URL，拿到含 `code` 的回调 URL。 */
  suspend fun checkOauth2(session: IclassWecomSession, authorizeUrl: String): String {
    val body =
        IclassWecomProtocol.ByteArrayBuilder()
            .also {
              it.bytes(IclassWecomProtocol.blob(1, authorizeUrl))
              it.bytes(IclassWecomProtocol.blob(2, IclassWecomProtocol.newDeviceId()))
              it.bytes(IclassWecomProtocol.uint(3, session.device.userId))
              it.bytes(IclassWecomProtocol.uint(6, 0))
              it.bytes(IclassWecomProtocol.uint(7, 0))
              it.bytes(IclassWecomProtocol.uint(8, 0))
            }
            .toByteArray()
    val reply = business(session, IclassWecomProtocol.CMD_CHECK_OAUTH2, "check_oauth2", body)
    val outer = IclassWecomProtocol.parseFields(reply)
    val result =
        IclassWecomProtocol.parseFields(
            outer.blob(1)
                ?: throw IclassWecomException(
                    IclassWecomException.Stage.OAUTH,
                    "check_oauth2 缺少 result",
                )
        )
    val authorization =
        IclassWecomProtocol.parseFields(
            outer.blob(2)
                ?: throw IclassWecomException(
                    IclassWecomException.Stage.OAUTH,
                    "check_oauth2 缺少 authorization",
                )
        )
    if (authorization.uint(2) != 1L) {
      throw IclassWecomException(IclassWecomException.Stage.OAUTH, "check_oauth2 授权状态异常")
    }
    val callback =
        authorization.blob(1)?.decodeToString()
            ?: throw IclassWecomException(IclassWecomException.Stage.OAUTH, "check_oauth2 缺少回调 URL")
    val code =
        IclassScanSignProtocol.extractOAuthCode(callback)
            ?: throw IclassWecomException(IclassWecomException.Stage.OAUTH, "回调 URL 中没有 code")
    return code
  }

  private suspend fun checkLoginStatus(session: IclassWecomSession) {
    val body =
        IclassWecomProtocol.ByteArrayBuilder()
            .also {
              it.bytes(IclassWecomProtocol.blob(1, session.device.cliInfo()))
              it.bytes(IclassWecomProtocol.uint(2, 0))
              it.bytes(IclassWecomProtocol.uint(3, 1))
            }
            .toByteArray()
    val reply =
        business(session, IclassWecomProtocol.CMD_CHECK_LOGIN_STATUS, "check_login_status", body)
    val outer = IclassWecomProtocol.parseFields(reply)
    // 只校验 result 码是否为 0（不强制要求子消息存在）
    val result = IclassWecomProtocol.parseFields(outer.blob(1) ?: return)
    if (result.uint(1) != 0L)
        throw IclassWecomException(IclassWecomException.Stage.SESSION, "check_login_status 返回失败")
  }

  private suspend fun getSt(
      device: IclassWecomProtocol.DeviceInfo,
      login: IclassWecomLogin,
  ): ByteArray {
    val plain =
        IclassWecomProtocol.ByteArrayBuilder()
            .also {
              it.bytes(IclassWecomProtocol.blob(1, device.cliInfo()))
              it.bytes(IclassWecomProtocol.blob(2, IclassWecomProtocol.blob(1, "wework")))
              it.bytes(IclassWecomProtocol.uint(3, unixSeconds()))
            }
            .toByteArray()
    val body =
        IclassWecomProtocol.ByteArrayBuilder()
            .also {
              it.bytes(IclassWecomProtocol.uint(1, device.userId))
              it.bytes(
                  IclassWecomProtocol.blob(2, IclassWecomProtocol.aesEncrypt(login.tgtKey, plain))
              )
              it.bytes(IclassWecomProtocol.blob(3, login.tgt))
              it.bytes(IclassWecomProtocol.uint(6, 1))
              it.bytes(IclassWecomProtocol.uint(7, 1))
              it.bytes(IclassWecomProtocol.uint(8, 1))
              it.bytes(IclassWecomProtocol.uint(5, 0))
            }
            .toByteArray()
    val reply = unkey(device, IclassWecomProtocol.CMD_GET_ST, "get_st", body)
    return IclassWecomProtocol.aesDecrypt(login.tgtKey, reply)
  }

  private suspend fun getHkey(
      device: IclassWecomProtocol.DeviceInfo,
      sessionKey: ByteArray,
      st: ByteArray,
  ): ByteArray {
    val challenge = Random.nextInt(0, 32768)
    val plain =
        IclassWecomProtocol.ByteArrayBuilder()
            .also {
              it.bytes(IclassWecomProtocol.blob(1, device.cliInfo()))
              it.bytes(IclassWecomProtocol.uint(2, challenge.toLong()))
              it.bytes(IclassWecomProtocol.blob(4, device.deviceId))
            }
            .toByteArray()
    val body =
        IclassWecomProtocol.ByteArrayBuilder()
            .also {
              it.bytes(IclassWecomProtocol.uint(1, device.userId))
              it.bytes(
                  IclassWecomProtocol.blob(2, IclassWecomProtocol.aesEncrypt(sessionKey, plain))
              )
              it.bytes(IclassWecomProtocol.blob(3, st))
              it.bytes(IclassWecomProtocol.uint(6, 1))
              it.bytes(IclassWecomProtocol.blob(9, device.deviceId))
              it.bytes(IclassWecomProtocol.uint(10, 0))
              it.bytes(IclassWecomProtocol.uint(1000, 0))
            }
            .toByteArray()
    val reply = unkey(device, IclassWecomProtocol.CMD_GET_HKEY, "get_hkey", body)
    val clear = IclassWecomProtocol.aesDecrypt(sessionKey, reply)
    val fields = IclassWecomProtocol.parseFields(clear)
    val echoed =
        fields.uint(1)
            ?: throw IclassWecomException(
                IclassWecomException.Stage.SESSION,
                "get_hkey 缺少 challenge",
            )
    if (echoed != challenge + 1L) {
      throw IclassWecomException(IclassWecomException.Stage.SESSION, "get_hkey challenge 不匹配")
    }
    return fields.blob(3)
        ?: throw IclassWecomException(IclassWecomException.Stage.SESSION, "get_hkey 缺少 hkey")
  }

  private suspend fun unkey(
      device: IclassWecomProtocol.DeviceInfo,
      command: Int,
      name: String,
      body: ByteArray,
  ): ByteArray {
    val header = device.header(command.toLong(), 1, body.size, ByteArray(0))
    val frame = IclassWecomProtocol.encodeFrame(IclassWecomProtocol.FRAME_PLAIN, header, body)
    val response = send(IclassWecomProtocol.COMMAND_UNKEY, name, device.userId, header, frame)
    val (marker, responseHeader, responseBody) = decodeFrame(response)
    if (marker != IclassWecomProtocol.FRAME_PLAIN)
        throw IclassWecomException(IclassWecomException.Stage.SESSION, "unkey 响应帧标记异常")
    if (IclassWecomProtocol.parseFields(responseHeader).uint(5) != command.toLong()) {
      throw IclassWecomException(IclassWecomException.Stage.SESSION, "unkey 响应命令号不匹配")
    }
    val outer = IclassWecomProtocol.parseFields(responseBody)
    val result =
        IclassWecomProtocol.parseFields(
            outer.blob(1)
                ?: throw IclassWecomException(
                    IclassWecomException.Stage.SESSION,
                    "unkey 响应缺少 result",
                )
        )
    if (result.uint(1) != 0L) {
      throw IclassWecomException(IclassWecomException.Stage.LOGIN, "unkey 返回失败: ${result.uint(1)}")
    }
    val data =
        IclassWecomProtocol.parseFields(
            outer.blob(2)
                ?: throw IclassWecomException(IclassWecomException.Stage.SESSION, "unkey 响应缺少 data")
        )
    return data.blob(1)
        ?: throw IclassWecomException(IclassWecomException.Stage.SESSION, "unkey 响应缺少 payload")
  }

  private suspend fun business(
      session: IclassWecomSession,
      command: Int,
      name: String,
      body: ByteArray,
  ): ByteArray {
    val compressed = body.size > 100
    val payload = if (compressed) zlibCompress(body) else body
    val encryptedBody = IclassWecomProtocol.aesEncrypt(session.sessionKey, payload)
    val sequence = ++session.sequence
    val header =
        IclassWecomProtocol.DeviceInfo(
                session.device.userId,
                session.device.corpId,
                session.device.deviceId,
            )
            .header(command.toLong(), sequence, encryptedBody.size, session.sessionTicket)
    val extended =
        IclassWecomProtocol.ByteArrayBuilder()
            .also {
              it.bytes(header)
              it.bytes(IclassWecomProtocol.uint(12, 1))
              it.bytes(IclassWecomProtocol.uint(13, if (compressed) 1 else 0))
              it.bytes(
                  IclassWecomProtocol.blob(1003, ByteArray(16) { Random.nextInt(1, 256).toByte() })
              )
            }
            .toByteArray()
    val encryptedHeader = IclassWecomProtocol.aesEncrypt(session.hkey, extended)
    val frame =
        IclassWecomProtocol.encodeFrame(
            IclassWecomProtocol.FRAME_ENCRYPTED,
            encryptedHeader,
            encryptedBody,
        )
    val response =
        send(
            IclassWecomProtocol.COMMAND_BUSINESS,
            name,
            session.device.userId,
            encryptedHeader,
            frame,
        )
    val (marker, responseHeaderRaw, responseBody) = decodeFrame(response)
    val headerRaw =
        if (marker == IclassWecomProtocol.FRAME_ENCRYPTED) {
          IclassWecomProtocol.aesDecrypt(session.hkey, responseHeaderRaw)
        } else {
          responseHeaderRaw
        }
    val responseHeaderFields = IclassWecomProtocol.parseFields(headerRaw)
    if (responseHeaderFields.uint(5) != command.toLong()) {
      throw IclassWecomException(IclassWecomException.Stage.SESSION, "业务响应命令号不匹配")
    }
    val resultCode = responseHeaderFields.uint(7) ?: 0
    if (resultCode != 0L) {
      throw IclassWecomException(IclassWecomException.Stage.OAUTH, "业务响应返回失败: $resultCode")
    }
    val bodyRaw =
        if (marker == IclassWecomProtocol.FRAME_ENCRYPTED) {
          IclassWecomProtocol.aesDecrypt(session.sessionKey, responseBody)
        } else {
          responseBody
        }
    return if ((responseHeaderFields.uint(10) ?: 0) != 0L) zlibDecompress(bodyRaw) else bodyRaw
  }

  private suspend fun send(
      path: String,
      name: String,
      userId: Long,
      header: ByteArray,
      frame: ByteArray,
  ): ByteArray {
    val url = "${IclassWecomProtocol.ORIGIN}$path?inputf=pb&outputf=pb"
    val headers = buildMap {
      put("Content-Type", "application/x-protobuf")
      put("cgi_name", name)
      put("HeadHex", base64Encode(header))
      if (userId != 0L) put("uin", userId.toString())
    }
    return post(url, headers, frame)
  }

  private fun decodeFrame(data: ByteArray): Triple<Int, ByteArray, ByteArray> {
    if (data.size < 6) throw IclassWecomException(IclassWecomException.Stage.SESSION, "帧太短")
    val marker = data[0].toInt() and 0xff
    if (
        marker != IclassWecomProtocol.FRAME_PLAIN && marker != IclassWecomProtocol.FRAME_ENCRYPTED
    ) {
      throw IclassWecomException(IclassWecomException.Stage.SESSION, "帧标记异常: $marker")
    }
    if (data.last().toInt() and 0xff != marker) {
      throw IclassWecomException(IclassWecomException.Stage.SESSION, "帧尾标记不匹配")
    }
    val headerLength =
        ((data[1].toInt() and 0xff) shl 24) or
            ((data[2].toInt() and 0xff) shl 16) or
            ((data[3].toInt() and 0xff) shl 8) or
            (data[4].toInt() and 0xff)
    val header = data.copyOfRange(5, 5 + headerLength)
    val body = data.copyOfRange(5 + headerLength, data.size - 1)
    return Triple(marker, header, body)
  }

  private fun unixSeconds(): Long = (kotlin.time.Clock.System.now().toEpochMilliseconds() / 1000)

  private fun base64Encode(bytes: ByteArray): String {
    val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val out = StringBuilder()
    var index = 0
    while (index + 2 < bytes.size) {
      val n =
          ((bytes[index].toInt() and 0xff) shl 16) or
              ((bytes[index + 1].toInt() and 0xff) shl 8) or
              (bytes[index + 2].toInt() and 0xff)
      out.append(chars[(n ushr 18) and 63])
      out.append(chars[(n ushr 12) and 63])
      out.append(chars[(n ushr 6) and 63])
      out.append(chars[n and 63])
      index += 3
    }
    val remaining = bytes.size - index
    if (remaining == 1) {
      val n = (bytes[index].toInt() and 0xff) shl 16
      out.append(chars[(n ushr 18) and 63])
      out.append(chars[(n ushr 12) and 63])
      out.append("==")
    } else if (remaining == 2) {
      val n =
          ((bytes[index].toInt() and 0xff) shl 16) or ((bytes[index + 1].toInt() and 0xff) shl 8)
      out.append(chars[(n ushr 18) and 63])
      out.append(chars[(n ushr 12) and 63])
      out.append(chars[(n ushr 6) and 63])
      out.append('=')
    }
    return out.toString()
  }

  private fun zlibCompress(input: ByteArray): ByteArray =
      cn.edu.ubaa.api.plantform.PlatformZlib.compress(input)

  private fun zlibDecompress(input: ByteArray): ByteArray =
      cn.edu.ubaa.api.plantform.PlatformZlib.decompress(input)
}

internal data class IclassWecomConfig(val corpId: Long, val publicKeyDer: ByteArray)

internal data class IclassWecomLogin(
    val device: IclassWecomProtocol.DeviceInfo,
    val tgt: ByteArray,
    val tgtKey: ByteArray,
)

internal class IclassWecomSession(
    val device: IclassWecomProtocol.DeviceInfo,
    val tgt: ByteArray,
    val tgtKey: ByteArray,
    val sessionKey: ByteArray,
    val hkey: ByteArray,
    val sessionTicket: ByteArray,
) {
  var sequence: Long = 1
}
