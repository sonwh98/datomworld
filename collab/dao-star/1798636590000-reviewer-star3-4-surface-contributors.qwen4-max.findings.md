Completed-GMT: 2026-12-30 (clock time unreadable — see note)
Completed-Local: 2026-12-30 (Asia/Ho_Chi_Minh +07; clock time unreadable — see note)

Clock note: this session has no shell tool, and `web_fetch` (timeapi.io) was declined by the non-interactive plan-mode runtime, so no live HH:MM:SS reading was obtainable. The date is the session date; a lower bound is the brief's `Created-GMT: 2026-12-30 13:16:30`. I did not invent a time.

# Review: `star3-4` — Downstream Pixel / Shader Contributor Contract

**Branch:** `feat/star3-4-surface-contributors` @ base `3940cdbea` (worktree `/Users/sto/workspace/datomworld-star3-4`)
**Implementer:** codex / gpt-6.2-sol, thread `01a2c703-b9a5-7610-b218-79dfe69e01ed`
**Reviewer:** qwen4-max (cross-family, read-only). I did not open any peer review output.

## Method & limits (honesty declaration)

- **No gate was executed by me.** This run has no shell, is in plan mode, and the brief is read-only. All test results below are **reported by the implementer and corroborated statically or from verbatim log output — not re-verified by me.**
- **Diff-of-record substitute:** reads of the main repo's git dir (`/Users/sto/workspace/datomworld/.git/...`) were declined by the runtime, so no `git diff` against master was possible. Instead: (a) the frozen conversation-start git snapshot and the engineer's final `git status --short` (log line 296) both show exactly `M src/cljc/yang/gui.cljc` + new `surface.cljc` / `surface_test.cljc`; (b) the engineer log embeds a real intermediate `git diff -- src/cljc/yang/gui.cljc` (line 138, blobs `e017b2612→24ee1e553`) whose six hunks I matched against the final file; (c) I read the final files directly. One evolution between that snapshot and the final tree: `surface-metadata`'s host-callable check moved from the pre-existing `contains-function?` (`fn?`-based, gui.cljc:480) to an inline `ifn?`-based check — strictly broader (catches CLJ vars; the CLJ-only `#'identity` test pins this).
- Files read in full: `surface.cljc` (659 lines), `surface_test.cljc` (395 lines), the star3-4 design sections, both dispatch prompts, the engineer log's verdict and verification blocks. Cross-checked upstream: `dao/postgraphics/uast.cljc` (`admit` :1626, `evaluate` :2604, `:key :graph` = `world/address` :1614), `yang/postgraphics/wgpu/uast.cljc` (`compile-wgsl` :2786, `lower-wgsl` :2646, `validate-basis-and-pins` :2554, `verify-local-admission` :1140, `pack-uniforms` :613), `dao/nao/wgpu/command.cljc` (`blob-max` :15, `valid?`/`normalize` schema :300–549), `dao/postgraphics/world.cljc` (`digest`/`address` :262–270), `dao/postgraphics/raster.cljc` (sRGB transfers :15–33), `dao/postgraphics/math.cljc` (`mfloor`/`mabs`, `transform-point` :403), `yang/html.cljc` (`render-surface` :3941–4170, `render` :4366), `yang/gui.cljc` (all surface sites + `interaction`/`add-region`/`compile`).

## Checklist results

### 1. Purity, portability, scope — PASS
- `surface.cljc`: zero `array-map`, zero `atom`/`volatile!`/`swap!`/`reset!` (grep-verified); only pure defs and constants. All three reader conditionals (:63, :72, :355) are `#?(:cljd Object :jolt Exception :cljs :default :clj Exception)` — `:cljd` first. Test file conditionals likewise `:cljd`-first. New gui code is pure (`tree-seq`, `into`, `ex-info`); the touched `compile` catch keeps `:cljd` first.
- **Disjointness:** `software.cljc`, `draw2d.cljc`, `html.cljc` are absent from both git-status sources — untouched. `yang.html`'s `:gui/surface` support is pre-existing and was consumed, not modified.

