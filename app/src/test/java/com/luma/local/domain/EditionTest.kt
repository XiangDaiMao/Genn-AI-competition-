package com.luma.local.domain

import com.luma.local.BuildConfig
import com.luma.local.ui.navigation.HomeTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 版本（edition）一致性测试：同一份测试在 standard 与 competition 两个风味下各跑一遍，
 * 断言「包名 / 开关 / Dock 位置」三者始终自洽，防止某处入口漏掉开关。
 */
class EditionTest {

    @Test
    fun `application id isolates the two editions`() {
        // 数据存储空间由包名决定：安装到设备后，两个版本分属不同的沙箱目录，可同时安装、独立运行。
        val expected = if (Edition.competition) "com.luma.local.competition" else "com.luma.local"
        assertEquals(expected, BuildConfig.APPLICATION_ID)
    }

    @Test
    fun `competition edition is flagged by the application id suffix`() {
        assertEquals(Edition.competition, BuildConfig.APPLICATION_ID.endsWith(".competition"))
        assertEquals(Edition.competition, Edition.competitionTools)
        assertEquals(BuildConfig.COMPETITION_EDITION, Edition.competition)
    }

    @Test
    fun `companion entries follow a single switch`() {
        val expected = !Edition.competition
        assertEquals(expected, Edition.companionFeatures)
        listOf(
            Edition.momentsEnabled,
            Edition.virtualPhoneEnabled,
            Edition.whispersEnabled,
            Edition.divinationEnabled,
            Edition.groupChatEnabled,
            Edition.storyWorldsEnabled,
            Edition.incomingCallsEnabled,
            Edition.membershipEnabled,
        ).forEach { assertEquals("恋爱陪伴类入口应统一显隐", expected, it) }
    }

    @Test
    fun `dock positions are contiguous for visible tabs`() {
        val visible = HomeTab.entries.filter { it.visible }
        assertEquals(visible.map { it.dockIndex }, List(visible.size) { it })
        if (Edition.competition) {
            assertFalse("竞赛版隐藏朋友圈入口", HomeTab.Moments.visible)
            assertEquals(listOf(HomeTab.Messages, HomeTab.Roles, HomeTab.Me), visible)
        } else {
            assertEquals(HomeTab.entries.toList(), visible)
        }
        // 每个可见 Tab 都能从 Dock 下标还原；隐藏的 Tab 不占用任何 Dock 位置。
        visible.forEach { tab -> assertEquals(tab, HomeTab.fromIndex(tab.dockIndex)) }
        if (HomeTab.Moments.visible) assertEquals(HomeTab.Moments, HomeTab.fromIndex(HomeTab.Moments.dockIndex))
    }

    @Test
    fun `default persona matches the edition positioning`() {
        val prompt = LumaSettings.DEFAULT_SYSTEM_PROMPT
        if (Edition.competition) {
            assertEquals(LumaSettings.COMPETITION_SYSTEM_PROMPT, prompt)
            assertEquals("Genn AI", Edition.assistantName)
        } else {
            assertEquals(LumaSettings.STANDARD_SYSTEM_PROMPT, prompt)
            assertEquals("Luma", Edition.assistantName)
        }
    }
}
