# Orchestrator Handoff: `dao.star` Mode 2 (Spec r1–r3, Slice 0 & Slice 1 Done; Resume at Sub-slice S2a)

- Written: `1796382775435` (`2026-12-04 18:12:55 +0700` / `2026-12-04 11:12:55 GMT`)
- Outgoing Orchestrator: Antigravity (`b1329840-0c8f-4ab4-846b-68960b7bfcd8`)
- Reason for Handoff: `codex` (`gpt-6.2-sol`, `task-1254`) hit the ChatGPT Plus usage limit (reset ~9:00 PM) mid-debug on Sub-slice **S2a** in `/Users/sto/workspace/wt-daostar-m2-s2`. Earlier in the session, `open.bigmodel.cn/api/anthropic` (`glm-5.4`) also stalled on 3 consecutive headless runs (`task-1042`, `task-1116`, `task-1176`).

---

## 1. Executive Summary

- **Mode 2 Specification (`docs/design/dao.star.mode2.md`, `docs/design/dao.star.md`)**: Revised through `r1` -> `r2` -> `r3`, independently verified line-by-line against all r2 findings (`N1`–`N6`, `P3`s, Nits), and committed on `feat/dao-star-mode2` (`02a90bb1`, `7c0f5421`).
- **Slice 0 (Browser-local projection & notice adapter)**: Implemented, verified, Architect-signed-off, and merged onto `feat/dao-star-mode2` (`e1684898` -> `6f3cefc7`).
- **Slice 1 (Gate 3 per-lineage `dao.jing.content` service & export fact)**: Implemented, fixed (`P1` + `P2`), Architect-signed-off, and merged onto `feat/dao-star-mode2` (`d7870f2b` -> `25818bcc`).
- **Slice 2 (Exclusive custody movement & real JVM/browser cart round trip)**: Split cleanly into three sub-slices:
  - **S2a** (in flight in `wt-daostar-m2-s2`): Pluggable UCF kernel seam (`:register` / `:stack` / `:semantic`), all 5 `layout.cljc` limits, `:steps` fuel step, candidacy deferral + restart persistence, remote-holder entry, candidate journal reclamation.
  - **S2b** (pending): `src/cljc/dao/star/custody.cljc`, `src/cljc/dao/star/{driver,router,lease}.cljc`, grammatical ledger redaction + kept cursor, per-channel credential binding + rotation on WS, cross-platform `test/dao/star/custody_test.cljc`.
  - **S2c** (pending): Mode 2 cart port off AST walker (`:register` default + `:stack` + `:semantic`), second SSE subscribe exchange (`dao-star-handoff`), browser release build + real-browser DOM harness round-trip proof, final rebase/merge & sign-off.

---

## 2. Resolved Owner Rulings (2026-12-04)

All gates and r1 P1 design choices are resolved by owner ruling — do **NOT** reopen:

