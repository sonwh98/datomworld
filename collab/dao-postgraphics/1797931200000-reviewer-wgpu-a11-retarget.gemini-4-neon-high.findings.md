Completed-GMT: 2026-12-24 05:55:00 GMT
Completed-Local: 2026-12-24 12:55:00 +0700
Coding-Agent: agy
Session-ID: 1797931200000

# Task: WGPU migration onto the dao.stream.flow A11 surface (retarget review)

Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: codex (per round log) | Assigned: 2026-12-24 | Status: active | Rationale: retarget `origin/feat/wgpu-a11-retarget` (d1b20a526) onto `origin/master` (419efb20f)

Read-only review of `origin/master...origin/feat/wgpu-a11-retarget` against
`docs/design/dao.stream.flow.v2.md` (A1-A11, §1 concept budget, §5 gate, §6
contract) and the engine `src/cljc/dao/stream/flow.cljc` (flow/stateful,
flow/pipe, flow/evaluate, publication/emission semantics). Diff is exactly two
files: `src/cljc/yang/postgraphics/wgpu.cljc` (+18/−4) and
`test/yang/postgraphics/stage_test.cljc` (+61/−27). The branch base was
verified: `git merge-base` shows 419efb20f is the fork point; d308c29f4 and
594efa9d4 are ancestors of the branch. Prior reports treated as untrusted;
every finding below cites repository evidence.

# VERDICT: CHANGES-REQUIRED

One P1 (integration regression against a recorded owner-law decision on
master) and two P3 nits. All substantive checklist items — reducer
migration, validation-order preservation, consumer gate, test strengthening,
scope discipline, cross-lane portability — verified clean, and the delivery
is empirically green on both JVM and Node:

- JVM (isolated shared clone at branch HEAD, single-namespace lane):
  `yang.postgraphics.stage-test` 8 tests / 126 assertions, 0 failures;
  `yang.postgraphics.wgpu-test` 4 tests / 28 assertions, 0 failures.
- Node: shadow-cljs `:test` build scoped to this namespace only
  (`--config-merge {:ns-regexp "^yang\\.postgraphics\\.stage-test$"}`):
  build completed 87 files / 0 warnings, and `node target/node-tests.js`
  ran 8 tests / 126 assertions, 0 failures (Node v26.1.0). The emitted JS
  shows the `flow/pipe` macro expands correctly under CLJS.

---

## Findings

### P1-1 | src/cljc/yang/postgraphics/wgpu.cljc:282-294 | evaluate pass-through wrapper resurrects a surface master recorded-removed under the concept-budget law

Evidence (repository record, not opinion):

- `d308c29f4e14287269aad71af0e1c6c955efef6a` (Thu Dec 24 00:56:52 +0700, an
  ancestor of d1b20a526): "refactor(wgpu): remove the pass-through evaluate
  wrapper — callers use dao.stream.pipe/evaluate directly (concept-budget
  law: the wrapper reduced to existing concepts). The consumer-contract
  docstring moved to transform." Master at 419efb20f therefore has NO
  `evaluate` in this ns — `stage` (wgpu.cljc:277-280) is followed directly
  by `project` (wgpu.cljc:283).
- The ratified spec's own worked examples call the engine directly:
  docs/design/dao.stream.flow.v2.md §6.1 (lines 103-105, 189-191)
  `(flow/evaluate {:streams {...}} pipeline)`; nothing in §6/§10/§10.1 names
  a `yang.postgraphics.wgpu/evaluate` entry point.
- §1 concept budget (owner law): "an interpreter is a curried function (A9);
  ... evaluate is function application; settlement is :complete/:partial
  (exit codes). ... Any amendment that would add a concept beyond this set
  must justify why an existing concept cannot express it." The wrapper adds
  a second name for `flow/evaluate` with no added behavior:
  `(defn evaluate [declarations expr] (flow/evaluate declarations expr))`.
