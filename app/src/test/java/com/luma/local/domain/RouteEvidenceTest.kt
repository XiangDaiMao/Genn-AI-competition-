package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 路由凭证汇总：计划 / 实际 / 是否发起云端请求 / 回退 / 脱敏计数。 */
class RouteEvidenceTest {

    @Test
    fun `blocked route has no cloud request and forces zero cloud chars`() {
        val planned = RouteDecision.blocked(RouteReason.LOCAL_NOT_READY, RouteReason.NETWORK_OFFLINE, RouteReason.BOTH_UNAVAILABLE)
        val evidence = RouteEvidence.resolve(
            planned = planned,
            sensitiveFound = 2,
            cloudAttempted = false,
            cloudCharsSent = 0,
            sensitiveRedacted = 0,
            fallbackUsed = false,
        )
        assertEquals(RouteTarget.BLOCKED, evidence.actual)
        assertEquals(RouteTarget.BLOCKED, evidence.planned)
        assertFalse(evidence.cloudRequested)
        assertEquals(0, evidence.cloudCharsSent)
        assertEquals(2, evidence.sensitiveFound)
        // 即使执行位置误传非零出云字符，拦截也应强制归零，保证「拦截时没有云端出站」。
        val forced = RouteEvidence.resolve(planned, 2, false, cloudCharsSent = 999, 0, false)
        assertEquals(0, forced.cloudCharsSent)
    }

    @Test
    fun `cloud route keeps actual cloud and sent chars`() {
        val planned = RouteDecision(RouteTarget.CLOUD, listOf(RouteReason.TASK_COMPLEX), false, false, true)
        val evidence = RouteEvidence.resolve(planned, 0, true, cloudCharsSent = 320, 0, false)
        assertEquals(RouteTarget.CLOUD, evidence.actual)
        assertTrue(evidence.cloudRequested)
        assertEquals(320, evidence.cloudCharsSent)
        assertFalse(evidence.fallbackUsed)
    }

    @Test
    fun `cloud to local fallback records actual local and keeps cloud request flag`() {
        val planned = RouteDecision(RouteTarget.CLOUD, listOf(RouteReason.TASK_COMPLEX), false, false, true)
        val evidence = RouteEvidence.resolve(
            planned = planned,
            sensitiveFound = 2,
            cloudAttempted = true,
            cloudCharsSent = 180,
            sensitiveRedacted = 2,
            fallbackUsed = true,
        )
        // 实际路线正确：计划云端、实际已回退本地。
        assertEquals(RouteTarget.CLOUD, evidence.planned)
        assertEquals(RouteTarget.LOCAL, evidence.actual)
        assertTrue(evidence.cloudRequested)
        assertTrue(evidence.fallbackUsed)
        assertEquals(180, evidence.cloudCharsSent)
        assertEquals(2, evidence.sensitiveRedacted)
    }

    @Test
    fun `local route never marks cloud request`() {
        val planned = RouteDecision(RouteTarget.LOCAL, listOf(RouteReason.PRIVACY_LOCAL_FIRST), false, false, false)
        val evidence = RouteEvidence.resolve(planned, 1, false, cloudCharsSent = 0, 0, false)
        assertEquals(RouteTarget.LOCAL, evidence.actual)
        assertFalse(evidence.cloudRequested)
        assertEquals(0, evidence.cloudCharsSent)
        assertEquals(1, evidence.sensitiveFound)
        assertEquals(0, evidence.sensitiveRedacted)
    }
}
