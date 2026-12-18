package cn.edu.ubaa.api.network

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DebugFileSinkTest {
  private val fileName = "debug_file_sink_gate_test_${System.nanoTime()}.txt"
  private val file =
      File(File(System.getProperty("java.io.tmpdir"), "ubaa_debug"), fileName)

  @AfterTest
  fun cleanup() {
    file.delete()
    platformLogEnabled = true
  }

  @Test
  fun `write is skipped when platform logging is disabled`() {
    platformLogEnabled = false

    DebugFileSink.write(fileName, "personal-data")

    assertFalse(file.exists(), "release (platformLogEnabled=false) must not write debug files")
  }

  @Test
  fun `write still works when platform logging is enabled`() {
    platformLogEnabled = true

    DebugFileSink.write(fileName, "debug-data")

    assertTrue(file.exists(), "debug builds should still be able to dump diagnostic pages")
    assertTrue(file.readText().contains("debug-data"))
  }
}