- Master's own test convention is the direct form — 8b7c7d8c2 ("merge: ns
  consolidation ... stage_test via flow/evaluate") — and this round's test
  delta re-couples the suite to the wrapper at five call sites.

Checklist item 3 verdict: NOT justified. This is needless indirection, not
the ns runner entry point — the ns runner entry point for the A11 surface is
`dao.stream.flow/evaluate` itself, and the "ns entry" argument cannot
survive the §1 test because the caller must import `flow/pipe` from
`dao.stream.flow` anyway to build the expression; a `gpu/evaluate` binding
saves nothing and splits one concept across two names.

Concrete fix (matches master precedent d308c29f4):
1. Delete wgpu.cljc:282-294 (the whole `defn evaluate`).
2. In test/yang/postgraphics/stage_test.cljc repoint the five
   `gpu/evaluate` call sites — lines 18, 56, 79, 121, 214 — to
   `flow/evaluate`. Keep every strengthened assertion (they are orthogonal
   to the entry-point name).

### P3-1 | test/yang/postgraphics/stage_test.cljc:4-5 | duplicate alias of dao.stream.flow (`engine` + `flow`)

Evidence: `[dao.stream.flow :as engine]` and `[dao.stream.flow :as flow]`
require the same namespace twice; `::engine/keys`, `::engine/state`,
`::engine/emit` and `flow/pipe`, `flow/evaluate` all resolve to the same ns.
Legal and empirically green on JVM and Node, but the dual alias is
confusing and unnecessary for the CLJD lane hygiene (the file deliberately
carries `#?(:cljd Object ...)` at line 107).

Concrete fix: keep one alias (`flow`) and rename `::engine/...` refs to
`::flow/...` (lines 24, 30, 34, 59, 81-87, 92-99, 121-143, 154-160, 181-189,
198, 217-219); wrap `flow/pipe` macro calls consistently with the alias
mechanism proven below.

### P3-2 | test/yang/postgraphics/stage_test.cljc:34 | premature-end guard drops the spec's `(vector? %)` shape check

Evidence: the branch gate is
`(not-any? #(= :artifact (first %)) out)` while the ratified reference gate
is docs/design/dao.stream.flow.v2.md §5 line 66
`(not-any? #(and (vector? %) (= :artifact (first %))) results)`. For every
record this reducer can emit (always `[:artifact a]` / `[:diagnostic d]`
tagged vectors, wgpu.cljc:250-251) the two are equivalent, so this is
test-side only and blocked nothing — but the test purports to be the
section-5 reference gate, so it should be textually identical to it.

Concrete fix: `(not-any? #(and (vector? %) (= :artifact (first %))) out)`
at stage_test.cljc:34.

### INFORMATIONAL I-1 — CHECKLIST ITEM 6 RESULT: wgpu.cljc is macro-free (confirmed); but "stage_test.cljc runs on JVM only" is FALSE — it also runs on Node, and the Dart lane compiles it by configuration

Evidence:

- wgpu.cljc has NO `flow/pipe` call site; the only occurrence is the
  docstring at wgpu.cljc:285. Both `flow/stateful` (flow.cljc:1300-1304)
  and `flow/evaluate` (flow.cljc:1594) are plain functions, so the CLJS
  require-macros story is intact. Empirically: the shadow build compiled
  wgpu.cljc with 0 warnings.
- "JVM only" refuted empirically: shadow's `:node-test` build discovers
  every `-test` namespace with `test/` on the `:cljs` alias extra-paths
  (deps.edn:59); the branch file compiled clean and its 8 tests / 126
  assertions PASS on Node v26.1.0. Stale-shadow-cache evidence exists too
  (.shadow-cljs/builds/test/dev/ana/yang/postgraphics/stage_test.cljc.cache.transit.json,
  Dec 18, though pre-A11).
