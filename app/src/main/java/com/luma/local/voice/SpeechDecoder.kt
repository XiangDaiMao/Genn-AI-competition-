package com.luma.local.voice

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.Closeable
import java.io.File
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

internal const val SAMPLE_RATE = 16_000

internal interface SpeechModel : Closeable {
    fun newUtterance(): UtteranceDecoder
}

internal interface UtteranceDecoder : Closeable {
    /** Returns a final transcript when the decoder detects the end of a spoken turn. */
    fun accept(samples: ShortArray, count: Int): String?
    fun partial(): String
    fun finish(): String
}

internal class VoskSpeechModel(directory: File) : SpeechModel {
    private val model = Model(directory.absolutePath)

    override fun newUtterance(): UtteranceDecoder = VoskUtterance(model)
    override fun close() = model.close()
}

private class VoskUtterance(model: Model) : UtteranceDecoder {
    private val recognizer = Recognizer(model, SAMPLE_RATE.toFloat())

    override fun accept(samples: ShortArray, count: Int): String? =
        if (recognizer.acceptWaveForm(samples, count)) resultText(recognizer.result, "text") else null

    override fun partial(): String = resultText(recognizer.partialResult, "partial")

    override fun finish(): String = resultText(recognizer.finalResult, "text")

    override fun close() = recognizer.close()

    private fun resultText(result: String, key: String): String = JSONObject(result).optString(key).trim()
}

/** X-ASR streams microphone PCM using the model bundled in the APK. */
internal class ZipformerSpeechModel(assets: AssetManager) : SpeechModel {
    private val recognizer = OnlineRecognizer(
        assetManager = assets,
        config = OnlineRecognizerConfig(
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "$MODEL_DIR/encoder.int8.onnx",
                    decoder = "$MODEL_DIR/decoder.onnx",
                    joiner = "$MODEL_DIR/joiner.int8.onnx",
                ),
                tokens = "$MODEL_DIR/tokens.txt",
                numThreads = 2,
                modelType = "zipformer2",
            ),
        ),
    )

    override fun newUtterance(): UtteranceDecoder = ZipformerUtterance(recognizer)
    override fun close() = recognizer.release()

    private companion object {
        const val MODEL_DIR = "speech/x-asr-480ms"
    }
}

private class ZipformerUtterance(private val recognizer: OnlineRecognizer) : UtteranceDecoder {
    private val stream = recognizer.createStream()
    private var normalized = FloatArray(SAMPLE_RATE / 10)

    override fun accept(samples: ShortArray, count: Int): String? {
        if (normalized.size != count) normalized = FloatArray(count)
        for (index in 0 until count) normalized[index] = samples[index] / 32768f
        stream.acceptWaveform(normalized, SAMPLE_RATE)
        decodeReadyFrames()
        return if (recognizer.isEndpoint(stream)) partial().takeIf(String::isNotBlank) else null
    }

    override fun partial(): String = recognizer.getResult(stream).text.trim()

    override fun finish(): String {
        // Flush the lookahead of the 480 ms streaming encoder.
        stream.acceptWaveform(FloatArray(SAMPLE_RATE / 2), SAMPLE_RATE)
        stream.inputFinished()
        decodeReadyFrames()
        return partial()
    }

    override fun close() = stream.release()

    private fun decodeReadyFrames() {
        while (recognizer.isReady(stream)) recognizer.decode(stream)
    }
}
