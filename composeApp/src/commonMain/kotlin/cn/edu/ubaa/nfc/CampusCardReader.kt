package cn.edu.ubaa.nfc

import androidx.compose.runtime.Composable

/**
 * 校园卡 NFC 读取器。
 *
 * 读取器只做「读」：卡序列号、技术类型、MIFARE 扇区可见性、ISO-DEP 的 ATS 与公开应用列表。
 * 不写卡、不模拟卡、不做密钥恢复——支付/身份那部分受保护数据在卡的安全区里，读卡器层面拿不到。
 */
interface CampusCardReader {
  /** 当前平台是否具备读取能力（无 NFC 的桌面/浏览器端为 false）。 */
  val isSupported: Boolean

  /** 开始监听贴卡。多次调用应幂等。 */
  fun start(onStatus: (NfcStatus) -> Unit)

  /** 停止监听。 */
  fun stop()
}

/**
 * 在当前平台上创建并管理读卡器生命周期。
 *
 * Android 会用前台调度接管 NFC，只有在读卡页处于前台时才会响应贴卡，避免被别的应用截走。
 *
 * @param onStatus 状态变化回调（等待贴卡 / 读取中 / 成功 / 失败 / NFC 不可用）。
 */
@Composable expect fun rememberCampusCardReader(onStatus: (NfcStatus) -> Unit): CampusCardReader
