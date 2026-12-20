Created-GMT: 2026-12-19 21:10:00 GMT
Created-Local: 2026-12-20 04:10:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (glm CLI)

# Task: P3 mandated follow-up — piecewise sRGB rebuild + shadow-reference fix + colour-facts ratification (Architect-mandated, due before P3 sign-off)

Role: Graphics Engineer (shader precision)
Implementers:
- Model: GLM-5.4 | Status: active | Rationale: architect-mandated round; glm Individual Plan lane; codex resets ~11:06 if needed

## Context
The Architect ACCEPTED the §9.5 gate as-measured (ruling: collab/dao-postgraphics/1797719800000-architect-u5-gate-acceptance.qwen4-max.findings.md) and MANDATED this round before P3 sign-off and before U7 retirement. Three mandated items:

## (a) Piecewise sRGB rebuild — every in-scope call site
Replace WGSL `pow` sRGB transfer with the exact piecewise IEC 61966-2-1 curve: exact low branch
(12.92·v / 12.92-linear below the 0.0031308/0.04045 thresholds — the existing `select` structure
already has these) + bounded-error POLYNOMIAL hi branch (≤ 2^-17 absolute error vs the exact
1.055·v^(1/2.4) − 0.055 / inverse), coefficients chosen and ERROR-VERIFIED by you in binary64.
NEVER WGSL pow. Call sites (architect list A:90-95):
- src/dev/dao/postgraphics/p2_stage.clj:62,86 (transfer-program + linear-plane-program, both directions)
- src/dev/dao/postgraphics/p2_fox.clj:114 (encode; the Fresnel pow at :104 is EXEMPT — physical math, not transfer)
- src/cljc/yang/postgraphics/wgpu/source.cljc:27,34 (shared portable source)
- src/cljc/yang/postgraphics/wgpu/ui.cljc:80,83 (shared portable UI)
MUST include a bound proof: a binary64 (or arbitrary-precision) check that the chosen
polynomial's max absolute error on [threshold, 1.0] ≤ 2^-17, committed as a test or a checked
computation artifact. Degree is your choice; document the coefficients' provenance.

## (b) Shadow-reference light-space fix + depth-probes re-run
src/dev/dao/postgraphics/p3_depth_probes.clj:399 — destructure the light-space z from
ground-light (191-199 already returns it) and compare (- lz bias stored), matching the WGSL
(:260). Re-run the depth-probes batch and confirm max 0 stands.

## (c) Colour-facts ratification in the same re-pin commit
Regenerate test/fixtures/postgraphics/v11/p3/video/media/colour-facts.edn via
tools/p3-fixtures/prepare.clj with :tolerances ratified (:sdr-encoded-max-delta 2 + §9 tier
fields; :proposed true removed). Nothing reads :tolerances at runtime — this is contract
hygiene riding the mandatory re-pin.

## Regeneration (MANDATORY — program text changes invalidate the blake3 linchpin)
1. Re-verify/re-pin the CPU goldens (they are already piecewise-exact binary64 — verify your
   new program matches them; where the golden used Math/pow as the exact expression it stays).
2. Re-emit and re-replay workloads B and C on all FOUR lanes (darkstar Metal ctypes, darkstar
   Chrome web, shiva Vulkan via ssh shiva.stigmergy.systems PATH="$HOME/.cargo/bin:$PATH",
   darkstar Jolt) using the U5 harness (tools/p3-replay.py, manifest format 2, canonical V:525
   tier mapping). Workload A (stencil) has no sRGB transfer — grep-verified — but re-emit it
   too if its program text changed at all.
3. Re-close P2's Chrome leg on the conforming program (bb demo:p2-chrome --headless /
   demo:p2-headless evidence).
4. colour-facts regeneration per (c).

## Worktree + branch
PRE-CREATED: /Users/sto/workspace/datomworld-p3-piecewise, branch feat/p3-srgb-piecewise off
origin/master 89ace373c. NO master ops.

## Verify
- Polynomial bound proof (≤ 2^-17) committed
- Four-lane re-replay verdict: B and C cells PASS their tiers vs the re-pinned goldens
- Depth probes max 0 after the light-space fix
- Focused JVM/CLJS suites for touched namespaces (source.cljc/ui.cljc are SHARED — the law
  applies: no per-host branches; the change is portable)
- kondo/rustfmt clean

## Deliver
Commit feat(p3): piecewise sRGB transfer, light-space shadow ref, colour-facts ratification;
push; findings -> collab/dao-postgraphics/1797720100000-engineer-p3-piecewise-srgb.glm-5.4.findings.md
(header Completed-GMT/Completed-Local/Coding-Agent: glm/Model: GLM-5.4; include the polynomial
coefficients + measured bound, the four-lane verdict table, the depth-probe re-run, and the
colour-facts diff).
