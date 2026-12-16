package com.luma.local.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GPU 生成失败判别器的回归测试。
 *
 * 真实来源：x86 模拟器上 LiteRT-LM GPU 生成抛出的原始错误文本
 * （Status Code: 2. Message: UNKNOWN: Can not find OpenCL library on this device）。
 */
class GpuFailureDetectorTest {

    @Test
    fun `opencl generation error is detected`() {
        val t = RuntimeException(
            "生成失败：Status Code: 2. Message: UNKNOWN: Can not find OpenCL library on this device",
        )
        assertTrue(isGpuGenerationFailure(t))
    }

    @Test
    fun `wrapped cause chain is scanned`() {
        val root = IllegalStateException("Can not find OpenCL library on this device")
        val wrapped = RuntimeException("generation failed", root)
        assertTrue(isGpuGenerationFailure(wrapped))
    }

    @Test
    fun `generic failures are not treated as gpu failure`() {
        assertFalse(isGpuGenerationFailure(IllegalStateException("模型尚未加载完成")))
        assertFalse(isGpuGenerationFailure(java.io.IOException("云端请求失败，请检查网络与配置。")))
        assertFalse(isGpuGenerationFailure(RuntimeException("模型没有返回任何内容")))
    }

    @Test
    fun `null message with gpu cause still detected`() {
        val root = RuntimeException("GPU delegate initialization failed")
        val wrapped = RuntimeException(null as String?, root)
        assertTrue(isGpuGenerationFailure(wrapped))
    }
}
