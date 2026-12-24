Completed-GMT: 2026-12-23 18:27:00 GMT
Completed-Local: 2026-12-24 01:27:00 +0700
Coding-Agent: agy
Model: gemini-4-neon-high
Session-ID: a2a028e2-5111-4f1e-beaa-219b8f0781b6
Reviewed-Commit: 92d186c3904cec05ffb087b68e64f1b3c9547355 (merge of b461ac5914c62187b0c23f05b3b22cfa42b06f13; lineage verified through origin/master 4f93e0c2b233f8aa1f36c3f6b3748c3462490572)
Reviewed-Files:
  - src/cljc/dao/stream/seq.cljc (62 lines; unchanged from 92d186c39 to 4f93e0c2b)
  - test/dao/stream/seq_test.cljc (72 lines at 92d186c39; 71 lines at 4f93e0c2b after A11 & ns consolidation)
  - src/cljc/dao/stream/pipe.cljc (+9/-19 at 92d186c39; consolidated into src/cljc/dao/stream/flow.cljc:1427-1591 at 4f93e0c2b)

# VERDICT: CHANGES-REQUIRED

Forward-fix review (retroactively ratified merge) of `origin/master` commit
`92d186c39` (`b461ac591`) and its lineage through `origin/master` `4f93e0c2b`
against `docs/design/dao.stream.flow.v2.md` (A10 at `638394e37` and current
`4f93e0c2b`, A2, §6, §8), `src/cljc/dao/stream.cljc`,
`src/cljc/dao/stream/memory_log.cljc`, and `src/cljc/dao/stream/flow.cljc`.

Read-only verification executed against the workspace and git history:
- JVM (`clojure -M:test -n dao.stream.seq-test -n dao.stream.pipe-test -n dao.stream.flow-test`):
  47 tests, 400 assertions, 0 failures, 0 errors.
- Jolt (`dao.stream.seq-test` + direct edge-case probes on `dao.stream.seq`):
  4 tests, 58 assertions, 0 failures, 0 errors (`java-iterable` gated `#?(:cljd nil :jolt nil :clj ...)`).
- `clj-kondo` on `src/cljc/dao/stream/seq.cljc` and `test/dao/stream/seq_test.cljc`:
  0 errors, 0 warnings.
- Live JVM and Jolt probes on `dao.stream.seq/from-seq` and `dao.stream.flow/evaluate`
  confirming option handling, refusal behavior, and ingress routing.

---

## Summary

The core `dao.stream.seq/from-seq` constructor is concise, portable across all
four runtimes (no `array-map`, no `dao.stream.flow` dependency, clean reader
conditionals in tests), and faithfully implements the core A10 and A2
semantics:
- **Seqable conversion:** `nil` produces an empty settled stream; vectors,
  lists, lazy seqs, maps (as `MapEntry` pairs), sets (native seq order),
  Java `Iterable`, arrays, and `eduction` convert in `seq` order; `nil`,
  `false`, and duplicate elements are preserved (`(when xs ...)` checks the
  seq cell rather than element truthiness).
- **Lazy realization on append:** `(loop [xs (seq input) n 0] ...)` appends
  `(first xs)` strictly before advancing `(next xs)`, avoids head retention,
  and under `:limit n` stops at the `(n+1)`st element rather than truncating or
  realizing an infinite seq (verifying element `n` is necessary to distinguish
  an exact-length `n`-element seq from an exceeding `(n+1)`-element seq).
- **A2 settlement application:** `signal!` emits the exact A2 settlement record
  (`:dao.stream.flow/stream`, `:dao.stream/identity`,
  `:dao.stream.flow/writer-settled? true`, optional `:dao.stream.flow/fault`)
  matching `flow.cljc:945-949` (`poll-writer`). `settle-owned!` writes that
  record onto a separate temporary `memory-log` control stream (never polluting
  the payload log), reads and verifies it from `:dao.stream/oldest`, then
  owner-closes `writer` via `stream/close!` and closes `settlement` in
  `finally`, including for empty inputs. Per `memory_log.cljc:88-174`, the
  returned closed `MemoryLogHandle` retains full history densely from position
  0, remains replayable from `:oldest`, answers `:dao.stream/end` at tail, and
  refuses late `append!` with `:dao.stream/closed`.
