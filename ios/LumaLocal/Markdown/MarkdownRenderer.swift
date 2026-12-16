import Foundation

/// A single parsed Markdown block.
///
/// The value type is intentionally `Sendable` and `Equatable` so that parsing can
/// be performed off the main actor and the result can be diffed by SwiftUI.
/// Paragraph blocks contain plain text and MUST be rendered with SwiftUI `Text`;
/// the existing XCUITest suite asserts on `app.staticTexts[greeting]`.
struct MarkdownBlock: Identifiable, Sendable, Equatable {
    /// The kind of content carried by this block.
    enum Kind: Sendable, Equatable {
        case paragraph(String)
        case heading(Int, String)
        case code(language: String?, code: String)
        case thinking(String)
        case list([String])
    }

    let id: UUID
    let kind: Kind
}

/// Stateless Markdown block parser used by the chat message views.
///
/// The parser is deliberately tolerant of partially generated output: an
/// unclosed code fence or an unclosed thinking tag still produces a block
/// containing all remaining text, so streaming replies never drop content.
enum MarkdownRenderer {

    /// Opening/closing tag pairs recognised as "thinking" sections.
    private static let thinkingPairs: [(open: String, close: String)] = [
        ("<think>", "</think>"),
        ("<thinking>", "</thinking>"),
        ("【思考】", "【/思考】")
    ]

    /// A matched thinking opening tag within a single line.
    private struct ThinkingMarker {
        let close: String
        let contentStart: String.Index
    }

    /// Splits raw text into an ordered list of Markdown blocks.
    /// - Parameter text: Raw Markdown, possibly incomplete (streaming output).
    /// - Returns: Blocks in the same order as they appear in `text`.
    static func parse(_ text: String) -> [MarkdownBlock] {
        let normalized = text
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
        var lines = normalized
            .split(separator: "\n", omittingEmptySubsequences: false)
            .map(String.init)

        var blocks: [MarkdownBlock] = []
        var paragraph: [String] = []
        var index = 0

        func flushParagraph() {
            let value = paragraph
                .joined(separator: "\n")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if !value.isEmpty {
                blocks.append(MarkdownBlock(id: UUID(), kind: .paragraph(value)))
            }
            paragraph.removeAll(keepingCapacity: true)
        }

        /// Returns `(level, title)` for `# `, `## ` and `### ` headings.
        func headingLevel(_ line: String) -> (Int, String)? {
            var level = 0
            for character in line {
                if character == "#" {
                    level += 1
                } else {
                    break
                }
            }
            guard (1...3).contains(level) else { return nil }
            let rest = line.dropFirst(level)
            guard rest.isEmpty || rest.first == " " else { return nil }
            return (level, String(rest).trimmingCharacters(in: .whitespaces))
        }

        /// Returns the item body for `- `, `* ` and `1. ` style list lines.
        func listItem(_ line: String) -> String? {
            if line.hasPrefix("- ") || line.hasPrefix("* ") {
                return String(line.dropFirst(2))
            }
            var digits = 0
            for character in line {
                if character.isNumber {
                    digits += 1
                } else {
                    break
                }
            }
            guard digits > 0 else { return nil }
            let dotIndex = line.index(line.startIndex, offsetBy: digits)
            guard dotIndex < line.endIndex, line[dotIndex] == "." else { return nil }
            let afterDot = line.index(after: dotIndex)
            guard afterDot < line.endIndex, line[afterDot] == " " else { return nil }
            return String(line[line.index(after: afterDot)...])
        }

        while index < lines.count {
            let raw = lines[index]
            let line = raw.trimmingCharacters(in: .whitespacesAndNewlines)

            // 1. Fenced code block. An unclosed fence consumes the remaining
            //    lines and is still emitted as a partial `.code` block.
            if line.hasPrefix("```") {
                flushParagraph()
                let languageRaw = String(line.dropFirst(3))
                    .trimmingCharacters(in: .whitespaces)
                let language: String? = languageRaw.isEmpty ? nil : languageRaw
                var codeLines: [String] = []
                index += 1
                while index < lines.count {
                    let candidate = lines[index]
                    if candidate.trimmingCharacters(in: .whitespacesAndNewlines)
                        .hasPrefix("```") {
                        index += 1
                        break
                    }
                    codeLines.append(candidate)
                    index += 1
                }
                blocks.append(MarkdownBlock(
                    id: UUID(),
                    kind: .code(language: language, code: codeLines.joined(separator: "\n"))
                ))
                continue
            }

            // 2. Thinking section (single-line, multi-line and unterminated).
            if let marker = thinkingMarker(in: line) {
                flushParagraph()
                let content = String(line[marker.contentStart...])

                if let closeRange = content.range(of: marker.close) {
                    let inside = String(content[..<closeRange.lowerBound])
                    let rest = String(content[closeRange.upperBound...])
                    blocks.append(MarkdownBlock(
                        id: UUID(),
                        kind: .thinking(inside.trimmingCharacters(in: .whitespacesAndNewlines))
                    ))
                    if !rest.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        lines[index] = rest
                        continue
                    }
                    index += 1
                    continue
                }

                var collected: [String] = [content]
                index += 1
                var trailingText: String? = nil
                while index < lines.count {
                    let candidate = lines[index]
                    if let closeRange = candidate.range(of: marker.close) {
                        collected.append(String(candidate[..<closeRange.lowerBound]))
                        let rest = String(candidate[closeRange.upperBound...])
                        if !rest.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                            trailingText = rest
                        }
                        break
                    }
                    collected.append(candidate)
                    index += 1
                }

                let inside = collected
                    .joined(separator: "\n")
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                blocks.append(MarkdownBlock(id: UUID(), kind: .thinking(inside)))

                if let trailingText {
                    lines[index] = trailingText
                } else {
                    index += 1
                }
                continue
            }

