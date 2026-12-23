Completed-GMT: 2026-12-22 08:27:33 GMT
Completed-Local: 2026-12-22 15:27:33 +0700
Coding-Agent: agy
Model: gemini-4-neon-high
Session-ID: 585c564a-9184-4d83-8c13-a83abe3e3f28
Reviewed-Commit: cc3e53cad77da2c4a5edc37d634e3f4a85eae9fc (origin/feat/dao-stream-pipe)
Reviewed-Files:
  - src/cljc/dao/stream/pipe.cljc (300 lines)
  - test/dao/stream/pipe_test.cljc (340 lines)

# VERDICT: CHANGES-REQUIRED

Cross-family independent review (Gemini family reviewing qwen implementation +
orchestrator interleave fix) against `docs/design/dao.stream.flow.v2.md`
(RATIFIED-WITH-AMENDMENTS A1–A8), the Architect ruling
(`1797917000000-architect-flow-v2-pipe-spec-ruling.qwen4-max.findings.md`),
`src/cljc/dao/stream/flow.cljc`, `src/cljc/dao/stream/memory_log.cljc`, and the
verbatim prior spec-review corrections
(`1797914376161-stream-engineer-wgpu-dao-stream-flow.spec-review.gpt-6.2-sol.findings.md`).

Static source review only (read-only; no working-tree edits or test execution).

## Summary

The core architecture is solid and faithful to the ratified v2 boundary: v1
stays frozen (0 edits outside the two new files), input settlement is properly
internalized via the settlement stream without calling `close!` on the ingress
writer (A2), the orchestrator's `interleave` replacement in `surface` is
correct for all `n >= 1`, payload agnosticism and portability rules hold cleanly
(no domain keys, no `:on-end`, no commitment gate in core, no `array-map`, no
collection metadata), and the return map keys match A4 exactly.

However, **3 P1 bugs** in `pipe.cljc` (refused infinite/blocked readables still
pumping 1024 items through the pipeline and delivering them to `:sink`; an
off-by-one bound check falsely refusing valid 1024-item finite readables; and
post-`boot!` resource leaks / unguarded caller-reader exceptions) plus **2 P2
issues** (`close-flow!` clobbering `:runtime` on `::flow/pending` exhaustion,
and weakened/missing tests vs the ratified brief and verbatim retry
corrections) require a targeted fix pass before landing.

---

## Severity-Ranked Findings

### P0 — None

No P0 findings. Happy-path execution, SIGPIPE-style `:partial :producer-fault`
propagation, v1 immutability, payload agnosticism, and the `surface`
n-stage expansion are all sound.

---

### P1-1 — Refused infinite/blocked readable (`ended? = false`) still pumps up to 1024 items through all stages and delivers them to `:sink` (`pipe.cljc:117-140, 273-288`)

**Evidence:**
- `pipe.cljc:273-277`: `drain-input!` appends up to `max-drain-reads` (1024)
  items directly into the ingress `writer` before returning `false` on an
  infinite or live/blocked readable.
- `pipe.cljc:276-277`: `run` signals settlement with `{::flow/fault {:code ::input-exhausted}}`,
  then unconditionally invokes `(pump (:runtime booted))`. Because
  `:dao.stream.pipe/in` is a `:complete`-retention `memory-log`, `flow/step!`
  (`flow.cljc:815-824`) reads and invokes every stage on **all 1024 buffered
  items** before reaching `:dao.stream/end` and faulting downstream on the
  partial ingress disposition.
- `pipe.cljc:279, 288`: `drain-egress` collects all 1024 produced records into
  `out`, and `(when (and sink (seq out)) (deliver! sink out))` unconditionally
  appends all 1024 records from the refused infinite/blocked readable into the
  caller's `:sink`.
- Secondary failure mode: if a stage emits multiple records per item or sets a
  low `:max-events-per-tick` (e.g. `1`), pumping 1024 refused items can burn
  both `max-pump-steps` and `max-close-attempts` and fail to reach
  `::flow/outcome ::flow/ok`.

