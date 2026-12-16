package com.luma.local.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechChunkerTest {

    @Test fun blankTextProducesNothing() {
        assertTrue(SpeechChunker.split("").isEmpty())
        assertTrue(SpeechChunker.split("   \n ").isEmpty())
    }

    @Test fun shortReplyStaysOneChunk() {
        val reply = "我在楼下等你。"
        assertEquals(listOf(reply), SpeechChunker.split(reply))
    }

    @Test fun longReplySplitsWithoutLosingCharacters() {
        val reply = "今天风很大，我把外套拉链拉到最高。路上看见一只橘猫蹲在便利店门口，它盯着我手里的关东煮看了很久。我没忍住分给它一根鱼丸，结果它吃完就跑，连头都没回。"
        val chunks = SpeechChunker.split(reply)
        assertTrue("应当切成多句", chunks.size > 1)
        assertTrue("每段不超过上限", chunks.all { it.length <= SpeechChunker.CHUNK_CHARS })
        assertEquals("切分不能丢字", reply, chunks.joinToString(""))
    }

    @Test fun sentenceWithoutPunctuationIsHardSplit() {
        val runOn = "啊".repeat(SpeechChunker.CHUNK_CHARS + 80)
        val chunks = SpeechChunker.split(runOn)
        assertEquals(2, chunks.size)
        assertTrue(chunks.all { it.length <= SpeechChunker.CHUNK_CHARS })
        assertEquals(runOn, chunks.joinToString(""))
    }

    @Test fun tailIsMergedIntoPreviousShortSentence() {
        val reply = "好。" + "我在外面。" + "马上回"
        val chunks = SpeechChunker.split(reply)
        assertEquals(reply, chunks.joinToString(""))
        assertTrue(chunks.last().endsWith("马上回"))
    }
}
