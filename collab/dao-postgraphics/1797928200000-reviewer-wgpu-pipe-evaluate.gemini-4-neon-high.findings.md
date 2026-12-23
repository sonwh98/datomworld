Completed-GMT: 2026-12-23 14:25:00 GMT
Completed-Local: 2026-12-23 21:25:00 +0700
Coding-Agent: agy
Model: gemini-4-neon-high
Session-ID: 84003a59-571a-4e2b-af59-6188199f7e67
Reviewed-Commit: 3e6c5f8f7341307d5e408499ab5ca79928e39da4 (origin/feat/dao-stream-pipe)
Reviewed-Files:
  - src/cljc/yang/postgraphics/wgpu.cljc (309 lines; +59/-59 vs 1674db6c8)
  - test/yang/postgraphics/stage_test.cljc (144 lines; +115/-58 vs 1674db6c8)

# VERDICT: CHANGES-REQUIRED

Cross-family independent review (Gemini family reviewing codex implementation)
against `collab/dao-postgraphics/1797924000000-engineer-wgpu-pipe-evaluate.prompt.md`,
`docs/design/dao.stream.flow.v2.md` (A1–A9 + §6.1/6.2), the verbatim prior
spec-review corrections
(`collab/dao-postgraphics/1797914376161-stream-engineer-wgpu-dao-stream-flow.spec-review.gpt-6.2-sol.findings.md`),
`src/cljc/dao/stream.cljc`, `src/cljc/dao/stream/flow.cljc`, and
`src/cljc/dao/stream/pipe.cljc`.

Read-only review of `origin/master...origin/feat/dao-stream-pipe` (head
`3e6c5f8f7`). Verified test execution in an isolated `/tmp` classpath overlay
without modifying the workspace:
- JVM (`yang.postgraphics.stage-test`, `yang.postgraphics.wgpu-test`,
  `dao.stream.pipe-test`, `dao.stream.flow-test`): 52 tests, 513 assertions,
  0 failures, 0 errors.
- Jolt (`yang.postgraphics.stage-test`): 7 tests, 81 assertions, 0 failures,
  0 errors.
- `clj-kondo`: 0 real warnings/errors on both delivery files.

## Summary

The core production migration in `src/cljc/yang/postgraphics/wgpu.cljc` is
clean, minimal, and faithful to the A6/A8/A9 contract: `yang.stage`,
`open-stage`, `advance`, `:status :end` interception, `:outbox` injection, and
`:prepared` buffering are completely retired; `transform` preserves every
validation check and exact evaluation order from baseline `wgpu.cljc:225–270`
and emits single-stream tagged records `[[:artifact a] [:diagnostic d]]` at
`:seal`/`:complete` without `::flow/halt`; `stage` exposes the A9 reducer
escape hatch (`:reducer true :result :control`); `evaluate` delegates cleanly
to `pipe/evaluate`; and the diff strictly respects the two-file scope with zero
impact on `catalog.cljc`, `wgpu_test.cljc`, `flow.cljc`, `pipe.cljc`,
`yang.stage.cljc`, or `docs/design/dao.postgraphics.v11.md`.

However, **3 P1 findings** (a schema-invalid `:dao.stream/gap` fixture that
bypasses gap handling via `valid-outcome?` failure and drops baseline
anchor/no-adoption checks; missing terminal bare-`:full` test and missing
reducer invocation count under retryable backpressure; and missing provisional
output assertions + missing trailing `:complete` case on `finite-tail`) plus
**2 P2 findings** (`wgpu/evaluate` overwriting caller `:fns` binding for
`'yang.postgraphics.wgpu/transform`, and unverified `:mesh`/`:diagnostic`/
`:output` payload values) violate the verbatim prior spec-review corrections
and Checklist items 2 and 5. All fixes are small and strictly within the two
authorized files.

---

## Findings

### P0 — None

No critical correctness, data-loss, scope-creep, or contract-breaking defects
found in the production migration.

---

### P1 — Blocking

#### P1-1: `lossless-gap` returns a schema-invalid `:dao.stream/gap` outcome (missing `:dao.stream/cursor`) and drops anchor / no-adoption / reason assertions

- **Location:** `test/yang/postgraphics/stage_test.cljc:116–124`
- **Cross-references:** `src/cljc/dao/stream.cljc:121`,
  `src/cljc/dao/stream/pipe.cljc:124–136`,
  `1797914376161...spec-review.gpt-6.2-sol.findings.md` §3,
  `docs/design/dao.stream.flow.v2.md` A8(d), baseline `stage_test.cljc:72–78`
