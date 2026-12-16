#!/bin/sh
# Build the checked-in Android engine source for Apple Silicon iOS and iOS Simulator.
set -eu

ios_dir=$(cd "$(dirname "$0")/.." && pwd)
source_dir="$ios_dir/../app/src/main/cpp/llama.cpp"
build_dir="${LUMALOCAL_LLAMA_BUILD_DIR:-$ios_dir/.build/llama}"
output="$ios_dir/Frameworks/llama.xcframework"
cmake="${CMAKE:-cmake}"

if [ -f "$output/Info.plist" ]; then
    printf 'Using existing %s\n' "$output"
    exit 0
fi

mkdir -p "$build_dir/headers" "$ios_dir/Frameworks"
cp "$source_dir/include/llama.h" "$build_dir/headers/"
cp "$source_dir"/ggml/include/*.h "$build_dir/headers/"
cat > "$build_dir/headers/module.modulemap" <<'MODULE'
module llama {
    header "llama.h"
    export *
}
MODULE

for sdk in iphonesimulator iphoneos; do
    sdk_path=$(xcrun --sdk "$sdk" --show-sdk-path)
    "$cmake" -S "$source_dir" -B "$build_dir/$sdk" -G "Unix Makefiles" \
        -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$sdk_path" \
        -DCMAKE_OSX_DEPLOYMENT_TARGET=17.0 -DCMAKE_OSX_ARCHITECTURES=arm64 \
        -DCMAKE_BUILD_TYPE=Release -DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY \
        -DBUILD_SHARED_LIBS=OFF -DLLAMA_BUILD_APP=OFF -DLLAMA_BUILD_COMMON=OFF \
        -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_TOOLS=OFF \
        -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_MTMD=OFF -DGGML_METAL=OFF \
        -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_BLAS=OFF
    "$cmake" --build "$build_dir/$sdk" --target llama --parallel "${LUMALOCAL_BUILD_JOBS:-4}"
    xcrun libtool -static -o "$build_dir/$sdk/libllama.a" \
        "$build_dir/$sdk/src/libllama.a" "$build_dir/$sdk"/ggml/src/libggml*.a
done

xcodebuild -create-xcframework \
    -library "$build_dir/iphonesimulator/libllama.a" -headers "$build_dir/headers" \
    -library "$build_dir/iphoneos/libllama.a" -headers "$build_dir/headers" \
    -output "$output"
