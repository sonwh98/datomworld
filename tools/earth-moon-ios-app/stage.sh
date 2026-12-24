#!/usr/bin/env bash
# Stages the portable program's runtime into an app bundle root (any directory
# laid out like one), flat, as iOS lays out resources:
#
#   petite.boot, scheme.boot   the Chez tpb64l boot files, beside the executable
#   jolt/                      the pinned Jolt source runtime: host/chez plus the
#                              loader's install roots (jolt-core, stdlib,
#                              compatibility, vendor/*/src, irregex)
#   project/                   deps.edn, src/{jolt,cljc,clj}, the host driver
#                              demo/earth_moon_ios.jolt, and texture assets
#
# ios/Native/dao_chez.c (dao_ios_run) locates all of it relative to the bundle
# root. Xcode's build phase for the app calls this with the built .app; the
# command-line probe calls it with a plain directory.
#
# Usage: tools/earth-moon-ios-app/stage.sh <bundle root>
# Env:   CHEZ_IOS_ROOT (default /tmp/chez-ios-src), JOLT_HOME (default build/tools/jolt)
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
DEST=${1:?usage: stage.sh <bundle root>}
CHEZ=${CHEZ_IOS_ROOT:-/tmp/chez-ios-src}
JOLT=${JOLT_HOME:-$ROOT/build/tools/jolt}
PIN=$(grep -m1 ':sha ' "$ROOT/jolt-toolchain.edn" | sed 's/.*:sha "\([0-9a-f]*\)".*/\1/')

for f in "$CHEZ/tpb64l/boot/tpb64l/petite.boot" "$CHEZ/tpb64l/boot/tpb64l/scheme.boot" \
         "$JOLT/host/chez/cli.ss" "$JOLT/vendor/irregex/irregex.scm"; do
  [[ -f "$f" ]] || { echo "IOS_STAGE missing $f (run toolchain.sh / bb bootstrap:jolt)" >&2; exit 2; }
done
actual=$(git -C "$JOLT" rev-parse HEAD)
[[ "$actual" == "$PIN" ]] || {
  echo "IOS_STAGE jolt checkout $actual is not the pinned $PIN (run bb bootstrap:jolt)" >&2; exit 2; }

mkdir -p "$DEST"
rm -rf "$DEST/jolt" "$DEST/project" "$DEST/petite.boot" "$DEST/scheme.boot"
mkdir -p "$DEST/jolt" "$DEST/project/src"

# -L: the build tree keeps the boot files as symlinks into the source tree.
cp -L "$CHEZ/tpb64l/boot/tpb64l/petite.boot" "$CHEZ/tpb64l/boot/tpb64l/scheme.boot" "$DEST/"

# Exactly the loader's install roots and the Chez host; nothing of the other
# backends (gambit, guile) is loaded at runtime.
for d in host/chez jolt-core stdlib compatibility vendor/fs/src vendor/process/src \
         vendor/cli/src vendor/grenadine/src vendor/grenadine-generated vendor/irregex; do
  [[ -d "$JOLT/$d" ]] || { echo "IOS_STAGE missing jolt dir $d" >&2; exit 2; }
  mkdir -p "$DEST/jolt/$(dirname "$d")"
  rsync -a --exclude='.git*' "$JOLT/$d/" "$DEST/jolt/$d/"
done

printf '{:paths ["mobile" "src/jolt" "src/cljc" "src/clj"] :aliases {:jolt {}}}\n' > "$DEST/project/deps.edn"
for d in jolt cljc clj; do
  mkdir -p "$DEST/project/src/$d"
  rsync -a --exclude='.git*' "$ROOT/src/$d/" "$DEST/project/src/$d/"
done
mkdir -p "$DEST/project/mobile/dao/host"
cp "$ROOT/tools/earth-moon-mobile/dao/host/hash.jolt" "$DEST/project/mobile/dao/host/"
cp "$ROOT/demo/earth_moon_ios.jolt" "$DEST/project/"

# Real Earth/Moon maps when they have been converted (bb assets:earth-moon-rgba);
# otherwise the driver's procedural fallback. Either way it reports which.
if [[ -f "$ROOT/build/assets/earth_1024.rgba" && -f "$ROOT/build/assets/moon_512.rgba" ]]; then
  mkdir -p "$DEST/project/assets"
  cp "$ROOT/build/assets/earth_1024.rgba" "$ROOT/build/assets/moon_512.rgba" "$DEST/project/assets/"
fi

# The loader's AOT cache, when warm.sh has produced one: the same runtime
# compiled the driver's require closure into it (see warm.sh for why a cache
# warmed elsewhere still hits here). dao_chez.c copies it somewhere writable.
WARM="$ROOT/build/ios-app-toolchain/aot-cache"
rm -rf "$DEST/jolt-aot-cache"
if [[ -d "$WARM" ]]; then
  mkdir -p "$DEST/jolt-aot-cache"
  rsync -a "$WARM/" "$DEST/jolt-aot-cache/"
fi

echo "IOS_STAGE PASS root=$DEST jolt=${actual:0:8} files=$(find "$DEST/jolt" "$DEST/project" -type f | wc -l | tr -d ' ') aot-cache=$([[ -d "$DEST/jolt-aot-cache" ]] && find "$DEST/jolt-aot-cache" -name '*.so' | wc -l | tr -d ' ' || echo none)"
