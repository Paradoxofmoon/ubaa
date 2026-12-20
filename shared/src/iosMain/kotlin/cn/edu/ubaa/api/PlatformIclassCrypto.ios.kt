package cn.edu.ubaa.api.plantform

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.CCHmac
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCAlgorithmHMAC
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionPKCS7Padding
import platform.CoreCrypto.kCCSuccess

internal actual object PlatformSha256Hmac {
  actual fun sha256(input: ByteArray): ByteArray {
    val source = if (input.isEmpty()) byteArrayOf(0) else input
    val digest = ByteArray(CC_SHA256_DIGEST_LENGTH.toInt())
    source.usePinned { sourcePinned ->
      digest.usePinned { digestPinned ->
        CC_SHA256(
            sourcePinned.addressOf(0),
            input.size.convert(),
            digestPinned.addressOf(0).reinterpret<UByteVar>(),
        )
      }
    }
    return digest
  }

  actual fun hmacSha256(key: ByteArray, input: ByteArray): ByteArray {
    val source = if (input.isEmpty()) byteArrayOf(0) else input
    val safeKey = if (key.isEmpty()) byteArrayOf(0) else key
    val digest = ByteArray(CC_SHA256_DIGEST_LENGTH.toInt())
    source.usePinned { sourcePinned ->
      safeKey.usePinned { keyPinned ->
        digest.usePinned { digestPinned ->
          CCHmac(
              kCCAlgorithmHMAC,
              keyPinned.addressOf(0),
              key.size.convert(),
              sourcePinned.addressOf(0),
              input.size.convert(),
              digestPinned.addressOf(0),
          )
        }
      }
    }
    return digest
  }
}

internal actual object PlatformAesCbcPkcs7 {
  actual fun encrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
      runCipher(kCCEncrypt, input, key, iv)

  actual fun decrypt(input: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
      runCipher(kCCDecrypt, input, key, iv)

  private fun runCipher(
      operation: UInt,
      input: ByteArray,
      key: ByteArray,
      iv: ByteArray,
  ): ByteArray {
    val output = ByteArray(input.size + 16)
    return memScoped {
      val outputLength: CPointer<ULongVar> = alloc<ULongVar>().ptr
      val status =
          input.usePinned { inputPinned ->
            key.usePinned { keyPinned ->
              iv.usePinned { ivPinned ->
                output.usePinned { outputPinned ->
                  CCCrypt(
                      operation,
                      kCCAlgorithmAES,
                      kCCOptionPKCS7Padding.convert(),
                      keyPinned.addressOf(0),
                      key.size.convert(),
                      ivPinned.addressOf(0),
                      inputPinned.addressOf(0),
                      input.size.convert(),
                      outputPinned.addressOf(0),
                      output.size.convert(),
                      outputLength,
                  )
                }
              }
            }
          }
      if (status != kCCSuccess) {
        error("AES/CBC operation failed with status $status")
      }
      output.copyOf(outputLength.pointed.value.toInt())
    }
  }
}
