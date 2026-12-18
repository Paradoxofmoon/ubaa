package cn.edu.ubaa.api.network

/** 平台日志输出开关。release 构建下由应用入口(Debuggable 判断)关闭以提升性能。 Android 走 Log.d/e，其他平台走 println。 */
var platformLogEnabled: Boolean = true

/** 平台日志输出。Android 走 Log.d，JVM 走 println。 */
expect fun platformLog(tag: String, message: String)

/** 日志脱敏：去掉 URL 的 query 与 fragment，避免 ticket、sessionId、token 等凭证进入日志。 */
internal fun redactUrlForLog(url: String?): String? =
    url?.substringBefore('#')?.substringBefore('?')

/**
 * 日志文本脱敏：把文本中所有 http(s) URL 的 query/fragment 替换为 `?<redacted>`，保留主机、路径与其余文本。
 *
 * 用于 Ktor 请求日志、异常 message 等可能内嵌完整 URL 的日志文本；`redactUrlForLog` 只适用于整段文本就是单个 URL 的场景。
 */
internal fun redactUrlsInLogText(text: String): String {
  if (text.isEmpty()) return text
  val out = StringBuilder(text.length)
  var cursor = 0
  while (cursor < text.length) {
    val start = nextHttpUrlStart(text, cursor)
    if (start < 0) {
      out.append(text, cursor, text.length)
      break
    }
    out.append(text, cursor, start)
    var end = start
    while (end < text.length && !text[end].isWhitespace()) end++
    val token = text.substring(start, end)
    val cut = token.indexOfFirst { it == '?' || it == '#' }
    if (cut >= 0) {
      out.append(token, 0, cut).append("?<redacted>")
    } else {
      out.append(token)
    }
    cursor = end
  }
  return out.toString()
}

private fun nextHttpUrlStart(text: String, from: Int): Int {
  val http = text.indexOf("http://", from, ignoreCase = true)
  val https = text.indexOf("https://", from, ignoreCase = true)
  return when {
    http < 0 -> https
    https < 0 -> http
    else -> minOf(http, https)
  }
}

/**
 * 日志用 URL 摘要：http(s) 只保留去 query 后的地址并截断；其它 scheme（如 `data:` 内联图片、`javascript:`）只记录 scheme
 * 与长度，绝不输出内容本身。
 */
internal fun summarizeUrlForLog(url: String?, maxLength: Int = 80): String {
  if (url.isNullOrBlank()) return "blank"
  val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
  if (scheme != "http" && scheme != "https") {
    return "scheme=${scheme.ifBlank { "unknown" }} len=${url.length}"
  }
  val redacted = redactUrlForLog(url) ?: return "scheme=$scheme len=${url.length}"
  val preview = if (redacted.length <= maxLength) redacted else redacted.take(maxLength) + "…"
  return "$preview (len=${url.length})"
}
