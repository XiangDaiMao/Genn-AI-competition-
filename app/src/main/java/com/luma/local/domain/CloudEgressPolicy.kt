package com.luma.local.domain

import com.luma.local.util.AppLanguage

/**
 * 云端出网隐私策略：决定哪些本地专属内容可以进入云端请求。
 *
 * 默认立场是「最小出网」：
 * - 标记为 localOnly 的消息 / 记忆永不出网（聊天路径由 [MessagesForCloud] 统一剔除）；
 * - 虚拟手机属于纯虚构的本地语境（短信、备忘、日记、心愿、心率、手机 AI 问答），
 *   默认**只在本机生成**，必须由用户在设置里显式打开才允许走云端模型；
 * - 其余功能（普通聊天、群聊、朋友圈、角色独白）沿用既有行为。
 */
data class CloudPrivacySettings(
    /** 允许虚拟手机的语境（提示词里含手机内短信/备忘等）发往云端模型。默认关闭。 */
    val allowVirtualPhoneCloud: Boolean = false,
)

object CloudEgressPolicy {

    /** 会组装提示词的生成入口。 */
    enum class Feature(val id: String) {
        CHAT("chat"),
        GROUP_CHAT("group_chat"),
        MOMENTS("moments"),
        WHISPER("whisper"),
        VIRTUAL_PHONE("virtual_phone"),
        OTHER("other"),
    }

    fun cloudAllowed(feature: Feature, privacy: CloudPrivacySettings): Boolean = when (feature) {
        Feature.VIRTUAL_PHONE -> privacy.allowVirtualPhoneCloud
        else -> true
    }

    fun denialMessage(feature: Feature): String = when (feature) {
        Feature.VIRTUAL_PHONE -> AppLanguage.tr(
            "虚拟手机默认只在本机生成：当前没有加载本地模型。请先加载本地模型，或在设置中允许「虚拟手机使用云端模型」。",
            "Virtual phone generates locally by default and no local model is loaded. Load a local model, or allow \"Virtual phone may use the cloud model\" in Settings.",
        )
        else -> AppLanguage.tr(
            "该功能默认只在本机生成，请加载本地模型。",
            "This feature generates locally by default; please load a local model.",
        )
    }

    /**
     * 剔除不允许出网的条目。调用方传入「是否本地专属」判定，
     * 保证聊天/群聊/记忆等路径使用同一条规则，而不是各写一份过滤。
     */
    fun <T> visibleForCloud(items: List<T>, isLocalOnly: (T) -> Boolean): List<T> = items.filterNot(isLocalOnly)
}
