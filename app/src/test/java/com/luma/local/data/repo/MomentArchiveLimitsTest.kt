package com.luma.local.data.repo

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MomentArchiveLimitsTest {
    @Test
    fun acceptsGeneratedImagePathsButRejectsTraversal() {
        MomentArchiveLimits.requireImageEntry("images/img_0.jpg")
        MomentArchiveLimits.requireImageEntry("images/a-b_1.png")
        listOf(
            "../data.json",
            "images/../../private.txt",
            "images/a/../b.jpg",
            "images/.hidden",
            "images/../b.jpg",
            "images/evil\\path.jpg",
            "images/a\u0000.jpg",
        ).forEach { name ->
            assertFails { MomentArchiveLimits.requireImageEntry(name) }
        }
    }

    @Test
    fun boundedJsonAllowsSmallDataAndRejectsInflation() {
        val data = "{\"moments\":[]}".toByteArray(Charsets.UTF_8)
        assertArrayEquals(data, MomentArchiveLimits.readJson(ByteArrayInputStream(data)))
        val tooLarge = RepeatingInput(MomentArchiveLimits.MAX_JSON_BYTES.toLong() + 1)
        assertFails { MomentArchiveLimits.readJson(tooLarge) }
    }

    @Test
    fun entryReadsNeverExceedRemainingArchiveBudget() {
        assertEquals(
            9L,
            MomentArchiveLimits.copyImage(ByteArrayInputStream(ByteArray(9)), DiscardingOutput(), 10),
        )
        assertFails {
            MomentArchiveLimits.copyImage(RepeatingInput(11), DiscardingOutput(), 10)
        }
        assertFails {
            MomentArchiveLimits.readJson(RepeatingInput(11), 10)
        }
        assertFails {
            MomentArchiveLimits.copyImage(ByteArrayInputStream(ByteArray(1)), DiscardingOutput(), -1)
        }
    }

    @Test
    fun tracksUncompressedTotalsAndRejectsOversizedEntries() {
        assertEquals(10L, MomentArchiveLimits.totalSoFar(4, 6))
        assertFails { MomentArchiveLimits.totalSoFar(MomentArchiveLimits.MAX_ARCHIVE_BYTES, 1) }
        assertFails { MomentArchiveLimits.totalSoFar(-1, 5) }
        assertFails { MomentArchiveLimits.totalSoFar(0, -1) }
        val bigInput = RepeatingInput(MomentArchiveLimits.MAX_IMAGE_BYTES + 1)
        assertFails { MomentArchiveLimits.copyImage(bigInput, DiscardingOutput()) }
    }

    private inline fun assertFails(block: () -> Unit) {
        assertTrue(runCatching(block).exceptionOrNull() is IOException)
    }

    private class RepeatingInput(private var bytesLeft: Long) : java.io.InputStream() {
        override fun read(): Int = if (bytesLeft-- > 0) 0 else -1
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (bytesLeft <= 0) return -1
            val count = minOf(bytesLeft, length.toLong()).toInt()
            buffer.fill(0, offset, offset + count)
            bytesLeft -= count
            return count
        }
    }

    private class DiscardingOutput : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }
}
