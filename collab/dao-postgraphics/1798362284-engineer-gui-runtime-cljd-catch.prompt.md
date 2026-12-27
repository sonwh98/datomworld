# Engineer Task — Fix `:cljd` catch-all in `src/cljc/dao/gui/runtime.cljc`

## Worktree & Branch
- Worktree: `/Users/sto/workspace/datomworld-gui-runtime-cljd-catch`
- Branch: `fix/gui-runtime-cljd-catch` (branched from `master` @ `8a0bc3e1b`)
- Work ONLY inside `/Users/sto/workspace/datomworld-gui-runtime-cljd-catch`. Do NOT commit, merge, or push — leave your changes cleanly in the worktree for review.

## Objective (Owner-Ratified)
In `src/cljc/dao/gui/runtime.cljc` around lines 64–68:
```clojure
(catch #?(:clj Throwable
          :cljs :default
          :cljd Exception)
       e
  {:error e})
```
1. **Owner ratified `:cljd` catch type = `Object`** (matching `:clj Throwable` / `:cljs :default` so `ex-info` / `cljd.core/ExceptionInfo` and `Error` do not escape the re-entrant mutation guard on Dart/CLJD).
2. **Enforce repo invariant: `:cljd` MUST appear before `:clj`** in all `.cljc` reader conditionals (CLJD matches `:clj` if `:clj` precedes `:cljd`). Check the entire `src/cljc/dao/gui/runtime.cljc` file for any other `:cljd`-after-`:clj` reader conditionals and fix them if present.
3. **Tests:**
   - Read `test/dao/gui/runtime_test.clj` and check how `dao.gui.runtime` is tested.
   - Verify whether converting/adding a cross-host test or adding targeted assertions for `ex-info` handling under `on-error` and the re-entrant mutation guard makes sense, and ensure `dao.gui.runtime` compiles cleanly under CLJD Dart if a CLJD test lane is available, plus passes on JVM (`dao.gui.runtime-test`).
   - Run targeted single-namespace tests in the foreground (never background test commands, never run full suite on laptop).

## Standing Constraints
- Zero changes to `native/jolt-wgpu/`.
- `:cljd` before `:clj` in all `.cljc` reader conditionals.
- No `clj` in non-TTY shells (use `clojure` or `bb`).
- Keep the diff tightly scoped to `dao.gui.runtime` and its test(s).
- Run all commands in the foreground with explicit timeouts; do NOT background anything.

## Deliverable
When finished, report:
1. Exact files modified and summary of changes.
2. Exact test commands run and their full pass/fail counts.
3. Any subtle findings (e.g. other reader-conditional ordering issues in `runtime.cljc` or CLJD test behavior).
