Completed-GMT: 2026-12-31 (wall-clock HH:MM:SS not readable this session — see Clock note)
Completed-Local: 2026-12-31 Asia/Ho_Chi_Minh (+07) (wall-clock HH:MM:SS not readable this session)

# Review: Malleability Slice 4 — `dao.star.lease` (21 → 6 public `defn`s)

Role: cross-family read-only reviewer (qwen4-max). Target: `feat/malleability-lease` working tree, glm-5.3-flash Slice 4. No files edited; no commits; `collab/` untouched.

## Method & limits (honest handback)
- No shell (`run_shell_command`/`monitor` turned off) and `web_fetch` declined in this non-interactive run. So: **no `git diff`, no test runs, no authoritative clock** were performed by me. Everything below is static inspection of the current working tree via `read_file`/`grep_search`.
- The pre-change `lease.cljc` baseline was not reachable (main-tree access outside this worktree was declined), so "preserved verbatim" is established by **invariant inspection + exact API accounting + the orchestrator's reported green runs**, not a literal byte diff. Labeled *corroborated, not independently verified* wherever it rests on the orchestrator.
- Clock note: both fallbacks in the dispatch skill (shell `date`, `web_fetch` timeapi.io) were unavailable, so I did not fabricate an HH:MM:SS. The date is the system-provided current date (2026-12-31); the brief's `Created-*` stamps were not reused.

## Checklist 1 — Exact public API & dependency direction: PASS
Public `defn` counts (grep `^\(defn `, which excludes `defn-`):

| namespace | public `defn`s | names |
|---|---|---|
| `dao.star.lease` | **6** | `oldest-cursor`, `drain`, `resolver`, `medium-declaration`, `facts-declaration`, `check-facts-declaration!` |
| `dao.star.lease.holder` | **11** | `make-agent`, `step!`, `gapped?`, `release-pending?`, `holding?`, `granted?`, `past-bound?`, `renew-if-due!`, `renew!`, `release!`, `step-remote-lineage!` |
| `dao.star.lease.grantor` | **4** | `make-exchange-lease`, `exchange-lease-step!`, `make-lineage-lease`, `lineage-lease-step!` |

- 6 + 11 + 4 = **21** → pure relocation of the original 21; no public fn added or dropped. Names match the brief exactly.
- Attribution constants all retained in parent and still referenced: `resolver-bindings`, `exchange-source`, `lineage-source`, `exchange-lease-source`, `lineage-lease-source`, `exchange-grantor`, `lineage-grantor`.
- Dependency direction: `lease.cljc` `:require`s **only** `[dao.stream :as stream]` — zero requires of holder/grantor. `holder.cljc` requires `dao.lease`, `dao.star.lease`, `dao.stream`; `grantor.cljc` requires `clojure.string`, `dao.lease`, `dao.star.facts`, `dao.star.lease`. Both halves depend on the parent, never the reverse. No cycle in the lease/holder/grantor triangle.
- Private helpers stayed private (`defn-`): parent `ok?`; holder `ok?`, `lease-id`, `usable-reading?`, `append-renewal!`; grantor `grant-exchange`. No accidental public leakage.

## Checklist 2 — Semantics, portability, zero regressions: PASS (corroborated)
- **Tick-as-data:** no clock read in any of the three files; time is `:dao.lease/reading` drained from tick streams (docstrings and code agree).
- **Grant/lapse observation order:** `holder/step!` advances the fact cursor only once a usable reading exists and reduces fact values in order — grant observed before a matching `:lapsed` record (`holder.cljc` step! body). Matches the r5 "lapse read after grant" pin.
- **Permanent renewal refusal after gap:** `:gapped?` is monotonic (`(or % (:gap? …))` on both cursors); `holding?` requires `(not (:gapped? …))`; `renew!`/`renew-if-due!` gate on `holding?`. Matches r4 gap pin.
- **Release retry until `:dao.stream/ok`:** `release!` keeps `:release` staged and clears it only on an `ok?` append. Matches r2 `release-pending?` pins.
- **Mode 2 custody/occurrence/lease separation:** `step-remote-lineage!` steps the lineage agent and renews only when `(and (holding? …) (custody-active? k))`, returning `{:holding? :lapsed?}`; occurrence `k` stays distinct from the lease.
- **Portability:** all three are `.cljc` with reader-conditional-free code; grantor's `clojure.string` and holder's deps are CLJS/CLJD-safe. Orchestrator reports CLJS/Node and CLJD/Dart green.
- **custody_test.cljc:** the existing assertion is preserved at the new location — `(is (fn? holder/step-remote-lineage!))` in `notice-dedup-and-remote-lineage-lease-coupling` (line 307). The new focused ring-backed deftest `an-eligible-custody-observation-renews-a-due-held-lineage` (lines 311–361) confirms: (a) eligible custody observation renews a due held lineage and stamps the `:dao.star/lineage` envelope (tick 31); (b) a closed/inactive custody observation appends no renewal (tick 51, count stays 1); (c) a lapsed lineage appends no renewal (tick 71, `{:holding? false :lapsed? true}`). Grant is appended before the holder ticks and observed from the oldest-anchor cursor. Requirement satisfied.
- **Zero coverage loss:** retargeting in r2/r3/r4/r5/driver/loopback is alias-only (`lease/`→`holder/`/`grantor/`); no deleted assertions detected. Orchestrator-reported counts: JVM 9 suites 60 tests/415 assertions 0F; CLJS/Node 3 suites 15/149 0F 0W; CLJD/Dart 2 suites 10/10; `git diff --check` clean. *These runs were not executed by me.*