### 2. Gate (1) — Negative contract & semantic slot — PASS
- `:gui/surface` → `surface-box` (gui.cljc:2282) + `add-region` (:678) emits `:meta/region` with logical `:rect [0 0 w h]` and `:op/meta` carrying only `:node-id`/`:surface/kind`/`:surface/data` + interaction policies (:2254–2271). No `:view/surface`, no `:foreign/id`/`:attachment/generation` — the test asserts both absences over the whole world.
- Forbidden-key audit (:2248–2251) is a **superset** of the brief's list (adds `:foreign/id`, `:foreign/surface`, `:attachment/generation`), walks the entire authored attrs+children tree, and refuses with a deterministic typed diagnostic (`:dao.gui/invalid-surface-slot`, `:keys` sorted by `str`; repeat-compile equality asserted). Host callables refused via `ifn?` minus coll/keyword/symbol — catches functions **and vars**. `compile`'s catch (:2933–2939) special-cases this kind so the refusal is a clean typed diagnostic, not an `:exception` dump. 157 assertions in `negative-contract` (per-test Jolt breakdown, log line 292).

### 3. Gate (2) — UAST contributor, manifests, GPU + oracle parity — PASS
- Separate semantic/lowering manifests with role check, content-pin verification (`manifest-id` :52 over `world/digest`), kind/semantic-id binding, schema checks (meaning, revisions, color space, straight alpha), and graph-coverage pin (`prepare-uast` :148–209). Mismatch/role/pin/revision refusals all tested.
- **Re-admission never trusts flags:** `readmit` (:138) re-runs `uast/admit` on the graph even for `{:status :admitted}` inputs; the forged-admission and `:admitted? true` tests prove refusal. `lower-wgsl`'s own `verify-local-admission` re-admits a third time. The approval pin `[(get-in admitted [:key :graph]) manifest]` matches `validate-basis-and-pins`'s `[graph-addr manifest]` requirement exactly (both are `world/address` of the graph).
- GPU path goes through `compile-wgsl` → real WGSL + `:content-hash`/`:specialization-key`/`:layout`/`:bindings`; emitted commands match the `command.cljc` schema I read (program digest = BLAKE3 of UTF-8 source, revision pairs, generation arithmetic in `render-batch` :250) and are `command/valid?` + normalize-idempotent (asserted).
- Software oracle is independent (`uast/evaluate` at top-left pixel centers, :334), with its own `:software` pin; derivative ops pre-refused so the oracle is always evaluable. `verify-sdr-parity` (:359) is finite-only, quantized 8-bit, RGB ≤ 2 code values, **alpha exact** — no tautology: the pure suite compares hand-computed literal pixels against the oracle, and real GPU↔oracle parity ran on native Metal (below).

### 4. Gate (3) — Sealed buffer, texel mapping, HTML parity — PASS
- Single-owner custody: `:owner-id` match, `expected-id` stale check, strictly increasing u32 tick, byte-length `= 4·pw·ph`, dirty-rect bounds within `[0,pw)×[0,ph)` with later-patch-wins, immutable content-addressed seals chaining `:previous-id` (:399–491). All refusal paths tested (32 assertions).
- `local-position->texel` (:587–659): inverse affine → DPI → fit/letterbox/crop viewport → **half-open** `[max(0,vx), min(w,right))` intersection; `:top-left`/`:bottom-left` flip correct for texel, UV, and linear taps (flipped crop); nearest clamps to crop; linear returns texel-center coords + 4 taps summing to 1 (asserted < 1e-6); singular transform refused; presented/expected revision mismatch refused, including nil=nil. I re-derived the fixture expectations by hand (transform `[0 2 -2 0 10 20]` → local `[150 25]` → texel `[1 0]`; cover UV `[0 0.25]`; contain viewport at dpi 2; bottom-left corner clamp) — all consistent.
- HTML parity: the **same** tree compiles through `gui/compile` and `html/render` with zero `:yang.html/unsupported-gpu-node`; declarative hiccup contributor and mounted dual-attach (`data-dao-slot="k:heatmap"`, `data-dao-surface-mounted="true"`, fallback text) match the pre-existing `render-surface` paths I read.

## Findings

**MINOR-1 — "reproduced on 3940cdbea" claim lacks run evidence.** The engineer report states the 7 `dao.gui.layout-integration-test` golden-hash failures were reproduced on the base commit, but the log contains only two post-change runs (items 122/139) and no base checkout/stash/worktree/`cd ../datomworld` test run. **Static analysis independently exonerates this branch:** the failing digest hashes `{:window :scroll :fragment}` where `:fragment` comes from `draw2d/slice-programs` + `wgpu/lower-ui-fragment` (layout_integration_test.cljc:858–900) — files this branch does not touch; the fixture contains no `:gui/surface`; all six gui hunks are `:gui/surface`-specific or exception-path-specific; and the placement/layout assertions pass while only the fragment-dependent digest fails. The failures are therefore pre-existing at base with high confidence (plausibly the wgsl-3 specialize consolidation). Not a code defect; the orchestrator should confirm with one base run (command below) and route the golden re-pin to the owning lane.

