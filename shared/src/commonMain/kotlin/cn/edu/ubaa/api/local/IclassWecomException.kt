package cn.edu.ubaa.api.local

/**
 * 企微原生链路的分阶段异常。`stage` 用于给用户可读的提示分类，`detail` 是技术细节（只进日志，不直接给用户看）。
 *
 * 阶段（按调用顺序）：
 * - [CONFIG]：`qywx.buaa.edu.cn` 配置/公钥获取（网络或接口变更）
 * - [LOGIN]：RSA 登录（密码错误 / 账号不匹配）
 * - [SESSION]：`get_st` / `get_hkey` → 会话建立（协议或网络）
 * - [OAUTH]：`check_oauth2` → 拿 OAuth code（企微授权被拒 / 权限问题）
 */
internal class IclassWecomException(
    val stage: Stage,
    val detail: String,
) : IllegalStateException(detail) {
  enum class Stage {
    CONFIG,
    LOGIN,
    SESSION,
    OAUTH,
  }

  /** 排障用的短摘要：`stage: detail`（detail 里不要放密码等敏感信息）。 */
  fun shortDiagnostic(): String = "${stage.name}: $detail"

  /** 给用户看的一句话（中文，不含技术细节）。 */
  fun userMessage(): String =
      when (stage) {
        Stage.CONFIG -> "无法连接企业微信授权服务（请检查网络，或稍后再试）"
        Stage.LOGIN -> "企业微信登录失败：账号或密码不正确（需与统一认证一致）"
        Stage.SESSION -> "企业微信会话建立失败，请重试"
        Stage.OAUTH -> "企业微信授权被拒绝：请确认已在智慧北航 / 企业微信中登录过 iClass"
      }
}
