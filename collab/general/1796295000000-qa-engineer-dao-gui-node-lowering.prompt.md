Created-GMT: 2026-12-04 12:3x GMT
Created-Local: 2026-12-04 19:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (the node leg failed there)
Task-ID: 1796295000000-qa-engineer-dao-gui-node-lowering

# Task: attribute the dao.gui interaction node-leg red (2 deftests, 5 rows)

Role: QA, TDD and Verification Engineer

## Evidence of record (shiva node nightly 20261204-01 @ 332d5a14, shard dao.gui, 128s)

`dao.gui.interaction-test`:
- `lowers-authored-interaction` (:61): lowering returns `[nil nil nil]` node-ids;
  expected `[:scroll :button :canvas]`.
- `compiler-frame-replays-through-event` (:131/:133/:134): dispatches carry only
  `{"key"}`; expected `{"wheel" "key" "pinch" "hover" "tap"}`; the wheel
  subscription is missing entirely and pointer outputs show `:node-id nil`,
  `:phase :up` only (no hover phase).

First-order suspect: the fresh `gui.event` series (ev2-1 affine/world-3d
hit-testing, wheel/hover/cursor effects — landed recently on master, e.g.
`340b30a3`). The JVM leg did not report these rows red in the same window
(jupiter's quick tier green at the same era), so this smells node-specific —
either a cljs-lowering regression or a node-conditional branch.

## Mission (attribution first)

1. Fresh worktree at `origin/master`; `bb gen:antlr`, `bb deps:npm`,
   `bb build:yin-repl-node`; build the node test bundle; reproduce the
   namespace on node. Also run it on JVM (`clojure -M:test -n
   dao.gui.interaction-test`) as the comparison arm.
2. Bisect against the gui.event landings if node reproduces and JVM passes:
   find the causal commit (likely in `src/cljc/dao/gui/` — hit-testing,
   subscription, or lowering paths with a reader conditional).
3. Classify: (a) stale golden (unlikely — three independent rows), (c)
   production regression on node (STOP, findings with the causal commit and
   the exact reader-conditional branch), (d) node environment.
4. Fix authority: (a) only, within `test/dao/gui/interaction_test.cljc`.

## Verification (scoped only)

The namespace 0F on both legs after any (a) fix; kondo clean.

## Deliverables

Branch `fix/dao-gui-node-lowering` if (a); findings
`collab/general/1796295000000-qa-engineer-dao-gui-node-lowering.codex-gpt-6.1-terra.findings.md`.
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
