package cn.edu.ubaa.nfc

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.Ndef
import android.nfc.tech.NfcA
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.edu.ubaa.api.network.platformLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 前台调度桥：把 Activity 收到的 NFC intent 转给当前打开的读卡页面。
 *
 * 用前台调度（enableForegroundDispatch）而不是在 Manifest 里挂全局 intent-filter，是为了避免
 * 用户一贴卡就被别的页面截走——只有当读卡页在前台时才响应。
 */
object NfcForegroundBridge {
  private var handler: ((Tag) -> Unit)? = null

  fun attach(activity: Activity, onTag: (Tag) -> Unit) {
    handler = onTag
    val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
    if (!adapter.isEnabled) return
    val intent =
        Intent(activity, activity.javaClass).apply {
          addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
    val flags =
        if (Build.VERSION.SDK_INT >= 23) {
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
          PendingIntent.FLAG_UPDATE_CURRENT
        }
    val pendingIntent = PendingIntent.getActivity(activity, 0, intent, flags)
    val techLists =
        arrayOf(
            arrayOf(NfcA::class.java.name),
            arrayOf(MifareClassic::class.java.name),
            arrayOf(IsoDep::class.java.name),
            arrayOf(Ndef::class.java.name),
        )
    runCatching {
          adapter.enableForegroundDispatch(
              activity,
              pendingIntent,
              arrayOf<IntentFilter>(),
              techLists,
          )
        }
        .onFailure { platformLog("NFC", "enableForegroundDispatch 失败: ${it.message}") }
  }

  fun detach(activity: Activity) {
    handler = null
    NfcAdapter.getDefaultAdapter(activity)?.let { adapter ->
      runCatching { adapter.disableForegroundDispatch(activity) }
    }
  }

  /** 由 MainActivity 调用；返回 true 表示本次 intent 已被读卡页消费。 */
  fun dispatch(intent: Intent): Boolean {
    if (
        intent.action != NfcAdapter.ACTION_TAG_DISCOVERED &&
            intent.action != NfcAdapter.ACTION_TECH_DISCOVERED &&
            intent.action != NfcAdapter.ACTION_NDEF_DISCOVERED
    ) {
      return false
    }
    val tag = extractTag(intent) ?: return false
    val h = handler ?: return false
    h(tag)
    return true
  }

  private fun extractTag(intent: Intent): Tag? =
      if (Build.VERSION.SDK_INT >= 33) {
        intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
      } else {
        @Suppress("DEPRECATION") intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
      }
}

/** Android 端读卡器：前台调度 + 只读解析。 */
class AndroidCampusCardReader(private val activity: Activity) : CampusCardReader {
  private var scope: CoroutineScope? = null
  private var statusCallback: ((NfcStatus) -> Unit)? = null

  /** 同一时刻只允许一次读卡：连续贴卡/重复 intent 时避免多个读取 job 交叉 connect/close 同一个 Tag。 */
  private val readMutex = Mutex()

  override val isSupported: Boolean
    get() = NfcAdapter.getDefaultAdapter(activity) != null

  override fun start(onStatus: (NfcStatus) -> Unit) {
    statusCallback = onStatus
    val adapter = NfcAdapter.getDefaultAdapter(activity)
    if (adapter == null) {
      onStatus(NfcStatus.Unsupported)
      return
    }
    if (!adapter.isEnabled) {
      onStatus(NfcStatus.Disabled)
      return
    }
    val job = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
    NfcForegroundBridge.attach(activity) { tag ->
      // 贴卡回调发生在 NFC binder 线程，Compose 状态更新统一回主线程
      job.launch {
        withContext(Dispatchers.Main) { statusCallback?.invoke(NfcStatus.Reading) }
        val result =
            readMutex.withLock {
              runCatching { readTag(tag) }
                  .fold(
                      onSuccess = { NfcStatus.Success(it) },
                      onFailure = { NfcStatus.Failed(it.message ?: "读卡失败") },
                  )
            }
        platformLog("NFC", "读卡结果: ${result::class.simpleName}")
        withContext(Dispatchers.Main) { statusCallback?.invoke(result) }
      }
    }
    onStatus(NfcStatus.Waiting)
  }

