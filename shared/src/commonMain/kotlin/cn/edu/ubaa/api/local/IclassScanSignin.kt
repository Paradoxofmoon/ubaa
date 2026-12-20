package cn.edu.ubaa.api.local

import kotlinx.coroutines.CancellationException

/**
 * 层 3：iClass 扫码签到的**完整**原生链路（2026-12 签名协议）。
 *
 * 步骤（每一步都由 UBAA 上游 Rust 实现 `crates/ubaa_core/src/features/signin/scan.rs` 校对）：
 * 1. `GET https://qywx.buaa.edu.cn/wework_admin/client_corp_conf?...` → corp_id + RSA 公钥；
 * 2. RSA PKCS#1 v1.5 登录（命令 5006 `ad_domain_login_task`）→ user_id + tgt + tgt_key；
 * 3. `get_st`(3004) → session_key/session_ticket；`get_hkey`(10) → hkey；`check_login_status`(2251)；
 * 4. 业务帧命令 131 `check_oauth2` → 回调 URL 里的企微 OAuth `code`；
 * 5. `POST iclass:8346 /app/course/get_sign_secret.action?code=` → `taskid` + `signSecret`；
 * 6. `HMAC-SHA256(signSecret, "JYDSIGN"+taskid+nonce+"stu_scan_sign")` → `POST
 *    /app/course/stu_scan_sign.action?courseSchedId=&timestamp=&id=&taskid=&nonce=&signature=`。
 *
 * ⚠️ 该链路只对「本人账号 + 本人密码」成立，且需要校园网/直连（`qywx.buaa.edu.cn` 可达）。 WebVPN 模式不支持（企微网关不走 VPN 包装）；iOS
 * 不支持（缺平台同级实现在 shared）。 合规：本对象只做协议本身，不提供代签/批量签到；调用方需自行保证「本人现场签到」。
 */
internal object IclassScanSignin {
  /** 走完整企微原生链路拿到 OAuth code，失败抛 [IclassWecomException]（带阶段）。 */
  suspend fun fetchWecomOAuthCode(username: String, password: String): String {
    val client = createWecomClient()
    val config = client.loadConfig()
    val login = client.loginWithPassword(config, username, password)
    val session = client.exchange(login)
    return client.checkOauth2(session, IclassScanSignProtocol.WECOM_OAUTH_URL)
  }

  /**
   * 把企微链路上任何异常转成 [IclassWecomException]（网络类错误也分类），供上层取 `userMessage()`。
   * 已在 [IclassWecomException] 里的一律原样返回。
   */
  fun classify(error: Throwable): IclassWecomException =
      when (error) {
        is IclassWecomException -> error
        else ->
            IclassWecomException(
                IclassWecomException.Stage.CONFIG,
                "企微链路异常: ${error.message ?: error::class.simpleName}",
            )
      }

  /**
   * 完整签到：拿 code → `get_sign_secret` → HMAC 签名 → 提交。
   *
   * 由 [LocalSigninApiBackend] 的 `performSigninWithCode` 完成第 5-6 步； 本函数只负责前置的企微 OAuth code（第 1-4 步）。
   */
  suspend fun performSignin(
      backend: LocalSigninApiBackend,
      username: String,
      password: String,
      courseId: String,
  ): Result<cn.edu.ubaa.model.dto.SigninActionResponse> {
    return try {
      val code = fetchWecomOAuthCode(username, password)
      backend.performSigninWithCode(courseId, code)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }
}
