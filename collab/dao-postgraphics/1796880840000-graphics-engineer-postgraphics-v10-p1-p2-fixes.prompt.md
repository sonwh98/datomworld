Created-GMT: 2026-12-10 05:35:00 GMT
Created-Local: 2026-12-10 12:35:00 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Reconcile Lead System Architect Round-1 Findings (Phases 1–2)
Role: Frontend & Graphics Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-10 12:35:00 +07 | Status: active | Rationale: Owner routing-status.md directive to use codex for implementation

## Working Tree & Constraints
- Work ONLY in `/Users/sto/workspace/wt-postgraphics-v10-p2` (branch `feat/postgraphics-v10-phase2`, HEAD `26311484`).
- Do NOT touch `/Users/sto/workspace/datomworld` (`master`) or `/Users/sto/workspace/wt-postgraphics-v10-p3`.
- Read `/Users/sto/workspace/datomworld/docs/design/dao.postgraphics.v10.md` (§1–§3, §7) and the full Architect findings at `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796880694000-architect-postgraphics-v10-p1-p2-review.gpt-6.2-astra.findings.md`.
- Maintain strict tri-host `.cljc` portability (no `case` on sets, `:cljd` first in reader conditionals, `trace/edn-compare` on heterogeneous `sort-by`).

## All 11 Findings to Resolve (5 BLOCKERs + 6 MAJORs)

1. **BLOCKER `src/jolt/dao/postgraphics/wgpu.jolt:419`:**
   - A successful blocking poll returns decoded records without a trailing `:wgpu/ok` carrying the poll `:req/id`, so an empty successful poll delivers no event at all and stalls `wgpu_renderer.cljc:1618`.
   - Fix: Deliver the decoded records followed by one correlated `:wgpu/ok` acknowledgment carrying the poll `:req/id` after a successful blocking poll. Exercise both empty and nonempty batches through the Jolt dispatcher.

2. **BLOCKER `src/jolt/dao/postgraphics/wgpu.jolt:212`:**
   - Attach allocates a logical slot but passes the original blob to native without encoding that slot; resize (`:381`) and detach (`:222`) call slotless native entry points.
   - Fix: Encode the allocated slot in the layout-2 attach descriptor and use the slot-control descriptor for resize and detach. Verify that operating on a second surface preserves the first.

3. **MAJOR `src/jolt/dao/postgraphics/wgpu.jolt:403`:**
   - Pre-poll, control, and post-poll are sequential within one call, but the dispatcher supplies no per-context exclusion. Attach and resize also fall through to generic `:wgpu/ok` while post-poll reconfiguration retains its native request ID, and detach omits `:surface-epoch`.
   - Fix: Serialize all poll consumers and surface controls on the context. Deliver earlier records under the old registry, correlate the control's own reconfiguration, and include `:surface-epoch` on detach. Assert the complete event sequence across resize, detach, and slot reuse.

4. **MAJOR `src/cljs/dao/postgraphics/web.cljs:52`:**
   - WebGPU advertises GPU completion events, but the browser implementation has no `onSubmittedWorkDone` registration or `:wgpu/submission-completed` delivery.
   - Fix: Connect queue completion (`queue.onSubmittedWorkDone`) to the accepted submission sequence (`:submission-seq`) and `:device-epoch`, delivering `:wgpu/submission-completed`. Test presentation before completion and device loss while the completion promise is pending in `test/dao/postgraphics/web_test.cljs`.

5. **BLOCKER `src/jolt/dao/postgraphics/wgpu.jolt:374`:**
   - `wgpu_renderer.cljc:555` emits atlas region dimensions as `:w` and `:h`, whereas `wgpu.jolt` reads `:width` and `:height`.
   - Fix: Read canonical `:w` / `:h` (with backward compatibility only if needed) and pass a renderer-produced non-square patch through Jolt into the native region call.

