#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# Each cargo invocation has its own foreground watchdog, including from bb.
if [[ -f "$HOME/.cargo/env" ]]; then source "$HOME/.cargo/env"; fi
watchdog=$(command -v timeout || command -v gtimeout) || { echo 'timeout (coreutils) is required' >&2; exit 1; }
[[ $(uname -s) == Darwin ]] || { echo 'W0a build currently targets macOS only' >&2; exit 1; }
crate="$PWD/native/jolt-wgpu"
destination="$PWD/build/native/macos/jolt-wgpu/lib"
mode=${1:-build}
[[ "$mode" == build || "$mode" == probe ]] || { echo 'usage: jolt-wgpu-build.sh build|probe' >&2; exit 1; }
"$watchdog" 300 cargo build --release --locked --manifest-path "$crate/Cargo.toml"
mkdir -p "$destination"
cp "$crate/target/release/libjolt_wgpu.dylib" "$destination/libjolt_wgpu.dylib"
# The demo uses a separate feature-gated image; production's 18-symbol ABI is unchanged.
"$watchdog" 300 cargo build --release --locked --features test-readback --manifest-path "$crate/Cargo.toml"
mkdir -p "$destination/demo" "$PWD/build/native/macos/jolt-sdl3"
cp "$crate/target/release/libjolt_wgpu.dylib" "$destination/demo/libjolt_wgpu.dylib"
# Restore the release target to the production feature set for export checks below.
"$watchdog" 300 cargo build --release --locked --manifest-path "$crate/Cargo.toml"
"$watchdog" 60 clang -dynamiclib -fobjc-arc $(pkg-config --cflags sdl3) \
  native/jolt-sdl3/shim.m $(pkg-config --libs sdl3) -framework Cocoa \
  -o "$PWD/build/native/macos/jolt-sdl3/libjolt_sdl3.dylib"
if [[ "$mode" == probe ]]; then
  "$watchdog" 300 cargo test -p jolt-wgpu --locked --features test-readback,test-panic --manifest-path "$crate/Cargo.toml" -- --nocapture
  symbols=$(mktemp)
  trap 'rm -f "$symbols"' EXIT
  nm -gUj "$destination/libjolt_wgpu.dylib" | LC_ALL=C sort > "$symbols"
  # Rust also exports four objc2 registration globals from raw-window-metal.
  # The linker unions its compiler-generated export list with our ABI list.
  # Keep those runtime globals explicit; reject every other additional symbol.
  expected=$(mktemp)
  trap 'rm -f "$symbols" "$expected"' EXIT
  {
    cat "$crate/exports.darwin"
    printf '%s\n' ___CLASS_RawWindowMetalLayer ___DROP_FLAG_OFFSET_RawWindowMetalLayer ___IVAR_OFFSET_RawWindowMetalLayer ___REGISTER_CLASS_RawWindowMetalLayer
  } | LC_ALL=C sort > "$expected"
  diff -u "$expected" "$symbols"
  echo 'W0A_CHECK {"check":"window_attach_present_e2e","status":"W2-demo-gated","implemented":["AppKit-retain-attach","acquire-submit-present","resize-depth","suboptimal-reconfigure","outdated-reconfigure","lost-detach-attach"],"real_window_tested":false}'
  echo 'W0A_CHECK {"check":"exports","status":"pass","abi":18,"runtime":4,"total":22}'
  echo "Production exports: 18 jolt_wgpu symbols + 4 objc2 runtime globals = 22"
  cat "$symbols"
fi
