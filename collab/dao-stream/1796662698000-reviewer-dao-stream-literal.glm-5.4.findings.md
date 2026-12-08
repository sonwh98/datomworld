# Review: `dao.stream.literal` (branch `feat/dao-stream-literal`, base `0567b97f`)

Source stdout log: `collab/dao-stream/1796662698000-reviewer-dao-stream-literal.glm-5.4.stdout.log`
Reviewer: `glm` / `glm-5.4` (`--permission-mode plan`, session-id `b5d5542f-982a-4241-a0aa-d702ddf05a33`)
Reviewed at: `2026-12-08 01:27 +07` (`2026-12-07 18:27 UTC`)

Read-only review; no tracked file was changed.

## Summary & Verdict: **NOT READY**

`literal.cljc` itself is correct and robust on JVM, CLJS and Jolt. What fails is the **CLJD** claim, which the author could not run. I got that lane running: the test namespace does not compile there, and the spec's CLJD reading recipe fails for keyword-reference literals.

## Lanes I reproduced

| Lane | Result |
| --- | --- |
| JVM `clojure -M:test -n dao.stream.literal-test` | 5 tests, 80 assertions, 0 failures |
| CLJS `node target/node-tests.js` (bundle newer than sources) | 4 tests, 74 assertions, 0 failures |
| Jolt (pinned fork, `dev-g25c3a8b7`) via `jolt_test_runner.clj` | 4 tests, 76 assertions, 0 failures |
| `bb check:node-discovery` | OK, 334 files |
| `bb test:jolt-j2-manifest` | 1 test, 16 assertions |
| clj-kondo 2026.08.04 | 0 errors, 0 warnings |
| cljstyle 0.17.642 | 2 files formatted incorrectly |
| CLJD `cljd compile dao.stream.literal` | Compilation succeeded |
| CLJD `cljd compile dao.stream.literal-test` | **Fails**: `Unknown symbol: array-map` |
| CLJD tests (throwaway copy with `array-map` swapped for `{}`) | 2 pass, 2 fail |

## P1 — blocking

**1. The test namespace does not compile on ClojureDart.**
- `test/dao/stream/literal_test.cljc:125` and `:127` call `array-map`, which the pinned fork's `cljd.core` does not define.
- `src/dev/cljd_agg.clj` exits the whole shard compile on a nonzero cljd exit, so this reddens the lane for every namespace in the same invocation.

**2. Keyword-reference literals do not round-trip on CLJD.** The root cause is the ClojureDart fork's reader, not these three files, but the spec's CLJD rows are false on the pinned toolchain.
- The reader throws `EOF while reading a tagged literal.` whenever a tagged value is a bare token ending at end of input (`cljd.reader/do-read-ctor`, `reader.cljd:741-743`, via `eof!` at `:23-25`).
- Using the recipe at `dao.stream.literal.md:173-175`:

| Input | CLJD result |
| --- | --- |
| `"#dao/stream :app/events"` | throws |
| `"#x/y 42"` (generic tag, number at EOF) | throws |
| `"#x/y :kw"` | throws |
| `"#dao/stream :app/events "` (trailing space) | reads |
| `"[#dao/stream :app/events]"` | reads |
| `"#dao/stream {}"` | reads |

- So every `pr-literal` output of a `:keyword-ref` literal is unreadable on CLJD; `dao.stream.literal.md:51-53`, `:208` and `:213-215` do not hold.
- In the throwaway copy, `reader-and-classification` errors at its first row and `payload-validation` fails at line 79 (the reader throws before `read-literal` can answer `:unqualified-reference`). `canonical-formatting` and `envelope-partitioning` pass.

## P2 — important

**3. Jolt: lists read from EDN never round-trip.**
- `literal.cljc:63-66,71,94` reject any non-nil metadata. On the pinned Jolt every non-empty EDN list carries `{:line 1, :column N}`; `()` does not. Constructed `(list …)` lists are clean.
- `#dao/stream {:a/b (1 2)}` gives `:metadata [:a/b]`. `#dao/stream (1)` gives `:metadata []`, where the other hosts give the shape error, because the meta check precedes the shape check.
- `(pr-literal (stream-literal {:a/b (list 1 2)}))` produces text that Jolt cannot read back.
- `literal_test.cljc:138-144` probes at runtime and accepts either outcome, so the invariant is never asserted on Jolt, and the spec carries no caveat. The implementation follows the letter of the metadata rule; the spec's two requirements conflict on this host.

**4. The numeric domain is whatever each host reader makes of it.**

| Token | JVM 1.12.4 | Jolt | CLJS | CLJD |
| --- | --- | --- | --- | --- |
| `2/3` | Ratio, re-emitted as `2/3` | Ratio | `0.6666666666666666` | reader error `Invalid token: 2/3` |
| `1.25M` | BigDecimal, re-emitted | decimal | `1.25` | reader error `BigDecimal not supported yet.` |
| `9223372036854775808N` | accepted, re-emitted | accepted, re-emitted | `:non-inert` | `:non-inert` |
| `-0.0`, `1.0E21` | accepted | accepted | `:non-inert` | accepted |

- On CLJS and CLJD a BigInt is in `cbor/numeric?` but fails `(number? x)` at `literal.cljc:44-45`. On CLJS, `pr-str` also prints it as `#object[BigInt …]`.
- `2/3` and `##Inf` are not in the EDN spec; `N` and `M` suffixes are.
- `native-edn-numbers` (`literal_test.cljc:147-154`) pins JVM only, though Jolt passes the same cases and the other two diverge.

