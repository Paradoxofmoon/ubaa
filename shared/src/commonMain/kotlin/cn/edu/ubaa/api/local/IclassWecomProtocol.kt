package cn.edu.ubaa.api.local

import cn.edu.ubaa.api.plantform.PlatformAesCbcPkcs7
import cn.edu.ubaa.api.plantform.PlatformRsaPkcs1Encrypt
import cn.edu.ubaa.api.plantform.PlatformSha256Hmac
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * iClass 扫码签到签名协议（2026-12 起生效，源自 UBAA 上游 `crates/ubaa_core/src/features/signin/scan.rs`）。
 *
 * 流程：企业微信 OAuth code → `get_sign_secret.action?code=` → `taskid` + `signSecret` → 计算 `signature =
 * hex(HMAC_SHA256(key = signSecret, msg = "JYDSIGN" + taskid + nonce + "stu_scan_sign"))` → `POST
 * /app/course/stu_scan_sign.action?courseSchedId=&timestamp=&id=&taskid=&nonce=&signature=`。
 *
 * 注意：本条链路的接口不需要也不接受只带旧 `id` 的提交（旧协议已停用）， 企微 OAuth code 是 `get_sign_secret` 的硬前置条件，无法伪造（服务端会向企微校验）。
 */
internal object IclassScanSignProtocol {
  /** 企微 OAuth 授权地址（`snsapi_base`，静默授权，回调 iClass 首页并携带 code）。 */
  const val WECOM_OAUTH_URL =
      "https://open.weixin.qq.com/connect/oauth2/authorize?appid=ww11558f83e7dcb7cb" +
          "&redirect_uri=https%3A%2F%2Ficlass.buaa.edu.cn%3A8346%2F%3Ftype%3DjumpMyCenter%23%2FMyCenter" +
          "&response_type=code&scope=snsapi_base&state=STATE&agentid=1000191#wechat_redirect"

  const val SCAN_SIGN_PATH = "/app/course/stu_scan_sign.action"
  const val SIGN_SECRET_PATH = "/app/course/get_sign_secret.action"

  /** 签名素材铭文（HMAC 消息按此顺序拼接，不得改动）。 */
  private val SIGN_PREFIX = "JYDSIGN".encodeToByteArray()
  private val SIGN_SUFFIX = "stu_scan_sign".encodeToByteArray()

  /**
   * 计算签到签名：`hex(HMAC_SHA256(signSecret, "JYDSIGN" + taskid + nonce + "stu_scan_sign"))`。
   *
   * @param signSecret 32 位密钥（`get_sign_secret` 返回的 `signSecret` 字段）。
   * @param taskid `get_sign_secret` 返回的 `taskid`。
   * @param nonce 8 位随机字母数字。
   * @return 64 位小写十六进制签名字符串。
   */
  fun sign(signSecret: String, taskid: String, nonce: String): String {
    val key = signSecret.encodeToByteArray()
    val message = SIGN_PREFIX + taskid.encodeToByteArray() + nonce.encodeToByteArray() + SIGN_SUFFIX
    return PlatformSha256Hmac.hmacSha256(key, message).joinToString("") { byte ->
      byte.toUByte().toString(16).padStart(2, '0')
    }
  }

  /** 生成 8 位随机字母数字 nonce（每次提交都换新的）。 */
  fun randomNonce(): String {
    val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    return buildString(8) { repeat(8) { append(chars[Random.nextInt(chars.length)]) } }
  }

  /** 从企微回调 URL 中取出 `code` 查询参数；没有则返回 null。 */
  fun extractOAuthCode(callbackUrl: String): String? {
    val query = callbackUrl.substringAfter('?', missingDelimiterValue = "").substringBefore('#')
    if (query.isBlank()) return null
    return query.split('&').firstNotNullOfOrNull { part ->
      val key = part.substringBefore('=', missingDelimiterValue = part)
      if (!key.equals("code", ignoreCase = true)) return@firstNotNullOfOrNull null
      part.substringAfter('=', missingDelimiterValue = "").takeIf { it.isNotBlank() }
    }
  }
}

