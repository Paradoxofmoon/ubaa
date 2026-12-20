package cn.edu.ubaa.api.plantform

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

internal actual object PlatformZlib {
  actual fun compress(input: ByteArray): ByteArray {
    val deflater = Deflater()
    deflater.setInput(input)
    deflater.finish()
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(1024)
    while (!deflater.finished()) {
      val count = deflater.deflate(buffer)
      output.write(buffer, 0, count)
    }
    deflater.end()
    return output.toByteArray()
  }

  actual fun decompress(input: ByteArray): ByteArray {
    val inflater = Inflater()
    inflater.setInput(input)
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(1024)
    while (!inflater.finished()) {
      val count = inflater.inflate(buffer)
      if (count == 0) break
      output.write(buffer, 0, count)
    }
    inflater.end()
    return output.toByteArray()
  }
}
