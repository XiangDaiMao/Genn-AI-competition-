package com.luma.local.ui.roles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.di.AppContainer
import com.luma.local.domain.PromptPreset
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 提示词预设编辑器：新建、修改、恢复默认、导入导出。 */
class PromptEditorViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.promptPresetRepository

    val presets: StateFlow<List<PromptPreset>> = repo.observePresets()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun save(id: Long, title: String, content: String) {
        viewModelScope.launch {
            repo.save(PromptPreset(id = id, title = title, content = content))
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch { repo.delete(id) }
    }

    fun restoreDefaults() {
        viewModelScope.launch { repo.ensureDefaults() }
    }

    suspend fun exportText(id: Long): String =
        repo.exportJson(if (id > 0L) listOf(id) else emptyList())

    suspend fun importText(text: String): Int = repo.importJson(text)
}
