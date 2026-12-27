Completed-GMT: 2026-12-27 20:14:28 GMT
Completed-Local: 2026-12-28 03:14:28 Asia/Ho_Chi_Minh
Coding-Agent: qwen
Session-ID: 2a354f64-e1b0-41b2-a5fd-e898787992a1

**R4 edge case fixed: shared-ID traps on distinct roots now order by ancestry, and dismissal uses source-aware identity.** Nothing committed, pushed, or merged; `collab/` untouched; all prior-round fixes untouched.

## Fixes (`src/cljc/dao/gui/event/policies.cljc`)

1. **Ancestry deps for distinct roots** (`:466-481`, condition at `:476`): the dependency skip changed from `(not= (:id other) (:id t))` to `(not= (:root-id other) (:root-id t))`. Only self and **same-root** twins (one scope, ordered by the source rank) skip the structural dependency; an inner geometry trap whose ancestors contain the outer command trap's root now depends on it even when their IDs match, so the innermost trap reconciles on top. Docstring updated to state the twin-vs-distinct-root semantics.

2. **Source-aware dismissal** (`:564-568`): the `:popped` clause now compares `((juxt :id :source) old-top)` vs `new-top` (matching push detection), so an inner geometry trap disappearing while a same-ID outer command survives triggers restoration instead of being suppressed by bare-ID equality.

3. **Push detection broadened** (`:553-560`, required for the regression's focus behavior): `pushed?` previously fired only for *newly discovered* geometry IDs, so a surviving inner modal reclaiming top from a same-ID command would leave focus stranded on the outer button. It now fires whenever a **geometry** trap takes top with a different `[id source]` key **and the old top was not dismissed** — the dismissal guard preserves `:popped` restoration in every existing pop scenario (nested-modal pops, fallback dismissals). Dead bindings `old-geom-ids`/`new-geom-ids` removed (sweep: 0 remaining references).

## Regression test (`test/dao/gui/event/star3_1_policy_test.cljc:1358`)

`shared-id-distinct-roots-order-by-ancestry-and-restore-on-dismissal` — inner geometry modal (id `:shared` via `:focus/cycle-root :shared`, root `::inner`) opens first; outer command scope pushes with the **same id on root `::outer`**; the next frame must reconcile to `[:command :geometry]` with focus back on `::inner-b` (pre-fix: command stayed on top, focus on `::outer-btn`); Tab stays inside the inner modal; dismissing the inner modal restores `::outer-btn` into the surviving command scope (pre-fix: restoration suppressed); popping the command then clears the stack.

## Verification — limit first

**No test gate executed by me**: `run_shell_command`/`monitor` remain off this session (no JVM, no shiva/jupiter SSH). Static checks: full re-read of every edited form; anchored-regex paren oracles **with negative controls** on all changed closers (`order-geometry-traps` exactly 8, `pushed?` let-vector closer exact, `:popped` clause exact, new deftest closer exact — all negative controls clean); dangling-reference sweep for the removed bindings (0 hits); hand-traced the new test **and all seven prior trap tests** through the final code — geometry-only ordering, rootless-command precedence, same-root twin lifecycle, and every pop/restore path are behavior-identical.

Copy-pasteable re-run (diff via `git diff src/cljc/dao/gui/event/policies.cljc test/dao/gui/event/star3_1_policy_test.cljc > /tmp/r4.patch && scp … && git apply`):

```bash
clojure -M:test -n dao.gui.event.star3-1-policy-test \
  -v dao.gui.event.star3-1-policy-test/shared-id-distinct-roots-order-by-ancestry-and-restore-on-dismissal
clojure -M:test -n dao.gui.event.star3-1-policy-test
clojure -M:test -n dao.gui.event.v2-test
```

Merge bar per owner ruling: the previously failing probe/test re-running green. If the reviewer's probe used a different push/dismiss sequence than the regression, the two load-bearing invariants to check are the root-based dep condition (`:476`) and the dismissal guard on `pushed?` (`:557`).
