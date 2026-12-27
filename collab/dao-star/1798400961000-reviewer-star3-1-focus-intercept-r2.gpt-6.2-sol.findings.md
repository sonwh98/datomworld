Completed-GMT: 2026-12-27 19:51:18 GMT
Completed-Local: 2026-12-28 02:51:18 Asia/Ho_Chi_Minh
Coding-Agent: codex
Session-ID: 01a2b901-42c5-7f23-a22f-ec9c4ee54d65

**HOLD — 8 of 11 R1 findings resolved.** Three remain partially fixed. Read-only JVM probes reproduced each remaining case.

| Severity | File:line | Issue | Required fix |
|---|---|---|---|
| High | [navigation.cljc:44](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/navigation.cljc:44) | **R1 #5.** Tab uses the current node’s scope only while that node remains traversal-eligible. With focus still on `:a` after it became disabled, Tab selected `:b` in another scope while `:c` remained eligible in `:a`’s scope. | Resolve the active scope independently of candidate eligibility, then restrict traversal to that scope. Cover a focused node becoming disabled between frames. |
| Medium | [policies.cljc:504](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/policies.cljc:504) | **R1 #6.** Geometry-only nesting and omitted-restore fallback are fixed. Reconciliation still appends command traps after geometry traps. When an inner geometry trap appears under a command-pushed outer trap, the stack becomes `[:inner :outer]` and the outer trap stays active. | Reconcile rooted command and geometry traps together by structural nesting, and activate the innermost trap when it appears. |
| Medium | [yang/gui.cljc:501](/Users/sto/workspace/datomworld-star3-1/src/cljc/yang/gui.cljc:501), [policies.cljc:693](/Users/sto/workspace/datomworld-star3-1/src/cljc/dao/gui/event/policies.cljc:693) | **R1 #8.** Malformed modifiers are skipped and `{:save false}` disables the binding. ActionMap admission still accepts `{:save {:action/id 42}}`, and the reducer resolves it to an action that emits numeric ID `42`. The reducer also accepts a non-boolean `:enabled?` from presented metadata. | Validate action definitions consistently at compiler admission and reducer lookup. Reject invalid IDs and enabled flags before claiming the stroke. |

Verified resolved: **#1** unfocused keyboard routing, **#2** full-path window binding checks, **#3** secondary capture cancellation, **#4** structural trap membership, **#7** claim priority and exclusive subscriber dispatch, **#9** in-modal wheel and foreign yield routing, **#10** ancestor metadata propagation, and **#11** private helper visibility.

No files were edited. `git diff --check` passed. I did not rerun the supplied 330-test suite.
