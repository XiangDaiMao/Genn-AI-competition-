package com.luma.local.data.download

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.luma.local.data.prefs.SettingsRepository
import com.luma.local.data.repo.ImportOutcome
import com.luma.local.data.repo.ModelRepository
import com.luma.local.util.AppLanguage

enum class DownloadPhase {
    IDLE,
    CONNECTING,
    DOWNLOADING,
    PAUSED,
    VERIFYING,
    IMPORTING,
    COMPLETED,
    FAILED,
}

data class DownloadStatus(
    val phase: DownloadPhase = DownloadPhase.IDLE,
    val catalogId: String = "",
    val sourceId: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val message: String? = null,
    val importedModelId: Long = 0L,
) {
    val fraction: Float
        get() = if (totalBytes > 0) {
            (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
        } else {
            0f
        }

    val isActive: Boolean
        get() = phase == DownloadPhase.CONNECTING ||
            phase == DownloadPhase.DOWNLOADING ||
            phase == DownloadPhase.VERIFYING ||
            phase == DownloadPhase.IMPORTING
}

/**
 * 模型下载器：支持暂停 / 恢复 / 取消、HTTP Range 断点续传、
 * 多源自动回退、SHA-256 校验，并在完成后直接注册进模型库。
 *
 * 只使用应用内置的已验证目录（[ModelCatalog]），不接受任意 URL。
 */
class ModelDownloadManager(
    context: Context,
    private val modelRepository: ModelRepository,
    private val settingsRepository: SettingsRepository,
) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(DownloadStatus())
    val status: StateFlow<DownloadStatus> = _status.asStateFlow()

    private var job: Job? = null

    @Volatile
    private var pauseRequested = false

    @Volatile
    private var cancelRequested = false

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    private var currentModel: CatalogModel? = null
    private var currentSources: List<DownloadSource> = emptyList()

    fun start(model: CatalogModel, preferredSourceId: String) {
        if (job?.isActive == true || _status.value.isActive) return
        pauseRequested = false
        cancelRequested = false
        currentModel = model
        currentSources = orderedSources(preferredSourceId, model)
        job = scope.launch { runCatching { execute(model, currentSources) } }
    }

    fun pause() {
        if (!_status.value.isActive) return
        pauseRequested = true
        _status.value = _status.value.copy(bytesPerSecond = 0)
        runCatching { activeConnection?.disconnect() }
    }

    fun resume() {
        val model = currentModel ?: return
        if (_status.value.phase != DownloadPhase.PAUSED) return
        if (job?.isActive == true) return
        pauseRequested = false
        cancelRequested = false
        job = scope.launch { runCatching { execute(model, currentSources) } }
    }

    fun cancel() {
        cancelRequested = true
        pauseRequested = false
        runCatching { activeConnection?.disconnect() }
        if (job?.isActive != true) {
            currentModel?.let { partFile(it).delete() }
            _status.value = DownloadStatus()
        }
    }

    /** 已下载但未完成的字节数（用于 UI 显示可恢复进度）。 */
    fun partialBytes(model: CatalogModel): Long = partFile(model).length()

    private suspend fun execute(model: CatalogModel, sources: List<DownloadSource>) {
        val dest = destFile(model)
        val part = partFile(model)
        val modelsDir = dest.parentFile
        modelsDir?.mkdirs()

        // 已有完整文件：只做校验，通过则直接导入。
        if (dest.isFile && dest.length() == model.sizeBytes) {
            if (verify(dest, model)) {
                importAndFinish(dest, model)
                return
            }
            dest.delete()
        }
        // 残片已等于期望长度：先校验；通过则直接落盘导入，损坏才丢弃重下。
        if (part.isFile) {
            when {
                part.length() > model.sizeBytes -> part.delete()
                part.length() == model.sizeBytes && model.sizeBytes > 0 -> {
                    if (verify(part, model)) {
                        if (dest.exists()) dest.delete()
                        if (!part.renameTo(dest)) throw IOException(AppLanguage.tr("保存模型文件失败", "Failed to save model file"))
                        importAndFinish(dest, model)
                        return
                    }
                    part.delete()
                }
            }
        }

        var lastError: Throwable? = null
        for (source in sources) {
            if (cancelRequested || pauseRequested) break
            try {
                _status.value = DownloadStatus(
                    phase = DownloadPhase.CONNECTING,
                    catalogId = model.id,
                    sourceId = source.id,
                    downloadedBytes = part.length().coerceAtMost(model.sizeBytes),
                    totalBytes = model.sizeBytes,
                )
                downloadFrom(source, model, part)
                if (pauseRequested || cancelRequested) break
                if (part.length() != model.sizeBytes) {
                    throw IOException(
                        AppLanguage.tr(
                            "下载未完成（${part.length()} / ${model.sizeBytes} 字节）",
                            "Download incomplete (${part.length()} / ${model.sizeBytes} bytes)",
                        ),
                    )
                }
                if (!verify(part, model)) {
                    part.delete()
                    throw IOException(AppLanguage.tr("SHA-256 校验失败，已丢弃不完整数据", "SHA-256 verification failed; discarded incomplete data"))
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) throw IOException(AppLanguage.tr("保存模型文件失败", "Failed to save model file"))
                importAndFinish(dest, model)
                return
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                lastError = t
                if (pauseRequested || cancelRequested) break
                val err = t.message?.take(80) ?: AppLanguage.tr("网络错误", "Network error")
                _status.value = _status.value.copy(
                    message = AppLanguage.tr(
                        "${source.label} 下载失败：$err，正在尝试其它下载源…",
                        "${source.label} failed: $err. Trying another mirror…",
                    ),
                )
            }
        }

        when {
            cancelRequested -> {
                part.delete()
                _status.value = DownloadStatus()
            }

            pauseRequested -> {
                _status.value = _status.value.copy(
                    phase = DownloadPhase.PAUSED,
                    downloadedBytes = part.length(),
                    bytesPerSecond = 0,
                    message = if (part.length() > 0) {
                        AppLanguage.tr("已暂停，可随时继续（已下载数据保留）", "Paused — resume anytime (progress saved)")
                    } else {
                        AppLanguage.tr("已暂停", "Paused")
                    },
                )
            }

            else -> {
                val reason = lastError?.message?.take(120) ?: AppLanguage.tr("未知错误", "Unknown error")
                _status.value = DownloadStatus(
                    phase = DownloadPhase.FAILED,
                    catalogId = model.id,
                    downloadedBytes = part.length(),
                    totalBytes = model.sizeBytes,
                    message = AppLanguage.tr("下载失败：$reason", "Download failed: $reason"),
                )
            }
        }
    }

    private suspend fun downloadFrom(source: DownloadSource, model: CatalogModel, part: File) {
        var start = part.length()
        if (start >= model.sizeBytes && model.sizeBytes > 0) {
            part.delete()
            start = 0
        }

        val url = ModelCatalog.downloadUrl(model, source)
        var windowStart = SystemClock.elapsedRealtime()
        var windowBytes = 0L
        var lastProgress = start
        var lastUpdate = windowStart
        val client = RangeDownloadClient { target, rangeStart -> openWithRedirects(target, rangeStart) }
        val downloaded = try {
            client.download(
                url = url,
                part = part,
                expectedBytes = model.sizeBytes,
                onConnection = { activeConnection = it },
                onProgress = { value ->
                    val now = SystemClock.elapsedRealtime()
                    if (value > lastProgress) windowBytes += value - lastProgress
                    lastProgress = value
                    if (now - lastUpdate >= 500) {
                        val elapsed = (now - windowStart).coerceAtLeast(1)
                        val speed = if (windowBytes > 0) windowBytes * 1000 / elapsed else 0L
                        _status.value = DownloadStatus(
                            phase = DownloadPhase.DOWNLOADING,
                            catalogId = model.id,
                            sourceId = source.id,
                            downloadedBytes = value,
                            totalBytes = model.sizeBytes,
                            bytesPerSecond = speed,
                        )
                        lastUpdate = now
                        if (now - windowStart >= 3_000) {
                            windowStart = now
                            windowBytes = 0
                        }
                    }
                },
                isPaused = { pauseRequested },
                isCancelled = { cancelRequested },
            )
        } finally {
            activeConnection = null
        }
        if (pauseRequested) throw PauseRequested()
        if (cancelRequested) throw CancelRequested()
        if (downloaded > start) {
            _status.value = _status.value.copy(
                downloadedBytes = downloaded,
                bytesPerSecond = 0,
            )
        }
    }

    private fun openWithRedirects(urlString: String, rangeStart: Long): HttpURLConnection {
        var url = URL(urlString)
        DownloadResponsePolicy.requireHttps(url)
        repeat(6) {
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "LumaLocal/0.2 (Android)")
                setRequestProperty("Accept", "*/*")
                if (rangeStart > 0) setRequestProperty("Range", "bytes=$rangeStart-")
            }
            activeConnection = connection
            when (connection.responseCode) {
                HttpURLConnection.HTTP_MOVED_PERM,
                HttpURLConnection.HTTP_MOVED_TEMP,
                HttpURLConnection.HTTP_SEE_OTHER,
                307,
                308,
                -> {
                    val from = connection.url
                    connection.disconnect()
                    // 每一跳都校验：公网 HTTP 或 HTTPS→HTTP 降级在请求下一跳前拒绝。
                    url = DownloadResponsePolicy.resolveRedirect(from, connection.getHeaderField("Location"))
                }

                else -> return connection
            }
        }
        throw IOException(AppLanguage.tr("下载重定向次数过多", "Too many download redirects"))
    }

    private suspend fun verify(file: File, model: CatalogModel): Boolean = withContext(Dispatchers.IO) {
        _status.value = _status.value.copy(
            phase = DownloadPhase.VERIFYING,
            downloadedBytes = file.length(),
            totalBytes = model.sizeBytes,
            bytesPerSecond = 0,
        )
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { String.format("%02x", it) }
        actual.equals(model.sha256, ignoreCase = true)
    }

    private suspend fun importAndFinish(file: File, model: CatalogModel) {
        _status.value = _status.value.copy(
            phase = DownloadPhase.IMPORTING,
            downloadedBytes = model.sizeBytes,
            totalBytes = model.sizeBytes,
        )
        when (val outcome = modelRepository.registerDownloadedFile(file)) {
            is ImportOutcome.Success -> {
                settingsRepository.setSelectedModel(outcome.model.id)
                _status.value = DownloadStatus(
                    phase = DownloadPhase.COMPLETED,
                    catalogId = model.id,
                    downloadedBytes = model.sizeBytes,
                    totalBytes = model.sizeBytes,
                    importedModelId = outcome.model.id,
                    message = AppLanguage.tr("下载完成，已加入模型列表并设为当前模型", "Download complete. Added and selected as active model."),
                )
            }

            is ImportOutcome.Failure -> {
                _status.value = DownloadStatus(
                    phase = DownloadPhase.FAILED,
                    catalogId = model.id,
                    downloadedBytes = model.sizeBytes,
                    totalBytes = model.sizeBytes,
                    message = AppLanguage.tr("模型导入失败：${outcome.message}", "Model import failed: ${outcome.message}"),
                )
            }
        }
    }

    /**
     * 候选下载源：首选源在前，失败后依次回退。
     * 仅在部分下载源上核验过 SHA-256 的模型（[CatalogModel.sourceIds] 非空）只使用已核验的源，
     * 避免从镜像站拿到另一份未核验的文件。
     */
    private fun orderedSources(preferredId: String, model: CatalogModel): List<DownloadSource> {
        val preferred = ModelCatalog.sourceById(preferredId)
        return (listOf(preferred) + ModelCatalog.sources.filter { it.id != preferred.id }).filter(model::supports)
    }

    private fun destFile(model: CatalogModel): File =
        File(File(appContext.filesDir, "models").apply { mkdirs() }, model.fileName)

    private fun partFile(model: CatalogModel): File =
        File(File(appContext.filesDir, "models").apply { mkdirs() }, "${model.fileName}.part")

    private class PauseRequested : IOException(AppLanguage.tr("下载已暂停", "Download paused"))

    private class CancelRequested : IOException(AppLanguage.tr("下载已取消", "Download cancelled"))
}
