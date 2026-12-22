Completed-GMT: 2026-12-22 07:58:43 GMT
Completed-Local: 2026-12-22 14:58:43 +0700
Coding-Agent: zcode
Model: qwen4-max
Session-ID: 1797917000000-architect-flow-v2-pipe-spec-ruling

# VERDICT: RATIFIED-WITH-AMENDMENTS

`docs/design/dao.stream.flow.v2.md` (DRAFT "the pipe spec") is ratified as the
design basis for the `dao.stream.pipe` implementation round, subject to the eight
amendments A1–A8 below (exact replacement text supplied). The three laws cohere,
the functions/pipes/graphs layer split is sound, and `flow/run` is implementable
purely over flow v1's public primitives. I verified feasibility against
`src/cljc/dao/stream/flow.cljc` and `src/cljc/dao/stream/memory_log.cljc` source,
not the docs alone. **There is no v1 wall for the core batch design** (collection
input, one linear pipe, one output stream, collect-or-sink, memory-log wiring).
The defects are precision and completeness, not feasibility. The `defstage`
candidate (§10) is **CUT** from the ratified basis and deferred to separate
design, exactly as the spec itself permits ("optional and ratifiable separately
from run", v2:122). v1 stays frozen; **no v1 amendment language is required** —
the one apparent contradiction ("run closes the input writer") is a v2 wording
fix, reconciled in A2.

Read-only review. No code, no commits. The cancelled implementation round
(`collab/dao-postgraphics/1797916800000-engineer-dao-stream-pipe.prompt.md`,
stdout log "Operation cancelled", no `pipe.cljc` produced) predates this ruling
and conflicts with it; see the implementation-round note at the end.

---

## Check 1 — INTERNAL CONSISTENCY: PASS (with A1, A5)

The laws hold together:

- **Unary normal form via currying (Law 1, v2:31–47).** Sound for pure
  transformations: an n-ary pure computation decomposes into unary stages. The
  two exclusions are correctly placed: a "two-input stage" that waits for its
  arguments is a *join* (scheduling, graph layer), and a "two-output stage" is
  one function emitting tagged records on ONE stream, split by the consumer.
  This matches v1: control-mode emit routes a vector to ports
  (flow.cljc:701–719), and a single-port stage is ordinary v1. One accuracy fix
  (A5): v1 has **no barrier-join primitive** — multi-input stages fire per item
  (`:fan-in-order` round-robin/declaration-order, flow.cljc:859–925;
  dao.stream.flow.md:194–197), not "on completion of arguments." A join is
  therefore a *reducer pattern* at the graph layer (multi-input + `:input :event`
  provenance + state accumulation), not a built-in scheduler. The law is right;
  its justification must not imply a v1 join scheduler exists.
- **Payload agnosticism (Law 2, v2:49–55).** Inherited correctly. v1 validates
  inert data and treats state/emit as opaque (flow.cljc:21–35, 701–719); invoke
  discards exception data (flow.cljc:722–733), so "interpreters test their own
  reasons against the reducer" (v2:62) is literally true. Domain verdicts
  (`:premature-end`) stay in interpreters/consumers — consistent with the
  no-callbacks and no-layer-collapsing invariants (datom.world.md:28,30).
- **Three layers (v2:18–29).** Functions = unary reducers; Pipes = linear
  threading; Graphs = explicit `boot!` ports. The split is honest. One tension
  (A1/A5): §2 claims fan-out ("the same name read by multiple stages gives each
  an independent cursor", v2:26–27) as a *pipe-layer* feature, but `run`'s
  single-pipe/single-output API (§6) cannot express fan-out — fan-out needs
  multiple pipelines sharing a named stream, which is the v1 DSL exercised at
  `boot!` (dao.stream.flow.md:16–17; per-port cursors minted at boot,
  flow.cljc:676–684). Fan-out is real in v1 but belongs to the graph/DSL surface,
  not to `run`. The spec must say so.
- **Consumer commitment gate as pattern, not core (v2:57–63).** Correct and
  load-bearing: v1 has no reducer completion callback (probe's `end` branch just
  finishes the port, flow.cljc:839–848), so settlement safety must live in the
  consumer. Keeping it out of pipe preserves payload agnosticism. Precision fix
  in A7 (gate on disposition, not reason; single-stream two-kind form).

## Check 2 — v1 FEASIBILITY: PASS, no wall (with A1–A4)

Every §6–§7 mechanism maps to an existing v1 public primitive. Evidence:

| v2 claim | v1 mechanism (source) | verdict |
| --- | --- | --- |
| Input writer "close IS EOF", settlement internalized (v2:71–73) | Ingress `boundary-writer` implements descriptor + `append!` only — **no `close!`** (flow.cljc:474–491). EOF = external writer appends a settlement record; `poll-writer` reads it, fences the writer (flow.cljc:934–955); `settle-stream` appends the disposition then owner-closes the created log (flow.cljc:1005–1024). Protocol: dao.stream.flow.md:396–403. | Feasible; wording fix A2 |
| Bounded pumping, resume from `::flow/pending` (v2:76–78) | `step!` returns `:busy?` (flow.cljc:1115–1173); `close!` returns `::pending` + runtime for retry (flow.cljc:1206–1255). The 64-poll `drain-exhausted` bound (flow.cljc:833–834) is **not** hit for created closable logs because owner-close follows disposition acceptance in the same `settle-stream` visit (flow.cljc:1017–1023). | Feasible; termination predicate A4 |
| Anonymous auto-created intermediate streams (v2:74–75) | Inline creation specs receive `:dao.stream.flow/anon-<k>` (flow.cljc:94,103–106); memory-log defaults `:complete` retention (flow.cljc:73–75). But `lower-pipeline` requires alternating streams/callables, even count ≥ 4 (flow.cljc:168–169) — a stage-only list is NOT a valid v1 pipeline, so `run` must expand it. | Feasible; surface pin A1 |
| Single output stream, collected or sunk (v2:79–80) | Single-port stage + control emit vector (flow.cljc:701–719); egress boundary reader + oldest cursor minted before producers (flow.cljc:621–641,676–684). | Feasible; mode pin A4 |
| Faults propagate like SIGPIPE, `:partial :producer-fault` (v2:81–83) | invoke discards ex-data → `::callable-exception` (flow.cljc:722–733); `fault-stage` sets `:producer-fault` (flow.cljc:736–739); `finish-port` defaults fault-downstream on complete streams (flow.cljc:759–773); `terminal-record` publishes `:partial` (flow.cljc:981–1002). Proven by flow_test.cljc:448–470,833–855. | Feasible as written |
| Bootable topology over public primitives (§7) | `validate-topology!` create-mode reader/writer rules (flow.cljc:300–305); `validate-host!` requires a settlement binding for ingress (flow.cljc:576–580); lifecycle must be distinct (flow.cljc:656–662,673–674). `run` supplies `:fns`, `:transports`, `:lifecycle`, `:boundary-writers {in {:settlement-stream s}}` — exactly the flow_test.cljc:44–53 pattern. | Feasible |
| Bare qualified symbols, "no declarations" (v2:24–25) | `boot!` resolves symbols **solely** through host `:fns` (flow.cljc:663–665); v1 portability forbids namespace loading/reflection (dao.stream.flow.md:367–372). `run` MUST accept `:fns`; bare symbols alone cannot boot. | Gap → A6 (cut defstage) |
| Sink to a caller writer (v2:79–80) | memory-log has **no `attach!`** (memory_log.cljc:19–22,180–188), so the caller's stream cannot be wired as a topology egress. Sink must be a post-settlement pipe-level copy. Also `release-entry` closes closable attach handles (flow.cljc:1176–1188) — attaching a caller stream would let flow close it. | Gap → A4 |
| "Owned readable" input (v2:71–72) | memory-log `next` answers `:end` only when closed (memory_log.cljc:146–147); an open idle log answers `:blocked` forever. A readable input must be finite/ended; `run` copies it into its own created ingress. | Gap → A3 |

**Conclusion:** the spec does not ship knowing it will hit a wall. The core
`run` is expressible entirely through `normalize` / `boot!` / `step!` / `close!`
plus `dao.stream` create/append/next/cursor/close and `memory-log/create!`. The
only things v1 cannot do are already non-goals (fan-out/join/incremental in the
pipe surface, v2:102–107) or the `defstage` convenience (cut, A6). §7's
"stops-and-reports on a v1 gap" governance is correct and retained.

## Check 3 — CONFLICTS WITH v1: none requiring v1 amendment (A2 reconciles)

Nothing in v2 contradicts v1's normative text in a way that needs v1 amended.
The single apparent conflict is §6's "run owns the input writer; internal closing
of it signals settlement" (v2:72–73). In v1 the ingress writer has **no close
method** (flow.cljc:474–491; proven finding line 28); EOF is the settlement-stream
signal, and the physical close of the created ingress log is flow's owner-close
(flow.cljc:1005–1024), never the external writer's. This is a v2 *wording* fix
(A2), not a v1 change. v1's close-authority doctrine (dao.stream.flow.md:299–345;
dao.stream.md:412–413,641–642 — surfaces are reader/writer/closable and `close!`
closes what the handle is on) is fully respected by the internalized protocol.
v2:99–100 ("no collection metadata", "no schema change to `:lifecycle` records",
programmatic lists per the Jolt quirk) matches v1 (flow.cljc:21–35;
dao.stream.flow.md:35–39) and the proven finding (line 42).

## Check 4 — THE DEFSTAGE CANDIDATE (§10): CUT, defer to separate design (A6)

`defstage` is not sound as a portable convenience over frozen v1 and is cut from
the ratified basis:

1. **It cannot remove `:fns`.** v1 `boot!` resolves qualified symbols solely
   through the host `:fns` table (flow.cljc:663–665) and forbids namespace
   loading/reflection for portability (dao.stream.flow.md:367–372). A bare symbol
   in an inert pipe still needs a host binding. `defstage` could eliminate the
   explicit `:fns` only via (a) host-specific var resolution — breaks CLJS/CLJD/
   Jolt portability — or (b) a load-time registry — risks the hidden-global-state
   invariant (datom.world.md:26). Neither is acceptable in a pipe round.
2. **The "options at the stage, once" convenience already exists.** v1 reads
   `::flow/reducer` / `::flow/init` from Var/function metadata for live callables
   (flow.cljc:143–148; dao.stream.flow.md:138–142), and stage options are ordinary
   map entries. `defstage` adds a macro layer whose portable semantics are
   unspecified, for marginal gain.
3. **The spec authorizes deferral.** v2:120–122 marks it "candidate", "optional
   and ratifiable separately from run." Cutting it is faithful to owner intent.

If the owner still wants `defstage`, it needs its own design brief answering the
portable-binding question (likely a live-callable macro expanding to
`normalize-live` + Var metadata, NOT inert bare-symbol resolution). Until then,
`run` takes inert pipes + explicit `:fns`.

## Check 5 — COMPLETENESS for the wgpu migration: gaps closed by A6, A7, A8

The first consumer (`yang.postgraphics.wgpu`) needs the following, which the
draft leaves unspecified. The amendments pin them:

- **The adapter callable and its binding.** §10's example symbol
  `yang.postgraphics.wgpu/step` (v2:112,114) **does not exist** — wgpu.cljc
  exposes `transform`, `open-stage`, `advance`, `project` (wgpu.cljc:254,273,278,
  294), no `step`. The migration introduces a flow-shaped reducer adapter wrapping
  `transform`; the example must name a real symbol and supply `:fns` and `:init`
  (A6). "No invented function names" is a proven correction (finding line 34).
- **Re-tagging port pairs into one-stream tagged records.** `transform` emits
  `[state' [[port value] …]]` where the tag is the *port name*
  (`:yang.postgraphics/artifact`, `:yang.postgraphics/diagnostic`, wgpu.cljc:250–
  251; yang/stage.cljc:11–12). Under Law 1 the adapter must re-tag each
  `[port value]` into a single tagged record `[port value]` on the ONE output
  port; the consumer splits on the tag. The tag vocabulary is domain-owned; pipe
  never interprets it (A8). Without this the artifact/diagnostic distinction is
  lost.
- **Seal-form emission changes observability.** Today `advance` holds `:prepared`
  output until the physical tail proves no trailing member, then flushes
  (wgpu.cljc:278–291; v11:331). Flow has no end callback, so the seal-form reducer
  must emit at the `:seal` item; a trailing item then hits `(check (not sealed)
  :after-seal)` → throw → `::callable-exception` → `:partial :producer-fault`
  (wgpu.cljc:258; flow.cljc:722–739). The commitment gate (provisional until
  `:complete`) restores safety. This is the proven finding's correction (lines
  18–20) and must be carried (A8).
