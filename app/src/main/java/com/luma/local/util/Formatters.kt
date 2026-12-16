package com.luma.local.util

import android.app.ActivityManager
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "—"
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes >= gb -> String.format(Locale.getDefault(), "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.getDefault(), "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.getDefault(), "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}

// 列表逐行调用 formatRelativeTime；缓存格式化器避免每行重复解析 pattern。
// SimpleDateFormat 非线程安全，用 ThreadLocal 兼容任意调用线程。
private val clockFormat = ThreadLocal.withInitial { SimpleDateFormat("HH:mm", Locale.getDefault()) }
private val dayFormat = ThreadLocal.withInitial { SimpleDateFormat("MM-dd", Locale.getDefault()) }
private val reusableDate = ThreadLocal.withInitial { Date() }

fun formatRelativeTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    if (timestamp <= 0L) return ""
    val diff = now - timestamp
    val en = AppLanguage.isEnglish()
    return when {
        diff < 60_000L -> if (en) "Just now" else "刚刚"
        diff < 3_600_000L -> if (en) "${diff / 60_000L}m ago" else "${diff / 60_000L} 分钟前"
        diff < 86_400_000L -> clockFormat.get()!!.format(reusableDate.get()!!.apply { time = timestamp })
        diff < 172_800_000L -> if (en) "Yesterday" else "昨天"
        else -> dayFormat.get()!!.format(reusableDate.get()!!.apply { time = timestamp })
    }
}

data class MemoryReport(
    val systemTotalBytes: Long,
    val systemAvailableBytes: Long,
    val appUsedBytes: Long,
    val appHeapMaxBytes: Long,
) {
    val systemUsedFraction: Float
        get() = if (systemTotalBytes <= 0) 0f
        else ((systemTotalBytes - systemAvailableBytes).toFloat() / systemTotalBytes).coerceIn(0f, 1f)

    val appFraction: Float
        get() = if (appHeapMaxBytes <= 0) 0f
        else (appUsedBytes.toFloat() / appHeapMaxBytes).coerceIn(0f, 1f)
}

fun readMemoryReport(context: Context): MemoryReport? {
    return runCatching {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        val runtime = Runtime.getRuntime()
        MemoryReport(
            systemTotalBytes = info.totalMem,
            systemAvailableBytes = info.availMem,
            appUsedBytes = runtime.totalMemory() - runtime.freeMemory(),
            appHeapMaxBytes = runtime.maxMemory(),
        )
    }.getOrNull()
}
