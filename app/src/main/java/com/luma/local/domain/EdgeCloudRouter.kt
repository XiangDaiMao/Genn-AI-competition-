package com.luma.local.domain

/** 手动切换模式；[AUTO] 之外都是用户显式偏好，仍受可用性与隐私约束。 */
enum class RouteMode(val labelZh: String, val labelEn: String) {
    AUTO("自动", "Auto"),
    LOCAL_PREFERRED("优先本地", "Prefer on-device"),
    CLOUD_PREFERRED("优先云端", "Prefer cloud"),
    LOCAL_ONLY("仅本地", "On-device only"),
    CLOUD_ONLY("仅云端", "Cloud only"),
}

/** 隐私策略。无论哪种策略，只要内容出网且检出敏感信息，都会先脱敏；差别在于「是否允许出网 / 是否需要用户授权」。 */
enum class PrivacyPolicy(val labelZh: String, val labelEn: String) {
    /** 本地优先：检出敏感信息且有本地模型时走本地；没有本地模型时脱敏后上云。 */
    LOCAL_FIRST("本地优先", "Local first"),

    /** 上传前脱敏：不改变路由，只保证外发内容已脱敏。 */
    REDACT("上传前脱敏", "Redact before upload"),

    /** 用户授权：检出敏感信息且要出网时，必须先获得用户本次授权。 */
    ASK("每次询问", "Ask every time"),

    /** 禁止外传：检出敏感信息时绝不使用云端；没有本地模型则拒绝生成。 */
    LOCAL_ONLY("禁止外传", "Never leave device"),
}

enum class NetworkQuality { OFFLINE, POOR, GOOD, UNKNOWN }

enum class RouteTarget { LOCAL, CLOUD, BLOCKED }

/** 路由原因码：写入决策记录与实验数据，便于复现「为什么走了这一端」。 */
enum class RouteReason(val labelZh: String, val labelEn: String) {
    BOTH_UNAVAILABLE("本地与云端均不可用", "Neither side is available"),
    LOCAL_NOT_READY("本地模型未就绪", "On-device model is not ready"),
    LOW_MEMORY("可用内存不足以加载本地模型", "Not enough memory for the on-device model"),
    CLOUD_NOT_CONFIGURED("未配置云端模型", "Cloud model is not configured"),
    MODE_LOCAL_ONLY("用户选择仅本地", "User chose on-device only"),
    MODE_CLOUD_ONLY("用户选择仅云端", "User chose cloud only"),
    MODE_UNAVAILABLE("用户选择的一端不可用", "The side chosen by the user is unavailable"),
    PRIVACY_FORBIDS_CLOUD("含敏感信息且策略为禁止外传", "Sensitive content and the policy forbids uploading"),
    PRIVACY_LOCAL_FIRST("含敏感信息，本地优先", "Sensitive content, local first"),
    PRIVACY_NEEDS_APPROVAL("含敏感信息，需用户授权后才能上云", "Sensitive content, user approval required"),
    NETWORK_OFFLINE("网络不可用", "Network is offline"),
    NETWORK_POOR("网络较差", "Network is poor"),
    USER_REQUESTED_LOCAL("用户指定本地", "User requested on-device"),
    USER_REQUESTED_CLOUD("用户指定云端", "User requested cloud"),
    TASK_SIMPLE("任务简单，本地即可完成", "Simple task, on-device is enough"),
    TASK_COMPLEX("任务复杂度高，交给云端", "Complex task, handled by cloud"),
    COST_SENSITIVE("用户关注调用成本，优先本地", "User is cost-sensitive, prefer on-device"),
    MODE_PREFERENCE("按手动偏好选择", "Chosen by manual preference"),
    DEFAULT_CLOUD("两端均可用，默认云端以保证质量", "Both available, cloud by default for quality"),
}

/** 一次请求的任务画像。 */
data class TaskProfile(
    val input: String,
    val needsTools: Boolean = false,
    val userRequestedLocal: Boolean = false,
    val userRequestedCloud: Boolean = false,
) {
    /** 0–100 的启发式复杂度，见 [EdgeCloudRouter.estimateComplexity]。 */
    val complexity: Int get() = EdgeCloudRouter.estimateComplexity(input, needsTools)
}

