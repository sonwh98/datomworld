Created-GMT: 2026-12-16 16:20:00 GMT
Created-Local: 2026-12-17 00:20:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: sess_3401617a-1c78-4567-b598-5e6559323051 (continuation — you reviewed r2 of this track)
# Task: Adversarial review — perf r3 canonical-bytes emission optimization
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: qwen4-max | Assigned: 2026-12-17 00:20:00 +07 | Status: active | Rationale: GPT-authored change to the Layer-0 persistent-identity encoder; same reviewer lineage as r2 for seam continuity; team.md cross-family

## Scope
`/Users/sto/workspace/datomworld-jolt-perf` — working-tree diff ON TOP of branch commit `d4efc310` (r3 changes to `src/cljc/dao/jing/*` canonical emission, Jolt host text/bytes paths, differential test infra `tools/jolt-admission-r3/`); findings `collab/dao-postgraphics/1797377400000-engineer-jolt-perf-r3.gpt-6.2-sol.findings.md` (untrusted).

## Mandate — the ONE question is byte-identity for ALL inputs
`dao.jing/canonical-bytes` output is persistent identity (content hashes, Merkle roots, cache keys, fixtures). Review as if corruption were the expected outcome and you must either refute it or find the hole:
1. **Sorted-encoded-keys membership**: encoding members in traversal order then sorting ENCODED keys must equal the spec's ordering rule for EVERY input class — verify against `docs/design/dao.jing.cbor.md` the sort domain (unsigned lexicographic over full encoded member bytes) matches the normative canonical map-key ordering (including nested maps, tag-wrapped keys, integer-vs-bytes key widths where prefix ordering differs from numeric ordering!). Adjacent-byte-equality replacing hex comparison: prove collision-detection equivalence (trivially true for equality; confirm nothing else depended on the hex form, e.g. diagnostics).
2. **One-pass fragment assembly**: byte-for-byte identical output under pathological splits (names at 24/256/65536 boundaries, depth near limits, empty/1-byte payloads); confirm refusal/diagnostic ORDER unchanged where scans interleave (duplicate-key check before equality collapse — verify precedence fixtures exist and pass).
3. **Removed UTF-16 surrogate validation on Jolt**: the claim is Chez strings cannot contain lone surrogates. Attack it: what about `char->integer` paths, external inputs (files, FFI'd strings, `read`), or Java interop strings entering the Jolt host? If any intake can smuggle a surrogate, the removal is a behavior change — say so precisely.
4. **Rerun** the differential test yourself per the brief's -Sdeps recipe (JVM + Jolt at minimum; Node/CLJD if quick) and independently spot-compare ~20 tricky frozen-corpus rows old-vs-new.
5. Direction numbers are honestly caveated (load 8–9) — confirm the findings make NO gate-grade claims; the profile's own nested-row honesty is a plus; verify p99 disclosure is consistent.

Read-only; targeted runs only; never full bb test. Deliver to `collab/dao-postgraphics/1797377400000-reviewer-jolt-perf-r3.qwen4-max.findings.md` (same worktree) with Completed header; findings P0–P3 | file:line | evidence | fix; verdict: READY/NOT READY for (a) r3 commit to branch, (b) inclusion in the shiva wide-G2 merge qualification, (c) handing P2-Pre r3 the quiet-capture mandate with these numbers as expectation.