- **`:premature-end` is a consumer verdict.** Cleanly settled empty/member-only
  input yields output `:complete` with zero records (flow.cljc:839–848,981–1002;
  finding line 14). The consumer derives `:premature-end` from `:complete` +
  absent sealed artifact, never from a flow fault (A7/A8; v2:53–55 already places
  it correctly).
- **Gate form supersedes the two-stream gate.** The proven finding's gate required
  complete dispositions on TWO output streams (finding line 20). Under v2's single
  output stream the gate is: ONE stream `:complete` AND both expected record kinds
  present in `:out` (A7). The migration's tests must be updated accordingly.
- **Inherited transport corrections.** Bare `:full` is terminal; backpressure
  fixtures must use `:dao.stream/retry? true` (flow.cljc:747–756; finding line 33).
  Gap needs a valid successor cursor (flow.cljc:826–855; finding line 36). These
  remain binding for the pipe round's consumer tests (A8).

---

## AMENDMENTS (exact text)

### A1 — Pin the `:pipe` surface and auto-wiring (replaces §6 "Pipe" bullet, v2:74–75; clarifies §2)

Replace the §6 "Pipe" bullet with:

> - **Pipe**: `:pipe` is a stage-only inert list `(list '-> stage*)` with one or
>   more stages (bare qualified symbols or stage maps), constructed
>   programmatically per the v1 Jolt EDN-list metadata quirk. `run` lowers it to a
>   v1 surface document by synthesizing the boundary ingress stream, the boundary
>   egress stream, and one anonymous inline `:dao.stream/memory-log` creation spec
>   between adjacent stages (v1 `:dao.stream.flow/anon-<k>` IDs). The caller
>   declares no streams. The full named-stream `(-> in stage … out)` DSL, fan-out
>   via shared names, multi-pipeline topologies, joins, taps and feedback remain
>   `boot!` territory and are not expressible through `run`.

