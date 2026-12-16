import ActivityKit
import AVFoundation
import Foundation
import UIKit
import XCTest
@testable import LumaLocal

final class ChatStoreTests: XCTestCase {
    func testFullBackupRedactsRoleVoiceAPIKeyButKeepsVoiceSettings() async throws {
        let key = "synthetic-voice-key"
        let voice = PersonaVoiceProfile(mode: .customAPI, customEndpoint: "https://example.invalid",
                                        customAPIKey: key, customModel: "sample", customVoice: "voice")
        var role = Persona(name: "Backup test")
        role.voiceProfile = voice
        let archive = try await FullBackup.makeArchive(.init(
            identities: [.default], activeIdentityID: Identity.defaultID,
            library: ChatData(personas: [role]), profiles: [:], moments: [], preferences: nil
        ))
        let entries = try PortableZip.unpack(archive, include: { _ in true })
        let shared = try JSONDecoder().decode(FullBackup.SharedConfig.self,
                                             from: XCTUnwrap(entries["shared.json"]))
        var expected = voice
        expected.customAPIKey = ""
        XCTAssertEqual(shared.personas.first?.voiceProfile, expected)
        XCTAssertFalse(entries.values.contains { String(decoding: $0, as: UTF8.self).contains(key) })
        XCTAssertEqual(role.voiceProfile?.customAPIKey, key)
    }

    func testLiteRTSystemMessageUsesContentParts() throws {
        let prompt = "# 世界观\n创海在大连西北。\n\n# 角色记忆\n约在书店会面。"
        let json = try LiteRTInference.systemMessageJSON(prompt)
        let parts = try JSONDecoder().decode([[String: String]].self, from: Data(json.utf8))
        XCTAssertEqual(parts, [["type": "text", "text": prompt]])
    }

    @MainActor
    func testVoiceAudioRoutePreflightRejectsMissingHardwareAndChangedSampleRate() throws {
        // 在碰 AVAudioEngine.inputNode / prepare / installTap 前必须拒绝无效的硬件路由。
        XCTAssertTrue(VoiceEnvironmentProbe.activeCaptureRouteIsUsable(
            inputCount: 1, sampleRate: 48_000, channelCount: 1))
        XCTAssertFalse(VoiceEnvironmentProbe.activeCaptureRouteIsUsable(
            inputCount: 0, sampleRate: 48_000, channelCount: 1))
        XCTAssertFalse(VoiceEnvironmentProbe.activeCaptureRouteIsUsable(
            inputCount: 1, sampleRate: 0, channelCount: 1))
        XCTAssertFalse(VoiceEnvironmentProbe.activeCaptureRouteIsUsable(
            inputCount: 1, sampleRate: 48_000, channelCount: 0))

        let original = try XCTUnwrap(AVAudioFormat(
            commonFormat: .pcmFormatFloat32, sampleRate: 48_000,
            channels: 1, interleaved: false))
        let changed = try XCTUnwrap(AVAudioFormat(
            commonFormat: .pcmFormatFloat32, sampleRate: 44_100,
            channels: 1, interleaved: false))
        XCTAssertTrue(VoiceEnvironmentProbe.captureFormatMatchesPreparedDecoder(
            original, sampleRate: 48_000))
        XCTAssertFalse(VoiceEnvironmentProbe.captureFormatMatchesPreparedDecoder(
            changed, sampleRate: 48_000))
    }

