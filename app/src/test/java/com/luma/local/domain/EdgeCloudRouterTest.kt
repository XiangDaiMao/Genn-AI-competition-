package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 端云协同路由：每条规则一个用例，断言目标端与原因码。 */
class EdgeCloudRouterTest {

    private val bothReady = RouteEnvironment(
        network = NetworkQuality.GOOD,
        availableMemoryMb = 6_000,
        localModelMb = 500,
        localModelReady = true,
        cloudReady = true,
    )
    private val clean = PrivacyScan.CLEAN
    private val sensitive = PrivacyGuard.scan("我的手机号是 13800138000")
    // 1500 字符、无工具、无领域关键词：复杂度 = 1500/50 = 30，落在 (25, 60) 的中间区间。
    private val midTask = TaskProfile("请帮我解释这个概念的来龙去脉，并举两个例子说明适用场景和注意事项。".repeat(50))

    private fun decide(
        task: TaskProfile = midTask,
        env: RouteEnvironment = bothReady,
        mode: RouteMode = RouteMode.AUTO,
        policy: PrivacyPolicy = PrivacyPolicy.REDACT,
        scan: PrivacyScan = clean,
    ) = EdgeCloudRouter.decide(task, env, mode, policy, scan)

    @Test
    fun `blocked when neither side is available`() {
        val d = decide(env = bothReady.copy(localModelReady = false, cloudReady = false))
        assertEquals(RouteTarget.BLOCKED, d.target)
        assertTrue(d.reasons.contains(RouteReason.BOTH_UNAVAILABLE))
        assertFalse(d.allowFallback)
    }

    @Test
    fun `only one side available uses it`() {
        assertEquals(RouteTarget.CLOUD, decide(env = bothReady.copy(localModelReady = false)).target)
        val local = decide(env = bothReady.copy(cloudReady = false))
        assertEquals(RouteTarget.LOCAL, local.target)
        assertEquals(listOf(RouteReason.CLOUD_NOT_CONFIGURED), local.reasons)
    }

    @Test
    fun `low memory keeps the model off the device`() {
        val env = bothReady.copy(availableMemoryMb = 800, localModelMb = 2_400)
        assertFalse(env.hasMemoryForLocal)
        val d = decide(env = env, mode = RouteMode.LOCAL_PREFERRED)
        assertEquals(RouteTarget.CLOUD, d.target)
        assertTrue(d.reasons.contains(RouteReason.LOW_MEMORY))
    }

    @Test
    fun `manual only modes are hard constraints and never fall back`() {
        val local = decide(mode = RouteMode.LOCAL_ONLY)
        assertEquals(RouteTarget.LOCAL, local.target)
        assertFalse(local.allowFallback)
        val cloud = decide(mode = RouteMode.CLOUD_ONLY, task = TaskProfile("你好"))
        assertEquals(RouteTarget.CLOUD, cloud.target)
        assertFalse(cloud.allowFallback)
        // 所选的一端不可用：拒绝，而不是悄悄改走另一端
        val blockedLocal = decide(env = bothReady.copy(localModelReady = false), mode = RouteMode.LOCAL_ONLY)
        assertEquals(RouteTarget.BLOCKED, blockedLocal.target)
        assertTrue(blockedLocal.reasons.contains(RouteReason.MODE_UNAVAILABLE))
        val blockedCloud = decide(env = bothReady.copy(cloudReady = false), mode = RouteMode.CLOUD_ONLY)
        assertEquals(RouteTarget.BLOCKED, blockedCloud.target)
    }

    @Test
    fun `never leave device policy refuses cloud for sensitive content`() {
        val d = decide(policy = PrivacyPolicy.LOCAL_ONLY, scan = sensitive, mode = RouteMode.CLOUD_ONLY)
        assertEquals(RouteTarget.BLOCKED, d.target)
        assertTrue(d.reasons.contains(RouteReason.PRIVACY_FORBIDS_CLOUD))
        // 没有本地模型时同样拒绝，而不是「破例」上云
        val noLocal = decide(env = bothReady.copy(localModelReady = false), policy = PrivacyPolicy.LOCAL_ONLY, scan = sensitive)
        assertEquals(RouteTarget.BLOCKED, noLocal.target)
        // 不含敏感信息时可以正常上云
        assertEquals(RouteTarget.CLOUD, decide(policy = PrivacyPolicy.LOCAL_ONLY, scan = clean, mode = RouteMode.CLOUD_ONLY).target)
    }

    @Test
    fun `local first keeps sensitive content on the device when it can`() {
        val d = decide(policy = PrivacyPolicy.LOCAL_FIRST, scan = sensitive, task = TaskProfile("写一篇很长的深度分析".repeat(40)))
        assertEquals(RouteTarget.LOCAL, d.target)
        assertEquals(listOf(RouteReason.PRIVACY_LOCAL_FIRST), d.reasons)
        // 没有本地模型：脱敏后上云
        val redacted = decide(env = bothReady.copy(localModelReady = false), policy = PrivacyPolicy.LOCAL_FIRST, scan = sensitive)
        assertEquals(RouteTarget.CLOUD, redacted.target)
        assertTrue(redacted.redactBeforeUpload)
        assertFalse(redacted.needsUserApproval)
    }

