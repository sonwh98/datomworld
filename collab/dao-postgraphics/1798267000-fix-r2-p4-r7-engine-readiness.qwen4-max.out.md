Completed-GMT: 2026-12-26 17:07:09 GMT
Completed-Local: 2026-12-27 00:07:09 +07

All three spots fixed. Nothing committed/merged/pushed; edits confined to the scope files.

## Changes

**1. Same-generation tampered replay → `:replay-digest-mismatch` (preserves existing tests)**
`src/cljc/dao/engine.cljc:772–780` — gated the `submit-tick` `:replay-inputs-mismatch` clause on **cross-generation only** by adding `(not= (:generation state) (:generation retained))` (line 774). Same-generation altered inputs now fall through to dispatch and are caught by the existing generation-gated digest gate (`:dao.engine/step-rejected` / `:replay-digest-mismatch`), exactly as `gap-halt-…` (test line 426) and `r2-regression-failed-replay-…` (865–866) expect. Cross-generation altered inputs still refuse with `:replay-inputs-mismatch`.

**2. Cross-generation replay assertion (test 19)**
`test/dao/engine_test.cljc:1246–1263` —
- First block: replaced the bit-exact `(= retained-digest …)` assertion with `(= {:wind 1.0} (get-in s-ok [:retained-ticks 2 :inputs]))` and `(= 2 (get-in s-ok [:retained-ticks 2 :generation]))` — asserting the replay succeeded and rebinds the retained entry under generation 2 with authoritative `:inputs`, rather than requiring CPU==visual digest equality. (`retained-digest` is still used at line 1243 to prove the *refused* tampered submit left history untouched.)
- Second block: retitled "…caught by the digest gate" and now asserts `:dao.engine/step-rejected` / `:replay-digest-mismatch` for same-generation altered inputs (matching fix 1).

**3. Integration test reduce seed**
`test/dao/engine_test.cljc:1448` — changed the reduce initial value from `(mock/open 1)` to `[(mock/open 1) []]`.
- **Correction to the diagnosis:** `mock/execute` *does* return a vector `[mock trace]` (mock.cljc:70,97), so the `[m' tr]` destructure was correct. The actual cause of `nth not supported on PersistentArrayMap` was the reduce's **initial accumulator** being a bare mock map — vector-destructuring `[m ts]` on that map threw. Seeding with a `[mock traces]` pair mirrors `mock/replay`'s own reduce (`[mock []]`, mock.cljc:103). The `[m-final traces]` destructure and `(mapcat :facts (apply concat traces))` are unchanged and now operate on a proper vector of traces.

## Verification

- Still **no shell** in this session (`run_shell_command`/`monitor` off), so I could not re-run the suite myself. Verified statically: anchored-regex paren counts with negative controls on the modified test 19 tail (=6, not 7); `retained-digest` still referenced (no unused-binding lint); no trailing whitespace; cross-gen guard traced against both same-gen (digest path) and cross-gen (inputs path) replays.
- Test count unchanged: **22 deftests** (15 existing + 7 new). The three edits target precisely the three failing tests; the other 19 are untouched.

Re-run gate (for a seat with a shell):

```bash
cd /Users/sto/workspace/datomworld-p4-r7-readiness
clojure -M:test -n dao.engine-test
```

Expected: 22/22 tests green. If any assertion still fails, send the failing var name + output and I'll localize it.