/** 决策时的设备与网络环境快照。 */
data class RouteEnvironment(
    val network: NetworkQuality,
    /** 系统当前可用内存（MB）。 */
    val availableMemoryMb: Long,
    /** 本地模型文件大小（MB）；0 表示没有本地模型。 */
    val localModelMb: Long,
    val localModelReady: Boolean,
    val cloudReady: Boolean,
    val costSensitive: Boolean = false,
) {
    /** 加载本地模型所需的可用内存：权重 + 上下文缓存与计算缓冲的余量。 */
    val requiredMemoryMb: Long get() = localModelMb + localModelMb / 4 + 512

    val hasMemoryForLocal: Boolean get() = localModelMb > 0 && availableMemoryMb >= requiredMemoryMb
    val localAvailable: Boolean get() = localModelReady && hasMemoryForLocal
}

data class RouteDecision(
    val target: RouteTarget,
    val reasons: List<RouteReason>,
    /** 是否需要在上传前脱敏（检出敏感信息且内容将出网）。 */
    val redactBeforeUpload: Boolean,
    /** 是否需要用户本次授权后才能出网。 */
    val needsUserApproval: Boolean,
    /** 首选一端失败后是否允许回退到另一端。 */
    val allowFallback: Boolean,
) {
    val useCloud: Boolean get() = target == RouteTarget.CLOUD
    val isBlocked: Boolean get() = target == RouteTarget.BLOCKED

    companion object {
        fun blocked(vararg reasons: RouteReason) = RouteDecision(
            RouteTarget.BLOCKED, reasons.toList(), redactBeforeUpload = false, needsUserApproval = false, allowFallback = false,
        )
    }
}

/**
 * 端云协同路由器（纯 Kotlin，无 Android 依赖）。
 *
 * 决策优先级（高 → 低），任何一条命中即返回，并记录原因码：
 * 1. 可用性：两端都不可用则拒绝；只有一端可用且隐私允许，则用可用的一端；
 * 2. 手动模式：仅本地 / 仅云端是硬约束，所选一端不可用则拒绝（不偷偷改走另一端）；
 * 3. 隐私：检出敏感信息时，按策略决定「本地 / 询问 / 脱敏后上云 / 拒绝」；
 * 4. 网络：断网或网络差时优先本地；
 * 5. 用户显式指定；
 * 6. 任务复杂度：简单任务本地、复杂任务云端，中间区间按手动偏好 / 成本敏感度决定。
 *
 * 复杂度是启发式打分而非能力测量，阈值集中定义为常量，供实验系统做对照与调参。
 */
object EdgeCloudRouter {

    const val COMPLEXITY_SIMPLE_BELOW = 25
    const val COMPLEXITY_COMPLEX_ABOVE = 60

    private val complexityMarkers = listOf(
        "代码", "函数", "算法", "报错", "调试", "证明", "推导", "对比", "分析", "综述", "论文", "统计", "优化", "实现", "review", "debug",
    )
    private val depthMarkers = listOf("仔细", "深入", "详细", "一步步", "逐", "step by step", "thorough")

    /** 启发式复杂度：输入长度 0–40，长文档 +15，需要工具 +25，领域关键词每个 +3（最多 +15），要求深入 +5。 */
    fun estimateComplexity(input: String, needsTools: Boolean): Int {
        val text = input.lowercase()
        var score = minOf(40, input.length / 50)
        if (input.length >= 6_000) score += 15
        if (needsTools) score += 25
        score += minOf(5, complexityMarkers.count { text.contains(it) }) * 3
        if (depthMarkers.any { text.contains(it) }) score += 5
        return score.coerceIn(0, 100)
    }

