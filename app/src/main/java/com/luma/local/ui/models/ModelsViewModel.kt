package com.luma.local.ui.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.data.db.ModelEntity
import com.luma.local.data.download.CatalogModel
import com.luma.local.data.download.DownloadStatus
import com.luma.local.data.download.ModelCatalog
import com.luma.local.data.repo.ImportOutcome
import com.luma.local.di.AppContainer
import com.luma.local.domain.LumaSettings
import com.luma.local.inference.ModelRuntimeState
import com.luma.local.util.AppLanguage
import com.luma.local.util.MemoryReport
import com.luma.local.util.readMemoryReport
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ImportUiState {
    data object Idle : ImportUiState
    data class Copying(val progress: Float) : ImportUiState
    data class Failed(val message: String) : ImportUiState
}

class ModelsViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.modelRepository
    private val settingsRepo = container.settingsRepository
    private val modelSettingsRepo = container.modelSettingsRepository
    private val downloadManager = container.downloadManager
    private val engine = container.engineManager

    val models: StateFlow<List<ModelEntity>> = repo.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<LumaSettings> = settingsRepo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LumaSettings())

    val runtime: StateFlow<ModelRuntimeState> = engine.state

    /** 可下载模型目录与当前下载进度。 */
    val catalog: List<CatalogModel> = ModelCatalog.models
    val sources = ModelCatalog.sources

    val downloadStatus: StateFlow<DownloadStatus> = downloadManager.status

    private val _importState = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
    val importState: StateFlow<ImportUiState> = _importState.asStateFlow()

    private val _memory = MutableStateFlow<MemoryReport?>(null)
    val memory: StateFlow<MemoryReport?> = _memory.asStateFlow()

    private val noticeChannel = Channel<String>(Channel.BUFFERED)
    val notices: Flow<String> = noticeChannel.receiveAsFlow()

    private var importing = false

    fun resetLocalTokenStats() {
        viewModelScope.launch {
            settingsRepo.resetLocalTokenUsage()
            noticeChannel.trySend(AppLanguage.tr("已清空本地模型 Token 统计。", "Local model token stats cleared."))
        }
    }

    fun refreshMemory(context: android.content.Context) {
        _memory.value = readMemoryReport(context)
    }

    fun importModels(uris: List<Uri>) {
        if (importing || uris.isEmpty()) return
        importing = true
        viewModelScope.launch {
            _importState.value = ImportUiState.Copying(0f)
            val outcome = repo.import(uris) { progress ->
                _importState.value = ImportUiState.Copying(progress)
            }
            importing = false
            when (outcome) {
                is ImportOutcome.Success -> {
                    _importState.value = ImportUiState.Idle
                    noticeChannel.trySend(
                        AppLanguage.tr(
                            "模型「${outcome.model.displayName}」导入成功",
                            "Imported model \"${outcome.model.displayName}\"",
                        ),
                    )
                    // 导入完成即选中并自动加载，用户可直接开始对话。
                    settingsRepo.setSelectedModel(outcome.model.id)
                }

                is ImportOutcome.Failure -> {
                    _importState.value = ImportUiState.Failed(outcome.message)
                    noticeChannel.trySend(outcome.message)
                }
            }
        }
    }

    fun dismissImportError() {
        if (_importState.value is ImportUiState.Failed) _importState.value = ImportUiState.Idle
    }

    fun selectModel(id: Long) {
        viewModelScope.launch { settingsRepo.setSelectedModel(id) }
    }

    fun deleteModel(model: ModelEntity) {
        viewModelScope.launch {
            val selected = settingsRepo.settings.first().selectedModelId
            repo.delete(model)
            // 模型文件删除后，同时清理它专属的推理配置，避免残留脏数据。
            modelSettingsRepo.deleteFor(model.id)
            if (selected == model.id) {
                val next = repo.mostRecent()
                settingsRepo.setSelectedModel(next?.id ?: -1L)
            }
            noticeChannel.trySend(AppLanguage.tr("已删除模型文件", "Model file deleted"))
        }
    }

    // ---------- 下载 ----------

    fun setDownloadSource(id: String) {
        viewModelScope.launch { settingsRepo.setDownloadSource(id) }
    }

    fun startDownload(model: CatalogModel) {
        viewModelScope.launch {
            val sourceId = settingsRepo.settings.first().downloadSourceId
            downloadManager.start(model, sourceId)
        }
    }

    fun pauseDownload() = downloadManager.pause()

    fun resumeDownload() = downloadManager.resume()

    fun cancelDownload() = downloadManager.cancel()

    /** 已下载的临时数据大小（用于展示可恢复进度）。 */
    fun partialBytes(model: CatalogModel): Long = downloadManager.partialBytes(model)
}
