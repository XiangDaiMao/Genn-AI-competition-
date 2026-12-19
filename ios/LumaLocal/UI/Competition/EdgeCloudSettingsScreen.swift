import SwiftUI

/// 竞赛版：端云协同路由、隐私策略、智能体开关、本地推理保护、实验指标与三场景演示设置页。
struct EdgeCloudSettingsScreen: View {
    @Environment(AppLanguageStore.self) private var l10n
    @Bindable var store: ChatStore
    @State private var demoResults: [CompetitionDemoResult] = []
    @State private var exportURL: URL?
    @State private var exportError: String?
    @State private var showingShareSheet = false

    private var settings: EdgeCloudSettings { store.edgeCloudSettings }
    private var env: RouteEnvironment { store.currentRouteEnvironment() }
    private var targetStats: [TargetStats] { MetricsStats.summarize(store.experimentRecords) }
    private var armPassRates: [String: Double] { MetricsStats.passRateByArm(store.experimentRecords) }

    var body: some View {
        List {
            Section {
                Toggle(l10n.t("启用端云协同路由"), isOn: Binding(
                    get: { settings.enabled },
                    set: { update { $0.enabled = $1 }($0) }
                ))
                .accessibilityIdentifier("edge-cloud-enabled")

                if settings.enabled {
                    Picker(l10n.t("路由模式"), selection: Binding(
                        get: { settings.mode },
                        set: { update { $0.mode = $1 }($0) }
                    )) {
                        ForEach(RouteMode.allCases) { mode in
                            Text(l10n.t(mode.title)).tag(mode)
                        }
                    }
                    .accessibilityIdentifier("edge-cloud-mode")

                    Picker(l10n.t("隐私策略"), selection: Binding(
                        get: { settings.privacy },
                        set: { update { $0.privacy = $1 }($0) }
                    )) {
                        ForEach(PrivacyPolicy.allCases) { policy in
                            Text(l10n.t(policy.title)).tag(policy)
                        }
                    }
                    .accessibilityIdentifier("edge-cloud-privacy")

                    Toggle(l10n.t("云端失败自动回退本地"), isOn: Binding(
                        get: { settings.fallbackEnabled },
                        set: { update { $0.fallbackEnabled = $1 }($0) }
                    ))
                    .accessibilityIdentifier("edge-cloud-fallback")

                    Toggle(l10n.t("成本敏感（中等任务优先本地）"), isOn: Binding(
                        get: { settings.costSensitive },
                        set: { update { $0.costSensitive = $1 }($0) }
                    ))
                    .accessibilityIdentifier("edge-cloud-cost-sensitive")
                }
            } header: {
                Text(l10n.t("协同与隐私"))
            } footer: {
                Text(l10n.t(settings.enabled ? settings.privacy.summary : "关闭时沿用标准版单端路由与基础敏感检测。"))
            }

            if settings.enabled {
                Section {
                    Toggle(l10n.t("智能体工具调用（云端）"), isOn: Binding(
                        get: { settings.agentMode },
                        set: { update { $0.agentMode = $1 }($0) }
                    ))
                    .accessibilityIdentifier("edge-cloud-agent-mode")

                    Toggle(l10n.t("多智能体协作（起草→审核→修订）"), isOn: Binding(
                        get: { settings.multiAgent },
                        set: { update { $0.multiAgent = $1 }($0) }
                    ))
                    .accessibilityIdentifier("edge-cloud-multi-agent")
                } header: {
                    Text(l10n.t("智能体"))
                } footer: {
                    Text(l10n.t("支持 OpenAI 兼容协议原生工具调用（计算器、时间、会话检索）。多智能体模式每次至少 3 次云端调用，默认关闭。"))
                }

                Section {
                    Toggle(l10n.t("加载前内存预检与中断标记"), isOn: Binding(
                        get: { settings.loadGuard },
                        set: { update { $0.loadGuard = $1 }($0) }
                    ))
                    .accessibilityIdentifier("edge-cloud-load-guard")

                    Toggle(l10n.t("后台闲置 10 分钟卸载本地模型"), isOn: Binding(
                        get: { settings.idleUnload },
                        set: { update { $0.idleUnload = $1 }($0) }
                    ))
                    .accessibilityIdentifier("edge-cloud-idle-unload")
                } header: {
                    Text(l10n.t("本地推理保护"))
                }
            }

            Section(l10n.t("当前设备快照")) {
                LabeledContent(l10n.t("网络状态"), value: networkLabel(env.network))
                LabeledContent(l10n.t("可用内存"), value: "\(env.availableMemoryMb) MB")
                LabeledContent(
                    l10n.t("本地模型"),
                    value: env.localModelReady
                        ? l10n.format("已就绪（约 %lld MB）", env.localModelMb)
                        : l10n.t("未就绪")
                )
                LabeledContent(l10n.t("云端连接"), value: env.cloudReady ? l10n.t("已配置") : l10n.t("未配置"))
            }

            Section {
                Toggle(l10n.t("记录实验指标（不含对话原文）"), isOn: Binding(
                    get: { settings.metricsEnabled },
                    set: { update { $0.metricsEnabled = $1 }($0) }
                ))
                .accessibilityIdentifier("edge-cloud-metrics-enabled")

                LabeledContent(l10n.t("已记录条数"), value: "\(store.experimentRecords.count)")

                ForEach(targetStats) { stat in
                    VStack(alignment: .leading, spacing: 3) {
                        HStack {
                            Text(stat.target)
                                .font(.subheadline.weight(.semibold))
                            Spacer()
                            Text("\(stat.successCount)/\(stat.count) \(l10n.t("成功"))")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        HStack(spacing: 12) {
                            if let avgFt = stat.avgFirstTokenMs {
                                Text(l10n.format("首Token均值 %.0f ms", avgFt))
                            }
                            if let avgTps = stat.avgTokensPerSecond {
                                Text(String(format: "%.1f tok/s", avgTps))
                            }
                            Text(l10n.format("总耗时均值 %.0f ms", stat.avgTotalMs))
                        }
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 2)
                }

                if !armPassRates.isEmpty {
                    ForEach(armPassRates.keys.sorted(), id: \.self) { arm in
                        let pct = Int(((armPassRates[arm] ?? 0) * 100).rounded())
                        LabeledContent(l10n.format("分组通过率 · %@", arm), value: "\(pct)%")
                            .font(.caption)
                    }
                }

                if store.runningBenchmark {
                    HStack {
                        ProgressView()
                            .controlSize(.small)
                        if let progress = store.benchmarkProgress {
                            Text(l10n.format("对照实验进行中：%d / %d", progress.done, progress.total))
                                .font(.subheadline)
                        }
                        Spacer()
                        Button(l10n.t("停止"), role: .destructive) {
                            store.stopBenchmark()
                        }
                    }
                } else {
                    Button {
                        store.startBenchmarkExperiment()
                    } label: {
                        Label(l10n.t("运行对照实验（10 任务 × 3 分组）"), systemImage: "chart.bar.xaxis")
                    }
                    .accessibilityIdentifier("edge-cloud-run-benchmark")
                }

                Button {
                    Task {
                        do {
                            let url = try await store.exportExperimentCSVURL()
                            exportURL = url
                            showingShareSheet = true
                        } catch {
                            exportError = error.localizedDescription
                        }
                    }
                } label: {
                    Label(l10n.t("导出 CSV（30 列）"), systemImage: "square.and.arrow.up")
                }
                .disabled(store.experimentRecords.isEmpty)
                .accessibilityIdentifier("edge-cloud-export-csv")

                Button(role: .destructive) {
                    Task { await store.clearExperimentRecords() }
                } label: {
                    Label(l10n.t("清空实验记录"), systemImage: "trash")
                }
                .disabled(store.experimentRecords.isEmpty)
                .accessibilityIdentifier("edge-cloud-clear-metrics")
            } header: {
                Text(l10n.t("实验与评测"))
            } footer: {
                Text(l10n.t("指标仅记录耗时、吞吐、脱敏计数与路由原因，保存为 metrics.jsonl，不含任何对话原文。"))
            }

            Section {
                Button {
                    demoResults = CompetitionDemo.run()
                } label: {
                    Label(l10n.t("运行三场景演示"), systemImage: "play.circle")
                }
                .accessibilityIdentifier("edge-cloud-run-demo")

                ForEach(demoResults) { result in
                    demoRow(result)
                }
            } header: {
                Text(l10n.t("三场景演示"))
            } footer: {
                Text(l10n.t("使用同一套 EdgeCloudRouter.decide 计算三条合成路径，不发起云端请求、不加载权重、不保存文本。"))
            }
        }
        .listStyle(.insetGrouped)
        .lumaListBackdrop()
        .navigationTitle(l10n.t("端云协同与隐私"))
        .navigationBarTitleDisplayMode(.inline)
        .task { await store.refreshExperimentRecords() }
        .sheet(isPresented: $showingShareSheet) {
            if let exportURL {
                ActivityShareSheet(items: [exportURL])
            }
        }
        .alert(
            l10n.t("导出失败"),
            isPresented: Binding(
                get: { exportError != nil },
                set: { if !$0 { exportError = nil } }
            )
        ) {
            Button(l10n.t("确定"), role: .cancel) { exportError = nil }
        } message: {
            Text(exportError ?? "")
        }
    }

    private func update<T>(_ mutate: @escaping (inout EdgeCloudSettings, T) -> Void) -> (T) -> Void {
        { value in
            var next = store.edgeCloudSettings
            mutate(&next, value)
            _ = store.setEdgeCloudSettings(next)
        }
    }

    private func networkLabel(_ quality: NetworkQuality) -> String {
        switch quality {
        case .good: l10n.t("良好")
        case .poor: l10n.t("较弱（受限）")
        case .offline: l10n.t("离线")
        case .unknown: l10n.t("检测中")
        }
    }

    private func targetColor(_ target: RouteTarget) -> Color {
        switch target {
        case .local: .green
        case .cloud: .blue
        case .blocked: .orange
        }
    }

    @ViewBuilder
    private func demoRow(_ result: CompetitionDemoResult) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(l10n.t(result.scenario.title))
                    .font(.subheadline.weight(.semibold))
                Spacer()
                Text(l10n.t(result.decision.target.title))
                    .font(.caption.weight(.semibold))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 2)
                    .background(targetColor(result.decision.target).opacity(0.16), in: Capsule())
                    .foregroundStyle(targetColor(result.decision.target))
            }
            Text(l10n.t(result.scenario.subtitle))
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(l10n.t("原因：") + result.decision.reasons.map { l10n.t($0.title) }.joined(separator: l10n.resolved == .en ? ", " : "、"))
                .font(.caption2)
                .foregroundStyle(.secondary)
            HStack(spacing: 12) {
                Text(l10n.format("敏感项：%d", result.sensitiveFound))
                Text(l10n.t(result.cloudEgress ? "会出云" : "不出云"))
            }
            .font(.caption2)
            .foregroundStyle(.secondary)
        }
        .padding(.vertical, 2)
    }
}