    @Test
    fun `sensitive content is always redacted before leaving the device`() {
        listOf(PrivacyPolicy.REDACT, PrivacyPolicy.ASK, PrivacyPolicy.LOCAL_FIRST).forEach { policy ->
            val d = decide(env = bothReady.copy(localModelReady = false), policy = policy, scan = sensitive)
            assertEquals(policy.name, RouteTarget.CLOUD, d.target)
            assertTrue(policy.name, d.redactBeforeUpload)
        }
        val cleanDecision = decide(scan = clean)
        assertFalse(cleanDecision.redactBeforeUpload)
        assertFalse(cleanDecision.needsUserApproval)
    }

    @Test
    fun `ask policy requires approval and forbids silent fallback`() {
        val d = decide(env = bothReady.copy(localModelReady = false), policy = PrivacyPolicy.ASK, scan = sensitive)
        assertTrue(d.needsUserApproval)
        assertFalse(d.allowFallback)
        // 不含敏感信息时不需要授权
        assertFalse(decide(policy = PrivacyPolicy.ASK, scan = clean).needsUserApproval)
    }

    @Test
    fun `bad network prefers the device`() {
        val d = decide(env = bothReady.copy(network = NetworkQuality.OFFLINE))
        assertEquals(RouteTarget.LOCAL, d.target)
        assertEquals(listOf(RouteReason.NETWORK_OFFLINE), d.reasons)
        val poor = decide(env = bothReady.copy(network = NetworkQuality.POOR), task = TaskProfile("深入分析一下".repeat(60)))
        assertEquals(RouteTarget.LOCAL, poor.target)
        assertTrue(poor.allowFallback)
        // 只有云端可用且断网：拒绝
        val offlineNoLocal = decide(env = bothReady.copy(network = NetworkQuality.OFFLINE, localModelReady = false))
        assertEquals(RouteTarget.BLOCKED, offlineNoLocal.target)
    }

    @Test
    fun `explicit user request wins over complexity`() {
        val hard = TaskProfile("深入分析".repeat(80), userRequestedLocal = true)
        assertEquals(RouteTarget.LOCAL, decide(task = hard).target)
        val easy = TaskProfile("你好", userRequestedCloud = true)
        assertEquals(RouteTarget.CLOUD, decide(task = easy).target)
    }

    @Test
    fun `complexity splits simple and complex tasks`() {
        val simple = decide(task = TaskProfile("你好"))
        assertEquals(RouteTarget.LOCAL, simple.target)
        assertEquals(listOf(RouteReason.TASK_SIMPLE), simple.reasons)
        val complex = decide(task = TaskProfile("请实现一个排序算法并分析时间复杂度，给出代码和测试".repeat(60), needsTools = true))
        assertEquals(RouteTarget.CLOUD, complex.target)
        assertEquals(listOf(RouteReason.TASK_COMPLEX), complex.reasons)
        assertTrue(complex.allowFallback)
    }

    @Test
    fun `mid band follows manual preference then cost sensitivity`() {
        val auto = decide()
        assertEquals(RouteTarget.CLOUD, auto.target)
        assertEquals(listOf(RouteReason.DEFAULT_CLOUD), auto.reasons)
        assertEquals(RouteTarget.LOCAL, decide(mode = RouteMode.LOCAL_PREFERRED).target)
        assertEquals(RouteTarget.CLOUD, decide(mode = RouteMode.CLOUD_PREFERRED).target)
        val cheap = decide(env = bothReady.copy(costSensitive = true))
        assertEquals(RouteTarget.LOCAL, cheap.target)
        assertEquals(listOf(RouteReason.COST_SENSITIVE), cheap.reasons)
    }

    @Test
    fun `fallback can be disabled and never applies to cloud failure under ask policy`() {
        val noFallback = EdgeCloudRouter.decide(midTask, bothReady.copy(network = NetworkQuality.POOR), RouteMode.AUTO, PrivacyPolicy.REDACT, clean, fallbackEnabled = false)
        assertEquals(RouteTarget.LOCAL, noFallback.target)
        assertFalse(noFallback.allowFallback)
        val fromCloud = EdgeCloudRouter.decide(midTask, bothReady, RouteMode.AUTO, PrivacyPolicy.REDACT, sensitive, fallbackEnabled = true)
        assertTrue(fromCloud.useCloud && fromCloud.allowFallback)
    }

    @Test
    fun `complexity score is bounded and monotonic in length`() {
        assertEquals(0, EdgeCloudRouter.estimateComplexity("", needsTools = false))
        assertTrue(EdgeCloudRouter.estimateComplexity("x".repeat(100_000), needsTools = true) in 0..100)
        val short = EdgeCloudRouter.estimateComplexity("解释一下", needsTools = false)
        val long = EdgeCloudRouter.estimateComplexity("解释一下".repeat(300), needsTools = false) // 1200 字符 → 24
        assertEquals(24, long)
        assertTrue(long > short)
        assertTrue(short < EdgeCloudRouter.COMPLEXITY_SIMPLE_BELOW)
    }

    @Test
    fun `every non blocked decision carries at least one reason`() {
        listOf(RouteMode.AUTO, RouteMode.LOCAL_PREFERRED, RouteMode.CLOUD_PREFERRED).forEach { mode ->
            val d = decide(mode = mode)
            assertTrue(d.reasons.isNotEmpty())
        }
    }
}
