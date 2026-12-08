# Verification Pass r3 (Final): `dao.stream.literal` (branch `feat/dao-stream-literal`, base `0567b97f`)

Source stdout log: `collab/dao-stream/1796671694000-reviewer-dao-stream-literal-verify-r3.glm-5.4.stdout.log`
Reviewer: `glm` / `glm-5.4` (session-id `88eb3698-8447-4033-bead-baa9a94905e5`, `--permission-mode bypassPermissions --disallowedTools "Edit,Write"`)
Verified at: `2026-12-08 02:51 +07` (`2026-12-07 19:51 UTC`)

## Summary & Verdict: **READY**

The CLJD lane is green now. All four host lanes, both gates and both linters pass on the current tree, and nothing in the four files needs a fix before merge.

- **The fix works as intended.** With `#inst "2020-01-01T00:00:00.000Z"` (`test/dao/stream/literal_test.cljc:101`) the pinned CLJD reader parses the timestamp, and `dao.stream.literal` itself rejects it with `:non-inert` at `[:app/data]`. In r2 the reader threw before `read-literal` ran.
- **Counts on CLJD:** all 5 deftests pass, 90 of 90 assertions. The Dart reporter prints no count, so I ran a throwaway copy of the test with a recording `is` (90 pass, 0 fail, 0 throw).
- **Spec edits are accurate.** The four-host invariant is at `docs/design/dao.stream.literal.md:48-51`, the `#inst` caveat at `:193-194`, and commit `45fe5194` in the Jolt note at `:196`.
- **Nothing else moved.** `literal.cljc` and `jolt_j2_lane.clj` are untouched since r2. JVM, CLJS and Jolt counts are the same as r2, and every test line number r2 cited still matches.

## Verification Table

All runs were made between 02:31 and 02:49 (+07), after the last source edit (02:27:58).

| Lane | Observed | Exit |
| --- | --- | --- |
| CLJ `clojure -M:test -n dao.stream.literal-test` | Ran 6 tests containing 95 assertions. 0 failures, 0 errors. | 0 |
| CLJS build (scoped shadow compile) | Build completed (68 files, 2 compiled, 0 warnings); autorun: Ran 5 tests containing 90 assertions, 0 failures, 0 errors | 0 |
| CLJS run `NODE_PATH=… node target/node-tests.js` | Ran 5 tests containing 90 assertions. 0 failures, 0 errors. | 0 |
| CLJD compile `dao.stream.literal` | Compilation succeeded | 0 |
| CLJD compile `dao.stream.literal-test` | Compilation succeeded | 0 |
| CLJD `bb src/dev/cljd_agg.clj --only dao.stream.literal-test` | 1 test file in 1 shard; 5 of 5 deftests pass, `+5: All tests passed!` | 0 |
| CLJD assertion count (probe copy) | 90 assertions: 90 pass, 0 fail, 0 throw | 0 |
| Jolt `-Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.literal-test` | SUMMARY `{:namespaces 1, :load-failures 0, :tests 5, :assertions 92, :pass 92, :fail 0, :error 0}` | 0 |
| `bb test:jolt-j2-manifest` | Ran 1 tests containing 16 assertions. 0 failures, 0 errors. | 0 |
| `bb check:node-discovery` | Node discovery OK: 334 source files outside test/ | 0 |
| `clj-kondo` 2026.08.04, both files (also `--no-cache`) | errors: 0, warnings: 0 | 0 |
| `cljstyle` 0.17.642, both files | 2 correct: All 2 files formatted correctly | 0 |

Checks beyond the prompt's list:
- `clj-kondo` and `cljstyle` on the edited `src/dev/jolt_j2_lane.clj` are clean.
- The three whole-tree JVM gates that `affected` ties to any new `src/` namespace pass: `yin.vm.store-write-audit-test`, `dao.jing.hash-registry-contract-test` and `dao.jing.cbor-conformance-test` ran 32 tests containing 7188 assertions, 0 failures, 0 errors.

## Remaining Minor / Non-Blocking Items

1. **Jolt ran one pin behind the declared one.** `jolt-env.sh` points at the materialized `build/tools/jolt`, which is `25c3a8b7` (`jolt dev-g25c3a8b7`). `jolt-toolchain.edn` and the new spec note pin `45fe5194`, a commit that clone does not have. Routine follow-up, not caused by this change: `bb bootstrap:jolt` in the main checkout, then re-run the Jolt lane.
2. **The full suite is not part of r1–r3.** Editing `src/dev/jolt_j2_lane.clj` is a wide change under `bb test:changed:list` (`exit 2`). The three whole-tree JVM gates above passed.
3. **J2 driver modes stay refused at base.** `bb src/dev/jolt_j2_lane.clj list` exits 1 on the same 12 pre-existing UNLISTED namespaces at base; `dao.stream.literal` and `dao.stream.literal-test` are properly listed.
4. **`bb -cp src/dev -m affected-test` is pre-existing red at base** (34 failures unrelated to this change; the new test namespace adds one passing assertion).
5. **Non-blocking P3s carried from r1/r2:** identifiers superset (`a/b/c` fails only on `cljs.reader`), set-member error paths following host hash order, duplicated byte-compare helper, equality-collapse/control-character test additions, and `N`/`M`/ratio legs only on JVM.

## Cleanliness Proof

```
$ git status --short
 M docs/design/dao.stream.literal.md
 M src/dev/jolt_j2_lane.clj
?? src/cljc/dao/stream/literal.cljc
?? test/dao/stream/literal_test.cljc
```