            // 3. Blank line separates paragraphs.
            if line.isEmpty {
                flushParagraph()
                index += 1
                continue
            }

            // 4. ATX heading (`#`, `##`, `###`).
            if let (level, title) = headingLevel(line) {
                flushParagraph()
                blocks.append(MarkdownBlock(id: UUID(), kind: .heading(level, title)))
                index += 1
                continue
            }

            // 5. Consecutive list lines are merged into one `.list` block.
            if listItem(line) != nil {
                flushParagraph()
                var items: [String] = []
                while index < lines.count {
                    let candidate = lines[index]
                        .trimmingCharacters(in: .whitespacesAndNewlines)
                    guard let item = listItem(candidate) else { break }
                    items.append(item)
                    index += 1
                }
                blocks.append(MarkdownBlock(id: UUID(), kind: .list(items)))
                continue
            }

            // 6. Everything else accumulates into a paragraph.
            paragraph.append(raw)
            index += 1
        }

        flushParagraph()
        return blocks
    }

    /// Builds an attributed string for inline `**bold**`, `*italic*` and
    /// `` `inline code` `` markers. Unmatched markers are kept as plain text.
    /// - Parameter text: A single line/paragraph body (block markers removed).
    /// - Returns: An attributed string safe to pass into `Text(...)`.
    static func attributed(_ text: String) -> AttributedString {
        let characters = Array(text)
        var result = AttributedString("")
        var plain = ""
        var index = 0

        func flushPlain() {
            guard !plain.isEmpty else { return }
            result += AttributedString(plain)
            plain.removeAll(keepingCapacity: true)
        }

        func appendStyled(_ content: String, intent: InlinePresentationIntent) {
            var piece = AttributedString(content)
            piece.inlinePresentationIntent = intent
            result += piece
        }

        func closingIndex(of token: [Character], from start: Int) -> Int? {
            guard start <= characters.count - token.count else { return nil }
            for position in start...(characters.count - token.count) {
                var matches = true
                for offset in 0..<token.count {
                    if characters[position + offset] != token[offset] {
                        matches = false
                        break
                    }
                }
                if matches { return position }
            }
            return nil
        }

        while index < characters.count {
            let current = characters[index]

            if current == "*",
               index + 1 < characters.count,
               characters[index + 1] == "*",
               let end = closingIndex(of: ["*", "*"], from: index + 2) {
                flushPlain()
                appendStyled(String(characters[(index + 2)..<end]),
                             intent: .stronglyEmphasized)
                index = end + 2
                continue
            }

            if current == "`",
               let end = closingIndex(of: ["`"], from: index + 1) {
                flushPlain()
                appendStyled(String(characters[(index + 1)..<end]), intent: .code)
                index = end + 1
                continue
            }

            if current == "*",
               let end = closingIndex(of: ["*"], from: index + 1) {
                flushPlain()
                appendStyled(String(characters[(index + 1)..<end]), intent: .emphasized)
                index = end + 1
                continue
            }

            plain.append(current)
            index += 1
        }

        flushPlain()
        return result
    }

    /// Finds the earliest thinking opening tag in a line.
    private static func thinkingMarker(in line: String) -> ThinkingMarker? {
        var bestLower: String.Index? = nil
        var bestUpper: String.Index? = nil
        var bestClose: String = ""

        for (openTag, closeTag) in thinkingPairs {
            guard let range = line.range(of: openTag) else { continue }
            if bestLower == nil || range.lowerBound < bestLower! {
                bestLower = range.lowerBound
                bestUpper = range.upperBound
                bestClose = closeTag
            }
        }

        guard let upper = bestUpper else { return nil }
        return ThinkingMarker(close: bestClose, contentStart: upper)
    }
}
