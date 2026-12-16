package com.luma.local.ui.roles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.data.db.ModelEntity
import com.luma.local.di.AppContainer
import com.luma.local.domain.Role
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 角色列表：本地角色增删、复制与 JSON 导入导出。 */
class RolesViewModel(private val container: AppContainer) : ViewModel() {

    private val roleRepo = container.roleRepository

    val roles: StateFlow<List<Role>> = roleRepo.observeRoles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val models: StateFlow<List<ModelEntity>> = container.modelRepository.models
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun delete(roleId: Long) {
        viewModelScope.launch { roleRepo.delete(roleId) }
    }

    fun duplicate(roleId: Long) {
        viewModelScope.launch { roleRepo.duplicate(roleId) }
    }

    suspend fun exportText(roleId: Long): String = roleRepo.exportJson(listOf(roleId))

    suspend fun exportAllText(): String = roleRepo.exportJson(emptyList())

    suspend fun importText(text: String): Int = roleRepo.importJson(text)
}
