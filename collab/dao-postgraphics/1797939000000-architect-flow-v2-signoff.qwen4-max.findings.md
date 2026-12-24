Completed-GMT: 2026-12-23 18:23:12 GMT
Completed-Local: 2026-12-24 01:23:12 +07
Coding-Agent: ZCode
Model: qwen-alibaba-model-studio-intl/qwen4-max
Session-ID: e9af9871-4e03-4728-b44e-9c47c08f6e8f
Role: Lead System Architect
Reviewed-Ref: origin/feat/dao-stream-pipe (tip c15c2a01d; brief named head 8ab7d30a5, which is the tip's parent and already an ancestor of origin/master)
Reviewed-Diff: git diff origin/master...origin/feat/dao-stream-pipe (single commit c15c2a01d "Consolidate pipe and evaluate in dao.stream.flow")

# VERDICT: CHANGES-BEFORE-MERGE

The consolidation itself is architecturally sound and I would sign off on it in
isolation. But the branch is stale relative to current `origin/master` and cannot
merge cleanly: `git merge-tree` reports four content conflicts, and resolving them
naively in favor of the branch would (a) regress the ratified consistency-ruling
corrections that live on master, and (b) resurrect a dead public wrapper that
master already deleted under the concept-budget law. These are merge-blocking.
Rebase/reconcile onto current master with the resolutions specified below, then
re-submit for sign-off.

## Scope reconciliation (read first)

The brief describes items 1–7 as carried by the branch. In the actual repository
state, items 1–3 and 5–7 (the A11 surface, the macro, the WGPU migration, A10
from-seq, the spec amendments and ruling records) are ALREADY ON MASTER: master
merged `8ab7d30a5` via `67746d90f` and then evolved further (`703492fbf`,
`d308c29f4`, `25b2070d6`, `e14e286a0`, `7a373da1c`, `cc41c5a72`). The only commit
the branch adds beyond master is `c15c2a01d`, the namespace consolidation
(item 4). The three-dot diff is therefore just that consolidation. This review
covers the consolidation diff plus the resulting integrated state against the
brief's duties.

## Blocking findings

### B1 — Stale base; four merge conflicts (merge-readiness)

`git merge-base origin/master origin/feat/dao-stream-pipe` = `8ab7d30a5`, i.e. the
branch base is already on master. `git merge-tree --write-tree origin/master
origin/feat/dao-stream-pipe` exits 1 with CONFLICT (content) in:

- `docs/design/dao.postgraphics.v11.md`
- `docs/design/dao.stream.flow.v2.md`
- `src/cljc/yang/postgraphics/wgpu.cljc`
- `test/yang/postgraphics/stage_test.cljc`

Master advanced past the branch point (`d308c29f4` removed the wgpu wrapper and
rewrote stage_test; `703492fbf`/`25b2070d6`/`ed1fcb59e` rewrote the specs). The
branch edits the pre-advance versions of the same regions.

Fix: rebase `c15c2a01d` onto current `origin/master` (or merge master into the
branch) and reconcile per B2/B3. The consolidation is a clean move, so the rebase
should reduce to re-applying the namespace relocation + caller updates on top of
master's current files.

### B2 — Branch specs are stale drafts; merging them regresses ratified corrections (cross-document)

Evidence:

- Branch `docs/design/dao.stream.flow.v2.md:1-6` is the old draft: title
  "The Pipe Spec", "Status: DRAFT for Architect ratification … (2026-12-22)".
  Master's version is the ratified condensed spec ("Declarative pipelines",
  "A1–A8 ratified with amendments …").
- Branch v2 spec has ZERO occurrences of the pass-1 "Names and calls" conventions,
  the `::engine/` example keys, or the A4 "superseded by A11" annotation
  (`grep -c` = 0). Master carries all of these.
