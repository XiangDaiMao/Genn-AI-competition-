package com.luma.local.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.luma.local.ui.models.ModelsSection
import com.luma.local.ui.settings.SettingsSection

/**
 * 顶层平级导航栏目的地（Google Material 3 Navigation Bar 规范）。
 *
 * 固定起始页为 [Messages]：
 * - 在任意非起始顶层页按系统返回键，先回到 [Messages]；
 * - 再次点击当前已选中的顶层页，触发回顶/重置子状态，绝不反向切换至其它 Tab。
 */
enum class HomeTab(val index: Int) {
    Messages(0),
    Roles(1),
    Moments(2),
    Me(3),
    ;

    /** 该 Tab 在当前版本是否显示入口（竞赛版隐藏朋友圈，底层页面与路由保留）。 */
    val visible: Boolean
        get() = this != Moments || com.luma.local.domain.Edition.momentsEnabled

    /**
     * 该 Tab 在 Dock 中的实际位置。隐藏某个 Tab 后，其余 Tab 的位置依次前移，
     * 保证 Dock 下标连续（LiquidDock 依赖连续下标定位选中胶囊）。
     */
    val dockIndex: Int
        get() = entries.filter { it.visible }.indexOf(this)

    companion object {
        fun fromIndex(index: Int): HomeTab =
            entries.filter { it.visible }.firstOrNull { it.dockIndex == index } ?: Messages
    }
}

/**
 * 全站类型安全导航目的地。
 *
 * - 顶层页：[Home]（承载 4 个平级 Tab 与悬浮液态玻璃底部导航栏）。
 * - 二级/详情页：全部独立压栈、带标准顶部返回箭头，隐藏底部导航栏，并统一支持 Android 预测性返回手势。
 */
sealed interface LumaDestination {
    val depth: Int

    data object Home : LumaDestination {
        override val depth: Int = 0
    }

    data object Chat : LumaDestination {
        override val depth: Int = 1
    }

    data class Settings(val section: SettingsSection = SettingsSection.Overview) : LumaDestination {
        override val depth: Int = if (section == SettingsSection.Overview) 1 else 2
    }

    data object ModelHub : LumaDestination {
        override val depth: Int = 1
    }

    data class Models(val section: ModelsSection = ModelsSection.Manage) : LumaDestination {
        override val depth: Int = 2
    }

    data class ModelDetail(val modelId: Long) : LumaDestination {
        override val depth: Int = 3
    }

    data object RolesStandalone : LumaDestination {
        override val depth: Int = 1
    }

    data class RoleEdit(
        val roleId: Long = -1L,
        val session: Int = 0,
        val returnToRolePicker: Boolean = false,
    ) : LumaDestination {
        override val depth: Int = 2
    }

    data class RoleChatSettings(
        val roleId: Long,
        val conversationId: Long = 0L,
    ) : LumaDestination {
        override val depth: Int = 2
    }

    data object PromptEditor : LumaDestination {
        override val depth: Int = 2
    }

    data class MomentGenerate(val momentId: Long? = null) : LumaDestination {
        override val depth: Int = 1
    }

    data object MomentPromptEditor : LumaDestination {
        override val depth: Int = 2
    }

    data object Membership : LumaDestination {
        override val depth: Int = 1
    }

    data class CloudEdit(val connectionId: String) : LumaDestination {
        override val depth: Int = 3
    }

    data object Identities : LumaDestination {
        override val depth: Int = 1
    }

    data object Worlds : LumaDestination {
        override val depth: Int = 1
    }

    data object WorldQrImport : LumaDestination {
        override val depth: Int = 2
    }

    data object ChatMigration : LumaDestination {
        override val depth: Int = 1
    }

    data object Memory : LumaDestination {
        override val depth: Int = 1
    }

    data object Whispers : LumaDestination {
        override val depth: Int = 2
    }