**5. Non-finite floats are unspecified.**
- `##Inf` and `##-Inf` are accepted on all four hosts (CLJD included) and untested everywhere.
- NaN is rejected on all four only because host `=` is false for NaN; there is no explicit rule.
- The sibling codec refuses both (`test/dao/stream/cbor_test.cljc:165-171`), and `dao.stream.literal.md:53` is silent.

## P3 — polish

- **Formatting:** cljstyle flags `literal.cljc:25-27` (alignment) and `literal_test.cljc:147` (extra blank line).
- **Identifiers:** accepted spellings are "whatever the host round-trips", a superset of the EDN symbol grammar (`a/b/c`, `a%b`, `a#b`, `.a`, `:1`). `a/b/c` is accepted on JVM, Jolt and CLJD but rejected by `cljs.reader`.
- **String escapes:** `\b` and `\f` (`literal.cljc:26-27`) go beyond the EDN spec's five; all four hosts read them.
- **Error paths for sets:** set-member paths use seq-order indices (`literal.cljc:84`), so they follow host hash order.
- **`stream-literal?`:** it swallows every exception (`literal.cljc:129-133`), so a genuine bug in validation would read as `false`.
- **`partition-keys`:** a non-map input throws a raw `ClassCastException` (`:150`); options are not validated.
- **Comparator:** `compare-bytes` (`:160-171`) duplicates cbor's private `compare-canonical-bytes`. `cbor/encoded-compare` is length-first and must not be substituted.
- **Docstrings:** thinner than the spec table; private `read-literal` and `payload` are undocumented; the `ex-info` message (`:12`) carries no cause or path.
- **CLJD lists:** quoted list literals in source carry position metadata (`(meta '(1 2))` is non-nil); `(list …)` and EDN-read lists do not. A programmatic payload with a quoted list is rejected `:metadata` there.
- **Test gaps:** wrapper metadata, `{::value nil}`, ±Inf, `partition-keys` with nil options, depth limit, equality collapse (`#{1 1.0}`), seqs, control characters.
- **Out of scope, for awareness:**
  - The J2 manifest guard reports 12 UNLISTED namespaces that already exist at `0567b97f`; `dao.stream.literal-test` is correctly listed.
  - `cljd.build` keys its analyzer cache on `tensegritics/clojuredart` (`build.clj:217`) while `deps.edn` names the fork `sonwh98/clojuredart`, so the helper is re-fetched online on every compile. That plus this sandbox's egress proxy is the author's TLS blocker.

## Verification checklist

Audited by reading the code:

- [x] Exactly 6 public vars (confirmed by `ns-publics` on JVM, CLJS, Jolt); `read-literal` and `payload` private; all single-arity.
- [x] Error map is always the 3-key shape `{::error :invalid-payload ::cause ::path}`, with root path `[]`.
- [x] Metadata is checked first at `literal.cljc:71,78,94,122`.
- [x] Reader-conditional order is `:cljd` → `:jolt` → `:clj`/`:default` in both files.
- [x] No `print-method`, `print-dup` or any global mutation.
- [x] `compare-bytes` is unsigned bytewise lexicographic, prefix first, matching `cbor.cljc:684-701`.

Confirmed by execution on JVM, CLJS and Jolt:

- [x] `pr-literal` key and set order equals an independent sort of `cbor/encode` (400 maps, 400 sets, 0 mismatches).
- [x] `stream-literal?` is strict: sibling keys, records, invalid wrapped payload, wrapper metadata and `{::value nil}` all return `false`.
- [x] `classify` and `partition-keys` behave with `nil`, `{}` and empty-set options.
- [x] Non-inert values are refused: characters (JVM/Jolt), `#inst`, `#uuid`, regexes, functions, atoms, records, byte arrays, NaN, unpaired surrogates, seqs, whitespace symbols.
- [x] Depth is bounded: 126 nested vectors pass, 127 are refused with a 128-long path; 42 nested lists pass, 43 are refused.
- [x] Cost: 20k scalars validate in 0.1–0.26 s on the JVM; `edn/read-string` per scalar is not a concern at config size.

CLJD, statically and at runtime:

- [x] `meta` on non-IMeta values is nil (`core.cljd:1684-1692`).
- [x] 1-arity `read-string` handles `[text]` for strings, numbers, keywords and symbols, including `##Inf`.
- [x] String escapes cover what `scalar-text` emits (`reader.cljd:289-308`).

## How I ran CLJD, and cleanup

- The analyzer helper was resolved offline from the local pub cache.
- A shim under `target/` routed the `pub` calls to the Dart SDK.
- `flutter test` ran with the proxy variables unset.
- The test copy lived under `target/`.
- I removed all of these afterwards; `git status` is identical to the start.

## Recommended fixes

1. Gate `array-map` at `literal_test.cljc:125,127` (`#?(:cljd {} :default (array-map))`), or build the two maps with `assoc` so the insertion-order intent survives.
2. Fix the fork's `do-read-ctor` EOF continuation and bump the pin, then add a CLJD leg to the round-trip test. Until then, record the limitation in the spec rather than padding `host-read` with trailing whitespace.
3. Decide lists: strip the four position keys as `dao.jing.cbor` does (`cbor.cljc:585-586,831-836`), or document "EDN lists are rejected on Jolt; use vectors" and pin the expectation instead of probing.
4. Rule on numerics, then make `validate-scalar!` match and add CLJS/CLJD/Jolt legs.
5. State the non-finite rule and test `##Inf`, `##-Inf` and NaN on every host.
6. Run cljstyle and close the P3 test gaps.
