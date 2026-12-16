package com.luma.local.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.luma.local.di.AppContainer
import com.luma.local.ui.chat.ChatViewModel
import com.luma.local.ui.chat.GroupChatViewModel
import com.luma.local.ui.membership.MembershipViewModel
import com.luma.local.ui.modeldetail.ModelSettingsViewModel
import com.luma.local.ui.models.ModelsViewModel
import com.luma.local.ui.moments.MomentsViewModel
import com.luma.local.ui.roles.PromptEditorViewModel
import com.luma.local.ui.roles.RoleChatSettingsViewModel
import com.luma.local.ui.roles.RoleEditViewModel
import com.luma.local.ui.roles.RolesViewModel
import com.luma.local.ui.roles.VirtualPhoneViewModel
import com.luma.local.ui.settings.SettingsViewModel

class LumaViewModelFactory(
    private val container: AppContainer,
    private val modelId: Long = -1L,
    private val roleId: Long = -1L,
    private val conversationId: Long = 0L,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(ChatViewModel::class.java) -> ChatViewModel(container)
            modelClass.isAssignableFrom(GroupChatViewModel::class.java) -> GroupChatViewModel(container)
            modelClass.isAssignableFrom(ModelsViewModel::class.java) -> ModelsViewModel(container)
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(container)
            modelClass.isAssignableFrom(ModelSettingsViewModel::class.java) ->
                ModelSettingsViewModel(container, modelId)
            modelClass.isAssignableFrom(RolesViewModel::class.java) -> RolesViewModel(container)
            modelClass.isAssignableFrom(RoleEditViewModel::class.java) ->
                RoleEditViewModel(container, roleId)
            modelClass.isAssignableFrom(RoleChatSettingsViewModel::class.java) ->
                RoleChatSettingsViewModel(container, roleId, conversationId)
            modelClass.isAssignableFrom(PromptEditorViewModel::class.java) ->
                PromptEditorViewModel(container)
            modelClass.isAssignableFrom(MomentsViewModel::class.java) -> MomentsViewModel(container)
            modelClass.isAssignableFrom(MembershipViewModel::class.java) -> MembershipViewModel(container)
            modelClass.isAssignableFrom(VirtualPhoneViewModel::class.java) -> VirtualPhoneViewModel(container)
            else -> error("Unknown ViewModel: ${modelClass.name}")
        } as T
    }
}
