Created-GMT: 2026-12-19 22:40:00 GMT
Created-Local: 2026-12-21 05:40:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (qwen CLI)

# Task: P3 fix — jolt invalid-recur regression in dao/postgraphics/wgpu.jolt (red since Dec 10)

Role: Clojure-to-Chez Engineer
Implementers:
- Model: qwen4-max (qwen CLI) | Status: active | Rationale: jolt primitive-inference semantics + gate discipline; qwen lane healthy

## Context
The P1 Android-evidence round discovered a MASTER REGRESSION: src/jolt/dao/postgraphics/wgpu.jolt:317 fails jolt's analyzer with `error[analyze/invalid-recur]: recur arg for primitive local: w? is not matching primitive, had: java.lang.Boolean, needed: boolean`. Regression window (bootstrap-round evidence, commit-exact): last OK afba5e6d1 (Nov 30); first BAD 403b45d72 (Dec 10, "v10 Phase 1"), which introduced both `w? (boolean wait?)` and `(recur snapshot false)`; BAD at every commit since. Every jolt binary fails on master's file: Android v0.8.32, host releases v0.8.33/34/35, nightly, the fork build, and the repo pin 45fe5194 from source. Minimal trigger: `(loop [w? (boolean true)] (if w? (recur false) :done))` → rc=1; both `(loop [w? true] ...)` and `(recur (boolean false))` → rc=0. A binding initialized with (boolean ..) is inferred primitive; a boxed false literal in recur position is rejected.

## Worktree + branch
Create worktree /Users/sto/workspace/datomworld-fix-recur, branch fix/jolt-invalid-recur off origin/master current tip. NO master ops.

## Fix (one line, either shape — both analyze clean per the discovery round)
- `(recur snapshot (boolean false))` at wgpu.jolt:317, or
- drop `boolean` from the `w?` binding init
Choose whichever preserves the primitive-inference intent; state the choice + why in findings.

## Verify (G0→G1 discipline)
1. The minimal trigger from the discovery round: `(loop [w? (boolean true)] (if w? (recur false) :done))` under the pinned host jolt — must the FIXED shape rc=0.
2. The file loads: jolt analyzing src/jolt/dao/postgraphics/wgpu.jolt must pass (no analyzer errors).
3. The jolt host lane for the namespace: run the dao.postgraphics.jolt host check (`bb test:sub:clj dao.postgraphics` is JVM — the JOLT lane check is the jolt batch check: `jolt -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt` from repo root per the README, plus any jolt-lane command that loads wgpu.jolt — state exactly what you ran).
4. JVM lane unaffected: clojure -M:test -n dao.nao.wgpu.dependency-test green (the file is jolt-side only).
5. ALSO verify at the Dec-10 regression commit 403b45d72 that the fix shape would have passed (optional but valuable: checkout the old commit in a scratch, apply the one-liner, analyze — proves the fix matches the regression).

## Deliver
Commit fix(p3): jolt invalid-recur in wgpu.jolt recur (red since 403b45d72); push fix/jolt-invalid-recur; findings -> collab/dao-postgraphics/1797727000000-engineer-wgpu-jolt-recur-fix.qwen.findings.md (header + the fix choice + gate commands + outputs). NO master ops.
