## Report — fix round 8b

### Item 1 — script working directory

The final lines of `bin/compile-shaders.sh` that build the working directory (both `mktemp` parents now pass through `abs_dir`, which anchors a relative path to the caller's `$PWD` before any `cd`; the raw join tolerates macOS's trailing-slash `TMPDIR`):

```bash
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
```

Bash 3.2 only: `case`, `printf`, `${PWD%/}`, one function — no arrays, no `[[ ]]` inside the helper. With `TMPDIR=.` from outside the repo, `work` becomes `<caller-cwd>/.simple-mesh.XXXXXX` as an absolute string, so the impellerc output path and the exit trap both resolve correctly after `cd "$ROOT"`.

### Item 2 — preflight + scan

**Preflighted** (`src/cljs/dao/postgraphics/web/canvas.cljs`, in the preflight loop of `submit-software!`, both before the blit and inside the same guard that determines what gets painted — singular-transform and empty-instances draws are elided at paint time):

1. Every `:draw/path` draw now runs `v/check-path-segments!` on `(:segments op)` — the reused validator, no new one (`canvas.cljs:431-435`).
2. **Scan finding, same kind, fixed:** `apply-clips!`'s `:path` stencil-clip branch indexes segments with the same bare `nth` as `trace-path!` — a direct `:stencil-clips` clip with `[:line-to 4]` threw post-blit. It's preflighted with the same validator on `(get-in clip [:op :segments])`, one line inside the existing stencil-clip `doseq` that already affine-checks clip matrices (`canvas.cljs:419-423`). Lowering validates `:clip/push-path` segments with the same validator (`lowering.cljc:972`), so no lowered frame can newly fail.

**Scan findings, not fixed (ledger):**

- `paint-text!` → `font/path-glyph-placements` → `polyline-segments` (`font.cljc:522`): a directly supplied text `:path` with non-sequence points (e.g. `:path [5 7]` instead of a sequence of points) throws at `(first prev)` after the blit. Lowering rejects this (`"draw/text :path must have >= 2 [x y] points"`, `lowering.cljc:584`), so only direct supply is exposed. Closing it needs a new point-list check (sequence + count + every `v/vec2?`, on the draw-or-op `:path`) — larger than one line of the same kind.
- `stroke-current-path!` (`canvas.cljs:221-222`): `(name (get op :stroke-join :bevel))` and the `:stroke-cap` sibling throw on non-keyword/string values (e.g. `:stroke-join 5`) after the blit. No existing validator for those two fields — ledger.

**Checked, already safe:**

- `paint-2d-draw!` / `paint-text!` `(nth m …)` matrix reads: any painted draw must first pass `(not (singular-2d-transform? model-m))` at preflight; that call rejects projective 16-vectors with the 2D-affine message and throws on short vectors — both before the blit. A nil `model-m` passes, but `nth` on nil returns nil and Canvas2D ignores the resulting non-finite transform — no throw.
- `stroke-current-path!` dash handling: `:stroke-dash`/`:stroke-dash-offset` are already preflighted, and `path/dash-phase` self-validates its inputs.
- Rect destructuring in `paint-2d-draw!` (`:rect`, `:center`), `apply-clips!` (`:rect` clips, oriented-rect): malformed/nil fields reach Canvas2D as non-finite arguments, which the platform ignores; `image-fit-rect` divisions yield Infinity, not throws. `paint-text!`'s `:align` `case` has a default arm.

### Tests added (`test/dao/postgraphics/web/canvas_test.cljs`)

1. `submit-software-refuses-malformed-path-segments-before-blitting` — direct `:draw/path` with `[[:move-to 0 0] [:line-to 4]]`: reason `:validation-failure`, message `draw/path has an invalid segment…`, canvas call log empty.
2. `submit-software-refuses-malformed-path-clip-before-blitting` — direct `:draw-2d` fill-rect with a `:clip/kind :path` stencil clip carrying the same malformed segments: same assertions.

### Verification output

1. `bash -n bin/compile-shaders.sh` — no output, exit 0.
2. `git diff --check` — no output, exit 0 (clean).
3. `git status --short` — identical to the pre-round listing: the rounds 3–7c modified set plus `.gitattributes` and the two pre-existing `.jolt/cpcache/*.edn` untracked entries. This round touched only three files, all already in that set; nothing added, nothing under `.jolt/` or `assets/` modified by me (the bundle and its `.sha256` remain as rounds 3–7c left them; `git status` shows no new deviation).

### Files changed in this round

- `bin/compile-shaders.sh`
- `src/cljs/dao/postgraphics/web/canvas.cljs`
- `test/dao/postgraphics/web/canvas_test.cljs`

---
Session-ID: glm-5.3-flash session 24d1b06e-0c70-46ea-91d9-03b29add5e54
