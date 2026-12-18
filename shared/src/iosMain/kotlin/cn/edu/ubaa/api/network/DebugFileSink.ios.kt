package cn.edu.ubaa.api.network

/** 调试文件输出，供诊断使用。iOS 暂不实现。 */
actual object DebugFileSink {
  actual fun write(fileName: String, content: String) {
    // 与其它平台保持一致：调试日志关闭时不写调试文件；iOS 当前仍为 no-op。
    if (!platformLogEnabled) return
    // no-op on iOS
  }
}
