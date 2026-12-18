Created-GMT: 2026-12-17 19:49:49 GMT
Created-Local: 2026-12-18 02:49:49 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (ZCode CreateSession, deepseek-v4-pro)
# Task: P3 offline fixtures r2 — complete by state (glm quota failure)
Role: QA & Verification Engineer (fixture engineering)
Implementers:
- Status-Event: 2026-12-18 02:49 +07 | Model: glm-5.4 | Status: failed | Rationale: weekly quota 429 mid-run (resets 2026-12-19 23:46:03); 42 partial files on disk preserved; no findings file
- Model: deepseek-v4-pro | Assigned: 2026-12-18 02:49 +07 | Status: active | Rationale: ZCode channel per this seat's delegation policy; codex reserved for DaoStar demo landing; resume-by-state, NOT silent restart

## Original task (unchanged)
Read `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797386400000-engineer-p3-fixtures.prompt.md` (the governing brief — deliverables 1–4, rules, non-goals). Its constraints stand: data-only, no commits/pushes, no dao.gltf/dao.video namespaces, no src/test/bb.edn/subsystems.edn edits, <5 MB total, JVM-only runs.

## Worktree (ALL writes here)
`/Users/sto/workspace/datomworld-pg-v11-p3-fixtures/` — the partial round already banked work; AUDIT before creating anything:

**Already on disk (verify, don't duplicate):** `test/fixtures/postgraphics/v11/p3/gltf/` — asset (fox.gltf.edn, fox.bin, 6 textures), semantic (12 EDNs incl. world/prototype/rig/tracks), golden (joints/skin/pose), negative (misaligned-buffer pair, cycle-prototype), manifest.edn; `tools/p3-fixtures/` — prepare.clj + lib (binr/binw/build/build_video/common/fox/gltf/golden/semantic/verify/verify_gltf/video).

**Remaining deliverables:**
1. **Workload C video fixtures** (`test/fixtures/postgraphics/v11/p3/video/`): NV12 (R8+RG8) and P010 (R16Uint, 10-bit high bits, six low bits zero) plane files ≥3 frames each; EDN sample descriptors per §3.3 (`:extent :primaries :matrix :transfer :range :chroma-siting :alpha`); BT.709 + BT.2020/PQ + HLG variants; straight AND premultiplied alpha; matched external-import vs plane-path result files; the wrong-chroma-siting negative; `manifest.edn` (the lib/build_video.clj + video.clj suggest the prior round built tooling but never emitted/committed outputs — diagnose by running `tools/p3-fixtures/prepare.clj` if it wires them).
2. **Loader-free validator**: brief deliverable 4 requires `tools/p3-fixtures/validate.clj` loading EVERY fixture (both workloads) with plain byte reads + edn/read-string, hash reproduction, extent/element-count checks, summary table. `lib/verify*.clj` exist — wrap or finish to the exact required entry point; its output is acceptance evidence.
3. **Manifest completeness**: gltf/manifest.edn exists — verify video manifest per brief (canonical-bytes+BLAKE3 addresses, tool revision, SDR/HDR switch pair, negatives listed).
4. **Findings file** → `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797536989000-engineer-p3-fixtures-r2.deepseek-v4-pro.findings.md` (main checkout collab, absolute path), standard Completed header with the ACTUAL serving model; inventory table (path, purpose, size, digest), validation summary output verbatim, spec ambiguities (file:line), honest gaps.

## Rules
Run `prepare.clj`/`validate.clj` via the repo's JVM toolchain as needed; targeted runs only. Do not revert or rewrite the prior round's files except to fix demonstrated defects (record any such fix). If blocked twice on the same sub-step, write partial findings honestly and exit.
