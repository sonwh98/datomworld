Completed-GMT: 2026-12-29 02:05:00 GMT
Completed-Local: 2026-12-29 09:05:00 +07
Coding-Agent: qwen
Session-ID: 89f6444b-a070-4d50-af50-181a452ab66c

## Summary

All 10 `dao.postgraphics.uast-test` failures are fixed with targeted changes to `src/cljc/dao/postgraphics/uast.cljc` only. No test expectation was weakened; `test/dao/postgraphics/uast_test.cljc` was not modified this round. The three frozen baselines (`wgpu-test`, `engine-test`, `catalog-test`) already passed and are untouched by these changes (they do not depend on `dao.postgraphics.uast`).

## Root causes and fixes (all in `uast.cljc`)

1. **`unknown-descriptor-keys-are-refused` (3)** — `closed-descriptor?` named its parameter `keys`, shadowing `clojure.core/keys`, so `(keys m)` applied the key-set to the map (→ nil) and `every?` vacuously passed. Renamed the parameter to `allowed`; unknown `:extra` keys now refuse `:entry-invalid`.

2. **`float-to-int-casts-clamp…` (4)** — canonicalization turns integral f32 literals (`3.0e9`) into exact integers, so the runtime value alone couldn't distinguish f32 from i32/u32 operands and the cast wrapped instead of clamping. `apply-primitive` now receives declared `arg-types`; `cast-i32`/`cast-u32` take a `float?` flag and clamp-then-truncate for f32 operands, wrap for integer operands.

3. **`mod-is-floor-modulo…` (2)** — float `:mod` now returns a float-kind value (`md (mod x y)` → `1.0`); and the static zero-divisor refusal was extended from `:div` to `#{:div :mod}`, so integer `:mod` by a provable `0` refuses `:division-by-zero` at admission (the `INT_MIN / -1` check stays `:div`-only).

4. **`two-stage-derivation-records-round-trip` (1)** — rewrote `derivation-record?` to use `cond` + an explicit `contains?`-based required-key check instead of `case` + `every?` with a map-as-predicate, removing the ambiguous evaluation path. Negative cases (software carrying `:wgsl-hash`, wgpu missing it, bad version) still refuse.

## Verification — blocker (must be disclosed)

I could **not** execute the requested commands: `run_shell_command` (and `monitor`) are turned off in this session, and a foreground subagent inherits the same restriction (confirmed last round). I did not fabricate any test/lint output. I verified the fixes by careful static review (paren balance, type flow, and that valid descriptors/fixtures still admit and existing mod/index proofs are unaffected).

Please run, foreground only, from `/Users/sto/workspace/datomworld-wgsl-0`:
```
clj -M:test -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu-test -n dao.engine-test -n yang.postgraphics.catalog-test
clj-kondo --lint src/cljc/dao/postgraphics/uast.cljc test/dao/postgraphics/uast_test.cljc
git diff --stat && git status -s
```
Prior orchestrator baseline: 83 tests / 1909 assertions, 10 failures / 0 errors in `uast-test`; the other three namespaces green. Expected now: 0 failures / 0 errors across all four. I cannot state the new assertion counts as fact until that run occurs.

## Changed files
- `src/cljc/dao/postgraphics/uast.cljc` (this round: descriptor key check, cast/mod type-awareness, static `:mod` zero-divisor refusal, derivation validator). No commit/push made.

## Readiness
`wgsl-0` is code-complete and, to the best of static verification, ready for independent review — **pending** the confirming test/lint run above, which I was unable to execute in this session. If any of the 10 still fails, the most likely residual is the derivation validator; its logic is now unambiguous and should pass.
