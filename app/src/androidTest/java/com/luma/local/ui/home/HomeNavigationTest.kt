package com.luma.local.ui.home

import android.content.Context
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luma.local.MainActivity
import com.luma.local.LumaApplication
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HomeNavigationTest {
    private val ui = createAndroidComposeRule<MainActivity>()
    private var testIdentityId = 0L
    private val testRoleIds = mutableListOf<Long>()
    private val isolatedIdentity = object : TestRule {
        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                val container = (context as LumaApplication).container
                val repo = container.identityRepository
                val originalId = runBlocking { repo.currentId() }
                testIdentityId = runBlocking {
                    repo.save(null, "Navigation-${UUID.randomUUID().toString().take(8)}", "Instrumentation fixture", null)
                }
                try {
                    runBlocking { repo.switch(testIdentityId) }
                    base.evaluate()
                } finally {
                    // The activity and its ViewModels are disposed before restoring the user's identity.
                    runBlocking {
                        repo.switch(originalId)
                        val db = com.luma.local.data.db.AppDatabase.get(context)
                        db.chatDao().deleteAllConversations(testIdentityId)
                        db.momentDao().deleteAllMoments(testIdentityId)
                        testRoleIds.forEach { container.roleRepository.delete(it) }
                        db.openHelper.writableDatabase.execSQL(
                            "DELETE FROM user_identities WHERE id = ?", arrayOf(testIdentityId),
                        )
                    }
                }
            }
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(isolatedIdentity).around(ui)

    private fun postCount(identityId: Long = testIdentityId) = runBlocking {
        com.luma.local.data.db.AppDatabase.get(ui.activity).momentDao().observeMoments(identityId).first().size
    }
    private fun chatIds() = runBlocking {
        com.luma.local.data.db.AppDatabase.get(ui.activity).chatDao().observeConversations(testIdentityId).first().map { it.id }
    }

    @Test fun characterWorldAndMemoryTransferEntrypointsAreConsistent() {
        val transferLabel = hasContentDescription("导入与导出") or hasContentDescription("Import & export")
        val transferText = hasText("导入与导出") or hasText("Import & export")
        val importJson = hasText("导入 JSON") or hasText("Import JSON")
        val back = hasContentDescription("返回") or hasContentDescription("Back")

        ui.onNodeWithTag("dock-roles").performClick()
        ui.onNode(transferLabel).performClick()
        ui.onNode(importJson).assertIsDisplayed()
        ui.onNode(hasText("导出全部 JSON") or hasText("Export all JSON")).assertIsDisplayed()
        ui.activity.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }

        ui.onNodeWithTag("dock-me").performClick()
        ui.onNodeWithTag("my-worlds").performScrollTo().performClick()
        ui.onNodeWithTag("worlds-page").assertIsDisplayed()
        ui.onNode(transferText).performClick()
        ui.onNode(hasText("导入世界观") or hasText("Import Story World")).assertIsDisplayed()
        ui.onNode(back).performClick()
        ui.onNodeWithTag("worlds-page").assertIsDisplayed()
        ui.onNode(back).performClick()

        ui.onNodeWithTag("my-memory").performScrollTo().performClick()
        ui.onNodeWithTag("memory-page").assertIsDisplayed()
        ui.onNode(hasText("自动总结聊天") or hasText("Summarize chats automatically")).assertIsDisplayed()
        ui.onNode(transferLabel).performClick()
        ui.onNode(importJson).assertIsDisplayed()
    }

    @Test fun sharedToolbarExposesCharacterQrAndMomentsBackup() {
        ui.onNodeWithTag("dock-roles").performClick()
        ui.onNode(hasContentDescription("角色二维码") or hasContentDescription("Character QR code")).performClick()
        ui.onNode(hasText("从照片导入") or hasText("Import from photo")).assertIsDisplayed()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithTag("dock-moments").performClick()
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.more)).performClick()
        ui.onNode(hasText("备份与恢复") or hasText("Backup & restore")).performClick()
        ui.onNodeWithTag("settings-page").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertDoesNotExist()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithTag("moments-feed").assertIsDisplayed()
    }

    @Test fun momentsOpensDirectlyAndGeneratorIsAnIndependentPage() {
        val before=postCount()
        ui.onNodeWithText("朋友圈").performClick()
        ui.onNodeWithTag("moments-preview").assertDoesNotExist()
        ui.onNodeWithTag("moments-feed").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertIsDisplayed()
        ui.onNodeWithContentDescription("生成角色动态").performClick()
        ui.onNodeWithTag("moment-generation").assertIsDisplayed()
        ui.onNodeWithTag("model-source-menu").assertDoesNotExist()
        ui.onNodeWithText("返回朋友圈").performClick()
        ui.onNodeWithTag("moments-feed").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").assertDoesNotExist()
        ui.onNodeWithTag("dock-conversations").performClick()
        ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        assertEquals("Opening pages must not auto-publish AI content",before,postCount())
    }

    @Test fun modelHubOffersCatalogLocalAndCloudAsFullPage() {
        // 4-Tab Dock 已无独立"模型"页，模型入口收在"我的"页核心分组首位。
        ui.onNodeWithTag("dock-me").performClick()
        ui.onNodeWithTag("my-page").assertIsDisplayed()
        ui.onNodeWithTag("my-models").performScrollTo().performClick()
        ui.onNodeWithTag("model-hub").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertDoesNotExist()
        ui.onNodeWithTag("model-source-menu").assertDoesNotExist()
        ui.onNodeWithText("在线下载").assertIsDisplayed()
        ui.onNodeWithText("从本地加载").assertIsDisplayed()
        ui.onNodeWithText("API 接入").assertIsDisplayed()
        ui.onNodeWithText("在线下载").performClick()
        ui.onNodeWithText("下载源").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithTag("model-hub").assertIsDisplayed()
        ui.onNodeWithText("API 接入").performClick()
        ui.onAllNodesWithText("云端模型").onFirst().assertIsDisplayed()
        ui.onNodeWithText("启用云端模型").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertDoesNotExist()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithTag("model-hub").assertIsDisplayed()
    }

    @Test fun mySettingsAndThemeFollowMaterialSecondaryNavigation() {
        ui.onNodeWithText("我的").performClick()
        ui.onNodeWithTag("my-page").assertIsDisplayed()
        ui.onNodeWithText("我的 AI 伙伴").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertIsDisplayed()
        ui.onNodeWithText("设置").performScrollTo().performClick()
        ui.onNodeWithText("本地模型").assertIsDisplayed()
        ui.onNodeWithText("云端模型").assertIsDisplayed()
        ui.onNodeWithText("语音模型").assertExists()
        // Material 3 规范：二级/详情页隐藏底部导航栏，由顶部返回键与系统侧滑承接返回。
        ui.onNodeWithTag("home-dock").assertDoesNotExist()
        ui.onNodeWithText("主题与取色").performClick()
        ui.onNodeWithText("界面主题").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertDoesNotExist()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithText("数据与备份").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithTag("my-page").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertIsDisplayed()
    }
    private fun label(resourceId: Int) = ui.activity.getString(resourceId)

    private fun createFixtureRole(): Pair<Long, String> {
        val name = "Role-${UUID.randomUUID().toString().take(8)}"
        val id = runBlocking {
            (ui.activity.application as LumaApplication).container.roleRepository.save(com.luma.local.domain.Role(name = name))
        }
        testRoleIds += id
        return id to name
    }

    @Test fun conversationsDockClosesEveryEmbeddedPageWithoutCreatingAChat() {
        ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        assertEquals(emptyList<Long>(), chatIds())
        repeat(2) {
            ui.onNodeWithTag("dock-conversations").performClick()
            ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        }
        // 4-Tab Dock：信息(0) / 角色(1) / 朋友圈(2) / 我的(3) 为平级顶层页。
        // 重复点按当前 Tab 停留在当前页，绝不误关；按系统返回键回到固定起始页「信息」。
        listOf("dock-roles", "dock-moments", "dock-me").forEach { dockTag ->
            ui.onNodeWithTag(dockTag).performClick()
            ui.onNodeWithTag("home-search-glass").assertDoesNotExist()
            ui.onNodeWithTag("home-dock").assertIsDisplayed()
            // 重复点击当前 Tab 仍保持在当前页
            ui.onNodeWithTag(dockTag).performClick()
            ui.onNodeWithTag("home-search-glass").assertDoesNotExist()
            // 系统返回键按 Google 固定起始页原则回到「信息」
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
            ui.onNodeWithTag("moments-feed").assertDoesNotExist()
            ui.onNodeWithTag("model-hub").assertDoesNotExist()
            ui.onNodeWithTag("my-page").assertDoesNotExist()
            assertEquals(false, ui.activity.isFinishing)
        }
        ui.onNodeWithText(label(com.luma.local.R.string.dock_me)).performClick()
        ui.onNodeWithText("设置").performScrollTo().performClick()
        ui.onNodeWithTag("settings-page").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertDoesNotExist()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithTag("my-page").assertIsDisplayed()
        ui.onNodeWithTag("dock-conversations").performClick()
        ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        ui.onNodeWithTag("settings-page").assertDoesNotExist()
        ui.onNodeWithTag("home-new-chat-sheet").assertDoesNotExist()
        assertEquals(emptyList<Long>(), chatIds())
    }

    @Test fun homeCreationRequiresRoleSelectionAndExplicitConfirmation() {
        val (roleId, _) = createFixtureRole()
        val before = chatIds()
        ui.onNodeWithTag("home-compose-glass").performClick()
        ui.onNodeWithText("新建角色").assertIsDisplayed()
        ui.onNodeWithText("新建对话").performClick()
        ui.onNodeWithTag("home-new-chat-sheet").assertIsDisplayed()
        assertEquals(before, chatIds())
        ui.onNodeWithTag("home-new-chat-cancel").performClick()
        ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        assertEquals(before, chatIds())
        ui.onNodeWithTag("home-compose-glass").performClick()
        ui.onNodeWithText("新建角色").assertIsDisplayed()
        ui.onNodeWithText("新建对话").performClick()
        val roleTag = "home-new-chat-role-$roleId"
        ui.onNodeWithTag("home-new-chat-roles").performScrollToNode(hasTestTag(roleTag))
        ui.onNodeWithTag(roleTag).performClick()
        assertEquals(before, chatIds())
        ui.onNodeWithTag("home-new-chat-confirm").performClick()
        ui.waitUntil(8000) { chatIds().size == before.size + 1 }
        val createdId = chatIds().single { it !in before }
        val conversation = runBlocking {
            com.luma.local.data.db.AppDatabase.get(ui.activity).chatDao().getConversation(createdId)
        }
        assertEquals(roleId, conversation?.roleId)
        ui.onNodeWithTag("home-dock").assertDoesNotExist()
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.cd_back)).assertIsDisplayed()
    }

    @Test fun chatNewActionReturnsToExistingListWithoutInsertingOrReplacingAConversation() {
        val title = "Navigation conversation fixture"
        val id = runBlocking {
            (ui.activity.application as LumaApplication).container.chatRepository.createConversation(title, identityId = testIdentityId)
        }
        ui.waitUntil(8000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        val before = chatIds()
        ui.onNodeWithText(title).performClick()
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.cd_more)).performClick()
        ui.onNodeWithTag("chat-open-conversations").performClick()
        ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertIsDisplayed()
        ui.onNodeWithText(title).assertIsDisplayed()
        ui.onNodeWithTag("home-new-chat-sheet").assertDoesNotExist()
        assertEquals(before, chatIds())
        assertEquals(true, id in chatIds())
    }

    @Test fun roleZeroSettingsUsesGeneralSettingsInsteadOfCreatingAFakeRole() {
        val title = "Ordinary conversation fixture"
        val container = (ui.activity.application as LumaApplication).container
        runBlocking {
            container.chatRepository.createConversation(title, identityId = testIdentityId)
        }
        val rolesBefore = runBlocking { container.roleRepository.getAll().map { it.id } }
        ui.waitUntil(8000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        val before = chatIds()
        ui.onNodeWithText(title).performClick()
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.cd_more)).performClick()
        ui.onNodeWithText(label(com.luma.local.R.string.menu_role_settings)).performClick()
        ui.onNodeWithTag("role-chat-settings-page").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertDoesNotExist()
        assertEquals(rolesBefore, runBlocking { container.roleRepository.getAll().map { it.id } })
        // LIFO 后退栈：角色资料卡 → 返回聊天 → 再返回首页会话列表
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.cd_back)).performClick()
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.cd_more)).assertIsDisplayed()
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.cd_back)).performClick()
        ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        assertEquals(before, chatIds())
    }

    @Test fun myRoleChatActionReturnsToListWithoutCreatingAConversation() {
        val (_, name) = createFixtureRole()
        val before = chatIds()
        ui.onNodeWithText(label(com.luma.local.R.string.dock_me)).performClick()
        ui.onNodeWithText(name).performScrollTo().performClick()
        ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        ui.onNodeWithTag("my-page").assertDoesNotExist()
        assertEquals(before, chatIds())
    }

    @Test fun identityCanBeCreatedEditedAndSwitchedWithoutSharingHistory() {
        val container=(ui.activity.application as LumaApplication).container
        val repo=container.identityRepository
        val original=runBlocking {repo.currentId()}
        val label="Identity-${UUID.randomUUID().toString().take(8)}"
        val bio = "请叫我小林，这是独立对话身份。"
        val originalPosts=postCount()
        var created: Long?=null
        try {
            ui.onNodeWithText("我的").performClick()
            ui.onNodeWithTag("my-identity").performClick()
            ui.onNodeWithText(ui.activity.getString(com.luma.local.R.string.my_new_identity)).performScrollTo().performClick()
            ui.onAllNodes(hasSetTextAction())[0].performTextInput(label)
            ui.onAllNodes(hasSetTextAction())[1].performTextInput(bio)
            ui.onNodeWithText("保存身份").performClick()
            ui.waitUntil(8000) {runBlocking {repo.identities.first().any{it.name==label}}}
            created=runBlocking {repo.identities.first().first{it.name==label}.id}
            ui.onNodeWithText(label).performClick()
            ui.waitUntil(8000) {runBlocking {repo.currentId()==created}}
            ui.onNodeWithContentDescription("返回").performClick()
            ui.onNode(hasTestTag("my-identity") and hasText(label)).assertIsDisplayed()
            assertEquals(bio, runBlocking { repo.get(requireNotNull(created)).bio })
            ui.onNodeWithText("朋友圈").performClick()
            ui.onNodeWithText(label(com.luma.local.R.string.moments_empty_title)).assertIsDisplayed()
            ui.onNodeWithText("当前身份：$label").assertIsDisplayed()
            val fixtureId=requireNotNull(created)
            val chats=runBlocking {com.luma.local.data.db.AppDatabase.get(ui.activity).chatDao().observeConversationSummaries(fixtureId).first()}
            assertEquals(true,chats.all{it.messageCount==0})
            assertEquals(0,postCount(fixtureId))
            ui.onNodeWithText("我的").performClick()
            ui.onNode(hasTestTag("my-identity") and hasText(label)).performClick()
            val originalName=runBlocking {repo.get(original).name}
            ui.onNodeWithText(originalName).performClick()
            ui.waitUntil(8000) {runBlocking {repo.currentId()==original}}
            ui.onNodeWithContentDescription("返回").performClick()
            ui.onNodeWithText("朋友圈").performClick()
            assertEquals(originalPosts,postCount())
        } finally {
            runBlocking {repo.switch(original)}
            created?.let { id ->
                runBlocking {
                    val db=com.luma.local.data.db.AppDatabase.get(ui.activity)
                    db.chatDao().deleteAllConversations(id)
                    db.momentDao().deleteAllMoments(id)
                    db.openHelper.writableDatabase.execSQL("DELETE FROM user_identities WHERE id = ?",arrayOf(id))
                }
            }
        }
    }

    @Test fun systemBackFromChatReturnsToTheConversationList() {
        val title="Back navigation fixture"
        runBlocking {(ui.activity.application as LumaApplication).container.chatRepository.createConversation(title,identityId=testIdentityId)}
        ui.waitUntil(8000){ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText(title).performClick()
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.cd_back)).assertIsDisplayed()
        ui.runOnIdle {ui.activity.onBackPressedDispatcher.onBackPressed()}
        ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        ui.onNodeWithTag("home-dock").assertIsDisplayed()
        ui.onNodeWithText(title).assertIsDisplayed()
        assertEquals(false,ui.activity.isFinishing)
    }

    @Test fun roleCreationFromThePickerReturnsToSelectionOnCancelAndSave() {
        val before = chatIds()
        ui.onNodeWithTag("home-compose-glass").performClick()
        ui.onNodeWithText("新建对话").performClick()
        ui.onNodeWithText("新建角色").performClick()
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.cd_back)).performClick()
        ui.onNodeWithTag("home-new-chat-sheet").assertIsDisplayed()
        ui.onNodeWithText("新建角色").performClick()
        val name = "Created-${UUID.randomUUID().toString().take(8)}"
        ui.onAllNodes(hasSetTextAction())[0].performScrollTo().performTextReplacement(name)
        ui.onNodeWithContentDescription("保存").performClick()
        ui.onNodeWithTag("home-new-chat-sheet").assertIsDisplayed()
        val repo = (ui.activity.application as LumaApplication).container.roleRepository
        ui.waitUntil(8000) { runBlocking {repo.getAll().any {it.name==name}} }
        val id = runBlocking {repo.getAll().first {it.name==name}.id}
        testRoleIds += id
        ui.onNodeWithTag("home-new-chat-roles").performScrollToNode(hasTestTag("home-new-chat-role-$id"))
        ui.onNodeWithTag("home-new-chat-role-$id").assertIsDisplayed()
        assertEquals(before, chatIds())
        ui.onNodeWithTag("home-new-chat-cancel").performClick()
        ui.onNodeWithTag("home-search-glass").assertIsDisplayed()
        ui.onNodeWithTag("home-compose-glass").performClick()
        ui.onNodeWithText("新建角色").performClick()
        ui.onNodeWithContentDescription(label(com.luma.local.R.string.cd_back)).performClick()
        ui.onNodeWithTag("home-new-chat-sheet").assertDoesNotExist()
    }

}