/// 点击聊天顶栏「路由凭证」胶囊后展示的详情页（仅含枚举与计数，不含原文与映射）。
struct RouteEvidenceSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(AppLanguageStore.self) private var l10n
    let evidence: RouteEvidence

    var body: some View {
        NavigationStack {
            List {
                Section(l10n.t("决策结果")) {
                    LabeledContent(l10n.t("计划路线"), value: l10n.t(evidence.planned.title))
                    LabeledContent(l10n.t("实际执行"), value: l10n.t(evidence.actual.title))
                    LabeledContent(
                        l10n.t("原因"),
                        value: evidence.plannedReasons.map { l10n.t($0.title) }.joined(separator: l10n.resolved == .en ? ", " : "、")
                    )
                }
                Section(l10n.t("隐私与回退")) {
                    LabeledContent(l10n.t("是否发起云端请求"), value: l10n.t(evidence.cloudRequested ? "是" : "否"))
                    LabeledContent(l10n.t("出云字符数"), value: "\(evidence.cloudCharsSent)")
                    LabeledContent(l10n.t("检出敏感项"), value: "\(evidence.sensitiveFound)")
                    LabeledContent(l10n.t("已脱敏替换"), value: "\(evidence.sensitiveRedacted)")
                    LabeledContent(l10n.t("云端失败回退本地"), value: l10n.t(evidence.fallbackUsed ? "是" : "否"))
                }
            }
            .navigationTitle(l10n.t("本次路由凭证"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(l10n.t("完成")) { dismiss() }
                }
            }
        }
    }
}

private struct ActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
