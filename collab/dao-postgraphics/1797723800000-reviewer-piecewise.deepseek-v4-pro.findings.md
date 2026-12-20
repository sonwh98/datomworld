Completed-GMT: 2026-12-20 10:29:49 GMT
Completed-Local: 2026-12-20 17:29:49 +07
Coding-Agent: qwen
Model: deepseek-v4-pro via qwen-alibaba-model-studio-intl/deepseek-v4-pro-0813$max (Alibaba plan — FIRST dispatch on the owner's deepseek routing directive; model-IO VERIFIED 45/45 calls on the Alibaba row)

# Adversarial review — P3 mandated piecewise-sRGB round (feat/p3-srgb-piecewise @ 0b030d633)

## Verdict: READY — no P0/P1; three P3 cosmetic items; merge as-is

## The math is real — independently re-derived and re-run
- tools/srgb_minimax.clj is a genuine Remez exchange in BigDecimal at 60 digits (Chebyshev seed, linear-system exchange, de la Vallée-Poussin certification, margins 2.3e-10/1.1e-9). Reviewer ran it: reproduces all 57+9 coefficients digit-for-digit. DERIVED, not asserted.
- The exact-integer proof (Clenshaw via exact T_k/U_k recurrences, certified integer roots, dyadic bisection ≤2^-37) ran: 4 tests/79 assertions/0 failures; encode max error 4.452e-6 = 0.5835 of 2^-17, decode 5.892e-7 = 0.0772.
- Independent binary64 evaluation over 12M sample points: encode 4.451984e-6, decode 5.892382e-7. Faithful f32 sweep reproduces claimed values digit-for-digit. Both beneath 7.6294e-6 with 0.42/0.90 of the bound to spare. Scan grid ≤1.6e-19 below exact thresholds — no coverage gap.

## Verified
- All seven mandated call sites converted; zero sRGB-exponent pow outside exempt Fresnel/specular terms. Two extra pow sites (frozen browser baseline wgsl.cljs:158,164,349; baked native {ui,mesh,mesh_unlit}.wgsl) genuinely out-of-scope: baseline exempt by amendment until retirement; baked .wgsl are deletion-class per v11 §9 — both disclosed, flagged for the pre-U7 ledger.
- Linchpin re-established on conforming bytes: NEW blake3 addresses (B f4db7efd…, C 15ce5e1e…) vs U5's; P2 Chrome/headless smoke evidence reports the SAME new addresses with probe deltas 0,0,0,1,2,1. Rust reader on the batches: srgb_encode_hi/srgb_decode_hi carried exactly as claimed, B's only pow is Fresnel, C zero pow.
- colour-facts.edn regenerated via prepare.clj — :hdr-parity-tiers matches the pinned v11 §9 HDR paragraph clause-for-clause; :sdr-encoded-max-delta 2 + :sdr-parity-tiers match §9 SDR; replay emitter reads its table from this file.
- Goldens byte-identical to U5's (oracles already piecewise-exact; programs changed, references unchanged).
- 44/44 re-replay PASS verified from verdict.json + captures (B metal↔CPU max 161 mean 0.026953; C metal↔CPU max 1; depth/nv12 max 0).
- Depth probe: light-space fix verified in code (shadowed? destructures light-z, compares (- light-z bias stored), mirrors WGSL); honest non-discriminating note recorded, rotated-surface probe → P4.
- Law check: source.cljc pure string emission, no host conditionals; per-host emission points splice the IDENTICAL shared transfer text — no forked math; no new host paths.

## Findings (all P3, cosmetic)
P3-1 | srgb_transfer_test.clj:412-421 Lipschitz docstring promises |c_k| form but sums signed mantissas — measured: claimed encode slope 13.62 vs true sampled max 22.05 (decode safe side). Capped by isolation stopping rule ≤~1.2e-11, seven orders below the margin — published bounds STAND. Fix: one-character abs or reword docstring.
P3-2 | source.cljc srgb_decode saturation to [0,1] (old linear_rgb extrapolated via pow): every covered caller feeds [0,1] by construction; re-pinned P1 corpus Chrome readback exact. Sound; record on the Architect ledger as affirmed (one line).
P3-3 | Merge-note: git diff origin/master..HEAD shows three collab prompts as Deleted (tree-comparison artifact of the branch predating master 3359ad99a); a TRUE merge preserves them — merge operator proceed with real merge, no squash-from-branch-tree.

## Merge recommendation
Merge as-is (every mandated condition verified — reviewer's own, not the implementer's). Two extra pow sites ride as flagged-open pre-U7 ledger items (browser baseline exemption-class; native baked .wgsl deletion-class — retirement audit re-verifies at deletion). Architect ledger affirmation (saturation reading + Lipschitz repair) = one line each; review-reconcile note P3-3 before sign-off.
