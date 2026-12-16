package com.luma.local.util

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 同键并发去重（single-flight）：同一 key 同时只允许一次真正的「加载」执行，
 * 其余等待者阻塞到它完成后直接复用结果，避免列表里同一张图被并发解码多次。
 *
 * 特点：
 * - 每个 key 一把互斥锁，不同 key 之间不互相阻塞；
 * - 等待者拿到结果后由调用方用缓存兜底（[block] 内部应先查缓存）；
 * - key 的锁在最后一个使用者离开时立即回收，长列表滚动不会堆积锁对象。
 */
internal class SingleFlight<K : Any> {
    private class Gate {
        val mutex = Mutex()
        var users = 0
    }

    private val gates = java.util.concurrent.ConcurrentHashMap<K, Gate>()

    /** 当前仍在使用的 key 数（用于测试与内存诊断）。 */
    val activeKeys: Int get() = gates.size

    suspend fun <R> run(key: K, block: suspend () -> R): R {
        val gate = gates.compute(key) { _, current ->
            (current ?: Gate()).also { it.users++ }
        }!!
        try {
            return gate.mutex.withLock { block() }
        } finally {
            gates.computeIfPresent(key) { _, current ->
                current.users--
                if (current.users <= 0) null else current
            }
        }
    }
}