    data object Divination : LumaDestination {
        override val depth: Int = 1
    }

    data object GroupChat : LumaDestination {
        override val depth: Int = 1
    }

    data class VirtualPhone(val roleId: Long) : LumaDestination {
        override val depth: Int = 3
    }

    data object IncomingCallSettings : LumaDestination {
        override val depth: Int = 1
    }

    companion object {
        fun encode(dest: LumaDestination): String = when (dest) {
            Home -> "Home"
            Chat -> "Chat"
            is Settings -> "Settings:${dest.section.name}"
            ModelHub -> "ModelHub"
            is Models -> "Models:${dest.section.name}"
            is ModelDetail -> "ModelDetail:${dest.modelId}"
            RolesStandalone -> "RolesStandalone"
            is RoleEdit -> "RoleEdit:${dest.roleId}:${dest.session}:${dest.returnToRolePicker}"
            is RoleChatSettings -> "RoleChatSettings:${dest.roleId}:${dest.conversationId}"
            PromptEditor -> "PromptEditor"
            is MomentGenerate -> "MomentGenerate:${dest.momentId ?: ""}"
            MomentPromptEditor -> "MomentPromptEditor"
            Membership -> "Membership"
            is CloudEdit -> "CloudEdit:${dest.connectionId}"
            Identities -> "Identities"
            Worlds -> "Worlds"
            WorldQrImport -> "WorldQrImport"
            ChatMigration -> "ChatMigration"
            Memory -> "Memory"
            Whispers -> "Whispers"
            Divination -> "Divination"
            GroupChat -> "GroupChat"
            is VirtualPhone -> "VirtualPhone:${dest.roleId}"
            IncomingCallSettings -> "IncomingCallSettings"
        }

        fun decode(raw: String): LumaDestination {
            val parts = raw.split(":")
            return when (parts.firstOrNull()) {
                "Home" -> Home
                "Chat" -> Chat
                "Settings" -> Settings(
                    runCatching { SettingsSection.valueOf(parts.getOrElse(1) { "" }) }
                        .getOrDefault(SettingsSection.Overview),
                )
                "ModelHub" -> ModelHub
                "Models" -> Models(
                    runCatching { ModelsSection.valueOf(parts.getOrElse(1) { "" }) }
                        .getOrDefault(ModelsSection.Manage),
                )
                "ModelDetail" -> ModelDetail(parts.getOrNull(1)?.toLongOrNull() ?: -1L)
                "RolesStandalone" -> RolesStandalone
                "RoleEdit" -> RoleEdit(
                    roleId = parts.getOrNull(1)?.toLongOrNull() ?: -1L,
                    session = parts.getOrNull(2)?.toIntOrNull() ?: 0,
                    returnToRolePicker = parts.getOrNull(3)?.toBooleanStrictOrNull() ?: false,
                )
                "RoleChatSettings" -> RoleChatSettings(
                    roleId = parts.getOrNull(1)?.toLongOrNull() ?: -1L,
                    conversationId = parts.getOrNull(2)?.toLongOrNull() ?: 0L,
                )
                "PromptEditor" -> PromptEditor
                "MomentGenerate" -> MomentGenerate(parts.getOrNull(1)?.toLongOrNull())
                "MomentPromptEditor" -> MomentPromptEditor
                "Membership" -> Membership
                "CloudEdit" -> CloudEdit(raw.removePrefix("CloudEdit:"))
                "Identities" -> Identities
                "Worlds" -> Worlds
                "WorldQrImport" -> WorldQrImport
                "ChatMigration" -> ChatMigration
                "Memory" -> Memory
                "Whispers" -> Whispers
                "Divination" -> Divination
                "GroupChat" -> GroupChat
                "VirtualPhone" -> VirtualPhone(parts.getOrNull(1)?.toLongOrNull() ?: -1L)
                "IncomingCallSettings" -> IncomingCallSettings
                else -> Home
            }
        }
    }
}

