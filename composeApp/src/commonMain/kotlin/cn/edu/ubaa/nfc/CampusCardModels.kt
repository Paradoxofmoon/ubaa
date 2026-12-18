package cn.edu.ubaa.nfc

/**
 * 一次校园卡读取的结果快照。
 *
 * 只包含**无需密钥即可获得的公开信息**：卡序列号、技术类型、MIFARE 扇区可见性、ISO-DEP 的 ATS 与应用列表。
 * 不涉及任何密钥恢复或受保护数据的读取——那部分在卡的安全区里，读卡器层面拿不到。
 */
data class CampusCardSnapshot(
    /** 卡序列号，形如 `EE 9D 98 7D`。 */
    val uid: String,
    /** 卡支持的技术，如 `MifareClassic` / `IsoDep` / `Ndef`。 */
    val techList: List<String>,
    /** 由 SAK 推断的卡型，如 `MIFARE Classic 1K`；无法判断时为 null。 */
    val cardType: String?,
    /** SAK（Select Acknowledge），十六进制字符串。 */
    val sak: String?,
    /** ATQA，十六进制字符串。 */
    val atqa: String?,
    /** ISO-DEP 的 ATS（历史字节），说明这张卡是否同时支持 APDU 交换（双协议卡的特征）。 */
    val ats: String?,
    /** MIFARE Classic 扇区概览；非 M1 卡为空。 */
    val mifare: MifareSummary?,
    /** 探测到的 ISO-DEP 应用（如 PBOC 支付应用）；为空表示未探测到或卡不支持。 */
    val applications: List<CpuApplication>,
    /** 读取完成时间（epoch 毫秒）。 */
    val readAtEpochMs: Long,
) {
  /** 是不是「M1 + CPU」双协议卡：技术列表同时含 MifareClassic 与 IsoDep。 */
  val isDualProtocol: Boolean
    get() = techList.contains("MifareClassic") && techList.contains("IsoDep")
}

/** MIFARE Classic 读取概览。 */
data class MifareSummary(
    val sectorCount: Int,
    /** 用出厂默认密钥就能读到的扇区数。 */
    val readableSectors: Int,
    /**
     * 是否存在非零**数据块**（有数据说明这半部分承载了内容，而不只是 UID）。
     *
     * 只统计业务数据块：每个扇区的尾块（sector trailer，含密钥与访问位）和 block 0 厂商块（UID 等）不计入，
     * 否则出厂卡也会恒为 true。
     */
    val hasNonZeroData: Boolean,
    /** 前几个**数据块**的内容预览（十六进制，不含扇区尾块），便于人工核对。 */
    val blockPreview: List<String>,
)

/** ISO-DEP 应用中探测到的一个应用。 */
data class CpuApplication(val name: String, val aid: String? = null)

/** NFC 硬件与读取状态。 */
sealed interface NfcStatus {
  /** 设备没有 NFC 硬件。 */
  data object Unsupported : NfcStatus

  /** 有硬件但系统里 NFC 关闭了。 */
  data object Disabled : NfcStatus

  /** 就绪，等待贴卡。 */
  data object Waiting : NfcStatus

  /** 正在读取。 */
  data object Reading : NfcStatus

  data class Success(val snapshot: CampusCardSnapshot) : NfcStatus

  data class Failed(val message: String) : NfcStatus
}
