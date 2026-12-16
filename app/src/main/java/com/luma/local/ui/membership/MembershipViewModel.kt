package com.luma.local.ui.membership

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luma.local.di.AppContainer
import com.luma.local.domain.LumaSettings
import com.luma.local.domain.MembershipLevel
import com.luma.local.domain.RedeemResult
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 会员中心 ViewModel：复用 `SettingsRepository.settings` 数据流，
 * 兑换码与模拟切换都落到 DataStore 的 `membership_level_v1` 键。
 */
class MembershipViewModel(container: AppContainer) : ViewModel() {

    private val repo = container.settingsRepository

    val settings: StateFlow<LumaSettings> = repo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LumaSettings())

    /** 兑换码激活；结果三态由 UI 分别呈现（US4 文案可区分）。 */
    suspend fun redeem(code: String): RedeemResult = repo.redeemCode(code)

    /** 模拟等级切换（调试入口），即时生效、无需重启。 */
    fun setDebugLevel(level: MembershipLevel) {
        viewModelScope.launch { repo.setMembershipLevel(level) }
    }

    /** 会员中心朋友圈卡上的自动生成开关。 */
    fun setMomentAutoGenerate(enabled: Boolean) {
        viewModelScope.launch { repo.setMomentAutoGenerate(enabled) }
    }
}
