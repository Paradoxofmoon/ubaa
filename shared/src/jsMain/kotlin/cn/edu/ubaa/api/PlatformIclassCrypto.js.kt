package cn.edu.ubaa.api.plantform

internal actual object PlatformSha256Hmac {
  actual fun sha256(input: ByteArray): ByteArray =
      error("iClass 签到签名（SHA-256）在 JS 平台不可用")

  actual fun hmacSha256(key: ByteArray, input: ByteArray): ByteArray =
      error("iClass 签到签名（HMAC-SHA256）在 JS 平台不可用")
}

internal actual object PlatformAesCbcPkcs7 {
  actual fun encrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
      error("iClass 原生协议 AES-CBC 在 JS 平台不可用")

  actual fun decrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
      error("iClass 原生协议 AES-CBC 在 JS 平台不可用")
}
