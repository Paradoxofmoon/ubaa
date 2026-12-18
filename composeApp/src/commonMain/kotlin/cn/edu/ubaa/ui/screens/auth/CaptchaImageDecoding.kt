package cn.edu.ubaa.ui.screens.auth

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 解码验证码图片的 Base64 文本。
 *
 * 兼容 `data:image/jpeg;base64,xxxx` 形式与裸 Base64，忽略空白换行并补齐缺失的填充符； 数据非法时返回 null（界面展示「加载失败」），避免在
 * composition 中直接抛异常导致整页崩溃。
 */
@OptIn(ExperimentalEncodingApi::class)
internal fun decodeCaptchaImageBase64(raw: String?): ByteArray? {
  val payload =
      raw
          ?.substringAfter("base64,", raw)
          ?.filterNot { it.isWhitespace() }
          ?.takeIf { it.isNotEmpty() }
          ?: return null
  val padded = payload + "=".repeat((4 - payload.length % 4) % 4)
  return runCatching { Base64.decode(padded) }.getOrNull()?.takeIf { it.isNotEmpty() }
}
