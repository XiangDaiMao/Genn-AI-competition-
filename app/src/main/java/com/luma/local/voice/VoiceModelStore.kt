package com.luma.local.voice

import android.content.Context
import android.net.Uri
import android.util.Log
import com.luma.local.util.AppLanguage
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.vosk.Model

data class VoiceModelDownload(
    val archiveName: String,
    val bytes: Long,
    val sha256: String,
) {
    val url: String get() = "https://alphacephei.com/vosk/models/$archiveName.zip"
}

enum class VoiceModelPack(
    val language: String,
    private val titleZh: String,
    private val titleEn: String,
    val download: VoiceModelDownload? = null,
) {
    MANDARIN("zh-CN", "普通话", "Mandarin"),
    ENGLISH(
        "en-US", "英语", "English",
        VoiceModelDownload(
            "vosk-model-small-en-us-0.15", 41_205_931,
            "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498",
        ),
    );

    val title: String get() = AppLanguage.tr(titleZh, titleEn)

    companion object {
        fun forLanguage(language: String): VoiceModelPack =
            if (language.substringBefore('-').substringBefore('_').equals("en", ignoreCase = true)) ENGLISH else MANDARIN
    }
}

data class VoiceModelTransfer(
    val pack: VoiceModelPack,
    val phase: Phase,
    val bytesRead: Long = 0L,
    val error: String? = null,
) {
    enum class Phase { Downloading, Importing, Installing, Installed, Failed }

    val running: Boolean get() = phase in listOf(Phase.Downloading, Phase.Importing, Phase.Installing)
}

/** One shared installer for the settings screen and the call screen. */
class VoiceModelStore(private val context: Context) {
    private val root = File(context.filesDir, "speech_models")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _installed = MutableStateFlow(
        VoiceModelPack.entries.filter { it.download == null || installedDirectory(it) != null }.toSet(),
    )
    val installed = _installed.asStateFlow()
    private val _transfer = MutableStateFlow<VoiceModelTransfer?>(null)
    val transfer = _transfer.asStateFlow()

    private fun installedDirectory(pack: VoiceModelPack): File? =
        pack.download?.let { File(root, it.archiveName) }?.takeIf {
            File(it, "am/final.mdl").isFile && File(it, "conf/model.conf").isFile
        }

    internal fun openModel(pack: VoiceModelPack): SpeechModel? = when (pack) {
        VoiceModelPack.MANDARIN -> ZipformerSpeechModel(context.assets)
        VoiceModelPack.ENGLISH -> installedDirectory(pack)?.let { VoskSpeechModel(it) }
    }

