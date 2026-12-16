import Foundation
import UIKit
import XCTest
#if canImport(AppIntentsTesting)
import AppIntentsTesting
#endif

final class ConversationFlowTests: XCTestCase {
    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    #if canImport(AppIntentsTesting)
    @MainActor
    func testSystemSiriDraftFindsRolesAndOpensComposer() async throws {
        guard #available(iOS 27.0, *) else { throw XCTSkip("Requires the system messaging schema.") }
        let app = XCUIApplication()
        app.launch()
        XCTAssertTrue(app.buttons["new-conversation"].waitForExistence(timeout: 15))
        let definitions = IntentDefinitions(bundleIdentifier: "com.luma.local")
        let roles = try await definitions.entities["SiriChatRole"].entities(matching: "Luma")
        XCTAssertFalse(roles.isEmpty)
        let text = "来自 Siri 的草稿 " + UUID().uuidString.prefix(8)
        _ = try await definitions.intents["SiriDraftRoleMessage"]
            .makeIntent(content: AttributedString(text)).run()
        let picker = app.navigationBars["选择角色"]
        XCTAssertTrue(picker.waitForExistence(timeout: 8))
        app.buttons["Luma"].firstMatch.tap()
        let editor = app.descendants(matching: .any)["message-draft"].firstMatch
        XCTAssertTrue(editor.waitForExistence(timeout: 8))
        XCTAssertEqual(editor.value as? String, text)
    }

    @MainActor
    func testSystemSiriSendsToARoleWithLocalFixture() async throws {
        guard #available(iOS 27.0, *) else { throw XCTSkip("Requires the system messaging schema.") }
        let app = XCUIApplication()
        app.launch()
        let model = app.buttons["home-reply-source"]
        XCTAssertTrue(model.waitForExistence(timeout: 8))
        let mode = [model.label, model.value as? String ?? ""].joined(separator: " ")
        try XCTSkipUnless(mode.contains("SmolLM2"), "Use an isolated simulator with the local GGUF test fixture.")

        let definitions = IntentDefinitions(bundleIdentifier: "com.luma.local")
        let roles = try await definitions.entities["SiriChatRole"].entities(matching: "Luma")
        let role = try XCTUnwrap(roles.first)
        let text = "Say hello to the team. " + UUID().uuidString.prefix(8)
        let result = try await definitions.intents["SiriSendRoleMessage"]
            .makeIntent(destination: role, content: AttributedString(text)).run()
        let values: [AnyAppEntity] = try result.value
        XCTAssertEqual(values.count, 1)
        XCTAssertTrue(app.staticTexts[text].waitForExistence(timeout: 8))
        let replies = app.descendants(matching: .any).matching(identifier: "assistant-message")
        XCTAssertTrue(replies.firstMatch.waitForExistence(timeout: 25))

        let editor = app.descendants(matching: .any)["message-draft"].firstMatch
        editor.tap()
        let followUp = "Thanks! Make it sound a little warmer."
        editor.typeText(followUp)
        let send = app.buttons["composer-send"]
        XCTAssertTrue(send.waitForExistence(timeout: 5))
        saveEvidence(app, named: "native-composer-keyboard")
        send.tap()
        XCTAssertTrue(app.staticTexts[followUp].waitForExistence(timeout: 8))
        XCTAssertTrue(replies.element(boundBy: 1).waitForExistence(timeout: 25))
        XCTAssertFalse(send.exists)

        let back = app.navigationBars.buttons["信息"]
        XCTAssertTrue(back.waitForExistence(timeout: 5))
        back.tap()
        let conversation = app.staticTexts[String(text.prefix(36))]
        XCTAssertTrue(conversation.waitForExistence(timeout: 5))
        conversation.tap()
        XCTAssertTrue(app.staticTexts[followUp].waitForExistence(timeout: 5))
        XCTAssertFalse(app.keyboards.firstMatch.exists)
        saveEvidence(app, named: "native-message-thread")
    }
    #endif

