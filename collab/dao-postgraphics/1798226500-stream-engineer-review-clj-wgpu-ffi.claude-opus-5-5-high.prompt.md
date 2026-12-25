# DaoStream & Distributed Protocol Engineer Review — Hardened JVM WGPU FFI & Unified `earth_moon_host.cljc`

- Role: DaoStream & Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)
- Worktree: `/Users/sto/workspace/datomworld-clj-wgpu-integration` (branch `feat/clj-wgpu-ffm-jna-demo`, off `19a9a1367`)
- Author family: AGY (Gemini)
- Reviewer family: Anthropic Claude (`claude-opus-5-5-high`, read-only)
- Mode: Read-only protocol review & formal verdict (do NOT edit any files)

## Scope to Review
1. `src/cljc/dao/nao/wgpu.cljc`
2. `src/clj/dao/nao/wgpu/native.clj`
3. `src/clj/dao/nao/wgpu/native_ffm.clj`
4. `src/clj/dao/nao/wgpu/native_jna.clj`
5. `src/cljc/datomworld/demo/earth_moon_host.cljc`
6. `src/clj/datomworld/demo/earth_moon_jvm.clj` & `src/clj/datomworld/demo/earth_moon_jvm_swing.clj`
7. `src/cljd/datomworld/demo/earth_moon.cljd` & `src/cljs/datomworld/demo/earth_moon.cljs`
8. `test/dao/nao/wgpu/native_clj_smoke_test.clj`, `test/dao/nao/wgpu/native_ffm_test.clj`, `test/dao/nao/wgpu/dependency_test.clj`, `test/datomworld/demo/earth_moon_host_test.cljc`, `test/datomworld/demo/earth_moon_jvm_test.clj`

## Protocol & Stream Invariants Checklist
1. **Boundary 1 (`dao.stream` cap-64 rings in `earth_moon_host.cljc`)**: Verify `open-connection`, `publish!`, `reply!`, `exchange!`, `surface!`, `tick!`, `input!`, `stop!`, `close-connection!` preserve epoch-gated `:id`/`:epoch` matching, clean asset reissue on epoch change, and refusal/backpressure handling across `.clj`, `.cljd`, and `.cljs`.
2. **Boundary 2 causal pass & readback state machine (`earth_moon_host.cljc`)**: Verify `submit-pass!`, `poll-pass!`, `start-readback!`, `poll-readback!`, `advance-window-pending!`, `render-window!`, and `close-device!` preserve strict submission causality (> 8 ms polls), originating-frame readback settlement, stale-epoch/resize discard, 8 MiB `:facts` admission override, and close-error propagation.
3. **Native FFI transport & ABI (`native.clj`, `native_ffm.clj`, `native_jna.clj`)**: Verify exception-safe `cleanup-context!` (close + bounded drain), unsigned `u32` bounds (`Integer/toUnsignedLong` for `:abi-version` and `written`, `written <= cap`), zero-length slice safety, and deterministic memory/arena cleanup.

## Output Format
Provide severity-ranked findings (`P0` blocker, `P1` major, `P2` moderate, `P3` minor/nit) with exact file:line citations, and end with:
`VERDICT: APPROVE` or `VERDICT: APPROVE-WITH-NOTES` or `VERDICT: REJECT`.
