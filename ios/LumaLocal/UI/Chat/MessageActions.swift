import Foundation
import UIKit

/// 消息级动作的命令值。
///
/// 只描述动作与载荷，具体业务执行（写库、重新生成等）由 `ChatScreen` 处理，
/// 避免值类型直接依赖存储层。复制动作直接使用系统 `UIPasteboard`，不引入第三方库。
enum MessageAction {
    case copy(String)
    case regenerate(Conversation.ID, ChatMessage.ID)
    case delete(Conversation.ID, ChatMessage.ID)

    /// `copy` 动作携带的文本；其余动作返回 `nil`。
    var copyText: String? {
        switch self {
        case .copy(let text):
            return text
        case .regenerate, .delete:
            return nil
        }
    }

    /// 将 `copy` 动作携带的文本写入系统通用剪贴板（主线程执行）。
    @MainActor
    func writeToPasteboard() {
        guard let text = copyText else { return }
        UIPasteboard.writeMessageText(text)
    }
}

extension UIPasteboard {
    /// E2 内部复制辅助：统一在主线程写入通用剪贴板。
    @MainActor
    static func writeMessageText(_ text: String) {
        UIPasteboard.general.string = text
    }
}
