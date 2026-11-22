package cn.edu.ubaa.ui.screens.sport

import cn.edu.ubaa.api.local.CgyyCaptchaImageData
import cn.edu.ubaa.api.storage.PriorityDraft
import cn.edu.ubaa.model.dto.CgyyBuddyDto
import cn.edu.ubaa.model.dto.CgyyClickWordCaptchaDto
import cn.edu.ubaa.model.dto.CgyyClickWordCheckResult
import cn.edu.ubaa.model.dto.CgyyDayInfoResponse
import cn.edu.ubaa.model.dto.CgyyOrderPayResult
import cn.edu.ubaa.ui.screens.cgyy.CgyySportCaptchaPoint
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** 抢场模式中单个意向的实时状态（index = 优先级排名）。 */
data class GrabOptionStatus(
    val index: Int,
    val spaceId: Int,
    val timeLabel: String,
    val displayLabel: String,
    /** 抢场日解析出的真实 timeId；null = 未开放/解析失败。 */
    val resolvedTimeId: Int? = null,
    /** 场馆空间组 id（下单 reservationOrderJson 需要，缺失会报"参数异常，未获取到预约时间"）。 */
    val venueSpaceGroupId: Int? = null,
    val isReservable: Boolean = false,
    val isTaken: Boolean = false,
    val isUnavailable: Boolean = false,
    val isActive: Boolean = false,
    /** 连续失败次数（非网络错误），>=2 视为该意向不可用。 */
    val failCount: Int = 0,
)

data class SportGrabUiState(
    val targetDate: String = "",
    // ---- 预选模式 ----
    val drafts: List<PriorityDraft> = emptyList(),
    val referenceSiteId: Int = 0,
    val referenceDate: String = "",
    val referenceDayInfo: CgyyDayInfoResponse? = null,
    val isReferenceLoading: Boolean = false,
    val referenceError: String? = null,
    val editingDraft: PriorityDraft? = null,
    // ---- 同伴 ----
    val grabBuddies: List<CgyyBuddyDto> = emptyList(),
    val isGrabBuddiesLoading: Boolean = false,
    val grabBuddyError: String? = null,
    val grabBuddyAddUid: String = "",
    val isAddingGrabBuddy: Boolean = false,
    /** 同伴添加成功计数（UI 用它关添加弹窗）。 */
    val buddyAddTick: Int = 0,
    // ---- 抢场模式 ----
    val grabActive: Boolean = false,
    val grabDraft: PriorityDraft? = null,
    val grabDayInfo: CgyyDayInfoResponse? = null,
    val optionStatuses: List<GrabOptionStatus> = emptyList(),
    val windowOpened: Boolean = false,
    val activeOptionIndex: Int = -1,
    /** 连续提交失败次数（不含"已被抢"降级；>= MAX_CONSECUTIVE_FAILURES 即停止，防止反复弹验证码）。 */
    val consecutiveSubmitFailures: Int = 0,
    /** 用户关闭验证码后的自动重锁冷却截止（epoch ms），冷却期内不自动弹新验证码。 */
    val dismissCooldownUntil: Long = 0,
    // ---- 验证码 ----
    val captcha: CgyyClickWordCaptchaDto? = null,
    val captchaImage: CgyyCaptchaImageData? = null,
    val captchaPoints: List<CgyySportCaptchaPoint> = emptyList(),
    val captchaCheck: CgyyClickWordCheckResult? = null,
    val isCaptchaLoading: Boolean = false,
    val captchaError: String? = null,
    val isSubmitting: Boolean = false,
    val message: String? = null,
    /** 抢到的订单号（非空 = 成功结束）。 */
    val result: String? = null,
    /** 「开始抢场」按钮点击坐标（orderPin 数据源，自动提交复用）。 */
    val pinClientX: Int = 0,
    val pinClientY: Int = 0,
    // ---- 抢到订单后的支付（复用 cc-pay 收银台机制） ----
    val payCashierUrl: String? = null,
    val payChannel: String = "wx",
    val payChannelPending: Boolean = false,
    val ccpayReady: Boolean = false,
    val payResult: CgyyOrderPayResult? = null,
    val isPaying: Boolean = false,
    val payError: String? = null,
)

/** 抢场提交失败分类：决定降级/重试/停止。 */
internal enum class SubmitFailureKind {
  TAKEN,
  CAPTCHA_ERROR,
  TRANSIENT,
  UNKNOWN,
}
