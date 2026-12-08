Created-GMT: 2026-12-07 18:28:52 GMT
Created-Local: 2026-12-08 01:28:52 +07

# Task: Reconcile `glm-5.4` Findings for `dao.stream.literal`

Role: DaoStream and Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-08 01:28:52 +07 | Status: active | Rationale: Original author reconciling independent review findings

Working directory: `/Users/sto/workspace/datomworld-dao-stream-literal` (branch `feat/dao-stream-literal`).
Read the independent review findings at `/Users/sto/workspace/datomworld/collab/dao-stream/1796662698000-reviewer-dao-stream-literal.glm-5.4.findings.md` first.

Apply these exact reconciliations across `src/cljc/dao/stream/literal.cljc`, `test/dao/stream/literal_test.cljc`, and `docs/design/dao.stream.literal.md` (and keep `src/dev/jolt_j2_lane.clj` clean). Do NOT commit, merge, or push.

## Required Fixes

1. **P1 #1 — CLJD compilation in `test/dao/stream/literal_test.cljc` (`array-map`)**:
   - `test/dao/stream/literal_test.cljc:125,127` calls `array-map`, which does not exist in pinned `cljd.core`.
   - Replace those two calls with `#?(:cljd (into {} entries) :default (into (array-map) entries))` and `#?(:cljd (into {} (reverse entries)) :default (into (array-map) (reverse entries)))` (or `assoc` over `{}`), preserving strict reader-conditional order `:cljd` -> `:jolt` -> `:clj`/`:default`.

2. **P1 #2 — Document Pinned CLJD Fork `do-read-ctor` Bare-Token EOF Caveat**:
   - Do NOT pad `pr-literal` output with trailing whitespace.
   - In `docs/design/dao.stream.literal.md` (Explicit per-host EDN reading / Portability table / Conformance Checklist), document the pinned `sonwh98/clojuredart` reader caveat (`cljd.reader/do-read-ctor` throws EOF on a bare-token tagged literal ending at EOF such as `"#dao/stream :app/events"`, while `"#dao/stream :app/events "` or `"[#dao/stream :app/events]"` and `"#dao/stream {...}"` succeed): on pinned CLJD, keyword-shorthand strings require a surrounding form or trailing whitespace until upstream `cljd.reader` EOF handling is fixed.
   - In `test/dao/stream/literal_test.cljc`, keep bare-string tests (`"#dao/stream :app/events"`, `"#dao/stream :events"`) on CLJ/CLJS/Jolt, and on `:cljd` test `#dao/stream :app/events` and `#dao/stream :events` inside a vector (`"[#dao/stream :app/events]"`, `"[#dao/stream :events]"`) via `first` so CLJD executes the full reader test path cleanly.

3. **P2 #3 — Jolt 0.8.3 Non-Empty EDN List `{:line :column}` Metadata**:
   - Keep strict metadata rejection in `src/cljc/dao/stream/literal.cljc` (do NOT silently strip `:line :column`).
   - Update `docs/design/dao.stream.literal.md` to record that pinned Jolt 0.8.3 attaches `{:line :column}` metadata to non-empty EDN lists read via `clojure.edn/read-string`, causing strict metadata rejection; portable `#dao/stream` EDN documents should use vectors rather than lists.
   - In `test/dao/stream/literal_test.cljc:138-144`, replace the runtime probe with the pinned expectation: on `:jolt`, assert `(is (= (invalid-data :metadata [:app/list]) (error-data #(host-read printed))))`, and on `:default` assert `(is (= lit (host-read printed)))`. Also keep programmatic `(list ...)` construction + `pr-literal` string emission verified.

4. **P2 #4 & #5 — Explicitly Reject Non-Finite Floats (`NaN`, `##Inf`, `##-Inf`) & Document Numeric Domain**:
   - In `src/cljc/dao/stream/literal.cljc`, explicitly reject non-finite floats (`NaN`, `##Inf`, `##-Inf`) with `:non-inert` on ALL hosts! Check `src/cljc/dao/host/float.cljc` and `src/jolt/dao/host/float.jolt` first to verify whether `dao.host.float/finite?` works across all 4 hosts (`(when (and (float? x) (not (host-float/finite? x))) (invalid! :non-inert path))` or equivalent portable check — also verify negative/positive infinity and `BigDecimal`/`Ratio` aren't broken by calling `float?` + `finite?`).
   - Update `docs/design/dao.stream.literal.md` to explicitly state:
     - Non-finite IEEE floats (`NaN`, `##Inf`, `##-Inf`) are outside the inert domain and rejected on every host (`:non-inert`).
     - Cross-host portable numeric domain consists of integers (within host-safe ranges / EDN integers) and finite IEEE-754 doubles; host-specific EDN numbers (`BigInt` `N`, `BigDecimal` `M`, `Ratio` `a/b`) are supported where the host EDN reader and `dao.jing.cbor` preserve them.
   - Add tests in `test/dao/stream/literal_test.cljc` verifying `##Inf` and `##-Inf` (via `#dao/stream` EDN read AND `stream-literal`) and `NaN` (where constructible) are rejected with `:non-inert`.

5. **P3 Polish & Missing Test Coverage**:
   - **Formatting (`cljstyle`)**: Fix alignment in `literal.cljc:25-27` and remove the extra blank line at `literal_test.cljc:147` (plus ensure clean 2-blank-line spacing per `cljstyle` across both files).
   - **`stream-literal?` (`literal.cljc:129-133`)**: Catch only `ex-info` whose `ex-data` has `(= :invalid-payload (::error (ex-data e)))`; rethrow any unexpected exception instead of swallowing bugs.
   - **`partition-keys` (`literal.cljc:147-157`)**: Check `(when-not (and (map? m) (not (record? m))) (invalid! :expected-keyword-or-qualified-map []))` instead of failing with raw `ClassCastException`. Also treat `nil` options cleanly.
   - **Error messages & docstrings**: Include `cause` and `path` in `invalid!`'s `ex-info` message string, and add concise docstrings to private `read-literal` and `payload`.
   - **Test coverage gaps in `literal_test.cljc`**: Add assertions for:
     - Wrapper metadata rejection: `(with-meta (literal/stream-literal :app/a) {:a 1})` returns `false` from `stream-literal?` and throws `:metadata` from `classify`/`pr-literal`.
     - `{:dao.stream.literal/value nil}` returns `false` from `stream-literal?` and throws `:expected-keyword-or-qualified-map`.
     - `partition-keys` with `nil` options and non-map input (throws `:expected-keyword-or-qualified-map`).
     - Lazy seq rejection (`(map inc [1])`) with `:non-inert`.
     - Nesting depth limit rejection (exceeding `cbor/max-depth`, asserting `:non-inert` and expected path).

## Required Verification Before Reporting
Inside `/Users/sto/workspace/datomworld-dao-stream-literal`, run and report exact outputs/counts:
1. `clojure -M:test -n dao.stream.literal-test`
2. `bb test:jolt-j2-manifest`
3. `bb check:node-discovery`
4. Direct Jolt run (`jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj dao.stream.literal-test`, sourcing `/Users/sto/workspace/datomworld/build/tools/jolt-env.sh` if present or noting if blocked)
5. `clj-kondo` / `cljstyle check` if available in environment
6. `git status --short` and `git diff --stat` (ensure no scratch files or commits exist)

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report changed files, exact test/check outcomes, unresolved concerns, and any incomplete work.
