Completed-GMT: 2026-12-26 18:42:34 GMT
Completed-Local: 2026-12-27 01:42:34 +07
Coding-Agent: ZCode (Engineer delegate, Graphics/Systems Engineer role, Start Plan lane)
Model: account:zai-start-plan/GLM-5.4

# Fix round 12 — Dart lane: `:cljd Exception` does not match `ex-info` on ClojureDart

Worktree `datomworld-p4-r7-readiness`, branch `feat/p4-r7-engine-readiness`, HEAD
`f9a2075de` (unmoved). **Not committed, merged or pushed.** No production code
touched; `native/jolt-wgpu/` untouched (diff vs baseline empty).

Follow-up to Track 4 tri-host verification
(`1798336000-verify-track4-trihost.gemini-4-neon-high.findings.md`), which found
`dao.engine-test` failing 2 of 30 on the Dart lane (`+28 -2`) while JVM and Node
passed. The agy diagnosis is correct and the prescribed fix closes it: **all three
hosts now pass `dao.engine-test` at 30 tests / 0 failures.**

## Root cause (confirmed)

All 8 exception-matching reader conditionals in `test/dao/engine_test.cljc` used
`#?(:cljd Exception …)`. ClojureDart's `ex-info` returns `cljd.core/ExceptionInfo`,
which extends `dart:core/Object` and does **not** implement `dart:core/Exception`,
so `thrown?`/`catch Exception` never match it on Dart. Both failing `deftest`s
expected an `ExceptionInfo` that production code did throw — `thrown?` simply
rejected the type. Test-only bug; production behaved correctly throughout.

## Changes

### `test/dao/engine_test.cljc` — exactly 8 in-line substitutions, nothing else

`:cljd Exception` → `:cljd cljd.core/ExceptionInfo` at lines **867, 869** (in
`independent-compute-compiler-and-fair-single-writer-scheduling`) and **1567,
1569, 1571, 1585, 1600, 1602** (in
`r7-regression-scheduler-enqueue-validation-and-epoch-fence`).

Every site had the identical form; the `:jolt`, `:clj` and `:cljs` branches are
untouched and the `:cljd`-first branch order is preserved (load-bearing for the
cljd host-eval pass, per the trap documented in `.cljstyle`):

```clojure
#?(:cljd cljd.core/ExceptionInfo :jolt Exception :clj clojure.lang.ExceptionInfo :cljs js/Error)
```

- Matches existing repo convention: `test/dao/data/btree_test.cljc:145`,
  `test/dao/data/btree_transients_test.cljc:105`,
  `test/dao/data/btree_async_test.cljc:28`,
  `test/yang/python/antlr/float_text_test.cljc:34` (all four verified present).
- No `:require` change needed: ClojureDart provides `cljd.core` implicitly, as in
  the four convention files, none of which require it explicitly.
- Line lengths grow from 99–101 to 110–112 columns, inside cljstyle's 120 default
  (the repo `.cljstyle` does not lower it).

### Integrity proof of the delta

The agy findings recorded the pre-edit SHA-256 of the test file. Reversing my
substitution on the current file reproduces it byte-for-byte, so the edit is
precisely the 8-site change and the starting state was exactly the agy-verified one:

| File | agy-verified hash | After this round |
|---|---|---|
| `test/dao/engine_test.cljc` | `232f754a…7476b1` | **`3f81a84d…90976cb`** (changed — the 8 sites) |
| `src/cljc/dao/engine.cljc` | `18ff3b5e…4c51fd` | `18ff3b5e…4c51fd` (unchanged) |
| `src/cljc/yang/postgraphics/wgpu/compute.cljc` | `64d386ce…0d9f3` | `64d386ce…0d9f3` (unchanged) |

Occurrence counts: new form 8 (at exactly the 8 expected lines), `:cljd Exception`
remaining 0.

## Verification (exact totals)

### JVM and static gates