    @MainActor
    func testAppleIntelligenceAppearsInChatReplySourceMenu() {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(zh-Hans)"]
        app.launch()
        let compose = app.buttons["new-conversation"]
        XCTAssertTrue(compose.waitForExistence(timeout: 15))
        compose.tap()
        choosePersona("Luma", in: app)

        let tools = app.buttons["chat-options"]
        XCTAssertTrue(tools.waitForExistence(timeout: 5))
        tools.tap()
        let sourceMenu = menuItem(app, "reply-source-menu", "切换回复来源")
        XCTAssertTrue(sourceMenu.waitForExistence(timeout: 5))
        sourceMenu.tap()
        let apple = menuItem(app, "reply-source-apple-intelligence", "Apple 智能")
        if !apple.waitForExistence(timeout: 2), sourceMenu.exists {
            sourceMenu.tap()
        }
        XCTAssertTrue(apple.waitForExistence(timeout: 5))
        apple.tap()
        app.buttons["chat-persona-settings"].tap()
        let source = app.descendants(matching: .any)["contact-reply-source"].firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 5))
        XCTAssertEqual(source.value as? String, "Apple 智能")
        if app.buttons["完成"].exists {
            app.buttons["完成"].tap()
        }
        if tools.waitForExistence(timeout: 5) {
            tools.tap()
            if sourceMenu.waitForExistence(timeout: 5) {
                sourceMenu.tap()
                let local = menuItem(app, "reply-source-local", "本地模型")
                if !local.waitForExistence(timeout: 2), sourceMenu.exists {
                    sourceMenu.tap()
                }
                if local.waitForExistence(timeout: 5) {
                    local.tap()
                }
            }
        }
    }

    // MARK: - 语音通话闪退修复：入口可用性、权限拒绝、开始→取消→挂断

    @MainActor
    func testVoiceCallPermissionDeniedShowsSettingsEntryInsideCallPage() {
        let app = XCUIApplication()
        app.launchArguments += ["-luma_voice_permission_denied"]
        app.launch()
        openLumaChat(in: app)
        // 聊天页电话按钮不再按麦克风授权 / 输入路由提前禁用：始终打开全屏通话页。
        let voice = app.buttons["chat-voice-call"]
        XCTAssertTrue(voice.waitForExistence(timeout: 5))
        XCTAssertTrue(voice.isEnabled, "电话按钮应始终可打开通话页，权限检查放到通话页内")
        voice.tap()

        let reason = app.staticTexts["voice-call-unavailable-reason"].firstMatch
        XCTAssertTrue(reason.waitForExistence(timeout: 5), "通话页必须给出明确权限提示")
        XCTAssertTrue(reason.label.contains("麦克风"), "原因应指向麦克风权限")
        XCTAssertTrue(app.buttons["voice-call-open-settings"].waitForExistence(timeout: 5),
                      "权限拒绝时应提供打开系统设置的直达入口")
        XCTAssertTrue(app.buttons["voice-call-hangup"].isEnabled, "权限拒绝时仍可挂断")
        XCTAssertTrue(app.buttons["voice-call-keypad"].isEnabled,
                      "麦克风不可用时文字键盘入口仍可用")
    }

    @MainActor
    func testVoiceCallEntryEnabledWhenEnvironmentReady() {
        let app = XCUIApplication()
        app.launchArguments += ["-luma_voice_force_ready"]
        app.launch()
        openLumaChat(in: app)
        let voice = app.buttons["chat-voice-call"]
        XCTAssertTrue(voice.waitForExistence(timeout: 5))
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "isEnabled == 1"), object: voice)
        wait(for: [enabled], timeout: 10)
        XCTAssertTrue(voice.isEnabled, "环境就绪时入口可用")
        XCTAssertFalse(app.staticTexts["chat-voice-unavailable-reason"].firstMatch.exists)
    }

    @MainActor
    func testVoiceCallStartCancelHangup() {
        let app = XCUIApplication()
        app.launchArguments += ["-luma_voice_force_ready", "-luma_voice_hold_listening"]
        app.launch()
        openLumaChat(in: app)
        let voice = app.buttons["chat-voice-call"]
        XCTAssertTrue(voice.waitForExistence(timeout: 5))
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "isEnabled == 1"), object: voice)
        wait(for: [enabled], timeout: 10)
        voice.tap()

        let start = app.buttons["voice-call-start"]
        XCTAssertTrue(start.waitForExistence(timeout: 8))
        start.tap()
        let cancel = app.buttons["voice-call-cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 8), "开始后应出现取消入口")
        cancel.tap()
        XCTAssertTrue(app.staticTexts["voice-call-error"].firstMatch.waitForExistence(timeout: 5),
                      "取消应落到 UI 提示而不是崩溃")
        let hangup = app.buttons["voice-call-hangup"]
        XCTAssertTrue(hangup.waitForExistence(timeout: 5), "取消后 App 仍存活")
        hangup.tap()
        XCTAssertFalse(start.exists, "挂断后语音页应关闭")
    }

    @MainActor
    func testVoiceCallCanRetryAfterListeningFails() {
        let app = XCUIApplication()
        app.launchArguments += [
            "-luma_voice_force_ready", "-luma_voice_hold_listening", "-luma_voice_fail_first_listen"
        ]
        app.launch()
        openLumaChat(in: app)
        app.buttons["chat-voice-call"].tap()

        let start = app.buttons["voice-call-start"]
        let hangup = app.buttons["voice-call-hangup"]
        XCTAssertTrue(start.waitForExistence(timeout: 8))
        start.tap()
        XCTAssertTrue(app.staticTexts["voice-call-error"].firstMatch.waitForExistence(timeout: 5))
        XCTAssertTrue(hangup.exists, "聆听启动失败后应留在通话页")
        let readyToRetry = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "isEnabled == 1"), object: start
        )
        wait(for: [readyToRetry], timeout: 5)
        start.tap()
        XCTAssertTrue(app.buttons["voice-call-cancel"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["voice-call-error"].firstMatch.exists)
        hangup.tap()
    }

    @MainActor
    func testVoiceCallBlocksListeningWhileSystemCallIsActive() {
        let app = XCUIApplication()
        app.launchArguments += ["-luma_voice_force_ready", "-luma_voice_system_call_active"]
        app.launch()
        openLumaChat(in: app)
        let voice = app.buttons["chat-voice-call"]
        XCTAssertTrue(voice.waitForExistence(timeout: 5))
        voice.tap()

        let reason = app.descendants(matching: .any)["voice-system-call-active"].firstMatch
        XCTAssertTrue(reason.waitForExistence(timeout: 8))
        let start = app.buttons["voice-call-start"]
        XCTAssertTrue(start.waitForExistence(timeout: 5))
        XCTAssertFalse(start.isEnabled)
        XCTAssertFalse(app.buttons["voice-call-cancel"].exists)
        XCTAssertTrue(app.buttons["voice-call-hangup"].isEnabled)
    }

    @MainActor
    func testVoiceCallMuteStopsAndUnmuteRestartsListening() {
        let app = XCUIApplication()
        app.launchArguments += ["-luma_voice_force_ready", "-luma_voice_hold_listening"]
        app.launch()
        openLumaChat(in: app)
        let voice = app.buttons["chat-voice-call"]
        XCTAssertTrue(voice.waitForExistence(timeout: 5))
        voice.tap()
        let start = app.buttons["voice-call-start"]
        XCTAssertTrue(start.waitForExistence(timeout: 8))
        start.tap()
        let cancel = app.buttons["voice-call-cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 8))
        // 全屏通话页按 iPhone 系统通话布局把静音改成大号圆形按钮。
        let mute = app.buttons["voice-call-mute"]
        XCTAssertTrue(mute.waitForExistence(timeout: 5))
        mute.tap()
        XCTAssertTrue(cancel.waitForNonExistence(timeout: 5))
        XCTAssertFalse(start.isEnabled)
        mute.tap()
        XCTAssertTrue(cancel.waitForExistence(timeout: 8))
        app.buttons["voice-call-hangup"].tap()
    }

    @MainActor
    func testVoiceCallStartWithoutInputDeviceShowsErrorInsteadOfCrashing() {
        let app = XCUIApplication()
        // 只让入口可用；真实音频设备仍按设备实际情况探测，不做持有式伪装。
        app.launchArguments += ["-luma_voice_force_ready"]
        app.launch()
        openLumaChat(in: app)
        let voice = app.buttons["chat-voice-call"]
        XCTAssertTrue(voice.waitForExistence(timeout: 5))
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "isEnabled == 1"), object: voice)
        wait(for: [enabled], timeout: 10)
        voice.tap()
        let start = app.buttons["voice-call-start"]
        XCTAssertTrue(start.waitForExistence(timeout: 8))
        start.tap()

        // 有输入设备时进入聆听；没有输入设备时必须落到错误提示。两种情况都不得闪退。
        let error = app.staticTexts["voice-call-error"].firstMatch
        let listening = app.staticTexts["voice-call-status"].firstMatch
        let outcome = XCTNSPredicateExpectation(predicate: NSPredicate(
            format: "exists == 1"), object: error)
        wait(for: [outcome], timeout: 20)
        XCTAssertTrue(error.exists || listening.exists, "开始后必须有明确状态")
        XCTAssertTrue(app.buttons["voice-call-hangup"].waitForExistence(timeout: 5),
                      "AVFoundation 异常不得让 App 退出")
        app.buttons["voice-call-hangup"].tap()
    }

    @MainActor
    func testVoiceCallFirstPermissionDoesNotDisableStart() {
        let app = XCUIApplication()
        // forceReady 让模型/回复模型就绪，first_permission 再把首次授权置为
        // undetermined 并清空「未激活音频会话时」的输入路由：旧版会据此提前禁用开始。
        app.launchArguments += ["-luma_voice_force_ready", "-luma_voice_first_permission"]
        app.launch()
        openLumaChat(in: app)
        app.buttons["chat-voice-call"].tap()
        let start = app.buttons["voice-call-start"]
        XCTAssertTrue(start.waitForExistence(timeout: 8))
        XCTAssertTrue(start.isEnabled, "首次授权未决不应提前禁用开始按钮")
        start.tap()
        XCTAssertTrue(app.buttons["voice-call-hangup"].waitForExistence(timeout: 8),
                      "请求麦克风权限后 App 不得退出")
        app.buttons["voice-call-hangup"].tap()
    }

    @MainActor
    func testVoiceCallMissingSpeechModelShowsConfigurationEntry() {
        let app = XCUIApplication()
        app.launchArguments += ["-luma_voice_force_ready", "-luma_voice_missing_speech_model"]
        app.launch()
        openLumaChat(in: app)
        app.buttons["chat-voice-call"].tap()
        let reason = app.staticTexts["voice-call-unavailable-reason"].firstMatch
        XCTAssertTrue(reason.waitForExistence(timeout: 8))
        XCTAssertTrue(reason.label.contains("系统") && reason.label.contains("语音识别"),
                      "系统离线识别不可用时应明确说明原生识别限制")
        XCTAssertTrue(app.buttons["voice-call-language-settings"].waitForExistence(timeout: 5),
                      "系统离线识别不可用时应进入通话设置，不应误导到旧模型下载")
        XCTAssertFalse(app.buttons["voice-call-start"].isEnabled)
        app.buttons["voice-call-hangup"].tap()
    }

    @MainActor
    func testVoiceCallNoReplyModelShowsConfigurationEntry() {
        let app = XCUIApplication()
        app.launchArguments += ["-luma_voice_force_ready", "-luma_voice_no_reply_model"]
        app.launch()
        openLumaChat(in: app)
        app.buttons["chat-voice-call"].tap()
        let reason = app.staticTexts["voice-call-unavailable-reason"].firstMatch
        XCTAssertTrue(reason.waitForExistence(timeout: 8))
        XCTAssertTrue(app.buttons["voice-call-configure-reply"].waitForExistence(timeout: 5),
                      "缺本地回复模型时应提供直接配置入口")
        app.buttons["voice-call-hangup"].tap()
    }

    @MainActor
    func testVoiceCallKeypadWorksWhenMicrophoneUnavailable() {
        let app = XCUIApplication()
        app.launchArguments += ["-luma_voice_permission_denied"]
        app.launch()
        openLumaChat(in: app)
        app.buttons["chat-voice-call"].tap()
        XCTAssertTrue(app.buttons["voice-call-keypad"].waitForExistence(timeout: 8))
        app.buttons["voice-call-keypad"].tap()
        let input = app.descendants(matching: .any)["voice-call-keypad-input"].firstMatch
        XCTAssertTrue(input.waitForExistence(timeout: 5))
        input.tap()
        input.typeText("hello")
        XCTAssertTrue(app.buttons["voice-call-keypad-send"].isEnabled)
        app.buttons["voice-call-keypad-send"].tap()
        // 发送后无论回复成功或失败都不得崩溃：主通话页的挂断按钮必须仍在。
        XCTAssertTrue(app.buttons["voice-call-hangup"].waitForExistence(timeout: 10),
                      "文字发送后 App 必须存活")
        app.buttons["完成"].firstMatch.tap()
        app.buttons["voice-call-hangup"].tap()
    }

    @MainActor
    private func openLumaChat(in app: XCUIApplication) {
        let compose = app.buttons["new-conversation"]
        XCTAssertTrue(compose.waitForExistence(timeout: 15))
        compose.tap()
        choosePersona("Luma", in: app)
        XCTAssertTrue(app.navigationBars["Luma"].waitForExistence(timeout: 5))
    }

    @MainActor
    func testLiveCatalogDownloadAndLocalReply() throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["LUMALOCAL_RUN_LIVE_DOWNLOADS"] == "1",
                          "Enable live model download on a fresh QA simulator.")
        let app = XCUIApplication()
        app.launch()
        openLocalModels(in: app)
        app.buttons["在线下载"].tap()

        let download = app.buttons["catalog-model-qwen25-05b-q4km"]
        XCTAssertTrue(download.waitForExistence(timeout: 5))
        XCTAssertEqual(download.label, "下载", "Use a fresh simulator for the live catalog download test.")
        download.tap()
        let progress = app.descendants(matching: .any)["download-progress"].firstMatch
        let moving = XCTNSPredicateExpectation(predicate: NSPredicate(
            format: "exists == YES AND value != nil AND value != %@", "0%"
        ), object: progress)
        wait(for: [moving], timeout: 30)
        let progressScreenshot = XCTAttachment(screenshot: app.screenshot())
        progressScreenshot.name = "LumaLocal-Qwen-Download-Progress"
        progressScreenshot.lifetime = .keepAlways
        add(progressScreenshot)
        app.buttons["取消下载"].tap()
        XCTAssertTrue(download.waitForExistence(timeout: 10))
        XCTAssertEqual(download.label, "下载")
        download.tap()

        let installed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == YES AND label == %@",
                                                                         "使用已下载模型"), object: download)
        wait(for: [installed], timeout: 160)

        app.tabBars.buttons["信息"].tap()
        app.buttons["new-conversation"].tap()
        choosePersona("Luma", in: app)
        let draft = app.descendants(matching: .any)["message-draft"].firstMatch
        XCTAssertTrue(draft.waitForExistence(timeout: 5))
        draft.tap()
        draft.typeText("Say hello in Chinese in one sentence.")
        app.buttons["发送到本地模型"].tap()
        let reply = app.staticTexts.matching(identifier: "assistant-message").firstMatch
        XCTAssertTrue(reply.waitForExistence(timeout: 50))
        XCTAssertFalse(reply.label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "LumaLocal-Downloaded-Qwen-Reply"
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }

    @MainActor
    func testFilesImportAndLocalReply() throws {
        let modelName = "SmolLM2-135M-Instruct-Q4_K_M"
        let app = XCUIApplication()
        app.launch()
        openLocalModels(in: app)
        let selected = app.buttons.matching(NSPredicate(format: "value == %@ AND identifier BEGINSWITH %@",
                                                       "当前模型", "local-model-")).firstMatch
        let previousID = selected.exists ? selected.identifier : ""
        app.buttons["导入 GGUF"].tap()

        let file = app.descendants(matching: .any).matching(NSPredicate(
            format: "label BEGINSWITH %@", modelName + ".gguf"
        )).firstMatch
        if !file.waitForExistence(timeout: 3) {
            let browse = app.buttons.matching(NSPredicate(format: "label IN %@", ["Browse", "浏览"])).firstMatch
            if browse.exists { browse.tap() }
            let local = app.descendants(matching: .any).matching(NSPredicate(
                format: "label IN %@", ["On My iPhone", "我的 iPhone", "我的iPhone"]
            )).firstMatch
            if local.waitForExistence(timeout: 4) { local.tap() }
        }
        guard file.waitForExistence(timeout: 5) else {
            print(app.debugDescription)
            throw XCTSkip("Seed Files on this QA simulator with scripts/prepare-gguf-test.sh <UDID>.")
        }
        file.tap()

        let open = app.buttons.matching(NSPredicate(format: "label IN %@", ["Open", "打开"])).firstMatch
        if open.exists && open.isHittable { open.tap() }
        let newlySelected = app.buttons.matching(NSPredicate(
            format: "value == %@ AND identifier BEGINSWITH %@ AND identifier != %@ AND label CONTAINS %@",
            "当前模型", "local-model-", previousID, modelName)).firstMatch
        XCTAssertTrue(newlySelected.waitForExistence(timeout: 20))
        app.tabBars.buttons["信息"].tap()
        app.buttons["new-conversation"].tap()
        choosePersona("Luma", in: app)

        let draft = app.descendants(matching: .any)["message-draft"].firstMatch
        XCTAssertTrue(draft.waitForExistence(timeout: 5))
        draft.tap()
        draft.typeText("Say hello in one short sentence.")
        app.buttons["发送到本地模型"].tap()
        let reply = app.staticTexts.matching(identifier: "assistant-message").firstMatch
        XCTAssertTrue(reply.waitForExistence(timeout: 45))
        XCTAssertFalse(reply.label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        let clock = app.descendants(matching: .any)["message-date-header"].firstMatch
        XCTAssertTrue(clock.waitForExistence(timeout: 5))
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "LumaLocal-GGUF-Reply"
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }

    @MainActor
    func testCreateConversationAndReopenAfterRelaunch() {
        let app = XCUIApplication()
        let roleName = "QA " + UUID().uuidString.prefix(8)
        let greeting = "Hello " + UUID().uuidString.prefix(8)
        app.launch()

        let roles = app.tabBars.buttons["角色"]
        XCTAssertTrue(roles.waitForExistence(timeout: 15))
        XCTAssertTrue(app.tabBars.buttons["我的"].exists)
        roles.tap()
        app.buttons["添加角色"].tap()

        let name = app.textFields["persona-name"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        name.tap()
        name.typeText(roleName)
        let opening = app.descendants(matching: .any)["persona-greeting"].firstMatch
        XCTAssertTrue(opening.exists)
        if !opening.isHittable { app.swipeUp() }
        opening.tap()
        opening.typeText(greeting)
        app.buttons["保存"].tap()

        app.tabBars.buttons["信息"].tap()
        let compose = app.buttons["new-conversation"]
        XCTAssertTrue(compose.waitForExistence(timeout: 5))
        compose.tap()
        choosePersona(roleName, in: app)
        XCTAssertTrue(app.navigationBars[roleName].waitForExistence(timeout: 5))
        // D1：开场白改由进入空会话时注入（store.enterConversation），等它出现后再断言。
        XCTAssertTrue(app.staticTexts[greeting].waitForExistence(timeout: 5))

        app.terminate()
        app.launch()
        XCTAssertTrue(app.navigationBars["信息"].waitForExistence(timeout: 15))
        let conversation = app.staticTexts[roleName].firstMatch
        XCTAssertTrue(conversation.waitForExistence(timeout: 5))
        conversation.tap()
        XCTAssertTrue(app.staticTexts[greeting].waitForExistence(timeout: 5))
    }

    @MainActor
    func testChatSeparatesAttachmentAndModelMenus() {
        let app = XCUIApplication()
        app.launch()
        openLumaChat(in: app)
        XCTAssertTrue(app.buttons["chat-voice-call"].exists)
        XCTAssertTrue(app.buttons["chat-persona-settings"].exists)
        XCTAssertFalse(app.buttons["chat-history"].exists)

        let attachments = app.buttons["composer-plus"]
        attachments.tap()
        XCTAssertTrue(app.buttons["从相册选择"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["从文件导入"].exists)
        XCTAssertFalse(menuItem(app, "reply-source-menu", "切换回复来源").exists)
        XCTAssertFalse(menuItem(app, "chat-deep-thinking", "深度思考").exists)
        app.navigationBars["Luma"].tap()

        let options = app.buttons["chat-options"]
        XCTAssertTrue(options.waitForExistence(timeout: 5))
        options.tap()
        XCTAssertTrue(menuItem(app, "reply-source-menu", "切换回复来源").waitForExistence(timeout: 5))
        XCTAssertTrue(menuItem(app, "composer-model-settings", "模型与设置").exists)
    }

    @MainActor
    func testMemorySummarySettingsUseSeparateCloudOptIn() {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(zh-Hans)"]
        app.launch()
        let moments = app.tabBars.buttons["朋友圈"]
        XCTAssertTrue(moments.waitForExistence(timeout: 15))
        moments.tap()
        let memory = app.segmentedControls["moments-content"].buttons["记忆"]
        XCTAssertTrue(memory.waitForExistence(timeout: 5))
        memory.tap()

        let automatic = app.switches["memory-auto-summary"]
        XCTAssertTrue(automatic.waitForExistence(timeout: 5))
        let control = automatic.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.5))
        if (automatic.value as? String) == "1" {
            control.tap()
        }
        XCTAssertEqual(automatic.value as? String, "0")
        control.tap()
        let cloud = app.switches["memory-summary-allow-cloud"]
        XCTAssertTrue(cloud.waitForExistence(timeout: 5))
        XCTAssertEqual(cloud.value as? String, "0", "开启自动总结不授权云端调用")
        XCTAssertTrue(app.descendants(matching: .any)["memory-summary-threshold"].firstMatch.exists)
        control.tap()
        XCTAssertFalse(cloud.exists)
    }

    @MainActor
    func testIdentityAndMomentCommentSurviveRelaunchAndRemainIsolated() {
        let app = XCUIApplication()
        let suffix = UUID().uuidString.prefix(8)
        let identity = "Profile \(suffix)"
        let post = "Post \(suffix)"
        let comment = "Comment \(suffix)"
        app.launch()

        let profileTab = app.tabBars.buttons["我的"]
        XCTAssertTrue(profileTab.waitForExistence(timeout: 15))
        profileTab.tap()
        let switcher = app.buttons["profile-identity"]
        XCTAssertTrue(switcher.waitForExistence(timeout: 5))
        switcher.tap()
        let name = app.textFields["身份名称"]
        // Prior QA runs may have filled the list.
        for _ in 0..<5 where !name.isHittable { app.swipeUp() }
        name.tap()
        name.typeText(identity)
        app.buttons["add-identity"].tap()
        let profile = app.buttons.containing(.staticText, identifier: identity).firstMatch
        XCTAssertTrue(profile.waitForExistence(timeout: 5))
        if !profile.isHittable { app.swipeDown() }
        profile.tap()

        switcher.tap()
        app.buttons["编辑身份资料"].tap()
        let bio = app.descendants(matching: .any)["身份自述"].firstMatch
        XCTAssertTrue(bio.waitForExistence(timeout: 5))
        bio.tap()
        bio.typeText("Test biography")
        app.buttons["保存"].tap()
        app.buttons["完成"].tap()

        app.tabBars.buttons["朋友圈"].tap()
        app.buttons["moments-compose"].tap()
        let postDraft = app.descendants(matching: .any)["moment-text"].firstMatch
        XCTAssertTrue(postDraft.waitForExistence(timeout: 5))
        postDraft.tap()
        postDraft.typeText(post)
        app.buttons["moments-publish"].tap()
        XCTAssertTrue(app.staticTexts[post].waitForExistence(timeout: 5))
        app.buttons["moment-comments"].firstMatch.tap()
        let commentDraft = app.descendants(matching: .any)["moment-comment-draft"].firstMatch
        XCTAssertTrue(commentDraft.waitForExistence(timeout: 5))
        commentDraft.tap()
        commentDraft.typeText(comment)
        app.buttons["发送评论"].tap()
        let preview = app.staticTexts["\(identity)：\(comment)"]
        XCTAssertTrue(preview.waitForExistence(timeout: 5))

        app.terminate()
        app.launch()
        app.tabBars.buttons["朋友圈"].tap()
        XCTAssertTrue(preview.waitForExistence(timeout: 5))
        profileTab.tap()
        switcher.tap()
        let defaultProfile = app.buttons["identity-00000000-0000-0000-0000-000000000001"]
        XCTAssertTrue(defaultProfile.waitForExistence(timeout: 5))
        defaultProfile.tap()
        app.tabBars.buttons["朋友圈"].tap()
        XCTAssertTrue(app.navigationBars["朋友圈"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts[post].exists)
        XCTAssertFalse(preview.exists)
    }

    @MainActor
    func testDivinationDrawsThreeCards() {
        let app = XCUIApplication()
        app.launch()
        let tarot = app.buttons["chat-home-divination"]
        XCTAssertTrue(tarot.waitForExistence(timeout: 15))
        tarot.tap()
        XCTAssertTrue(app.navigationBars["占卜"].waitForExistence(timeout: 5))
        let topic = app.textFields["想聊的话题（可选）"]
        topic.tap()
        topic.typeText("A new beginning")
        app.buttons["抽三张牌"].tap()
        XCTAssertTrue(app.staticTexts["A new beginning"].exists)
        XCTAssertTrue(app.staticTexts["现状"].exists)
        if !app.staticTexts["行动"].exists { app.swipeUp() }
        XCTAssertTrue(app.staticTexts["提醒"].exists)
        XCTAssertTrue(app.staticTexts["行动"].exists)
        XCTAssertTrue(app.buttons["重新抽牌"].exists)
    }

    @MainActor
    func testChatHistoryOpensFromContactCard() {
        let app = XCUIApplication()
        app.launch()
        openLumaChat(in: app)
        app.buttons["chat-persona-settings"].tap()
        let history = app.buttons["chat-history"]
        XCTAssertTrue(history.waitForExistence(timeout: 8))
        history.tap()
        XCTAssertTrue(app.navigationBars["对话记录"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["history-new-conversation"].exists)
        let entries = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "history-conversation-"))
        XCTAssertTrue(entries.firstMatch.waitForExistence(timeout: 5))
        entries.firstMatch.tap()
        XCTAssertTrue(app.navigationBars["Luma"].waitForExistence(timeout: 5))
    }

    /// P2-2 输入与空态冒烟：无开场白角色 → 空会话欢迎页；点第 2 条建议填入草稿；
    /// 返回列表再进入同一会话草稿仍在（store 内存草稿）；工具菜单「模型与设置」可打开
    /// 本地模型页（角色未绑定模型 + 当前本地来源）。
    /// 只新增带 UUID 后缀的角色/会话，不清空既有 QA 数据。
    @MainActor
    func testWelcomeSuggestionFillsDraftThatSurvivesReenteringConversation() {
        let app = XCUIApplication()
        let roleName = "QA Empty " + UUID().uuidString.prefix(8)
        let suggestion = "我有一个想法，想听听你的意见"
        app.launch()

        // 添加一个没有开场白的角色：创建出的会话没有任何消息，才会出现欢迎页。
        let roles = app.tabBars.buttons["角色"]
        XCTAssertTrue(roles.waitForExistence(timeout: 15))
        roles.tap()
        app.buttons["添加角色"].tap()
        let name = app.textFields["persona-name"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        name.tap()
        name.typeText(roleName)
        app.buttons["保存"].tap()
        XCTAssertTrue(app.navigationBars["角色"].waitForExistence(timeout: 5))

        // 新建对话并进入该角色。
        app.tabBars.buttons["信息"].tap()
        let compose = app.buttons["new-conversation"]
        XCTAssertTrue(compose.waitForExistence(timeout: 8))
        compose.tap()
        choosePersona(roleName, in: app)
        XCTAssertTrue(app.navigationBars[roleName].waitForExistence(timeout: 8))

        // 空会话欢迎页：标题逐字对齐 Android welcome_title + 第 2 条建议。
        let welcomeTitle = app.staticTexts["chat-welcome-title"]
        XCTAssertTrue(welcomeTitle.waitForExistence(timeout: 5))
        XCTAssertEqual(welcomeTitle.label, "聊聊今天吧")
        XCTAssertTrue(app.descendants(matching: .any)["chat-welcome"].firstMatch.exists)
        let suggestionButton = app.buttons["chat-welcome-suggestion-1"]
        XCTAssertTrue(suggestionButton.waitForExistence(timeout: 5))
        suggestionButton.tap()

        let draft = app.descendants(matching: .any)["message-draft"].firstMatch
        XCTAssertTrue(draft.waitForExistence(timeout: 5))
        wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", suggestion),
                                             object: draft)], timeout: 5)

        // 返回列表再进入该会话：草稿由 ChatStore 内存恢复（复用页面级 @State 会丢失）。
        let back = app.navigationBars.buttons["信息"]
        XCTAssertTrue(back.waitForExistence(timeout: 5))
        back.tap()
        XCTAssertTrue(app.buttons["new-conversation"].waitForExistence(timeout: 8))
        let conversationRow = app.staticTexts[roleName].firstMatch
        XCTAssertTrue(conversationRow.waitForExistence(timeout: 5))
        conversationRow.tap()
        XCTAssertTrue(app.navigationBars[roleName].waitForExistence(timeout: 8))
        let reopenedDraft = app.descendants(matching: .any)["message-draft"].firstMatch
        XCTAssertTrue(reopenedDraft.waitForExistence(timeout: 5))
        wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", suggestion),
                                             object: reopenedDraft)], timeout: 5)

        // 工具菜单「模型与设置」：角色未绑定模型、当前为本地来源 → 打开本地模型页。
        app.buttons["chat-options"].tap()
        let modelSettings = app.buttons.matching(NSPredicate(
            format: "identifier == %@ OR label == %@", "composer-model-settings", "模型与设置"
        )).firstMatch
        XCTAssertTrue(modelSettings.waitForExistence(timeout: 5))
        modelSettings.tap()
        XCTAssertTrue(app.navigationBars["本地模型"].waitForExistence(timeout: 10))
        let done = app.buttons["完成"]
        XCTAssertTrue(done.waitForExistence(timeout: 5))
        done.tap()
        XCTAssertTrue(app.navigationBars[roleName].waitForExistence(timeout: 5))

        // 清空草稿，避免同一 App 会话内后续用例/人工检查看到残留（草稿本身只在内存）。
        let draftToClear = app.descendants(matching: .any)["message-draft"].firstMatch
        XCTAssertTrue(draftToClear.waitForExistence(timeout: 5))
        draftToClear.coordinate(withNormalizedOffset: CGVector(dx: 0.99, dy: 0.5)).tap()
        let delete = app.keyboards.keys.matching(NSPredicate(
            format: "identifier == %@ OR label IN[c] %@", "delete", ["delete", "削除", "删除", "退格"]
        )).firstMatch
        if delete.waitForExistence(timeout: 2) {
            delete.press(forDuration: 1.8)
        } else {
            draftToClear.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: suggestion.count))
        }
        XCTAssertTrue(app.buttons["composer-send"].waitForNonExistence(timeout: 5))
    }

    // MARK: - XCUITest 系统粘贴与逐字断言
    // 证据要求：必须断言输入框 value 逐字等于剪贴板内容；仅「点到了菜单」不算通过。
    @MainActor
    func testPasteIntoMessageDraft() throws {
        let expected = "PASTE-TEST-20261108-你好Luma"
        UIPasteboard.general.string = expected
        defer { UIPasteboard.general.items = [] }
        let app = XCUIApplication()
        app.launch()
        print("[PASTE-QA] CASE_BEGIN testPasteIntoMessageDraft")
        print("[PASTE-QA] expected=\(expected)")
        print("[PASTE-QA] expected_utf8=\(Array(expected.utf8))")

        let chatTab = app.tabBars.buttons["信息"]
        XCTAssertTrue(chatTab.waitForExistence(timeout: 15), "[PASTE-QA] 对话 Tab 未出现")
        chatTab.tap()
        let compose = app.buttons["new-conversation"]
        XCTAssertTrue(compose.waitForExistence(timeout: 8), "[PASTE-QA] new-conversation 未出现")
        compose.tap()
        choosePersona("Luma", in: app)
        let draft = app.descendants(matching: .any)["message-draft"].firstMatch
        XCTAssertTrue(draft.waitForExistence(timeout: 10), "[PASTE-QA] message-draft 未出现")
        print("[PASTE-QA] draft.value_before=\(String(describing: draft.value))")
        draft.tap()
        sleep(1)

        let pasteLabels = ["粘贴", "Paste", "貼上", "粘贴并匹配样式", "Paste and Match Style", "粘贴并匹配格式"]
        let pastePredicate = NSPredicate(format: "label IN %@ OR identifier IN %@", pasteLabels, pasteLabels)

        func dumpPasteControls(_ tag: String) {
            let menuItems = app.menuItems.allElementsBoundByIndex
            print("[PASTE-QA] \(tag) menuItems.count=\(menuItems.count)")
            for item in menuItems.prefix(20) {
                print("[PASTE-QA] \(tag) menuItem label=<\(item.label)> id=<\(item.identifier)> hittable=\(item.isHittable)")
            }
            let matched = app.descendants(matching: .any).matching(pastePredicate).allElementsBoundByIndex
            print("[PASTE-QA] \(tag) anyPasteMatched.count=\(matched.count)")
            for item in matched.prefix(20) {
                print("[PASTE-QA] \(tag) any type=\(item.elementType.rawValue) label=<\(item.label)> id=<\(item.identifier)> hittable=\(item.isHittable)")
            }
        }

        func tryTapPaste(_ tag: String) -> Bool {
            for confirm in ["允许粘贴", "Allow Paste"] {
                let button = app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", confirm)).firstMatch
                if button.exists && button.isHittable {
                    print("[PASTE-QA] \(tag) 点击系统粘贴授权确认 <\(confirm)>")
                    button.tap()
                    sleep(1)
                }
            }
            let candidates = [
                app.menuItems.matching(pastePredicate).firstMatch,
                app.buttons.matching(pastePredicate).firstMatch,
                app.descendants(matching: .any).matching(pastePredicate).firstMatch
            ]
            for candidate in candidates {
                if candidate.exists && candidate.isHittable {
                    print("[PASTE-QA] \(tag) HIT label=<\(candidate.label)> id=<\(candidate.identifier)> type=\(candidate.elementType.rawValue)")
                    candidate.tap()
                    return true
                }
            }
            return false
        }

        var tapped = false

        // 触发方式 1：聚焦后长按 1.3s 唤出编辑菜单
        draft.press(forDuration: 1.3)
        sleep(1)
        dumpPasteControls("T1-longpress-1.3s")
        tapped = tryTapPaste("T1-longpress-1.3s")

        // 触发方式 2：双击输入框
        if !tapped {
            draft.doubleTap()
            sleep(1)
            dumpPasteControls("T2-doubletap")
            tapped = tryTapPaste("T2-doubletap")
        }

        // 触发方式 3：重新聚焦后长按 2.5s
        if !tapped {
            draft.tap()
            sleep(1)
            draft.press(forDuration: 2.5)
            sleep(1)
            dumpPasteControls("T3-longpress-2.5s")
            tapped = tryTapPaste("T3-longpress-2.5s")
        }

        let evidenceScreenshot = XCTAttachment(screenshot: app.screenshot())
        evidenceScreenshot.name = "LumaLocal-Paste-MessageDraft"
        evidenceScreenshot.lifetime = .keepAlways
        add(evidenceScreenshot)

        if !tapped {
            print("[PASTE-QA] FATAL 三种触发方式均未找到可点击的粘贴控件")
            print("[PASTE-QA] UI_TREE_BEGIN")
            print(String(app.debugDescription.prefix(30000)))
            print("[PASTE-QA] UI_TREE_END")
            XCTFail("[PASTE-QA] XCUITest 未能触发系统粘贴；详见日志 UI_TREE 与 menuItems 诊断")
            return
        }

        sleep(1)
        let actual = draft.value as? String
        print("[PASTE-QA] draft.value_after=\(String(describing: actual))")
        print("[PASTE-QA] actual_utf8=\(Array((actual ?? "").utf8))")
        print("[PASTE-QA] expected_utf8=\(Array(expected.utf8))")
        XCTAssertEqual(actual ?? "<nil>", expected,
                       "[PASTE-QA] 粘贴后输入框 value 必须逐字等于剪贴板内容（中文不得乱码/丢失）")
        print("[PASTE-QA] CASE_END PASS value_exact_match=1")
    }

    @MainActor
    func testPastedImageCanBePreviewedAndCleared() {
        let app = XCUIApplication()
        app.launchArguments += ["-luma_seed_pasteboard_image"]
        let pasteboard = UIPasteboard.general
        defer { pasteboard.items = [] }
        let image = UIGraphicsImageRenderer(size: CGSize(width: 16, height: 16)).image { context in
            UIColor.systemBlue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 16, height: 16))
        }
        pasteboard.image = image

        app.launch()
        let compose = app.buttons["new-conversation"]
        XCTAssertTrue(compose.waitForExistence(timeout: 15))
        compose.tap()
        choosePersona("Luma", in: app)
        let tools = app.buttons["composer-plus"]
        XCTAssertTrue(tools.waitForExistence(timeout: 5))
        tools.tap()
        let paste = app.descendants(matching: .any)["paste-attachment"].firstMatch
        XCTAssertTrue(paste.waitForExistence(timeout: 5))
        paste.tap()
        let preview = app.buttons["预览图片"]
        XCTAssertTrue(preview.waitForExistence(timeout: 5))
        preview.tap()
        XCTAssertTrue(app.navigationBars["图片预览"].waitForExistence(timeout: 5))
        app.buttons["完成"].tap()
        app.buttons["清除附件"].tap()
        XCTAssertFalse(preview.exists)
    }

    @MainActor
    func testRoleMomentsAndWhispersFromTheirEntryPoints() {
        let app = XCUIApplication()
        app.launch()
        let moments = app.tabBars.buttons["朋友圈"]
        XCTAssertTrue(moments.waitForExistence(timeout: 15))
        moments.tap()
        app.buttons["角色发动态"].tap()
        let generationPage = app.navigationBars["角色发动态"]
        XCTAssertTrue(generationPage.waitForExistence(timeout: 5))
        app.buttons["Luma"].tap()
        app.buttons["开始生成"].tap()
        XCTAssertTrue(generationPage.waitForNonExistence(timeout: 45))
        XCTAssertTrue(app.navigationBars["朋友圈"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["generated-moment-text"].firstMatch.waitForExistence(timeout: 45))

        let comments = app.buttons["moment-comments"].firstMatch
        XCTAssertTrue(comments.waitForExistence(timeout: 5))
        for _ in 0..<4 where !comments.isHittable { app.swipeUp() }
        comments.tap()
        let roleComment = app.buttons["角色评论"]
        XCTAssertTrue(roleComment.waitForExistence(timeout: 5))
        roleComment.tap()
        XCTAssertTrue(app.navigationBars["角色评论"].waitForExistence(timeout: 5))
        app.buttons["Luma"].tap()
        app.buttons["开始生成"].tap()
        XCTAssertTrue(app.staticTexts["generated-comment-text"].firstMatch.waitForExistence(timeout: 45))
        app.buttons["完成"].tap()

        app.tabBars.buttons["信息"].tap()
        app.buttons["new-conversation"].tap()
        choosePersona("Luma", in: app)
        app.buttons["chat-options"].tap()
        app.buttons["悄悄话"].tap()
        XCTAssertTrue(app.navigationBars["悄悄话"].waitForExistence(timeout: 5))
        app.buttons["让角色写一条"].tap()
        XCTAssertTrue(app.staticTexts["whisper-text"].firstMatch.waitForExistence(timeout: 45))
        app.buttons["完成"].tap()
        // 语音通话入口已恢复；环境不可用时按钮禁用并在聊天页给出明确原因。
        XCTAssertTrue(app.buttons["chat-voice-call"].exists)
        app.buttons["chat-options"].tap()
        let thinking = menuItem(app, "chat-deep-thinking", "深度思考")
        XCTAssertTrue(thinking.waitForExistence(timeout: 5))
        thinking.tap()
        XCTAssertFalse(app.buttons["深度思考已开启"].exists)
    }

    @MainActor
    private func choosePersona(_ name: String, in app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
        let openedMenu = app.collectionViews.containing(.button, identifier: "Luma").firstMatch
        guard openedMenu.waitForExistence(timeout: 5) else {
            XCTFail("新对话的角色菜单未打开", file: file, line: line)
            return
        }
        // UIKit recycles the Luma cell when it scrolls out and reports some clipped cells as hittable.
        let button = openedMenu.buttons[name]
        let menuFrame = openedMenu.frame
        let window = app.windows.firstMatch
        let windowFrame = window.frame
        let visibleHeight = min(menuFrame.height, windowFrame.height * 0.57)
        let visibleBottom = menuFrame.minY + visibleHeight
        let origin = window.coordinate(withNormalizedOffset: .zero)
        let x = menuFrame.midX - windowFrame.minX
        let y = menuFrame.minY - windowFrame.minY
        let start = origin.withOffset(CGVector(dx: x, dy: y + visibleHeight * 0.8))
        let end = origin.withOffset(CGVector(dx: x, dy: y + visibleHeight * 0.3))
        for _ in 0..<5 {
            if button.isHittable && button.frame.midY < visibleBottom {
                button.tap()
                return
            }
            start.press(forDuration: 0.05, thenDragTo: end)
        }
        XCTFail("无法在新对话菜单选中角色 \(name)", file: file, line: line)
    }

    /// 应用内语言选择器可达性（只读）。
    ///
    /// 实际的「切换即时生效 / 重启保留 / 不依赖系统语言」由
    /// `ChatStoreTests.testInAppLanguage*` 三个纯逻辑用例覆盖；
    /// 这里刻意不改动全局语言设置，避免污染同一模拟器上其余中文文案用例。
    @MainActor
    func testInAppLanguagePickerOffersThreeModes() throws {
        let app = XCUIApplication()
        app.launch()
        let profile = app.tabBars.buttons["我的"]
        XCTAssertTrue(profile.waitForExistence(timeout: 20))
        profile.tap()
        app.buttons["profile-settings"].tap()
        let appearance = app.buttons["settings-appearance"]
        XCTAssertTrue(appearance.waitForExistence(timeout: 10))
        appearance.tap()
        let picker = app.descendants(matching: .any)["language-picker"]
        XCTAssertTrue(picker.waitForExistence(timeout: 8), "外观面板应包含语言选择器")
        for mode in ["system", "zh", "en"] {
            let option = app.buttons["language-option-\(mode)"]
            XCTAssertTrue(option.waitForExistence(timeout: 5), "缺少语言选项 \(mode)")
        }
    }

    @MainActor
    func testAndroidAlignedNavigationAndChatLayout() {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(zh-Hans)", "-luma.appearance", "dark"]
        app.launch()

        let tabs = app.tabBars.firstMatch
        XCTAssertTrue(tabs.buttons["信息"].waitForExistence(timeout: 20))
        XCTAssertEqual(Set(tabs.buttons.allElementsBoundByIndex.map(\.label)),
                       Set(["信息", "角色", "朋友圈", "我的"]))
        XCTAssertTrue(app.searchFields.firstMatch.exists)
        XCTAssertTrue(app.buttons["home-reply-source"].exists)
        saveEvidence(app, named: "luma-messages-dark")

        tabs.buttons["角色"].tap()
        XCTAssertTrue(app.navigationBars["角色"].waitForExistence(timeout: 5))
        saveEvidence(app, named: "luma-roles-dark")

        tabs.buttons["朋友圈"].tap()
        let memory = app.segmentedControls.buttons["记忆"]
        XCTAssertTrue(memory.waitForExistence(timeout: 5))
        saveEvidence(app, named: "luma-moments-dark")
        memory.tap()
        XCTAssertTrue(memory.isSelected)
        let compose = app.buttons["moments-compose"]
        compose.tap()
        XCTAssertTrue(app.navigationBars["发表动态"].waitForExistence(timeout: 5))
        app.buttons["取消"].tap()

        tabs.buttons["我的"].tap()
        XCTAssertTrue(app.buttons["profile-identity"].waitForExistence(timeout: 5))
        saveEvidence(app, named: "luma-profile-dark")
        app.buttons["profile-settings"].tap()
        XCTAssertTrue(app.buttons["settings-local-models"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["settings-cloud"].exists)
        XCTAssertTrue(app.switches["settings-provider-thinking"].exists)
        XCTAssertTrue(app.switches["settings-generation-activity"].exists)
        XCTAssertTrue(app.buttons["settings-incoming-call"].exists)

        tabs.buttons["信息"].tap()
        app.buttons["new-conversation"].tap()
        choosePersona("Luma", in: app)
        XCTAssertTrue(app.buttons["chat-persona-settings"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["chat-voice-call"].exists)
        XCTAssertFalse(app.buttons["chat-more"].exists)
        XCTAssertFalse(tabs.buttons["信息"].isHittable)
        XCTAssertTrue(app.descendants(matching: .any)["message-draft"].firstMatch.exists)
        saveEvidence(app, named: "luma-chat-dark")
        app.buttons["composer-plus"].tap()
        XCTAssertTrue(app.buttons["从相册选择"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["从文件导入"].exists)
    }

    @MainActor
    func testGennChatSearchSheetAndDockRestoresAfterBack() {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(zh-Hans)"]
        app.launch()
        openLumaChat(in: app)
        let options = app.buttons["chat-options"]
        XCTAssertTrue(options.waitForExistence(timeout: 6))
        options.tap()
        let search = menuItem(app, "chat-search-messages", "搜索聊天内容")
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        search.tap()
        XCTAssertTrue(app.navigationBars["搜索聊天内容"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.searchFields.firstMatch.waitForExistence(timeout: 5))
        app.buttons["完成"].tap()
        let back = app.navigationBars.buttons["信息"].firstMatch
        XCTAssertTrue(back.waitForExistence(timeout: 5))
        back.tap()
        let tab = app.tabBars.buttons["信息"]
        XCTAssertTrue(tab.waitForExistence(timeout: 8))
        XCTAssertTrue(tab.isHittable, "返回聊天列表后 Dock 不应保持隐藏")
    }

    @MainActor
    func testGennRoleQRCodeAndWeChatMomentsComposerEntries() {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(zh-Hans)"]
        app.launch()
        let roles = app.tabBars.buttons["角色"]
        XCTAssertTrue(roles.waitForExistence(timeout: 12))
        roles.tap()
        let qr = app.buttons["persona-qr-transfer"]
        XCTAssertTrue(qr.waitForExistence(timeout: 8))
        qr.tap()
        XCTAssertTrue(app.navigationBars["角色二维码"].waitForExistence(timeout: 8))
        XCTAssertTrue(app.buttons["扫描二维码"].exists)
        app.buttons["完成"].tap()
        app.tabBars.buttons["朋友圈"].tap()
        app.buttons["moments-compose"].tap()
        XCTAssertTrue(app.navigationBars["发表动态"].waitForExistence(timeout: 8))
        XCTAssertTrue(app.descendants(matching: .any)["moment-text"].firstMatch.exists)
        XCTAssertTrue(app.buttons["谁可以看"].exists)
        app.buttons["谁可以看"].tap()
        let onlyMe = app.buttons["仅自己可见"]
        XCTAssertTrue(onlyMe.waitForExistence(timeout: 6))
        onlyMe.tap()
        XCTAssertTrue(app.staticTexts["仅自己可见"].waitForExistence(timeout: 5))
        app.buttons["取消"].tap()
    }

    @MainActor
    private func openLocalModels(in app: XCUIApplication) {
        let profile = app.tabBars.buttons["我的"]
        XCTAssertTrue(profile.waitForExistence(timeout: 15))
        profile.tap()
        app.buttons["profile-settings"].tap()
        app.buttons["settings-local-models"].tap()
    }

    @MainActor
    private func saveEvidence(_ app: XCUIApplication, named name: String) {
        let shot = app.screenshot()
        let attachment = XCTAttachment(screenshot: shot)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
        if let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first {
            try? shot.pngRepresentation.write(to: documents.appendingPathComponent("\(name).png"))
        }
    }

    @MainActor
    private func menuItem(_ app: XCUIApplication, _ id: String, _ label: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(
            format: "identifier == %@ OR label == %@", id, label
        )).firstMatch
    }

    @MainActor
    func testChatWallpaperPresetPersistsAcrossRelaunch() {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(zh-Hans)"]
        app.launch()
        openLumaChat(in: app)
        app.buttons["chat-options"].tap()
        let wallpaper = menuItem(app, "chat-wallpaper", "聊天背景")
        XCTAssertTrue(wallpaper.waitForExistence(timeout: 5))
        wallpaper.tap()
        let preview = app.descendants(matching: .any)["wallpaper-preview"].firstMatch
        XCTAssertTrue(preview.waitForExistence(timeout: 5))
        let tile = app.buttons["wallpaper-dusk"]
        if !tile.isHittable { app.swipeUp() }
        tile.tap()
        XCTAssertEqual(preview.value as? String, "暮紫")
        app.buttons["完成"].tap()
        saveEvidence(app, named: "genn-chat-wallpaper")

        app.launch()
        openLumaChat(in: app)
        app.buttons["chat-options"].tap()
        wallpaper.tap()
        XCTAssertTrue(preview.waitForExistence(timeout: 5))
        XCTAssertEqual(preview.value as? String, "暮紫")
        let defaultTile = app.buttons["wallpaper-luma"]
        if !defaultTile.isHittable { app.swipeUp() }
        defaultTile.tap()
        XCTAssertEqual(preview.value as? String, "Luma 晨光")
    }

    @MainActor
    func testPhotoStackPagesThroughAllAttachments() throws {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(zh-Hans)"]
        app.launch()
        let row = app.staticTexts["QA Photo Album 4"].firstMatch
        try XCTSkipUnless(row.waitForExistence(timeout: 5), "Requires the isolated photo gallery fixture.")
        row.tap()
        let stack = menuItem(app, "message-photo-stack", "4 张照片")
        XCTAssertTrue(stack.waitForExistence(timeout: 8))
        saveEvidence(app, named: "genn-photo-stack")
        stack.tap()
        XCTAssertTrue(app.navigationBars["1 / 4"].waitForExistence(timeout: 8))
        let previous = app.buttons["photo-gallery-previous"]
        let next = app.buttons["photo-gallery-next"]
        XCTAssertTrue(next.waitForExistence(timeout: 5))
        XCTAssertFalse(previous.isEnabled)
        next.tap()
        XCTAssertTrue(app.navigationBars["2 / 4"].waitForExistence(timeout: 5))
        previous.tap()
        XCTAssertTrue(app.navigationBars["1 / 4"].waitForExistence(timeout: 5))
        let window = app.windows.firstMatch
        window.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5))
            .press(forDuration: 0.04, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: 0.2, dy: 0.5)))
        XCTAssertTrue(app.navigationBars["2 / 4"].waitForExistence(timeout: 8))
        app.buttons["完成"].tap()
        XCTAssertTrue(stack.waitForExistence(timeout: 5))
    }

    @MainActor
    func testNativeChatAndContactCardWalkthrough() {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(zh-Hans)"]
        app.launch()

        let compose = app.buttons["new-conversation"]
        XCTAssertTrue(compose.waitForExistence(timeout: 15))
        compose.tap()
        choosePersona("Luma", in: app)
        XCTAssertTrue(app.navigationBars["Luma"].waitForExistence(timeout: 5))
        let draft = app.descendants(matching: .any)["message-draft"].firstMatch
        XCTAssertTrue(draft.waitForExistence(timeout: 5))
        XCTAssertEqual(draft.placeholderValue ?? draft.value as? String, "输入消息")
        XCTAssertFalse(app.buttons["composer-send"].exists)
        saveEvidence(app, named: "native-chat")

        let info = app.buttons["chat-persona-settings"]
        XCTAssertTrue(info.waitForExistence(timeout: 5))
        info.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4)).tap()
        XCTAssertTrue(app.navigationBars["角色资料"].waitForExistence(timeout: 5))
        Thread.sleep(forTimeInterval: 0.6)
        saveEvidence(app, named: "native-contact-card")
        app.buttons["完成"].tap()

        let tools = app.buttons["composer-plus"]
        XCTAssertTrue(tools.waitForExistence(timeout: 5))
        tools.tap()
        Thread.sleep(forTimeInterval: 0.8)
        saveEvidence(app, named: "native-attachments")
    }
}
