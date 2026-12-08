Created-GMT: 2026-12-07 16:04:35 GMT
Created-Local: 2026-12-07 23:04:35 +07

# Task: Implement `dao.stream.literal` and Cross-Host Conformance Suite

Role: DaoStream and Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-07 23:04:35 +07 | Status: active | Rationale: Primary implementation model on codex CLI with high spec fidelity for pure CLJC + conformance tests

## Workspace & Governing Documents
- **Working directory (dedicated git worktree)**: `/Users/sto/workspace/datomworld-dao-stream-literal` (branch `feat/dao-stream-literal`, branched from `master` at `0567b97f`).
- Read first:
  1. `docs/design/dao.stream.literal.md` (authoritative v1 design spec)
  2. `docs/design/dao.stream.md` and `src/cljc/dao/stream.cljc` (for `valid-creation-spec?`, `valid-descriptor?`, and stream key conventions)
  3. `src/cljc/dao/jing/cbor.cljc` and `src/cljc/dao/host/bytes.cljc` (for canonical CBOR domain & byte ordering)
  4. `src/jolt/README.md` (if any reader conditionals are needed: `#?(:cljd ... :jolt ... :clj ... :default ...)`)
  5. `src/dev/jolt_j2_lane.clj` (for registering portable namespaces & test suites in J2)

## Deliverables & Acceptance Criteria
Work ONLY in `/Users/sto/workspace/datomworld-dao-stream-literal`. Do NOT commit, merge, or push.

1. **`src/cljc/dao/stream/literal.cljc`**
   - Must be 100% pure portable Clojure (`.cljc`) runnable unchanged on CLJ, CLJS, CLJD, and Jolt (no `src/jolt/` override needed). If any reader conditionals are used, preserve strict branch order `:cljd` -> `:jolt` -> `:clj`/`:default`. Avoid non-portable JVM/JS/Dart reflection or global state mutation.
   - Wrapper representation: `{:dao.stream.literal/value <payload>}`.
   - Expose all 6 public symbols and both private helpers matching the API table in `docs/design/dao.stream.literal.md`:
     - `read-literal [payload]` (`^:private`)
     - `readers` (`{'dao/stream read-literal}`)
     - `stream-literal [payload]`
     - `stream-literal? [x]`
     - `payload [lit]` (`^:private`)
     - `classify [lit]` -> `:keyword-ref`, `:creation-spec`, `:descriptor`, or `:extension-map` (throw explicit `ex-info` if `lit` is not a valid `stream-literal?`)
     - `partition-keys [m {:keys [strip-namespaces strip-keys]}]` -> `{:envelope clean-map :stripped stripped-map}`
     - `pr-literal [lit]` -> deterministic `"#dao/stream ..."` EDN string for any valid `stream-literal?` without mutating global `print-method` or `print-dup`.
   - **Validation rules (strict, eager, recursive, pre-copy)**:
     - Reject `nil`, booleans, numbers, strings, characters, symbols, vectors, lists, and sets at root with `:dao.stream.literal/cause :expected-keyword-or-qualified-map`.
     - Reject unqualified keyword references at root with `:dao.stream.literal/cause :unqualified-reference`.
     - Reject non-keyword keys or unqualified keyword keys at any map nesting depth with `:dao.stream.literal/cause :invalid-key` and accurate `:dao.stream.literal/path` (keys/indices from payload root).
     - Recursively check `(meta node)` BEFORE copying/rebuilding collections and reject any collection (or metadata-bearing EDN value such as symbol/meta-bearing collection at any depth) with non-nil metadata with `:dao.stream.literal/cause :metadata` and exact `:dao.stream.literal/path`. Never silently ignore or strip metadata.
     - Reject non-inert values outside the canonical `dao.jing.cbor` + EDN domain (including characters, `#inst` / `java.util.Date` / `js/Date` / `DateTime`, `#uuid`, functions/closures, atoms/refs/agents, regexes, host objects, etc., and `BigDecimal`/floats or unsupported types per `dao.jing.cbor` + EDN if outside the supported inert domain — check `dao.jing.cbor` carefully!) with `:dao.stream.literal/cause :non-inert` and exact `:dao.stream.literal/path`. Note: `cbor/encode` or your explicit validator must catch characters, `#inst`, `#uuid`, regexes, functions, and arbitrary host objects. Note also that `dao.jing.cbor` rejects NaN? Check how `dao.jing.cbor` handles numbers (`long`, `BigInt`, `Double`, `BigDecimal`, `Ratio`, etc.) vs EDN round-trip fidelity so `(= lit (-> lit pr-literal read-string))` holds on CLJ/CLJS/CLJD/Jolt!
     - Every thrown validation error MUST be `ex-info` containing:
       ```edn
       {:dao.stream.literal/error :invalid-payload
        :dao.stream.literal/cause <cause-keyword>
        :dao.stream.literal/path [...]}
       ```
   - **Canonical deterministic formatting (`pr-literal`)**:
     - `docs/design/dao.stream.literal.md` requires: "Formatting recursively orders map keys and set elements by canonical CBOR encoded order."
     - Important pitfall in `src/cljc/dao/jing/cbor.cljc`: `cbor/encoded-compare` is length-first (intended only for numeric tie-breaks), whereas canonical CBOR map/set ordering in `cbor.cljc` (lines 684-701, used at lines 799 and 812) is pure unsigned bytewise lexicographical order over `(cbor/encode x)` (via `dao.host.bytes/length` and `dao.host.bytes/get`). Implement recursive canonical formatting using pure unsigned bytewise lexicographical comparison over `(cbor/encode x)` so map keys and set elements at every depth sort identically across CLJ, CLJS, CLJD, and Jolt, and make sure `pr-literal` emits valid EDN without host printer quirks. (Verify EDN round-trip for nested vectors, lists, sets, maps, strings with escapes, keywords, symbols, numbers, booleans, `nil`.)

