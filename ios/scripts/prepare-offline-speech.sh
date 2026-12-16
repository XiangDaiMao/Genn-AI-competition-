#!/bin/sh
# Install the pinned iPhone and Simulator frameworks used by the bundled X-ASR model.
set -eu
ios_dir=$(cd "$(dirname "$0")/.." && pwd)
frameworks="$ios_dir/Frameworks"
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
mkdir -p "$frameworks"

install_framework() {
    name=$1
    url=$2
    digest=$3
    if [ -d "$frameworks/$name.xcframework" ]; then return; fi
    curl -fL --retry 2 "$url" -o "$temp/$name.zip"
    printf '%s  %s\n' "$digest" "$temp/$name.zip" | shasum -a 256 -c
    unzip -q "$temp/$name.zip" -d "$temp"
    mv "$temp/$name.xcframework" "$frameworks/"
}

install_framework sherpa-onnx \
    'https://github.com/k2-fsa/sherpa-onnx/releases/download/xcframework/sherpa-onnx-v2.0.1-ios-static.xcframework.zip' \
    '88aa569f71b7903e0bbdfbe6e2e114b3b95862b1ef0759eea3024f82926d7374'
install_framework onnxruntime \
    'https://github.com/csukuangfj/onnxruntime-libs/releases/download/v1.28.1/onnxruntime-ios-static-xcframework-1.28.1.xcframework.zip' \
    '992d8a0cc6014cccc3a7815c36bbff5e5a06833ea2c4d47dd43ef071f639cf9d'
sh "$ios_dir/scripts/prepare-vosk.sh"
