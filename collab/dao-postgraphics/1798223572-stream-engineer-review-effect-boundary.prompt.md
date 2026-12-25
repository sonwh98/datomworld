Created-GMT: 2026-12-25 18:32:52 GMT
Created-Local: 2026-12-26 01:32:52 +07

# Task: DaoStream & Distributed Protocol Review — Earth/Moon Boundary 1 + 2 Symmetry

Role: DaoStream and Distributed Protocol Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-26 | Status: completed | Rationale: Boundary 1 (`earth_moon_session`), Boundary 2 (`dao.nao.wgpu` two-adapter symmetry), runner deletion, Web primary WebGPU, and P3-1..P3-4 fixes.

Perform a read-only **DaoStream protocol review** of the final post-P3 diff inside `/Users/sto/workspace/datomworld-earth-moon-effects` (branch `feat/earth-moon-web-flutter-effect-boundary`, base `19a9a1367`). Do **not** edit any files.

Read first:
- `docs/agents/roles/stream-engineer.md`
- `docs/design/dao.nao.wgpu.md`
- `src/cljc/dao/nao/wgpu.cljc`
- `src/cljc/dao/nao/wgpu/boundary.cljc`
- `src/cljd/dao/nao/wgpu/native.cljd`
- `lib/jolt_wgpu/ffi.dart`
- `src/cljc/datomworld/demo/earth_moon_session.cljc`
- `src/cljc/datomworld/demo/earth_moon_batch_core.cljc`
- `src/cljs/datomworld/demo/earth_moon.cljs`
- `src/cljd/datomworld/demo/earth_moon.cljd`
- `test/datomworld/demo/earth_moon_session_test.cljc`
- `test/dao/nao/wgpu/native_smoke_test.cljd`

Evaluate specifically against `dao.stream` semantics:
1. **Stream Primacy ("Everything is a Stream")**:
   - Check whether all Boundary 1 (`requests`, `facts`) and Boundary 2 (`dao.nao.wgpu` commands/facts) I/O flows strictly through `dao.stream` without raw callback bypasses or hidden mutation shortcuts (inspect Web `queueMicrotask` / `facts-writer`, Flutter `decodeImageFromPixels` callback & `Timer.periodic`, `native.cljd` `INativeProgress` polling).
2. **Channel Mobility & Descriptors**:
   - Check `open-stream`, `facts` writer / `{:writer ... :admission ...}` descriptor handling, and whether stream handles/outcomes adhere to `dao.stream` contracts across Jolt, Web CLJS, and Flutter CLJD.
3. **Ordering, Retention, Backpressure & Admission**:
   - Check cap-64 `requests` / `facts` ringbuffer overflow/full behavior under rapid pointer moves, resizes, or async image replies.
   - Check Flutter's 8 MiB `:max-fact-bytes` / `:max-retained-bytes` admission override (`earth_moon.cljd`) vs `boundary/limit-readback` and `dao.nao.wgpu` defaults.
   - Check `dao.nao.wgpu.web` queue-sequence correlation (`word/<=?`) and `earth_moon.cljs` single-frame-in-flight contract.
4. **Lifecycle, Close, Teardown & Restart**:
   - Verify stream close ordering (`requests` / `facts` / GPU device `stream/close!`), idempotent close, late callbacks after close/restart, and `stop!` re-entrancy on failed render replies (P3-2).
   - Verify P3-1 250 μs poll backoff and P3-3 decode token/expiry cannot drop/corrupt stream ordering or leak facts.
5. **Cross-Host Isolation**:
   - Verify `dao.nao.wgpu.boundary` `:cljd`-first base64 validation parity and zero cross-host semantic drift.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: `severity | file:line | stream invariant/evidence | recommended correction`.
Also confirm the stream properties that passed review, and end with an explicit final line:
`VERDICT: APPROVE` or `VERDICT: APPROVE-WITH-NOTES` or `VERDICT: CHANGES-REQUESTED`.