  override fun stop() {
    statusCallback = null
    NfcForegroundBridge.detach(activity)
    scope?.cancel()
    scope = null
  }
}

/** 纯读取：卡号、技术、M1 扇区可见性、ISO-DEP 的 ATS 与公开应用。 */
private fun readTag(tag: Tag): CampusCardSnapshot {
  val techList = tag.techList.map { it.substringAfterLast('.') }
  val uid = tag.id.joinToString(" ") { "%02X".format(it) }

  var sak: String? = null
  var atqa: String? = null
  NfcA.get(tag)?.let { nfcA ->
    runCatching { nfcA.connect() }
    runCatching { sak = "%02X".format(nfcA.sak) }
    runCatching { atqa = nfcA.atqa?.joinToString("") { "%02X".format(it) } }
    runCatching { nfcA.close() }
  }

  val mifare = MifareClassic.get(tag)?.let { readMifare(it) }

  var ats: String? = null
  val applications = mutableListOf<CpuApplication>()
  IsoDep.get(tag)?.let { isoDep ->
    runCatching { isoDep.connect() }
    runCatching {
      val historical = isoDep.historicalBytes
      val hiLayer = isoDep.hiLayerResponse
      val bytes = hiLayer ?: historical
      if (bytes != null && bytes.isNotEmpty()) {
        ats = bytes.joinToString(" ") { "%02X".format(it) }
      }
    }
    runCatching { probeIsoDepApplications(isoDep, applications) }
    runCatching { isoDep.close() }
  }

  // NDEF（少数校园卡会带 NDEF 消息）
  Ndef.get(tag)?.let { ndef ->
    runCatching {
          ndef.connect()
          val message: NdefMessage? = ndef.ndefMessage
          if (message != null && message.records.isNotEmpty()) {
            applications += CpuApplication("NDEF 记录 ×${message.records.size}")
          }
        }
        .also { runCatching { ndef.close() } }
  }

  return CampusCardSnapshot(
      uid = uid,
      techList = techList,
      cardType = cardTypeOf(sak),
      sak = sak,
      atqa = atqa,
      ats = ats,
      mifare = mifare,
      applications = applications,
      readAtEpochMs = System.currentTimeMillis(),
  )
}

/** MIFARE Classic：用出厂默认密钥尝试逐个扇区读取，只统计可读性与是否有数据。 */
private fun readMifare(mifare: MifareClassic): MifareSummary {
  runCatching { mifare.connect() }
  val defaultKey = ByteArray(6) { 0xFF.toByte() }

  // 汇总逻辑（排除 sector trailer / block 0、4K 卡块号换算）抽成 commonMain 纯函数，见 readMifareSummary。
  val summary =
      readMifareSummary(
          sectorCount = runCatching { mifare.sectorCount }.getOrDefault(0),
          // 出厂默认密钥：先用 Key A，失败再用 Key B（部分卡只保留 Key B 默认值）。均只读认证，不写卡。
          authenticate = { sector ->
            runCatching { mifare.authenticateSectorWithKeyA(sector, defaultKey) }
                .getOrDefault(false) ||
                runCatching { mifare.authenticateSectorWithKeyB(sector, defaultKey) }
                    .getOrDefault(false)
          },
          blocksInSector = { sector ->
            runCatching { mifare.getBlockCountInSector(sector) }.getOrDefault(0)
          },
          // 4K 卡从 sector 32 起每扇区 16 块，必须用 sectorToBlock 换算，不能写死 sector * 4。
          firstBlockOfSector = { sector ->
            runCatching { mifare.sectorToBlock(sector) }.getOrDefault(sector * 4)
          },
          readBlock = { block -> runCatching { mifare.readBlock(block) }.getOrNull() },
      )
  runCatching { mifare.close() }

  return summary
}

/** 探测 ISO-DEP 公开应用：PPSE 与 PBOC 借记 AID。两者都是公开 AID，读取不改变卡状态。 */
private fun probeIsoDepApplications(isoDep: IsoDep, sink: MutableList<CpuApplication>) {
  isoDep.timeout = 1500

  // 1) SELECT PPSE（EMV 支付应用目录）
  val ppseAid = "2PAY.SYS.DDF01".toByteArray(Charsets.US_ASCII)
  val ppseSelect =
      byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, ppseAid.size.toByte()) +
          ppseAid +
          byteArrayOf(0x00)
  val ppseResponse = runCatching { isoDep.transceive(ppseSelect) }.getOrNull()
  if (ppseResponse != null && isSuccess(ppseResponse)) {
    sink += CpuApplication("EMV / PBOC 支付应用目录（PPSE）")
  }

