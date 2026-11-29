Created-GMT: 2026-11-28 19:16:28 GMT
Created-Local: 2026-11-29 02:16:28 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W1 — pure-Jolt effect encoder + mock handler (GPU-free)

Role: Clojure engineer (wgpu_renderer.cljc + binary namespace + mock handler)

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 02:16 +07 | Status: active | Rationale: r4 author; W1 gate row owner

## Working directory
Git worktree /Users/sto/workspace/datomworld-pt-p0 (detached at cc360153 — includes P0 slice 1
ordered-segment lowering + async terminal). Run `mise trust` first if bb/clojure complain.

## Scope (r4 §7.1 + §9-W1 gate)

Files you may create/edit:
- `src/cljc/dao/postgraphics/binary.cljc` (NEW): pure-CLJC little-endian encoders — cfg (16B
  §5.1), cmd v1 frame stream (§5.2 ordered pass segments -> opcodes), descriptors per §5.4
  (context cfg 24B, texture desc, view desc, sampler desc 14B), capabilities decode (37B blob),
  poll-record decode (§5.5). Integer writers pure; float writers take an INJECTED `:f32-bits`
  function (config param, per packing.cljc:104-110 seam; JVM: Float/floatToIntBits of (float x);
  NaN canonicalize 0x7fc00000). Do NOT add a dao.host profile entry.
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc` (NEW): consumes lowered frames via
  dao.postgraphics.lowering/lower-frame + terminal/bind step-until-blocked; mints monotonic
  :res/id per :device-epoch; emits :wgpu/* effect maps (create-pipeline/create-buffer/
  write-buffer/create-texture/create-bind-group/destroy-resource/submit-frame with frozen
  bytevectors, resize, poll) onto the effect stream; processes :wgpu/* + :surface/* events;
  renderer state {:pipeline-ids {} :target-pool {} :surface-format ...} with the §7.1 rules
  (repeatable :wgpu/ready, resource-readiness ordering, pipeline cache keyed on resolved
  surface format, frozen-byte retention for re-mint); static-buffer caching (no re-upload of
  unchanged geometry across frames — the W2 <=2ms budget depends on it).
- `src/cljc/dao/postgraphics/mock_wgpu.cljc` (NEW): pure-data mock handler — records every
  effect (kind, decoded fields, byte counts), fabricates :wgpu/ready + per-effect :wgpu/ok
  (+ :wgpu/frame-presented on submit), supports delayed/failed outcome injection for tests,
  validates cfg/cmd bytes against the SAME binary decoders (three-decoder rule).
- `test/dao/postgraphics/wgpu_renderer_test.cljc` (NEW) + existing test util if needed.

Do NOT touch: lowering.cljc/terminal.cljc/packing.cljc (merged P0 work), native/, bb.edn,
deps.edn, web.cljs (STOP and note if a deps change is needed).

## W1 acceptance gates (GPU-free; run on JVM; report exact commands/counts)

1. Encodes a v1 frame (clear + 2D rects + clip) end-to-end: validate -> lower -> encode;
   golden byte assertions for cfg_bytes and cmd_bytes of a clear-only frame and a
   rect+scissor frame (exact hex fixtures in the test; f32 via injected writer).
2. Nested :target/push/:target/pop lowers through P0's ordered segments and encodes to
   per-segment BEGIN_PASS/END_PASS with correct load/store flags.
3. Mock handler round-trip: effects -> handler -> events -> renderer state advances
   (:presented-frame-id via async ack path from P0 terminal; immediate-ack also exercised).
4. Static-buffer caching: encode the same lowered scene twice -> identical bytes, and the
   second frame emits NO create-buffer/write-buffer for unchanged geometry (assert effect kinds).
5. Rejection/reset paths: canonical rejection -> :dao.terminal/rejection; injected failed
   outcome -> frame-skipped once; device-lost -> reset + re-mint from retained frozen bytes.
6. Determinism: same input state -> byte-identical effects across two runs (map compare).
7. `clojure -M:test -n dao.postgraphics.wgpu-renderer-test` green; prior suites
   (lowering/terminal/packing) still green — run them, report counts.

FOREGROUND only, explicit timeouts. Report changed files, exact counts, decisions taken with
r4 citations, STOP items.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