    fun decide(
        task: TaskProfile,
        env: RouteEnvironment,
        mode: RouteMode,
        policy: PrivacyPolicy,
        scan: PrivacyScan,
        fallbackEnabled: Boolean = true,
    ): RouteDecision {
        val reasons = ArrayList<RouteReason>(3)
        val localOk = env.localAvailable
        val cloudOk = env.cloudReady
        val sensitive = scan.hasSensitive
        val forbidden = sensitive && policy == PrivacyPolicy.LOCAL_ONLY

        fun localReason(): RouteReason =
            if (env.localModelMb > 0 && env.localModelReady && !env.hasMemoryForLocal) RouteReason.LOW_MEMORY else RouteReason.LOCAL_NOT_READY

        // 1. 可用性
        if (!localOk && !cloudOk) return RouteDecision.blocked(localReason(), RouteReason.CLOUD_NOT_CONFIGURED, RouteReason.BOTH_UNAVAILABLE)

        // 2. 手动硬约束
        when (mode) {
            RouteMode.LOCAL_ONLY -> {
                if (!localOk) return RouteDecision.blocked(RouteReason.MODE_LOCAL_ONLY, localReason(), RouteReason.MODE_UNAVAILABLE)
                return RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.MODE_LOCAL_ONLY), false, false, false)
            }
            RouteMode.CLOUD_ONLY -> {
                if (forbidden) return RouteDecision.blocked(RouteReason.MODE_CLOUD_ONLY, RouteReason.PRIVACY_FORBIDS_CLOUD)
                if (!cloudOk) return RouteDecision.blocked(RouteReason.MODE_CLOUD_ONLY, RouteReason.CLOUD_NOT_CONFIGURED, RouteReason.MODE_UNAVAILABLE)
                return cloud(listOf(RouteReason.MODE_CLOUD_ONLY), sensitive, policy, fallback = false)
            }
            else -> Unit
        }

        // 3. 只有一端可用（上云需过隐私关与网络关）
        if (!localOk) {
            if (forbidden) return RouteDecision.blocked(localReason(), RouteReason.PRIVACY_FORBIDS_CLOUD)
            if (env.network == NetworkQuality.OFFLINE) {
                return RouteDecision.blocked(localReason(), RouteReason.NETWORK_OFFLINE, RouteReason.BOTH_UNAVAILABLE)
            }
            val net = if (env.network == NetworkQuality.POOR) listOf(RouteReason.NETWORK_POOR) else emptyList()
            return cloud(listOf(localReason()) + net, sensitive, policy, fallbackEnabled)
        }
        if (!cloudOk) return RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.CLOUD_NOT_CONFIGURED), false, false, false)

        // 以下两端均可用
        if (sensitive && policy == PrivacyPolicy.LOCAL_FIRST) {
            return RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.PRIVACY_LOCAL_FIRST), false, false, false)
        }
        when (env.network) {
            NetworkQuality.OFFLINE -> return RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.NETWORK_OFFLINE), false, false, false)
            NetworkQuality.POOR -> return RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.NETWORK_POOR), false, false, fallbackEnabled)
            else -> Unit
        }
        if (task.userRequestedLocal) return RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.USER_REQUESTED_LOCAL), false, false, fallbackEnabled)
        if (task.userRequestedCloud) return cloud(listOf(RouteReason.USER_REQUESTED_CLOUD), sensitive, policy, fallbackEnabled)

        val complexity = task.complexity
        if (complexity >= COMPLEXITY_COMPLEX_ABOVE) return cloud(listOf(RouteReason.TASK_COMPLEX), sensitive, policy, fallbackEnabled)
        if (complexity < COMPLEXITY_SIMPLE_BELOW) {
            return RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.TASK_SIMPLE), false, false, fallbackEnabled)
        }
        // 中等复杂度：按手动偏好 / 成本敏感度
        return when {
            mode == RouteMode.LOCAL_PREFERRED -> RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.MODE_PREFERENCE), false, false, fallbackEnabled)
            mode == RouteMode.CLOUD_PREFERRED -> cloud(listOf(RouteReason.MODE_PREFERENCE), sensitive, policy, fallbackEnabled)
            env.costSensitive -> RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.COST_SENSITIVE), false, false, fallbackEnabled)
            else -> cloud(listOf(RouteReason.DEFAULT_CLOUD), sensitive, policy, fallbackEnabled)
        }
    }

    private fun cloud(reasons: List<RouteReason>, sensitive: Boolean, policy: PrivacyPolicy, fallback: Boolean): RouteDecision = RouteDecision(
        target = RouteTarget.CLOUD,
        reasons = reasons,
        redactBeforeUpload = sensitive,
        // 「每次询问」策略下不允许静默回退到云端：回退同样需要用户授权，因此关闭。
        needsUserApproval = sensitive && policy == PrivacyPolicy.ASK,
        allowFallback = fallback && policy != PrivacyPolicy.ASK,
    )
}
