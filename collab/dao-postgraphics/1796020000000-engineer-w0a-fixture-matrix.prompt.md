Created-GMT: 2026-12-01 03:20:00 GMT
Created-Local: 2026-12-01 10:20 +07
Coding-Agent: agy
Session-ID: pending (capture conversation_id)
# Task: W0a completion — the pre-freeze native capability fixture matrix

Role: Rust/wgpu engineer (GPU probes; macOS host with real Metal device)

## Working directory
Fresh worktree /Users/sto/workspace/datomworld-pt-w0a (detached at master; check
`git log --oneline -1`). Run builds via mise under `zsh -ic` (bb, clojure, cargo resolve).
Metal available — the probes run on the real GPU, no emulator needed.

## Spec
docs/design/dao.postgraphics.wgpu.md — W0a slice (§9, lines ~569-583): the falsifiable
probes under native/jolt-wgpu/probes/. Some W0a probes already exist (headless readback,
surface lifecycle/acquisition); this slice completes the MISSING matrix. Do not modify
existing passing probes.

## Scope — implement each missing probe as a cargo test (real GPU, falsifiable, each
printing a W0A_CHECK line like the existing probes):
1. **Disjoint-mip same-texture passes**: one texture, two passes in one submission
   sampling disjoint mip levels — renders and validates; overlapping sampled/writable
   ranges on the same texture reject with -7.
2. **Depth-texture sampling**: write a depth pattern in a depth pass, round-trip the
   values via depth sampling in a second pass; assert recovered values.
3. **Dynamic uniform offsets**: two draws in ONE submission sharing one bind group with
   dynamic offsets — each draw observes its own 192-byte snapshot (the queue.write_buffer
   hazard fixture: assert no cross-draw bleed).
4. **Storage-buffer light lists >8 lights**: N>8 lights in a storage buffer; rendered
   shading matches CPU-computed reference within tolerance.
5. **Non-sRGB UNORM blending**: half-white source over opaque black in a non-sRGB UNORM
   target reads 0.5 ± 1/255 (not the ~0.735 sRGB-decode artifact).
6. **HDR format matrix**: rgba16f/rgba32f render/blend/filter capabilities per the caps
   blob bits; missing FLOAT32_BLENDABLE yields -8, never silent substitution.
7. Gate/validate all through the existing probe conventions (corpus runner, exports
   allowlist unchanged — 18+4 symbols frozen; NO C-ABI changes: these probes are
   cargo-test-internal, they must not add exported symbols).

## Gates (exact outputs in the report)
1. `cargo build --release --locked` and `cargo test --locked` green INCLUDING the new
   probes (list test names + pass counts; paste each W0A_CHECK line).
2. `bb build:jolt-wgpu` && `bb probe:jolt-wgpu` green (corpus counts, exports 22).
3. The existing suites stay green (no regressions): full cargo test list.
4. A W0A_CHECK summary block listing every matrix item as covered/passed — this is the
   evidence the orchestrator will cite for the ABI freeze.
5. Any probe that CANNOT pass on Metal (e.g. format capability genuinely absent):
   report the falsifiable result with the exact -code/error — that is a PASS for the
   probe (it asserts the right refusal), not a lane failure. Do not weaken assertions
   to make them pass.

## Constraints
- FOREGROUND only, explicit timeouts, no backgrounding.
- Do NOT touch: src/cljc/, demo/, tools/earth-moon-app/, docs/, deps.edn, the frozen ABI.
- mise toolchains only. Commit on the worktree (report SHA); backup diff /tmp/w0a-matrix.patch. No push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
