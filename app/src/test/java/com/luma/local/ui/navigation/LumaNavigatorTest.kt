package com.luma.local.ui.navigation

import com.luma.local.ui.models.ModelsSection
import com.luma.local.ui.settings.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LumaNavigatorTest {

    @Test
    fun startsAtMessagesRootWithoutHandlingSystemBack() {
        val nav = LumaNavigator()
        assertEquals(LumaDestination.Home, nav.current)
        assertEquals(HomeTab.Messages, nav.activeTab)
        assertFalse(nav.canPop)
        assertFalse(nav.shouldHandleSystemBack)
        assertFalse(nav.pop())
    }

    @Test
    fun backFromAnyNonStartTopLevelTabReturnsToMessages() {
        val nav = LumaNavigator()
        listOf(HomeTab.Roles, HomeTab.Moments, HomeTab.Me).forEach { tab ->
            nav.selectTab(tab)
            assertEquals(tab, nav.activeTab)
            assertTrue(nav.shouldHandleSystemBack)
            assertTrue(nav.pop())
            assertEquals(HomeTab.Messages, nav.activeTab)
            assertFalse(nav.shouldHandleSystemBack)
        }
    }

    @Test
    fun reselectingActiveTabStaysOnTabAndBumpsReselectCounter() {
        val nav = LumaNavigator()
        nav.selectTab(HomeTab.Roles)
        val seq = nav.tabReselectSeq
        nav.selectTab(HomeTab.Roles)
        assertEquals(HomeTab.Roles, nav.activeTab)
        assertEquals(seq + 1, nav.tabReselectSeq)
    }

    @Test
    fun deepBackStackPopsInExactLifoOrder() {
        val nav = LumaNavigator()
        nav.selectTab(HomeTab.Me)
        nav.push(LumaDestination.Worlds)
        nav.push(LumaDestination.WorldQrImport)
        assertEquals(LumaDestination.WorldQrImport, nav.current)
        assertEquals(NavDirection.Forward, nav.lastDirection)

        assertTrue(nav.pop())
        assertEquals(LumaDestination.Worlds, nav.current)
        assertEquals(NavDirection.Backward, nav.lastDirection)

        assertTrue(nav.pop())
        assertEquals(LumaDestination.Home, nav.current)
        assertEquals(HomeTab.Me, nav.activeTab)

        // 再按一次系统返回：按 Google 固定起始页原则回到 Messages
        assertTrue(nav.pop())
        assertEquals(HomeTab.Messages, nav.activeTab)
        assertFalse(nav.pop())
    }

    @Test
    fun virtualPhonePopsBackToRoleChatSettingsInsteadOfSkippingIt() {
        val nav = LumaNavigator()
        nav.push(LumaDestination.Chat)
        nav.push(LumaDestination.RoleChatSettings(42L))
        nav.push(LumaDestination.VirtualPhone(42L))

        assertTrue(nav.pop())
        assertEquals(LumaDestination.RoleChatSettings(42L), nav.current)
        assertTrue(nav.pop())
        assertEquals(LumaDestination.Chat, nav.current)
        assertTrue(nav.pop())
        assertEquals(LumaDestination.Home, nav.current)
    }

    @Test
    fun settingsSubPagesPushAndPopOnUnifiedStack() {
        val nav = LumaNavigator()
        nav.selectTab(HomeTab.Me)
        nav.push(LumaDestination.Settings(SettingsSection.Overview))
        nav.push(LumaDestination.Settings(SettingsSection.Cloud))
        nav.push(LumaDestination.CloudEdit("conn-1"))

        assertTrue(nav.pop())
        assertEquals(LumaDestination.Settings(SettingsSection.Cloud), nav.current)
        assertTrue(nav.pop())
        assertEquals(LumaDestination.Settings(SettingsSection.Overview), nav.current)
        assertTrue(nav.pop())
        assertEquals(LumaDestination.Home, nav.current)
        assertEquals(HomeTab.Me, nav.activeTab)
    }

    @Test
    fun destinationCodecRoundTripsAllDestinations() {
        val all = listOf(
            LumaDestination.Home,
            LumaDestination.Chat,
            LumaDestination.Settings(SettingsSection.Appearance),
            LumaDestination.ModelHub,
            LumaDestination.Models(ModelsSection.Downloads),
            LumaDestination.ModelDetail(99L),
            LumaDestination.RolesStandalone,
            LumaDestination.RoleEdit(7L, 3, true),
            LumaDestination.RoleChatSettings(7L, 123L),
            LumaDestination.PromptEditor,
            LumaDestination.MomentGenerate(15L),
            LumaDestination.MomentGenerate(null),
            LumaDestination.MomentPromptEditor,
            LumaDestination.Membership,
            LumaDestination.CloudEdit("abc:def"),
            LumaDestination.Identities,
            LumaDestination.Worlds,
            LumaDestination.WorldQrImport,
            LumaDestination.ChatMigration,
            LumaDestination.Memory,
            LumaDestination.Whispers,
            LumaDestination.Divination,
            LumaDestination.GroupChat,
            LumaDestination.VirtualPhone(5L),
            LumaDestination.IncomingCallSettings,
        )
        all.forEach { dest ->
            assertEquals(dest, LumaDestination.decode(LumaDestination.encode(dest)))
        }
    }
}
