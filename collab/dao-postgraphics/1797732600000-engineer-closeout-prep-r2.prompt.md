Created-GMT: 2026-12-22 01:05:00 GMT
Coding-Agent: codex
Session-ID: pending (fresh codex round — r2 of 1797730000000)

# Task: P3 close-out prep R2 — apply the reviewer's fixes to the U7 retirement manifest + LOC-audit tooling (still BUILD ONLY)

Role: Systems Engineer (same lane as round 1797730000000).
Worktree /Users/sto/workspace/datomworld-closeout-prep, branch feat/p3-closeout-prep (your r1 delivery, 197771aa0, is the tip).

## Read-first
- Review findings (authoritative): /Users/sto/workspace/datomworld/collab/dao-postgraphics/1797731200000-reviewer-p3-closeout-prep.gemini-4-neon-high.findings.md
- Your r1 findings: collab/dao-postgraphics/1797730000000-engineer-closeout-prep.gpt-6.2-sol.findings.md (in your worktree)

## Fix list (reviewer-prescribed)
1. **P1-1**: add the six surviving hard-break files to the manifest's rewrite class (batch_abi_capability_matrix.rs include_str! of mesh.wgsl; math.cljc, path.cljc, raster.cljc, constructed.cljc, dao/sdl3/events.cljc — each requires/loads a delete target).
2. **P1-2**: re-classify test/dao/postgraphics/math_test.cljc and packing_test.cljc — they test surviving dao.postgraphics namespaces and must NOT be test-delete; align with your own test-keep rationale on raster_test.cljc.
3. **P2-3**: list the unlisted Rust legacy-abi cfg sites (ffi.rs, events.rs, surface.rs, probes/headless_readback.rs) and any non-baseline test/demo callers of deleted namespaces.
4. **P2-1 (audit script)**: unify binary detection, read the manifest from the audited commit (not the working tree), add an ancestry check.
5. **P2-2 (audit script)**: KEEP verification requires original-path presence for all 15 test-migrate files.
6. **P3 nits**: correct the v30.0.1 macOS PR to #9819; note #9351 affects surviving execute.rs; GLSL simple_mesh.frag pow-site footnote (already owner-delete).

## Constraints
- STILL PREP ONLY: nothing deleted, no retirement executed. Manifest + script + findings updates only.
- Re-run the dry-run after the fixes; report the new dry-run numbers (file counts + LOC) and state the delta vs r1 (33 files / 13,474 LOC).

## Deliver
Commit(s) on feat/p3-closeout-prep; push; findings -> collab/dao-postgraphics/1797732600000-engineer-closeout-prep-r2.gpt-6.2-sol.findings.md (header + per-fix summary + new dry-run output). NO master ops.
