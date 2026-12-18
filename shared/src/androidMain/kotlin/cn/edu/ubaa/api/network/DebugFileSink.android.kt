package cn.edu.ubaa.api.network

import java.io.File

/** 调试文件输出目录，供 adb pull 拉取。 */
actual object DebugFileSink {
  actual fun write(fileName: String, content: String) {
    // 调试文件可能含个人数据：仅在调试日志开启时落盘，release 直接跳过。
    if (!platformLogEnabled) return
    runCatching {
      // Android 上 java.io.tmpdir 指向 /data/user/0/<pkg>/cache，无需 Context
      val dir = File(System.getProperty("java.io.tmpdir") ?: ".", "ubaa_debug")
      dir.mkdirs()
      File(dir, fileName).writeText(content)
    }
  }
}
