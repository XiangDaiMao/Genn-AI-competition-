package com.luma.local.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTurnPolicyTest {

    @Test fun blankOrWhitespaceIsNotSubmitted() {
        assertFalse(VoiceTurnPolicy.shouldSubmit("", "", 0L, 100L))
        assertFalse(VoiceTurnPolicy.shouldSubmit("   \n ", "", 0L, 100L))
    }

    @Test fun identicalTextWithinWindowIsDuplicate() {
        assertFalse(
            VoiceTurnPolicy.shouldSubmit(
                text = " 我在听 ",
                previousText = "我在听",
                previousAt = 1_000L,
                now = 1_500L,
            ),
        )
    }

    @Test fun identicalTextAfterWindowIsAccepted() {
        assertTrue(
            VoiceTurnPolicy.shouldSubmit(
                text = "我在听",
                previousText = "我在听",
                previousAt = 1_000L,
                now = 1_000L + VoiceTurnPolicy.DUPLICATE_WINDOW_MS,
            ),
        )
    }

    @Test fun differentTextAlwaysAccepted() {
        assertTrue(VoiceTurnPolicy.shouldSubmit("换个话题", "我在听", 1_000L, 1_200L))
    }

    @Test fun firstTurnIsAccepted() {
        assertTrue(VoiceTurnPolicy.shouldSubmit("你好", "", 0L, 1_000L))
    }
}