    @MainActor
    func testWallpaperPhotoPersistsAndRemovalRestoresGradient() async throws {
        let file = try temporaryFile()
        let directory = file.deletingLastPathComponent().appending(path: "Wallpapers")
        let suite = "wallpaper-test-" + UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let image = UIGraphicsImageRenderer(size: CGSize(width: 24, height: 16)).image { context in
            UIColor.systemBlue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 24, height: 16))
        }
        let store = ChatWallpaperStore(defaults: defaults, directory: directory)
        try await store.savePhoto(try XCTUnwrap(image.pngData()))
        store.setPhotoBlur(true)
        store.setPhotoDim(0.4)
        store.select(.ocean)
        let reopened = ChatWallpaperStore(defaults: defaults, directory: directory)
        XCTAssertEqual(reopened.settings.effectiveStyle, .ocean)
        XCTAssertEqual(reopened.settings.photoDim, 0.4)
        XCTAssertTrue(reopened.settings.photoBlur)
        XCTAssertNotNil(reopened.photo)
        reopened.select(.photo)
        XCTAssertEqual(reopened.settings.effectiveStyle, .photo)
        try reopened.removePhoto()
        let removed = ChatWallpaperStore(defaults: defaults, directory: directory)
        XCTAssertNil(removed.photo)
        XCTAssertEqual(removed.settings.effectiveStyle, .luma)
    }

    @MainActor
    func testWatchInboxUsesOnlyVisibleConversationsAndOmitsLocalOnlyTitles() throws {
        let file = try temporaryFile()
        let role = Persona.assistant
        let title = String(repeating: "测", count: 45)
        let privateVoice = Conversation(personaID: role.id,
                                        messages: [ChatMessage(role: .user, text: "本机语音", localOnly: true)],
                                        identityID: Identity.defaultID)
        let current = Conversation(
            personaID: role.id,
            messages: [ChatMessage(role: .user, text: title), ChatMessage(role: .assistant, text: "回复正文")],
            identityID: Identity.defaultID, isPinned: true, isUnread: true
        )
        let otherIdentity = Conversation(personaID: role.id, identityID: UUID())
        try JSONEncoder().encode(ChatData(conversations: [privateVoice, otherIdentity, current])).write(to: file)

        let store = ChatStore(file: file)
        XCTAssertEqual(store.watchInboxSnapshot(enabled: false), .disabled)
        let snapshot = store.watchInboxSnapshot(enabled: true)
        XCTAssertEqual(snapshot.conversations.map(\.id), [current.id, privateVoice.id])
        XCTAssertEqual(snapshot.conversations.first?.title, String(title.prefix(36)))
        XCTAssertEqual(snapshot.conversations.first?.unread, true)
        XCTAssertEqual(snapshot.conversations.first?.pinned, true)
        XCTAssertEqual(snapshot.conversations.last?.pinned, false)
        XCTAssertNil(snapshot.conversations.last?.title)

        let encoded = try JSONEncoder().encode(snapshot)
        XCTAssertFalse(String(decoding: encoded, as: UTF8.self).contains("回复正文"))
        XCTAssertFalse(String(decoding: encoded, as: UTF8.self).contains("本机语音"))
        XCTAssertEqual(try JSONDecoder().decode(WatchInboxSnapshot.self, from: encoded), snapshot)

        // Excerpts are opt-in. Do not transmit local-only voice or other identities.
        let withPreviews = store.watchInboxSnapshot(enabled: true, includePreviews: true)
        XCTAssertEqual(withPreviews.conversations.first?.previews.map(\.text),
                       [String(title.prefix(WatchInboxSnapshot.maxPreviewCharacters)), "回复正文"])
        XCTAssertEqual(withPreviews.conversations.first?.previews.map(\.fromRole), [false, true])
        XCTAssertTrue(withPreviews.conversations.last?.previews.isEmpty == true)
        let previewPayload = try JSONEncoder().encode(withPreviews)
        XCTAssertFalse(String(decoding: previewPayload, as: UTF8.self).contains("本机语音"))
        XCTAssertEqual(try JSONDecoder().decode(WatchInboxSnapshot.self, from: previewPayload), withPreviews)

        // 旧版 payload 不含 pinned 字段时默认解码为 false。
        let legacyJSON = """
        {"id":"\(current.id.uuidString)","title":"旧会话","roleName":"Luma","updatedAt":0,"unread":false}
        """.data(using: .utf8)!
        let decodedLegacy = try JSONDecoder().decode(WatchConversation.self, from: legacyJSON)
        XCTAssertFalse(decodedLegacy.pinned)
        XCTAssertTrue(decodedLegacy.previews.isEmpty)

        let otherFile = file.deletingLastPathComponent().appending(path: "other.json")
        let otherID = try XCTUnwrap(otherIdentity.identityID)
        try JSONEncoder().encode(ChatData(conversations: [otherIdentity])).write(to: otherFile)
        store.useIdentity(otherID, dataFile: otherFile)
        XCTAssertEqual(store.watchInboxSnapshot(enabled: true).conversations.map(\.id), [otherIdentity.id])
    }


    @MainActor
    func testEditingAndWithdrawingLastUserTurnPersistsSafely() throws {
        let file = try temporaryFile()
        let role = Persona.assistant
        let first = ChatMessage(role: .user, text: "原始问题")
        let answer = ChatMessage(role: .assistant, text: "旧回答")
        let conversation = Conversation(personaID: role.id, messages: [first, answer],
                                        identityID: Identity.defaultID)
        try JSONEncoder().encode(ChatData(conversations: [conversation])).write(to: file)
        let store = ChatStore(file: file)

        XCTAssertTrue(store.canEditOwnMessage(first.id, in: conversation.id))
        XCTAssertFalse(store.canEditOwnMessage(answer.id, in: conversation.id))
        XCTAssertFalse(store.editOwnMessage(first.id, in: conversation.id, replacingWith: " "))
        XCTAssertFalse(store.editOwnMessage(first.id, in: conversation.id,
                                            replacingWith: String(repeating: "x", count: 4001)))
        XCTAssertTrue(store.editOwnMessage(first.id, in: conversation.id, replacingWith: "  修改后问题  "))
        var saved = try XCTUnwrap(store.visibleConversations.first { $0.id == conversation.id })
        XCTAssertEqual(saved.messages.first?.text, "修改后问题")
        XCTAssertNotNil(saved.messages.first?.editedAt)
        XCTAssertEqual(saved.messages.last?.text, "旧回答")

        let reopened = ChatStore(file: file)
        saved = try XCTUnwrap(reopened.visibleConversations.first { $0.id == conversation.id })
        XCTAssertEqual(saved.messages.first?.text, "修改后问题")
        XCTAssertNotNil(saved.messages.first?.editedAt)
        XCTAssertTrue(reopened.withdrawLatestOwnMessage(in: conversation.id))
        XCTAssertTrue(reopened.visibleConversations.first?.messages.isEmpty == true)
        XCTAssertFalse(reopened.withdrawLatestOwnMessage(in: conversation.id))
    }

    @MainActor
    func testSiriMessageManagementRejectsLocalOnlyAndOtherIdentity() throws {
        let file = try temporaryFile()
        let user = ChatMessage(role: .user, text: "普通用户消息")
        let role = Persona.assistant
        let conversation = Conversation(personaID: role.id,
                                        messages: [user, ChatMessage(role: .assistant, text: "回复")],
                                        identityID: Identity.defaultID)
        let foreign = Conversation(personaID: role.id,
            messages: [ChatMessage(role: .user, text: "另一身份的消息")], identityID: UUID())
        try JSONEncoder().encode(ChatData(conversations: [conversation, foreign])).write(to: file)
        let store = ChatStore(file: file)
        XCTAssertTrue(try store.editLastRoleMessageFromSiri(role.id, newText: "新内容").contains("已在"))
        XCTAssertTrue(try store.withdrawLastRoleMessageFromSiri(role.id).contains("已从"))
        XCTAssertFalse(store.visibleConversations.contains { $0.id == foreign.id })
        XCTAssertThrowsError(try store.withdrawLastRoleMessageFromSiri(role.id))

        var local = ChatMessage(role: .user, text: "设备内部")
        local.localOnly = true
        let privateConversation = Conversation(personaID: role.id, messages: [local],
                                                identityID: Identity.defaultID)
        try JSONEncoder().encode(ChatData(conversations: [privateConversation])).write(to: file)
        let withLocal = ChatStore(file: file)
        XCTAssertFalse(withLocal.canEditOwnMessage(local.id, in: privateConversation.id))
        XCTAssertFalse(withLocal.withdrawLatestOwnMessage(in: privateConversation.id))
    }


    @MainActor
    func testScheduledRoleMessagesPersistCancelAndValidateDate() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let role = Persona.assistant
        let date = Date().addingTimeInterval(3600)

        XCTAssertThrowsError(try store.scheduleRoleMessage(to: role.id, text: "过期", at: Date().addingTimeInterval(-15)))
        XCTAssertThrowsError(try store.scheduleRoleMessage(to: UUID(), text: "找不到角色", at: date))
        XCTAssertThrowsError(try store.scheduleRoleMessage(to: role.id, text: "  ", at: date))
        let item = try store.scheduleRoleMessage(to: role.id, text: "  晚上八点提醒  ",
                                                 at: date, scheduleReminder: false)
        XCTAssertEqual(item.text, "晚上八点提醒")
        XCTAssertEqual(item.status, .pending)
        XCTAssertEqual(store.nextScheduledRoleMessageDate, date)

        let reopened = ChatStore(file: file)
        XCTAssertEqual(reopened.scheduledRoleMessages.first?.id, item.id)
        XCTAssertEqual(reopened.scheduledRoleMessages.first?.text, "晚上八点提醒")
        XCTAssertTrue(reopened.cancelScheduledRoleMessage(item.id))
        XCTAssertFalse(reopened.cancelScheduledRoleMessage(item.id))
        XCTAssertNil(reopened.nextScheduledRoleMessageDate)

        let afterCancel = ChatStore(file: file)
        XCTAssertEqual(afterCancel.scheduledRoleMessages.first?.status, .cancelled)
        afterCancel.deliverDueRoleMessages(now: date.addingTimeInterval(5))
        XCTAssertTrue(afterCancel.visibleConversations.isEmpty)
    }

    @MainActor
    func testLegacyChatDataDecodingWithoutScheduledQueue() throws {
        let before = ChatData(personas: [Persona.assistant])
        let bytes = try JSONEncoder().encode(before)
        let decoded = try JSONDecoder().decode(ChatData.self, from: bytes)
        XCTAssertNil(decoded.scheduledRoleMessages)
        XCTAssertTrue(decoded.conversations.isEmpty)
    }


    @MainActor
    func testWatchIndependentHistoryMergesIdempotentlyAndRespectsIdentity() throws {
        let file = try temporaryFile()
        let role = Persona.assistant
        let original = ChatMessage(role: .user, text: "来自 iPhone 的消息")
        let conversation = Conversation(personaID: role.id, messages: [original],
                                        identityID: Identity.defaultID)
        let foreign = Conversation(personaID: role.id,
            messages: [ChatMessage(role: .user, text: "另一个身份")], identityID: UUID())
        try JSONEncoder().encode(ChatData(conversations: [conversation, foreign])).write(to: file)
        let store = ChatStore(file: file)
        XCTAssertFalse(store.importWatchTextHistory([
            WatchSyncedTurn(role: "user", text: "不应跨身份写入")
        ], in: foreign.id).count > 0)
        XCTAssertNil(store.exportWatchTextHistory(in: foreign.id))

        let watchUser = WatchSyncedTurn(role: "user", text: "来自手表的提问")
        let watchAI = WatchSyncedTurn(role: "assistant", text: "来自手表的回答")
        XCTAssertEqual(store.importWatchTextHistory([watchUser, watchAI],
                                                      in: conversation.id), [watchUser.id, watchAI.id])
        XCTAssertEqual(store.importWatchTextHistory([watchUser, watchAI],
                                                      in: conversation.id), [watchUser.id, watchAI.id])
        var messages = try XCTUnwrap(store.visibleConversations.first {
            $0.id == conversation.id
        }).messages
        XCTAssertEqual(messages.count, 3)
        XCTAssertEqual(Set(messages.map(\.id)).count, 3)
        XCTAssertTrue(store.exportWatchTextHistory(in: conversation.id)?.contains(where: {
            $0.id == watchAI.id && $0.text == "来自手表的回答"
        }) == true)

        let reopened = ChatStore(file: file)
        messages = try XCTUnwrap(reopened.visibleConversations.first {
            $0.id == conversation.id
        }).messages
        XCTAssertEqual(messages.count, 3)
        let invalid = WatchSyncedTurn(role: "system", text: "不能注入系统提示词")
        XCTAssertTrue(reopened.importWatchTextHistory([invalid], in: conversation.id).isEmpty)
    }

    @MainActor
    func testScheduledRecoveryRecognizesPreviouslySavedMessageWithoutResending() throws {
        let file = try temporaryFile()
        let role = Persona.assistant
        var planned = ScheduledRoleMessage(roleID: role.id, text: "已经发送过", scheduledAt: Date().addingTimeInterval(-240))
        planned.status = .sending
        planned.lastAttemptAt = Date().addingTimeInterval(-200)
        var sent = ChatMessage(role: .user, text: "已经发送过")
        sent.scheduledMessageID = planned.id
        let conversation = Conversation(personaID: role.id, messages: [sent],
                                        identityID: Identity.defaultID)
        try JSONEncoder().encode(ChatData(
            conversations: [conversation], scheduledRoleMessages: [planned]
        )).write(to: file)
        let store = ChatStore(file: file)
        store.deliverDueRoleMessages()
        XCTAssertEqual(store.scheduledRoleMessages.first?.status, .sent)
        XCTAssertEqual(store.visibleConversations.first?.messages.count, 1)
        let reopened = ChatStore(file: file)
        reopened.deliverDueRoleMessages()
        XCTAssertEqual(reopened.visibleConversations.first?.messages.count, 1)
        XCTAssertEqual(reopened.scheduledRoleMessages.first?.sentConversationID, conversation.id)
    }

    @MainActor
    func testScheduledImageAttachmentSurvivesReload() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let image = ImageAttachment(filename: "scheduled-photo.jpg")
        let scheduled = try store.scheduleRoleMessage(
            to: Persona.assistant.id, text: "", at: Date().addingTimeInterval(3600),
            attachments: [image], scheduleReminder: false
        )
        let reopened = ChatStore(file: file)
        XCTAssertEqual(reopened.scheduledRoleMessages.first?.id, scheduled.id)
        XCTAssertEqual(reopened.scheduledRoleMessages.first?.attachments?.first?.id, image.id)
    }

    @MainActor
    func testPinnedGroupPersistsAndCanBeUnpinned() throws {
        let file = try temporaryFile()
        let first = Persona.assistant
        let second = Persona(name: "Another AI")
        try JSONEncoder().encode(ChatData(personas: [first, second])).write(to: file)
        let store = ChatStore(file: file)
        let group = try XCTUnwrap(store.createGroupConversation(
            title: "置顶测试群聊", personaIDs: [first.id, second.id]
        ))
        XCTAssertTrue(store.setGroupPinned(group, pinned: true))
        let reopened = ChatStore(file: file)
        XCTAssertEqual(reopened.visibleGroupConversations.first?.id, group)
        XCTAssertEqual(reopened.visibleGroupConversations.first?.isPinned, true)
        XCTAssertTrue(reopened.setGroupPinned(group, pinned: false))
        let unpinned = ChatStore(file: file)
        XCTAssertEqual(unpinned.visibleGroupConversations.first?.isPinned, false)
    }

    @MainActor
    func testPinnedUnreadConversationPersistsAndOpeningMarksItRead() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let role = Persona.assistant
        let older = try XCTUnwrap(store.createConversation(with: role))
        let newer = try XCTUnwrap(store.createConversation(with: role))
        store.setConversationPinned(older, pinned: true)
        store.setConversationRead(older, read: false)

        let reopened = ChatStore(file: file)
        XCTAssertEqual(reopened.visibleConversations.map(\.id), [older, newer])
        XCTAssertEqual(reopened.visibleConversations.first?.isUnread, true)
        reopened.enterConversation(older)
        XCTAssertEqual(reopened.visibleConversations.first?.isUnread, false)
        reopened.setConversationPinned(older, pinned: false)
        XCTAssertEqual(reopened.visibleConversations.map(\.id), [newer, older])
    }

    @MainActor
    func testAppleIntelligenceTextFlowRespectsSystemModelAvailability() async throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        store.selectReplySource(.appleIntelligence)
        let id = try XCTUnwrap(store.createConversation(with: .assistant))
        let prompt = "Say hello in one short sentence."
        store.setDraft(prompt, for: id)

        do {
            try AppleIntelligenceChat.checkAvailability()
        } catch {
            print("Apple Intelligence simulator availability: \(error.localizedDescription)")
            XCTAssertFalse(store.send(prompt, in: id))
            XCTAssertEqual(store.error, error.localizedDescription)
            XCTAssertEqual(store.draft(for: id), prompt)
            XCTAssertTrue(store.visibleConversations.first?.messages.isEmpty == true)
            return
        }

        XCTAssertTrue(store.send(prompt, in: id))
        let deadline = ContinuousClock.now + .seconds(60)
        while store.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(100))
        }
        guard store.generatingFor == nil else {
            store.stop()
            return XCTFail("Apple Intelligence generation timed out")
        }
        let reply = try XCTUnwrap(store.visibleConversations.first?.messages.last)
        XCTAssertEqual(reply.role, .assistant)
        XCTAssertNotEqual(reply.isError, true)
        XCTAssertFalse(reply.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }

    @MainActor
    func testAppleIntelligenceChoicePersistsAndRejectsImageWithoutWritingMessage() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        store.selectReplySource(.appleIntelligence)
        let reopened = ChatStore(file: file)
        guard case .appleIntelligence = reopened.replyTarget(for: .assistant) else {
            return XCTFail("Expected Apple Intelligence to be the active reply source")
        }
        let id = try XCTUnwrap(reopened.createConversation(with: .assistant))
        let attachment = ImageAttachment(filename: "test.png")
        XCTAssertFalse(reopened.send("测试", attachments: [attachment], in: id))
        XCTAssertTrue(reopened.visibleConversations.first?.messages.isEmpty == true)
        XCTAssertTrue(reopened.error?.contains("仅支持文本") == true)
    }

    @MainActor
    func testAndroidMomentsBackupRestoresImagesCommentsAndLikesOnlyForCurrentIdentity() async throws {
        let fixture = try XCTUnwrap(Bundle(for: Self.self).url(
            forResource: "android-moments-v2", withExtension: "zip", subdirectory: "Fixtures"))
        let directory = try temporaryFile().deletingLastPathComponent()
        let momentsFile = directory.appending(path: "moments.json")
        let moments = MomentsStore(file: momentsFile)
        let current = Identity(name: "导入目标")
        let attachments = AttachmentStore(directory: directory.appending(path: "Attachments"))
        XCTAssertTrue(moments.publish(text: "保留", authorPersonaID: nil, identityID: nil))
        XCTAssertTrue(moments.publish(text: "将被替换", authorPersonaID: nil, identityID: current.id))

        let imported = try await MomentBackup.readArchive(Data(contentsOf: fixture), identityID: current.id,
                                                          attachments: attachments)
        XCTAssertTrue(moments.replaceFeed(imported.moments, for: current.id))
        let restored = try XCTUnwrap(MomentsStore(file: momentsFile).visible(for: current.id).first)
        XCTAssertEqual(restored.text, "Android 动态")
        XCTAssertEqual(restored.androidRoleID, 4)
        XCTAssertEqual(restored.targetAndroidRoleID, 2)
        XCTAssertEqual(restored.likes, 2)
        XCTAssertEqual(restored.androidRoleLikes, [8])
        XCTAssertTrue(restored.liked)
        XCTAssertEqual(restored.comments?.first?.text, "Android 评论")
        let photo = try XCTUnwrap(restored.attachments.first)
        let photoURL = await attachments.url(for: photo)
        XCTAssertNotNil(photoURL)
        XCTAssertEqual(moments.visible(for: nil).map(\.text), ["保留"])

        let exported = try await MomentBackup.makeArchive(moments: [restored], identity: current, attachments: attachments)
        let reread = try await MomentBackup.readArchive(exported, identityID: current.id, attachments: attachments)
        XCTAssertEqual(reread.moments.first?.androidRoleLikes, [8])
        XCTAssertEqual(reread.moments.first?.attachments.count, 1)
        XCTAssertEqual(reread.moments.first?.comments?.first?.text, "Android 评论")
        var corrupted = exported
        corrupted[30 + "data.json".utf8.count] ^= 0xFF
        XCTAssertThrowsError(try PortableZip.unpack(corrupted))
    }

    func testCloudImageRequestMatchesAndroidProtocolsAndKeepsHistoryTextOnly() async throws {
        let directory = try temporaryFile().deletingLastPathComponent()
        let attachments = AttachmentStore(directory: directory)
        let png = try XCTUnwrap(Data(base64Encoded:
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAACklEQVR4nGNgAAAAAgABSK+kcQAAAABJRU5ErkJggg=="
        ))
        let image = try await attachments.save(imageData: png, suggestedName: "fixture.jpg")
        let chat = CloudChat(attachments: attachments)
        var previous = ChatMessage(role: .user, text: "Earlier")
        previous.attachments = [ImageAttachment(filename: "no-longer-on-disk.png")]
        var latest = ChatMessage(role: .user, text: "Describe the image")
        latest.attachments = [image]
        var connection = Connection(baseURL: "https://example.com/v1", model: "fixture")
        let openAI = try chat.makeRequest(connection: connection, key: "",
                                         persona: .assistant, messages: [previous, latest])
        let openAIBody = try XCTUnwrap(JSONSerialization.jsonObject(
            with: XCTUnwrap(openAI.httpBody)) as? [String: Any])
        let openAIMessages = try XCTUnwrap(openAIBody["messages"] as? [[String: Any]])
        XCTAssertEqual(openAIMessages[1]["content"] as? String, "Earlier")
        let parts = try XCTUnwrap(openAIMessages.last?["content"] as? [[String: Any]])
        XCTAssertEqual(parts.first?["text"] as? String, "Describe the image")
        XCTAssertEqual(parts.last?["type"] as? String, "image_url")
        let url = parts.last?["image_url"] as? [String: String]
        XCTAssertEqual(url?["url"], "data:image/png;base64,\(png.base64EncodedString())")

        connection.kind = .anthropic
        latest.text = ""
        let anthropic = try chat.makeRequest(connection: connection, key: "test",
                                            persona: .assistant, messages: [latest])
        let body = try XCTUnwrap(JSONSerialization.jsonObject(
            with: XCTUnwrap(anthropic.httpBody)) as? [String: Any])
        let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
        let blocks = try XCTUnwrap(messages.last?["content"] as? [[String: Any]])
        XCTAssertEqual(blocks.count, 1)
        XCTAssertEqual(blocks.first?["type"] as? String, "image")
        XCTAssertEqual(blocks.first?["source"] as? [String: String],
                       ["type": "base64", "media_type": "image/png", "data": png.base64EncodedString()])

        latest.attachments = previous.attachments
        XCTAssertThrowsError(try chat.makeRequest(connection: connection, key: "test",
                                                  persona: .assistant, messages: [latest])) {
            XCTAssertEqual($0 as? CloudChat.Failure, .unreadableImage)
        }
    }

    @MainActor
    func testCancelledModelDownloadLeavesLibraryUntouched() async throws {
        let store = ChatStore(file: try temporaryFile())
        let model = try XCTUnwrap(CatalogModel.entries.first)
        store.download(model)
        XCTAssertNotNil(store.downloadState)
        store.cancelDownload()

        let deadline = ContinuousClock.now + .seconds(5)
        while store.downloadState != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertNil(store.downloadState)
        XCTAssertTrue(store.localModels.isEmpty)
        XCTAssertNil(store.error)
    }

    @MainActor
    func testPauseRetainsPartialDownloadAndCancelRemovesIt() async throws {
        let file = try temporaryFile()
        let model = try XCTUnwrap(CatalogModel.entries.first)
        let folder = file.deletingLastPathComponent().appending(path: "Downloads")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let partial = folder.appending(path: model.sha256 + ".partial")
        let checkpoint = Data([1, 2, 3, 4])
        try checkpoint.write(to: partial)

        let store = ChatStore(file: file)
        store.download(model)
        XCTAssertEqual(store.downloadState?.received, 4)
        store.pauseDownload()
        let deadline = ContinuousClock.now + .seconds(5)
        while store.downloadState?.paused != true && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertEqual(store.downloadState?.paused, true)
        XCTAssertEqual(try Data(contentsOf: partial), checkpoint)
        XCTAssertEqual(ChatStore(file: file).savedDownloadBytes(for: model), 4)

        store.resumeDownload()
        XCTAssertEqual(store.downloadState?.received, 4)
        store.cancelDownload()
        let cancellationDeadline = ContinuousClock.now + .seconds(5)
        while store.downloadState != nil && ContinuousClock.now < cancellationDeadline {
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertNil(store.downloadState)
        XCTAssertFalse(FileManager.default.fileExists(atPath: partial.path))
        XCTAssertTrue(store.localModels.isEmpty)
        XCTAssertNil(store.error)
    }

    func testLiveRangeDownloadCompletesPinnedGGUF() async throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["LUMALOCAL_VERIFY_LIVE_RESUME"] == "1",
                          "Set TEST_RUNNER_LUMALOCAL_VERIFY_LIVE_RESUME=1 to fetch the last MiB from Hugging Face.")
        let model = try XCTUnwrap(CatalogModel.entries.first)
        let fixture = try XCTUnwrap(Bundle(for: Self.self).url(
            forResource: "SmolLM2-135M-Instruct-Q4_K_M", withExtension: "gguf", subdirectory: "Fixtures"))
        let root = try temporaryFile().deletingLastPathComponent()
        let partial = root.appending(path: "resume.partial")
        let offset = model.byteCount - 1024 * 1024
        let source = try FileHandle(forReadingFrom: fixture)
        defer { try? source.close() }
        try XCTUnwrap(source.read(upToCount: Int(offset))).write(to: partial)

        let (updates, continuation) = AsyncStream<Int64>.makeStream()
        try await ModelDownloader().fetch(model, into: partial) { received in
            continuation.yield(received)
        }
        continuation.finish()
        var iterator = updates.makeAsyncIterator()
        let firstUpdate = await iterator.next()
        XCTAssertEqual(firstUpdate, offset)
        XCTAssertEqual(ModelDownloader.receivedBytes(at: partial), model.byteCount)
        let models = LocalModelFiles(directory: root.appending(path: "Models"))
        let installed = try await models.installDownload(partial, model: model)
        XCTAssertEqual(installed.catalogID, model.id)
        XCTAssertTrue(FileManager.default.fileExists(atPath: models.url(for: installed.id).path))
    }

    func testWrongDownloadHashLeavesFileOutsideLibrary() async throws {
        let file = try temporaryFile()
        let directory = file.deletingLastPathComponent()
        let staged = directory.appending(path: "download")
        var data = Data([0x47, 0x47, 0x55, 0x46, 3, 0, 0, 0])
        data.append(Data(repeating: 0, count: 24))
        try data.write(to: staged)
        let model = CatalogModel(
            id: "fixture", name: "Fixture", summary: "", repository: "example/fixture",
            revision: "fixture", filename: "fixture.gguf", byteCount: Int64(data.count),
            sha256: String(repeating: "0", count: 64)
        )
        let modelsDirectory = directory.appending(path: "Models")
        let library = LocalModelFiles(directory: modelsDirectory)

        do {
            _ = try await library.installDownload(staged, model: model)
            XCTFail("An unverified download must not be installed.")
        } catch ModelDownloadError.checksumMismatch {
            XCTAssertTrue(FileManager.default.fileExists(atPath: staged.path))
            XCTAssertFalse(FileManager.default.fileExists(atPath: modelsDirectory.path))
        }
    }

    @MainActor
    func testImportRejectsInvalidGGUFWithoutSelectingIt() async throws {
        let file = try temporaryFile()
        let invalid = file.deletingLastPathComponent().appending(path: "invalid.gguf")
        try Data(repeating: 0, count: 32).write(to: invalid)
        let store = ChatStore(file: file)

        let imported = await store.importLocalModel(invalid)
        XCTAssertFalse(imported)
        XCTAssertTrue(store.localModels.isEmpty)
        XCTAssertNil(store.activeLocalModel)
        XCTAssertNotNil(store.error)
    }

    @MainActor
    func testDeletingSelectedLocalModelRemovesFileAndPersistsReplacement() async throws {
        let file = try temporaryFile()
        let source = file.deletingLastPathComponent().appending(path: "fixture.gguf")
        let bytes = Data([0x47, 0x47, 0x55, 0x46, 3, 0, 0, 0] + Array(repeating: 0, count: 24))
        try bytes.write(to: source)
        let store = ChatStore(file: file)
        let firstImported = await store.importLocalModel(source)
        XCTAssertTrue(firstImported)
        let first = try XCTUnwrap(store.activeLocalModel?.id)
        let secondImported = await store.importLocalModel(source)
        XCTAssertTrue(secondImported)
        let second = try XCTUnwrap(store.activeLocalModel?.id)
        let files = LocalModelFiles(directory: file.deletingLastPathComponent().appending(path: "Models"))

        await store.deleteLocalModel(second)
        let reopened = ChatStore(file: file)
        XCTAssertEqual(reopened.localModels.map(\.id), [first])
        XCTAssertEqual(reopened.activeLocalModel?.id, first)
        XCTAssertTrue(FileManager.default.fileExists(atPath: files.url(for: first).path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: files.url(for: second).path))
        await reopened.unloadLocalModel()
        XCTAssertNil(ChatStore(file: file).activeLocalModel)
        XCTAssertTrue(FileManager.default.fileExists(atPath: files.url(for: first).path))
    }

    @MainActor
    func testImportedGGUFGeneratesAndPersistsReplyWithoutCloudConnection() async throws {
        guard let fixture = Bundle(for: Self.self).url(forResource: "SmolLM2-135M-Instruct-Q4_K_M",
                                                       withExtension: "gguf", subdirectory: "Fixtures") else {
            throw XCTSkip("Run scripts/prepare-gguf-test.sh to install the model integration fixture.")
        }
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let imported = await store.importLocalModel(fixture)
        XCTAssertTrue(imported, store.error ?? "")

        let reopened = ChatStore(file: file)
        XCTAssertEqual(reopened.activeLocalModel?.name, "SmolLM2-135M-Instruct-Q4_K_M")
        XCTAssertEqual(reopened.replySource, .local)
        XCTAssertNil(reopened.activeConnection)
        let capabilities = try await reopened.checkLocalModel(try XCTUnwrap(reopened.activeLocalModel))
        XCTAssertFalse(capabilities.reply.isEmpty)
        XCTAssertFalse(capabilities.writing.isEmpty)
        XCTAssertFalse(capabilities.vision)
        XCTAssertTrue(reopened.conversations.isEmpty)
        var role = Persona(name: "本地专属角色", greeting: "你好")
        role.preferredModelRef = try XCTUnwrap(reopened.activeLocalModel?.id.uuidString)
        role.preferredModelSource = .local
        XCTAssertTrue(reopened.savePersona(role))
        reopened.selectReplySource(.cloud)
        let id = try XCTUnwrap(reopened.createConversation(with: role))
        XCTAssertEqual(reopened.conversations.first?.messages.count, 0,
                       "createConversation 不再插入开场白（D1）")
        try await reopened.prepareLocalModel(try XCTUnwrap(reopened.activeLocalModel))
        // C3：GGUF 本地模型允许带附件发送；图片不喂给模型，而是注入「无法看图」占位提示。
        XCTAssertTrue(reopened.send("", attachments: [ImageAttachment(filename: "image.png")], in: id))
        XCTAssertNil(reopened.error)
        let imageGenerated = try XCTUnwrap(reopened.lastGeneratedMessages?.last)
        XCTAssertEqual(imageGenerated.role, .user)
        XCTAssertTrue(imageGenerated.text.hasPrefix(LocalImagePolicy.unsupportedPlaceholder),
                      "GGUF 本地图片消息应注入占位提示，实际 \(imageGenerated.text)")
        XCTAssertEqual(reopened.conversations.first?.messages.count, 1, "附件消息应已落库")
        // 等这次异步生成收尾（失败也不污染后续用例）。
        let imageDeadline = ContinuousClock.now + .seconds(60)
        while reopened.generatingFor != nil && ContinuousClock.now < imageDeadline {
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTAssertNil(reopened.generatingFor, "图片消息生成未在超时前收尾。")
        reopened.error = nil
        XCTAssertTrue(reopened.send("What is two plus two? Reply with one short sentence.", in: id))
        defer { reopened.stop() }

        let deadline = ContinuousClock.now + .seconds(60)
        while reopened.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTAssertNil(reopened.generatingFor, "The native model did not finish before the timeout.")
        XCTAssertNil(reopened.error)
        let messages = try XCTUnwrap(ChatStore(file: file).conversations.first).messages
        XCTAssertEqual(messages.count, 4)
        XCTAssertEqual(messages.last?.role, .assistant)
        XCTAssertFalse(messages.last?.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        if let text = messages.last?.text {
            print("llama.cpp fixture reply: \(text.prefix(200))")
        }
    }

    func testKeychainRoundTripWithIsolatedFixture() throws {
        let credentials = CredentialStore()
        let id = UUID()
        addTeardownBlock { try CredentialStore().save("", for: id) }
        XCTAssertEqual(try credentials.read(for: id), "")
        try credentials.save("simulator-fixture", for: id)
        XCTAssertEqual(try credentials.read(for: id), "simulator-fixture")
        try credentials.save("", for: id)
        XCTAssertEqual(try credentials.read(for: id), "")
    }

    private func androidGemmaFixture() throws -> URL {
        let environment = ProcessInfo.processInfo.environment
        try XCTSkipUnless(environment["LUMALOCAL_VERIFY_LITERT"] == "1",
                          "Stage the Android Gemma fixture in the QA app's temporary directory.")
        let filename = environment["LUMALOCAL_LITERT_FIXTURE"] ?? "gemma-4-E2B-it.litertlm"
        return URL.temporaryDirectory.appending(path: filename)
    }

    @MainActor
    func testLiteRTStreamingFallbackReplacesPartialTextAfterCPUOpens() async throws {
        var events: [String] = []
        var display = ""
        let retried = try await LiteRTInference.runWithCPUFallback(
            backends: [.gpu, .cpu],
            open: { backend in
                events.append("open \(backend.rawValue)")
                return backend
            },
            invalidateGPU: { events.append("close gpu") },
            onRetry: {
                XCTAssertEqual(display, "partial GPU")
                events.append("reset output")
                display = ""
            },
            stream: { backend in
                if backend == .gpu {
                    display += "partial GPU"
                    throw LiteRTInference.Failure.response(nil)
                }
                display += "complete CPU"
            }
        )
        XCTAssertTrue(retried)
        XCTAssertEqual(events, ["open gpu", "close gpu", "open cpu", "reset output"])
        XCTAssertEqual(display, "complete CPU")
    }

    @MainActor
    func testAndroidGemmaLiteRTModelImportsAndReplies() async throws {
        let fixture = try androidGemmaFixture()
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let imported = await store.importLocalModel(fixture)
        XCTAssertTrue(imported, store.error ?? "")
        let model = try XCTUnwrap(store.activeLocalModel)
        XCTAssertEqual(model.fileFormat, .litertlm)
        if let value = ProcessInfo.processInfo.environment["LUMALOCAL_LITERT_BACKEND"] {
            var settings = model.effectiveGeneration
            settings.backend = try XCTUnwrap(LocalGenerationSettings.Backend(rawValue: value))
            XCTAssertTrue(store.saveGenerationSettings(settings, for: model.id))
        }
        let id = try XCTUnwrap(store.createConversation(with: .assistant))
        try await store.prepareLocalModel(try XCTUnwrap(store.activeLocalModel))
        XCTAssertTrue(store.send("What is two plus two? Reply briefly.", in: id))
        let deadline = ContinuousClock.now + .seconds(120)
        while store.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(100))
        }
        XCTAssertNil(store.generatingFor)
        XCTAssertNil(store.error)
        let reply = try XCTUnwrap(ChatStore(file: file).conversations.first?.messages.last)
        XCTAssertEqual(reply.role, .assistant)
        XCTAssertFalse(reply.text.isEmpty)
        print("LiteRT-LM \(fixture.lastPathComponent) fixture reply: \(reply.text.prefix(200))")
    }

    @MainActor
    func testAndroidGemmaLiteRTReadsAnAttachedImage() async throws {
        let model = try androidGemmaFixture()
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let imported = await store.importLocalModel(model)
        XCTAssertTrue(imported, store.error ?? "")
        guard imported else { return }
        let id = try XCTUnwrap(store.createConversation(with: .assistant))
        let size = CGSize(width: 224, height: 224)
        let renderer = UIGraphicsImageRenderer(size: size)
        let bytes = renderer.pngData { context in
            UIColor.blue.setFill()
            context.fill(CGRect(origin: .zero, size: size))
        }
        let picture = try await AttachmentStore.shared.save(imageData: bytes, suggestedName: "fixture.png")
        addTeardownBlock { await AttachmentStore.shared.remove(picture) }
        // The Android GPU-optimized variant ships without a vision encoder.
        let expectsVision = model.lastPathComponent != "gemma-4-E2B-it-gpu.litertlm"
        let question = expectsVision
            ? "What is the color of this image? Answer with just the color."
            : "If the image cannot be seen, answer with only the word UNAVAILABLE."
        XCTAssertTrue(store.send(question, attachments: [picture], in: id))
        XCTAssertTrue(store.loadingLocalModel)
        let deadline = ContinuousClock.now + .seconds(120)
        while store.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(100))
        }
        XCTAssertNil(store.generatingFor)
        XCTAssertFalse(store.loadingLocalModel)
        XCTAssertNil(store.error)
        let reply = try XCTUnwrap(store.conversations.first?.messages.last)
        XCTAssertEqual(reply.role, .assistant)
        XCTAssertFalse(reply.isError == true, reply.text)
        XCTAssertTrue(reply.text.localizedCaseInsensitiveContains(expectsVision ? "blue" : "UNAVAILABLE"), reply.text)
        XCTAssertEqual(store.conversations.first?.messages.first(where: { $0.role == .user })?.attachments, [picture])
        print("LiteRT-LM \(model.lastPathComponent) image fixture reply: \(reply.text.prefix(200))")

        if ProcessInfo.processInfo.environment["LUMALOCAL_EXPECT_LITERT_CPU_FALLBACK"] == "1" {
            let reopened = ChatStore(file: file)
            XCTAssertEqual(reopened.activeLocalModel?.requiresCPUFallback, true)
            XCTAssertEqual(reopened.activeLocalModel?.effectiveGeneration.effectiveBackend, .automatic)
            let next = try XCTUnwrap(reopened.createConversation(with: .assistant))
            print("Testing persisted CPU fallback after reopening the model library.")
            XCTAssertTrue(reopened.send(question, attachments: [picture], in: next))
            let retryDeadline = ContinuousClock.now + .seconds(120)
            while reopened.generatingFor != nil && ContinuousClock.now < retryDeadline {
                try await Task.sleep(for: .milliseconds(100))
            }
            XCTAssertNil(reopened.generatingFor)
            XCTAssertNil(reopened.error)
            let replay = try XCTUnwrap(reopened.conversations.first { $0.id == next }?.messages.last)
            XCTAssertEqual(replay.role, .assistant)
            XCTAssertTrue(replay.text.localizedCaseInsensitiveContains("blue"), replay.text)
        }
    }

    @MainActor
    func testAndroidEnglishPackDownloadsAndInstallsFromOfficialSource() async throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["LUMALOCAL_VERIFY_VOSK_DOWNLOAD"] == "1",
                          "Enable the official 41 MB Vosk download integration test.")
        let root = try temporaryFile().deletingLastPathComponent()
        let store = VoiceModelStore(directory: root)
        defer { store.cancel() }
        store.install()
        let deadline = ContinuousClock.now + .seconds(120)
        while store.busy && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(100))
        }
        XCTAssertFalse(store.busy)
        XCTAssertTrue(store.englishInstalled, store.message ?? "")
        XCTAssertTrue(VoiceModelStore(directory: root).englishInstalled)
    }

    @MainActor
    func testAvatarDescriptionRequiresTheRolesCloudModel() async throws {
        let store = ChatStore(file: try temporaryFile(), credentials: TestCredentials())
        let picture = ImageAttachment(filename: "not-read.png")
        let role = Persona(name: "带头像的角色")
        do {
            _ = try await store.describeAvatar(picture, for: role)
            XCTFail("Avatar analysis must not fall back to a local model.")
        } catch {
            XCTAssertEqual(error.localizedDescription, "请先为角色选用支持图片的云端模型。")
        }
        XCTAssertTrue(store.visibleConversations.isEmpty)
    }

    func testBundledMandarinModelValidationRejectsUnresolvedLFSPointerAndMissingAssets() throws {
        let folder = try temporaryFile().deletingLastPathComponent()
        let encoder = folder.appending(path: "encoder.int8.onnx")
        let decoder = folder.appending(path: "decoder.onnx")
        let content = Data([0x08, 0x01])
        for name in ["encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx", "tokens.txt"] {
            try content.write(to: folder.appending(path: name))
        }
        XCTAssertNoThrow(try OfflineSpeech.validateModelFiles(in: folder))

        let pointer = "version https://git-lfs.github.com/spec/v1\n"
        try Data(pointer.utf8).write(to: encoder)
        XCTAssertThrowsError(try OfflineSpeech.validateModelFiles(in: folder)) { error in
            guard case OfflineSpeech.Failure.lfsPointer(let name) = error else {
                return XCTFail("Expected an LFS pointer error, got \(error)")
            }
            XCTAssertEqual(name, "encoder.int8.onnx")
        }

        try content.write(to: encoder)
        try Data().write(to: decoder)
        XCTAssertThrowsError(try OfflineSpeech.validateModelFiles(in: folder)) { error in
            guard case OfflineSpeech.Failure.missingModel(let name) = error else {
                return XCTFail("Expected an unusable model file error, got \(error)")
            }
            XCTAssertEqual(name, "decoder.onnx")
        }
    }

    @MainActor
    func testBundledMandarinModelTranscribesAndRepliesLocally() async throws {
        let fixture = try XCTUnwrap(Bundle(for: Self.self).url(
            forResource: "mandarin-fixture", withExtension: "wav", subdirectory: "Fixtures"))
        let transcript = try await decodeFixture(fixture, using: OfflineSpeech.Live())
        XCTAssertTrue(transcript.contains("今天"), transcript)
        XCTAssertTrue(transcript.contains("公园") && transcript.contains("散步"), transcript)
        let model = try XCTUnwrap(Bundle(for: Self.self).url(
            forResource: "SmolLM2-135M-Instruct-Q4_K_M", withExtension: "gguf", subdirectory: "Fixtures"))
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let imported = await store.importLocalModel(model)
        XCTAssertTrue(imported, store.error ?? "")
        store.selectReplySource(.cloud)
        let id = try XCTUnwrap(store.createConversation(with: .assistant))
        XCTAssertTrue(store.send(transcript, attachments: [], in: id, localVoice: true))
        let deadline = ContinuousClock.now + .seconds(60)
        while store.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(50))
        }
        let messages = try XCTUnwrap(ChatStore(file: file).conversations.first?.messages)
        XCTAssertEqual(messages.dropLast().last?.text, transcript)
        XCTAssertEqual(messages.last?.role, .assistant)
        XCTAssertFalse(messages.last?.text.isEmpty ?? true)
    }

    @MainActor
    func testAndroidEnglishPackInstallsAndTranscribesLocally() async throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["LUMALOCAL_VERIFY_VOSK"] == "1",
                          "Stage the Android English Vosk model ZIP in the QA app's temporary directory.")
        let archive = URL.temporaryDirectory.appending(path: "vosk-model-small-en-us-0.15.zip")
        let root = try temporaryFile().deletingLastPathComponent()
        let models = VoiceModelStore(directory: root)
        models.install(from: archive)
        let deadline = ContinuousClock.now + .seconds(30)
        while models.busy && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTAssertTrue(models.englishInstalled, models.message ?? "")
        let fixture = try XCTUnwrap(Bundle(for: Self.self).url(
            forResource: "english-fixture", withExtension: "wav", subdirectory: "Fixtures"))
        let transcript = try await decodeFixture(fixture, using: VoskSpeech(directory: models.englishDirectory))
        XCTAssertTrue(transcript.contains("today") && transcript.contains("park"), transcript)
        models.removeEnglish()
        XCTAssertFalse(VoiceModelStore(directory: root).englishInstalled)
    }

    @MainActor
    private func decodeFixture(_ fixture: URL, using decoder: any LiveSpeechDecoder) async throws -> String {
        let file = try AVAudioFile(forReading: fixture)
        let buffer = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: file.processingFormat,
                                                   frameCapacity: AVAudioFrameCount(file.length)))
        try file.read(into: buffer)
        let channel = try XCTUnwrap(buffer.floatChannelData?[0])
        let samples = Array(UnsafeBufferPointer(start: channel, count: Int(buffer.frameLength)))
        let rate = Int32(file.processingFormat.sampleRate)
        try await decoder.prepare(sampleRate: rate)
        var sawPartial = false
        for offset in stride(from: 0, to: samples.count, by: 1600) {
            let result = try await decoder.accept(Array(samples[offset..<min(offset + 1600, samples.count)]),
                                                  sampleRate: rate)
            sawPartial = sawPartial || !result.text.isEmpty
            if result.endpoint { break }
        }
        XCTAssertTrue(sawPartial, "Streaming recognizers should emit text before finalization.")
        return try await decoder.finish(sampleRate: rate)
    }

    @MainActor
    func testRoleGeneratesPostsCommentsAndWhispersWithLocalModelInIsolatedIdentity() async throws {
        guard let fixture = Bundle(for: Self.self).url(forResource: "SmolLM2-135M-Instruct-Q4_K_M",
                                                       withExtension: "gguf", subdirectory: "Fixtures") else {
            throw XCTSkip("Run scripts/prepare-gguf-test.sh to install the model integration fixture.")
        }
        let directory = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: directory.appending(path: "identities.json"))
        XCTAssertTrue(identities.create(name: "独立身份", avatarSymbol: "star"))
        var identity = try XCTUnwrap(identities.identities.last)
        XCTAssertTrue(identities.select(identity.id))
        identity.bio = "  我在港口值夜班。  "
        identity.avatar = ImageAttachment(filename: "profile.png")
        XCTAssertTrue(identities.updateProfile(identity))
        let savedIdentity = IdentityStore(file: directory.appending(path: "identities.json")).activeIdentity
        XCTAssertEqual(savedIdentity.bio, "我在港口值夜班。")
        XCTAssertEqual(savedIdentity.avatar, identity.avatar)
        identity = savedIdentity
        let store = ChatStore(identities: identities)
        let imported = await store.importLocalModel(fixture)
        XCTAssertTrue(imported, store.error ?? "")
        var persona = Persona(name: "小鹿", greeting: "既有聊天")
        persona.preferredModelRef = UUID().uuidString
        persona.preferredModelSource = .cloud
        XCTAssertTrue(store.savePersona(persona))
        let conversationID = try XCTUnwrap(store.createConversation(with: persona))
        store.enterConversation(conversationID)
        let world = StoryWorld(title: "  沙漠小镇 ", summary: " 镇上没有电话。 ", personaIDs: [persona.id])
        let otherWorld = StoryWorld(title: "港口", summary: "渡船每天清早出发。", personaIDs: [persona.id])
        XCTAssertTrue(store.saveWorld(world, identityID: identity.id, editing: false))
        XCTAssertTrue(store.personaForGeneration(persona, identity: identity).systemPrompt.contains("镇上没有电话。"))
        XCTAssertTrue(store.saveWorld(otherWorld, identityID: identity.id, editing: false))
        XCTAssertTrue(store.worlds.first { $0.id == world.id }?.personaIDs.isEmpty == true)
        XCTAssertFalse(store.saveWorld(world, identityID: Identity.defaultID, editing: true))

        let momentsFile = directory.appending(path: "moments.json")
        let moments = MomentsStore(file: momentsFile)
        let images = (1...3).map { ImageAttachment(filename: "fixture-\($0).png") }
        XCTAssertTrue(moments.publish(text: "", authorPersonaID: nil, identityID: nil, images: images))
        XCTAssertEqual(MomentsStore(file: momentsFile).visible(for: nil).first?.attachments, images)
        try await moments.generate(as: persona, identity: identity, using: store)
        let post = try XCTUnwrap(moments.visible(for: identity.id).first)
        XCTAssertFalse(post.text.isEmpty)
        XCTAssertEqual(post.authorPersonaID, persona.id)
        try await moments.generate(as: persona, on: post.id, identity: identity, using: store)

        let reopened = MomentsStore(file: momentsFile)
        let saved = try XCTUnwrap(reopened.visible(for: identity.id).first)
        let comment = try XCTUnwrap(saved.comments?.first)
        XCTAssertFalse(comment.text.isEmpty)
        XCTAssertEqual(comment.authorPersonaID, persona.id)
        reopened.removeComment(comment.id, from: post.id, identityID: identity.id)
        XCTAssertEqual(reopened.visible(for: identity.id).first?.comments, [comment])
        XCTAssertEqual(reopened.visible(for: nil).count, 1)
        XCTAssertEqual(store.visibleConversations.first?.messages.map(\.text), ["既有聊天"])
        XCTAssertFalse(store.generatingStandalone)

        persona.preferredModelRef = try XCTUnwrap(store.activeLocalModel?.id.uuidString)
        persona.preferredModelSource = .local
        XCTAssertTrue(store.savePersona(persona))
        store.selectReplySource(.cloud)
        try await store.generateWhisper(as: persona, identity: identity)
        let reopenedChat = ChatStore(identities: identities)
        let prompt = reopenedChat.personaForGeneration(persona, identity: identity).systemPrompt
        XCTAssertTrue(prompt.contains("渡船每天清早出发。"))
        XCTAssertTrue(prompt.contains("用户自述：我在港口值夜班。"))
        XCTAssertFalse(prompt.contains("镇上没有电话。"))
        let whisper = try XCTUnwrap(reopenedChat.whispers(for: persona.id, identityID: identity.id).first)
        XCTAssertFalse(whisper.text.isEmpty)
        XCTAssertTrue(reopenedChat.whispers(for: persona.id, identityID: Identity.defaultID).isEmpty)
        XCTAssertTrue(reopenedChat.whispers(for: Persona.assistant.id, identityID: identity.id).isEmpty)
        reopenedChat.removeWhisper(whisper.id, for: persona.id, identityID: Identity.defaultID)
        XCTAssertEqual(reopenedChat.whispers(for: persona.id, identityID: identity.id).count, 1)
        reopenedChat.removeWhisper(whisper.id, for: persona.id, identityID: identity.id)
        XCTAssertTrue(ChatStore(identities: identities).whispers(for: persona.id, identityID: identity.id).isEmpty)

        store.useIdentity(Identity.defaultID, dataFile: identities.dataFile(for: Identity.defaultID))
        XCTAssertTrue(store.worlds.isEmpty)
        XCTAssertFalse(store.personaForGeneration(persona, identity: .default).systemPrompt.contains("港口"))
        do {
            try await moments.generate(as: persona, on: post.id, identity: identity, using: store)
            XCTFail("An inactive identity cannot generate a comment.")
        } catch is CancellationError {}
    }

    /// 快捷回复解析沿用 Android 的清洗顺序：行首符号 → 编号 → 方括号前缀 → 选项前缀，
    /// 再过滤冒号结尾、超长（>40 字）与重复行，最后只保留 3 条。
    func testQuickReplyParserMatchesAndroidCleaningRules() {
        let long = String(repeating: "长", count: 45)
        let raw = """
        1. 你好呀
        -\(long)
        - 一起去公园吧
        • 今天怎么样？
        你好呀
        2、重复候选
        """
        XCTAssertEqual(QuickReplies.parse(raw), ["你好呀", "一起去公园吧", "今天怎么样？"])
        XCTAssertEqual(QuickReplies.parse("结尾：\n[标签] 走吧"), ["走吧"])
        XCTAssertEqual(QuickReplies.parse("   \n\n  "), [])
    }

    /// 不属于当前会话的快捷回复既不能发送，也不会产生任何状态。
    @MainActor
    func testSendQuickReplyRejectsUnownedConversation() throws {
        let store = ChatStore(file: try temporaryFile())
        XCTAssertFalse(store.sendQuickReply("你好", in: UUID()))
        XCTAssertFalse(store.sendQuickReply("   ", in: UUID()))
        XCTAssertTrue(store.quickReplies(for: UUID()).isEmpty)
    }

    /// 云端配置不可用时（缺密钥）应给出「改用本地」恢复动作，而不是只弹错误。
    @MainActor
    func testCloudConfigurationFailureOffersLocalRecovery() throws {
        let file = try temporaryFile()
        let credentials = TestCredentials()
        credentials.value = ""
        let store = ChatStore(file: file, credentials: credentials)
        var connection = Connection(name: "云端连接", baseURL: "https://api.example.com/v1", model: "fixture")
        connection.preset = .openAI
        XCTAssertTrue(store.saveConnection(connection, key: ""))
        var role = Persona(name: "云端角色")
        role.preferredModelRef = connection.id.uuidString
        role.preferredModelSource = .cloud
        XCTAssertTrue(store.savePersona(role))
        let id = try XCTUnwrap(store.createConversation(with: role))

        XCTAssertFalse(store.send("你好", in: id))
        XCTAssertNotNil(store.error)
        XCTAssertEqual(store.recoveryAction?.conversationID, id)
        XCTAssertEqual(store.replyTarget(for: role).connectionID, connection.id)

        // 「好」取消恢复动作后不再显示。
        store.dismissRecovery()
        XCTAssertNil(store.recoveryAction)
    }

    /// 一键改用本地：绑定云端的角色应改绑到可用的本地模型，并切回本地来源。
    @MainActor
    func testRecoverToLocalRebindsCloudPersona() async throws {
        guard let fixture = Bundle(for: Self.self).url(forResource: "SmolLM2-135M-Instruct-Q4_K_M",
                                                       withExtension: "gguf", subdirectory: "Fixtures") else {
            throw XCTSkip("Run scripts/prepare-gguf-test.sh to install the model integration fixture.")
        }
        let file = try temporaryFile()
        let credentials = TestCredentials()
        credentials.value = ""
        let store = ChatStore(file: file, credentials: credentials)
        let imported = await store.importLocalModel(fixture)
        XCTAssertTrue(imported, store.error ?? "")
        let local = try XCTUnwrap(store.localModels.first)
        var connection = Connection(name: "云端连接", baseURL: "https://api.example.com/v1", model: "fixture")
        connection.preset = .openAI
        XCTAssertTrue(store.saveConnection(connection, key: ""))
        var role = Persona(name: "云端角色")
        role.preferredModelRef = connection.id.uuidString
        role.preferredModelSource = .cloud
        XCTAssertTrue(store.savePersona(role))
        let id = try XCTUnwrap(store.createConversation(with: role))
        XCTAssertFalse(store.send("你好", in: id))
        XCTAssertEqual(store.recoveryAction?.conversationID, id)

        XCTAssertTrue(store.recoverToLocal(for: id))
        XCTAssertNil(store.recoveryAction)
        XCTAssertNil(store.error)
        let rebound = ChatStore(file: file).persona(for: Conversation(personaID: role.id))
        XCTAssertEqual(rebound.preferredModelSource, .local)
        XCTAssertEqual(rebound.preferredModelRef, local.id.uuidString)
        XCTAssertEqual(ChatStore(file: file).replySource, .local)
        XCTAssertEqual(ChatStore(file: file).replyTarget(for: rebound).localID, local.id)
    }

    /// 没有本地模型时「改用本地」失败并给出明确提示，角色绑定保持不变。
    @MainActor
    func testRecoverToLocalWithoutModelKeepsPersonaAndShowsError() throws {
        let file = try temporaryFile()
        let credentials = TestCredentials()
        credentials.value = ""
        let store = ChatStore(file: file, credentials: credentials)
        var connection = Connection(name: "云端连接", baseURL: "https://api.example.com/v1", model: "fixture")
        connection.preset = .openAI
        XCTAssertTrue(store.saveConnection(connection, key: ""))
        var role = Persona(name: "云端角色")
        role.preferredModelRef = connection.id.uuidString
        role.preferredModelSource = .cloud
        XCTAssertTrue(store.savePersona(role))
        let id = try XCTUnwrap(store.createConversation(with: role))

        XCTAssertFalse(store.recoverToLocal(for: id))
        XCTAssertTrue(store.error?.contains("本地模型") == true)
        XCTAssertEqual(ChatStore(file: file).visiblePersonas.first(where: { $0.id == role.id })?.preferredModelSource,
                       .cloud)
    }

    /// 本地生成失败（上下文超限）应落一条错误气泡，且只有末条可重新生成。
    @MainActor
    func testGenerationFailurePersistsErrorBubbleAndOnlyLastCanRegenerate() async throws {
        guard let fixture = Bundle(for: Self.self).url(forResource: "SmolLM2-135M-Instruct-Q4_K_M",
                                                       withExtension: "gguf", subdirectory: "Fixtures") else {
            throw XCTSkip("Run scripts/prepare-gguf-test.sh to install the model integration fixture.")
        }
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let imported = await store.importLocalModel(fixture)
        XCTAssertTrue(imported, store.error ?? "")
        var role = Persona(name: "本地角色", greeting: "嗨")
        role.preferredModelRef = try XCTUnwrap(store.localModels.first?.id.uuidString)
        role.preferredModelSource = .local
        XCTAssertTrue(store.savePersona(role))
        let id = try XCTUnwrap(store.createConversation(with: role))
        store.enterConversation(id)
        XCTAssertEqual(store.visibleConversations.first?.messages.map(\.text), ["嗨"],
                       "进入空会话应注入一次开场白（D1）")
        store.error = nil

        // 超长 prompt 让本地引擎抛 promptTooLong，验证失败也落错误气泡。
        XCTAssertTrue(store.send(String(repeating: "长", count: 6_000), in: id))
        let deadline = ContinuousClock.now + .seconds(60)
        while store.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTAssertNil(store.generatingFor)
        XCTAssertNotNil(store.error, "失败应给出用户可见原因")
        XCTAssertTrue(store.error?.contains("上下文") == true,
                      "本地失败应归一为 friendly 文案，实际 \(store.error ?? "nil")")
        let conversation = try XCTUnwrap(ChatStore(file: file).conversations.first)
        let last = try XCTUnwrap(conversation.messages.last)
        XCTAssertEqual(last.role, .assistant)
        XCTAssertTrue(last.failed, "失败应落错误气泡")
        XCTAssertFalse(last.text.isEmpty)
        XCTAssertTrue(last.text.contains("上下文"), "错误气泡应使用 friendly 文案，实际 \(last.text)")
        XCTAssertEqual(last.text, store.error, "错误气泡与 store.error 文案应一致")
        XCTAssertTrue(store.canRegenerate(last.id, in: id), "末条错误消息可重新生成")
        let greeting = try XCTUnwrap(conversation.messages.first)
        XCTAssertEqual(greeting.role, .assistant)
        XCTAssertFalse(store.canRegenerate(greeting.id, in: id), "更早的 assistant 消息不显示重新生成")
        XCTAssertNil(store.recoveryAction, "本地失败不应提示改用本地")
    }

    @MainActor
    func testConversationAndRoleSurviveReopeningStore() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let role = Persona(name: "荷", greeting: "你好")
        XCTAssertTrue(store.savePersona(role))
        let id = try XCTUnwrap(store.createConversation(with: role))
        store.enterConversation(id)
        XCTAssertEqual(store.visibleConversations.first?.messages.map(\.text), ["你好"],
                       "进入空会话应注入开场白（D1）")

        let reopened = ChatStore(file: file)
        let conversation = try XCTUnwrap(reopened.conversations.first)
        XCTAssertEqual(conversation.id, id)
        XCTAssertEqual(reopened.persona(for: conversation).name, "荷")
        XCTAssertEqual(conversation.messages.map(\.text), ["你好"])
    }

    @MainActor
    func testUnreadableOldCredentialIsNeverOverwritten() throws {
        let file = try temporaryFile()
        let credentials = TestCredentials()
        credentials.readFails = true
        let store = ChatStore(file: file, credentials: credentials)

        XCTAssertFalse(store.saveConnection(Connection(name: "fixture"), key: "replacement"))
        XCTAssertNotNil(store.error)
        XCTAssertEqual(credentials.value, "original")
        XCTAssertTrue(credentials.writes.isEmpty)
        XCTAssertTrue(store.visibleConnections.isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
    }

    @MainActor
    func testFailedMetadataWriteRestoresOriginalCredential() throws {
        let file = try temporaryFile()
        let credentials = TestCredentials()
        let store = ChatStore(file: file, credentials: credentials)
        try FileManager.default.createDirectory(at: file, withIntermediateDirectories: false)

        XCTAssertFalse(store.saveConnection(Connection(name: "fixture"), key: "replacement"))
        XCTAssertEqual(credentials.writes, ["replacement", "original"])
        XCTAssertEqual(credentials.value, "original")
        XCTAssertTrue(store.visibleConnections.isEmpty)
        XCTAssertNotNil(store.error)
    }

    @MainActor
    func testEditingMetadataDoesNotRewriteSameCredential() throws {
        let file = try temporaryFile()
        let credentials = TestCredentials()
        let store = ChatStore(file: file, credentials: credentials)
        let connection = Connection(name: "fixture")

        XCTAssertTrue(store.saveConnection(connection, key: "original"))
        XCTAssertEqual(store.activeConnection?.id, connection.id)
        XCTAssertTrue(credentials.writes.isEmpty)
        XCTAssertEqual(ChatStore(file: file).activeConnection?.name, "fixture")
    }

    @MainActor
    func testMembershipLocksAdditionalConnectionsWithoutDeletingThem() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let first = Connection(name: "第一条")
        let second = Connection(name: "第二条")
        XCTAssertTrue(store.saveConnection(first, key: "test"))
        XCTAssertFalse(store.saveConnection(second, key: "test"))
        XCTAssertFalse(store.saveMomentPrompts(defaultPrompt: "default", oneShot: "temporary"))
        store.setAutoMoments(true)
        XCTAssertFalse(store.autoMoments)
        store.setMembershipLevel(.pro)
        XCTAssertTrue(store.saveConnection(second, key: "test"))
        XCTAssertTrue(store.saveMomentPrompts(defaultPrompt: "default", oneShot: "temporary"))
        store.setAutoMoments(true)
        store.selectConnection(second.id)
        XCTAssertEqual(store.activeConnection?.id, second.id)
        store.setMembershipLevel(.member)
        XCTAssertEqual(store.activeConnection?.id, first.id)
        XCTAssertFalse(store.connectionIsUsable(second.id))
        XCTAssertEqual(store.visibleConnections.count, 2)
        let restored = ChatStore(file: file)
        XCTAssertEqual(restored.membershipLevel, .member)
        XCTAssertTrue(restored.autoMoments)
        XCTAssertEqual(restored.momentOneShotPrompt, "temporary")
        restored.setMembershipLevel(.pro)
        XCTAssertTrue(restored.connectionIsUsable(second.id))
    }

    @MainActor
    func testAndroidMembershipCodeCanOnlyBeRedeemedOnce() throws {
        guard let code = ProcessInfo.processInfo.environment["LUMALOCAL_MEMBERSHIP_FIXTURE"] else {
            throw XCTSkip("Supply an Android local PRO test code via TEST_RUNNER_LUMALOCAL_MEMBERSHIP_FIXTURE.")
        }
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        guard case .success(.pro) = store.redeem(" \(code.lowercased()) ") else {
            return XCTFail("Expected the Android local PRO test code to redeem.")
        }
        let restored = ChatStore(file: file)
        XCTAssertEqual(restored.membershipLevel, .pro)
        guard case .alreadyUsed = restored.redeem(code) else {
            return XCTFail("A redeemed code must stay used after launch.")
        }
    }

    @MainActor
    func testLegacyProfilesRestoreActiveIdentityAndShareLibraryWithoutResurrectingDeletedConfig() throws {
        let file = try temporaryFile()
        let root = file.deletingLastPathComponent()
        let identitiesFile = root.appending(path: "identities.json")
        let identities = IdentityStore(file: identitiesFile)
        XCTAssertTrue(identities.create(name: "其他身份", avatarSymbol: "star"))
        let secondary = try XCTUnwrap(identities.identities.last?.id)
        XCTAssertTrue(identities.select(secondary))

        let role = Persona(name: "旧版角色")
        let sharedModel = LocalModel(id: UUID(), name: "旧版模型", byteCount: 128)
        let sharedConnection = Connection(name: "旧版连接", baseURL: "https://example.com/v1", model: "fixture")
        let privateChat = Conversation(personaID: role.id)
        let defaultChat = Conversation(personaID: Persona.assistant.id)
        let legacy = ChatData(personas: [role], conversations: [privateChat],
                              connections: [sharedConnection], activeConnectionID: sharedConnection.id,
                              localModels: [sharedModel], activeLocalModelID: sharedModel.id, replySource: .cloud)
        let legacyFile = identities.dataFile(for: secondary)
        try FileManager.default.createDirectory(at: legacyFile.deletingLastPathComponent(),
                                                withIntermediateDirectories: true)
        let legacyBytes = try JSONEncoder().encode(legacy)
        try legacyBytes.write(to: legacyFile)
        try JSONEncoder().encode(ChatData(conversations: [defaultChat])).write(to: file)

        let momentsFile = root.appending(path: "moments.json")
        let moments = MomentsStore(file: momentsFile)
        XCTAssertTrue(moments.publish(text: "默认动态", authorPersonaID: nil, identityID: nil, image: nil))
        XCTAssertTrue(moments.publish(text: "独立动态", authorPersonaID: role.id, identityID: secondary, image: nil))
        let privateMoment = try XCTUnwrap(moments.visible(for: secondary).first)
        XCTAssertFalse(moments.comment("错误身份", on: privateMoment.id, identityID: nil))
        XCTAssertFalse(moments.comment("  ", on: privateMoment.id, identityID: secondary))
        XCTAssertTrue(moments.comment(" 独立评论 ", on: privateMoment.id, identityID: secondary))
        let savedComment = try XCTUnwrap(moments.visible(for: secondary).first?.comments?.first)
        moments.removeComment(savedComment.id, from: privateMoment.id, identityID: nil)
        moments.like(privateMoment.id, identityID: nil)
        moments.remove(privateMoment.id, identityID: nil)

        let credentials = TestCredentials()
        let restored = IdentityStore(file: identitiesFile)
        let store = ChatStore(credentials: credentials, identities: restored)
        XCTAssertEqual(store.activeIdentityID, secondary)
        XCTAssertEqual(store.visibleConversations.map(\.id), [privateChat.id])
        let restoredMoments = MomentsStore(file: momentsFile).visible(for: store.activeIdentityID)
        XCTAssertEqual(restoredMoments.map(\.text), ["独立动态"])
        XCTAssertEqual(restoredMoments.first?.comments?.map(\.text), ["独立评论"])
        XCTAssertEqual(restoredMoments.first?.liked, false)
        XCTAssertEqual(store.activeLocalModel?.id, sharedModel.id)
        XCTAssertEqual(store.activeConnection?.id, sharedConnection.id)
        XCTAssertEqual(store.replySource, .cloud)
        XCTAssertEqual(try Data(contentsOf: legacyFile), legacyBytes)
        XCTAssertTrue(credentials.writes.isEmpty)
        XCTAssertFalse(store.deleteConversation(defaultChat.id))

        XCTAssertTrue(restored.select(Identity.defaultID))
        store.useIdentity(Identity.defaultID, dataFile: file)
        XCTAssertEqual(store.visibleConversations.map(\.id), [defaultChat.id])
        XCTAssertEqual(moments.visible(for: store.activeIdentityID).map(\.text), ["默认动态"])
        XCTAssertTrue(store.visiblePersonas.contains(role))
        XCTAssertTrue(store.deleteConnection(sharedConnection.id))
        store.selectLocalModel(sharedModel.id)
        XCTAssertTrue(restored.select(secondary))

        let reopened = ChatStore(identities: IdentityStore(file: identitiesFile))
        XCTAssertEqual(reopened.visibleConversations.map(\.id), [privateChat.id])
        XCTAssertTrue(reopened.visibleConnections.isEmpty)
        XCTAssertEqual(reopened.activeLocalModel?.id, sharedModel.id)
        XCTAssertEqual(reopened.replySource, .local)
        XCTAssertEqual(try Data(contentsOf: legacyFile), legacyBytes)
        moments.removeComment(savedComment.id, from: privateMoment.id, identityID: secondary)
        XCTAssertEqual(MomentsStore(file: momentsFile).visible(for: secondary).first?.comments, [])
    }

    @MainActor
    func testDeletedRoleCloudConnectionDoesNotFallBackToGlobalSource() throws {
        let file = try temporaryFile()
        let credentials = TestCredentials()
        let store = ChatStore(file: file, credentials: credentials)
        let connection = Connection(name: "角色云端", kind: .anthropic,
                                    baseURL: "https://example.com/v1", model: "fixture")
        XCTAssertTrue(store.saveConnection(connection, key: ""))
        store.selectReplySource(.local)
        var role = Persona(name: "云端角色", greeting: "你好")
        // Older records stored a reference without a source.
        role.preferredModelRef = connection.id.uuidString
        XCTAssertTrue(store.savePersona(role))
        let id = try XCTUnwrap(store.createConversation(with: role))
        store.enterConversation(id)
        XCTAssertFalse(store.send("你好", in: id))
        XCTAssertEqual(store.error, CloudChat.Failure.invalidConfiguration.localizedDescription)

        role.preferredModelSource = .cloud
        XCTAssertTrue(store.savePersona(role))
        XCTAssertTrue(store.deleteConnection(connection.id))
        let reopened = ChatStore(file: file, credentials: credentials)
        XCTAssertFalse(reopened.send("你好", in: id))
        XCTAssertTrue(reopened.error?.contains("角色的云端连接已不可用") == true)
        XCTAssertEqual(reopened.visibleConversations.first?.messages.map(\.text), ["你好"])
    }

    // MARK: - 角色照片（Persona.avatar，图片由 AttachmentStore 落盘）

    /// 角色照片只把文件名写进 chat.json；重开 store 后仍引用同一附件，文件也还在。
    @MainActor
    func testPersonaAvatarPersistsAcrossReopen() async throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let avatar = try await saveSharedAvatarFixture()
        let avatarURL = AttachmentStore.shared.fileURL(filename: avatar.filename)
        addTeardownBlock { try? FileManager.default.removeItem(at: avatarURL) }

        var role = Persona(name: "照片角色", greeting: "你好")
        role.avatar = avatar
        XCTAssertTrue(store.savePersona(role))
        XCTAssertTrue(FileManager.default.fileExists(atPath: avatarURL.path))

        let reopened = ChatStore(file: file, credentials: TestCredentials())
        let restored = try XCTUnwrap(reopened.visiblePersonas.first { $0.id == role.id })
        XCTAssertEqual(restored.avatar, avatar)
        XCTAssertEqual(restored, role, "含照片的 Persona 应完整持久化")
    }

    /// 替换照片后保存成功 → 旧文件删除、新文件保留；移除照片 → 文件删除、回退 SF Symbol。
    @MainActor
    func testReplacingAndRemovingPersonaAvatarDeletesOldFile() async throws {
        let store = ChatStore(file: try temporaryFile(), credentials: TestCredentials())
        let first = try await saveSharedAvatarFixture()
        let second = try await saveSharedAvatarFixture()
        let firstURL = AttachmentStore.shared.fileURL(filename: first.filename)
        let secondURL = AttachmentStore.shared.fileURL(filename: second.filename)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: firstURL)
            try? FileManager.default.removeItem(at: secondURL)
        }

        var role = Persona(name: "替换照片")
        role.avatar = first
        XCTAssertTrue(store.savePersona(role))
        XCTAssertTrue(FileManager.default.fileExists(atPath: firstURL.path))

        role.avatar = second
        XCTAssertTrue(store.savePersona(role))
        XCTAssertEqual(store.visiblePersonas.first { $0.id == role.id }?.avatar, second)
        XCTAssertFalse(FileManager.default.fileExists(atPath: firstURL.path), "替换后旧照片文件应删除")
        XCTAssertTrue(FileManager.default.fileExists(atPath: secondURL.path), "新照片文件应保留")

        role.avatar = nil
        XCTAssertTrue(store.savePersona(role))
        XCTAssertNil(store.visiblePersonas.first { $0.id == role.id }?.avatar)
        XCTAssertFalse(FileManager.default.fileExists(atPath: secondURL.path), "移除照片后文件应删除")
    }

    /// 删除角色：持久化成功后清理其照片文件（跨角色/身份共享，只由 deletePersona 清理）。
    @MainActor
    func testDeletingPersonaRemovesAvatarFile() async throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let avatar = try await saveSharedAvatarFixture()
        let avatarURL = AttachmentStore.shared.fileURL(filename: avatar.filename)
        addTeardownBlock { try? FileManager.default.removeItem(at: avatarURL) }

        var role = Persona(name: "待删除角色")
        role.avatar = avatar
        XCTAssertTrue(store.savePersona(role))
        XCTAssertTrue(FileManager.default.fileExists(atPath: avatarURL.path))

        XCTAssertTrue(store.deletePersona(role.id))
        XCTAssertFalse(FileManager.default.fileExists(atPath: avatarURL.path), "删除角色应清理照片文件")
        XCTAssertFalse(store.visiblePersonas.contains { $0.id == role.id })
        XCTAssertFalse(ChatStore(file: file, credentials: TestCredentials())
            .visiblePersonas.contains { $0.id == role.id })
    }

    /// 保存失败（library 写盘失败）时旧角色/旧照片保持不变，新照片由调用方回滚删除。
    @MainActor
    func testFailedPersonaSaveKeepsOldAvatarFile() async throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let first = try await saveSharedAvatarFixture()
        let second = try await saveSharedAvatarFixture()
        let firstURL = AttachmentStore.shared.fileURL(filename: first.filename)
        let secondURL = AttachmentStore.shared.fileURL(filename: second.filename)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: firstURL)
            try? FileManager.default.removeItem(at: secondURL)
        }

        var role = Persona(name: "回滚角色")
        role.avatar = first
        XCTAssertTrue(store.savePersona(role))

        // 把 chat.json 换成目录，令 persistLibrary 写入失败。
        try FileManager.default.removeItem(at: file)
        try FileManager.default.createDirectory(at: file, withIntermediateDirectories: false)

        var updated = role
        updated.avatar = second
        XCTAssertFalse(store.savePersona(updated))
        XCTAssertNotNil(store.error)
        XCTAssertEqual(store.visiblePersonas.first { $0.id == role.id }?.avatar, first,
                       "保存失败应保留内存中的旧照片")
        XCTAssertTrue(FileManager.default.fileExists(atPath: firstURL.path), "旧照片文件不能被误删")
        XCTAssertTrue(FileManager.default.fileExists(atPath: secondURL.path), "新照片文件由调用方负责回滚")
    }

    // MARK: - 角色专属模型状态（只读，不新增持久字段）

    /// 跟随全局 / 本地 / 云端 / 原选择失效 / 会员锁定 的状态与文案；失效不自动回落。
    @MainActor
    func testPersonaModelStatusResolvesBindingsAndMembershipLock() throws {
        let file = try temporaryFile()
        let model = LocalModel(id: UUID(), name: "本地小模型", byteCount: 16)
        let first = Connection(id: UUID(), name: "主连接",
                               baseURL: "https://example.com/v1", model: "fixture")
        let second = Connection(id: UUID(), name: "备用连接",
                                baseURL: "https://example.com/v1", model: "fixture")
        let follow = Persona(name: "跟随角色")
        var local = Persona(name: "本地角色")
        local.preferredModelRef = model.id.uuidString
        local.preferredModelSource = .local
        var cloud = Persona(name: "云端角色")
        cloud.preferredModelRef = first.id.uuidString
        cloud.preferredModelSource = .cloud
        var locked = Persona(name: "锁定角色")
        locked.preferredModelRef = second.id.uuidString
        locked.preferredModelSource = .cloud
        var stale = Persona(name: "失效角色")
        stale.preferredModelRef = UUID().uuidString
        stale.preferredModelSource = .cloud
        var legacy = Persona(name: "旧版角色")
        legacy.preferredModelRef = model.id.uuidString
        let seed = ChatData(personas: [follow, local, cloud, locked, stale, legacy],
                            conversations: [], connections: [first, second],
                            activeConnectionID: first.id,
                            localModels: [model], activeLocalModelID: model.id,
                            replySource: .local, membership: .pro)
        try JSONEncoder().encode(seed).write(to: file)
        let store = ChatStore(file: file, credentials: TestCredentials())

        XCTAssertEqual(store.modelStatus(for: follow), .followsGlobal(.local))
        XCTAssertEqual(store.modelStatusText(for: follow), "跟随当前回复来源")
        XCTAssertEqual(store.modelStatus(for: local), .boundLocal(model))
        XCTAssertEqual(store.modelStatusText(for: local), "本地 · 本地小模型")
        XCTAssertEqual(store.modelStatus(for: cloud), .boundCloud(first))
        XCTAssertEqual(store.modelStatusText(for: cloud), "云端 · 主连接")
        XCTAssertEqual(store.modelStatusText(for: locked), "云端 · 备用连接")
        XCTAssertEqual(store.modelStatusText(for: stale), "⚠️ 原选择已不可用")
        if case .missing(let reference) = store.modelStatus(for: stale) {
            XCTAssertEqual(reference, stale.preferredModelRef)
        } else {
            XCTFail("已删除的连接应解析为 missing")
        }
        XCTAssertEqual(store.modelStatusText(for: legacy), "本地 · 本地小模型",
                       "旧版无 source 的引用应按本地优先推断")

        // 降级到 member：只有第一个连接可用；已绑定第二个连接的角色显示锁定，且不回落全局。
        store.setMembershipLevel(.member)
        XCTAssertEqual(store.modelStatus(for: locked), .locked("备用连接"))
        XCTAssertEqual(store.modelStatusText(for: locked), "🔒 当前等级无法使用此配置")
        if case .cloud(let connection) = store.replyTarget(for: locked) {
            XCTAssertEqual(connection?.id, second.id, "锁定绑定不应回落到全局连接")
        } else {
            XCTFail("锁定绑定仍应解析到原连接，由发送时报会员错误")
        }
        // 已存在的（失效/锁定）绑定允许保存角色其它字段，发送时才报错——不新增绕过会员配额的能力。
        var renamed = locked
        renamed.name = "锁定角色改名"
        XCTAssertTrue(store.savePersona(renamed))
        XCTAssertEqual(ChatStore(file: file, credentials: TestCredentials())
            .modelStatusText(for: renamed), "🔒 当前等级无法使用此配置")
    }

    // MARK: - 提示词预设（P1-1）与统一系统提示词（P1-2）

    /// 新建/编辑预设：标题去空白、截断与空标题拒绝；内置标记不能被调用方改成自建。
    @MainActor
    func testPresetCRUDTrimsTitleRejectsEmptyAndPersists() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())

        // 全新资料：内置 4 条先播种在内存，沿用「首次保存才创建 chat.json」的既有行为。
        XCTAssertEqual(store.presets.map(\.title), ["沉浸式角色扮演", "温柔陪伴", "简洁助手", "创作搭档"])
        XCTAssertTrue(store.presets.allSatisfy(\.isBuiltin))
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))

        let custom = PromptPreset(title: "  我的预设 ", content: "你是 {{char}}。")
        XCTAssertTrue(store.savePreset(custom))
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path), "保存预设应创建 chat.json")
        let saved = try XCTUnwrap(store.presets.first { $0.id == custom.id })
        XCTAssertEqual(saved.title, "我的预设", "标题应去首尾空白")
        XCTAssertEqual(saved.content, "你是 {{char}}。")
        XCTAssertFalse(saved.isBuiltin)

        XCTAssertFalse(store.savePreset(PromptPreset(title: "   \n ", content: "正文")))
        XCTAssertNotNil(store.error)
        store.error = nil

        var edited = saved
        edited.title = "改名后的预设"
        edited.content = "新的正文"
        XCTAssertTrue(store.savePreset(edited))
        XCTAssertEqual(ChatStore(file: file, credentials: TestCredentials())
            .presets.first { $0.id == custom.id }?.title, "改名后的预设")

        // 内置预设可编辑（Android 语义），但 isBuiltin 以落盘值为准。
        let builtin = try XCTUnwrap(store.presets.first { $0.title == "简洁助手" })
        var editedBuiltin = builtin
        editedBuiltin.title = "我的简洁助手"
        editedBuiltin.content = "改过的正文"
        editedBuiltin.isBuiltin = false
        XCTAssertTrue(store.savePreset(editedBuiltin))
        let reloaded = try XCTUnwrap(ChatStore(file: file, credentials: TestCredentials())
            .presets.first { $0.id == builtin.id })
        XCTAssertEqual(reloaded.title, "我的简洁助手")
        XCTAssertEqual(reloaded.content, "改过的正文")
        XCTAssertTrue(reloaded.isBuiltin, "内置标记不能被编辑改成自建")
    }

    /// 删除预设：清空所有引用它的角色 `presetID` 并持久化；旧字符串 presetID 解析为 nil。
    @MainActor
    func testDeletePresetClearsPersonaReference() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let preset = PromptPreset(title: "共享预设", content: "你是 {{char}}。")
        XCTAssertTrue(store.savePreset(preset))
        var role = Persona(name: "绑定角色")
        role.presetID = preset.id.uuidString
        XCTAssertTrue(store.savePersona(role))
        XCTAssertEqual(store.preset(for: role)?.id, preset.id)

        var legacy = Persona(name: "旧版角色")
        legacy.presetID = "assistant"   // 旧实现存过 PersonaPresets 的字符串 id
        XCTAssertNil(store.preset(for: legacy), "非 UUID 的旧 presetID 不应解析出预设")

        XCTAssertTrue(store.deletePreset(preset.id))
        XCTAssertFalse(store.presets.contains { $0.id == preset.id })
        XCTAssertNil(store.visiblePersonas.first { $0.id == role.id }?.presetID, "删除预设应清空角色引用")

        let reopened = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertNil(reopened.visiblePersonas.first { $0.id == role.id }?.presetID)
        XCTAssertNil(reopened.preset(for: role))
        XCTAssertFalse(reopened.deletePreset(preset.id), "已删除的预设再次删除应失败")
    }

    /// 恢复默认：补回被删内置、重置被改内置，但保留用户自建预设与角色绑定。
    @MainActor
    func testRestoreDefaultPresetsRestoresBuiltinsAndKeepsCustom() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let original = store.presets
        XCTAssertEqual(original.count, 4)

        var edited = try XCTUnwrap(original.first { $0.title == "简洁助手" })
        let expectedContent = edited.content
        edited.title = "改过的内置"
        edited.content = "改过的内容"
        XCTAssertTrue(store.savePreset(edited))

        let removed = try XCTUnwrap(original.first { $0.title == "温柔陪伴" })
        XCTAssertTrue(store.deletePreset(removed.id))

        let custom = PromptPreset(title: "自建预设", content: "自建正文")
        XCTAssertTrue(store.savePreset(custom))
        XCTAssertEqual(store.presets.count, 4)

        var boundRole = Persona(name: "自建预设角色")
        boundRole.presetID = custom.id.uuidString
        XCTAssertTrue(store.savePersona(boundRole))

        XCTAssertTrue(store.restoreDefaultPresets())
        XCTAssertEqual(store.presets.count, 5, "4 条内置 + 1 条自建")
        XCTAssertEqual(Set(store.presets.filter(\.isBuiltin).map(\.title)),
                       Set(["沉浸式角色扮演", "温柔陪伴", "简洁助手", "创作搭档"]))
        let restored = try XCTUnwrap(store.presets.first { $0.id == edited.id })
        XCTAssertEqual(restored.title, "简洁助手", "内置标题应恢复默认")
        XCTAssertEqual(restored.content, expectedContent, "内置正文应恢复默认")
        let keptCustom = try XCTUnwrap(store.presets.first { $0.id == custom.id })
        XCTAssertEqual(keptCustom.title, "自建预设")
        XCTAssertEqual(keptCustom.content, "自建正文")
        XCTAssertEqual(store.visiblePersonas.first { $0.id == boundRole.id }?.presetID, custom.id.uuidString,
                       "恢复默认不应改动角色绑定")

        // 再次恢复是幂等的：不会重复插入内置预设。
        let reopened = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertTrue(reopened.restoreDefaultPresets())
        XCTAssertEqual(reopened.presets.count, 5)
    }

    /// 旧 profile（没有 presets 键）载入时补齐内置种子并立即落盘升级；重复载入不重复插入。
    @MainActor
    func testLegacyProfileWithoutPresetsSeedsBuiltinsOnLoad() throws {
        let file = try temporaryFile()
        let legacy = ChatData(personas: [Persona(name: "旧版角色")], conversations: [])
        try JSONEncoder().encode(legacy).write(to: file)

        let store = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertEqual(store.presets.map(\.title), ["沉浸式角色扮演", "温柔陪伴", "简洁助手", "创作搭档"],
                       "缺失的内置预设应在载入时补齐")

        // 已存在的 profile 立刻写回升级后的 presets。
        let object = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any])
        let presets = try XCTUnwrap(object["presets"] as? [[String: Any]])
        XCTAssertEqual(presets.count, 4)
        XCTAssertTrue(store.visiblePersonas.contains { $0.name == "旧版角色" }, "旧角色应保留")

        let reopened = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertEqual(reopened.presets.count, 4, "重复载入不应重复播种")

        // 预设是共享配置：切换身份后仍然可见（不写进身份私有 chat.json）。
        let identityDirectory = file.deletingLastPathComponent()
        let identities = IdentityStore(file: identityDirectory.appending(path: "identities.json"))
        XCTAssertTrue(identities.create(name: "另一个身份", avatarSymbol: "star"))
        let other = try XCTUnwrap(identities.identities.last?.id)
        XCTAssertTrue(identities.select(other))
        let switched = ChatStore(file: file, credentials: TestCredentials(), identities: identities)
        XCTAssertEqual(switched.presets.count, 4)
    }

    /// `generate` 注入的 system 提示词：云端规则回退、预设填充、角色/记忆、回复原则，且不重复拼接。
    @MainActor
    func testGenerateInjectsComposedSystemPromptIntoCloudRequest() async throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        var connection = Connection(name: "云端连接", baseURL: "https://api.example.com/v1", model: "fixture")
        connection.preset = .openAI
        XCTAssertTrue(store.saveConnection(connection, key: "test"))
        store.selectReplySource(.cloud)

        let builtin = try XCTUnwrap(store.presets.first { $0.title == "沉浸式角色扮演" })
        var role = Persona(name: "小鹿")
        role.presetID = builtin.id.uuidString
        role.memory = "她怕冷"
        role.preferredModelRef = connection.id.uuidString
        role.preferredModelSource = .cloud
        XCTAssertTrue(store.savePersona(role))
        let id = try XCTUnwrap(store.createConversation(with: role))
        store.error = nil

        XCTAssertTrue(store.send("你好", in: id))
        // 生成任务是异步的；注入文本在 `generate` 同步阶段就已记录。
        let injected = try XCTUnwrap(store.lastGeneratedSystemPrompt)
        store.stop()
        let deadline = ContinuousClock.now + .seconds(5)
        while store.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertNil(store.generatingFor)

        XCTAssertTrue(injected.hasPrefix(PromptComposer.cloudFallbackRules + "\n\n"), "云端应使用回退规则：\n\(injected)")
        XCTAssertTrue(injected.contains("# 提示词预设（沉浸式角色扮演）\n你现在是 小鹿。"), "应注入填充后的预设")
        XCTAssertFalse(injected.contains("{{char}}") || injected.contains("{{user}}"), "占位符应已替换")
        XCTAssertTrue(injected.contains("# 角色设定\n你正在扮演「小鹿」。"), "应注入角色设定")
        XCTAssertTrue(injected.contains("# 角色记忆\n她怕冷"), "应注入角色记忆")
        XCTAssertTrue(injected.hasSuffix("\n\n" + PromptComposer.replyPrinciples), "云端应追加回复原则")
        XCTAssertEqual(injected.components(separatedBy: "# 角色设定").count, 2, "角色设定只能出现一次")
        XCTAssertEqual(injected.components(separatedBy: "# 角色记忆").count, 2, "角色记忆不能二次拼接")
        XCTAssertFalse(injected.contains("# 深度思考模式"), "未开启深度思考时不注入")
        XCTAssertEqual(injected, store.generationSystemPrompt(persona: role, identity: nil,
                                                             deepThinking: false, cloud: true),
                       "generate 注入的文本应与统一构建结果一致")
    }

    /// 身份 / 世界观 / 深度思考都进入统一系统提示词，且顺序固定、只出现一次。
    @MainActor
    func testGenerationSystemPromptIncludesIdentityWorldAndDeepThinkingOnce() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let builtin = try XCTUnwrap(store.presets.first { $0.title == "温柔陪伴" })
        var role = Persona(name: "小鹿")
        role.presetID = builtin.id.uuidString
        role.background = "森林"
        role.memory = "上次聊过猫"
        XCTAssertTrue(store.savePersona(role))

        let world = StoryWorld(title: "沙漠小镇", summary: "镇上没有电话。", personaIDs: [role.id])
        XCTAssertTrue(store.saveWorld(world, identityID: Identity.defaultID, editing: false))
        var identity = Identity(name: "夜班身份")
        identity.bio = "在港口值夜班"

        let prompt = store.generationSystemPrompt(persona: role, identity: identity,
                                                  deepThinking: true, cloud: false)
        XCTAssertTrue(prompt.hasPrefix(PromptComposer.androidDefaultSystemPrompt + "\n\n"))
        XCTAssertTrue(prompt.contains("# 提示词预设（温柔陪伴）\n你是 小鹿，以温暖、耐心的方式陪伴 夜班身份。"))
        XCTAssertTrue(prompt.contains("- 人物背景：森林"))
        XCTAssertTrue(prompt.contains("# 当前对话的用户身份\n用户昵称：夜班身份\n用户自述：在港口值夜班"))
        XCTAssertTrue(prompt.contains("# 所属世界观\n沙漠小镇\n镇上没有电话。"))
        XCTAssertTrue(prompt.hasSuffix("\n\n" + PromptComposer.deepThinkingPrompt), "深度思考应在末尾")
        XCTAssertFalse(prompt.contains("# 回复原则"), "本地不注入云端回复原则")

        XCTAssertEqual(prompt.components(separatedBy: "# 当前对话的用户身份").count, 2, "身份只注入一次")
        XCTAssertEqual(prompt.components(separatedBy: "# 所属世界观").count, 2, "世界观只注入一次")
        XCTAssertEqual(prompt.components(separatedBy: "# 深度思考模式").count, 2, "深度思考只注入一次")
        XCTAssertEqual(prompt.components(separatedBy: "# 角色设定").count, 2, "角色设定只注入一次")

        // 旧调用点（朋友圈/悄悄话/既有测试）拿到的角色副本与聊天请求完全一致。
        let legacy = store.personaForGeneration(role, identity: identity)
        XCTAssertTrue(legacy.systemPrompt.contains("# 提示词预设（温柔陪伴）"))
        XCTAssertTrue(legacy.systemPrompt.contains("用户自述：在港口值夜班"))
        XCTAssertTrue(legacy.systemPrompt.contains("镇上没有电话。"))
        XCTAssertFalse(legacy.instructions.contains("# 所属世界观"), "不再把身份/世界观拼进 instructions")
        XCTAssertFalse(legacy.instructions.contains("# 当前对话的用户身份"), "不再把身份/世界观拼进 instructions")
    }

    // MARK: - 本地模型推理参数（P1-3，对齐 Android domain/ModelSettings.kt）

    /// `saveGenerationSettings` 只写该模型的 generation 并落盘：sanitize、不改当前选择、
    /// 不影响其它模型；重开 store 后仍是 sanitize 后的值。
    @MainActor
    func testSaveGenerationSettingsPersistsSanitizedWithoutChangingSelection() throws {
        let file = try temporaryFile()
        let model = LocalModel(id: UUID(), name: "SmolLM2-135M", byteCount: 16)
        let other = LocalModel(id: UUID(), name: "其他模型", byteCount: 16)
        let seed = ChatData(localModels: [model, other], activeLocalModelID: model.id, replySource: .local)
        try JSONEncoder().encode(seed).write(to: file)
        let store = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertEqual(store.activeLocalModel?.id, model.id)
        XCTAssertNil(store.error)

        var wild = LocalGenerationSettings()
        wild.temperature = 9
        wild.topP = -1
        wild.topK = 0
        wild.maxTokens = 1
        wild.contextTokens = 1
        wild.systemPrompt = "  \n "
        wild.backend = .gpu
        let expected = wild.sanitized()
        XCTAssertTrue(store.saveGenerationSettings(wild, for: model.id))

        let saved = try XCTUnwrap(store.localModels.first { $0.id == model.id }?.generation)
        XCTAssertEqual(saved, expected, "保存时应按 Android sanitized() 修正非法值")
        XCTAssertEqual(saved.temperature, 2)
        XCTAssertEqual(saved.topP, 0.05)
        XCTAssertEqual(saved.topK, 1)
        XCTAssertEqual(saved.maxTokens, 64)
        XCTAssertEqual(saved.contextTokens, 1024)
        XCTAssertEqual(saved.systemPrompt, LocalGenerationSettings.defaultSystemPrompt,
                       "空白系统提示词应回退 Android 默认文案")
        XCTAssertEqual(store.localModels.first { $0.id == model.id }?.effectiveGeneration, expected)
        XCTAssertNil(store.localModels.first { $0.id == other.id }?.generation,
                     "不得修改其它模型的 generation")
        XCTAssertEqual(store.activeLocalModel?.id, model.id, "保存设置不得改变当前选择")
        XCTAssertEqual(store.replySource, .local, "保存设置不得改变回复来源")
        XCTAssertNil(store.error)

        // 持久化：重开 store 后仍读到 sanitize 后的值。
        let reopened = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertEqual(reopened.localModels.first { $0.id == model.id }?.generation, expected)
        XCTAssertEqual(reopened.activeLocalModel?.id, model.id)

        // 未知模型：返回 false，且不破坏已有配置。
        XCTAssertFalse(reopened.saveGenerationSettings(wild, for: UUID()))
        XCTAssertNotNil(reopened.error)
        XCTAssertEqual(reopened.localModels.first { $0.id == model.id }?.generation, expected)

        // 合法自定义值只是限定范围修正后被保留（非空系统提示词不替换）。
        let custom = LocalGenerationSettings(temperature: 1.1, topP: 0.5, topK: 12,
                                             maxTokens: 256, contextTokens: 2048,
                                             systemPrompt: " 我的本地规则 ")
        XCTAssertTrue(reopened.saveGenerationSettings(custom, for: model.id))
        XCTAssertEqual(reopened.localModels.first { $0.id == model.id }?.generation, custom)
    }

    /// `effectiveGeneration`：无 generation 时按 Android `defaultsFor` 回退，
    /// 名称含 e4b 的模型温度 0.65；已保存时以保存值为准。
    func testEffectiveGenerationDefaultsForE4BAndPlainModels() throws {
        let e4b = LocalModel(id: UUID(), name: "gemma-4-E4B-it", byteCount: 16)
        XCTAssertNil(e4b.generation)
        XCTAssertEqual(e4b.effectiveGeneration.temperature, 0.65, "E4B 默认温度应为 0.65")
        XCTAssertEqual(e4b.effectiveGeneration.topP, 0.95)
        XCTAssertEqual(e4b.effectiveGeneration.topK, 40)
        XCTAssertEqual(e4b.effectiveGeneration.maxTokens, 1024)
        XCTAssertEqual(e4b.effectiveGeneration.contextTokens, 4096)
        XCTAssertEqual(e4b.effectiveGeneration.systemPrompt, LocalGenerationSettings.defaultSystemPrompt)

        let plain = LocalModel(id: UUID(), name: "SmolLM2-135M-Instruct-Q4_K_M", byteCount: 16)
        XCTAssertEqual(plain.effectiveGeneration, .defaults(for: plain.name))
        XCTAssertEqual(plain.effectiveGeneration.temperature, 0.8, "非 E4B 模型使用默认温度")

        var saved = e4b
        saved.generation = LocalGenerationSettings(temperature: 1.4, topP: 0.8, topK: 20,
                                                   maxTokens: 512, contextTokens: 2048,
                                                   systemPrompt: LocalGenerationSettings.defaultSystemPrompt)
        XCTAssertEqual(saved.effectiveGeneration.temperature, 1.4, "已保存温度优先于 E4B 默认温度")
        XCTAssertEqual(saved.effectiveGeneration.contextTokens, 2048)
    }

    /// 旧 profile 的 LocalModel 没有 generation 字段：解码为 nil，`ChatData` 仍可读取；
    /// nil generation 也回写为新旧都能读的 JSON（不写 generation 键）。
    func testLegacyLocalModelJSONWithoutGenerationDecodesNil() throws {
        let id = UUID()
        let modelJSON = """
        {"id":"\(id.uuidString)","name":"旧版模型","byteCount":128,"format":"gguf"}
        """
        let model = try JSONDecoder().decode(LocalModel.self, from: Data(modelJSON.utf8))
        XCTAssertEqual(model.id, id)
        XCTAssertEqual(model.name, "旧版模型")
        XCTAssertNil(model.generation)
        XCTAssertEqual(model.effectiveGeneration, .defaults(for: "旧版模型"))

        let profileJSON = """
        {"personas":[],"conversations":[],"connections":[],"localModels":[\(modelJSON)],"replySource":"local"}
        """
        let profile = try JSONDecoder().decode(ChatData.self, from: Data(profileJSON.utf8))
        XCTAssertEqual(profile.localModels?.count, 1)
        XCTAssertNil(profile.localModels?.first?.generation)
        XCTAssertEqual(profile.replySource, .local)

        let encoded = try XCTUnwrap(JSONSerialization.jsonObject(
            with: JSONEncoder().encode(model)) as? [String: Any])
        XCTAssertNil(encoded["generation"], "nil generation 不应写进 JSON，保证旧版本可读")
    }

    /// 本地路径的 `PromptComposer.rules` 使用模型设置里的 systemPrompt；
    /// 云端保持 Android 默认规则（换成云端回退规则），未配置模型的本地路径行为不回退。
    @MainActor
    func testLocalRulesUseModelSystemPromptAndCloudKeepsDefault() throws {
        let file = try temporaryFile()
        var tuned = LocalModel(id: UUID(), name: "SmolLM2-135M", byteCount: 16)
        tuned.generation = LocalGenerationSettings(temperature: 0.8, topP: 0.95, topK: 40,
                                                   maxTokens: 1024, contextTokens: 4096,
                                                   systemPrompt: "模型专属规则：只说一句话。")
        let plain = LocalModel(id: UUID(), name: "未配置模型", byteCount: 16)
        var tunedRole = Persona(name: "小鹿")
        tunedRole.preferredModelRef = tuned.id.uuidString
        tunedRole.preferredModelSource = .local
        var plainRole = Persona(name: "小狐")
        plainRole.preferredModelRef = plain.id.uuidString
        plainRole.preferredModelSource = .local
        let seed = ChatData(personas: [tunedRole, plainRole],
                            localModels: [tuned, plain], activeLocalModelID: tuned.id, replySource: .local)
        try JSONEncoder().encode(seed).write(to: file)
        let store = ChatStore(file: file, credentials: TestCredentials())

        let local = store.generationSystemPrompt(persona: tunedRole, identity: nil,
                                                 deepThinking: false, cloud: false)
        XCTAssertTrue(local.hasPrefix("模型专属规则：只说一句话。\n\n"),
                      "本地 rules 应使用该模型设置里的 systemPrompt：\n\(local)")
        XCTAssertTrue(local.contains("# 角色设定\n你正在扮演「小鹿」。"))

        let cloud = store.generationSystemPrompt(persona: tunedRole, identity: nil,
                                                 deepThinking: false, cloud: true)
        XCTAssertTrue(cloud.hasPrefix(PromptComposer.cloudFallbackRules + "\n\n"),
                      "云端 rules 应保持 Android 默认规则→云端回退规则：\n\(cloud)")
        XCTAssertFalse(cloud.contains("模型专属规则"), "云端不得使用本地模型设置里的系统提示词")

        let untouched = store.generationSystemPrompt(persona: plainRole, identity: nil,
                                                     deepThinking: false, cloud: false)
        XCTAssertTrue(untouched.hasPrefix(PromptComposer.androidDefaultSystemPrompt + "\n\n"),
                      "未配置 generation 的本地模型仍使用 Android 默认规则：\n\(untouched)")
    }

    /// 清空当前会话：保留会话骨架、消息清空；生成中被清空时取消并复位状态，
    /// 且作废 generationAttempt 后不会再把半段回复/错误气泡写回。
    @MainActor
    func testClearConversationKeepsSkeletonAndCancelsGeneration() async throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let connection = Connection(name: "清空测试连接", baseURL: "https://127.0.0.1:1/v1", model: "fixture")
        XCTAssertTrue(store.saveConnection(connection, key: "test"))
        let persona = Persona(name: "清空角色", greeting: "开场白")
        XCTAssertTrue(store.savePersona(persona))
        let id = try XCTUnwrap(store.createConversation(with: persona))
        store.enterConversation(id)
        XCTAssertEqual(store.visibleConversations.first?.messages.map(\.text), ["开场白"])

        // send 同步进入生成态；清空必须取消生成并复位所有生成状态。
        XCTAssertTrue(store.send("测试消息", in: id))
        XCTAssertEqual(store.generatingFor, id)
        XCTAssertTrue(store.clearConversation(id))
        XCTAssertNil(store.generatingFor, "清空应取消该会话的生成")
        XCTAssertEqual(store.visibleConversations.first?.messages.count, 0)
        XCTAssertTrue(store.quickReplies(for: id).isEmpty, "清空应丢弃该会话的快捷回复")

        // 等被取消的生成任务收尾，确认不会把半段/错误气泡重新落库。
        try await Task.sleep(for: .milliseconds(400))
        XCTAssertNil(store.generatingFor)
        XCTAssertEqual(store.visibleConversations.first?.messages.count, 0,
                       "取消后不得再落消息，实际 \(store.visibleConversations.first?.messages.map(\.text) ?? [])")

        // 持久化后重新打开：会话仍在、消息为空（保留会话骨架）。
        let reopened = ChatStore(file: file, credentials: TestCredentials())
        let conversation = try XCTUnwrap(reopened.visibleConversations.first(where: { $0.id == id }))
        XCTAssertTrue(conversation.messages.isEmpty, "清空后消息应为空，实际 \(conversation.messages.map(\.text))")
        XCTAssertEqual(reopened.visibleConversations.count, 1, "清空不应删除会话骨架")
        XCTAssertFalse(store.clearConversation(UUID()), "不存在/不可见的会话应返回 false")
    }

    /// 清空全部：只删除当前身份的会话，其它身份的会话原样保留；跨身份清空单个会话必须失败。
    @MainActor
    func testClearAllConversationsOnlyAffectsCurrentIdentity() throws {
        let directory = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: directory.appending(path: "identities.json"))
        XCTAssertTrue(identities.create(name: "第二身份", avatarSymbol: "star"))
        let secondary = try XCTUnwrap(identities.identities.last?.id)
        let store = ChatStore(identities: identities)

        let defaultPersona = Persona(name: "默认角色", greeting: "默认开场")
        XCTAssertTrue(store.savePersona(defaultPersona))
        let defaultConversation = try XCTUnwrap(store.createConversation(with: defaultPersona))

        XCTAssertTrue(identities.select(secondary))
        store.useIdentity(secondary, dataFile: identities.dataFile(for: secondary))
        let privatePersona = Persona(name: "独立角色", greeting: "独立开场")
        XCTAssertTrue(store.savePersona(privatePersona))
        let privateConversation = try XCTUnwrap(store.createConversation(with: privatePersona))
        XCTAssertEqual(store.visibleConversations.map(\.id), [privateConversation])

        // 其它身份的会话不可见、不可清空。
        XCTAssertFalse(store.clearConversation(defaultConversation), "跨身份清空应返回 false")
        XCTAssertEqual(store.visibleConversations.map(\.id), [privateConversation])

        XCTAssertTrue(store.clearAllConversations())
        XCTAssertTrue(store.visibleConversations.isEmpty)
        let reopenedPrivate = ChatStore(identities: IdentityStore(file: directory.appending(path: "identities.json")))
        XCTAssertEqual(reopenedPrivate.activeIdentityID, secondary)
        XCTAssertTrue(reopenedPrivate.visibleConversations.isEmpty, "当前身份会话应已删除")

        // 切回默认身份：默认身份的会话没有被误删。
        XCTAssertTrue(identities.select(Identity.defaultID))
        store.useIdentity(Identity.defaultID, dataFile: identities.dataFile(for: Identity.defaultID))
        XCTAssertEqual(store.visibleConversations.map(\.id), [defaultConversation],
                       "清空全部不应影响其它身份的会话")
        let reopenedDefault = ChatStore(identities: IdentityStore(file: directory.appending(path: "identities.json")))
        XCTAssertEqual(reopenedDefault.activeIdentityID, Identity.defaultID)
        XCTAssertEqual(reopenedDefault.visibleConversations.map(\.id), [defaultConversation])
    }

    /// P2-2 B7：草稿按会话保存在内存里（切会话保留、发送成功清除、不写 chat.json）。
    @MainActor
    func testDraftsAreInMemoryPerConversationAndClearedOnSend() async throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let connection = Connection(name: "草稿测试连接", baseURL: "https://127.0.0.1:1/v1",
                                    model: "fixture")
        XCTAssertTrue(store.saveConnection(connection, key: "test"))
        let first = Persona(name: "草稿角色甲")
        let second = Persona(name: "草稿角色乙")
        XCTAssertTrue(store.savePersona(first))
        XCTAssertTrue(store.savePersona(second))
        let firstID = try XCTUnwrap(store.createConversation(with: first))
        let secondID = try XCTUnwrap(store.createConversation(with: second))

        store.setDraft("第一条会话的草稿", for: firstID)
        store.setDraft("第二条会话的草稿", for: secondID)
        XCTAssertEqual(store.draft(for: firstID), "第一条会话的草稿")
        XCTAssertEqual(store.draft(for: secondID), "第二条会话的草稿", "切换会话后各自的草稿应保留")
        XCTAssertEqual(store.draft(for: UUID()), "", "未知会话没有草稿")

        store.setDraft("", for: secondID)
        XCTAssertEqual(store.draft(for: secondID), "", "setDraft 空串等价于清除")

        store.setDraft("待发送草稿", for: firstID)
        store.setDraft("另一会话草稿", for: secondID)
        XCTAssertTrue(store.send("测试消息", in: firstID))
        XCTAssertEqual(store.draft(for: firstID), "", "发送成功后应清除该会话草稿")
        XCTAssertEqual(store.draft(for: secondID), "另一会话草稿", "发送只清当前会话的草稿")

        // 等被取消/失败的生成任务收尾，避免测试结束时仍有未完成的异步任务。
        let deadline = ContinuousClock.now + .seconds(5)
        while store.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(20))
        }

        // 草稿只在内存：重新打开 store（同一 chat.json）后没有草稿。
        let reopened = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertEqual(reopened.draft(for: secondID), "", "草稿不应写入 chat.json")
    }

    /// P2-2 B7：删除 / 清空单个 / 清空全部 / 切换身份都会清除草稿。
    @MainActor
    func testDraftClearedOnDeleteClearClearAllAndIdentitySwitch() throws {
        let directory = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: directory.appending(path: "identities.json"))
        let store = ChatStore(identities: identities)
        let persona = Persona(name: "草稿生命周期角色")
        XCTAssertTrue(store.savePersona(persona))
        let deletedID = try XCTUnwrap(store.createConversation(with: persona))
        let clearedID = try XCTUnwrap(store.createConversation(with: persona))
        let remainingID = try XCTUnwrap(store.createConversation(with: persona))

        store.setDraft("待删除草稿", for: deletedID)
        XCTAssertTrue(store.deleteConversation(deletedID))
        XCTAssertEqual(store.draft(for: deletedID), "", "删除会话应清除草稿")

        store.setDraft("待清空草稿", for: clearedID)
        XCTAssertTrue(store.clearConversation(clearedID))
        XCTAssertEqual(store.draft(for: clearedID), "", "清空会话应清除草稿")

        store.setDraft("待清空全部草稿", for: remainingID)
        XCTAssertTrue(store.clearAllConversations())
        XCTAssertEqual(store.draft(for: remainingID), "", "清空全部会话应清除草稿")

        // 身份切换：草稿是内存态且属于当前身份，切换后必须全部作废。
        let conversationID = try XCTUnwrap(store.createConversation(with: persona))
        store.setDraft("切身份前的草稿", for: conversationID)
        XCTAssertTrue(identities.create(name: "第二身份", avatarSymbol: "star"))
        let secondary = try XCTUnwrap(identities.identities.last?.id)
        XCTAssertTrue(identities.select(secondary))
        store.useIdentity(secondary, dataFile: identities.dataFile(for: secondary))
        XCTAssertEqual(store.draft(for: conversationID), "", "切换身份应清空草稿")
    }

    /// P2-2 B11：点「停止」后进入 isStopping，生成收尾（finish）时复位；空闲 stop 不应进入停止中。
    @MainActor
    func testStopMarksStoppingAndResetsAfterGenerationFinishes() async throws {
        let store = ChatStore(file: try temporaryFile(), credentials: TestCredentials())
        let connection = Connection(name: "停止测试连接", baseURL: "https://127.0.0.1:1/v1",
                                    model: "fixture")
        XCTAssertTrue(store.saveConnection(connection, key: "test"))
        let persona = Persona(name: "停止测试角色")
        XCTAssertTrue(store.savePersona(persona))
        let id = try XCTUnwrap(store.createConversation(with: persona))

        XCTAssertFalse(store.isStopping, "初始不应处于停止中")
        XCTAssertTrue(store.send("测试停止", in: id))
        XCTAssertEqual(store.generatingFor, id)
        store.stop()
        XCTAssertTrue(store.isStopping, "点击停止后、生成收尾前 isStopping 应为 true")

        let deadline = ContinuousClock.now + .seconds(5)
        while store.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertNil(store.generatingFor)
        XCTAssertFalse(store.isStopping, "生成收尾后应复位 isStopping")
        store.stop()
        XCTAssertFalse(store.isStopping, "空闲时 stop 不应进入停止中")
    }

    // MARK: - P2-3 数据/协议细节（E9/E8/E11/E4/D9/C3/D1）

    /// D1：默认 Luma 无开场白；createConversation 只建空会话；进入空会话注入一次；
    /// 重复进入 / 清空后再次进入不重复；删除会话后新会话可再次注入；角色删除后不再注入。
    @MainActor
    func testGreetingInjectedOnEntryOnceAndDefaultLumaHasNoGreeting() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertTrue(Persona.assistant.greeting.isEmpty,
                      "默认 Luma 不应自动开场（对齐 Android Role.greeting = \"\"）")

        // 默认 Luma：进入空会话也不会产生开场白（保留 P2-2 欢迎页）。
        let lumaID = try XCTUnwrap(store.createConversation(with: .assistant))
        store.enterConversation(lumaID)
        XCTAssertTrue(store.visibleConversations.first { $0.id == lumaID }?.messages.isEmpty == true,
                      "默认 Luma 会话进入后仍应为空（显示欢迎页）")

        let role = Persona(name: "开场角色", greeting: "你好呀")
        XCTAssertTrue(store.savePersona(role))
        let id = try XCTUnwrap(store.createConversation(with: role))
        XCTAssertTrue(store.visibleConversations.first { $0.id == id }?.messages.isEmpty == true,
                      "createConversation 不再插入开场白")
        store.enterConversation(id)
        XCTAssertEqual(store.visibleConversations.first { $0.id == id }?.messages.map(\.text), ["你好呀"],
                       "进入空会话应注入一次开场白")
        store.enterConversation(id)
        XCTAssertEqual(store.visibleConversations.first { $0.id == id }?.messages.count, 1,
                       "重复进入不得重复注入")

        // 清空后再次进入不重复（对齐 Android greetedConversations 的进程内语义）。
        XCTAssertTrue(store.clearConversation(id))
        store.enterConversation(id)
        XCTAssertTrue(store.visibleConversations.first { $0.id == id }?.messages.isEmpty == true,
                      "清空后再次进入不得重复开场")

        // 删除会话后，新会话可再次注入（greeted 集合已在 deleteConversation 清理）。
        let firstID = try XCTUnwrap(store.createConversation(with: role))
        store.enterConversation(firstID)
        XCTAssertEqual(store.visibleConversations.first { $0.id == firstID }?.messages.count, 1)
        XCTAssertTrue(store.deleteConversation(firstID))
        let secondID = try XCTUnwrap(store.createConversation(with: role))
        store.enterConversation(secondID)
        XCTAssertEqual(store.visibleConversations.first { $0.id == secondID }?.messages.map(\.text), ["你好呀"],
                       "删除会话后新会话应可再次注入开场白")

        // 角色删除后进入其空会话不再注入（与 D9 联动）。
        let deletedRole = Persona(name: "待删除角色", greeting: "删除后不应开场")
        XCTAssertTrue(store.savePersona(deletedRole))
        let deletedID = try XCTUnwrap(store.createConversation(with: deletedRole))
        XCTAssertTrue(store.deletePersona(deletedRole.id))
        XCTAssertTrue(store.clearConversation(deletedID))
        store.enterConversation(deletedID)
        XCTAssertTrue(store.visibleConversations.first { $0.id == deletedID }?.messages.isEmpty == true,
                      "已删除角色的会话不得注入开场白")
    }

    /// D9：删除角色后会话保留、personaIsDeleted 为 true、persona(for:) 回退 Luma 且不算删除。
    @MainActor
    func testDeletedPersonaConversationStaysVisibleAndFlagged() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let role = Persona(name: "待删除角色")
        XCTAssertTrue(store.savePersona(role))
        let id = try XCTUnwrap(store.createConversation(with: role))
        let conversation = try XCTUnwrap(store.visibleConversations.first { $0.id == id })
        XCTAssertFalse(store.personaIsDeleted(for: conversation))

        XCTAssertTrue(store.deletePersona(role.id))
        let reopened = ChatStore(file: file, credentials: TestCredentials())
        let kept = try XCTUnwrap(reopened.visibleConversations.first { $0.id == id })
        XCTAssertTrue(reopened.personaIsDeleted(for: kept), "删除角色后会话应标记「角色已删除」")
        XCTAssertEqual(reopened.persona(for: kept), .assistant, "persona(for:) 保持回退 Luma")
        XCTAssertEqual(kept.messages, conversation.messages, "聊天记录不得随角色删除")
        XCTAssertFalse(reopened.personaIsDeleted(for: Conversation(personaID: Persona.assistant.id)),
                       "内置 Luma 回退不算删除")
    }

    /// E8：mock 验收服务不能用于正常聊天（send 失败、无 user 消息、不进入自动朋友圈）。
    @MainActor
    func testMockTestServiceConnectionIsRefusedForChatAndAutoMoments() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let connection = Connection(name: "QA mock 验收服务",
                                    baseURL: "https://127.0.0.1:8099/v1", model: "mock-chat")
        XCTAssertTrue(connection.endpoint != nil)
        XCTAssertTrue(connection.isTestService)
        XCTAssertTrue(store.saveConnection(connection, key: "test"))
        store.setMembershipLevel(.pro)
        store.setAutoMoments(true)
        XCTAssertFalse(store.canAutoGenerateMoments, "mock 服务不应参与自动朋友圈")

        let id = try XCTUnwrap(store.createConversation(with: .assistant))
        XCTAssertFalse(store.send("你好", in: id))
        XCTAssertTrue(store.error?.contains("模拟服务") == true,
                      "实际错误：\(store.error ?? "nil")")
        XCTAssertTrue(store.visibleConversations.first { $0.id == id }?.messages.isEmpty == true,
                      "拒绝必须发生在写入 user 消息之前")
        XCTAssertEqual(store.recoveryAction?.conversationID, id, "云端失败仍提供改用本地恢复动作")
    }

    /// E9：实际发送给云端的历史已过滤空白/半段/错误/localOnly，并保留本轮最新 user。
    @MainActor
    func testCloudGenerationUsesFilteredHistoryKeepingLatestUser() async throws {
        let file = try temporaryFile()
        let role = Persona(name: "过滤角色")
        let opening = ChatMessage(role: .assistant, text: "开场白",
                                  createdAt: Date(timeIntervalSince1970: 1_700_000_000))
        var incomplete = ChatMessage(role: .assistant, text: "半段回复")
        incomplete.isComplete = false
        var failed = ChatMessage(role: .assistant, text: "错误气泡")
        failed.isError = true
        let conversation = Conversation(personaID: role.id, messages: [
            opening,
            ChatMessage(role: .user, text: "第一问"),
            incomplete,
            failed,
            ChatMessage(role: .user, text: "本机语音", localOnly: true),
            ChatMessage(role: .user, text: "   "),
            ChatMessage(role: .user, text: "最新问题")
        ])
        var connection = Connection(name: "过滤连接", baseURL: "https://127.0.0.1:1/v1", model: "fixture")
        connection.preset = .custom
        let seed = ChatData(personas: [.assistant, role], conversations: [conversation],
                            connections: [connection], activeConnectionID: connection.id,
                            replySource: .cloud)
        try JSONEncoder().encode(seed).write(to: file)
        let store = ChatStore(file: file, credentials: TestCredentials())

        XCTAssertTrue(store.send("本轮问题", in: conversation.id))
        let generated = try XCTUnwrap(store.lastGeneratedMessages)
        XCTAssertEqual(generated.map(\.text), ["开场白", "第一问", "最新问题", "本轮问题"],
                       "历史应过滤空白/半段/错误/localOnly，并保留最新 user")
        XCTAssertFalse(generated.contains { $0.text == "半段回复" || $0.text == "错误气泡" },
                       "半段与错误气泡不得进入请求历史")
        XCTAssertEqual(generated.last?.role, .user)

        store.stop()
        let deadline = ContinuousClock.now + .seconds(5)
        while store.generatingFor != nil && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertNil(store.generatingFor)
    }

    /// E4：新建连接的表单初值使用 Android 默认 0.8 / 0.95 / 1024；已保存参数不被覆盖。
    @MainActor
    func testNewConnectionDefaultsMatchAndroidGenerationParameters() throws {
        let blank = Connection()
        XCTAssertNil(blank.temperature)
        let initial = ConnectionEditor.initialParameters(for: blank)
        XCTAssertEqual(initial.temperature, 0.8)
        XCTAssertEqual(initial.topP, 0.95)
        XCTAssertEqual(initial.maxTokens, 1024)

        var tuned = Connection()
        tuned.temperature = 1.1
        tuned.maxTokens = 512
        tuned.topP = 0.5
        XCTAssertEqual(ConnectionEditor.initialParameters(for: tuned),
                       GenerationParameters(temperature: 1.1, maxTokens: 512, topP: 0.5),
                       "已保存参数的连接沿用自身值")

        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        var connection = Connection(name: "默认参数连接",
                                    baseURL: "https://api.example.com/v1", model: "fixture")
        connection.preset = .custom
        connection.apply(initial)
        XCTAssertTrue(store.saveConnection(connection, key: "test"))
        let saved = try XCTUnwrap(store.visibleConnections.first)
        XCTAssertEqual(saved.temperature, 0.8)
        XCTAssertEqual(saved.topP, 0.95)
        XCTAssertEqual(saved.maxTokens, 1024)
    }

    /// 在共享 AttachmentStore 写入一张 1x1 PNG fixture；角色照片清理逻辑固定使用 `.shared`。
    @MainActor
    private func saveSharedAvatarFixture() async throws -> ImageAttachment {
        let png = try XCTUnwrap(Data(base64Encoded:
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAACklEQVR4nGNgAAAAAgABSK+kcQAAAABJRU5ErkJggg=="
        ))
        return try await AttachmentStore.shared.save(imageData: png, suggestedName: "persona-avatar.jpg")
    }

    // MARK: - 应用内语言切换（纯逻辑：不依赖网络、模型权重或系统语言）

    @MainActor
    func testInAppLanguageSelectionPersistsAcrossRelaunch() throws {
        let suiteName = "LumaLocalLanguageTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defaults.removePersistentDomain(forName: suiteName)
        addTeardownBlock { defaults.removePersistentDomain(forName: suiteName) }

        // 全新安装：默认跟随系统；QA 模拟器（zh-Hans）解析为中文。
        let first = AppLanguageStore(defaults: defaults, preferredLanguages: ["zh-Hans-JP", "ja-JP"])
        XCTAssertEqual(first.selection, .system)
        XCTAssertEqual(first.resolved, .zh)
        XCTAssertEqual(first.t("对话"), "对话")

        // 切换英文即时生效，无需重启、无需改系统语言。
        first.set(.en)
        XCTAssertEqual(first.selection, .en)
        XCTAssertEqual(first.resolved, .en)
        XCTAssertEqual(first.t("对话"), "Chats")
        XCTAssertEqual(first.t("朋友圈"), "Moments")
        XCTAssertEqual(defaults.string(forKey: L10n.storageKey), "en")

        // 模拟重启：新实例从 UserDefaults 读回选择。
        let second = AppLanguageStore(defaults: defaults, preferredLanguages: ["zh-Hans-JP", "ja-JP"])
        XCTAssertEqual(second.selection, .en)
        XCTAssertEqual(second.t("本地模型"), "Local Models")

        // 切回中文同样即时生效并持久化。
        second.set(.zh)
        XCTAssertEqual(second.t("对话"), "对话")
        let third = AppLanguageStore(defaults: defaults, preferredLanguages: ["zh-Hans-JP", "ja-JP"])
        XCTAssertEqual(third.selection, .zh)
    }

    @MainActor
    func testInAppLanguageExplicitChoiceIgnoresSystemLocale() throws {
        let suiteName = "LumaLocalLanguageTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        addTeardownBlock { defaults.removePersistentDomain(forName: suiteName) }

        let englishSystem = AppLanguageStore(defaults: defaults, preferredLanguages: ["en-US"])
        englishSystem.set(.zh)
        XCTAssertEqual(englishSystem.t("对话"), "对话", "英文系统下选中文仍显示中文")

        let chineseSystem = AppLanguageStore(defaults: defaults, preferredLanguages: ["zh-Hans-CN"])
        chineseSystem.set(.en)
        XCTAssertEqual(chineseSystem.t("对话"), "Chats", "中文系统下选英文仍显示英文")
    }

    @MainActor
    func testInAppLanguageSystemModeFollowsDeviceAndUnknownValueFallsBack() throws {
        let suiteName = "LumaLocalLanguageTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        addTeardownBlock { defaults.removePersistentDomain(forName: suiteName) }

        let english = AppLanguageStore(defaults: defaults, preferredLanguages: ["en-US"])
        XCTAssertEqual(english.selection, .system)
        XCTAssertEqual(english.resolved, .en)
        let chinese = AppLanguageStore(defaults: defaults, preferredLanguages: ["ja-JP"])
        XCTAssertEqual(chinese.resolved, .zh)

        defaults.set("not-a-language", forKey: L10n.storageKey)
        let corrupted = AppLanguageStore(defaults: defaults, preferredLanguages: ["zh-Hans-CN"])
        XCTAssertEqual(corrupted.selection, .system, "非法持久化值回落跟随系统")
        XCTAssertEqual(corrupted.t("新对话"), "新对话")
    }

    @MainActor
    func testManualMemoryCRUDPersistsAndValidatesOwnership() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let identity = try XCTUnwrap(store.activeIdentityID)
        var role = Persona()
        role.name = "小鹿"
        XCTAssertTrue(store.savePersona(role))
        let world = StoryWorld(id: UUID(), title: "世界 A", personaIDs: [role.id])
        let emptyWorld = StoryWorld(id: UUID(), title: "世界 B", personaIDs: [])
        XCTAssertTrue(store.saveWorld(world, identityID: identity, editing: false))
        XCTAssertTrue(store.saveWorld(emptyWorld, identityID: identity, editing: false))

        let general = MemoryEntry(identityID: identity, text: "  喜欢茶  ")
        XCTAssertTrue(store.saveMemory(general, identityID: identity, editing: false))
        XCTAssertEqual(store.memories.map(\.text), ["喜欢茶"], "写入时去首尾空白")

        XCTAssertFalse(store.saveMemory(MemoryEntry(identityID: identity, text: "喜欢茶"),
                                        identityID: identity, editing: false), "同作用域重复应拒绝")
        XCTAssertFalse(store.saveMemory(MemoryEntry(identityID: UUID(), text: "别的身份"),
                                        identityID: identity, editing: false), "跨身份应拒绝")
        XCTAssertFalse(store.saveMemory(MemoryEntry(identityID: identity, personaID: UUID(), text: "x"),
                                        identityID: identity, editing: false), "未知角色应拒绝")
        XCTAssertFalse(store.saveMemory(MemoryEntry(identityID: identity, worldID: UUID(), text: "x"),
                                        identityID: identity, editing: false), "未知世界观应拒绝")
        XCTAssertFalse(store.saveMemory(MemoryEntry(identityID: identity, personaID: role.id,
                                                    worldID: emptyWorld.id, text: "x"),
                                        identityID: identity, editing: false), "角色不在世界观内应拒绝")

        let bound = MemoryEntry(identityID: identity, personaID: role.id, worldID: world.id, text: "只给 A")
        XCTAssertTrue(store.saveMemory(bound, identityID: identity, editing: false))
        let reopened = ChatStore(file: file)
        XCTAssertEqual(Set(reopened.memories.map(\.text)), ["喜欢茶", "只给 A"], "重启后仍在")
        var edited = bound
        edited.text = "只给 A（改）"
        XCTAssertTrue(reopened.saveMemory(edited, identityID: identity, editing: true))
        XCTAssertTrue(reopened.memories.contains { $0.text == "只给 A（改）" }, "编辑生效")
        XCTAssertTrue(reopened.removeMemory(general.id, identityID: identity))
        XCTAssertEqual(reopened.memories.count, 1, "删除生效")
        XCTAssertFalse(reopened.removeMemory(general.id, identityID: identity), "重复删除不误删")
    }

    @MainActor
    func testRoleMemoriesFollowWorldChangesAcrossReload() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file)
        let identity = try XCTUnwrap(store.activeIdentityID)
        var role = Persona()
        role.name = "甲"
        XCTAssertTrue(store.savePersona(role))

        let original = StoryWorld(id: UUID(), title: "世界 A", personaIDs: [role.id])
        let destination = StoryWorld(id: UUID(), title: "世界 B", personaIDs: [role.id])
        XCTAssertTrue(store.saveWorld(original, identityID: identity, editing: false))
        let manual = MemoryEntry(identityID: identity, personaID: role.id, worldID: original.id, text: "角色记忆")
        let automatic = MemoryEntry(identityID: identity, personaID: role.id, worldID: original.id,
                                    text: "自动记忆", source: .autoSummary)
        let worldOnly = MemoryEntry(identityID: identity, worldID: original.id, text: "世界记忆")
        for entry in [manual, automatic, worldOnly] {
            XCTAssertTrue(store.saveMemory(entry, identityID: identity, editing: false))
        }
        let saved = Dictionary(uniqueKeysWithValues: store.memories.map { ($0.id, $0) })
        XCTAssertTrue(store.saveWorld(destination, identityID: identity, editing: false))

        let reopened = ChatStore(file: file)
        // Moving a role to a new world must NOT silently rebind its old world-scoped
        // memories; they stay scoped to the original world and are excluded from the
        // destination world's prompt.
        XCTAssertEqual(Dictionary(uniqueKeysWithValues: reopened.memories.map { ($0.id, $0) }), saved)
        let prompt = reopened.generationSystemPrompt(persona: role, identity: nil,
                                                      deepThinking: false, cloud: false)
        XCTAssertFalse(prompt.contains(manual.text))
        XCTAssertFalse(prompt.contains(automatic.text))
        XCTAssertFalse(prompt.contains(worldOnly.text))

        // Removing the destination world also leaves archived memories anchored to
        // their original world instead of widening them to global scope.
        XCTAssertTrue(reopened.removeWorld(destination.id, identityID: identity))
        XCTAssertEqual(Dictionary(uniqueKeysWithValues: ChatStore(file: file).memories.map { ($0.id, $0) }), saved)
    }

    @MainActor
    func testCompatibleGatewayReasoningSeparatesFromAnswer() async throws {
        let file = try temporaryFile()
        let scenario = MemorySummaryFixture(replies: ["<think>标签内容</think>这是干净正文。"],
                                            reasoning: "未经确认的字段")
        let (store, id, _) = try memorySummaryStore(file, scenario: scenario)
        XCTAssertTrue(store.send("请深度思考", attachments: [], in: id, deepThinking: true))
        try await waitForMemoryScenario { store.generatingFor == nil }
        let reopened = ChatStore(file: file)
        let persisted = try XCTUnwrap(reopened.visibleConversations.first?.messages.last)
        XCTAssertEqual(persisted.text, "这是干净正文。")
        XCTAssertEqual(persisted.thinkingProvider, .apiReasoning)
        XCTAssertTrue(persisted.thinking?.contains("标签内容") == true)
        XCTAssertTrue(persisted.thinking?.contains("未经确认的字段") == true)
    }

    @MainActor
    func testOfficialThinkingPersistsWithSourceAndRespectsPreference() async throws {
        let suite = "thinking-test-" + UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let file = try temporaryFile()
        let scenario = MemorySummaryFixture(replies: ["这是正文。", "第二次正文。"], reasoning: "公开的思考内容")
        let (store, id, _) = try memorySummaryStore(file, scenario: scenario, deepSeek: true, preferences: defaults)
        XCTAssertTrue(store.showProviderThinking)
        XCTAssertTrue(store.send("首次请求", attachments: [], in: id, deepThinking: true))
        try await waitForMemoryScenario { store.generatingFor == nil }
        let reopened = ChatStore(file: file, preferences: defaults)
        let reply = try XCTUnwrap(reopened.visibleConversations.first?.messages.last)
        XCTAssertEqual(reply.text, "这是正文。")
        XCTAssertEqual(reply.thinking, "公开的思考内容")
        XCTAssertEqual(reply.thinkingProvider, .deepSeek)

        store.showProviderThinking = false
        store.showGenerationActivity = false
        XCTAssertTrue(store.send("再次请求", attachments: [], in: id, deepThinking: true))
        try await waitForMemoryScenario { store.generatingFor == nil }
        let finalStore = ChatStore(file: file, preferences: defaults)
        XCTAssertFalse(finalStore.showProviderThinking)
        XCTAssertFalse(finalStore.showGenerationActivity)
        let latest = try XCTUnwrap(finalStore.visibleConversations.first?.messages.last)
        XCTAssertEqual(latest.text, "第二次正文。")
        XCTAssertNil(latest.thinking)
        XCTAssertNil(latest.thinkingProvider)
    }

    @MainActor
    func testVoiceCallLiveTranscriptIsBoundedAndFollowsCallLifecycle() async throws {
        let conversation = UUID()
        let call = UUID()
        let attributes = VoiceCallLiveAttributes(
            call: call, conversation: conversation, personaName: "黄天昊", chinese: true
        )
        XCTAssertEqual(attributes.url, URL(string: "genn-ai://chat/\(conversation.uuidString)"))
        let longUtterance = String(repeating: "今天想聊一聊。", count: 100)
        let excerpt = VoiceCallLiveAttributes.excerpt(longUtterance)
        XCTAssertEqual(excerpt.count, 220)
        let state = VoiceCallLiveAttributes.ContentState(
            phase: .responding, lastUserUtterance: excerpt, lastAssistantReply: "收到"
        )
        XCTAssertLessThan(try JSONEncoder().encode(state).count, 4_096)
        XCTAssertEqual(VoiceCallLivePhase.listening.title(chinese: true), "正在聆听")

        try XCTSkipUnless(ActivityAuthorizationInfo().areActivitiesEnabled &&
                          UIApplication.shared.applicationState == .active,
                          "The Live Activity lifecycle requires foreground system authorization.")
        let center = VoiceCallLiveActivityCenter.shared
        center.begin(call: call, conversation: conversation, personaName: "黄天昊", chinese: true)
        defer { center.end(call: call) }
        let activity = try XCTUnwrap(Activity<VoiceCallLiveAttributes>.activities.first {
            $0.attributes.call == call
        })
        XCTAssertEqual(activity.content.state.phase, .connecting)
        center.update(call: call, phase: .responding, userUtterance: longUtterance)
        try await waitForMemoryScenario {
            activity.content.state.phase == .responding &&
                activity.content.state.lastUserUtterance == excerpt
        }
        center.update(call: call, phase: .speaking, assistantReply: "角色已回答")
        try await waitForMemoryScenario {
            activity.content.state.phase == .speaking &&
                activity.content.state.lastAssistantReply == "角色已回答"
        }
        center.end(call: call)
        try await waitForMemoryScenario {
            activity.activityState == .ended || activity.activityState == .dismissed
        }
    }

    @MainActor
    func testGenerationActivityLifecycleAndChatLink() async throws {
        let attempt = UUID()
        let conversation = UUID()
        let coordinator = ChatGenerationActivity()
        let attributes = ChatGenerationAttributes(attempt: attempt, conversation: conversation, chinese: true)
        let url = try XCTUnwrap(attributes.url)
        XCTAssertEqual(ChatGenerationAttributes.conversationID(from: url), conversation)
        XCTAssertNil(ChatGenerationAttributes.conversationID(from: url.appending(component: "unexpected")))
        try XCTSkipUnless(ActivityAuthorizationInfo().areActivitiesEnabled && UIApplication.shared.applicationState == .active,
                          "Live Activities require an active host and system authorization")

        coordinator.begin(attempt: attempt, conversation: conversation, phase: .generating,
                          chinese: true, visible: true) { XCTFail("Background lease expired during foreground test") }
        defer { coordinator.end(attempt, phase: .stopped) }
        let activity = try XCTUnwrap(Activity<ChatGenerationAttributes>.activities.first { $0.attributes.attempt == attempt })
        XCTAssertEqual(activity.content.state.phase, .generating)
        coordinator.setPhase(.writing, attempt: attempt)
        try await waitForMemoryScenario { activity.content.state.phase == .writing }
        coordinator.setProgress(generatedCharacters: 96, attempt: attempt)
        try await waitForMemoryScenario { activity.content.state.generatedCharacters == 96 }
        coordinator.end(attempt, phase: .stopped)
        try await waitForMemoryScenario { activity.activityState == .ended || activity.activityState == .dismissed }
    }

    @MainActor
    func testManualMemoryIsolatedAcrossIdentitiesAndScopedInjection() throws {
        let fileA = try temporaryFile()
        let store = ChatStore(file: fileA)
        let identityA = try XCTUnwrap(store.activeIdentityID)
        var roleA = Persona(); roleA.name = "甲"
        var roleB = Persona(); roleB.name = "乙"
        XCTAssertTrue(store.savePersona(roleA))
        XCTAssertTrue(store.savePersona(roleB))
        let worldA = StoryWorld(id: UUID(), title: "世界甲", personaIDs: [roleA.id])
        let worldB = StoryWorld(id: UUID(), title: "世界乙", personaIDs: [roleB.id])
        XCTAssertTrue(store.saveWorld(worldA, identityID: identityA, editing: false))
        XCTAssertTrue(store.saveWorld(worldB, identityID: identityA, editing: false))
        for entry in [
            MemoryEntry(identityID: identityA, text: "A 通用"),
            MemoryEntry(identityID: identityA, personaID: roleA.id, text: "A 角色甲"),
            MemoryEntry(identityID: identityA, worldID: worldA.id, text: "A 世界甲"),
            MemoryEntry(identityID: identityA, worldID: worldB.id, text: "A 世界乙")
        ] {
            XCTAssertTrue(store.saveMemory(entry, identityID: identityA, editing: false))
        }

        let promptA = store.generationSystemPrompt(persona: roleA, identity: nil,
                                                   deepThinking: false, cloud: false)
        XCTAssertTrue(promptA.contains("A 通用"))
        XCTAssertTrue(promptA.contains("A 角色甲"))
        XCTAssertTrue(promptA.contains("A 世界甲"))
        XCTAssertFalse(promptA.contains("A 世界乙"), "另一个世界观的记忆不得进入本次请求")

        let identityB = UUID()
        let fileB = try temporaryFile()
        store.useIdentity(identityB, dataFile: fileB)
        XCTAssertEqual(store.activeIdentityID, identityB)
        XCTAssertTrue(store.memories.isEmpty, "切换身份后旧档完全不可见")
        let promptB = store.generationSystemPrompt(persona: roleA, identity: nil,
                                                   deepThinking: false, cloud: false)
        XCTAssertFalse(promptB.contains("A 通用"))
        XCTAssertFalse(promptB.contains("A 角色甲"))

        XCTAssertTrue(store.saveMemory(MemoryEntry(identityID: identityB, text: "B 通用"),
                                       identityID: identityB, editing: false))
        let promptB2 = store.generationSystemPrompt(persona: roleA, identity: nil,
                                                    deepThinking: false, cloud: false)
        XCTAssertTrue(promptB2.contains("B 通用"))
        XCTAssertFalse(promptB2.contains("A 通用"), "新身份请求不得混入旧身份记忆")

        store.useIdentity(identityA, dataFile: fileA)
        XCTAssertEqual(store.memories.count, 4, "切回原身份后原记忆完整")
        XCTAssertFalse(store.memories.contains { $0.text == "B 通用" }, "新身份记忆不串回原身份")
    }

    @MainActor
    func testAutoMemorySummarizesSuccessfulTurnAndPersistsScopedEntry() async throws {
        let file = try temporaryFile()
        let scenario = MemorySummaryFixture(replies: ["已收到。", "[标题] 旧港\n[记忆] 安清在旧港图书馆工作。", "下次见。"])
        let (store, conversationID, role) = try memorySummaryStore(file, scenario: scenario)
        let identityID = Identity.defaultID
        let world = StoryWorld(title: "旧港", summary: "一座海港城市", personaIDs: [role.id])
        XCTAssertTrue(store.saveWorld(world, identityID: identityID, editing: false))
        let settings = MemorySummarySettings(enabled: true, threshold: .short, allowCloud: true)
        XCTAssertTrue(store.setMemorySummarySettings(settings, identityID: identityID))
        XCTAssertTrue(store.send(String(repeating: "安清在旧港图书馆工作。", count: 12), in: conversationID))
        try await waitForMemoryScenario { !store.memories.isEmpty }
        XCTAssertEqual(scenario.requestCount, 2)

        let reopened = ChatStore(file: file)
        let entry = try XCTUnwrap(reopened.memories.first)
        let messages = try XCTUnwrap(reopened.visibleConversations.first?.messages)
        XCTAssertEqual(messages.count, 4)
        XCTAssertEqual(entry.sourceMessageID, messages[2].id)
        XCTAssertEqual(entry.source, .autoSummary)
        XCTAssertEqual(entry.title, "旧港")
        XCTAssertEqual(entry.text, "安清在旧港图书馆工作。")
        XCTAssertEqual(entry.identityID, identityID)
        XCTAssertEqual(entry.personaID, role.id)
        XCTAssertEqual(entry.worldID, world.id)
        XCTAssertEqual(reopened.memorySummarySettings, settings)

        XCTAssertTrue(store.send(String(repeating: "安清仍在同一家图书馆。", count: 12), in: conversationID))
        try await waitForMemoryScenario { store.generatingFor == nil }
        XCTAssertEqual(scenario.requestCount, 3, "同一会话在冷却期内只发出主回复请求")
        XCTAssertEqual(store.memories.count, 1)
    }

    @MainActor
    func testAutoMemoryCloudOptInAndRevocationBeforeMainReply() async throws {
        let scenario = MemorySummaryFixture(replies: ["回复一。", "回复二。"])
        let (store, id, _) = try memorySummaryStore(temporaryFile(), scenario: scenario)
        let text = String(repeating: "这是达到阈值的测试内容。", count: 12)
        var settings = MemorySummarySettings(enabled: true, threshold: .short)
        XCTAssertTrue(store.setMemorySummarySettings(settings, identityID: Identity.defaultID))
        XCTAssertTrue(store.send(text, in: id))
        try await waitForMemoryScenario { store.generatingFor == nil }
        XCTAssertEqual(scenario.requestCount, 1)
        XCTAssertTrue(store.memories.isEmpty)

        settings.allowCloud = true
        XCTAssertTrue(store.setMemorySummarySettings(settings, identityID: Identity.defaultID))
        XCTAssertTrue(store.send(text, in: id))
        settings.allowCloud = false
        XCTAssertTrue(store.setMemorySummarySettings(settings, identityID: Identity.defaultID))
        try await waitForMemoryScenario { store.generatingFor == nil }
        XCTAssertEqual(scenario.requestCount, 2)
        XCTAssertTrue(store.memories.isEmpty)
    }

    @MainActor
    func testAutoMemorySkipsFailedReplyAndDoesNotWriteAfterIdentitySwitch() async throws {
        let file = try temporaryFile()
        let scenario = MemorySummaryFixture(replies: [nil, "回复。"])
        let (store, id, _) = try memorySummaryStore(file, scenario: scenario)
        let settings = MemorySummarySettings(enabled: true, threshold: .short, allowCloud: true)
        XCTAssertTrue(store.setMemorySummarySettings(settings, identityID: Identity.defaultID))
        let long = String(repeating: "没有成功回复就不该保存这段。", count: 12)
        XCTAssertTrue(store.send(long, in: id))
        try await waitForMemoryScenario { store.generatingFor == nil }
        XCTAssertTrue(store.visibleConversations.first?.messages.last?.failed == true)
        XCTAssertEqual(scenario.requestCount, 1)
        XCTAssertTrue(store.memories.isEmpty)

        XCTAssertTrue(store.send(long, in: id))
        store.useIdentity(UUID(), dataFile: try temporaryFile())
        XCTAssertEqual(store.memorySummarySettings, MemorySummarySettings())
        XCTAssertTrue(store.memories.isEmpty)
        XCTAssertTrue(ChatStore(file: file).memories.isEmpty)
    }

    @MainActor
    func testAutoMemoryFromLocalVoiceIsExcludedFromCloudPrompts() throws {
        let store = ChatStore(file: try temporaryFile())
        let entry = MemoryEntry(identityID: Identity.defaultID, personaID: Persona.assistant.id,
                                text: "本机私密语音", source: .autoSummary, localOnly: true)
        XCTAssertTrue(store.saveMemory(entry, identityID: Identity.defaultID, editing: false))
        XCTAssertTrue(store.generationSystemPrompt(persona: .assistant, identity: nil,
                                                   deepThinking: false, cloud: false).contains(entry.text))
        XCTAssertFalse(store.generationSystemPrompt(persona: .assistant, identity: nil,
                                                    deepThinking: false, cloud: true).contains(entry.text))
    }

    @MainActor
    func testAutoMemoryDoesNotStartAfterUserStops() async throws {
        let scenario = MemorySummaryFixture(replies: ["回复。", "[记忆] 不应保存。"])
        let (store, id, _) = try memorySummaryStore(temporaryFile(), scenario: scenario)
        XCTAssertTrue(store.setMemorySummarySettings(
            MemorySummarySettings(enabled: true, threshold: .short, allowCloud: true),
            identityID: Identity.defaultID
        ))
        XCTAssertTrue(store.send(String(repeating: "这是用于测试停止的长消息。", count: 12), in: id))
        store.stop()
        try await waitForMemoryScenario { store.generatingFor == nil }
        XCTAssertLessThanOrEqual(scenario.requestCount, 1)
        XCTAssertTrue(store.memories.isEmpty)
    }

    @MainActor
    private func memorySummaryStore(_ file: URL, scenario: MemorySummaryFixture,
                                    deepSeek: Bool = false, preferences: UserDefaults = .standard) throws
        -> (ChatStore, Conversation.ID, Persona) {
        let host = deepSeek ? "api.deepseek.com" : "memory-\(UUID().uuidString.lowercased()).example"
        MemorySummaryURLProtocol.register(scenario, for: host)
        addTeardownBlock { MemorySummaryURLProtocol.unregister(host) }
        let cloud = CloudChat(makeSessionConfiguration: {
            let configuration = URLSessionConfiguration.ephemeral
            configuration.protocolClasses = [MemorySummaryURLProtocol.self]
            return configuration
        })
        let role = Persona.assistant
        let previous = [ChatMessage(role: .user, text: "你好"), ChatMessage(role: .assistant, text: "你好。")]
        let conversation = Conversation(personaID: role.id, messages: previous, identityID: Identity.defaultID)
        try JSONEncoder().encode(ChatData(conversations: [conversation])).write(to: file)
        let store = ChatStore(file: file, credentials: TestCredentials(), cloudChat: cloud, preferences: preferences)
        XCTAssertTrue(store.saveConnection(Connection(baseURL: "https://\(host)/v1", model: deepSeek ? "deepseek-reasoner" : "fixture"),
                                           key: "fixture-key"))
        store.selectReplySource(.cloud)
        return (store, conversation.id, role)
    }

    @MainActor
    private func waitForMemoryScenario(_ predicate: () -> Bool) async throws {
        let deadline = ContinuousClock.now + .seconds(10)
        while !predicate(), ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(20))
        }
        XCTAssertTrue(predicate(), "本轮处理应在超时前结束")
    }

    @MainActor
    func testRoleLikePersistsAndRoundTripsWithoutChangingUserReaction() async throws {
        let file = try temporaryFile()
        let momentsFile = file.deletingLastPathComponent().appending(path: "moments.json")
        let moments = MomentsStore(file: momentsFile)
        let chat = ChatStore(file: file)
        let identity = Identity.default
        let role = Persona.assistant
        XCTAssertTrue(moments.publish(text: "测试动态", authorPersonaID: nil, identityID: identity.id))
        let post = try XCTUnwrap(moments.visible(for: identity.id).first)
        XCTAssertFalse(moments.setRoleLike(true, roleID: UUID(), on: post.id, identityID: identity.id, using: chat))
        XCTAssertFalse(moments.setRoleLike(true, roleID: role.id, on: post.id, identityID: UUID(), using: chat))
        XCTAssertTrue(moments.setRoleLike(true, roleID: role.id, on: post.id, identityID: identity.id, using: chat))
        XCTAssertTrue(moments.setRoleLike(true, roleID: role.id, on: post.id, identityID: identity.id, using: chat))
        XCTAssertFalse(moments.moments[0].liked)
        XCTAssertEqual(moments.moments[0].likeCount, 1)
        moments.like(post.id, identityID: identity.id)
        let reopened = MomentsStore(file: momentsFile)
        XCTAssertEqual(reopened.moments[0].likeCount, 2)
        XCTAssertEqual(reopened.moments[0].roleLikes, [role.id])
        let backup = try await MomentBackup.makeArchive(moments: reopened.moments, identity: identity)
        let restored = try await MomentBackup.readArchive(backup, identityID: identity.id)
        XCTAssertEqual(restored.moments.first?.roleLikes, [role.id])
        XCTAssertEqual(restored.moments.first?.likeCount, 2)
        XCTAssertTrue(reopened.setRoleLike(false, roleID: role.id, on: post.id, identityID: identity.id, using: chat))
        XCTAssertTrue(reopened.moments[0].liked)
        XCTAssertEqual(reopened.moments[0].likeCount, 1)
    }

    @MainActor
    func testMemoryExportMatchesAndroidSchemaAndRequiresPro() throws {
        let store = ChatStore(file: try temporaryFile())
        let identity = Identity.defaultID
        let role = Persona.assistant
        let world = StoryWorld(title: "旧港", summary: "一座海港城市", personaIDs: [role.id])
        XCTAssertTrue(store.saveWorld(world, identityID: identity, editing: false))
        let conversationID = try XCTUnwrap(store.createConversation(with: role))
        let entry = MemoryEntry(identityID: identity, personaID: role.id, worldID: world.id,
                                text: "安清在旧港工作。", source: .autoSummary, title: "旧港",
                                sourceConversationID: conversationID)
        XCTAssertTrue(store.saveMemory(entry, identityID: identity, editing: false))
        XCTAssertThrowsError(try store.exportMemory(identityID: identity))
        XCTAssertFalse(store.removeMemory(entry.id, identityID: identity))
        XCTAssertFalse(store.saveMemory(entry, identityID: identity, editing: true))

        store.setMembershipLevel(.pro)
        XCTAssertThrowsError(try store.exportMemory(identityID: UUID()))
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: store.exportMemory(identityID: identity)) as? [String: Any])
        let worlds = try XCTUnwrap(json["worlds"] as? [[String: Any]])
        let entries = try XCTUnwrap(json["memories"] as? [[String: Any]])
        XCTAssertEqual(json["version"] as? Int, 1)
        XCTAssertEqual(worlds.first?["title"] as? String, world.title)
        XCTAssertEqual(entries.first?["worldId"] as? NSNumber, worlds.first?["id"] as? NSNumber)
        XCTAssertEqual(entries.first?["source"] as? String, "auto")
        XCTAssertEqual(entries.first?["content"] as? String, entry.text)
        XCTAssertNotEqual(entries.first?["conversationId"] as? NSNumber, 0)
        XCTAssertTrue(store.removeMemory(entry.id, identityID: identity))
    }

    @MainActor
    func testSiriSendPersistsInNewestRoleConversationAndKeepsDraft() async throws {
        let file = try temporaryFile()
        let scenario = MemorySummaryFixture(replies: ["收到语音指令。"])
        let (store, id, role) = try memorySummaryStore(file, scenario: scenario)
        store.setDraft("保留未发送的草稿", for: id)

        let (sentTo, message) = try store.sendFromSiri(to: role.id, text: "  你好，Luma。  ")
        XCTAssertEqual(sentTo, id)
        XCTAssertEqual(message.text, "你好，Luma。")
        XCTAssertEqual(message.sentFromSiri, true)
        XCTAssertEqual(store.siriChatPresentation, .conversation(id))
        XCTAssertEqual(store.draft(for: id), "保留未发送的草稿")
        XCTAssertThrowsError(try store.sendFromSiri(to: role.id, text: "并发发送"))
        try await waitForMemoryScenario { store.generatingFor == nil }
        let reopened = ChatStore(file: file)
        XCTAssertEqual(reopened.visibleConversations.first?.messages.suffix(2).map(\.text),
                       ["你好，Luma。", "收到语音指令。"])
        XCTAssertEqual(scenario.requestCount, 1)
    }

    @MainActor
    func testSiriDraftDoesNotOverwriteAnExistingComposerDraft() throws {
        let store = ChatStore(file: try temporaryFile())
        let role = Persona.assistant
        let existing = try XCTUnwrap(store.createConversation(with: role))
        store.setDraft("原草稿", for: existing)
        try store.draftFromSiri(to: role.id, text: "Siri 起草")
        guard case let .conversation(newID) = store.siriChatPresentation else {
            return XCTFail("应打开角色对话")
        }
        XCTAssertNotEqual(newID, existing)
        XCTAssertEqual(store.draft(for: newID), "Siri 起草")
        XCTAssertEqual(store.draft(for: existing), "原草稿")
        XCTAssertTrue(store.visibleConversations.allSatisfy { $0.messages.isEmpty })
    }

    @MainActor
    func testSiriWithoutAReplyModelDoesNotCreateEmptyConversation() throws {
        let store = ChatStore(file: try temporaryFile())
        XCTAssertThrowsError(try store.sendFromSiri(to: Persona.assistant.id, text: "你好"))
        XCTAssertThrowsError(try store.sendFromSiri(to: Persona.assistant.id, text: " "))
        XCTAssertThrowsError(try store.sendFromSiri(to: UUID(), text: "你好"))
        XCTAssertTrue(store.visibleConversations.isEmpty)
        XCTAssertNil(store.siriChatPresentation)
    }

    @MainActor
    func testIncomingCallLifecycleSchedulePreviewArriveAnswerRejectAndCleanup() throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        var deer = Persona(name: "小鹿")
        deer.greeting = "嗨，今天过得怎么样？"
        XCTAssertTrue(store.savePersona(deer))

        // 1. 预览模式只修改 UI 状态，不落库
        store.previewIncomingCall(roleID: deer.id, nowMillis: 1_000)
        XCTAssertTrue(store.incomingCallState.isRinging)
        XCTAssertTrue(store.incomingCallState.isPreview)
        XCTAssertEqual(store.incomingCallState.roleName, "小鹿")
        XCTAssertTrue(store.incomingCallPlans.isEmpty)
        store.dismissIncomingCallPreview()
        XCTAssertFalse(store.incomingCallState.isRinging)

        // 2. 开启固定时间来电并安排计划
        let tz = TimeZone(identifier: "Asia/Shanghai")!
        XCTAssertTrue(store.updateIncomingCallSettings { s in
            s.enabled = true
            s.pausedAll = false
            s.mode = .fixed
            s.allowedRoleIds = [deer.id]
            s.fixedHour = 20
            s.fixedMinute = 30
        })

        let nowMs = try XCTUnwrap(CloudCallPlanner.parseIsoToMillis("2026-11-16T19:00:00+08:00", fallbackTimeZone: tz))
        let nowDate = Date(timeIntervalSince1970: TimeInterval(nowMs) / 1000.0)
        let scheduledResult = store.scheduleFixedIncomingCall(now: nowDate, timeZone: tz)
        XCTAssertEqual(scheduledResult, .ok)
        XCTAssertEqual(store.activeIncomingCallPlans.count, 1)

        let plan = try XCTUnwrap(store.activeIncomingCallPlans.first)
        XCTAssertEqual(plan.roleId, deer.id)
        XCTAssertEqual(plan.status, IncomingCallStatus.pending)

        // 3. 到达响铃并接听 -> 状态变为 answered 且拉起语音会话
        let fireMs = plan.scheduledAtMillis
        XCTAssertTrue(store.arriveIncomingCall(planId: plan.planId, nowMillis: fireMs, timeZone: tz))
        XCTAssertTrue(store.incomingCallState.isRinging)
        XCTAssertFalse(store.incomingCallState.isPreview)
        XCTAssertEqual(store.incomingCallPlans.first?.status, IncomingCallStatus.ringing)

        XCTAssertTrue(store.answerIncomingCall(nowMillis: fireMs + 5_000, micGranted: true))
        XCTAssertFalse(store.incomingCallState.isRinging)
        XCTAssertEqual(store.incomingCallPlans.first?.status, IncomingCallStatus.answered)
        XCTAssertEqual(store.activeIncomingVoiceCall?.persona.id, deer.id)

        // 4. 安排第二个计划并测试拒接与删除角色自动取消
        let secondDecision = IncomingCallDecision(
            planId: "plan-second",
            roleId: deer.id,
            scheduledAtIso: "2026-11-16T21:30:00+08:00",
            timezoneId: tz.identifier,
            reason: "提醒早点休息",
            source: IncomingCallSource.userFixed
        )
        XCTAssertEqual(store.scheduleIncomingCallDecision(secondDecision, nowMillis: nowMs, timeZone: tz), .ok)
        let secondFireMs = try XCTUnwrap(CloudCallPlanner.parseIsoToMillis("2026-11-16T21:30:00+08:00", fallbackTimeZone: tz))
        XCTAssertTrue(store.arriveIncomingCall(planId: "plan-second", nowMillis: secondFireMs, timeZone: tz))
        XCTAssertTrue(store.rejectIncomingCall(nowMillis: secondFireMs + 2_000))
        XCTAssertEqual(store.incomingCallPlans.first(where: { $0.planId == "plan-second" })?.status, IncomingCallStatus.rejected)

        // 5. 重开 store 验证持久化
        let reopened = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertTrue(reopened.incomingCallSettings.enabled)
        XCTAssertEqual(reopened.incomingCallPlans.count, 2)
    }

    @MainActor
    func testMoreThanThreeManualIncomingCallsCanBeCreatedAfterAnswering() throws {
        let store = ChatStore(file: try temporaryFile(), credentials: TestCredentials())
        let role = Persona(name: "来电测试角色")
        XCTAssertTrue(store.savePersona(role))
        let tz = try XCTUnwrap(TimeZone(identifier: "Asia/Shanghai"))
        XCTAssertTrue(store.updateIncomingCallSettings { config in
            config.enabled = true
            config.mode = .fixed
            config.allowedRoleIds = [role.id]
            // Automatic-call rate limits should not govern explicitly dialed tests.
            config.maxPerDay = 1
            config.maxPerWeek = 1
        })
        let before = try XCTUnwrap(CloudCallPlanner.parseIsoToMillis(
            "2026-11-16T19:00:00+08:00", fallbackTimeZone: tz))
        let first = try XCTUnwrap(CloudCallPlanner.parseIsoToMillis(
            "2026-11-16T20:30:00+08:00", fallbackTimeZone: tz))
        let iso = ISO8601DateFormatter()
        iso.timeZone = tz
        iso.formatOptions = [.withInternetDateTime]

        for index in 0..<4 {
            let when = first + Int64(index) * 86_400_000
            let planID = "manual-repeat-\(index)"
            let decision = IncomingCallDecision(
                planId: planID, roleId: role.id,
                scheduledAtIso: iso.string(from: Date(timeIntervalSince1970: Double(when) / 1000.0)),
                timezoneId: tz.identifier, source: IncomingCallSource.userFixed
            )
            XCTAssertEqual(store.scheduleIncomingCallDecision(decision, nowMillis: before, timeZone: tz), .ok)
            XCTAssertTrue(store.arriveIncomingCall(planId: planID, nowMillis: when, timeZone: tz))
            XCTAssertTrue(store.answerIncomingCall(nowMillis: when + 1_000, micGranted: true))
            XCTAssertEqual(store.incomingCallPlans.first(where: { $0.planId == planID })?.status,
                           IncomingCallStatus.answered)
        }
        XCTAssertEqual(store.incomingCallPlans.count, 4)
        XCTAssertTrue(store.activeIncomingCallPlans.isEmpty)

        // Reusing a completed plan ID must create a fresh plan rather than
        // treating an already-answered historical call as an occupied slot.
        let duplicateID = IncomingCallDecision(
            planId: "manual-repeat-0", roleId: role.id,
            scheduledAtIso: "2026-11-21T20:30:00+08:00",
            timezoneId: tz.identifier, source: IncomingCallSource.userFixed
        )
        XCTAssertEqual(store.scheduleIncomingCallDecision(duplicateID, nowMillis: before, timeZone: tz), .ok)
        XCTAssertEqual(store.incomingCallPlans.count, 5)
        XCTAssertEqual(store.activeIncomingCallPlans.count, 1)
    }

    // MARK: - 批次 A：本地 Token 统计、世界观关系与群组、全量 ZIP 备份

    @MainActor
    func testLocalTokenStatsRecordPersistResetAndMeasureRealGGUFInference() async throws {
        let file = try temporaryFile()
        let store = ChatStore(file: file, credentials: TestCredentials())
        let convID = try XCTUnwrap(store.createConversation(with: .assistant))

        // 1) 真实 GGUF 推理应通过 llama.cpp 分词器精确记录输入与输出 Token（非估算）
        if let fixture = Bundle(for: Self.self).url(
            forResource: "SmolLM2-135M-Instruct-Q4_K_M", withExtension: "gguf", subdirectory: "Fixtures"
        ) {
            let imported = await store.importLocalModel(fixture)
            XCTAssertTrue(imported, store.error ?? "")
            let model = try XCTUnwrap(store.activeLocalModel)
            XCTAssertTrue(store.send("Say hi.", in: convID))
            let deadline = ContinuousClock.now + .seconds(45)
            while store.generatingFor != nil && ContinuousClock.now < deadline {
                try await Task.sleep(for: .milliseconds(50))
            }
            XCTAssertNil(store.generatingFor)
            let stats = try XCTUnwrap(store.tokenStats(for: model.id))
            XCTAssertGreaterThan(stats.cumulative.inputTokens, 0)
            XCTAssertGreaterThan(stats.cumulative.outputTokens, 0)
            XCTAssertFalse(stats.cumulative.isEstimated, "GGUF 应使用精确分词计数")
            XCTAssertEqual(stats.lastTurn?.totalTokens, stats.cumulative.totalTokens)
            XCTAssertEqual(stats.visibleConversations(for: store.activeIdentityID).first?.conversationID, convID)

            // 2) 重开 store 验证持久化，以及按会话 / 按模型重置
            let reopened = ChatStore(file: file, credentials: TestCredentials())
            let persisted = try XCTUnwrap(reopened.tokenStats(for: model.id))
            XCTAssertEqual(persisted.cumulative.totalTokens, stats.cumulative.totalTokens)

            XCTAssertTrue(reopened.resetLocalTokenStats(for: model.id, conversationID: convID))
            XCTAssertTrue(reopened.tokenStats(for: model.id)?.visibleConversations(for: reopened.activeIdentityID).isEmpty == true)
            XCTAssertTrue(reopened.resetLocalTokenStats(for: model.id))
            XCTAssertNil(reopened.tokenStats(for: model.id))
        } else {
            let mockModel = LocalModel(id: UUID(), name: "TestModel", byteCount: 64)
            let sample = LocalTokenUsageSample(inputTokens: 42, outputTokens: 18, isEstimated: false)
            XCTAssertTrue(store.recordLocalTokenUsage(sample, model: mockModel, conversationID: convID))
            let reopened = ChatStore(file: file, credentials: TestCredentials())
            XCTAssertEqual(reopened.tokenStats(for: mockModel.id)?.cumulative.totalTokens, 60)
            XCTAssertTrue(reopened.resetAllLocalTokenStats())
            XCTAssertNil(reopened.tokenStats(for: mockModel.id))
        }
    }

    @MainActor
    func testStoryWorldRelationshipsAndGroupsPersistIsolateAndInjectIntoPrompt() throws {
        let dir = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: dir.appending(path: "identities.json"))
        let store = ChatStore(file: identities.dataFile(for: Identity.defaultID),
                              credentials: TestCredentials(), identities: identities)

        var alice = Persona(name: "艾莉丝")
        var bob = Persona(name: "鲍勃")
        XCTAssertTrue(store.savePersona(alice))
        XCTAssertTrue(store.savePersona(bob))

        var world = StoryWorld(title: "北境基地", summary: "雪原上的通信站。", personaIDs: [alice.id, bob.id])
        XCTAssertTrue(store.saveWorld(world, identityID: Identity.defaultID, editing: false))

        let rel = WorldRelationship(
            sourcePersonaID: alice.id, targetPersonaID: bob.id,
            kind: .comrade, isBidirectional: true, note: "共守哨所三年"
        )
        XCTAssertTrue(store.saveWorldRelationship(rel, in: world.id, identityID: Identity.defaultID))

        // 冲突校验：反向新增敌对关系应拒绝并写入 error
        let conflict = WorldRelationship(sourcePersonaID: bob.id, targetPersonaID: alice.id,
                                         kind: .rival, isBidirectional: true)
        XCTAssertFalse(store.saveWorldRelationship(conflict, in: world.id, identityID: Identity.defaultID))
        XCTAssertNotNil(store.error)
        store.error = nil

        let group = WorldGroup(
            name: "值守班",
            summary: "负责夜间雷达",
            members: [WorldGroupMember(personaID: alice.id, roleInGroup: "班长"),
                      WorldGroupMember(personaID: bob.id, roleInGroup: "观测员")],
            internalDynamics: "轮流换班"
        )
        XCTAssertTrue(store.saveWorldGroup(group, in: world.id, identityID: Identity.defaultID))

        // 1) 系统提示词按当前身份注入关系与群组
        let promptBob = store.generationSystemPrompt(persona: bob, identity: identities.activeIdentity,
                                                     deepThinking: false, cloud: false)
        XCTAssertTrue(promptBob.contains("与「艾莉丝」：战友（双向）：共守哨所三年"))
        XCTAssertTrue(promptBob.contains("群组「值守班」"))

        // 2) 切换身份后完全隔离
        XCTAssertTrue(identities.create(name: "第二身份", avatarSymbol: "sparkles"))
        let second = try XCTUnwrap(identities.identities.last)
        XCTAssertTrue(identities.select(second.id))
        store.useIdentity(second.id, dataFile: identities.dataFile(for: second.id))
        XCTAssertTrue(store.worlds.isEmpty)
        let isolatedPrompt = store.generationSystemPrompt(persona: bob, identity: identities.activeIdentity,
                                                            deepThinking: false, cloud: false)
        XCTAssertFalse(isolatedPrompt.contains("北境基地"))

        // 3) 切回默认身份并重开 store 验证持久化
        XCTAssertTrue(identities.select(Identity.defaultID))
        let reopened = ChatStore(file: identities.dataFile(for: Identity.defaultID),
                                 credentials: TestCredentials(), identities: identities)
        XCTAssertEqual(reopened.worlds.first?.relationships?.count, 1)
        XCTAssertEqual(reopened.worlds.first?.groups?.count, 1)

        // 4) 把鲍勃移入新世界观时，旧世界观的关系与群组席位同步清理
        let otherWorld = StoryWorld(title: "南港", summary: "港口城市。", personaIDs: [bob.id])
        XCTAssertTrue(reopened.saveWorld(otherWorld, identityID: Identity.defaultID, editing: false))
        let updatedFirst = try XCTUnwrap(reopened.worlds.first { $0.id == world.id })
        XCTAssertFalse(updatedFirst.personaIDs.contains(bob.id))
        XCTAssertTrue(updatedFirst.relationships?.isEmpty != false)
        XCTAssertEqual(updatedFirst.groups?.first?.members.map(\.personaID), [alice.id])
    }

    @MainActor
    func testLongWorldDescriptionAndWorldSpecificMemoriesSurviveRoleMoves() throws {
        let dir = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: dir.appending(path: "identities.json"))
        let file = identities.dataFile(for: Identity.defaultID)
        let store = ChatStore(file: file, credentials: TestCredentials(), identities: identities)
        let alice = Persona(name: "艾莉丝")
        let bob = Persona(name: "鲍勃")
        XCTAssertTrue(store.savePersona(alice))
        XCTAssertTrue(store.savePersona(bob))

        let longDescription = String(repeating: "这是一段长篇世界观设定。", count: 300)
        let original = StoryWorld(title: "旧世界", summary: longDescription,
                                  personaIDs: [alice.id, bob.id])
        XCTAssertTrue(store.saveWorld(original, identityID: Identity.defaultID, editing: false))
        XCTAssertEqual(store.worlds.first?.summary, longDescription)
        XCTAssertFalse(store.saveWorld(StoryWorld(title: "旧世界", summary: "重复标题"),
                                       identityID: Identity.defaultID, editing: false))
        XCTAssertEqual(store.worlds.count, 1)

        let scoped = MemoryEntry(identityID: Identity.defaultID, personaID: bob.id,
                                 worldID: original.id, text: "只有旧世界的角色记忆")
        XCTAssertTrue(store.saveMemory(scoped, identityID: Identity.defaultID, editing: false))
        XCTAssertEqual(store.memories.first(where: { $0.id == scoped.id })?.worldID, original.id)

        let newer = StoryWorld(title: "新世界", summary: "独立故事线", personaIDs: [bob.id])
        XCTAssertTrue(store.saveWorld(newer, identityID: Identity.defaultID, editing: false))
        XCTAssertEqual(store.memories.first(where: { $0.id == scoped.id })?.worldID, original.id)
        XCTAssertFalse(MemoryScope.matches(scoped, identityID: Identity.defaultID,
                                           personaID: bob.id, worldID: newer.id))
        XCTAssertEqual(store.world(for: bob)?.id, newer.id)

        XCTAssertTrue(store.removeWorld(original.id, identityID: Identity.defaultID))
        XCTAssertEqual(store.memories.first(where: { $0.id == scoped.id })?.worldID, original.id,
                       "删除世界观也不应把原世界观专属记忆变成通用记忆")
        let reopened = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertEqual(reopened.worlds.first?.title, "新世界")
        XCTAssertEqual(reopened.memories.first(where: { $0.id == scoped.id })?.worldID, original.id)
    }

    @MainActor
    func testImportMergesSameWorldRelationshipsAndGroupsWithoutClobberingLocalEdits() throws {
        let dir = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: dir.appending(path: "identities.json"))
        let file = identities.dataFile(for: Identity.defaultID)
        let store = ChatStore(file: file, credentials: TestCredentials(), identities: identities)

        let localAlice = Persona(name: "艾莉丝")
        let localBob = Persona(name: "鲍勃")
        XCTAssertTrue(store.savePersona(localAlice))
        XCTAssertTrue(store.savePersona(localBob))
        let localWorld = StoryWorld(title: "海港", summary: "本机设定不可覆盖",
                                    personaIDs: [localAlice.id])
        XCTAssertTrue(store.saveWorld(localWorld, identityID: Identity.defaultID, editing: false))

        let remoteAlice = Persona(name: "艾莉丝")
        let remoteBob = Persona(name: "鲍勃")
        var remoteWorld = StoryWorld(title: "海港", summary: "其他设备的设定",
                                     personaIDs: [remoteAlice.id, remoteBob.id])
        remoteWorld.relationships = [WorldRelationship(
            sourcePersonaID: remoteAlice.id, targetPersonaID: remoteBob.id,
            kind: .friend, isBidirectional: true
        )]
        remoteWorld.groups = [WorldGroup(
            name: "观测组",
            members: [WorldGroupMember(personaID: remoteAlice.id),
                      WorldGroupMember(personaID: remoteBob.id)]
        )]
        let remoteMemory = MemoryEntry(identityID: Identity.defaultID, personaID: remoteBob.id,
                                       worldID: remoteWorld.id, text: "在港口修好了灯塔")
        let package = try WorldMemoryTransfer.export(
            worlds: [remoteWorld], memories: [remoteMemory],
            identityID: Identity.defaultID, personas: [remoteAlice, remoteBob]
        )

        XCTAssertGreaterThan(try store.importWorldMemoryBundle(package, identityID: Identity.defaultID), 0)
        let merged = try XCTUnwrap(store.worlds.first(where: { $0.id == localWorld.id }))
        XCTAssertEqual(store.worlds.count, 1)
        XCTAssertEqual(merged.summary, "本机设定不可覆盖")
        XCTAssertTrue(merged.personaIDs.contains(localAlice.id))
        XCTAssertTrue(merged.personaIDs.contains(localBob.id))
        XCTAssertEqual(merged.relationships?.first?.sourcePersonaID, localAlice.id)
        XCTAssertEqual(merged.relationships?.first?.targetPersonaID, localBob.id)
        XCTAssertEqual(Set(merged.groups?.first?.members.map(\.personaID) ?? []),
                       Set([localAlice.id, localBob.id]))
        XCTAssertEqual(store.memories.first(where: { $0.text == "在港口修好了灯塔" })?.worldID,
                       localWorld.id)
        XCTAssertEqual(try store.importWorldMemoryBundle(package, identityID: Identity.defaultID), 0,
                       "重复导入不得复制世界观、关系、群组或记忆")
    }

    @MainActor
    func testFullBackupZIPExportsWithoutSecretsAndMergesByIdentityPreservingExistingKeys() async throws {
        // 准备源环境（含多身份、角色头像、聊天附件、世界观关系、记忆、云端连接密钥、本地模型及统计、朋友圈）
        let srcDir = try temporaryFile().deletingLastPathComponent()
        let srcAttachments = AttachmentStore(directory: srcDir.appending(path: "SrcAttachments"))
        let png = try XCTUnwrap(Data(base64Encoded:
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAACklEQVR4nGNgAAAAAgABSK+kcQAAAABJRU5ErkJggg=="
        ))
        let avatarAtt = try await srcAttachments.save(imageData: png, suggestedName: "role.png")
        let chatAtt = try await srcAttachments.save(imageData: png, suggestedName: "chat.png")
        let momentAtt = try await srcAttachments.save(imageData: png, suggestedName: "moment.png")

        let srcIdentities = IdentityStore(file: srcDir.appending(path: "identities.json"))
        XCTAssertTrue(srcIdentities.create(name: "工作身份", avatarSymbol: "briefcase"))
        let workID = try XCTUnwrap(srcIdentities.identities.last).id
        let srcCreds = TestCredentials()
        srcCreds.value = "sk-TOP-SECRET-KEY-NEVER-EXPORT"
        let srcStore = ChatStore(file: srcIdentities.dataFile(for: Identity.defaultID),
                                 credentials: srcCreds, identities: srcIdentities)
        let srcMoments = MomentsStore(file: srcDir.appending(path: "moments.json"))

        var customRole = Persona(name: "测试角色")
        customRole.avatar = avatarAtt
        XCTAssertTrue(srcStore.savePersona(customRole))

        let conn = Connection(name: "DeepSeek 测试", kind: .chatCompletions,
                              baseURL: "https://api.deepseek.com/v1", model: "deepseek-flash")
        XCTAssertTrue(srcStore.saveConnection(conn, key: "sk-TOP-SECRET-KEY-NEVER-EXPORT"))

        let model = LocalModel(id: UUID(), name: "BackupModel", byteCount: 1024)
        let convDefault = try XCTUnwrap(srcStore.createConversation(with: customRole))
        let msg = ChatMessage(role: .user, text: "看这张图", attachments: [chatAtt])
        // 直接写入一条带附件消息 + 世界观 + 记忆 + token 统计
        var world = StoryWorld(title: "测试世界", summary: "设定", personaIDs: [customRole.id])
        XCTAssertTrue(srcStore.saveWorld(world, identityID: Identity.defaultID, editing: false))
        XCTAssertTrue(srcStore.saveMemory(
            MemoryEntry(identityID: Identity.defaultID, personaID: customRole.id, worldID: world.id, text: "记得这条"),
            identityID: Identity.defaultID, editing: false
        ))
        XCTAssertTrue(srcStore.recordLocalTokenUsage(
            LocalTokenUsageSample(inputTokens: 10, outputTokens: 20, isEstimated: false),
            model: model, conversationID: convDefault
        ))
        XCTAssertTrue(srcMoments.publish(text: "默认身份动态", authorPersonaID: nil,
                                         identityID: Identity.defaultID, image: momentAtt))

        // 切到第二身份也写一条对话与动态
        XCTAssertTrue(srcIdentities.select(workID))
        srcStore.useIdentity(workID, dataFile: srcIdentities.dataFile(for: workID))
        let convWork = try XCTUnwrap(srcStore.createConversation(with: customRole))
        XCTAssertTrue(srcMoments.publish(text: "工作身份动态", authorPersonaID: customRole.id, identityID: workID))

        // 给默认身份会话补一条带附件消息（通过导出前注入或修改文件）
        XCTAssertTrue(srcIdentities.select(Identity.defaultID))
        srcStore.useIdentity(Identity.defaultID, dataFile: srcIdentities.dataFile(for: Identity.defaultID))
        var defaultSnapshot = try JSONDecoder().decode(ChatData.self,
                                                       from: Data(contentsOf: srcIdentities.dataFile(for: Identity.defaultID)))
        if let cIdx = defaultSnapshot.conversations.firstIndex(where: { $0.id == convDefault }) {
            defaultSnapshot.conversations[cIdx].messages.append(msg)
        }
        defaultSnapshot.localModels = [model]
        try JSONEncoder().encode(defaultSnapshot).write(to: srcIdentities.dataFile(for: Identity.defaultID))
        let srcStoreReloaded = ChatStore(file: srcIdentities.dataFile(for: Identity.defaultID),
                                         credentials: srcCreds, identities: srcIdentities)

        let archive = try await srcStoreReloaded.exportFullBackup(moments: srcMoments, attachments: srcAttachments)
        let unpacked = try PortableZip.unpack(archive, include: { _ in true })
        XCTAssertNotNil(unpacked["backup_manifest.json"])
        XCTAssertNotNil(unpacked["data.json"], "活跃身份有动态时应同时写 Moments v2 兼容 payload")
        // 严禁泄露任何 API 密钥
        for (name, bytes) in unpacked {
            XCTAssertFalse(String(decoding: bytes, as: UTF8.self).contains("sk-TOP-SECRET-KEY-NEVER-EXPORT"),
                           "备份条目 \(name) 不得包含 API 密钥")
        }

        // 导入到目标环境（目标已有自己的连接和密钥，不得被覆盖）
        let dstDir = try temporaryFile().deletingLastPathComponent()
        let dstAttachments = AttachmentStore(directory: dstDir.appending(path: "DstAttachments"))
        let dstIdentities = IdentityStore(file: dstDir.appending(path: "identities.json"))
        let dstCreds = TestCredentials()
        dstCreds.value = "initial"
        let dstStore = ChatStore(file: dstIdentities.dataFile(for: Identity.defaultID),
                                 credentials: dstCreds, identities: dstIdentities)
        let dstMoments = MomentsStore(file: dstDir.appending(path: "moments.json"))

        let existingConn = Connection(name: "本机已有连接", kind: .chatCompletions,
                                      baseURL: "https://api.example.com/v1", model: "demo")
        XCTAssertTrue(dstStore.saveConnection(existingConn, key: "sk-EXISTING-LOCAL-KEY"))

        let summary = try await dstStore.importFullBackup(archive, moments: dstMoments, attachments: dstAttachments)
        XCTAssertEqual(summary.importedIdentities, 1)
        XCTAssertEqual(summary.importedPersonas, 1)
        XCTAssertEqual(summary.importedWorlds, 1)
        XCTAssertEqual(summary.importedMemories, 1)
        XCTAssertEqual(summary.importedMoments, 2)
        XCTAssertEqual(dstCreds.value, "sk-EXISTING-LOCAL-KEY", "导入绝不可覆盖现有 API 密钥")
        XCTAssertTrue(dstCreds.writes == ["sk-EXISTING-LOCAL-KEY"], "导入不得改写钥匙串")
        XCTAssertTrue(dstStore.visiblePersonas.contains { $0.id == customRole.id && $0.avatar != nil })
        let restoredAvatar = try XCTUnwrap(dstStore.visiblePersonas.first { $0.id == customRole.id }?.avatar)
        let avatarURL = await dstAttachments.url(for: restoredAvatar)
        XCTAssertNotNil(avatarURL, "导入后附件文件应落盘可读")
        XCTAssertTrue(dstStore.visibleConversations.contains { $0.id == convDefault && $0.messages.count == 1 })
        XCTAssertNotNil(dstStore.tokenStats(for: model.id))

        // 验证第二身份数据也按身份合并还原
        XCTAssertTrue(dstIdentities.select(workID))
        dstStore.useIdentity(workID, dataFile: dstIdentities.dataFile(for: workID))
        XCTAssertTrue(dstStore.visibleConversations.contains { $0.id == convWork })
        XCTAssertEqual(dstMoments.visible(for: workID).first?.text, "工作身份动态")

        // 验证用「全量导入」导入旧版 android-moments-v2.zip 也能兼容互认
        let legacyMomentsZip = try XCTUnwrap(Bundle(for: Self.self).url(
            forResource: "android-moments-v2", withExtension: "zip", subdirectory: "Fixtures"
        ))
        let compatSummary = try await dstStore.importFullBackup(
            Data(contentsOf: legacyMomentsZip), moments: dstMoments, attachments: dstAttachments
        )
        XCTAssertEqual(compatSummary.importedMoments, 1)
        XCTAssertTrue(dstMoments.visible(for: workID).contains { $0.text == "Android 动态" })
        XCTAssertTrue(dstMoments.visible(for: workID).contains { $0.text == "工作身份动态" }, "兼容导入应合并而非覆盖")
    }

    @MainActor
    func testBatchBLocationCardThoughtLinkReplyAssistAndSparkLifecycle() async throws {
        let file = try temporaryFile()
        let scenario = MemorySummaryFixture(replies: [
            "我在旧港区灯塔下等你，潮水刚退。",
            "第一条建议看看？\n要不要一起散步？\n今晚风挺大的\n我去买杯热茶",
            "换一组全新表达\n顺路去买点宵夜？",
            "（有些意外但很快弯起嘴角）谢谢你的野花，我很喜欢。"
        ])
        let (store, convID, _) = try memorySummaryStore(file, scenario: scenario)
        let role = store.persona(for: store.visibleConversations[0])

        // 给角色建立世界观用于位置卡片关联
        let world = StoryWorld(title: "海港夜话", summary: "雾气缭绕的旧港口。", personaIDs: [role.id])
        XCTAssertTrue(store.saveWorld(world, identityID: Identity.defaultID, editing: false))

        // 先设一个 2 轮思维连接，验证开启 & 持久化
        XCTAssertTrue(store.setThoughtLink(idea: "表面平静，其实很期待见面", turns: 2, in: convID))
        XCTAssertEqual(store.thoughtLink(for: convID)?.remainingTurns, 2)

        // 1) 发送自定义地点卡片：不应伪造经纬度，历史存结构化 payload，请求层注入位置提示 + 思维连接，成功后思维连接剩 1 轮
        XCTAssertTrue(store.sendLocationCard(name: "旧港区灯塔", note: "雾灯亮着", associateWorld: true, in: convID))
        try await waitForMemoryScenario { store.generatingFor == nil }

        let convAfterLoc = try XCTUnwrap(store.visibleConversations.first { $0.id == convID })
        let locMsg = try XCTUnwrap(convAfterLoc.messages.first { $0.locationCard != nil })
        XCTAssertEqual(locMsg.locationCard?.name, "旧港区灯塔")
        XCTAssertEqual(locMsg.locationCard?.worldTitle, "海港夜话")
        XCTAssertTrue(store.lastGeneratedSystemPrompt?.contains("思维连接（临时短期引导，剩余 2 轮）") == true)
        let sentLocPrompt = try XCTUnwrap(store.lastGeneratedMessages?.last { $0.role == .user }?.text)
        XCTAssertTrue(sentLocPrompt.contains("不要编造真实经纬度"))
        XCTAssertEqual(store.thoughtLink(for: convID)?.remainingTurns, 1, "成功回复 1 轮后思维连接应自动减 1")

        // 验证思维连接重开持久化
        let reopenedBeforeExpire = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertEqual(reopenedBeforeExpire.thoughtLink(for: convID)?.remainingTurns, 1)

        // 2) 「帮助我回复」：默认云端不自动触发（隐私开关关闭），可手动触发 3-4 条，点击只填草稿不发送，且支持「换一组」
        XCTAssertTrue(store.quickReplies(for: convID).isEmpty, "云端未开启 allowCloudAuto 时不应自动生成建议")
        XCTAssertTrue(store.canManualTriggerReplyAssist(in: convID))
        store.requestReplyAssist(for: convID)
        try await waitForMemoryScenario { !store.isLoadingQuickReplies(for: convID) }
        let firstSuggestions = store.quickReplies(for: convID)
        XCTAssertEqual(firstSuggestions.count, 4)
        let msgCountBeforeDraft = convAfterLoc.messages.count
        XCTAssertTrue(store.applyReplySuggestionToDraft(firstSuggestions[0], in: convID))
        XCTAssertEqual(store.draft(for: convID), firstSuggestions[0])
        XCTAssertEqual(store.visibleConversations.first { $0.id == convID }?.messages.count, msgCountBeforeDraft,
                       "点击建议绝不能直接自动发送")

        store.requestReplyAssist(for: convID, avoiding: firstSuggestions)
        try await waitForMemoryScenario { !store.isLoadingQuickReplies(for: convID) }
        let refreshed = store.quickReplies(for: convID)
        XCTAssertTrue(refreshed.contains("换一组全新表达"))
        XCTAssertFalse(refreshed.contains(firstSuggestions[0]))

        store.dismissQuickReplies(for: convID)
        XCTAssertTrue(store.quickReplies(for: convID).isEmpty)

        // 3) 脑控续火花：发送后消耗剩余 1 轮思维连接归零失效，同时记录第 1 天火花与双向卡片
        XCTAssertTrue(store.sendSpark(
            title: "今日心情火花", theme: "分享此刻的心情", emoji: "✨",
            thoughtPrompt: "今天突然送她一束路边野花", applyThoughtTurns: 1, in: convID
        ))
        try await waitForMemoryScenario { store.generatingFor == nil }
        XCTAssertNil(store.thoughtLink(for: convID), "1 轮完成后思维连接应归零自动清除")
        XCTAssertTrue(store.hasSparkedToday(in: convID))
        XCTAssertEqual(store.sparkState(for: convID).streakDays, 1)
        let lastAssistant = try XCTUnwrap(store.visibleConversations.first { $0.id == convID }?.messages.last)
        XCTAssertEqual(lastAssistant.sparkCard?.isReplyCard, true)
        XCTAssertEqual(lastAssistant.sparkCard?.streakDays, 1)

        // 失败回合不得误扣减思维连接或误记火花
        XCTAssertTrue(store.setThoughtLink(idea: "失败保护测试", turns: 1, in: convID))
        XCTAssertTrue(store.sendSpark(title: "测试失败保护", theme: "空响应", in: convID))
        try await waitForMemoryScenario { store.generatingFor == nil }
        XCTAssertEqual(store.thoughtLink(for: convID)?.remainingTurns, 1, "失败回合不得扣减思维连接轮数")
        XCTAssertEqual(store.sparkState(for: convID).totalSparks, 1, "失败回合不得计入成功火花次数")
    }

    @MainActor
    func testSiriMultiStepGroupCreationTargetingAndHistoryNavigation() async throws {
        let file = try temporaryFile()
        let host = "siri-group-\(UUID().uuidString.lowercased()).example"
        let scenario = MemorySummaryFixture(replies: [
            "艾莉丝收到，准备出发。",
            "鲍勃收到，随后跟上。",
            "鲍勃单独回复成功。"
        ])
        MemorySummaryURLProtocol.register(scenario, for: host)
        addTeardownBlock { MemorySummaryURLProtocol.unregister(host) }
        let cloud = CloudChat(makeSessionConfiguration: {
            let cfg = URLSessionConfiguration.ephemeral
            cfg.protocolClasses = [MemorySummaryURLProtocol.self]
            return cfg
        })
        let store = ChatStore(file: file, credentials: TestCredentials(), cloudChat: cloud)
        XCTAssertTrue(store.saveConnection(Connection(baseURL: "https://\(host)/v1", model: "fixture"), key: "k"))
        store.selectReplySource(.cloud)

        let alice = Persona(name: "艾莉丝")
        let bob = Persona(name: "鲍勃")
        XCTAssertTrue(store.savePersona(alice))
        XCTAssertTrue(store.savePersona(bob))

        XCTAssertThrowsError(try store.createAndMessageGroupFromSiri(
            title: "无效群", memberIDs: [alice.id], text: "只有一位成员"))
        XCTAssertTrue(store.visibleGroupConversations.isEmpty)

        let id = try store.createAndMessageGroupFromSiri(
            title: "远征队", memberIDs: [alice.id, bob.id, alice.id],
            text: "出发前大家说说准备情况")
        XCTAssertEqual(store.siriGroupPresentationID, id)
        let group = try XCTUnwrap(store.groupConversation(for: id))
        XCTAssertEqual(group.personaIDs, [alice.id, bob.id])
        XCTAssertEqual(group.messages.first?.text, "出发前大家说说准备情况")
        try await waitForMemoryScenario { store.generatingGroupFor == nil }
        XCTAssertEqual(store.groupConversation(for: id)?.messages.count, 3)
        XCTAssertEqual(store.groupConversation(for: id)?.replyMode, .sequential)

        // A one-off direct mention must not permanently flip the group into targeted mode.
        try store.sendGroupMessageFromSiri("只请鲍勃回复这一条", groupID: id, targetRoleID: bob.id)
        try await waitForMemoryScenario { store.generatingGroupFor == nil }
        XCTAssertEqual(store.groupConversation(for: id)?.messages.last?.personaID, bob.id)
        XCTAssertEqual(store.groupConversation(for: id)?.replyMode, .sequential)

        XCTAssertThrowsError(try store.sendGroupMessageFromSiri(
            "无效成员", groupID: id, targetRoleID: UUID()))
        let match = try store.findAndOpenHistoryFromSiri("出发前大家说说准备情况")
        XCTAssertTrue(match.contains("远征队"))
        XCTAssertEqual(store.siriGroupPresentationID, id)
        XCTAssertThrowsError(try store.findAndOpenHistoryFromSiri("不存在_查询_\(UUID())"))
    }

    @MainActor
    func testGroupChatSequentialTargetedModesAndIdentityIsolation() async throws {
        let dir = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: dir.appending(path: "identities.json"))
        let host = "group-\(UUID().uuidString.lowercased()).example"
        let scenario = MemorySummaryFixture(replies: [
            "我是艾莉丝，先回应你。",
            "我是鲍勃，接在艾莉丝后面说。",
            "（只有我被 @ 到）鲍勃收到！"
        ])
        MemorySummaryURLProtocol.register(scenario, for: host)
        addTeardownBlock { MemorySummaryURLProtocol.unregister(host) }
        let cloud = CloudChat(makeSessionConfiguration: {
            let cfg = URLSessionConfiguration.ephemeral
            cfg.protocolClasses = [MemorySummaryURLProtocol.self]
            return cfg
        })
        let store = ChatStore(
            file: identities.dataFile(for: Identity.defaultID),
            credentials: TestCredentials(),
            identities: identities,
            cloudChat: cloud
        )
        XCTAssertTrue(store.saveConnection(Connection(baseURL: "https://\(host)/v1", model: "fixture"), key: "k"))
        store.selectReplySource(.cloud)

        let alice = Persona(name: "艾莉丝")
        let bob = Persona(name: "鲍勃")
        XCTAssertTrue(store.savePersona(alice))
        XCTAssertTrue(store.savePersona(bob))

        // 少于 2 人不得创建群聊
        XCTAssertNil(store.createGroupConversation(title: "无效群", personaIDs: [alice.id]))

        let groupID = try XCTUnwrap(store.createGroupConversation(title: "测试小队", personaIDs: [alice.id, bob.id]))
        XCTAssertTrue(store.sendGroupMessage("大家好，准备出发", in: groupID))
        try await waitForMemoryScenario { store.generatingGroupFor == nil }

        let afterSeq = try XCTUnwrap(store.groupConversation(for: groupID))
        XCTAssertEqual(afterSeq.messages.count, 3, "1 条用户消息 + 2 位成员依次轮流回复")
        XCTAssertEqual(afterSeq.messages[1].personaID, alice.id)
        XCTAssertEqual(afterSeq.messages[2].personaID, bob.id)

        // 切换到 @指定角色 模式，仅触发鲍勃
        XCTAssertTrue(store.setGroupReplyMode(.targeted, in: groupID))
        XCTAssertTrue(store.sendGroupMessage(" @鲍勃 单独问你一下", in: groupID))
        try await waitForMemoryScenario { store.generatingGroupFor == nil }

        let afterTarget = try XCTUnwrap(store.groupConversation(for: groupID))
        XCTAssertEqual(afterTarget.messages.count, 5)
        XCTAssertEqual(afterTarget.messages.last?.personaID, bob.id)

        // 身份隔离：切换第二身份不可见第一身份群聊
        XCTAssertTrue(identities.create(name: "第二身份", avatarSymbol: "moon"))
        let second = try XCTUnwrap(identities.identities.last?.id)
        XCTAssertTrue(identities.select(second))
        store.useIdentity(second, dataFile: identities.dataFile(for: second))
        XCTAssertTrue(store.visibleGroupConversations.isEmpty)
    }

    @MainActor
    func testVirtualPhoneDiaryHeartAndMiniAgentsPersistAndStayIdentityScoped() async throws {
        // Legacy phone boxes omit new fields. They must still decode.
        let legacy = """
        {"id":"00000000-0000-0000-0000-000000000099",
         "identityID":"00000000-0000-0000-0000-000000000001",
         "personaID":"00000000-0000-0000-0000-000000000002",
         "smsThreads":[],"listings":[],"memos":[]}
        """
        let decoded = try JSONDecoder().decode(VirtualPhoneBox.self, from: Data(legacy.utf8))
        XCTAssertNil(decoded.diary)
        XCTAssertNil(decoded.heartSamples)
        XCTAssertNil(decoded.agentRecords)

        XCTAssertNil(VirtualPhonePolicy.parseDiary("TITLE: 只有标题"))
        XCTAssertEqual(VirtualPhonePolicy.parseDiary(
            "TITLE: 夜晚的海风\nMOOD: 想念\nBODY: 我今天想起了海边。"
        )?.mood, "想念")
        XCTAssertNil(VirtualPhonePolicy.parseHeartSample("BPM: 250\nMOOD: 激动\nNOTE: 无效范围"))
        XCTAssertEqual(VirtualPhonePolicy.parseHeartSample(
            "BPM: 86\nMOOD: 平静\nNOTE: 听见熟悉的脚步声。"
        )?.bpm, 86)

        let dir = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: dir.appending(path: "identities.json"))
        let host = "vphone-extra-\(UUID().uuidString.lowercased()).example"
        let scenario = MemorySummaryFixture(replies: [
            "TITLE: 夜晚的海风\nMOOD: 想念\nBODY: 今天我站在窗前，看见夜晚的风吹动树叶。",
            "BPM: 86\nMOOD: 平静\nNOTE: 听见了熟悉的脚步声。",
            "上午在港口整理手稿，下午拜访朋友，傍晚在家休息。"
        ])
        MemorySummaryURLProtocol.register(scenario, for: host)
        addTeardownBlock { MemorySummaryURLProtocol.unregister(host) }
        let cloud = CloudChat(makeSessionConfiguration: {
            let cfg = URLSessionConfiguration.ephemeral
            cfg.protocolClasses = [MemorySummaryURLProtocol.self]
            return cfg
        })
        let file = identities.dataFile(for: Identity.defaultID)
        let store = ChatStore(file: file, credentials: TestCredentials(),
                              identities: identities, cloudChat: cloud)
        XCTAssertTrue(store.saveConnection(Connection(baseURL: "https://\(host)/v1", model: "fixture"),
                                           key: "k"))
        store.selectReplySource(.cloud)
        let role = Persona.assistant

        try await store.generateVirtualDiary(owner: role, identity: Identity.default)
        try await store.generateVirtualHeartSample(owner: role, identity: Identity.default)
        try await store.runVirtualAgent(.schedule, owner: role, identity: Identity.default)
        var box = store.virtualPhoneBox(for: role.id, identityID: Identity.defaultID)
        XCTAssertEqual(box.diary?.first?.title, "夜晚的海风")
        XCTAssertEqual(box.heartSamples?.first?.bpm, 86)
        XCTAssertEqual(box.agentRecords?.first?.tool, .schedule)

        let edited = VirtualDiaryEntry(title: "新日记", body: "独立于备忘录。", isManual: true)
        XCTAssertTrue(store.saveVirtualDiary(edited, for: role.id, identityID: Identity.defaultID))
        box = store.virtualPhoneBox(for: role.id, identityID: Identity.defaultID)
        XCTAssertEqual(box.diary?.count, 2)
        XCTAssertTrue(box.memos.isEmpty)

        let reopened = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertEqual(reopened.virtualPhoneBox(for: role.id, identityID: Identity.defaultID).diary?.count, 2)
        XCTAssertEqual(reopened.virtualPhoneBox(for: role.id, identityID: Identity.defaultID).heartSamples?.count, 1)
        XCTAssertEqual(reopened.virtualPhoneBox(for: role.id, identityID: Identity.defaultID).agentRecords?.count, 1)

        XCTAssertTrue(identities.create(name: "第二身份", avatarSymbol: "moon"))
        let second = try XCTUnwrap(identities.identities.last?.id)
        XCTAssertTrue(identities.select(second))
        store.useIdentity(second, dataFile: identities.dataFile(for: second))
        let other = store.virtualPhoneBox(for: role.id, identityID: second)
        XCTAssertTrue((other.diary ?? []).isEmpty)
        XCTAssertTrue((other.heartSamples ?? []).isEmpty)
        XCTAssertTrue((other.agentRecords ?? []).isEmpty)
    }

    @MainActor
    func testVirtualPhoneAIAndWishlistPersistWithStrictIdentityIsolation() async throws {
        // Existing JSON saves must decode even without either new optional field.
        let legacy = """
        {"id":"00000000-0000-0000-0000-000000000099",
         "identityID":"00000000-0000-0000-0000-000000000001",
         "personaID":"00000000-0000-0000-0000-000000000002",
         "smsThreads":[],"listings":[],"memos":[]}
        """
        let decoded = try JSONDecoder().decode(VirtualPhoneBox.self, from: Data(legacy.utf8))
        XCTAssertNil(decoded.aiExchanges)
        XCTAssertNil(decoded.wishes)
        XCTAssertNil(VirtualPhonePolicy.parseWish("TITLE: 缺少备注"))
        XCTAssertEqual(VirtualPhonePolicy.parseWish(
            "TITLE: 再去看一次海\nNOTE: 想回到久违的故乡。"
        )?.title, "再去看一次海")

        let dir = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: dir.appending(path: "identities.json"))
        let host = "phone-ai-wishes-\(UUID().uuidString.lowercased()).example"
        let scenario = MemorySummaryFixture(replies: [
            "先把今天的作息安排好，之后再写一页日记。",
            "TITLE: 去海边看日落\nNOTE: 因为她一直想重温熟悉的海风。"
        ])
        MemorySummaryURLProtocol.register(scenario, for: host)
        addTeardownBlock { MemorySummaryURLProtocol.unregister(host) }
        let cloud = CloudChat(makeSessionConfiguration: {
            let cfg = URLSessionConfiguration.ephemeral
            cfg.protocolClasses = [MemorySummaryURLProtocol.self]
            return cfg
        })
        let file = identities.dataFile(for: Identity.defaultID)
        let store = ChatStore(file: file, credentials: TestCredentials(),
                              identities: identities, cloudChat: cloud)
        XCTAssertTrue(store.saveConnection(Connection(baseURL: "https://\(host)/v1", model: "fixture"),
                                           key: "k"))
        store.selectReplySource(.cloud)
        let role = Persona.assistant

        XCTAssertTrue(store.addVirtualWish(title: "读完一本书", note: "睡前阅读",
                                           for: role.id, identityID: Identity.defaultID))
        XCTAssertFalse(store.addVirtualWish(title: "读完一本书", note: "重复",
                                            for: role.id, identityID: Identity.defaultID))
        let wishID = try XCTUnwrap(
            store.virtualPhoneBox(for: role.id, identityID: Identity.defaultID).wishes?.first?.id
        )
        XCTAssertTrue(store.setVirtualWishFulfilled(wishID, fulfilled: true,
                                                    for: role.id, identityID: Identity.defaultID))
        XCTAssertEqual(store.virtualPhoneBox(for: role.id, identityID: Identity.defaultID)
                       .wishes?.first?.isFulfilled, true)

        try await store.askVirtualPhoneAI("如何安排今天的时间？", owner: role, identity: Identity.default)
        try await store.generateVirtualWish(owner: role, identity: Identity.default)
        let stored = store.virtualPhoneBox(for: role.id, identityID: Identity.defaultID)
        XCTAssertEqual(stored.aiExchanges?.first?.question, "如何安排今天的时间？")
        XCTAssertFalse(stored.aiExchanges?.first?.answer.isEmpty ?? true)
        XCTAssertEqual(stored.wishes?.count, 2)
        XCTAssertTrue(stored.wishes?.first?.isGenerated == true)

        let reopened = ChatStore(file: file, credentials: TestCredentials())
        XCTAssertEqual(reopened.virtualPhoneBox(for: role.id, identityID: Identity.defaultID)
                       .aiExchanges?.count, 1)
        XCTAssertEqual(reopened.virtualPhoneBox(for: role.id, identityID: Identity.defaultID)
                       .wishes?.count, 2)

        XCTAssertTrue(identities.create(name: "第二身份", avatarSymbol: "moon"))
        let second = try XCTUnwrap(identities.identities.last?.id)
        XCTAssertTrue(identities.select(second))
        store.useIdentity(second, dataFile: identities.dataFile(for: second))
        XCTAssertTrue((store.virtualPhoneBox(for: role.id, identityID: second).aiExchanges ?? []).isEmpty)
        XCTAssertTrue((store.virtualPhoneBox(for: role.id, identityID: second).wishes ?? []).isEmpty)
        XCTAssertFalse(store.addVirtualWish(title: "跨身份误写", note: "",
                                            for: role.id, identityID: Identity.defaultID))
        XCTAssertFalse(store.deleteVirtualWish(wishID, for: role.id, identityID: Identity.defaultID))
    }

    @MainActor
    func testVirtualPhoneSmsPrerequisitesListingsEmptyContextMemosAndIsolation() async throws {
        let dir = try temporaryFile().deletingLastPathComponent()
        let identities = IdentityStore(file: dir.appending(path: "identities.json"))
        let host = "vphone-\(UUID().uuidString.lowercased()).example"
        let scenario = MemorySummaryFixture(replies: [
            "[OUT] 海风好大，外套带了吗？\n[IN] 带了，十点码头见。",
            "泛黄航海日志 | ¥48 或 换一本旧诗集 | 八成新 | 上次风暴后整理书柜翻出来的。",
            "CATEGORY: checklist\nTITLE: 码头夜巡检查项\nBODY: 手电、电池、保温杯。"
        ])
        MemorySummaryURLProtocol.register(scenario, for: host)
        addTeardownBlock { MemorySummaryURLProtocol.unregister(host) }
        let cloud = CloudChat(makeSessionConfiguration: {
            let cfg = URLSessionConfiguration.ephemeral
            cfg.protocolClasses = [MemorySummaryURLProtocol.self]
            return cfg
        })
        let store = ChatStore(
            file: identities.dataFile(for: Identity.defaultID),
            credentials: TestCredentials(),
            identities: identities,
            cloudChat: cloud
        )
        XCTAssertTrue(store.saveConnection(Connection(baseURL: "https://\(host)/v1", model: "fixture"), key: "k"))
        store.selectReplySource(.cloud)

        let alice = Persona(name: "艾莉丝")
        let bob = Persona(name: "鲍勃")
        XCTAssertTrue(store.savePersona(alice))
        XCTAssertTrue(store.savePersona(bob))

        // 1) 未建立世界观时禁止短信，无对话/回忆/世界观时二手返回无语境
        XCTAssertEqual(store.virtualPhoneSmsEligibility(for: alice.id), .blockedMissingWorld)
        XCTAssertFalse(store.hasVirtualListingContext(for: alice.id, identityID: Identity.defaultID))

        // 2) 建立世界观与关系后放行短信生成，并可写入独立记忆
        var world = StoryWorld(title: "雾港档案", summary: "多雾海岸。", personaIDs: [alice.id, bob.id])
        world.relationships = [
            WorldRelationship(sourcePersonaID: alice.id, targetPersonaID: bob.id, kind: .friend, isBidirectional: true)
        ]
        XCTAssertTrue(store.saveWorld(world, identityID: Identity.defaultID, editing: false))

        try await store.generateVirtualSms(owner: alice, partner: bob, world: world, identity: Identity.default)
        let boxAfterSms = store.virtualPhoneBox(for: alice.id, identityID: Identity.defaultID)
        XCTAssertEqual(boxAfterSms.smsThreads.first?.messages.count, 2)
        let firstSms = try XCTUnwrap(boxAfterSms.smsThreads.first?.messages.first)
        XCTAssertTrue(store.writeSmsToMemory(firstSms, threadID: boxAfterSms.smsThreads[0].id,
                                             for: alice.id, identityID: Identity.defaultID, worldID: world.id))
        XCTAssertTrue(store.memories.contains { $0.text.contains("海风好大") })

        // 3) 二手生成 + 备忘录生成与持久化
        XCTAssertTrue(store.hasVirtualListingContext(for: alice.id, identityID: Identity.defaultID))
        try await store.generateVirtualListings(owner: alice, identity: Identity.default)
        try await store.generateVirtualMemo(owner: alice, identity: Identity.default)
        let fullBox = store.virtualPhoneBox(for: alice.id, identityID: Identity.defaultID)
        XCTAssertEqual(fullBox.listings.first?.title, "泛黄航海日志")
        XCTAssertEqual(fullBox.memos.first?.title, "码头夜巡检查项")

        // 4) 切换第二身份后严格隔离
        XCTAssertTrue(identities.create(name: "第二身份", avatarSymbol: "moon"))
        let second = try XCTUnwrap(identities.identities.last?.id)
        XCTAssertTrue(identities.select(second))
        store.useIdentity(second, dataFile: identities.dataFile(for: second))
        let secondBox = store.virtualPhoneBox(for: alice.id, identityID: second)
        XCTAssertTrue(secondBox.smsThreads.isEmpty && secondBox.listings.isEmpty && secondBox.memos.isEmpty)
    }

    private func temporaryFile() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        addTeardownBlock { try FileManager.default.removeItem(at: directory) }
        return directory.appending(path: "chat.json")
    }
}