**Spec impact (A3):**
A3 requires that an infinite or live/blocked readable that does not reach
`:dao.stream/end` within bounds is refused as out of contract ("if exhausted,
`run` forces `close!` and returns `:partial` with `:reason :interrupted`").
Executing the pipeline on 1024 refused items and writing them to `:sink`
defeats refusal. (Note: `pipe_test.cljc:274-299` missed this because it never
asserts `(:out result)` or `(::flow/outcome result)` on `infinite-readable-is-refused`.)

**Required fix:**
Buffer bounded reads from the caller's readable into a local vector *before*
writing to ingress (the memory footprint is identical to buffering in the
in-memory `memory-log` ingress, bounded by `max-drain-reads`). Only write the
collected items to ingress when `:dao.stream/end` is reached. On refusal
(`ended? = false`), write **0** items to ingress, signal the external fault on
empty ingress, skip `pump` and `deliver!`, close the egress reader, run
`close-flow!` (which settles immediately with `::flow/ok`), close `lifecycle`
and `settlement`, and return `{::flow/disposition :partial ::flow/reason
:interrupted :out [] ::flow/outcome (::flow/outcome closed) :runtime ...}`.

---

### P1-2 — Off-by-one in `drain-input!` falsely refuses a valid finite closed readable of exact length `max-drain-reads` (1024) (`pipe.cljc:125-135`)

**Evidence:**
```clojure
          :dao.stream/ok
          (let [append (stream/append! writer (:dao.stream/value r))]
            (when-not (= :dao.stream/ok (:dao.stream/outcome append))
              (reject! ::input-write-failed {:result append}))
            (if (>= (inc reads) max-drain-reads)
              false
              (recur (:dao.stream/cursor r) (inc reads) 0)))
          :dao.stream/end true
```
On the 1024th item (`reads = 1023`), `(>= (inc 1023) 1024)` evaluates to `true`
and returns `false` **without polling `stream/next` to observe `:dao.stream/end`**.
A finite, closed `memory-log` containing exactly 1024 items is therefore
falsely refused as `:partial :interrupted` (effective limit is 1023, not 1024).

**Required fix:**
Check `(>= reads max-drain-reads)` *before* accepting/recording the item on
`:dao.stream/ok`. That way items `0..1023` recur up to `reads = 1024`, the next
`stream/next` observes `:dao.stream/end` -> `true` for an exact-1024 finite
stream, and a 1025th `:dao.stream/ok` cleanly returns `false` without
accepting an extra item.

---

### P1-3 — Post-`boot!` resource leak and unguarded caller-reader exceptions (`pipe.cljc:117-140, 260-283`)

**Evidence:**
1. `pipe.cljc:260-271`: `settlement` and `lifecycle` logs are allocated *before*
   `flow/normalize` and `flow/boot!`, and are never closed when `reject!` throws
   `::invalid-pipe` or `::boot-failed`.
2. `pipe.cljc:122-140, 273-275`: After `flow/boot!` has already created all
   topology streams and boundary handles, `drain-input!` calls
   `(stream/cursor reader :dao.stream/oldest)` and `(stream/next reader cursor)`
   with **no `try/catch`** (contrast `deliver!` at `pipe.cljc:214-216` and
   `attempt` at `flow.cljc:461-464`) and throws `::input-cursor-failed` on
   non-`:ok` cursor outcomes (inconsistent with `stream/next` errors returning
   `false`). If `cursor` fails, `reader` throws, or a lazy `input` collection
   throws in `write-collection!`, `run` exits without closing `(:reader egress)`,
   without calling `signal!` / `close-flow!`, and without closing `lifecycle` or
   `settlement`, leaking all booted flow resources open.
3. `pipe.cljc:128`: `drain-input!` does not validate `(stream/valid-outcome?
   :next r)` on `:dao.stream/ok` (contrast `flow.cljc:815`), so a malformed
   `:ok` outcome missing `:dao.stream/cursor` or `:dao.stream/value` is accepted
   as `nil`.

**Required fix:**
- Run `(flow/normalize (surface pipe))` before allocating `settlement` and
  `lifecycle`, and close `settlement`/`lifecycle` if `boot!` fails.
- Drain the caller's readable (with `try/catch` around `cursor` and `next`, and
  `stream/valid-outcome? :next r` validation) *before* `boot!` (or wrap the
  post-`boot!` body in cleanup that signals fault, closes `(:reader egress)`,
  runs `close-flow!`, and closes `lifecycle`/`settlement` on any exception).

---

### P2-1 — `close-flow!` overwrites `(:runtime result)` with stale pre-call `rt` on `::flow/pending` exhaustion (`pipe.cljc:195-201`)

**Evidence:**
```clojure
(defn- close-flow!
  [runtime]
  (loop [rt runtime attempts max-close-attempts]
    (let [result (flow/close! rt)]
      (if (or (= ::flow/ok (::flow/outcome result)) (zero? attempts))
        (assoc result :runtime rt)
        (recur (:runtime result) (dec attempts))))))
```
- When `flow/close!` returns `{::flow/outcome ::flow/ok :diagnostics ...}`
  (`flow.cljc:1254`), `:runtime` is absent, so `(assoc result :runtime rt)` is
  appropriate.
