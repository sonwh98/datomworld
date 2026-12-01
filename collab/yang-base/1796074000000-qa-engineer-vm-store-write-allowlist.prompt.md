Created-GMT: 2026-12-01 06:3x GMT
Created-Local: 2026-12-01 13:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (the red reproduced there, quick tier)
Task-ID: 1796074000000-qa-engineer-vm-store-write-allowlist

# Task: join the dao.postgraphics lowering site to the yin.vm store-write audit allowlist

Role: QA, TDD and Verification Engineer

## Evidence of record (jupiter quick tier 2026-12-01, shard `yin.vm`, master `4cd2bec3`)

`yin.vm` shard: 1308 tests / 59,686 assertions, **1 failure**:

```
FAIL in (every-store-mutation-is-on-the-allowlist) (store_write_audit_test.clj:414)
expected: (= allowlist (source-sites))
  actual: (not (= ... ...))
```

Diff of the two maps: actual (source-sites) contains one entry the allowlist lacks —

```clojure
"src/cljc/dao/postgraphics/lowering.cljc" {["segment" :map] 2}
```

## Root cause

The W5 postgraphics landings (`8939d9f7` lineage, dao.postgraphics/lowering.cljc)
added a new store-mutation site in `segment` without joining the audit
allowlist in `test/yin/vm/store_write_audit_test.clj`. This is the audit
guard working as designed; the fix is the allowlist join, not a code change.

## Mission (your surface: `test/yin/vm/store_write_audit_test.clj` ONLY)

1. Fresh worktree at `origin/master`.
2. Add the allowlist entry `"src/cljc/dao/postgraphics/lowering.cljc"`
   `{["segment" :map] 2}` with a per-site reason per the file's convention
   (cite the W5 landing — `segment` builds the postgraphics lowering state
   map, a store write by construction).
3. Audit the rest of the diff between allowlist and source-sites (re-run the
   test to re-derive; the only delta should be the entry above). NO production
   code. No other files.

## Verification (scoped only)

`clojure -M:test -n yin.vm.store-write-audit-test` → 0 failures, twice in
fresh JVMs; clj-kondo clean on the edited file. Branch `fix/vm-store-write-allowlist`,
push it. Findings to
`collab/yang-base/1796074000000-qa-engineer-vm-store-write-allowlist.codex-gpt-6.1-terra.findings.md`.
Never merge to master yourself — orchestrator countersigns and lands.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
