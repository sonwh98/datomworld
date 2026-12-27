Completed-GMT: 2026-12-26 19:17:44 GMT
Completed-Local: 2026-12-27 02:17:44 +07
Coding-Agent: GLM-5.4 (Graphics/Systems Engineer, Z.AI Start Plan lane)
Model: account:zai-start-plan/GLM-5.4

# Fix-R6 — `feat/earth-moon-flow-dsl`: second-opinion P1-1 / P1-2 / P2-1 + CLJD reader-conditional gate

- **Worktree:** `/Users/sto/workspace/datomworld-earth-moon-flow`
- **Branch / baseline:** `feat/earth-moon-flow-dsl` @ `f9a2075de` (uncommitted working diff)
- **Verdict:** all three second-opinion findings and the tri-host CLJD gate are fixed and verified on three hosts. Every fix element is mutation-tested. Ready for architect re-review. Nothing committed, merged, or pushed.
- **Final SHA-256 of the reviewed bytes:**
  - `src/cljc/datomworld/demo/earth_moon_host.cljc` `8344e0fdf7de4e78ec6bc2998176111393b9cf3c507aa14d261c3e64ba6e969c`
  - `src/cljc/datomworld/demo/earth_moon_vm.cljc` `c00b762653b9103f3424bde2b18edac19594f41b3011539692e100530467880`
  - `test/datomworld/demo/earth_moon_host_test.cljc` `63c617a993a740fc5399b400966d29d0bd82b393c5f145aeb3faa0b7f3414ea0`

## 0. Read this first: the brief's premise was stale, and the inherited tree was broken

The brief described the working diff as the R6-approved state (77 / 5,015 / 0 / 0) with the three findings still open. That was not the tree I received.

**What I actually inherited.** The worktree already contained a large, entirely unverified partial fix for all three findings. Timeline from file mtimes and artifacts: `earth_moon_host.cljc` written 01:09:17, `earth_moon_host_test.cljc` written 01:10:39, and the unsandboxed `qwen4-max` run dispatched for this same fix (`collab/dao-postgraphics/1798326000-fix-r6-earth-moon-flow-dsl.qwen4-max.out.md`) died at 01:10:41 with `[API Error: You've used up your weekly credits...]`. It never ran a single verification command. The tri-host verifier independently reached the same conclusion (its findings, "Environmental Notes" item 5). I confirmed by SHA-256 that my starting bytes were identical to what the verifier recorded (host `1d469732…`, test `d0507504…`).

Already present in that tree: the `(not (retired? host))` guards in `reply!`/`tick!`/`input!`/`stop!`/`surface!`, `rb/make-attacher` in `boot-flow!`, `close-owned-stream!` after `::flow/ok`, `publish-fact-via-flow!` inside the fence, a single `dispatch-state*` atom `{:retired? false :depth 0}`, and a new `r6-handoff-custody-and-atomic-retirement` deftest.

**Baseline of the inherited tree on the seven JVM namespaces (my first action, before any edit):**

```
Ran 78 tests containing 4957 assertions.
5 failures, 5 errors.
```

So the inherited fix made things *worse* than R6: four previously passing tests now ERROR. I treated the inherited state as untrusted, audited it against `flow.cljc` and `ringbuffer.cljc`, and corrected three defects in it (section 2). The Node lane had passed on that same tree only because every handoff test lives in a JVM-only `#?(:clj …)` block.

## 1. Defects found in the inherited partial fix (all corrected)

### 1a. `retire-connection!` could never retire anything (P2-1 broken, and it re-broke P1-1)

The inherited implementation was `(compare-and-set! dispatch-state* {:retired? false :depth 0} {:retired? true :depth 0})`. Clojure's `compare-and-set!` matches its expected value by **identity** (`AtomicReference.compareAndSet`), not equality, so an equal map literal never matches the object stored in the atom. Every retirement returned `false`, so every handoff from `:on-reply` threw `{:reason :predecessor-busy}`. Confirmed empirically in a REPL:

```
CAS against equal-but-not-identical literal -> false
CAS against the exact read object          -> true
```

**Fix** (`earth_moon_host.cljc:429-451`): read the state, decline if already retired or `depth > 0`, otherwise CAS against the exact object just read, retrying on contention. The docstring already promised "the transition succeeds only from `{:retired? false :depth 0}`"; now it is true.

### 1b. The inherited P1-2 regression test did not reach `flow/boot!`

Its fake `:requests` handle implemented `IDaoStreamDescriptor`/`IDaoStreamWriter`/`IDaoStreamClosable` but not `IDaoStreamReader`, so `(newest-request-cursor requests)` threw `IllegalArgumentException: No implementation of method: :cursor` *before* boot. It reproduced nothing and aborted the rest of the deftest. Rewritten (section 3).

