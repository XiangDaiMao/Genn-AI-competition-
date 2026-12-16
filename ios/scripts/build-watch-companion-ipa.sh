#!/bin/sh
# 构建带签名的 iPhone + Watch 安装包，并在打包后立刻做安装就绪性校验。
#
# 为什么需要这个脚本：CI 只产出未签名 IPA，第三方重签名链路经常漏签 Watch/，
# 而 Xcode 自动签名只有在「配对手表被 Xcode 发现」时才会下发 watchOS 描述文件。
# 本脚本把这三件事串起来，并在最后一步直接判断产物能否装进手表。
#
# 用法：
#   sh ios/scripts/build-watch-companion-ipa.sh                 # 用已登录的默认团队
#   DEVELOPMENT_TEAM=XXXXXXXXXX sh ios/scripts/build-watch-companion-ipa.sh
#   CURRENT_PROJECT_VERSION=58  sh ios/scripts/build-watch-companion-ipa.sh
#
# 必须在已解锁钥匙串的终端里运行（Xcode GUI 或用户自己的 Terminal）。
# 典型失败：codesign 报 errSecInternalComponent，表示当前会话无法访问签名私钥。
set -eu

ios_dir=$(cd "$(dirname "$0")/.." && pwd)
cd "$ios_dir"

version="${CURRENT_PROJECT_VERSION:-$(date +%Y%m%d%H%M)}"
derived="${LUMALOCAL_DERIVED_DATA:-build/SignedDD}"
out_dir="${LUMALOCAL_IPA_DIR:-build/ipa}"
team_args=""
if [ -n "${DEVELOPMENT_TEAM:-}" ]; then
    team_args="DEVELOPMENT_TEAM=$DEVELOPMENT_TEAM"
fi

for f in llama sherpa-onnx onnxruntime CLiteRTLM VoskC; do
    if [ ! -d "Frameworks/$f.xcframework" ]; then
        echo "缺少 Frameworks/$f.xcframework；先跑 build-llama.sh / prepare-offline-speech.sh / prepare-litert.sh" >&2
        exit 1
    fi
done

echo "== 构建（自动签名，团队：${DEVELOPMENT_TEAM:-Xcode 默认}）=="
# shellcheck disable=SC2086
xcodebuild \
    -project LumaLocal.xcodeproj \
    -scheme LumaLocal \
    -configuration Debug \
    -destination 'generic/platform=iOS' \
    -derivedDataPath "$derived" \
    -allowProvisioningUpdates \
    CODE_SIGN_STYLE=Automatic \
    CURRENT_PROJECT_VERSION="$version" \
    $team_args \
    build

app="$derived/Build/Products/Debug-iphoneos/LumaLocal.app"
if [ ! -d "$app" ]; then
    echo "构建产物缺失：$app" >&2
    exit 1
fi

mkdir -p "$out_dir"
staging=$(mktemp -d)
trap 'rm -rf "$staging"' EXIT
mkdir -p "$staging/Payload"
cp -R "$app" "$staging/Payload/"

ipa="$out_dir/Genn-AI-watch-$version.ipa"
rm -f "$ipa"
(cd "$staging" && zip -qr "$OLDPWD/$ipa" Payload)

echo
echo "== IPA =="
echo "$ipa ($(du -h "$ipa" | cut -f1)) SHA256=$(shasum -a 256 "$ipa" | awk '{print $1}')"

echo
echo "== 安装就绪性校验 =="
set +e
sh scripts/verify-watch-install.sh "$ipa"
status=$?
set -e

echo
case "$status" in
    0) echo "结果：可以安装到手表。" ;;
    2) echo "结果：还装不上手表 —— Watch 描述文件没有覆盖 watchOS；按上面的处置把手表注册进账号后重新运行本脚本。" ;;
    3) echo "结果：产物未签名。" ;;
    *) echo "结果：结构或签名有问题，先按上面的 FAIL 修。" ;;
esac
exit "$status"
