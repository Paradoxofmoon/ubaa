package cn.edu.ubaa.nfc

/**
 * 逐扇区读取 MIFARE Classic 并汇总的纯逻辑（不依赖 Android 框架，便于单测）。
 *
 * 两个容易踩的坑都在这里统一处理：
 * 1. **每个扇区的最后一块是 sector trailer**（Key A / 访问位 / Key B），不是业务数据。出厂卡的 trailer 默认 `FF FF FF FF FF FF
 *    FF 07 80 69 FF FF ...`，恒非零；把它算进「是否有数据」会让「含数据」几乎永远为「是」。
 * 2. **block 0 是厂商块**（UID / BCC / SAK / ATQA），同样恒非零。`hasNonZeroData` 的语义是「除卡号外还有没有承载内容」， 所以也不把
 *    block 0 算作数据。
 * 3. **块号必须用 [firstBlockOfSector]（即 `MifareClassic.sectorToBlock`）**：4K 卡从 sector 32 起每扇区 16 块， 旧的
 *    `sector * 4 + i` 从 sector 33 起就会读错块（读到别的扇区，trailer 也被当成数据）。
 *
 * @param sectorCount 扇区总数（1K=16，4K=40）。
 * @param authenticate 用出厂默认密钥认证某个扇区是否成功（只读认证，不写卡）。
 * @param blocksInSector 该扇区的块数（1K=4，4K 的前 32 扇区=4、后 8 扇区=16）。
 * @param firstBlockOfSector 该扇区第一个块的全局块号（`MifareClassic.sectorToBlock`）。
 * @param readBlock 读取一个块；失败/被保护返回 null。
 * @param previewLimit 预览最多保留几个块。
 */
internal fun readMifareSummary(
    sectorCount: Int,
    authenticate: (Int) -> Boolean,
    blocksInSector: (Int) -> Int,
    firstBlockOfSector: (Int) -> Int,
    readBlock: (Int) -> ByteArray?,
    previewLimit: Int = 6,
): MifareSummary {
  var readable = 0
  var hasNonZero = false
  val preview = mutableListOf<String>()

  for (sector in 0 until sectorCount) {
    if (!authenticate(sector)) continue
    readable++
    val blockCount = blocksInSector(sector)
    if (blockCount <= 0) continue
    val firstBlock = firstBlockOfSector(sector)
    // 只遍历数据块：排除每个扇区的最后一块（sector trailer）。
    for (i in 0 until blockCount - 1) {
      val blockIndex = firstBlock + i
      val data = readBlock(blockIndex) ?: continue
      // block 0 是厂商块（UID 等），恒非零，不代表卡里承载了业务数据。
      if (blockIndex != 0 && data.any { it != 0.toByte() }) hasNonZero = true
      if (preview.size < previewLimit) {
        preview += "块 $blockIndex: ${data.joinToString(" ") { hexByte(it) }}"
      }
    }
  }

  return MifareSummary(
      sectorCount = sectorCount,
      readableSectors = readable,
      hasNonZeroData = hasNonZero,
      blockPreview = preview,
  )
}

/**
 * 字节 → 两位大写十六进制。
 *
 * commonMain 里不能用 `"%02X".format(byte)`（iOS/JS/Wasm 没有 java.lang.String.format）， 这里用纯 Kotlin
 * 实现，保证所有平台目标一致。
 */
private fun hexByte(byte: Byte): String =
    (byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