private final class MemorySummaryFixture: @unchecked Sendable {
    private let lock = NSLock()
    private let replies: [String?]
    let reasoning: String?
    private var count = 0

    init(replies: [String?], reasoning: String? = nil) {
        self.replies = replies
        self.reasoning = reasoning
    }

    var requestCount: Int { lock.withLock { count } }

    func nextReply() -> String? {
        lock.withLock {
            defer { count += 1 }
            return count < replies.count ? replies[count] : nil
        }
    }
}

private final class MemorySummaryURLProtocol: URLProtocol, @unchecked Sendable {
    private static let lock = NSLock()
    nonisolated(unsafe) private static var fixtures: [String: MemorySummaryFixture] = [:]

    static func register(_ fixture: MemorySummaryFixture, for host: String) {
        lock.withLock { fixtures[host] = fixture }
    }

    static func unregister(_ host: String) {
        lock.withLock { fixtures[host] = nil }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let url = request.url, let host = url.host,
              let fixture = Self.lock.withLock({ Self.fixtures[host] }) else {
            client?.urlProtocol(self, didFailWithError: URLError(.unsupportedURL))
            return
        }
        let text = fixture.nextReply()
        let response = HTTPURLResponse(url: url, statusCode: text == nil ? 503 : 200,
                                       httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "text/event-stream"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        var delta = ["content": text]
        delta["reasoning_content"] = fixture.reasoning
        if text != nil, let json = try? JSONSerialization.data(withJSONObject: ["choices": [["delta": delta]]]) {
            let events = "data: \(String(decoding: json, as: UTF8.self))\n\ndata: [DONE]\n\n"
            client?.urlProtocol(self, didLoad: Data(events.utf8))
        }
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

private final class TestCredentials: ConnectionCredentials {
    var readFails = false
    var value = "original"
    var writes: [String] = []

    func read(for id: UUID) throws -> String {
        if readFails { throw CocoaError(.fileReadNoPermission) }
        return value
    }

    func save(_ key: String, for id: UUID) throws {
        value = key
        writes.append(key)
    }
}

// MARK: - 语音通话闪退修复：Objective-C 异常桥接

final class VoiceAVFExceptionBridgeTests: XCTestCase {
    /// 复现 INSTALL_TAP 抛出的 NSException 类型，确认 @try/@catch 能接住而不是 SIGABRT。
    func testCatchesRaisedNSExceptionAndReturnsReason() {
        let reason = lumaCatchObjCException {
            NSException(name: NSExceptionName(rawValue: "com.apple.coreaudio.avfaudio"),
                        reason: "Failed to create tap due to format mismatch",
                        userInfo: nil).raise()
        }
        XCTAssertEqual(reason, "com.apple.coreaudio.avfaudio: Failed to create tap due to format mismatch")
    }

    func testReturnsNilWhenNoExceptionRaised() {
        XCTAssertNil(lumaCatchObjCException { _ = 1 + 1 })
    }
}


/// Focused regression tests for the November 2026 iOS navigation, transport
/// and local voice changes. These do not invoke a real microphone or CallKit.
final class GennNovemberRegressionTests: XCTestCase {
    func testGlobalSearchFindsOlderMessageNotOnlyLastPreview() {
        let role = Persona.assistant
        let conversation = Conversation(
            personaID: role.id,
            messages: [
                ChatMessage(role: .user, text: "普通开头"),
                ChatMessage(role: .assistant, text: "十二月的旧消息：星港"),
                ChatMessage(role: .assistant, text: "最近的普通回复")
            ]
        )
        XCTAssertTrue(ConversationSearch.matches(conversation, personaName: role.name, query: "星港"))
        XCTAssertTrue(ConversationSearch.matches(conversation, personaName: role.name, query: "  星港  "))
        XCTAssertFalse(ConversationSearch.matches(conversation, personaName: role.name, query: "不存在的记忆"))
    }

    func testMemoryWorldPortablePackageKeepsScopesAndRoleNames() throws {
        let persona = Persona.assistant
        var world = StoryWorld()
        world.title = "测试世界观"
        world.summary = "用于导入导出验证"
        world.personaIDs = [persona.id]
        let entry = MemoryEntry(identityID: Identity.defaultID, personaID: persona.id,
                                worldID: world.id, text: "记住这条设定")
        let json = try WorldMemoryTransfer.export(
            worlds: [world], memories: [entry],
            identityID: Identity.defaultID, personas: [persona]
        )
        let parsed = try WorldMemoryTransfer.read(json)
        XCTAssertEqual(parsed.worlds, [world])
        XCTAssertEqual(parsed.memories.map(\.id), [entry.id])
        XCTAssertEqual(parsed.memories.first?.personaID, persona.id)
        XCTAssertEqual(parsed.personaNames?[persona.id.uuidString], persona.name)
        XCTAssertThrowsError(try WorldMemoryTransfer.read(Data("{}".utf8)))
    }

    func testMomentAudienceDefaultsAndRestrictions() throws {
        let roleID = UUID()
        var moment = Moment(text: "旧档")
        XCTAssertTrue(moment.isVisible(to: roleID))
        let legacy = try JSONDecoder().decode(Moment.self, from: JSONEncoder().encode(moment))
        XCTAssertTrue(legacy.isVisible(to: roleID))
        moment.visibility = .onlyMe
        XCTAssertFalse(moment.isVisible(to: roleID))
        moment.visibility = .selected
        moment.visibleRoleIDs = [roleID]
        XCTAssertTrue(moment.isVisible(to: roleID))
        XCTAssertFalse(moment.isVisible(to: UUID()))
    }

    func testAppInfoDeclaresVoIPBackgroundModeForCallKitTransactions() {
        let modes = Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String] ?? []
        XCTAssertTrue(modes.contains("voip"), "CallKit error 1 (unentitled) when VoIP background mode is missing")
        XCTAssertTrue(modes.contains("audio"))
    }
}


final class GennAndroidMemoryCompatibilityTests: XCTestCase {
    func testAndroidMemoryV1ExportsCanBeReadBackWithBoundRoles() throws {
        let role = Persona.assistant
        var world = StoryWorld()
        world.title = "互通世界观"
        world.personaIDs = [role.id]
        let entry = MemoryEntry(identityID: Identity.defaultID, personaID: role.id,
                                worldID: world.id, text: "跨平台记忆")
        let androidJSON = try MemoryExport.encode(
            identityID: Identity.defaultID, worlds: [world],
            memories: [entry], conversations: []
        )
        let parsed = try WorldMemoryTransfer.read(androidJSON, personas: [role])
        XCTAssertEqual(parsed.worlds.count, 1)
        XCTAssertEqual(parsed.memories.count, 1)
        XCTAssertEqual(parsed.memories[0].text, "跨平台记忆")
        XCTAssertEqual(parsed.memories[0].personaID, role.id)
        XCTAssertEqual(parsed.memories[0].worldID, parsed.worlds[0].id)
        XCTAssertEqual(parsed.worlds[0].title, "互通世界观")
    }

    func testAndroidMemoryWithUnknownRoleNeverBecomesGlobal() throws {
        let missingRole = Persona(name: "不在本机的角色")
        let source = MemoryEntry(identityID: Identity.defaultID,
                                 personaID: missingRole.id, text: "仅角色专属")
        let json = try MemoryExport.encode(
            identityID: Identity.defaultID, worlds: [],
            memories: [source], conversations: []
        )
        let result = try WorldMemoryTransfer.read(json, personas: [])
        XCTAssertNotNil(result.memories.first?.personaID)
        XCTAssertNotEqual(result.memories.first?.personaID, Persona.assistant.id)
    }
}