6. **BLOCKER `src/cljc/dao/postgraphics/wgpu_renderer.cljc:629`:**
   - Atlas update never reads `:atlas/expected-revision`; it accepts caller-supplied next revision and queues every patch behind an active writer.
   - Fix: Validate safe-integer revisions, derive `next = expected + 1`, handle already-committed updates as no-ops (matching v10 §3.5), and compare `:atlas/expected-revision` with the committed or queue-tail revision before retaining bytes. Reject duplicate/competing claims cleanly. Test duplicate claims both while waiting for readers and while the write is in flight.

7. **BLOCKER `src/cljc/dao/postgraphics/wgpu_renderer.cljc:2140`:**
   - Eviction suspension reserves texture bytes but registers no atlas reader; reader registration only happens during frame encoding (`:2210`).
   - Fix: Reserve the atlas revision with an admission token *before* suspending on `:awaiting-eviction`, transfer the token on submission, and release it on cancellation, definite rejection, or retirement. Test a patch arriving between eviction suspension and resume.

8. **MAJOR `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1484`:**
   - Any atlas creation error removes the texture from the ledger, even if native created the parent texture and then failed to create its child view.
   - Fix: Track parent texture and child view creation outcomes separately. Quarantine a successfully created parent, destroy any surviving children first, and debit the parent bytes only after destroy acknowledgment.

9. **MAJOR `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1511`:**
   - Frame submission promotes *every* texture in `:pending-texture-reqs` to live and clears the entire request map, so an ack on surface A promotes surface B's allocation and erases B's correlation.
   - Fix: Promote by the texture's own correlated acknowledgments. Test two surfaces with interleaved create, submit, and failure events and assert each bucket after every event.

10. **MAJOR `src/cljc/dao/postgraphics/wgpu_renderer.cljc:760`:**
    - Anonymous RGBA image uses the full pixel vector as its cache key, and compressed images embed every mip at line `800`.
    - Fix: Use a bounded-size content identifier (e.g., deterministic content hash/digest or bounded key) for anonymous zero-retention entries so full pixels/mips are never reachable in cache or ledger keys after acknowledgment. Inspect map keys as well as values after acknowledgment, including an anonymous compressed image.

11. **MAJOR `test/dao/postgraphics/wgpu_renderer_test.cljc:2388` (+ Rust probes):**
    - Add the 1,000-frame, 16-image transform allocation assertion (§7), a distinct-color mip readback test, and conflicting-writer `:atlas/expected-revision` sequences through the normal event handler.

## Verification Requirements
Run inside `/Users/sto/workspace/wt-postgraphics-v10-p2` after all edits:
1. `clj -M:kondo --lint src/cljc/dao/postgraphics/wgpu_renderer.cljc src/cljc/dao/postgraphics/mock_wgpu.cljc src/cljc/dao/postgraphics/lowering.cljc src/cljc/dao/postgraphics/path.cljc src/cljc/dao/postgraphics/binary.cljc src/cljs/dao/postgraphics/web.cljs test/dao/postgraphics/wgpu_renderer_test.cljc test/dao/postgraphics/web_test.cljs`
2. Clojure:
   ```sh
   export PATH="/opt/homebrew/opt/openjdk@17/bin:/opt/homebrew/bin:/usr/local/bin:$PATH" JAVA_HOME="/opt/homebrew/opt/openjdk@17"
   clojure -M:test -r 'dao\.postgraphics\..*'
   ```
3. Rust (`native/jolt-wgpu`):
   ```sh
   export PATH="/opt/homebrew/bin:/usr/local/bin:/Users/sto/.cargo/bin:$PATH" RUSTUP_HOME=/Users/sto/.rustup CARGO_HOME=/Users/sto/.cargo
   cd /Users/sto/workspace/wt-postgraphics-v10-p2/native/jolt-wgpu
   cargo test --lib --features layout-2 && cargo test --lib
   ```
4. CLJS / Jolt checks if runnable (`bb deps:npm && bb test:changed:cljs` and Jolt tests covering `wgpu.jolt` if available in repo).

Do NOT commit yet — leave changes in `/Users/sto/workspace/wt-postgraphics-v10-p2` ready for verification, commit, and re-review. Report exact test counts, file/line changes, and any unrun checks.
