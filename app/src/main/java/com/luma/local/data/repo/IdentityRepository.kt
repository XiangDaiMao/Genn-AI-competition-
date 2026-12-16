package com.luma.local.data.repo

import android.content.Context
import android.net.Uri
import com.luma.local.data.db.IdentityDao
import com.luma.local.data.db.UserIdentityEntity
import com.luma.local.data.prefs.SettingsRepository
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

class IdentityRepository(private val context: Context, private val dao: IdentityDao, private val settings: SettingsRepository) {
    private val seedLock = Mutex()
    val activeId = settings.settings.map { it.selectedIdentityId }.distinctUntilChanged()
    val identities = dao.observeAll()
    val active = combine(identities, activeId) { list, id -> list.firstOrNull { it.id == id } ?: UserIdentityEntity.DEFAULT }
    suspend fun ensureDefault() = seedLock.withLock {
        if (dao.get(1L) == null) dao.insert(UserIdentityEntity.DEFAULT)
    }
    suspend fun currentId(): Long { ensureDefault(); val id = activeId.first(); return if (dao.get(id) != null) id else 1L }
    suspend fun get(id: Long) = dao.get(id) ?: UserIdentityEntity.DEFAULT
    suspend fun switch(id: Long) { require(dao.get(id) != null); settings.setSelectedIdentity(id) }
    suspend fun save(id: Long?, name: String, bio: String, avatar: Uri?): Long {
        ensureDefault()
        require(name.trim().isNotEmpty()) { com.luma.local.util.AppLanguage.tr("请填写身份昵称", "Please enter an identity name") }
        val old = id?.let { dao.get(it) }
        val avatarPath = if (avatar != null) {
            val dir = File(context.filesDir, "identities").apply { mkdirs() }
            val file = File(dir, "${UUID.randomUUID()}.img")
            context.contentResolver.openInputStream(avatar)?.use { input -> file.outputStream().use { input.copyTo(it) } }
                ?: error(com.luma.local.util.AppLanguage.tr("无法读取头像", "Unable to read avatar"))
            file.absolutePath
        } else old?.avatarUri.orEmpty()
        val now = System.currentTimeMillis()
        val entity = UserIdentityEntity(id = old?.id ?: 0L, name = name.trim().take(32), bio = bio.trim().take(500), avatarUri = avatarPath, createdAt = old?.createdAt ?: now, updatedAt = now)
        return if (old != null) { dao.update(entity); old.id } else dao.insert(entity)
    }
}