  // 2) SELECT PBOC 借记 AID
  val pbocAidHex = "A0000006320101"
  val pbocAid = pbocAidHex.hexToBytes()
  val pbocSelect =
      byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, pbocAid.size.toByte()) +
          pbocAid +
          byteArrayOf(0x00)
  val pbocResponse = runCatching { isoDep.transceive(pbocSelect) }.getOrNull()
  if (pbocResponse != null && isSuccess(pbocResponse)) {
    sink += CpuApplication("PBOC 借/贷记应用", pbocAidHex)
  }
}

private fun isSuccess(response: ByteArray): Boolean =
    response.size >= 2 &&
        response[response.size - 2] == 0x90.toByte() &&
        response[response.size - 1] == 0x00.toByte()

private fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

/** 由 SAK 推断卡型。0x20 位表示同时支持 ISO/IEC 14443-4（常见于双协议卡）。 */
private fun cardTypeOf(sak: String?): String? {
  val value = sak?.toIntOrNull(16) ?: return null
  val base = value and 0x1F
  return when (base) {
    0x08 -> "MIFARE Classic 1K"
    0x18 -> "MIFARE Classic 4K"
    0x09 -> "MIFARE Plus / Mini"
    0x10 -> "MIFARE Plus 2K"
    0x00 -> "MIFARE Ultralight / 14443-3 卡"
    else -> "ISO 14443-A（SAK 0x%02X）".format(value)
  }
}

/** 在读卡页面里创建并管理读取器生命周期。 */
@Composable
actual fun rememberCampusCardReader(onStatus: (NfcStatus) -> Unit): CampusCardReader {
  val context = LocalContext.current
  val activity = remember(context) { context.findActivity() }
  val lifecycleOwner = LocalLifecycleOwner.current
  // 重组可能带来新的 onStatus lambda；DisposableEffect 只注册一次 observer，
  // 直接捕获旧 lambda 会永远回调到首次组合的闭包，必须用 rememberUpdatedState 取最新值。
  val currentOnStatus by rememberUpdatedState(onStatus)
  val reader =
      remember(activity) {
        activity?.let { AndroidCampusCardReader(it) }
            ?: object : CampusCardReader {
              override val isSupported = false

              override fun start(onStatus: (NfcStatus) -> Unit) = onStatus(NfcStatus.Unsupported)

              override fun stop() {}
            }
      }

  DisposableEffect(lifecycleOwner, reader) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> reader.start { currentOnStatus(it) }
        Lifecycle.Event.ON_PAUSE -> reader.stop()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      reader.stop()
    }
  }
  return reader
}

private fun Context.findActivity(): Activity? {
  var ctx: Context? = this
  while (ctx is android.content.ContextWrapper) {
    if (ctx is Activity) return ctx
    ctx = ctx.baseContext
  }
  return null
}
