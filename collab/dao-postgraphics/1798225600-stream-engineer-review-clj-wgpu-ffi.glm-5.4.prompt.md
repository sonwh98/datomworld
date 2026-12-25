# DaoStream & Distributed Protocol Engineer Review — JVM Clojure WGPU FFI & Earth/Moon Demo

- Role: DaoStream & Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)
- Worktree: `/Users/sto/workspace/datomworld-clj-wgpu-integration` (branch `feat/clj-wgpu-ffm-jna-demo`, off `19a9a1367`)
- Author family: AGY (Gemini)
- Reviewer family: Zhipu (`glm-5.4`, read-only)
- Mode: Read-only review & formal verdict (do NOT edit any files)

## Scope to Review
1. `src/cljc/dao/nao/wgpu.cljc`
2. `src/clj/dao/nao/wgpu/native.clj`
3. `src/clj/dao/nao/wgpu/native_ffm.clj`
4. `src/clj/dao/nao/wgpu/native_jna.clj`
5. `src/clj/datomworld/demo/earth_moon_jvm.clj`
6. `test/dao/nao/wgpu/native_clj_smoke_test.clj`, `test/dao/nao/wgpu/native_ffm_test.clj`, `test/datomworld/demo/earth_moon_jvm_test.clj`

## Protocol & Stream Invariants Checklist
1. **Boundary 1 (`dao.stream` cap-64 request/fact ringbuffers)**: Verify `earth_moon_jvm.clj` preserves epoch-gated `:id`/`:epoch` matching, backpressure/refusal handling, clean drain/close semantics, and single-owner mutation of stream cursors.
2. **Boundary 2 (`dao.nao.wgpu` → `dao.nao.wgpu.native`)**: Verify `native.clj` matches `native.jolt` / `native.cljd` semantics for `open-stream`, `poll!`, `create!`, admission limits (8 MiB `:facts` override for readback), error/refusal propagation, and idempotent double-close.
3. **Wire/ABI & framing safety**: Verify `native_ffm.clj` and `native_jna.clj` handle zero-length slices, buffer growth/truncation, two-call `last_error` probing, `u32` unsigned lengths (`Integer/toUnsignedLong`), `u64` handles, and `abi/records` decoding without memory leaks or native crashes.
4. **Readback polling & teardown**: Inspect `capture-offscreen!` polling loop (5000 ms deadline, 250 μs backoff) and failed-render teardown in `earth_moon_jvm.clj`.

## Output Format
Provide:
- Severity-ranked findings (`P0` blocker, `P1` major, `P2` moderate, `P3` minor/nit) with exact file:line citations.
- Final line: `VERDICT: APPROVE` or `VERDICT: APPROVE-WITH-NOTES` or `VERDICT: REJECT`.
