package cn.edu.ubaa.ui.component

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.edu.ubaa.api.local.buildCcpayCookieHeader
import cn.edu.ubaa.api.local.buildCcpayWebViewDomainCookies
import cn.edu.ubaa.api.network.platformLog

/**
 * 可复用的「隐藏 WebView + 注入 JS 自动点支付方式」组件。
 *
 * 用不可见(1dp)的 WebView 加载真实 cc-pay 收银台页，注入 JS 自动点击用户选定的 支付方式(微信/支付宝)，由收银台页自身 JS 触发 scheme 唤起支付 App。
 * 校园卡充值、电费缴费、场馆、校车、校园网充值共用。
 *
 * 所有诊断都会写入 `PAY` 日志，调用方无需各自再接一遍日志。
 *
 * @param cashierUrl cc-pay 收银台地址(不含登录回跳)。
 * @param channel 支付渠道 wx / ali。
 * @param onDiagnose 诊断回调(JS 通过 console.error 'PAYDEBUG' 上报进度)。
 * @param onSchemeTriggered 捕获到支付 scheme 时回调（原始 URL），供上层做「没反应？再试一次」。
 * @param onLoginRequired 收银台落到校园支付登录页时回调（此时不可能唤起支付 App）。
 * @param onConsumed 本轮等待结束后的清理回调（确认拉起 / 重拉到上限 / 兜底超时都会触发；只清 WebView，不清支付状态）。
 * @param onTimeout 兜底超时、等不到结果时回调；由上层决定是否把「正在拉起」降级为失败（已唤起则不动）。
 * @param maxAutoReloads 支付 App 没起来时，自动重新加载收银台并再点一次的最大次数。
 */
@Composable
fun SchemeTriggerWebView(
    cashierUrl: String,
    channel: String,
    modifier: Modifier = Modifier.size(1.dp),
    onDiagnose: (String) -> Unit = {},
    onSchemeTriggered: (String) -> Unit = {},
    onLoginRequired: () -> Unit = {},
    onConsumed: () -> Unit = {},
    onTimeout: () -> Unit = {},
    consumeDelayMs: Long = 4500,
    maxAutoReloads: Int = 2,
) {
  val js = buildAutoClickScript(channel)
  // 每次自动重拉都通过 key 重建 WebView → 重新加载同一个收银台 URL（同一笔订单，不会开新单）
  var reloadCount by remember(cashierUrl) { mutableStateOf(0) }
  var launched by remember(cashierUrl) { mutableStateOf(false) }
  // 本轮是否已收尾（确认拉起 / 重拉到上限 / 兜底超时）。收尾后，已移除 WebView 上挂着的 1.2s
  // 焦点检查仍可能迟到回调；不拦住会把状态从「失败」写回「正在重拉」甚至「已唤起」。
  var finished by remember(cashierUrl) { mutableStateOf(false) }

  // 支付 App 已确认拉起（宿主失焦）：立刻结束等待，避免收银台被重复点击
  LaunchedEffect(launched) {
    if (launched && !finished) {
      finished = true
      onConsumed()
    }
  }
  // 兜底超时：覆盖「最多 maxAutoReloads 次重拉」的耗时。等不到任何结果时也要收尾，
  // 否则状态会永远停在「正在拉起」；由 onTimeout 决定是否降级为失败（用户已手动重试则不动）。
  LaunchedEffect(cashierUrl) {
    kotlinx.coroutines.delay(consumeDelayMs + maxAutoReloads * AUTO_RELOAD_WINDOW_MS)
    if (!finished) {
      finished = true
      platformLog("PAY", "等待支付拉起超时，结束本轮收银台")
      onTimeout()
      onConsumed()
    }
  }

  key(reloadCount) {
    // 每次重拉（新的 WebView）只认第一次 scheme：一次点击可能命中多个元素、触发多次 scheme 导航，
    // 若每次导航都排一个 1.2s 检查，一次重拉会被误算成多次、过早耗尽自动重试次数。
    //
    // 必须按 cashierUrl 重新记忆：同一组合内 cashierUrl 从 A 直接换成 B（中间没有 null 帧、
    // reloadCount 仍为 0）时 key(0) 会复用旧 group；若 attemptLaunched 还是 true，B 的 scheme
    // 会被当成「本轮已拉起过」直接消费掉，新订单永远唤不起支付 App。
    var attemptLaunched by remember(cashierUrl) { mutableStateOf(false) }
    InAppWebView(
        url = cashierUrl,
        modifier = modifier,
        cookies = buildCcpayCookieHeader().split("; ").filter { it.trim().isNotEmpty() },
        // 额外的 `.cc-pay.cn` 域 cookie：覆盖 WebView 里可能残留的旧同名 connect.sid（旧值会让收银台跳回登录页）。
        domainCookies = buildCcpayWebViewDomainCookies(),
        injectJsOnLoad = js,
        onSchemeUrl = { target ->
          // 已收尾或本轮已拉起过：不再重复唤起（返回 true = 已消费，避免 native 侧再发一次 Intent）
          if (finished || attemptLaunched) {
            true
          } else {
            attemptLaunched = true
            platformLog("PAY", "唤起scheme: ${target.take(200)}")
            onDiagnose("唤起支付scheme: ${target.take(160)}")
            onSchemeTriggered(target)
            false
          }
        },
        onSchemeLaunchStalled = {
          if (!finished) {
            if (reloadCount < maxAutoReloads) {
              reloadCount++
              platformLog("PAY", "支付未打开，自动重拉收银台第 $reloadCount 次")
              onDiagnose("自动重新加载收银台（第 $reloadCount 次）")
            } else {
              // 重拉次数用尽：进入失败态，但已捕获的 scheme 保留给上层「再试一次」（重放同一笔订单）；
              // 并立刻清掉收银台 WebView，避免页面继续自动点击或再次触发 scheme。
              platformLog("PAY", "自动重拉已达上限 $maxAutoReloads 次")
              finished = true
              onDiagnose("自动重试已达上限，可点「再试一次」重放同一笔订单")
              onConsumed()
            }
          }
        },
        onSchemeLaunched = { if (!finished) launched = true },
        onPageError = { msg ->
          if (!finished) {
            // 只上报关键诊断：PAYDEBUG 自动点击结果、页面开始加载(含实际 URL)、主框架加载失败
            if (msg.contains("PAYDEBUG") || msg.contains("页面开始加载") || msg.contains("页面加载失败")) {
              platformLog("PAY", msg.take(200))
              onDiagnose(msg.take(160))
            }
            // 收银台落到 cc-pay 登录页 = 校园支付 SSO 会话不可用，必然唤不起支付 App
            if (msg.contains("pass.cc-pay.cn/login") || msg.contains("pass.cc-pay.cn/signIn")) {
              onLoginRequired()
            }
          }
        },
    )
  }
}

