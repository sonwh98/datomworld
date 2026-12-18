Created-GMT: 2026-12-16 14:50:00 GMT
Created-Local: 2026-12-16 22:50:00 +07 (Indochina Time)
Coding-Agent: codex
Session-ID: pending (capture thread.started id)
# Task: Jolt host perf track r2 — implement the two seam optimizations
Role: VM Runtime Engineer (Jolt/Chez host seams)
Implementers:
- Status-Event: 2026-12-16 14:50:00 GMT | Model: glm-5.4 | Status: failed | Rationale: r1 session 0538db0e exhausted the shared GLM 5h quota window mid-exploration; zero disk output; discovery notes lost with the session — re-derive
- Model: gpt-6.2-sol | Assigned: 2026-12-16 22:50:00 +07 | Status: active | Rationale: OWNER-PRIORITY track; codex pool free; team.md complex implementation/debugging fit

## Mission (same as r1 brief — authoritative: `collab/dao-postgraphics/1797368400000-engineer-jolt-perf.prompt.md` in this worktree; read it fully)
Close the two measured hot spots WITHOUT semantic change, in worktree `/Users/sto/workspace/datomworld-jolt-perf` (branch `perf/jolt-host-admission` @ `037dff54` + subsequent master merges allowed for context, keep branch):
1. **BLAKE3 seam** (`src/jolt/dao/host/hash.jolt` → its native wrapper): kill per-call FFI crossings for the ≤15 digests/frame admission pattern — batched/one-shot API or persistent buffer; keep `blake3-bytes` semantics + parity vectors byte-identical across CLJ/CLJS/CLJD/Jolt.
2. **Validation scan** (dense per-float `bytevector-ieee-single-ref` loop pattern as used by `bench/postgraphics/p0_game.cljc:86-92`): provide/add a bulk finite+range primitive at the cheapest correct layer (Jolt runtime seam or dao.host numeric helper); bench driver adoption belongs to P2-Pre, not you — deliver the primitive + proof.

## Discovery (re-derive; r1 notes died with its session)
- Map exactly where the native BLAKE3 wrapper lives (grep `native/jolt-wgpu/`, `build/tools/jolt*`, jolt bootstrap `45fe5194` fork) and what a change there implies for pins. **Fork-pin changes = proposals in findings, not silent bumps.** In-tree options preferred.
- Micro-benchmark harness before/after (small frame counts for DIRECTION only — the final quiet-host numbers come with P2-Pre r3; do not claim gate numbers).

## Rules
- Parity proof mandatory: `jing/content-hash` cross-runtime vectors + `(jing/content-hash {:a 1}) = 084ca53c…` on Jolt; new bulk primitive tested against scalar-loop reference on random + edge inputs (NaN, ±Inf, boundaries, −0.0).
- Targeted suites only (`clojure -M:test -n dao.jing.*`, new ns tests, jolt direct launcher smoke). Never full `bb test`. CLJD runs need the proxy-unset form.
- No commits/pushes. Keep `dao.postgraphics.*`/`yang.*`/bench `p0_*`/`bb.edn` untouched.
- Findings to `collab/dao-postgraphics/1797376200000-engineer-jolt-perf-r2.gpt-6.2-sol.findings.md`: seam map, chosen implementation + rejected options, before/after DIRECTION numbers with load context, parity evidence, remaining gap to 1.5/2.0 ms, pin-proposal asks if any.
