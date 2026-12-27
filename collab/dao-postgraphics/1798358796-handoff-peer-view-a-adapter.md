Created-GMT: 2026-12-27 08:06:36 GMT
Created-Local: 2026-12-27 15:06:36 +07
Coding-Agent: agy
Session-ID: f916bffb-4819-4ed6-9688-18996cc3b8db

# Handoff Brief — Peer View A Adapter Track (`dao.star` ↔ `dao.postgraphics`)

**Timestamp:** 2026-12-27 15:06 (+07)
**Main Repo:** `/Users/sto/workspace/datomworld` (`master` @ `8a0bc3e1b`, synced with `origin/master`)
**Primary Design Spec:** `collab/dao-postgraphics/1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md`
**Predecessor Seat Handoff:** `collab/dao-postgraphics/1798358305-handoff-agy-orchestrator.md`

---

## 1. Track Scope & Separation

This handoff spins off the **Peer View A Adapter** as its own dedicated multi-slice track so another orchestrator can own it end-to-end without coupling it to Phase 4 cleanup.

- **In Scope:** Wiring `dao.star` → `:dao.star/ui` (semantic `dao.gui` stream) → **Peer View A** (`dao.postgraphics.peer`, `yang.postgraphics.wgpu.ui_fragment`, `dao.star.ui`) with Flow v1 live (`composer_flow`) for cadence and Flow v2 (`flow/pipe` + `flow/evaluate`) for static artifacts, while preserving Peer View B (`dao.html`) symmetry on the exact same stream.
  - **Slice 1 (`peer-a-1`):** Pure `.cljc` JVM mock-boundary vertical proof (`test/dao/postgraphics/peer_test.cljc` against `dao.nao.wgpu.mock`).
  - **Slice 2 (`peer-a-2`):** First live GPU host target (WebGPU or Native Jolt/Metal — gated on **OD-5** below).
  - **Later slices (`html-2`/`html-3`):** Refactoring `dao.star.driver` into `dao.star.session` + `dao.html` and proving dual-attach.
- **Explicitly Out of Scope (remains on the post-P4 cleanup seat):**
  - `src/cljc/dao/gui/runtime.cljc:64-68` (`:cljd Exception` catch-all defect)
  - `world.cljc:2003` `:normal`/`:source-over` alias projection
  - Track 3 P3 hygiene notes
  - HDR Tier 3 doc amendment and v11 P4 doc status sync

---

## 2. Verified Repository State

- **Branch / HEAD:** `master` @ `8a0bc3e1b` (all Phase 4 P4-R1..R8 work and all four post-P4 follow-up tracks are landed, gated, archived, and pushed).
- **Working Tree:** Clean on tracked files. No `peer-a-*` branch, worktree, or implementation files exist yet.
- **Untracked files (intentionally untracked — never commit):** `.jolt/`, `.qwen/`, `.zcode/`, `docs/design/dao.nao.zhen.md`, `mem/`.
- **Other worktrees:** `git worktree list` contains 22 pre-existing worktrees belonging to other seats/tracks — leave them untouched and record them in your session-start audit.

---

## 3. Blockers Before Implementation: Owner Ratification (`OD-1`–`OD-5`)

Do **not** dispatch implementation until the Owner ratifies the five open decisions in `collab/dao-postgraphics/1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md` (§5, lines 330–348):

1. **OD-1 — Canonical Wire Representation on `:dao.star/ui`:**
   - **Option A (Recommended):** Versioned complete semantic snapshot map per committed transaction (`{:dao.gui/snapshot-version 1 :dao.star/occurrence ... :dao.gui/tx ... :dao.gui/tree ... :dao.gui/state ...}`), with an optional `dao.space` observer projecting `[e a v t m]` datoms on demand. Preserves `:evicting-snapshot` gap adoption with zero orphan-delta risk.
   - **Option B:** Raw `[e a v t m]` datom batch vectors on `:dao.star/ui`, requiring every peer (`dao.postgraphics.peer`, `dao.html`) to maintain a local entity-reconstruction fold.

2. **OD-2 — Where Domain-to-UI Projection Runs:**
   - **Option A (Recommended):** Standardize `:dao.star/ui` as the shared stream and permit **either** the `yin.vm` app core to emit semantic `dao.gui` snapshots directly **or** a pure terminal-agnostic projector stage (`domain-model → dao.gui snapshot`) between `vm-out` and `:dao.star/ui`.
   - **Option B:** Mandate that all `yin.vm` app continuations construct and emit `dao.gui` Hiccup trees directly inside `yin.vm`.

3. **OD-3 — Continuous / Ephemeral Widget State (120 Hz Scroll, IME Preedit, Hover):**
   - **Option A (Recommended):** Bounded, terminal-local ephemeral overlay keyed by `:gui/id` merged over `:dao.gui/state` at local layout time; discrete semantic transitions (`:text-commit`, settled scroll, activation) commit via `:dao.star/input`.
   - **Option B:** Route every scroll delta and IME preedit update through `:dao.star/input` → app core → `:dao.star/ui`.

4. **OD-4 — Cadence Binding Policy (UI-Only vs. Mixed UI+3D Apps):**
   - **Option A (Recommended):** Honor `:dao.gui/clock-policy` (`:on-demand` default for zero-CPU idle; `:cadence` for 60/120 Hz springs, video, or 3D viewports per `dao.gui.v2.md` §5).
   - **Option B:** Always drive Peer View A on a fixed 60 Hz display tick.