/** 单次「重拉收银台 + 自动点击 + 等 scheme」的时间窗口。 */
internal const val AUTO_RELOAD_WINDOW_MS = 4000L

/** 构造注入 JS：轮询等待 Angular 挂载后自动点击目标支付方式。channel: wx / ali。幂等（可提前/重复注入）。 */
fun buildAutoClickScript(channel: String): String {
  val target = if (channel == "ali") "支付宝" else "微信"
  val classKw = if (channel == "ali") "ali" else "wx,weixin"
  return """
    (function(){
      if (window.__PAY_AUTOCLICK_STARTED__) { return; }
      window.__PAY_AUTOCLICK_STARTED__ = true;
      var target='$target';
      var classKw='$classKw';
      function isTarget(e){
        try{
          if(!e) return false;
          var t=(e.textContent||'').trim();
          var c=(e.className&&e.className.toString) ? e.className.toString() : '';
          var lowT=t.toLowerCase(), lowC=c.toLowerCase();
          if(lowT.indexOf(target.toLowerCase())>=0) return true;
          var parts=classKw.split(',');
          for(var i=0;i<parts.length;i++){ if(lowC.indexOf(parts[i])>=0) return true; }
        }catch(err){}
        return false;
      }
      function clickAll(){
        var els=[];
        document.querySelectorAll('li,div,span,button,a,[class]').forEach(function(e){
          if(isTarget(e)) els.push(e);
        });
        if(els.length>0){
          els.slice(0,5).forEach(function(e){
            try{
              e.click();
              ['pointerdown','mousedown','pointerup','mouseup','click'].forEach(function(type){
                try{ e.dispatchEvent(new MouseEvent(type,{bubbles:true,cancelable:true,view:window})); }catch(err){}
              });
            }catch(err){}
          });
          console.error('PAYDEBUG auto-clicked '+els.length+' for '+target);
          return true;
        }
        return false;
      }
      var tries=0;
      var timer=setInterval(function(){
        tries++;
        var done=clickAll();
        if(done){ clearInterval(timer); }
        else if(tries>=60){ clearInterval(timer); console.error('PAYDEBUG 未能自动定位支付方式'); }
      }, 200);
      setTimeout(function(){ clearInterval(timer); }, 12000);
    })();
  """
      .trimIndent()
}
