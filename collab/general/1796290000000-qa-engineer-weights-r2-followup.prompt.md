Created-GMT: 2026-12-04 10:3x GMT
Created-Local: 2026-12-04 17:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec resume (your weights-r2 session) on shiva
Task-ID: 1796290000000-qa-engineer-weights-r2-followup

# Follow-up (r2) on fix/slow-weights-r2: the hygiene gate refuses benign generated dirt

Your branch's lane-clone hygiene works — it just refused a real dry-plan run:

```
FAIL: primary clone dirty, status failed, or HEAD mismatched:
 M .flutter-plugins-dependencies
 M test/yang/call/depth_probe.edn
FAIL: lane preparation failed; refusing fan-out
```

Both are build-regenerated files (flutter writes .flutter-plugins-dependencies
on every build; depth_probe.edn is touched by the build/test pipeline). As
implemented, EVERY host clone dirties these during normal prereqs, so the
nightly will refuse fan-out on every run. That would be an outage.

## Fix (same branch `fix/slow-weights-r2`, one more commit)

The hygiene check must distinguish DANGEROUS dirt (a modified source or test
file — exactly the floatkind-custody incident class) from KNOWN-GENERATED
regenerable files. Concretely: keep refusing on modified/deleted files under
`src/` and `test/` EXCEPT files in a small explicit generated-paths allowlist
(`.flutter-plugins-dependencies`, `test/yang/call/depth_probe.edn` — audit
`git status` after one full prereq run to enumerate the complete set rather
than guessing), plus untracked files outside `build/`, `target*/`, `node_modules/`,
`.clojuredart/`, `lib/cljd-out/`. Generated-dirt paths get reset quietly and
reported as "regenerated dirt cleaned" in the summary, not as a refusal.
Untracked files elsewhere still stop fan-out.

## Verification

Reproduce: dirty a clone with BOTH classes (a tracked src file modification
+ touch .flutter-plugins-dependencies) → the gate must refuse for the src
file and pass after cleaning only the generated one. Then re-run the same
`--list-slow --now` dry plan you just ran — it must complete past the gate
now. Self-tests still green. Update the findings file with the new section.

Push to the same branch. Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
