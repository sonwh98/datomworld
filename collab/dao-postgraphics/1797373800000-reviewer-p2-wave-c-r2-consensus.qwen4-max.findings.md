Completed-GMT: 2026-12-16 15:00:24 GMT
Completed-Local: 2026-12-16 22:00:24 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (provider-generated; ZCode qwen4-max consensus follow-up, brief 1797373800000 r2)
# Consensus: Wave C r2 closure of P2-1 / P3-1 / P3-3

Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: gpt-6.3-astra | Assigned: 2026-12-16 21:20:00 +07 | Status: active | Rationale: GPT-authored r2; qwen4-max cross-family consensus authorized for GPT-authored work (team.md), independent of author and of the Qwen-authored blueprint seat.

Scope: re-check only the r2 closure of the three findings I raised in `1797373800000-reviewer-p2-wave-c.qwen4-max.findings.md`, at branch `feat/postgraphics-v11-p2-composer` commit `1cc0fd04` (worktree HEAD). Engineer r2 claims (`…-engineer-p2-wave-c-r2.gpt-6.3-astra.findings.md`) treated as untrusted; every conclusion below re-derived from repository evidence and my own runs. Read-only on all worktree files; no commits; no tracker edits. P3-2/P3-4/P3-5 are orchestrator-accepted-deferred and are NOT relitigated here.

## Independent re-run (CONFIRMED)

- `clj -M:test -n yang.postgraphics.wgpu.composer-test` → **12 tests / 88 assertions / 0 failures / 0 errors** (was 10/73).
- Full 11-namespace Wave C suite → **167 tests / 1099 assertions / 0 failures / 0 errors**. Matches the orchestrator's independent runs.
- r2 delta confined to the two claimed files: `composer.cljc` 468→467, `composer_test.cljc` 247→281. All other 11 sources and 9 other test files match their r1 line counts exactly (catalog 120, wgpu 302, text 804, ui 1131, scene 2069, packing 205, interaction 45, a11y 21, software 31, xr 11, media 13, compute 10; catalog_test 114, stage_test 86, wgpu_test 111, dependency_test 75, generic_test 31). No smuggled edits. `git status --short src/cljc/yang/postgraphics test/yang/postgraphics` empty after my review (worktree untouched).
- On-disk `turn` constants unchanged (`composer.cljc:456-457`: events 64, appends 16, regular 60, writes 15) — P2-1 was closed test-only, as a test-strength finding should be.

## Finding dispositions

finding | final disposition | evidence | remaining action
---|---|---|---
P2-1 (cadence reservation conjuncts vacuous) | **CLOSED — fix complete, methodology validated** | New `lifecycle-reservations` (`composer_test.cljc:208-231`) binds all three constants independently; my on-disk mutants each kill it via the intended assertion (table below). | None. Remote gating may proceed.
P3-1 (no Wave-C-owned bijection negative) | **CLOSED** | New `binding-bijection` (`composer_test.cljc:62-68`) feeds an unused binding `:unused [99 0]` and a dup-valued binding `:shader → (:layout bindings)` through real `custodian/step` `:plan` via the `rejected` helper (`identical?` state + `:validation`). | None.
P3-3 (dead `:history` dissoc) | **CLOSED** | `grep :history composer.cljc` → no matches. Gap replacement still starts from an empty ring (`prior (if gap? [] …)`, `composer.cljc:246`); surface rollover still drops `:barrier :tick :grants` (`:255`). `fail-closed-deadlines` + `semantic-clock-boundary` still green, so gap/rollover behavior preserved. | None.
P3-2 / P3-4 / P3-5 | **ACCEPTED-DEFERRED (orchestrator)** | Not re-examined per instruction. | Carry as deferred; no merge impact.

## Mutation-methodology challenge (the core ask)

The engineer proved the mutants in a **separate JVM, loading each `turn` variant from the original source string**, reporting "8 passing assertions, 1 expected failure, 0 errors" per mutant and actuals 64 / 16 / 68. I challenged whether a string-load genuinely exercises the test rather than a no-op redefinition, and whether it is equivalent to an on-disk mutant.

**My stronger reproduction — true on-disk-copy mutant.** I copied `composer.cljc` into a temp source root (`/tmp/wavec-mutant-review/root/yang/postgraphics/wgpu/composer.cljc`), mutated ONE constant there, and prepended that root to the classpath via `-Sdeps '{:paths [temp-root …original paths…]}'` so the mutant file shadows `src/cljc` (verified `-Spath`: temp root position 1, `src/cljc` position 3). The full namespace recompiles from the mutated file exactly as a real regression would; no worktree file was edited. Ran `-n yang.postgraphics.wgpu.composer-test` (namespace-restricted, avoiding an unrelated ANTLR `PhpLexer` load that the `-v` whole-tree scan triggered):