5. **OD-5 — First Live GPU Host Target After `peer-a-1`:**
   - **Option A:** WebGPU first (`dao.nao.wgpu.web` in browser) — fastest path to dual-attach (`dao.html` + `dao.postgraphics` in one session).
   - **Option B:** Native Jolt/Metal first (`dao.nao.wgpu.native` on macOS, reusing `earth_moon_host.cljc`) — fastest path to a standalone native desktop `dao.star` app.

---

## 4. Slice 1 (`peer-a-1`) Acceptance Gate & Key Constraints

Full architecture, namespaces, dataflow, and risk mitigations are in `collab/dao-postgraphics/1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md`. Key boundaries for `peer-a-1`:

- **Scope guardrails:**
  - Keep `dao.star.driver` untouched in `peer-a-1`; introduce `dao.star.ui` as an additive contract.
  - Scope UI fragment emission in `peer-a-1` strictly to solid rects/rrects, rect clips, embedded monospace text (`yang.postgraphics.wgpu.text`), and `:meta/region`; refuse uncovered effects honestly per `v11 §2.1:87`.
  - Route hit-testing through `dao.postgraphics.geometry/project` + `to-event-space` + thin key-alignment (`:inv-affine` / `:inv-homography`) rather than `yang.postgraphics.interaction/candidate`.
- **8 Falsifiable Acceptance Assertions (all must pass with zero host ABI changes and zero callbacks/hidden global state):**
  1. Zero §2.2 leaks & clean admission (`world/structural-diagnostics` empty, `profile/scan-negative` empty).
  2. Static commit gate: faulted/partial static generation (`::flow/disposition :partial`) commits zero artifacts and issues zero GPU commands.
  3. Mock command execution: `dao.nao.wgpu.mock` executes all emitted `:program`, `:resource`, `:pass` commands with zero `:dao.nao.wgpu/refused` facts and balanced ledger residency on `close!`.
  4. Provisional presentation gate: zero `:dao.terminal/presented-geometry` before `:dao.nao.wgpu/presented`; refused/outdated presentation drops candidate without advancing `:frame-id` or regressing hit geometry.
  5. Round-trip interaction & occurrence stamping: synthetic tap inside `:btn/inc` emits one `:dao.star/input` stamped `"occ-0"`, advancing state to `{:count 1}` (`"occ-1"`) and `frame-id 1`; stale `"occ-0"` tap produces zero transitions.
  6. Multi-cursor peer symmetry: second cursor at `anchor-oldest` on the same `:dao.star/ui` ringbuffer observes `"occ-0"` and `"occ-1"` intact, and `dao.gui.a11y/accessibility-tree` derives `{:node-id :btn/inc :role :button :label "Increment"}` with matching screen bounds.
  7. Gap & resize resilience: ring overflow triggers `:dao.stream/gap` adoption to latest complete snapshot; `:cadence/surface` viewport change triggers local re-layout and re-presentation without re-running app core.
  8. Device loss & epoch recovery: `:dao.nao.wgpu/lost` fences arbiter/composer, emits `:dao.terminal/reset` to `dao.gui.event`, and after `reconcile-session!` + `confirm-recovery!` on epoch 2 re-presents retained `"occ-1"` cleanly.

---

## 5. Standing Rules, Roster & Quotas

- **Orchestrator Role (`docs/agents/roles/orchestrator.md`):** Coordinate only; never edit production/test files directly from the orchestrator seat. Use isolated git worktrees for every branch; keep the main checkout on `master`.
- **Landing Policy (Option A):** Never commit, merge, or push feature branches to `master` without explicit Owner `"authorize"` and a dispatched reviewer sign-off (cross-family confirmation is the norm).
- **Invariants:**
  - Zero changes to `native/jolt-wgpu/`.
  - `:cljd` before `:clj` in all `.cljc` reader conditionals.
  - No `Co-Authored-By:` trailers in commits.
  - Use `clojure -M:cljs ...` (never `clj`) in non-TTY shells.
  - Suite-scale tests run on remote hosts (`shiva`/`jupiter` in `~/ci/` scratch clones, never `~/workspace/datomworld`); single namespace/test runs may execute locally.
- **Active Roster & Quotas (`docs/agents/team.md`, `docs/agents/routing-status.md`):**
  - Active lanes: **`codex`**, **`qwen` code cli** (`qwen4-max` via `--auth-type qwen-subscription`), **`agy`** (`gemini-4-neon`, `gemini-4-hydrogen`, `gemini-4-carbon`).
  - Owner confirmed on 2026-12-27 that **`qwen code`, `codex`, and `agy` quotas were all reset**.
  - ZCode Start Plan (`account:zai-start-plan/GLM-5.4`) was exhausted at 02:34 earlier on 2026-12-27 — treat as exhausted unless Owner confirms a reset.
  - Dispatch via CLI (`docs/agents/delegate-invocation-reference.md`); do not double-background with `&`/`nohup`.

---

## 6. First Steps for Incoming Orchestrator

1. Read `docs/agents/roles/orchestrator.md`, `docs/agents/team.md`, `docs/agents/build-n-test.md`, `docs/agents/delegate-invocation-reference.md`, and `collab/dao-postgraphics/1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md`.
2. Re-verify `git status --short`, `git log --oneline -5`, and `git worktree list`.
3. Create a fresh session log at `orchestrator-logs/<unix-timestamp>-<agent>-<model>-peer-view-a-adapter.md` (recording the session-start worktree audit).
4. Confirm Owner ratification of **OD-1..OD-5** and explicit go-ahead for **`peer-a-1`**, then create an isolated worktree (e.g., `feat/peer-view-a-1`) and dispatch.
