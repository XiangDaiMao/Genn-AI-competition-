import SwiftUI

/// 连接测试结果视图：自带测试按钮、进行中进度与结果文案。
///
/// 只读取 `ConnectionTestResult.message`，不 switch 枚举 case，
/// 因此与 `.success(String)` / `.failure(String)` 的实际落盘定义兼容。
/// `connection-test-result` 是全局唯一落点（列表页的结果文本已改名为
/// `connection-test-result-summary`），避免 XCUI 命中多个元素。
struct ConnectionTestView: View {
    let result: ConnectionTestResult?
    let isTesting: Bool
    var onTest: @MainActor () -> Void

    init(result: ConnectionTestResult?, isTesting: Bool,
         onTest: @escaping @MainActor () -> Void = {}) {
        self.result = result
        self.isTesting = isTesting
        self.onTest = onTest
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                Button {
                    onTest()
                } label: {
                    Label("测试连接", systemImage: "network")
                }
                .accessibilityIdentifier("test-connection")
                .buttonStyle(.borderless)
                .disabled(isTesting)
                if isTesting {
                    ProgressView()
                        .accessibilityLabel("正在测试连接")
                }
            }
            Text(result?.message ?? "尚未测试连接")
                .font(.caption)
                .foregroundStyle(.secondary)
                .accessibilityIdentifier("connection-test-result")
                .accessibilityValue(Text(result?.message ?? ""))
        }
    }
}