- **Pipe routing behavior identity at `92d186c39`:** At `92d186c39`,
  `pipe/evaluate` retained its `(or (stream/reader? input) (coll? input))`
  guard (`pipe.cljc:296-297`), `streams/signal!` emitted the exact same A2 map
  as the removed private `pipe/signal!`, and `drain-input!` passed `limit = nil`
  for `from-seq` results while preserving `max-drain-reads = 1024` for
  `stream/reader?` inputs. Behavior on all inputs admitted by `92d186c39~1` was
  identical.

However, **2 P1 blocking forward-fix findings** remain live on `origin/master`
(`4f93e0c2b`), plus **1 P2** test-coverage finding and **2 P3** minor notes:

1. **P1-1:** `read-input!` (introduced in `92d186c39`'s `pipe.cljc` dedupe,
   now at `src/cljc/dao/stream/flow.cljc:1448-1455`) wraps `(streams/from-seq input)`
   in a blanket `try/catch` that **swallows `::streams/string-input` and
   `::streams/not-seqable`**. Once A11 removed the `(coll? input)` guard in
   `evaluate`, invalid string and scalar ingress values (`"abc"`, `42`) stopped
   being refused and instead boot/teardown a flow and return
   `{::flow/disposition :partial ::flow/reason :interrupted}` — violating A10
   and contradicting non-ingress stream bindings in the same `:streams` map.
2. **P1-2:** `from-seq` (`src/cljc/dao/stream/seq.cljc:47-49`) uses
   `[input & {:keys [limit] :as opts}]` without validating `opts`: unknown
   option keys (e.g. typo `:limt 100`) are silently ignored (disabling the
   infinite-seq cap and hanging), and odd or non-map trailing args
   (`(from-seq [1 2] :limit)`, `(from-seq [1 2] 5)`) leak raw
   `IllegalArgumentException` (`contains? not supported on type: ...`) instead
   of an explicit `ex-info` refusal on both JVM and Jolt.

---

## Findings

### P0 — None

No data corruption, silent payload drop, A2 schema mismatch, or memory-log
retention violation found in `dao.stream.seq/from-seq`.

---

### P1 — Blocking (Forward-Fix Required)

#### P1-1: `read-input!` swallows `from-seq` A10 type refusals (`::string-input`, `::not-seqable`), converting invalid ingress into `:partial :interrupted`

- **Location:**
  - Introduced at `92d186c39` (`b461ac591`): `src/cljc/dao/stream/pipe.cljc:150-156`
  - Live on `origin/master` (`4f93e0c2b`): `src/cljc/dao/stream/flow.cljc:1448-1455` (and `evaluate` at `flow.cljc:1552-1591`)
