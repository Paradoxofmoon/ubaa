package cn.edu.ubaa.ui.common.state

/**
 * 一次异步加载的状态：**数据 + 阶段 + 错误** 三合一，刷新时保留旧数据。
 *
 * 之前每个 ViewModel 都各自摆一套 `isLoading / isRefreshing / error / data` 字段，
 * 语义还略有差异（有的刷新时清空数据、有的保留；有的失败清空、有的保留）。统一成这个类型后：
 * - `startLoading()`：没有数据时进 `Loading`，已有数据时进 `Refreshing`（界面可以继续显示旧数据）
 * - `success(value)`：进 `Ready`
 * - `failure(message)`：进 `Failed`，**保留上一次的数据**（避免一次网络抖动就把界面清空）
 */
data class Loadable<T>(
    val data: T? = null,
    val phase: Phase = Phase.Idle,
    val error: String? = null,
) {
  enum class Phase {
    Idle,
    Loading,
    Refreshing,
    Ready,
    Failed,
  }

  /** 首次加载（无数据时的 loading）。 */
  val isLoading: Boolean
    get() = phase == Phase.Loading

  /** 增量刷新（已有数据时的 loading）。 */
  val isRefreshing: Boolean
    get() = phase == Phase.Refreshing

  /** 是否已有可展示的数据（Failed 时也可能有旧数据）。 */
  val hasData: Boolean
    get() = data != null

  /** 进入加载态：有数据走 Refreshing，没数据走 Loading。 */
  fun startLoading(): Loadable<T> =
      copy(phase = if (data == null) Phase.Loading else Phase.Refreshing, error = null)

  fun success(value: T): Loadable<T> = Loadable(data = value, phase = Phase.Ready, error = null)

  /** 失败：保留旧数据，只标记错误。 */
  fun failure(message: String): Loadable<T> = copy(phase = Phase.Failed, error = message)

  /** 重置为初始态。 */
  fun reset(): Loadable<T> = Loadable()

  companion object {
    /** 便捷构造：直接是就绪态。 */
    fun <T> ready(value: T): Loadable<T> = Loadable(data = value, phase = Phase.Ready)
  }
}