/** 方向标记：用于驱动符合 Material 3 Shared-Axis X 规范的前进 / 后退转场。 */
enum class NavDirection { Forward, Backward, Replace }

/**
 * 统一 LIFO 后退栈导航控制器。
 *
 * 严格遵循 Android 官方导航原则：
 * 1. 固定起始页（`Home` / `HomeTab.Messages`）；
 * 2. 栈内压入/弹出保持真实来源链，返回键永不迷路；
 * 3. 顶层 Tab 切换平级无栈膨胀，非起始 Tab 返回先回到起始 Tab。
 */
@Stable
class LumaNavigator(
    initialTab: HomeTab = HomeTab.Messages,
    initialStack: List<LumaDestination> = listOf(LumaDestination.Home),
) {
    var activeTab by mutableStateOf(initialTab)
        private set

    var lastDirection by mutableStateOf(NavDirection.Forward)
        private set

    var tabReselectSeq by mutableIntStateOf(0)
        private set

    val backStack = mutableStateListOf<LumaDestination>().apply {
        if (initialStack.isEmpty() || initialStack.first() != LumaDestination.Home) {
            add(LumaDestination.Home)
        }
        initialStack.forEach { dest ->
            if (isEmpty() || last() != dest) add(dest)
        }
    }

    val current: LumaDestination get() = backStack.last()
    val previous: LumaDestination? get() = backStack.getOrNull(backStack.lastIndex - 1)
    val canPop: Boolean get() = backStack.size > 1
    val isAtRootHome: Boolean get() = backStack.size == 1 && current == LumaDestination.Home

    /** 是否应拦截系统返回：存在二级栈页，或当前位于非起始顶层 Tab。 */
    val shouldHandleSystemBack: Boolean
        get() = canPop || activeTab != HomeTab.Messages

    fun push(destination: LumaDestination) {
        if (destination == LumaDestination.Home) {
            popToHome()
            return
        }
        if (backStack.lastOrNull() == destination) return
        lastDirection = NavDirection.Forward
        backStack.add(destination)
    }

    fun pop(): Boolean {
        if (backStack.size > 1) {
            lastDirection = NavDirection.Backward
            backStack.removeAt(backStack.lastIndex)
            return true
        }
        if (activeTab != HomeTab.Messages) {
            lastDirection = NavDirection.Backward
            activeTab = HomeTab.Messages
            return true
        }
        return false
    }

    fun popToHome(tab: HomeTab? = null) {
        if (backStack.size > 1) {
            lastDirection = NavDirection.Backward
            while (backStack.size > 1) {
                backStack.removeAt(backStack.lastIndex)
            }
        }
        if (tab != null) {
            if (activeTab == tab) {
                tabReselectSeq++
            } else {
                activeTab = tab
            }
        }
    }

    fun selectTab(tab: HomeTab) {
        if (backStack.size > 1) {
            lastDirection = NavDirection.Backward
            while (backStack.size > 1) {
                backStack.removeAt(backStack.lastIndex)
            }
        }
        if (activeTab == tab) {
            tabReselectSeq++
        } else {
            lastDirection = NavDirection.Replace
            activeTab = tab
        }
    }

    companion object {
        val Saver: Saver<LumaNavigator, Any> = listSaver(
            save = { nav ->
                listOf(nav.activeTab.name) + nav.backStack.map(LumaDestination::encode)
            },
            restore = { saved ->
                val tab = runCatching { HomeTab.valueOf(saved.firstOrNull().orEmpty()) }
                    .getOrDefault(HomeTab.Messages)
                val stack = saved.drop(1).map(LumaDestination::decode)
                LumaNavigator(initialTab = tab, initialStack = stack)
            },
        )
    }
}

@Composable
fun rememberLumaNavigator(): LumaNavigator =
    rememberSaveable(saver = LumaNavigator.Saver) { LumaNavigator() }
