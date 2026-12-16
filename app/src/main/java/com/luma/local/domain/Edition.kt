package com.luma.local.domain

import com.luma.local.BuildConfig

/**
 * 版本（edition）开关。
 *
 * - `standard`：原版，恋爱陪伴定位；
 * - `competition`：挑战杯竞赛版，定位为「面向移动终端的隐私保护型端云协同多模型智能体平台」。
 *
 * 竞赛版只隐藏非核心功能的**入口**（朋友圈、虚拟手机、悄悄话、占卜、AI 主动来电、群聊、世界观、会员），
 * 对应的底层代码、数据表与路由全部保留，不做删除；原版行为与界面保持不变。
 * 入口处一律读取本对象的开关，不要在各页面里散落 `BuildConfig` 判断。
 */
object Edition {

    /** 是否为挑战杯竞赛版。由 Gradle 产品风味注入。 */
    val competition: Boolean = BuildConfig.COMPETITION_EDITION

    /** 恋爱陪伴类功能的入口是否显示（原版显示，竞赛版隐藏）。 */
    val companionFeatures: Boolean get() = !competition

    /** 朋友圈：首页 Dock 第三个 Tab 及其二级页入口。 */
    val momentsEnabled: Boolean get() = companionFeatures

    /** 角色虚拟手机（「TA 的手机」）。 */
    val virtualPhoneEnabled: Boolean get() = companionFeatures

    /** 悄悄话。 */
    val whispersEnabled: Boolean get() = companionFeatures

    /** 首页占卜入口。 */
    val divinationEnabled: Boolean get() = companionFeatures

    /** 多角色 AI 群聊。 */
    val groupChatEnabled: Boolean get() = companionFeatures

    /** 世界观（含二维码导入）。长期记忆不受此开关影响，两版均保留。 */
    val storyWorldsEnabled: Boolean get() = companionFeatures

    /** AI 主动来电 / 定时来电。 */
    val incomingCallsEnabled: Boolean get() = companionFeatures

    /** 会员中心入口。 */
    val membershipEnabled: Boolean get() = companionFeatures

    /** 竞赛版专属：端云协同 / 隐私保护 / 智能体 / 实验记录等设置项。 */
    val competitionTools: Boolean get() = competition

    /** 内置默认助手的显示名（无自定义角色的会话、首页角色筛选、语音通话问候语）。 */
    val assistantName: String get() = if (competition) "Genn AI" else "Luma"
}
