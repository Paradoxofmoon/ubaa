package cn.edu.ubaa

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import cn.edu.ubaa.nfc.NfcForegroundBridge
import cn.edu.ubaa.runtime.LogConfig

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)

    // 允许通过 chrome://inspect 远程调试 WebView（定位 cgyy 等 SPA 白屏的关键手段）。
    // 仅对可调试构建开启，避免正式发布包暴露调试能力。
    val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    if (isDebuggable) {
      runCatching { WebView.setWebContentsDebuggingEnabled(true) }
    }
    LogConfig.enabled = isDebuggable

    setContent { App() }
  }

  /**
   * NFC 前台调度：读卡页面通过 [NfcForegroundBridge] 注册回调，这里把贴卡 intent 转过去。
   *
   * 只有在读卡页处于前台时才有 handler，所以其他页面贴卡不会被这个 Activity 抢走。
   */
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    runCatching { NfcForegroundBridge.dispatch(intent) }
  }
}
