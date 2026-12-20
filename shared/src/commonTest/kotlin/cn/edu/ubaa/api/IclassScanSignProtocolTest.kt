package cn.edu.ubaa.api

import cn.edu.ubaa.api.local.IclassScanSignProtocol
import cn.edu.ubaa.api.local.IclassWecomProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 企微 OAuth 签名协议（`get_sign_secret` + HMAC）的纯逻辑单测：不触网。 */
class IclassScanSignProtocolTest {
  @Test
  fun `hmac signature matches reference vector`() {
    // 参考向量：Python hmac.new(b"0123...cdef", digestmod=sha256)
    //   msg = "JYDSIGN" + "T123" + "NONCE123" + "stu_scan_sign"
    val signature =
        IclassScanSignProtocol.sign(
            signSecret = "0123456789abcdef0123456789abcdef",
            taskid = "T123",
            nonce = "NONCE123",
        )
    assertEquals(
        "f4f9d93f253f83b17e2ceabe8f5ca9944aabb6c3578ccf1ec016b665072dcc24",
        signature,
    )
  }

  @Test
  fun `random nonce is 8 alphanumeric characters`() {
    val nonce = IclassScanSignProtocol.randomNonce()
    assertEquals(8, nonce.length)
    assertTrue(nonce.all { it.isLetterOrDigit() })
  }

  @Test
  fun `extract oauth code from callback url`() {
    val code =
        IclassScanSignProtocol.extractOAuthCode(
            "https://iclass.buaa.edu.cn:8346/?type=jumpMyCenter&code=ABCDEF123456#/MyCenter"
        )
    assertEquals("ABCDEF123456", code)
    assertNull(IclassScanSignProtocol.extractOAuthCode("https://iclass.buaa.edu.cn:8346/"))
    assertNull(IclassScanSignProtocol.extractOAuthCode("https://x/?code="))
  }

  @Test
  fun `wecom wire encodes uint and blob fields`() {
    val encoded = IclassWecomProtocol.uint(3, 5006) + IclassWecomProtocol.blob(8, "abc")
    val fields = IclassWecomProtocol.parseFields(encoded)
    assertEquals(5006L, fields[3]?.let { (it as IclassWecomProtocol.ParsedField.Uint).value })
    assertEquals("abc", (fields[8] as IclassWecomProtocol.ParsedField.Blob).value.decodeToString())
  }

  @Test
  fun `wecom frame roundtrip keeps marker and header length`() {
    val header = byteArrayOf(1, 2, 3)
    val body = byteArrayOf(9, 8)
    val frame = IclassWecomProtocol.encodeFrame(IclassWecomProtocol.FRAME_PLAIN, header, body)
    assertEquals(IclassWecomProtocol.FRAME_PLAIN, frame[0].toInt())
    assertEquals(IclassWecomProtocol.FRAME_PLAIN, frame[frame.lastIndex].toInt())
    assertEquals(
        3,
        ((frame[1].toInt() and 0xff) shl 24) or
            ((frame[2].toInt() and 0xff) shl 16) or
            ((frame[3].toInt() and 0xff) shl 8) or
            (frame[4].toInt() and 0xff),
    )
  }

  @Test
  fun `wecom aes envelope roundtrips with integrity check`() {
    val key = ByteArray(16) { (it + 1).toByte() }
    val plain = "hello-wecom".encodeToByteArray()
    val envelope = IclassWecomProtocol.aesEncrypt(key, plain)
    assertNotNull(envelope)
    assertTrue(envelope.size % 16 == 0)
    val decrypted = IclassWecomProtocol.aesDecrypt(key, envelope)
    assertEquals("hello-wecom", decrypted.decodeToString())
  }
}
