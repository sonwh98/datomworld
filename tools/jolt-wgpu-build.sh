#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# Each cargo invocation has its own foreground watchdog, including from bb.
if [[ -f "$HOME/.cargo/env" ]]; then source "$HOME/.cargo/env"; fi
watchdog=$(command -v timeout || command -v gtimeout) || { echo 'timeout (coreutils) is required' >&2; exit 1; }
case $(uname -s) in
  Darwin) platform=macos; extension=dylib ;;
  Linux) platform=linux; extension=so ;;
  *) echo 'wgpu build supports macOS and Linux' >&2; exit 1 ;;
esac
crate="$PWD/native/jolt-wgpu"
destination="$PWD/build/native/$platform/jolt-wgpu/lib"
mode=""
for arg in "$@"; do
  case "$arg" in
    build|probe)
      if [[ -n "$mode" ]]; then
        echo 'usage: jolt-wgpu-build.sh [build|probe]' >&2
        exit 1
      fi
      mode="$arg"
      ;;
    *)
      echo 'usage: jolt-wgpu-build.sh [build|probe]' >&2
      exit 1
      ;;
  esac
done
mode=${mode:-build}

lib_name="libjolt_wgpu.$extension"
test_features=(--features test-readback,test-panic)
"$watchdog" 300 cargo build --release --locked --manifest-path "$crate/Cargo.toml"
mkdir -p "$destination"
cp "$crate/target/release/libjolt_wgpu.$extension" "$destination/$lib_name"
mkdir -p "$destination/demo"
cp "$crate/target/release/libjolt_wgpu.$extension" "$destination/demo/$lib_name"
expected_exports="$crate/exports.darwin"
abi_symbols=8
if [[ "$platform" == linux ]]; then
  x11_destination="$PWD/build/native/linux/jolt-x11"
  if pkg-config --exists x11 && printf '%s\n' '#include <X11/Xlib.h>' '#include <X11/XKBlib.h>' \
      'int main(void) { XSetIOErrorExitHandler(0, 0, 0); return 0; }' |
      "$watchdog" 15 "${CC:-cc}" $(pkg-config --cflags x11) -x c - \
        $(pkg-config --libs x11) -o /dev/null >/dev/null 2>&1; then
    mkdir -p "$x11_destination"
    "$watchdog" 60 "${CC:-cc}" -shared -fPIC -pthread -O2 -Wall -Wextra $(pkg-config --cflags x11) \
      native/jolt-x11/x11_shell.c $(pkg-config --libs x11) -o "$x11_destination/libjolt_x11.so"
  else
    echo 'X11 development files unavailable. Built headless support.'
  fi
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
