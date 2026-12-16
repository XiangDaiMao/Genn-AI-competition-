package com.luma.local.experiment

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * 实验指标存储：追加写 JSONL（每行一次生成），启动时一次性读入内存。
 *
 * 记录里只有计数、耗时、路由原因码与模型名，不包含任何对话原文，因此可以放心导出。
 * 文件位于应用私有目录 `experiments/metrics.jsonl`，卸载即清除。
 */
class ExperimentStore(private val filesDir: File) {
    private inner class Holder {
        val dir = File(filesDir, "experiments")
        val metricsFile = File(dir, "metrics.jsonl")
        val pricesFile = File(dir, "prices.json")
    }

    private val holder by lazy { Holder() }
    private val mutex = Mutex()
    private val loaded = MutableStateFlow(false)
    private val mutableRecords = MutableStateFlow<List<GenerationRecord>>(emptyList())
    private val mutablePrices = MutableStateFlow<Map<String, Pair<Double, Double>>>(emptyMap())

    val records: StateFlow<List<GenerationRecord>> = mutableRecords
    val prices: StateFlow<Map<String, Pair<Double, Double>>> = mutablePrices

    /** 观察记录；首次收集时从磁盘加载。 */
    fun observe(): Flow<List<GenerationRecord>> = records.onStart { ensureLoaded() }

    suspend fun ensureLoaded() {
        if (loaded.value) return
        mutex.withLock {
            if (loaded.value) return
            withContext(Dispatchers.IO) {
                val lines = holder.metricsFile.takeIf { it.isFile }?.useLines { it.toList() }.orEmpty()
                mutableRecords.value = lines.mapNotNull { GenerationRecord.decode(it) }
                mutablePrices.value = holder.pricesFile.takeIf { it.isFile }?.readText()?.let(::decodePrices).orEmpty()
                loaded.value = true
            }
        }
    }

    suspend fun add(record: GenerationRecord) {
        ensureLoaded()
        mutex.withLock {
            withContext(Dispatchers.IO) {
                holder.dir.mkdirs()
                holder.metricsFile.appendText(record.encode() + "\n")
            }
            // 内存中只保留最近 2000 条，避免长时间实验后列表无限增长。
            mutableRecords.value = (mutableRecords.value + record).takeLast(MAX_IN_MEMORY)
        }
    }

    suspend fun clear() {
        ensureLoaded()
        mutex.withLock {
            withContext(Dispatchers.IO) { holder.metricsFile.delete() }
            mutableRecords.value = emptyList()
        }
    }

    /** 写出 CSV 到用户选择的 Uri，返回写入的记录条数。 */
    suspend fun exportCsv(uri: android.net.Uri, resolver: android.content.ContentResolver): Int {
        val snapshot = observeRecords()
        withContext(Dispatchers.IO) {
            resolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(MetricsCsv.encode(snapshot).toByteArray(Charsets.UTF_8))
            } ?: error("无法打开导出文件")
        }
        return snapshot.size
    }

    suspend fun csvPreview(): String = MetricsCsv.encode(observeRecords().take(PREVIEW_ROWS))

    /** 设置某服务商每百万 Token 的单价（元）：输入、输出。传入 null 表示清除。 */
    suspend fun setPrice(provider: String, inputCnyPerMTok: Double?, outputCnyPerMTok: Double?) {
        ensureLoaded()
        mutex.withLock {
            val next = mutablePrices.value.toMutableMap()
            if (inputCnyPerMTok == null || outputCnyPerMTok == null) next.remove(provider) else next[provider] = inputCnyPerMTok to outputCnyPerMTok
            withContext(Dispatchers.IO) {
                holder.dir.mkdirs()
                holder.pricesFile.writeText(encodePrices(next))
            }
            mutablePrices.value = next
        }
    }

    private suspend fun observeRecords(): List<GenerationRecord> {
        ensureLoaded()
        return mutableRecords.value
    }

    private fun encodePrices(map: Map<String, Pair<Double, Double>>): String {
        val json = JSONObject()
        map.forEach { (provider, price) ->
            json.put(provider, JSONObject().put("in", price.first).put("out", price.second))
        }
        return json.toString()
    }

    private fun decodePrices(raw: String): Map<String, Pair<Double, Double>> = try {
        val json = JSONObject(raw)
        buildMap {
            json.keys().forEach { key ->
                val entry = json.optJSONObject(key) ?: return@forEach
                val input = entry.optDouble("in", Double.NaN)
                val output = entry.optDouble("out", Double.NaN)
                if (!input.isNaN() && !output.isNaN()) put(key, input to output)
            }
        }
    } catch (_: org.json.JSONException) {
        emptyMap()
    }

    private companion object {
        const val MAX_IN_MEMORY = 2000
        const val PREVIEW_ROWS = 200
    }
}