/**
 * i 北航（企微桌面客户端）原生协议：为 `get_sign_secret` 取企微 OAuth code 用。
 *
 * 只跑在本机可以访问 `qywx.buaa.edu.cn` 的环境（直连/校园网）；WebVPN/JS/Wasm 平台不支持（AE S 原语不可用）。 完整流程见
 * [IclassWecomClient]：
 * 1. `GET client_corp_conf` → `corp_id` + `corprsa` 公钥（DER，base64）；
 * 2. 原生登录（命令 5006 `ad_domain_login_task`，RSA PKCS#1 v1.5 分块加密）→ `user_id` + `tgt` + `tgt_key`；
 * 3. `get_st`（3004）→ `session_key` + `session_ticket`；`get_hkey`（10）→ `hkey`；
 * 4. 业务帧（命令 131 `check_oauth2`，`/cgi-bin/`）→ 回调 URL（含 `code`）。
 */
internal object IclassWecomProtocol {
  const val ORIGIN = "https://qywx.buaa.edu.cn"
  const val VERSION = "3.5.0.4370"
  const val CONFIG_URL =
      "$ORIGIN/wework_admin/client_corp_conf?version=2&platform=windows&app_version=$VERSION&agency=beihang&is_pad=0"

  const val COMMAND_UNKEY = "/cgi-bin/unkey"
  const val COMMAND_BUSINESS = "/cgi-bin/"

  const val CMD_AD_DOMAIN_LOGIN_TASK = 5006
  const val CMD_GET_ST = 3004
  const val CMD_GET_HKEY = 10
  const val CMD_CHECK_OAUTH2 = 131
  const val CMD_CHECK_LOGIN_STATUS = 2251

  const val FRAME_PLAIN = 0x1F
  const val FRAME_ENCRYPTED = 0x2F

  /** 二进制帧编码：`[marker][headerLen(4B 大端)][header][body][marker]`（起止标记相同）。 */
  fun encodeFrame(marker: Int, header: ByteArray, body: ByteArray): ByteArray {
    val output = ByteArray(6 + header.size + body.size)
    output[0] = marker.toByte()
    output[1] = (header.size ushr 24).toByte()
    output[2] = (header.size ushr 16).toByte()
    output[3] = (header.size ushr 8).toByte()
    output[4] = header.size.toByte()
    header.copyInto(output, 5)
    body.copyInto(output, 5 + header.size)
    output[output.lastIndex] = marker.toByte()
    return output
  }

  /** 把 protobuf 风格的 varint 字段编码进缓冲区：`field << 3 | wireType`。 */
  fun uint(field: Int, value: Int): ByteArray = uint(field, value.toLong())

  fun uint(field: Int, value: Long): ByteArray {
    val out = ByteArrayBuilder()
    out.varint(field.toLong() shl 3)
    out.varint(value)
    return out.toByteArray()
  }

  /** blob（length-delimited）字段：`field << 3 | 2` + varint 长度 + 字节。 */
  fun blob(field: Int, value: ByteArray): ByteArray {
    val out = ByteArrayBuilder()
    out.varint((field.toLong() shl 3) or 2L)
    out.varint(value.size.toLong())
    out.bytes(value)
    return out.toByteArray()
  }

  fun blob(field: Int, value: String): ByteArray = blob(field, value.encodeToByteArray())

  fun varint(value: Long): ByteArray {
    val out = ByteArrayBuilder()
    out.varint(value)
    return out.toByteArray()
  }

