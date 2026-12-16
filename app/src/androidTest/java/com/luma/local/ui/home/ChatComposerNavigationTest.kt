package com.luma.local.ui.home

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.luma.local.R
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.ui.chat.Composer
import com.luma.local.ui.components.LiquidGlassScene
import com.luma.local.ui.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatComposerNavigationTest {
    @get:Rule val ui = createComposeRule()
    private var sends = 0
    private var stops = 0
    private var quickRepliesSent = 0
    private var conversationsOpened = 0

    private fun label(resourceId: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(resourceId)

    // Render only synthetic UI state; no repositories, credentials, or chat database are accessed.
    private fun showComposer(hasConversation: Boolean, ready: Boolean = true, isGenerating: Boolean = false) {
        ui.setContent {
            LumaTheme(darkTheme = false) {
                LiquidGlassScene {
                    Composer(
                        draft = "Instrumentation draft",
                        onDraftChange = {},
                        runtime = ModelRuntimeState.NoModel,
                        ready = ready,
                        hasConversation = hasConversation,
                        onOpenConversations = { conversationsOpened++ },
                        cloudActive = true,
                        isGenerating = isGenerating,
                        isStopping = false,
                        roleName = "Fixture role",
                        roleDeleted = false,
                        pendingAttachments = emptyList(),
                        onPickImage = {},
                        onPasteClipboard = {},
                        onRemoveAttachment = {},
                        onSend = { sends++ },
                        onStop = { stops++ },
                        onCallClick = {},
                        onOpenModels = {},
                        deepThinking = false,
                        onToggleThinking = {},
                        quickReplies = listOf("Fixture quick reply"),
                        quickRepliesLoading = false,
                        onQuickReply = { quickRepliesSent++ },
                    )
                }
            }
        }
    }

    @Test fun missingConversationBlocksSendingEvenWithAReadyEffectiveModel() {
        showComposer(hasConversation = false)
        ui.onNodeWithContentDescription(label(R.string.cd_send)).assertIsNotEnabled()
        ui.onNodeWithTag("chat-draft-input").assertIsNotEnabled()
        ui.onNodeWithText("Fixture quick reply").assertIsNotEnabled()
        ui.onNodeWithContentDescription(label(R.string.cd_attachments)).performClick()
        ui.onNodeWithText(label(R.string.tools_photo)).assertIsNotEnabled()
        ui.onNodeWithText(label(R.string.tools_voice)).assertIsNotEnabled()
        ui.runOnIdle {
            assertEquals(0, sends)
            assertEquals(0, quickRepliesSent)
        }
    }

    @Test fun missingConversationOffersNavigationInsteadOfCreation() {
        showComposer(hasConversation = false)
        ui.onNodeWithText(label(R.string.home_title)).performClick()
        ui.runOnIdle {
            assertEquals(1, conversationsOpened)
            assertEquals(0, sends)
        }
    }

    @Test fun existingConversationCanSendAndUseQuickRepliesWhenEffectiveModelIsReady() {
        showComposer(hasConversation = true)
        ui.onNodeWithContentDescription(label(R.string.cd_send)).assertIsEnabled().performClick()
        ui.onNodeWithText("Fixture quick reply").assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals(1, sends)
            assertEquals(1, quickRepliesSent)
        }
    }

    @Test fun unreadyEffectiveModelBlocksSendingForAnExistingConversation() {
        showComposer(hasConversation = true, ready = false)
        ui.onNodeWithContentDescription(label(R.string.cd_send)).assertIsNotEnabled()
        ui.onNodeWithText("Fixture quick reply").assertIsNotEnabled()
        ui.runOnIdle { assertEquals(0, sends) }
    }

    @Test fun stopRemainsAvailableIfTheConversationDisappearsDuringGeneration() {
        showComposer(hasConversation = false, isGenerating = true)
        ui.onNodeWithContentDescription(label(R.string.cd_stop)).assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals(1, stops)
            assertEquals(0, sends)
        }
    }
}
