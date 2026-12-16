package com.luma.local.voice

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceModelsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun corruptZipNeverBecomesAnInstalledModel() = runBlocking {
        val dir = File(context.cacheDir, "vosk-invalid-${System.nanoTime()}").apply { mkdir() }
        try {
            val sandbox = object : ContextWrapper(context) {
                override fun getFilesDir(): File = dir
            }
            val bad = File(dir, "corrupt.zip").apply { writeText("invalid archive") }
            val store = VoiceModelStore(sandbox)
            store.install(VoiceModelPack.ENGLISH, Uri.fromFile(bad))
            val failed = withTimeout(10_000) { store.transfer.first { it?.phase == VoiceModelTransfer.Phase.Failed } }
            assertTrue(failed?.error.orEmpty().contains("校验"))
            assertNull(store.openModel(VoiceModelPack.ENGLISH))
            assertEquals(setOf(VoiceModelPack.MANDARIN), store.installed.value)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun bundledMandarinModelDecodesPcmWithoutAnInstalledPack() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("voiceFixture") == "true")
        val store = VoiceModelStore(context)
        assertTrue(VoiceModelPack.MANDARIN in store.installed.value)
        val file = File(context.filesDir, "vosk-qa-mandarin.pcm")
        val pcm = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        checkNotNull(store.openModel(VoiceModelPack.MANDARIN)).use { model ->
            val text = model.newUtterance().use { decoder ->
                val chunk = ShortArray(1600)
                var finalText: String? = null
                while (pcm.hasRemaining() && finalText == null) {
                    val count = minOf(pcm.remaining(), chunk.size)
                    pcm.get(chunk, 0, count)
                    finalText = decoder.accept(chunk, count)
                }
                finalText ?: decoder.finish()
            }.filterNot { it.isWhitespace() }
            assertTrue("Recognized fixture as $text", text.contains("公园") && text.contains("散步"))
            println("Mandarin fixture recognized: $text")
            model.newUtterance().use { decoder ->
                repeat(15) { assertNull(decoder.accept(ShortArray(1600), 1600)) }
                assertEquals("", decoder.finish())
            }
        }
    }
}
