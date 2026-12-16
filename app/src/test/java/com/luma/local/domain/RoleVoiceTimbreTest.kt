package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoleVoiceTimbreTest {
    @Test
    fun chatAvatarStyleDefaultsToWeChatAndRoundTrips() {
        assertEquals(ChatAvatarStyle.WECHAT, ChatAvatarStyle.fromId(null))
        assertEquals(ChatAvatarStyle.WECHAT, ChatAvatarStyle.fromId("unknown"))
        assertEquals(ChatAvatarStyle.CLASSIC, ChatAvatarStyle.fromId("classic"))
        assertEquals(ChatAvatarStyle.COMPACT, ChatAvatarStyle.fromId("compact"))
    }

    @Test
    fun roleVoiceTimbreJsonRoundTripAndUrlNormalization() {
        val profile = RoleVoiceTimbreProfile(
            mode = RoleVoiceTimbreProfile.MODE_CUSTOM_API,
            presetId = VoiceTimbrePreset.GENTLE_FEMALE.id,
            customEndpoint = "https://api.siliconflow.cn/v1",
            customApiKey = "sk-test",
            customModel = "FunAudioLLM/CosyVoice2-0.5B",
            customVoice = "FunAudioLLM/CosyVoice2-0.5B:anna",
            sampleLine = "你好呀",
        )
        assertEquals("https://api.siliconflow.cn/v1/audio/speech", profile.resolvedSpeechUrl())
        assertTrue(profile.isCustomApiReady())

        val restored = RoleVoiceTimbreProfile.fromJson(profile.toJson())
        assertEquals(profile, restored)

        val rootOnly = profile.copy(customEndpoint = "http://192.168.1.8:8080")
        assertEquals("http://192.168.1.8:8080/v1/audio/speech", rootOnly.resolvedSpeechUrl())

        val incomplete = profile.copy(customVoice = "")
        assertFalse(incomplete.isCustomApiReady())
    }

    @Test
    fun clampBoundsAndPresetDefaults() {
        assertEquals(1.40f, RoleVoiceTimbreProfile.clampRate(9.0f), 0.001f)
        assertEquals(0.70f, RoleVoiceTimbreProfile.clampRate(0.1f), 0.001f)
        assertEquals(1.50f, RoleVoiceTimbreProfile.clampPitch(5.0f), 0.001f)
        assertEquals(0.60f, RoleVoiceTimbreProfile.clampPitch(-1.0f), 0.001f)
        assertTrue(VoiceTimbrePreset.BRIGHT_GIRL.defaultPitch > VoiceTimbrePreset.DEEP_MALE.defaultPitch)
    }
}
