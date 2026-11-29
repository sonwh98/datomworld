Created-GMT: 2026-11-29 09:58:00 GMT
Created-Local: 2026-11-29 16:58:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W3 implementation — path tessellation + glyph-atlas text per the r5 design

Role: Clojure + Rust engineer

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 16:58 +07 | Status: active | Rationale: authored the native crate + W4-mac; jupiter pool

## Working directory

Jupiter scratch clone ~/ci/datomworld, branch w3-impl (based on origin/master 57e5a400, which
includes the W3 design doc). Use "bash -lc" for clojure/bb runs (mise PATH). Do NOT push;
commit on the branch when done and report the sha (the orchestrator fetches branches back).

## Spec

docs/design/dao.postgraphics.w3.md (r5, 714 lines — the review-converged design; read fully
before coding; its §6 slice plan W3-a..W3-e is your roadmap, its §7 ledger items are known).

## Scope phases (implement in order; STOP + report at each phase boundary)

- **W3-a — pure CLJC foundations**: src/cljc/dao/postgraphics/path.cljc (flattening 0.25px,
  sweep-line non-zero winding triangulation with snap-first coalescing at 2^-16, stroke
  expansion bevel/butt per the design §2.4 incl. trapezoid sub-pixel profile + Case 2a/2b
  thin-region handling, 1-px analytical-AA fringe per §2.3-4 incl. the corner construction),
  src/cljc/dao/postgraphics/font.cljc (embedded 96-glyph atlas per §3.1 — generation method
  per §3.1's RLE spec, glyph-advance-texels, measure-text-advance via dao.host.text/code-points,
  alignment layout), src/cljc/dao/postgraphics/wgsl.cljc (FILL_2D + IMAGE_2D shader sources).
  Tests: test/dao/postgraphics/path_test.cljc, font_test.cljc (G1-level fixtures from §6:
  flattening tolerance, winding, joins/caps, T45 corner fixture at unit level, surrogate
  fixture via dao.host.text/units->string, alignment per v3).
- **W3-b — encoder/renderer integration**: binary.cljc amendments per §4 (if any cfg/opcode
  additions), wgpu_renderer.cljc 2D dispatch + atlas/white-texture caching per §1.1 table,
  mock_wgpu.cljc group-1 binding enforcement, raster.cljc render-2d! CPU oracle per §4.4-2,
  lowering.cljc advance replacement (font/measure-text-advance retiring count*0.6 per
  §1.1). Tests: G2 bytecode-level + G2b engine-level, G3 CPU-oracle fixtures (T45, fringe
  tolerances §5.3), encode-determinism.
- **W3-c — native + Jolt lane**: context.rs vertex-buffer layout for Packed12F (fix the
  empty-buffers init), shader-for-cfg in wgpu.jolt execute-effect! per §4.2 option (b),
  bb test:jolt-postgraphics lane (J2 manifest extension per §6-W3-a) + demo extension:
  earth_moon_mac demo gains a text+path overlay frame (title text + a stroked path), live
  window gate.
- Validation.cljc :draw/path segment validation per §2.1 (additive).

## Gates

- JVM: all new + existing postgraphics suites green (exact counts per namespace).
- bb test:jolt-postgraphics green (the new Jolt lane).
- cargo build/test + bb build/probe green (corpus 274/274, exports 22).
- bb demo:earth-moon-mac --frames 300 --auto-close exit 0 WITH the text+path overlay visible
  in the readback assertions (title pixel-sample assertion) — paste the summary line.
- Report per-phase: files, counts, decisions with design-section citations, STOP items.
- Do NOT touch: deps.edn (STOP if needed), docs/ (the design is frozen — ledger deviations
  in the report), the cljs/cljd demos, earth_moon scene files.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
