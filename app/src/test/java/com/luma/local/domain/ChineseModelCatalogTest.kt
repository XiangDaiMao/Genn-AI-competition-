package com.luma.local.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 国产模型目录与云端预设的一致性：目录里写的地址 / 模型，必须就是预设实际会发出去的地址 / 模型。 */
class ChineseModelCatalogTest {

    private val required = listOf(
        CloudProviderKind.DEEPSEEK, CloudProviderKind.QWEN, CloudProviderKind.ZHIPU,
        CloudProviderKind.MOONSHOT, CloudProviderKind.HUNYUAN, CloudProviderKind.MINIMAX,
    )

    @Test
    fun `covers the six required vendors`() {
        assertEquals(required, ChineseModelCatalog.cloudVendors.mapNotNull { it.provider })
        assertEquals(
            listOf("deepseek", "qwen", "zhipu", "moonshot", "hunyuan", "minimax"),
            required.map { it.id },
        )
    }

    @Test
    fun `presets send exactly the documented endpoint and model ids`() {
        ChineseModelCatalog.cloudVendors.forEach { vendor ->
            val provider = vendor.provider!!
            assertEquals(vendor.name, vendor.apiBaseUrl, provider.defaultBaseUrl)
            val documented = vendor.cloud.map { it.id }
            assertTrue(vendor.name, provider.defaultModel in documented)
            assertTrue(vendor.name, provider.quickModels.isNotEmpty())
            assertTrue("${vendor.name} 的快捷模型必须都在已核实的列表内", documented.containsAll(provider.quickModels))
            assertTrue(vendor.name, provider.defaultBaseUrl.startsWith("https://"))
            assertEquals(documented, ChineseModelCatalog.presetsFor(provider).map { it.id })
        }
    }

    @Test
    fun `stale model ids are no longer offered`() {
        // 旧默认值已不在厂商当前模型列表中（DeepSeek 官方公告：deepseek-chat / deepseek-reasoner 弃用）。
        val offered = CloudProviderKind.entries.flatMap { it.quickModels } + CloudProviderKind.entries.map { it.defaultModel }
        listOf("glm-4-flash", "moonshot-v1-8k", "deepseek-chat", "deepseek-reasoner").forEach {
            assertFalse(it, it in offered)
        }
        // GLM-5.4 的标准 API 尚未开放，不得作为可调用模型出现。
        assertFalse("glm-5.4" in ChineseModelCatalog.presetsFor(CloudProviderKind.ZHIPU).map { it.id })
    }

    @Test
    fun `open weights are split into on-device and server-only`() {
        val onDevice = ChineseModelCatalog.onDeviceOpenWeights()
        assertTrue(onDevice.isNotEmpty())
        // 六家旗舰开放权重均为数十至数百 GB 级，不得标成可手机部署。
        val flagships = ChineseModelCatalog.cloudVendors.flatMap { it.openWeights }
            .filter { it.name.startsWith("DeepSeek-V4") || it.name.startsWith("GLM-") || it.name.startsWith("Kimi") ||
                it.name.startsWith("Hunyuan") || it.name.startsWith("MiniMax") || it.name.contains("27B") || it.name.contains("9B") }
        assertTrue(flagships.isNotEmpty())
        flagships.forEach { assertFalse("${it.name} 不应标记为可本地部署", it.onDevice) }
        onDevice.forEach { (vendor, model) ->
            assertTrue(model.name, model.license.isNotBlank())
            assertTrue(model.name, model.note.isNotBlank())
            assertTrue(model.name, vendor.docs.startsWith("https://"))
        }
    }

    @Test
    fun `unknown capabilities stay unconfirmed instead of guessed`() {
        // MiniMax 的上下文长度未在官方页面核实：必须保持 null，而不是填一个看起来合理的数字。
        ChineseModelCatalog.presetsFor(CloudProviderKind.MINIMAX).forEach { assertEquals(it.id, null, it.contextWindow) }
        assertTrue(ChineseModelCatalog.presetsFor(CloudProviderKind.CUSTOM).isEmpty())
        assertEquals(null, ChineseModelCatalog.vendorOf(CloudProviderKind.OPENAI))
    }

    @Test
    fun `verified on date is recorded`() {
        assertEquals(ChineseModelCatalog.VERIFIED_ON, "2026-11-26")
    }
}
