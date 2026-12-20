package cn.edu.ubaa.api.plantform

/** zlib（RFC 1950）压缩/解压。i 北航原生协议的 `check_oauth2` 等业务帧体积超过 100 字节时会先 zlib 压缩。 */
internal expect object PlatformZlib {
  fun compress(input: ByteArray): ByteArray

  fun decompress(input: ByteArray): ByteArray
}
