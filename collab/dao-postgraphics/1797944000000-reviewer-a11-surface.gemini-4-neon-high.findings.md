Completed-GMT: 2026-12-23 18:27:29 GMT
Completed-Local: 2026-12-24 01:27:29 +0700
Coding-Agent: agy
Model: gemini-4-neon-high
Session-ID: 92b4ea8c-7685-4c73-88ce-03d4331d92cf
Reviewed-Commit: e562fd4d1f11ab10d633c5806b03bafb8f002478 (origin/master at dispatch; A11 rework 8ab7d30a5 merged at 67746d90f); also cross-checked against a548cdc59a43fb18ec35b68ee57a4d03af212656 (subsequent ns consolidation into dao.stream.flow — A11 body is functionally identical)
Reviewed-Files:
  - src/cljc/dao/stream/pipe.cljc (338 lines at e562fd4d1; consolidated verbatim at src/cljc/dao/stream/flow.cljc:1261-1591 in a548cdc59)
  - test/dao/stream/pipe_test.cljc (435 lines at e562fd4d1)
  - test/yang/postgraphics/stage_test.cljc (233 lines at e562fd4d1)
  - test/dao/stream/seq_test.cljc (72 lines at e562fd4d1)
  - src/cljc/yang/postgraphics/wgpu.cljc (298 lines at e562fd4d1)
Spec-References:
  - docs/design/dao.stream.flow.v2.md (§1, §4, §6, §6.1, §6.2, §7, §7.1, §8, Precedence, A1–A11)
  - docs/design/datom.world.md (Non-Negotiable Invariants)
  - src/cljc/dao/stream/flow.cljc (v1 contract, lines 1–1255)
  - src/cljc/dao/stream/literal.cljc, src/cljc/dao/stream/seq.cljc, src/cljc/dao/stream.cljc, src/cljc/dao/stream/memory_log.cljc

# VERDICT: CHANGES-REQUIRED

Forward-fix review of `origin/master`'s A11 surface rework (`pipe` expression
macro + `evaluate` runtime) against `docs/design/dao.stream.flow.v2.md` §1,
§6, §6.1, §6.2, §7.1, §8, and A9–A11. Strictly read-only static source review
from `origin/master` git objects (zero code edits, zero test runs).

> **Note on concurrent namespace consolidation (`a548cdc59`):** While this
> review ran, `origin/master` advanced from `e562fd4d1` to `a548cdc59`, moving
> `src/cljc/dao/stream/pipe.cljc` verbatim into `src/cljc/dao/stream/flow.cljc`
> (lines 1261–1591). A diff confirms the A11 logic is functionally identical
> across both commits (only namespace/qualified-keyword renames plus CLJS
> `:require-macros` in `flow.cljc:12`). Every finding below cites both
> `pipe.cljc` (`e562fd4d1`) and `flow.cljc` (`a548cdc59`) line numbers for
> direct forward-fix targeting on current `origin/master`.

## Summary

What works cleanly:
- `pipe` never self-executes, never invokes stage bodies at construction, never
  realizes captured lazy sequences, and emits a metadata-free `(-> ...)` list.
- `evaluate` retires all five pre-A11 option keys (`:input`, `:pipe`, `:fns`,
  `:collect`, `:sink`), wires anonymous shared logs between adjacent stages,
  remaps caller names injectively to qualified IDs for v1 `normalize-live`,
  lifts plain unary `fn?` stages under A9 (`:seal`/`:complete` consumed, `nil`
  dropped, `false` preserved), uses `{:fn identity}` (v1 `:result :value`) when
  copying between adjacent keywords (fixing the old A9-wrapped `identity` drop
  bug), and closes `lifecycle`/`settlement` on normal completion or boot error.

However, **2 P0** defects, **6 P1** defects, and **4 P2** issues break core
§1/§6/§6.1/§7.1/A9–A11 requirements and require a forward-fix pass:

- **P0-1**: Missing final name and direct final writer do **not** bind implicit
  `:results` — `(flow/evaluate (flow/pipe [1 2 3] inc))` (the §1 example)
  silently drops all output and returns `{::flow/disposition :complete}`, and a
  direct final writer throws `::invalid-pipe`.
- **P0-2**: Partial returns unconditionally wipe **all** named stream vectors
  to `[]` instead of retaining observed records / accepted prefixes (violating
  §1, §6, §6.1 worked example, and Precedence).
- **P1-1**: `pipe` macro still performs expansion-time `(eval form)` +
  `(intern *ns* sym ...)` on non-AOT JVM — breaking evaluation order, executing
  factories at compile time, mutating `*ns*` globally, breaking `declare`/
  `binding`, and splitting non-AOT JVM from AOT/CLJS/CLJD.
- **P1-2**: Creation spec detection checks raw maps for `:dao.stream/type`
  instead of tagged v1 stream literals (`#dao/stream {...}`), breaking tagged
  literals and misclassifying ordinary ingress map data containing
  `:dao.stream/type`; `transports` also enables evicting `ringbuffer` despite
  §6's complete-retention requirement.
