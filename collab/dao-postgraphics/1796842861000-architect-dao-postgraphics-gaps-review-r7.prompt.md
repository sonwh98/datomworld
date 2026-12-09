Created-GMT: 2026-12-09 19:39:30 GMT
Created-Local: 2026-12-10 02:39:30 +07
Coding-Agent: codex
Session-ID: 01a25c33-36a3-7fe2-90a7-c6b2cb515f62

# Task: dao-postgraphics-gaps-review-r7

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-10 02:39:30 +07 | Status: active | Rationale: Resumed Lead System Architect thread for final sign-off verification of Revision 6 of docs/design/dao.postgraphics-gaps.md.

Re-review `docs/design/dao.postgraphics-gaps.md` (Revision 6) in read-only mode against all 4 remaining findings from your r6 review (3 HIGH, 1 LOW).

Verify specifically:
1. Same-context serialization including `submit` (HIGH): every same-context call capable of producing `kind = 2` (`attach`, `resize`, `detach`, and `submit`) runs under one per-context host dispatcher so `pre-drain -> control -> post-drain` is indivisible with respect to `submit`; Phase 1 verification covers submit-triggered `kind = 2` racing resize.
2. Explicit `:disposition` on submit errors & Section 2.3 consistency (HIGH): host emits `:disposition :rejected` vs `:disposition :acceptance-unknown` on `:wgpu/error`; Section 2.3 restricts revision rollback and pre-submit resource/atlas-reader release strictly to definite rejections (`:wgpu/unsupported` or `:wgpu/error` with `:disposition :rejected`), while `:disposition :acceptance-unknown` retains pins in `:in-flight-unfenced` through drain/teardown and marks written persistent targets `:revision-unknown` (remaining unreadable even after a successful drain).
3. Arrival-time atlas writer claim (HIGH): replaces `:write-pending?` with `:write-state` ∈ `{:idle :waiting-for-readers :write-in-flight}`, claiming `R -> R+1` and closing admission to new `R` readers atomically when the first valid patch arrives; competing patches for `R -> R+1` fail immediately with `:target-revision-mismatch` even during `:waiting-for-readers`, new readers suspend in `:awaiting-atlas-write`, unfenced readers trigger the request-keyed blocking drain, and exactly one write executes when readers reach 0.
4. Floor-quantized per-glyph halo width (LOW): floors `min(halo_w_px, max_halo_px_g)` to `0.01 px` (`q_g = floor(... * 100.0) / 100.0`) so it never exceeds padding, derives both axis expansions (`halo_tx_g`, `halo_ty_g`) and `Parameters.effects.w` from that exact same `q_g`, and tests a fixture immediately below a `0.01 px` boundary.

Do NOT edit any files. Produce the complete verification review in your final response without waiting for human input.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide:
1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`).
2. Any remaining or newly introduced findings in exact format: `severity | file:line | invariant/evidence | recommended correction` (or explicitly state `None` if all findings are resolved).
3. Brief confirmation summary.
