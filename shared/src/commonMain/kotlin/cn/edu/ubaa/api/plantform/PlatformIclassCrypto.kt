package cn.edu.ubaa.api.plantform

/**
 * 平台相关的 SHA-256 / HMAC-SHA256 / AES-CBC(PKCS7) 原语。
 *
 * iClass 签到签名协议（企微 OAuth code → signSecret → HMAC-SHA256）与 i 北航原生协议的 AES-CBC-PKCS7 封包都需要
 * 这些能力；项目原有 [PlatformAesCbcNoPadding] 不带填充，不能直接用来封包，因此单独提供。
 */
internal expect object PlatformSha256Hmac {
  /** 对 [input] 求 SHA-256，返回 32 字节摘要。 */
  fun sha256(input: ByteArray): ByteArray

  /** 以 [key] 为密钥对 [input] 求 HMAC-SHA256，返回 32 字节摘要。 */
  fun hmacSha256(key: ByteArray, input: ByteArray): ByteArray
}

/** AES-128-CBC + PKCS7 填充（i 北航原生协议封包用；与 [PlatformAesCbcNoPadding] 的异或是填充处理）。 */
internal expect object PlatformAesCbcPkcs7 {
  fun encrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray

  fun decrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray
}
