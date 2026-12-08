Created-GMT: 2026-12-07 16:58:18 GMT
Created-Local: 2026-12-07 23:58:18 +07

# Task: Independent Cross-Family Adversarial Review of `dao.stream.literal`

Role: Reviewer (Cross-family independent review; author was `codex` / `gpt-6.2-sol`)
Mode: Read-only (`--permission-mode plan`) — DO NOT edit any files.

## Files Under Review (in `/Users/sto/workspace/datomworld-dao-stream-literal`, branch `feat/dao-stream-literal`)
1. `src/cljc/dao/stream/literal.cljc`
2. `test/dao/stream/literal_test.cljc`
3. `src/dev/jolt_j2_lane.clj` (diff vs `master` `0567b97f`)

## Authoritative Reference Specifications & Codebase Contracts
1. `docs/design/dao.stream.literal.md`
2. `docs/design/dao.stream.md` and `src/cljc/dao/stream.cljc`
3. `src/cljc/dao/jing/cbor.cljc` and `src/cljc/dao/host/bytes.cljc`
4. `src/jolt/README.md` (and `test/dao/stream/cbor_test.cljc` for cross-host test patterns)

## Review Focus Areas
Inspect every line of the implementation and tests carefully against `docs/design/dao.stream.literal.md`. Explicitly scrutinize:

1. **API Surface & Error Contract**:
   - Exact 6 public vars (`readers`, `stream-literal`, `stream-literal?`, `classify`, `partition-keys`, `pr-literal`) and 2 private vars (`read-literal`, `payload`), arities, and docstrings.
   - `ex-info` error map shape `{:dao.stream.literal/error :invalid-payload :dao.stream.literal/cause <kw> :dao.stream.literal/path [...]}` across all rejection cases (`:expected-keyword-or-qualified-map`, `:unqualified-reference`, `:invalid-key`, `:metadata`, `:non-inert`) at root and nested paths.
   - `stream-literal?` purity & strictness (sibling keys, records, invalid wrapped payloads, metadata on wrapper vs payload).
   - `classify` and `partition-keys` edge cases (empty options map, `nil` options, non-map input to `partition-keys`, empty `:strip-namespaces` / `:strip-keys`).

2. **Deep Validation, Metadata & Non-Inert Edge Cases**:
   - Metadata rejection BEFORE copying (`meta` on maps, vectors, lists, sets, symbols, keys, wrapper).
   - Non-inert values: characters, `#inst`, `#uuid`, regexes, functions, closures, atoms, records, byte arrays, `NaN`, `Infinity`/`-Infinity`, ratios/BigDecimal/BigInt, control characters in strings, problematic symbols/keywords (such as `/`, spaces, `#` prefix, reader syntax).
   - Performance or edge-case risks in `validate-scalar!` calling `edn/read-string` on every scalar, or anything where `cbor/encode` and EDN domain diverge (e.g., floats vs BigDecimal vs Ratio, CLJS safe-integer/Float64 carriers, CLJS symbol/keyword `/` quirk `(keyword nil "a/b")` vs `(keyword "a" "b")`).

3. **`pr-literal` Canonical CBOR Ordering & Round-Trip Fidelity**:
   - Check `compare-bytes` / `canonical-order` / `format-node` against `src/cljc/dao/jing/cbor.cljc` (RFC 8949 unsigned bytewise lexicographical order over `(cbor/encode x)` vs length-first).
   - Verify no global `print-method`/`print-dup` mutation.
   - Verify round-trip EDN formatting (`format-node`, `scalar-text` escaping, nested maps/vectors/lists/sets).

4. **Cross-Platform Portability & Static CLJD Audit**:
   - Note: CLJ (5 tests, 80 assertions), CLJS on Node (4 tests, 74 assertions), Jolt (4 tests, 76 assertions), `bb test:jolt-j2-manifest` (1 test, 16 assertions), and `bb check:node-discovery` (334 files) passed. CLJD runtime execution was blocked in this sandbox by TLS failure reaching `https://pub.dev` inside `cljd.build/try-ensure-cljd-analyzer!`.
   - Therefore perform a thorough **static CLJD audit**:
     - Reader-conditional branch ordering per `src/jolt/README.md` (`:cljd` -> `:jolt` -> `:clj`/`:default`).
     - CLJD 1-arity `clojure.edn/read-string` + scoped `*data-readers*` binding inside `literal.cljc` (`validate-scalar!`) AND `literal_test.cljc` (`host-read`)! Look closely at `literal.cljc:55`: does CLJD `clojure.edn/read-string` work for arbitrary scalar strings `[text]`? What about characters, `Object`, regexes, `BigDecimal`/`Ratio`, `re-find`, `str/escape`, etc. on CLJD?
   - **Jolt 0.8.3 list metadata behavior**: During verification on Jolt 0.8.3, `(meta (edn/read-string "(2)"))` returned `{:line 1, :column 1}` (lists only; vectors and maps returned `nil`). Check whether `literal.cljc` and `literal_test.cljc:138-144` handle this faithfully according to `dao.stream.literal.md` ("recursively reject any collection with non-nil metadata before copying its contents" vs `pr-literal` round-trip invariant).

## Output Format
Report strictly factual findings with exact `file:line` citations:
- **Summary & Verdict**: `READY`, `READY WITH MINOR FIXES`, or `NOT READY`
- **P1 (Blocking correctness, spec violation, or portability failure)**
- **P2 (Important bug, missing validation/test case, or CLJD/CLJS/Jolt risk)**
- **P3 (Minor style, docstring, or polish nit)**
- **Verification Checklist** (every check audited directly by reading the code)