- Dart lane: src/dev/cljd_agg.clj:47-51 feeds every `*_test.cljc` under
  `test/` to the cljd compiler — no exclusion list exists. The branch's
  added constructs (`gpu/evaluate` wrapper, the named-intermediate
  `flow/pipe` form) introduce no new cljd-hostile shape versus master (this
  file has used `(flow/pipe ...)` since the c15c2a01d/8b7c7d8c2
  consolidation); I did not execute the Dart lane here (heavy Flutter
  toolchain), so Dart-side execution of the A11 pattern remains inherited
  and unverified, not a delta regression.

This informational item does not block; it corrects the round premise
upstream (the orchestrator's "JVM only" assumption) rather than requiring a
code change.

---

## Checklist verification (repository evidence for each)

1. **Stage is a flow/stateful reducer (A9).** wgpu.cljc:277-279
   `(flow/stateful transform {:pins pins :generation generation :members [] :bytes-used 0})`.
   `flow/stateful` (flow.cljc:1300-1304) returns exactly
   `{:fn reducer :reducer true :result :control :init init}` — value-equal to
   the pre-retarget raw map at ea43dc87f^
   (`{:fn transform :reducer true :result :control :init {...}}`, modulo the
   wgpu-terminal rename). `transform` (wgpu.cljc:254-274) is NOT in the diff,
   so every validation rule and its order is preserved: `:after-seal`,
   `:generation`, `:generation-size` (buffer and 4096-member bound),
   `:membership`, `:seal-count`, `:closure` and `:artifact-size` inside
   `compile-set` (wgpu.cljc:238-251), which emits the tagged single-stream
   pair `[[:artifact ...] [:diagnostic ...]]`.
2. **Consumer gate (A6/A8).** Tests assert directly against reducer +
   evaluate: `reduce-items` drives `gpu/transform` (stage_test.cljc:22-25);
   provisional-then-commit in `seal-before-close` (150-162); `:partial`
   commits nothing even when both records arrived (terminal-full, 80-87);
   wrong multiset, tampered diagnostic `{:status :ok :source :wrong}`, and
   tampered artifact `(assoc-in artifact [1 :output] :wrong)` all commit
   nothing, `[diagnostic]` alone is `:premature-end`, `[diagnostic artifact]`
   order-insensitively commits (commit-gate, 90-99).
3. **evaluate wrapper verdict.** NOT justified — see P1-1.
4. **Scope.** `git diff --name-only 419efb20f..d1b20a526` → exactly the two
   files; zero files under docs/. catalog.cljc touches only `wgpu/project`
   and `wgpu/address` (catalog.cljc:13,92,95) — unaffected by the stage-map
   swap (value-equal) and the wrapper. v11 §5.0 left untouched: the deferred
   follow-up round still owns it.
5. **Tests strengthened vs 3e6c5f8f, nothing weakened.** All eight prior
   finite-tail fault cases retained and re-keyed to reasons (added:
   `[member seal complete]`, `[complete (gen-8 member)]`, `[member complete]`
   → :membership, `[(assoc complete :members nil)]` → :membership); commit-gate
   grows 3→5 multiset violations + explicit premature-end equality; lossless
   adds the reducer invocation count `(is (= (count items) @calls))`; A9 mix
   exercises both unnamed and named-intermediate (`:members`) wires, asserting
   laziness (`(is (empty? @seen))` — pipe captures without invoking),
   observed `:numbers`/`:members` vectors, and the named-map contract.
6. **Portability.** See I-1: no macro call site in wgpu.cljc (docstring
   only); the test file is not JVM-only and passes on Node as shown; delta
   introduces no new cross-lane risk.

## Disposition

- P1-1: BLOCKS merge until the wrapper is removed and the five test call
  sites repointed to `flow/evaluate` (or the architect re-rats a consumer
  entry point explicitly overriding d308c29f4).
- P3-1, P3-2: optional cleanups; do not block.
- I-1: informational correction to the round premise; no action on the diff.

Not ready to commit as delivered; ready after the P1-1 edit.