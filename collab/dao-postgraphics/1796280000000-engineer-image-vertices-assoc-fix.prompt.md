Created-GMT: 2026-12-04 08:0x GMT
Created-Local: 2026-12-04 15:0x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (dart leg; reproduction on file)
Task-ID: 1796280000000-engineer-image-vertices-assoc-fix

# Task: fix the image-vertices map-append defect in the wgpu encode path

Role: Implementation Engineer (production fix; QA attribution on file)

## Attribution on file (QA round 1796275000000 — read the findings first)

`collab/dao-postgraphics/1796275000000-qa-engineer-persistent-target-colorid.codex.findings.md`:

`dao.postgraphics.wgpu-renderer-test/persistent-target-lifecycle-and-dirty-rect`
expects the first `:begin-pass` record's `:color-id` `[0]`; the sample frame
is rejected before submission, so the helper reads the PREVIOUS write (`[2]`).
The rejection is in image geometry: **the multi-pair `assoc` in
`path/image-vertices` generates an append of a MAP to each vertex**, and float
serialization rejects that map. Image code originated `dc5570be`; exposed by
`7e3edcb1`. Reproduces 25 pass / 1 fail on `origin/master`.

## Mission

1. Worktree at `origin/master`. Reproduce (cljd_agg --only …).
2. Fix at the producing site: `path/image-vertices`' vertex construction must
   emit flat numeric vertex rows (whatever the encode contract requires),
   never a map appended per vertex. Inspect how NON-image vertices are built
   and mirror that shape. If the bug is the assoc pairing itself (e.g.
   `(map (fn [v] (assoc v k1 v1 k2 v2)) vs (map (fn [v] (conj v [k v])) ...))`
   confusion), fix the construction; do NOT relax float serialization.
3. MINIMAL DIFF at that one site. The W5 seat has android/iOS rounds in
   flight on nearby renderer surfaces — touch `path/image-vertices` (or its
   immediate helper) only; if the correct fix turns out to reach beyond it,
   STOP and report.

## Verification (scoped only)

`bb src/dev/cljd_agg.clj --only dao.postgraphics.wgpu-renderer-test` →
**26/26 pass, 0F, twice**; one JVM scoped run of the namespace (0F); kondo
clean on edited files.

## Deliverables

Branch `fix/image-vertices-assoc`, push. Findings
`collab/dao-postgraphics/1796280000000-engineer-image-vertices-assoc-fix.<model>.findings.md`.
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
