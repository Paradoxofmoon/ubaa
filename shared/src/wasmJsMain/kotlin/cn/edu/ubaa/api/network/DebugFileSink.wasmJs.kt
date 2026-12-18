package cn.edu.ubaa.api.network

/** 调试文件输出。Wasm(浏览器)无文件系统，no-op（与 iOS 一致）。 */
actual object DebugFileSink {
  actual fun write(fileName: String, content: String) {
    // 与其它平台保持一致：调试日志关闭时不写调试文件；wasmJs 当前仍为 no-op。
    if (!platformLogEnabled) return
    // no-op on wasmJs
  }
}
