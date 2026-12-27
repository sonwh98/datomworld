Completed-GMT: 2026-12-27 20:08:22 GMT
Completed-Local: 2026-12-28 03:08:22 Asia/Ho_Chi_Minh
Coding-Agent: qwen
Session-ID: 2a354f64-e1b0-41b2-a5fd-e898787992a1

**Both R3 edge cases fixed; R1 #6 reconciliation now covers path-only command roots with indexed metadata and shared command/geometry IDs.** Nothing committed, pushed, or merged; `collab/` untouched; R1 #5/#8 fixes and the 8 earlier verified fixes untouched.

## Fixes (current file:line)

**Edge 1 — singleton path drops ancestors** (`src/cljc/dao/gui/event/policies.cljc:496-520`): `command-trap-structural-context` now prefers the **full root-to-owner interaction path** (first presented region whose path contains the root) over `node-path`, whose path-only fallback is a singleton `[{:node-id root …}]` that zeroed the ancestor set whenever the root had indexed metadata. With the true prefix, the inner command trap carries `:ancestors #{::outer}`, so `order-geometry-traps`' dependency sort emits a newly trapped outer geometry ancestor **below** it; the top stays the command trap, `:pushed` does not fire, and focus is not stolen.

**Edge 2 — shared-ID collapse** (`policies.cljc:447-493, 551-562`; `src/cljc/dao/gui/event.cljc:311-312`):
- `order-geometry-traps` is keyed by **trap position, not id**, so a command/geometry twin pair both survive ordering. Same-id twins never depend on each other; a source-rank sort component (`:geometry` 0, `:command` 1, consulted only after the surviving old-stack index, which is unique per position for distinct ids) places the geometry record **below** its command twin. Geometry-only ordering is unchanged (constant rank component).
- Reconciliation dismissal/push detection and pop-scope `was-top?` now compare **`[id source]` identity**, so a twin is never mistaken for its sibling (no false `:popped`/restore when only the geometry lifecycle ends under a surviving command scope).
- Result: popping the command leaves the still-presented geometry trap active; the next frame sees it as surviving (`old-geom-ids`) and does not re-push or jump focus. Targeted `pop-scope :scope/id` already removes the last (topmost) match, i.e. the command twin.

## Regression tests added (`test/dao/gui/event/star3_1_policy_test.cljc`)

- `:1275` `inner-command-trap-stays-above-newly-trapped-outer-geometry-ancestor` — the requested **inverse** case: inner command trap active (root `::inner` path-only **with** `:focus/scope` metadata, triggering the singleton bug), outer geometry ancestor becomes trapped; asserts stack `[::outer ::inner]`, focus stays `::inner-btn` (a `:focus/default?` outer button would steal it pre-fix), Tab confined, outer dismissal and command pop restore cleanly.
- `:1318` `shared-id-command-and-geometry-traps-keep-both-lifecycles` — geometry trap `::modal` active, command scope pushed with the same id; asserts both records survive the next frame (`[:geometry :command]`), Tab works, popping the command leaves `[::modal]` with `:source :geometry` and restores `::m-a`, and the following frame does not re-push.

## Verification — limit first

**No test gate was executed by me this session**: `run_shell_command` and `monitor` remain turned off (no local JVM, no shiva/jupiter SSH). Static checks performed: full re-read of every edited form; anchored-regex paren oracles **with negative controls** on all new/changed deep closers (`order-geometry-traps` exactly 8, helper exactly 7, both new deftest closers exact); dangling-reference sweep (`new-stack-ids`, `by-id` lookups → 0 hits); alias-shadow/forward-reference checks (`path-contains-node?` :286 precedes use; `juxt` is core, already used in navigation.cljc); hand-traced both new tests and all four prior trap tests through the new code (geometry-only and rootless-command paths are order-identical to before).

Copy-pasteable re-run (diff to remote clone: `git diff src/cljc/dao/gui/event/policies.cljc src/cljc/dao/gui/event.cljc test/dao/gui/event/star3_1_policy_test.cljc > /tmp/r3b.patch && scp … && git apply`):

```bash
clojure -M:test -n dao.gui.event.star3-1-policy-test \
  -v dao.gui.event.star3-1-policy-test/inner-command-trap-stays-above-newly-trapped-outer-geometry-ancestor
clojure -M:test -n dao.gui.event.star3-1-policy-test \
  -v dao.gui.event.star3-1-policy-test/shared-id-command-and-geometry-traps-keep-both-lifecycles
clojure -M:test -n dao.gui.event.star3-1-policy-test
clojure -M:test -n dao.gui.event.v2-test
```

**Deliberate scope note:** for the adjacent case where a geometry trap *newly appears* sharing an id with an already-active command scope, the new geometry record sorts on top (new traps push cleanly); the finding's collapse case (both already stacked) is the one fixed and tested. If the reviewer wants command-precedence there too, that is a one-line sort-group change, but it would suppress legitimate new-modal pushes.
