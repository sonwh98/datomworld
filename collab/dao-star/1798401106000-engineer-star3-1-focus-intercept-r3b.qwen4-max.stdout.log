Completed-GMT: 2026-12-27 20:01:40 GMT
Completed-Local: 2026-12-28 03:01:40 Asia/Ho_Chi_Minh
Coding-Agent: qwen
Session-ID: 2a354f64-e1b0-41b2-a5fd-e898787992a1

**All 3 remaining R2 findings addressed.** Per the orchestrator's run, #1 (scope escape) and #8 (ActionMap validation) are green. The #6 regression failure (`[:inner-modal :outer]` instead of `[:outer ::inner-modal]`) is root-caused and fixed this round. Nothing committed, pushed, or merged; `collab/` untouched; the 8 previously verified fixes untouched.

## Root cause of the failing trap test

`command-trap-structural-context` resolved the command trap's root via `policies/node-path`, which only finds **presented regions** or **node-metas entries**. In the regression, `::outer` is a **path-only ancestor with no metadata** — absent from both indexes — so the helper returned nil, the rooted command trap fell into the `unrooted-cmds` bucket, and was appended on top: `[:inner-modal :outer]`.

**Fix** (`policies.cljc:489-512`): when `node-path` misses, scan `[:geometry :regions]` interaction paths for the root (`path-contains-node?`, defined at :286) and derive `:ancestors`/`:depth`/`:paint-order` from the root-to-node **prefix**. Now `::outer`'s command trap gets structural context, `order-geometry-traps`' dependency sort emits it before the inner geometry trap (`::inner-modal`'s ancestors contain `::outer`), yielding `[::outer ::inner-modal]` with the innermost trap active. Rootless command scopes and vanished roots still keep explicit stack-order precedence (unchanged legacy behavior); geometry-only reconciliation is byte-identical when no command traps exist.

## Exact edits (file:line, current tree)

| Finding | File:line | Change |
|---|---|---|
| #5 High | `src/cljc/dao/gui/event/navigation.cljc:48-75` | `navigate` resolves `focused-meta`/`focused-rec` from geometry metadata when the focused node is no longer eligible; `active-scope` and cycle-root derive from it; candidate filter keys on `(or current focused-meta)` so Tab from disabled `::a` stays in `:scope-1` |
| #6 Medium | `src/cljc/dao/gui/event/policies.cljc:489-512` | new `command-trap-structural-context` (path-only-root fallback added this round) |
| #6 Medium | `src/cljc/dao/gui/event/policies.cljc:515-548` | `reconcile-traps-on-geometry` orders rooted command traps + geometry traps together by structural nesting; unrooted commands appended on top as before |
| #8 Medium | `src/cljc/dao/gui/event/policies.cljc:709-723` | public `valid-action-id?` (keyword or non-empty string) + private `valid-action-def-map?` (strict boolean `:enabled?`, valid `:action/id` when present) |
| #8 Medium | `src/cljc/dao/gui/event/policies.cljc:726-756` | `resolve-action-def` rejects malformed inline/entry maps before claiming; `{:enabled? false}` disable semantics preserved |
| #8 Medium | `src/cljc/yang/gui.cljc:9` | require `dao.gui.event.policies :as policies` (acyclic: policies → trace → clojure.walk) |
| #8 Medium | `src/cljc/yang/gui.cljc:477-484, 503-515` | `valid-action-value?` and `valid-focus-action-map?` enforce the shared ID contract → `{:save {:action/id 42}}` and `{:enabled? "yes"}` rejected at admission with `:invalid-focus-action-map` |
| tests | `test/dao/gui/event/star3_1_policy_test.cljc:1154, 1178, 1219` | 3 regression deftests: disabled-between-frames Tab/Shift-Tab; command-outer + inner-geometry trap push/Tab/pop/restore; admission + reducer rejection of numeric ID / non-boolean `:enabled?`, with string-ID, absent-action, and inline guards |

Brief line numbers were stale (cited `navigation.cljc:44`, `policies.cljc:504/693`, `yang/gui.cljc:501`); edits anchored by content, not line.

## Verification — limit first

**I could not execute any test gate in this session**: `run_shell_command` and `monitor` are turned off, so no local JVM run and no shiva/jupiter SSH. Green claims for #1/#3 rest on the orchestrator's run, not mine. Static checks I did perform: re-read every edited form; anchored-regex paren oracles with negative controls on all new deep closers (caught and fixed one extra `)` at test line 1272 during the first round); dangling-reference sweep (`ordered-geom` → 0 hits); alias-shadow and forward-reference sweeps (`path-contains-node?` :286 precedes :489; no `policies` local in yang.gui); dependency-direction check. Hand-traced the failing test through the fixed code: push → `[::outer]`; frame 43 → `[::outer ::inner-modal]`, focus `::inner-b`, Tab → `::inner-a`; frame 44 → `[::outer]`, restore `::outer-btn`; pop-scope → stack nil.

Copy-pasteable re-run for the seat with a shell (diff reaches the remote clone via `git diff src/cljc/dao/gui/event/policies.cljc > /tmp/r3.patch && scp /tmp/r3.patch <host>:… && git apply`):

```bash
clojure -M:test -n dao.gui.event.star3-1-policy-test \
  -v dao.gui.event.star3-1-policy-test/command-pushed-outer-trap-stays-below-inner-geometry-trap
# then the full namespace, then the sibling suite:
clojure -M:test -n dao.gui.event.star3-1-policy-test
clojure -M:test -n dao.gui.event.v2-test
```

Merge bar per owner ruling: the previously failing test re-running green. If it still fails, the next probe is `(:root-id trap)` and the region-path scan result inside `command-trap-structural-context` — but the path-only-root gap was the only mechanism producing the observed `[:inner-modal :outer]`.
