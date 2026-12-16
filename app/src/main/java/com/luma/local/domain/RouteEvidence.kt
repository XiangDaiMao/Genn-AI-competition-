package com.luma.local.domain

/**
 * 一次生成的路由凭证，仅供竞赛版聊天页展示「本地 / 云端 / 已拦截」轻量卡片。
 *
 * 只含结构化字段（枚举与计数），不含 prompt、聊天原文、脱敏映射、密钥或原始报错正文；
 * 不落盘、不导出，也不进入实验统计。真实执行状态在发送 / 回退位置采集，不依赖模型输出推测。
 */
data class RouteEvidence(
    /** 计划路线（路由器给出的首选目标）。 */
    val planned: RouteTarget,
    /** 计划路线的可读原因码（复用 [RouteReason]，UI 层再取多语言标签）。 */
    val plannedReasons: List<RouteReason>,
    /** 实际执行：LOCAL / CLOUD / BLOCKED。 */
    val actual: RouteTarget,
    /** 是否真的发起了云端请求（进入云端发送路径）。拦截与本地生成为 false。 */
    val cloudRequested: Boolean,
    /** 实际发往云端的脱敏后字符数；本地或拦截为 0。 */
    val cloudCharsSent: Int,
    /** 检出的敏感项数量。 */
    val sensitiveFound: Int,
    /** 被替换为占位符的敏感项数量。 */
    val sensitiveRedacted: Int,
    /** 是否发生云端失败 → 本地回退。 */
    val fallbackUsed: Boolean,
) {
    companion object {
        /**
         * 由「计划决策」与「实际执行位置」采到的信号汇总出凭证。
         *
         * - [cloudAttempted] 表示是否进入云端发送路径；
         * - [fallbackUsed] 表示云端失败后已改走本地；
         * - 被拦截时强制 [cloudCharsSent] = 0，保证「拦截时没有云端出站」。
         */
        fun resolve(
            planned: RouteDecision,
            sensitiveFound: Int,
            cloudAttempted: Boolean,
            cloudCharsSent: Int,
            sensitiveRedacted: Int,
            fallbackUsed: Boolean,
        ): RouteEvidence {
            val actual = when {
                planned.isBlocked -> RouteTarget.BLOCKED
                cloudAttempted && fallbackUsed -> RouteTarget.LOCAL
                cloudAttempted -> RouteTarget.CLOUD
                else -> RouteTarget.LOCAL
            }
            return RouteEvidence(
                planned = planned.target,
                plannedReasons = planned.reasons,
                actual = actual,
                cloudRequested = cloudAttempted,
                cloudCharsSent = if (planned.isBlocked) 0 else cloudCharsSent,
                sensitiveFound = sensitiveFound,
                sensitiveRedacted = sensitiveRedacted,
                fallbackUsed = fallbackUsed,
            )
        }
    }
}
