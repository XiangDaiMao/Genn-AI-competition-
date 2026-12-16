package com.luma.local.data.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 下载目录的源限定：只在部分源上核验过的文件，不得从未核验的源下载。 */
class ModelCatalogSourceTest {

    private val hfMirror = ModelCatalog.sourceById("hf-mirror")
    private val official = ModelCatalog.sourceById("hf")
    private val modelscope = ModelCatalog.sourceById("modelscope")

    @Test
    fun `every catalog entry carries a full sha-256 and a positive size`() {
        ModelCatalog.models.forEach { model ->
            assertTrue(model.id, Regex("^[0-9a-f]{64}$").matches(model.sha256))
            assertTrue(model.id, model.sizeBytes > 0)
            assertTrue(model.id, model.fileName.endsWith(".gguf") || model.fileName.endsWith(".litertlm"))
            assertTrue(model.id, model.repo.contains("/"))
        }
    }

    @Test
    fun `liteRT entries stay available on all three sources`() {
        ModelCatalog.models.filter { it.fileName.endsWith(".litertlm") }.forEach { model ->
            assertTrue(model.id, model.sourceIds.isEmpty())
            ModelCatalog.sources.forEach { source -> assertTrue(model.id, model.supports(source)) }
        }
    }

    @Test
    fun `chinese gguf entries are restricted to the verified source`() {
        val qwen = ModelCatalog.modelById("qwen35-0.8b-q4km")!!
        val minicpm = ModelCatalog.modelById("minicpm5-1b-q4km")!!
        listOf(qwen, minicpm).forEach { model ->
            assertEquals(model.id, setOf("modelscope"), model.sourceIds)
            assertTrue(model.supports(modelscope))
            assertFalse("${model.id} 未在 HF 源核验", model.supports(hfMirror))
            assertFalse("${model.id} 未在 HF 官方源核验", model.supports(official))
        }
        // 核验值原样写入（ModelScope 仓库文件接口，2026-11-26）。
        assertEquals(532_517_120L, qwen.sizeBytes)
        assertEquals("bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517", qwen.sha256)
        assertEquals(688_065_920L, minicpm.sizeBytes)
        assertEquals("81b64d05a23b17b34c475f42b3e72fbde62d4b92cc34541f7a8031d0752deafa", minicpm.sha256)
    }

    @Test
    fun `download url points at the verified file on the verified source`() {
        val qwen = ModelCatalog.modelById("qwen35-0.8b-q4km")!!
        assertEquals(
            "https://modelscope.cn/models/unsloth/Qwen3.5-0.8B-GGUF/resolve/master/Qwen3.5-0.8B-Q4_K_M.gguf",
            ModelCatalog.downloadUrl(qwen, modelscope),
        )
    }
}