Mutant | FAIL site | expected | actual | suite result
---|---|---|---|---
regular 60→640 | `composer_test.cljc:220` | `(= 60 (:regular quiet) (:events quiet))` | `(not (= 60 64 64))` | 12 tests, 1 failure, 0 errors
writes 15→150 | `composer_test.cljc:222` | `(= 15 (:writes busy) (count (:appends busy)))` | `(not (= 15 16 16))` | 12 tests, 1 failure, 0 errors
events 64→640 | `composer_test.cljc:230` | `(= 64 (:events (run state (conj normal :facts :release))))` | `(not (= 64 68))` | 12 tests, 1 failure, 0 errors
pristine | — | — | — | 12 tests, 88 assertions, 0 failures, 0 errors

Each mutant kills exactly ONE assertion (the other 87 pass), and the actuals (64 / 16 / 68) match the engineer's string-load report exactly. **Conclusion: the string-load method is sound and equivalent to an on-disk mutant for this change.** Reason: `turn` is a self-contained `defn` whose only callees (`transition`, `lifecycle`, `snapshots`) are untouched by a constant mutation, and Clojure resolves the `c/turn` var by deref at call time (no direct-linking here), so installing a mutated `turn` — whether by eval'd source string or by file recompile — is the same observable function. A no-op installation would have produced 9 passes / 0 failures, not the reported 1 failure; the kills themselves evidence the mutant was live. My file-recompile removes any residual doubt.

**Why the independent normal-only run is necessary (validated, not just asserted).** Because the scheduler polls lifecycle FIRST, a mixed schedule alone cannot distinguish `regular=60` from `regular=640`: lifecycle takes 4 events, then normal fills to the total cap 64 either way (4+60). The `quiet` run (17 normal ports pre-seated at position 0, poll returns `[0 {}]` → duplicate-position `transition` yields `[s nil]`, no append) removes lifecycle and the append pressure so `regular` is the sole binding constraint — pristine stops at regular=events=60; the 60→640 mutant runs to the events-64 cap (regular=64) and fails `:220`. My mutant confirms regular is killed ONLY by the quiet assertion, proving the engineer's design reasoning correct. The `busy` run (fresh state, each port's first poll → `[:discard {}]` append) binds `writes=15` (the appends-16 cap catches the relaxed writes at 16, matching "16 normal writes"). The mixed `:facts :release` run binds total `events=64` (8 lifecycle + 60 normal); relaxing to 640 lets it reach 68. The mixed run also asserts the reservation payload directly: `(:facts @calls)=4` polls and `(:appends mixed)=[[:facts {}]]` — exactly one lifecycle append survives normal saturation. This is precisely the "reserve four events and one append for lifecycle" conjunct (dao.nao.wgpu.md:339) that r1 left unfalsified.

**P3-1 soundness without mutating B.** The base compute plan is accepted (`transitive-plan` proves it); `binding-bijection` changes ONLY the bindings map (add unused, or duplicate a value). The resulting `:validation` refusal with `identical?` state therefore comes from the custodian's bijection conjunct (`requirement-writes`: count + set-equality), not an incidental type error — both bad ids are positive pairs that pass the val-type check. Wave C now owns this negative through the real reducer; B's frozen code was not touched.

## Verdict

**READY** for remote gating to proceed. All three r2 closures are genuine: P2-1's fixture falsifies the reservation constants 60/15/64 independently (mutant-proven by a true on-disk recompile, stronger than the engineer's string-load, with matching actuals), P3-1 owns a real-reducer bijection negative, P3-3 removes dead code without behavior change. No new finding; no incomplete fix; no P0/P1. The six binding Wave C conditions remain satisfied. P3-2/P3-4/P3-5 stay accepted-deferred. The row-28 ☑ flip and `subsystems.edn` amendment remain orchestrator-owned.

### Remote gates required (unchanged from r1; JVM-only verified this session)

1. **Node / CLJS** — browser test build over `yang.postgraphics.*`; cross-runtime SHA-256 freeze vs BLAKE3-256 module digest and compute fixture address `:segment/blake3-95749ddc…` reproduce on Node.
2. **Dart / CLJD** — `bb test:cljd` (emulator + real device, v11:535) for the CLJD geometry/material path and `dart:math` branches.
3. **Jolt** — direct-launcher generic compute/stream fixture + `dependency_test` :jolt closure audit on the Jolt host (geometry is CLJ/CLJS/CLJD per §9, not a Jolt gate).
4. **G2** — changed-gates routing for the `yang.postgraphics` + `dao.nao` surface; wide-change exit-2 → full quick lane (build-n-test.md:96-99); pre-push ledger row-count check if a shared ledger is touched.
5. **shiva subsystem** — `src/dev/subsystems.edn` R11 amendment (orchestrator-owned) so the 11 new namespaces leave the `unmapped` residual shard (build-n-test.md:125-129).

Cross-runtime parity, Naga/WebGPU validation, hardware readback (≤2/255) and performance/admission benchmarks remain open D/P3 gates, not Wave C merge blockers.