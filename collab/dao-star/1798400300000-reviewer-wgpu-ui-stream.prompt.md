Created-GMT: 2026-12-27 19:38:07 GMT
Created-Local: 2026-12-28 02:38:07 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Cross-Family Adversarial Review — `wgpu-ui-stream` (`dao.star.ui` + `draw2d` Fragments + A1–A12 Vertical Proof)

Role: Review (Cross-Family Adversarial Code Review)

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-28 02:38:07 +07 | Status: active | Rationale: Cross-family adversarial review (Gemini) of GPT-authored (`codex` `gpt-6.2-sol`, `01a2b8f5-7b80-7a22-8181-f74b821e6253`) `wgpu-ui-stream` slice before landing.

## Scope & Authorities

Worktree: `/Users/sto/workspace/datomworld-wgpu-ui-stream` (branch `feat/wgpu-ui-stream` off `master@f1e59e15b`).
Files changed:
- `src/cljc/dao/star/ui.cljc` (new)
- `src/cljc/yang/postgraphics/wgpu.cljc`
- `src/cljc/yang/postgraphics/wgpu/draw2d.cljc`
- `test/dao/star/wgpu_ui_stream_test.cljc` (new)

Authorities: `docs/design/dao.star.v3.md`, `docs/design/dao.postgraphics.v11.md`, `docs/design/dao.stream.pipe.md`, `docs/design/dao.stream.flow.md`, `collab/dao-star/1798366760000-architect-dao-star-v3-spec-audit.gpt-6.3-astra.findings.md` (§§7, 9 — A1–A12 gates), `docs/agents/malleability.md`.

## Already Verified (Do Not Re-Run Redundant Suites)

- `clojure -M:test -n dao.star.wgpu-ui-stream-test -n yang.postgraphics.wgpu-test -n yang.postgraphics.wgpu.draw2d-test` → **40 tests, 627 assertions, 0 failures, 0 errors**.
- `git diff --check` → clean.

## Review Checklist (Read-Only — Do Not Edit Any Files)

1. **`src/cljc/dao/star/ui.cljc`:**
   - Validates OD-1A complete semantic snapshots (rejects host functions/closures, atoms, non-finite floats, HTML/CSS/GPU handles/measured pixels, §2.2/Stage-2 excluded keys) with structured diagnostics.
   - Separates `:dao.ui/action` declaration from `{:dao.star/occurrence :dao.star/input}` invocation, preserving `:gui/id`, `:node-id`, `:action/id`, `:dao.star/occurrence`.
   - `snapshot->datoms` produces lossless, deterministic `[e a v t m]` datoms.
2. **`draw2d` command-fragment emission in `yang.postgraphics.wgpu`:**
   - Emits genuine `composer`-sealable `:dao.nao.wgpu/op` command fragments for Slice 1 subset (`:ui/group`, `:vector/shape` rect/rrect, `:text/paragraph`, `:meta/region`) and refuses uncovered effects honestly per v11 §2.1:87 without corrupting last confirmed presentation.
   - Static UI WGSL program (`shaders.draw2d`) compiled via `dao.stream.pipe` with strict `:complete` + exact multiset commit gate.
3. **Architect audit defect fixes & A1–A12 gates in `test/dao/star/wgpu_ui_stream_test.cljc`:**
   - Check that all 12 gates A1–A12 are genuinely exercised (not mocked away or tautological):
     - A7 originating-occurrence capture stamping (pointer-down on `O`, `O'` presents, pointer-up stamped `O`, rejected as stale).
     - A8 column-major affine `[m0 m4 m1 m5 m12 m13]` / quad fallback across translation, rotation, shear, nonuniform scale, clipping.
     - A2 checks BOTH `yang.gui/compile` error diagnostics AND `world/structural-diagnostics`.
     - Actual `dao.gui.event` output keys & explicit `dao.nao.wgpu.mock` fact normalization into `geometry/present`.
     - No `dao.star.peer-a` wrapper subsystem; `dao.star.driver` and `native/jolt-wgpu/` untouched.
4. **Four-runtime `.cljc` portability & `malleability.md` hygiene:**
   - `:cljd` before `:jolt`/`:cljs`/`:clj`, zero `array-map`, zero callbacks, zero hidden mutable state, clean `defn-` private hygiene.
5. State explicitly whether you issue **CONFIRM: CLEAN** or **HOLD** with findings (`severity | file:line | issue | required fix`).

Begin your final response exactly with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: pending
```