**MINOR-2 — Affine convention unpinned and opposite to the codebase's.** `inverse-position` (surface.cljc:541) implements the CSS `matrix(a,b,c,d,e,f)` / row-vector convention (`x' = a·x + c·y + tx`), while `dao.postgraphics.math/transform-point` (:403) uses `x' = m00·x + m01·y + tx`. The function is self-consistent and tested, but a caller serializing the codebase's affine record as `[m00 m01 m10 m11 tx ty]` gets a transposed shear. The docstring should state the convention explicitly (or accept the record form).

**MINOR-3 — Untested refusal branches.** No direct assertions for `:slot-identity` (gui), and `:invalid-snapshot`, `:invalid-slot`, `:manifest-schema`, `:input-schema-mismatch`, `:invalid-domain-inputs`, `:wgsl-refused`, `:invalid-command-context`, `:invalid-command-batch` (surface). All happy paths and the security-relevant refusals are covered; these are coverage gaps, not defects.

**NIT-1 — `:gui/surface` children audited but not realized in the GUI peer.** `surface-metadata` walks children for forbidden content, but `handle-primitive` (:2282) drops them (`surface-box` ignores children), while `yang.html` dual-attach renders children. Plausibly intentional (the contributor realizes the slot); worth a docstring line.

**NIT-2 — Degeneracy threshold.** Exact-zero determinant refusal vs `math/singular-2d-transform?`'s 1e-12 epsilon; near-singular transforms fall out-of-bounds rather than typed refusal. Meets the brief's wording.

**NIT-3 — Parity quantizer.** Round-half-up (`floor(255x+0.5)`) on both legs; v11 §9 pins the 2/255 tier but not quantizer rounding, and identical quantization on both sides keeps the probe sound. Alpha-exact is stricter than §9 — per the brief's "alpha agreement".

## Verification evidence (reported, corroborated — NOT re-run by me)

From verbatim log output (lines 269, 292), two full foreground batches:

| Gate | Result |
|---|---|
| JVM `yang.postgraphics.surface-test` | 8 tests, **292** assertions, 0 failures |
| JVM `yang.html-test` | 12 tests, 476 assertions, 0 failures |
| JVM `dao.gui.interaction-test` | 45 tests, 373 assertions, 0 failures |
| JVM `dao.gui.layout-integration-test` | 15 tests, 550 assertions, **7 failures** (MINOR-1) |
| Jolt surface suite | 8 tests, 291 assertions, 0 failures |
| Targeted CLJS compile + Node | 8 tests, 291 assertions, 0 failures (each) |
| **Native Metal readback** (`DATOM_SURFACE_NATIVE_TEST=1`) | 1 test, 21 assertions, 0 failures — GPU↔oracle parity both color spaces + byte-exact RGBA8 readback |
| ClojureDart/Flutter (`cljd_agg --only`) | 8 tests, all passed |

Corroboration: 8 `deftest` forms (+1 env-gated) ↔ "8 tests"; the Jolt per-test pass breakdown (14+157+21+15+8+32+33+11) sums to **291**, matching Jolt/CLJS/CLJD; JVM's 292 = 291 + the CLJ-only var assertion. The native run shows real FFI warnings and a 5s-deadline readback loop — genuine hardware evidence, not a mock. `git diff --check` clean per log line 296.

## Commands for the next seat with a shell

```bash
# Confirm MINOR-1 pre-existence (run in the MAIN tree at master, or a fresh base worktree):
clojure -M:test -n dao.gui.layout-integration-test   # expect the same 7 digest failures at 3940cdbea
# Re-verify the slice (worktree):
clojure -M:test -n yang.postgraphics.surface-test
node target/node-tests.js --test=yang.postgraphics.surface-test
bb src/dev/cljd_agg.clj --only yang.postgraphics.surface-test
# Diff of record I could not run:
git diff 3940cdbea -- src/cljc/yang/gui.cljc
git status --short
```

## Verdict

All three acceptance gates are satisfied in code; purity, portability, scope-disjointness, and the negative contract hold; the reported cross-runtime and native-parity evidence is verbatim in the log and internally consistent. Findings are MINOR/NIT (documentation, coverage gaps, and one report-evidence gap that static analysis resolves in the branch's favor).

**CONFIRM: CLEAN**
