package com.luma.local.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.data.backup.BackupImportPlanner
import com.luma.local.data.db.ModelEntity
import com.luma.local.data.repo.FullBackupRepository
import com.luma.local.di.AppContainer
import com.luma.local.domain.CloudProviderKind
import com.luma.local.domain.EdgeCloudSettings
import com.luma.local.experiment.GenerationRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import com.luma.local.domain.ColorStyle
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.ThemePreference
import com.luma.local.util.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    val voiceModels = container.voiceModels

    private val repo = container.settingsRepository
    private val momentRepo = container.momentRepository
    private val fullBackupRepo = container.fullBackupRepository

    val models = container.modelRepository.models.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val modelChecks = container.modelCheckDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val modelChecking = container.engineManager.checking
    val activeIdentity = container.identityRepository.active.stateIn(viewModelScope, SharingStarted.Eagerly, com.luma.local.data.db.UserIdentityEntity.DEFAULT)

    val settings: StateFlow<LumaSettings> = repo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LumaSettings())

    val selectedModel: StateFlow<ModelEntity?> = combine(
        repo.settings,
        container.modelRepository.models,
    ) { snapshot, models ->
        models.firstOrNull { it.id == snapshot.selectedModelId }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 数据导入导出等操作的一次性提示；null 表示没有待显示内容。 */
    private val _dataMessage = MutableStateFlow<String?>(null)
    val dataMessage: StateFlow<String?> = _dataMessage.asStateFlow()

    fun clearDataMessage() {
        _dataMessage.value = null
    }

    // ---- 全量备份：导出 / 导入（严格排除 API Key）----

    fun exportFullBackup(target: Uri) {
        viewModelScope.launch {
            val msg = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { fullBackupRepo.exportTo(target) }
                    .fold(
                        onSuccess = {
                            AppLanguage.tr(
                                "全量备份已导出（$it 条记录，不含 API Key）。",
                                "Full backup exported ($it records, excluding API keys).",
                            )
                        },
                        onFailure = {
                            val err = it.message?.take(160) ?: AppLanguage.tr("未知错误", "Unknown error")
                            AppLanguage.tr("导出失败：$err", "Export failed: $err")
                        },
                    )
            }
            _dataMessage.value = msg
        }
    }

    /** 待确认的导入：先预览，再让用户选择合并或完整替换。 */
    data class PendingImport(val source: Uri, val preview: FullBackupRepository.Preview)

    private val _pendingImport = MutableStateFlow<PendingImport?>(null)
    val pendingImport: StateFlow<PendingImport?> = _pendingImport.asStateFlow()

    fun cancelPendingImport() {
        _pendingImport.value = null
    }

    /** 选好文件后先做只读预览：解析、校验、试算落库计划，不写任何数据。 */
    fun previewFullBackup(source: Uri) {
        viewModelScope.launch {
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { fullBackupRepo.preview(source) }
            }
            result.fold(
                onSuccess = { preview ->
                    if (preview.totalItems == 0) {
                        _dataMessage.value = AppLanguage.tr(
                            "备份里没有可导入的数据",
                            "The backup contains nothing to import",
                        )
                    } else {
                        _pendingImport.value = PendingImport(source, preview)
                    }
                },
                onFailure = { err ->
                    val msg = err.message?.take(200) ?: AppLanguage.tr("未知错误", "Unknown error")
                    _dataMessage.value = AppLanguage.tr("备份校验失败：$msg", "Backup check failed: $msg")
                },
            )
        }
    }

    fun confirmImport(mode: BackupImportPlanner.Mode) {
        val pending = _pendingImport.value ?: return
        _pendingImport.value = null
        importFullBackup(pending.source, mode)
    }

    fun importFullBackup(
        source: Uri,
        mode: BackupImportPlanner.Mode = BackupImportPlanner.Mode.MERGE,
    ) {
        viewModelScope.launch {
            val msg = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { fullBackupRepo.importFrom(source, mode) }
                    .fold(
                        onSuccess = { res ->
                            val detail = buildString {
                                append(
                                    AppLanguage.tr(
                                        "${res.identities} 身份 / ${res.roles} 角色 / ${res.conversations} 会话 / ${res.messages} 消息",
                                        "${res.identities} identities / ${res.roles} characters / ${res.conversations} chats / ${res.messages} messages",
                                    ),
                                )
                                if (res.memories > 0 || res.whispers > 0 || res.worlds > 0) {
                                    append(
                                        AppLanguage.tr(
                                            " / ${res.worlds} 世界观 / ${res.memories} 记忆 / ${res.whispers} 私语",
                                            " / ${res.worlds} worlds / ${res.memories} memories / ${res.whispers} whispers",
                                        ),
                                    )
                                }
                                if (res.phoneBoxes > 0) {
                                    append(AppLanguage.tr(" / ${res.phoneBoxes} 份虚拟手机", " / ${res.phoneBoxes} virtual phones"))
                                }
                                if (res.remapped > 0) {
                                    append(AppLanguage.tr("（重新分配 ${res.remapped} 个 id）", " (${res.remapped} ids remapped)"))
                                }
                                if (res.skipped > 0) {
                                    append(AppLanguage.tr("，跳过 ${res.skipped} 条", ", ${res.skipped} skipped"))
                                }
                            }
                            if (res.mode == BackupImportPlanner.Mode.MERGE) {
                                AppLanguage.tr(
                                    "已合并备份：$detail。本地原有数据未被删除（API Key 未被覆盖）。",
                                    "Backup merged: $detail. Existing local data kept (API keys untouched).",
                                )
                            } else {
                                AppLanguage.tr(
                                    "已替换为备份内容：$detail。原有数据已按你的确认清空。",
                                    "Backup replaced your data: $detail. Previous data was cleared as you confirmed.",
                                )
                            }
                        },
                        onFailure = {
                            val err = it.message?.take(200) ?: AppLanguage.tr("未知错误", "Unknown error")
                            AppLanguage.tr("导入失败：$err", "Import failed: $err")
                        },
                    )
            }
            _dataMessage.value = msg
        }
    }

    fun setTheme(value: ThemePreference) = viewModelScope.launch { repo.setTheme(value) }

    fun setColorStyle(value: ColorStyle) = viewModelScope.launch { repo.setColorStyle(value) }

    fun setShowProviderThinking(value: Boolean) = viewModelScope.launch { repo.setShowProviderThinking(value) }

    // ── 竞赛版：端云协同 / 隐私 / 智能体 / 实验系统 ──

    /** 整组更新竞赛版设置（读写基于最新快照，避免开关互相覆盖）。 */
    fun updateEdgeCloud(transform: (EdgeCloudSettings) -> EdgeCloudSettings) = viewModelScope.launch {
        repo.setEdgeCloudSettings(transform(repo.settings.first().edgeCloud))
    }

    val experimentRecords: Flow<List<GenerationRecord>> = container.experimentStore.observe()
    val experimentPrices: StateFlow<Map<String, Pair<Double, Double>>> = container.experimentStore.prices

    fun exportExperimentCsv(uri: android.net.Uri) = viewModelScope.launch {
        runCatching { container.experimentStore.exportCsv(uri, container.context.contentResolver) }
            .onSuccess { count -> _dataMessage.value = AppLanguage.tr("已导出 $count 条记录。", "Exported $count records.") }
            .onFailure { _dataMessage.value = AppLanguage.tr("导出失败：${it.message}", "Export failed: ${it.message}") }
    }

    fun clearExperiments() = viewModelScope.launch { container.experimentStore.clear() }

    /** 保存某服务商的估算单价（元 / 百万 Token）；传 null 表示清除。 */
    fun setCloudPrice(provider: String, inputCnyPerMTok: Double?, outputCnyPerMTok: Double?) = viewModelScope.launch {
        container.experimentStore.setPrice(provider, inputCnyPerMTok, outputCnyPerMTok)
    }

    /** 是否允许虚拟手机语境进入云端请求（默认关闭）。 */
    fun setVirtualPhoneCloudAllowed(value: Boolean) = viewModelScope.launch {
        repo.setVirtualPhoneCloudAllowed(value)
    }

    fun setShowHomeDivination(value: Boolean) = viewModelScope.launch { repo.setShowHomeDivination(value) }

    fun setReplyAssistEnabled(value: Boolean) = viewModelScope.launch { repo.setReplyAssistEnabled(value) }

    fun setAccentTint(value: com.luma.local.domain.AccentTint) = viewModelScope.launch { repo.setAccentTint(value) }

    fun setChatWallpaper(value: com.luma.local.domain.ChatWallpaperStyle) = viewModelScope.launch { repo.setChatWallpaper(value) }

    fun setSparkEnabled(value: Boolean) = viewModelScope.launch { repo.setSparkEnabled(value) }

    fun setDefaultThoughtLinkTurns(turns: Int) = viewModelScope.launch { repo.setDefaultThoughtLinkTurns(turns) }

    fun setAutoRoleLikesEnabled(value: Boolean) = viewModelScope.launch { repo.setAutoRoleLikesEnabled(value) }

    fun setAutoRoleLikesMax(max: Int) = viewModelScope.launch { repo.setAutoRoleLikesMax(max) }

    // ---- 云端大模型 ----

    private val cloudEdits = Mutex()

    fun setCloudEnabled(value: Boolean) = viewModelScope.launch {
        cloudEdits.withLock {
            repo.setCloudEnabled(value)
        }
    }

    fun setCloudProvider(value: CloudProviderKind) = viewModelScope.launch {
        cloudEdits.withLock { repo.setCloudProvider(value) }
    }

    fun setCloudBaseUrl(value: String) = viewModelScope.launch {
        cloudEdits.withLock { repo.setCloudBaseUrl(value) }
    }

    fun setCloudApiKey(value: String) = viewModelScope.launch {
        cloudEdits.withLock { repo.setCloudApiKey(value) }
    }

    fun setCloudModel(value: String) = viewModelScope.launch {
        cloudEdits.withLock { repo.setCloudModel(value) }
    }

    fun selectCloudModel(provider: CloudProviderKind, model: String) = viewModelScope.launch {
        cloudEdits.withLock {
            if (provider.appUsageAllowed && model in provider.quickModels && repo.settings.first().cloud.provider == provider) {
                repo.setCloudModel(model)
            }
        }
    }

    suspend fun saveConnection(connection: com.luma.local.domain.CloudConnection): Result<Unit> = cloudEdits.withLock {
        runCatching { repo.saveConnection(connection) }
    }
    fun selectConnection(id: String) = viewModelScope.launch { cloudEdits.withLock {
        runCatching { repo.selectConnection(id) }.onFailure { _dataMessage.value=it.message }
    } }
    fun deleteConnection(id: String) = viewModelScope.launch { cloudEdits.withLock {
        runCatching { repo.deleteConnection(id) }.onFailure { _dataMessage.value=it.message }
    } }

    // ---- 朋友圈数据：导出 / 导入 / 清除 ----

    fun exportMoments(target: Uri) {
        viewModelScope.launch {
            val msg = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { momentRepo.exportTo(target) }
                    .fold(
                        onSuccess = {
                            AppLanguage.tr(
                                "当前身份的朋友圈已导出（含图片、点赞与评论）。",
                                "Moments exported for the current identity (including images, likes, and comments).",
                            )
                        },
                        onFailure = {
                            val err = it.message?.take(160) ?: AppLanguage.tr("未知错误", "Unknown error")
                            AppLanguage.tr("导出失败：$err", "Export failed: $err")
                        },
                    )
            }
            _dataMessage.value = msg
        }
    }

    fun importMoments(source: Uri) {
        viewModelScope.launch {
            val msg = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { momentRepo.importFrom(source) }
                    .fold(
                        onSuccess = {
                            AppLanguage.tr(
                                "已导入 $it 条动态（评论、点赞、图片一并恢复）。",
                                "Imported $it post(s) with comments, likes, and images.",
                            )
                        },
                        onFailure = {
                            val err = it.message?.take(160) ?: AppLanguage.tr("未知错误", "Unknown error")
                            AppLanguage.tr("导入失败：$err", "Import failed: $err")
                        },
                    )
            }
            _dataMessage.value = msg
        }
    }

    fun clearMoments() {
        viewModelScope.launch {
            val msg = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { momentRepo.clearAll() }
                    .fold(
                        onSuccess = {
                            AppLanguage.tr(
                                "当前身份的朋友圈已清空（动态、评论、点赞与导入图片）。",
                                "Cleared Moments data for the current identity.",
                            )
                        },
                        onFailure = {
                            val err = it.message?.take(160) ?: AppLanguage.tr("未知错误", "Unknown error")
                            AppLanguage.tr("清除失败：$err", "Clear failed: $err")
                        },
                    )
            }
            _dataMessage.value = msg
        }
    }
}
