package com.luma.local.data.backup

import com.luma.local.domain.LumaJson
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 备份导入的模糊测试：任何畸形输入都只允许「明确的格式错误」或「可正常解析」，
 * 不允许出现空指针、越界、类型转换崩溃，更不允许把异常之外的崩溃抛给 UI。
 * 使用固定种子，失败可复现。
 */
class BackupFuzzTest {

    private val rng = Random(20261123L)

    private val fragments = listOf(
        "", "{}", "[]", "null", "0", "\"x\"", "{]", "{\"schema\":null}", "{\"schema\":\"luma.full_backup\"}",
        "{\"schema\":\"luma.full_backup\",\"version\":1}",
        "{\"schema\":\"luma.full_backup\",\"version\":1,\"identities\":[{\"id\":-1}]}",
        "{\"schema\":\"luma.full_backup\",\"version\":1,\"identities\":\"oops\"}",
        "{\"schema\":\"luma.full_backup\",\"version\":1,\"identities\":[{\"id\":1}],\"messages\":[{}]}",
        "\u0000\u0001\u0002", "😂🔥", "{\"a\":" + "[".repeat(40) + "}", "{\"a\":\"\\u0000\"}",
    )

    @Test
    fun arbitraryJsonNeverEscapesUnexpectedException() {
        val inputs = ArrayList<String>()
        inputs += fragments
        repeat(60) {
            val base = fragments[rng.nextInt(fragments.size)]
            inputs += mutate(base)
        }
        var accepted = 0
        var rejected = 0
        inputs.forEach { raw ->
            try {
                val root = LumaJson.decodeObject(raw)
                val payload = BackupImportPlanner.parse(root)
                // 能走到这里说明结构合法：计划必须可生成，且不得抛异常。
                BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.MERGE)
                BackupImportPlanner.plan(payload, BackupImportPlanner.Mode.REPLACE)
                accepted++
            } catch (err: BackupFormatException) {
                rejected++
            } catch (err: Throwable) {
                fail("畸形备份抛出非预期异常：${err::class.simpleName}: ${err.message}，输入=${raw.take(120)}")
            }
        }
        assertTrue("至少要有输入被拒绝", rejected > 0)
        assertTrue("模糊输入总数应被处理", accepted + rejected == inputs.size)
    }

    private fun mutate(base: String): String {
        val ops = rng.nextInt(3)
        return when (ops) {
            0 -> if (base.isEmpty()) "{}" else base.substring(0, rng.nextInt(base.length))
            1 -> base.replaceFirstChar { if (it.isLowerCase()) it.uppercaseChar() else 'x' }
            else -> base + base.take(rng.nextInt(base.length + 1))
        }
    }

    @Test
    fun truncatedZipNeverHangsOrOoms() {
        // 先造一个合法包，再逐字节截断：必须抛 IOException / BackupFormatException，不允许 OOM。
        val bytes = zipOf(ByteArray(64 * 1024) { it.toByte() })
        val lengths = listOf(0, 1, 2, 4, 8, 16, 64, 512, bytes.size / 2, bytes.size - 1)
        lengths.forEach { len ->
            val part = ByteArrayInputStream(bytes.copyOf(len.coerceAtMost(bytes.size)))
            try {
                // 只截掉尾部中央目录时，局部条目数据仍完整，读成功是合法结果（内容随后由 JSON 校验兜底）。
                BoundedZipReader.readEntry(part, maxBytes = 64L * 1024 * 1024)
            } catch (err: BackupFormatException) {
                // 预期：缺少目标条目 / 超限
            } catch (err: IOException) {
                // 预期：压缩流损坏
            } catch (err: Throwable) {
                fail("截断压缩包抛出非预期异常（长度 $len）：${err::class.simpleName}: ${err.message}")
            }
        }
    }

    @Test
    fun oversizedStreamStopsImmediately() {
        // 20 MiB 的条目配 1 KiB 上限：必须在早期中止，不允许读完再判断。
        val bytes = zipOf(ByteArray(20 * 1024 * 1024) { 'a'.code.toByte() })
        val started = System.currentTimeMillis()
        try {
            BoundedZipReader.readEntry(ByteArrayInputStream(bytes), maxBytes = 1024)
            fail("应拒绝超限条目")
        } catch (err: BackupFormatException) {
            val elapsed = System.currentTimeMillis() - started
            assertTrue("应在读取阶段就中止（实际 $elapsed ms）", elapsed < 5_000)
        }
    }

    private fun zipOf(payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zipper ->
            zipper.putNextEntry(ZipEntry(BackupFormat.ENTRY))
            zipper.write(payload)
            zipper.closeEntry()
        }
        return out.toByteArray()
    }
}
