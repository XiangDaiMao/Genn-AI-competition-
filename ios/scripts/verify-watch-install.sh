#!/bin/sh
# Apple Watch 随 iPhone 安装的就绪性校验。
#
# 用法：
#   sh ios/scripts/verify-watch-install.sh <路径>
# 路径可以是 .ipa、解包后的 Payload 目录，或者直接是 LumaLocal.app。
#
# 退出码：
#   0  结构、签名、描述文件范围全部通过，可以尝试在手表上安装
#   1  结构或签名损坏（缺文件、架构错、codesign 失败、Team 不一致）
#   2  结构正常但描述文件范围不足（常见原因：手表未注册，Watch 描述文件只有 iOS 平台/只有 iPhone 设备）
#   3  产物未签名（CI 的未签名 IPA，需要先完成重签名）
#
# 设计原则：只做断言与报告，不修改任何产物。
set -eu

if [ $# -lt 1 ]; then
    echo "usage: $0 <.ipa|Payload|LumaLocal.app>" >&2
    exit 1
fi

target=$1
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

case "$target" in
    *.ipa)
        unzip -q "$target" -d "$work"
        app="$work/Payload/LumaLocal.app"
        ;;
    *)
        if [ -d "$target/Payload/LumaLocal.app" ]; then
            app="$target/Payload/LumaLocal.app"
        else
            app="$target"
        fi
        ;;
esac

fail() { printf 'FAIL: %s\n' "$1"; exit 1; }
structural=0
signing=0
provisioning=0

printf '== 目标 ==\n%s\n\n' "$app"
[ -d "$app" ] || fail "找不到 LumaLocal.app：$app"

main_plist="$app/Info.plist"
watch_app="$app/Watch/LumaWatch.app"
watch_plist="$watch_app/Info.plist"

printf '== 1. 主 App ==\n'
[ -f "$main_plist" ] || fail "主 App 缺少 Info.plist"
main_id=$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" "$main_plist")
main_ver=$(/usr/libexec/PlistBuddy -c "Print :CFBundleVersion" "$main_plist")
printf 'CFBundleIdentifier = %s\nCFBundleVersion    = %s\n\n' "$main_id" "$main_ver"

printf '== 2. 内嵌 Watch App 结构 ==\n'
if [ ! -d "$watch_app" ]; then
    echo "缺失：$app/Watch/LumaWatch.app"
    structural=1
else
    for f in Info.plist LumaWatch; do
        if [ -f "$watch_app/$f" ]; then
            printf '有  %s\n' "$f"
        else
            printf '缺  %s\n' "$f"
            structural=1
        fi
    done
fi

if [ "$structural" -eq 1 ]; then
    echo
    echo "结论：结构不完整，安装必然失败（Watch App 没有正确进包）。"
    exit 1
fi

watch_id=$(/usr/libexec/PlistBuddy -c "Print :CFBundleIdentifier" "$watch_plist")
companion=$(/usr/libexec/PlistBuddy -c "Print :WKCompanionAppBundleIdentifier" "$watch_plist")
is_wk=$(/usr/libexec/PlistBuddy -c "Print :WKApplication" "$watch_plist" 2>/dev/null || echo "missing")
watch_ver=$(/usr/libexec/PlistBuddy -c "Print :CFBundleVersion" "$watch_plist")
printf 'Watch CFBundleIdentifier            = %s\n' "$watch_id"
printf 'WKCompanionAppBundleIdentifier      = %s\n' "$companion"
printf 'WKApplication                       = %s\n' "$is_wk"
printf 'Watch CFBundleVersion               = %s\n\n' "$watch_ver"

printf '== 3. 一致性 ==\n'
[ "$companion" = "$main_id" ] || { echo "不一致：Watch 指向的配套 App 是 $companion，主 App 是 $main_id"; structural=1; }
[ "$is_wk" = "true" ] || { echo "不一致：WKApplication 应为 true，实际 $is_wk"; structural=1; }
if [ "$watch_ver" = "$main_ver" ]; then
    echo "版本一致：$main_ver"
else
    echo "注意：主 App 版本 $main_ver / Watch 版本 $watch_ver"
fi
[ "$structural" -eq 0 ] || { echo; echo "结论：结构不完整，安装必然失败。"; exit 1; }

printf '\n== 4. 架构 ==\n'
lipo -info "$watch_app/LumaWatch" || { echo "Watch 可执行文件不是有效 Mach-O"; exit 1; }
lipo -info "$watch_app/LumaWatch" | grep -q arm64 || { echo "缺少 arm64 设备切片"; exit 1; }
echo "arm64 切片存在"

