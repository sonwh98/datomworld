Completed-GMT: 2026-12-26 17:02:41 GMT
Completed-Local: 2026-12-27 00:02:41 +07

## Verification limit (read first)

`run_shell_command` and `monitor` are **turned off in this session**, and the project's `verify-clj-refactor-without-compiler` skill explicitly forbids delegating to a subagent for a shell (it returns the same empty tool set). **None of the three mandated gates was executed:**

- `clojure -M:test -n dao.engine-test` — not run
- `clj -M:kondo --lint …` — not run
- `mise exec -- cljstyle check …` — not run

I will not present hand-review as compiled-green. Below is what I changed, what I verified statically instead, and copy-pasteable commands for a seat with a shell.

## Changes (all 7 P2 + #8 integration test)

**`src/cljc/dao/engine.cljc`** (1275 → 1376 lines)

- **#1 Lease pins keyed by `[revision lease-id]`** — custody buffers now carry `:pins` (a set of `[revision lease-id]` pairs) instead of a bare `:leases` set; published entries keep `:leases`. `make-custody` 400/402, `can-reuse-buffer?` 415, `maybe-free-buffer` 425, `acquire-write-buffer` 437/452, `has-active-readers?` 489, `acquire-reader-lease` 522 (`conj [revision lease-id]`), `release-reader-lease` 550–557 (membership + `disj` on the pair). Releasing `[f 3]` can no longer remove `[f 5]`'s pin on the same A/B buffer.
- **#2 Definite refusals are terminal** — `apply-result-fact` 893–913: `:refused`, `:readback-failed` and namespaced `:dao.nao.wgpu/{refused,execution-failed,readback-failed}` (status or acceptance) map onto the `:execution-failed` path (free write buffer, clear pending step). `:dao.nao.wgpu/acceptance-unknown` quarantines; `:dao.nao.wgpu/completed` is a terminal success (926). Progress facts (`:pending`, `:dao.nao.wgpu/dispatched|submitted|readback-ready`) stay non-terminal.
- **#3 `:needs-restore` custody** — `reset-to-checkpoint` marks `:buf/a` `:needs-restore` (never `:readable`) in both epoch arms (1130–1153), event carries `:needs-restore true` (1191). New `confirm-restore` (1195–1218) clears it to `:readable`, refusing `:step-in-flight` / `:no-restore-pending`. `maybe-free-buffer` also frees a stale `:needs-restore` buffer once it is no longer active-read. `replay-from-checkpoint` (1239) and `switch-backend` (1302) auto-confirm because pure CPU replay/re-generation recomputes from published checkpoint content and never physically reads `:buf/a`; `recover-device` leaves the obligation to the host.
- **#4 Cross-generation replay inputs** — new `submit-tick` clause 772–779 refuses `:replay-inputs-mismatch` when a retained tick is replayed with altered `:inputs`, regardless of generation. **Design note:** I kept the digest gate generation-gated (did *not* make it cross-generation). The finding's attack is altered inputs, which the inputs check blocks before dispatch; making the digest gate cross-generation would wrongly reject legitimate visual re-execution (same inputs, new backend producing within-tolerance bytes). Same-generation byte divergence is still caught by the digest gate.
- **#5 Declared history budget** — `validate-stage` accepts positive-int `:max-retained-ticks` / `:max-published` (331–339); `open-stage` carries them (681–682); `submit-tick` clause 806–818 backpressures `:history-budget-exhausted` for a *new* tick when either budget is full — without skipping (cursor unchanged) and never blocking replay of already-retained ticks. Default `nil` = unbounded, preserving existing behavior.
- **#7 Jolt helpers hoisted** — top-level `#?(:jolt (def ^:private scheme-f32-bits …))` / `scheme-bits->f32` (32–50, matching `gltf.cljc`/`earth_moon_batch_core` convention); `f32-bits`/`bits->f32` `:jolt` arms now call the defs (62, 83). `scheme/eval-string` appears exactly twice (the two defs), no longer per-call.