Add to §2 after the Pipes item:

> The pipe surface `run` executes is the linear single-input/single-output subset
> of the v1 DSL. Fan-out (one named stream read by several stages with independent
> cursors) is a v1 multi-pipeline capability exercised at `boot!`, not through
> `run`.

### A2 — Reconcile input-writer ownership with v1's settlement protocol (replaces §6 "Input" bullet, v2:71–73)

Replace the §6 "Input" bullet with:

> - **Input**: a finite collection, or an owned finite readable (A3). `run` is the
>   external ingress writer. "Close IS EOF" is realized as v1's settlement-stream
>   protocol, internalized: `run` creates the ingress log's settlement log, writes
>   the collection into the boot-provided ingress writer, then appends the
>   settlement signal `{::flow/stream in-id :dao.stream/identity id
>   ::flow/writer-settled? true}` (identity from `(stream/descriptor writer)`).
>   The ingress writer has no `close!` method (flow.cljc:474–491); flow fences it
>   on the signal and owner-closes the created ingress log after publishing its
>   disposition (flow.cljc:934–955,1005–1024). `run` never calls `stream/close!`
>   on a topology stream. The full internalized sequence is: `normalize` → `boot!`
>   → append collection → signal settlement → bounded `step!` pump to the
>   termination predicate (A4) → drain egress to `:end` → close the egress reader
>   handle → `close!` (resuming from `::flow/pending`) → close the host-owned
>   lifecycle and settlement logs. Topology-created streams (ingress, egress,
>   intermediates) are closed by flow; only the lifecycle and settlement logs are
>   `run`'s to close.

