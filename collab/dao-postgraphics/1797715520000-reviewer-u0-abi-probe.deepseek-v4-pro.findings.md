Completed-GMT: 2026-12-19 23:04:41 GMT
Completed-Local: 2026-12-20 06:04:41 +0700
Coding-Agent: qwen
Model: deepseek-v4-pro (reviewer subagent, cross-family vs GLM implementer)

# Task: P3 U0 capability-probe re-targeted to the batch-ABI shape — cross-family adversarial review

Implementer: GLM-5.4 | Branch: feat/p3-u0-abi-probe @ 1f60ea757 over base d8f8bdf8a (worktree /Users/sto/workspace/datomworld-p3-u0-probe), against docs/design/dao.nao.wgpu.md §6/§6.1 and docs/design/dao.postgraphics.v11.md ~427–440. Full diff read (batch.rs, decode.rs, execute.rs, lib.rs, kit, lifecycle, capability_matrix); implementer findings treated as untrusted; every claim cited against repository evidence.

## Verdict: READY

No P0/P1 defects. The model honors the §6.1 contract (copy-in, whole-batch-validate-before-effect, one-submit-per-batch, bounded caller-owned output with cap-0 measure, thread-local bounded diagnostics, panic containment, child-before-parent close, settle-before-`closed`), the cherry-pick is byte-identical to its source, and the law/merge checks are clean. Findings are P2/P3 fidelity and edge-case notes, none merge-blocking.

## Numbered defects

1. **P2 | native/jolt-wgpu/src/batch.rs:678-681, 825-826 | evidence | concrete fix**
   The `ready` fact and the `open` descriptor silently truncate `wgpu::Features` (128-bit, two u64 words) to two u32 low halves. `ready_fact` writes `(word0 as u32)` / `(word1 as u32)` (lines 679-681), and `open` zero-extends `u32at(&copy, 8/12)` into `bits.0` (lines 825-826), so a caller can neither request nor observe any feature in bits 32–63 of either word. The comment "every defined bit fits its low half" (line 678) is false — the branch's own lifecycle probe states "bit 62 is a real feature this adapter even has" (`probes/batch_abi_lifecycle.rs:119-120`). This weakens the "capability is data" contract (§9.6) that U2 will rely on: high-half native features are invisible in `ready`.
   Fix: widen both fields to two u64 words (reuse `pair_bytes` per word) in the `ready` payload and the descriptor, or — if two-u32 is intentional — replace the false "fits its low half" comment with an explicit "high-half native features are not modelled" note and confirm the media features remain covered by the separate `external` byte.

2. **P3 | native/jolt-wgpu/src/batch.rs:501-509, 246-253 (execute.rs) | evidence | concrete fix**
   Per-request `submitted` facts use the saturable `FactQueue::push`, while only `completed`/`lost` are reserved (non-saturable). Under fact-queue saturation the "one submission crosses once" evidence (the `submitted` facts the harness asserts in `expect_ok`) is droppable even though the completion watermark still advances. The dedicated saturation test (`abi_fact_queue_saturates…`) only proves `completed`+`lost` survive, never `submitted`.
   Fix: either reserve `submitted` facts for accepted queue work (push via `reserved`), or document in §6.1/README that `completed` is the authoritative acceptance watermark and `submitted` is best-effort.

3. **P3 | native/jolt-wgpu/src/batch.rs:953-962 | evidence | concrete fix**
   `close` uses `Arc::try_unwrap`; if any concurrent call holds a clone of the context `Arc`, it re-inserts the context and returns `INVALID_ARGUMENT` ("another call still holds the handle"). That is a "busy, retry" signal encoded as `INVALID_ARGUMENT`, distinct from `INVALID_CONTEXT` (already closed). It is not a UAF (no double-free is reachable), but it is a shape U2's serialized-per-context FFI will not reproduce, and it conflates two meanings in one status.
   Fix: keep it, but note in the model docs that the real FFI serializes per context (§6 "An opaque context scopes serialized calls"), making this path unreachable.