**`src/cljc/yang/postgraphics/wgpu/compute.cljc`** (285 → 309 lines)

- **#6** — `enqueue` 222–240 rejects non-map entries and refuses `:dao.nao.wgpu/epoch` mismatch (`:epoch-mismatch`) instead of re-tagging; new `advance-epoch` 242–253 requires a strictly newer u32 epoch (`:stale-epoch` otherwise) and drops both queues; `pop-lane` 256–275 checks the head's epoch rather than silently overwriting.

**`test/dao/engine_test.cljc`** (1053 → 1467 lines)

- **#7** — `:jolt Exception` arm added to both `thrown?` conditionals (752, 754); `:cljd` stays first.
- **#8** — new section 9 (1055–1467), **7 new deftests**: `r7-regression-lease-pins-are-keyed-by-revision` (1062), `…-definite-refusals-terminate-in-flight-steps` (1103), `…-reset-marks-needs-restore-until-confirmed` (1167), `…-replay-inputs-must-match-across-generations` (1224), `…-history-budget-backpressures-without-skipping` (1262), `…-scheduler-enqueue-validation-and-epoch-fence` (1319), and `r7-integration-compile-enqueue-schedule-turn-mock-execution` (1374) — the full engine-dispatch → `compile-*` → `enqueue` → `schedule-turn` → `command/valid?` + `mock/execute` → correlated `apply-result-fact` loop.

## Test counts

**22 deftests** = 15 existing (unchanged, lines 119–978) + 7 new. Per-test assertion counts cannot be measured without running the suite.

## What I verified statically (in lieu of a compiler)

- Anchored-regex paren counts **with negative controls** on every deep closer I wrote: replay tail =7 (not 8), `confirm-restore` =3 (not 4), `switch-backend` =5 (not 6), `pop-lane` =5 (not 6), and the three deepest test tails (8/9/6, each N+1 absent). All exact.
- `:leases`→`:pins` audit: all 8 remaining `:leases` are on published entries; all custody buffers use `:pins`.
- `scheme/eval-string` =2 (hoisted defs only); `confirm-restore`/`advance-epoch` each defined once, no forward references (defs precede callers).
- No trailing whitespace in any of the three files; every reader conditional in scope has `:cljd` before `:clj`.
- Traced each new test against the transition logic (ping-pong buffer states, budget pruning, scheduler request IDs, mock command shapes mirroring the existing compiler test).

## Remaining / out of scope

- Findings **#8 first half** (WGSL parity tests use a hand-written interpreter, not `advect-wgsl`) was not in this dispatch's ask; the integration test closes the "compile→enqueue→schedule-turn never exercised" half only.
- P3 findings untouched (per scope).

## Copy-pasteable gates (for a seat with a shell)

```bash
cd /Users/sto/workspace/datomworld-p4-r7-readiness
clojure -M:test -n dao.engine-test
clj -M:kondo --lint src/cljc/dao/engine.cljc src/cljc/yang/postgraphics/wgpu/compute.cljc test/dao/engine_test.cljc
mise exec -- cljstyle check src/cljc/dao/engine.cljc src/cljc/yang/postgraphics/wgpu/compute.cljc test/dao/engine_test.cljc
```

For the shared JVM clone (jupiter sits at master, so build an isolated worktree at the branch SHA first, per `shiva-jupiter-verification`):

```bash
ssh -n jupiter.stigmergy.systems 'cd ~/ci/datomworld-nightly && git rev-parse --short HEAD && git status --porcelain'
# then, on a worktree at feat/p4-r7-engine-readiness with the ANTLR class links:
DATOM_SLOW_TESTS=1 clojure -M:test -n dao.engine-test
```

Nothing was committed, merged, or pushed; `native/jolt-wgpu/` and `collab/` were not touched; edits are confined to the three scope files.
Run aborted: wall-clock budget of 900s exceeded (--max-wall-time).