- **Cross-references:** `docs/design/dao.stream.flow.v2.md` A10 (*"Strings are
  refused... The dao.stream constructor `from-seq`... refuses non-seqables
  other than nil... Evaluation converts embedded data and ingress data in
  `{:streams declarations}` under §6"*), `src/cljc/dao/stream/flow.cljc:1544-1549`
  (`bind-pipe-stream`), `src/cljc/dao/stream/seq.cljc:50-53`
- **Problem:**
  ```clojure
  (defn- read-input!
    "Realize caller input before publishing any prefix, including lazy collections."
    [input]
    (try
      (if (stream/reader? input)
        (drain-input! input max-drain-reads)
        (drain-input! (streams/from-seq input) nil))
      (catch #?(:cljd Object :clj Exception :default :default) _ nil)))
  ```
  1. In `92d186c39~1`, `pipe/evaluate` rejected non-reader, non-collection
     inputs upfront (`(when-not (or (stream/reader? input) (coll? input)) (reject! ::invalid-input ...))`),
     so `read-input!`'s blanket `try/catch` only caught runtime realization
     failures (e.g., a throwing lazy-seq tail or a throwing reader).
  2. In `92d186c39`, `read-input!` routed non-readers through
     `(streams/from-seq input)` inside that same blanket `catch`. At `92d186c39`,
     the `(coll? input)` guard masked the swallow (while also keeping `nil` and
     Java `Iterable` rejected at `pipe/evaluate` despite A10).
  3. When A11 (`8ab7d30a5`, later consolidated into `flow.cljc` in `a548cdc59`)
     removed `(coll? input)` to admit all A10 seqables, the blanket `catch`
     began silently swallowing `::streams/string-input` and
     `::streams/not-seqable`.
  4. **Verified live on `origin/master` (`4f93e0c2b`):**
     - `(flow/evaluate (flow/pipe "abc" identity :results))`
       => `{:results [], :dao.stream.flow/disposition :partial, :dao.stream.flow/reason :interrupted}`
     - `(flow/evaluate (flow/pipe 42 identity :results))`
       => `{:results [], :dao.stream.flow/disposition :partial, :dao.stream.flow/reason :interrupted}`
     - `(flow/evaluate {:streams {:in "abc"}} (flow/pipe :in identity :results))`
       => `{:in [], :results [], :dao.stream.flow/disposition :partial, :dao.stream.flow/reason :interrupted}`
     - Meanwhile, non-ingress binding `(flow/evaluate {:streams {:results "abc"}} (flow/pipe [1] identity :results))`
       calls `bind-pipe-stream` (`flow.cljc:1549`) outside `try/catch` and throws
       `ex-info {:code :dao.stream.seq/string-input}`!
  5. Invalid ingress types should be refused explicitly per A10 — not silently
     accepted into `boot!`, settled with `{:code ::input-exhausted}`, and
     reported as `:partial :interrupted` as if an owned readable had exhausted
     its poll/drain bound.
- **Required fix:**
  - Validate the ingress `input` in `flow/evaluate` before `boot!` (when it is
    neither a `stream/reader?` nor a declared `spec?` on a keyword head): refuse
    strings (`::streams/string-input`) and non-seqable non-nil values
    (`::streams/not-seqable`) immediately (or call a shared validator in
    `dao.stream.seq`, or rethrow `#{::streams/string-input ::streams/not-seqable}`
    in `read-input!`). Validating before `boot!` is preferred because it avoids
    booting and tearing down a flow on invalid arguments and matches
    `bind-pipe-stream` for downstream declarations.
  - Keep the `try/catch` in `read-input!` strictly for runtime realization /
    reader failures (e.g., `(cons :prefix (lazy-seq (fail)))`, `:throw-cursor`,
    `:throw-next`) so `refused-input-never-publishes-a-prefix` stays intact.
  - Add regression tests verifying that string and non-seqable ingress
    (embedded and `:streams`-declared) are refused with `ex-info` rather than
    returning `:partial :interrupted`.

#### P1-2: `from-seq` silently ignores unknown option keys and throws raw `IllegalArgumentException` on odd/non-map trailing args

- **Location:** `src/cljc/dao/stream/seq.cljc:47-49`
- **Cross-references:** `docs/design/dao.stream.flow.v2.md` A10 (*"Inapplicable
  values ... are refused or conventioned explicitly in the docstring, never
  guessed. Infinite/lazy-unbounded seqs: the constructor realizes on append, so
  the CALLER owns finiteness; an optional `:limit` bound refuses beyond the cap
  rather than hanging."*), `collab/dao-postgraphics/1797927500000-engineer-from-seq.prompt.md`
  (*"Refusals are explicit ex-info with a code"*)
- **Problem:**
  ```clojure
  [input & {:keys [limit] :as opts}]
  (when (and (contains? opts :limit) (not (and (integer? limit) (<= 0 limit))))
    (throw (ex-info "Expected a non-negative integer limit" {:code ::invalid-limit})))
  ```
  1. **Silent ignore of unknown option keys:** `(streams/from-seq [1 2] :limt 1)`
     succeeds silently on both JVM and Jolt. Because `:limit` is the sole safety
     cap preventing hangs on infinite lazy seqs, a misspelled key (e.g.
     `(streams/from-seq (iterate inc 0) :limt 100)` or `:max 100`) silently
     disables the cap and hangs/OOMs instead of refusing.
  2. **Raw host exception on malformed trailing args:** Under Clojure 1.11+
     kwarg destructuring (`seq-to-map-for-destructuring`), a single non-map
     trailing argument is bound directly to `opts` without throwing during
     destructuring; line 48 then crashes inside `(contains? opts :limit)` with a
     confusing host exception and no `ex-info` `:code`.
  3. **Verified live on both JVM and Jolt:**
     - `(streams/from-seq [1 2] :limt 1)` => `[:dao.stream/end [1 2]]` (silent ignore)
     - `(streams/from-seq [1 2] :limit)` => `IllegalArgumentException: contains? not supported on type: clojure.lang.Keyword` (`ex-data` `nil`)
     - `(streams/from-seq [1 2] 5)` => `IllegalArgumentException: contains? not supported on type: java.lang.Long` (`ex-data` `nil`)
- **Required fix:**
  - Take `[input & raw-opts]` and parse/validate options explicitly:
    - Accept empty `raw-opts`, a single map `(and (= 1 (count raw-opts)) (map? (first raw-opts)))`,
      or even-length key/value pairs `(even? (count raw-opts))` converted via
      `(apply hash-map raw-opts)` (never `array-map` — §8 CLJD portability).
    - Refuse any odd/non-map trailing args and any key outside `#{:limit}` with
      `(ex-info "Expected optional :limit" {:code ::invalid-options})`.
    - Retain the existing `::invalid-limit` check when `(contains? opts :limit)`.
  - Add refusal tests in `test/dao/stream/seq_test.cljc` for unknown keys
    (`:limt 1`), odd args (`:limit`), and non-map trailing args (`5`).

---

### P2 — Non-blocking / Recommended Forward-Fix

#### P2-1: Test coverage gaps in `test/dao/stream/seq_test.cljc`

- **Location:** `test/dao/stream/seq_test.cljc:21-71`
- **Problem:**
  1. **No direct test of `streams/signal!` or A2 record shape:** `signal!` is
     public API in `dao.stream.seq:8-15` (used by both `settle-owned!` and
     `flow.cljc:1522`), yet `seq_test.cljc` never asserts the emitted A2 record
     keys/values (both `fault = nil` — verifying `:dao.stream.flow/fault` is
     omitted — and `fault = {:code ::x}` — verifying `:dao.stream.flow/fault`
     is attached).
  2. **No descriptor / `:newest` anchor assertions:** `seq-order-and-settlement`
     never checks `(stream/descriptor-identity-consistent? (stream/descriptor reader))`,
     `(= log/transport-type (get-in (stream/descriptor reader) [:dao.stream/descriptor :dao.stream/type]))`,
     or that minting `:dao.stream/newest` on a settled handle yields
     `:dao.stream/end` on `next`.
  3. **Incomplete refusal & boundary coverage:** Missing checks for empty string
     `""`, non-seqable types beyond `42` (e.g. `:kw`, `false`, a non-seqable
     `deftype`, and a `MemoryLogHandle` itself), empty `{}`/`#{}`/`[]`, and
     `:limit 0` on both `(lazy-seq nil)` (succeeds) and `(iterate inc 0)`
     (refuses after checking 1 element).
  4. **Pipe data-routing branch untested in `seq_test.cljc`:**
     `settled-pipe-input` (`seq_test.cljc:66-71`) passes a pre-built `from-seq`
     handle, which hits `(stream/reader? input)` in `read-input!` rather than
     the `(streams/from-seq input)` branch. Add coverage for `flow/evaluate`
     with A10 data inputs (`nil`, map, set, `Iterable` on `:clj`, and refusal of
     string / non-seqable ingress per P1-1).

---

### P3 — Minor / Informational Notes

1. **JVM `CharSequence` bypass (`src/cljc/dao/stream/seq.cljc:50-53`):**
   On JVM, `(string? (StringBuilder. "ab"))` is `false` while
   `(seqable? (StringBuilder. "ab"))` is `true`, so non-`String`
   `CharSequence` values bypass the string refusal and silently emit characters
   `[\a \b]` (verified live on JVM). If A10 intends to refuse all scalar
   character sequences until a character convention is defined, guard with
   `#?(:cljd (string? input) :jolt (string? input) :clj (instance? CharSequence input) :default (string? input))`;
   otherwise no code change is required if `string?` is the intended boundary.
2. **Collection-input double-buffering & `from-seq` handle bound asymmetry (`src/cljc/dao/stream/flow.cljc:1448-1455`):**
   - Routing collection inputs through `(drain-input! (streams/from-seq input) nil)`
     allocates a temporary memory-log and temporary settlement log, drains into
     a vector, and then copies into the booted ingress log. This preserves
     identical behavior (including zero-prefix publication on throwing lazy
     seqs) and §9 makes no performance claims; noted for awareness only.
   - Passing a pre-built `(streams/from-seq (range 1025))` to `flow/evaluate`
     enters `(stream/reader? input)` and is refused at `max-drain-reads`
     (`1024`), whereas passing `(range 1025)` directly passes `limit = nil` and
     succeeds (verified live on JVM). This is consistent with A3's drain bound
     on caller-owned readables.