- **P1-3**: Writer-only final sinks are rejected by `borrow`, post-settlement
  delivery + `:sink-fault` + preserved collected vector on sink failure are
  unimplemented, and arbitrary borrowed handles are blindly tagged as
  complete-retention + `:clean-failure? true` memory logs (violating §6 and
  §7.1).
- **P1-4**: Non-ingress A10 seqables are not rejected (silently succeeding when
  upstream emits nothing), handle role resolution does not precede seq
  conversion, and invalid ingress types (`"abc"`, `42`, writer-only handles)
  are swallowed by `read-input!` into `:partial :interrupted`.
- **P1-5**: Repeated logical streams (`{:streams {:a h :b h}}`), reserved v1
  stream namespaces (`dao.stream.flow/*`, `dao.stream.flow.local/*`), and
  `:runtime` / implicit `:results` collisions are not rejected.
- **P1-6**: `:runtime` is never returned (neither on `:complete` nor on
  `::flow/pending`), and pending `close!` teardown discards `(:runtime closed)`
  while unconditionally closing `lifecycle` and `settlement`, leaking resources
  and breaking resumable `close!`.
- **P2-1..P2-4**: Non-deterministic hash-order fault selection across streams
  (and ignored post-pump faults during `close-flow!`), accepted 0-arg
  `(flow/pipe)` / rejected `MultiFn`/`Var` callables, missing `flow/stateful`
  (A9/§6.1/§10) and missing CLJS `:require-macros` in `e562fd4d1`'s
  `pipe.cljc`, and test gaps / assertions pinning broken behavior.

---

## Checklist Verification Matrix

| # | Review Area | Status | Notes |
|---|---|---|---|
| 1 | Macro capture correctness (`flow/pipe`: fn values, keywords as refs, no stage invocation at construction, data-first A10, never self-executes) | **FAIL (P1-1, P2-2, P2-3)** | Never self-executes, keywords pass through, stages not invoked, metadata-free `(-> ...)` list. Fails on expansion-time `eval` + `intern *ns*` (P1-1: wrong eval order, compile-time factory execution, `*ns*` mutation, non-AOT vs AOT/CLJS/CLJD split), 0-arg `(flow/pipe)` accepted (P2-2), and missing CLJS `:require-macros` in `pipe.cljc` at `e562fd4d1` (P2-3, fixed in `a548cdc59`). |
| 2 | Declaration binding (declared/undeclared/auto-anonymous, creation specs, handles, seqables per A10, collisions, reserved names) | **FAIL (P0-1, P1-2, P1-3, P1-4, P1-5)** | Undeclared names auto-resolve to fresh memory logs and adjacent stages get anonymous logs. Fails on implicit `:results` & direct final writer (P0-1), tagged v1 stream literals vs raw map data & evicting ringbuffer (P1-2), writer-only sinks & borrowed handle capability lies (P1-3), non-ingress A10 data & ingress invalid-type swallowing (P1-4), and repeated logical streams / reserved v1 namespaces / `:runtime` collisions (P1-5). |
| 3 | Keyed returns incl. empty vectors on partial & `:runtime` | **FAIL (P0-1, P0-2, P1-6)** | Omits anonymous logs and includes every explicit keyword name. Fails on missing `:results` when final name omitted (P0-1), wiping observed vectors / accepted prefixes to `[]` on `:partial` (P0-2), and omitting `:runtime` on both `:complete` and `::flow/pending` (P1-6). |
| 4 | Fault propagation, sink failure & blocking settlement/teardown | **FAIL (P1-3, P1-6, P2-1)** | Happy-path blocking settlement and stage-exception `:producer-fault` work. Fails on missing `:sink-fault` + post-settlement delivery (P1-3), broken `::flow/pending` teardown & leaked handles on `write-collection!`/pending (P1-6), and non-deterministic multi-stream fault selection + ignored faults during `close-flow!` (P2-1). |

---

## Severity-Ranked Findings

### P0-1 — Missing final name and direct final writer do not bind implicit `:results` (`pipe.cljc:85, 92-95, 312-315`; `flow.cljc:1338, 1345-1348, 1565-1568`)

**Spec (§1, §6):**
- §1 example:
  ```clojure
  (flow/evaluate (flow/pipe [1 2 3] inc))
  ;; => {::engine/disposition :complete :results [2 3 4]}
  ```
- §1: *"A missing final name or direct final writer implies `:results`. Reject collisions, repeated logical streams and reserved v1 names."*
- §6: *"A direct final writer receives the same provisional delivery under the implicit name `:results`."*

**Evidence (`pipe.cljc:85, 92-95, 312-315`):**
```clojure
;; wire
(when-not (or (keyword? x) (fn? x) (map? x))
  (reject! ::invalid-pipe {:position x}))
...
(cond
  (= 1 (count path)) (conj path {:fn identity} (anonymous-id))
  (keyword? (peek path)) path
  :else (conj path (anonymous-id)))

;; evaluate
names (filterv keyword? (rest expr))
ids (zipmap names (repeatedly anonymous-id))
```

