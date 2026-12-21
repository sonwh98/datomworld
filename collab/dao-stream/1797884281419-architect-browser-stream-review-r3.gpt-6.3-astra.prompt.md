# Re-Review & Commissioning Sign-Off — `dao.stream.browser.md` (r3)

**Role:** Lead System Architect, Stream Engineer & Frontend/Graphics Engineer  
**Reviewer Model:** `gpt-6.3-astra` (resuming thread `01a29a27-c25c-71a1-a39b-8cfd38cf8fe3`)  
**Mode:** Read-only verification — do **not** modify repository files.

## Updated Target

- **File:** `docs/design/dao.stream.browser.md` (r3)
- **Length:** 463 lines
- **SHA-256:** `d50c2728981c3dfed5a586f91965a439ad19b5eff2c55c8bdc60e6122128367d`
- **Prior findings:** `collab/dao-stream/1797883246056-architect-browser-stream-review-r2.gpt-6.3-astra.findings.md` (`B2-1` through `B2-8`)

## Summary of r3 Reconciliation

1. **B2-1 (Executable bounded retention):** Replaced ringbuffer `:reject-when-full` assumptions with interpreter-managed command credits (`:max-outstanding`, `:per-principal-max`, `:max-input-window`) over a bounded ringbuffer for `:in`, and observer-side `:dao.stream/gap` invalidation + writer-side sink-failure detection for `:control`.
2. **B2-2 (Per-principal authority projections):** Separated owner-only `:session` lifecycle handle (`IDaoStreamClosable`) from non-closable per-principal writer projections (`mint-principal-writer!`) that invoke `dao.stream.middleware/apply-request` with trusted `principal-ctx` (stamping `:browser/principal`, validating `:browser/req-id` prefix, and stamping `:input/synthetic?` from `:kind`), plus principal-scoped result projections (`mint-principal-reader!`) and discharge-time ShiBi + `dao.lease` revalidation.
3. **B2-3 (Sound terminal settlement & orderly close):** Specified full orderly close protocol (during `opening`, `ready`, `recovering`, active `eval`, pending `dialog`) with O(1) authoritative `:browser/closed` (`:settled/generation`, `:settled/before-seq`) bulk invalidation, plus catastrophic `:control`/`:signals` failure handling where stream end/error without `:browser/closed` is authoritative terminal evidence loss.
4. **B2-4 (G9 ownership & wire mapping):** Confirmed the single named GUI lifecycle interpreter owns `:foreign/id` and `:attachment/gen` (Browser-to-G9 adapter adopts them from `:foreign-surface/attach`), added the normative Browser ↔ G9 translation table reconciling `:frame-seq`, `:seq`, `:req/id`, `:foreign-surface/gesture-yield`, `:browser/cursor`, `:browser/ime-caret`, `:foreign-surface/unsupported`, and `:foreign-surface/detach`.
5. **B2-5 (Pre-import GPU lease custody):** Added the pre-import + post-import custody state machine (`pending-adoption` cap, watermark eviction/supersession/abandonment retirement before GPU adoption) and single-acquisition token ownership.
6. **B2-6 (Unambiguous delta layout & visual incarnation):** Froze the single complete backing-image layout (`bytes-per-row * height`) with `:frame/dirty-rects` sub-region selection, and added `:viewport/gen` and `:output/gen` to the frame incarnation tuple so delayed pre-resize/mode-change frames are rejected.
7. **B2-7 (3-class command taxonomy & dedup/takeover):** Partitioned all commands into Class A (correlated), Class B (`:browser/input`), and Class C (`:browser/close` / `:session` `close!`), froze the bounded per-principal deduplication ledger (admission-time rejection of conflicting/stale req-ids), specified `:browser/request-keyframe` outcomes, and made `:human-preempts` deterministic with explicit `:browser/takeover {:takeover/action :release}`.
8. **B2-8 (Cross-stream replay ordering):** Added merged recording interpreter `:replay/pos` + causal references + deterministic tie-breaking, plus an in-memory preloaded authorized content map for offline hash-based visual replay.

## Requested Verification

1. Disposition table for all 8 r2 findings (`B2-1` through `B2-8`: `Resolved` / `Partial` / `Open`) with exact `docs/design/dao.stream.browser.md` line citations.
2. Any remaining blockers or regressions introduced in r3.
3. Per-phase commissioning decision (`Phase 0`, `Phase 1`, `Phase 2`, `Phase 3A`, `Phase 3B`: `Approved` / `Withheld`).
4. Verification block confirming exact line count, SHA-256, and zero repository modifications.
