Completed-GMT: 2026-12-26 18:25:04 GMT
Completed-Local: 2026-12-27 01:25:04 +07
Coding-Agent: ZCode (Engineer delegate, Graphics/Systems Engineer role, Start Plan lane)
Model: account:zai-start-plan/GLM-5.4

# Fix round 11 — P1-B: unknown flag values still allow stale retries

Worktree `datomworld-p4-r7-readiness`, branch `feat/p4-r7-engine-readiness`, HEAD
`f9a2075de` (unmoved). **Not committed, merged or pushed.** `native/jolt-wgpu/`
untouched (diff vs baseline is empty).

P1-B is fixed and regression-locked on the JVM host. The only source edit is the
failure branch of `apply-result-fact` in `src/cljc/dao/engine.cljc`; the test edit
is one new `deftest`. I did **not** edit `compute.cljc` (it carries earlier
rounds' modifications only).

## Root cause (confirmed before fixing)

`resolved?` used `contains?` for both keys. `contains?` is true for a key whose
value is `nil`, and the two `boolean` conversions then read `nil` as a definite
negative and any truthy value as a definite positive. So a host forwarding raw
lookups could release B without knowing whether compute submitted or the write
failed.

## Changes

### `src/cljc/dao/engine.cljc` — `apply-result-fact`, definite-failure branch

- **Docstring (913–920)**: "present" → "present as BOOLEANS"; "omitted or partial
  evidence" → "omitted, nil or any other non-boolean evidence".
- **Destructuring (931–932)**: removed `:as fact`. It became dead once the
  `contains?` calls were gone; leaving it would have tripped kondo's
  unused-binding warning.
- **Gate (974–992)**, the fix itself:

  ```clojure
  resolved?    (or (not gpu?)
                   (and (boolean? compute-submitted?)
                        (boolean? write-failed?)))
  quarantine?  (and gpu? (or (not resolved?) write-failed?))
  custody'     (if quarantine?
                 (quarantine-write-buffer (:custody state) write-buf :failed-write)
                 (release-write-buffer (:custody state) write-buf
                                       (:backend pending) (and gpu? compute-submitted?)))
  ```

  - `contains?` → `boolean?` on **both** flags. Missing, `nil`, and every other
    non-boolean value now fail `resolved?` and take the **existing** quarantine
    path (`:failed-write` + `:halted-quarantine`). No new keyword or branch.
  - The masking conversions are gone. `(boolean write-failed?)` → raw
    `write-failed?`; `(boolean compute-submitted?)` → `(and gpu? compute-submitted?)`.
    Both are only consulted after the type gate has admitted them, so every value
    handed to `release-write-buffer` and to the two `cond->` tests is a genuine
    boolean (`(and gpu? …)` is `false` on CPU, the proven boolean on WGPU).
  - CPU is unchanged: `(not gpu?)` still resolves, so definite `:cpu` failures
    stay retryable regardless of evidence.

`boolean?` is portable core: used unconditionally 38× in `src/cljc/dao/*.cljc` and
widely across the shared core with no reader-conditional wrapping. The fix is
shared-core code with no host divergence.

### `test/dao/engine_test.cljc` — new `deftest` (2087–2302), 253 assertions

`r7-regression-non-boolean-failure-evidence-quarantines`. Each row reproduces the
architect's probe: run the epoch-1 mock through the failing request, forward its
**actual** terminal status under the pending engine correlation, vary the two
evidence values.

- **Unknown-evidence table, 11 rows.** Rows 1–4 are the architect's table
  (`nil/false`, `nil/false`, `false/nil`, `:unknown/false`). Rows 5–8 widen the
  value types (`"yes"/false`, `1/false`, `nil/nil`, `true/nil`). Rows 9–10
  (`false/"false"`, `false/0`) guard that a truthy non-boolean `:write-failed?`
  is not read as a negative. Row 11 (`false/true`) proves an explicit boolean
  `true` still quarantines through the identical path. Every row asserts:
  mock terminal event forwarded; `:dao.engine/step-failed` with `:quarantined? true`,
  `:buffer :buf/b`; B `:quarantined` with `:quarantine-reason :failed-write`;
  B revision stays `[1 0]` (no invented advance); `:status :halted-quarantine`;
  `:pending-step nil`; `can-reuse-buffer?` false; same-epoch `reset-to-checkpoint`
  refused `:quarantine-requires-epoch-recovery`; and **no same-epoch dispatch** —
  `submit-tick` returns the identical state (`= s2 s3`), `:pending-step nil`,
  `:dao.engine/refused` / `:stage-not-running` / `:stage-status :halted-quarantine`,
  `:last-tick 0`.
- **Recovery liveness**: quarantine → `recover-device` epoch 2 → `confirm-restore`
  → retry completes (`revision-published`, no `:stale`, no `:refused`).
- **Explicit-boolean controls, 3 rows** (`true/false` ×2, `false/false`): B freed
  at `[2 0]` / `[1 0]`, `:running`, and the admitted retry completes against the
  post-failure mock without `:stale`. Preserves explicit boolean `false`.
- **CPU controls, 4 rows** (omitted, `nil/false`, `:unknown/nil`, `"yes"/"no"`):
  freed, `:running`, `run-cpu-tick` retry publishes. Preserves the CPU retry path.

## Verification (exact totals)

| Gate | Command | Result |
|---|---|---|
| Baseline (before edits) | `clojure -M:test -n dao.engine-test` | `Ran 29 tests containing 663 assertions. 0 failures, 0 errors.` |
| **Red** — new test alone, **unfixed** engine | `clojure -M:test -n dao.engine-test -v dao.engine-test/r7-regression-non-boolean-failure-evidence-quarantines` | `Ran 1 tests containing 253 assertions.` **`100 failures, 0 errors.`** |
| **Green** — final, after all edits + formatting | `clojure -M:test -n dao.engine-test` | `Ran 30 tests containing 916 assertions.` **`0 failures, 0 errors.`** |
| kondo | `clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc` | `errors: 0, warnings: 0`, exit 0 |
| cljstyle | `mise exec -- cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc` | no output, exit 0 |
| whitespace | `git diff --check` | exit 0 |
| native | `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | exit 0 |

Delta over baseline: **+1 test, +253 assertions, 0 failures.**

### Red evidence — pre-fix actuals reproduce the architect's table exactly

8 of the 11 unknown-evidence rows failed against the unfixed engine (4×12 + 4×13
= 100). The 12-vs-13 split is the revision assertion: the three rows the architect
listed at `[1 0]` coincidentally kept it, `:unknown/false` invented `[2 0]`.

| Row (unfixed engine) | B state | B revision | stage | retry `submit-tick` |
|---|---|---|---|---|
| readback [7 0] validation-failed, nil/false | `:free` | `[1 0]` | `:running` | `:dao.engine/step-dispatched` |
| readback [7 0] reject, nil/false | `:free` | `[1 0]` | `:running` | `:dao.engine/step-dispatched` |
| compute [6 0] reject, false/nil | `:free` | `[1 0]` | `:running` | `:dao.engine/step-dispatched` |
| compute [6 0] validation-failed, :unknown/false | `:free` | `[2 0]` | `:running` | `:dao.engine/step-dispatched` |

The 3 truthy-`:write-failed?` rows, 3 boolean controls, 4 CPU controls and the
recovery block passed pre-fix (as expected — they are regression guards, not red
detectors). All 253 assertions pass post-fix.

## Process notes — defects in my own work, caught and fixed

Reporting these because they happened; no result above was taken from a broken state.

1. **Three delimiter errors in my first test draft** (a `]` inserted between two `}`,
   a missing `]` closing the outer `let` binding vector, a missing final `)`).
   My first hand-fix was wrong (I removed a `)` that was correct). I stopped
   tracing by eye, wrote a string/comment-aware bracket checker, found the real
   sites, and confirmed whole-file balance before the red run.
2. **`ClassNotFoundException yang.php.antlr.gen.PhpLexer`** on the first red
   attempt: `-v` without `-n` makes the runner load every `*-test` namespace and an
   unrelated one needs ANTLR classes not generated here. Environmental, not this
   change. Re-ran with `-n dao.engine-test` added.
3. **First kondo run: 1 warning** (`:2202 Redundant let expression`) and **first
   cljstyle run: 4 alignment hunks**, both inside my new test only. Folded the
   nested `let` into the outer bindings; `cljstyle fix` changed lines 2110–2295
   only (all inside the new block, whitespace only — verified by diff against a
   snapshot). **Re-ran the full suite after the restructure**: 30/916/0.

## Not verified

- **JVM host only** — the brief's verification list is JVM-only. cljs / cljd /
  jolt hosts were not run.
- **Deterministic JVM mock only**, as in the architect's probe. Jolt and physical
  GPU execution remain unverified.
- Scratch logs are outside the worktree (`/tmp/p1b-logs/{red,green-final}.log`)
  and may not persist.

## Observations (out of scope, no action taken)

- **Host contract when the producer lands.** No `src/` code calls
  `apply-result-fact` yet, so nothing in-repo constructs these flags. When the host
  boundary is written it must emit real booleans (e.g. `(boolean …)` /
  `(some? …)` at the source). A `nil`-returning lookup forwarded as-is will now —
  correctly — quarantine instead of silently retrying, so a host that forwards raw
  lookups will see halts where it previously saw retries. Worth stating in the
  host-boundary doc at that time.
- **`:cpu` ignores the evidence flags entirely** (a CPU failure with
  `:write-failed? true` is still released and retried). Unchanged by this fix and
  outside P1-B; the flags are WGPU facts so this is probably intended, but it is
  not an explicitly ruled behavior. I deliberately did **not** add a `true/true`
  CPU row to avoid cementing an unruled one.
- **Routing note.** `docs/agents/team.md` lists GLM as out of the routing pool
  (2026-12-23 owner directive); I was dispatched on this lane by the orchestrator.
  Flagging for awareness only — reviewer independence is unaffected since the
  reviewing architect is a different model family.
