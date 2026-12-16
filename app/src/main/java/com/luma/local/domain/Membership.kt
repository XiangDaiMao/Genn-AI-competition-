package com.luma.local.domain

import com.luma.local.util.AppLanguage

/**
 * v0.10.0 会员体系：等级、状态与唯一的权限判定入口。
 *
 * 等级唯一来源 = `LumaSettings.membership`（DataStore `membership_level_v1`）。
 * 全部权限判定收敛到 [MembershipController] 纯函数；UI 层禁止出现
 * `if (level == PRO)` 式的具体权限判断（渲染徽章/选中项等展示逻辑除外）。
 */
enum class MembershipLevel(private val nameZh: String, private val nameEn: String) {
    FREE("普通", "Free"),
    MEMBER("会员", "Member"),
    PRO("PRO", "PRO");

    val displayName: String get() = AppLanguage.tr(nameZh, nameEn)

    /** 当前等级是否不低于 [other]（枚举顺序即等级高低）。 */
    fun isAtLeast(other: MembershipLevel): Boolean = ordinal >= other.ordinal
}

/** 会员状态快照：等级 + 已兑换作废码（防重放展示与校验读取）。 */
data class MembershipState(
    val level: MembershipLevel = MembershipLevel.FREE,
    val redeemedCodes: Set<String> = emptySet(),
)

/**
 * 会员权限判定的唯一入口（object 纯函数，无状态、无副作用）。
 *
 * 消费方：API 管理页/添加页、`SettingsRepository` 存储层兜底 check、
 * 角色模型选择器、朋友圈页（自动生成 / PRO 提示词）、会员中心权益表。
 */
object MembershipController {

    /** 普通用户/会员最多保存 1 个 API 配置；PRO 无上限。 */
    fun maxApiConfigs(level: MembershipLevel): Int =
        if (level == MembershipLevel.PRO) Int.MAX_VALUE else 1

    /** 是否允许再新增一个 API 配置。 */
    fun canAddApi(level: MembershipLevel, currentCount: Int): Boolean =
        currentCount < maxApiConfigs(level)

    /** 指定配置是否存在且当前等级可用（非 PRO 仅第一个配置可用）。 */
    fun canUseApi(level: MembershipLevel, connections: List<CloudConnection>, id: String): Boolean =
        connections.any { it.id == id } &&
            (level == MembershipLevel.PRO || connections.firstOrNull()?.id == id)

    /**
     * 降级锁定（渲染期判定，不做数据迁移）：连接存在但超出非 PRO 配额。
     * 锁定配置可见不可用，升级后自动恢复。
     */
    fun isConnectionLocked(level: MembershipLevel, connections: List<CloudConnection>, id: String): Boolean =
        connections.any { it.id == id } && !canUseApi(level, connections, id)

    /** 会员自动生成朋友圈：等级 ≥ MEMBER。 */
    fun canAutoMoment(level: MembershipLevel): Boolean = level.isAtLeast(MembershipLevel.MEMBER)

    /** PRO 自定义提示词：仅 PRO。 */
    fun canMomentPrompt(level: MembershipLevel): Boolean = level == MembershipLevel.PRO
}

/** 兑换码校验结果三态（US4：三种文案必须可区分，UI 不得合并后两类）。 */
sealed class RedeemResult {
    /** 兑换成功，等级已写入（由调用方持久化）。 */
    data class Success(val level: MembershipLevel) : RedeemResult()

    /** 格式错误或不在码表中。 */
    object Invalid : RedeemResult()

    /** 已被使用（防重放命中）。 */
    object AlreadyUsed : RedeemResult()
}
