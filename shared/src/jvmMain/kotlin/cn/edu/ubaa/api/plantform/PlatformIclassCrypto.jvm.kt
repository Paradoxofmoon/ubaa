package cn.edu.ubaa.api.plantform

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal actual object PlatformSha256Hmac {
  actual fun sha256(input: ByteArray): ByteArray =
      MessageDigest.getInstance("SHA-256").digest(input)

  actual fun hmacSha256(key: ByteArray, input: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    return mac.doFinal(input)
  }
}

internal actual object PlatformAesCbcPkcs7 {
  actual fun encrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
      runCipher(Cipher.ENCRYPT_MODE, input, key, iv)

  actual fun decrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
      runCipher(Cipher.DECRYPT_MODE, input, key, iv)

  private fun runCipher(mode: Int, input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
    cipher.init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
    return cipher.doFinal(input)
  }
}
