package cn.edu.ubaa.api.local

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType

/**
 * 企微原生协议（`qywx.buaa.edu.cn`）的 HTTP 桥： 把 [IclassWecomClient] 的 `(url, headers, body)` 调用落到项目现有 Ktor
 * 客户端上。
 *
 * 注意：企微网关**不走** WebVPN 包装（直连校园网/校外可达，见 `tests/` 验证）；所以直接用 `LocalUpstreamClientProvider.shared()`
 * 并给绝对 URL，不再经过 `localUpstreamUrl`。
 */
internal fun defaultWecomPost(): suspend (String, Map<String, String>, ByteArray) -> ByteArray =
    { url, headers, body ->
      val response =
          LocalUpstreamClientProvider.shared().post(url) {
            contentType(ContentType.parse("application/x-protobuf"))
            headers.forEach { (key, value) -> header(key, value) }
            setBody(
                object : OutgoingContent.ByteArrayContent() {
                  override val contentType: ContentType =
                      ContentType.parse("application/x-protobuf")

                  override fun bytes(): ByteArray = body
                }
            )
          }
      response.body<ByteArray>()
    }

/**
 * 企微配置接口只接受 GET（POST 会返回 HTML 错误页），所以单独一条 GET 通道。
 * 其余原生协议请求（`/cgi-bin/unkey`、`/cgi-bin/`）走 POST + protobuf。
 */
internal fun defaultWecomGet(): suspend (String, Map<String, String>) -> ByteArray =
    { url, headers ->
      val response =
          LocalUpstreamClientProvider.shared().get(url) {
            headers.forEach { (key, value) -> header(key, value) }
          }
      response.body<ByteArray>()
    }

internal fun createWecomClient(): IclassWecomClient =
    IclassWecomClient(post = defaultWecomPost(), get = defaultWecomGet())
