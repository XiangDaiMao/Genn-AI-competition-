#!/bin/sh
# Install Google's pinned LiteRT-LM iPhone and Apple Silicon Simulator runtime.
set -eu
ios_dir=$(cd "$(dirname "$0")/.." && pwd)
frameworks="$ios_dir/Frameworks"
if [ -d "$frameworks/CLiteRTLM.xcframework" ]; then exit 0; fi
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
curl -fL --retry 2 'https://github.com/google-ai-edge/LiteRT-LM/releases/download/v0.18.1/CLiteRTLM.xcframework.zip' -o "$temp/CLiteRTLM.zip"
printf '%s  %s\n' '5c51905e38c77ccc611dc2f8c2af6cf5144621046f1dde6518aab83f78488937' "$temp/CLiteRTLM.zip" | shasum -a 256 -c
unzip -q "$temp/CLiteRTLM.zip" -d "$temp"
mkdir -p "$frameworks"
mv "$temp/CLiteRTLM.xcframework" "$frameworks/"