### 1c. The attacher alone turns the reviewer's Probe 2 into a different hazard

With Flow minting attachments by ring identity, a *closed* `rb/attach!` attachment passed as `:facts` no longer fails at the port cursor; it now **boots successfully**, retires the predecessor, and hands the receiver a facts boundary writer that is already closed (the injected writer is the caller's handle). Mutation M6 below is the proof: without my liveness probe, the probe's `attach` returned normally, the predecessor was retired, and the next `tick!` threw `{:reason :connection-retired}`. **Fix** (`:327-342`): `stream-descriptor` now also requires `(stream/cursor handle stream/anchor-oldest)` to be `:dao.stream/ok`, so a released handle is refused with `{:reason :stream-not-live}` before Flow acquires anything or a predecessor is retired.

## 2. Changes to `src/cljc/datomworld/demo/earth_moon_host.cljc`

Net diff versus the inherited tree is 53 lines, in five places. Everything else in the inherited fix was audited and kept unchanged.

| Line | Change | Finding |
| --- | --- | --- |
| 327-342 | `stream-descriptor`: liveness probe, throws `{:reason :stream-not-live}` | P1-2 (my addition, see 5c) |
| 429-451 | `retire-connection!`: identity-safe CAS on the exact read state, retry loop | P2-1(c) |
| 863-897 | `pump!`: `(swap! dispatch-state* update :depth inc)` sits immediately before `try`; the request-cursor `reset!` is the first form inside the fence; docstring updated | P2-1(a),(b) + approved addition |
| 934-950 | `reply!`: docstring documents the skipped follow-up pump; guard `(when (and (= :yin-vm driver) (not (retired? host))) (pump! host))` kept | P1-1 |
| 987, 999 | `exchange!`: `(when-not (retired? h) (pump! h))` in the `:manual` branch and the `:earth-moon/close` branch | P1-1 (approved addition) |

Kept unchanged after audit: `rb/make-attacher` at `:389`; `close-owned-stream!` for `requests`/`facts`/`commands` at `:803-805` after `::flow/ok` on the unretired owner path; the retired-sender path that never touches owner handles; guards in `surface!` `:1043`, `tick!` `:1079`, `input!` `:1094`, `stop!` `:1108`.

Contract checks I performed in `flow.cljc` / `ringbuffer.cljc` before trusting the attacher: cursors are plain `{identity position}` pairs and not attachment-scoped (so the cross-handle `validate-request-cursor!` probe is valid); `release-entry` closes only the `:attach` handle; `RingHandle.close!` with `owner? false` freezes that attachment and never sets `:closed?`; boundary writers still go through the injected owner handles, so `close-owned-stream!` is what actually closes owned rings on teardown.

`src/cljc/datomworld/demo/earth_moon_vm.cljc`: **not modified by me** (hash identical to the inherited file).

## 3. Changes to `test/datomworld/demo/earth_moon_host_test.cljc`

### CLJD gate — all 13 bare `#?(:clj …)` sites

ClojureDart evaluates reader conditionals with `#{:cljd :clj}`, so a bare `#?(:clj …)` leaked JVM-only code into the Dart build. All 13 fixed with the `:cljd`-first rule; zero bare sites remain in all three files (verified with `grep -E "#\?\(@\)?\(:clj[ )]"`).

- **ns form:** `#?@(:cljd [] :clj [[clojure.java.io :as io]])`, `#?@(:cljd [] :clj [[clojure.set :as set]])`, `#?@(:cljd [] :clj [(:import (java.io PushbackReader))])`.
- **10 JVM-only blocks → `#?(:cljd nil :clj …)`** at lines 458, 535, 1203, 1255, 1365, 1496, 1583, 1653, 2012, 2303. Line 1653 (the R6 test) was *new* in this round, introduced by the inherited partial fix.
- `[dao.stream.ringbuffer :as rb]` added inside a `#?@(:cljd [] :clj …)` splice (its only use is JVM-only; an unconditional require drew an unused-namespace warning on the CLJS pass).

### `r6-handoff-custody-and-atomic-retirement` (line 1653) — rewritten

- **P1-1, `:on-reply` during an async settlement (2 cases):** `asset-reply!` and direct `reply!` both hand off from `:on-reply`; asserts no throw, sender retired, receiver created and live, earth request settled before transfer, receiver settles stranded requests and keeps ticking.
- **P1-1, `:on-state` handoff (6 table-driven cases):** `tick!`, `input!`, `surface!`, `stop!`, `exchange!` in `:manual` mode, `exchange!` of `:earth-moon/close`. Each asserts the sender is retired, the call did not throw, and the receiver is created. This is the reviewer's Probe 4 plus the two `exchange!` sites.
- **P1-2, two cases:** (1) the reviewer's exact probe — a closed `rb/attach!` attachment passed as `:facts` — now asserts `{:reason :stream-not-live}`, predecessor unretired, predecessor still ticks; (2) a genuine in-`flow/boot!` failure — a handle that passes the descriptor and liveness probes but is not a ring state — asserts `::flow/acquisition-failed`, predecessor unretired and operational.
- **P2-1:** `retire-connection!` from inside `interpret!` returns `false`; the synchronous reply still settles; idle retirement returns `true`; a second call returns `false`; a retired sender's `pump!` throws. An `add-watch` on the request cursor (watches run synchronously on `reset!`) observes `depth 1` at the exact moment the cursor advances, which pins the fence ordering.

One test-setup mistake on my side, corrected before it reached this report: my first `:manual` case called `pump!` and expected `:ready`, but `:manual` never auto-opens, so `exchange! :earth-moon/render` was correctly refused with "Request outside active session". That was my test, not a product bug; the case now opens explicitly via `exchange!` first.

## 4. Verification (exact totals, all on the final bytes above)

| Gate | Command | Result |
| --- | --- | --- |
| JVM, 7 namespaces | `mise exec -- clojure -M:test -n …host-test -n …session-test -n …vm-test -n …jvm-test -n …mac-test -n …input-test -n …scene-test` | `Ran 78 tests containing 5103 assertions.` `0 failures, 0 errors.` exit 0 |
| clj-kondo | `clojure -M:kondo --lint` on the three files | `linting took 1645ms, errors: 0, warnings: 0` exit 0 |
| cljstyle | `mise exec -- cljstyle check` on the three files | exit 0, no output |
| whitespace | `git diff --check` | exit 0 |
| native | `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | exit 0, empty |
| **Dart compile (the gate)** | `mise exec -- clojure -M:clojuredart:cljd compile datomworld.demo.earth-moon-host-test` | `Compilation succeeded - All clear!` exit 0 |
| Dart run, this namespace | `flutter test test/cljd-out/datomworld/demo/earth-moon-host-test_test.dart` | `00:05 +20: All tests passed!` exit 0 |
| Dart, all 6 cljc namespaces | `bb src/dev/cljd_agg.clj --only …` (6 namespaces) | `Compilation succeeded`, `Running 6 test files in 6 shards`, `01:11 +63: All tests passed!` exit 0 |
| Node, bonus | shadow-cljs `compile test` (7 namespaces) then `node target/node-tests.js` | `Build completed. (226 files, 6 compiled, 0 warnings, 94.02s)`; all 7: `Ran 69 tests containing 828 assertions. 0 failures, 0 errors.`; host-test: `Ran 20 tests containing 319 assertions.`; the 6 cljc namespaces: `63 / 770 / 0 / 0` |

JVM went from 77 / 5,015 (R6) to 78 / 5,103. Node and Dart totals equal the tri-host verifier's numbers on the inherited tree for the unchanged lanes, which is the expected result: `#?(:cljd nil :clj …)` is removed on CLJS exactly as the bare form was, and `#?@(:cljd [] :clj …)` splices nothing.

I ran the Node and full Dart lanes although only the Dart compile was requested, because my edits touch shared cljc that the other five namespaces compile against.

Two process notes, since an exit code is not the artifact. My first kondo invocation and my first shadow-cljs invocation both *returned 0 without doing the work*: zsh passed an unquoted variable as one space-filled path (kondo: `file does not exist`), and the `--config-merge` regex lost its backslash escapes through the shell wrapper (shadow printed its help text). I caught both by reading the output, and reran with explicit paths and an escape-free `[.]` regex. The totals above are from the reruns.

## 5. Mutation checks — 8/8 detected

Each fix element was reverted individually in `earth_moon_host.cljc`, the host-test namespace run, and the file restored byte-for-byte (SHA-256 verified after every mutation and at the end). Every mutant was paren-balance-checked offline before its run.

| # | Reverted element | Result | Failing tests |
| --- | --- | --- | --- |
| M1 | identity-safe CAS → equal-map-literal CAS (the inherited defect) | DETECTED | 27 failures / 4 errors across 5 tests: the 4 that ERRORed on the inherited tree + R6 |
| M2 | `reply!` follow-up pump unguarded | DETECTED | R6, 2 failures (`asset-reply!` and `reply!` cases) |
| M3 | `tick!`/`input!`/`stop!`/`surface!` guards removed (the pump! loop guard deliberately kept) | DETECTED | R6, 4 failures (the four `:on-state` cases) |
| M4 | both `exchange!` guards removed | DETECTED | R6, 2 failures (`:manual` and `:earth-moon/close` cases) |
| M5 | `rb/make-attacher` → raw owner handles (the reviewer's pre-fix attach) | DETECTED | R6 + `boundary1-flow-vm-admission-validation-and-safe-sender-close` |
| M6 | liveness probe removed | DETECTED | R6, 3 failures / 1 error |
| M7 | `close-owned-stream!` ×3 removed | DETECTED | 9 failures across 4 pre-existing stream-closure tests |
| M8 | cursor advance moved back outside the fence | DETECTED | R6, exactly 1 failure (the watch-based fence assertion) |

M5 reproduces the reviewer's Probe 2 verbatim: outcome `::flow/cursor-failed`, then `(host/tick! h1 116)` fails with `Earth/Moon Boundary 1 Flow stage faulted … :dao.stream/closed`. M5 is caught twice, on the rollback path by the new R6 case and on the close path by the pre-existing "closing a migrated sender while receiver is live" test.

## 6. Scope: what went beyond the literal brief

Listed explicitly so each can be accepted or rejected on its own.

- **(a) `exchange!` guards** (`:987`, `:999`). The same unguarded post-`publish!` `(pump! h)` pattern the reviewer listed for four other entry points. **Approved by the coordinator mid-task.** Covered by M4.
- **(b) Request-cursor advance inside the fence.** Closes the window the reviewer called out between the cursor advance and the depth increment. **Approved by the coordinator mid-task.** Covered by M8.
- **(c) Liveness probe in `stream-descriptor`** (`:327-342`). **Not pre-approved; my addition.** It is a direct consequence of the reviewer's own recommended fix: without it their Probe 2 produces a receiver with a dead facts writer and a retired predecessor (M6). It only refuses handles that cannot open a cursor; all production constructors feed `boot-flow!` live ringbuffer handles (checked: `earth_moon.cljd`, `earth_moon.cljs`, `earth_moon_jvm.clj`). If you would rather handle a released handle differently, revert this one hunk; M6 shows what it protects.
- **(d) `cljstyle fix`** applied to the two files I edited. Verified token-preserving: both files hash identically before and after with all whitespace stripped.
- **(e) Node lane and full six-namespace Dart lane** run in addition to the requested checks.

## 7. Unresolved concerns and honest limits

1. **No concurrent test of atomic retirement.** The single-atom CAS is correct by construction and is exercised single-threaded (refused mid-dispatch, accepted idle, single-use). I did not write a multi-threaded JVM test that races a handoff against a dispatch; under the "serialized host calls" scope Codex R6 signed off, that gap is unchanged in kind, but the TOCTOU window the reviewer described is now closed structurally rather than probabilistically.
2. **`on-raw-reply` and the `failure*` bookkeeping in `pump!` still run after `on-reply`.** If `:on-reply` hands off, `:on-raw-reply` is invoked on a retired connection. This is the pre-existing R3-approved "hand off inside `:on-reply` stops the sender before the next drain" behavior; I left it alone rather than widen scope.
3. **A directly retired owner with no receiver never closes its own rings.** This is the documented retired-sender path ("never touches shared owner handles"). Unchanged by this round; noting it because the P2-1 test now ends in exactly that state.
4. **`.flutter-plugins-dependencies`** was rewritten by the Flutter toolchain on each Dart run (a one-line path churn in a generated file). It was clean before I started; I restored it with `git checkout --` after each run and it is clean now (`git diff --exit-code` = 0). The untracked `node_modules` symlink is the verifier's, not mine. `test/cljd-out`, `build/cljd-agg` and `target` are gitignored.
5. **Not done, by instruction:** no commit, merge, or push; `native/jolt-wgpu/` untouched (diff empty); `flow.cljc` not modified (all fixes are host-boundary effects; the shared core stays shared).

## 8. Final worktree state

```
 M src/cljc/datomworld/demo/earth_moon_host.cljc   (918 lines changed vs f9a2075de; 53 vs inherited)
 M src/cljc/datomworld/demo/earth_moon_vm.cljc     (unchanged by me)
 M test/datomworld/demo/earth_moon_host_test.cljc  (1117 lines changed vs f9a2075de; 312 vs inherited)
```

No other tracked file is modified. Scratch files (mutation harness, logs, snapshots) live under `/tmp/emf-r6/`, outside the repository.
