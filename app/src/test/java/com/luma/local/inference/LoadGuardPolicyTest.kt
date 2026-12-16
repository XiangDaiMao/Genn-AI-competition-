package com.luma.local.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LoadGuardPolicyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `required memory is weights plus a quarter plus 512MB`() {
        val gb = 1L shl 30
        assertEquals(gb + gb / 4 + (512L shl 20), LoadGuardPolicy.requiredBytes(gb))
        assertEquals(1792L, LoadGuardPolicy.requiredBytes(gb) shr 20)
    }

    @Test
    fun `loading is blocked when memory is short or the system is low`() {
        val model = 2L shl 30
        val ok = LoadGuardPolicy.check(model, availableBytes = 4L shl 30, lowMemory = false)
        assertTrue(ok.allowed)
        assertNull(ok.message)
        val short = LoadGuardPolicy.check(model, availableBytes = 2L shl 30, lowMemory = false)
        assertFalse(short.allowed)
        assertEquals(3072L, short.requiredMb)
        assertEquals(2048L, short.availableMb)
        val low = LoadGuardPolicy.check(model, availableBytes = 8L shl 30, lowMemory = true)
        assertFalse("系统低内存时即使剩余足够也不加载", low.allowed)
    }

    @Test
    fun `interrupted load is reported once and the marker is cleared`() {
        val guard = LocalLoadGuard(tmp.root, null)
        assertNull(guard.takeInterrupted())
        guard.beginLoad(7L, startedAtEpochMs = 123L)
        // 进程在加载中途被杀：没有调用 endLoad，标记留在磁盘上
        val interrupted = LocalLoadGuard(tmp.root, null).takeInterrupted()
        assertEquals(InterruptedLoad(7L, 123L), interrupted)
        assertNull("只报告一次，之后恢复为可加载", LocalLoadGuard(tmp.root, null).takeInterrupted())
    }

    @Test
    fun `a completed load clears the marker`() {
        val guard = LocalLoadGuard(tmp.root, null)
        guard.beginLoad(3L)
        guard.endLoad()
        assertNull(LocalLoadGuard(tmp.root, null).takeInterrupted())
    }

    @Test
    fun `corrupted marker is ignored`() {
        File(tmp.root, "local_model_load.marker").writeText("not-a-number\n")
        assertNull(LocalLoadGuard(tmp.root, null).takeInterrupted())
    }
}
