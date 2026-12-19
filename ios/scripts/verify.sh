#!/bin/sh
# Run the portable protocol, model and persistence-format assertions.
# The SwiftUI app uses iOS APIs. Build and test it separately with Xcode.
set -eu

ios_dir="$(cd "$(dirname "$0")/.." && pwd)"
build_dir="$(mktemp -d)"
trap 'rm -rf "$build_dir"' EXIT

xcrun swiftc -swift-version 6 -parse-as-library \
    -o "$build_dir/logic-tests" \
    "$ios_dir/LumaLocal/L10n.swift" \
    "$ios_dir/LumaLocal/Edition.swift" \
    "$ios_dir/LumaLocal/CloudChat.swift" \
    "$ios_dir/LumaLocal/ChatModels.swift" \
    "$ios_dir/LumaLocal/EdgeCloudRouting.swift" \
    "$ios_dir/LumaLocal/ExperimentMetrics.swift" \
    "$ios_dir/LumaLocal/AgentSystem.swift" \
    "$ios_dir/LumaLocal/LocalLoadGuard.swift" \
    "$ios_dir/LumaLocal/LocalTokenUsage.swift" \
    "$ios_dir/LumaLocal/StoryWorldRelations.swift" \
    "$ios_dir/LumaLocal/ChatInteractiveFeatures.swift" \
    "$ios_dir/LumaLocal/GroupChatModels.swift" \
    "$ios_dir/LumaLocal/VirtualPhoneModels.swift" \
    "$ios_dir/LumaLocal/Theme/ChatAppearance.swift" \
    "$ios_dir/LumaLocal/Memory/MemoryModels.swift" \
    "$ios_dir/LumaLocal/Memory/WorldQRTransfer.swift" \
    "$ios_dir/LumaLocal/Incoming/IncomingCallModels.swift" \
    "$ios_dir/LumaLocal/Voice/VoiceCallState.swift" \
    "$ios_dir/LumaLocal/Cloud/GenerationParameters.swift" \
    "$ios_dir/LumaLocal/LocalModel.swift" \
    "$ios_dir/LumaLocal/ModelCatalog.swift" \
    "$ios_dir/LumaLocal/ModelDownload.swift" \
    "$ios_dir/LumaLocal/Attachments/ImageAttachment.swift" \
    "$ios_dir/LumaLocal/Attachments/AttachmentStore.swift" \
    "$ios_dir/LumaLocal/Identity/Identity.swift" \
    "$ios_dir/LumaLocal/Moments/Moment.swift" \
    "$ios_dir/LumaLocal/Moments/PortableZip.swift" \
    "$ios_dir/LumaLocal/Moments/MomentBackup.swift" \
    "$ios_dir/LumaLocal/Moments/FullBackup.swift" \
    "$ios_dir/LumaLocal/UI/Personas/PersonaPresets.swift" \
    "$ios_dir/Tests/LogicTests.swift"
"$build_dir/logic-tests"