1. **Gate 1 — UCF v1 Accepted (`7bddccd3`)**: `docs/design/yin.vm.universal-continuation-format.md` is `Status: Accepted (version 1)`. **`src/cljc/yin/vm/ucf/rows/` and `src/cljc/yin/vm/ucf/rows.cljc` are semantic-track property and MUST NOT be modified.**
2. **Gate 2 — Handoff Carrier**: Second SSE subscribe exchange (distinct from Datastar) carries only the 3-field notice `{:dao.star/address A :dao.star/arbitration D :dao.star/content C}`; canonical CBOR bytes travel by content address over WebSocket (`dao.jing.content` + Gate 3).
3. **S2-1 — Kernels Supported**: Mode 2 does NOT support the AST walker (`dao.await` has no `pc`). Mode 2 defaults to **`yin.vm.debruijn.register`** and supports **`yin.vm.debruijn.stack`** and **`yin.vm.semantic`** via a pluggable lift/lower/step seam (`yin.vm.semantic.layout` for `:register`/`:stack`, `yin.vm.ucf.rows` for `:semantic`). Native receivers (`:register`, `:stack`) refuse module-requiring link/install tasks before attach; missing-module fetch leg in Slice 2 proof is pinned to `:semantic`.
4. **S2-2 — Candidacy Deferral**: Sanctioned candidacy deferral window anchored on source holder `clock` at offer acknowledgment for custody occurrence `K`. Decline uses the existing protocol: browser proposes, wins inside window, and releases without report; source ends deferral on `clock >= deadline` or when ledger shows `K`'s lease ended after grant to another candidate. Note N6 kept existing driver offer step -> export fact -> gate visibility -> SSE notice inside this window.
5. **S2-3 & S2-5 — Ledger Redaction & Cursor**: Classify facts by `:dao.star/custody-occurrence K` (from export facts; fail closed on unresolved ownership). Keep every datom, entity id, attribute, published order, optional attribute presence, and `t` intact (so unmodified `ledger/fold-record` succeeds); replace only foreign `:yin.k/value`, `:yin.k/observed` (non-nil redaction keyword), `:yin.k/source` (redaction map), and `:yin.k/intent` (`"redacted"`). Browser `read-ledger!` retains a dense prefix from `0`; remote read boundary is confirmed only by an `ok` answer whose `:more` ends in `:blocked`.
6. **S2-4 & S2-6 — Pre-ShiBi Allow-List & Browser Journal**: Private per-lineage credential is presented **once** by append on a separate lineage-binding entry whose gate substitutes a non-secret arg before the inner handle sees it; all gates then authenticate `:dao.stream.remote/channel` in `ctx` (rotated credential delivered once on replacing channel). This bound WS channel serves as the pre-ShiBi allow-list for hand-back. Browser `driver/initial` uses a non-durable in-memory progress journal (exclusivity rests on the durable server authority ledger).

---

## 3. Repository & Worktree Map

Verify every branch/SHA directly before mutating anything:

| Directory | Branch | HEAD / Base | State | Notes |
|---|---|---|---|---|
| `/Users/sto/workspace/datomworld` | `master` | `f456a940` | Untracked `collab/` notes & dirty `docs/orchestrator-log.md`, `test/yang/call/depth_probe.edn` | **Do NOT commit Mode 2 WIP here.** Note `feat/dao-star-mode2` branched from `7bddccd3`, so rebase/merge onto latest `master` at final integration. |
| `/Users/sto/workspace/wt-daostar-mode2` | `feat/dao-star-mode2` | `7c0f5421` (ancestor `7bddccd3`) | Clean working tree; has `node_modules` & `build/antlr/` | Unified Spec r1–r3 + Slice 0 (`6f3cefc7`) + Slice 1 (`25818bcc`) + CRLF cleanup (`7c0f5421`). |
| `/Users/sto/workspace/wt-daostar-m2-s0` | `feat/dao-star-mode2-s0` | `e1684898` | Clean; already merged (`6f3cefc7`) | Slice 0 worktree; can be removed once satisfied. |
| `/Users/sto/workspace/wt-daostar-m2-s1` | `feat/dao-star-mode2-s1` | `d7870f2b` | Clean; already merged (`25818bcc`) | Slice 1 worktree; can be removed once satisfied. |
| `/Users/sto/workspace/wt-daostar-m2-s2` | `feat/dao-star-mode2-s2` | `7c0f5421` | **Uncommitted S2a WIP**; has `node_modules` & `build/antlr/` | Resume S2a here. |

