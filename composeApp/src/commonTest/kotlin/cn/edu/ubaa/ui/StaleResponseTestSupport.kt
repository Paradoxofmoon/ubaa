package cn.edu.ubaa.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 模拟真实网络层：取消被 `catch (e: Exception)` 吞掉后仍按原节奏返回旧结果。
 *
 * 各 API 的 local 实现普遍用 `catch (e: Exception)` 兜底（CancellationException 也是 Exception）， 所以仅
 * `Job.cancel()` 不能保证旧响应不回调；ViewModel 必须用代际校验丢弃过期结果。 测试里用本函数构造「已取消但仍在稍后返回旧结果」的响应，验证代际校验确实生效。
 */
internal suspend fun delaySwallowingCancellation(ms: Long) {
  try {
    withContext(NonCancellable) { delay(ms) }
  } catch (_: CancellationException) {
    // 吞掉取消：后续仍按旧请求的结果回调
  }
}
