package com.luma.local.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AnswerTextFilterTest {
    @Test fun splitMarkersNeverEmitThinkingText() {
        val raw = "<think>private reasoning</think>你好。<|channel>thought\nmore private reasoning<channel|>欢迎回来。"
        for (size in 1..raw.length) {
            val filter = AnswerTextFilter()
            val parts = raw.chunked(size).map(filter::accept)
            parts.forEach { assertFalse(it.contains("private")) }
            assertEquals("你好。欢迎回来。", parts.joinToString("") + filter.finish())
        }
    }

    @Test fun interruptedReasoningCannotBecomeAnAnswer() {
        assertEquals("", answerText("<think>Interrupted mid-thought"))
        assertEquals("Answer", answerText("Answer<thi"))
        assertEquals("普通回复，包含 1 < 2。", answerText("普通回复，包含 1 < 2。"))
    }
}