- When `(zero? attempts)` and `flow/close!` returned
  `{::flow/outcome ::flow/pending :runtime rt-newer :diagnostics ...}`
  (`flow.cljc:1255`), `(assoc result :runtime rt)` **clobbers `(:runtime result)`**
  with the stale `rt` from *before* the final `flow/close!` call.

**Required fix:**
```clojure
(cond
  (= ::flow/ok (::flow/outcome result)) (assoc result :runtime rt)
  (<= attempts 1) result
  :else (recur (:runtime result) (dec attempts)))
```

---

### P2-2 — Test adequacy gaps vs ratified brief and verbatim prior-review corrections (`pipe_test.cljc`)

The 8 tests cover the two consumer shapes and basic happy/fault paths well, but
several requirements from the ratified brief and the verbatim prior spec review
(`1797914376161-...spec-review.gpt-6.2-sol.findings.md`) are weakened or absent:

1. **Backpressure retry weakened (`pipe_test.cljc:156-223, 312-325`)**:
   - Prior review §3 (binding verbatim): *"Across **at least two failed** ...
     attempts assert stable committed cursor/state, identical pending ...,
     accepted prefix count one ... A separate bare-full case should fault
     **with an accepted prefix**."*
   - `full-sink` (`pipe_test.cljc:175-178`) `dissoc`s after **1** refusal, so
     multiple consecutive retryable refusals (`retries = 0 -> 1 -> 2 -> ok`) are
     never exercised.
   - `sink-output-mode-and-failure-folding` (`pipe_test.cljc:312-325`) refuses
     record 0 immediately, so bare `:full` faulting *after an accepted prefix*
     (e.g. record 0 accepted into sink, record 1 bare `:full` -> sink holds
     `[1]`, `:out` holds `[1 2]`, `:disposition :partial`, `:reason :sink-fault`,
     zero commit) is untested.
   - Retry exhaustion (`> max-sink-retries` persistent `{:dao.stream/outcome
     :dao.stream/full :dao.stream/retry? true}`) -> `:partial :sink-fault`, and
     throwing sink -> `:partial :sink-fault`, are untested.
2. **Infinite / blocked readable refusal incomplete (`pipe_test.cljc:274-299`)**:
   - Does not assert `(= ::flow/ok (::flow/outcome result))` or `(= [] (:out
     result))` (which masked P1-1) and does not test refusal with `:sink` (zero
     writes to sink).
   - **Open/blocked `memory-log` readable** (explicitly cited in A3;
     `max-blocked-polls` branch at `pipe.cljc:136-139`) has zero test coverage.
   - Boundary test for an exact `max-drain-reads` (1024-item) finite closed
     readable (which catches P1-2) is absent.
3. **Commitment gate uses superset check instead of exact multiset (`pipe_test.cljc:28-36, 79-108`)**:
   - Line 34 `(<= n (get have record 0))` commits even if extra unexpected or
     duplicate records are present in `:out` (prior review §1 requires *exactly
     one* expected pair; A7 requires the expected record multiset). Use exact
     multiset equality `(= (frequencies (:out result)) (frequencies expected))`.
   - `renderer-shaped-consumer-gate` omits empty-input `[]` -> `:complete` +
     `[]` + `:premature-end`, and trailing `:seal` (`[:a :seal :seal]`) ->
     `:partial :producer-fault` + zero commit.
4. **Untested `pipe.cljc` branches**:
   - **`pump` budget exhaustion** (`pumped? = false` -> `:partial :interrupted`)
     and **`close-flow!` resuming from `::flow/pending`** (easily exercised via
     `{:fn 'app/id :max-events-per-tick 1}` with >1025 items — which also forces
     `flow/close!` to return `::flow/pending` across 64-step batches).
   - **Host-owned `lifecycle` log closure**: never directly asserted (can check
     `(= :dao.stream/closed (:dao.stream/outcome (stream/append! (:lifecycle
     (:runtime result)) :probe)))`).
   - **Validation and inertness rejection**: no tests for `::invalid-pipe`
     (empty `(list '->)`, bad stage), `::invalid-output-mode` (both/neither
     `:collect`/`:sink`), `::invalid-input`, `::boot-failed` (missing `:fns`),
     or collection metadata rejection (e.g. metadata on `:init` or `:pipe`).

---

### P3 — Minor Polish & Non-Blocking Notes

1. **Outer `:pipe` list metadata silently stripped (`pipe.cljc:71-106`)**:
   `surface` constructs a fresh `(apply list '-> positions)` without checking
   `(nil? (meta pipe))`. Nested metadata inside stage maps or `:init` is caught
   by `flow/normalize`'s `inert!`, but metadata on the outer `:pipe` list itself
   is silently dropped instead of rejected. Checking `(nil? (meta pipe))` in
   `stage-list?` aligns with §8 ("No collection metadata anywhere") and v1's
   strict `::flow/metadata` rejection.
