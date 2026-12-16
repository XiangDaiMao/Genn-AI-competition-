package com.luma.local.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import com.luma.local.util.AppLanguage
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Captures short PCM turns. All public methods run on the main thread. */
class OfflineStt(private val models: VoiceModelStore) {
    var onPartial: ((String) -> Unit)? = null
    var onFinal: ((String) -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var onPreparingChanged: ((Boolean) -> Unit)? = null
    var onListeningChanged: ((Boolean) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val finishRequested = AtomicBoolean()
    private var worker: Job? = null
    private var destroyed = false
    private var loadedPack: VoiceModelPack? = null
    private var loadedModel: SpeechModel? = null

    fun start(languageTag: String) {
        if (destroyed || worker?.isCompleted == false) return
        val pack = VoiceModelPack.forLanguage(languageTag)
        if (pack !in models.installed.value) {
            onError?.invoke(
                AppLanguage.tr(
                    "请先下载或导入${pack.title}识别模型。",
                    "Please download or import the ${pack.title} speech model first.",
                ),
            )
            return
        }
        finishRequested.set(false)
        onPreparingChanged?.invoke(true)
        worker = scope.launch {
            try {
                val text = withContext(Dispatchers.IO) { capture(pack) }
                if (text.isNotEmpty()) onFinal?.invoke(text)
                else onError?.invoke(AppLanguage.tr("没有听清，请靠近麦克风再试一次。", "Didn't catch that. Speak closer to the microphone and try again."))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                onError?.invoke(AppLanguage.tr("请在系统设置中允许使用麦克风。", "Please grant microphone permission in system settings."))
            } catch (_: LinkageError) {
                onError?.invoke(AppLanguage.tr("当前设备无法加载语音识别引擎。", "This device cannot load the speech recognition engine."))
            } catch (failure: Exception) {
                onError?.invoke(
                    if (failure is IOException) failure.message ?: AppLanguage.tr("录音失败。", "Recording failed.")
                    else AppLanguage.tr("语音识别失败，请重新开始通话。", "Speech recognition failed. Restart the call."),
                )
            } finally {
                onPreparingChanged?.invoke(false)
                onListeningChanged?.invoke(false)
            }
        }
    }

    /** Stop capturing and decode the last unfinished segment. */
    fun stop() {
        finishRequested.set(true)
    }

    /** Drop the utterance when the call is paused or leaves the foreground. */
    fun cancel() {
        worker?.cancel()
        onPreparingChanged?.invoke(false)
        onListeningChanged?.invoke(false)
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        cancel()
        onPartial = null
        onFinal = null
        onError = null
        onListeningChanged = null
        onPreparingChanged = null
        scope.launch {
            try {
                worker?.join()
                withContext(Dispatchers.IO) {
                    loadedModel?.close()
                    loadedModel = null
                }
            } finally {
                scope.cancel()
            }
        }
    }

    private fun getModel(pack: VoiceModelPack): SpeechModel {
        loadedModel?.takeIf { loadedPack == pack }?.let { return it }
        loadedModel?.close()
        loadedModel = null
        val model = models.openModel(pack) ?: throw IOException(
            AppLanguage.tr("请先下载或导入${pack.title}识别模型。", "Please download or import the ${pack.title} speech model first."),
        )
        loadedModel = model
        loadedPack = pack
        return model
    }

    @SuppressLint("MissingPermission")
    private suspend fun capture(pack: VoiceModelPack): String {
        val context = currentCoroutineContext()
        val model = getModel(pack)
        context.ensureActive()
        if (finishRequested.get()) return ""

        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, format.channelMask, format.encoding)
        if (minBuffer <= 0) throw IOException(AppLanguage.tr("本机无法以 16 kHz 录音。", "This device cannot record audio at 16 kHz."))
        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE / 2))
            .build()
        try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) throw IOException(AppLanguage.tr("无法打开麦克风。", "Unable to open microphone."))
            return model.newUtterance().use { decoder ->
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException(AppLanguage.tr("无法开始录音。", "Unable to start recording."))
                withContext(Dispatchers.Main.immediate) {
                    onPreparingChanged?.invoke(false)
                    onListeningChanged?.invoke(true)
                }
                val samples = ShortArray(SAMPLE_RATE / 10)
                val started = SystemClock.elapsedRealtime()
                var previousPartial = ""
                var speechDetected = false
                while (!finishRequested.get()) {
                    context.ensureActive()
                    val elapsed = SystemClock.elapsedRealtime() - started
                    if (elapsed >= 30_000 || (!speechDetected && elapsed >= 8_000)) break
                    val count = recorder.read(samples, 0, samples.size)
                    if (count < 0) throw IOException(AppLanguage.tr("录音中断，请重新开麦。", "Recording interrupted. Please try again."))
                    if (count == 0) continue
                    val text = decoder.accept(samples, count)
                    if (!text.isNullOrBlank()) return@use text
                    val partial = decoder.partial()
                    if (partial.isNotEmpty()) speechDetected = true
                    if (partial != previousPartial) {
                        previousPartial = partial
                        withContext(Dispatchers.Main.immediate) { onPartial?.invoke(partial) }
                    }
                }
                context.ensureActive()
                decoder.finish()
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }
}
