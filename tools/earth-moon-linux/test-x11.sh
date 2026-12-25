#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
if ! pkg-config --exists x11 xtst; then
  echo 'X11 fixture requires x11 and xtst development files' >&2
  exit 3
fi
if [[ -f build/tools/jolt-env.sh ]]; then . build/tools/jolt-env.sh; fi
: "${JOLT_HOME:?Run bb bootstrap:jolt or set JOLT_HOME}"
export JOLT_SDL3_LIBRARY="${JOLT_SDL3_LIBRARY:-$PWD/build/native/linux/jolt-x11/libjolt_x11.so}"
if [[ ! -f "$JOLT_SDL3_LIBRARY" ]]; then
  echo 'Run bb build:jolt-wgpu to build the X11 shell' >&2
  exit 3
fi
fixture=$(mktemp -d)
trap 'rm -rf "$fixture"' EXIT
timeout 30 "${CC:-cc}" -shared -fPIC -Wall -Wextra $(pkg-config --cflags x11 xtst) \
  tools/earth-moon-linux/x11_fixture.c $(pkg-config --libs x11 xtst) -o "$fixture/inject.so"
timeout 120 xvfb-run -a -s '-screen 0 1280x800x24' "$JOLT_HOME/bin/jolt" -Srepro -M:jolt \
  tools/earth-moon-linux/x11_fixture.jolt "$fixture/inject.so"
