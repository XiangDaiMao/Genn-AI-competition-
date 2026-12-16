package com.luma.local.data.repo

import com.luma.local.data.db.VoiceConfigDao
import com.luma.local.data.db.VoiceConfigEntity
import kotlinx.coroutines.flow.Flow

/**
 * 语音配置仓库：优先返回角色自己的配置，其次回退到全局默认（roleId = 0），最后给一套内置默认值。
 */
class VoiceConfigRepository(private val dao: VoiceConfigDao) {

    fun observe(roleId: Long): Flow<VoiceConfigEntity?> = dao.observe(roleId)

    /** 生效配置：角色级 → 全局级 → 内置默认。 */
    suspend fun effective(roleId: Long): VoiceConfigEntity =
        dao.get(roleId) ?: dao.get(0L) ?: VoiceConfigEntity(roleId = roleId)

    suspend fun save(config: VoiceConfigEntity) {
        dao.upsert(config.copy(updatedAt = System.currentTimeMillis()))
    }
}