    @Synchronized
    fun install(pack: VoiceModelPack, importedZip: Uri? = null) {
        val download = pack.download ?: return
        if (job?.isCompleted == false || pack in _installed.value) return
        val initial = if (importedZip == null) VoiceModelTransfer.Phase.Downloading else VoiceModelTransfer.Phase.Importing
        _transfer.value = VoiceModelTransfer(pack, initial)
        job = scope.launch {
            val staging = File(root, ".install-${download.archiveName}")
            try {
                staging.deleteRecursively()
                check(staging.mkdirs()) { AppLanguage.tr("无法创建语音模型目录。", "Unable to create speech model directory.") }
                val archive = File(staging, "model.zip")
                if (importedZip == null) {
                    downloadArchive(pack, download, archive, initial)
                } else {
                    val input = context.contentResolver.openInputStream(importedZip) ?: error(AppLanguage.tr("无法读取所选 ZIP。", "Unable to read the selected ZIP."))
                    input.use { copyAndVerify(it, archive, pack, download, initial) }
                }
                _transfer.value = VoiceModelTransfer(pack, VoiceModelTransfer.Phase.Installing)
                val contents = File(staging, "unpacked")
                check(contents.mkdir()) { AppLanguage.tr("无法创建解压目录。", "Unable to create extraction directory.") }
                unpack(archive, contents)
                val model = File(contents, download.archiveName)
                // Load the official model once before marking it installed.
                Model(model.absolutePath).use { }
                currentCoroutineContext().ensureActive()
                val target = File(root, download.archiveName)
                check(model.renameTo(target)) { AppLanguage.tr("无法保存语音模型。", "Unable to save speech model.") }
                _installed.value = _installed.value + pack
                _transfer.value = VoiceModelTransfer(pack, VoiceModelTransfer.Phase.Installed)
            } catch (cancelled: CancellationException) {
                _transfer.value = null
                throw cancelled
            } catch (failure: LinkageError) {
                Log.e("LumaVoice", "Could not load the Vosk engine", failure)
                _transfer.value = VoiceModelTransfer(pack, VoiceModelTransfer.Phase.Failed, error = AppLanguage.tr("当前设备无法加载语音识别引擎。", "This device cannot load the speech recognition engine."))
            } catch (failure: Exception) {
                val message = when (failure) {
                    is java.net.UnknownHostException, is java.net.SocketTimeoutException, is java.net.ConnectException ->
                        AppLanguage.tr("下载连接失败，请重试，或下载 ZIP 后导入。", "Download connection failed. Retry or import the ZIP manually.")
                    else -> failure.message?.take(120) ?: AppLanguage.tr("语音模型安装失败，请重试。", "Voice model installation failed. Please retry.")
                }
                _transfer.value = VoiceModelTransfer(pack, VoiceModelTransfer.Phase.Failed, error = message)
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
    }

    private suspend fun downloadArchive(
        pack: VoiceModelPack,
        download: VoiceModelDownload,
        target: File,
        phase: VoiceModelTransfer.Phase,
    ) {
        val conn = URL(download.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.instanceFollowRedirects = false
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException(
                    AppLanguage.tr(
                        "下载失败（HTTP ${conn.responseCode}），可下载 ZIP 后导入。",
                        "Download failed (HTTP ${conn.responseCode}). Try downloading and importing the ZIP.",
                    ),
                )
            }
            conn.inputStream.use { copyAndVerify(it, target, pack, download, phase) }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun copyAndVerify(
        input: InputStream,
        target: File,
        pack: VoiceModelPack,
        download: VoiceModelDownload,
        phase: VoiceModelTransfer.Phase,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        var lastProgress = 0L
        target.outputStream().buffered().use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                copied += count
                require(copied <= download.bytes) { AppLanguage.tr("请选择所选语言对应的官方 Vosk ZIP。", "Please select the official Vosk ZIP for this language.") }
                digest.update(buffer, 0, count)
                output.write(buffer, 0, count)
                if (copied - lastProgress >= 512 * 1024 || copied == download.bytes) {
                    lastProgress = copied
                    _transfer.value = VoiceModelTransfer(pack, phase, copied)
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        require(copied == download.bytes && actual == download.sha256) {
            AppLanguage.tr(
                "ZIP 校验未通过，请重新下载 ${download.archiveName}.zip。",
                "ZIP checksum failed. Please re-download ${download.archiveName}.zip.",
            )
        }
    }

    private suspend fun unpack(archive: File, destination: File) {
        val prefix = destination.canonicalPath + File.separator
        val buffer = ByteArray(64 * 1024)
        var extracted = 0L
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = zip.nextEntry ?: break
                val target = File(destination, entry.name)
                require(target.canonicalPath.startsWith(prefix)) { AppLanguage.tr("ZIP 内的文件路径无效。", "Invalid file path inside ZIP.") }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().buffered().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = zip.read(buffer)
                            if (count < 0) break
                            extracted += count
                            require(extracted <= 200L * 1024 * 1024) { AppLanguage.tr("解压后的语音模型超过大小限制。", "Extracted voice model exceeds size limit.") }
                            output.write(buffer, 0, count)
                        }
                    }
                }
                zip.closeEntry()
            }
        }
    }
}