**Impact:**
1. Evaluating `(flow/evaluate (flow/pipe [1 2 3] inc))` leaves `names = []` and `ids = {}`, wires an unmapped `(anonymous-id)` egress, and returns `{::flow/disposition :complete}` — **silently dropping all output with no `:results` key**.
2. Evaluating `(flow/evaluate (flow/pipe [1 2 3] inc my-writer))` throws `::invalid-pipe` at `wire` line 85 because a `dao.stream/IDaoStreamWriter` handle is neither keyword, fn, nor map.
3. Because `:results` is never added to `names`, `(flow/evaluate (flow/pipe :results inc))` does not detect the collision between the named ingress `:results` and the implicit final name `:results`.

**Fix:**
- Recognize a trailing `stream/writer?` (not in stage position, after at least one stage) as a direct final writer bound to implicit name `:results`.
- When the final position is a stage (no trailing keyword or writer), append implicit `:results` to `names` and to the wired path.
- Validate duplicate-name collision (e.g. `:results` already present in `names`) after resolving the implicit `:results` name.

---

### P0-2 — Partial returns unconditionally wipe all named stream vectors to `[]`, discarding observed ingress records and accepted prefixes (`pipe.cljc:272-287`; `flow.cljc:1525-1540`)

**Spec (§1, §6, §6.1, Precedence):**
- §1: *"Return each named stream's observed vector, including empty vectors on partial, plus disposition and reason on partial."*
- §6: *"A throwing stage yields `::engine/disposition :partial` and `::engine/reason :producer-fault`. Consumers retain the accepted prefix for inspection only."*
- §6.1 worked example:
  ```clojure
  (flow/evaluate {:streams {:numbers [m1 m2 seal m3]}} pipeline)
  ;; => {::engine/disposition :partial ::engine/reason :producer-fault
  ;;     :numbers [m1 m2 seal m3] :results [[:artifact a] [:diagnostic d]]}
  ```
  *"Accepted publications survive the fault ... Given the expected `a` and `d`, `verdict` returns `:commit` for the first and `:rejected` for the second, despite identical output records."*
- Precedence: *"Preserve v1 publication retry and accepted prefixes."*

**Evidence (`pipe.cljc:272-287`):**
```clojure
records (try
          (when (and ready? pumped? (nil? fault))
            (into {} (for [[name id] ids]
                       [name (observe (get-in rt [:streams id]) (cursors id))])))
          (catch #?(:cljd Object :clj Exception :default :default) _ nil)
          (finally (stream/close! reader)))
...
(if reason
  (assoc (zipmap (keys ids) (repeat [])) ::flow/disposition :partial ::flow/reason reason)
  (assoc records ::flow/disposition :complete))
```

**Impact:**
- Whenever `reason` is non-nil (`:producer-fault`, `:interrupted`, `:sink-fault`, etc.), `evaluate` skips `observe` and overwrites every named stream key with `[]`.
- The spec's phrasing *"including empty vectors on partial"* means keys with zero observed records still appear as `[]` rather than being omitted — **not** that observed ingress records and accepted prefixes are erased.
- In `stage_test.cljc:148`, `expected` (`[[:artifact a] [:diagnostic d]]`) was already accepted on `:results` and `[member seal member]` was written to `:numbers`, yet `evaluate` returns `:numbers [] :results []` (and `pipe_test.cljc:94-95, 133` and `stage_test.cljc:117, 148` assert those wiped empty vectors).

**Fix:**
- Always observe every named stream from its boot cursor (reading up to `::flow/tail-cursor` if settled, or up to `:dao.stream/blocked` / `:dao.stream/end` if unsettled on budget exhaustion, defaulting to `[]` when nothing was published or input was refused before write).
- Preserve those observed vectors in the `:partial` return map alongside `::flow/disposition :partial` and `::flow/reason reason`, so streams with 0 records carry `[]` and streams with accepted publications retain their prefix.
- Update `pipe_test.cljc` and `stage_test.cljc` assertions to match §6.1.

---

### P1-1 — `pipe` macro performs expansion-time `(eval form)` + `(intern *ns* sym ...)` (`pipe.cljc:43-58`; `flow.cljc:1294-1309`)

**Spec (§1, §6.2, `datom.world.md`):**
- §1: *"`flow/pipe` evaluates argument expressions once in order and captures their values. It never invokes stages, realizes a captured sequence, creates streams or runs evaluation."*
- `datom.world.md`: *"Do not introduce hidden global state."*

**Evidence (`pipe.cljc:43-58`):**
```clojure
#?(:clj
   (defmacro pipe
     "Build an inert expression. Closed interpreter forms capture their values
      at macro expansion on the JVM. Locals and cross-compiled forms construct
      values on the target. Only evaluate pumps the pipe."
     [& positions]
     (let [target? (or (:ns &env) (:nses &env) *compile-files*)
           capture (fn [form]
                     (if (or target? (keyword? form)
                             (some #(contains? &env %) (tree-seq coll? seq form)))
                       form
                       ;; Arbitrary closures cannot be embedded in JVM bytecode.
                       (let [sym (with-meta (gensym "pipe_stage__") {:private true})]
                         (intern *ns* sym (eval form))
                         sym)))]
       `(list '~'-> ~@(take 1 positions) ~@(mapv capture (rest positions))))))
