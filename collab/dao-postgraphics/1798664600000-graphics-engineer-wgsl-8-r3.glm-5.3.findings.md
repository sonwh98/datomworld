All four findings are resolved and both gates are green. Here's the final report.

## What I found

The R2 fixes were already **partially applied to the source** — the earlier gemini r3 round (log `1798664300000`) ran ~40 minutes, edited `yin_to_uast.cljc` (mtime 03:21, after the review at 03:19), then died on quota exhaustion before touching tests or writing findings. So instead of re-editing blindly, I audited each fix and probed all 4 reviewer reproductions against the live code (via a throwaway test namespace, since `clj -M:test <file>` scans every test namespace). All 4 behaved as required, so the remaining surgical work was entirely in the test file.

## Fixes verified in `src/cljc/yang/postgraphics/yin_to_uast.cljc`

1. **P1-2** (module initializers): `lower-program` now evaluates module-level statements sequentially in declaration order (the `seq_state` reduce, binding each assignment before lowering the next) and refuses reassignment/redefinition of any already-seen module-level name as `:unsupported-effect`. Probe: the reviewer's exact repro refuses `"Reassignment of module-level binding 'heat' is forbidden"` at the `heat = 0.75` statement; `heat = 0.25; def g(): return heat; x = g(); def f(): return x` evaluates to **0.25** (not 0.4/0.75).
2. **P1-3** (`run-main`): `unwrap-run-main` returns `{:invalid-run-main ...}` for any non-canonical arity/shape, and `lower-program` lowers every offending operand with a probe context before refusing the wrapper. Probe: both `(py/run-main (fn [%globals %globals-fn] heat) (print heat))` and the `clj.py/…` variant refuse `:unsupported-effect` at **`[:root :operands 1]`** — arg 1's exact node-path.
3. **P1-4** (floor division): signed `:i32` `//` lowers to the overflow-free quotient adjustment (`q = div(a,b)`, `r = mod(a,b)`, `if r≠0 ∧ opp-signs then q-1 else q` — never computes `a-(a mod b)`); float `//` is refused `:unsupported-primitive`. Probe on the CPU oracle: `-2147483647 // 3` → **-715827883**, `2147483647 // -2` → **-1073741824** (zero overflow), `1.0 // 0.1` → refused.
4. **P2** (dead code): `lower-py-one-stmt` always evolves the lexical env for dead `cell/set!`/branch merges, so dead local assignments bind; dead effects are still validated. Probe: `def f(heat): return heat; x = heat; return x` admits and returns 0.3; `print(heat)` after return still refuses.

## Fixes applied in `test/yang/postgraphics/yin_to_uast_test.cljc`

- **`r2-p1-4` float row replaced** — it expected the old `floor(a / b)` lowering (`-3.0 // 2.0` → `-2.0`), which directly contradicts the R2 requirement; it was the only failing row in the suite. Now asserts `:unsupported-primitive` at the `py/floordiv` node for both `1.0 // 0.1` and `-3.0 // 2.0`.
- **4 new regression tests**: P1-2 reassignment repro (refused at the `py/global-set` node) + sequential declaration-order evaluation (0.25, not the external 0.4); P1-3 both noncanonical `run-main` wrappers refused at `[:root :operands 1]`; P1-4 the two extreme-overflow integer rows added to the row-2 table; P2 dead-assignment admits cleanly while the live return evaluates.

## Verification (final state, after all edits)

- `clj -M:kondo --lint src/cljc/yang/postgraphics/yin_to_uast.cljc test/yang/postgraphics/yin_to_uast_test.cljc` → **0 errors, 0 warnings**
- `clj -M:test -n yang.postgraphics.yin-to-uast-test` → **20 tests, 715 assertions, 0 failures, 0 errors** (was 657 assertions; the old suite failed 2 assertions on the stale float row)

Nothing committed, merged, or pushed; zero tracked files modified; the probe files were deleted. One scope note: you asked for kondo + JVM only, so I did not rerun the CLJS/CLJD/Jolt lanes — the new tests follow the file's existing 4-runtime guard patterns (Python-parser cases inside `(when (py-parser/available?) …`, run-main cases unguarded like the existing forged-wrapper tests), and the r2 round had all four lanes green.
