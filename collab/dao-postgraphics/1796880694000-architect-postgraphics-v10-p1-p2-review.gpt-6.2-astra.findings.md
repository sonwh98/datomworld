Created-GMT: 2026-12-10 05:33:25 GMT
Created-Local: 2026-12-10 12:33:25 +07
Coding-Agent: codex
Session-ID: 01a25e6f-c7d2-7f20-8235-e3f26a8c6aff
Role: Lead System Architect
Model: gpt-6.2-astra
Prompt: collab/dao-postgraphics/1796880382676-architect-postgraphics-v10-p1-p2-review.prompt.md

Completed-GMT: 2026-12-10 05:32:52 GMT  
Completed-Local: 2026-12-10 12:32:52 Asia/Ho_Chi_Minh

**1. Verdict — CHANGES REQUESTED**

**2. Findings**

BLOCKER | `src/jolt/dao/postgraphics/wgpu.jolt:419` | A successful blocking poll returns its decoded records without a `:wgpu/ok` carrying the poll request ID. An empty successful poll therefore delivers no event at all. The renderer waits for that acknowledgment at `wgpu_renderer.cljc:1618`, so unfenced pins, eviction, and atlas writes can remain blocked after the GPU has drained. | Deliver the decoded records followed by one correlated acknowledgment after a successful blocking poll. Exercise both empty and nonempty batches through the Jolt dispatcher.

BLOCKER | `src/jolt/dao/postgraphics/wgpu.jolt:212` | Attach allocates a logical slot but passes the original blob to native without encoding that slot. Resize at line 381 and detach at line 222 also call slotless native entry points. The host registry can consequently record a successful operation against surface B while native operates on slot 0. | Encode the allocated slot in the layout-2 attach descriptor and use the slot-control descriptor for resize and detach. Verify that operating on a second surface preserves the first.

MAJOR | `src/jolt/dao/postgraphics/wgpu.jolt:403` | Pre-poll, control, and post-poll are sequential within one call, but the dispatcher supplies no per-context exclusion. Attach and resize also fall through to generic `:wgpu/ok`, while the post-poll reconfiguration retains its native request ID. Detach omits `:surface-epoch`. This loses the correlation needed to distinguish a requested resize from an unsolicited reconfiguration. | Serialize all poll consumers and surface controls on the context. Deliver earlier records under the old registry, correlate the control’s own reconfiguration, and include the detached epoch. Assert the complete event sequence across resize, detach, and slot reuse.

MAJOR | `src/cljs/dao/postgraphics/web.cljs:52` | WebGPU advertises GPU completion events, but the browser implementation has no `onSubmittedWorkDone` registration or `:wgpu/submission-completed` delivery. The capability map alone cannot retire a submission. | Connect queue completion to the accepted submission sequence and device epoch. Test presentation before completion and device loss while the completion promise is pending.

BLOCKER | `src/jolt/dao/postgraphics/wgpu.jolt:374` | The renderer emits atlas region dimensions as `:w` and `:h` at `wgpu_renderer.cljc:555`. Jolt reads `:width` and `:height`, so a valid renderer patch reaches the FFI boundary without its dimensions. The direct Rust validator and mock tests bypass this mismatch. | Read the canonical effect fields and pass a renderer-produced, non-square patch through Jolt into the native region call.

BLOCKER | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:629` | Atlas update never reads `:atlas/expected-revision`. It accepts a caller-supplied next revision and queues every patch arriving behind an active writer. Two writers can claim the same transition, overwrite each other’s pixels, and both report the same committed revision. | Validate safe-integer revisions, derive `next = expected + 1`, handle already-committed updates as no-ops, and compare `expected` with the committed or queue-tail revision before retaining bytes. Test duplicate claims both while waiting for readers and while the write is in flight.

BLOCKER | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:2140` | Eviction suspension reserves texture bytes but registers no atlas reader. Reader registration first occurs during frame encoding at line 2210. A patch arriving while that frame waits for eviction can see zero readers and overwrite the revision the frame was admitted to read. | Reserve the atlas revision with an admission token before suspending, transfer the token on submission, and release it on cancellation, definite rejection, or retirement. Test a patch arriving between eviction suspension and resume.

MAJOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1484` | Any atlas creation error removes the texture from the ledger. If native created the parent texture and then failed to create its view, the allocation still exists, yet the renderer immediately makes its bytes available to another allocation. | Track parent and child outcomes separately. Quarantine a successfully created parent, destroy any surviving children first, and debit the parent only after destroy acknowledgment.

MAJOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1511` | Frame submission promotes **every** texture in `:pending-texture-reqs` to live and clears the entire request map. An acknowledgment for surface A can therefore promote surface B’s allocation and erase the correlation needed to handle B’s later failure. | Promote by the texture’s own correlated acknowledgments. Test two surfaces with interleaved create, submit, and failure events and assert each bucket after every event.

MAJOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:760` | An anonymous RGBA image uses the full pixel vector as its cache key. Compressed images likewise embed every mip at line 800. Removing upload payload fields and reporting zero `:cpu-recovery-bytes` still leaves the source content reachable through the cache and ledger keys. | Use a content identifier of bounded size for anonymous zero-retention entries. Inspect map keys as well as values after acknowledgment, including an anonymous compressed image.

MAJOR | `test/dao/postgraphics/wgpu_renderer_test.cljc:2388` | The transform test exercises one image over two nonsingular frames. The sampler test at line 2524 checks descriptor behavior, and the atlas fixture at line 2554 supplies successive next revisions without competing expected-revision claims. These fixtures leave the §7 pan/zoom workload, distinct-mip pixel result, and conflicting-writer rejection unverified. | Add the 1,000-frame, 16-image allocation assertion, a distinct-color mip readback, and the conflicting-writer sequences through the normal event handler. Run the readback on an adapter-equipped host.

**3. Confirmation**

Phase 1 has release-blocking native host integration defects in surface routing and unfenced retirement. Phase 2 has release-blocking defects in native atlas upload, writer revision claims, and reader protection during eviction. **Hold Phase 3** until those paths and the accounting fixes pass the relevant §7 checks.

This was a read-only source review. The orchestrator reported 290 passing Clojure tests and 15 passing Rust tests in each feature profile. The headless GPU readback was unrun. Exact pixel behavior and full cross-host wire parity remain unverified.