Key spec & review archives inside `/Users/sto/workspace/wt-daostar-mode2`:
- `docs/design/dao.star.md` & `docs/design/dao.star.mode2.md`
- `collab/dao-star/1796374829000-architect-dao-star-mode2-scope.{prompt,gpt-6.2-astra.findings,glm-5.4.review}.md`
- `collab/dao-star/1796377835000-architect-dao-star-mode2-r2.{prompt,gpt-6.2-astra.findings,glm-5.4.review}.md`
- `collab/dao-star/1796379551580-architect-dao-star-mode2-r3.{prompt,gpt-6.2-astra.findings}.md`
- `collab/dao-star/1796381838828-architect-dao-star-mode2-r3.reconciled.md`
- Slice 1 sign-off: `collab/dao-star/1796381275096-architect-slice1-r2.gpt-6.2-astra.review.md`

---

## 4. Verified Baseline on `feat/dao-star-mode2` (`7c0f5421`)

All observed results on integrated `feat/dao-star-mode2`:
- **JVM** (`clojure -M:test -n dao.star.facts-test -n dao.star.content-test`): **8 tests, 119 assertions, 0 failures, 0 errors**.
- **Node CLJS** (`PATH="/opt/homebrew/opt/openjdk@25/bin:$PATH" JAVA_HOME="/opt/homebrew/opt/openjdk@25" npx shadow-cljs --config-merge '{:autorun false}' compile test && node target/node-tests.js --test=dao.star.browser-test --test=dao.star.content-test`): **8 tests, 133 assertions, 0 failures, 0 errors** (`dao.star.browser-test`: 5/55; `dao.star.content-test`: 3/78).
- **Linter** (`clojure -M:kondo --lint src/cljc/dao/star/local.cljc src/cljs/dao/star/browser.cljs src/cljc/dao/star/facts.cljc src/cljc/dao/star/content.cljc test/dao/star/browser_test.cljs test/dao/star/facts_test.clj test/dao/star/content_test.cljc`): **0 errors, 0 warnings**.
- **Diff & Guardrails**: `git diff --check master..HEAD` exited 0 (empty); `git diff --name-only master..HEAD -- src/cljc/yin/vm/ucf/rows/` empty.

---

## 5. Exact In-Flight S2a State in `/Users/sto/workspace/wt-daostar-m2-s2`

`gpt-6.2-sol` (`task-1254`, Session-ID `01a240bb-3c39-78f3-934e-06f0b8b87e31`) was working from:
- Brief: `/Users/sto/workspace/wt-daostar-m2-s2/collab/dao-star/1796382327599-codex-s2a-kernel-seam.prompt.md`

### Files Touched in `wt-daostar-m2-s2`
- **Created**:
  - `src/cljc/yin/vm/ucf/holder/kernel.cljc`
  - `test/yin/vm/ucf/holder_kernels_test.cljc`
- **Modified** (diff stat at cutoff: `141 insertions(+), 29 deletions(-)`):
  - `src/cljc/dao/stream/journal/file.cljc` (+17)
  - `src/cljc/yin/vm/semantic/layout.cljc` (+29/-3)
  - `src/cljc/yin/vm/ucf/compose.cljc` (+59/-6)
  - `src/cljc/yin/vm/ucf/holder/driver.cljc` (+52/-6)
  - `src/cljc/yin/vm/ucf/holder/export.cljc` (+7/-2)
  - `test/yin/vm/ucf/compose_test.cljc` (+6/-2)
- **Untouched guardrail**: `src/cljc/yin/vm/ucf/rows/` and `src/cljc/yin/vm/ucf/rows.cljc` have zero changes.
- **Note temp artifacts**: `gpt-6.2-sol` created scratch files `/tmp/s2-test.cljc` and `/tmp/s2-trace.log` during debugging (clean up or fold useful tests into `test/yin/vm/ucf/holder_kernels_test.cljc`).

