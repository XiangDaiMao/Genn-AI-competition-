import SwiftUI
import Foundation

/// 在线下载页。
///
/// 从原 `LumaLocalApp.swift` 的 `private struct ModelDownloadsScreen` 原样搬出
/// （private → internal，补显式 `init(store:)`），逐字保留
/// `.accessibilityIdentifier("download-progress")` 与百分比 `accessibilityValue`、
/// `catalog-model-\(model.id)`、「取消下载」、「下载」/「使用已下载模型」、
/// 「在线下载」navigationTitle 与 `.modifier(StoreError(store:))`。
struct ModelDownloadsScreen: View {
    let store: ChatStore
    @Environment(AppLanguageStore.self) private var l10n
    @AppStorage("lumaModelDownloadSource") private var preferredSource = ModelDownloadSource.huggingFace

    init(store: ChatStore) {
        self.store = store
    }

    var body: some View {
        List {
            Section(l10n.t("下载源")) {
                Picker(l10n.t("优先下载源"), selection: $preferredSource) {
                    ForEach(ModelDownloadSource.allCases) { source in
                        Text(source.title).tag(source)
                    }
                }
            }
            Section {
                ForEach(CatalogModel.entries) { model in
                    VStack(alignment: .leading, spacing: 8) {
                        Text(model.name).font(.headline)
                        Text(model.summary)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Text(ByteCountFormatter.string(fromByteCount: model.byteCount, countStyle: .file))
                            .font(.caption)
                            .foregroundStyle(.secondary)

                        if let download = store.downloadState, download.model.id == model.id {
                            if download.cancelling || download.verifying || download.pausing {
                                ProgressView(download.cancelling ? l10n.t("正在取消…") : (download.pausing ? l10n.t("正在暂停…") : l10n.t("正在校验…")))
                            } else {
                                ProgressView(
                                    value: Double(min(download.received, model.byteCount)),
                                    total: Double(model.byteCount)
                                ) {
                                    Text(download.paused ? l10n.t("已暂停") : l10n.t("正在下载"))
                                } currentValueLabel: {
                                    Text(ByteCountFormatter.string(fromByteCount: download.received, countStyle: .file))
                                }
                                .accessibilityIdentifier("download-progress")
                                .accessibilityValue(
                                    Text("\(Int(Double(min(download.received, model.byteCount)) / Double(model.byteCount) * 100))%")
                                )
                            }
                            if download.paused {
                                Button(l10n.t("继续下载")) { store.resumeDownload() }
                            } else if !download.cancelling && !download.verifying && !download.pausing {
                                Button(l10n.t("暂停下载")) { store.pauseDownload() }
                            }
                            if let source = download.source {
                                Text(source.title).font(.caption).foregroundStyle(.secondary)
                            }
                            Button(l10n.t("取消下载"), role: .cancel) { store.cancelDownload() }
                                .disabled(download.cancelling)
                        } else {
                            let installed = store.localModels.contains { $0.catalogID == model.id }
                            let label = installed ? l10n.t("使用已下载模型") : (store.savedDownloadBytes(for: model) > 0 ? l10n.t("继续下载") : l10n.t("下载"))
                            Button(label) { store.download(model, preferredSource: preferredSource) }
                                .accessibilityIdentifier("catalog-model-\(model.id)")
                                .disabled(store.downloadState != nil || store.importingModel || store.generatingFor != nil)
                        }
                    }
                    .buttonStyle(.borderless)
                    .padding(.vertical, 4)
                }
            } header: {
                Text(l10n.t("GGUF 与 LiteRT-LM"))
            } footer: {
                Text(l10n.t("下载后会校验文件，并在本机运行。"))
            }
        }
        .navigationTitle(l10n.t("在线下载"))
        .modifier(StoreError(store: store))
    }
}
