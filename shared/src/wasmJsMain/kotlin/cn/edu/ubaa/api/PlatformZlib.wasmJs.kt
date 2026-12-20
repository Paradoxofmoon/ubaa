package cn.edu.ubaa.api.plantform

internal actual object PlatformZlib {
  actual fun compress(input: ByteArray): ByteArray =
      error("iClass 企微协议 zlib 在 Wasm 未实现")

  actual fun decompress(input: ByteArray): ByteArray =
      error("iClass 企微协议 zlib 在 Wasm 未实现")
}
