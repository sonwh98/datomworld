Created-GMT: 2026-12-27 19:22:18 GMT
Created-Local: 2026-12-28 02:22:18 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Phase B Slice 1 (`wgpu-ui-stream`) — `draw2d` Command-Fragment Emission & End-to-End `dao.star` ↔ `dao.nao.wgpu.mock` Stream Proof

Role: Graphics & Stream Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-28 02:22:18 +07 | Status: active | Rationale: Implement composer-sealable draw2d fragment emission in `yang.postgraphics.wgpu` and the end-to-end `dao.star` → `yang.gui` → `dao.postgraphics` → `yang.postgraphics.wgpu` → `dao.nao.wgpu.mock` → `dao.gui.event` stream proof with all Architect A1–A12 gates.

## Authorities (Read First)

- `docs/design/datom.world.md` & `docs/design/datom.world.abi.md`
- `docs/design/dao.star.v3.md` (definitive spec)
- `docs/design/dao.postgraphics.v11.md`
- `docs/design/dao.stream.pipe.md` & `docs/design/dao.stream.flow.md`
- `collab/dao-star/1798366760000-architect-dao-star-v3-spec-audit.gpt-6.3-astra.findings.md` (specifically §§7, 9 — ALL Peer View A defects & revised A1–A12 gates!)
- `collab/dao-postgraphics/1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md` (for existing API citations, subordinate to the Codex audit above)

## Working Directory & Bounded File Ownership

Work strictly inside `/Users/sto/workspace/datomworld-wgpu-ui-stream` (branch `feat/wgpu-ui-stream` off `master@f1e59e15b`).
- **Authorized files to create/edit:**
  - `src/cljc/dao/star/ui.cljc` (new — Stage 2 semantic UI snapshot & action invocation contract)
  - `src/cljc/yang/postgraphics/wgpu/draw2d.cljc` and/or `src/cljc/yang/postgraphics/wgpu.cljc` (add `composer`-sealable `draw2d` command-fragment emission)
  - `test/dao/star/wgpu_ui_stream_test.cljc` (new — full vertical proof covering A1–A12)
- **Do NOT touch:** `src/cljc/dao/star/driver.cljc`, `src/cljc/dao/gui/event*`, `src/cljc/dao/gui/layout.cljc`, `native/jolt-wgpu/`.
- **Do NOT** run `git commit`, `git push`, or `git merge`.
- **No wrapper subsystem:** Do NOT create `dao.star.peer-a` or `dao.postgraphics.peer`. Compose the existing interpreters (`yang.gui`, `yang.postgraphics.wgpu`, `composer_flow`, `dao.nao.wgpu.mock`, `dao.postgraphics.geometry`, `dao.gui.event`, `dao.gui.a11y`) directly over `dao.stream` using `dao.stream.flow` (live) and `dao.stream.pipe` (finite static compilation).

## Requirements

1. **`src/cljc/dao/star/ui.cljc` (Stage 2 Semantic UI & Invocation Contract):**
   - Pure validator/constructor for OD-1A versioned complete semantic snapshots on `:dao.star/ui`:
     - Required keys: `:dao.gui/snapshot-version` (`1`), `:dao.star/lineage`, `:dao.star/occurrence`, `:dao.gui/tx` (strictly monotonic non-negative int), `:dao.gui/tree` (pure data, no closures/atoms/non-finite floats, no HTML/CSS/GPU handles/measured pixels), optional `:dao.gui/state`, `:dao.gui/theme`, `:dao.gui/focus`, `:dao.gui/actions` (declarative `:dao.ui/action` map), `:dao.gui/clock-policy` (`:on-demand` | `:cadence`).
     - Rejects non-portable values (host functions, atoms, non-finite floats, §2.2/Stage-2 excluded keys) with structured diagnostics.
   - Pure validator/constructor for `:dao.star/input` action invocations: `{:dao.star/lineage ... :dao.star/occurrence <originating-occ> :dao.star/input {:action/id ... :node-id ... :event/kind ... :arguments ...}}` — preserving the four distinct identities (`:gui/id`, `:node-id`, `:action/id`, `:dao.star/occurrence`).
   - Pure lossless datom projection helper `(snapshot->datoms snap)` projecting `[e a v t m]` datoms on demand ("Derive, don't persist").

2. **`composer`-sealable `draw2d` fragment emission in `yang.postgraphics.wgpu`:**
   - Bridge the gap where `draw2d/lower-ui-node` returns pass descriptors instead of `composer`-sealable `:dao.nao.wgpu/op` command fragments (mirroring `scene.cljc` / `compute.cljc`).
   - Scope strictly to the Slice 1 subset: `:ui/group` (translate + rect clip), `:vector/shape` (solid `:rect` / `:rounded-rect`), `:text/paragraph` (portable monospace metrics/atlas via `yang.postgraphics.wgpu.text`), and `:meta/region`.
   - Refuse uncovered effects honestly with actionable diagnostics (per `dao.postgraphics.v11.md` §2.1:87) without corrupting the last confirmed presentation.
   - Use `yang.postgraphics.wgpu.shaders.draw2d` for the static UI WGSL program compiled via `dao.stream.pipe` (`pipe/pipe` + `pipe/evaluate`) with strict `:complete` + exact multiset commit gate.

