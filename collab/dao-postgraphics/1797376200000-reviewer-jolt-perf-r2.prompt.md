Created-GMT: 2026-12-16 15:00:00 GMT
Created-Local: 2026-12-16 23:00:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (provider-generated; ZCode qwen4-max review session)
# Task: Adversarial review — Jolt perf track r2 (hash fast-path + bulk scan)
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: qwen4-max | Assigned: 2026-12-16 23:00:00 +07 | Status: active | Rationale: GPT-authored native/FFI changes need cross-family security-lifecycle review (team.md); strongest model for Chez GC/FFI reasoning

## Scope
`/Users/sto/workspace/datomworld-jolt-perf` (branch `perf/jolt-host-admission`, uncommitted, diff vs `037dff54`: 6 files +97/−20 + 2 new): `native/jolt-crypto/jolt_crypto.c`, `native/jolt-crypto/probes/faults.clj`, `src/jolt/dao/host/hash.jolt`, `src/jolt/dao/host/number.jolt`, `test/dao/host/hash_test.cljc`, `test/dao/jing/cbor_conformance_test.cljc`, new `src/dev/jolt_admission_direction.jolt`, `test/dao/host/number_jolt_test.jolt`. Implementer findings (untrusted): `collab/dao-postgraphics/1797376200000-engineer-jolt-perf-r2.gpt-6.2-sol.findings.md`.

## Mandates (GC/FFI lifecycle first)
1. **Fast-path GC soundness**: the ≤4 KiB bytevector-backed single-call path claims Chez keeps the thread active so GC waits. Verify against the fork's actual adapter code (`build/tools/jolt/host/chez/...` — `java/ffi.ss` / `natives-array.ss` / `scheme-adapter-runtime.ss`) that this holds for the resolution/call shape used, incl. the fresh 32-byte result backing and BOTH pointers submitted in one call. What happens if the bytevector is collected/moved between resolution and use? Is the input immutability assumption enforced or trusted?
2. **Cap and fallback**: >4 KiB and boxed arrays fall back to the old blocking path — test proves parity across the transition (official 4096/4097 vectors cited — verify they actually assert both sides). Failure mid-call (C returns error): leaks? half-written result visible?
3. **`f32le-finite-in-range?` semantics**: partial final float → false; empty → pass; inclusive symmetric limit converted once to double (precision at the boundary: exactly-limit values, ±0.0, subnormals); non-multiple-of-4 lengths; buffer untouched (aliasing check). The 457-assertion bulk-vs-scalar parity claim — spot-rerun the jolt ns.
4. **Parity corpus integrity**: confirm the 208-row manifest digest appears in the conformance test as an independent constant (not computed from the changed code path); rerun `clj -M:test -n dao.host.hash-test -n dao.jing.cbor-conformance-test` (expect 20/64) and the Jolt smoke vector (`084ca53c…`).
5. **Claims audit**: direction-only framing (loads 3.0–4.6 disclosed; ruling §5.3 ceiling NOT met — verify the findings don't sneak gate-grade claims); the Sparse reframe (canonical-bytes dominant, 2.7ms of 2.797ms hash phase) — is the recommended next lead (CBOR emission/map ordering inside `dao.jing`) sound given the frozen-corpus qualification harness, and what semantic risk should its brief carry?
6. **Native diff hygiene**: no ABI/behavior change to the exported `jolt_crypto_blake3` signature visible to other callers; CMake/build wiring untouched or justified.

Read-only on all files; targeted runs allowed (PATH export `$HOME/.local/bin:$HOME/.local/share/mise/shims:$PATH`; jolt launcher via `build/tools/jolt-env.sh`; never full `bb test`). Deliver to `collab/dao-postgraphics/1797376200000-reviewer-jolt-perf-r2.qwen4-max.findings.md` (same worktree) with Completed-GMT/Local header; findings `P0-P3 | file:line | evidence | fix`; end READY/NOT READY for (a) committing the branch, (b) proceeding to the canonical-bytes lead, (c) feeding P2-Pre r3 the Game adoption.
