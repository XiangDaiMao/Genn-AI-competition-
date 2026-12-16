package com.luma.local.domain

import com.luma.local.data.db.MemoryEntryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云端出网策略测试：虚拟手机默认不出网、localOnly 内容过滤、开关生效。
 */
class CloudEgressPolicyTest {

    @Test
    fun virtualPhoneIsDeniedByDefault() {
        assertFalse(
            CloudEgressPolicy.cloudAllowed(
                CloudEgressPolicy.Feature.VIRTUAL_PHONE,
                CloudPrivacySettings(),
            ),
        )
    }

    @Test
    fun virtualPhoneIsAllowedAfterExplicitOptIn() {
        assertTrue(
            CloudEgressPolicy.cloudAllowed(
                CloudEgressPolicy.Feature.VIRTUAL_PHONE,
                CloudPrivacySettings(allowVirtualPhoneCloud = true),
            ),
        )
    }

    @Test
    fun chatAndMomentsKeepExistingBehaviour() {
        listOf(
            CloudEgressPolicy.Feature.CHAT,
            CloudEgressPolicy.Feature.GROUP_CHAT,
            CloudEgressPolicy.Feature.MOMENTS,
            CloudEgressPolicy.Feature.WHISPER,
            CloudEgressPolicy.Feature.OTHER,
        ).forEach { feature ->
            assertTrue(
                "$feature 不应被默认拦截",
                CloudEgressPolicy.cloudAllowed(feature, CloudPrivacySettings()),
            )
        }
    }

    @Test
    fun denialMessageExplainsHowToProceed() {
        val message = CloudEgressPolicy.denialMessage(CloudEgressPolicy.Feature.VIRTUAL_PHONE)
        assertNotNull(message)
        assertTrue(message.isNotBlank())
        assertTrue("提示里应给出两条出路", message.contains("本地模型"))
    }

    @Test
    fun localOnlyItemsAreFilteredOutForCloud() {
        val items = listOf(
            Triple("公开记忆", false, 1L),
            Triple("只在本机", true, 2L),
            Triple("另一条公开记忆", false, 3L),
        )
        val visible = CloudEgressPolicy.visibleForCloud(items) { it.second }
        assertEquals(2, visible.size)
        assertTrue(visible.none { it.second })
    }

    @Test
    fun filteringEverythingYieldsEmptyPromptSource() {
        val items = listOf("a", "b")
        assertTrue(CloudEgressPolicy.visibleForCloud(items) { true }.isEmpty())
        assertEquals(2, CloudEgressPolicy.visibleForCloud(items) { false }.size)
    }

    @Test
    fun memoryEntityDefaultsToNotLocalOnly() {
        val memory = MemoryEntryEntity(identityId = 1L, content = "普通记忆")
        assertFalse("存量/新建记忆默认允许出网", memory.localOnly)
    }

    @Test
    fun memoryEntityCarriesLocalOnlyFlag() {
        val memory = MemoryEntryEntity(identityId = 1L, content = "隐私", localOnly = true)
        val filtered = CloudEgressPolicy.visibleForCloud(listOf(memory)) { it.localOnly }
        assertTrue(filtered.isEmpty())
    }
}
