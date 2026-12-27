# Engineer Task — Fix `:cljd`-after-`:clj` reader conditionals in `dao.gui`

## Worktree & Branch
- Worktree: `/Users/sto/workspace/datomworld-gui-cljd-reader-order`
- Branch: `fix/gui-cljd-reader-order` (branched from `master` @ `411ad5885`)
- Work ONLY inside `/Users/sto/workspace/datomworld-gui-cljd-reader-order`. Do NOT commit, merge, or push — leave your changes cleanly in the worktree for review.

## Objective
Enforce the repo invariant **`:cljd` MUST precede `:clj` in all `.cljc` reader conditionals** (ClojureDart matches `:clj` if `:clj` comes first, shadowing `:cljd Object`):

1. `src/cljc/dao/gui/compiler.cljc`:
   - Line 1594: `#?(:clj Exception :cljs :default :cljd Object :jolt Exception)` → place `:cljd Object` before `:clj Exception`.
   - Line 2373: `#?(:clj clojure.lang.ArityException :cljs :default :cljd Object)` → place `:cljd Object` before `:clj clojure.lang.ArityException`.
   - Sweep the entire file for any other `#?` / `#?@` reader conditionals where `:clj` precedes `:cljd` and fix them too.
2. `test/dao/gui/interaction_test.cljc`:
   - Line 185: `#?(:clj clojure.lang.ExceptionInfo :cljs :default :cljd Object :jolt Exception)` → place `:cljd Object` before `:clj clojure.lang.ExceptionInfo`.
   - Line 216: `#?(:clj clojure.lang.ExceptionInfo :cljs js/Error :cljd Object :jolt Exception)` → place `:cljd Object` before `:clj clojure.lang.ExceptionInfo`.
   - Sweep the entire file for any other `#?` / `#?@` reader conditionals where `:clj` precedes `:cljd` and fix them too.
3. Also sweep any other `.cljc` files under `src/cljc/dao/gui/` and `test/dao/gui/` for `:clj`-before-`:cljd` ordering bugs; if any exist, fix them cleanly too.

## Standing Constraints
- Zero changes to `native/jolt-wgpu/`.
- Keep changes tightly scoped to `:cljd`-before-`:clj` reader-conditional ordering (plus any small regression test if warranted).
- Do NOT alter behavior on `:clj`, `:cljs`, or `:jolt`.
- If you do not have shell access in this session, clearly report what was verified statically and list the exact targeted test commands for the orchestrator to run.

## Deliverable
Report:
1. Every file and line modified.
2. Confirmation that zero `:clj`-before-`:cljd` reader conditionals remain in `src/cljc/dao/gui/` and `test/dao/gui/`.
3. Exact targeted test commands to run (or their measured results if shell access is available).
