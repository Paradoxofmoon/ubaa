package cn.edu.ubaa.nfc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * MIFARE Classic 扇区汇总的纯逻辑测试。
 *
 * 回归点：
 * 1. 扇区尾块（Key A/访问位/Key B）恒非零，不能算进「含数据」；block 0 厂商块同理。
 * 2. 4K 卡从 sector 32 起每扇区 16 块，块号必须用 sectorToBlock 换算，不能写死 sector*4。
 */
class MifareSummaryReaderTest {

  /** 1K：16 扇区 × 4 块；2K 以上用 4K 布局：前 32 扇区 4 块，后 8 扇区 16 块。 */
  private fun layoutBlocks(sector: Int): Int = if (sector < 32) 4 else 16

  private fun layoutFirstBlock(sector: Int): Int {
    var first = 0
    for (s in 0 until sector) first += layoutBlocks(s)
    return first
  }

  private val defaultTrailer =
      ByteArray(16) { 0xFF.toByte() }
          .also {
            it[6] = 0x07
            it[7] = 0x80.toByte()
            it[8] = 0x69
          }

  private fun zeros16(): ByteArray = ByteArray(16)

  @Test
  fun `出厂空白卡：只有厂商块和扇区尾块非零时含数据为否`() {
    val summary =
        readMifareSummary(
            sectorCount = 16,
            authenticate = { true },
            blocksInSector = { 4 },
            firstBlockOfSector = { it * 4 },
            readBlock = { block ->
              when {
                block == 0 -> byteArrayOf(0xEE.toByte(), 0x9D.toByte(), 0x98.toByte(), 0x7D, 0x28)
                block % 4 == 3 -> defaultTrailer
                else -> zeros16()
              }
            },
        )

    assertEquals(16, summary.readableSectors)
    assertFalse(summary.hasNonZeroData, "尾块与厂商块不应算作业务数据")
    // 预览只含数据块（每扇区前 3 块），不含尾块
    assertTrue(summary.blockPreview.none { it.startsWith("块 3:") || it.startsWith("块 7:") })
  }

  @Test
  fun `数据块非零时含数据为是`() {
    val summary =
        readMifareSummary(
            sectorCount = 16,
            authenticate = { true },
            blocksInSector = { 4 },
            firstBlockOfSector = { it * 4 },
            readBlock = { block ->
              when {
                block == 0 -> byteArrayOf(0xEE.toByte(), 0x9D.toByte(), 0x98.toByte(), 0x7D, 0x28)
                block == 5 -> byteArrayOf(1, 2, 3)
                block % 4 == 3 -> defaultTrailer
                else -> zeros16()
              }
            },
        )

    assertTrue(summary.hasNonZeroData)
  }

  @Test
  fun `4K 卡从 sector 32 起按 sectorToBlock 读块，不再写死 sector 乘 4`() {
    val readBlocks = mutableListOf<Int>()
    val summary =
        readMifareSummary(
            sectorCount = 40,
            authenticate = { it == 33 },
            blocksInSector = { layoutBlocks(it) },
            firstBlockOfSector = { layoutFirstBlock(it) },
            readBlock = { block ->
              readBlocks += block
              if (block == 145) byteArrayOf(9) else zeros16()
            },
            previewLimit = 500,
        )

    assertEquals(1, summary.readableSectors)
    // 4K 布局：sector 0..31 各 4 块（共 128 块），sector 32 起每扇区 16 块；
    // sector 33 首块应为 144，数据块 144..158（尾块 159 排除）。旧算法 sector*4 会读成 132..146。
    assertEquals((144..158).toList(), readBlocks)
    assertTrue(summary.hasNonZeroData, "sector 33 的第二个数据块（145）非零应被识别")
    assertTrue(summary.blockPreview.any { it.startsWith("块 145:") })
  }

  @Test
  fun `认证失败或无块的扇区不计入可读且不抛异常`() {
    val summary =
        readMifareSummary(
            sectorCount = 3,
            authenticate = { it != 1 },
            blocksInSector = { if (it == 2) 0 else 4 },
            firstBlockOfSector = { it * 4 },
            readBlock = { zeros16() },
        )

    // sector 0 可读；sector 1 认证失败；sector 2 认证成功但块数为 0
    assertEquals(2, summary.readableSectors)
    assertFalse(summary.hasNonZeroData)
  }

  @Test
  fun `预览条数受 previewLimit 限制`() {
    val summary =
        readMifareSummary(
            sectorCount = 16,
            authenticate = { true },
            blocksInSector = { 4 },
            firstBlockOfSector = { it * 4 },
            readBlock = { zeros16() },
            previewLimit = 2,
        )

    assertEquals(2, summary.blockPreview.size)
  }
}