2. **Unknown `opts` keys / non-map `opts` not rejected upfront (`pipe.cljc:252`)**:
   Destructuring `{:keys [input pipe fns collect sink]}` silently ignores
   unknown keys (e.g. obsolete `:outputs` or misspelled `:inputs`/`:fn`).
   Validating `(map? opts)` and checking allowed keys `#{:input :pipe :fns
   :collect :sink}` matches `flow.cljc`'s `fields!` hygiene.
3. **Loop-bound off-by-one in `pump` and `close-flow!` (`pipe.cljc:172-180, 197-201`)**:
   Checking `(zero? steps)` / `(zero? attempts)` after executing the body runs
   1025 steps (`max-pump-steps = 1024`) and 17 close attempts
   (`max-close-attempts = 16`). Checking `(<= steps 1)` / `(<= attempts 1)`
   makes the documented bounds exact.
4. **Cross-runtime lane execution pending**:
   Per the commit message and handback log, only CLJ tests have been executed so
   far (`pipe-test` 8/76, `flow-test` 27/211). Static portability audit is
   clean, but CLJS (`shadow-cljs`), CLJD (`cljd_agg.clj`), and Jolt (when
   available) should be run after the fixes above.

---

## Checklist Verification Summary

1. **Ratified-spec fidelity (A1–A8)**:
   - A1 (stage-only `(-> stage*)` expansion, boundary + anon memory-logs, no `attach!`): **PASS**.
   - A2 (internalized settlement stream `{::flow/stream :dao.stream.pipe/in :dao.stream/identity ... ::flow/writer-settled? true}`, never calls `close!` on ingress writer or topology streams, closes egress reader + host-owned `lifecycle`/`settlement` separately): **PASS** (except leak on post-`boot!` exception — P1-3).
   - A3 (collection shorthand + finite owned readable, never writes/closes caller readable, refuses infinite/blocked): **PARTIAL** — P1-1 (refused readable still pumps & sinks 1024 items) and P1-2 (off-by-one rejects valid 1024-item readable).
   - A4 (collect-or-sink per call, post-settlement sink copy with failure folding, termination predicate = terminal interpreters + all stream dispositions + not `:busy?`, pinned return map `{::flow/disposition ::flow/reason :out ::flow/outcome :runtime}`): **PASS** on structure/keys; **PARTIAL** on `close-flow!` pending `:runtime` (P2-1) and sink copy after refused input (P1-1).
   - A5–A8 (single-pipe only, no `defstage`, explicit `:fns`, single-stream two-kind consumer pattern in tests): **PASS**.
2. **Semantics**:
   - Backpressure retry (`:dao.stream/full :dao.stream/retry? true` vs terminal bare `:full` in `deliver!`): **PASS** in `pipe.cljc:221-227` (test coverage gaps in P2-2).
   - Fault path (`:partial :producer-fault`, provisional `:out`, zero commit by consumer gate): **PASS**.
   - Bounded pumping + `close!` resume on `::flow/pending`: **PARTIAL** (P2-1 clobber + untested).
   - Host-owned logs closed separately: **PASS** on normal path (P1-3 leak on exception path).
3. **The `interleave` fix (`pipe.cljc:83-106`)**: **PASS**.
   - Verified by induction for `n = 1` (`[in s0 out]`, count 4), `n = 2` (`[in s0 anon s1 out]`, count 6), `n = 3` (`[in s0 anon s1 anon s2 out]`, count 8), and general `n >= 1` (`2n + 2` elements, always even `>= 4`, `n - 1` distinct anonymous memory-log specs, trailing `:dao.stream.pipe/out`). `n = 0` rejected upfront by `stage-list?`.
   - Full sweep of `pipe.cljc` for other seq-emptiness hazards (`rest`/`seq`/`first`/`next`/`doseq`/`every?`/`count`/`nth`): **none found**.
4. **Payload agnosticism**: **PASS**. Zero domain keys, zero `:on-end` or interpreter hooks, zero commitment-gate logic in `pipe.cljc`. Consumer gate lives strictly in `pipe_test.cljc` (A7 single-stream two-kind pattern).
5. **Portability**: **PASS** (static). Zero `array-map`, zero collection metadata in either file, programmatic `(list '-> ...)` throughout, sole reader conditional `#?(:cljd Object :clj Exception :default :default)` matches `flow.cljc`/`literal.cljc`. (Outer `:pipe` metadata check noted in P3-1.)
6. **Test adequacy vs ratified brief**: **CHANGES-REQUIRED** (P2-2).
