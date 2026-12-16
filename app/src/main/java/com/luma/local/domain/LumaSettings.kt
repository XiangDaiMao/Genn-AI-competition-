package com.luma.local.domain

/** 推理后端偏好。 */
enum class BackendPreference {
    AUTO,
    CPU,
    GPU,
}

/** 界面主题偏好。 */
enum class ThemePreference {
    DARK,
    LIGHT,
    SYSTEM,
}

/** 配色来源：Luma 品牌配色，或跟随系统壁纸的 Material You 动态取色。 */
enum class ColorStyle {
    LUMA,
    DYNAMIC,
}

/**
 * 应用的全部可配置项。
 *
 * 这些值统一保存在 DataStore 中，推理参数会在创建 Conversation 时生效。
 */
data class LumaSettings(
    val selectedIdentityId: Long = 1L,
    val selectedModelId: Long = -1L,
    val temperature: Float = 0.8f,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val maxTokens: Int = 1024,
    val contextTokens: Int = 4096,
    val backend: BackendPreference = BackendPreference.AUTO,
    val theme: ThemePreference = ThemePreference.LIGHT,
    val colorStyle: ColorStyle = ColorStyle.LUMA,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    /** 模型下载源 id（程序内置源列表中的一项）。 */
    val downloadSourceId: String = "hf-mirror",
    /** 云端大模型 API 配置；enabled 且 isConfigured 时聊天优先走云端。 */
    val cloud: CloudSettings = CloudSettings(),
    /** 会员状态（等级 + 已兑换码）；权限判定一律走 [MembershipController]。 */
    val membership: MembershipState = MembershipState(),
    val cloudConnections: List<CloudConnection> = emptyList(),
    val activeCloudConnectionId: String = "",
    val cloudProfiles: Map<CloudProviderKind, CloudSettings> = emptyMap(),
    /** 会员自动生成朋友圈开关（默认关闭）。 */
    val momentAutoGenerate: Boolean = false,
    /** PRO 本次生效的朋友圈提示词模板。 */
    val momentPromptOneshot: String = "",
    /** PRO 设为默认的朋友圈提示词模板。 */
    val momentPromptDefault: String = "",
    /** 显示模型思考内容（对齐 iOS「设置 → 聊天」开关）。 */
    val showProviderThinking: Boolean = true,
    /** 显示首页占卜入口（对齐 iOS「设置 → 互动」开关）。 */
    val showHomeDivination: Boolean = true,
    /** 启用快捷回复 / 帮助我回复建议。 */
    val replyAssistEnabled: Boolean = true,
    /** 4 种强调色（海蓝 / 暮紫 / 青碧 / 暖橙，对齐 iOS AccentTint）。 */
    val accentTint: AccentTint = AccentTint.BLUE,
    /** 聊天背景预设（对齐 iOS ChatWallpaperStyle）。 */
    val chatWallpaper: ChatWallpaperStyle = ChatWallpaperStyle.LUMA,
    /** 启用「续火花」互动。 */
    val sparkEnabled: Boolean = true,
    /** 思维连接默认轮数（1～10）。 */
    val defaultThoughtLinkTurns: Int = ThoughtLinkPolicy.DEFAULT_TURNS,
    /** 朋友圈角色自动点赞策略（开关 + 上限 1～6，对齐 iOS IOS-QA-22）。 */
    val autoRoleLikesEnabled: Boolean = true,
    val autoRoleLikesMax: Int = 3,
    /** 本地推理累计估算 Token 统计（对齐 iOS LocalTokenUsage）。 */
    val localTokenStats: LocalTokenUsageStats = LocalTokenUsageStats(),
    /** AI 主动来电 / 定时来电计划配置（对齐 iOS IncomingCallSettings）。 */
    val incomingCall: IncomingCallSettings = IncomingCallSettings(),
    /** 独立记忆自动总结配置（对齐 iOS MemorySummarySettings）。 */
    val memorySummary: MemorySummarySettings = MemorySummarySettings(),
    /** 云端出网隐私开关（虚拟手机等内容是否允许进入云端请求）。 */
    val privacy: CloudPrivacySettings = CloudPrivacySettings(),
    /** 竞赛版：端云协同、隐私策略、智能体与实验指标的开关；原版默认关闭。 */
    val edgeCloud: EdgeCloudSettings = EdgeCloudSettings(),
) {
    companion object {
        const val STANDARD_SYSTEM_PROMPT =
            "You are Luma, a helpful AI assistant running fully offline on the user's phone. " +
                "Be accurate, concise and friendly. Reply in the same language as the user " +
                "unless asked otherwise. Use Markdown when it improves readability."

        /** 竞赛版默认人设：通用人工智能助手（不再绑定恋爱陪伴定位）。 */
        const val COMPETITION_SYSTEM_PROMPT =
            "You are Genn AI, a general-purpose AI assistant. You may run on the user's device or through a " +
                "cloud model chosen by the app. Be accurate, concise and friendly; state uncertainty instead of " +
                "guessing. Reply in the same language as the user unless asked otherwise. " +
                "Use Markdown when it improves readability."

        /** 当前版本的默认系统提示词；按 [Edition] 在原版 / 竞赛版之间切换。 */
        val DEFAULT_SYSTEM_PROMPT: String
            get() = if (Edition.competition) COMPETITION_SYSTEM_PROMPT else STANDARD_SYSTEM_PROMPT
    }
}

/** Resolve a role without mutating global settings or borrowing another provider's credentials. */
fun LumaSettings.forRole(role: Role?): LumaSettings {
    if (role == null) return this
    return when (role.modelSource) {
        "local" -> copy(selectedModelId = role.defaultModelId, cloud = cloud.copy(enabled = false))
        "cloud" -> {
            if(role.cloudProviderId.startsWith("connection:")) {
                val id=role.cloudProviderId.removePrefix("connection:")
                val saved=cloudConnections.firstOrNull{it.id==id}
                val issue=when {
                    saved==null -> com.luma.local.util.AppLanguage.tr(
                        "此 API 配置已删除，请重新选择",
                        "This API profile was deleted. Please select another.",
                    )
                    !MembershipController.canUseApi(membership.level,cloudConnections,id) -> com.luma.local.util.AppLanguage.tr(
                        "此 API 配置需要更高会员等级，请到会员中心升级或重新选择配置",
                        "This API profile requires a higher membership tier. Upgrade in Membership or choose another profile.",
                    )
                    else -> null
                }
                return copy(selectedModelId=-1L,cloud=(saved?.config ?: CloudSettings()).copy(enabled=true,accessIssue=issue))
            }
            val provider = CloudProviderKind.fromId(role.cloudProviderId)
            val profile = cloudProfiles[provider]?.takeIf {
                provider.id == role.cloudProviderId && it.provider == provider
            } ?: CloudSettings(provider = provider)
            copy(
                selectedModelId = -1L,
                cloud = profile.copy(enabled = true, provider = provider, model = role.cloudModel),
            )
        }
        else -> this
    }
}

/** 传给推理层的采样参数快照。 */
data class SamplerSettings(
    val temperature: Float,
    val topP: Float,
    val topK: Int,
)
