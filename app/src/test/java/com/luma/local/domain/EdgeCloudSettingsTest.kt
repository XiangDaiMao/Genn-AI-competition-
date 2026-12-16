package com.luma.local.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeCloudSettingsTest {

    @Test
    fun `defaults follow the edition`() {
        val defaults = EdgeCloudSettings()
        assertEquals(Edition.competition, defaults.enabled)
        assertEquals(Edition.competition, defaults.metricsEnabled)
        assertEquals(RouteMode.AUTO, defaults.mode)
        assertTrue(defaults.fallbackEnabled)
        assertFalse("智能体默认关闭，避免擅自增加云端调用", defaults.agentMode)
        assertFalse(defaults.multiAgent)
    }

    @Test
    fun `encode and decode round trip`() {
        val value = EdgeCloudSettings(
            enabled = false, mode = RouteMode.CLOUD_PREFERRED, privacy = PrivacyPolicy.ASK,
            fallbackEnabled = false, agentMode = true, multiAgent = true, metricsEnabled = false,
            idleUnload = false, loadGuard = false,
        )
        assertEquals(value, EdgeCloudSettings.decode(value.encode()))
    }

    @Test
    fun `unknown enum names and broken json fall back to defaults`() {
        val raw = JSONObject().put("enabled", true).put("mode", "SOMETHING_OLD").put("privacy", "REDACT").toString()
        val decoded = EdgeCloudSettings.decode(raw)
        assertEquals(RouteMode.AUTO, decoded.mode)
        assertEquals(PrivacyPolicy.REDACT, decoded.privacy)
        assertEquals(EdgeCloudSettings(), EdgeCloudSettings.decode("not json"))
        assertEquals(EdgeCloudSettings(), EdgeCloudSettings.decode(null))
        assertEquals(EdgeCloudSettings(), EdgeCloudSettings.decode(""))
    }
}
