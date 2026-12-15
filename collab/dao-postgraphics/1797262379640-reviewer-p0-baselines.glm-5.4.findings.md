Created-GMT: 2026-12-14 15:32:59 GMT
Created-Local: 2026-12-14 22:32:59 +07
Coding-Agent: glm
Session-ID: a3d4f648-62d7-4008-849a-df1aeeb80ed1
# Task: p0-baselines-review
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-14 22:32:59 +07 | Status: active | Rationale: Cross-family adversarial review of Track B2 P0 baselines (authored by qwen4-max, W2 run by Orchestrator)

Completed-GMT: 2026-12-14 17:12 GMT
Completed-Local: 2026-12-15 00:12 Asia/Ho_Chi_Minh (+07)

**Verdict: NOT READY as a P0 record.** Freeze compliance passes and every reported number matches its log and reproduces from the raw samples. One P1 and six P2s need a report revision (r5) plus small driver/result fixes. No P0.

## Findings

- **P1 | `bench/postgraphics/p0_common.cljc:39-45`; `results/initial/sparse-cljs.log:1`; report `:11-15,21-22,80-83` |** CLJS verdicts hold only under an undisclosed spin-paced regime (`pace!` busy-spins the last 4 ms); an earlier sleep-only run (`results/initial/sparse-cljs.log`) falsified at p95 5.0882 ms due to core idle state. Disclose spin vs sleep, add a `:pacing` switch and take a sleep-only CLJS run per admission bench (or record both spin and sleep explicitly), record `:pacing` and `:measured-at`, and label `results/initial/` and `results/game-overlap/` as superseded.
- **P2-1 | `p0_game.cljc:115-127` (and `:8-12`); report `:26-29,134-135` |** `audit!` hashes `@published` and a copy made two lines earlier in the same call through the same path, and the topology guard hashes the constant `scene`. Store the digest in the pin at retention and recompute independently from the retained snapshot at a later audit; replace the topology guard with an identity or per-frame allocation guard (or relabel).
- **P2-2 | `p0_w2.cljc:93-96,130-142,167-171`; report `:23,179,181` |** The ≤ 2 ms verdict is applied to whole legacy `encode-frame` (~142 ms) rather than command packing alone. Time the packing call (`encode-commands` vs flat `packer`) directly in both arms and report packing-only p95 against both bounds (`≤ 2 ms` and `≤ 1.10×`), alongside whole `encode-frame` end-to-end.
- **P2-3 | `p0_w2.cljc:100-117,162-163`; report `:161,178` |** Parity count sums both arms (12,000 = 6,000 self-checks + 6,000 flat-vs-baseline), and comparator is Chez `bytevector=?`, not `bytes/equal?`. Emit per-arm counts and fix the comparator name.
- **P2-4 | `p0_common.cljc:55-59`; `results/game-cljs.log:1`; report `:139` |** CLJS `used_heap_size` excludes `ArrayBuffer` backing stores (missing the 66.56 MB retained typed arrays). Add `process.memoryUsage().arrayBuffers` at each checkpoint (or report both JS heap and ArrayBuffers).
- **P2-5 | report `:9,13-15,66,74,233-235`; `p0_w2.cljc:154`; `results/w2-jolt-orch.log:1-2` |** Stale "no completed run" / "Compiled 14:44 GMT" text, `bb jolt` preflight claim vs direct `jolt` invocation in `w2-jolt-orch.log`, and hardcoded `:command` in `w2-jolt.edn`. Reconcile stale text/timestamps, list both W2 artifacts, and record the exact command run.
- **P2-6 | `results/env.log:18-20,29` |** Machine serial number, hardware UUID, provisioning UDID, and user name appear in `env.log`. Redact those lines and filter capture scripts before any commit.

Also recorded P3 observations (cross-runtime root mismatch from unnormalized integral floats on Jolt, pin-adjusted Game-Jolt residual growth +2.13 MB, non-steady-state W2 drift, flat arm skipping `binary.cljc` validation checks, lint timing 498 ms vs 578 ms, `bb jolt` buffering, superseded runs disclosure, missing SHA-256 provenance, deadline miss counts, per-digest cost).