3. **End-to-End Vertical Stream Proof (`test/dao/star/wgpu_ui_stream_test.cljc`):**
   - Pure `.cljc` (`:cljd` before `:jolt`/`:cljs`/`:clj`, zero `array-map`, zero callbacks, zero hidden global state).
   - Incorporates **all** Codex Architect audit corrections:
     - **Originating-occurrence capture stamping (A7):** bind each presented frame's `:frame-id` to its `:dao.star/occurrence` and preserve the originating occurrence across active pointer captures so pointer-down on `"occ-0"` followed by presentation of `"occ-1"` and pointer-up CANNOT consume `"occ-1"`.
     - **Correct column-major affine mapping `[m0 m4 m1 m5 m12 m13]` (A8):** verify translation, rotation, shear, nonuniform scale, and clipping produce exact local coordinates (never `[m0 m1 m4 m5 m12 m13]`).
     - **Actual `dao.gui.event` output keys:** `[:effects :trace :pointer :keyboard :gesture :dispatch :diagnostic]` and `:dao.gui.event/ime-rect-request`.
     - **Explicit mock fact normalization:** pure function normalizing `dao.nao.wgpu.mock` facts into `dao.postgraphics.geometry/present` outcome events (`{:event :outcome :attempt-id ... :epoch ... :generation ... :coordinate-space-id ... :result :presented :milestone ...}`).
     - **Both compiler & World checks (A2):** check `yang.gui/compile` error diagnostics (not just `world/structural-diagnostics` which passes on an empty fallback World!).
   - **All 12 Revised Gates (A1–A12) MUST have explicit passing `deftest` assertions:**
     - **A1:** Semantic admission (valid snapshot accepted; closures/atoms/non-finite/target-leakage refused).
     - **A2:** World admission (zero compiler error diagnostics, zero `world/structural-diagnostics`, zero `profile/scan-negative` leaks, expected semantic nodes present).
     - **A3:** Static settlement via `dao.stream.pipe` (`:partial`, duplicate, missing, or extra records commit nothing and issue zero GPU commands).
     - **A4:** Device custody (`dao.nao.wgpu.mock` executes all emitted `:program`, `:resource`, `:pass` commands with zero `:dao.nao.wgpu/refused` and balanced ledger residency on `close!`).
     - **A5:** Provisional presentation gate (zero `:dao.terminal/presented-geometry` before matched `:presented`; refused/outdated presentation drops candidate without advancing `:frame-id` or regressing hit geometry; outcome-before-candidate ordering handled).
     - **A6:** Round-trip interaction (synthetic tap inside `:btn/inc` → exactly one `:dao.star/input` stamped `"occ-0"` → app advances `{:count 0} → {:count 1}` (`"occ-1"`) → presents `frame-id 1`; duplicate stale `"occ-0"` produces zero transitions).
     - **A7:** Stale capture isolation (pointer-down on `"occ-0"` → `"occ-1"` presents → pointer-up completes original capture → stamped `"occ-0"`, rejected as stale, cannot consume `"occ-1"`).
     - **A8:** Geometry parity (translation, rotation, shear, nonuniform scale, clipping produce exact local coordinates via `[m0 m4 m1 m5 m12 m13]` / quad fallback).
     - **A9:** Independent observation (second cursor at `anchor-oldest` on `:dao.star/ui` observes `"occ-0"` and `"occ-1"` intact, and `dao.gui.a11y/accessibility-tree` derives `{:node-id :btn/inc :role :button :label "Increment"}` with matching bounds).
     - **A10:** Gap handling (ring overflow on `:dao.star/ui` triggers `:dao.stream/gap` adoption to latest complete snapshot; raw-input loss handled explicitly without silently dropping recognized semantic dispatches).
     - **A11:** Resize & device-loss epoch recovery (viewport change triggers local re-layout/re-presentation without advancing app core; `:dao.nao.wgpu/lost` fences arbiter/composer, emits `:dao.terminal/reset` to `dao.gui.event`, and after `reconcile-session!` + `confirm-recovery!` on epoch 2 re-presents retained `"occ-1"` cleanly).
     - **A12:** Refusal honesty (unsupported effect/node preserves last confirmed presentation and emits actionable diagnostic).

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n dao.star.wgpu-ui-stream-test -n yang.postgraphics.wgpu-test -n yang.postgraphics.wgpu.draw2d-test`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact thread_id if known>
```
