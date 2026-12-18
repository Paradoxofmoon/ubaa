package cn.edu.ubaa.ui.screens.bykc

/**
 * 博雅课程简介的 HTML → 纯文本清理。
 *
 * 只处理课程简介里常见的标签/实体：`<br>` 转换行、`</p>` 转空行、其余标签直接去掉，再解码常见实体并压缩多余空行。
 * 不执行也不保留任何脚本/样式内容（标签整体剥离，保留其文字）。
 */
internal fun bykcDescriptionToPlainText(html: String): String {
  if (html.isBlank()) return ""
  return html
      .replace(Regex("(?i)<br\\s*/?>"), "\n")
      .replace(Regex("(?i)</p\\s*>"), "\n\n")
      .replace(Regex("(?i)<p(\\s[^>]*)?>"), "\n\n")
      .replace(Regex("<[^>]+>"), "")
      .replace("&nbsp;", " ")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
      .lines()
      .joinToString("\n") { it.trimEnd() }
      .replace(Regex("\n{3,}"), "\n\n")
      .trim()
}
