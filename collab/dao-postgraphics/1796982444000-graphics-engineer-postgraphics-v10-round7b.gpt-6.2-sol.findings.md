Completed-GMT: 2026-12-11 09:48:29 GMT  
Completed-Local: 2026-12-11 16:48:29 Asia/Ho_Chi_Minh

Changed only [bin/compile-shaders.sh](/Users/sto/workspace/wt-postgraphics-v10-mergefix/bin/compile-shaders.sh:30). Check mode uses the system temporary directory and reports a missing bundle explicitly. Normal build behavior is unchanged.

```bash
if [[ "${CHECK_BUNDLE:-0}" == 1 ]]; then
  if [[ ! -f "$OUTPUT" ]]; then
    echo "Compiled shader bundle is missing: $OUTPUT" >&2
    exit 1
  fi
  work="$(mktemp -d "${TMPDIR:-/tmp}/.simple-mesh.XXXXXX")"
else
  mkdir -p "$(dirname "$OUTPUT")"
  work="$(mktemp -d "$(dirname "$OUTPUT")/.simple-mesh.XXXXXX")"
fi
trap 'rm -rf "$work"' EXIT
```

| Verification | Actual result |
|---|---|
| `bash -n bin/compile-shaders.sh` and `git diff --check` | Both exited `0`. |
| `CHECK_BUNDLE=1 bin/compile-shaders.sh` | Exited `0`. Both checksums matched before and after. |
| `ls -A assets/shaders` before and after | Both listed only `simple_mesh.shaderbundle` and `simple_mesh.shaderbundle.sha256`. |
| Missing-bundle check in a temporary copy | Printed `Compiled shader bundle is missing: …/assets/shaders/simple_mesh.shaderbundle` and exited `1`. The copy’s `assets/` directory remained absent. |
| `git status --short assets/ native/` | Printed the pre-existing ` M assets/shaders/simple_mesh.shaderbundle.sha256` before and after. No native entries. |
| `shasum -a 256 -c assets/shaders/simple_mesh.shaderbundle.sha256` | All four entries reported `OK`. |

SHA-256 values, unchanged before and after:

```text
06237a7f65dc3b3868ee710f083fd73e9ae27bf83c60fabbf9fc4a741eec92d2  simple_mesh.shaderbundle
7d4cc2877696b224814c41dc9d0234fa93a69b8d00ef7a0c8dfbf438f83f80bb  simple_mesh.shaderbundle.sha256
```

Nothing under `assets/` or `native/` changed in this round.

---
Session-ID: codex thread 01a26314-55cd-7963-aa67-57ca83433e0f
Usage: {"input_tokens": 57651441, "cached_input_tokens": 56700032, "cache_write_input_tokens": 0, "output_tokens": 87515, "reasoning_output_tokens": 20825}
