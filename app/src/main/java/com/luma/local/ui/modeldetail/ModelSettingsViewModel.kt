package com.luma.local.ui.modeldetail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.data.db.ModelEntity
import com.luma.local.di.AppContainer
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.ModelSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 单个模型专属设置的 ViewModel。
 *
 * 配置以 modelId 为主键写入 Room，与其它模型互不影响；保存后如果该模型正是
 * 当前选中的模型，会立刻把新参数应用到推理引擎（上下文/后端变化时会自动重载）。
 */
class ModelSettingsViewModel(
    private val container: AppContainer,
    private val modelId: Long,
) : ViewModel() {

    private val modelRepo = container.modelRepository
    private val settingsRepo = container.settingsRepository
    private val modelSettingsRepo = container.modelSettingsRepository
    private val engine = container.engineManager

    val model: StateFlow<ModelEntity?> = modelRepo.models
        .map { list -> list.firstOrNull { it.id == modelId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val globalSettings: StateFlow<LumaSettings> = settingsRepo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LumaSettings())

    private val _modelSettings = MutableStateFlow<ModelSettings?>(null)
    val modelSettings: StateFlow<ModelSettings?> = _modelSettings.asStateFlow()

    init {
        viewModelScope.launch {
            val name = modelRepo.getById(modelId)?.displayName.orEmpty()
            _modelSettings.value = modelSettingsRepo.get(modelId, name)
        }
    }

    /** 局部更新并立即落库；同一模型重复修改不会覆盖其它模型的配置。 */
    fun update(transform: (ModelSettings) -> ModelSettings) {
        val current = _modelSettings.value ?: return
        val next = transform(current).sanitized()
        if (next == current) return
        _modelSettings.value = next
        viewModelScope.launch { persist(next) }
    }

    fun resetToDefaults() {
        viewModelScope.launch {
            val name = modelRepo.getById(modelId)?.displayName.orEmpty()
            val defaults = modelSettingsRepo.reset(modelId, name)
            _modelSettings.value = defaults
            applyToEngine(defaults)
        }
    }

    private suspend fun persist(settings: ModelSettings) {
        modelSettingsRepo.save(settings)
        applyToEngine(settings)
    }

    private suspend fun applyToEngine(settings: ModelSettings) {
        val global = settingsRepo.settings.first()
        if (global.selectedModelId != modelId) return
        val model = modelRepo.getById(modelId) ?: return
        engine.prepare(model, settings.applyTo(global))
    }
}
