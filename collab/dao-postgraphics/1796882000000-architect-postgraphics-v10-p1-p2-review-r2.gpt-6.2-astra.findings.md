Created-GMT: 2026-12-10 05:53:39 GMT
Created-Local: 2026-12-10 12:53:39 +07
Coding-Agent: codex
Session-ID: 01a25e6f-c7d2-7f20-8235-e3f26a8c6aff
Role: Lead System Architect
Model: gpt-6.2-astra
Prompt: collab/dao-postgraphics/1796882000000-architect-postgraphics-v10-p1-p2-review-r2.prompt.md

Completed-GMT: 2026-12-10 05:53:22 GMT  
Completed-Local: 2026-12-10 12:53:22 Asia/Ho_Chi_Minh

**1. Verdict — CHANGES REQUESTED**

**2. Findings**

MAJOR | `src/cljs/dao/postgraphics/web.cljs:220` | The WebGPU acceptance and completion events copy `:submission-id` from the terminal binding into `:req/id`. In the default synchronous browser path, that counter starts at **0**, while `:next-submission-id` starts at **1** and supplies the ID in the terminal’s presentation signal. The first GPU submission therefore emits request 0, outside the protocol’s valid domain, and subsequent GPU events remain one ID behind their presentation signals. | Capture the positive ID allocated for the current presentation and use it for both GPU events. Drive two frames through the default browser binding and assert exact agreement between each presentation ID and its accepted and completed request IDs.

MAJOR | `test/dao/postgraphics/binary_test.cljc:10` | The binary fixture’s `f32-bits` helper has JVM and JavaScript implementations only. The revised exception assertions put `:cljd` first, but the fixture still has no Dart implementation for encoding floating-point command operands. None of the reported verification runs executed this suite on Dart. | Use a tri-host float-to-bits helper or add a `:cljd`-first implementation using Dart `ByteData`. Run the binary fixtures on ClojureDart.

**3. Confirmation**

**Phase 1.** The Jolt changes address blocking-drain acknowledgment, slot routing, and serialized control-event correlation. The new dispatcher check exercises empty and nonempty polls, slot reuse, unsolicited reconfiguration, and a renderer-produced non-square atlas write. WebGPU now observes queue completion and guards against stale device epochs. Its request correlation remains open.

**Phase 2.** The reviewed fixes address arrival-time atlas revision claims, reader protection during eviction suspension, partial atlas-create quarantine, per-texture acknowledgment accounting, and bounded anonymous texture keys. The added coverage includes the 1,000-frame pan/zoom workload, conflicting writers, and distinct-mip pixel readback. The set dispatch uses `condp =`, and the LRU sort key contains only numeric fields, so it needs no heterogeneous comparator.

Ten of the eleven Round-1 findings can close. Hold the Phase 1–2 sign-off commit and Phase 3 advancement for the browser correlation fix and Dart fixture verification. This was a read-only source review. Test execution results, including the Metal readback, are the orchestrator’s reported runs.
