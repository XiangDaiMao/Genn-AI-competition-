package com.luma.local.data.repo

import com.luma.local.domain.LumaJson
import com.luma.local.domain.VirtualAgentRecord
import com.luma.local.domain.VirtualAgentTool
import com.luma.local.domain.VirtualAtticMemory
import com.luma.local.domain.VirtualDiaryEntry
import com.luma.local.domain.VirtualHeartSample
import com.luma.local.domain.VirtualListing
import com.luma.local.domain.VirtualMemo
import com.luma.local.domain.VirtualMemoCategory
import com.luma.local.domain.VirtualPhoneAIExchange
import com.luma.local.domain.VirtualPhoneAppCatalog
import com.luma.local.domain.VirtualPhoneBox
import com.luma.local.domain.VirtualPhonePolicy
import com.luma.local.domain.VirtualPhoneSettings
import com.luma.local.domain.VirtualSmsMessage
import com.luma.local.domain.VirtualSmsThread
import com.luma.local.domain.VirtualWishItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 角色虚拟手机仓储：按 identityId × roleId 把匣子持久化到 filesDir/virtual_phones/。
 * 全部为本地虚构数据，不访问真机短信/通讯录。JSON 用纯 Kotlin 的 LumaJson 编解码。
 */
class VirtualPhoneRepository(private val filesDir: File) {
    private val root = File(filesDir, "virtual_phones").apply { mkdirs() }
    private val locks = Mutex()
    private val boxes = MutableStateFlow<Map<String, VirtualPhoneBox>>(emptyMap())

    val allBoxes: Flow<Map<String, VirtualPhoneBox>> = boxes.asStateFlow()

    private fun key(identityId: Long, roleId: Long) = "$identityId:$roleId"

    private fun fileFor(identityId: Long, roleId: Long) = File(root, "${identityId}_${roleId}.json")