- **Problem:**
  ```clojure
  (deftest lossless-gap
    (let [reader (reify stream/IDaoStreamReader
                   (cursor [_ anchor] {:dao.stream/outcome :dao.stream/ok :dao.stream/cursor anchor})
                   (next [_ _] {:dao.stream/outcome :dao.stream/gap}))
          result (run-pipe reader)]
      (is (= :partial (::flow/disposition result)))
      (is (empty? (:commits (consume result))))))
  ```
  1. In `src/cljc/dao/stream.cljc:121`, `outcome-required-keys` specifies
     `[:next :dao.stream/gap] #{:dao.stream/cursor}`. Because the fixture
     returns `{:dao.stream/outcome :dao.stream/gap}` **without**
     `:dao.stream/cursor`, `(stream/valid-outcome? :next r)` in
     `dao.stream.pipe/drain-input!` (`pipe.cljc:124`) returns **`false`**.
     Execution never enters `(case (:dao.stream/outcome r) ...)` — the test is
     accidentally exercising malformed-outcome rejection rather than
     `:dao.stream/gap` refusal.
  2. Compared to baseline `stage_test.cljc:77–78` and the verbatim prior-review
     correction (*"For gap, return a valid successor cursor with
     `:dao.stream/gap` (`dao/stream.cljc:121`). Assert oldest anchor requested,
     no adoption, stage fault outcome `:dao.stream/gap`, no data and both
     partial."*), the test dropped the `:dao.stream/oldest` anchor check and
     omits assertions on no adoption (`next` called once — successor cursor
     never read), `(= [] (:out result))`, and `(::flow/reason result)`.
- **Required fix:**
  - Return a valid successor cursor in `next`:
    `{:dao.stream/outcome :dao.stream/gap :dao.stream/cursor :after-gap}`.
  - Record requested anchor(s) and `next` cursor(s); assert
    `(= [:dao.stream/oldest] @anchors)` and `(= [:dao.stream/oldest] @reads)`
    (proving oldest anchor was requested and `:after-gap` was NOT adopted).
  - Assert `(= :partial (::flow/disposition result))`,
    `(= :interrupted (::flow/reason result))` (pipe's A3/A4 refusal reason when
    `drain-input!` halts on gap before entering flow), `(= [] (:out result))`,
    and `(= {:verdict :partial :commits []} (consume result))`.
  - *(Optional strengthening, recommended)*: Because `pipe/evaluate` drains
    external readables before booting flow (`pipe.cljc:124–137, 214–219`), a
    companion check verifying `flow/normalize` on `gpu/stage` (or a direct
    1-stage `flow/boot!` gap check) also proves flow-level
    `:retention :complete` / `:gap-policy :halt` (`::flow/outcome :dao.stream/gap`).

#### P1-2: Missing terminal bare-`:full` case and missing reducer invocation count in `lossless-output`

- **Location:** `test/yang/postgraphics/stage_test.cljc:38–55`
  (paired with `src/cljc/yang/postgraphics/wgpu.cljc:289`, see P2-1)
- **Cross-references:** `1797928200000-reviewer-wgpu-pipe-evaluate.prompt.md`
  ("terminal bare-full", "Prior review corrections (apply verbatim)"),
  `1797914376161...spec-review.gpt-6.2-sol.findings.md` §3 ("Blocking retry
  correction"), `test/dao/stream/pipe_test.cljc:181–202, 349–378`
- **Problem:**
  The verbatim prior-review correction explicitly requires BOTH:
  1. **A separate terminal bare-`:full` case**: *"Bare full from
     `stage_test.cljc:14–21` is terminal under `flow.cljc:747–756`, unlike
     `yang.stage/step`... A separate bare-full case should fault with an
     accepted prefix."* No test in `stage_test.cljc` exercises bare
     `{:dao.stream/outcome :dao.stream/full}` (without `:dao.stream/retry? true`)
     to verify that `pipe/evaluate` settles `:partial` with
     `::flow/reason :sink-fault`, retains `[artifact]` as the accepted prefix
     without retrying diagnostic (`(count @attempts) = 2`), and yields zero
     commits at the consumer gate.
  2. **Reducer invocation count via the host binding**: *"Count reducer
     invocations via the host binding... Unblock, verify one invocation per
     input, ordered baseline parity and both complete settlements."*
     `lossless-output` verifies sink retry attempts and `identical?` pending
     diagnostic, but never counts `gpu/transform` invocations to prove that
     backpressure retries never re-invoke the reducer (`(= (count items) @calls)`).
- **Required fix:**
  - In `lossless-output`, wrap `'yang.postgraphics.wgpu/transform` via `:fns`
    (after fixing P2-1 in `wgpu.cljc:289`) and assert
    `(= (count items) @calls)` for both `[complete]` (1 call) and
    `[member seal]` (2 calls).
  - Add a bare-`:full` case (`{:dao.stream/outcome :dao.stream/full}` on
    `:diagnostic`) asserting:
    - `(= :partial (::flow/disposition result))`
    - `(= :sink-fault (::flow/reason result))`
    - `(= [artifact] @accepted)` (accepted prefix of 1)
    - `(= [[0 artifact] [1 diagnostic]] @attempts)` (terminal — zero retries)
    - `(= (:out baseline) (:out result))` (both provisional records present)
    - `(= {:verdict :partial :commits []} (consume result))` (zero commits).

#### P1-3: `finite-tail` omits provisional-output assertions on trailing-item faults and omits trailing `:complete` after `:seal`

- **Location:** `test/yang/postgraphics/stage_test.cljc:79–85`
- **Cross-references:** `1797914376161...spec-review.gpt-6.2-sol.findings.md` §1
  ("Amend the commitment rule"), `test/dao/stream/pipe_test.cljc:88–97`
- **Problem:**
  ```clojure
  (doseq [items [[member seal seal] [member seal member] [complete (assoc member :generation 8)]]]
    (let [result (run-pipe items)]
      (is (= :after-seal (fault-reason items)))
      (is (= :partial (::flow/disposition result)))
      (is (= :producer-fault (::flow/reason result)))
      (is (empty? (:commits (consume result))))))
  ```
  1. Prior review §1 mandates verbatim: *"For trailing seal/member assert one
     provisional pair, both partial and zero commits. Cover trailing `:complete`
     and a tail after self-contained `:complete` too."*
  2. `finite-tail` never inspects `(:out result)` for trailing-item faults.
     Because `transform` now emits `[[:artifact ...] [:diagnostic ...]]` at
     `:seal` / `:complete` and flow performs no rollback on subsequent
     `:after-seal` faults, `(:out result)` actually holds the emitted
     provisional pair. Without asserting `(= expected (:out result))` (or
     `(= [:artifact :diagnostic] (mapv first (:out result)))`), the test fails
     to distinguish real provisional-withholding on `:partial` from an empty
     `:out` (unlike lines 89–100, which explicitly assert `(= [] (:out result))`
     for pre-publication faults).
  3. Trailing `:complete` after `:seal` (`[member seal complete]`) is omitted.
- **Required fix:**
  - Add `[member seal complete]` to the trailing-item vector in `finite-tail`.
  - Assert `(= expected (:out result))` (where `expected` is
    `(:out (run-pipe [complete]))`) and
    `(= {:verdict :partial :commits []} (consume result))` for every
    trailing-item case.

---

### P2 — Non-blocking / Recommended Before Merge

#### P2-1: `wgpu/evaluate` overwrites caller-supplied `'yang.postgraphics.wgpu/transform` in `:fns`

- **Location:** `src/cljc/yang/postgraphics/wgpu.cljc:289`
- **Problem:**
  ```clojure
  :fns (assoc fns 'yang.postgraphics.wgpu/transform transform)
  ```
  `assoc` unconditionally clobbers `'yang.postgraphics.wgpu/transform` if a
  caller or test passes an instrumented binding in `:fns` (such as counting
  reducer invocations per P1-2 / prior review §3).
- **Fix:**
  ```clojure
  :fns (merge {'yang.postgraphics.wgpu/transform transform} fns)
  ```
  Defaults to `transform` when `:fns` is `nil` or omits the key, while allowing
  explicit host-binding wrapping when provided.

#### P2-2: Concrete `:mesh`, `:diagnostic`, and `:output` payload values are never asserted in `stage_test.cljc`

- **Location:** `test/yang/postgraphics/stage_test.cljc:38–55, 127–134`
- **Cross-references:** `1797914376161...spec-review.gpt-6.2-sol.findings.md` §3
  (*"Keep the exact packed indices assertion and check mesh and diagnostic
  values."*)
- **Problem:**
  `dependency-closure-before-publication` checks `[:mesh :indices]` key order
  and the exact `:indices` map (`{:count 3 :format :uint16 :bytes [0 0 1 0 2 0 0 0]}`),
  and `lossless-output` checks parity against `baseline`, but no test checks
  the actual compiled `:mesh` value (`[1 2 3]`), the `:diagnostic` record
  payload (`{:status :ok :source :root/menu}`), or the `:output` address
  (`(gpu/address (dissoc artifact :output))`).
- **Fix:**
  Assert `(= [1 2 3] (:mesh artifacts))`,
  `(= [:diagnostic {:status :ok :source :root/menu}] (second commits))`, and
  `(= (gpu/address (dissoc artifact :output)) (:output artifact))` in
  `dependency-closure-before-publication` (and/or `lossless-output`).

---

### P3 — Minor / Follow-up Notes

1. **Direct reducer test for `:generation-size` (member cap):**
   `wgpu.cljc:262, 272` faithfully preserves both the 64 MiB canonical-byte
   check and the 4096-member cap (`:generation-size`), and `stage_test.cljc`
   already tests `:after-seal`, `:seal-count`, `:membership` (duplicate id,
   mixed member+complete, non-vector `:members`), `:closure`, `:generation`,
   and `:specialization-pins` directly against `gpu/transform`. Adding a
   2-line direct reducer check for `:generation-size` (e.g. calling
   `gpu/transform` with a state holding 4096 members) closes the remaining
   reason listed in the brief line 17.
2. **Diagnostic-only case in `commit-gate` (`stage_test.cljc:58–64`):**
   Consider adding `(is (= {:verdict :premature-end :commits []} (consume (assoc result :out [diagnostic]))))`
   and asserting `:verdict :partial` on the `:partial` case so every branch of
   `consume` is exercised directly.
3. **Reader conditional convention (`stage_test.cljc:73`):**
   `(catch #?(:cljd Object :cljs :default :default Exception) e ...)` works on
   JVM, CLJS, CLJD, and Jolt (verified on JVM and Jolt) and matches
   `wgpu_test.cljc:68`, though `flow.cljc` and `pipe_test.cljc:435` standardize
   on `#?(:cljd Object :clj Exception :default :default)`.
4. **Sink protocol completeness (`stage_test.cljc:42`):**
   The reified `sink` implements only `stream/IDaoStreamWriter` (sufficient for
   `pipe/evaluate`), though `dao.stream/IDaoStreamDescriptor` is documented as
   universal across handles (`src/cljc/dao/stream.cljc:151`).
5. **Follow-up note for `docs/design/dao.postgraphics.v11.md` §5.0 (out of scope
   this round):**
   When updating v11 §5.0 in the follow-up round, document: (a) retirement of
   `yang.stage` / `:prepared` buffering in favor of `dao.stream.pipe/evaluate`
   and seal-time emission; (b) single-stream provisional commitment gate and
   consumer-derived `:premature-end`; and (c) the tag change from
   `:yang.postgraphics/artifact`/`:yang.postgraphics/diagnostic` (v11:321–324,
   A8a) to `:artifact`/`:diagnostic` (flow.v2 §6.1, brief, `wgpu.cljc:251–252`).

---

## Checklist Verification Summary

| # | Check | Status | Notes |
|---|-------|--------|-------|
| 1 | Reducer escape-hatch fidelity (A9): stateful/sealed, control items visible, tagged `[[:artifact a] [:diagnostic d]]`, ALL validation rules + ORDER preserved (`wgpu.cljc:225–270`), reasons tested directly against reducer | **PASS** (minor P3 for `:generation-size` test) | Exact validation logic and order preserved line-for-line in `wgpu.cljc:225–274`. `:after-seal` > `:generation` order verified directly. |
| 2 | Consumer gate (A6/A8): `:premature-end` on `:complete` without artifact; commit only on `:complete` + expected multiset; `:partial` commits nothing | **CHANGES-REQUIRED** (P1-3) | `consume` and `commit-gate` are sound, and `wgpu/evaluate` docstring states the contract, but `finite-tail` fails to assert provisional records are present in `:out` on trailing-item `:partial` runs (and omits `[member seal complete]`). |
| 3 | Runner (`pipe/evaluate`): no `:status :end` interception, no `:outbox` injection, no `:prepared` remnants; A9 mixed plain+reducer tested | **PASS** (P2-1 `:fns` merge order) | `yang.stage`, `open-stage`, `advance`, `:outbox`, `:prepared`, `:status :end` completely removed. `mixed-plain-and-reducer` verifies plain upstream strips bare `:seal`/`:complete` while feeding reducer. |
| 4 | No scope creep: exactly 2 files, `catalog.cljc` unaffected, v11 untouched | **PASS** | `git diff --stat 1674db6c8..3e6c5f8f7` touches only `wgpu.cljc` and `stage_test.cljc`. `project`/`address` untouched; `wgpu_test.cljc` passes. |
| 5 | Five brief scenarios preserved/strengthened + verbatim prior-review corrections | **CHANGES-REQUIRED** (P1-1, P1-2, P1-3, P2-2) | `lossless-gap` uses schema-invalid gap map (missing `:dao.stream/cursor`) and drops anchor/no-adoption/reason assertions; `lossless-output` omits terminal bare-`:full` case and reducer invocation count; `finite-tail` omits provisional `:out` assertions and `[member seal complete]`; `:mesh`/`:diagnostic` values unchecked. |
