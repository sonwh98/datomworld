#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
# No host linker settings leak into macOS builds. Override for other SDK installs.
sdk=${ANDROID_HOME:-"$HOME/.local/share/mise/installs/android-sdk/1.0"}
ndk=${ANDROID_NDK_HOME:-"$sdk/ndk/27.0.12077973"}
if [[ ! -d "$ndk" && -z "${ANDROID_NDK_HOME:-}" ]]; then
  ndk="$HOME/.local/share/mise/installs/android-sdk/1.0/ndk/27.0.12077973"
fi
case $(uname -s) in
  Darwin) host=darwin-x86_64 ;;
  Linux) host=linux-x86_64 ;;
  *) echo 'Unsupported NDK build host' >&2; exit 1 ;;
esac
# API 28 covers wgpu's Android hardware-buffer symbols; the probe AVD is API 36.
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$ndk/toolchains/llvm/prebuilt/$host/bin/aarch64-linux-android28-clang"
test -x "$CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"
cargo build --release --locked --target aarch64-linux-android "$@"
