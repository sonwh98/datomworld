Created-GMT: 2026-12-19 19:30:00 GMT
Created-Local: 2026-12-20 02:30:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (codex thread)

# Task: P3 U1 hardening — resolve the 7 P3 review findings (pre-merge, same branch)

Role: Systems Engineer
Implementers:
- Model: gpt-6.2-sol | Status: active | Rationale: same implementer family owns the branch; mechanical fixes

## Context
Branch feat/p3-u1-codec-decoder @ 8d8d4a6a9 passed cross-family review VERDICT READY
(findings: collab/dao-postgraphics/1797708172000-reviewer-u1-codec.deepseek-v4-pro.findings.md)
with 7 P3 non-blocking items. Land the hardening on the SAME branch before merge so the
merge window opens once. Worktree: /Users/sto/workspace/datomworld-p2-wave-d2-u1.

## Fix list (from the review findings — read the findings file for full evidence + suggested fixes)
1. native/jolt-wgpu-codec/src/lib.rs:72-79 — parse `#<digits>` generically to Unsigned in
   Rust literal() instead of hardcoding "#1"/"#4" (silent cross-impl drift risk).
2. native/jolt-wgpu-codec/src/lib.rs:43-55,356 — memoize schema() (std::sync::OnceLock) and
   add a test asserting Rust and cljc parsers produce identical layout tables.
3. src/cljc/dao/nao/wgpu/flat_codec.cljc:384-385,407,439 — distinguish internal errors from
   the six declared refusal classes (rethrow or tag distinctly); keep fail-closed.
4. flat_codec.cljc:378 vs lib.rs:314 — derive the binding ordinal bound from binding-kind
   enum length in BOTH parsers (currently option-row length vs enum length).
5. flat_codec.cljc:310-312 vs lib.rs:199-210 — document the portable long vs native
   Float(f64) representation split in docs/design/dao.nao.wgpu.flat-codec.md (your choice:
   doc-only is acceptable).
6. test/dao/nao/wgpu/flat_codec_test.cljc:46-83 — add the exhaustive strict-prefix refusal
   sweep to the cljc malformed test (mirror goldens.rs:136-139).
7. flat_v1.cljc:96-97 vs command.cljc:101-106 — align id-element string bounds with
   logical-id?'s 1..256, or document the intentional transport widening (state choice in
   findings).

## Constraints
- NO wire-format changes: bytes stay identical, all 7 golden fixtures + SHA256SUMS must
  remain byte-identical and verify. If any fix would change wire bytes, stop and record
  it as a finding instead.
- NO scope beyond the 7 items. NO master ops.
- The schema-table parity test (#2) must fail-proof future table drift.

## Verify
Focused four-runtime lanes (same suites as the branch: JVM + CLJS-Node + CLJD + Jolt,
exact counts in findings); cargo test in native/jolt-wgpu-codec (2 integration tests +
new parity test); SHA-256 -c SHA256SUMS 7/7; kondo; rustfmt/clippy.

## Deliver
Commit on feat/p3-u1-codec-decoder: fix(p3): u1 hardening - review P3 items; push branch;
findings -> collab/dao-postgraphics/1797708600000-engineer-u1-codec-hardening.gpt-6.2-sol.findings.md
(header Completed-GMT/Completed-Local/Coding-Agent: codex/Model: gpt-6.2-sol; state the
doc-only vs code choice made for #5 and #7).
