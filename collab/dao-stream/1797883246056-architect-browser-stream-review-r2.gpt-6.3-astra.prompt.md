# Re-Review & Commissioning Sign-Off — `dao.stream.browser.md` (r2)

**Role:** Lead System Architect, Stream Engineer & Frontend/Graphics Engineer  
**Reviewer Model:** `gpt-6.3-astra` (resuming thread `01a29a27-c25c-71a1-a39b-8cfd38cf8fe3`)  
**Mode:** Read-only verification — do **not** modify repository files.

## Updated Target

- **File:** `docs/design/dao.stream.browser.md` (r2)
- **Length:** 439 lines
- **SHA-256:** `ca69facc7f8850eba50a1158e240a358a0fc52543a42ec96414510b50598dcec`
- **Prior findings:** `collab/dao-stream/1797882558866-architect-browser-stream-review.gpt-6.3-astra.findings.md` (`B1-1` through `B1-15`)

## Summary of r2 Reconciliation

1. **B1-1 (G9 seam):** Replaced parallel `:surface-id` registry and draw opcode with a Browser-to-G9 interpreter mapping to `:foreign/id`, `:attachment/gen`, `:foreign-surface/{frame-ready,cursor,ime-rect,gesture-yield,capabilities,unsupported,closed}`, `:draw/image` (`[:external :foreign/id]`), `:draw3d/mesh` (`[:external :foreign/id]`), and `:wgpu/import-external-texture`.
2. **B1-2 (`open!` protocol):** Aligned with `dao.nao.wgpu.device/open-gpu!` — synchronous validation, deterministic `:any` backend resolution, pre-startup cursor minting, owned vs. caller-supplied stream tracking, failure rollback closing only owned resources, synchronous DaoStream outcome return, and async `:browser/ready` / `:browser/acquisition-failed` / `:browser/closed` facts.
3. **B1-3 (Envelope & concurrency):** Froze versioned envelope (`:dao.stream.browser/v 1`, `:dao.stream.browser/op` / `:ev`), mandatory unique `[principal-id local-seq]` `:browser/req-id`, separate `:nav/id`, `:doc/gen`, `:net/id`, `:dialog/id`, `:rule/id`, terminal dispositions for every command, and human-takeover/supersession arbitration.
4. **B1-4 (SDL3 fast path):** Removed direct SDL3 bypass from the commissionable design and stated strict equivalence prerequisites for any future optimization.
5. **B1-5 (Retention domains):** Split output into `:control`, `:frames`, and `:signals` alongside `:in`, with pre-deposit coalescing + bounded `:frames` eviction + `:dao.stream/gap` keyframe resync, protecting `:control` from frame traffic.
6. **B1-6 (GPU custody):** Aligned `:gpu-texture` with `dao.nao.wgpu.boundary` provider leases (callback-safe retain/copy, scoped non-reusable leases, producer/consumer fences, `:return-lease`, `:acceptance-unknown` pinning, local-only transport enforcement, per-platform Phase 3A proof).
7. **B1-7 (Pixel descriptor):** Froze canonical `:rgba8-unorm` / `:srgb` / `:straight` / `:top-left` CPU descriptor, owned bytes before callback return, physical-pixel dirty rects, `:frame/base-seq` delta validation, and keyframe resync.
8. **B1-8, B1-9, B1-10 (Security & trust boundaries):** Separated ShiBi `gate`/`verify` (fail-closed on `none`/`ended`), `dao.lease` tenure (re-checked at discharge), and GPU provider leases; separated `:engine/capabilities` from `:session/grants`; added full browser-initiated effect enforcement matrix, opaque `:profile/handle`/`:host-file/ref` handles, engine-attested `:browser/message` provenance, `:target-origin`/`:target-doc-gen` on `post-message`, document-scoped refs, cancellable `:browser/eval`, and `:input/synthetic?` isolation.
9. **B1-11, B1-12, B1-13 (Input, popups/dialogs, lifecycle):** Bound input to `SDL3 → runtime-input → dao.gui.event → G9 → :in` (noting missing SDL3 wheel/text/IME decoders as a Phase 2 prerequisite), negotiated single realization (`:engine-popup` vs `:host-dialog` vs `:unsupported`), separated 5 outcome/event classes, and specified the session state machine and 8-point generation-fenced crash recovery contract.
10. **B1-14, B1-15 (Replay & gates):** Defined Protocol/Visual/Input replay profiles with redaction rules, labeled all concrete backends `Proposed`, split Phase 3 into 3A and 3B, and added falsifiable commissioning gates for Phases 0, 1, 2, 3A, and 3B.

## Requested Verification

1. Disposition table for all 15 findings (`B1-1` through `B1-15`: `Resolved` / `Partial` / `Open`) with exact `docs/design/dao.stream.browser.md` line citations.
2. Any remaining blockers or new regressions introduced in r2, cross-checked against live repo sources.
3. Per-phase commissioning decision (`Phase 0`, `Phase 1`, `Phase 2`, `Phase 3A`, `Phase 3B`: `Approved` / `Withheld`).
4. Verification block confirming exact line count, SHA-256, and zero repository modifications.
