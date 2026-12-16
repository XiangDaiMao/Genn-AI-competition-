package com.luma.local.voice

import com.luma.local.data.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceReplyTest {
    private fun message(
        id: Long,
        role: String = MessageEntity.ROLE_ASSISTANT,
        complete: Boolean = true,
        error: Boolean = false,
    ) = MessageEntity(
        id = id, conversationId = 1L, role = role, content = "回复 $id", createdAt = id,
        isComplete = complete, isError = error,
    )

    @Test fun generationFinishingBeforeRoomEmissionDoesNotReplayHistory() {
        val history = listOf(message(1, MessageEntity.ROLE_USER), message(2))
        assertNull(voiceReplyAfter(history, afterMessageId = 2))
        // 生成已结束，但 Room 先发出未完成快照，随后才发出完整回复。
        assertNull(voiceReplyAfter(history + message(4, complete = false), 2))
        assertEquals(4L, voiceReplyAfter(history + message(4), 2)?.id)
    }

    @Test fun userTranscriptIsNeverSpokenAsAnAssistantReply() {
        assertNull(voiceReplyAfter(listOf(message(3, MessageEntity.ROLE_USER)), 2))
    }

    @Test fun failedTurnReturnsItsErrorInsteadOfThePreviousSuccessfulReply() {
        val result = voiceReplyAfter(listOf(message(2), message(4, error = true)), 2)
        assertEquals(4L, result?.id)
        assertTrue(result?.isError == true)
    }

    @Test fun stoppedOrPartiallyFailedTurnIsNotSpoken() {
        assertNull(voiceReplyAfter(listOf(message(2), message(4, complete = false)), 2))
    }

    @Test fun nextTurnCannotReplayTheFirstTurnsReply() {
        assertNull(voiceReplyAfter(listOf(message(2), message(4)), 4))
        assertEquals(6L, voiceReplyAfter(listOf(message(2), message(4), message(6)), 4)?.id)
    }

    @Test fun emptyConversationWaitsForItsFirstReply() {
        assertNull(voiceReplyAfter(emptyList(), 0))
        assertEquals(2L, voiceReplyAfter(listOf(message(1, MessageEntity.ROLE_USER), message(2)), 0)?.id)
    }
}
