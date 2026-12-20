package cn.edu.ubaa.api.feature

import cn.edu.ubaa.api.ConnectionRuntime
import cn.edu.ubaa.model.dto.CardBalanceData

/** 校园卡充值支付方式。 */
data class CardPayWay(
    val id: String,
    val name: String,
    val text: String,
    val channel: String, // 如 wxpay/alipay/ylpay
)

/** 校园卡充值发起支付的结果。 */
data class CardRechargeResult(
    val payUrl: String? = null,
    val payQrCode: String? = null,
    val payWebForm: String? = null,
    val cashierUrl: String? = null,
)

/** 校园一卡通（校园卡）API 服务。 提供校园卡余额查询、充值等功能。 */
interface CardApiBackend {
  /** 查询当前用户的一卡通余额。 */
  suspend fun getBalance(): Result<CardBalanceData>

  /** 查询校园卡充值可用的支付方式列表。默认返回空则使用兜底。 */
  suspend fun getRechargePayWays(): Result<List<CardPayWay>> = Result.success(emptyList())

  /**
   * 校园卡充值：创建订单（渠道无关，微信/支付宝在收银台页选择），返回收银台地址。
   *
   * @param amount 充值金额（元），需在账单项 minAmount~maxAmount 内。
   * @return 收银台地址等结果；页面用隐藏 WebView 打开收银台并自动点选支付方式。
   */
  suspend fun beginRecharge(amount: String): Result<CardRechargeResult>
}

/** 校园一卡通 API 服务入口。 根据当前连接模式自动选择直连、WebVPN 或中继后端。 */
open class CardApi(
    private val backendProvider: () -> CardApiBackend = { ConnectionRuntime.apiFactory().cardApi() }
) {
  internal constructor(backend: CardApiBackend) : this({ backend })

  private fun currentBackend(): CardApiBackend = backendProvider()

  /**
   * 查询校园卡余额。
   *
   * @return 包含余额与待领取金额的 [Result]。若失败则包含异常信息。
   */
  open suspend fun getBalance(): Result<CardBalanceData> {
    return currentBackend().getBalance()
  }

  /** 查询校园卡充值可用的支付方式列表。 */
  suspend fun getRechargePayWays(): Result<List<CardPayWay>> {
    return currentBackend().getRechargePayWays()
  }

  /** 校园卡充值：创建订单，返回收银台地址（渠道无关，由收银台页选微信/支付宝）。 */
  open suspend fun beginRecharge(amount: String): Result<CardRechargeResult> {
    return currentBackend().beginRecharge(amount)
  }
}