    /**
     * 原子写：先写同目录临时文件并 fsync，再重命名覆盖目标。
     * 进程被杀/断电时最多丢掉本次写入，不会留下半截 JSON；JVM 单测与 Android 通用
     * （不使用 android.util.AtomicFile，避免单测里碰到 android.jar stub）。
     */
    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        java.io.FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            // 个别文件系统不支持覆盖重命名，退回「删旧再改名」。
            target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw java.io.IOException("虚拟手机写入失败：${target.name}")
            }
        }
    }

    /** 读到最新可用状态：优先内存缓存，其次磁盘（含上次崩溃遗留的临时文件恢复）。 */
    private fun currentBox(identityId: Long, roleId: Long): VirtualPhoneBox {
        boxes.value[key(identityId, roleId)]?.let { return it }
        val file = fileFor(identityId, roleId)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        // 上次写入未完成就崩溃：目标缺失而临时文件存在时用临时文件恢复。
        if (!file.exists() && tmp.exists()) runCatching { tmp.renameTo(file) }
        return if (file.exists()) decodeBox(file.readText(Charsets.UTF_8), identityId, roleId)
        else VirtualPhoneBox(identityId, roleId)
    }

    /**
     * 原子「读-改-写」：在锁内基于最新状态应用变更，再落盘并刷新缓存。
     *
     * 这解决了三个并发缺陷：
     * 1. 调用方持旧快照时，基于旧快照写入会丢掉期间其它操作的更新（更新丢失）；
     * 2. 写盘失败时此前已更新内存缓存，导致内存与磁盘不一致；现在先写盘成功再更新缓存；
     * 3. 同一 box 被并发修改时，整个读改写处于同一把锁内，不会互相覆盖。
     */
    private suspend fun mutate(
        identityId: Long,
        roleId: Long,
        block: (VirtualPhoneBox) -> VirtualPhoneBox,
    ): VirtualPhoneBox = withContext(Dispatchers.IO) {
        locks.withLock {
            val latest = currentBox(identityId, roleId)
            val updated = block(latest)
            writeAtomically(fileFor(identityId, roleId), encodeBox(updated))
            boxes.value = boxes.value + (key(identityId, roleId) to updated)
            updated
        }
    }

    suspend fun load(identityId: Long, roleId: Long): VirtualPhoneBox = withContext(Dispatchers.IO) {
        locks.withLock {
            val k = key(identityId, roleId)
            boxes.value[k]?.let { return@withLock it }
            val box = currentBox(identityId, roleId)
            boxes.value = boxes.value + (k to box)
            box
        }
    }

    suspend fun save(box: VirtualPhoneBox) = withContext(Dispatchers.IO) {
        locks.withLock {
            // 先成功落盘再更新内存缓存：写失败时内存状态不会领先于磁盘。
            writeAtomically(fileFor(box.identityId, box.roleId), encodeBox(box))
            boxes.value = boxes.value + (key(box.identityId, box.roleId) to box)
        }
    }

    // ---- 短信 ----

    suspend fun addSmsThread(box: VirtualPhoneBox, thread: VirtualSmsThread): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(smsThreads = current.smsThreads + thread.copy(id = nextId()))
        }

    suspend fun addSmsMessage(box: VirtualPhoneBox, threadId: Long, message: VirtualSmsMessage): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(smsThreads = current.smsThreads.map { t ->
                if (t.id == threadId) t.copy(messages = t.messages + message.copy(id = nextId()), updatedAt = System.currentTimeMillis())
                else t
            })
        }

    suspend fun deleteSmsThread(box: VirtualPhoneBox, threadId: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(smsThreads = current.smsThreads.filterNot { it.id == threadId })
        }

    /** 删除单条短信；会话清空后自动移除（对齐 iOS deleteVirtualSmsMessage）。 */
    suspend fun deleteSmsMessage(box: VirtualPhoneBox, threadId: Long, messageId: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(smsThreads = current.smsThreads.mapNotNull { t ->
                if (t.id != threadId) return@mapNotNull t
                val remaining = t.messages.filterNot { it.id == messageId }
                if (remaining.isEmpty()) null else t.copy(messages = remaining)
            })
        }

    /** 标记某条短信已写入独立记忆（对齐 iOS writeSmsToMemory 的落盘标记）。 */
    suspend fun markSmsWrittenToMemory(box: VirtualPhoneBox, threadId: Long, messageId: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(smsThreads = current.smsThreads.map { t ->
                if (t.id != threadId) t
                else t.copy(messages = t.messages.map { m ->
                    if (m.id == messageId) m.copy(writtenToMemory = true) else m
                })
            })
        }

    /**
     * AI 生成短信落盘（对齐 iOS generateVirtualSms）：按 伙伴×世界观 找既有会话追加，
     * 不存在则在列表头部新建；同时刷新 lastSmsGeneratedAt。
     */
    suspend fun addSmsGenerated(
        box: VirtualPhoneBox,
        partnerRoleId: Long,
        partnerName: String,
        worldId: Long,
        messages: List<VirtualSmsMessage>,
    ): VirtualPhoneBox = mutate(box.identityId, box.roleId) { current ->
        val now = System.currentTimeMillis()
        val stamped = messages.map { it.copy(id = nextId()) }
        val idx = current.smsThreads.indexOfFirst { it.partnerRoleId == partnerRoleId && it.worldId == worldId }
        val threads = if (idx >= 0) {
            current.smsThreads.toMutableList().also {
                it[idx] = it[idx].copy(messages = it[idx].messages + stamped, updatedAt = now)
            }
        } else {
            listOf(
                VirtualSmsThread(
                    id = nextId(), partnerRoleId = partnerRoleId, partnerName = partnerName,
                    worldId = worldId, messages = stamped, updatedAt = now,
                ),
            ) + current.smsThreads
        }
        current.copy(smsThreads = threads, lastSmsGeneratedAt = now)
    }

    // ---- 二手 ----

    suspend fun addListing(box: VirtualPhoneBox, listing: VirtualListing): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(listings = listOf(listing.copy(id = nextId())) + current.listings)
        }

    /** AI 批量上架（对齐 iOS insert(contentsOf:at:0)）：整组插到头部且保持解析顺序。 */
    suspend fun addListingsGenerated(box: VirtualPhoneBox, items: List<VirtualListing>): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(listings = items.map { it.copy(id = nextId()) } + current.listings)
        }

    suspend fun deleteListing(box: VirtualPhoneBox, id: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(listings = current.listings.filterNot { it.id == id })
        }

    // ---- 备忘录 ----

    suspend fun addMemo(box: VirtualPhoneBox, memo: VirtualMemo): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(memos = listOf(memo.copy(id = nextId())) + current.memos)
        }

    suspend fun updateMemo(box: VirtualPhoneBox, memo: VirtualMemo): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(memos = current.memos.map { if (it.id == memo.id) memo else it })
        }

    suspend fun deleteMemo(box: VirtualPhoneBox, id: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(memos = current.memos.filterNot { it.id == id })
        }

    suspend fun setLastSmsGeneratedAt(box: VirtualPhoneBox, time: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(lastSmsGeneratedAt = time)
        }

    // ---- 日记 / 心率 / 小智能体 / 心愿单（对齐 iOS VirtualPhoneScreens 新增的四个 App）----

    suspend fun addDiaryEntry(box: VirtualPhoneBox, entry: VirtualDiaryEntry): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(diary = listOf(entry.copy(id = nextId())) + current.diary)
        }

    suspend fun updateDiaryEntry(box: VirtualPhoneBox, entry: VirtualDiaryEntry): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(diary = current.diary.map { if (it.id == entry.id) entry else it })
        }

    suspend fun deleteDiaryEntry(box: VirtualPhoneBox, id: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(diary = current.diary.filterNot { it.id == id })
        }

    suspend fun addHeartSample(box: VirtualPhoneBox, sample: VirtualHeartSample): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(heartSamples = (listOf(sample.copy(id = nextId())) + current.heartSamples).take(60))
        }

    suspend fun addAgentRecord(box: VirtualPhoneBox, record: VirtualAgentRecord): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(
                agentRecords = (listOf(record.copy(id = nextId())) + current.agentRecords)
                    .take(VirtualPhonePolicy.MAX_AGENT_RECORDS),
            )
        }

    suspend fun deleteAgentRecord(box: VirtualPhoneBox, id: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(agentRecords = current.agentRecords.filterNot { it.id == id })
        }

    // ---- 手机 AI 问答（对齐 iOS askVirtualPhoneAI：追加并保留最近 60 条）----

    suspend fun addAiExchange(box: VirtualPhoneBox, exchange: VirtualPhoneAIExchange): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(
                aiExchanges = (current.aiExchanges + exchange.copy(id = nextId()))
                    .takeLast(VirtualPhonePolicy.MAX_AI_EXCHANGES),
            )
        }

    suspend fun deleteAiExchange(box: VirtualPhoneBox, id: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(aiExchanges = current.aiExchanges.filterNot { it.id == id })
        }

    suspend fun addWish(box: VirtualPhoneBox, wish: VirtualWishItem): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(wishes = listOf(wish.copy(id = nextId())) + current.wishes)
        }

    suspend fun updateWish(box: VirtualPhoneBox, wish: VirtualWishItem): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(wishes = current.wishes.map { if (it.id == wish.id) wish else it })
        }

    suspend fun deleteWish(box: VirtualPhoneBox, id: Long): VirtualPhoneBox =
        mutate(box.identityId, box.roleId) { current ->
            current.copy(wishes = current.wishes.filterNot { it.id == id })
        }

    // ---- 全局手机设置（对齐 iOS VirtualPhoneSettings，随全量备份导出）----

    private val settingsFile = File(root, "settings.json")

    suspend fun loadSettings(): VirtualPhoneSettings = withContext(Dispatchers.IO) {
        if (!settingsFile.exists()) return@withContext VirtualPhoneSettings()
        runCatching {
            val o = LumaJson.decodeObject(settingsFile.readText(Charsets.UTF_8))
            VirtualPhoneSettings(
                allowAutoSmsUpdate = o["allowAutoSmsUpdate"] as? Boolean ?: false,
                autoSmsCooldownMinutes = LumaJson.long(o["autoSmsCooldownMinutes"], 60L).toInt(),
                allowAutoAtticUpdate = o["allowAutoAtticUpdate"] as? Boolean ?: false,
            )
        }.getOrDefault(VirtualPhoneSettings())
    }

    suspend fun saveSettings(settings: VirtualPhoneSettings) = withContext(Dispatchers.IO) {
        writeAtomically(
            settingsFile,
            LumaJson.encodeObject(
                "allowAutoSmsUpdate" to settings.allowAutoSmsUpdate,
                "autoSmsCooldownMinutes" to settings.autoSmsCooldownMinutes,
                "allowAutoAtticUpdate" to settings.allowAutoAtticUpdate,
            ),
        )
    }

    // ---- 备份 / 导入（供 FullBackupRepository）----

    // ---- 记忆阁楼：收藏用户说过的动心原话 ----

    suspend fun addAtticMemory(identityId: Long, roleId: Long, memory: VirtualAtticMemory): VirtualPhoneBox =
        mutate(identityId, roleId) { box ->
            box.copy(
                atticMemories = (listOf(memory.copy(id = nextId())) + box.atticMemories)
                    .take(VirtualPhonePolicy.MAX_ATTIC_MEMORIES),
                lastAtticGeneratedAt = if (!memory.isManual) System.currentTimeMillis() else box.lastAtticGeneratedAt,
            )
        }

    suspend fun deleteAtticMemory(identityId: Long, roleId: Long, memoryId: Long): VirtualPhoneBox =
        mutate(identityId, roleId) { box ->
            box.copy(atticMemories = box.atticMemories.filterNot { it.id == memoryId })
        }

    // ---- 应用市场：安装 / 卸载（市场常驻，不可卸载）----

    suspend fun installApp(identityId: Long, roleId: Long, key: String): VirtualPhoneBox =
        mutate(identityId, roleId) { box ->
            val current = box.installedApps ?: VirtualPhoneAppCatalog.legacyDefault
            if (key in current) box else box.copy(installedApps = current + key)
        }

    suspend fun uninstallApp(identityId: Long, roleId: Long, key: String): VirtualPhoneBox =
        mutate(identityId, roleId) { box ->
            if (key == VirtualPhoneAppCatalog.MARKET) return@mutate box
            val current = box.installedApps ?: VirtualPhoneAppCatalog.legacyDefault
            box.copy(installedApps = current.filterNot { it == key })
        }

    suspend fun exportAll(identityId: Long): List<VirtualPhoneBox> = withContext(Dispatchers.IO) {
        root.listFiles { f -> f.name.startsWith("${identityId}_") && f.name.endsWith(".json") }
            .orEmpty().mapNotNull { runCatching { decodeBox(it.readText(Charsets.UTF_8), identityId, 0L) }.getOrNull() }
    }

    suspend fun importBoxes(boxesToImport: List<VirtualPhoneBox>) = withContext(Dispatchers.IO) {
        boxesToImport.forEach { box ->
            writeAtomically(fileFor(box.identityId, box.roleId), encodeBox(box))
        }
        boxes.value = emptyMap()
    }

    /**
     * 完整替换（仅在「替换」导入模式下、用户已确认时调用）：
     * 先原子写入备份里的全部匣子，再删除不属于备份的旧匣子，避免「先删后写」中途失败导致全空。
     */
    suspend fun replaceBoxes(boxesToImport: List<VirtualPhoneBox>) = withContext(Dispatchers.IO) {
        val keep = boxesToImport.map { fileFor(it.identityId, it.roleId) }.toSet()
        boxesToImport.forEach { box ->
            writeAtomically(fileFor(box.identityId, box.roleId), encodeBox(box))
        }
        root.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") && it !in keep }
            ?.forEach { it.delete() }
        boxes.value = emptyMap()
    }

    /**
     * 单调递增的唯一 id。
     *
     * 历史实现为「当前毫秒 + 0..999 随机」：批量写入（一次 AI 生成多条短信、批量上架、
     * 导入后连续追加）在同一毫秒内会撞号，导致删除/编辑命中错误条目、备份出现重复 id。
     * 这里改为毫秒基准 + 同毫秒内自增的水位线，保证进程内严格唯一且保持时间量级。
     */
    private val idWatermark = java.util.concurrent.atomic.AtomicLong(0L)

    private fun nextId(): Long {
        while (true) {
            val prev = idWatermark.get()
            val now = System.currentTimeMillis()
            val candidate = if (now > prev) now else prev + 1
            if (idWatermark.compareAndSet(prev, candidate)) return candidate
        }
    }

    // ---- JSON 编解码 ----

    private fun encodeBox(box: VirtualPhoneBox): String = LumaJson.encodeObject(
        "identityId" to box.identityId,
        "roleId" to box.roleId,
        "smsThreads" to box.smsThreads.map { t ->
            mapOf(
                "id" to t.id,
                "partnerRoleId" to t.partnerRoleId,
                "partnerName" to t.partnerName,
                "worldId" to t.worldId,
                "updatedAt" to t.updatedAt,
                "messages" to t.messages.map { m ->
                    mapOf(
                        "id" to m.id, "senderRoleId" to m.senderRoleId, "senderName" to m.senderName,
                        "text" to m.text, "createdAt" to m.createdAt, "isIncoming" to m.isIncoming,
                        "isManual" to m.isManual, "writtenToMemory" to m.writtenToMemory,
                    )
                },
            )
        },
        "listings" to box.listings.map { l ->
            mapOf(
                "id" to l.id, "title" to l.title, "priceText" to l.priceText,
                "condition" to l.condition, "story" to l.story, "createdAt" to l.createdAt, "isManual" to l.isManual,
            )
        },
        "memos" to box.memos.map { m ->
            mapOf(
                "id" to m.id, "title" to m.title, "body" to m.body, "category" to m.category.id,
                "updatedAt" to m.updatedAt, "isPinned" to m.isPinned, "isManual" to m.isManual,
            )
        },
        "lastSmsGeneratedAt" to box.lastSmsGeneratedAt,
        "diary" to box.diary.map { d ->
            mapOf(
                "id" to d.id, "title" to d.title, "body" to d.body, "mood" to d.mood,
                "createdAt" to d.createdAt, "isManual" to d.isManual,
            )
        },
        "heartSamples" to box.heartSamples.map { h ->
            mapOf(
                "id" to h.id, "bpm" to h.bpm, "mood" to h.mood, "note" to h.note, "recordedAt" to h.recordedAt,
            )
        },
        "agentRecords" to box.agentRecords.map { a ->
            mapOf("id" to a.id, "tool" to a.tool.id, "text" to a.text, "createdAt" to a.createdAt)
        },
        "aiExchanges" to box.aiExchanges.map { e ->
            mapOf("id" to e.id, "question" to e.question, "answer" to e.answer, "createdAt" to e.createdAt)
        },
        "wishes" to box.wishes.map { w ->
            mapOf(
                "id" to w.id, "title" to w.title, "note" to w.note, "isFulfilled" to w.isFulfilled,
                "createdAt" to w.createdAt, "fulfilledAt" to w.fulfilledAt, "isGenerated" to w.isGenerated,
            )
        },
        "atticMemories" to box.atticMemories.map { a ->
            mapOf(
                "id" to a.id, "quote" to a.quote, "note" to a.note,
                "createdAt" to a.createdAt, "isManual" to a.isManual,
            )
        },
        "installedApps" to box.installedApps,
        "lastAtticGeneratedAt" to box.lastAtticGeneratedAt,
    )

    private fun decodeBox(raw: String, identityId: Long, roleId: Long): VirtualPhoneBox {
        val o = LumaJson.decodeObject(raw)
        fun arr(key: String): List<Map<*, *>> = (o[key] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
        val threads = arr("smsThreads").map { t ->
            val messages = ((t["messages"] as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()).map { m ->
                VirtualSmsMessage(
                    id = LumaJson.long(m["id"]), senderRoleId = LumaJson.long(m["senderRoleId"]),
                    senderName = LumaJson.string(m["senderName"]), text = LumaJson.string(m["text"]),
                    createdAt = LumaJson.long(m["createdAt"]), isIncoming = m["isIncoming"] as? Boolean ?: false,
                    isManual = m["isManual"] as? Boolean, writtenToMemory = m["writtenToMemory"] as? Boolean,
                )
            }
            VirtualSmsThread(
                id = LumaJson.long(t["id"]), partnerRoleId = LumaJson.long(t["partnerRoleId"]),
                partnerName = LumaJson.string(t["partnerName"]), worldId = LumaJson.long(t["worldId"]),
                updatedAt = LumaJson.long(t["updatedAt"]), messages = messages,
            )
        }
        val listings = arr("listings").map { l ->
            VirtualListing(
                id = LumaJson.long(l["id"]), title = LumaJson.string(l["title"]),
                priceText = LumaJson.string(l["priceText"]), condition = LumaJson.string(l["condition"]),
                story = LumaJson.string(l["story"]), createdAt = LumaJson.long(l["createdAt"]),
                isManual = l["isManual"] as? Boolean,
            )
        }
        val memos = arr("memos").map { m ->
            VirtualMemo(
                id = LumaJson.long(m["id"]), title = LumaJson.string(m["title"]),
                body = LumaJson.string(m["body"]), category = VirtualMemoCategory.fromId(LumaJson.string(m["category"])),
                updatedAt = LumaJson.long(m["updatedAt"]), isPinned = m["isPinned"] as? Boolean ?: false,
                isManual = m["isManual"] as? Boolean,
            )
        }
        return VirtualPhoneBox(
            identityId = LumaJson.long(o["identityId"], identityId),
            roleId = LumaJson.long(o["roleId"], roleId),
            smsThreads = threads, listings = listings, memos = memos,
            diary = arr("diary").map { d ->
                VirtualDiaryEntry(
                    id = LumaJson.long(d["id"]), title = LumaJson.string(d["title"]),
                    body = LumaJson.string(d["body"]), mood = LumaJson.string(d["mood"]).ifBlank { "平静" },
                    createdAt = LumaJson.long(d["createdAt"]), isManual = d["isManual"] as? Boolean,
                )
            },
            heartSamples = arr("heartSamples").map { h ->
                VirtualHeartSample(
                    id = LumaJson.long(h["id"]), bpm = LumaJson.long(h["bpm"]).toInt(),
                    mood = LumaJson.string(h["mood"]), note = LumaJson.string(h["note"]),
                    recordedAt = LumaJson.long(h["recordedAt"]),
                )
            },
            agentRecords = arr("agentRecords").map { a ->
                VirtualAgentRecord(
                    id = LumaJson.long(a["id"]), tool = VirtualAgentTool.fromId(LumaJson.string(a["tool"])),
                    text = LumaJson.string(a["text"]), createdAt = LumaJson.long(a["createdAt"]),
                )
            },
            aiExchanges = arr("aiExchanges").map { e ->
                VirtualPhoneAIExchange(
                    id = LumaJson.long(e["id"]), question = LumaJson.string(e["question"]),
                    answer = LumaJson.string(e["answer"]), createdAt = LumaJson.long(e["createdAt"]),
                )
            },
            wishes = arr("wishes").map { w ->
                VirtualWishItem(
                    id = LumaJson.long(w["id"]), title = LumaJson.string(w["title"]),
                    note = LumaJson.string(w["note"]), isFulfilled = w["isFulfilled"] as? Boolean ?: false,
                    createdAt = LumaJson.long(w["createdAt"]),
                    fulfilledAt = (w["fulfilledAt"] as? Number)?.toLong(),
                    isGenerated = w["isGenerated"] as? Boolean ?: false,
                )
            },
            atticMemories = arr("atticMemories").map { a ->
                VirtualAtticMemory(
                    id = LumaJson.long(a["id"]), quote = LumaJson.string(a["quote"]),
                    note = LumaJson.string(a["note"]), createdAt = LumaJson.long(a["createdAt"]),
                    isManual = a["isManual"] as? Boolean ?: false,
                )
            },
            installedApps = (o["installedApps"] as? List<*>)?.mapNotNull { it as? String },
            lastSmsGeneratedAt = (o["lastSmsGeneratedAt"] as? Number)?.toLong(),
            lastAtticGeneratedAt = (o["lastAtticGeneratedAt"] as? Number)?.toLong(),
        )
    }
}
