Created-GMT: 2026-12-04 13:3x GMT
Created-Local: 2026-12-04 20:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva
Task-ID: 1796300000000-engineer-dao-gui-merge-repair

# Task: repair the a3edba42 merge regression in the dao.gui interaction lowering

Role: Implementation Engineer (production fix; QA attribution on file)

## Attribution on file (QA round 1796295000000 — read its findings first)

`collab/general/1796295000000-qa-engineer-dao-gui-node-lowering.codex-gpt-6.1-terra.findings.md`

At fresh `origin/master` `e45aa677`, `dao.gui.interaction-test` fails on BOTH
legs (18 tests / 166 assertions / 6 failures + 1 error per leg): lowering
returns `[nil nil nil]` node-ids, only the "key" subscription dispatches
(wheel/pinch/hover/tap missing), pointer outputs lack hover phase.

Evidence points to merge **`a3edba42`**: its conflict resolution retained the
OLDER `:meta/region` lowering and omitted the feature parent's **geometry
projection and clip-map handling**. This is a tree-comparison attribution, not
a completed bisect — confirm it first (see step 1). The gui.event feature
parent branch carries the correct resolution.

## Mission

1. Confirm the attribution: diff the relevant lowering/geometry functions
   between `a3edba42`'s feature parent, `a3edba42` (the merge), and current
   master. Identify exactly which feature-parent changes the conflict
   resolution dropped.
2. Repair: re-apply the dropped geometry projection + clip-map handling to
   current master, reconciled with whatever the retained `:meta/region`
   lowering legitimately contributes (union of intents, like the shared-ledger
   rule — don't revert whole files). Keep the diff to the affected functions
   in `src/cljc/dao/gui/`.
3. Do NOT edit the test file. If the feature parent also updated the test's
   expectations legitimately, say so in findings rather than editing.

## Verification (scoped only)

`dao.gui.interaction-test` **0F on BOTH legs, twice each** (node via the
shadow test bundle, JVM via clojure -M:test), on fresh builds; kondo clean on
edited files; the other dao.gui namespaces spot-run to prove no collateral
(`bb test:sub:clj dao.gui` or equivalent scoped selection).

## Deliverables

Branch `fix/dao-gui-merge-repair`, push. Findings
`collab/dao-postgraphics/../general/1796300000000-engineer-dao-gui-merge-repair.<model>.findings.md`
— use `collab/general/`. Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
