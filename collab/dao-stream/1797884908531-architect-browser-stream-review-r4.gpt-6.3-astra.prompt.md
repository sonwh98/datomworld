# Verification Brief — `dao.stream.browser` r4 (Focused Amendment Re-review & Commissioning Sign-Off)

## Role & Constraints
You are continuing your independent cross-family architecture, stream, and graphics engineering review (`gpt-6.3-astra`, thread `01a29a27-c25c-71a1-a39b-8cfd38cf8fe3`) of `docs/design/dao.stream.browser.md`.

- **Read-only inspection:** Do not modify, create, delete, or stage any files in the repository. Do not run builds or tests.
- **Exact artifact verification:** Read `docs/design/dao.stream.browser.md` in full and verify:
  - Expected line count: `476`
  - Expected SHA-256: `8eedcdc95c2449fb7efaf30b42df5a9c9f8f81f9c0f237e7f1ecc8ebcd16925f`
- **Focused scope:** All r3-accepted architectural decisions are preserved. Verify whether all 7 remaining r3 findings (`B3-1` through `B3-7`) are cleanly resolved without introducing contradictions against `docs/design/dao.stream.md`, `docs/design/dao.postgraphics.v7.md`, `docs/design/dao.nao.wgpu.md`, `docs/design/dao.gui.v2.md`, `docs/design/dao.gui.event.v2.md`, `src/cljc/dao/stream/ringbuffer.cljc`, `src/cljc/dao/stream/middleware.cljc`, `src/cljc/dao/gui/event/foreign.cljc`, `src/cljc/dao/postgraphics/wgpu_renderer.cljc`, or `src/cljc/dao/nao/wgpu/boundary.cljc`.

## Summary of r4 Amendments Applied

1. **B3-1 (Duplicate admission):** Replaced `{:dao.stream/outcome :dao.stream/ok :duplicate? true}` with strict admission-time refusal (`{:dao.stream/outcome :dao.stream/refused :browser/reason :duplicate-req-id}`, nothing appended, no credit consumed) so every `:dao.stream/ok` corresponds 1-to-1 to one observable position on `:in`. Defined explicit 5-step admission precedence (`:stale-generation` → `:duplicate-req-id` inside window → `:conflicting-req-id` → `:stale-req-id` below high-water → new monotonic request).
2. **B3-2 (Catastrophic settlement on borrowed streams):** Made session-owned reader projections (`open!`'s owner `:control` projection plus `mint-principal-reader!` projections, always `:owned? true`) authoritative for termination. On catastrophic `:control`/`:signals` write failure, source `:dao.stream/gap`, or projection sink failure, the session fences admission and closes all session-owned projection writers while leaving borrowed destinations open—guaranteeing every owner and principal observer reaches `:dao.stream/end` deterministically rather than blocking forever in `:dao.stream/blocked`. Removed `:dao.stream/closed` from `next` outcomes.
3. **B3-3 (Byte-based ringbuffer eviction & atomic multi-principal admission):** Added `:max-command-bytes` and `:max-retained-command-bytes` to `:credits`, bounded `:in`'s retained-byte capacity, required a single session-wide atomic admission transition across all principals (validity → auth → dedup → count + encoded-byte credit reservation → `append!` → rollback on failure), and specified Class B input-window count + byte credit release on retirement (including rejected stale or policy-denied input).
4. **B3-4 (Gap recovery & sequence domains):** Replaced cursor-comparison gap recovery with conservative Phase 0 gap handling (invalidate all unresolved requests for that session generation on the affected observer as `:disposition-lost` without inspecting cursor internals or auto-retrying), removed `:browser/session-snapshot`, and removed `:settled/before-seq` in favor of generation-wide `:settled/generation`.
5. **B3-5 (G9 domain separation & public entry point):** Assigned the Browser-to-G9 interpreter its own monotonic outgoing G9 `:seq` with `{:source/stream :source/seq}` provenance; separated `:browser/req-id` (allocated from `:gui-shell`'s normal monotonic positive integer allocator with a bounded correlation map to G9 `:req/id`); routed external texture imports and `:foreign-surface/detach` through public `wgpu-renderer/handle-effect` (never private `external-effect`); and specified immediate `:foreign-surface/capabilities` emission when attaching to an already-ready session.
6. **B3-6 (Atomic GPU adoption vs. abandonment):** Defined a single authoritative atomic state transition (`pending -> adopting -> adopted` vs. `pending -> retired`), custody retention while `adopting`, definite-rejection retirement, `:dao.nao.wgpu/acceptance-unknown` pinning, atomic rejection of already-`retired` tokens without touching native resources, and watermark evidence independent of generic ringbuffer `:dao.stream/ok`.
7. **B3-7 (Unified merged replay):** Made the unified merged recorder (`:replay/pos`) the sole source of exact protocol replay in Phase 0, removed the undefined `causal-rank` fallback, and classified independently captured per-stream logs as diagnostic-only / `:replay/incomplete-order`.

## Required Output Structure

1. **Verdict:** `APPROVED FOR COMMISSIONING` (per phase) or `REVISE BEFORE COMMISSIONING` with exact remaining blockers.
2. **Disposition Table (`B3-1` through `B3-7`):** Resolved / Partial / Open with r4 line citations.
3. **Any Remaining Findings (if any):** Severity, phase impact, exact file/line evidence, concrete failure mode, minimal fix.
4. **Per-Phase Commissioning Sign-Off Table:** Phase 0, Phase 1, Phase 2, Phase 3A, Phase 3B.
5. **Verification Block:** Observed line count, SHA-256, and repository cleanliness confirmation.
