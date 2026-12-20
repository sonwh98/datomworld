Completed-GMT: 2026-12-20 01:29:26 GMT
Completed-Local: 2026-12-20 08:29:26 +07 (+0700)
Coding-Agent: qwen
Model: deepseek-v4-pro (reviewer subagent, cross-family vs codex-GLM implementers)

# Adversarial Review — P3 U5 replay + cross-host parity (feat/p3-u5-replay-parity @ 4a93f73d2)

## Verdict: READY (0×P0, 0×P1, 0×P2, 4×P3 — all non-blocking)

## Law-check statement
THE LAW holds. git diff 2a2c4ccaa --stat -- src/cljc src/jolt native is empty (verified). Changed files are dev/harness/handler code only (bb.edn, demo/p2_server.mjs replay server, web.cljs evidence-only adapter keys, p2_browser.cljs/p3_jolt.clj/p3_replay.clj harnesses, tools/p3-replay.py). One portable program text per workload emitted once (p3_replay.clj), consumed unchanged by all four handlers; portable core, Jolt sources, and Rust crate untouched. p2_stencil.clj byte-exact vs master. No per-host workload or executor variant exists.

## Metric math — verified against amendment 1797705172000
d(p)=max(|ΔR|,|ΔG|,|ΔB|) in 1/255 units, nearest-rank p95/p99, per-pixel outlier fraction (>2/255), non-overlapping 32×32 tiles with edge clipping — all implemented exactly per §4.2 (tools/p3-replay.py:175-208). Tier table pinned in manifest: tight [1 2 2 0.5 4], loose [2 4 8 2 8], outlier-delta 2, tile 32. Metrics re-derived independently from capture JSON; numbers match the findings table digit-for-digit (A metal↔CPU masked 1411/2/0.053154/1/1/0.075; A metal↔vulkan full max 1/mean 0.03877/p99 1/tile 0.138672; B and C all-zero). Selftest passes, pinned to manifest (verified exit 0). verdict.json: gate CLOSES, 28 rows, 0 failures, exactly 21 matrix + 7 jolt.

## Verdict-table honesty (spot-checked)
- A "1411 px deterministic samples": subset = :oracle-mask in p2_fox.clj:254-291 (barycentric edge weight >0.018 strictly interior + UV texel-edge distance >0.025 away from floor ties); mask count exactly 1411; emitter refuses <500 samples (p2_fox.clj:340-341). Honest: an ADDITIONAL strict check layered on top of the full-frame tier judgment (tier rows use unmasked 10240 px) — nothing hidden.
- B all-zero: genuine, not trivial — nested stencil clips + outlined curved text (p2_stencil.clj:114-128, three real stencil ops replace→increment-clamp→equal-keep); exactness follows from integer-quantized coverage (textureLoad atlas .a >= 0.5, no AA/MSAA). Strict-probe-shaped content per the amendment.
- C all-zero: real NV12→RGB, 15 unique colors, strict affine chain with binary64 plane-oracle verified at emit (p3_replay.clj:111-119, measured delta 0).

## WIP dispositions (verified)
- p2_browser.cljs rewrite law-clean: replay-batch! decodes fetched bytes with portable flat/decode, dispatches through the portable terminal (128-140); workload list from manifest; refuses digest mismatch with the emitter (119-125).
- p2_stencil.clj revert byte-exact vs master.
- web.cljs adapter additions evidence-only: no src/cljc/src/cljs/test consumer reads :fallback?/:description/:device (grep-verified).

## Open adjudications (honestly presented, not ruled)
- C-scope (brief's U3 plane conversion vs V:525 composed YUV+3D+UI): flagged plainly (findings 297-301), left to the Architect.
- Tier lettering (brief A=skinned=tight vs ruling A=stencil=tight): both mappings printed; no cell depends on the lettering.

## Scope honesty (verified)
Node full lane not claimed (stopped at 79 green); no D3D12/WARP in this matrix (U4 owns it); mock host not replayed from emitted bytes.

## Numbered defects (all P3, non-blocking)
P3-1 | p3_replay.clj:40 + p3-replay.py:216-221 — tight tier [1 2 2 0.5 4] adds a p95≤2 bound the amendment leaves blank for workload A; mathematically implied (p95 ≤ p99), no verdict changes. Fix: make p95 optional when null, or one-line comment recording the redundant guard.
P3-2 | p3-replay.py:232-234 — chrome same-hardware check asserts vendor apple + non-fallback but never architecture == "metal-3"; findings prose overstates. Fix: add the assertion or reword.
P3-3 | p3-replay.py:392-397 — selftest substitutes a one-pixel shift for the amendment's prescribed "+3/255 gamma shift → mean/p99 fails" falsifier. Fix: add a uniform-delta case failing on mean/p99.
P3-4 | p3-replay.py:229-245 (informational) — capture rows carry no host identity; same-machine assumption rests on operator workflow. Fix (optional): host fingerprint in lane capture, or document.

## Merge recommendation
1. Supported as scoped: the "§9.5 gate CLOSES" claim is supported BY THE EVIDENCE AS SCOPED — 21-cell matrix (+7 Jolt rows) passes with real, independently-reproducible numbers on the exact tier table of ruling 1797705172000, one portable program per workload.
2. Merge appropriate now: the four P3s are non-blocking fidelity/cosmetic items; none changes a verdict or violates the law.
3. Architect-owned before full sign-off: the C-scope narrowing and tier lettering are the two open adjudications; neither changes this unit's verdicts, but the Architect's ruling must land before P3 sign-off is declared closed.
