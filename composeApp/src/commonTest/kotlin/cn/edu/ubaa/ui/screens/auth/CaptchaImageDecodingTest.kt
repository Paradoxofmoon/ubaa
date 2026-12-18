package cn.edu.ubaa.ui.screens.auth

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalEncodingApi::class)
class CaptchaImageDecodingTest {

  private val sampleBytes = byteArrayOf(0x01, 0x02, 0x03, 0x7F, 0x40, 0x55)
  private val sampleBase64 = Base64.encode(sampleBytes)

  @Test
  fun `decodes data uri image`() {
    assertContentEquals(
        sampleBytes,
        decodeCaptchaImageBase64("data:image/jpeg;base64,$sampleBase64"),
    )
  }

  @Test
  fun `decodes raw base64 without data uri prefix`() {
    assertContentEquals(sampleBytes, decodeCaptchaImageBase64(sampleBase64))
  }

  @Test
  fun `ignores whitespace and line breaks inside payload`() {
    val wrapped = sampleBase64.chunked(4).joinToString("\n  ")
    assertContentEquals(
        sampleBytes,
        decodeCaptchaImageBase64("data:image/png;base64,$wrapped"),
    )
  }

  @Test
  fun `accepts base64 without trailing padding`() {
    val unpadded = sampleBase64.trimEnd('=')
    assertNotNull(decodeCaptchaImageBase64(unpadded))
    assertContentEquals(sampleBytes, decodeCaptchaImageBase64(unpadded))
  }

  @Test
  fun `returns null instead of throwing for malformed payload`() {
    assertNull(decodeCaptchaImageBase64("data:image/jpeg;base64,@@not-base64@@"))
    assertNull(decodeCaptchaImageBase64("A"))
  }

  @Test
  fun `returns null for blank or missing payload`() {
    assertNull(decodeCaptchaImageBase64(null))
    assertNull(decodeCaptchaImageBase64(""))
    assertNull(decodeCaptchaImageBase64("   "))
    assertNull(decodeCaptchaImageBase64("data:image/jpeg;base64,"))
  }
}