  /** 解析 varint 字段表：返回 field → (wireType, bytes) 的原始映射。 */
  fun parseFields(data: ByteArray): Map<Int, ParsedField> {
    val result = LinkedHashMap<Int, ParsedField>()
    var index = 0
    while (index < data.size) {
      val tag = readVarint(data, index).also { index = it.second }.first
      val field = (tag ushr 3).toInt()
      when ((tag and 7L).toInt()) {
        0 -> {
          val (value, next) = readVarint(data, index)
          index = next
          result[field] = ParsedField.Uint(value)
        }
        1 -> {
          index += 8
          result[field] = ParsedField.Fixed
        }
        2 -> {
          val (length, next) = readVarint(data, index)
          index = next
          val value = data.copyOfRange(index, index + length.toInt())
          index += length.toInt()
          result[field] = ParsedField.Blob(value)
        }
        5 -> {
          index += 4
          result[field] = ParsedField.Fixed
        }
        else -> error("unsupported wire type ${tag and 7L}")
      }
    }
    return result
  }

  private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int> {
    var value = 0L
    var shift = 0
    var index = start
    while (index < data.size) {
      val byte = data[index].toInt() and 0xff
      index++
      value = value or ((byte and 0x7f).toLong() shl shift)
      if (byte < 128) return value to index
      shift += 7
    }
    error("truncated varint")
  }

  /** FNV-1a 32 位哈希（AES 封包的完整性校验）。 */
  fun fnv1a(data: ByteArray): Int {
    var hash = -0x7ee3623b // 0x811C9DC5
    for (byte in data) {
      hash = (hash xor (byte.toInt() and 0xff)) * 0x01000193
    }
    return hash
  }

  /** AES-CBC-PKCS7 封包 + 内置完整性：`[IV(16)][密文]`。 */
  @OptIn(ExperimentalEncodingApi::class)
  fun aesEncrypt(key: ByteArray, payload: ByteArray): ByteArray {
    val iv = ByteArray(16) { Random.nextInt(1, 256).toByte() }
    val nonce = Random.nextInt(0, 32768)
    val plain =
        ByteArrayBuilder()
            .also {
              it.bytes(payload)
              it.bytes(
                  byteArrayOf(
                      (nonce and 0xff).toByte(),
                      (nonce ushr 8 and 0xff).toByte(),
                      (nonce ushr 16 and 0xff).toByte(),
                      (nonce ushr 24 and 0xff).toByte(),
                  )
              )
            }
            .toByteArray()
    val checksum = fnv1a(plain)
    val body =
        plain +
            byteArrayOf(
                (checksum ushr 24).toByte(),
                (checksum ushr 16).toByte(),
                (checksum ushr 8).toByte(),
                checksum.toByte(),
            )
    return iv + PlatformAesCbcPkcs7.encrypt(body, key, iv)
  }

  /** 解开 [aesEncrypt] 的封包并校验完整性。 */
  fun aesDecrypt(key: ByteArray, envelope: ByteArray): ByteArray {
    if (envelope.size < 32 || envelope.size % 16 != 0) error("invalid AES envelope")
    val iv = envelope.copyOfRange(0, 16)
    val ciphertext = envelope.copyOfRange(16, envelope.size)
    val clear = PlatformAesCbcPkcs7.decrypt(ciphertext, key, iv)
    if (clear.size < 8) error("invalid AES plaintext")
    val payloadSize = clear.size - 4
    val body = clear.copyOfRange(0, payloadSize)
    val stored = clear.copyOfRange(payloadSize, payloadSize + 4)
    val expected =
        byteArrayOf(
            (fnv1a(body) ushr 24).toByte(),
            (fnv1a(body) ushr 16).toByte(),
            (fnv1a(body) ushr 8).toByte(),
            fnv1a(body).toByte(),
        )
    if (!expected.contentEquals(stored)) error("AES checksum mismatch")
    return body.copyOfRange(0, body.size - 4)
  }

  /** RSA PKCS#1 v1.5 分块加密：每块最大 `keySize - 11` 字节（2048 位密钥 → 245 字节）。 */
  fun rsaEncryptChunked(
      payload: ByteArray,
      publicKeyDer: ByteArray,
      keyBytes: Int = 256,
  ): ByteArray {
    val maxChunk = keyBytes - 11
    val out = ByteArrayBuilder()
    var offset = 0
    while (offset < payload.size) {
      val end = minOf(offset + maxChunk, payload.size)
      out.bytes(PlatformRsaPkcs1Encrypt.encrypt(payload.copyOfRange(offset, end), publicKeyDer))
      offset = end
    }
    return out.toByteArray()
  }

