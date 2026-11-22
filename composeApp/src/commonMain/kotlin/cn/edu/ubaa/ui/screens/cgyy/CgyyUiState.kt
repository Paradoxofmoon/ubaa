package cn.edu.ubaa.ui.screens.cgyy

import cn.edu.ubaa.api.local.CgyyCaptchaImageData
import cn.edu.ubaa.model.dto.CgyyBuddyListResponse
import cn.edu.ubaa.model.dto.CgyyClickWordCaptchaDto
import cn.edu.ubaa.model.dto.CgyyClickWordCheckResult
import cn.edu.ubaa.model.dto.CgyyDayInfoResponse
import cn.edu.ubaa.model.dto.CgyyLockCodeResponse
import cn.edu.ubaa.model.dto.CgyyOrderPayResult
import cn.edu.ubaa.model.dto.CgyyOrdersPageResponse
import cn.edu.ubaa.model.dto.CgyyPurposeTypeDto
import cn.edu.ubaa.model.dto.CgyyReservationSelectionDto
import cn.edu.ubaa.model.dto.CgyyVenueSiteDto
import kotlinx.datetime.minus

data class CgyyReservationSummary(
    val siteLabel: String,
    val reservationDate: String,
    val spaceName: String,
    val slotLabels: List<String>,
)

/** 运动场点选验证码：用户按 wordList 顺序点选的显示坐标（未缩放）。 */
data class CgyySportCaptchaPoint(val x: Int, val y: Int)

data class CgyyUiState(
    val isInitialLoading: Boolean = false,
    val isDayInfoLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val isOrdersLoading: Boolean = false,
    val isLockCodeLoading: Boolean = false,
    val sites: List<CgyyVenueSiteDto> = emptyList(),
    // 运动场全量可预约站点（未按分类过滤），用于切换分类时重新过滤
    val allSites: List<CgyyVenueSiteDto> = emptyList(),
    val purposeTypes: List<CgyyPurposeTypeDto> = emptyList(),
    val dayInfo: CgyyDayInfoResponse? = null,
    val selectedCampus: String = "",
    val reserveSearchQuery: String = "",
    val selectedSiteId: Int? = null,
    val selectedDate: String = "",
    val selections: List<CgyyReservationSelectionDto> = emptyList(),
    val reservationSummary: CgyyReservationSummary? = null,
    val phone: String = "",
    val theme: String = "",
    val purposeType: Int? = null,
    val joinerNum: String = "1",
    val activityContent: String = "",
    val joiners: String = "",
    val isPhilosophySocialSciences: Boolean = false,
    val isOffSchoolJoiner: Boolean = false,
    val hasTriedSubmitReservation: Boolean = false,
    val orders: CgyyOrdersPageResponse = CgyyOrdersPageResponse(),
    val lockCode: CgyyLockCodeResponse? = null,
    val initialError: String? = null,
    val dayInfoError: String? = null,
    val ordersError: String? = null,
    val lockCodeError: String? = null,
    val actionMessage: String? = null,
    val clickWordCaptcha: CgyyClickWordCaptchaDto? = null,
    val captchaImage: CgyyCaptchaImageData? = null,
    val captchaPoints: List<CgyySportCaptchaPoint> = emptyList(),
    val captchaCheck: CgyyClickWordCheckResult? = null,
    val isCaptchaLoading: Boolean = false,
    val captchaError: String? = null,
    val orderPinClientX: Int? = null,
    val orderPinClientY: Int? = null,
    // 运动场同伴
    val buddies: CgyyBuddyListResponse = CgyyBuddyListResponse(),
    val selectedBuddyIds: Set<Int> = emptySet(),
    val isBuddiesLoading: Boolean = false,
    val buddyError: String? = null,
    val addBuddyUid: String = "",
    val isAddingBuddy: Boolean = false,
    /** 同伴添加成功计数（UI 用它判断添加成功后自动关闭弹窗）。 */
    val buddyAddTick: Int = 0,
    // 运动场支付
    val payResult: CgyyOrderPayResult? = null,
    val isPaying: Boolean = false,
    val payError: String? = null,
    // 运动场支付：cc-pay 收银台（复用校车/电费同款隐藏 WebView 自动唤起微信/支付宝）
    val payCashierUrl: String? = null,
    val payChannel: String = "wx",
    val payChannelPending: Boolean = false,
    /** cc-pay 会话是否已就绪（后台预热，就绪后才渲染收银台 WebView）。 */
    val ccpayReady: Boolean = false,
)
