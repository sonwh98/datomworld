Created-GMT: 2026-12-19 02:42:47 GMT
Created-Local: 2026-12-19 09:42:47 +0700
Coding-Agent: qwen
Session-ID: pending (codex thread; capture from JSONL)
# Task: Wave C deferred test hardening — P3-2 / P3-4 / P3-5 (from review 1797373800000)
Role: QA & Verification Engineer (test strengthening)
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-19 09:42:47 +07 | Status: active | Rationale: live codex pool (owner-confirmed); reviewer-prescribed items, no design latitude needed

## Scope — exactly the three deferred rows in collab/dao-postgraphics/1797373800000-reviewer-p2-wave-c.qwen4-max.findings.md (read lines ~70-76 verbatim):
1. P3-2: byte-cap fixture feeding oversized :bytes samples asserting :snapshot refusal + document :bytes as required driver-supplied occupancy hint (composer.cljc:248-250 region).
2. P3-4: two negative hazard fixtures — :aliased-target (one physical across two color targets) and :simultaneous-use (sampling a pass-attached target parent), asserting the respective faults (composer.cljc:148,151).
3. P3-5: >4-sample tracking-ring overflow asserting latest-complete adoption + backward-ID proposal through the boundary (NOTE: custodian.cljc was DELETED in the Wave D1 cutover — re-point that half to dao.nao.wgpu.boundary; keep assertions equivalent).
P3-3 (dissoc :history dead code) is explicitly OUT — cosmetic, untouched.

## Worktree
New branch feat/postgraphics-v11-p3-hardening off origin/master (b9b85b75+). Files touched ONLY: test/yang/postgraphics/wgpu/composer_test.cljc (+ minimal doc comment in composer.cljc if needed for P3-2 documentation).

## Verify
Focused dao.postgraphics lanes on JVM + CLJS(Node) + CLJD(Dart) + pinned Jolt (45fe5194) for the composer test ns — exact counts; kondo + git diff --check. These tests must stay portable — no JVM-only forms in .cljc tests.

## Deliver
Commit (test(postgraphics): ...) + push branch; NO master merge. Findings -> /Users/sto/workspace/datomworld/collab/dao-postgraphics/1797648167000-engineer-wave-c-p3-hardening.gpt-6.2-sol.findings.md: Completed header; per-item fixture name + assertion + four-runtime counts; any behavior surprise noted (fix-if-wrong = report, not patch product code without flagging).
