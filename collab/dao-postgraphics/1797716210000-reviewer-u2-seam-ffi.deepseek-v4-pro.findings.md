Completed-GMT: 2026-12-19 23:53:51 GMT
Completed-Local: 2026-12-20 06:53:51 +0700
Coding-Agent: qwen
Model: deepseek-v4-pro (reviewer subagent, cross-family vs GPT implementer)
(Session-ID: unavailable — subagent round; full report below verbatim)

# Task: P3 U2 native batch ABI + jolt effect-handler rewrite — cross-family adversarial review

Reviewed feat/p3-u2-seam-ffi @ ab1589ba6 against dao.nao.wgpu.md §6/§6.1, the crate README, U0 review dispositions, and the D2 shared-core consolidation rules. Read-only; every claim cited against repository evidence; implementer findings treated as untrusted and independently re-verified.

## Verdict: READY

No P0/P1/P2 blockers. The eight-function ABI, the u64 feature-word mandate, the loss/acceptance-unknown isolation, the legacy 22-export retirement, and the U1 reader swap all check out against the code. The shared-core divergence audit is clean: every hunk in the three named files moves web-local logic INTO the shared core (owner-law compliant). Findings are P3 documentation and semantic-nuance notes, none merge-blocking.

## Numbered defects

1. **P3 | native/jolt-wgpu/README.md:199-200, 202-228** — "Runtime exports" section stale/self-contradictory: line 3 correctly says 8 exports; lines 199-228 still list the 22 legacy symbols as production. exports.darwin holds exactly 8; jolt-wgpu-build.sh:88-94 correctly emits abi:8,total:12 / abi:22,total:26. Fix: production = 8 ABI + 4 RawWindowMetalLayer = 12; move the 22-symbol list to the Predecessor section.
2. **P3 | src/cljc/dao/nao/wgpu/batch_abi.cljc:106-109** — dead branch + conflation in status-evidence: `(= rc -7)` unreachable inside `(#{-2 -3 -9} rc)`; -2/-3 routed to :lost evidence though not loss (latent only — dispatch! gated on @handle and :ready). Fix: drop dead term; map -2/-3 to a non-loss terminal or document.
3. **P3 | src/cljc/dao/nao/wgpu/batch_abi.cljc:100-105** — -99 (contained panic, context stays usable per batch.rs:176-200) unconditionally emits :dao.nao.wgpu/lost → reducer forces full reopen; defensible for -8 (epoch permanently isolated) not for -99. No Jolt-level test exercises -99→lost. Fix: -99 → :dispatched + :acceptance-unknown (no :lost), or document loss-on-panic policy + add wgpu_batch_check.jolt panic case.
4. **P3 | batch_abi.cljc:1-243 (new file)** — native-only byte marshaling placed in shared src/cljc tree (never required by web). Law-clarity concern per "marshal-only host code stays in the handler"; status→evidence mapping inside it is legitimately shared. Fix (fast-follow): split byte codec into src/jolt/…/native_codec.jolt keeping status mapping in cljc, or add a one-line header justification.

## Shared-core divergence audit (mandatory focus #1) — CLEAN

Verified with git diff 205a6e5a9..ab1589ba6 -- src/cljc src/cljs; every hunk read. All hunks are law-compliant moves INTO shared core; no web behavior deleted rather than moved.
- wgpu.cljc: COMPLIANT — body moved verbatim to device.cljc, re-exports device/*; open-gpu! gains a constructors map (device.cljc:139-147) — the algebraic-effects host seam (Jolt injects {:wgpu-rs … :headless …} at wgpu.jolt:30-34; web 1-arity stays not-found for :webgpu).
- boundary.cljc: COMPLIANT — six new public fns (correlation, presentation-evidence, append-command!, destruction-evidence, teardown-evidence) + private ingress-command; dispatch-effect byte-identical refactor; NO existing event transition rule changed (cases 1314-1419 untouched).
- web.cljs: COMPLIANT — dropped local correlated/surface-evidence and duplicated append! ingress; delegated to the new shared boundary fns; verified field-for-field identical output; zero dangling command//word/ refs.
Equivalence checks: old web correlated ≡ boundary/correlation; surface-evidence ≡ presentation-evidence; old ingress ≡ append-command! + ingress-command (including @device→available? gate and :closed/:invalid-value/:full+retry branches). Claims "web dropped its local ingress and correlation code" and "shared reducer's existing transition rules and test sources are unchanged" both VERIFIED TRUE (only test/dao/nao/wgpu_batch_check.jolt added; no existing test modified).

## Other focus verifications

- ABI soundness: exactly 8 jolt_wgpu_* in exports.darwin and ffi.rs; copy-in precedes effects (batch.rs:882, 803-804, 1044); cap-0 measure consumes nothing (133-135; FactQueue::drain 463-486); one submit per batch (execute.rs:242); panic→-99 via guard (177-200) with 4096-B TLS diagnostic; busy-close -10 preserves handle (973-978), closed -2 (968-970), stale-submit -3 (570-573, asserted ffi_tests.rs:252).
- u64 mandate: ready_fact writes both full u64 words (602-604); open reads two u64 (812); unknown bits rejected (787-792); high-bit test full_feature_words_and_nonaliasing (ffi_tests.rs:342-413) rejects 1<<63, prefers native bit 62, compares ready to adapter.features() — ran on shiva per findings.
- Loss handling: injected loss isolates epoch (lose 1196-1208 latches once; submit LOST at 838-843); submit recorded before presentation (execute.rs:268-275 reserved before present 276-298; ffi_tests.rs:312 asserts submitted < presented); same submit call owns acquire→present; non-presenting stall retries identically (native.jolt:157, turn! re-dispatch); closing refuses stalled dispatch (228-230).
- 22-export audit: all 22 legacy symbols in legacy.rs behind legacy-abi; build.rs selects exports-legacy.darwin on CARGO_FEATURE_LEGACY_ABI; demos switch to --features legacy-abi; layout-2 = ["legacy-abi"]. Mapping table honest.
- Reader swap: production submit_batch uses flat::commands → jolt_wgpu_codec (ffi.rs:39, flat.rs:5); DWG0 reader test-readback-gated (batch.rs:822-825); no semantic validation in flat_codec.cljc (unchanged from U1).
- Test honesty: 7 distinct #[test] fns match "isolated 7"; 137-exec full harness + 37=37 NVRM/Xid internally consistent (not re-runnable from darwin host); Jolt 142/5,095 plausible and consistent with the only Jolt change (wgpu.jolt default library path → demo/ legacy-abi dylib preserving the 22-symbol ABI the postgraphics lane loads).

## Merge recommendation

Merge unblocked: shared-core divergence audit clean (all law-compliant moves, no coverage reduction), ABI/u64/loss/reader-swap contracts implemented exactly as specified, legacy ABI honestly retired behind legacy-abi. Fix the three batch_abi.cljc status-mapping nuances (findings 2-3) and the stale README section (finding 1) as fast-follows — none gate this merge. wgpu = "=29.0.0" pin stays as honestly reported; the =29.0.4 facade bump remains a fast-follow pending a re-readable crates.io changelog.
