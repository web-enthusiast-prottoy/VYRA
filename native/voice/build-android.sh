#!/bin/sh
# Rust 1.101.0 with aarch64-linux-android and x86_64-linux-android targets, NDK r28c.
set -eu
cd "$(dirname "$0")"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the Android NDK directory}"
llvm=$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin)
revision=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
if [ ! -d tinyasr/.git ]; then
    git clone --filter=blob:none --no-checkout https://github.com/dkaraush/tinyasr tinyasr
fi
# Fetch source only. The model files are installed separately on the phone.
git -C tinyasr checkout "$revision" -- Cargo.toml LICENSE README.md src
git -C tinyasr diff --exit-code "$revision" -- Cargo.toml LICENSE README.md src

export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$llvm/aarch64-linux-android28-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$llvm/x86_64-linux-android28-clang"
export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,--build-id=sha1"
cargo build --locked --release --target aarch64-linux-android --target x86_64-linux-android

install -d ../../app/src/main/jniLibs/arm64-v8a ../../app/src/debug/jniLibs/x86_64
install -m 644 target/aarch64-linux-android/release/libvyra_voice.so ../../app/src/main/jniLibs/arm64-v8a/
install -m 644 target/x86_64-linux-android/release/libvyra_voice.so ../../app/src/debug/jniLibs/x86_64/
