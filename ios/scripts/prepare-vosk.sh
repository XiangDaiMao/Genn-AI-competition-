#!/bin/sh
# Wrap the pinned static iOS Vosk archive so its module map does not collide with llama.
set -eu
ios_dir=$(cd "$(dirname "$0")/.." && pwd)
frameworks="$ios_dir/Frameworks"
if [ -f "$frameworks/VoskC.xcframework/.dynamic-v1" ]; then exit 0; fi
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
archive=${1:-"$temp/libvosk.zip"}
if [ "$#" -eq 0 ]; then
    curl -fL --retry 2 'https://github.com/santalex/libvosk/releases/download/v0.3.50/libvosk-v0.3.50-ios-xcframework.zip' -o "$archive"
fi
printf '%s  %s\n' '13348851e77887fec83631e1651655057801677472dfd0a53f1670cbe06eb735' "$archive" | shasum -a 256 -c
unzip -q "$archive" -d "$temp"

wrap_slice() {
    slice=$1
    platform=$2
    sdk=$3
    triple=$4
    source="$temp/libvosk.xcframework/$slice"
    target="$temp/$slice/VoskC.framework"
    mkdir -p "$target/Headers" "$target/Modules"
    xcrun nm -arch arm64 -gjU "$source/libvosk.a" | awk '/^_vosk_/' | sort -u > "$temp/exported-symbols"
    xcrun --sdk "$sdk" clang++ -target "$triple" -dynamiclib \
        -Wl,-force_load,"$source/libvosk.a" -Wl,-exported_symbols_list,"$temp/exported-symbols" \
        -Wl,-install_name,@rpath/VoskC.framework/VoskC -framework Accelerate -framework Foundation \
        -o "$target/VoskC"
    cp "$source/Headers/vosk_api.h" "$target/Headers/"
    printf 'framework module VoskC { header "vosk_api.h" export * }\n' > "$target/Modules/module.modulemap"
    cat > "$target/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleExecutable</key><string>VoskC</string>
<key>CFBundleIdentifier</key><string>org.vosk.VoskC</string>
<key>CFBundlePackageType</key><string>FMWK</string>
<key>CFBundleSupportedPlatforms</key><array><string>$platform</string></array>
</dict></plist>
PLIST
}
wrap_slice ios-arm64 iPhoneOS iphoneos arm64-apple-ios17.0
wrap_slice ios-arm64_x86_64-simulator iPhoneSimulator iphonesimulator arm64-apple-ios17.0-simulator
mkdir -p "$frameworks"
xcodebuild -create-xcframework \
    -framework "$temp/ios-arm64/VoskC.framework" \
    -framework "$temp/ios-arm64_x86_64-simulator/VoskC.framework" \
    -output "$temp/VoskC.xcframework"
touch "$temp/VoskC.xcframework/.dynamic-v1"
if [ -d "$frameworks/VoskC.xcframework" ]; then
    mv "$frameworks/VoskC.xcframework" "$temp/old-VoskC.xcframework"
fi
mv "$temp/VoskC.xcframework" "$frameworks/"