4. **P3 | native/jolt-wgpu/probes/batch_abi_capability_matrix.rs:3006 | evidence | concrete fix**
   Probe-honesty nit: `abi_pointer_length_and_status_classification` prints `"cases":13` but the body contains ~16 distinct status/classification assertions (null pointer, empty batch, over-length, unknown handle, cap-0 measure, two `poll_facts` out-param faults, three usage faults, zero-size capacity, broken WGSL, unknown resource, depth-upload refusal, release-then-use, re-put-after-release). The malformed-batch counter (23) and the 18 `P3U0_CHECK` markers are accurate; this one counter undercounts.
   Fix: recompute the `cases` constant (or drop the hand-counted field) so the emitted JSON matches the assertions.

## Verification of the specific review-focus questions

- **§6 fidelity (focus 1):** Confirmed in source. Copy-in before any decode (`batch.rs:883` `.to_vec()`), whole-batch decode+validate before any effect (`decode` returns owned `Vec<Command>`; `execute` plans a `Transaction`, only commits on success), exactly one `queue.submit` per accepted batch (`execute.rs:210`, guarded by `has_work`), cap-0 length-measure and short-buffer-consume-nothing (`last_error`/`poll_facts`, `FactQueue::drain`), thread-local `LAST_ERROR` (`thread_local!`, matching §6.1 "bounded thread-local last error"), panic containment via `guard`/`catch_unwind` returning `PANIC` (`batch.rs:291-308`). The only silent weakening is the feature-word truncation (finding 1).
- **Ownership/lifetime (focus 2):** No UAF/double-free shape found. `open` returns the handle through a caller-owned `u64`, `poll_facts` writes whole records at per-record offsets, `close` drops children (slots → pipelines → resources → queue → device) before the parent device and deposits `closed` only after `settle()` (`batch.rs:984-1006`).
- **Probe honesty (focus 3):** The 18 `P3U0_CHECK` markers (16 capability + 2 lifecycle), 23 malformed-batch cases, 13 status cases, short-output cases, capacity stall, and presentation-after-acceptance are all real `assert_eq!`/`assert!` calls; "no loss injected on hardware" is scoped in the findings §1/§8 and the README.
- **Cherry-pick (focus 4):** `git diff b107709dc 53f8792a0 -- native/jolt-wgpu/probes/w0a_capability_matrix.rs` is empty (identical blob); the only textual delta is the added `(cherry picked from commit …)` trailer. No divergent copy.
- **Law check (focus 5):** `git diff --name-only d8f8bdf8a..1f60ea757` shows zero paths outside `native/jolt-wgpu/`; no portable cljc/cljs/cljd changes. Exactly two commits over the base; `git merge-tree origin/master 1f60ea757` (exit 0, single tree hash `95dec5005…`) is conflict-free.
- **Pin evidence (focus 6):** Cargo.lock confirmed — `wgpu` facade 29.0.0, `wgpu-core`/`wgpu-hal`/`wgpu-types`/`naga` all 29.0.4 (Cargo.lock:912, 942, 1002, 1066, 426); `Cargo.toml:10` still `wgpu = "=29.0.0"`. The upstream issue refs (#9415/#9341/#9560/#9741) and the shiva `~/ci/p3-u0-pin294` experiment could not be independently re-verified from this host (findings themselves flag the crates.io re-read failed). Since the core/hal/naga are already at 29.0.4 and green, the facade-only bump is low-risk, but the specific claim that the 29.0.0→29.0.4 facade delta is only "Queue::as_raw + GLES XCB" rests on unverified changelog text.

## Merge recommendation

Merge is unblocked: the branch is a probe-only shape model (no C symbols, `test-readback`-gated), green on both backends, with a faithful cherry-pick and a clean merge-tree against current master. Before U2 implements the real FFI, widen the `ready`/`open` feature words to u64 (finding 1) and fix the false "fits its low half" comment so the capability data U2 reads is not silently truncated. The pin recommendation is reasonable but have U2 re-confirm the facade delta on crates.io before flipping `wgpu` to `=29.0.4`, since that leg of the evidence was not independently verifiable.

U2 may proceed using the six design inputs in §9 of the findings as design guidance — with one caveat: input 6 ("Capability is data … arrives in `ready`") is only sound once finding 1 is addressed, because the current `ready` feature words drop the high halves of both 64-bit feature words.
