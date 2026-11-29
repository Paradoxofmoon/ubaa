package cn.edu.ubaa.nfc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * 非 Android 平台的共用占位读卡器。
 *
 * iOS 只开放 NDEF 读取（读不到 MIFARE 扇区与 ISO-DEP 应用），桌面/浏览器端根本没有 NFC 硬件，
 * 因此这些平台统一上报「不支持」，读卡页会把原因讲清楚而不是假装在等卡。
 */
internal class UnsupportedCampusCardReader : CampusCardReader {
  override val isSupported: Boolean = false

  override fun start(onStatus: (NfcStatus) -> Unit) {
    onStatus(NfcStatus.Unsupported)
  }

  override fun stop() {}
}

@Composable
internal fun rememberUnsupportedReader(onStatus: (NfcStatus) -> Unit): CampusCardReader {
  onStatus(NfcStatus.Unsupported)
  return remember { UnsupportedCampusCardReader() }
}