### A3 — Pin input forms and owned-readable semantics (add to §6 after Input)

> An owned readable must be a finite, ended source: its reads answer
> `:dao.stream/end` at its tail within `run`'s bounds (a memory log answers `:end`
> only once closed, memory_log.cljc:146–147). `run` drains it (bounded) into the
> ingress log it creates via the transport, then signals settlement. `run` never
> writes to or closes the caller's readable. A live/blocked readable that does not
> reach `:end` within bounds is out of contract for batch `run`; if exhausted,
> `run` forces `close!` and returns `:partial` with `:reason :interrupted`. Live
> stepping is the daemon form (`boot!`/`step!`), not `run`.

### A4 — Pin output modes, termination predicate, and disposition folding (replaces §6 "Blocking" and "Output" bullets, v2:76–80; pins the return map)

Replace the §6 "Blocking" bullet with:

> - **Blocking**: `run` pumps `step!` with bounded internal loops until the
>   termination predicate holds: every interpreter is terminal (`:ended` or
>   `:faulted`), every topology stream carries a `:disposition`, and `:busy?` is
>   false. A single turn never proves settlement; idle alone is insufficient.
>   Bounds are `run`'s problem, not the caller's. On bound exhaustion `run` forces
>   `close!` and returns `:partial` with `:reason :interrupted` (v1's
>   host-teardown reason, flow.cljc:1221–1237); it never fabricates a reason.

