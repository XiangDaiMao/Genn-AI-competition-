package com.luma.local.util

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 图片解码缓存键与同键并发去重的行为测试（纯 JVM，不需要设备）。
 *
 * 覆盖的回归点：
 * 1. 同一路径、内容未变 → 键稳定（仍能命中缓存，不会每帧重新解码）；
 * 2. 同一路径被覆盖（mtime/长度变化）→ 键变化（不再显示旧图）；
 * 3. content:// 等非文件来源 → 键里不含修改标识，保持原行为；
 * 4. 文件不存在 → 无标识，交由解码失败分支处理；
 * 5. 同键并发请求只执行一次真正的解码，等待者复用结果。
 */
class ImageCacheKeyAndSingleFlightTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun cacheKey(uri: String, target: Int): String =
        com.luma.local.ui.components.ImageCacheKey.of(uri, target)

    @Test
    fun `同一路径内容未变时键保持稳定`() {
        val file = temp.newFile("avatar.img").apply { writeText("v1") }
        val first = cacheKey(file.absolutePath, 96)
        val second = cacheKey(file.absolutePath, 96)
        assertEquals("未改动文件不应换键，否则每次都重新解码", first, second)
        assertEquals("文件键应为 uri@尺寸@修改标识", 2, first.count { it == '@' })
    }

    @Test
    fun `同一路径被覆盖后键必须变化`() {
        val file = temp.newFile("attach.img").apply { writeText("old") }
        val before = cacheKey(file.absolutePath, 400)
        // 覆盖成不同长度内容，并显式推进 mtime（部分文件系统 mtime 精度为秒）。
        file.writeText("brand-new-content")
        file.setLastModified(System.currentTimeMillis() + 2000)
        val after = cacheKey(file.absolutePath, 400)
        assertNotEquals("覆盖后必须换键，否则会继续显示旧图", before, after)
    }

    @Test
    fun `file 协议的 uri 与非文件来源分别处理`() {
        val file = temp.newFile("f.img").apply { writeText("x") }
        assertEquals(
            "file:// 前缀应等价于原始路径",
            cacheKey(file.absolutePath, 48),
            cacheKey("file://" + file.absolutePath, 48),
        )
        val contentUri = "content://media/external/images/media/1234"
        assertEquals(
            "content:// 来源不含修改标识，键应可重复",
            cacheKey(contentUri, 48),
            cacheKey(contentUri, 48),
        )
        assertEquals("$contentUri@48", cacheKey(contentUri, 48))
        assertNull(com.luma.local.ui.components.ImageCacheKey.fileStamp(contentUri))
    }

    @Test
    fun `不存在的文件返回空标识`() {
        val missing = File(temp.root, "nope.img")
        assertNull(com.luma.local.ui.components.ImageCacheKey.fileStamp(missing.absolutePath))
    }

    @Test
    fun `同键并发只解码一次（锁内二次查缓存）`() = runBlocking {
        // 复刻 DecodedImageCache 的真实用法：锁内先查缓存，未命中才解码。
        val flight = SingleFlight<String>()
        val cache = java.util.concurrent.ConcurrentHashMap<String, String>()
        var decodes = 0
        val results = (1..8).map {
            async(Dispatchers.Default) {
                flight.run("same-key") {
                    cache["same-key"] ?: run {
                        decodes++
                        delay(30)
                        "decoded".also { cache["same-key"] = it }
                    }
                }
            }
        }.awaitAll()
        assertEquals("并发等待者应复用同一次解码", 1, decodes)
        assertTrue(results.all { it == "decoded" })
        assertEquals("锁对象应在使用后回收", 0, flight.activeKeys)
    }

    @Test
    fun `不同键互不阻塞`() = runBlocking {
        val flight = SingleFlight<String>()
        var concurrent = 0
        var peak = 0
        val results = (1..4).map { index ->
            async(Dispatchers.Default) {
                flight.run("key-$index") {
                    concurrent++
                    peak = maxOf(peak, concurrent)
                    delay(40)
                    concurrent--
                    "v$index"
                }
            }
        }.awaitAll()
        assertEquals(listOf("v1", "v2", "v3", "v4"), results)
        assertTrue("不同键应并行执行，实际峰值 $peak", peak >= 2)
    }
}
