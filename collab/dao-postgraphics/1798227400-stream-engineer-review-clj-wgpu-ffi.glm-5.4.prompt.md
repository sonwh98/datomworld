# DaoStream & Distributed Protocol Engineer Review — Final Unified JVM WGPU FFI & `earth_moon_host.cljc`

- Role: DaoStream & Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)
- Worktree: `/Users/sto/workspace/datomworld-clj-wgpu-integration` (branch `feat/clj-wgpu-ffm-jna-demo`, off `19a9a1367`)
- Author family: AGY (Gemini)
- Reviewer family: Zhipu (`glm-5.4`, read-only)
- Mode: Read-only protocol review & formal verdict (do NOT edit any files; do NOT run long builds — inspect code and optionally run targeted fast tests if needed)

## Scope to Review (Focused Protocol Surface)
1. `src/cljc/dao/nao/wgpu.cljc` (reader-conditional dispatch `:jolt → :cljd → :clj → :cljs`)
2. `src/clj/dao/nao/wgpu/native.clj` (exception-safe `open-stream` cleanup, explicit `:open → :retired-pending-drain → :closed` lifecycle)
3. `src/clj/dao/nao/wgpu/native_ffm.clj` & `src/clj/dao/nao/wgpu/native_jna.clj` (8-symbol `jolt_wgpu_*` ABI, unsigned `u32` bounds, `Integer/toUnsignedLong`, zero-length slice safety)
4. `src/cljc/datomworld/demo/earth_moon_host.cljc` (shared Boundary 1 cap-64 ringbuffer driver + Boundary 2 causal pass/readback state machine, bounded fact retention, originating-frame attribution, deferred failure settlement, close error propagation)
5. `src/clj/datomworld/demo/earth_moon_jvm.clj`, `src/cljd/datomworld/demo/earth_moon.cljd`, `src/cljs/datomworld/demo/earth_moon.cljs`

## Protocol & Stream Invariants Checklist
1. Boundary 1 cap-64 ringbuffer epoch-gating, asset reissue on epoch change, and refusal/backpressure handling.
2. Boundary 2 causal submission retention, bounded fact/watermark/diagnostic retention (no unbounded growth), originating-frame readback settlement, stale-epoch/resize discard, 8 MiB `:facts` admission override, deferred failure settlement, and close-error propagation.
3. Native FFI transport lifecycle (`cleanup-context!` on init failure, retryable `:retired-pending-drain` without double native close, unsigned `u32`/`u64` safety).

## Output Format
Be concise and direct. List severity-ranked findings (`P0` blocker, `P1` major, `P2` moderate, `P3` minor/nit) with exact file:line citations, and end with:
`VERDICT: APPROVE` or `VERDICT: APPROVE-WITH-NOTES` or `VERDICT: REJECT`.
