package cn.edu.ubaa.api.plantform

internal actual object PlatformSha256Hmac {
  actual fun sha256(input: ByteArray): ByteArray =
      error("iClass 签到签名在 iOS 未实现（仅 Android/JVM 支持）")

  actual fun hmacSha256(key: ByteArray, input: ByteArray): ByteArray =
      error("iClass 签到签名在 iOS 未实现（仅 Android/JVM 支持）")
}

internal actual object PlatformAesCbcPkcs7 {
  actual fun encrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
      error("iClass 原生协议 AES-CBC 在 iOS 未实现")

  actual fun decrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
      error("iClass 原生协议 AES-CBC 在 iOS 未实现")
}