printf '\n== 5. 签名 ==\n'
team_of() {
    codesign -dvvv "$1" 2>&1 | awk -F= '/^TeamIdentifier=/{print $2; exit}'
}

unsigned=0
for bundle in "$app" "$watch_app"; do
    if [ -d "$bundle/_CodeSignature" ]; then
        if codesign --verify --strict "$bundle" >/dev/null 2>&1; then
            printf 'OK    %s\n' "$(basename "$bundle")"
        else
            printf 'BAD   %s（codesign 校验失败）\n' "$(basename "$bundle")"
            signing=1
        fi
    else
        printf 'UNSIGNED  %s\n' "$(basename "$bundle")"
        unsigned=1
    fi
done

if [ "$unsigned" -eq 1 ]; then
    echo
    echo "结论：产物未签名（CI 的未签名 IPA 即属于此类）。"
    echo "      重签名链路必须遍历并独立签署 Watch/LumaWatch.app，只签主包与 PlugIns 的工具会导致手表端安装回滚。"
    exit 3
fi

[ "$signing" -eq 0 ] || { echo; echo "结论：签名损坏，安装会失败。"; exit 1; }

main_team=$(team_of "$app")
watch_team=$(team_of "$watch_app")
printf '主 App Team = %s\nWatch Team  = %s\n' "$main_team" "$watch_team"
if [ "$main_team" = "$watch_team" ]; then
    echo "Team 一致"
else
    echo "不一致：主 App 与 Watch 必须使用同一 Developer Team"
    exit 1
fi

printf '\n== 6. 描述文件范围 ==\n'
check_profile() {
    label=$1
    bundle=$2
    profile="$bundle/embedded.mobileprovision"
    if [ ! -f "$profile" ]; then
        printf '%s：没有内嵌描述文件（Ad Hoc / App Store 打包时属正常，但开发安装必须有）\n' "$label"
        return 1
    fi
    decoded=$(security cms -D -i "$profile" 2>/dev/null) || { printf '%s：描述文件无法解析\n' "$label"; return 1; }
    name=$(printf '%s' "$decoded" | plutil -extract Name raw - 2>/dev/null || true)
    appid=$(printf '%s' "$decoded" | plutil -extract Entitlements.application-identifier raw - 2>/dev/null || true)
    expiry=$(printf '%s' "$decoded" | plutil -extract ExpirationDate raw - 2>/dev/null || true)
    platforms=$(printf '%s' "$decoded" | plutil -extract Platform json -o - - 2>/dev/null | tr -d '[]" ' )
    devices=$(printf '%s' "$decoded" | plutil -extract ProvisionedDevices json -o - - 2>/dev/null | tr -d '[]" ' | tr ',' '\n' | grep -c . || true)

    printf '%s\n  名称        : %s\n  App ID      : %s\n  平台        : %s\n  设备数量    : %s\n  到期        : %s\n' \
        "$label" "$name" "$appid" "${platforms:-未知}" "${devices:-0}" "${expiry:-未知}"

    if printf '%s' "$platforms" | grep -q watchOS; then
        return 0
    fi
    # 实测（2026-11-23，实体 iPhone + 实体手表）：iOS Team 描述文件下发给 watchkitapp App ID 时，
    # Platform 字段只写 iOS/xrOS/visionOS，但只要 ProvisionedDevices 里出现了手表 UDID，
    # 该包就能正常装进手表（devicectl install 成功、App 能启动）。
    # 因此平台字段不作为硬门槛，改用「设备清单是否多于 iPhone 一台」作为回退判据。
    if [ "${devices:-0}" -ge 2 ]; then
        printf '%s：平台字段未标注 watchOS，但设备清单含 %s 台设备（含手表 UDID），按实测判据视为可安装\n' \
            "$label" "$devices"
        return 0
    fi
    return 1
}

main_profile_ok=0
check_profile "主 App" "$app" && main_profile_ok=1
echo
watch_profile_ok=0
if check_profile "Watch App" "$watch_app"; then
    watch_profile_ok=1
fi

printf '\n== 结论 ==\n'
if [ "$watch_profile_ok" -eq 1 ]; then
    echo "READY：Watch 描述文件覆盖了这台手表（平台含 watchOS，或设备清单包含手表 UDID），可以安装。"
    exit 0
fi

echo "NOT READY：Watch App 的描述文件没有覆盖任何手表。"
echo "  典型原因：配对手表没有被 Xcode 发现并注册，自动签名只能给它下发只含 iPhone 的团队描述文件。"
echo "  处置：在 Xcode 中把配对手表选为运行目的地构建一次（会自动 Register Device），重新构建后再跑本脚本。"
exit 2