### Exact Failure at Quota Cutoff
Running `yin.vm.ucf.holder-kernels-test` (`all-kernel-transfers`, cell `:semantic -> :stack`) failed **4 assertions in 2 tests (17 assertions)** as `h2` ran `:running -> :releasing -> :failed`:
```text
{:phase :failed,
 :status :yin.k/ended,
 :detail {:cause :stale,
          :dao.lease/lease "164d385e-07cf-4835-a150-8fbfa9bb2571",
          :dao.lease/observed-lease "bbfe79b3-d819-4098-89d8-4568bef8eaad",
          :dao.lease/released true}}
expected: (= :done (get-in c [:holders "h2" :machine :value]))
  actual: (not (= :done :yin/blocked))
```
Also inspect `git diff src/cljc/yin/vm/semantic/layout.cljc` and `git diff src/cljc/dao/stream/journal/file.cljc` first! Verify why `layout.cljc` (+29/-3) was edited and make sure no change weakens accepted UCF limits (the 5 limits `L`, `S`, `R` in `docs/design/dao.star.mode2.md:50` must remain strictly enforced) or accidentally leaks temp changes.

---

## 6. Recommended Next Sequence (`S2a` -> `S2b` -> `S2c` -> Final Integration)

1. **Finish Sub-slice S2a (`wt-daostar-m2-s2`, when Codex quota resets ~9:00 PM or via available model)**:
   - Audit the existing WIP diff in `wt-daostar-m2-s2` (`layout.cljc`, `file.cljc`, `compose.cljc`, `holder/kernel.cljc`, `holder/driver.cljc`, `holder/export.cljc`).
   - Fix the `:semantic -> :stack` `:stale` lease transition bug in `holder-kernels-test` (notice `h2` transitioned `:running -> :releasing -> :failed` while `observed-lease` differed — check why `h2` didn't stay parked/running or why another candidate held/reclaimed its lease during trace).
   - Verify **all** S2a requirements from `1796382327599-codex-s2a-kernel-seam.prompt.md`:
     - All 9 kernel transfer cells (`{:register :stack :semantic} x {:register :stack :semantic}`).
     - All 5 layout limits (`L`: `:ambiguous-image`, `:free-env-value`, `:installs`; `S`: `:ambiguous-image`, `:installs`, `:free-env-value`, `:retained-ffi`; `R`: adds `:continuation-registers`, rejected on `:register` and accepted on `:stack`).
     - Native `:register` & `:stack` refusing module-requiring tasks before attach.
     - `:steps` fuel budget on all 3 kernels.
     - Candidacy deferral: delayed winner, grant+release decline, silent expiry on `clock` + restart/reopen persistence.
     - Remote-holder entry + candidate journal reclamation after durable retirement & retry fencing.
   - Verify JVM (`yin.vm.ucf.*`), Node CLJS (`yin.vm.ucf.*`), `clojure -M:kondo`, `git diff --check`, and `ucf/rows` untouched -> **Architect (`gpt-6.2-astra`) S2a sign-off** -> commit on `feat/dao-star-mode2-s2`.

2. **Sub-slice S2b (`dao.star` Custody Protocol & Redacted Ledger, `wt-daostar-m2-s2` or `s2b` branch)**:
   - Create `src/cljc/dao/star/custody.cljc` and extend `src/cljc/dao/star/{driver,router,lease}.cljc`.
   - Implement everything in `docs/design/dao.star.mode2.md:54-75`:
     - Export serialization per lineage `S`, pending input held/delivered/released on expiry, driver-minted `K`, offer -> export fact -> gate visibility -> SSE notice, restart reconciliation, partial-write/lost-notice non-unlocking, refused handoff leaves machine running.
     - Browser `driver/initial` (non-durable memory journal), notice deduplication by authority + `A`, Gate 3 fetch + verify, `K` decode, provisional lower, proposal/grant gating `program-step`.
     - Carried stream marker delegation + WS `attacher`/`connect!`/`attach!` over once-bound channel; `channel-gone` vs `not-found` handling; browser `:serve!` restricted to delegated server descriptors.
     - Hostile return validation (§7.7.8 + §7.8 lower steps 1–4, size & `:steps` budget reporting `{:dao.star/error :budget-exceeded ...}`, allow-listed live credential channel check, non-server stream refusal on hand-back).
     - Grammatical redacted `read-ledger!` (classification by export facts' `:dao.star/custody-occurrence K`, `"redacted"` intent, dense prefix retention from `0`, `ok` + `more` ending in `blocked` remote-boundary check, folded cleanly by unmodified `ledger/fold-record`).
     - Semantic-only missing-module fetch loop (`:yin.k/modules`), `compose/enroll!` fenced writer + `target-reader` dedup, lineage renewal from authoritative arbitration ledger + lapse refusal.
   - Verify shared `.cljc` `test/dao/star/custody_test.cljc` + all existing `dao.star.*` tests on JVM & Node CLJS (and Dart load/syntax check if toolchain available) -> **Architect sign-off**.

3. **Sub-slice S2c (Mode 2 Cart + Real-Browser Proof & Final Master Integration)**:
   - Port Mode 2 cart off `dao.await` (default `:register`, also test `:stack` and pinned-module `:semantic` leg).
   - Wire second SSE subscribe exchange distinct from Datastar (`dao-star-handoff`), thin/fat page mode projection, monotonic `:clock` ticks, `pagehide` hand-back.
   - Shadow CLJS release browser build + real-browser DOM harness executing the full integration proof at `docs/design/dao.star.mode2.md:77` (park -> export -> race -> semantic module fetch -> click DOM increment -> enrolled server target append -> disconnect/reconnect/expiry -> allow-listed return -> fault injections: duplicate notices, restarts at every publication boundary, stale epoch, replay, wrong peer, stale origin, oversized pack, module substitution, missing delegation, forged pre-export approval, non-server stream hand-back).
   - Run full JVM, Node CLJS, Dart, real-browser, and `kondo` suites -> rebase/merge `feat/dao-star-mode2` onto latest `master` -> Architect final sign-off -> merge to `master` cleanly (owner gate permitting).

---

## 7. Operational Rules & CLI Gotchas Learned in This Session

1. **Shadow CLJS & Java 25**: System default `java` may be older; Shadow CLJS requires Java 25:
   `PATH="/opt/homebrew/opt/openjdk@25/bin:$PATH" JAVA_HOME="/opt/homebrew/opt/openjdk@25"`
2. **Disable Shadow CLJS `:autorun` on `:test`**: Use build-level override:
   `npx shadow-cljs --config-merge '{:autorun false}' compile test`
   followed by targeted `node target/node-tests.js --test=<ns1> --test=<ns2>`. (Full `:autorun` runs unrelated failing `dao.gui.interaction-test` and stalls on slow query tests.)
3. **New Worktree Bootstrap**: Every new git worktree needs `npm ci --no-audit --no-fund` and `clojure -M:antlr-gen` before Shadow CLJS can compile (`build/antlr/php/js/yang/antlr/gen/php/PhpLexer.js`).
4. **Linter**: Run via `clojure -M:kondo --lint ...`.
5. **Agent CLIs**:
   - **Single `codex` process at a time** (shared ChatGPT Plus quota pool per `docs/agents/team.md`).
   - **Never pass `--permission-mode plan` to `glm -p`** (hangs headless); use `--tools "Read,Glob,Grep"`.
   - **`glm` logs**: Written under `~/.claude-glm/projects/` (not `~/.claude/projects/`). Also `glm` buffers stdout until completion; monitor the `.jsonl` file under `~/.claude-glm/projects/`. Note `glm-5.4` hung repeatedly after multi-turn API requests today; if persistent, pass `--tools ""` or route review through another working independent reviewer.
6. **ASCII / LF Discipline**: Never copy ANSI/terminal `\r` or `nl -ba` trailing tabs into `collab/` markdown files (causes `git diff --check` failures).
7. **Untouchable Semantic Track**: `src/cljc/yin/vm/ucf/rows/` and `src/cljc/yin/vm/ucf/rows.cljc` MUST remain bit-identical to `7bddccd3` / `master`.
