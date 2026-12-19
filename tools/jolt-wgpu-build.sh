#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# Each cargo invocation has its own foreground watchdog, including from bb.
if [[ -f "$HOME/.cargo/env" ]]; then source "$HOME/.cargo/env"; fi
watchdog=$(command -v timeout || command -v gtimeout) || { echo 'timeout (coreutils) is required' >&2; exit 1; }
case $(uname -s) in
  Darwin) platform=macos; extension=dylib ;;
  Linux) platform=linux; extension=so ;;
  *) echo 'wgpu build supports macOS and Linux (headless only)' >&2; exit 1 ;;
esac
crate="$PWD/native/jolt-wgpu"
destination="$PWD/build/native/$platform/jolt-wgpu/lib"
mode=""
layout2=false
for arg in "$@"; do
  case "$arg" in
    --layout-2) layout2=true ;;
    build|probe)
      if [[ -n "$mode" ]]; then
        echo 'usage: jolt-wgpu-build.sh [build|probe] [--layout-2]' >&2
        exit 1
      fi
      mode="$arg"
      ;;
    *)
      echo 'usage: jolt-wgpu-build.sh [build|probe] [--layout-2]' >&2
      exit 1
      ;;
  esac
done
mode=${mode:-build}

if [[ "$layout2" == true ]]; then
  lib_name="libjolt_wgpu_layout2.$extension"
  prod_features=(--features layout-2)
  test_features=(--features layout-2,test-readback,test-panic)
  demo_features=(--features layout-2,test-readback)
else
  lib_name="libjolt_wgpu.$extension"
  prod_features=()
  test_features=(--features test-readback,test-panic)
  demo_features=(--features legacy-abi,test-readback)
fi

"$watchdog" 300 cargo build --release --locked ${prod_features[@]+"${prod_features[@]}"} --manifest-path "$crate/Cargo.toml"
mkdir -p "$destination"
cp "$crate/target/release/libjolt_wgpu.$extension" "$destination/$lib_name"
# The demos still use the feature-gated predecessor image.
"$watchdog" 300 cargo build --release --locked ${demo_features[@]+"${demo_features[@]}"} --manifest-path "$crate/Cargo.toml"
mkdir -p "$destination/demo"
cp "$crate/target/release/libjolt_wgpu.$extension" "$destination/demo/$lib_name"
# Restore the release target to the production feature set for export checks below.
"$watchdog" 300 cargo build --release --locked ${prod_features[@]+"${prod_features[@]}"} --manifest-path "$crate/Cargo.toml"
expected_exports="$crate/exports.darwin"
abi_symbols=8
if [[ "$layout2" == true ]]; then
  expected_exports="$crate/exports-legacy.darwin"
  abi_symbols=22
fi
if [[ "$platform" == linux ]]; then
  # Linux has SURF_HEADLESS; the SDL/AppKit window shim is macOS-only.
  if [[ "$mode" == probe ]]; then
    "$watchdog" 300 cargo test -p jolt-wgpu --locked ${test_features[@]+"${test_features[@]}"} --manifest-path "$crate/Cargo.toml" -- --nocapture
    symbols=$(mktemp)
    expected=$(mktemp)
    trap 'rm -f "$symbols" "$expected"' EXIT
    nm -D --defined-only "$destination/$lib_name" | awk '{print $3}' | LC_ALL=C sort > "$symbols"
    sed 's/^_//' "$expected_exports" | LC_ALL=C sort > "$expected"
    diff -u "$expected" "$symbols"
    echo 'W0A_CHECK {"check":"headless_readback","status":"pass","real_window_tested":false}'
    printf 'W0A_CHECK {"check":"exports","status":"pass","abi":%s,"total":%s}\n' "$abi_symbols" "$abi_symbols"
  fi
  exit 0
fi
mkdir -p "$PWD/build/native/macos/jolt-sdl3"
"$watchdog" 60 clang -dynamiclib -fobjc-arc $(pkg-config --cflags sdl3) \
  native/jolt-sdl3/shim.m $(pkg-config --libs sdl3) -framework Cocoa \
  -o "$PWD/build/native/macos/jolt-sdl3/libjolt_sdl3.dylib"
if [[ "$mode" == probe ]]; then
  "$watchdog" 300 cargo test -p jolt-wgpu --locked ${test_features[@]+"${test_features[@]}"} --manifest-path "$crate/Cargo.toml" -- --nocapture
  symbols=$(mktemp)
  trap 'rm -f "$symbols"' EXIT
  nm -gUj "$destination/$lib_name" | LC_ALL=C sort > "$symbols"
  # Rust also exports four objc2 registration globals from raw-window-metal.
  # The linker unions its compiler-generated export list with our ABI list.
  # Keep those runtime globals explicit; reject every other additional symbol.
  expected=$(mktemp)
  trap 'rm -f "$symbols" "$expected"' EXIT
  {
    cat "$expected_exports"
    printf '%s\n' ___CLASS_RawWindowMetalLayer ___DROP_FLAG_OFFSET_RawWindowMetalLayer ___IVAR_OFFSET_RawWindowMetalLayer ___REGISTER_CLASS_RawWindowMetalLayer
  } | LC_ALL=C sort > "$expected"
  diff -u "$expected" "$symbols"
  echo 'W0A_CHECK {"check":"window_attach_present_e2e","status":"W2-demo-gated","implemented":["AppKit-retain-attach","acquire-submit-present","resize-depth","suboptimal-reconfigure","outdated-reconfigure","lost-detach-attach"],"real_window_tested":false}'
  printf 'W0A_CHECK {"check":"exports","status":"pass","abi":%s,"runtime":4,"total":%s}\n' "$abi_symbols" "$((abi_symbols + 4))"
  cat "$symbols"
fi