## Checklist 3 — No stale references: PASS
Swept every file that requires `dao.star.lease` (all extensions, `:as` and `:refer` forms):
- src: `driver.cljc`, `standalone.cljc`, `local.cljc`, `router.cljc`, `mode2_browser.cljs` — each calls only retained parent API (`oldest-cursor`, `drain`, `resolver`, `medium-declaration`, `facts-declaration`, `check-facts-declaration!`, constants). Out-of-scope `local/router/mode2_browser` correctly need no holder/grantor.
- test: `custody`, `driver`, `driver_peer`, `r2`, `r3`, `browser`, `router`, `loopback` — `lease/`/`star-lease/` usages resolve only to retained parent API; moved fns are called via `holder/`/`grantor/` in exactly the files the brief names.
- No `:refer` of any moved function anywhere; no `lease/<moved-fn>` call remains. `step-remote-lineage!` is defined only in holder and exercised via custody_test.

## Findings
- **BLOCKER:** none.
- **MAJOR:** none.
- **MINOR (evidence, not code):** the engineer stdout log `1798660650000-engineer-malleability-lease.glm-5.3-flash.stdout.log` is a single error stub — `[claude-code:unrecognized_model] {"model":"glm-5.3-flash","query_source":"sdk"}` — with no implementation report or test output. The engineer's own verification is therefore unsubstantiated by its log; the orchestrator's independent green runs are the only run evidence. No action required for merge given orchestrator verification, but the log should not be cited as proof.
- **NIT:** the 2-line private `ok?` predicate is duplicated in `lease.cljc`, `holder.cljc` (and pre-existing in `driver.cljc`). Idiomatic per-namespace private helper; non-blocking, consistent with codebase style. No change needed.

## Verification status & commands for a shell seat
NOT RUN by me (no shell): all test gates, `git diff`, `git diff --check`. To re-verify on a seat with a shell:
```
clojure -M:test -e :slow -n dao.star.custody-test -n dao.star.driver-peer-test -n dao.star.driver-test -n dao.star.r2-test -n dao.star.r3-test -n dao.star.r4-test -n dao.star.r5-test -n dao.star.router-test -n dao.star.loopback-test
clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(dao\\.star\\.(custody|driver-peer|browser))-test$"}'   # NODE_PATH=/Users/sto/workspace/datomworld/node_modules
bb src/dev/cljd_agg.clj --only dao.star.custody-test,dao.star.driver-peer-test
git diff --check && git status --short
git diff -- src/cljc/dao/star/lease.cljc src/cljc/dao/star/driver.cljc src/cljc/dao/star/standalone.cljc test/dao/star
```
Prediction for falsification: public `defn` counts are 6/11/4 (sum 21); custody-test now has 5 deftests including `an-eligible-custody-observation-renews-a-due-held-lineage`; a changed test count vs. the pre-slice baseline is expected (added test), not a regression.

## Verdict
**CONFIRM: CLEAN**

All three checklist items pass on static inspection: exact 6/11/4 public API with correct one-way dependency direction, invariants preserved and the custody_test requirement met, and zero stale references across src/ and test/. The only notes are an evidence gap (engineer log is an error stub) and a trivial style NIT; neither blocks merge. Test-green claims rest on the orchestrator's independent runs, which I could not re-execute in this read-only, shell-less session.
