Created-GMT: 2026-12-30 04:47:25 GMT
Created-Local: 2026-12-30 11:47:25 +07
Coding-Agent: codex
Session-ID: pending
# Task: engineer-star3-5-polyglot-dual-peer
Role: Software Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798606045000 | Status: active | Rationale: Implement Phase D star3-5 polyglot yin.vm app driving Peer View A (yang.gui/wgpu) and Peer View B (yang.html/router) side-by-side with Mode 2 UCF snapshot/replay parity

# Engineer Prompt: `star3-5-dual-peer` — Polyglot `yin.vm` Dual-Peer App & Mode 2 UCF Parity

You are implementing **`star3-5`** (Phase D: single polyglot `yin.vm` application driving Peer View A `yang.gui`/`yang.postgraphics.wgpu` AND Peer View B `yang.html`/`yang.html.router` side-by-side over `dao.stream`, with Mode 2 UCF snapshot/replay parity) in this worktree (`/Users/sto/workspace/datomworld-star3-5-dual-peer`, branch `feat/star3-5-polyglot-dual-peer`).

## Authoritative Specs & Existing Code (Read First)
1. `docs/design/dao.star.v3.md` (specifically `star3-5` Phase D gate: polyglot `yin.vm` app core driving Peer View A and Peer View B side-by-side, Mode 2 UCF migration/replay, single semantic `:dao.star/ui` source of truth)
2. `src/cljc/dao/star/ui.cljc` (canonical `:dao.star/ui` snapshot schema & `snapshot->datoms`)
3. `src/cljc/yang/gui/stage1.cljc` (Stage 1 macros `:gui/border-pane`, `:gui/split-pane`, `:gui/tab-pane`, shared theme, `ListSelectionModel`/`TableColumnModel`)
4. `src/cljc/yang/gui.cljc`, `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/dao/postgraphics/geometry.cljc` (Peer View A)
5. `src/cljc/yang/html.cljc`, `src/cljc/yang/html/router.cljc` (Peer View B)
6. `src/cljc/yin/vm/` & `src/cljc/dao/star/cart.cljc` / `src/cljc/dao/star/local.cljc` (how `yin.vm` programs park on `dao.await` reading `:dao.star/input` and emitting `:dao.star/ui` snapshots, and Mode 2 UCF checkpoint/export/resume!)

## Strict File Ownership (DO NOT Touch Other Files)
You may ONLY create/edit:
- `src/cljc/dao/star/dual_peer.cljc` (new)
- `test/dao/star/dual_peer_test.cljc` (new)

Do NOT modify `dao/star/driver.cljc`, `dao/star/ui.cljc`, `yang/gui*`, `yang/html*`, `yang/postgraphics/*`, `yin/vm/*`, or `native/`.

## Requirements (`star3-5` Gate)
1. **Pure Functional Portable `.cljc`:**
   - Zero `atom`, `volatile!`, `array-map`, or hidden mutable state.
   - Any reader conditionals must place `:cljd` before `:jolt` / `:cljs` / `:clj`.
2. **Polyglot `yin.vm` App Core (Single Semantic Source of Truth):**
   - Author a real interactive `yin.vm` application program (e.g., a multi-tab / master-detail counter + editable task/item inspector using Stage 1 `:gui/border-pane`, `:gui/tab-pane`, `:gui/button`, `:gui/text-input`, and `:gui/list`) that:
     - Runs inside `yin.vm` (compiling from Clojure/Yang source or UAST — bonus if also demonstrating a second frontend like Python/JS/Clojure compiling to identical UAST or verifying polyglot UAST equivalence!).
     - Parks on `dao.await` reading canonical `:dao.star/input` actions from an input `dao.stream` and emitting canonical versioned `:dao.star/ui` snapshots (`dao.star.ui`) onto an output `dao.stream` — with **ZERO knowledge of whether Peer View A (GPU) or Peer View B (HTML) is observing it**!
3. **Side-by-Side Dual-Peer Harness (`step-dual-peer` / `project-both-peers`):**
   - Consumes the exact same `:dao.star/ui` stream snapshot and projects it simultaneously through:
     - **Peer View A:** `yang.gui.stage1/expand` → `yang.gui/compile` (with `:dpi-scale`) → `yang.postgraphics.wgpu/lower-ui-fragment` (producing GPU draw fragments + interactive hit-test regions via `dao.postgraphics.geometry/project`), AND
     - **Peer View B:** `yang.gui.stage1/expand` → `yang.html/render` → `yang.html.router` (producing HTML5 shell, Datastar SSE patches + signals, and interactive `/k/<occ>?action=<target>` routes).
   - **Dual-Peer Interaction Equivalence:** Prove that:
     - Clicking a button via Peer View A (spatial hit-test on `geometry/project` regions → `:dao.star/input`) and clicking the same button via Peer View B (`yang.html.router/handle-request` POST `/k/<occ>?action=<target>` → `:dao.star/input`) produce the **exact same canonical `:dao.star/input`**, advance the `yin.vm` continuation to the **exact same next `:dao.star/ui` snapshot & datoms (`snapshot->datoms`)**, and keep both peers synchronized!
     - Same for switching tabs in `:gui/tab-pane` and committing text in `:gui/text-input`!
4. **Mode 2 UCF Checkpoint / Export / Resume Replay Parity:**
   - Demonstrate serializing/checkpointing the parked `yin.vm` continuation (Mode 2 UCF snapshot/export), resuming it on a fresh VM instance, feeding the next `:dao.star/input` from either peer, and asserting **byte-for-byte / exact EDN identical** Peer View A GPU fragments and Peer View B HTML/SSE outputs compared to an uninterrupted run!
5. **Comprehensive Tests (`test/dao/star/dual_peer_test.cljc`):**
   - End-to-end dual-peer session lifecycle: boot → initial dual projection → Peer A click → Peer B tab switch → Peer B text commit → Peer A verify updated GPU + Peer B verify updated HTML/SSE.
   - Interaction equivalence: same action sequence driven purely via Peer A vs purely via Peer B vs interleaved A/B produces identical `:dao.star/ui` datoms, identical Peer A GPU fragments, and identical Peer B HTML/SSE.
   - Mode 2 UCF checkpoint/export/resume parity test (resumed VM matches uninterrupted VM on both peers).
   - Negative contract: malformed `:dao.star/input` or stale Peer B occurrence does not corrupt the VM or desynchronize the peers.

## Verification Requirements
1. Run `clojure -M:test -n dao.star.dual-peer-test` (0 failures, 0 errors).
2. Run `jolt -Srepro -M:jolt:test -n dao.star.dual-peer-test` if available (keep `.jolt/` clean).
3. Run `git diff --check` (exit 0).
4. Include Completed-GMT, Completed-Local, Coding-Agent, Session-ID, and exact test/assertion counts.
