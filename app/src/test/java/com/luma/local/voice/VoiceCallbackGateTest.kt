package com.luma.local.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallbackGateTest {
    @Test fun liveTokenAndRecognizerAreAccepted() {
        assertTrue(VoiceCallbackGate.isCurrent(7, 7, recognizerMatches = true, callActive = true))
    }

    @Test fun lateCallbackAfterCancelIsRejected() {
        // 取消后令牌递增：旧回调拿着 7，当前已是 8。
        assertFalse(VoiceCallbackGate.isCurrent(7, 8, recognizerMatches = true, callActive = true))
    }

    @Test fun callbackFromReplacedRecognizerIsRejected() {
        assertFalse(VoiceCallbackGate.isCurrent(8, 8, recognizerMatches = false, callActive = true))
    }

    @Test fun callbackAfterCallEndedIsRejected() {
        assertFalse(VoiceCallbackGate.isCurrent(8, 8, recognizerMatches = true, callActive = false))
    }

    @Test fun rapidRestartOnlyNewestSessionSurvives() {
        // 模拟 start → cancel → start：只有最新令牌 2 的回调有效。
        val stale = listOf(0, 1)
        stale.forEach { token ->
            assertFalse(VoiceCallbackGate.isCurrent(token, 2, recognizerMatches = true, callActive = true))
        }
        assertTrue(VoiceCallbackGate.isCurrent(2, 2, recognizerMatches = true, callActive = true))
    }
}
