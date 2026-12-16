package com.luma.local.domain

/**
 * 竞赛版「三场景演示」的内置合成示例。
 *
 * 纯 Kotlin、无 Android 依赖：用同一个 [EdgeCloudRouter.decide] 跑三条演示路线，
 * 不发起真实云端请求、不加载模型权重。演示结果不写入实验统计或 CSV。
 */
data class DemoScenario(
    val id: String,
    val titleZh: String,
    val titleEn: String,
    val subtitleZh: String,
    val subtitleEn: String,
    val task: TaskProfile,
    val env: RouteEnvironment,
    val mode: RouteMode,
    val policy: PrivacyPolicy,
    /** 仅用于演示敏感识别，不会被保存或外发。 */
    val privacyText: String,
) {
    val title: String get() = com.luma.local.util.AppLanguage.tr(titleZh, titleEn)
    val subtitle: String get() = com.luma.local.util.AppLanguage.tr(subtitleZh, subtitleEn)
    val scan: PrivacyScan get() = PrivacyGuard.scan(privacyText)
    val decision: RouteDecision get() = EdgeCloudRouter.decide(task, env, mode, policy, scan)
}

data class DemoScenarioResult(
    val scenario: DemoScenario,
    val decision: RouteDecision,
    val sensitiveFound: Int,
    /** 该演示下是否会发起云端请求；BLOCKED 与 LOCAL 均为 false。 */
    val cloudEgress: Boolean,
)

object CompetitionDemo {

    val scenarios: List<DemoScenario> = listOf(
        DemoScenario(
            id = "offline-local",
            titleZh = "离线本地",
            titleEn = "Offline → on-device",
            subtitleZh = "网络离线，本地模型已就绪",
            subtitleEn = "Network offline, local model ready",
            task = TaskProfile("今天天气怎么样，给我一个简短的出行建议。"),
            env = RouteEnvironment(
                network = NetworkQuality.OFFLINE,
                availableMemoryMb = 6_000,
                localModelMb = 500,
                localModelReady = true,
                cloudReady = true,
            ),
            mode = RouteMode.AUTO,
            policy = PrivacyPolicy.LOCAL_FIRST,
            privacyText = "今天天气怎么样，给我一个简短的出行建议。",
        ),
        DemoScenario(
            id = "cloud-online",
            titleZh = "普通联网云端",
            titleEn = "Online → cloud",
            subtitleZh = "网络良好，本地模型未就绪",
            subtitleEn = "Network good, local model not ready",
            task = TaskProfile("帮我写一段 300 字的产品发布公告。"),
            env = RouteEnvironment(
                network = NetworkQuality.GOOD,
                availableMemoryMb = 6_000,
                localModelMb = 0,
                localModelReady = false,
                cloudReady = true,
            ),
            mode = RouteMode.AUTO,
            policy = PrivacyPolicy.LOCAL_FIRST,
            privacyText = "帮我写一段 300 字的产品发布公告。",
        ),
        DemoScenario(
            id = "blocked-sensitive-offline",
            titleZh = "敏感离线拦截",
            titleEn = "Sensitive + offline → blocked",
            subtitleZh = "含手机号、网络离线、本地模型未就绪",
            subtitleEn = "Phone number, offline, local model not ready",
            task = TaskProfile("帮我给 13800138000 发一条提醒短信。"),
            env = RouteEnvironment(
                network = NetworkQuality.OFFLINE,
                availableMemoryMb = 6_000,
                localModelMb = 0,
                localModelReady = false,
                cloudReady = true,
            ),
            mode = RouteMode.AUTO,
            policy = PrivacyPolicy.LOCAL_FIRST,
            privacyText = "帮我给 13800138000 发一条提醒短信。",
        ),
    )

    /** 同步计算三条演示路线；结果仅供展示，不产生副作用。 */
    fun run(): List<DemoScenarioResult> = scenarios.map { scenario ->
        val decision = scenario.decision
        DemoScenarioResult(
            scenario = scenario,
            decision = decision,
            sensitiveFound = scenario.scan.matches.size,
            cloudEgress = decision.useCloud,
        )
    }
}
