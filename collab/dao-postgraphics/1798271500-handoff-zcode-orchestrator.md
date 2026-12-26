# Handoff Brief — `zcode` Lead Engineering Orchestrator Takeover

**Timestamp:** 2026-12-27 00:28 (+07)  
**Main Repo:** `/Users/sto/workspace/datomworld` (`master` @ `f9a2075de`, synced with `origin/master`)  
**Session Log:** `orchestrator-logs/1798271500-agy-gemini-4-helium-post-p4-handoff.md`

## 1. Standing Rules & Constraints
- **Orchestrator role (`docs/agents/roles/orchestrator.md`):** Never edit source/test files directly from the orchestrator seat; delegate fixes to isolated worktrees.
- **Option A (Landing Policy):** Do NOT commit, merge, or push any of the 4 follow-up branches to `master` without explicit owner `"authorize"`.
- **Cross-family review:** `qwen4-max` authored all pending changes → review with **`codex`** (GPT family).
- **Quota routing:** Prefer `qwen` CLI (`qwen4-max`, `--auth-type qwen-subscription`) and `codex` CLI; conserve AGY quota (at ~18%).
- **Invariants:** Zero changes to `native/jolt-wgpu/`; `:cljd` before `:clj` in all `.cljc` reader conditionals; no `Co-Authored-By:` trailers in commits.
- **Shadow-cljs note:** Always invoke `clojure -M:cljs ...` (NOT `clj`) in non-TTY shells so `rlwrap` does not hang.

## 2. Already Complete on `master` (`f9a2075de`)
- Phase 4 (`dao.postgraphics` v11) P4-R1 through P4-R8 landed (`1828ae89b`), 276 tests / 5,747 assertions / 0 failures, zero native ABI diff.
- All 86 P4 review artifacts archived directly in `collab/dao-postgraphics/` (`b685afd19`).
- Orchestrator logs (`e6686ab60`), stale `r3-fix-wt` gitlink removed (`d127b06c8`), P0 pacing-ruling benchmark captures archived (`f9a2075de`), all 5 older stashes verified superseded & cleared.

## 3. Four Staged Worktrees (All Off `f9a2075de`, Uncommitted)

### Track 1 — `feat/p4-cross-host-parity` (**READY TO LAND**)
- **Worktree:** `/Users/sto/workspace/datomworld-p4-cross-host`
- **Modified:** `test/dao/video_test.cljc`, `test/yang/postgraphics/composer_flow_test.cljc` (gated both ungated `with-redefs` sites for CLJD).
- **Verification:** JVM **142 tests / 2,991 assertions / 0 failures** + CLJD Dart 3 compile succeeded for all 7 P4 test namespaces.
- **Review:** **Codex `COMMIT SIGN-OFF: APPROVE`** (`collab/dao-postgraphics/1798266000-architect-review-p4-cross-host-parity.codex.findings.md`).
- **Action:** Ready to land on owner `"authorize"`.

### Earth/Moon Flow DSL — `feat/earth-moon-flow-dsl` (**Codex R5 returned `REJECT` — 1 tiny P1 left**)
- **Worktree:** `/Users/sto/workspace/datomworld-earth-moon-flow`
- **Modified:** `src/cljc/datomworld/demo/earth_moon_host.cljc`, `src/cljc/datomworld/demo/earth_moon_vm.cljc`, `test/datomworld/demo/earth_moon_host_test.cljc` (wires Earth/Moon Boundary 1 pipeline through `dao.stream.flow` `normalize-live` → `boot!` → `step!` → `close!` with `::flow/single-writer? true`).
- **Last Verification:** JVM **76 tests / 5,005 assertions / 0 failures**, `clj-kondo` 0/0, `cljstyle` clean, `native/jolt-wgpu/` untouched.
- **GLM-5.4 R3 Verdict:** `APPROVE-WITH-NOTES`.
- **Codex R5 Verdict:** **`REJECT`** (`collab/dao-postgraphics/1798270600-architect-review-r5-earth-moon-flow-dsl.codex.findings.md`):
  - Original R4 P1 & P2 both resolved.
  - **1 remaining P1 (`earth_moon_host.cljc:855-868`):** `:in-interpret?*` is a boolean reset unconditionally in `finally`, so a nested `pump!` inside `interpret!` clears the flag while the outer `interpret!` is still running. Switch to a depth counter (`swap! inc` / `swap! dec`) and add a nested-pump regression test.
