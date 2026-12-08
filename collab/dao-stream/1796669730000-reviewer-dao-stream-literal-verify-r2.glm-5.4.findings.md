# Verification Pass r2: `dao.stream.literal` (branch `feat/dao-stream-literal`, base `0567b97f`)

Source stdout log: `collab/dao-stream/1796669730000-reviewer-dao-stream-literal-verify-r2.glm-5.4.stdout.log`
Reviewer: `glm` / `glm-5.4` (session-id `50cfee06-a459-48ee-b4e2-9813f86edf04`, `--permission-mode bypassPermissions --disallowedTools "Edit,Write"`)
Verified at: `2026-12-08 02:27 +07` (`2026-12-07 19:27 UTC`)

## Summary & Verdict: **NOT READY**

The reconciliation closed every round-1 finding, including both CLJD P1s, and the Jolt label fix is correct. But the CLJD lane is red: `dao.stream.literal-test/payload-validation` fails on ClojureDart, so `bb test:cljd` would go red for this namespace.

This is the lane no implementer has been able to run. I got it running with an offline pub shim (pinned Flutter 3.47.8 / Dart 3.13.7, proxies unset).

### Blocking: one assertion fails on CLJD

- **Where:** `test/dao/stream/literal_test.cljc:106`, for the `#inst` row at `:101`.
- **Seen:** `(host-read "#dao/stream {:app/data #inst \"2020-01-01T00:00:00Z\"}")` throws the reader's `FormatException: Invalid date format`, which has no `ex-data`. The test expected `{:cause :non-inert :path [:app/data]}`.
- **Root cause:** it is in the pinned `sonwh98/clojuredart` fork (`7d00ee2a`), not in `dao.stream.literal`. Its `#inst` reader `parse-timestamp` (`core.cljd:8146-8148`) emits `"." (or frac ".000")`, giving `2020-01-01T00:00:00..000-0000`.
- **Scope:** every `#inst` without fractional seconds fails. I called the compiled `parse_timestamp` directly: `Z`, `+07:00`, no offset, date-only and year-only all throw; only `.500Z` parses.
- **Effect:** the reader throws before `read-literal` can answer. The `#uuid` row passes, and the programmatic path is unaffected.

On CLJD, `clojure.test/is` becomes a dart `expect` that aborts the deftest at the first failure. To see past it, I ran a throwaway copy of the test under `target/` with a recording `is`: **90 assertions, 89 pass, 1 fail, 0 errors**. The round-1 expectation of 5 tests / 90 assertions was right.

Suggested fix, none of it in `literal.cljc`:
1. **Test row:** take the `#inst` row off `:cljd` or pin the reader failure there. Alternatively use a fractional-second spelling such as `…T00:00:00.000Z`; I only confirmed that form against `parse_timestamp` directly, not through the full test.
2. **Spec:** add one sentence beside the EOF caveat (`docs/design/dao.stream.literal.md:185-191`) saying pinned CLJD cannot read `#inst` without fractional seconds.
3. **Re-run:** the CLJD lane needs a rerun after the fix.

## Reconciled Status Table

