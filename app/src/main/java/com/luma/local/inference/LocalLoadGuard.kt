package com.luma.local.inference

import android.app.ActivityManager
import android.content.Context
import com.luma.local.util.AppLanguage
import java.io.File

/** 内存预检结论。 */
data class LoadGuardDecision(
    val allowed: Boolean,
    val requiredBytes: Long,
    val availableBytes: Long,
    val lowMemoryDevice: Boolean,
) {
    val requiredMb: Long get() = requiredBytes shr 20
    val availableMb: Long get() = availableBytes shr 20

    /** 不允许加载时的可读原因（中英随应用语言）。 */
    val message: String?
        get() = when {
            allowed -> null
            lowMemoryDevice -> AppLanguage.tr(
                "系统正处于内存紧张状态，暂不加载本地模型，以免被系统杀掉。请关闭后台应用后重试。",
                "The system is low on memory; the local model was not loaded to avoid being killed. Close background apps and retry.",
            )
            else -> AppLanguage.tr(
                "可用内存 ${availableMb}MB 低于加载所需约 ${requiredMb}MB，已阻止加载以避免闪退。可换用更小的模型。",
                "Available memory ${availableMb}MB is below the ~${requiredMb}MB required; loading was blocked to avoid a crash. Try a smaller model.",
            )
        }
}

/** 与 [com.luma.local.domain.RouteEnvironment.requiredMemoryMb] 一致的内存估算，纯函数便于单测。 */
object LoadGuardPolicy {
    /** 加载权重 + 上下文缓存与计算缓冲的余量（512MB）。 */
    fun requiredBytes(modelBytes: Long): Long = modelBytes + modelBytes / 4 + (512L shl 20)

    fun check(modelBytes: Long, availableBytes: Long, lowMemory: Boolean): LoadGuardDecision {
        val required = requiredBytes(modelBytes)
        return LoadGuardDecision(
            allowed = !lowMemory && availableBytes >= required,
            requiredBytes = required,
            availableBytes = availableBytes,
            lowMemoryDevice = lowMemory,
        )
    }
}

/** 上次未正常结束的加载。 */
data class InterruptedLoad(val modelId: Long, val startedAtEpochMs: Long)

/**
 * 本地模型加载保护：
 * 1. 加载前做内存预检（[precheck]），内存不足时拒绝加载并给出原因；
 * 2. 加载前后写 / 清标记文件，进程若在加载中途被杀，下次启动时由 [takeInterrupted] 报告出来，
 *    随后恢复为可加载状态（标记只在报告时消费一次，不会永久拉黑模型）。
 */
class LocalLoadGuard(private val filesDir: File, private val activityManager: ActivityManager?) {

    fun memory(): Pair<Long, Boolean> {
        val info = ActivityManager.MemoryInfo()
        return try {
            activityManager?.getMemoryInfo(info)
            (info.availMem.takeIf { it > 0 } ?: Runtime.getRuntime().maxMemory()) to info.lowMemory
        } catch (_: Throwable) {
            Runtime.getRuntime().maxMemory() to false
        }
    }

    fun precheck(modelBytes: Long): LoadGuardDecision {
        val (available, low) = memory()
        return LoadGuardPolicy.check(modelBytes, available, low)
    }

    fun beginLoad(modelId: Long, startedAtEpochMs: Long = System.currentTimeMillis()) {
        runCatching {
            markerFile().apply {
                parentFile?.mkdirs()
                writeText("$modelId\n$startedAtEpochMs\n")
            }
        }
    }

    fun endLoad() {
        runCatching { markerFile().takeIf { it.isFile }?.delete() }
    }

    /** 读取并清除未正常结束的加载标记；没有则返回 null。文件很小，可在任意线程调用。 */
    fun takeInterrupted(): InterruptedLoad? {
        val file = markerFile()
        if (!file.isFile) return null
        val lines = runCatching { file.readLines() }.getOrNull() ?: return null
        runCatching { file.delete() }
        val modelId = lines.getOrNull(0)?.trim()?.toLongOrNull() ?: return null
        return InterruptedLoad(modelId, lines.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L)
    }

    private fun markerFile(): File = File(filesDir, "local_model_load.marker")
}