| Gate | Result |
|---|---|
| `clojure -M:test -n dao.engine-test` | `Ran 30 tests containing 916 assertions.` `0 failures, 0 errors.` |
| `clojure -M:kondo --lint src/cljc/dao/engine.cljc test/dao/engine_test.cljc` | `errors: 0, warnings: 0`, exit 0 |
| `mise exec -- cljstyle check src/cljc/dao/engine.cljc test/dao/engine_test.cljc` | no output, exit 0 |
| `git diff --check` | exit 0 (re-run after the Dart lane and the restore) |
| `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | exit 0 |

JVM totals are unchanged from round 11, as expected: the `:clj` branch was not
touched.

### Dart (CLJD) lane — the target of this fix

`mise exec -- bb src/dev/cljd_agg.clj --only dao.engine-test` → **exit 0**.

- Compile: `Compilation succeeded - All clear!` **0 diagnostics in any of the
  three modified files**.
- Run: **`00:01 +30: All tests passed!`** (was `+28 -2`).
- Both previously-failing tests are in the passing run:
  `r7-regression-scheduler-enqueue-validation-and-epoch-fence` (at +2) and
  `independent-compute-compiler-and-fair-single-writer-scheduling` (at +5).
  0 `[E]` lines.
- The fix reached the generated output: `cljd.core/ExceptionInfo` is present in
  the generated `test/cljd-out/dao/engine-test_test.dart`.

### Node (CLJS) lane — re-run for a complete tri-host result (not requested)

`mise exec -- clojure -M:cljs -m shadow.cljs.devtools.cli compile test
--config-merge '{:ns-regexp "^(dao\\.engine-test)$"}'` → exit 0:
`[:test] Build completed. (73 files, 2 compiled, 0 warnings, 4.46s)` and
`Ran 30 tests containing 916 assertions. 0 failures, 0 errors.`

`mise exec -- node target/node-tests.js --test=dao.engine-test` → exit 0:
`Ran 30 tests containing 916 assertions. 0 failures, 0 errors.`

No `cljd.core` reference leaked into the CLJS bundle (0 occurrences).

### Tri-host summary for `dao.engine-test`

| Host | Result |
|---|---|
| JVM | 30 tests / 916 assertions / 0 failures / 0 errors |
| Node (CLJS) | 30 tests / 916 assertions / 0 failures / 0 errors |
| Dart (CLJD) | +30 passed / 0 failed |

## Worktree hygiene

- The Dart run touched exactly one tracked file, `.flutter-plugins-dependencies`
  (`b2ba8c29…` → `81a6d952…`), as the coordinator warned. Restored with
  `git checkout -- .flutter-plugins-dependencies`; verified back at the HEAD hash
  `b2ba8c29…`.
- Tracked state after the run and restore is **identical** to the pre-run
  snapshot (only the 3 modified source files). The three source hashes are
  unchanged by the Dart and Node runs.
- All Dart/Node outputs are gitignored (`build/cljd-agg`, `lib/cljd-out`,
  `test/cljd-out`, `.dart_tool`, `target`, `.shadow-cljs`).
- Pre-existing, not mine, left in place: the `node_modules` symlink the agy run
  created, and its ANTLR sources (`lib/antlr/python3`, `build/antlr/*`) and cljd
  outputs, which the Dart lane depends on.
- The Dart lane ran inside the normal sandbox this time; no sandbox override was
  needed (the agy run had needed one for `~/.config/flutter` write access).

## Not verified

- The `:jolt` branch is untouched and was not exercised (no jolt lane in this
  round, same as Track 4).
- Only `dao.engine-test` was re-run on Dart and Node. The other three Track 4
  namespaces were not touched by this change and were not re-run.
- Scratch logs are outside the worktree (`/tmp/p1b-logs/r12-*.log`) and may not
  persist.

## Observations (no action taken)

- **Latent production candidate, same defect class — NOT fixed (out of scope,
  production code).** A repo-wide search for a remaining `:cljd Exception`
  exception-matching branch finds exactly **one** site:
  `src/cljc/dao/gui/runtime.cljc:64–68`.

  ```clojure
  (catch #?(:clj Throwable
            :cljs :default
            :cljd Exception)
         e
    {:error e})
  ```

  The intent is clearly "catch everything" (`Throwable` on `:clj`, `:default` on
  `:cljs`), but on Dart `Exception` does not match `ex-info`/`ExceptionInfo`, so
  a thrown guard violation (built with `ex-info` at line 83 of the same file) or
  any `ex-info` from `compile-world` would escape this guard on the Dart host
  instead of being routed through the `on-error` path at lines 75–77. The file is
  unchanged vs baseline `f9a2075de` (not part of this branch's change, so Track 4
  did not run it); `test/dao/gui/runtime_test.clj` covers the namespace. Which
  replacement is right (`cljd.core/ExceptionInfo`, or `Object` to keep
  catch-everything semantics) is an owner/architect call, so I left it alone.
- **Latent, not failing:** `test/dao/data/btree_test.cljc:442` uses
  `(catch #?(:cljd Object :clj Exception :cljs js/Error) …)`. `Object` matches
  everything on Dart, so it passes but is looser than the `ExceptionInfo`
  convention.
- **Pattern worth a lint rule.** This is the second tri-host round where a
  `:cljd` exception branch was wrong in a way only the Dart runtime catches —
  kondo and cljstyle are clean on both the old and new forms. After this round
  the repo stands at 15 sites on the `cljd.core/ExceptionInfo` convention and the
  one production site above still on `Exception`.
