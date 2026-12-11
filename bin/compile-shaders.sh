#!/bin/bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FLUTTER_BIN="${FLUTTER_BIN:-$(command -v flutter)}"
FLUTTER_ROOT="$(cd "$(dirname "$FLUTTER_BIN")/.." && pwd)"
BUNDLE_SPEC="$ROOT/src/shaders/simple_mesh.shaderbundle.json"
OUTPUT="$ROOT/assets/shaders/simple_mesh.shaderbundle"

case "$(uname -s)" in
  Darwin) ENGINE_HOSTS=("darwin-arm64" "darwin-x64") ;;
  Linux) ENGINE_HOSTS=("linux-x64") ;;
  *) echo "Unsupported host for Flutter impellerc: $(uname -s) $(uname -m)" >&2; exit 1 ;;
esac

IMPELLERC=""
for ENGINE_HOST in "${ENGINE_HOSTS[@]}"; do
  CANDIDATE="$FLUTTER_ROOT/bin/cache/artifacts/engine/$ENGINE_HOST/impellerc"
  if [ -x "$CANDIDATE" ]; then
    IMPELLERC="$CANDIDATE"
    break
  fi
done

if [ ! -x "$IMPELLERC" ]; then
  echo "impellerc not found under: $FLUTTER_ROOT/bin/cache/artifacts/engine" >&2
  echo "Run 'flutter precache' for this Flutter install, or set FLUTTER_BIN." >&2
  exit 1
fi

# Anchor a possibly-relative directory to the caller's working directory so
# that neither mktemp parent below can stay relative: a relative path (e.g.
# CHECK_BUNDLE=1 TMPDIR=. run from outside the repository) would resolve
# against $ROOT once the script cd's below, stranding the directory in the
# caller's cwd.  A trailing slash (macOS TMPDIR carries one) is tolerated by
# the raw join.  This must run before any cd.
abs_dir() {
  case "$1" in
    /*) printf '%s' "$1" ;;
    *) printf '%s' "${PWD%/}/$1" ;;
  esac
}

if [[ "${CHECK_BUNDLE:-0}" == 1 ]]; then
  if [[ ! -f "$OUTPUT" ]]; then
    echo "Compiled shader bundle is missing: $OUTPUT" >&2
    exit 1
  fi
  work="$(mktemp -d "$(abs_dir "${TMPDIR:-/tmp}")/.simple-mesh.XXXXXX")"
else
  mkdir -p "$(dirname "$OUTPUT")"
  work="$(mktemp -d "$(abs_dir "$(dirname "$OUTPUT")")/.simple-mesh.XXXXXX")"
fi
trap 'rm -rf "$work"' EXIT

cd "$ROOT"
candidate="$work/simple_mesh.shaderbundle"

"$IMPELLERC" \
  --runtime-stage-metal \
  --runtime-stage-gles \
  --runtime-stage-gles3 \
  --runtime-stage-vulkan \
  "--sl=$candidate" \
  "--shader-bundle=$(cat "$BUNDLE_SPEC")"

if ! cmp -s "$candidate" "$OUTPUT"; then
  if [[ "${CHECK_BUNDLE:-0}" == 1 ]]; then
    echo "Compiled shader bundle differs from $OUTPUT" >&2
    exit 1
  fi
  mv "$candidate" "$OUTPUT"
fi

sources=(src/shaders/simple_mesh.vert src/shaders/simple_mesh.frag
         src/shaders/simple_mesh.shaderbundle.json assets/shaders/simple_mesh.shaderbundle)
if command -v sha256sum >/dev/null; then
  sha256sum "${sources[@]}" > "$work/sources.sha256"
else
  shasum -a 256 "${sources[@]}" > "$work/sources.sha256"
fi
if [[ "${CHECK_BUNDLE:-0}" == 1 ]]; then
  if ! cmp -s "$work/sources.sha256" "$OUTPUT.sha256"; then
    echo "Shader bundle stamp differs from $OUTPUT.sha256" >&2
    previous="$OUTPUT.sha256"
    if [[ ! -f "$previous" ]]; then
      previous=/dev/null
    fi
    diff -u "$previous" "$work/sources.sha256" >&2 || true
    exit 1
  fi
else
  mv "$work/sources.sha256" "$OUTPUT.sha256"
fi

echo "Compiled shader bundle: $OUTPUT"
