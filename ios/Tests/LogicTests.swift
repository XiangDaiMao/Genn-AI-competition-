import Foundation

// LumaLocal 纯逻辑测试入口。
// 不依赖 XCTest 或 iOS SDK：由 ios/scripts/verify.sh 用 swiftc 与
// CloudChat.swift、ChatModels.swift 一起编译为临时可执行文件后运行。
// 只覆盖非 UI 的纯逻辑；ChatStore.swift（@Observable 宏 + @MainActor）、
// CredentialStore.swift（钥匙串）与 LumaLocalApp.swift（SwiftUI @main）不参与编译。

@main
struct LogicTests {
    static func main() {
        let suite = TestSuite()

        suite.run("聊天外观设置兼容旧数据，照片消失时回退") {
            let defaults = ChatWallpaperSettings.decode(nil)
            try assertTrue(defaults.effectiveStyle == .luma, "默认使用 Android 渐变")
            let photo = ChatWallpaperSettings(style: .photo, photoDim: 2, photoBlur: true, hasPhoto: true)
            try assertTrue(ChatWallpaperSettings.decode(photo.encoded()) == photo, "照片设置可恢复")
            try assertTrue(photo.photoDim == 0.7, "压暗值限制在范围内")
            let missing = ChatWallpaperSettings.decode(Data(#"{"style":"photo"}"#.utf8))
            try assertTrue(missing.effectiveStyle == .luma, "缺少照片时回退")
        }

        suite.run("照片布局、消息回应与组合表情") {
            try assertTrue(PhotoStackLayout.mode(for: 1) == .single, "单图模式")
            try assertTrue(PhotoStackLayout.mode(for: 3) == .grid, "三图模式")
            try assertTrue(PhotoStackLayout.mode(for: 4) == .stack, "四张起成叠")
            let right = PhotoStackLayout.cards(count: 20, trailing: true)
            let left = PhotoStackLayout.cards(count: 20, trailing: false)
            try assertTrue(right.map(\.index) == [2, 1, 0] && right[0].rotation == -left[0].rotation,
                           "堆叠仅露出三张并根据方向镜像")
            try assertTrue(Tapback.toggled(current: "like", selecting: .like) == nil, "再次选择取消回应")
            try assertTrue(EmojiOnly.count("👩🏽‍🚀 1️⃣ 🇯🇵") == 3 && EmojiOnly.count("A1") == nil,
                           "组合表情算作一项，普通数字不放大")
        }

        suite.run("角色动作与台词分段保留原文，朗读跳过动作") {
            let text = "（点头）“你好”\r\n（挥手）「再见」"
            let parts = RoleReply.parse(text)
            try assertTrue(parts.map(\.text).joined() == text, "保留原始动作、引号与 CRLF")
            try assertTrue(parts.filter { $0.kind != .plain }.map(\.kind) == [.action, .dialogue, .action, .dialogue],
                           "按顺序识别动作和台词")
            try assertTrue(RoleReply.speechText(text) == "你好\r\n再见", "仅朗读台词")
            try assertTrue(RoleReply.speechText("（点头）").isEmpty, "纯动作静音")
        }

        suite.run("角色分段保留未闭合标点和代码块") {
            let text = "```swift\n（代码）\n```\n（未闭合“你好”"
            let parts = RoleReply.parse(text)
            try assertTrue(parts.map(\.text).joined() == text, "分段不得丢字")
            try assertTrue(parts.map(\.kind) == [.plain, .dialogue], "代码与未闭合动作按正文保留")
            for count in 0...text.count {
                let prefix = String(text.prefix(count))
                try assertTrue(RoleReply.parse(prefix).map(\.text).joined() == prefix, "流式文本完整")
            }
        }

        suite.run("Apple 智能回复来源往返兼容旧存档") {
            for source in [ReplySource.local, .cloud, .appleIntelligence] {
                let saved = try JSONEncoder().encode(source)
                let decoded = try JSONDecoder().decode(ReplySource.self, from: saved)
                try assertTrue(decoded == source, "回复来源存档保持原值")
            }
        }

        suite.run("仅本机语音消息不会进入后续云端请求") {
            let messages = [
                ChatMessage(role: .user, text: "本机录音", localOnly: true),
                ChatMessage(role: .assistant, text: "本机语音回复", localOnly: true),
                ChatMessage(role: .user, text: "新的文字消息")
            ]
            let request = try CloudChat().makeRequest(connection: makeConnection(kind: .chatCompletions),
                                                      key: "test", persona: samplePersona(), messages: messages)
            let body = try requestBody(request)
            let wire = body["messages"] as? [[String: String]]
            try assertTrue(wire?.count == 2 && wire?.last?["content"] == "新的文字消息", "仅允许本轮文字发送")
        }

        suite.run("发送前本机检测：敏感信息命中且云端历史剔除") {
            let cases: [(String, SensitiveInfoKind)] = [
                ("我的身份证是11010519491231002X", .idCard),
                ("卡号 6222020200112233445", .bankCard),
                ("邮箱 test.user@example.com", .email),
                ("手机 13800001234", .phone),
                ("地址：北京市朝阳区建国路88号", .address),
                ("密码：Abc12345", .password),
                ("key 是 sk-1234567890abcdefABCDEF", .apiKey),
            ]
            for (text, kind) in cases {
                let scan = SensitiveInfoDetector.scan(text)
                try assertTrue(scan.kinds.contains(kind), "应识别 \(kind.rawValue)：\(text)")
            }
            try assertTrue(!SensitiveInfoDetector.scan("今天天气不错，帮我把这段话润色一下").hasSensitive,
                           "普通文本不误判")
            let note = LocalPrivacyNote(kinds: [.phone], rerouted: true, localModelName: "SmolLM2 135M")
            let marked = ChatMessage(role: .user, text: "我的手机号是13800001234", localPrivacy: note)
            let localReply = ChatMessage(role: .assistant, text: "收到 13800001234",
                                         localPrivacy: LocalPrivacyNote(kinds: []))
            let cloudHistory = ChatHistory.forRequest(
                [marked, localReply, ChatMessage(role: .user, text: "新消息")],
                cloud: true
            )
            try assertTrue(cloudHistory.count == 1 && cloudHistory[0].text == "新消息",
                           "带隐私标记的用户消息与本地回复都不得进入云端历史")
            try assertTrue(ChatHistory.forRequest([marked, localReply], cloud: false).count == 2,
                           "本地历史保留隐私消息")
        }

        suite.run("Android 服务商预设按各自协议编码") {
            let role = samplePersona()
            let message = [ChatMessage(role: .user, text: "hello")]
            let preset = CloudProviderPreset.anthropic
            let native = Connection(kind: .anthropic, baseURL: preset.defaults.baseURL,
                                    model: preset.defaults.models[0], preset: preset)
            let claude = try CloudChat().makeRequest(connection: native, key: "test", persona: role,
                                                     messages: message, maximumTokens: 96)
            try assertTrue(claude.value(forHTTPHeaderField: "anthropic-version") == "2026-10-21", "Anthropic 版本")
            try assertTrue(claude.value(forHTTPHeaderField: "Authorization") == "Bearer test", "Anthropic 鉴权")
            let nativeBody = try requestBody(claude)
            try assertTrue(nativeBody["max_tokens"] as? Int == 96 && nativeBody["temperature"] == nil, "Anthropic 参数")
            let deep = CloudProviderPreset.deepSeek
            let connection = Connection(baseURL: deep.defaults.baseURL, model: deep.defaults.models[0], preset: deep)
            let request = try CloudChat().makeRequest(connection: connection, key: "test", persona: role,
                                                      messages: message, thinking: true)
            let body = try requestBody(request)
            try assertTrue((body["thinking"] as? [String: String])?["type"] == "enabled", "DeepSeek 开关")
        }

        suite.run("流式正文过滤器保留拆开的标记，隐藏中途和未完成的思考") {
            var filter = AnswerTextFilter()
            let chunks = ["开头<TH", "INK>隐藏", "</thi", "nk>正", "文[THI", "NK]另一段", "[/THINK]结束"]
            let answer = chunks.map { filter.accept($0) }.joined() + filter.finish()
            try assertTrue(answer == "开头正文结束", "实际正文为 \(answer)")
            let incomplete = filter.accept("结果<|channel>thought未结束") + filter.finish()
            try assertTrue(incomplete == "结果", "未闭合的思考不得显示")
        }

        suite.run("模型续传：匹配的 206 可追加，200 从头写，不匹配的范围拒绝") {
            let append = try ModelDownloader.writeOffset(status: 206, contentRange: "bytes 32-63/64",
                                                          requested: 32, total: 64)
            let restart = try ModelDownloader.writeOffset(status: 200, contentRange: nil,
                                                           requested: 32, total: 64)
            try assertTrue(append == 32 && restart == 0, "续传和重新下载应使用不同写入位置")
            do {
                _ = try ModelDownloader.writeOffset(status: 206, contentRange: "bytes 30-63/64",
                                                    requested: 32, total: 64)
                try assertTrue(false, "不可追加起点错误的数据")
            } catch ModelDownloadError.invalidRange {}
        }

        // ---- SSE：OpenAI 兼容 Chat Completions ----
        suite.run("OpenAI content delta（LF 分帧）") {
            let text = sseEvent(nil, data: openAIDeltaJSON("你好"))
            let result = try feed(text, kind: .chatCompletions)
            try assertTrue(result.chunks == ["你好"], "应解析出「你好」，实际 \(result.chunks)")
            try assertTrue(!result.finished, "content delta 不应结束流")
        }

        suite.run("OpenAI 多段 delta 拼接") {
            let text = sseEvent(nil, data: openAIDeltaJSON("你")) + sseEvent(nil, data: openAIDeltaJSON("好"))
            let result = try feed(text, kind: .chatCompletions)
            try assertTrue(result.chunks == ["你", "好"], "应按事件逐段返回，实际 \(result.chunks)")
        }

        suite.run("OpenAI [DONE] 结束标记") {
            let result = try feed(sseEvent(nil, data: "[DONE]"), kind: .chatCompletions)
            try assertTrue(result.finished, "[DONE] 应把 finished 置为 true")
            try assertTrue(result.chunks.isEmpty, "[DONE] 不应产生文本")
            try assertTrue(result.endChunk == nil, "finished 后 end() 应返回 nil，不重复派发")
        }

        suite.run("OpenAI [DONE] 后再收尾不重复派发") {
            let text = sseEvent(nil, data: openAIDeltaJSON("甲")) + sseEvent(nil, data: "[DONE]")
            let result = try feed(text, kind: .chatCompletions)
            try assertTrue(result.finished, "流应结束")
            try assertTrue(result.chunks == ["甲"], "只应保留 [DONE] 之前的文本，实际 \(result.chunks)")
        }

        suite.run("OpenAI event: error 抛 server") {
            try expectFailureName("server") {
                _ = try feed(sseEvent("error", data: "{\"error\":{\"message\":\"boom\"}}"),
                             kind: .chatCompletions)
            }
        }

        suite.run("OpenAI data 内联 error 抛 server") {
            try expectFailureName("server") {
                _ = try feed(sseEvent(nil, data: "{\"error\":{\"message\":\"boom\"}}"),
                             kind: .chatCompletions)
            }
        }

        suite.run("OpenAI 非法 JSON payload 抛 invalidResponse") {
            try expectFailureName("invalidResponse") {
                _ = try feed(sseEvent(nil, data: "not-json"), kind: .chatCompletions)
            }
        }

        // ---- SSE：Anthropic Messages ----
        suite.run("Anthropic content_block_delta 解析") {
            let text = sseEvent("content_block_delta", data: anthropicDeltaJSON("你好"))
            let result = try feed(text, kind: .anthropic)
            try assertTrue(result.chunks == ["你好"], "应解析出「你好」，实际 \(result.chunks)")
            try assertTrue(!result.finished, "delta 不应结束流")
        }

        suite.run("Anthropic message_stop 结束标记") {
            let result = try feed(sseEvent("message_stop", data: "{\"type\":\"message_stop\"}"),
                                  kind: .anthropic)
            try assertTrue(result.finished, "message_stop 应把 finished 置为 true")
            try assertTrue(result.chunks.isEmpty, "终止事件不应产生文本")
            try assertTrue(result.endChunk == nil, "finished 后 end() 不应重复派发")
        }

        suite.run("Anthropic message_stop（无 data 行）也能结束") {
            let result = try feed("event: message_stop\n\n", kind: .anthropic)
            try assertTrue(result.finished, "仅 event 行的终止事件也应结束流")
        }

        suite.run("Anthropic 兼容网关 [DONE] 也能结束") {
            let result = try feed(sseEvent(nil, data: "[DONE]"), kind: .anthropic)
            try assertTrue(result.finished, "兼容网关的 [DONE] 应正常结束，而不是误报 invalidResponse")
        }

        suite.run("Anthropic event: error 抛 server") {
            try expectFailureName("server") {
                _ = try feed(sseEvent("error", data: "{\"type\":\"error\",\"error\":{\"message\":\"boom\"}}"),
                             kind: .anthropic)
            }
        }

        suite.run("Anthropic data 内联 type=error 抛 server") {
            try expectFailureName("server") {
                _ = try feed(sseEvent(nil, data: "{\"type\":\"error\",\"error\":{\"message\":\"boom\"}}"),
                             kind: .anthropic)
            }
        }

        suite.run("Anthropic 忽略非文本 delta 与 ping 事件") {
            let text = sseEvent("message_start", data: "{\"type\":\"message_start\"}")
                + sseEvent("content_block_delta", data: "{\"type\":\"content_block_delta\",\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"...\"}}")
                + sseEvent("ping", data: "{\"type\":\"ping\"}")
            let result = try feed(text, kind: .anthropic)
            try assertTrue(result.chunks.isEmpty, "非 text_delta 不应产出文本，实际 \(result.chunks)")
        }

        // ---- SSE：分帧 ----
        suite.run("CRLF 与 LF 分帧结果一致") {
            let lf = try feed(sseEvent(nil, data: openAIDeltaJSON("换行"), lineEnding: "\n"),
                              kind: .chatCompletions)
            let crlf = try feed(sseEvent(nil, data: openAIDeltaJSON("换行"), lineEnding: "\r\n"),
                                kind: .chatCompletions)
            try assertTrue(lf.chunks == ["换行"], "LF 应解析出文本，实际 \(lf.chunks)")
            try assertTrue(crlf.chunks == lf.chunks, "CRLF 应与 LF 一致，实际 \(crlf.chunks)")
        }

        suite.run("多行 data 用换行拼接") {
            let text = "data: {\"choices\":[{\"delta\":{\"content\":\"甲\"}}]}\ndata: 忽略\n\n"
            do {
                _ = try feed(text, kind: .chatCompletions)
                try assertTrue(false, "拼接后的非法 JSON 应抛 invalidResponse")
            } catch let failure as CloudChat.Failure {
                try assertTrue(failureName(failure) == "invalidResponse",
                               "应为 invalidResponse，实际 \(failureName(failure))")
            }
        }

        suite.run("末尾无换行的残留行由 end() 派发") {
            let text = "data: " + openAIDeltaJSON("尾")
            let result = try feed(text, kind: .chatCompletions)
            try assertTrue(result.chunks == ["尾"], "end() 应补派发残留文本，实际 \(result.chunks)")
            try assertTrue(result.endChunk == "尾", "文本应来自 end()")
        }

        suite.run("末尾仅有换行、无空行时 end() 派发") {
            let text = "data: " + openAIDeltaJSON("尾") + "\n"
            let result = try feed(text, kind: .chatCompletions)
            try assertTrue(result.chunks == ["尾"], "end() 应派发已累积的 payload，实际 \(result.chunks)")
        }

        suite.run("空 payload 事件不产出文本也不结束") {
            let result = try feed("event: ping\n\n", kind: .anthropic)
            try assertTrue(result.chunks.isEmpty, "无 data 行不应产出文本")
            try assertTrue(!result.finished, "ping 不应结束流")
        }

        // ---- makeRequest ----
        suite.run("makeRequest：OpenAI 的 URL / header / body") {
            let request = try CloudChat().makeRequest(
                connection: makeConnection(kind: .chatCompletions), key: "sk-test",
                persona: samplePersona(), messages: [ChatMessage(role: .user, text: "你好")])
            try assertTrue(request.url?.absoluteString == "https://api.example.com/v1/chat/completions",
                           "URL 应为 /v1/chat/completions，实际 \(request.url?.absoluteString ?? "nil")")
            try assertTrue(request.httpMethod == "POST", "应为 POST")
            try assertTrue(request.value(forHTTPHeaderField: "Content-Type") == "application/json", "Content-Type")
            try assertTrue(request.value(forHTTPHeaderField: "Accept") == "text/event-stream", "Accept")
            try assertTrue(request.value(forHTTPHeaderField: "Authorization") == "Bearer sk-test", "Authorization 应为 Bearer")
            try assertTrue(request.value(forHTTPHeaderField: "x-api-key") == nil, "OpenAI 不应设置 x-api-key")
            try assertTrue(request.value(forHTTPHeaderField: "anthropic-version") == nil, "OpenAI 不应设置 anthropic-version")
            let body = try requestBody(request)
            try assertTrue(body["model"] as? String == "demo-model", "model")
            try assertTrue((body["stream"] as? NSNumber)?.boolValue == true, "stream 应为 true")
            try assertTrue(!body.keys.contains("system"), "OpenAI 不应有顶层 system 字段")
            try assertTrue(!body.keys.contains("max_tokens"), "OpenAI 不应有 max_tokens")
            let wire = body["messages"] as? [[String: Any]]
            try assertTrue(wire?.count == 2, "messages 应为 system + user，实际 \(wire?.count ?? -1)")
            try assertTrue(wire?.first?["role"] as? String == "system", "首条应为 system")
            try assertTrue(wire?.first?["content"] as? String == samplePersona().systemPrompt,
                           "system 内容应为 persona.systemPrompt")
            try assertTrue(wire?.last?["role"] as? String == "user", "末条应为 user")
            try assertTrue(wire?.last?["content"] as? String == "你好", "user 内容")
        }

        suite.run("makeRequest：Anthropic 的 URL / header / body") {
            let request = try CloudChat().makeRequest(
                connection: makeConnection(kind: .anthropic), key: "sk-ant",
                persona: samplePersona(), messages: [ChatMessage(role: .user, text: "你好")])
            try assertTrue(request.url?.absoluteString == "https://api.example.com/v1/messages",
                           "URL 应为 /v1/messages，实际 \(request.url?.absoluteString ?? "nil")")
            try assertTrue(request.value(forHTTPHeaderField: "x-api-key") == "sk-ant", "x-api-key")
            try assertTrue(request.value(forHTTPHeaderField: "anthropic-version") == "2023-06-01", "anthropic-version")
            try assertTrue(request.value(forHTTPHeaderField: "Authorization") == nil, "Anthropic 不应设置 Authorization")
            let body = try requestBody(request)
            try assertTrue(body["system"] as? String == samplePersona().systemPrompt, "system 应位于顶层")
            try assertTrue((body["max_tokens"] as? NSNumber)?.intValue == 2048, "max_tokens 应为 2048")
            try assertTrue((body["stream"] as? NSNumber)?.boolValue == true, "stream 应为 true")
            let wire = body["messages"] as? [[String: Any]]
            try assertTrue(wire?.count == 1, "Anthropic 不应把 system 塞进 messages，实际 \(wire?.count ?? -1)")
            try assertTrue(wire?.first?["role"] as? String == "user", "唯一一条应为 user")
        }

        suite.run("makeRequest：OpenAI 空密钥时不设置 Authorization") {
            let request = try CloudChat().makeRequest(
                connection: makeConnection(kind: .chatCompletions), key: "",
                persona: samplePersona(), messages: [ChatMessage(role: .user, text: "你好")])
            try assertTrue(request.value(forHTTPHeaderField: "Authorization") == nil, "空密钥不应设置 Authorization")
        }

        suite.run("makeRequest：丢弃开头的 assistant 消息") {
            let messages = [
                ChatMessage(role: .assistant, text: "开场白"),
                ChatMessage(role: .user, text: "第一个问题"),
                ChatMessage(role: .assistant, text: "回答")
            ]
            let request = try CloudChat().makeRequest(
                connection: makeConnection(kind: .chatCompletions), key: "k",
                persona: samplePersona(), messages: messages)
            let wire = try requestBody(request)["messages"] as? [[String: Any]]
            try assertTrue(wire?.count == 3, "应为 system + 2 条，实际 \(wire?.count ?? -1)")
            try assertTrue(wire?[1]["role"] as? String == "user", "第 2 条应为 user")
            try assertTrue(wire?[2]["role"] as? String == "assistant", "第 3 条应为 assistant")
        }

        suite.run("makeRequest：配置校验") {
            let persona = samplePersona()
            let messages = [ChatMessage(role: .user, text: "你好")]
            try expectFailureName("invalidConfiguration") {
                _ = try CloudChat().makeRequest(
                    connection: makeConnection(kind: .chatCompletions, model: ""), key: "k",
                    persona: persona, messages: messages)
            }
            try expectFailureName("invalidConfiguration") {
                _ = try CloudChat().makeRequest(
                    connection: makeConnection(kind: .anthropic), key: "",
                    persona: persona, messages: messages)
            }
            try expectFailureName("invalidConfiguration") {
                _ = try CloudChat().makeRequest(
                    connection: makeConnection(kind: .chatCompletions, baseURL: "http://api.example.com/v1"),
                    key: "k", persona: persona, messages: messages)
            }
        }

        // ---- E9：请求历史过滤（对齐 Android modelHistory + seed 过滤） ----
        suite.run("ChatHistory：空白/半段/错误消息被过滤，user 与完整 assistant 保留") {
            var incomplete = ChatMessage(role: .assistant, text: "半段")
            incomplete.isComplete = false
            var failed = ChatMessage(role: .assistant, text: "错误气泡")
            failed.isError = true
            let messages = [
                ChatMessage(role: .assistant, text: "开场白"),
                ChatMessage(role: .user, text: "第一问"),
                incomplete,
                failed,
                ChatMessage(role: .user, text: "   "),
                ChatMessage(role: .user, text: ""),
                ChatMessage(role: .assistant, text: "完整回答"),
                ChatMessage(role: .user, text: "最新问题")
            ]
            let filtered = ChatHistory.forRequest(messages, cloud: false)
            try assertTrue(filtered.map(\.text) == ["开场白", "第一问", "完整回答", "最新问题"],
                           "过滤后应保留完整消息，实际 \(filtered.map(\.text))")
            try assertTrue(filtered.last?.text == "最新问题", "最新 user 消息必须保留")
            try assertTrue(!filtered.contains { $0.text == "半段" || $0.text == "错误气泡" },
                           "半段与错误气泡不得进入请求历史")
            try assertTrue(filtered.map(\.id) == [messages[0].id, messages[1].id, messages[6].id, messages[7].id],
                           "过滤必须保持原顺序")

            // 最新 user 带附件时即使正文为空也必须保留（云端当前轮图片请求不能丢）。
            let attachmentOnly = ChatMessage(role: .user, text: "",
                                             attachments: [ImageAttachment(filename: "x.png")])
            try assertTrue(ChatHistory.forRequest([attachmentOnly], cloud: true) == [attachmentOnly],
                           "带附件的最新 user 消息必须保留")
            let blankOnly = ChatHistory.forRequest([ChatMessage(role: .user, text: "   ")], cloud: true)
            try assertTrue(blankOnly.isEmpty, "无附件的最新空白 user 消息仍应过滤")
        }

        suite.run("ChatHistory：云端去掉仅本机消息，本地保留") {
            let messages = [
                ChatMessage(role: .user, text: "本机语音", localOnly: true),
                ChatMessage(role: .assistant, text: "本机回复", localOnly: true),
                ChatMessage(role: .user, text: "文字消息")
            ]
            let cloud = ChatHistory.forRequest(messages, cloud: true)
            try assertTrue(cloud.map(\.text) == ["文字消息"],
                           "云端应去掉 localOnly 消息，实际 \(cloud.map(\.text))")
            let local = ChatHistory.forRequest(messages, cloud: false)
            try assertTrue(local.map(\.text) == ["本机语音", "本机回复", "文字消息"],
                           "本地应保留仅本机消息，实际 \(local.map(\.text))")
        }

        suite.run("ChatHistory：CloudChat 请求体使用过滤后的历史且保留本轮最新 user") {
            var incomplete = ChatMessage(role: .assistant, text: "半段")
            incomplete.isComplete = false
            var failed = ChatMessage(role: .assistant, text: "失败")
            failed.isError = true
            let messages = [
                ChatMessage(role: .assistant, text: "开场白"),
                incomplete,
                failed,
                ChatMessage(role: .user, text: "第一问"),
                ChatMessage(role: .user, text: "最新问题")
            ]
            let request = try CloudChat().makeRequest(connection: makeConnection(kind: .chatCompletions),
                                                      key: "k", persona: samplePersona(), messages: messages)
            let wire = try requestBody(request)["messages"] as? [[String: Any]]
            try assertTrue(wire?.count == 3, "system + 2 条 user，实际 \(wire?.count ?? -1)")
            try assertTrue(wire?[1]["role"] as? String == "user"
                           && wire?[1]["content"] as? String == "第一问", "首条历史应为第一问")
            try assertTrue(wire?.last?["content"] as? String == "最新问题", "本轮最新 user 必须保留")
        }

        // ---- Connection.endpoint ----
        suite.run("Connection.endpoint：按协议追加后缀且不重复") {
            try assertTrue(makeConnection(kind: .chatCompletions).endpoint?.absoluteString
                           == "https://api.example.com/v1/chat/completions", "OpenAI 后缀")
            try assertTrue(makeConnection(kind: .anthropic).endpoint?.absoluteString
                           == "https://api.example.com/v1/messages", "Anthropic 后缀")
            try assertTrue(makeConnection(kind: .chatCompletions,
                                          baseURL: "https://api.example.com/v1/chat/completions")
                           .endpoint?.absoluteString == "https://api.example.com/v1/chat/completions",
                           "已有 /chat/completions 不应重复追加")
            try assertTrue(makeConnection(kind: .anthropic,
                                          baseURL: "https://api.example.com/v1/messages")
                           .endpoint?.absoluteString == "https://api.example.com/v1/messages",
                           "已有 /messages 不应重复追加")
            try assertTrue(makeConnection(kind: .chatCompletions,
                                          baseURL: "  https://api.example.com/v1/  ")
                           .endpoint?.absoluteString == "https://api.example.com/v1/chat/completions",
                           "首尾空白与尾斜杠应归一化")
        }

        suite.run("Connection.endpoint：拒绝非法或非 HTTPS 地址") {
            let bad = [
                "", "not a url", "http://api.example.com/v1", "https://",
                "https://api.example.com/v1?x=1", "https://api.example.com/v1#frag",
                "https://u:p@api.example.com/v1", "ftp://api.example.com/v1",
                "api.example.com/v1"
            ]
            for value in bad {
                try assertTrue(makeConnection(kind: .chatCompletions, baseURL: value).endpoint == nil,
                               "应拒绝「\(value)」")
            }
        }

        // ---- E8：mock 验收服务判定（对齐 Android CloudSettings.isTestService） ----
        suite.run("Connection.isTestService：host × port × model 组合矩阵") {
            func connection(_ baseURL: String, _ model: String) -> Connection {
                makeConnection(kind: .chatCompletions, baseURL: baseURL, model: model)
            }
            try assertTrue(connection("https://127.0.0.1:8099/v1", "mock-chat").isTestService,
                           "127.0.0.1:8099 + mock- 应命中")
            try assertTrue(connection("https://localhost:8099/v1", "mock-chat").isTestService,
                           "localhost 应命中")
            try assertTrue(connection("https://10.0.2.2:8099", "mock-echo").isTestService,
                           "10.0.2.2 应命中")
            try assertTrue(connection("https://LOCALHOST:8099/v1", "mock-chat").isTestService,
                           "host 大小写不敏感")
            try assertTrue(!connection("https://api.example.com/v1", "mock-chat").isTestService,
                           "非本地 host 不命中")
            try assertTrue(!connection("https://127.0.0.1:8080/v1", "mock-chat").isTestService,
                           "端口不是 8099 不命中")
            try assertTrue(!connection("https://127.0.0.1:8099/v1", "chat-mock").isTestService,
                           "模型名不以 mock- 开头不命中")
            try assertTrue(!connection("https://127.0.0.1:8099/v1", "mock").isTestService,
                           "mock 后没有 - 不命中")
            try assertTrue(!connection("http://127.0.0.1:8099/v1", "mock-chat").isTestService,
                           "非 HTTPS 不命中（endpoint 校验）")
            try assertTrue(!connection("https://127.0.0.1/v1", "mock-chat").isTestService,
                           "缺端口不命中")
        }

        // ---- 模型 JSON 编解码往返 ----
        suite.run("Persona JSON 往返") {
            let persona = fullPersona()
            let encoded = try JSONEncoder().encode(persona)
            let decoded = try JSONDecoder().decode(Persona.self, from: encoded)
            try assertTrue(decoded == persona, "Persona 往返应完全一致")
            try assertTrue(decoded.systemPrompt == persona.systemPrompt, "systemPrompt 应一致")
            try assertTrue(decoded.systemPrompt.contains("人物背景：森林"), "systemPrompt 应包含非空字段")
        }

        suite.run("旧 Persona JSON（缺 avatar / preferredModelSource）解码兼容") {
            var legacy = fullPersona()
            legacy.preferredModelRef = "legacy-fixture-reference"
            let encoded = try JSONEncoder().encode(legacy)
            guard var object = try JSONSerialization.jsonObject(with: encoded) as? [String: Any] else {
                throw TestFailure("Persona JSON 不是对象")
            }
            // 旧 chat.json 没有角色照片键；可选字段为 nil 时本来也不会被编码。
            object.removeValue(forKey: "avatar")
            object.removeValue(forKey: "preferredModelSource")
            let data = try JSONSerialization.data(withJSONObject: object)
            let decoded = try JSONDecoder().decode(Persona.self, from: data)
            try assertTrue(decoded.avatar == nil, "旧数据 avatar 应解码为 nil")
            try assertTrue(decoded.preferredModelRef == "legacy-fixture-reference", "旧 preferredModelRef 应保留")
            try assertTrue(decoded.preferredModelSource == nil, "旧数据 preferredModelSource 应为 nil")
            try assertTrue(decoded.name == legacy.name && decoded.memory == legacy.memory, "既有字段应保留")
        }

        suite.run("Persona avatar JSON 往返") {
            let attachment = ImageAttachment(filename: "avatar-fixture.jpg",
                                             createdAt: Date(timeIntervalSince1970: 1_700_000_000),
                                             width: 640, height: 480)
            var withPhoto = fullPersona()
            withPhoto.avatar = attachment
            var withoutPhoto = fullPersona()
            withoutPhoto.id = UUID()
            withoutPhoto.name = "无照片角色"
            let decoded = try JSONDecoder().decode(
                [Persona].self, from: try JSONEncoder().encode([withPhoto, withoutPhoto]))
            try assertTrue(decoded[0].avatar == attachment, "avatar 应往返一致")
            try assertTrue(decoded[0].avatar?.filename == "avatar-fixture.jpg", "filename 不应改变")
            try assertTrue(decoded[0] == withPhoto, "含 avatar 的 Persona 应完全往返")
            try assertTrue(decoded[1].avatar == nil, "无照片角色应保持 nil")
        }

        suite.run("ChatMessage 失败/未完成标记的 JSON 往返与旧数据兼容") {
            var failed = ChatMessage(role: .assistant, text: "云端请求失败")
            failed.isError = true
            var stopped = ChatMessage(role: .assistant, text: "半段回复")
            stopped.isComplete = false
            let decoded = try JSONDecoder().decode(
                [ChatMessage].self, from: try JSONEncoder().encode([failed, stopped]))
            try assertTrue(decoded[0].failed && decoded[0].isError == true, "失败标记应往返")
            try assertTrue(decoded[1].stopped && decoded[1].isComplete == false, "未完成标记应往返")
            try assertTrue(decoded[0] == failed && decoded[1] == stopped, "整条消息应完全往返")

            // 旧 chat.json 没有 isError/isComplete 键：解码为 nil，视为完整消息。
            guard var legacy = try JSONSerialization.jsonObject(
                with: try JSONEncoder().encode(ChatMessage(role: .assistant, text: "旧消息"))) as? [String: Any] else {
                throw TestFailure("ChatMessage JSON 不是对象")
            }
            legacy.removeValue(forKey: "isError")
            legacy.removeValue(forKey: "isComplete")
            let oldData = try JSONSerialization.data(withJSONObject: legacy)
            let old = try JSONDecoder().decode(ChatMessage.self, from: oldData)
            try assertTrue(old.isError == nil && old.isComplete == nil, "旧数据应为 nil")
            try assertTrue(!old.failed && !old.stopped, "旧数据视为完整成功消息")
        }

        suite.run("ChatMessage / Conversation JSON 往返") {
            var conversation = Conversation(personaID: fullPersona().id)
            conversation.updatedAt = Date(timeIntervalSince1970: 1_700_000_000)
            conversation.messages = [
                ChatMessage(role: .user, text: "你好"),
                ChatMessage(role: .assistant, text: "嗨")
            ]
            let decoded = try JSONDecoder().decode(Conversation.self,
                                                   from: try JSONEncoder().encode(conversation))
            try assertTrue(decoded.id == conversation.id, "id 应一致")
            try assertTrue(decoded.personaID == conversation.personaID, "personaID 应一致")
            try assertTrue(decoded.messages == conversation.messages, "messages 应一致")
            try assertTrue(decoded.updatedAt == conversation.updatedAt, "updatedAt 应一致")
            try assertTrue(decoded.title == conversation.title, "title 应一致")
            try assertTrue(decoded.title == "你好", "title 应取首条用户消息")
        }

        suite.run("ChatData JSON 往返") {
            let persona = fullPersona()
            var conversation = Conversation(personaID: persona.id)
            conversation.updatedAt = Date(timeIntervalSince1970: 1_700_000_000)
            conversation.messages = [ChatMessage(role: .user, text: "你好")]
            var connection = makeConnection(kind: .anthropic)
            connection.name = " Anthropic "
            var data = ChatData()
            data.personas = [persona]
            data.conversations = [conversation]
            data.connections = [connection]
            data.activeConnectionID = connection.id
            let encoded = try JSONEncoder().encode(data)
            let decoded = try JSONDecoder().decode(ChatData.self, from: encoded)
            try assertTrue(decoded.personas == data.personas, "personas 应一致")
            try assertTrue(decoded.conversations.count == 1, "conversations 数量应为 1")
            try assertTrue(decoded.conversations[0].messages == conversation.messages, "会话消息应一致")
            try assertTrue(decoded.connections == data.connections, "connections 应一致")
            try assertTrue(decoded.activeConnectionID == connection.id, "activeConnectionID 应一致")
            // 默认 JSONEncoder 不保证字典键顺序稳定，比较语义一致性需用 sortedKeys 规范化。
            let canonical = JSONEncoder()
            canonical.outputFormatting = [.sortedKeys]
            let normalizedOriginal = try canonical.encode(data)
            let normalizedRoundTrip = try canonical.encode(decoded)
            try assertTrue(normalizedRoundTrip == normalizedOriginal, "往返后规范化编码应字节一致")
        }

        suite.run("ChatData 默认值") {
            let data = ChatData()
            try assertTrue(data.personas == [.assistant], "默认应含 Luma 助手")
            try assertTrue(data.conversations.isEmpty, "默认无会话")
            try assertTrue(data.connections.isEmpty, "默认无连接")
            try assertTrue(data.activeConnectionID == nil, "默认无选中连接")
        }

        suite.run("快捷回复：只在恰好一条 assistant 消息时触发") {
            var failed = ChatMessage(role: .assistant, text: "失败")
            failed.isError = true
            var incomplete = ChatMessage(role: .assistant, text: "半段")
            incomplete.isComplete = false
            try assertTrue(!QuickReplies.isEligible([failed]), "错误消息不触发建议")
            try assertTrue(!QuickReplies.isEligible([incomplete]), "未完成消息不触发建议")
            let greeting = [ChatMessage(role: .assistant, text: "嗨")]
            try assertTrue(QuickReplies.isEligible(greeting), "开场白应触发建议")
            let firstReply = [ChatMessage(role: .user, text: "你好"),
                              ChatMessage(role: .assistant, text: "你好呀")]
            try assertTrue(QuickReplies.isEligible(firstReply), "首条回复后应触发建议")
            let secondReply = firstReply + [ChatMessage(role: .user, text: "再说一句"),
                                            ChatMessage(role: .assistant, text: "好")]
            try assertTrue(!QuickReplies.isEligible(secondReply), "第二条回复后不再触发")
            try assertTrue(!QuickReplies.isEligible([ChatMessage(role: .user, text: "空会话")]),
                           "没有 assistant 消息不触发")
            try assertTrue(!QuickReplies.isEligible([ChatMessage(role: .assistant, text: "   ")]),
                           "空白开场白不触发")
        }

        suite.run("快捷回复：历史只保留最近 6 条且云端排除仅本机消息") {
            var messages: [ChatMessage] = []
            for index in 0..<8 {
                messages.append(ChatMessage(role: index % 2 == 0 ? .user : .assistant, text: "m\(index)"))
            }
            messages.append(ChatMessage(role: .user, text: "仅本机", localOnly: true))
            let cloud = QuickReplies.history(messages, cloud: true)
            try assertTrue(cloud.count == 6, "应只取最近 6 条")
            try assertTrue(cloud.allSatisfy { $0.localOnly != true }, "云端应排除仅本机消息")
            var failed = ChatMessage(role: .assistant, text: "失败")
            failed.isError = true
            let filtered = QuickReplies.history([ChatMessage(role: .user, text: "问题"), failed], cloud: false)
            try assertTrue(filtered.count == 1 && filtered[0].role == .user, "错误消息应排除出建议历史")
            try assertTrue(QuickReplies.history(messages, cloud: false).count == 6,
                           "本地同样只取最近 6 条")
        }

        suite.run("快捷回复：系统提示词与 Android 逐字一致") {
            let prompt = QuickReplies.systemPrompt(identityName: "小林", identityBio: "喜欢猫",
                                                   personaName: "小鹿")
            try assertTrue(prompt.hasPrefix("你是聊天的用户「小林」（喜欢猫）。根据角色（小鹿）最新的回复，"),
                           "system 前缀应一致")
            try assertTrue(prompt.contains("只输出 3 行，每行一条，不要编号、不要引号、不要任何解释。"),
                           "system 结尾应一致")
            try assertTrue(QuickReplies.systemPrompt(identityName: "小林", identityBio: "",
                                                     personaName: "  ").contains("根据角色（对方）"),
                           "空角色名应回退为对方")
        }

        suite.run("快捷回复：云端请求覆盖 system 与温度") {
            let request = try CloudChat().makeRequest(connection: makeConnection(kind: .chatCompletions),
                                                      key: "test", persona: samplePersona(),
                                                      messages: [ChatMessage(role: .user, text: "请生成 3 条回复选项。")],
                                                      maximumTokens: 200, temperature: 0.9,
                                                      systemPrompt: "仅用于建议的 system")
            let body = try requestBody(request)
            let messages = body["messages"] as? [[String: String]]
            try assertTrue(messages?.first?["content"] == "仅用于建议的 system", "system 覆盖应生效")
            try assertTrue(messages?.first?["role"] == "system", "首条应为 system")
            try assertTrue((body["temperature"] as? NSNumber)?.doubleValue == 0.9, "温度覆盖应为 0.9")
            try assertTrue((body["max_tokens"] as? NSNumber)?.intValue == 200, "max_tokens 应为 200")
        }

        suite.run("快捷回复：逐行清洗对齐 Android") {
            let long = String(repeating: "长", count: 45)
            let raw = "1. 你好呀\n-\(long)\n- 一起去公园吧\n• 今天怎么样？\n你好呀\n2、重复候选"
            try assertTrue(QuickReplies.parse(raw) == ["你好呀", "一起去公园吧", "今天怎么样？"],
                           "清洗后应只保留前 3 条唯一短句")
            try assertTrue(QuickReplies.parse("结尾：\n[标签] 走吧") == ["走吧"],
                           "冒号结尾应过滤，方括号前缀应去掉")
            try assertTrue(QuickReplies.parse("选项二：第五条建议") == ["第五条建议"], "选项前缀应去掉")
            try assertTrue(QuickReplies.parse("   \n\n  ").isEmpty, "空白输入应返回空")
        }

        // ---- 提示词预设（对齐 Android domain/Role.kt BuiltinPresets / PromptPreset） ----
        suite.run("提示词预设：内置 4 条与 Android BuiltinPresets 逐字一致") {
            let builtins = PersonaPresets.builtins
            try assertTrue(builtins.count == 4, "内置预设应为 4 条，实际 \(builtins.count)")
            try assertTrue(builtins.map(\.title) == ["沉浸式角色扮演", "温柔陪伴", "简洁助手", "创作搭档"],
                           "标题与顺序必须对齐 Android，实际 \(builtins.map(\.title))")
            try assertTrue(builtins.map(\.content) == [
                "你现在是 {{char}}。对话发生在你熟悉的世界里，请用第一人称、自然地回应 {{user}}。"
                    + "只描述 {{char}} 会说和会做的事，不替 {{user}} 决定行动，也不要输出旁白式的总结。"
                    + "回复尽量简短、有人情味，保持角色一贯的用词习惯。",
                "你是 {{char}}，以温暖、耐心的方式陪伴 {{user}}。先回应情绪，再给建议；"
                    + "用口语化的短句，避免说教和模板化的安慰。不确定的事不要编造。",
                "你是 {{char}}。用简体中文回答，直给结论，必要时才展开解释；"
                    + "列表不超过 5 条，避免客套话。",
                "你是 {{char}}，和 {{user}} 一起创作。给出具体、可执行的建议，主动提供 2-3 个不同方向的方案，"
                    + "需要时补一段示例文本。保持 {{char}} 的审美与语气。"
            ], "正文必须与 Android 逐字一致")
            try assertTrue(builtins.allSatisfy(\.isBuiltin), "内置预设应带 isBuiltin 标记")
            try assertTrue(Set(builtins.map(\.id)).count == 4, "内置预设 UUID 必须唯一")
            // 旧 id 不删除：UI / 兼容性仍可用 persona-preset-<id> 定位。
            try assertTrue(PersonaPresets.seeds.map(\.id) == ["companion", "mentor", "assistant", "screenwriter"],
                           "必须保留既有的 4 个字符串 id")
            try assertTrue(PersonaPresets.seed(forLegacyID: "assistant")?.title == "简洁助手",
                           "旧 id → 内置预设的映射应稳定")
        }

        suite.run("提示词预设：Codable 往返与旧 ChatData 兼容") {
            var data = ChatData()
            data.presets = PersonaPresets.builtins
            let decoded = try JSONDecoder().decode(ChatData.self, from: try JSONEncoder().encode(data))
            try assertTrue(decoded.presets == data.presets, "presets 应完整往返")

            // 旧 chat.json 没有 presets 键：解码为 nil（Optional 保证可读）。
            guard var legacy = try JSONSerialization.jsonObject(
                with: try JSONEncoder().encode(data)) as? [String: Any] else {
                throw TestFailure("ChatData JSON 不是对象")
            }
            legacy.removeValue(forKey: "presets")
            let old = try JSONDecoder().decode(ChatData.self,
                                               from: try JSONSerialization.data(withJSONObject: legacy))
            try assertTrue(old.presets == nil, "旧数据 presets 应为 nil")

            let preset = PromptPreset(title: "我的预设", content: "你是 {{char}}。", isBuiltin: false)
            let roundTrip = try JSONDecoder().decode(
                PromptPreset.self, from: try JSONEncoder().encode(preset))
            try assertTrue(roundTrip == preset, "PromptPreset 应完整往返")
            try assertTrue(roundTrip.id == preset.id && roundTrip.title == "我的预设"
                           && roundTrip.content == "你是 {{char}}。" && !roundTrip.isBuiltin,
                           "字段应保持")
        }

        suite.run("提示词预设：{{char}} / {{user}} 占位符填充") {
            var persona = Persona()
            persona.name = "小鹿"
            var identity = Identity(id: UUID(), name: "小林")
            identity.bio = "喜欢猫"
            try assertTrue(PromptComposer.fill("{{char}} 对 {{user}} 说", persona: persona,
                                               userName: identity.name) == "小鹿 对 小林 说",
                           "应替换角色名与身份名")
            try assertTrue(PromptComposer.fill("{{char}}{{char}}", persona: persona) == "小鹿小鹿",
                           "应替换所有出现")
            try assertTrue(PromptComposer.fill("{{user}}", persona: nil) == "用户",
                           "没有角色时 char 回退「角色」、user 默认「用户」")
            try assertTrue(PromptComposer.fill("{{char}}", persona: nil) == "角色",
                           "角色名缺失时 {{char}} 回退「角色」")
            var emptyName = Persona()
            emptyName.name = ""
            try assertTrue(PromptComposer.fill("{{char}}", persona: emptyName) == "角色",
                           "空角色名也应回退「角色」")
        }

        // ---- 系统提示词统一构建（对齐 Android PromptComposer + ChatViewModel） ----
        suite.run("PromptComposer：全 section 顺序快照（本地 + 深度思考）") {
            let persona = fullPersona()
            let identity = Identity(id: UUID(), name: "小林")
            var withBio = identity
            withBio.bio = "喜欢猫"
            let world = StoryWorld(title: "沙漠小镇", summary: "镇上没有电话。", personaIDs: [persona.id])
            let preset = PromptPreset(title: "测试预设", content: "你是 {{char}}，请回应 {{user}}。", isBuiltin: true)
            let prompt = PromptComposer.system(rules: "自定义规则", persona: persona, preset: preset,
                                               identity: withBio, world: world,
                                               deepThinking: true, cloud: false)
            let expected = """
            自定义规则

            # 提示词预设（测试预设）
            你是 小鹿，请回应 小林。

            # 角色设定
            你正在扮演「小鹿」。始终以这个角色的身份、口吻和立场回答，不要跳出角色，也不要提及自己是模型或 AI。
            - 人物背景：森林
            - 性格：温和
            - 语言风格：口语
            - 人物关系：朋友
            - 世界观：现代

            ## 角色补充设定
            保持简洁

            # 角色记忆
            上次聊过猫

            # 当前对话的用户身份
            用户昵称：小林
            用户自述：喜欢猫
            这些只是当前对话的身份设定，不是服务商登录账号。仅依据当前身份和当前会话历史回答，不推测其他身份的经历。

            # 所属世界观
            沙漠小镇
            镇上没有电话。
            把以上内容当作虚构剧情的共同背景。回答设定核对题时，以已给出的角色与世界观为准。地名、人名、数字和方位按原文回答；有正式写法时使用原文写法。没有依据就说明不确定。

            # 深度思考模式
            本次回答请先在心里进行逐步推理：仔细理解对方话语的表面意思与潜在情绪，权衡几种可能的回应方向后选择最合适的一种，再组织回答。回答本身保持自然、贴合角色，不要输出机械的分步推理清单或"思考过程"标签。
            """
            try assertTrue(prompt == expected, "本地全 section 快照不一致：\n\(prompt)")
        }

        suite.run("PromptComposer：空字段 / 空块整段省略") {
            var persona = Persona()
            persona.name = "甲"
            var blankPreset = PromptPreset(title: "空预设", content: "  \n  ", isBuiltin: false)
            blankPreset.id = UUID()
            let emptyWorld = StoryWorld(title: "  ", summary: "\n", personaIDs: [persona.id])
            let prompt = PromptComposer.system(rules: "", persona: persona, preset: blankPreset, identity: nil,
                                               world: emptyWorld, deepThinking: false, cloud: false)
            let expected = """
            \(PromptComposer.defaultRules)

            # 角色设定
            你正在扮演「甲」。始终以这个角色的身份、口吻和立场回答，不要跳出角色，也不要提及自己是模型或 AI。
            """
            try assertTrue(prompt == expected, "空字段应省略，实际：\n\(prompt)")
            for absent in ["# 提示词预设", "# 角色记忆", "# 当前对话的用户身份",
                           "# 所属世界观", "# 深度思考模式", "# 回复原则"] {
                try assertTrue(!prompt.contains(absent), "不应出现 \(absent)")
            }
        }

        suite.run("PromptComposer：云端回复原则与规则回退") {
            let persona = Persona.assistant
            let cloud = PromptComposer.system(
                rules: PromptComposer.androidDefaultSystemPrompt, persona: persona, preset: nil,
                identity: nil, world: nil, deepThinking: false, cloud: true)
            try assertTrue(cloud.hasPrefix(PromptComposer.cloudFallbackRules + "\n\n"),
                           "Android 旧默认规则在云端应换成回退规则，实际：\n\(cloud)")
            try assertTrue(cloud.hasSuffix("\n\n" + PromptComposer.replyPrinciples),
                           "云端末尾应追加回复原则，实际：\n\(cloud)")
            try assertTrue(PromptComposer.replyPrinciples == """
            # 回复原则
            紧扣用户最新的问题，不要无关续写或复读。涉及真实世界事实、用户经历或真实能力时，没有依据就明确说明不确定，不要编造。角色剧情可以虚构，但不要把虚构剧情当成真实事实。上下文若有乱码或复读，不要模仿这些异常回复。
            """, "回复原则文案必须与 Android 逐字一致")

            let custom = PromptComposer.system(rules: "我的云端规则", persona: persona, preset: nil,
                                               identity: nil, world: nil, deepThinking: false, cloud: true)
            try assertTrue(custom.hasPrefix("我的云端规则\n\n"), "自定义云端规则应原样保留")
            try assertTrue(custom.hasSuffix("\n\n" + PromptComposer.replyPrinciples), "自定义规则也应追加回复原则")

            let localDefault = PromptComposer.system(rules: PromptComposer.androidDefaultSystemPrompt,
                                                     persona: persona, preset: nil, identity: nil, world: nil,
                                                     deepThinking: false, cloud: false)
            try assertTrue(localDefault.hasPrefix(PromptComposer.androidDefaultSystemPrompt + "\n\n"),
                           "本地默认规则应原样保留")
            try assertTrue(!localDefault.contains("# 回复原则"), "本地不应追加云端回复原则")
        }

        suite.run("PromptComposer：深度思考在末尾、云端回复原则在世界观/深度思考之前") {
            let persona = Persona.assistant
            let local = PromptComposer.system(rules: "", persona: persona, preset: nil, identity: nil,
                                              world: nil, deepThinking: true, cloud: false)
            try assertTrue(local.hasSuffix("\n\n" + PromptComposer.deepThinkingPrompt),
                           "本地深度思考块应在末尾，实际：\n\(local)")

            let world = StoryWorld(title: "夜港", summary: "常年下雨。", personaIDs: [])
            let cloud = PromptComposer.system(rules: "", persona: persona, preset: nil, identity: nil,
                                              world: world, deepThinking: true, cloud: true)
            try assertTrue(cloud.hasSuffix("\n\n" + PromptComposer.deepThinkingPrompt),
                           "云端深度思考块应在最后，实际：\n\(cloud)")
            // Android：buildForCloud(...回复原则) + world + deepSuffix。
            guard let principles = cloud.range(of: PromptComposer.replyPrinciples),
                  let worldRange = cloud.range(of: "# 所属世界观"),
                  let deep = cloud.range(of: PromptComposer.deepThinkingPrompt) else {
                throw TestFailure("云端提示词缺少回复原则/世界观/深度思考块")
            }
            try assertTrue(principles.lowerBound < worldRange.lowerBound,
                           "回复原则应在世界观之前")
            try assertTrue(worldRange.lowerBound < deep.lowerBound,
                           "世界观应在深度思考之前")
        }

        suite.run("PromptComposer：.assistant 整串快照") {
            let local = PromptComposer.system(rules: "", persona: .assistant, preset: nil, identity: nil,
                                              world: nil, deepThinking: false, cloud: false)
            let expectedLocal = """
            \(PromptComposer.defaultRules)

            # 角色设定
            你正在扮演「Luma」。始终以这个角色的身份、口吻和立场回答，不要跳出角色，也不要提及自己是模型或 AI。

            ## 角色补充设定
            你是 Luma，一位准确、友好、简洁的助手。按用户当前使用的语言回复。
            """
            try assertTrue(local == expectedLocal, ".assistant 本地快照不一致：\n\(local)")

            let cloud = PromptComposer.system(rules: "", persona: .assistant, preset: nil, identity: nil,
                                              world: nil, deepThinking: false, cloud: true)
            let expectedCloud = """
            \(PromptComposer.cloudFallbackRules)

            # 角色设定
            你正在扮演「Luma」。始终以这个角色的身份、口吻和立场回答，不要跳出角色，也不要提及自己是模型或 AI。

            ## 角色补充设定
            你是 Luma，一位准确、友好、简洁的助手。按用户当前使用的语言回复。

            # 回复原则
            紧扣用户最新的问题，不要无关续写或复读。涉及真实世界事实、用户经历或真实能力时，没有依据就明确说明不确定，不要编造。角色剧情可以虚构，但不要把虚构剧情当成真实事实。上下文若有乱码或复读，不要模仿这些异常回复。
            """
            try assertTrue(cloud == expectedCloud, ".assistant 云端快照不一致：\n\(cloud)")
        }

        suite.run("Persona.systemPromptOverride：只在内存生效，不写入 JSON") {
            var persona = fullPersona()
            persona.systemPromptOverride = "统一构建的系统提示词"
            try assertTrue(persona.systemPrompt == "统一构建的系统提示词", "override 应优先返回")

            let encoded = try JSONEncoder().encode(persona)
            guard let object = try JSONSerialization.jsonObject(with: encoded) as? [String: Any] else {
                throw TestFailure("Persona JSON 不是对象")
            }
            try assertTrue(object["systemPromptOverride"] == nil, "override 不得持久化")
            let decoded = try JSONDecoder().decode(Persona.self, from: encoded)
            try assertTrue(decoded.systemPromptOverride == nil, "解码后 override 应为 nil")
            try assertTrue(decoded.systemPrompt.contains("人物背景：森林"),
                           "无 override 时仍回退到旧的 systemPrompt 拼装")
        }

        suite.run("Android 角色与提示词 JSON 双向转换") {
            let android = Data(#"{"schema":"luma.roles","version":1,"roles":[{"name":" 小鹿 ","systemPrompt":"简洁","greeting":"你好","avatarUri":"file:///private/avatar.jpg"}]}"#.utf8)
            let roles = try PortableProfileJSON.importRoles(android)
            try assertTrue(roles.first?.name == "小鹿" && roles.first?.instructions == "简洁", "应映射 Android 角色字段")
            try assertTrue(roles.first?.avatar == nil && roles.first?.preferredModelRef == nil, "不导入设备本地引用")
            let roleRoundTrip = try PortableProfileJSON.importRoles(PortableProfileJSON.exportRoles(roles))
            try assertTrue(roleRoundTrip.first?.greeting == "你好" && roleRoundTrip.first?.id != roles.first?.id, "角色应保留内容并创建新 ID")

            let androidPresets = Data(#"[{"title":"简短","content":"{{char}}","isBuiltin":true}]"#.utf8)
            let presets = try PortableProfileJSON.importPresets(androidPresets)
            let presetRoundTrip = try PortableProfileJSON.importPresets(PortableProfileJSON.exportPresets(presets))
            try assertTrue(presetRoundTrip.first?.content == "{{char}}" && presetRoundTrip.first?.isBuiltin == false, "导入为自定义预设并保留占位符")
        }

        // ---- 本地推理参数（对齐 Android domain/ModelSettings.kt，P1-3） ----
        suite.run("本地推理参数：默认值与 Android ModelSettings 逐项一致") {
            let settings = LocalGenerationSettings.default
            try assertTrue(settings.temperature == 0.8, "默认 temperature 应为 0.8")
            try assertTrue(settings.topP == 0.95, "默认 topP 应为 0.95")
            try assertTrue(settings.topK == 40, "默认 topK 应为 40")
            try assertTrue(settings.maxTokens == 1024, "默认 maxTokens 应为 1024")
            try assertTrue(settings.contextTokens == 4096, "默认 contextTokens 应为 4096")
            try assertTrue(settings.systemPrompt == PromptComposer.androidDefaultSystemPrompt,
                           "默认系统提示词必须与 Android LumaSettings.DEFAULT_SYSTEM_PROMPT 逐字一致")
            try assertTrue(PromptComposer.androidDefaultSystemPrompt ==
                           "You are Luma, a helpful AI assistant running fully offline on the user's phone. "
                           + "Be accurate, concise and friendly. Reply in the same language as the user "
                           + "unless asked otherwise. Use Markdown when it improves readability.",
                           "Android 默认系统提示词文案不得漂移")

            // Android ModelSettings.defaultsFor：名称含 e4b（忽略大小写）温度 0.65。
            let e4b = LocalGenerationSettings.defaults(for: "gemma-4-E4B-it")
            try assertTrue(e4b.temperature == 0.65, "E4B 默认温度应为 0.65")
            try assertTrue(e4b.topP == 0.95 && e4b.topK == 40 && e4b.maxTokens == 1024
                           && e4b.contextTokens == 4096, "E4B 只调整温度，其余默认值不变")
            try assertTrue(LocalGenerationSettings.defaults(for: "gemma-4-e4b").temperature == 0.65,
                           "e4b 匹配应忽略大小写")
            try assertTrue(LocalGenerationSettings.defaults(for: "SmolLM2-135M").temperature == 0.8,
                           "其它模型使用默认温度")

            let decoded = try JSONDecoder().decode(LocalGenerationSettings.self,
                                                   from: try JSONEncoder().encode(settings))
            try assertTrue(decoded == settings, "LocalGenerationSettings 应完整 Codable 往返")
        }

        suite.run("本地推理参数：sanitize 范围对齐 Android ModelSettings.sanitized()") {
            var wild = LocalGenerationSettings()
            wild.temperature = 9
            wild.topP = -3
            wild.topK = 0
            wild.maxTokens = 1
            wild.contextTokens = 1
            wild.systemPrompt = "  \n  "
            let low = wild.sanitized()
            try assertTrue(low.temperature == 2, "temperature 上限 2，实际 \(low.temperature)")
            try assertTrue(low.topP == 0.05, "topP 下限 0.05，实际 \(low.topP)")
            try assertTrue(low.topK == 1, "topK 下限 1，实际 \(low.topK)")
            try assertTrue(low.maxTokens == 64, "maxTokens 下限 64，实际 \(low.maxTokens)")
            try assertTrue(low.contextTokens == 1024, "contextTokens 下限 1024，实际 \(low.contextTokens)")
            try assertTrue(low.systemPrompt == LocalGenerationSettings.defaultSystemPrompt,
                           "空白系统提示词应回退 Android 默认文案")

            wild.temperature = -1
            wild.topP = 9
            wild.topK = 1_000
            wild.maxTokens = 1_000_000
            wild.contextTokens = 1_000_000
            let high = wild.sanitized()
            try assertTrue(high.temperature == 0, "temperature 下限 0，实际 \(high.temperature)")
            try assertTrue(high.topP == 1, "topP 上限 1，实际 \(high.topP)")
            try assertTrue(high.topK == 100, "topK 上限 100，实际 \(high.topK)")
            try assertTrue(high.maxTokens == 8192, "maxTokens 上限 8192，实际 \(high.maxTokens)")
            try assertTrue(high.contextTokens == 32768, "contextTokens 上限 32768，实际 \(high.contextTokens)")

            var valid = LocalGenerationSettings(temperature: 1.2, topP: 0.5, topK: 12,
                                                maxTokens: 256, contextTokens: 2048,
                                                systemPrompt: "我的本地规则")
            try assertTrue(valid.sanitized() == valid, "合法值不得被改动")
            valid.systemPrompt = "我的本地规则"
            try assertTrue(valid.sanitized().systemPrompt == "我的本地规则", "自定义系统提示词应保留")
            try assertTrue(high.sanitized() == high && low.sanitized() == low, "sanitize 必须幂等")
        }

        suite.run("LiteRT 后端：旧配置回退自动，支持 GPU 时按 GPU、CPU 尝试") {
            let legacy = try JSONDecoder().decode(LocalGenerationSettings.self,
                from: Data(#"{"temperature":0.8,"topP":0.95,"topK":40,"maxTokens":1024,"contextTokens":4096,"systemPrompt":"legacy"}"#.utf8))
            try assertTrue(legacy.effectiveBackend == .automatic, "旧配置使用自动")
            try assertTrue(legacy.effectiveBackend.attempts(supportsGPU: true) == [.gpu, .cpu], "自动先试 GPU")
            try assertTrue(LocalGenerationSettings.Backend.gpu.attempts(supportsGPU: true) == [.gpu, .cpu],
                           "GPU 出错可回退 CPU")
            try assertTrue(LocalGenerationSettings.Backend.gpu.attempts(supportsGPU: false) == [.cpu],
                           "模型不支持 GPU 时直接使用 CPU")
            try assertTrue(LocalGenerationSettings.Backend.cpu.attempts(supportsGPU: true) == [.cpu],
                           "CPU 模式不尝试 GPU")
        }

        suite.run("本地模型：旧 JSON 无 generation 解码 nil，effectiveGeneration 回退默认/ e4b") {
            // 模拟旧 chat.json 里的 LocalModel（没有 generation 键）。
            let id = UUID()
            let legacyJSON = """
            {"id":"\(id.uuidString)","name":"gemma-4-E4B-it","byteCount":128,"format":"gguf"}
            """
            let legacy = try JSONDecoder().decode(LocalModel.self, from: Data(legacyJSON.utf8))
            try assertTrue(legacy.generation == nil, "旧数据 generation 应解码为 nil")
            try assertTrue(legacy.requiresCPUFallback == nil, "旧数据应保留正常 GPU 探测")
            try assertTrue(legacy.effectiveGeneration.temperature == 0.65, "E4B 旧数据回退 0.65 温度")
            try assertTrue(legacy.effectiveGeneration.contextTokens == 4096, "其它参数回退默认值")

            let plainJSON = """
            {"id":"\(UUID().uuidString)","name":"SmolLM2-135M","byteCount":128}
            """
            let plain = try JSONDecoder().decode(LocalModel.self, from: Data(plainJSON.utf8))
            try assertTrue(plain.effectiveGeneration == .default, "非 E4B 旧数据回退 Android 默认值")

            // 已保存 generation 时以它为准（sanitize 后）。
            var custom = LocalModel(id: UUID(), name: "gemma-4-E4B-it", byteCount: 128)
            custom.generation = LocalGenerationSettings(temperature: 1.1, topP: 0.5, topK: 10,
                                                        maxTokens: 512, contextTokens: 2048,
                                                        systemPrompt: "自定义规则")
            try assertTrue(custom.effectiveGeneration.temperature == 1.1, "已保存值优先于 E4B 默认温度")
            try assertTrue(custom.effectiveGeneration.systemPrompt == "自定义规则", "已保存系统提示词应生效")

            var outOfRange = custom
            outOfRange.generation?.temperature = 99
            try assertTrue(outOfRange.effectiveGeneration.temperature == 2,
                           "effectiveGeneration 读路径也应 sanitize")

            let decoded = try JSONDecoder().decode(LocalModel.self,
                                                   from: try JSONEncoder().encode(custom))
            try assertTrue(decoded.generation == custom.generation, "generation 应随 LocalModel 持久化往返")
            let plainObject = try JSONSerialization.jsonObject(
                with: JSONEncoder().encode(plain)) as? [String: Any]
            try assertTrue(plainObject?["generation"] == nil, "nil generation 不写入 JSON（旧数据兼容）")
        }

        // ---- 上下文窗口裁剪（对齐 Android LiteRtLmEngineManager.trimSeedMessages，P1-4） ----
        suite.run("ContextWindow：空历史与预算内短历史原样返回") {
            try assertTrue(ContextWindow.trim([], maxContextTokens: 4096).isEmpty, "空历史应返回空")
            let short = [
                ChatMessage(role: .user, text: "你好"),
                ChatMessage(role: .assistant, text: "你好呀"),
                ChatMessage(role: .user, text: "今天怎么样？")
            ]
            try assertTrue(ContextWindow.trim(short, maxContextTokens: 4096) == short,
                           "预算内的短历史不应被裁剪")
            try assertTrue(ContextWindow.trim(short, maxContextTokens: 4096, reservedSystemChars: 10) == short,
                           "预留少量 system 预算时短历史仍应原样返回")
            let single = [ChatMessage(role: .user, text: "只说一句话")]
            try assertTrue(ContextWindow.trim(single, maxContextTokens: 1024) == single,
                           "单条 user 消息应保留")
        }

        suite.run("ContextWindow：长会话保留最近连续历史，首条必须是 user") {
            // 交替构造 (assistant, user) 开头，确保裁剪后需要丢弃开头的 assistant。
            var messages: [ChatMessage] = []
            for index in 0..<400 {
                let role: ChatMessage.Role = index % 2 == 1 ? .user : .assistant
                messages.append(ChatMessage(role: role, text: String(repeating: "字", count: 40)))
            }
            let trimmed = ContextWindow.trim(messages, maxContextTokens: 4096)
            try assertTrue(!trimmed.isEmpty, "长会话裁剪后不能为空")
            try assertTrue(trimmed.first?.role == .user, "裁剪后首条必须是 user，实际 \(String(describing: trimmed.first?.role))")
            try assertTrue(trimmed.last?.id == messages.last?.id, "必须保留最新一条消息")
            try assertTrue(trimmed.count < messages.count, "超出预算的历史必须被裁剪")
            let keptIDs = Set(trimmed.map(\.id))
            try assertTrue(messages.suffix(trimmed.count).allSatisfy { keptIDs.contains($0.id) },
                           "保留的应是连续最近历史后缀")
            let budget = Int(4096 * 1.6)
            let used = trimmed.reduce(0) { $0 + $1.text.count + 8 }
            try assertTrue(used <= budget, "裁剪后估算字符数 \(used) 不应超过预算 \(budget)")

            // 系统提示词预留会进一步压缩历史。
            let reserved = ContextWindow.trim(messages, maxContextTokens: 4096, reservedSystemChars: 5000)
            try assertTrue(reserved.count < trimmed.count, "预留 system 预算后应保留更少历史")
            try assertTrue(reserved.first?.role == .user && reserved.last?.id == messages.last?.id,
                           "预留预算后仍须首条 user、保留最新消息")

            // 自定义 charsPerToken 与 lower-bound 1024：参数可调且不会除零。
            let tiny = ContextWindow.trim(messages, maxContextTokens: 1, charsPerToken: 0,
                                          reservedSystemChars: 100_000)
            try assertTrue(tiny.count == 1 && tiny.first?.id == messages.last?.id,
                           "非法 charsPerToken 回退默认值；预留超预算时只保留最新一条")
        }

        suite.run("ContextWindow：单条超预算仍保留最新，全 assistant 丢弃，开头 assistant 被丢") {
            let huge = ChatMessage(role: .user, text: String(repeating: "长", count: 10_000))
            try assertTrue(ContextWindow.trim([huge], maxContextTokens: 1024) == [huge],
                           "单条超过预算时仍应保留最新一条（Android 行为）")
            let assistants = [ChatMessage(role: .assistant, text: "开场白"),
                              ChatMessage(role: .assistant, text: "第二条")]
            try assertTrue(ContextWindow.trim(assistants, maxContextTokens: 4096).isEmpty,
                           "全 assistant 历史应被清空，避免以 assistant 开头")
            let greetingThenUser = [ChatMessage(role: .assistant, text: "你好，有什么我可以帮你？"),
                                    ChatMessage(role: .user, text: "帮我写一句话")]
            let trimmed = ContextWindow.trim(greetingThenUser, maxContextTokens: 4096)
            try assertTrue(trimmed.map(\.role) == [.user], "应丢弃开头的开场白 assistant")
            try assertTrue(trimmed.first?.id == greetingThenUser.last?.id, "应保留本轮 user 消息")
        }

        // ---- 会话列表预览 / 相对时间 / 搜索 / 日期头（P2-1，对齐 Android HomeScreen/Formatters/ChatScreen） ----
        suite.run("Conversation.previewText：最后一条有正文消息、思考过滤与空会话提示") {
            let personaID = UUID()
            func conversation(_ messages: [ChatMessage]) -> Conversation {
                Conversation(personaID: personaID, messages: messages)
            }
            try assertTrue(conversation([]).previewText == "轻点开始对话", "空会话应显示开始对话提示")
            var empty = conversation([ChatMessage(role: .assistant, text: "")])
            try assertTrue(empty.previewText == "轻点开始对话", "只有空正文消息时也应回退提示")
            empty.messages = [ChatMessage(role: .user, text: "第一行\n第二行  "),
                              ChatMessage(role: .assistant, text: "回复\n换行  ")]
            try assertTrue(empty.previewText == "回复 换行",
                           "换行应压成空格并去首尾空白，实际 \(empty.previewText)")
            empty.messages = [ChatMessage(role: .assistant,
                                          text: "开头<THINK>隐藏思考</THINK>正文\n第二行")]
            try assertTrue(empty.previewText == "开头正文 第二行",
                           "助手预览应过滤思考标签，实际 \(empty.previewText)")
            empty.messages.append(ChatMessage(role: .user, text: ""))
            try assertTrue(empty.previewText == "开头正文 第二行",
                           "空正文消息应跳过并回退到更早的有正文消息，实际 \(empty.previewText)")
            empty.messages = [ChatMessage(role: .assistant, text: "<THINK>只有思考</THINK>")]
            try assertTrue(empty.previewText == "轻点开始对话",
                           "过滤后没有正文时应回退提示，实际 \(empty.previewText)")
            var previewRaw = conversation([ChatMessage(role: .assistant, text: "<think>思考</think>")])
            try assertTrue(previewRaw.previewRawText == nil, "原始预览为空时返回 nil（搜索不匹配提示文案）")
            previewRaw.messages = [ChatMessage(role: .user, text: "正文")]
            try assertTrue(previewRaw.previewRawText == "正文", "用户消息预览不应过滤思考标签")
        }

        suite.run("Conversation.relativeTimeText：逐字对齐 Android formatRelativeTime") {
            let calendar = utcCalendar()
            let now = calendar.date(from: DateComponents(year: 2026, month: 11, day: 8,
                                                         hour: 15, minute: 30))!
            let locale = Locale(identifier: "en_US_POSIX")
            func text(offsetSeconds: TimeInterval) -> String {
                var conversation = Conversation(personaID: UUID())
                conversation.updatedAt = now.addingTimeInterval(-offsetSeconds)
                return conversation.relativeTimeText(now: now, calendar: calendar, locale: locale)
            }
            try assertTrue(text(offsetSeconds: 0) == "刚刚", "同一时刻应显示刚刚")
            try assertTrue(text(offsetSeconds: 30) == "刚刚", "30 秒内应显示刚刚")
            try assertTrue(text(offsetSeconds: 59) == "刚刚", "59 秒仍应显示刚刚")
            try assertTrue(text(offsetSeconds: 60) == "1 分钟前", "60 秒应显示 1 分钟前")
            try assertTrue(text(offsetSeconds: 3_599) == "59 分钟前", "3599 秒应显示 59 分钟前")
            try assertTrue(text(offsetSeconds: 3_600) == "14:30", "<1h 应显示 HH:mm，实际 \(text(offsetSeconds: 3_600))")
            try assertTrue(text(offsetSeconds: 86_399) == "15:30",
                           "<24h 应显示 HH:mm，实际 \(text(offsetSeconds: 86_399))")
            try assertTrue(text(offsetSeconds: 86_400) == "昨天", "24h 应显示昨天")
            try assertTrue(text(offsetSeconds: 172_799) == "昨天", "48h 内应显示昨天")
            try assertTrue(text(offsetSeconds: 172_800) == "11-06",
                           "超过 48h 应显示 MM-dd，实际 \(text(offsetSeconds: 172_800))")
            var epoch = Conversation(personaID: UUID())
            epoch.updatedAt = Date(timeIntervalSince1970: 0)
            try assertTrue(epoch.relativeTimeText(now: now, calendar: calendar, locale: locale).isEmpty,
                           "时间戳 <= 0 应返回空串")
        }

        suite.run("搜索匹配：标题/预览/角色名大小写不敏感、空白查询不过滤") {
            var conversation = Conversation(personaID: UUID(),
                                            messages: [ChatMessage(role: .user, text: "Hello World")])
            let personaName = "Luma"
            try assertTrue(ConversationSearch.matches(conversation, personaName: personaName, query: ""),
                           "空查询应全部命中")
            try assertTrue(ConversationSearch.matches(conversation, personaName: personaName, query: "   "),
                           "纯空白查询应全部命中")
            try assertTrue(ConversationSearch.matches(conversation, personaName: personaName, query: "hello"),
                           "标题匹配应大小写不敏感")
            try assertTrue(ConversationSearch.matches(conversation, personaName: personaName, query: "WORLD"),
                           "标题匹配应大小写不敏感")
            try assertTrue(ConversationSearch.matches(conversation, personaName: personaName, query: "luma"),
                           "角色名匹配应大小写不敏感")
            try assertTrue(!ConversationSearch.matches(conversation, personaName: personaName, query: "不存在"),
                           "不包含的查询不应命中")
            conversation.messages = [ChatMessage(role: .user, text: "标题"),
                                     ChatMessage(role: .assistant, text: "今天天气不错")]
            try assertTrue(ConversationSearch.matches(conversation, personaName: nil, query: "天气"),
                           "最后一条预览也应参与匹配")
            conversation.messages = []
            try assertTrue(!ConversationSearch.matches(conversation, personaName: nil, query: "轻点开始对话"),
                           "空会话不应匹配开始对话提示文案（对齐 Android preview 为空）")
        }

        suite.run("日期头：同日省略、今天/昨天/更早格式与跨天分组") {
            let calendar = utcCalendar()
            let locale = Locale(identifier: "en_US_POSIX")
            let now = calendar.date(from: DateComponents(year: 2026, month: 11, day: 8,
                                                         hour: 15, minute: 30))!
            func day(_ day: Int, _ hour: Int = 10) -> Date {
                calendar.date(from: DateComponents(year: 2026, month: 11, day: day, hour: hour))!
            }
            try assertTrue(ChatTimeline.shouldShowDateHeader(previous: nil, current: day(8), calendar: calendar),
                           "首条消息应显示日期头")
            try assertTrue(!ChatTimeline.shouldShowDateHeader(previous: day(8, 9), current: day(8, 20),
                                                              calendar: calendar),
                           "同一天后续消息不应显示日期头")
            try assertTrue(ChatTimeline.shouldShowDateHeader(previous: day(7, 23), current: day(8, 1),
                                                             calendar: calendar),
                           "跨天后应显示日期头")
            try assertTrue(!ChatTimeline.shouldShowDateHeader(previous: day(8), current: nil,
                                                              calendar: calendar),
                           "无创建时间的消息不应显示日期头")
            try assertTrue(ChatTimeline.dateHeaderText(for: day(8), now: now, calendar: calendar, locale: locale) == "今天",
                           "今天应显示「今天」")
            try assertTrue(ChatTimeline.dateHeaderText(for: day(7), now: now, calendar: calendar, locale: locale) == "昨天",
                           "昨天应显示「昨天」")
            let older = ChatTimeline.dateHeaderText(for: day(1), now: now, calendar: calendar, locale: locale)
            try assertTrue(older == "Sun, Nov 1", "更早日期应按 Android EEE, MMM d 格式，实际 \(older)")

            var first = ChatMessage(role: .assistant, text: "开场白")
            first.createdAt = day(7, 22)
            var second = ChatMessage(role: .user, text: "你好")
            second.createdAt = day(8, 9)
            var third = ChatMessage(role: .assistant, text: "在")
            third.createdAt = day(8, 10)
            let entries = ChatTimeline.entries(for: [first, second, third], now: now,
                                               calendar: calendar, locale: locale)
            try assertTrue(entries.map(\.dateHeader) == ["昨天", "今天", nil],
                           "应按天插入日期头且同日省略，实际 \(entries.map { $0.dateHeader ?? "nil" })")
            try assertTrue(entries.map(\.message.id) == [first.id, second.id, third.id],
                           "日期头配对后的消息顺序与 id 不应改变")

            var undated = ChatMessage(role: .user, text: "旧消息")
            undated.createdAt = nil
            let undatedEntries = ChatTimeline.entries(for: [undated, second], now: now,
                                                      calendar: calendar, locale: locale)
            try assertTrue(undatedEntries.map(\.dateHeader) == [nil, "今天"],
                           "无创建时间的消息不显示日期头，但不影响后续跨天判断")
        }

        suite.run("空会话欢迎页：文案逐字对齐 Android strings.xml 且固定 3 条建议") {
            try assertTrue(ChatWelcome.title == "聊聊今天吧", "标题应逐字对齐 welcome_title")
            try assertTrue(ChatWelcome.subtitle == "一个想法，一件小事，或一句想说的话。",
                           "副标题应逐字对齐 welcome_subtitle")
            try assertTrue(ChatWelcome.suggestions.count == 3, "建议应固定为 3 条")
            try assertTrue(ChatWelcome.suggestions == [
                "今天过得怎么样？",
                "我有一个想法，想听听你的意见",
                "陪我随便聊一会儿吧"
            ], "建议文案与顺序应逐字对齐 welcome_suggest_1..3，实际 \(ChatWelcome.suggestions)")
            try assertTrue(ChatWelcome.privacyLocal
                           == "本地模式 · 对话只保存在你的设备上\n也可在设置中接入自己的云端 API。",
                           "本地隐私文案应逐字对齐 privacy_local")
            try assertTrue(ChatWelcome.privacyCloud
                           == "您正在使用API方式接入大模型\n本app不收集任何数据，但您的数据可能会被模型提供商使用，请注意",
                           "云端隐私文案应逐字对齐 privacy_api")
            try assertTrue(ChatWelcome.privacy(cloud: false) == ChatWelcome.privacyLocal,
                           "本地目标应选择 privacy_local")
            try assertTrue(ChatWelcome.privacy(cloud: true) == ChatWelcome.privacyCloud,
                           "云端目标应选择 privacy_api")
        }

        // ---- E4：云端默认采样参数（对齐 Android ModelSettings.kt:10-13） ----
        suite.run("GenerationParameters.androidDefault：对齐 Android ModelSettings 默认值") {
            let android = GenerationParameters.androidDefault
            try assertTrue(android.temperature == 0.8, "temperature 应为 0.8，实际 \(android.temperature)")
            try assertTrue(android.topP == 0.95, "topP 应为 0.95，实际 \(android.topP)")
            try assertTrue(android.maxTokens == 1024, "maxTokens 应为 1024，实际 \(android.maxTokens)")
            // `default` 保持不变：旧连接的「nil 不下发」兼容逻辑与既有 LogicTests 断言依赖它。
            try assertTrue(GenerationParameters.default.temperature == 0.7
                           && GenerationParameters.default.maxTokens == 2048
                           && GenerationParameters.default.topP == 1.0,
                           "default 不得被 androidDefault 影响")
            try assertTrue(android != GenerationParameters.default, "androidDefault 必须与 default 区分")
        }

        // ---- E11：错误分类与 HTTP body 摘要（对齐 Android friendlyError / friendlyHttpError） ----
        suite.run("ChatErrorText.friendlyLocal：内存/上下文/空白/兜底四类") {
            try assertTrue(ChatErrorText.friendlyLocal("Out of Memory: failed to allocate context")
                           == "内存不足，生成中断。请关闭其他应用或换用更小的模型。",
                           "memory/alloc 应映射内存不足")
            try assertTrue(ChatErrorText.friendlyLocal("allocate tensor failed")
                           == "内存不足，生成中断。请关闭其他应用或换用更小的模型。",
                           "alloc 应映射内存不足")
            for raw in ["context window exceeded", "too many tokens", "KV cache overflow"] {
                try assertTrue(ChatErrorText.friendlyLocal(raw)
                               == "上下文已超出模型的容量，请清空对话或缩短输入后重试。",
                               "「\(raw)」应映射上下文超限")
            }
            try assertTrue(ChatErrorText.friendlyLocal("  \n ") == "生成失败，请重试。",
                           "空白应回退通用文案")
            try assertTrue(ChatErrorText.friendlyLocal("decode failure") == "生成失败：decode failure",
                           "其它错误应保留原因")
            try assertTrue(ChatErrorText.friendlyLocal(String(repeating: "错", count: 500))
                           == "生成失败：" + String(repeating: "错", count: 200),
                           "兜底文案应截断 200 字")
        }

        suite.run("ChatErrorText.friendlyHTTP：状态码映射、body 摘要、截断与脱敏") {
            try assertTrue(ChatErrorText.friendlyHTTP(status: 401, body: nil)
                           == "API key invalid or unauthorized", "401")
            try assertTrue(ChatErrorText.friendlyHTTP(status: 403, body: nil)
                           == "Access to this model is forbidden", "403")
            try assertTrue(ChatErrorText.friendlyHTTP(status: 404, body: nil)
                           == "Endpoint or model not found", "404")
            try assertTrue(ChatErrorText.friendlyHTTP(status: 429, body: nil)
                           == "Rate limit or quota exceeded", "429")
            try assertTrue(ChatErrorText.friendlyHTTP(status: 302, body: nil)
                           == "Redirect refused; credentials will not be forwarded", "3xx")
            try assertTrue(ChatErrorText.friendlyHTTP(status: 503, body: nil)
                           == "Service error (503)", "5xx")
            try assertTrue(ChatErrorText.friendlyHTTP(status: 418, body: nil) == "HTTP 418", "其它状态码")

            let json = "{\"error\":{\"message\":\"bad key sk-secret\"}}"
            let redacted = ChatErrorText.friendlyHTTP(status: 401, body: json, apiKey: "sk-secret")
            try assertTrue(redacted == "API key invalid or unauthorized: bad key [redacted]",
                           "应追加 JSON error.message 并脱敏，实际 \(redacted)")
            try assertTrue(ChatErrorText.friendlyHTTP(status: 500, body: "{\"message\":\"plain message\"}")
                           == "Service error (500): plain message", "应支持顶层 message")
            try assertTrue(ChatErrorText.friendlyHTTP(status: 500, body: "boom\nline2")
                           == "Service error (500): boom line2", "纯文本应压成一行")
            try assertTrue(ChatErrorText.bodySummary("a\u{07}b", apiKey: "") == "a b",
                           "控制字符应替换为空格")
            try assertTrue(ChatErrorText.friendlyHTTP(status: 500, body: "  \n  ") == "Service error (500)",
                           "空白 body 不应追加冒号")
            let huge = "x" + String(repeating: "y", count: 500)
            try assertTrue(ChatErrorText.friendlyHTTP(status: 500, body: huge)
                           == "Service error (500): " + "x" + String(repeating: "y", count: 239),
                           "body 摘要应截断 240 字")
        }

        suite.run("CloudChat.Failure.http：错误描述含状态码与脱敏摘要") {
            let failure = CloudChat.Failure.http(401, "bad key [redacted]")
            try assertTrue(failure.localizedDescription
                           == "云端请求失败（HTTP 401）：API key invalid or unauthorized: bad key [redacted]",
                           "实际 \(failure.localizedDescription)")
            try assertTrue(CloudChat.Failure.http(500, nil).localizedDescription
                           == "云端请求失败（HTTP 500）：Service error (500)", "无摘要时只显示状态码文案")
        }

        // ---- C3：本地模型图片策略（对齐 Android ChatViewModel 本地图片占位） ----
        suite.run("LocalImagePolicy：占位文案、注入范围与幂等") {
            try assertTrue(LocalImagePolicy.unsupportedPlaceholder
                           == "（本地接口不支持读取图片。请明确说明无法看图，不要猜测图片中的任何内容）",
                           "占位文案必须与 Android 逐字一致")
            try assertTrue(LocalImagePolicy.promptText("你好", hasImages: false) == "你好",
                           "没有图片不应改动正文")
            try assertTrue(LocalImagePolicy.promptText("你好", hasImages: true)
                           == LocalImagePolicy.unsupportedPlaceholder + "\n你好",
                           "有图片应注入前缀")
            let once = LocalImagePolicy.promptText("你好", hasImages: true)
            try assertTrue(LocalImagePolicy.promptText(once, hasImages: true) == once,
                           "重复应用不得重复注入")

            let attachment = ImageAttachment(filename: "fixture.png")
            let earlier = ChatMessage(role: .user, text: "更早的图片", attachments: [attachment])
            let textOnly = ChatMessage(role: .user, text: "纯文字")
            let latest = ChatMessage(role: .user, text: "最新图片", attachments: [attachment])
            let messages = [earlier, textOnly, latest]
            let applied = LocalImagePolicy.applying(messages, supportsVision: false)
            try assertTrue(applied[0].text == "更早的图片", "只改最后一条带附件的 user 消息")
            try assertTrue(applied[1].text == "纯文字", "纯文字消息不得改动")
            try assertTrue(applied[2].text == LocalImagePolicy.unsupportedPlaceholder + "\n最新图片",
                           "最新图片正文应注入占位提示")
            try assertTrue(LocalImagePolicy.applying(applied, supportsVision: false) == applied,
                           "applying 必须幂等")
            try assertTrue(LocalImagePolicy.applying(messages, supportsVision: true) == messages,
                           "LiteRT 视觉模型应原样直传")
            try assertTrue(LocalImagePolicy.applying([textOnly], supportsVision: false) == [textOnly],
                           "无附件时原样返回")
        }

        // MARK: - 应用内语言切换（对齐 Android util/AppLanguage.kt）

        suite.run("应用内语言：三态取值与 Android AppLanguage 常量一致") {
            try assertTrue(AppLanguage.system.rawValue == "system", "跟随系统常量")
            try assertTrue(AppLanguage.zh.rawValue == "zh", "中文常量")
            try assertTrue(AppLanguage.en.rawValue == "en", "英文常量")
            try assertTrue(AppLanguage.allCases.count == 3, "只提供三档语言")
            try assertTrue(L10n.storageKey == "ui_language", "持久化 key 与 Android SharedPreferences 同名")
        }

        suite.run("应用内语言：显式中/英不依赖系统语言") {
            try assertTrue(L10n.resolved(.zh, preferredLanguages: ["en-US"]) == .zh,
                           "选中中文时英文系统仍显示中文")
            try assertTrue(L10n.resolved(.en, preferredLanguages: ["zh-Hans-CN"]) == .en,
                           "选中英文时中文系统仍显示英文")
        }

        suite.run("应用内语言：跟随系统按 Android 资源回退规则解析") {
            try assertTrue(L10n.resolved(.system, preferredLanguages: ["en-US"]) == .en,
                           "英文系统 → 英文（values-en）")
            try assertTrue(L10n.resolved(.system, preferredLanguages: ["en", "zh-Hans"]) == .en,
                           "en 前缀也命中英文")
            try assertTrue(L10n.resolved(.system, preferredLanguages: ["zh-Hans-JP", "ja-JP"]) == .zh,
                           "中文系统 → 中文（values 默认）")
            try assertTrue(L10n.resolved(.system, preferredLanguages: ["ja-JP"]) == .zh,
                           "其它语言回落到默认中文资源")
            try assertTrue(L10n.resolved(.system, preferredLanguages: []) == .zh,
                           "无首选语言时回落到默认中文资源")
        }

        suite.run("应用内语言：中文返回源文案、英文返回译文、缺项回退中文") {
            try assertTrue(L10n.text("对话", language: .zh) == "对话", "中文模式逐字保留硬编码文案")
            try assertTrue(L10n.text("对话", language: .en) == "Chats", "英文模式取字符串表")
            try assertTrue(L10n.text("朋友圈", language: .en) == "Moments", "朋友圈 tab 英文")
            try assertTrue(L10n.text("未收录的按钮", language: .en) == "未收录的按钮",
                           "未翻译的条目回退中文，界面不空白")
        }

        suite.run("应用内语言：字符串表完整性") {
            try assertTrue(!L10n.english.isEmpty, "英文表不能为空")
            try assertTrue(L10n.english.values.allSatisfy({ !$0.isEmpty }), "英文译文不能为空串")
            let intentional = Set(["简体中文", "English", "PRO", "LumaLocal"])
            let untranslated = L10n.english.filter { $0.key == $0.value && !intentional.contains($0.key) }
            try assertTrue(untranslated.isEmpty, "除语言名/品牌词外不得有未翻译条目：\(untranslated.keys.joined(separator: ", "))")
        }

        suite.run("应用内语言：高频页面关键文案必须有英文") {
            let required = [
                "对话", "角色", "本地模型", "云端", "朋友圈", "我的", "设置",
                "新对话", "聊聊今天吧", "输入消息", "在线下载", "下载", "添加连接",
                "会员中心", "兑换码", "备份与恢复", "数据与备份", "语言 / Language"
            ]
            for key in required {
                try assertTrue(L10n.english[key] != nil, "缺少英文文案：\(key)")
            }
        }

        suite.run("应用内语言：语言选项名不翻译，系统项随界面语言") {
            try assertTrue(L10n.optionTitle(.zh, language: .en) == "简体中文", "语言名不翻译")
            try assertTrue(L10n.optionTitle(.en, language: .zh) == "English", "语言名不翻译")
            try assertTrue(L10n.optionTitle(.system, language: .zh) == "跟随系统", "中文界面")
            try assertTrue(L10n.optionTitle(.system, language: .en) == "Follow system", "英文界面")
        }

        suite.run("应用内语言：带占位符的文案按生效语言格式化") {
            try assertTrue(L10n.format("已生成 %d 条角色动态。", language: .zh, 3) == "已生成 3 条角色动态。",
                           "中文占位符可用")
            try assertTrue(L10n.format("已生成 %d 条角色动态。", language: .en, 3) == "已生成 3 条角色动态。",
                           "未收录模板回退中文但仍可格式化")
        }

        // MARK: - 独立记忆（手动闭环）

        suite.run("独立记忆：条目 JSON 往返与旧档缺字段解码兼容") {
            let id = UUID()
            let personaID = UUID()
            let entry = MemoryEntry(id: id, identityID: Identity.defaultID,
                                    personaID: personaID, text: "  喜欢  猫  ",
                                    createdAt: Date(timeIntervalSince1970: 100))
            let saved = try JSONEncoder().encode(entry)
            let back = try JSONDecoder().decode(MemoryEntry.self, from: saved)
            try assertTrue(back.id == id && back.personaID == personaID && back.text == "  喜欢  猫  ",
                           "往返保持字段原值")
            let legacyJSON = "{\"id\":\"\(id.uuidString)\",\"text\":\"旧条目\"}".data(using: .utf8)!
            let legacy = try JSONDecoder().decode(MemoryEntry.self, from: legacyJSON)
            try assertTrue(legacy.identityID == Identity.defaultID && legacy.source == .manual,
                           "缺身份/来源字段回退默认身份与手动")
            try assertTrue(legacy.personaID == nil && legacy.worldID == nil, "缺绑定字段视为通用")
            try assertTrue(legacy.createdAt == Date(timeIntervalSince1970: 0)
                           && legacy.updatedAt == legacy.createdAt, "缺时间字段不抛错")
        }

        suite.run("独立记忆：旧 chat.json 无 memories 键仍保留 Persona.memory") {
            var persona = Persona()
            persona.name = "小鹿"
            persona.memory = "上次聊过猫"
            // 旧版 ChatData 没有 memories 字段：用现有编码器生成同构的旧档字节。
            let json = try JSONEncoder().encode(ChatData(personas: [persona]))
            try assertTrue(!String(decoding: json, as: UTF8.self).contains("memories"),
                           "夹具确实是「无 memories 键」的旧档")
            let old = try JSONDecoder().decode(ChatData.self, from: json)
            try assertTrue(old.memories == nil, "旧档没有独立记忆键")
            try assertTrue(old.personas.first?.memory == "上次聊过猫", "既有角色记忆不丢失")
            let reopened = try JSONDecoder().decode(ChatData.self, from: try JSONEncoder().encode(old))
            try assertTrue(reopened.personas.first?.memory == "上次聊过猫", "回写后仍然保留")
        }

        suite.run("独立记忆：归属校验拒绝跨身份、未知对象与角色/世界观错配") {
            let identity = UUID(), other = UUID(), role = UUID(), world = UUID()
            let w = StoryWorld(id: world, title: "世界 A", personaIDs: [role])
            let otherWorld = StoryWorld(id: UUID(), title: "世界 B", personaIDs: [])
            let valid = MemoryEntry(identityID: identity, text: "记住")
            try assertTrue(MemoryPolicy.validate(valid, identityID: identity, personaIDs: [role], worlds: [w]) == .valid,
                           "通用条目合法")
            try assertTrue(MemoryPolicy.validate(valid, identityID: other, personaIDs: [role], worlds: [w]) == .foreignIdentity,
                           "跨身份拒绝")
            try assertTrue(MemoryPolicy.validate(MemoryEntry(identityID: identity, text: "  "),
                                                 identityID: identity, personaIDs: [role], worlds: [w]) == .emptyText,
                           "空文本拒绝")
            try assertTrue(MemoryPolicy.validate(MemoryEntry(identityID: identity, personaID: UUID(), text: "x"),
                                                 identityID: identity, personaIDs: [role], worlds: [w]) == .unknownPersona,
                           "未知角色拒绝")
            try assertTrue(MemoryPolicy.validate(MemoryEntry(identityID: identity, worldID: UUID(), text: "x"),
                                                 identityID: identity, personaIDs: [role], worlds: [w]) == .unknownWorld,
                           "未知世界观拒绝")
            try assertTrue(MemoryPolicy.validate(MemoryEntry(identityID: identity, personaID: role,
                                                             worldID: world, text: "x"),
                                                 identityID: identity, personaIDs: [role], worlds: [w]) == .valid,
                           "角色属于世界观合法")
            try assertTrue(MemoryPolicy.validate(MemoryEntry(identityID: identity, personaID: role,
                                                             worldID: otherWorld.id, text: "x"),
                                                 identityID: identity, personaIDs: [role],
                                                 worlds: [w, otherWorld]) == .personaNotInWorld,
                           "角色不在所选世界观内拒绝")
        }

        suite.run("独立记忆：作用域匹配按身份/角色/世界观过滤并稳定去重") {
            let fix = MemoryFixture()
            let duplicate = MemoryEntry(identityID: fix.identity, text: "  通用：喜欢茶  ",
                                        createdAt: Date(timeIntervalSince1970: 7))
            let entries = fix.entries + [duplicate]
            let forA = MemoryScope.matching(entries, identityID: fix.identity,
                                            personaID: fix.roleA, worldID: fix.worldA)
            try assertTrue(forA.map(\.text) == ["通用：喜欢茶", "角色 A 专属", "世界观 A 专属"],
                           "只注入匹配条目、按时间稳定排序且去重，实际 \(forA.map(\.text))")
            let forB = MemoryScope.matching(entries, identityID: fix.identity,
                                            personaID: fix.roleB, worldID: fix.worldB)
            try assertTrue(forB.map(\.text) == ["通用：喜欢茶", "世界观 B 专属", "角色 B 专属"],
                           "角色 B / 世界观 B 只见自己的条目，实际 \(forB.map(\.text))")
            let noWorld = MemoryScope.matching(entries, identityID: fix.identity,
                                               personaID: fix.roleA, worldID: nil)
            try assertTrue(noWorld.map(\.text) == ["通用：喜欢茶", "角色 A 专属"],
                           "无世界观时不注入世界观专属条目")
            let switched = MemoryScope.matching(entries, identityID: fix.other,
                                                personaID: fix.roleA, worldID: fix.worldA)
            try assertTrue(switched.map(\.text) == ["另一身份"], "切换身份后完全隔离")
        }

        suite.run("独立记忆：PromptComposer 只注入匹配条目并保留旧角色记忆") {
            let fix = MemoryFixture()
            var persona = fullPersona()
            persona.id = fix.roleA
            let prompt = PromptComposer.system(rules: "", persona: persona, preset: nil, identity: nil,
                                               world: fix.world, deepThinking: false, cloud: false,
                                               memories: fix.entries, activeIdentityID: fix.identity)
            try assertTrue(prompt.contains("# 角色记忆\n上次聊过猫"), "旧 Persona.memory 仍注入")
            try assertTrue(prompt.contains("# 独立记忆"), "新增独立记忆块")
            try assertTrue(prompt.contains("角色 A 专属") && prompt.contains("世界观 A 专属"),
                           "匹配条目进入提示词")
            try assertTrue(!prompt.contains("角色 B 专属") && !prompt.contains("世界观 B 专属")
                           && !prompt.contains("另一身份"), "不匹配条目不进入提示词")
            guard let legacy = prompt.range(of: "# 角色记忆"),
                  let scoped = prompt.range(of: "# 独立记忆"),
                  let world = prompt.range(of: "# 所属世界观") else {
                throw TestFailure("缺少提示词分块")
            }
            try assertTrue(legacy.lowerBound < scoped.lowerBound && scoped.lowerBound < world.lowerBound,
                           "角色记忆 → 独立记忆 → 世界观顺序")
            let empty = PromptComposer.system(rules: "", persona: persona, preset: nil, identity: nil,
                                              world: fix.world, deepThinking: false, cloud: false)
            try assertTrue(!empty.contains("# 独立记忆"), "无记忆时整段省略，既有调用点行为不变")
        }

        suite.run("独立记忆：不同角色、不同世界观与身份切换的请求互不串档") {
            let fix = MemoryFixture()
            var personaA = fullPersona(); personaA.id = fix.roleA
            var personaB = fullPersona(); personaB.id = fix.roleB
            let worldB = StoryWorld(id: fix.worldB, title: "世界 B", personaIDs: [fix.roleB])
            let promptA = PromptComposer.system(rules: "", persona: personaA, preset: nil, identity: nil,
                                                world: fix.world, deepThinking: false, cloud: false,
                                                memories: fix.entries, activeIdentityID: fix.identity)
            let promptB = PromptComposer.system(rules: "", persona: personaB, preset: nil, identity: nil,
                                                world: worldB, deepThinking: false, cloud: false,
                                                memories: fix.entries, activeIdentityID: fix.identity)
            try assertTrue(promptA.contains("角色 A 专属") && !promptA.contains("角色 B 专属"),
                           "角色 A 专属记忆不进入角色 B 的请求，反之亦然")
            try assertTrue(promptA.contains("世界观 A 专属") && !promptA.contains("世界观 B 专属"),
                           "世界观 A 专属记忆不进入世界观 B 的请求")
            try assertTrue(promptB.contains("角色 B 专属") && !promptB.contains("角色 A 专属"),
                           "角色 B 请求只含自己的角色记忆")
            try assertTrue(promptB.contains("世界观 B 专属") && !promptB.contains("世界观 A 专属"),
                           "世界观 B 请求只含自己的世界观记忆")
            let switched = PromptComposer.system(rules: "", persona: personaA, preset: nil, identity: nil,
                                                 world: fix.world, deepThinking: false, cloud: false,
                                                 memories: fix.entries, activeIdentityID: fix.other)
            try assertTrue(!switched.contains("角色 A 专属") && !switched.contains("通用：喜欢茶"),
                           "切换身份后旧身份记忆完全不进入")
            try assertTrue(switched.contains("另一身份"), "只注入新身份自己的记忆")
        }

        suite.run("独立记忆：去重键按身份+角色+世界观+归一文本计算") {
            let fix = MemoryFixture()
            let a = MemoryEntry(identityID: fix.identity, text: "  喜欢  猫  ")
            let b = MemoryEntry(identityID: fix.identity, text: "喜欢 猫")
            try assertTrue(MemoryPolicy.dedupeKey(a) == MemoryPolicy.dedupeKey(b), "空白归一")
            try assertTrue(MemoryPolicy.isDuplicate(b, among: [a]), "同作用域重复被识别")
            let roleEntry = MemoryEntry(identityID: fix.identity, personaID: fix.roleA, text: "喜欢 猫")
            try assertTrue(!MemoryPolicy.isDuplicate(roleEntry, among: [a]), "不同角色不算重复")
            let otherEntry = MemoryEntry(identityID: fix.other, text: "喜欢 猫")
            try assertTrue(!MemoryPolicy.isDuplicate(otherEntry, among: [a]), "不同身份不算重复")
            let sanitized = MemoryPolicy.sanitized(a, now: Date(timeIntervalSince1970: 500))
            try assertTrue(sanitized.text == "喜欢  猫" && sanitized.updatedAt == Date(timeIntervalSince1970: 500),
                           "写入前清洗去首尾空白并刷新时间")
            try assertTrue(MemoryPolicy.promptBlock([]) == nil, "空条目不产生独立记忆块")
        }

        suite.run("独立记忆：筛选按作用域与当前身份过滤") {
            let fix = MemoryFixture()
            var filter = MemoryFilter()
            try assertTrue(filter.apply(fix.entries, identityID: fix.identity).count == 5, "全部排除其他身份")
            filter.kind = .general
            try assertTrue(filter.apply(fix.entries, identityID: fix.identity).count == 1, "通用")
            filter.kind = .persona
            try assertTrue(filter.apply(fix.entries, identityID: fix.identity).count == 2, "全部角色")
            filter.personaID = fix.roleA
            try assertTrue(filter.apply(fix.entries, identityID: fix.identity).map(\.text) == ["角色 A 专属"],
                           "指定角色")
            filter.kind = .world
            try assertTrue(filter.apply(fix.entries, identityID: fix.identity).count == 2, "全部世界观")
            filter.worldID = fix.worldB
            try assertTrue(filter.apply(fix.entries, identityID: fix.identity).map(\.text) == ["世界观 B 专属"],
                           "指定世界观")
            try assertTrue(MemoryFilter().apply(fix.entries, identityID: fix.other).map(\.text) == ["另一身份"],
                           "切换身份只显示自己的记忆")
        }

        suite.run("自动记忆：阈值、冷却期与额外云端授权") {
            let now = Date(timeIntervalSince1970: 600)
            let text = String(repeating: "字", count: 100)
            var settings = MemorySummarySettings()
            try assertTrue(!MemorySummaryPolicy.shouldSummarize(
                text, settings: settings, cloud: false, now: now, lastSummary: nil), "默认关闭")
            settings.enabled = true
            settings.threshold = .short
            try assertTrue(MemorySummaryPolicy.shouldSummarize(
                text, settings: settings, cloud: false, now: now, lastSummary: now.addingTimeInterval(-60)), "阈值和冷却边界")
            try assertTrue(!MemorySummaryPolicy.shouldSummarize(
                "   " + text.dropFirst(), settings: settings, cloud: false, now: now, lastSummary: nil), "空白不计入长度")
            try assertTrue(!MemorySummaryPolicy.shouldSummarize(
                text, settings: settings, cloud: false, now: now, lastSummary: now.addingTimeInterval(-59)), "会话冷却")
            try assertTrue(!MemorySummaryPolicy.shouldSummarize(
                text, settings: settings, cloud: true, now: now, lastSummary: nil), "云端必须单独授权")
            settings.allowCloud = true
            try assertTrue(MemorySummaryPolicy.shouldSummarize(
                text, settings: settings, cloud: true, now: now, lastSummary: nil), "授权后可发起总结")
        }

        suite.run("自动记忆：解析两行输出、跳过空内容或超长结果") {
            let parsed = MemorySummaryPolicy.parse("[标题] 旧港\n[记忆] 安清在旧港工作。")
            try assertTrue(parsed?.title == "旧港" && parsed?.text == "安清在旧港工作。", "解析标题和正文")
            try assertTrue(MemorySummaryPolicy.parse("记忆：安清在旧港工作。")?.title == "安清在旧港工作。", "缺标题时使用正文前缀")
            for invalid in ["NONE", "无", "[标题] 旧港", "[记忆] NONE", "[记忆] " + String(repeating: "字", count: 161)] {
                try assertTrue(MemorySummaryPolicy.parse(invalid) == nil, "无效总结不得落库")
            }
        }

        // MARK: - 语音通话闪退修复：状态机与全部失败路径

        suite.run("语音状态机：单一在途任务防重入") {
            var machine = VoiceCallMachine()
            let token = machine.start()
            try assertTrue(token == 1 && machine.isBusy, "首次开始生成代次 1")
            try assertTrue(machine.isCurrent(1), "当前代次有效")
            try assertTrue(machine.start() == nil, "在途任务未结束时不得再次开始")
            try assertTrue(machine.complete(1, .finished), "正常收尾")
            try assertTrue(!machine.isBusy && machine.stage == .finished, "收尾后回到终态")
            try assertTrue(machine.start() == 2, "终态后可开始新一轮且代次递增")
        }

        suite.run("语音状态机：旧代次、非法迁移与重复事件一律拒绝") {
            var machine = VoiceCallMachine()
            _ = machine.start()
            try assertTrue(!machine.advance(0, to: .preparing), "旧代次不得推进")
            try assertTrue(!machine.advance(1, to: .speaking), "checking 不得直接跳到 speaking")
            try assertTrue(machine.stage == .checking, "非法迁移不改变阶段")
            try assertTrue(machine.advance(1, to: .preparing), "合法迁移")
            try assertTrue(machine.fail(1, .noInputDevice), "首次失败被接受")
            try assertTrue(!machine.fail(1, .permissionDenied), "重复失败事件被忽略")
            try assertTrue(machine.failure == .noInputDevice, "UI 提示不被旧事件改写")
        }

        suite.run("语音状态机：stop 幂等并使在途任务立即失效") {
            var machine = VoiceCallMachine()
            let token = machine.start()!
            let afterStop = machine.stop(.hungUp)
            try assertTrue(!machine.isCurrent(token), "挂断后旧代次失效")
            try assertTrue(machine.stage == .hungUp, "挂断终态")
            let second = machine.stop(.hungUp)
            try assertTrue(second == afterStop + 1, "重复 stop 仍递增代次")
            try assertTrue(machine.stage == .hungUp && !machine.isBusy, "重复挂断不产生新任务")
            try assertTrue(machine.start() == second + 1, "挂断后可重新开始")
        }

        suite.run("语音状态机：取消 / 挂断 / 切后台各自落到对应终态") {
            for (reason, stage) in [
                (VoiceCallFailure.cancelled, VoiceCallStage.cancelled),
                (.hungUp, .hungUp),
                (.backgrounded, .backgrounded)
            ] {
                var machine = VoiceCallMachine()
                _ = machine.start()
                _ = machine.advance(1, to: .preparing)
                _ = machine.stop(reason)
                try assertTrue(machine.stage == stage, "\(reason.message) 对应 \(stage.rawValue)")
                try assertTrue(reason.isUserTermination, "属于用户/系统主动终止")
            }
        }

        suite.run("语音状态机：系统中断使当前代次及迟到的回复失效") {
            for reason in [VoiceCallFailure.systemCallActive, .audioInterrupted] {
                var machine = VoiceCallMachine()
                let token = machine.start()!
                _ = machine.advance(token, to: .preparing)
                _ = machine.advance(token, to: .listening)
                _ = machine.advance(token, to: .awaitingReply)
                machine.stop(reason)
                try assertTrue(!machine.isBusy && machine.failure == reason, "保留系统中断原因")
                try assertTrue(!machine.advance(token, to: .speaking), "迟到的回复不能开始播报")
                try assertTrue(machine.start() != token, "手动重新开始使用新代次")
            }
        }

        suite.run("语音状态机：连续对话在同一代次内合法循环，不递归") {
            var machine = VoiceCallMachine()
            let token = machine.start()!
            let path: [VoiceCallStage] = [.preparing, .listening, .awaitingReply, .speaking, .listening]
            for stage in path {
                try assertTrue(machine.advance(token, to: stage), "迁移到 \(stage.rawValue)")
            }
            try assertTrue(machine.isCurrent(token), "整轮连续对话保持同一代次")
            try assertTrue(machine.complete(token, .finished), "结束整通通话")
        }

        suite.run("语音失败原因：全部错误路径都给出非空中文提示") {
            let failures: [VoiceCallFailure] = [
                .permissionUndetermined, .permissionDenied, .noInputDevice, .invalidInputFormat,
                .audioSession("会话被占用"), .capture("code -10868"), .engineException("format mismatch"),
                .modelMissing("x-asr-480ms"), .modelLFSPointer("x-asr-480ms"),
                .noReplyModel, .modelBusy, .emptyTranscript, .noAudioInput, .recognizer,
                .replyMissing, .replyFailed("超时"), .ttsFailed, .systemCallActive, .audioInterrupted, .backgrounded,
                .cancelled, .hungUp, .unknown("未知")
            ]
            for failure in failures {
                try assertTrue(!failure.message.isEmpty, "\(failure) 必须有提示文案")
                try assertTrue(!failure.message.contains("nil"), "\(failure) 不得把空值透给用户")
            }
            try assertTrue(Set(failures.map(\.message)).count == failures.count, "各错误原因提示互异")
        }

        suite.run("语音错误映射：AVFAudio 底层错误折叠为可展示原因") {
            let error = NSError(domain: "com.apple.coreaudio.avfaudio", code: -10868,
                                userInfo: [NSLocalizedDescriptionKey: "格式不支持"])
            let mapped = VoiceCallFailure.map(error)
            guard case let .capture(detail) = mapped else { throw TestFailure("应折叠为 capture") }
            try assertTrue(detail.contains("-10868") && detail.contains("格式不支持"), "保留错误码与描述")
            try assertTrue(VoiceCallFailure.map(VoiceCallFailure.ttsFailed) == .ttsFailed, "已知原因原样透传")
        }

        suite.run("语音就绪：权限未决与被拒优先于其它检查") {
            var environment = readyVoiceEnvironment()
            environment.permission = .undetermined
            environment.inputDeviceCount = 0
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.permissionUndetermined), "权限未决优先")
            environment.permission = .denied
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.permissionDenied), "权限被拒优先")
            try assertTrue(voiceCallReadiness(environment).reason?.contains("麦克风") == true, "给出明确原因")
        }

        suite.run("语音就绪：无输入设备与输入格式异常分别禁用入口") {
            var environment = readyVoiceEnvironment()
            environment.inputDeviceCount = 0
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.noInputDevice), "无输入设备")
            environment = readyVoiceEnvironment()
            environment.sampleRate = 0
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.invalidInputFormat), "采样率为 0")
            environment = readyVoiceEnvironment()
            environment.inputChannelCount = 0
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.invalidInputFormat), "声道为 0")
            environment = readyVoiceEnvironment()
            environment.inputIsFloat32 = false
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.invalidInputFormat), "非 Float32")
        }

        suite.run("语音就绪：模型缺失、LFS 指针与缺回复模型分别给出具体原因") {
            var environment = readyVoiceEnvironment()
            environment.speechModelPresent = false
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.modelMissing("iOS 系统中文离线语音识别")), "中文系统离线识别不可用")
            environment = readyVoiceEnvironment()
            environment.language = "en-US"
            environment.speechModelPresent = false
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.modelMissing("iOS 系统英文离线语音识别")), "英文系统离线识别不可用")
            environment = readyVoiceEnvironment()
            environment.speechModelIsLFSPointer = true
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.modelLFSPointer("iOS 系统中文离线语音识别")), "旧档 LFS 错误分支")
            try assertTrue(voiceCallReadiness(environment).reason?.contains("LFS") == true, "提示写明 LFS")
            environment = readyVoiceEnvironment()
            environment.replyModelPresent = false
            try assertTrue(voiceCallReadiness(environment) == .unavailable(.noReplyModel), "未绑定回复模型")
        }

        suite.run("语音就绪：全部前置条件满足才放行") {
            let environment = readyVoiceEnvironment()
            try assertTrue(voiceCallReadiness(environment) == .ready, "完整环境可用")
            try assertTrue(voiceCallReadiness(environment).reason == nil, "可用时无需提示")
        }

        // MARK: - 深度思考：流式标签捕获与云端结构化字段解析

        suite.run("深度思考：AnswerTextFilter 分片捕获思考标签且不污染正文") {
            var filter = AnswerTextFilter()
            let chunks = ["<thi", "nk>第一段", "思考</th", "ink>正式", "回答<thinking>、第二", "段</thinking>结尾"]
            var answer = ""
            for chunk in chunks {
                answer += filter.accept(chunk)
            }
            answer += filter.finish()
            try assertTrue(answer == "正式回答结尾", "正文不应含思考标签，实际：\(answer)")
            try assertTrue(filter.thinking == "第一段思考、第二段",
                           "思考内容应完整保留并拼接，实际：\(filter.thinking)")
        }

        suite.run("深度思考：未闭合思考标签在 finish() 时收入 thinking 且不进正文") {
            var filter = AnswerTextFilter()
            var answer = filter.accept("先打招呼。<reasoning>未闭合的推演过程")
            answer += filter.finish()
            try assertTrue(answer == "先打招呼。", "未闭合思考块不得混入正文，实际：\(answer)")
            try assertTrue(filter.thinking == "未闭合的推演过程",
                           "finish() 应把未闭合思考收进 thinking，实际：\(filter.thinking)")
        }

        suite.run("深度思考：EventStream 提取 OpenAI reasoning_content 与 Anthropic thinking_delta") {
            var openAI = EventStream(kind: .chatCompletions)
            let openAISSE = sseEvent(nil, data: "{\"choices\":[{\"delta\":{\"reasoning_content\":\"先想一步\"}}]}")
                + sseEvent(nil, data: "{\"choices\":[{\"delta\":{\"content\":\"最终结论\"}}]}")
                + sseEvent(nil, data: "[DONE]")
            var openAIAnswer = ""
            var openAIThinking = ""
            for byte in Data(openAISSE.utf8) {
                if let text = try openAI.consume(byte) { openAIAnswer += text }
                if let thought = openAI.takeThinking() { openAIThinking += thought }
                if openAI.finished { break }
            }
            if let tail = try openAI.end() { openAIAnswer += tail }
            if let thought = openAI.takeThinking() { openAIThinking += thought }
            try assertTrue(openAIAnswer == "最终结论", "OpenAI 正文应为最终结论，实际：\(openAIAnswer)")
            try assertTrue(openAIThinking == "先想一步", "OpenAI 思考应提取 reasoning_content，实际：\(openAIThinking)")

            var anthropic = EventStream(kind: .anthropic)
            let anthropicSSE = sseEvent("content_block_delta",
                                        data: "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"Anthropic 思考\"}}")
                + sseEvent("content_block_delta", data: anthropicDeltaJSON("Anthropic 正文"))
                + sseEvent("message_stop", data: "{\"type\":\"message_stop\"}")
            var anthropicAnswer = ""
            var anthropicThinking = ""
            for byte in Data(anthropicSSE.utf8) {
                if let text = try anthropic.consume(byte) { anthropicAnswer += text }
                if let thought = anthropic.takeThinking() { anthropicThinking += thought }
                if anthropic.finished { break }
            }
            if let tail = try anthropic.end() { anthropicAnswer += tail }
            if let thought = anthropic.takeThinking() { anthropicThinking += thought }
            try assertTrue(anthropicAnswer == "Anthropic 正文", "Anthropic 正文应分离，实际：\(anthropicAnswer)")
            try assertTrue(anthropicThinking == "Anthropic 思考", "Anthropic 思考应提取 thinking_delta，实际：\(anthropicThinking)")
        }

        // MARK: - AI 主动来电（IncomingCallModels）

        suite.run("主动来电设置：默认值与 effectivelyOn 判定对齐 Android IncomingCallSettings") {
            var s = IncomingCallSettings()
            try assertTrue(!s.effectivelyOn, "默认关闭时 effectivelyOn 应为 false")
            try assertTrue(s.allowedStartMinute == 1080 && s.allowedEndMinute == 1380, "默认允许时段 18:00-23:00")
            try assertTrue(s.quietStartMinute == 1380 && s.quietEndMinute == 420, "默认免打扰时段 23:00-07:00")
            try assertTrue(s.maxPerDay == 2 && s.maxPerWeek == 7, "默认频率上限 2/天、7/周")
            try assertTrue(s.fixedHour == 20 && s.fixedMinute == 30, "默认固定时间 20:30")

            s.enabled = true
            s.mode = .fixed
            try assertTrue(s.effectivelyOn, "开启且非 OFF 模式且未暂停时 effectivelyOn 应为 true")
            s.pausedAll = true
            try assertTrue(!s.effectivelyOn, "暂停全部时 effectivelyOn 应为 false")
        }

        suite.run("主动来电校验器：时间窗口跨夜、免打扰、频率上限、30 分钟防冲突与重复 ID 校验") {
            let roleId = UUID()
            let tz = TimeZone(identifier: "Asia/Shanghai")!
            var settings = IncomingCallSettings(
                enabled: true,
                pausedAll: false,
                mode: .fixed,
                allowedRoleIds: [roleId],
                allowedStartMinute: 18 * 60,
                allowedEndMinute: 23 * 60,
                quietStartMinute: 23 * 60,
                quietEndMinute: 7 * 60,
                maxPerDay: 2,
                maxPerWeek: 7
            )

            // 2026-11-16 19:00:00 +08:00 -> now
            let nowMs = CloudCallPlanner.parseIsoToMillis("2026-11-16T19:00:00+08:00", fallbackTimeZone: tz)!
            let validMs = CloudCallPlanner.parseIsoToMillis("2026-11-16T20:30:00+08:00", fallbackTimeZone: tz)!
            let quietMs = CloudCallPlanner.parseIsoToMillis("2026-11-16T23:30:00+08:00", fallbackTimeZone: tz)!
            let outsideMs = CloudCallPlanner.parseIsoToMillis("2026-11-16T15:00:00+08:00", fallbackTimeZone: tz)!

            let baseCtx = IncomingCallPlanValidator.Context(
                settings: settings,
                nowMillis: nowMs,
                timeZone: tz,
                roleExists: true
            )

            try assertTrue(
                IncomingCallPlanValidator.validate(planId: "p-1", roleId: roleId, scheduledAtMillis: validMs, context: baseCtx) == .ok,
                "20:30 位于允许时段且非免打扰，应通过"
            )

            try assertTrue(
                IncomingCallPlanValidator.validate(planId: "p-past", roleId: roleId, scheduledAtMillis: nowMs - 1000, context: baseCtx)
                    == .rejected(reason: "计划时间必须晚于当前时间"),
                "过去时间应被拒绝"
            )

            try assertTrue(
                IncomingCallPlanValidator.validate(planId: "p-out", roleId: roleId, scheduledAtMillis: outsideMs + 86_400_000, context: baseCtx)
                    == .rejected(reason: "不在允许的来电时段内"),
                "15:00 不在 18:00-23:00 允许时段内"
            )

            // 放宽允许时段以单独测免打扰时段拦截
            settings.allowedStartMinute = 0
            settings.allowedEndMinute = 0
            var quietCtx = baseCtx
            quietCtx.settings = settings
            try assertTrue(
                IncomingCallPlanValidator.validate(planId: "p-quiet", roleId: roleId, scheduledAtMillis: quietMs, context: quietCtx)
                    == .rejected(reason: "处于免打扰时段"),
                "23:30 处于跨夜免打扰时段 23:00-07:00，应被拒绝"
            )

            var conflictCtx = quietCtx
            conflictCtx.pendingScheduledTimes = [validMs + 10 * 60_000]
            try assertTrue(
                IncomingCallPlanValidator.validate(planId: "p-conflict", roleId: roleId, scheduledAtMillis: validMs, context: conflictCtx)
                    == .rejected(reason: "与已有来电计划时间冲突"),
                "间隔不足 30 分钟应判定冲突"
            )

            var quotaCtx = quietCtx
            quotaCtx.firedToday = 2
            try assertTrue(
                IncomingCallPlanValidator.validate(planId: "p-quota", roleId: roleId, scheduledAtMillis: validMs, context: quotaCtx)
                    == .rejected(reason: "超过每日来电次数上限"),
                "达到每日上限应被拒绝"
            )

            try assertTrue(
                IncomingCallPlanValidator.validate(
                    planId: "p-manual-after-answered", roleId: roleId, scheduledAtMillis: validMs,
                    context: quotaCtx, enforceFrequencyLimits: false
                ) == .ok,
                "已经接听的历史来电不应阻止用户继续手动创建和测试来电"
            )
            try assertTrue(
                IncomingCallPlanValidator.validate(
                    planId: "p-manual-immediate", roleId: roleId, scheduledAtMillis: validMs,
                    context: quotaCtx, forFiring: true, enforceFrequencyLimits: false
                ) == .ok,
                "手动立即响铃可以越过自动来电频率上限，但仍遵循允许时段"
            )
            try assertTrue(
                IncomingCallPlanValidator.validate(
                    planId: "p-ai-auto", roleId: roleId, scheduledAtMillis: validMs,
                    context: quotaCtx, forFiring: true
                ) == .rejected(reason: "超过每日来电次数上限"),
                "AI 自动来电必须继续受防打扰频率上限约束"
            )
        }

        suite.run("主动来电状态机与接听资格：完整响铃/接听/拒接/超时流转及 AnswerGuard 并发保护") {
            let roleId = UUID()
            var state = IncomingCallUiState()
            state = IncomingCallStateMachine.reduce(
                state: state,
                event: .arrive(
                    planId: "plan-100",
                    roleId: roleId,
                    conversationId: nil,
                    roleName: "小鹿",
                    avatarSymbol: "sparkles",
                    reason: "关心今晚近况",
                    source: IncomingCallSource.userFixed,
                    isPreview: false,
                    nowMillis: 1_000
                )
            )
            try assertTrue(state.isRinging && state.planId == "plan-100", "arrive 后进入 ringing")

            let answered = IncomingCallStateMachine.reduce(state: state, event: .answer)
            try assertTrue(answered.phase == .answering, "answer 后进入 answering")

            let rejected = IncomingCallStateMachine.reduce(state: state, event: .reject)
            try assertTrue(rejected.phase == .rejected, "reject 后进入 rejected")

            let timedOut = IncomingCallStateMachine.reduce(state: state, event: .timeout)
            try assertTrue(timedOut.phase == .missed, "timeout 后进入 missed")

            let eligibilityOk = IncomingCallAnswerEligibility.check(
                status: IncomingCallStatus.ringing,
                lastFiredAtMillis: 1_000,
                nowMillis: 20_000,
                effectivelyOn: true
            )
            try assertTrue(eligibilityOk == nil, "正常响铃期内应允许接听")

            let eligibilityExpired = IncomingCallAnswerEligibility.check(
                status: IncomingCallStatus.ringing,
                lastFiredAtMillis: 1_000,
                nowMillis: 70_000,
                effectivelyOn: true
            )
            try assertTrue(eligibilityExpired == "来电已超时", "超过 60s 应判定超时")

            let guardLock = IncomingCallAnswerGuard()
            try assertTrue(guardLock.tryAcquire(planId: "plan-100"), "首次获取接听锁应成功")
            try assertTrue(!guardLock.tryAcquire(planId: "plan-100"), "重入接听锁应被拒绝")
            guardLock.release(planId: "plan-100")
            try assertTrue(guardLock.tryAcquire(planId: "plan-100"), "释放后可再次获取")

            try assertTrue(
                IncomingCallAnswerRecorder.resolve(micGranted: true, callStarted: true, callStillActive: true, planStillRinging: true)
                    == IncomingCallStatus.answered,
                "麦克风授权且通话启动成功记为 answered"
            )
            try assertTrue(
                IncomingCallAnswerRecorder.resolve(micGranted: false, callStarted: false, callStillActive: false, planStillRinging: true)
                    == IncomingCallStatus.missed,
                "麦克风未授权时响铃中计划降级记为 missed"
            )
        }

        suite.run("云端 AI 来电规划解析：支持代码块包裹 JSON、role_id 映射与 30 字事由截断") {
            let roleA = UUID()
            let roleB = UUID()
            let candidates = [
                CloudCallPlanner.RoleCandidate(index: 1, roleId: roleA, name: "小鹿", bio: "温和伙伴", recentSummary: "聊了周末计划"),
                CloudCallPlanner.RoleCandidate(index: 2, roleId: roleB, name: "星野", bio: "天文学者", recentSummary: "聊了流星雨")
            ]
            let raw = """
            ```json
            {"role_id":2,"call_time":"2026-11-16T21:15:00+08:00","reason":"提醒你今晚一起看双子座流星雨，顺便聊聊白天的事情有没有顺利解决呀","priority":"high"}
            ```
            """
            let tz = TimeZone(identifier: "Asia/Shanghai")!
            guard let parsed = CloudCallPlanner.parseDecision(
                raw: raw,
                candidates: candidates,
                defaultRoleId: roleA,
                timeZone: tz
            ) else {
                throw TestFailure("CloudCallPlanner.parseDecision 应成功解析 JSON")
            }
            try assertTrue(parsed.decision.roleId == roleB, "role_id=2 应映射到第二个候选角色")
            try assertTrue(parsed.decision.source == IncomingCallSource.aiCloud, "来源应标记为 ai_cloud")
            try assertTrue(parsed.decision.reason.count <= 30, "事由应截断到 30 字以内")
        }

        // MARK: - 批次 A：本地 Token 用量、世界观角色关系图谱与群组、全量备份合并逻辑

        suite.run("本地 Token 用量：记录、累计、按会话与身份隔离、估算标注及重置") {
            let modelID = UUID()
            let convA = UUID()
            let convB = UUID()
            let identity1 = UUID()
            let identity2 = UUID()
            var stats: [LocalModelTokenStats] = []

            let exact = LocalTokenUsageSample(inputTokens: 120, outputTokens: 45, isEstimated: false)
            LocalTokenStatsPolicy.record(
                exact, modelID: modelID, modelName: "Qwen-0.5B",
                conversationID: convA, identityID: identity1, conversationTitle: "测试对话 A",
                into: &stats, at: Date(timeIntervalSince1970: 100)
            )
            try assertTrue(stats.count == 1, "应建立 1 条模型统计")
            try assertTrue(stats[0].lastTurn?.totalTokens == 165, "本次总计应为 165")
            try assertTrue(stats[0].cumulative.inputTokens == 120 && stats[0].cumulative.outputTokens == 45, "累计应精确记录")
            try assertTrue(stats[0].cumulative.isEstimated == false, "精确分词不应标估算")

            let est = LocalTokenEstimator.estimateSample(inputText: "你好，请介绍一下你自己", outputText: "你好！")
            try assertTrue(est.isEstimated && est.inputTokens > 0 && est.outputTokens > 0, "估算样本必须标记 isEstimated")

            LocalTokenStatsPolicy.record(
                est, modelID: modelID, modelName: "Qwen-0.5B",
                conversationID: convB, identityID: identity2, conversationTitle: "身份2对话",
                into: &stats, updateLastTurn: false, at: Date(timeIntervalSince1970: 200)
            )
            try assertTrue(stats[0].lastTurn?.totalTokens == 165, "updateLastTurn=false 时不应覆盖主对话的本次计数")
            try assertTrue(stats[0].cumulative.isEstimated == true, "混入估算样本后累计应标记估算")
            try assertTrue(stats[0].visibleConversations(for: identity1).map(\.conversationID) == [convA], "按身份过滤会话明细")
            try assertTrue(stats[0].visibleConversations(for: identity2).map(\.conversationID) == [convB], "另一身份隔离")

            LocalTokenStatsPolicy.resetConversation(convA, modelID: modelID, in: &stats)
            try assertTrue(stats[0].visibleConversations(for: identity1).isEmpty, "单会话重置后应移除")
            LocalTokenStatsPolicy.resetModel(modelID, in: &stats)
            try assertTrue(stats.isEmpty, "单模型重置应移除统计")

            // 旧档无 localTokenStats 键解码兼容
            let encoded = try JSONEncoder().encode(ChatData())
            let decoded = try JSONDecoder().decode(ChatData.self, from: encoded)
            try assertTrue(decoded.localTokenStats == nil, "旧 ChatData 缺键时应解码为 nil")
        }

        suite.run("世界观关系与群组：单向/双向语义、冲突检测、成员清理与 PromptComposer 注入") {
            var alice = Persona(); alice.name = "艾莉丝"
            var bob = Persona(); bob.name = "鲍勃"
            var carol = Persona(); carol.name = "卡萝尔"
            let worldID = UUID()
            var world = StoryWorld(id: worldID, title: "星港", summary: "轨道空间站。", personaIDs: [alice.id, bob.id, carol.id])

            // 1) 自关系 / 缺失成员 / 空自定义名校验
            let selfRel = WorldRelationship(sourcePersonaID: alice.id, targetPersonaID: alice.id, kind: .friend)
            try assertTrue(StoryWorldPolicy.validateRelationship(selfRel, in: world) == .selfRelation, "拒绝自关系")
            let emptyCustom = WorldRelationship(sourcePersonaID: alice.id, targetPersonaID: bob.id, kind: .custom, customLabel: "  ")
            try assertTrue(StoryWorldPolicy.validateRelationship(emptyCustom, in: world) == .emptyCustomLabel, "拒绝空自定义名")

            // 2) 双向关系冲突 vs 两条不对称单向关系共存
            let superior = WorldRelationship(sourcePersonaID: alice.id, targetPersonaID: bob.id,
                                             kind: .superiorSubordinate, isBidirectional: true, note: "行动小队正副队长")
            world.relationships = [superior]
            let conflict = WorldRelationship(sourcePersonaID: bob.id, targetPersonaID: alice.id, kind: .rival, isBidirectional: true)
            try assertTrue(StoryWorldPolicy.validateRelationship(conflict, in: world) != nil, "双向关系应拦截反向冲突")

            let secretOneWay = WorldRelationship(sourcePersonaID: carol.id, targetPersonaID: alice.id,
                                                 kind: .rival, isBidirectional: false, note: "暗中嫉妒")
            try assertTrue(StoryWorldPolicy.validateRelationship(secretOneWay, in: world) == nil, "单向关系应允许创建")
            let mutualReverseOneWay = WorldRelationship(sourcePersonaID: alice.id, targetPersonaID: carol.id,
                                                        kind: .friend, isBidirectional: false, note: "把对方当朋友")
            world.relationships?.append(secretOneWay)
            try assertTrue(StoryWorldPolicy.validateRelationship(mutualReverseOneWay, in: world) == nil, "不同方向的单向关系可并存")
            world.relationships?.append(mutualReverseOneWay)

            // 3) 群组校验与重名拦截
            let squad = WorldGroup(
                name: "先遣队",
                summary: "驻守外环站",
                members: [
                    WorldGroupMember(personaID: alice.id, roleInGroup: "队长"),
                    WorldGroupMember(personaID: bob.id, roleInGroup: "副队长")
                ],
                internalDynamics: "艾莉丝指挥鲍勃执行外勤"
            )
            try assertTrue(StoryWorldPolicy.validateGroup(squad, in: world) == nil, "合法群组应通过")
            world.groups = [squad]
            let dupGroup = WorldGroup(name: "先遣队", summary: "", members: [])
            try assertTrue(StoryWorldPolicy.validateGroup(dupGroup, in: world) == .duplicateGroupName, "同名群组应拒绝")

            // 4) PromptComposer 注入：双向视角区分上下级、单向只对发起方生效、群组只注入成员
            let promptAlice = PromptComposer.system(
                rules: "", persona: alice, preset: nil, identity: nil, world: world,
                deepThinking: false, cloud: false, worldPersonas: [alice, bob, carol]
            )
            let promptBob = PromptComposer.system(
                rules: "", persona: bob, preset: nil, identity: nil, world: world,
                deepThinking: false, cloud: false, worldPersonas: [alice, bob, carol]
            )
            let promptCarol = PromptComposer.system(
                rules: "", persona: carol, preset: nil, identity: nil, world: world,
                deepThinking: false, cloud: false, worldPersonas: [alice, bob, carol]
            )
            try assertTrue(promptAlice.contains("与「鲍勃」：上级（相对对方）（双向）：行动小队正副队长"), "上级视角")
            try assertTrue(promptAlice.contains("与「卡萝尔」：朋友（单向）：把对方当朋友") && !promptAlice.contains("暗中嫉妒"),
                           "单向关系不应泄露卡萝尔对艾莉丝的隐秘态度")
            try assertTrue(promptAlice.contains("群组「先遣队」"), "成员应包含群组")
            try assertTrue(promptBob.contains("与「艾莉丝」：下级（对方为上级）（双向）"), "双向应反向注入下级视角")
            try assertTrue(promptCarol.contains("与「艾莉丝」：敌对（单向）：暗中嫉妒"), "卡萝尔应看到自己的单向态度")
            try assertTrue(!promptCarol.contains("先遣队"), "非群组成员不应注入该群组")

            // 5) 移出角色后自动清理悬空关系与群组席位
            var pruned = world
            pruned.personaIDs.remove(bob.id)
            pruned = StoryWorldPolicy.sanitizedWorld(pruned, validPersonaIDs: [alice.id, bob.id, carol.id])
            try assertTrue(!(pruned.relationships ?? []).contains(where: { $0.targetPersonaID == bob.id }), "移出角色应清理相关关系")
            try assertTrue(pruned.groups?.first?.members.map(\.personaID) == [alice.id], "移出角色应移出群组席位")
        }

        suite.run("世界观：长文不截断、跨设备角色映射与重复导入幂等") {
            let localA = Persona(name: "艾莉丝")
            let localB = Persona(name: "鲍勃")
            let remoteA = Persona(name: "艾莉丝")
            let remoteB = Persona(name: "鲍勃")
            let longSummary = String(repeating: "海港的旧楼与晨雾。", count: 450)
            let original = StoryWorld(title: "海港", summary: longSummary,
                                      personaIDs: [localA.id, localB.id])
            let untouched = StoryWorldPolicy.sanitizedWorld(
                original, validPersonaIDs: [localA.id, localB.id]
            )
            try assertTrue(untouched.summary == longSummary && untouched.summary.count > 2_500,
                           "世界观正文必须完整保存，不允许静默截断")

            var remote = StoryWorld(title: "海港", summary: "来自另一台设备的设定",
                                    personaIDs: [remoteA.id, remoteB.id])
            remote.relationships = [WorldRelationship(
                sourcePersonaID: remoteA.id, targetPersonaID: remoteB.id,
                kind: .friend, isBidirectional: true
            )]
            remote.groups = [WorldGroup(name: "灯塔班", members: [
                WorldGroupMember(personaID: remoteA.id),
                WorldGroupMember(personaID: remoteB.id)
            ])]
            func mapRole(_ incoming: UUID) -> UUID? {
                if incoming == remoteA.id { return localA.id }
                if incoming == remoteB.id { return localB.id }
                return nil
            }

            let imported = StoryWorldPolicy.mergedImportedWorld(
                remote, into: nil, validPersonaIDs: [localA.id, localB.id],
                occupiedByOtherWorlds: [], mappedRole: mapRole
            )
            try assertTrue(imported.personaIDs == Set([localA.id, localB.id]),
                           "新世界观角色应使用本机 UUID")
            try assertTrue(imported.relationships?.first?.sourcePersonaID == localA.id &&
                           imported.relationships?.first?.targetPersonaID == localB.id,
                           "新世界观关系双方必须映射")
            try assertTrue(Set(imported.groups?.first?.members.map(\.personaID) ?? []) ==
                           Set([localA.id, localB.id]), "新世界观群组成员必须映射")

            let locallyEdited = StoryWorld(
                title: "海港", summary: "本机原创内容", personaIDs: [localA.id]
            )
            let combined = StoryWorldPolicy.mergedImportedWorld(
                remote, into: locallyEdited, validPersonaIDs: [localA.id, localB.id],
                occupiedByOtherWorlds: [], mappedRole: mapRole
            )
            try assertTrue(combined.id == locallyEdited.id &&
                           combined.summary == "本机原创内容", "同名导入不得覆盖本机正文和 ID")
            try assertTrue(combined.personaIDs.contains(localB.id) &&
                           combined.relationships?.count == 1 &&
                           combined.groups?.count == 1, "同名导入应追加关系和群组")
            let repeated = StoryWorldPolicy.mergedImportedWorld(
                remote, into: combined, validPersonaIDs: [localA.id, localB.id],
                occupiedByOtherWorlds: [], mappedRole: mapRole
            )
            try assertTrue(repeated == combined, "重复导入不得变动或重复添加关系、群组")
            let reserved = StoryWorldPolicy.mergedImportedWorld(
                remote, into: locallyEdited, validPersonaIDs: [localA.id, localB.id],
                occupiedByOtherWorlds: [localB.id], mappedRole: mapRole
            )
            try assertTrue(!reserved.personaIDs.contains(localB.id) &&
                           (reserved.relationships ?? []).isEmpty,
                           "导入不能把已在另一世界观的角色抢走，也不能引入悬空关系")
        }

        suite.run("全量备份：同名世界观关系与手机新数据不会丢失") {
            let alice = Persona(name: "艾莉丝")
            let bob = Persona(name: "鲍勃")
            let localWorld = StoryWorld(title: "海港", summary: "本机版本", personaIDs: [alice.id])
            var remoteWorld = StoryWorld(title: "海港", summary: "远端版本", personaIDs: [alice.id, bob.id])
            remoteWorld.relationships = [
                WorldRelationship(sourcePersonaID: alice.id, targetPersonaID: bob.id, kind: .friend)
            ]
            remoteWorld.groups = [
                WorldGroup(name: "船员", members: [
                    WorldGroupMember(personaID: alice.id), WorldGroupMember(personaID: bob.id)
                ])
            ]
            let memory = MemoryEntry(identityID: Identity.defaultID, personaID: bob.id,
                                     worldID: remoteWorld.id, text: "记住港口航线")
            let savedAI = VirtualPhoneAIExchange(question: "今天如何安排？", answer: "先去港口。")
            let savedWish = VirtualWishItem(title: "海上旅行")
            let currentPhone = VirtualPhoneBox(
                identityID: Identity.defaultID, personaID: alice.id,
                memos: [VirtualMemo(title: "收拾行李", body: "带上地图")]
            )
            let remotePhone = VirtualPhoneBox(
                identityID: Identity.defaultID, personaID: alice.id,
                diary: [VirtualDiaryEntry(title: "登船", body: "从码头出发")],
                heartSamples: [VirtualHeartSample(bpm: 75, mood: "平静", note: "刚到码头")],
                agentRecords: [VirtualAgentRecord(tool: .schedule, text: "上午看海")],
                aiExchanges: [savedAI], wishes: [savedWish]
            )
            let incoming = FullBackup.IdentityProfile(
                identityID: Identity.defaultID, conversations: [], whispers: nil,
                worlds: [remoteWorld], memories: [memory], memorySummarySettings: nil,
                groupConversations: nil, virtualPhones: [remotePhone]
            )
            let current = ChatData(identityID: Identity.defaultID, worlds: [localWorld],
                                   virtualPhones: [currentPhone])
            var stats = FullBackup.ImportSummary()
            let combined = FullBackup.mergeIdentityProfile(
                current: current, incoming: incoming,
                validPersonaIDs: [alice.id, bob.id], summary: &stats
            )
            try assertTrue(combined.worlds?.count == 1 &&
                           combined.worlds?.first?.id == localWorld.id &&
                           combined.worlds?.first?.summary == "本机版本",
                           "同名世界观保留本地内容和 ID")
            try assertTrue(combined.worlds?.first?.relationships?.count == 1 &&
                           combined.worlds?.first?.groups?.count == 1 &&
                           combined.worlds?.first?.personaIDs.contains(bob.id) == true,
                           "完整备份应补足关系、群组和新成员")
            try assertTrue(combined.memories?.first?.worldID == localWorld.id,
                           "世界观去重后必须重映射其记忆归属")
            try assertTrue(combined.virtualPhones?.first?.memos.count == 1 &&
                           combined.virtualPhones?.first?.diary?.count == 1 &&
                           combined.virtualPhones?.first?.heartSamples?.count == 1 &&
                           combined.virtualPhones?.first?.agentRecords?.count == 1 &&
                           combined.virtualPhones?.first?.aiExchanges?.first?.id == savedAI.id &&
                           combined.virtualPhones?.first?.wishes?.first?.id == savedWish.id,
                           "完整备份必须恢复所有虚拟手机应用记录")
            let duplicate = FullBackup.mergeIdentityProfile(
                current: combined, incoming: incoming,
                validPersonaIDs: [alice.id, bob.id], summary: &stats
            )
            try assertTrue(duplicate.worlds?.count == 1 &&
                           duplicate.virtualPhones?.first?.aiExchanges?.count == 1 &&
                           duplicate.virtualPhones?.first?.wishes?.count == 1,
                           "重复恢复备份不能复制世界观或手机记录")
        }

        suite.run("全量备份合并：不覆盖现有配置与记忆去重") {
            let id1 = Identity.default
            let id2 = Identity(id: UUID(), name: "新身份")
            let (mergedIDs, addedIDs) = FullBackup.mergeIdentities([id1], [id1, id2])
            try assertTrue(addedIDs == 1 && mergedIDs.count == 2, "应保留默认身份并新增身份")

            var connExisting = Connection(id: UUID(), name: "现有连接", kind: .chatCompletions,
                                          baseURL: "https://api.example.com/v1", model: "demo")
            connExisting.lastTestMessage = "local-ok"
            let connNew = Connection(id: UUID(), name: "备份连接", kind: .anthropic,
                                     baseURL: "https://api.anthropic.com/v1", model: "claude-sonnet-5-5")
            var currentLib = ChatData(connections: [connExisting], activeConnectionID: connExisting.id)
            let incomingShared = FullBackup.SharedConfig(
                personas: [.assistant],
                presets: nil,
                connections: [connExisting, connNew],
                activeConnectionID: connNew.id,
                localModels: nil,
                activeLocalModelID: nil,
                replySource: .cloud,
                localTokenStats: nil,
                membership: .pro,
                autoMoments: nil,
                momentPrompt: nil,
                momentOneShotPrompt: nil,
                incomingCallSettings: nil,
                incomingCallPlans: nil
            )
            var summary = FullBackup.ImportSummary()
            currentLib = FullBackup.mergeSharedLibrary(current: currentLib, incoming: incomingShared, summary: &summary)
            try assertTrue(summary.importedConnections == 1, "只应计入新增连接")
            try assertTrue(currentLib.connections.first?.lastTestMessage == "local-ok", "不应覆盖现有连接状态")
            try assertTrue(currentLib.activeConnectionID == connExisting.id, "不应覆盖已有选中连接")
        }

        suite.run("自定义地点卡片：字段清洗、结构化消息与严禁伪造坐标提示") {
            let empty = LocationCardPolicy.sanitized(name: "   \n ", note: "雨夜", worldTitle: "雾都")
            try assertTrue(empty == nil, "空白地名不应生成位置卡片")

            let payload = LocationCardPolicy.sanitized(name: "  旧港区 7 号灯塔 ", note: " 海风很大 ", worldTitle: " 雾都档案 ")!
            try assertTrue(payload.name == "旧港区 7 号灯塔", "地名应裁剪并保留正文")
            try assertTrue(payload.note == "海风很大", "备注应裁剪保留")
            try assertTrue(payload.worldTitle == "雾都档案", "世界观标题应裁剪保留")
            try assertTrue(LocationCardPolicy.messageText(for: payload).contains("[位置] 旧港区 7 号灯塔"), "消息占位应含地名")
            let guidance = LocationCardPolicy.promptGuidance(for: payload)
            try assertTrue(guidance.contains("旧港区 7 号灯塔"), "位置提示应含地名")
            try assertTrue(guidance.contains("雾都档案"), "位置提示应含世界观")
            try assertTrue(guidance.contains("不要编造真实经纬度"), "必须约束模型不伪造真实经纬度")
        }

        suite.run("思维连接：轮数夹紧、完成扣减与归零失效及 PromptComposer 注入") {
            let created = ThoughtLinkPolicy.create(idea: "  其实你一直在观察窗外 ", turns: 99)!
            try assertTrue(created.remainingTurns == ThoughtLinkPolicy.maxTurns, "超出上限应夹紧为最大轮数")
            try assertTrue(created.isActive, "新创建的思维连接应处于启用态")
            try assertTrue(ThoughtLinkPolicy.create(idea: "   ", turns: 3) == nil, "空白念头应拒绝创建")

            let step1 = ThoughtLinkPolicy.create(idea: "悄悄递一杯热茶", turns: 2)!
            let step2 = ThoughtLinkPolicy.decrementAfterCompletedTurn(step1)
            try assertTrue(step2?.remainingTurns == 1, "完成一轮后剩余轮数应减为 1")
            let expired = ThoughtLinkPolicy.decrementAfterCompletedTurn(step2)
            try assertTrue(expired == nil, "剩余 1 轮扣减后应归零失效")

            let sys = PromptComposer.system(
                rules: "规则", persona: samplePersona(), preset: nil,
                identity: nil, world: nil, deepThinking: false, cloud: false,
                thoughtLink: step1
            )
            try assertTrue(sys.contains("思维连接（临时短期引导，剩余 2 轮）"), "系统提示词应包含剩余轮数")
            try assertTrue(sys.contains("悄悄递一杯热茶"), "系统提示词应包含念头内容")
            try assertTrue(sys.contains("不要将其当作对角色设定的永久修改"), "必须注明为临时引导")
        }

        suite.run("续火花：同日不重复累加、连续次日 +1、断天重置与时间回拨保护") {
            let cal = utcCalendar()
            let day1 = Date(timeIntervalSince1970: 1_700_000_000)
            let day2 = cal.date(byAdding: .day, value: 1, to: day1)!
            let day4 = cal.date(byAdding: .day, value: 3, to: day1)!
            let dayBefore = cal.date(byAdding: .day, value: -1, to: day1)!

            let s1 = SparkPolicy.recordCompletedSpark(into: nil, title: "微光", theme: "早安", thoughtPrompt: nil, now: day1, calendar: cal)
            try assertTrue(s1.streakDays == 1 && s1.totalSparks == 1, "首次火花应记第 1 天共 1 次")
            try assertTrue(SparkPolicy.hasSparkedToday(s1, now: day1, calendar: cal), "同日应判定已完成火花")

            let s1Again = SparkPolicy.recordCompletedSpark(into: s1, title: "微光", theme: "晚安", thoughtPrompt: "轻声问候", now: day1, calendar: cal)
            try assertTrue(s1Again.streakDays == 1 && s1Again.totalSparks == 2, "同日续火花不应重复累加连续天数")

            let s2 = SparkPolicy.recordCompletedSpark(into: s1Again, title: "微光", theme: "次日", thoughtPrompt: nil, now: day2, calendar: cal)
            try assertTrue(s2.streakDays == 2 && s2.totalSparks == 3, "次日续火花应连续天数 +1")

            let rewind = SparkPolicy.previewNextStreak(from: s2, now: dayBefore, calendar: cal)
            try assertTrue(rewind == 2, "时间回拨不应暴涨或清零当前连续记录")

            let reset = SparkPolicy.recordCompletedSpark(into: s2, title: "重启", theme: "重连", thoughtPrompt: nil, now: day4, calendar: cal)
            try assertTrue(reset.streakDays == 1, "断天后续火花应重置为 1")
        }

        suite.run("帮助我回复：上下文资格、隐私开关、解析去重与换一组排除") {
            let userOnly = [ChatMessage(role: .user, text: "在吗")]
            try assertTrue(!ReplyAssistPolicy.isEligible(userOnly), "无角色回复时不触发建议")
            let withReply = [ChatMessage(role: .user, text: "在吗"), ChatMessage(role: .assistant, text: "我在呀")]
            try assertTrue(ReplyAssistPolicy.isEligible(withReply), "多轮包含角色回复应允许生成建议")

            var settings = ReplyAssistSettings(enabled: true, autoSuggest: true, allowCloudAuto: false)
            try assertTrue(ReplyAssistPolicy.shouldAutoTrigger(settings: settings, cloud: false), "本地应允许自动推荐")
            try assertTrue(!ReplyAssistPolicy.shouldAutoTrigger(settings: settings, cloud: true), "关闭云端自动开关时不应自动触发")
            settings.allowCloudAuto = true
            try assertTrue(ReplyAssistPolicy.shouldAutoTrigger(settings: settings, cloud: true), "打开云端开关后允许自动推荐")

            let raw = """
            1. 温和：你今天辛苦了，要不要休息一下？
            2) 「那我待会去找你吧」
            - 选项三：哈哈听起来很不错
            第四句保持轻松一点就好
            第五句补足建议
            第六句补足四条上限
            第七句超出上限应被截断
            """
            let parsed = ReplyAssistPolicy.parse(raw, avoiding: ["「那我待会去找你吧」", "哈哈听起来很不错"])
            try assertTrue(parsed == ["你今天辛苦了，要不要休息一下？", "第四句保持轻松一点就好", "第五句补足建议", "第六句补足四条上限"],
                           "应去掉前缀、引号、上一组重复并截断到 4 条，实际：\(parsed)")

            let fixture = MemoryFixture()
            var p = samplePersona()
            p.id = fixture.roleA
            p.personality = "冷静理智"
            let assistPrompt = ReplyAssistPolicy.systemPrompt(
                identityName: "林默", identityBio: "调查员", persona: p,
                world: fixture.world, worldPersonas: [p], memories: fixture.entries,
                activeIdentityID: fixture.identity, avoiding: ["上一句建议"]
            )
            try assertTrue(assistPrompt.contains("林默") && assistPrompt.contains("世界 A"), "应注入当前身份与世界观")
            try assertTrue(assistPrompt.contains("角色 A 专属"), "应注入同身份与角色作用域记忆")
            try assertTrue(!assistPrompt.contains("另一身份") && !assistPrompt.contains("世界观 B 专属"), "不得泄露跨身份或异世界观记忆")
            try assertTrue(assistPrompt.contains("上一句建议"), "换一组提示应携带需避开的上一组句子")
        }

        suite.run("多角色群聊：@角色 解析、轮流/指定触发模式与发言历史身份隔离") {
            let alice = Persona(name: "艾莉丝")
            let bob = Persona(name: "鲍勃")
            let charlie = Persona(name: "查理")
            let members = [alice, bob, charlie]

            let ids = GroupChatPolicy.normalizedMemberIDs([alice.id, alice.id, bob.id], among: members)
            try assertTrue(ids == [alice.id, bob.id], "成员列表应去重且保持选择顺序")
            try assertTrue(GroupChatPolicy.sanitizedTitle("  ", members: [alice, bob]) == "艾莉丝、鲍勃的群聊", "空群名应自动汇总前几位角色")

            let seqSpeakers = GroupChatPolicy.resolvedSpeakers(
                text: "大家好", mode: .sequential, explicitTargetID: nil, members: members
            )
            try assertTrue(seqSpeakers.map(\.id) == [alice.id, bob.id, charlie.id], "轮流模式应按成员顺序返回全员")

            let targetedByMention = GroupChatPolicy.resolvedSpeakers(
                text: "问一下 @查理 和 @鲍勃 怎么看？", mode: .targeted, explicitTargetID: nil, members: members
            )
            try assertTrue(targetedByMention.map(\.id) == [charlie.id, bob.id], "@提及模式应按出现顺序只触发被点名成员")

            let targetedExplicit = GroupChatPolicy.resolvedSpeakers(
                text: "随便聊聊", mode: .targeted, explicitTargetID: bob.id, members: members
            )
            try assertTrue(targetedExplicit.map(\.id) == [bob.id], "显式指定角色应只触发该成员")

            let group = GroupConversation(title: "夜巡小队", personaIDs: members.map(\.id), replyMode: .sequential)
            let history: [GroupChatMessage] = [
                GroupChatMessage(senderKind: .user, text: "今晚巡逻注意安全"),
                GroupChatMessage(senderKind: .persona, personaID: alice.id, speakerName: "艾莉丝", text: "收到，我负责西门。"),
                GroupChatMessage(senderKind: .persona, personaID: bob.id, speakerName: "鲍勃", text: "好的，我去看雷达。")
            ]
            let bobContext = GroupChatPolicy.requestMessages(from: history, speaker: bob, members: members, cloud: false)
            try assertTrue(bobContext[0].role == .user && bobContext[0].text.contains("【用户】"), "用户消息应标明【用户】")
            try assertTrue(bobContext[1].role == .user && bobContext[1].text.contains("【艾莉丝】"), "其它角色消息必须以【角色名】user 角色传入，不可当成自己发言")
            try assertTrue(bobContext[2].role == .assistant && bobContext[2].text == "好的，我去看雷达。", "只有当前说话角色自己的消息作为 assistant")

            let sys = GroupChatPolicy.speakerSystemPrompt(
                speaker: bob, baseSystemPrompt: "基础人设", group: group, members: members, identityName: "指挥官"
            )
            try assertTrue(sys.contains("只轮到你「鲍勃」发言") && sys.contains("不要替其它角色代写台词"), "系统提示应禁止代写他人台词")
        }

        suite.run("TA 的手机：短信世界观/关系前置拦阻、二手空语境校验与备忘录解析") {
            let alice = Persona(name: "艾莉丝")
            let bob = Persona(name: "鲍勃")
            let carol = Persona(name: "卡萝尔")

            // 1) 未入任何世界观 -> 短信拦阻
            try assertTrue(
                VirtualPhonePolicy.smsEligibility(for: alice.id, world: nil, personas: [alice, bob]) == .blockedMissingWorld,
                "未加入世界观时必须禁止生成虚构短信"
            )

            // 2) 有世界观但没有任何涉及该角色的关系 -> 短信拦阻
            var world = StoryWorld(title: "雾港", summary: "旧码头风很大。", personaIDs: [alice.id, bob.id, carol.id])
            try assertTrue(
                VirtualPhonePolicy.smsEligibility(for: alice.id, world: world, personas: [alice, bob, carol])
                    == .blockedMissingRelations(worldTitle: "雾港"),
                "世界观缺少有效角色关系时必须拦阻"
            )

            // 3) 建立关系后放行，且只包含有关联的伙伴
            world.relationships = [
                WorldRelationship(sourcePersonaID: alice.id, targetPersonaID: bob.id, kind: .comrade, isBidirectional: true)
            ]
            if case .ready(let validWorld, let partners) = VirtualPhonePolicy.smsEligibility(
                for: alice.id, world: world, personas: [alice, bob, carol]
            ) {
                try assertTrue(validWorld.id == world.id, "应返回匹配世界观")
                try assertTrue(partners.map(\.id) == [bob.id], "仅已建立关系的角色才可作短信对象")
            } else {
                throw TestFailure("已建立世界观关系后应允许生成虚构短信")
            }

            let parsedSms = VirtualPhonePolicy.parseSmsExchange(
                "[OUT] 今晚几点换班？\n[IN] 八点老地方见。",
                owner: alice, partner: bob
            )
            try assertTrue(parsedSms.count == 2 && !parsedSms[0].isIncoming && parsedSms[1].isIncoming,
                           "应按双向短信角色解析往来消息")

            // 4) 二手语境检测与解析：完全无语境返回 false，绝不预置假货
            try assertTrue(
                !VirtualPhonePolicy.hasListingContext(conversations: [], memories: [], world: nil),
                "无对话/记忆/世界观语境时应保持空状态"
            )
            let listings = VirtualPhonePolicy.parseListings(
                "旧指南针 | 换两杯热可可 | 七成新 | 去年航行时在船舱翻出来的，想留给有缘人。"
            )
            try assertTrue(listings.count == 1 && listings[0].title == "旧指南针", "应解析二手物品与物主故事")

            // 5) 备忘录解析（含分类与正文）
            let memo = VirtualPhonePolicy.parseMemo("""
            CATEGORY: plan
            TITLE: 明早采买清单
            BODY: 记得带上雨伞和热姜茶。
            """)
            try assertTrue(memo?.category == .plan && memo?.title == "明早采买清单", "应解析备忘录分类与标题")
        }

        suite.run("模型下载容错与全量备份扩展：Range/416 清理策略与群聊/虚拟手机/批次B配置合并") {
            try assertTrue(ModelDownloader.shouldDiscardPartial(for: ModelDownloadError.invalidRange),
                           "Range 失效时应清理损坏断点文件")
            try assertTrue(ModelDownloader.shouldDiscardPartial(for: ModelDownloadError.server(416)),
                           "HTTP 416 时应清理断点文件重下")
            try assertTrue(!ModelDownloader.shouldDiscardPartial(for: ModelDownloadError.server(503)),
                           "临时 503 断网应保留断点以便续传")

            let alice = Persona(name: "艾莉丝")
            let bob = Persona(name: "鲍勃")
            var summary = FullBackup.ImportSummary()
            let incomingShared = FullBackup.SharedConfig(
                personas: [alice, bob],
                presets: nil,
                connections: [],
                activeConnectionID: nil,
                localModels: nil,
                activeLocalModelID: nil,
                replySource: nil,
                localTokenStats: nil,
                membership: nil,
                autoMoments: nil,
                momentPrompt: nil,
                momentOneShotPrompt: nil,
                incomingCallSettings: nil,
                incomingCallPlans: nil,
                replyAssistSettings: ReplyAssistSettings(enabled: true, autoSuggest: false, allowCloudAuto: false),
                sparkEnabled: true,
                sparkReminderEnabled: false,
                defaultThoughtLinkTurns: 4,
                virtualPhoneSettings: VirtualPhoneSettings(allowAutoSmsUpdate: true, autoSmsCooldownMinutes: 30)
            )
            let mergedLib = FullBackup.mergeSharedLibrary(current: ChatData(), incoming: incomingShared, summary: &summary)
            try assertTrue(mergedLib.defaultThoughtLinkTurns == 4 && mergedLib.virtualPhoneSettings?.allowAutoSmsUpdate == true,
                           "全量备份应合并批次 B/C 全局配置")

            let groupID = UUID()
            let group = GroupConversation(
                id: groupID, title: "北境小队", personaIDs: [alice.id, bob.id],
                messages: [GroupChatMessage(senderKind: .user, text: "集合")]
            )
            let box = VirtualPhoneBox(
                identityID: Identity.defaultID,
                personaID: alice.id,
                memos: [VirtualMemo(title: "带手电", body: "今晚夜巡")]
            )
            let profile = FullBackup.IdentityProfile(
                identityID: Identity.defaultID,
                conversations: [],
                whispers: nil,
                worlds: nil,
                memories: nil,
                memorySummarySettings: nil,
                groupConversations: [group],
                virtualPhones: [box]
            )
            let mergedProfile = FullBackup.mergeIdentityProfile(
                current: ChatData(identityID: Identity.defaultID),
                incoming: profile,
                validPersonaIDs: [alice.id, bob.id],
                summary: &summary
            )
            try assertTrue(mergedProfile.groupConversations?.first?.title == "北境小队", "全量备份应还原多角色群聊")
            try assertTrue(mergedProfile.virtualPhones?.first?.memos.first?.title == "带手电", "全量备份应还原 TA 的手机备忘录")
        }

        suite.run("朋友圈角色自动点赞：开关门禁、同世界观优先、防重复及每条上限") {
            let alice = Persona(name: "艾莉丝")
            let bob = Persona(name: "鲍勃")
            let carol = Persona(name: "卡萝尔")
            let world = StoryWorld(title: "北境", summary: "雪地", personaIDs: [alice.id, bob.id])
            var rolePost = Moment(text: "今天巡逻结束", authorPersonaID: alice.id)
            rolePost.roleLikes = [carol.id]

            let disabled = AutoRoleLikeSettings(enabled: false, allowLikeUserMoments: true, allowRoleToRoleLikes: true, maxLikesPerPost: 2)
            try assertTrue(
                AutoRoleLikePolicy.eligibleLikers(for: rolePost, personas: [alice, bob, carol], worlds: [world], settings: disabled).isEmpty,
                "关闭自动点赞时不得擅自给动态点赞"
            )

            let enabled = AutoRoleLikeSettings(enabled: true, allowLikeUserMoments: true, allowRoleToRoleLikes: true, maxLikesPerPost: 2)
            let chosen = AutoRoleLikePolicy.eligibleLikers(for: rolePost, personas: [alice, bob, carol], worlds: [world], settings: enabled)
            try assertTrue(chosen == [bob.id], "已有 1 个赞、上限为 2 时应只补齐 1 个且跳过作者本人和已点赞角色")

            let userPost = Moment(text: "晚上吃什么", authorPersonaID: nil)
            let userChosen = AutoRoleLikePolicy.eligibleLikers(
                for: userPost, personas: [alice, bob, carol], worlds: [world],
                settings: AutoRoleLikeSettings(enabled: true, allowLikeUserMoments: true, allowRoleToRoleLikes: false, maxLikesPerPost: 2)
            )
            try assertTrue(userChosen.count == 2, "用户动态最多只被上限数量的角色点赞")
        }

        suite.run("2026 iOS QA：历史搜索匹配消息正文") {
            let conversation = Conversation(
                personaID: Persona.assistant.id,
                messages: [
                    ChatMessage(role: .user, text: "第一条普通消息"),
                    ChatMessage(role: .assistant, text: "旧消息内容：星港"),
                    ChatMessage(role: .assistant, text: "最新回复")
                ]
            )
            try assertTrue(ConversationSearch.matches(conversation, personaName: "角色", query: "星港"),
                           "必须查找全部消息，不只是标题或最后一条")
            try assertTrue(ConversationSearch.matches(conversation, personaName: "角色", query: "  星港  "),
                           "搜索时必须修剪首尾空格")
            try assertTrue(!ConversationSearch.matches(conversation, personaName: "角色", query: "不存在"),
                           "无匹配时不能误报")
        }

        suite.run("2026 iOS QA：世界观与记忆可跨格式导入，保留角色专属范围") {
            let role = Persona(name: "测试人物")
            let world = StoryWorld(title: "迁移世界", summary: "测试资料", personaIDs: [role.id])
            let memory = MemoryEntry(identityID: Identity.defaultID, personaID: role.id,
                                     worldID: world.id, text: "专属记忆")
            let json = try WorldMemoryTransfer.export(
                worlds: [world], memories: [memory],
                identityID: Identity.defaultID, personas: [role]
            )
            let same = try WorldMemoryTransfer.read(json)
            try assertTrue(same.worlds.first?.id == world.id, "Genn JSON 世界观 UUID 必须往返一致")
            try assertTrue(same.memories.first?.personaID == role.id, "Genn JSON 记忆角色绑定必须保持")
            try assertTrue(same.personaNames?[role.id.uuidString] == role.name,
                           "跨设备应保留唯一角色名映射提示")

            let android = try MemoryExport.encode(identityID: Identity.defaultID,
                                                  worlds: [world], memories: [memory], conversations: [])
            let legacy = try WorldMemoryTransfer.read(android, personas: [role])
            try assertTrue(legacy.worlds.first?.title == world.title, "Android v1 世界观必须可导入")
            try assertTrue(legacy.memories.first?.personaID == role.id,
                           "能够确认角色身份时保留角色记忆作用域")
            let unbound = try WorldMemoryTransfer.read(android)
            try assertTrue(unbound.memories.first?.personaID != nil,
                           "缺失角色时不能把专属记忆变成通用记忆")
            try assertTrue((try? WorldMemoryTransfer.read(Data("{}".utf8))) == nil,
                           "拒绝伪造和未知配置格式")
        }

        suite.run("2026 iOS QA：朋友圈可见范围及自动点赞严格限制") {
            let alice = Persona(name: "小 A")
            let bob = Persona(name: "小 B")
            var post = Moment(text: "私密动态")
            try assertTrue(post.isVisible(to: alice.id), "旧档默认公开")
            post.visibility = .onlyMe
            try assertTrue(!post.isVisible(to: alice.id), "仅自己可见时不许角色查看")
            post.visibility = .selected
            post.visibleRoleIDs = [alice.id]
            try assertTrue(post.isVisible(to: alice.id) && !post.isVisible(to: bob.id),
                           "只有选中的角色可以查看")
            let chosen = AutoRoleLikePolicy.eligibleLikers(
                for: post, personas: [alice, bob], worlds: [],
                settings: AutoRoleLikeSettings(enabled: true, maxLikesPerPost: 2)
            )
            try assertTrue(chosen == [alice.id], "自动点赞不能越过可见范围")
        }

        suite.run("世界观二维码：zlib 压缩单码与长设定自动分片乱序还原") {
            let alice = Persona(name: "林汐", background: "灯塔守望者", personality: "冷静温柔")
            let bob = Persona(name: "陈屿", background: "机械维修师", personality: "直爽热心")
            let rel = WorldRelationship(
                sourcePersonaID: alice.id,
                targetPersonaID: bob.id,
                kind: .comrade,
                isBidirectional: true,
                note: "一起守望港城灯塔"
            )
            let shortWorld = StoryWorld(
                title: "港城夜航",
                summary: "雾气缭绕的近海工业港城，灯塔与电台是夜航船只的唯一坐标。",
                personaIDs: [alice.id, bob.id],
                relationships: [rel],
                groups: [WorldGroup(
                    name: "灯塔值守组",
                    members: [WorldGroupMember(personaID: alice.id), WorldGroupMember(personaID: bob.id)]
                )]
            )
            let singleCodes = try WorldQRTransfer.encodeToQRStrings(
                world: shortWorld, personas: [alice, bob], includePersonas: true
            )
            try assertTrue(singleCodes.count == 1, "常规世界观经 zlib 压缩后应装入单张二维码")
            let decodedSingle = try WorldQRTransfer.decodeScannedText(singleCodes[0])
            guard case .worldBundle(let singlePayload) = decodedSingle else {
                throw TestFailure("单码解码结果类型不正确")
            }
            try assertTrue(singlePayload.world.title == "港城夜航", "单码还原世界观标题")
            try assertTrue(singlePayload.personas.count == 2, "单码完整保留 2 位关联角色")
            try assertTrue(singlePayload.world.relationships?.count == 1, "单码保留角色关系")

            let longSummary = (1...240).map { "第\($0)号区域记录：雾港钟楼在潮汐时刻发出低频回响，编号H\($0 * 37 % 997)。" }.joined(separator: "\n")
            let longWorld = StoryWorld(title: "雾港长卷", summary: longSummary, personaIDs: [alice.id])
            let multiCodes = try WorldQRTransfer.encodeToQRStrings(
                world: longWorld, personas: [alice], includePersonas: true
            )
            try assertTrue(multiCodes.count >= 2, "超长世界观应自动切分为多张分片二维码")
            var collector = WorldQRTransfer.ChunkCollector()
            var assembled: WorldQRTransfer.Payload?
            for raw in multiCodes.reversed() {
                let item = try WorldQRTransfer.decodeScannedText(raw)
                guard case .part(let part) = item else { throw TestFailure("应解析为分片二维码") }
                assembled = try collector.insert(part)
            }
            try assertTrue(assembled?.world.title == "雾港长卷", "分片乱序扫码后应完整还原世界观")
            try assertTrue(assembled?.world.summary == longSummary, "分片还原不得截断设定正文")
        }

        suite.run("角色通话音色定制：预设夹紧、自定义接口归一化与旧角色 JSON 兼容") {
            var profile = PersonaVoiceProfile()
            try assertTrue(profile.isDefault, "初始档案应为默认自然")
            profile.applyPreset(.brightGirl)
            try assertTrue(profile.preset == .brightGirl && profile.pitch > 1.15 && profile.speechRate > 1.0,
                           "少女预设应拉高音调与语速")
            let clamped = PersonaVoiceProfile(mode: .onDevice, preset: .deepMale, speechRate: 9.0, pitch: 0.1)
            try assertTrue(clamped.speechRate == PersonaVoiceProfile.rateRange.upperBound, "语速夹紧至上限")
            try assertTrue(clamped.pitch == PersonaVoiceProfile.pitchRange.lowerBound, "音调夹紧至下限")

            let custom = PersonaVoiceProfile(
                mode: .customAPI,
                customEndpoint: "https://api.siliconflow.cn/v1",
                customModel: "FunAudioLLM/CosyVoice2-0.5B",
                customVoice: "FunAudioLLM/CosyVoice2-0.5B:anna"
            )
            try assertTrue(custom.resolvedSpeechURL?.absoluteString == "https://api.siliconflow.cn/v1/audio/speech",
                           "自动补齐 /audio/speech 路径")
            try assertTrue(custom.isCustomAPIReady, "自定义音色应判定就绪")

            var persona = Persona(name: "知夏")
            persona.voiceProfile = custom
            let data = try JSONEncoder().encode(persona)
            let restored = try JSONDecoder().decode(Persona.self, from: data)
            try assertTrue(restored.voiceProfile == custom, "角色音色档案 JSON 往返一致")
        }

        suite.run("聊天头像与气泡样式：微信风格默认回退与往返持久化") {
            let legacy = ChatWallpaperSettings.decode(Data(#"{"style":"classic"}"#.utf8))
            try assertTrue(legacy.avatarStyle == .wechat, "旧数据缺少 avatarStyle 时默认微信风格")
            let classic = ChatWallpaperSettings(style: .ocean, avatarStyle: .classic)
            try assertTrue(ChatWallpaperSettings.decode(classic.encoded()).avatarStyle == .classic,
                           "经典大头像样式可持久往返")
            let compact = ChatWallpaperSettings(style: .luma, avatarStyle: .compact)
            try assertTrue(ChatWallpaperSettings.decode(compact.encoded()).avatarStyle == .compact,
                           "极简无头像样式可持久往返")
        }

        suite.run("端云协同路由：可用性、硬约束、隐私、网络、复杂度与回退") {
            let readyEnv = RouteEnvironment(
                network: .good, availableMemoryMb: 4_096, localModelMb: 512,
                localModelReady: true, cloudReady: true
            )
            let localOnlyEnv = RouteEnvironment(
                network: .offline, availableMemoryMb: 4_096, localModelMb: 512,
                localModelReady: true, cloudReady: false
            )
            let lowMemEnv = RouteEnvironment(
                network: .good, availableMemoryMb: 800, localModelMb: 512,
                localModelReady: true, cloudReady: true
            )
            try assertTrue(lowMemEnv.requiredMemoryMb == 512 + 128 + 512, "内存公式与 Android 一致")
            try assertTrue(!lowMemEnv.localAvailable, "可用内存不足时本地不可用")

            let sensitiveScan = PrivacyGuard.scan("请记住我的手机号 13800138000")
            try assertTrue(sensitiveScan.hasSensitive, "应识别手机号")

            // 1. 敏感 + 本地优先 → 走本地且不允许静默回退
            let localFirst = EdgeCloudRouter.decide(
                task: TaskProfile(input: "分析这段代码"),
                env: readyEnv, mode: .auto, policy: .localFirst, scan: sensitiveScan
            )
            try assertTrue(localFirst.target == .local && localFirst.reasons == [.privacyLocalFirst] && !localFirst.allowFallback,
                           "本地优先命中敏感信息必须走本地")

            // 2. 敏感 + 禁止外传 + 无本地 → 拦截
            let forbidden = EdgeCloudRouter.decide(
                task: TaskProfile(input: "帮我整理"),
                env: lowMemEnv, mode: .auto, policy: .localOnly, scan: sensitiveScan
            )
            try assertTrue(forbidden.isBlocked && forbidden.reasons.contains(.privacyForbidsCloud),
                           "禁止外传且本地不可用时必须拦截")

            // 3. 敏感 + 每次询问 + 必须上云 → 需授权且禁用回退
            let ask = EdgeCloudRouter.decide(
                task: TaskProfile(input: "帮我分析"),
                env: lowMemEnv, mode: .auto, policy: .ask, scan: sensitiveScan
            )
            try assertTrue(ask.useCloud && ask.redactBeforeUpload && ask.needsUserApproval && !ask.allowFallback,
                           "每次询问上云必须标记 needsUserApproval")

            // 4. 简单任务 → 本地；离线 → 本地；无云端 → 本地
            let simple = EdgeCloudRouter.decide(
                task: TaskProfile(input: "你好"),
                env: readyEnv, mode: .auto, policy: .localFirst, scan: .clean
            )
            try assertTrue(simple.target == .local && simple.reasons == [.taskSimple], "简单任务应优先本地")

            let offline = EdgeCloudRouter.decide(
                task: TaskProfile(input: "写一段分析"),
                env: localOnlyEnv, mode: .auto, policy: .localFirst, scan: .clean
            )
            try assertTrue(offline.target == .local, "离线且有本地模型时应走本地")

            // 5. 复杂任务（含工具、长度、深度词与多个关键词）→ 云端
            let complex = EdgeCloudRouter.decide(
                task: TaskProfile(input: "请详细分析：" + String(repeating: "代码算法分析推导调试证明对比优化实现 ", count: 60), needsTools: true),
                env: readyEnv, mode: .auto, policy: .redact, scan: sensitiveScan
            )
            try assertTrue(complex.useCloud && complex.redactBeforeUpload && complex.reasons == [.taskComplex],
                           "高复杂度任务应走云端且敏感时脱敏")
        }

        suite.run("隐私脱敏与还原：跨文本连续编号、无泄露及长短占位符防冲突") {
            let texts = [
                "系统提示无敏感内容",
                "联系 13800138000 和 alice@example.com，以及 13900139000",
                "备用号码：" + (1...9).map { "1370000000\($0)" }.joined(separator: "、")
            ]
            let batch = PrivacyGuard.redactAll(texts)
            try assertTrue(!batch.texts[1].contains("13800138000"), "脱敏后不得残留手机号")
            try assertTrue(!batch.texts[1].contains("alice@example.com"), "脱敏后不得残留邮箱")
            try assertTrue(batch.placeholders["[手机号1]"] == "13800138000", "首条手机号应编号为 1")
            try assertTrue(batch.placeholders["[手机号11]"] == "13700000009", "跨文本编号应连续到 11")
            let restored = PrivacyGuard.restore("已核对 [手机号1] 和 [手机号11] 与 [邮箱1]", placeholders: batch.placeholders)
            try assertTrue(restored == "已核对 13800138000 和 13700000009 与 alice@example.com",
                           "还原不应发生 [手机号1] 截断 [手机号11]")
        }

        suite.run("端云设置、路由凭证与三场景演示") {
            let encoded = try JSONEncoder().encode(EdgeCloudSettings(enabled: true, mode: .localPreferred, privacy: .redact, fallbackEnabled: false, costSensitive: true))
            let decoded = try JSONDecoder().decode(EdgeCloudSettings.self, from: encoded)
            try assertTrue(decoded.enabled && decoded.mode == .localPreferred && decoded.privacy == .redact && !decoded.fallbackEnabled && decoded.costSensitive,
                           "EdgeCloudSettings 往返序列化一致")

            let legacy = try JSONDecoder().decode(EdgeCloudSettings.self, from: Data(#"{}"#.utf8))
            try assertTrue(legacy == EdgeCloudSettings.defaultForEdition, "缺省 JSON 回退到当前版本默认值")

            let blockedEvidence = RouteEvidence.resolve(
                planned: .blocked(.privacyForbidsCloud),
                sensitiveFound: 1, cloudAttempted: false, cloudCharsSent: 120, sensitiveRedacted: 0, fallbackUsed: false
            )
            try assertTrue(blockedEvidence.actual == .blocked && blockedEvidence.cloudCharsSent == 0,
                           "被拦截凭证强制 cloudCharsSent == 0")

            let fallbackEvidence = RouteEvidence.resolve(
                planned: RouteDecision(target: .cloud, reasons: [.defaultCloud], redactBeforeUpload: false, needsUserApproval: false, allowFallback: true),
                sensitiveFound: 0, cloudAttempted: true, cloudCharsSent: 50, sensitiveRedacted: 0, fallbackUsed: true
            )
            try assertTrue(fallbackEvidence.actual == .local && fallbackEvidence.fallbackUsed,
                           "云端失败回退后 actual 应记为 LOCAL")

            let demo = CompetitionDemo.run()
            try assertTrue(demo.count == 3, "三场景演示应返回 3 条结果")
            try assertTrue(demo[0].decision.target == .local && !demo[0].cloudEgress, "离线本地场景不出云")
            try assertTrue(demo[1].decision.target == .cloud && demo[1].cloudEgress, "普通联网云端场景出云")
            try assertTrue(demo[2].decision.target == .blocked && !demo[2].cloudEgress && demo[2].sensitiveFound >= 1,
                           "敏感离线场景应被拦截且检出敏感信息")
        }

        suite.run("国产模型预设与端侧 GGUF 目录完整性") {
            try assertTrue(CloudProviderPreset.hunyuan.defaults.baseURL == "https://api.hunyuan.cloud.tencent.com/v1",
                           "腾讯混元预设地址对齐 models.md")
            try assertTrue(CloudProviderPreset.minimax.defaults.models.first == "MiniMax-M3",
                           "MiniMax 默认模型对齐 models.md")
            try assertTrue(CloudProviderPreset.zhipu.defaults.models.contains("glm-5.3"),
                           "智谱预设应包含 glm-5.3")
            try assertTrue(CloudProviderPreset.moonshot.defaults.models.contains("kimi-k3"),
                           "Kimi 预设应包含 kimi-k3")
            try assertTrue(CloudProviderPreset.qwen.defaults.models.contains("qwen4-max"),
                           "通义千问预设应包含 qwen4-max")

            guard let qwen35 = CatalogModel.entries.first(where: { $0.id == "qwen35-0.8b-q4km" }),
                  let minicpm = CatalogModel.entries.first(where: { $0.id == "minicpm5-1b-q4km" }) else {
                throw TestFailure("缺少国产端侧 GGUF 目录项")
            }
            try assertTrue(qwen35.byteCount == 532_517_120 && qwen35.downloadSources(preferred: .huggingFace) == [.modelScope],
                           "Qwen3.5-0.8B 大小与源限制对齐 models.md")
            try assertTrue(minicpm.byteCount == 688_065_920 && minicpm.downloadSources(preferred: .mirror) == [.modelScope],
                           "MiniCPM5-1B 大小与源限制对齐 models.md")
        }

        suite.run("实验系统：JSONL 往返、30 列 CSV、指标统计与对照任务集") {
            final class FakeClock: @unchecked Sendable {
                var value: Int64 = 1_000
                func next(_ delta: Int64) -> Int64 { value += delta; return value }
            }
            let clock = FakeClock()
            let trace = GenerationTrace(
                meta: GenerationMeta(
                    target: "CLOUD", reasons: ["TASK_COMPLEX"], mode: "AUTO",
                    privacyPolicy: "REDACT", model: "deepseek-flash", provider: "deepseek",
                    complexity: 70, inputChars: 20, sensitiveFound: 1, agent: "cloud_tools",
                    taskId: "study-math", arm: "AUTO",
                    priceInCnyPerMTok: 1.0, priceOutCnyPerMTok: 2.0
                ),
                clock: { clock.next(100) },
                memoryKb: { 204_800 }
            )
            trace.cloudCharsSent = 32
            trace.sensitiveRedacted = 1
            trace.onText("答案是 ")
            trace.onText("391，因为 7 + 32*12 = 391。")
            trace.onTool(ok: true)
            trace.onTool(ok: false)
            let record = trace.finish(
                success: true,
                error: "line1, \"quoted\"",
                output: "答案是 391，因为 7 + 32*12 = 391。",
                input: "求第 33 项",
                requiredAny: ["391"]
            )
            try assertTrue(record.passed && record.toolCalls == 2 && record.toolFailures == 1,
                           "通过性检查与工具计数准确")
            try assertTrue(record.firstTokenMs == 100 && record.peakPssKb == 204_800,
                           "首 Token 与内存峰值采集准确")
            try assertTrue(record.tokensPerSecond != nil && record.estimatedCostCny != nil,
                           "应算出 TPS 与云端费用估算")

            guard let line = record.encodeLine(), let decoded = GenerationRecord.decodeLine(line) else {
                throw TestFailure("JSONL 往返失败")
            }
            try assertTrue(decoded == record, "GenerationRecord JSONL 编解码一致")

            let csv = MetricsCsv.encode([record])
            try assertTrue(csv.hasPrefix("\u{FEFF}"), "CSV 应带 UTF-8 BOM")
            try assertTrue(MetricsCsv.headers.count == 30, "CSV 固定 30 列对齐 Android")
            try assertTrue(csv.contains("\"line1, \"\"quoted\"\"\""), "RFC 4180 转义应生效")

            let stats = MetricsStats.summarize([record])
            try assertTrue(stats.count == 1 && stats[0].passedCount == 1, "汇总统计正确")
            let rates = MetricsStats.passRateByArm([record])
            try assertTrue(rates["AUTO"] == 1.0, "分组通过率计算正确")
            try assertTrue(ExperimentTasks.all.count == 10 && ExperimentTasks.defaultArms.count == 3,
                           "内置对照实验固定 10 任务 × 3 分组")
        }

        suite.run("智能体工具、多智能体编排与文本协议解析") {
            let val = try MathExpression.evaluate("(3 + 2) * 2^3 - sqrt(16)")
            try assertTrue(MathExpression.format(val) == "36", "表达式求值应为 36")
            try assertTrue(MathExpression.format(try MathExpression.evaluate("0.1")) == "0.1", "去掉多余尾零")
            var divZeroFailed = false
            do { _ = try MathExpression.evaluate("1 / 0") } catch { divZeroFailed = true }
            try assertTrue(divZeroFailed, "除零必须报错")

            let hits = KeywordSearch.rank(
                query: "端云协同 隐私",
                documents: [("user", "我们需要端云协同来保护隐私"), ("assistant", "今天天气不错")],
                limit: 3
            )
            try assertTrue(hits.count == 1 && hits[0].snippet.contains("端云协同"), "关键词检索应命中中文二元组")

            try assertTrue(TaskClassifier.classify("这段 Python 代码报错了，帮我调试") == .coding, "分类为编程")
            try assertTrue(TaskClassifier.classify("请总结这份合同的原文条款") == .document, "分类为文档")
            try assertTrue(ReviewVerdict.parse("PASS").passed, "PASS 应通过")
            let revised = ReviewVerdict.parse("REVISE：缺少复杂度分析；请补充例子")
            try assertTrue(!revised.passed && revised.issues.contains("缺少复杂度分析"), "应识别中文冒号 REVISE：")

            let parsed = TextProtocolToolParser.parse(
                "先算一下<tool_call>{\"name\":\"calculator\",\"arguments\":{\"expression\":\"6*7\"}}</tool_call>完成"
            )
            try assertTrue(parsed.calls.count == 1 && parsed.calls[0].name == "calculator" && parsed.visible == "先算一下完成",
                           "文本协议应提取工具调用并剥离块")
            let unclosed = TextProtocolToolParser.parse("半截<tool_call>{\"name\":\"calculator\"")
            try assertTrue(unclosed.calls.isEmpty && unclosed.visible.contains("<tool_call>"),
                           "未闭合块按普通文本处理")
            let unquoted = TextProtocolToolParser.parse("<tool_call>{name:\"calculator\"}</tool_call>")
            try assertTrue(unquoted.calls.isEmpty, "未加引号的 name 必须拒绝")

            // 测试 OpenAI 兼容工具请求构造与响应解析
            var conn = Connection(name: "DeepSeek", kind: .chatCompletions,
                                  baseURL: "https://api.deepseek.com/v1", model: "deepseek-flash",
                                  preset: .deepSeek)
            conn.temperature = 0.2
            let req = try CloudChat().makeAgentRequest(
                connection: conn,
                key: "sk-test",
                round: AgentRound(
                    systemPrompt: "sys",
                    history: [SeedMessage(role: "user", content: "hi")],
                    userMessage: "2+2=?",
                    tools: ToolRegistry(tools: [CalculatorTool()]).specs(),
                    transcript: []
                )
            )
            let body = try requestBody(req)
            try assertTrue((body["tools"] as? [[String: Any]])?.count == 1, "agent 请求应带 tools")
            let responseJSON = Data(#"{"choices":[{"message":{"content":"","tool_calls":[{"id":"c1","type":"function","function":{"name":"calculator","arguments":"{\"expression\":\"2+2\"}"}}]}}]}"#.utf8)
            let parsedResp = try CloudChat.parseAgentResponse(responseJSON)
            try assertTrue(parsedResp.toolCalls.count == 1 && parsedResp.toolCalls[0].name == "calculator",
                           "应解析 OpenAI tool_calls 响应")
        }

        suite.run("本地模型加载保护：内存预检公式与中断标记一次消费") {
            let modelBytes: Int64 = 512 << 20
            let expectedReq: Int64 = modelBytes + modelBytes / 4 + (512 << 20)
            try assertTrue(LoadGuardPolicy.requiredBytes(modelBytes: modelBytes) == expectedReq,
                           "内存公式与 RouteEnvironment 一致")
            try assertTrue(!LoadGuardPolicy.check(modelBytes: modelBytes, availableBytes: expectedReq - 1, lowMemory: false).allowed,
                           "内存不足时阻止加载")
            try assertTrue(!LoadGuardPolicy.check(modelBytes: modelBytes, availableBytes: expectedReq * 2, lowMemory: true).allowed,
                           "系统低内存标志时阻止加载")
            try assertTrue(LoadGuardPolicy.check(modelBytes: modelBytes, availableBytes: expectedReq, lowMemory: false).allowed,
                           "充足内存放行")

            let tmp = FileManager.default.temporaryDirectory.appending(path: "luma-guard-test-\(UUID().uuidString)")
            defer { try? FileManager.default.removeItem(at: tmp) }
            let guardObj = LocalLoadGuard(baseDirectory: tmp)
            try assertTrue(guardObj.takeInterrupted() == nil, "无标记返回 nil")
            guardObj.beginLoad(modelID: "model-1", startedAtEpochMs: 123_456)
            let hit = guardObj.takeInterrupted()
            try assertTrue(hit?.modelID == "model-1" && hit?.startedAtEpochMs == 123_456, "读取到中断标记")
            try assertTrue(guardObj.takeInterrupted() == nil, "中断标记只消费一次")
            guardObj.beginLoad(modelID: "model-2")
            guardObj.endLoad()
            try assertTrue(guardObj.takeInterrupted() == nil, "正常结束清除标记")
        }

        suite.report()
    }
}

private func readyVoiceEnvironment() -> VoiceEnvironment {
    VoiceEnvironment(permission: .granted, inputDeviceCount: 1, sampleRate: 48_000,
                     inputChannelCount: 1, inputIsFloat32: true,
                     speechModelPresent: true, speechModelIsLFSPointer: false,
                     replyModelPresent: true, language: "zh-CN")
}

// MARK: - 测试基础设施

private struct TestFailure: Error, CustomStringConvertible {
    let description: String
    init(_ message: String) { self.description = message }
}

private final class TestSuite {
    private var passed = 0
    private var failed = 0

    func run(_ name: String, _ body: () throws -> Void) {
        do {
            try body()
            passed += 1
            print("  [PASS] \(name)")
        } catch {
            failed += 1
            print("  [FAIL] \(name) -> \(error)")
        }
    }

    func report() -> Never {
        let total = passed + failed
        print("")
        print("逻辑测试合计：\(total) 项，通过 \(passed) 项，失败 \(failed) 项")
        if failed == 0 {
            print("结果：全部通过")
            exit(0)
        }
        print("结果：存在失败用例")
        exit(1)
    }
}

private func assertTrue(_ condition: Bool, _ message: String) throws {
    guard condition else { throw TestFailure(message) }
}

/// 固定 UTC 日历，供相对时间 / 日期头等时间相关断言注入，避免本机时区影响。
private func utcCalendar() -> Calendar {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "UTC")!
    return calendar
}

private func failureName(_ failure: CloudChat.Failure) -> String {
    switch failure {
    case .invalidConfiguration: return "invalidConfiguration"
    case .invalidResponse: return "invalidResponse"
    case .http(let status, _): return "http(\(status))"
    case .server: return "server"
    case .interrupted: return "interrupted"
    case .empty: return "empty"
    case .unreadableImage: return "unreadableImage"
    case .unsupportedImage: return "unsupportedImage"
    }
}

private func expectFailureName(_ expected: String, _ body: () throws -> Void) throws {
    var caught: CloudChat.Failure? = nil
    do {
        try body()
    } catch let failure as CloudChat.Failure {
        caught = failure
    }
    let actual = caught.map(failureName) ?? "未抛出 CloudChat.Failure"
    try assertTrue(actual == expected, "应抛出 \(expected)，实际 \(actual)")
}

// MARK: - SSE 辅助

private struct FeedResult {
    var chunks: [String]
    var endChunk: String?
    var finished: Bool
}

/// 按 CloudChat.stream 的顺序逐字节喂给 EventStream，并在 finished 时提前停止，最后调用 end()。
private func feed(_ text: String, kind: Connection.ProtocolKind) throws -> FeedResult {
    var parser = EventStream(kind: kind)
    var chunks: [String] = []
    for byte in Data(text.utf8) {
        if let chunk = try parser.consume(byte), !chunk.isEmpty {
            chunks.append(chunk)
        }
        if parser.finished { break }
    }
    var endChunk: String? = nil
    if let chunk = try parser.end(), !chunk.isEmpty {
        endChunk = chunk
        chunks.append(chunk)
    }
    return FeedResult(chunks: chunks, endChunk: endChunk, finished: parser.finished)
}

private func sseEvent(_ event: String?, data: String, lineEnding: String = "\n") -> String {
    var text = ""
    if let event = event {
        text += "event: \(event)\(lineEnding)"
    }
    text += "data: \(data)\(lineEnding)"
    text += lineEnding
    return text
}

private func openAIDeltaJSON(_ content: String) -> String {
    "{\"choices\":[{\"delta\":{\"content\":\"\(content)\"}}]}"
}

private func anthropicDeltaJSON(_ text: String) -> String {
    "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"\(text)\"}}"
}

// MARK: - 固定样本

private func makeConnection(
    kind: Connection.ProtocolKind,
    baseURL: String = "https://api.example.com/v1",
    model: String = "demo-model"
) -> Connection {
    var connection = Connection()
    connection.kind = kind
    connection.baseURL = baseURL
    connection.model = model
    return connection
}

private func samplePersona() -> Persona {
    var persona = Persona()
    persona.name = "小鹿"
    persona.instructions = "请用中文简洁回答"
    return persona
}

private func fullPersona() -> Persona {
    var persona = Persona()
    persona.name = "小鹿"
    persona.background = "森林"
    persona.personality = "温和"
    persona.languageStyle = "口语"
    persona.relationships = "朋友"
    persona.worldview = "现代"
    persona.instructions = "保持简洁"
    persona.memory = "上次聊过猫"
    persona.greeting = "嗨"
    return persona
}

private func requestBody(_ request: URLRequest) throws -> [String: Any] {
    guard let body = request.httpBody,
          let json = try? JSONSerialization.jsonObject(with: body),
          let object = json as? [String: Any] else {
        throw TestFailure("请求体不是合法 JSON 对象")
    }
    return object
}

// MARK: - 独立记忆测试夹具

private struct MemoryFixture {
    let identity = UUID()
    let other = UUID()
    let roleA = UUID()
    let roleB = UUID()
    let worldA = UUID()
    let worldB = UUID()

    var world: StoryWorld {
        StoryWorld(id: worldA, title: "世界 A", summary: "森林", personaIDs: [roleA])
    }

    var entries: [MemoryEntry] {
        [
            MemoryEntry(identityID: identity, text: "通用：喜欢茶",
                        createdAt: Date(timeIntervalSince1970: 1)),
            MemoryEntry(identityID: identity, personaID: roleA, text: "角色 A 专属",
                        createdAt: Date(timeIntervalSince1970: 2)),
            MemoryEntry(identityID: identity, worldID: worldA, text: "世界观 A 专属",
                        createdAt: Date(timeIntervalSince1970: 3)),
            MemoryEntry(identityID: identity, worldID: worldB, text: "世界观 B 专属",
                        createdAt: Date(timeIntervalSince1970: 4)),
            MemoryEntry(identityID: identity, personaID: roleB, text: "角色 B 专属",
                        createdAt: Date(timeIntervalSince1970: 5)),
            MemoryEntry(identityID: other, text: "另一身份",
                        createdAt: Date(timeIntervalSince1970: 6))
        ]
    }
}
