Created-GMT: 2026-12-19 21:25:00 GMT
Created-Local: 2026-12-20 04:25:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (qwen CLI)

# Task: P3 ledger — amendment-named falsifiers for the U5 comparator selftest (due before U7 retirement)

Role: Test Engineer
Implementers:
- Model: qwen (qwen CLI) | Status: active | Rationale: owner directive to prefer qwen CLI; small well-scoped test work; tier matches

## Context
The architect gate-acceptance ruling (collab/dao-postgraphics/1797719800000-architect-u5-gate-acceptance.qwen4-max.findings.md, Ruling 4) put two falsifier items on the ledger DUE BEFORE U7 RETIREMENT: the retirement audit (dao.postgraphics.v11.md §9, V:528) requires lost behavioral coverage to be zero, and the amendment names falsifiers that must exist in the replacement suite.

The U5 comparator: tools/p3-replay.py (on master; worktree provided). Its selftest currently has: a one-pixel spatial shift case, and a uniform +3/255 drift case. The amendment's §5 sanity checks name: a gamma shift that must FAIL mean/p99, and an affine NV12 mismatched-chroma-siting case that must FAIL.

## Worktree + branch
Worktree /Users/sto/workspace/datomworld-p3-falsifiers, branch feat/p3-falsifiers off origin/master current tip (already created). NO master ops.

## Deliverables
1. Gamma-curve drift falsifier: add a selftest case applying a monotone gamma shift (e.g. v → v^1.05 in linear light, or the amendment's exact suggestion if stated) to a captured frame; assert the comparator FAILS it on mean/p99 (the bounds the amendment names). Keep the existing uniform-drift case alongside (it catches different defect classes).
2. Mismatched-chroma-siting NV12 falsifier: synthesize a small NV12 frame, "decode" it twice — once honoring the encoded chroma siting, once assuming the WRONG siting (center vs left) — and assert the comparator FAILS the mismatch at the Strict tier (≤2/255). Constructed synthetically in the selftest; do NOT pull in the full fixture decoder (that was explicitly out of the harness's scope — a synthetic mismatch exercises the same falsifier path).
3. If the selftest structure makes either case awkward, refactor minimally; the falsifiers' FAIL assertions are the point.

## Verify
python3 tools/p3-replay.py selftest (or the established invocation) — all cases green including the two new FAIL-as-expected cases; python syntax clean. No other files touched except the selftest + a findings note.

## Deliver
Commit test(p3): amendment-named falsifiers for the u5 comparator selftest; push; findings ->
collab/dao-postgraphics/1797721000000-engineer-p3-falsifiers.qwen.findings.md
(header Completed-GMT / Completed-Local / Coding-Agent: qwen / Model: qwen-cli — list the two
new cases with their expected-FAIL evidence).