- Branch `docs/design/dao.postgraphics.v11.md:297` still reads "The manifest's
  `:interpreter` pins the lowering function …". The pass-2 ruling
  (`dao.stream.flow.v2.consistency-ruling-pass2.md`, Major, §5.0) required
  replacing this with "The frontend manifest's `:yang.frontend/lowering-profile`
  pins the lowering profile …". Master line 297 has the corrected sentence; the
  branch does not.
- None of the correction commits `30d6c5fe7`, `508943c1e`, `25b2070d6`,
  `ed1fcb59e`, `703492fbf` is an ancestor of the branch (verified with
  `git merge-base --is-ancestor`). They are ancestors of master.

So the brief's claim that the pass-1/pass-2 corrections are "present on the
branch" is not borne out: they are present on MASTER, absent on the branch. The
branch's only spec edit is the 8-line replacement of the implementation-status
note with "Require `[dao.stream.flow :as flow]` …" plus the §5.0 flow/pipe example.

Fix: in the merge resolution, KEEP master's spec body (ratified amendments,
Names-and-calls conventions, A4 annotation, §5.0 lowering-profile cross-reference).
Port only the branch's namespace-reference updates: the `dao.stream.flow/pipe` +
`dao.stream.flow/evaluate` wording and the §5.0 example, adapted to master's
corrected prose. Do NOT take the branch's stale spec wholesale. The two ruling
archive files (`…consistency-ruling.md`, `…consistency-ruling-pass2.md`) exist on
master and not at the branch base; a merge keeps them (the branch never deleted
them relative to the merge-base) — confirm they survive the rebase.

### B3 — Dead public wrapper resurrected (concept-budget + public/private hygiene)

Branch `src/cljc/yang/postgraphics/wgpu.cljc:281-285` retains:

```clojure
(defn evaluate
  "Run a declared WGPU pipe. …"
  [options expression]
  (flow/evaluate options expression))
```

