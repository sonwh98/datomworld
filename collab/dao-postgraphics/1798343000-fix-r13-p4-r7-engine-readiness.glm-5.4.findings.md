Completed-GMT: 2026-12-26 19:20:24 GMT
Completed-Local: 2026-12-27 02:20:24 +07
Coding-Agent: ZCode (Engineer delegate, Graphics/Systems Engineer role, Start Plan lane)
Model: account:zai-start-plan/GLM-5.4

# Fix round 13 — agy second-opinion adversarial review (Track 4, R2): 3 P1 · 2 P2 · 1 P3

Worktree `datomworld-p4-r7-readiness`, branch `feat/p4-r7-engine-readiness`, HEAD
`f9a2075de` (unmoved). **Not committed, merged or pushed.** `native/jolt-wgpu/`
untouched (diff vs baseline empty). All six findings are fixed and regression-locked;
`dao.engine-test` passes on **JVM, Node (CLJS) and Dart (CLJD)** at 34 tests / 0
failures.

Production changes are confined to `src/cljc/dao/engine.cljc`. I did not edit
`compute.cljc` (it still carries only earlier rounds' modifications, hash unchanged).

## Design decision for P1-3 (the one finding that required a choice)

The review offered two routes: decouple the physical GPU revision from the logical
lease revision, or require epoch fencing on every `:cpu -> :wgpu` transition.

**Chosen: decoupling.** Each custody buffer now carries two revisions.

- `:revision` — the LOGICAL content revision. Advanced by every commit, CPU or
  WGPU. This is what leases and submitted readers match against. Unchanged semantics.
- `:gpu-revision` — the PHYSICAL WGPU boundary revision. Advanced only by operations
  that actually reach the device: a WGPU commit, a confirmed WGPU submission
  (`release-write-buffer` with `compute-submitted?`), and a confirmed restore.
  Compiled passes must name this, never `:revision`. `nil` means the engine has not
  observed the buffer on the device in this epoch; it materializes at `[1 0]`.

**Why not epoch fencing.** The boundary has no non-loss epoch transition: `:epoch`
never changes inside `boundary.cljc`, and a command whose epoch differs from the
boundary's is refused `:stale` (L1027). A new epoch only comes from opening a new
boundary, i.e. real device loss. Epoch-fencing every `:cpu -> :wgpu` switch would
therefore mean simulating device loss on each switch — fresh custody, every device
buffer recreated — and it would change the exact-mode switch semantics the suite
explicitly protects ("preserves generation and custody"). Decoupling removes the
conflation at its source and keeps both behaviours.

It also composes with the boundary's actual rules, which I verified in source before
designing: a pass may write only `expected = committed` and `next = committed + 1`
(L331–333); a new resource must be created at `[1 0]` and a replacement must be
`expected + 1` (L424–428), so no single command can bridge a revision gap larger
than one — exactly why the reviewer's 3-tick probe could not be repaired by one
patch.

### A hole I found in my own first cut, and how it is closed

My first implementation recorded a confirmed restore as "unobserved buffer → `[1 0]`,
observed → `r + 1`". The 1-tick and 3-tick rows of the new parametrized regression
(the ones where the restored buffer is `:buf/b`) failed on a **fixed** engine. The
cause is real, not a test error: the engine never observes the host's `:put` that
allocates `:buf/b`, so `:gpu-revision` is `nil` even though the buffer is on the
device. The engine read `nil` as "not there → fresh at `[1 0]`" while the host
*patched* the allocated buffer to `[2 0]`. "The engine has not observed it" is not
the same fact as "it is not on the device", and no engine-side rule can recover
that distinction.

Resolution: the host is the only party that knows what the device holds, so
`confirm-restore` gained an optional second argument.

- `(confirm-restore state)` — the documented simple protocol: unobserved → `[1 0]`
  (always true after epoch recovery or a CPU-only open, when the device really is
  empty), observed at `r` → `r + 1` (one patch or replace).
- `(confirm-restore state {:restored-revision r})` — the host reports what it did.
  Validated as a legal boundary revision (non-zero word pair), else refused
  `:invalid-restored-revision` with the restore left pending.
- `restore-confirmed` now reports the recorded `:gpu-revision`.

A custody/device mismatch fails closed, never silently: the boundary refuses the
next dispatch `:stale`, which the R11 logic quarantines.

**Host contract to carry forward** (no host lowering exists in `src/` yet): compile
passes from `:gpu-revision` (treat `nil` as `[1 0]`), and report the restored
revision whenever the restore is not exactly "one patch of an observed buffer" or
"a fresh materialization of an unobserved one".

## Changes

### `src/cljc/dao/engine.cljc`

**P1-1 — submitted GPU readers keyed by revision** (`register-submitted-reader`
~L625, `retire-submitted-reader` ~L660). Custody `:submitted-readers` now holds
`[revision reader-id]` pairs, mirroring `:pins`. `retire` checks `contains?` against
that pair and disj's the pair, so a stale or duplicate retirement naming an older
revision of the same physical buffer no longer unpins a newer revision's reader. It
returns `:ok` with `:buffer nil` when the pair is not registered, symmetric with
`release-reader-lease`. Every other reader of the set only tests emptiness.

**P1-2 — epoch recovery fences published GPU readers** (`reset-to-checkpoint`
~L1327–1337). When `new-epoch > old-epoch`, `:submitted-readers` is cleared to `#{}`
on every `:published` entry. Applied last so it also covers the checkpoint revision
rebuilt from the pre-existing entry. `:leases` are untouched (not epoch-scoped;
they resolve to retained immutable content).

**P1-3 — two revisions per buffer.** `make-custody` (~L399–422) documents and
initializes both (`:buf/a` `[1 0]` on a `:wgpu` open, else `nil`; `:buf/b` and extra
buffers `nil`). New private `gpu-revision-written` (L425). Writers:
`commit-write-buffer` advances it only when `gpu?` (L502); `release-write-buffer`
advances both revisions together on a confirmed WGPU submission (L522). Leases and
readers still match on the logical `:revision`. `confirm-restore` (L1346–1400) as
described above.

**P2-1 — device loss** (`apply-result-fact` ~L994–1003). `:lost` and
`:dao.nao.wgpu/lost`, in `:status` or `:acceptance`, now take the quarantine branch
alongside `:acceptance-unknown`, with reason `:device-lost`: write buffer
quarantined, `:pending-step` cleared, stage `:halted-quarantine`. Correlation is
checked first, so an uncorrelated `:lost` never touches a foreign step. `:device-lost`
matches existing vocabulary (`composer_flow.cljc:196` already maps `:lost` to it).

**P2-2 — `switch-backend` gates** (~L1475–1487). `:wgpu` is refused
`:gpu-unavailable` in both modes unless capabilities declare `:wgpu-available?`
(an omitted capability means unavailable, exactly as `select-backend` already
treats it). In `:exact` mode any switch is refused `:quarantine-requires-epoch-recovery`
while a buffer is quarantined. The parity-only refusal `:exact-mode-gpu-unsupported`
is preserved for the available-but-no-parity case.

### `test/dao/engine_test.cljc`

- **P3-1** (L658): the vacuous `:leases` assertion now reads `:pins`.
- **Helpers** (L185–215): `gpu-revision`, `mock-buffer-revision`,
  `patch-buffer-command`. `advect-command-batch` (L101) gained optional
  `:read-buffer` / `:write-buffer` roles with unchanged defaults — the pass was
  hardcoded to read `:buf/a` and write `:buf/b`, which is only the right direction
  for an even number of CPU ticks.
- **P1-3 regression**, extending `r7-regression-exact-mode-switch-requires-gpu-residency`
  (L1720–1905) as the review asked — the compiled pass is now actually executed
  against the mock after the switch:
  - the reviewer's round trip parametrized over **1, 2 and 3 CPU ticks**: the
    restored buffer is patched on the mock, custody's physical revision is asserted
    equal to the device's, and the pass compiles from `:gpu-revision` and executes
    with no `:stale`;
  - a **negative control**: the same scenario compiled from the LOGICAL `:revision`
    is refused `:stale`, proving the mock discriminates (and documenting why the
    decoupling exists); it also pins the default one-argument restore rule and the
    `:invalid-restored-revision` refusal;
  - the **CPU-only-open** variant: a never-observed buffer is restored at `[1 0]`
    by a fresh `:put`.
- **New deftests**: `r7-regression-submitted-readers-are-keyed-by-revision` (L2526,
  mirrors the lease-pins test per the reviewer's probe),
  `r7-regression-epoch-recovery-fences-published-gpu-readers` (L2572),
  `r7-regression-device-lost-quarantines-in-flight-step` (L2615, five fact shapes
  plus the uncorrelated control),
  `r7-regression-switch-backend-honors-availability-and-quarantine` (L2672).

## Verification (exact totals)

| Gate | Result |
|---|---|
| **Red** — final regression tests, **unfixed** engine | `Ran 34 tests containing 1143 assertions.` **`98 failures, 0 errors.`** |
| **Green** — JVM, `clojure -M:test -n dao.engine-test` | `Ran 34 tests containing 1153 assertions.` **`0 failures, 0 errors.`** |
| `clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc` | `errors: 0, warnings: 0`, exit 0 |
| `mise exec -- cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc` | no output, exit 0 |
| `git diff --check` | exit 0 |
| `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | exit 0 |
| Dart, `mise exec -- bb src/dev/cljd_agg.clj --only dao.engine-test` | `Compilation succeeded`, 0 diagnostics in modified files, **`00:01 +34: All tests passed!`**, exit 0 |
| Node, shadow-cljs compile then `node target/node-tests.js --test=dao.engine-test` | `Build completed. (73 files, 3 compiled, 0 warnings)`; `Ran 34 tests containing 1153 assertions. 0 failures, 0 errors.` |

Baseline was 30 / 916. Delta: **+4 tests, +237 assertions, 0 failures.**

### Red breakdown by finding (unfixed engine)

| Finding | Test | Failures |
|---|---|---|
| P2-1 device loss | `…device-lost-quarantines-in-flight-step` | 45 |
| P1-3 physical revision | `…exact-mode-switch-requires-gpu-residency` | 24 (8 each for 1, 2, 3 ticks) |
| P2-2 switch gates | `…switch-backend-honors-availability-and-quarantine` | 11 |
| P1-1 reader keys | `…submitted-readers-are-keyed-by-revision` | 10 |
| P1-2 fenced readers | `…epoch-recovery-fences-published-gpu-readers` | 8 |

Every pre-existing test passed throughout the red run. Two blocks are guards rather
than red detectors by design and pass on both engines: the negative control (it
characterizes the boundary's strictness) and the CPU-only-open block (it pins the
fix's fresh-materialization rule).

**Caveat on the red count.** The red run was captured on the test code before the
last 10 assertions were added while closing the P1-3 design hole (the
`restore-confirmed :gpu-revision` checks, the default-rule check, the
`invalid-restored-revision` checks, and two buffer-role checks). Those 10 are
exercised in the green. I did not re-run the unfixed engine against the final test
file, because the pre-R13 `engine.cljc` exists only as an uncommitted state I had
already edited.

## Process notes — my own defects, all caught before any result was trusted

1. **Test bugs in my first draft** (found by inspecting why tests failed, not by
   assuming the engine was wrong): three `seed` maps omitted `:byte-size`;
   `(first (apply-result-fact …))` destructured the state instead of the events;
   the CPU-only-open block assumed the wrong buffer becomes active-read; I asserted
   the `:exact`-mode event name for `:visual` switches; I "switched" to the current
   backend, which correctly short-circuits `:backend-unchanged`; and the P1-1 test
   registered its reader after the buffer had already been legitimately freed.
2. **Hardcoded helper roles.** `advect-command-batch` could only compile one
   ping-pong direction; fixed with optional roles (defaults unchanged).
3. **A real design hole** in my first P1-3 cut, described above — found because the
   1- and 3-tick rows failed on the fixed engine.
4. **Three delimiter errors** in `confirm-restore` edits, each caught by the
   string/comment-aware bracket check before a JVM run; one `&&` chain stopped at
   that check and printed the previous run's totals — I caught the stale log and
   re-ran with the log deleted first.
5. **First kondo run: 1 warning** (redundant `let`), **first cljstyle run:** 11
   alignment hunks, all in my new code. Fixed; `cljstyle fix` changed only whitespace
   and only inside my regions (engine: 3 lines; test: 22 lines), verified by
   `diff -w` against a snapshot. All gates and the full suite were re-run after.

## Worktree hygiene

- The Dart run touched exactly one tracked file, `.flutter-plugins-dependencies`;
  restored and verified back at the HEAD hash `b2ba8c29…`.
- Tracked state identical to the pre-run snapshot (only the 3 modified source
  files). Source hashes unchanged by the Dart and Node runs.
- Final hashes: `engine.cljc` `6302c4d2…4215a5`, `compute.cljc` `64d386ce…0d9f3`
  (unchanged from R12), `engine_test.cljc` `f07d8a9a…3578d7`.
- Dart and Node outputs are gitignored. The `node_modules` symlink, ANTLR sources
  and cljd outputs from the agy run remain in place; the Dart lane needs them.

## Not verified

- The `:jolt` branch of every reader conditional was not exercised (no jolt lane).
- Only `dao.engine-test` was run on Dart and Node. No other namespace calls the
  changed functions (checked), so no other namespace is affected.
- Deterministic mock boundary only; Jolt and a physical GPU remain unverified.

## Observations (no action taken)

- **`:cpu` steps quarantine on `:lost` and `:acceptance-unknown` too**, mirroring
  the pre-existing acceptance-unknown behaviour. Fail-closed and symmetric, but a
  CPU stage has no device to lose, so a spurious `:lost` fact would halt it until
  epoch recovery. Probably intended; not an explicitly ruled behaviour.
- **`:exact` + `:cpu -> :wgpu` with an unobserved `:buf/b` is the one ambiguous
  restore case** (the host may or may not have allocated `:buf/b`). The report
  arity resolves it; the host lowering must use it there.
- **Optional hardening from P3-1** (derive the R4/R11 table booleans from mock
  facts instead of literals) was marked optional by the review and is not done.
- **`test/dao/data/btree_test.cljc:442`** still uses `:cljd Object` (noted in R12;
  passes, looser than the convention).
