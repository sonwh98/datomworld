Created-GMT: 2026-11-28 12:2x GMT
Created-Local: 2026-11-28 19:2x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (POOL 1; the dart lane is broken there)
Task-ID: 1795795000000-qa-engineer-delete-floatkind-oneshot

# Task: delete the ONE-SHOT floatkind evidence-capture namespace that breaks the dart lane

Role: QA, TDD and Verification Engineer

## Evidence of record (shiva dart lane, nightly 20261128-1108)

`compile-all rc=1 secs=532` — the dart lane compile DIED on
`test/yang/floatkind_legacy_capture_test.cljc` (expanding `cljd.java.io`, which has no
cljd equivalent). 288 namespaces, ZERO dart tests ran. The file is on master via the
floatkind portability round (`a0329ed9`/`2020ce0c`, branch `fix/float-kind-portability`).

The file's own docstring says: "ONE-SHOT pre-fix evidence capture … Run once on each
host against the UNREPAIRED tree, then **delete this namespace**. The fixtures it leaves
behind are the genuine pre-fix bytes the custody test loads and executes without
recompilation afterwards; an artifact synthesized by the repaired compiler would not be
legacy evidence." Its purpose is exhausted (the custody fixtures are minted and landed),
and its deletion is sanctioned by the file itself.

## Mission (branch `fix/delete-floatkind-oneshot`, base origin/master)

1. Verify the custody fixtures the docstring describes exist on master (the
   `test/resources/yang/clojure/` artifacts) — confirm they are present and the custody
   test that loads them passes WITHOUT the one-shot namespace (JVM scoped run of the
   custody/hybrid-ns test the docstring references, before and after deletion).
2. Delete `test/yang/floatkind_legacy_capture_test.cljc` on the branch.
3. Confirm nothing else references it (grep; the discovery inventory drops it).

## Verification (scoped only)

1. The custody test green on JVM twice (before/after deletion — prove deletion loses no
   evidence).
2. `bb gen:antlr` then cljd compile of the affected graph on shiva → rc=0 (the lane's
   compile red closes).
3. clj-kondo clean; planner inventory drops the file (367 → 366).

## Deliverables

Branch pushed; findings
`collab/general/1795795000000-qa-engineer-delete-floatkind-oneshot.codex-gpt-6.1-terra.findings.md`
(fixture presence evidence, every rc/Ran line, head sha). Orchestrator countersigns and
lands; the dart lane re-run follows. Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
