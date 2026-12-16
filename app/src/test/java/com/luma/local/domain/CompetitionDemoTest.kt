package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 三场景演示：三条合成路线覆盖本地 / 云端 / 已拦截，且拦截不产生云端出站。 */
class CompetitionDemoTest {

    @Test
    fun `three scenarios cover local cloud and blocked in order`() {
        val results = CompetitionDemo.run()
        assertEquals(listOf("offline-local", "cloud-online", "blocked-sensitive-offline"), results.map { it.scenario.id })
        assertEquals(RouteTarget.LOCAL, results[0].decision.target)
        assertEquals(RouteTarget.CLOUD, results[1].decision.target)
        assertEquals(RouteTarget.BLOCKED, results[2].decision.target)
    }

    @Test
    fun `offline local never leaves the device`() {
        val result = CompetitionDemo.run().first { it.scenario.id == "offline-local" }
        assertEquals(RouteTarget.LOCAL, result.decision.target)
        assertFalse(result.cloudEgress)
        assertTrue(result.decision.reasons.contains(RouteReason.NETWORK_OFFLINE))
        assertEquals(0, result.sensitiveFound)
    }

    @Test
    fun `online cloud is a cloud route with no sensitive content`() {
        val result = CompetitionDemo.run().first { it.scenario.id == "cloud-online" }
        assertEquals(RouteTarget.CLOUD, result.decision.target)
        assertTrue(result.cloudEgress)
        assertEquals(0, result.sensitiveFound)
        assertTrue(result.decision.reasons.contains(RouteReason.LOCAL_NOT_READY))
    }

    @Test
    fun `blocked sensitive offline makes zero cloud calls and detects the phone`() {
        val result = CompetitionDemo.run().first { it.scenario.id == "blocked-sensitive-offline" }
        assertEquals(RouteTarget.BLOCKED, result.decision.target)
        // 拒绝出云：路由器 useCloud=false，聊天链路不会进入云端分支，
        // 因此 CloudChatClient / CloudAgentLlm / CrewOrchestrator（collaborator/client）均不会被构造调用。
        assertFalse(result.decision.useCloud)
        assertFalse(result.cloudEgress)
        assertEquals(1, result.sensitiveFound)
        assertTrue(result.decision.reasons.contains(RouteReason.NETWORK_OFFLINE))
        assertTrue(result.decision.reasons.contains(RouteReason.LOCAL_NOT_READY))
    }
}