| Item | Status | Evidence |
| --- | --- | --- |
| P1 #1 CLJD compile (`array-map`) | RESOLVED | `array-map` only in `:default` arms (`literal_test.cljc:157-158,160-161`); `cljd compile dao.stream.literal-test` exits 0 |
| P1 #2 CLJD shorthand EOF | RESOLVED | Caveat at `dao.stream.literal.md:185-191`, `:227`, `:230`, `:257-258`; vector form at `literal_test.cljc:18-21`. On pinned CLJD the bare string throws `EOF while reading a tagged literal.`; trailing space, `[…]` and `"#dao/stream {}"` read |
| P2 #3 Jolt list metadata | RESOLVED | Strict rejection kept (`literal.cljc:66-69`); spec `:193-196`, `:230`, `:258-259`; pinned at `literal_test.cljc:172-173`, Jolt lane green |
| P2 #4 numeric domain | RESOLVED | Rule stated at `dao.stream.literal.md:56-62` |
| P2 #5 non-finite floats | RESOLVED | `literal.cljc:48-49`; `non-finite-numbers` (`:122-128`) passes on all four hosts |
| P3 cljstyle formatting | RESOLVED | exit 0 |
| P3 `stream-literal?` swallows exceptions | RESOLVED | rethrows at `literal.cljc:137-140` |
| P3 `partition-keys` non-map / options | RESOLVED | `literal.cljc:157-158`; tests `:147-149` |
| P3 error message, private docstrings | RESOLVED | `literal.cljc:13`, `:96`, `:122` |
| P3 test gaps (wrapper metadata, `{::value nil}`, ±Inf, nil options, depth, seqs) | RESOLVED | `literal_test.cljc:61-65`, `:85`, `:91-94`, `:147` |
| P3 identifiers, `\b`/`\f` escapes, set paths, comparator duplication, CLJD quoted-list metadata | OPEN (non-blocking) | outside the reconciliation's list; unchanged |
| Round-1 label "Jolt 0.8.3" (`dao.stream.literal.md:193`, `:230`, `:258`) | RESOLVED | now "Pinned Jolt … nearest release `v0.8.23`", matching `jolt-toolchain.edn` and the materialized pin `25c3a8b7` (`dev-g25c3a8b7`) |
| **New: CLJD `#inst` row** | **OPEN (blocking)** | `literal_test.cljc:106` |

## Lanes Reproduced

All runs were made after the last source edit (01:55:42).

| Lane | Result | Exit |
| --- | --- | --- |
| JVM `clojure -M:test -n dao.stream.literal-test` | Ran 6 tests containing 95 assertions. 0 failures, 0 errors. | 0 |
| CLJS build (scoped shadow compile from the current tree) | Build completed (68 files, 1 compiled, 0 warnings); autorun: 5 tests, 90 assertions, 0 failures | 0 |
| CLJS run `NODE_PATH=… node target/node-tests.js` | Ran 5 tests containing 90 assertions. 0 failures, 0 errors. | 0 |
| CLJD compile `dao.stream.literal` | Compilation succeeded | 0 |
| CLJD compile `dao.stream.literal-test` | Compilation succeeded | 0 |
| CLJD `bb src/dev/cljd_agg.clj --only dao.stream.literal-test` (with and without compile) | 4 of 5 deftests pass; `payload-validation` fails; `+4 -1: Some tests failed.` | 1 |
| Jolt `-Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.literal-test` | SUMMARY `{:namespaces 1, :load-failures 0, :tests 5, :assertions 92, :pass 92, :fail 0, :error 0}` | 0 |
| `bb test:jolt-j2-manifest` | Ran 1 tests containing 16 assertions. 0 failures, 0 errors. | 0 |
| `bb check:node-discovery` | Node discovery OK: 334 source files outside test/ | 0 |
| `clj-kondo` 2026.08.04 | errors: 0, warnings: 0 | 0 |
| `cljstyle` 0.17.642 | both files formatted correctly | 0 |

## Remaining Minor / Non-Blocking Items

- **Numeric legs:** there are none for `N`/`M`/ratio outside JVM (`native-edn-numbers` is `:clj`-only at `literal_test.cljc:177-183`).
- **Spec bullet:** `dao.stream.literal.md:48-50` still says documents are read "across CLJ, CLJS, and Jolt"; the rest of the spec is four-host.
- **Jolt label:** it names the nearest release but not the commit, and the pin is `:tag :none` at `25c3a8b7`.
- **Round-1 P3s still open:** the identifiers superset (`a/b/c` fails only on `cljs.reader`), set-member error paths following host hash order, the duplicated comparator, equality collapse and control-character tests.
- **Out of scope, unchanged:** the J2 manifest guard's 12 pre-existing UNLISTED namespaces at base, and `cljd.build` keying its analyzer cache on `tensegritics/clojuredart`.

## Cleanliness Proof

```
$ git status --short
 M docs/design/dao.stream.literal.md
 M src/dev/jolt_j2_lane.clj
?? src/cljc/dao/stream/literal.cljc
?? test/dao/stream/literal_test.cljc
```