This public pass-through wrapper has ZERO callers on the branch
(`git grep "gpu/evaluate\|wgpu/evaluate" origin/feat/dao-stream-pipe -- src/ test/
bench/` returns nothing; stage_test calls `flow/evaluate` directly). Master
`d308c29f4` already deleted this exact wrapper ("the wrapper reduced to existing
concepts", concept-budget law) and moved the consumer-contract docstring to
`transform`. The branch, based pre-`d308c29f4`, keeps it.

This violates malleability.md ("Mark a function private … if it is called only
from within its own namespace"; a public fn with no external callers is deleted
or privatized) and the concept-budget law. It is also the precise locus of the
wgpu.cljc merge conflict (master deleted the wrapper; the branch edited it).

Fix: adopt master's wrapper removal. Final wgpu.cljc requires only
`[dao.stream.flow :as flow]` (drop the orphaned `[dao.stream.pipe :as pipe]`),
defines no `evaluate`, and keeps master's `transform` docstring. Callers
(stage_test, any consumer) use `flow/evaluate` directly. The branch's stage_test
already calls `flow/evaluate`; reconcile its require block to a single
`[dao.stream.flow :as flow]` (master's stage_test currently aliases
`dao.stream.pipe` twice, as `flow` and `pipe`, plus `dao.stream.flow :as engine` —
all of those pipe aliases become orphaned by the consolidation and must collapse
to `dao.stream.flow`).

## Non-blocking architectural finding (pre-existing on master; unchanged by this branch)

### N1 — Duty 4 ruling: the eval/intern macro path requires redesign, but is not a condition on this merge

The `pipe` macro (branch `src/cljc/dao/stream/flow.cljc`, `#?(:clj (defmacro pipe
…))`) retains expansion-time `(intern *ns* sym (eval form))` for JVM-REPL closed
forms (forms with no locals in `&env`, when `target?` is false). It is
byte-identical to master's `dao.stream.pipe/pipe` — the consolidation moves it
unchanged. It is therefore pre-existing merged master state, not a defect this
branch introduces.

Ruling on acceptability: NOT acceptable as a permanent design.

- Invariant #1 (no hidden global state): every expansion — including
  `macroexpand-1` and tooling — permanently interns a new private gensym var into
  `*ns*`. This is hidden global mutable state, exactly as agy review
  `1797928300000` P1-1 flagged.
- Four-runtime parity (spec §8): `target?` disables capture under AOT/CLJS/CLJD,
  so the same source freezes `declare`d stages, `binding` dynamic vars and
  `@atom` state at expansion on JVM REPL but resolves them at runtime on every
  other target — a semantic split.
- The documented rationale ("Arbitrary closures cannot be embedded in JVM
  bytecode") does not justify it for THIS expansion: the macro emits
  `(list '-> ~@positions)`, whose stage forms are evaluated at runtime when the
  `list` call runs. No closure is embedded as a bytecode constant. Fixround
  `1f436fb2a` proved pure runtime splicing works on all five runtimes (JVM, JVM
  AOT, Jolt, CLJS, CLJD; 0 failures) and had eliminated eval/intern per the agy
  required fix. The A11 rework (`8ab7d30a5`, per the orchestrator rework directive
  "every other position is evaluated at expansion") re-introduced it.
- The spec's capture-once contract (§1: "evaluates argument expressions once in
  order and captures their values") is satisfied at CALL TIME; expansion-time
  freezing is not required. The `pipe-expansion-captures-values` test's
  `with-redefs` assertion pins expansion-time freezing, which is an implementation
  choice, not a spec mandate.

Mitigation that bounds the risk: production targets (AOT/CLJS/CLJD/Jolt) take the
`target?` path and never eval/intern, so deployed code is unaffected; the hazard
is confined to interactive JVM REPL use with closed forms.

Disposition: because this is pre-existing on master and byte-identical in the
branch's move, it is a FOLLOW-UP redesign task, not a condition on this
consolidation merge. Recommended redesign: remove eval/intern; resolve all stage
forms at runtime via the existing `(list '-> …)` splicing (the `target?`/local
path already does this); update `pipe-expansion-captures-values` to assert
call-time capture and cross-runtime identity. Track separately so the
consolidation is not held hostage to pre-existing debt.

## Confirmed passing (duties 1–3, 5)

- Clean move, no behavioral drift: the v1 engine body (first 1253 lines of
  flow.cljc) is byte-identical to master. The appended A11 body differs from
  master's pipe.cljc ONLY by namespace-relative adaptation: `::flow/X`→`::X`
  (same resolved namespace), `reject!`→`reject-pipe!` and `bind-stream`→
  `bind-pipe-stream` (avoiding collisions with the engine's existing private
  `reject!` at flow.cljc:15 and `bind-stream` at :625), `flow/step!`/`close!`/
  `boot!`/`normalize-live`→unqualified, generated IDs `dao.stream.pipe`→
  `dao.stream.flow.internal`, borrowed marker `::borrowed`→
  `:dao.stream.flow.internal/borrowed` (with the comment "V1 reserves
  dao.stream.flow for engine fields"). No semantic change.
- Malleability / bounded complexity: consolidated flow.cljc has 8 publics
  (`validate-ir`, `normalize`, `normalize-live`, `boot!`, `step!`, `close!`,
  `pipe`, `evaluate`) and 78 `defn-`. Pinned by flow_test's `ns-publics`
  assertion. 8 < the ~12 public-function extraction trigger (malleability.md, per
  cc41c5a72 "counts public fns only"). The NEW surface is exactly `pipe` +
  `evaluate` = 2 entry points, within the 2–5 bound.
- Coupling: flow.cljc gains 3 outgoing deps (`dao.stream.memory-log`,
  `dao.stream.ringbuffer`, `dao.stream.seq`). All are stable bedrock stream
  primitives → architectural coupling (malleability.md), not accidental coupling
  to volatile leaves. No `yang.*`/postgraphics dependency enters the engine. The
  artificial `pipe→flow` edge is removed.
- Cohesion: `pipe`/`evaluate` consume engine internals directly (`::outcome`,
  `step!`/`close!` protocol, `boundary-writers`, settlement). The removed pipe ns
  docstring literally said "Alias this namespace as flow" — an artificial
  boundary. Co-location formalizes emerged cohesion; the v1 contract stays frozen
  (body byte-identical, only publics added). No layer-collapsing invariant
  violation: the A11 shell still respects the host boundary and explicit
  settlement, and is appended as a distinct ";; A11 linear batch pipes" section.
- Orphan references: `git grep dao.stream.pipe` across branch src/docs/bench is
  clean except the test namespace name `dao.stream.pipe-test` (see minor note).
- CLJS macro portability (agy P2-1): ns form adds
  `#?(:cljs (:require-macros [dao.stream.flow :refer [pipe]]))`, so
  `(:require [dao.stream.flow :as flow])` resolves `flow/pipe` portably.
- A11/A10 surface vs ratified amendments: data-first ingress embeds unevaluated
  (spliced as the head argument to `list`); `evaluate` returns keyed-by-every-
  named-stream vectors + `::disposition`/`::reason`; declarations bind creation
  specs / pre-built handles / plain seqables (via `dao.stream.seq/from-seq`);
  reducer-form pass-through is inserted at runtime by `wire` as `{:fn identity}`
  maps (not bare `'identity` symbols), addressing agy P1-2/P1-3; `lower-stage`
  passes reducer maps through (`(::reducer (meta stage))` guard) and A9-wraps bare
  fns. Unary normal form, payload agnosticism, commitment-gate-as-consumer-pattern
  all consistent with spec §1/§5/§6.
- Cross-document (master-side, to preserve): dao.stream.md Composition (lines
  790–795) identifies streams as carriers and the interpreter as applied by Flow —
  consistent with the surface. literal.md uses reserved `:dao.stream.flow/*`
  engine keys; generated IDs are isolated to `dao.stream.flow.internal`, honoring
  the reservation.
- Parked partials: `::stateful-f` is absent from the branch (confirmed). stash@{0}
  = "parked partials: wgpu.cljc pre-A11 migration + stateful-f pipe partials
  (superseded by A11 rework; preserved)". Correctly parked, not merged.
- Gates: reported green on the branch tip (pipe 15/129, flow 27/211, stage 8/109;
  wgpu 52/513 JVM + 7/81 Jolt per agy). Not independently re-run — the move is
  provably byte-identical and the test edits are mechanical renames, so I have no
  doubt about the branch in isolation. The doubt is about the MERGE (B1–B3), not
  the branch's internal correctness.

## Minor notes (non-blocking)

- M1: `test/dao/stream/pipe_test.cljc` still declares `(ns dao.stream.pipe-test)`
  after the namespace it tests was removed. Consider renaming to `flow-a11-test`
  or folding into `flow_test` for vocabulary cohesion; weigh gate-label stability
  (the runner reports "pipe-test"). Cosmetic.
- M2: the brief named head `8ab7d30a5`; the actual remote tip is `c15c2a01d` (one
  consolidation commit ahead). This review covers the actual tip.

## Required actions before merge (summary)

1. Rebase `c15c2a01d` onto current `origin/master`; resolve the four conflicts.
2. Spec conflicts: keep master's ratified body; port only the flow/pipe +
   flow/evaluate namespace wording and the §5.0 example (B2).
3. wgpu.cljc: keep master's wrapper deletion; single `[dao.stream.flow :as flow]`
   require; no `evaluate` defn (B3).
4. stage_test.cljc: collapse the pipe aliases to one `[dao.stream.flow :as flow]`;
   `flow/evaluate` + `flow/pipe`; `::flow/` keys.
5. Re-run the targeted gates on the rebased tip; re-submit for sign-off.
6. Open a separate follow-up task for N1 (eval/intern redesign); do not block this
   consolidation on it.