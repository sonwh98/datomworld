Created-GMT: 2026-12-19 20:48:00 GMT
Created-Local: 2026-12-20 03:48:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (glm CLI)

# Task: P3 U6 — W2 native codec qualification (2 ms absolute, re-owned from P2)

Role: Systems Engineer (performance qualification)
Implementers:
- Model: GLM-5.4 | Status: active | Rationale: well-scoped timed harness; glm lane free; tier matches scope

## Context
The 2 ms absolute bound was retired from P2's W2 (recalibrated to ≤500 ms/≤2.50× for the
canonical full-path span) and RE-OWNED by P3 U6 per the architect plan: the NATIVE CODEC
qualification. Gate (plan §3 U6 row, verbatim intent): "native codec qualification: 2 ms
absolute; native encoder fed prepared admitted command objects; steady p95 ≤2 ms + independent
Rust reader + per-frame byte parity."

What is measured: the batch ENCODE path fed PREPARED ADMITTED command objects (the same
admitted-command maps the boundary emits post-admission — NOT raw end-to-end render work).
The measured span is encoder → contiguous batch bytes (the flat codec v1 transport), at
1,000 draws per batch workload.

## Read-first
- Architect plan §3 U6 row + §4 quiet-host capture rule (idle-window 3-run median ≤5% spread;
  a contended p95 is citable for falsification only, NEVER as a regression baseline)
- W2 recalibration ruling: docs/design/dao.nao.wgpu.md §9 + gate tracker rows 2026-12-19 (the
  ≤2 ms re-ownership)
- Codec: docs/design/dao.nao.wgpu.flat-codec.md; src/cljc/dao/nao/wgpu/flat_codec.cljc (the
  production encoder); native/jolt-wgpu-codec (the independent Rust reader)
- U1 findings (byte-format identity, 7 golden fixtures): collab/dao-postgraphics/1797701651000-…findings.md

## Worktree + branch
Create worktree /Users/sto/workspace/datomworld-p3-u6-w2, branch feat/p3-u6-w2-native off
origin/master current tip. NO master ops.

## Deliverables
1. Qualification harness: prepare admitted command objects (the 1,000-draw workload + the
   U1 golden workloads), run the portable flat-codec encoder, measure encode spans per batch.
   3 independent runs in an IDLE WINDOW on the quiet host; report per-run p50/p95/p99 and the
   3-run median spread — the ≤5% spread rule must be satisfied or the numbers are
   falsification-only (say which).
2. Per-frame byte parity: every encoder output frame decodes via BOTH the portable decoder
   AND the independent Rust reader with identical records (U1's golden agreement, scaled to
   the 1,000-draw workload).
3. Independent-reader throughput check: Rust reader decode rate for the 1,000-draw batch
   (informational, not gated).
4. The ≤2 ms steady-p95 verdict: MET or NOT MET, with the exact numbers, host, and idle-window
   evidence (load average, no competing jobs during runs).

## Verify
- Quiet host: use darkstar at idle (uptime load < 1, no builds running) OR shiva idle —
  state which and capture load evidence. suite-scale JVM/CLJS lanes NOT required; focused
  encode-harness tests only (JVM lane for the cljc encoder + cargo for the Rust reader).
- clj-kondo clean on any new cljc; rustfmt/clippy on any new Rust.

## Deliver
Commit feat(p3): u6 w2 native codec qualification; push branch; findings ->
collab/dao-postgraphics/1797717700000-engineer-p3-u6-w2-native.glm-5.4.findings.md
(header Completed-GMT/Completed-Local/Coding-Agent: glm/Model: GLM-5.4; include the
3-run tables, spread verdict, byte-parity proof, and the ≤2 ms MET/NOT-MET verdict).
NO master ops.
