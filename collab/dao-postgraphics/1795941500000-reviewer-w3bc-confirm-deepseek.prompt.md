Created-GMT: 2026-11-29 12:20:00 GMT
Created-Local: 2026-11-29 19:20:00 +07
Coding-Agent: deepseek
Session-ID: 7434ed2a-38ce-45b7-ae5d-668903c97915
# Task: adversarial review — W3-b/c slice (worktree /Users/sto/workspace/datomworld-pt-w3bc, committed dc5570be)

Role: Review (adversarial). Authors: W3-b/c codex gpt-6.1-sol (jupiter + darkstar takeover);
W3-a also codex. Independent family: you (deepseek).

Review commit dc5570be (diff vs 57e5a400 — 21+ files: W3-a foundations + W3-b/c integration).
Spec: docs/design/dao.postgraphics.w3.md (r5) + docs/design/dao.postgraphics.wgpu.md §5/§6/§7.

Checklist (cite file:line):
1. Blinn-Phong-free but §4-faithful: WGSL transport via Jolt-boundary shader-for-cfg (16B cfg
   preserved, §4.2 option b), no wire churn.
2. Packed12F vertex layout in context.rs matches §6 (48-byte, locations 0-3) and the
   empty-buffers init is fixed.
3. Path tessellation per §2.3-4 (0.25px flattening, snap-first 2^-16, K=8/K=4 corners,
   trapezoid sub-pixel profile, boundary-clearance erosion safeguards) and §2.4 (union
   tessellation, bevel/butt bytecode).
4. Font atlas per §3.1-3.3 (96-glyph supersampled RLE, scalar advances via
   dao.host.text/code-points, alignment per v3, slot-95 tofu).
5. Lowering: font/measure-text-advance replaces count*0.6; :draw/path validation per §2.1.
6. Renderer: 2D dispatch + atlas/white-texture caching + static-2D buffer memoization per
   §7.1; mock group-1 enforcement; raster render-2d! oracle per §4.4-2.
7. Readiness: the dc5570be bootstrap fix (native publishes :wgpu/ready after surface config +
   capabilities; demo processes before encode) is spec-consistent with r4 §7.1 readiness
   ordering; the readiness guard retained.
8. Gates re-run: JVM w3-integration/w3-oracle/path/font suites; native build/test; probe.
9. No forbidden-path edits; 22 exports fixed; corpus 274/274.

Verdict: APPROVE (commit+merge to master) or REQUEST-CHANGES. Do not edit files.
Begin with Completed-GMT/Completed-Local stamps.