2. **`test/dao/stream/literal_test.cljc`**
   - Comprehensive portable conformance suite runnable on CLJ, CLJS, CLJD, and Jolt (without JVM-only imports outside `#?(:clj ...)`). Check how `test/dao/stream/cbor_test.cljc` or `test/dao/host/*.cljc` structure cross-host helpers and reader conditionals (`:cljd` first!).
   - Cover all 4 sections of the Implementation Checklist in `docs/design/dao.stream.literal.md` plus edge cases:
     - Per-host EDN reading & round-trip:
       - `:cljd`: `(binding [*data-readers* (merge *data-readers* literal/readers)] (clojure.edn/read-string text))`
       - `:cljs`: `(cljs.reader/read-string {:readers literal/readers} text)` (require `cljs.reader`)
       - `:jolt` / `:clj` (`:default`): `(clojure.edn/read-string {:readers literal/readers} text)` (require `clojure.edn`)
     - Validation rejection tests for every cause (`:expected-keyword-or-qualified-map`, `:unqualified-reference`, `:invalid-key`, `:metadata`, `:non-inert`) including nested paths in maps, vectors, lists, and sets, verifying `:dao.stream.literal/error`, `:dao.stream.literal/cause`, and `:dao.stream.literal/path`.
     - Metadata rejection BEFORE copying (including metadata on nested maps/vectors/lists/sets and symbols inside maps).
     - `stream-literal?` rejecting maps with extra sibling keys alongside `:dao.stream.literal/value`, non-maps, and `{:dao.stream.literal/value <invalid-payload>}`.
     - `classify` returning `:keyword-ref`, `:creation-spec`, `:descriptor`, `:extension-map`, and rejecting invalid inputs.
     - `partition-keys` with `:strip-namespaces`, `:strip-keys`, empty maps, and integration checks proving partitioned `:envelope` satisfies `dao.stream/valid-creation-spec?` and `dao.stream/valid-descriptor?`.
     - `pr-literal` determinism (different insertion orders of maps and sets produce identical strings), cross-type set elements and map keys, nested structures, and full `(= lit (-> lit literal/pr-literal host-read))` round-trip.

3. **`src/dev/jolt_j2_lane.clj`**
   - Add `"dao.stream.literal"` in `probe-order` (just after `"dao.stream"` / around `"dao.stream.cbor"`) and `"dao.stream.literal-test"` in `core-included` so `bb test:jolt-j2-manifest` knows the new portable namespace and test suite belong to J2 core.

## Required Self-Verification Before Reporting
Run inside `/Users/sto/workspace/datomworld-dao-stream-literal` and report exact output/counts:
1. `clojure -M:test -n dao.stream.literal-test`
2. `bb test:jolt-j2-manifest`
3. `bb check:node-discovery`
4. Inspect `git status` and `git diff` to ensure only the intended files were touched and everything is clean and well-formatted (follow repo formatting style — 2 top-level blank lines between `def`/`defn`, proper docstrings).
5. Do NOT commit any changes.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report changed files, exact test/check outcomes, unresolved concerns, and any incomplete work. Do not claim edits or tests that did not occur.