```

**Impact:**
1. **Hidden global mutable state:** Every non-AOT JVM macro expansion permanently interns private `pipe_stage__NNNN` vars into `*ns*` that are never reclaimed.
2. **Broken evaluation order & compile-time execution:** Closed expressions in `(rest positions)` execute at macro-expansion time — *before* `(first positions)` and *before* local-referencing forms run at runtime.
3. **Broken factories, direct writers, and conditional branches:** Inside a `defn` or untaken `if` branch, `(flow/pipe :in (make-stage) (make-sink))` executes `(make-stage)` and `(make-sink)` at compile time, and every subsequent runtime call shares the single compile-time instance.
4. **Breaks `declare` and dynamic lookup:** Forward `declare`d stages capture `clojure.lang.Var$Unbound` at expansion time; `binding`/`@atom` factories freeze at compile time.
5. **Cross-runtime semantic split:** `target?` skips `eval`+`intern` under JVM AOT (`*compile-files*`), CLJS (`:ns &env`), and CLJD (`:nses &env`). Consequently `pipe-expansion-captures-values` (`pipe_test.cljc:423-435`) passes only on non-AOT JVM and **fails under JVM AOT**.

**Fix:**
- Replace `pipe`'s body with runtime argument evaluation in order:
  ```clojure
  #?(:clj
     (defmacro pipe
       [& positions]
       `(list '~'-> ~@positions)))
  ```
  Evaluating `(list '-> pos0 pos1 ...)` at construction time evaluates every argument expression once in order, captures fn values without invoking stages, never realizes lazy sequences, creates no streams, never mutates `*ns*`, produces a metadata-free list, and has identical semantics across non-AOT JVM, AOT JVM, CLJS, CLJD, and Jolt.
- Update `pipe-expansion-captures-values` (`pipe_test.cljc:423-435`) to test construction-time value capture (e.g. `def`/`let` a pipe expression, then `with-redefs` the var before `evaluate`, asserting the pipe retains the captured fn value and does not invoke stages at construction).

---

### P1-2 — Creation spec detection inspects raw maps for `:dao.stream/type` instead of tagged v1 stream literals (`#dao/stream {...}`), and exposes evicting ringbuffer (`pipe.cljc:98-112, 160-162, 290-296, 335`; `flow.cljc:1351-1365, 1413-1415, 1543-1549, 1588`)

**Spec (§4 Law 2, §6):**
- §6: *"In declarations use a tagged v1 stream literal for creation specs to distinguish them from ordinary map data. Use finite A10 data only at ingress. A leading map is data. Convert during evaluation."*
- §6: *"Use supported complete-retention creation specs with compatible boundary roles and explicitly available host capabilities."*

**Evidence (`pipe.cljc:98-112, 160-162, 335`):**
```clojure
(defn- spec?
  [x]
  (and (map? x) (contains? x :dao.stream/type)))
...
(defn- transports [bindings]
  ...
  ring/transport-type
  (assoc caps :retention-classes #{:evicting-snapshot :evicting-command-with-reconcile}
         :dao.stream/create ring/create!))
...
(run-booted! booted settlement source (peek path) ids
             (when-not (and (keyword? head) (spec? input)) input))
```

**Impact:**
1. **Tagged v1 stream literals fail:** `(literal/stream-literal {:dao.stream/type :dao.stream/memory-log})` (i.e. `#dao/stream {:dao.stream/type :dao.stream/memory-log}`) wraps the payload under `:dao.stream.literal/value`, so `(spec? binding)` is **`false`**:
   - At ingress (`{:streams {:in (literal/stream-literal ...)}}`), `evaluate` treats the literal wrapper as A10 map data and writes `[:dao.stream.literal/value {...}]` as a record into `:in`.
   - At interior/egress (`{:streams {:mid (literal/stream-literal ...)}}`), `bind-stream` calls `(streams/from-seq binding)` to create a *closed* 1-element log, which `declaration` then borrows as a writer — causing the upstream stage to fault with `:dao.stream/closed`.
2. **Ordinary ingress map data containing `:dao.stream/type` is hijacked:** Passing `{:streams {:in {:dao.stream/type :dao.stream/memory-log}}}` as map data silently empties ingress (`input` becomes `nil` at line 335); passing `{:streams {:in {:dao.stream/type :app/event :x 1}}}` crashes inside `literal/stream-literal` (`::invalid-key` on unqualified `:x`) or `boot!` (`::invalid-transport`).
3. **Evicting transport allowed despite §6 complete-retention rule:** `transports` registers `ring/transport-type` (`:evicting-snapshot`, `:evicting-command-with-reconcile`). If a ringbuffer evicts before `observe` runs, `observe` (`pipe.cljc:249-254`) receives `:dao.stream/gap`, returns `nil`, and converts a `:complete` run into `:partial :producer-fault`.
4. **Uncaught `literal/stream-literal` exception:** Invalid creation spec maps (e.g. with metadata or unqualified keys) throw raw `dao.stream.literal` exceptions from `declaration` (`pipe.cljc:112`) instead of `::invalid-pipe`.

**Fix:**
- Identify creation specs via `(and (literal/stream-literal? x) (= :creation-spec (literal/classify x)))` (extracting `(:dao.stream.literal/value x)` for envelope inspection).
- Reject non-complete-retention creation specs (remove `ring/transport-type` from default batch `transports`, or validate retention is `:complete` and transport is supported).
- Validate spec envelopes and catch literal errors cleanly into `::invalid-pipe`.

---

### P1-3 — Writer-only final sinks, post-settlement delivery, `:sink-fault`, and §7.1 handle restrictions are broken/missing (`pipe.cljc:103-112, 125-162, 257-287`; `flow.cljc:1356-1415, 1510-1540`)

**Spec (§6, §7.1, A4):**
- §6: *"A named final writer requests post-settlement delivery of the collected vector. Preserve that vector under its name even if delivery fails. It records pipeline output, not a receipt. Treat sink records as provisional. Retry only a known-unaccepted retryable item within bounds. Never replay accepted or uncertain writes. Sink failure makes the result partial with reason `:sink-fault`."*
- §7.1: *"Stop and report for unrestricted declarations. A handle alone cannot supply missing reader or writer surfaces, an attachment operation, producer settlement or proof of complete retention. A writer's acceptance need not imply local readability. ... An arbitrary interior handle cannot be promised as the actual topology stream by substituting a copy. ... Reject unsupported combinations explicitly pending a binding decision."*

**Evidence (`pipe.cljc:107-108, 125-162`):**
```clojure
(and (not= :ingress boundary) (stream/writer? binding))
{:dao.stream/type log/transport-type ::borrowed id}
...
(defn- borrow [handle]
  (when-not (and (stream/reader? handle) (stream/writer? handle) (stream/descriptor? handle))
    (reject! ::invalid-handle {}))
  ...)
...
(let [caps {:clean-failure? true :durable-identity? false
            :immediately-readable? true :requires-remote-evidence? false}]
  {log/transport-type
   (assoc caps :retention-classes #{:complete}
          :dao.stream/create (fn [spec]
                               (if-let [id (::borrowed spec)]
                                 (borrow (get bindings id))
                                 (log/create! spec)))) ...})
```

**Impact:**
1. **Writer-only sinks are rejected:** Any egress sink implementing only `IDaoStreamWriter` (without `IDaoStreamReader`/`IDaoStreamDescriptor`) fails `borrow` with `::invalid-handle` (`::boot-failed`). Even `test/yang/postgraphics/stage_test.cljc:25-44` had to wrap its `sink` in `controlled-log` to work around this.
2. **`:sink-fault` does not exist:** When a final writer refuses a write (e.g. `pipe_test.cljc:227-235` `bare-full-is-terminal`, `stage_test.cljc:100-118` `terminal-full`), v1 reports `:producer-fault` and wipes `:results` to `[]` instead of performing post-settlement delivery, preserving the collected vector under its name, and returning `::flow/reason :sink-fault`.
3. **False capability claims on borrowed handles:** `declaration` + `transports` label *every* borrowed read+write+descriptor handle as `:dao.stream/memory-log` with `:retention :complete` and `:clean-failure? true` — even a `RingBufferHandle` or an unreliable custom writer where `:dao.stream/transport-error` is uncertain. Because `:clean-failure?` is hardcoded `true`, v1's `append-class` (`flow.cljc:691`) will **retry uncertain `:transport-error` writes** when `:dao.stream/retry? true`, violating §6 (*"Never replay accepted or uncertain writes"*) and §7.1.
4. **Pre-populated borrowed handles leak prior records:** `run-booted!` (`pipe.cljc:264`) and v1's input ports both start from `:dao.stream/oldest`, so passing a non-empty `MemoryLogHandle` as an interior or egress stream feeds pre-existing records to downstream stages and includes them in `observe`'s returned vector.

**Fix:**
- For a named or direct final writer (`stream/writer?` at egress), run the topology against an internal fresh complete-retention memory log, collect the output vector, and perform bounded **post-settlement delivery** to the writer: retry only `:dao.stream/full` / `:dao.stream/refused` with `:dao.stream/retry? true` (never replay accepted items or uncertain outcomes like `:dao.stream/transport-error` without clean-failure proof); on delivery failure, preserve the collected vector under the sink's name and fold disposition to `:partial` with `::flow/reason :sink-fault`. Never close borrowed handles.
- Per §7.1, explicitly reject unsupported interior handle declarations (or validate empty/complete-retention/capabilities explicitly rather than forging `:dao.stream/memory-log` + `:clean-failure? true`).

---

### P1-4 — Non-ingress A10 data, invalid handle roles, and invalid ingress types are not properly validated (`pipe.cljc:103-112, 194-201, 290-296`; `flow.cljc:1356-1365, 1447-1454, 1543-1549`)

**Spec (§6, A10):**
- §6: *"Resolve handles by declared role before seq conversion. ... Use finite A10 data only at ingress."*
- A10: *"Finite seqables include empty collections and nil. Strings are refused. ... refuses non-seqables other than nil."*

**Evidence (`pipe.cljc:194-201, 290-296`):**
```clojure
(defn- read-input! [input]
  (try
    (if (stream/reader? input)
      (drain-input! input max-drain-reads)
      (drain-input! (streams/from-seq input) nil))
    (catch #?(:cljd Object :clj Exception :default :default) _ nil)))

(defn- bind-stream [id source value]
  ;; Seqables are settled even at a downstream position. A producer that
  ;; tries to append to such a binding sees the normal closed-log fault.
  (if (or (= id source) (spec? value) (stream/writer? value))
    value
    (streams/from-seq value)))
```

**Impact:**
1. **Non-ingress A10 data accepted instead of rejected:** Binding a seqable to `:results` or an intermediate stream (e.g. `{:streams {:results [0]}}`) creates a closed memory log instead of rejecting per §6 (*"Use finite A10 data only at ingress"*). Worse, when the upstream stage emits zero items — `(flow/evaluate {:streams {:results [0]}} (flow/pipe [] inc :results))` — no append occurs, the flow settles `:complete`, and `observe` returns `{:results [0] ::flow/disposition :complete}`!
2. **Handle role not resolved before seq conversion at non-ingress:** A `defrecord` handle (which is `map?` and `seqable?`) implementing only `IDaoStreamReader` (not `IDaoStreamWriter`) bound to `:results` or `:middle` is converted via `streams/from-seq` into a log of its record fields! A `deftype` reader-only handle throws an unwrapped `::streams/not-seqable` exception from `dao.stream.seq`.
3. **Invalid ingress types swallowed into `:partial :interrupted`:** Passing a string (`"abc"`), scalar (`42`), or writer-only handle at ingress throws `::streams/string-input` / `::streams/not-seqable` inside `read-input!`, which catches and swallows all exceptions into `nil`, boots and closes a full v1 runtime, and returns `:partial :interrupted` instead of rejecting the invalid input/handle role.

**Fix:**
- Resolve handle roles (`stream/reader?`, `stream/writer?`, `stream/descriptor?`, `stream/closable?`) and tagged creation specs **before** any seqable check, for every declared position:
  - Ingress: accept `nil`, ended `stream/reader?`, supported complete-retention `#dao/stream` creation spec, or A10 seqable (rejecting strings, non-seqables, and writer-only/non-reader handles explicitly with `::invalid-pipe` / `::invalid-handle` before `boot!`).
  - Interior: accept only undeclared (default memory log) or supported complete-retention `#dao/stream` creation spec (reject seqables and arbitrary handles per §6/§7.1).
  - Egress: accept undeclared (default memory log), supported complete-retention `#dao/stream` creation spec, or `stream/writer?` for post-settlement delivery (reject seqables and reader-only handles).

---

### P1-5 — Repeated logical streams, reserved v1 names, and `:runtime`/`:results` collisions are not rejected (`pipe.cljc:312-323`; `flow.cljc:1565-1576`)

**Spec (§1):**
- *"Reject collisions, repeated logical streams and reserved v1 names."*

**Evidence (`pipe.cljc:312-323`):**
```clojure
names (filterv keyword? (rest expr))
ids (zipmap names (repeatedly anonymous-id))
...
(when-not (and (not-any? #{::flow/disposition ::flow/reason} names)
               (= (count names) (count (distinct names)))
               (= ::flow/ok (::flow/outcome normalized)))
  (reject! ::invalid-pipe {:errors (:errors normalized)}))
```

**Impact:**
1. **Repeated logical streams undetected:** Binding the same handle to two different stream names — e.g. `(flow/evaluate {:streams {:a h :b h}} (flow/pipe :in inc :a inc :b))` — gives `:a` and `:b` distinct `anonymous-id`s with `:mode :create`. v1's `canonicalize` (`flow.cljc:227-230`) keys `:create` entries by `:id`, never sees the shared logical identity, and wires both positions to `h`. Stage 2 reads from `h` and appends back to `h`, creating an uncaught feedback loop that corrupts `h` until `max-pump-steps` exhausts.
2. **Reserved v1 namespaces bypass validation:** Because `pipe.cljc` remaps caller names to `:dao.stream.pipe/stream*` (`:dao.stream.flow.internal/stream*` in `a548cdc59`) before calling `flow/normalize-live`, v1's `reserved?` check (`#{"dao.stream.flow" "dao.stream.flow.local"}`, `flow.cljc:50-52`) never inspects caller names. Names such as `::flow/outcome`, `::flow/pending`, `:dao.stream.flow/foo`, and `:dao.stream.flow.local/bar` are accepted instead of rejected.
3. **`:runtime` collision undetected:** `:runtime` is a reserved return-map key per §1, yet `(flow/pipe :in inc :runtime)` is not rejected.

**Fix:**
- Reject any caller stream name whose namespace is `"dao.stream.flow"` or `"dao.stream.flow.local"` (or `"dao.stream.flow.internal"` / `"dao.stream.pipe"`), as well as `:runtime`.
- Reject duplicate handles / duplicate logical `:dao.stream/identity` values across all bound handles (including ingress reader vs final writer, or multiple declared handles) before `boot!`.
- Run name/collision/declaration validation *before* `bind-stream` and `normalize-live`.

---

### P1-6 — `:runtime` omitted from return map; `::flow/pending` teardown discards runtime and prematurely closes `lifecycle`/`settlement` (`pipe.cljc:257-287, 324-338`; `flow.cljc:1510-1540, 1577-1591`)

**Spec (§1, §6):**
- §1: *"The returned value also carries `:runtime` (the live engine handle) for advanced callers who need a stream's running handle rather than its collected records."*
- §6: *"Release forwarding readers and resume `close!` from the runtime returned on pending. Budget exhaustion forces partial with reason `:interrupted`. Preserve responsibility for unfinished teardown and its resources. Never report successful release while pending."*

**Evidence (`pipe.cljc:268-287, 324-338`):**
```clojure
(when ready? (write-collection! writer values))
(streams/signal! settlement source writer (when-not ready? {:code ::input-exhausted}))
(let [[rt pumped?] (pump runtime)
      ...
      records (try ... (finally (stream/close! reader)))
      closed (close-flow! rt)
      ...]
  (if reason
    (assoc (zipmap (keys ids) (repeat [])) ::flow/disposition :partial ::flow/reason reason)
    (assoc records ::flow/disposition :complete)))
...
(finally
  (stream/close! lifecycle)
  (stream/close! settlement))
```

**Impact:**
1. **`:runtime` is never returned** on either `:complete` or `:partial`.
2. **Broken pending teardown & resource leak:** When `close-flow!` exhausts `max-close-attempts` and returns `{::flow/outcome ::flow/pending :runtime pending-rt}` (which happens in `bounded-pump-and-close` for `n = 2200` at `pipe_test.cljc:394`), `run-booted!` discards `(:runtime closed)` and `evaluate`'s `finally` unconditionally closes `lifecycle` and `settlement`. Any streams still awaiting lifecycle publication or owner close cannot be settled or closed, and no caller can resume `flow/close!`.
3. **Exception path leaks booted runtime:** If `write-collection!` (line 268) or `pump` (line 270) throws before the `try` at line 272, `reader` is never closed and `close-flow!` is never called.

**Fix:**
- Wrap the entire post-`boot!` execution in `try/finally` so `reader` is always released and `close-flow!` runs on abnormal exits.
- Return `:runtime` in the result map (using `(:runtime closed)` when `closed` is `::flow/pending`, and `rt` when settled) and surface pending teardown status/responsibility so callers can resume `flow/close!`.
- Do **not** close `lifecycle` (or `settlement` if still needed) in `finally` when `closed` is `::flow/pending`; transfer or retain responsibility until `close!` reaches `::flow/ok`.

---

### P2-1 — Non-deterministic fault aggregation across streams and ignored faults raised during `close-flow!` (`pipe.cljc:271, 278-284`; `flow.cljc:1524, 1531-1537`)

**Evidence (`pipe.cljc:271, 278-284`):**
```clojure
fault (some #(-> % :disposition ::flow/reason) (vals (:streams rt)))
...
closed (close-flow! rt)
reason (cond
         (= ::gap values) :producer-fault
         (not ready?) :interrupted
         fault fault
         (not (and pumped? (= ::flow/ok (::flow/outcome closed)))) :interrupted
         (or (nil? records) (some nil? (vals records))) :producer-fault)
```

**Impact:**
1. `(vals (:streams rt))` traverses a hash-map keyed by `gensym`-generated IDs in arbitrary order. In a multi-stream pipeline where one stream carries `:producer-fault` and another carries `:upstream-warning` or `:evicted`, `fault` selects non-deterministically instead of applying v1's severity priority (`:producer-fault` > `:evicted` > `:interrupted` > `:upstream-warning`, cf. `flow.cljc:962-971`).
2. `fault` is inspected from `rt` before `close-flow!` runs, so any fault occurring while `close-flow!` drains remaining steps is ignored.

**Fix:**
- Select the highest-priority reason deterministically across topology streams (matching v1 `partial-reason` precedence), and check `(:diagnostics closed)` / `(:runtime closed)` if `close-flow!` encountered a fault.

---

### P2-2 — Zero-arg `(flow/pipe)` and zero-stage pipes silently accepted; `MultiFn` and `Var` callables rejected (`pipe.cljc:64, 85, 92-95, 310`; `flow.cljc:1315, 1338, 1345-1348, 1563`)

**Spec (§1):**
- *"Start with a name or finite data or ended readable. Follow with one or more stages, optionally naming each output."*

**Evidence (`pipe.cljc:64, 85, 92-95, 310`):**
```clojure
(if (and (fn? stage) (not (::flow/reducer (meta stage)))) ...)
...
(when-not (or (keyword? x) (fn? x) (map? x))
  (reject! ::invalid-pipe {:position x}))
...
(= 1 (count path)) (conj path {:fn identity} (anonymous-id))
...
(let [[_ head & positions] expr ...])
```

**Impact:**
1. `(flow/pipe)` produces `'(->)` (count 1, no input, no stages). `evaluate` destructures `head = nil` and `wire` inserts a synthetic `{:fn identity}` stage, silently succeeding (`pipe_test.cljc:365`). Same for 0-stage `(flow/pipe :in)` and `(flow/pipe [1 2 3])`.
2. `lower-stage` and `wire` test `fn?` rather than v1's `callable?` (`(and (ifn? x) (not (or (coll? x) (keyword? x) (symbol? x))))`, `flow.cljc:136-138`), rejecting `defmulti` (`MultiFn`) and `#'var` callables with `::invalid-pipe`.

**Fix:**
- Reject `(<= (count expr) 1)` (missing head) and pipelines with zero stages per §1 (or if explicit copy pipes like `(flow/pipe :a :b)` are intentionally retained, at minimum reject empty `(flow/pipe)` and single-element `(flow/pipe x)`).
- Use v1's `callable?` predicate instead of `fn?` in `wire` and `lower-stage`.

---

### P2-3 — `flow/stateful` (A9, §6.1, §10) is missing; CLJS `:require-macros` missing in `pipe.cljc` at `e562fd4d1` (`pipe.cljc:1-10`)

**Spec (§1, §6.1, §10, A9):**
- A9: *"Use `(flow/stateful reducer init)` for stateful or aggregating stages."*
- §6.1 & §10: `(def render (flow/stateful yang.postgraphics.wgpu/transform {:generation g :pins pins :members [] :bytes-used 0}))`

**Evidence:**
- Neither `pipe.cljc` (`e562fd4d1`) nor `flow.cljc` (`a548cdc59`) defines `stateful`. Callers (`wgpu.cljc:277`, `pipe_test.cljc:61`) have to construct raw v1 stage maps `{:fn ... :reducer true :result :control :init ...}`.
- At `e562fd4d1`, `pipe.cljc:1-10` omits `#?(:cljs (:require-macros [dao.stream.pipe]))` (forcing `pipe_test.cljc:12` to add `:require-macros` manually while `stage_test.cljc` and `seq_test.cljc` omit it). Note: `a548cdc59` fixed the `:require-macros` self-require in `flow.cljc:12`.

**Fix:**
- Define `(defn stateful [reducer init] {:fn reducer :reducer true :result :control :init init})` (validating `callable?` on `reducer`) in `dao.stream.flow` (`a548cdc59`) and adopt it in tests/examples.

---

### P2-4 — Test suite omits core A11 contract cases and actively asserts broken behavior (`pipe_test.cljc`, `stage_test.cljc`)

**Pinned wrong assertions to fix alongside implementation:**
- `pipe_test.cljc:94-95, 133` and `stage_test.cljc:117, 148`: assert `(= [] (:results ...))` (and `(:numbers ...)`) on `:partial :producer-fault` where records were accepted (contradicts §6.1 / P0-2).
- `pipe_test.cljc:235` and `stage_test.cljc:114`: assert `:producer-fault` instead of `:sink-fault` on final-writer failure (P1-3).
- `pipe_test.cljc:365`: asserts `(pipe/evaluate (pipe/pipe))` succeeds (P2-2).
- `pipe_test.cljc:367-368`: asserts `{:streams {:results [0]}}` runs to `:partial :producer-fault` instead of being rejected at declaration binding (P1-4).
- `pipe_test.cljc:423-435`: pins expansion-time `eval`+`intern` (`with-redefs` defeat), which fails under JVM AOT / CLJS / CLJD (P1-1).

**Missing test coverage to add:**
1. `(flow/evaluate (flow/pipe [1 2 3] inc))` returning `:results [2 3 4]` and collision rejection for `(flow/pipe :results inc)` (P0-1).
2. Direct final writer `(flow/pipe [1 2 3] inc sink)` delivering under implicit `:results` (P0-1, P1-3).
3. Writer-only sink (`IDaoStreamWriter` alone) with retryable `:full` + terminal failure -> `:partial :sink-fault` with preserved collected `:results` vector and no replay of accepted/uncertain writes (P1-3).
4. Tagged `#dao/stream` creation spec literals in `:streams`, ordinary map data containing `:dao.stream/type` at ingress, and rejection of evicting ringbuffer specs (P1-2).
5. Rejection of non-ingress seqables (including with empty ingress `[]`), writer-only ingress handles, string/scalar ingress, repeated logical streams (`{:a h :b h}`), reserved `dao.stream.flow/*` and `dao.stream.flow.local/*` names, and `:runtime` name collision (P1-4, P1-5).
6. `:runtime` returned on `:complete` and resumable `flow/close!` from returned `:runtime` when `bounded-pump-and-close` (`n = 2200`) hits `::flow/pending` without prematurely closing `lifecycle`/`settlement` (P1-6).
7. `flow/stateful` and `defmulti`/`#'var` callable stages (P2-2, P2-3).
