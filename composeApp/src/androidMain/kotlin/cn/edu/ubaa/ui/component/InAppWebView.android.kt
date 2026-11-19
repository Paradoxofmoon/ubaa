package cn.edu.ubaa.ui.component

import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import cn.edu.ubaa.api.network.platformLog

/**
 * 把 weixin:// / alipays:// 等自定义 scheme 交给系统唤起。
 *
 * 之前这里用 `runCatching {}` 静默吞掉异常，导致「点支付没反应」时完全没有线索；现在失败会打日志。
 */
private fun launchScheme(context: android.content.Context, target: String): Boolean =
    runCatching {
          val intent =
              Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          context.startActivity(intent)
        }
        .onFailure {
          platformLog(
              "PAY",
              "startActivity 失败: ${it::class.simpleName} ${it.message} target=${target.take(120)}",
          )
        }
        .isSuccess

@Composable
actual fun InAppWebView(
    url: String,
    modifier: Modifier,
    injectJsOnLoad: String?,
    cookies: List<String>,
    domainCookies: List<Pair<String, String>>,
    onSchemeUrl: ((String) -> Boolean)?,
    onPageError: ((String) -> Unit)?,
    htmlContent: String?,
    userAgentOverride: String?,
    enableMobileViewport: Boolean,
) {
  // window.open 出来的子 WebView 必须被持有，否则会被 GC，支付中间页直接白屏。
  val popups = remember { mutableListOf<WebView>() }

  AndroidView(
      factory = { context ->
        WebView(context).apply {
          settings.javaScriptEnabled = true
          settings.domStorageEnabled = true
          settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
          // 支付收银台常用 window.open / target=_blank 打开支付中间页；不开多窗口支持时
          // 这类跳转会被 WebView 静默丢弃（表现为「页面显示了，但一直跳不到微信」）。
          settings.setSupportMultipleWindows(true)
          settings.javaScriptCanOpenWindowsAutomatically = true
          // 关键：允许第三方 Cookie(跨域请求带 cookie)，否则收银台 socket(rmc.cc-pay.cn)
          // 等跨域请求无会话，被拒为 CORS/network error，导致 Angular 初始化/渲染不完整。
          runCatching {
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
          }
          // 移动版 SPA（如 cgyy 场馆预约）需要覆盖为移动 Chrome UA + 视口适配才能正常渲染。
          if (!userAgentOverride.isNullOrBlank()) {
            settings.userAgentString = userAgentOverride
          }
          if (enableMobileViewport) {
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
          }
          // 不覆盖 UA（默认）让收银台页按真实 Android WebView 环境正常渲染（避免支付方式图标/文字空白）。
          // 微信支付唤起依赖网页 JS location.href 触发 weixin://，与 UA 无关。

          fun applyCookies() {
            if (cookies.isNotEmpty() || domainCookies.isNotEmpty()) {
              runCatching {
                val cookieManager = CookieManager.getInstance()
                if (cookieManager != null) {
                  cookieManager.setAcceptCookie(true)
                  cookieManager.setAcceptThirdPartyCookies(this, true)
                  // 按真实域名注入（关键：CASTGC 需独立注入 sso.buaa.edu.cn，否则跨域无会话）
                  domainCookies.forEach { (domainUrl, cookieStr) ->
                    if (domainUrl.isNotBlank() && cookieStr.isNotBlank()) {
                      cookieManager.setCookie(domainUrl, cookieStr)
                    }
                  }
                  cookies.forEach { cookie -> cookieManager.setCookie(url, cookie) }
                  cookieManager.flush()
                }
              }
            }
          }
          applyCookies()

          webChromeClient =
              object : android.webkit.WebChromeClient() {
                override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                  val msg = "${message.message()} (${message.lineNumber()})"
                  // 只上报真正 ERROR 级或 PAYDEBUG 诊断消息。
                  // 注意：SPA 页面常有无害 console 消息（本地打印服务 CLodop 探测 localhost 失败、
                  // 可选资源 404 等），宽松匹配会导致 onPageError 频繁触发 → 状态更新 → 重组 → 页面被反复重载。
                  if (
                      message.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR ||
                          msg.contains("PAYDEBUG")
                  ) {
                    // 忽略 localhost 探测失败（CLodop 打印控件未安装属正常情况）
                    if (msg.contains("localhost") || msg.contains("127.0.0.1")) {
                      return super.onConsoleMessage(message)
                    }
                    onPageError?.invoke(msg.take(300))
                  }
                  return super.onConsoleMessage(message)
                }

                override fun onJsAlert(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    result: android.webkit.JsResult?,
                ): Boolean {
                  message?.let { onPageError?.invoke("JS:${it.take(200)}") }
                  result?.confirm()
                  return true
                }

                /**
                 * 支付收银台常用 `window.open()` / `target=_blank` 打开支付中间页（微信 H5 支付就是这样）。
                 * 不实现本回调时，这类弹窗会被 WebView 直接丢弃：页面看起来正常，但永远不会触发
                 * `weixin://`，表现就是「显示了跳转，却跳不到微信」。
                 */
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: android.os.Message?,
                ): Boolean {
                  val parent = view ?: return false
                  val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                  platformLog("PAY", "window.open 拦截 dialog=$isDialog gesture=$isUserGesture")
                  val popup =
                      WebView(parent.context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(true)
                        settings.mixedContentMode =
                            android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        webViewClient =
                            object : WebViewClient() {
                              override fun shouldOverrideUrlLoading(
                                  v: WebView,
                                  request: WebResourceRequest,
                              ): Boolean {
                                val target = request.url.toString()
                                val isHttp =
                                    target.startsWith("http://") ||
                                        target.startsWith("https://")
                                if (!isHttp) {
                                  platformLog("PAY", "popup scheme: ${target.take(160)}")
                                  launchScheme(v.context, target)
                                  return true
                                }
                                return super.shouldOverrideUrlLoading(v, request)
                              }

                              override fun onPageFinished(v: WebView, url: String) {
                                platformLog("PAY", "popup 载入完成: ${url.take(160)}")
                              }
                            }
                        webChromeClient = android.webkit.WebChromeClient()
                      }
                  // 必须持有引用，否则弹窗 WebView 会被回收，支付中间页直接白屏。
                  popups += popup
                  transport.webView = popup
                  resultMsg.sendToTarget()
                  return true
                }
              }

          webViewClient =
              object : WebViewClient() {
                override fun onPageStarted(
                    view: WebView,
                    url: String?,
                    favicon: android.graphics.Bitmap?,
                ) {
                  super.onPageStarted(view, url, favicon)
                  url?.let { onPageError?.invoke("页面开始加载: ${it.take(180)}") }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: android.webkit.WebResourceError,
                ) {
                  val target = request.url.toString()
                  // 忽略本地打印服务探测失败（CLodop localhost 脚本，未安装属正常）
                  if (target.contains("localhost") || target.contains("127.0.0.1")) {
                    return
                  }
                  // 主框架加载失败（DNS/连接/证书/404 等）必须上报，否则收银台加载失败无任何线索
                  if (request.isForMainFrame) {
                    onPageError?.invoke("页面加载失败: ${error.errorCode} ${error.description} $target")
                    return
                  }
                  // 资源级错误（非主框架）不打断页面，只上报诊断
                  if (target.contains("bundle.js") || target.contains(".js")) {
                    onPageError?.invoke("加载JS失败: ${error.errorCode} ${error.description} $target")
                  }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                  val target = request.url.toString()
                  val isHttp = target.startsWith("http://") || target.startsWith("https://")
                  if (!isHttp) {
                    // 截获 weixin:// / alipays:// 等自定义 scheme，交给系统 Intent 唤起支付 App
                    val handled = onSchemeUrl?.invoke(target) ?: false
                    if (!handled) {
                      platformLog("PAY", "shouldOverrideUrlLoading scheme: ${target.take(160)}")
                      launchScheme(context, target)
                    }
                    return true
                  }
                  return super.shouldOverrideUrlLoading(view, request)
                }

                override fun onPageCommitVisible(view: WebView, url: String?) {
                  super.onPageCommitVisible(view, url)
                  // 提前注入：页面一提交（首帧渲染）就开始跑自动点击轮询，不必等全部子资源加载完
                  if (android.os.Build.VERSION.SDK_INT >= 23) {
                    injectJsOnLoad
                        ?.takeIf { it.isNotBlank() }
                        ?.let { js -> runCatching { view.evaluateJavascript(js, null) } }
                  }
                }

                override fun onPageFinished(view: WebView, loadedUrl: String) {
                  super.onPageFinished(view, loadedUrl)
                  injectJsOnLoad
                      ?.takeIf { it.isNotBlank() }
                      ?.let { js -> view.evaluateJavascript(js, null) }
                }
              }
          // 注意：不在此处加载页面——由下方 update 回调统一加载（首次组合后必被调用一次），
          // 避免 factory 加载 + update 首次调用造成双重加载、打断 SPA 渲染。
        }
      },
      modifier = modifier,
      update = { view ->
        // 关键：仅当目标加载内容变化时才重新加载，避免 Compose 重组（如 onPageError 更新的错误横幅、
        // 父级状态变化）导致 WebView 反复重载整个页面——这会中断 SPA 渲染，表现为主框架"闪标题后空白"。
        val targetContent = if (htmlContent.isNullOrBlank()) url else "html:" + htmlContent
        val loadedContent = view.getTag() as? String
        if (loadedContent != targetContent) {
          view.setTag(targetContent)
          if (!htmlContent.isNullOrBlank()) {
            view.loadDataWithBaseURL(url, htmlContent, "text/html; charset=utf-8", "UTF-8", null)
          } else {
            view.loadUrl(url)
          }
        }
      },
  )
}
