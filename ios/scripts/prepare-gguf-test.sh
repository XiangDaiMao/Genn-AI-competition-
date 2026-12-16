#!/bin/sh
# Install a pinned GGUF fixture for automated tests. It is never shipped with the app.
set -eu
ios_dir=$(cd "$(dirname "$0")/.." && pwd)
fixtures="$ios_dir/AppTests/Fixtures"
name=SmolLM2-135M-Instruct-Q4_K_M.gguf
fixture="$fixtures/$name"
digest=2e8040ceae7815abe0dcb3540b9995eaa1fa0d2ca9e797d0a635ae4433c68c2d

mkdir -p "$fixtures"
if ! printf '%s  %s\n' "$digest" "$fixture" | shasum -a 256 -c --status; then
    temporary=$(mktemp "$fixtures/.model.XXXXXX")
    trap 'rm -f "$temporary"' EXIT
    curl -fL --retry 2 \
        "https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/09816acd5d99df7be770d85ea30822623dab342c/$name" \
        -o "$temporary"
    printf '%s  %s\n' "$digest" "$temporary" | shasum -a 256 -c
    mv "$temporary" "$fixture"
fi
printf 'Verified %s\n' "$fixture"

if [ "$#" -gt 0 ]; then
    storage=$(xcrun simctl get_app_container "$1" com.apple.DocumentsApp groups \
        | awk -F '\t' '$1 == "group.com.apple.FileProvider.LocalStorage" {print $2}')
    test -n "$storage"
    test -d "$storage/File Provider Storage"
    cp "$fixture" "$storage/File Provider Storage/$name"
    printf 'Fixture copied to Files on simulator %s\n' "$1"
fi
