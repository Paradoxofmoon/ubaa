package cn.edu.ubaa.ui.component

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import cn.edu.ubaa.api.network.platformLog

/** 支付 scheme → 目标 App 包名。 */
private fun payPackageOf(target: String): String? =
    when {
      target.startsWith("weixin://") -> "com.tencent.mm"
      target.startsWith("alipays://") || target.startsWith("alipay://") ->
          "com.eg.android.AlipayGphone"
      else -> null
    }

private fun Context.findActivity(): Activity? {
  var ctx: Context? = this
  while (ctx is ContextWrapper) {
    if (ctx is Activity) return ctx
    ctx = ctx.baseContext
  }
  return null
}

/**
 * 单次尝试唤起。
 *
 * 只加 `NEW_TASK`，**不加 `CLEAR_TOP`**：微信的 WAP 支付入口是透明 Activity （`WxaLiteAppTransparentLiteUI`），带
 * CLEAR_TOP 时可能被立即清理掉，表现为「startActivity 不报错但微信没起来」。 `withPackage=true` 时额外限定目标包名，作为解析兜底。
 */
private fun tryLaunchScheme(context: Context, target: String, withPackage: Boolean): Boolean =
    runCatching {
          val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target))
          intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          if (withPackage) {
            val pkg = payPackageOf(target) ?: return@runCatching false
            intent.setPackage(pkg)
          }
          context.startActivity(intent)
          true
        }
        .getOrElse { error ->
          platformLog(
              "PAY",
              "startActivity 失败(withPackage=$withPackage): " +
                  "${error::class.simpleName} ${error.message} target=${target.take(120)}",
          )
          false
        }

/**
 * 把 weixin:// / alipays:// 等自定义 scheme 交给系统唤起。
 *
 * 实现依据（真机实测）：`adb shell am start -a VIEW -d "weixin://wap/pay?..."` 能正常拉起微信， 说明 scheme 本身可用；而 App
 * 内带 `setPackage` + `CLEAR_TOP` 的启动会「不报错也不起来」。 因此这里按「最接近 am start 的朴素 Intent」优先：
 * 1. 先发不带包名的 ACTION_VIEW + NEW_TASK（与 am start 等价，成功率最高）；
 * 2. 1.2s 后若 Activity 仍持有窗口焦点（微信没被拉起），再带包名重试一次；
 * 3. 再 1.2s 仍无反应则打日志，交回上层提示「没反应？再试一次」。
 */
private fun launchScheme(
    context: Context,
    target: String,
    onStalled: (() -> Unit)?,
    onLaunched: (() -> Unit)?,
): Boolean {
  val activity = context.findActivity()
  val launched = tryLaunchScheme(context, target, withPackage = false)
  if (!launched) {
    val fallback = tryLaunchScheme(context, target, withPackage = true)
    if (!fallback) {
      platformLog("PAY", "scheme 无任何可处理的应用: target=${target.take(120)}")
      return false
    }
  }
  if (activity != null) {
    val handler = Handler(Looper.getMainLooper())
    handler.postDelayed(
        {
          if (activity.hasWindowFocus()) {
            platformLog("PAY", "1.2s 后仍在前台，改带包名重试: ${target.take(120)}")
            tryLaunchScheme(context, target, withPackage = true)
            handler.postDelayed(
                {
                  if (activity.hasWindowFocus()) {
                    platformLog("PAY", "2.4s 后仍在前台，判定支付 App 未起来: ${target.take(120)}")
                    // 通知上层：可以重新加载收银台再试一次（同一笔订单，不会开新单）
                    onStalled?.invoke()
                  } else {
                    onLaunched?.invoke()
                  }
                },
                1200,
            )
          } else {
            onLaunched?.invoke()
          }
        },
        1200,
    )
  }
  return true
}

@Composable
actual fun InAppWebView(
    url: String,
    modifier: Modifier,
    injectJsOnLoad: String?,
    cookies: List<String>,
    domainCookies: List<Pair<String, String>>,
    onSchemeUrl: ((String) -> Boolean)?,
    onPageError: ((String) -> Unit)?,
    onSchemeLaunchStalled: (() -> Unit)?,
    onSchemeLaunched: (() -> Unit)?,
    htmlContent: String?,
    userAgentOverride: String?,
    enableMobileViewport: Boolean,
) {
  AndroidView(
      factory = { context ->
        WebView(context).apply {
          settings.javaScriptEnabled = true
          settings.domStorageEnabled = true
          settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
          // 必须保持多窗口关闭：setSupportMultipleWindows(true) 而没有 onCreateWindow 时，
          // window.open 会拿到一个没人承载的窗口句柄——页面以为弹窗成功，实际永远不会加载，
          // 支付中间页因此空白、scheme 永不触发（校园卡收银台就是这样挂的）。
          // 关闭后 window.open 被忽略，页面走主框架跳转，shouldOverrideUrlLoading 才能截到 scheme。
          settings.setSupportMultipleWindows(false)
          settings.javaScriptCanOpenWindowsAutomatically = false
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
                      val started =
                          launchScheme(context, target, onSchemeLaunchStalled, onSchemeLaunched)
                      // 设备上没有任何应用能处理该 scheme：首轮就失败，同样交给上层走
                      // 「自动重拉/上限失败」路径，避免界面一直停在「已唤起」。
                      if (!started) onSchemeLaunchStalled?.invoke()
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
      // 离开组合（收银台被清理 / 自动重拉重建 WebView）时销毁旧 WebView：
      // 否则页面 JS 定时器与 scheme 回调会继续在后台跑，既泄漏内存又可能重复唤起支付 App。
      onRelease = { view ->
        runCatching {
          view.stopLoading()
          view.removeAllViews()
          view.destroy()
        }
      },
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
