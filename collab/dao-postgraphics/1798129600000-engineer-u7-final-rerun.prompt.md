Created-GMT: 2026-12-24 14:30:00 GMT
Created-Local: 2026-12-24 21:30:00 +07
Coding-Agent: codex
Session-ID: pending

# Task: U7 retirement — final deletion re-run on the fully-aligned tip

Role: Postgraphics Engineer (codex gpt-6.3-astra)

## Authority
Owner ratified U7 ("U7 ratify"). Prior execution (1797951000000) held three times on GUI
parity — every hold is now resolved and MERGED on master: text preservation (3a53f89f0),
inline viewport geometry per the §9 ruling (116313738), interaction geometry + the full
GAP-1..9 consolidated round (Carbon ruling docs/design/gui.v2.semantic-coverage.ruling.md,
merged 8ec6c4358, agy CONFIRMED-FIXED 1797934800000), and the shader alignment achieving
exact pixel identity (§9.5 frozen record: lit=[28.971046770601337 38.32739420935412
56.84409799554566], PPM sha256 f761703cde01b2db31555572cac5e7125cb6c7683189cdf458954377aaa46b41).

## Workspace
Worktree /Users/sto/workspace/datomworld-u7-final, branch feat/u7-final-re-run (already
created off master ea2c05241). Commit on this branch; push at the end. NO master ops.

## Binding contract
tools/u7-retirement-manifest.json — every action row:
- delete / owner-delete / test-delete (31 paths): git rm. The 7 owner-delete rows are
  covered by the standing ratification.
- rewrite (28 rows): perform exactly the row's note — this is the real work (validation
  helper relocation into math/path/raster/constructed, SDL events decoupling, legacy-abi
  guards in native Rust, batch/capability probe mesh include replacement, web/canvas
  rewiring, flutter GPU entry removal, pubspec regeneration, terminal/compiler/docs
  reconciliation, replay decoder replacement).
- test-migrate (15 rows): transplant the named surviving cases; retire the rest.
- test-keep (3 rows): leave untouched.

## Verify (quote exact outputs)
1. No dangling references: git grep for every deleted ns/path is zero-hit
   (postgraphics.binary, .wgsl, .lowering, .validation, wgpu_renderer, mock_wgpu,
   web/gpu, legacy-abi, exports-legacy.darwin, simple_mesh.shaderbundle).
2. JVM: clojure -M:test -n yang.postgraphics.stage-test -n dao.stream.pipe-test
   -n dao.stream.flow-test; dao.gui.compiler-world-test -n dao.gui.compiler-test
   (expect 57/388); the surviving postgraphics suites (math, packing, raster, font).
3. Native: bb build:jolt-wgpu green; the batch dispatch gate
   test/dao/nao/wgpu_batch_check.jolt green.
4. CLJD: dart lane compile green (src/dev/cljd_agg.clj path) with the flutter GPU
   entries removed.
5. LOC audit: python3 tools/u7-retirement-audit.py --audit <before-sha> <after-sha> —
   quote the projected-vs-actual delta.
6. §9.5 guard note: the Mac demo readback run requires hardware/owner — do NOT claim it;
   state plainly it is pending the owner's mac run against the surviving path.

## Deliver
Commit(s) on feat/u7-final-re-run; push; findings ->
collab/dao-postgraphics/1798129600000-engineer-u7-final-rerun.findings.md. If any gate
fails after a genuine fix attempt, STOP, record the failure verbatim in the findings,
and leave the branch unmerged (hold-baseline protocol).