- **Next step:** Resume `qwen4-max` session from `collab/dao-postgraphics/1798266500-fix-r4-earth-moon-flow-dsl.qwen4-max.session`, re-verify JVM + kondo + cljstyle, then run Codex Round-6.

### Track 2 — `feat/p4-r4-gui-l1-l2-wiring` (**`qwen4-max` R4 exited at 10m wall-time cap — edits written, needs test run**)
- **Worktree:** `/Users/sto/workspace/datomworld-p4-r4-wiring`
- **Modified:** `src/cljc/dao/postgraphics/profile.cljc`, `src/cljc/yang/postgraphics/wgpu/ui.cljc`, `test/dao/postgraphics/gui_semantics_test.cljc`, `test/yang/postgraphics/wgpu/gui_composition_test.cljc` (705 insertions / 29 deletions).
- **Last Verification (pre-R4):** JVM **44 tests / 1,924 assertions / 0 failures** (+ `yang.postgraphics.dependency-test` 2/57), `clj-kondo` 0/0, `cljstyle` clean, `native/jolt-wgpu/` untouched.
- **Codex R1 Verdict:** `REJECT` (0 P0, 0 P1, 3 small P2s: exact `world/node-descriptors` & `world/node-combinations` matching, root identity check in `resolve-node-ref`, paint-kind check before effect coverage).
- **Status:** `qwen4-max` R4 exited with code 55 (`--max-wall-time 10m`) after writing edits; output log at `collab/dao-postgraphics/1798269500-fix-r4-p4-r4-gui-l1-l2-wiring.qwen4-max.out.md`.
- **Next step:** Run the verification command below (and resume `qwen4-max` session `1798265000-engineer-p4-r4-gui-l1-l2-wiring.qwen4-max.session` only if anything fails or is incomplete):
  ```sh
  cd /Users/sto/workspace/datomworld-p4-r4-wiring && \
  clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n yang.postgraphics.dependency-test && \
  clojure -M:kondo --lint src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc && \
  mise exec -- cljstyle check src/cljc/dao/postgraphics/profile.cljc src/cljc/yang/postgraphics/wgpu/ui.cljc test/dao/postgraphics/gui_semantics_test.cljc test/yang/postgraphics/wgpu/gui_composition_test.cljc && \
  git diff --exit-code f9a2075de -- native/jolt-wgpu/
  ```
  Then launch Codex Round-2 read-only review.

### Track 3 — `feat/p4-r7-engine-readiness` (**Codex R2 returned `REJECT` — ready for `qwen4-max` R7**)
- **Worktree:** `/Users/sto/workspace/datomworld-p4-r7-readiness`
- **Modified:** `src/cljc/dao/engine.cljc`, `src/cljc/yang/postgraphics/wgpu/compute.cljc`, `test/dao/engine_test.cljc`.
- **Last Verification:** JVM **24 tests / 532 assertions / 0 failures**, `clj-kondo` 0/0, `cljstyle` clean, `native/jolt-wgpu/` untouched.
- **Codex R2 Verdict:** **`REJECT`** (`collab/dao-postgraphics/1798270800-architect-review-r2-p4-r7-engine-readiness.codex.findings.md`):
  - **P1:** Exact-mode `:wgpu` → `:cpu` → CPU tick → `:wgpu` bypasses physical restore (CPU completion marks buffer `:readable` without GPU residency).
  - **P1:** Post-submission rejection (`:execution-failed` from rejected readback, and parity rejection after successful readback) still leaves physical revision at `[1 0]`, causing `:stale` on retry.
  - **P2:** `mock-fact` in `engine_test.cljc:149-153,1635-1656` selects by event type only without enforcing `:epoch`/`:request` correlation.
- **Next step:** Resume `qwen4-max` session from `collab/dao-postgraphics/1798268000-fix-r3-p4-r7-engine-readiness.qwen4-max.session` to fix those 2 P1s + 1 P2, re-verify JVM + kondo + cljstyle, then run Codex Round-3.

## 4. Quick Check for In-Flight CLI Processes
```sh
ps aux | grep -E "codex exec|qwen --resume" | grep -v grep
```
Once all 4 tracks are approved, present a single landing summary table and wait for explicit owner `"authorize"` before committing, `--no-ff` merging onto `master`, archiving unique `collab/dao-postgraphics/*.findings.md` files, running the integrated test gate, pushing `master`, and removing the 4 worktrees/branches.
