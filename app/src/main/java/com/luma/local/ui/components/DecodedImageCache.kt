package com.luma.local.ui.components

import android.graphics.Bitmap
import android.util.LruCache

/**
 * 解码后的位图缓存（按像素字节数计量）。
 *
 * 对应 Apple 性能规范中的两条要求：
 * 1. 复用已解码位图：列表滚动 / 重组时不再重复读盘 + 解码同一张图；
 * 2. 响应内存告警：系统内存压力下主动释放缓存，重新进入可视区时按需再解码。
 *
 * 分两档上限：头像（小图、调用频繁）与内容图（聊天附件 / 朋友圈，大图）。
 * LruCache 自身线程安全；解码发生在 Dispatchers.IO，命中读取发生在主线程。
 */
internal object DecodedImageCache {
    private const val AVATAR_BYTES = 4 * 1024 * 1024
    private const val CONTENT_BYTES = 12 * 1024 * 1024

    private val avatars = object : LruCache<String, Bitmap>(AVATAR_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val contents = object : LruCache<String, Bitmap>(CONTENT_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** 同键并发去重：同一张图被多个可见项同时请求时只解码一次。 */
    private val inflight = com.luma.local.util.SingleFlight<String>()

    fun avatar(key: String): Bitmap? = avatars.get(key)

    fun putAvatar(key: String, bitmap: Bitmap) {
        avatars.put(key, bitmap)
    }

    fun content(key: String): Bitmap? = contents.get(key)

    fun putContent(key: String, bitmap: Bitmap) {
        contents.put(key, bitmap)
    }

    /**
     * 取头像位图：命中直接返回；未命中时同一 key 只跑一次 [decode]，
     * 等待者在锁内二次查缓存，命中即复用，避免重复读盘解码。
     */
    internal suspend fun avatarOrDecode(key: String, decode: suspend () -> Bitmap?): Bitmap? =
        inflight.run(key) { avatars.get(key) ?: decode()?.also { avatars.put(key, it) } }

    internal suspend fun contentOrDecode(key: String, decode: suspend () -> Bitmap?): Bitmap? =
        inflight.run(key) { contents.get(key) ?: decode()?.also { contents.put(key, it) } }

    /** 当前被去重占用的 key 数（诊断用）。 */
    internal val inflightKeys: Int get() = inflight.activeKeys

    /** 内存告警时释放全部解码缓存（不做任何持久化影响）。 */
    fun trimAll() {
        avatars.evictAll()
        contents.evictAll()
    }
}
