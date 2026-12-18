package cn.edu.ubaa.api.network

import io.ktor.client.plugins.logging.Logger

/**
 * Ktor 请求日志的自定义 [Logger]。
 *
 * Ktor 默认 logger 会原样输出完整请求 URL（含 `phone=<base64 学号>`、`stuNo`、`ticket` 等查询参数）， 绕过
 * [redactUrlForLog]。这里改为统一经 [platformLog] 的 `HTTP` tag 输出，并先对文本中所有 URL 的 query/fragment 脱敏； 仅保留
 * method/status 等排障所需信息。release（[platformLogEnabled] 为 false）下不输出。
 */
internal class RedactingHttpLogger(
    private val sink: (tag: String, message: String) -> Unit = { tag, message ->
      platformLog(tag, message)
    },
) : Logger {
  override fun log(message: String) {
    if (!platformLogEnabled) return
    sink("HTTP", redactUrlsInLogText(message))
  }
}