  sealed interface ParsedField {
    data class Uint(val value: Long) : ParsedField

    data class Blob(val value: ByteArray) : ParsedField

    data object Fixed : ParsedField
  }

  /** 设备描述（`cli_info` 字段 1 + 设备 id 等，全系统一致）。 */
  data class DeviceInfo(
      val userId: Long,
      val corpId: Long,
      val deviceId: String,
  ) {
    fun cliInfo(): ByteArray =
        ByteArrayBuilder()
            .also {
              it.bytes(blob(1, "6"))
              it.bytes(uint(2, userId))
              it.bytes(blob(3, ""))
              it.bytes(blob(4, deviceId))
              it.bytes(uint(5, 65537))
              it.bytes(blob(6, VERSION))
              it.bytes(blob(7, "UBAA"))
              it.bytes(blob(1008, "Windows-10-10.0.19045-SP0"))
              it.bytes(blob(1011, "8388608"))
              it.bytes(blob(1012, "0"))
            }
            .toByteArray()

    fun header(command: Long, sequence: Long, length: Int, sessionTicket: ByteArray): ByteArray =
        ByteArrayBuilder()
            .also {
              it.bytes(uint(1, 1))
              it.bytes(uint(2, 6))
              it.bytes(uint(3, userId))
              it.bytes(uint(4, 65537))
              it.bytes(uint(5, command))
              it.bytes(uint(6, sequence))
              it.bytes(uint(7, length.toLong()))
              it.bytes(blob(8, deviceId))
              it.bytes(blob(9, VERSION))
              it.bytes(uint(10, corpId))
              it.bytes(blob(11, sessionTicket))
              it.bytes(uint(15, 0))
              it.bytes(blob(1001, "WXWorkLocal"))
              it.bytes(blob(1002, "x64"))
              it.bytes(blob(1004, ByteArray(0)))
            }
            .toByteArray()
  }

  @OptIn(ExperimentalUuidApi::class) fun newDeviceId(): String = Uuid.random().toString()

  /** 简易可增长字节缓冲。 */
  class ByteArrayBuilder {
    private var buffer = ByteArray(64)
    private var size = 0

    private fun ensure(extra: Int) {
      if (size + extra <= buffer.size) return
      var next = buffer.size * 2
      while (next < size + extra) next *= 2
      buffer = buffer.copyOf(next)
    }

    fun bytes(value: ByteArray) {
      ensure(value.size)
      value.copyInto(buffer, size)
      size += value.size
    }

    fun varint(value: Long) {
      var current = value
      while (current >= 128) {
        ensure(1)
        buffer[size++] = ((current and 0x7f) or 0x80).toByte()
        current = current ushr 7
      }
      ensure(1)
      buffer[size++] = current.toByte()
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)
  }
}

@OptIn(ExperimentalEncodingApi::class)
internal fun decodeCorpRsaPublicKey(certificateInfoJson: String): ByteArray {
  // certificateinfo 的 content 形如 "certver=..&corprsa=<base64>&expiredtime=.."
  val marker = "corprsa="
  val start = certificateInfoJson.indexOf(marker)
  if (start < 0) error("corprsa not found")
  val rest = certificateInfoJson.substring(start + marker.length)
  val base64 = rest.substringBefore('&').substringBefore('"')
  return Base64.decode(base64)
}

internal typealias WecomParsedFields = Map<Int, IclassWecomProtocol.ParsedField>

internal fun WecomParsedFields.uint(field: Int): Long? =
    (this[field] as? IclassWecomProtocol.ParsedField.Uint)?.value

internal fun WecomParsedFields.blob(field: Int): ByteArray? =
    (this[field] as? IclassWecomProtocol.ParsedField.Blob)?.value

internal fun WecomParsedFields.requiredBlob(field: Int): ByteArray =
    blob(field) ?: error("missing field $field")
