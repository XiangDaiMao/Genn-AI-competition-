package com.luma.local.ui.roles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.data.db.ModelEntity
import com.luma.local.di.AppContainer
import com.luma.local.domain.PromptPreset
import com.luma.local.domain.Role
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.CloudSettings
import com.luma.local.domain.LumaSettings
import com.luma.local.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 单个角色的编辑状态。roleId <= 0 表示新建角色。
 */
class RoleEditViewModel(
    private val container: AppContainer,
    private val roleId: Long,
) : ViewModel() {

    private val roleRepo = container.roleRepository
    private val presetRepo = container.promptPresetRepository
    private val settingsRepo = container.settingsRepository

    private val _role = MutableStateFlow<Role?>(null)
    val role: StateFlow<Role?> = _role.asStateFlow()

    val presets: StateFlow<List<PromptPreset>> = presetRepo.observePresets()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val models: StateFlow<List<ModelEntity>> = container.modelRepository.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<LumaSettings> = settingsRepo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LumaSettings())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    init {
        viewModelScope.launch {
            _role.value = if (roleId > 0L) roleRepo.get(roleId) ?: Role(id = roleId) else Role()
        }
    }

    fun consumeNotice() { _notice.value = null }

    fun selectModel(source: String, localId: Long, providerId: String, model: String) {
        val current = _role.value ?: return
        if (_busy.value) return
        if (source == "cloud" && !providerId.startsWith("connection:") && (!CloudProviderKind.fromId(providerId).appUsageAllowed || CloudProviderKind.fromId(providerId).id != providerId)) return
        if (providerId.startsWith("connection:") && !com.luma.local.domain.MembershipController.canUseApi(settings.value.membership.level,settings.value.cloudConnections,providerId.removePrefix("connection:"))) return
        if (source == "local" && models.value.none { it.id == localId }) return
        val binding = current.copy(modelSource = source, defaultModelId = localId, cloudProviderId = providerId, cloudModel = model)
        if (current.id <= 0L) {
            _role.value = binding
            return
        }
        persist(R.string.role_model_saved) {
            roleRepo.saveModelBinding(current.id, source, localId, providerId, model)
            update { it.copy(modelSource = source, defaultModelId = localId, cloudProviderId = providerId, cloudModel = model) }
        }
    }

    fun saveCloudProfile(config: CloudSettings) {
        if (!config.provider.appUsageAllowed) return
        persist(R.string.role_model_profile_saved) { settingsRepo.saveCloudProfile(config) }
    }

    private fun persist(successMessage: Int?, block: suspend () -> Unit) {
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                block()
                successMessage?.let { _notice.value = container.context.getString(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _notice.value = container.context.getString(R.string.role_model_save_failed)
            } finally {
                _busy.value = false
            }
        }
    }

    fun update(transform: (Role) -> Role) {
        _role.update { current -> current?.let(transform) }
    }

    /** 保存角色并返回 id；名称为空时使用占位名，避免产生无法识别的角色。 */
    fun save(onSaved: (Long) -> Unit) {
        val current = _role.value ?: return
        persist(null) {
            val id = roleRepo.saveDetails(current)
            val stored = roleRepo.get(id)
            update { draft -> draft.copy(
                id = id,
                modelSource = stored?.modelSource ?: draft.modelSource,
                defaultModelId = stored?.defaultModelId ?: draft.defaultModelId,
                cloudProviderId = stored?.cloudProviderId ?: draft.cloudProviderId,
                cloudModel = stored?.cloudModel ?: draft.cloudModel,
            ) }
            onSaved(id)
        }
    }

    /** 导出当前角色（需要先保存，未保存时返回空串）。 */
    suspend fun exportText(): String {
        val id = _role.value?.id ?: 0L
        return if (id > 0L) roleRepo.exportJson(listOf(id)) else ""
    }
}