Replace the §6 "Output" bullet with:

> - **Output**: exactly one mode per call, stated in the API. **Collect**: `run`
>   drains the single egress stream's boundary reader from its boot-minted oldest
>   cursor to `:dao.stream/end` (tail coverage) and returns the records in `:out`.
>   **Sink**: `run` collects as above, then appends the records to the caller's
>   sink writer as a pipe-level boundary copy after settlement (memory-log has no
>   `attach!`, so the caller's stream is never a topology egress). `run` never
>   closes the caller's sink. Sink appends honor `:dao.stream/retry? true` with
>   bounded retry; a terminal sink failure folds into the returned disposition.
>   The returned `:disposition` is `:complete` only when the egress stream's flow
>   disposition is `:complete` AND collection reached `:end` (collect) or every
>   record was accepted (sink); otherwise `:partial`. `:reason` carries the flow
>   reason (`:producer-fault`, `:evicted`, `:upstream-warning`, `:interrupted`) or
>   the pipe-level `:sink-fault` for terminal sink delivery failure, and is nil on
>   `:complete`. `:out` is the collected prefix (provisional on `:partial`);
>   `:runtime` is post-teardown evidence, not resumable.

### A5 — Correct the join and fan-out layer claims (edits §3 v2:38–41 and §2)

In §3, replace "When it fires on completion of its arguments, that is a **join**
— a scheduling decision, not a transformation. Joins live at the graph layer,
where the waiting is written down." with:

> Waiting for several arguments is a **join**, not a transformation. v1 has no
> barrier-join scheduler: multi-input stages fire per item (`:fan-in-order`). A
> join is therefore encoded at the graph layer as a multi-input reducer with
> `:input :event` provenance that accumulates per-port state until its arguments
> settle. The waiting is written down in reducer state. Joins are forbidden in the
> pipe surface.

(§2 fan-out clarification is in A1.)

### A6 — Cut defstage; correct the §10 example (replaces §10, v2:109–122)

Replace §10 with:

> ## 10. Migration example (the wgpu re-target, for scale)
>
> ```clojure
> ;; The migration introduces a flow reducer adapter wrapping
> ;; yang.postgraphics.wgpu/transform (which emits [state' [[port value] …]]).
> ;; The adapter re-tags port pairs into one-stream tagged records (A8) and is
> ;; bound under its real qualified symbol in :fns. Options live in the stage map
> ;; (or Var metadata via normalize-live); :init carries inert pins/generation.
> (flow/run {:input source-items
>            :pipe  (list '-> 'yang.postgraphics.wgpu/flow-step)
>            :fns   {'yang.postgraphics.wgpu/flow-step adapter-fn}
>            :collect true})
> ;; consumer: split tagged records, gate on :complete + both expected kinds,
> ;; then commit (the boundary effect: present to a surface / write a compilation
> ;; database). :premature-end is the consumer's verdict on :complete with no
> ;; sealed artifact.
> ```
>
> `defstage` is **deferred** (cut from this ratification). Portable bare-symbol
> resolution still requires host `:fns` (v1 boot! resolves solely through `:fns`;
> no namespace loading). The "options at the stage, once" convenience already
> exists via stage maps and v1 Var/function metadata for live callables. A
> `defstage` design must separately answer portable binding before it is ratified.

### A7 — Commitment-gate precision (replaces §5, v2:57–63)

Replace §5 with:

> Consumers treat emitted records as **provisional** until settlement. Commit only
> when `run`'s returned `:disposition` is `:complete` AND all expected record kinds
> are present in `:out` (for wgpu: one sealed artifact set and its diagnostic).
> Gate on the disposition alone: **any** `:partial` — whatever the reason
> (`:producer-fault`, `:evicted`, `:interrupted`, `:upstream-warning`, or pipe-level
> `:sink-fault`) — commits nothing. Because the pipe surface has ONE output stream,
> the gate is single-stream + expected-kinds, superseding the earlier two-stream
> gate. A cleanly settled empty or member-only run returns `:complete` with zero
> records; the consumer derives its domain verdict (e.g. `:premature-end`) from the
> absent expected kinds, never from a flow fault. Flow discards exception data;
> interpreters test their own reasons against the reducer. This pattern is
> documented here and in tests; it is implemented by consumers, never by pipe.

### A8 — Migration completeness clause (add as §10.1)

> ### 10.1 Binding migration corrections
>
> The wgpu re-target carries the proven spec-review corrections
> (`collab/dao-postgraphics/1797914376161-…spec-review.gpt-6.2-sol.findings.md`):
> (a) the adapter re-tags each `[port value]` pair from `transform` into a single
> tagged record on the one output port; the tag vocabulary (`:yang.postgraphics/
> artifact`, `:yang.postgraphics/diagnostic`) is domain-owned and opaque to pipe;
> (b) the seal-form reducer emits at the `:seal` item (no end callback exists);
> trailing items fault via `:after-seal` → `:producer-fault`, and the commitment
> gate restores safety; (c) `:premature-end` is derived by the consumer from
> `:complete` + absent sealed artifact; (d) backpressure fixtures use
> `:dao.stream/retry? true` (bare `:full` is terminal); gap fixtures supply a valid
> successor cursor; (e) no invented function names — the adapter symbol is real
> and bound in `:fns`; (f) the gate tests assert the single-stream two-kind form,
> replacing the obsolete two-stream assertions.

---

## Properties confirmed passing review

- Law 1 unary normal form and its join/two-output exclusions are architecturally
  sound (A5 accuracy fix only).
- Law 2 payload agnosticism is inherited faithfully; pipe adds no domain keys, no
  `:on-end`, no interpreter hooks (v2:49–55; flow.cljc:21–35,701–733).
- The commitment gate as a consumer pattern (not core) is correct and necessary
  given v1's absent completion callback (flow.cljc:839–848).
- `run` is expressible purely over v1 public primitives; §7's frozen-v1 /
  stops-and-reports governance is correct and retained.
- SIGPIPE-style fault propagation matches v1 exactly (flow.cljc:722–739,759–773,
  981–1002).
- Portability constraints (§8) match v1 and the proven finding: no `array-map`,
  `:cljd`→`:jolt`→`:cljs`/`:default` order, no collection metadata, programmatic
  lists, no new transport, no lifecycle schema change.
- Non-goals (§9) correctly exclude multi-input/output, feedback, incremental run,
  durability/distribution, interpreter hooks, and performance claims from the pipe
  surface.
- No v1 amendment is required; v1 stays frozen.

## Implementation-round note (for the orchestrator)

The cancelled round's prompt
(`collab/dao-postgraphics/1797916800000-engineer-dao-stream-pipe.prompt.md`)
specifies a MULTI-port output API (`:outputs {:out-0 […] :out-1 […]}`,
"diagnostics as the second output port", lines 23,31–32,53–61) and an
`input-writer-or-readable` signature. That conflicts with the ratified v2 single
output stream (A4) and collection-or-finite-readable input (A3). Reissue the
implementation brief aligned to this ruling: single output, `:pipe` stage-only
list + `:fns` (A1/A6), internalized settlement protocol (A2), disposition folding
(A4), and the §10.1 migration corrections. The proven spec-review findings remain
binding for internals except where this ruling supersedes them (two-stream gate →
single-stream two-kind gate, A7; multi-port output → single-port tagged records,
A8).

Static architecture review only. No implementation or tests executed.