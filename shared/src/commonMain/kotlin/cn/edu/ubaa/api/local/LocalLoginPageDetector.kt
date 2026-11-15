package cn.edu.ubaa.api.local

import io.ktor.http.HttpStatusCode

/**
 * 校内系统的「登录页 / 会话失效」判定。
 *
 * 之前这段启发式在 8 个 `Local*Api` 里各抄了一份（有的要求 HTML 前缀、有的只看关键字、有的多了 401 分支），
 * 学校一改登录页就得挨个改，且容易改漏。统一到这里，各调用方按自己需要的**宽严**选方法：
 *
 * | 方法                  | 语义                | 典型用法                                 |
 * |---------------------|-------------------|--------------------------------------|
 * | [isLoginPageStrict] | 必须是 HTML 且带登录表单特征 | 返回体本来就该是 HTML 的接口（希冀、评教、博雅、课堂查询、校园网） |
 * | [isLoginPage]       | HTML **或** 登录表单特征 | 返回体本该是 JSON，出现任一特征就认为被踢到登录页（校园卡、UC）  |
 * | [hasLoginMarker]    | 只看登录表单特征，不看 HTML  | 接口可能返回无 DOCTYPE 的片段（成绩）              |
 *
 * 判定要素：
 * - CAS 登录页一定带 `input name="execution"`（统一身份认证表单的隐藏字段）；
 * - 页面标题/正文含「统一身份认证」；
 * - 返回体以 `<!DOCTYPE html` / `<html` 开头。
 */
internal object LocalLoginPageDetector {
  private const val EXECUTION_FIELD = "input name=\"execution\""
  private const val SSO_TITLE = "统一身份认证"

  /** 返回体是否是一个 HTML 文档（只看开头，避免正文里出现 `<html` 字样就误判）。 */
  fun looksLikeHtml(body: String): Boolean {
    val trimmed = body.trimStart()
    return trimmed.startsWith("<!DOCTYPE html", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true)
  }

  /** 返回体是否带 CAS 登录表单特征。 */
  fun hasLoginMarker(body: String): Boolean =
      body.contains(EXECUTION_FIELD) || body.contains(SSO_TITLE, ignoreCase = true)

  /** 宽判定：HTML **或** 带登录表单特征。 */
  fun isLoginPage(body: String): Boolean = looksLikeHtml(body) || hasLoginMarker(body)

  /** 严判定：必须是 HTML **且** 带登录表单特征。 */
  fun isLoginPageStrict(body: String): Boolean = looksLikeHtml(body) && hasLoginMarker(body)

  /**
   * 会话是否失效。
   *
   * @param status 响应状态码，401 直接判失效。
   * @param finalUrl 最终请求地址，落到 SSO 域说明被重定向到登录流程。
   * @param body 响应体。
   * @param strict 是否使用严判定，见类注释。
   */
  fun isSessionExpired(
      status: HttpStatusCode,
      finalUrl: String,
      body: String,
      strict: Boolean = false,
  ): Boolean {
    if (status == HttpStatusCode.Unauthorized) return true
    if (localIsSsoUrl(finalUrl)) return true
    return if (strict) isLoginPageStrict(body) else isLoginPage(body)
  }
}
