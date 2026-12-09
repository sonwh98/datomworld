Created-GMT: 2026-12-09 19:01:01 GMT
Created-Local: 2026-12-10 02:01:01 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: dao-postgraphics-gaps-review

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-10 02:02:14 +07 | Status: active | Rationale: Independent cross-family Lead System Architect review (GPT vs Gemini author) requested by owner via codex.

Perform a thorough, read-only architecture review of `docs/design/dao.postgraphics-gaps.md`.

Context:
- `docs/design/dao.postgraphics-gaps.md` is an implementation-ready specification for closing the remaining architectural and functional gaps in `dao.postgraphics` so it can drive demanding 2D/3D interactive graphics applications (such as slippy vector/raster maps) across Android, iOS, macOS, Windows, and Linux.
- The plan is deliberately scoped strictly to `dao.postgraphics` (runtime-agnostic and OS-agnostic), with all platform and host differences isolated behind the host boundary via algebraic effects (`dao.postgraphics.wgpu` / `:wgpu/*` effect handlers).

Read first:
- `docs/design/datom.world.md`
- `docs/design/dao.postgraphics-gaps.md`
- `src/cljc/dao/postgraphics/validation.cljc`
- `src/cljc/dao/postgraphics/binary.cljc`
- `src/cljc/dao/postgraphics/font.cljc`
- `src/cljc/dao/postgraphics/path.cljc`
- `src/cljc/dao/postgraphics/lowering.cljc`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
- `src/cljc/dao/postgraphics/wgsl.cljc`
- `src/cljc/dao/postgraphics/mock_wgpu.cljc`
- `src/jolt/dao/postgraphics/wgpu.jolt`
- `src/cljs/dao/postgraphics/web.cljs`
- `src/cljd/dao/postgraphics/flutter.cljd`
- `native/jolt-wgpu/src/lib.rs`
- `native/jolt-wgpu/src/context.rs`
- `native/jolt-wgpu/src/replay.rs`
- `native/jolt-wgpu/src/surface.rs`
- `native/jolt-wgpu/src/ui.wgsl`
- `native/jolt-wgpu/src/mesh.wgsl`
- Any relevant tests under `test/dao/postgraphics/`

Evaluate:
1. Foundational invariants (no hidden global state, no implicit control flow, no raw callbacks, no shared mutable state, no layer collapsing, no assumed graphs).
2. Ownership boundaries and host isolation via algebraic effects — verify that platform/runtime differences truly remain isolated behind `:wgpu/*` effects, and check whether any spec item leaks Jolt-specific, OS-specific, or renderer-internal state across boundaries.
3. Wire-protocol & binary ABI precision — verify every struct size, field offset, opcode byte (`0x15..0x1e`, opcode `10` instancing reuse, layout-2 poll), WGSL uniform/storage layout (`192B` `Parameters`, `48B` per-light `Lighting`), and C ABI signature against the actual files in `src/cljc/dao/postgraphics/binary.cljc`, `src/jolt/dao/postgraphics/wgpu.jolt`, `native/jolt-wgpu/src/*.rs`, and `*.wgsl`.
4. Explicit state, concurrency, linearization, and GPU resource lifecycle — check `:resource/id` logical keys, in-flight-fenced LRU eviction, deferred `:wgpu/destroy-resource`, sampler caching, and `:wgpu/write-texture-region` for races, use-after-free, or determinism bugs.
5. CLJ/CLJS/CLJD/Jolt portability — check whether the specified IR additions, pure lowering, and effect handlers are genuinely portable and unambiguous across all host adapters (`wgpu.jolt`, `web.cljs`, `flutter.cljd`, `mock_wgpu.cljc`).
6. Completeness and implementability — identify any remaining ambiguities, contradictions, missing edge cases, or unstated invariants that would force an implementer to guess.
7. Migration risk and verification criteria — check whether the 5 phases can land incrementally without breaking existing tests or renderers.

Distinguish architectural defects (blockers) from spec ambiguities, implementation details, or intentionally deferred work. Do NOT edit any files. Produce the complete review in your final response without waiting for human input.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide:
1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`) with a concise executive summary.
2. Findings table/list in exact format: `severity | file:line | invariant/evidence | recommended correction` (severities: `BLOCKER`, `HIGH`, `MEDIUM`, `LOW`, `NIT`).
3. Confirmed properties that passed review (with evidence).
