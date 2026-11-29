Created-GMT: 2026-11-29 11:37:00 GMT
Created-Local: 2026-11-29 18:37:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W3-b/c — encoder/renderer integration + native vertex layout + Jolt lane + demo overlay

Role: Clojure + Rust engineer (W3 continuation; phase W3-a is merged upstream — your branch
includes it)

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 18:37 +07 | Status: active | Rationale: authored W3-a (by its bundle) + the native crate; continuation by-state

## Working directory

Jupiter scratch clone ~/ci/datomworld, branch w3-bc (origin/master c3225b9d — includes the
merged W3-a: src/cljc/dao/postgraphics/{path,font,wgsl}.cljc + tests, tools/gen_monospace_atlas.clj).
Your W3-a commit is e5b103af (upstream history contains it via the merge).

## Spec

docs/design/dao.postgraphics.w3.md (r5, 714 lines, review-converged) — §4 (WGSL transport
option (b): wgpu.jolt decodes cfg, shader-for-cfg, execute-effect!), §1.1 namespace table
(amendments), §6 slice plan W3-b/W3-c gate rows. Read the sections before coding.

## Scope

**W3-b — encoder/renderer integration (CLJC):**
- binary.cljc: any cfg/opcode amendments per the design §4 (exact byte layouts).
- wgpu_renderer.cljc: dispatch ALL v1 2D draw kinds + :draw/text per §1.1 (currently
  fill-rect-only at wgpu_renderer.cljc:77-106); lazy per-epoch font-atlas texture/view/sampler
  + 1x1 white placeholder; memoized static 2D vertex buffers (no re-upload across frames,
  device-loss re-mint per §7.1).
- lowering.cljc: replace count*0.6 with font/measure-text-advance (:693) + :draw/path segment
  validation per §2.1 (validation.cljc if that's where 2D validation lives — check).
- mock_wgpu.cljc: enforce @group(1) texture binding presence on pipeline kind 1 draws.
- raster.cljc: render-2d! CPU oracle per §4.4-2 (software triangle + texture-sample sink over
  Packed12F).
- Tests: G2 bytecode-level + G2b engine-level, G3 CPU-oracle fixtures (T45 corner <=12/255,
  fringe tolerances, 45-degree apex per §6), encode determinism, text alignment per v3.

**W3-c — native + Jolt lane + demo:**
- native/jolt-wgpu/src/context.rs: vertex-buffer layout for Packed12F (the empty-buffers init
  at :558 must bind the real layout when the shader declares locations 0..3); MESH_LIT-free —
  W3-c needs FILL_2D/IMAGE_2D vertex input only.
- src/jolt/dao/postgraphics/wgpu.jolt: execute-effect! / shader-for-cfg per §4.2 option (b)
  (16-byte cfg unchanged; the Jolt side maps cfg kind -> shader from dao.postgraphics.wgsl /
  embedded sources).
- bb.edn + src/dev/jolt_j2_lane.clj: bb test:jolt-postgraphics lane (J2 manifest extension
  per §6-W3-a) — the gated suites run JVM + Jolt.
- demo/postgraphics_mac.jolt: title-text + stroked-path overlay frame via the same
  scene->lower->encode->submit path; readback asserts a title glyph pixel-sample.

## Gates (exact counts in the report)

1. JVM: all postgraphics suites + new W3-b tests green (expect the full family:
   path/font/wgsl/lowering/ordered-segments/terminal/async/renderer/packing/raster/math +
   new integration tests).
2. bb test:jolt-postgraphics green (the suites under Jolt).
3. Native: cargo build --release --locked && cargo test --locked && bb build:jolt-wgpu &&
   bb probe:jolt-wgpu green (corpus 274/274, exports 22).
4. Demo: bb demo:postgraphics-mac --frames 120 --auto-close exit 0 WITH the overlay (paste
   the summary + overlay assertion line).

## Constraints

- The design doc is frozen — deviations go in the report's ledger section (with §-citations),
  not silent edits. r4 §9 W3-scope wording: leave to the orchestrator (already ledgered).
- No new C symbols (18 + 4 runtime fixed). No deps.edn changes (STOP if needed).
- Do NOT touch: src/cljc/datomworld/demo/voxel_input.cljc, the input-gui files (demo/
  postgraphics_input.*), docs/, the cljs/cljd demos.
- Commit on the branch when done (the sandbox .git may be read-only — if so, leave the
  working tree + write the FULL diff to /tmp/w3-bc.patch and report).

FOREGROUND only, explicit timeouts. Report per-phase: files, exact counts, decisions with
§-citations, STOP items.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
