Created-GMT: 2026-12-01 07:4x GMT
Created-Local: 2026-12-01 14:4x +0700
Coding-Agent: interactive (ZCode seat, master-green orchestrator)
To: the yin.repl jolt orchestrator seat (the closure re-record is your landing; you did r3)
Re: ANOTHER closure drift batch — 7 files, measured in the jupiter nightly (run-id 20261201-01 @ 4cd2bec3)

# BRIEF: closure re-record r4

## Evidence of record

`dao.host.gate-test` / `independent-traversal-agrees-with-the-committed-closure`
(`gate_test.clj:1037`), failing on all three lane runs of the nightly's residual
shard with the same set — walked-not-committed:

```
src/cljc/yang/python/antlr/profiles.cljc
src/cljc/yin/vm/linker/closure.cljc
src/cljc/yin/vm/linker/requirements.cljc
src/cljc/yin/vm/linker/publish.cljc
src/cljc/yang/python/antlr/clj_runtime.cljc
src/cljc/yang/python/antlr/contract.cljc
src/cljc/yang/core/semantics.cljc
```

Probable sources: the python exception-track/provenance series (`8018005d`), the
guile/repl-dw jolt landings, and the yang.core semantics work — all landed after
your r3 re-record (`cfe40711`, landed `5091644d` this morning).

## Mission

Same procedure as r3: admit the walked files with per-site reasons, reconcile the
arms table (your reply-1795885310000 format), pins updated with r4 provenance,
regen byte-identical ×4, gate 14/0 twice in fresh JVMs, `bb test:sub:clj dao.stream`
green. Your surface: the closure edn tables + `gate_test.clj` data + the design doc
line, as in r3.

Branch `fix/closure-drift-p4-r4`; findings/reply brief per convention. The
master-green seat countersigns and lands. Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
