Created-GMT: 2026-12-10 15:35 GMT
Created-Local: 2026-12-10 22:35 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: `dao.postgraphics` v10 Phase 4 MINOR/NIT Remediation
Role: Graphics Engineer (V10 Phase 4 Fixer)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-10 22:35 +07 | Status: active | Rationale: owner directs codex use (54% quota, resets ~20h); cross-family vs glm-5.4 reviewer

## Context
Phase 4 (`1ae78403`, branch `feat/postgraphics-v10-phase4`, worktree `/Users/sto/workspace/wt-postgraphics-v10-p4`) received glm-5.4 Lead System Architect verdict **APPROVED WITH CONDITIONS** (findings: `collab/dao-postgraphics/1796915704000-architect-postgraphics-v10-phase4-review.glm-5.4.findings.md`). C1 (remote cljd) is being cleared separately. This round resolves the review's MINOR and NIT findings on the committed tree. NO new features.

## Constraints
- Work ONLY in `/Users/sto/workspace/wt-postgraphics-v10-p4` on `feat/postgraphics-v10-phase4`. Do NOT touch `master` or other worktrees. Do NOT stage or commit — leave edits uncommitted for orchestrator verification.
- Do NOT add `.jolt/cpcache/` files anywhere.
- Follow `docs/design/dao.postgraphics.v10.md` §5.1/§5.2; tri-host `.cljc` portability rules (`:cljd` first in reader conditionals, no `case` on sets); run `cljstyle fix` on files you edit.
- Keep changes minimal and behavior-preserving except where the finding requires refusal semantics.

## Findings to resolve
1. **MINOR perf** (`src/cljc/dao/postgraphics/lowering.cljc:565`): whole-atlas validation runs per `:draw/text` op per lowering pass (86 ms–1.57 s per frame at scale). Memoize validation per `[:atlas/id :atlas/generation]` (immutable snapshot ⇒ cacheable). Preserve all validation error semantics on first encounter.
2. **MINOR** (`src/cljc/dao/postgraphics/wgpu_renderer.cljc:1507`): layout-1 hosts route text through kind-1 image shader; a custom `:alpha` atlas with dark RGB renders black silently. Refuse non-embedded atlases on layout-1 hosts with explicit `:wgpu/unsupported` (and add a test).
3. **MINOR** (`src/cljs/dao/postgraphics/web/gpu/resources.cljs:428`): GPU-atlas text refusal happens mid-encoding instead of via the whole-frame predicate. Move/duplicate the check into `present-frame!` next to `frame-supported?` (and update `web/gpu_test.cljs`).
4. **MINOR** (`src/cljs/dao/postgraphics/web/canvas.cljs:333`): Canvas2D and Flutter draw text with system fonts, ignoring custom atlas glyphs silently. Document the restriction at both sites (canvas.cljs + flutter.cljd) with an explicit refusal OR a clear docstring/comment consistent with the codebase's honesty pattern; prefer explicit refusal if a compatible precedent exists, else document (state which you chose and why in the report).
5. **NIT** (`src/cljc/dao/postgraphics/font.cljc:623`): `layout-text-runs` stops at nil-resolved glyph; make it skip, symmetric with `path-glyph-placements`.
6. **NIT** (`src/cljc/dao/postgraphics/font.cljc:664`): literal floor quantization maps 0.29→0.28 etc. Add the half-step epsilon (or spec note) so quantized width ≤ requested and within 0.01 px; update `font_test.cljc` if behavior changes.
7. **NIT** (`src/cljc/dao/postgraphics/wgpu_renderer.cljc:1495`): `:font-atlas` cache key assigned to any texture map under default atlas identity ⇒ potential collision. Restrict that key to the embedded atlas bytes only.
8. **NIT (verification)**: extend `native/jolt-wgpu/probes/headless_readback.rs` phase-4 readback with a portable-encoded halo frame if reasonably scoped; if it would balloon, skip and say so explicitly in the report.

## Acceptance criteria
- `git diff --check` exit 0; `cljstyle check` on edited dirs exit 0; `clj -M:kondo --lint` no new errors.
- `bb test:sub:clj dao.postgraphics` 0 failures; `bb test:sub:cljs dao.postgraphics` 0 failures (orchestrator will also re-run Metal probe + Jolt).
- All 8 findings addressed or explicitly skipped with reason.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
1. Per-finding disposition (fixed / skipped+reason), file:line of each change.
2. Verification commands run with outcomes.
