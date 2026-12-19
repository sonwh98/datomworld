Created-GMT: 2026-12-19 14:30:00 GMT
Created-Local: 2026-12-19 22:30:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex; capture JSONL)
# Task: D2 merge-blocker fix round — two test-side reconciliation gates (chain8 clj red)
Role: Frontend & Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-19 22:30 +07 | Status: active | Rationale: chain8 JVM lane red = 2 designed-exactness gates on D2's intended changes; seat diagnosis below; test-side-only fix

## Worktree
/Users/sto/workspace/datomworld-p2-wave-d2 @ tip dab86b174 (branch feat/postgraphics-v11-p2-wave-d2). NOTE: chain8's cljs/cljd lanes are RUNNING in that same jupiter clone — do NOT push until your fixes are verified locally; single push when green (the re-run of the clj lane uses your new tip).

## Fix 1 — store_write_audit allowlist (test/yin/vm/store_write_audit_test.clj)
Audit fails on D2's new files (exact set from the run): src/dev/dao/postgraphics/{p2_fox.clj [commands :map] 1, p2_trace.cljc [trace :map] 1, p2_stage.clj [commands :map] 1, p2_media.cljc [trace :map] 1, p2_stencil.clj [commands :map] 1} and src/cljs/dao/nao/wgpu/web/encode.cljs [color-attachment :map] 1. FIRST VERIFY each site's :store-keyed literal is what it appears to be (WGPU store-op vocabulary / command-descriptor data construction in demo/dev tooling — NOT VM program-store writes; read each cited source region). Then add allowlist entries with per-file reason comments matching the established idiom (see the existing command.cljc entry as the template — host data tables naming GPU state bits). If any site is NOT innocuous data construction, STOP and report instead of allowlisting.

## Fix 2 — dao.host gate_test list-2 (test/dao/host/gate_test.clj:~1132 area)
Observed: src/cljc/dao/jing/cbor.cljc {:m-entry 6} vs listed 8. The drop is the ratified W2 fragment-cache effect (byte-identical output verified by independent Rust reader + 263-case differential, captures at 338e8d577). Reconcile the list to 6 with a brief comment citing the W2 recalibration (collab findings 1797661549000 / ruling 1797665655000). Do NOT change cbor.cljc.

## Verify
-zsh ic- targeted runs: clojure -M:test -n yin.vm.store-write-audit-test AND -n dao.host.gate-test (exact names per files) — green; kondo on touched files. Commit (test(postgraphics): reconcile exactness gates for wave d2 descriptors) + push. Findings -> collab/dao-postgraphics/${N}-engineer-p2-wave-d2-gatefix.gpt-6.2-sol.findings.md: Completed header; per-site verification notes (what each :store-shaped literal is, quoted one-liner); counts before/after for gate_test; new tip sha.
