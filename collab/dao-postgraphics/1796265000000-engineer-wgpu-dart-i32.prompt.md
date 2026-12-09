Created-GMT: 2026-12-04 06:0x GMT
Created-Local: 2026-12-04 13:0x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (dart leg; the failures reproduce there)
Task-ID: 1796265000000-engineer-wgpu-dart-i32

# Task: fix the 3 dart-numeric i32 encode failures in the wgpu renderer path

Role: Implementation Engineer (production fix; QA attribution on file)

## Attribution on file (QA round 1796116000000 + orchestrator findings)

Branch `fix/wgpu-renderer-dart` (unlanded, START YOUR BRANCH FROM IT — it
carries the Dart `:f32-bits` test adapter; after your fix lands the whole
namespace must be green so both merge together):

3 dart-only failures — `nested-segments`, `mid-frame-clear-and-resolved-format-cache`,
`uniform-arena-snapshots` — all dying with `i32 out of range` {:code -7}
from `src/dao/postgraphics/binary.dart` `i32` inside `encode_commands`.
JVM passes the same rows. Working hypothesis (QA round, unproven):
ClojureDart `/` returns a double (`(/ 4 2)` = 2.0) so an `:i32` field computed
by division arrives as `double?` and fails the integer check. The exact
value/field is NOT yet identified — the previous diagnostic attempt broke the
cljd compile via pr-str on dart.

## Mission

1. Worktree from `fix/wgpu-renderer-dart`. Reproduce one row; identify the
   exact field and value with dart-safe printing (avoid pr-str on raw dart
   values; use `(int x)` checks / str on ints).
2. Fix AT THE SOURCE: the computation that produces the non-integer must be
   corrected where it is written (lowering/encode input construction — likely
   an `(int ...)` coercion or integer division `quot` at the producing site),
   NOT a silent coercion inside `binary.dart`'s `i32` (that function's
   range check is the contract doing its job — do not weaken it).
3. Your surface: the producing site in `src/` (dao.postgraphics encode
   construction) + optionally the same rows' fixtures if a fixture feeds a
   double deliberately. Keep the diff minimal; every other namespace must
   stay untouched.

## Verification (scoped only)

`bb src/dev/cljd_agg.clj --only dao.postgraphics.wgpu-renderer-test` →
**18/18 pass, 0F, TWICE** (the full namespace, not --only rows); plus one
JVM scoped run of the same namespace to prove no JVM regression;
clj-kondo clean on edited files.

## Deliverables

Commit on your branch (base `fix/wgpu-renderer-dart`), push as
`fix/wgpu-renderer-dart` (same branch, additional commit) or
`fix/wgpu-renderer-dart-i32` — say which. Findings
`collab/dao-postgraphics/1796265000000-engineer-wgpu-dart-i32.<model>.findings.md`
(the identified field, the producing site, the fix, every rc). Never merge
to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
