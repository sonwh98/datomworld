Created-GMT: 2026-12-22 04:39:36 GMT
Created-Local: 2026-12-22 11:39:36 +07
Coding-Agent: qwen-cli
Session-ID: pending
# Task: Migrate yang.postgraphics.wgpu Stage onto dao.stream.flow with :lifecycle Settlement

Role: DaoStream and Distributed Protocol Engineer (`docs/agents/roles/stream-engineer.md`)

Implementers:
- Model: qwen-cli (pro subscription, per `docs/agents/routing-status.md` 2026-12-22 directive) | Assigned: 2026-12-22 11:39:36 +07 | Status: active | Rationale: Scoped two-file protocol/stage refactor with pure-logic multi-runtime verification (no GPU adapter required).

## Context & Problem Statement

`yang.postgraphics.wgpu` currently runs on `yang.stage` (`src/cljc/yang/postgraphics/wgpu.cljc`, lines 14 and 257–290). Because `yang.stage` has no `:lifecycle` stream or `:complete`/`:partial` settlement disposition, `yang.postgraphics.wgpu` had to implement a makeshift physical-EOF gate inside its driver:

- On `:seal`, `transform` compiles the generation and stashes the result in `:prepared` while emitting `[]`.
- `advance` intercepts `(= :end (:status next-run))`, manually stuffs `:prepared` into `:outbox`, and re-invokes `stage/step` to flush—strictly to prevent publishing an artifact if a stray item or duplicate `:seal` arrives after `:seal`.

Under `dao.stream.flow`, physical-EOF interception inside the producer is unnecessary and out of scope for `dao.stream.flow` itself:

- **`dao.stream.flow` stays strictly payload-agnostic**—it must NOT gain an `:on-end` hook or interpreter-specific seal semantics. Its job is routing, backpressure latching, gap policy, and publishing stream settlement (`:complete` vs `:partial`) on `:lifecycle`.
- **`yang.postgraphics.wgpu` becomes a standard `dao.stream.flow` reducer interpreter** (`:reducer true :result :control`). On `:seal`, it validates and emits the compiled artifact and diagnostic directly on its output ports while keeping `:sealed true` in state (without halting). If a trailing item or duplicate `:seal` arrives afterward, the interpreter throws (`:after-seal`), causing `dao.stream.flow` to fault the stage and settle downstream outputs on `:lifecycle` as `{:dao.stream.flow/disposition :partial :dao.stream.flow/reason :producer-fault ...}`. Downstream consumers gate commitment on `:lifecycle` `:complete`, not on producer-internal EOF buffering.

## Required Reading

Read these files in full before editing:
1. `docs/agents/roles/stream-engineer.md`
2. `docs/design/dao.stream.flow.md`
3. `src/cljc/dao/stream/flow.cljc`
4. `src/cljc/yang/postgraphics/wgpu.cljc`
5. `test/yang/postgraphics/stage_test.cljc`
6. `docs/design/dao.postgraphics.v11.md` (Section 5.0, lines 315–331, for context only)

## Authorized File Scope

Modify **only** these two files:
- `src/cljc/yang/postgraphics/wgpu.cljc`
- `test/yang/postgraphics/stage_test.cljc`

Explicitly **out of scope** (do NOT edit):
- `src/cljc/dao/stream/flow.cljc` — **Hard invariant**: do NOT add `:on-end` or any interpreter-specific hook to `dao.stream.flow`.
- `src/cljc/yang/stage.cljc`
- `src/cljc/yang/postgraphics/catalog.cljc` (verified: only calls `wgpu/project` and `wgpu/address`)
- `docs/design/dao.postgraphics.v11.md` (Section 5.0 doc update will be handled in a separate follow-up once code lands)

If you discover any caller or dependency outside these two files that requires edits, stop and report it rather than expanding scope.

## Requirements & Acceptance Criteria

### 1. Refactor `src/cljc/yang/postgraphics/wgpu.cljc` onto `dao.stream.flow`
- Replace `[yang.stage :as stage]` with `[dao.stream.flow :as flow]`.
- Keep all pure compilation, validation, packing, and projection functions (`project`, `address`, `compile-set`, etc.) intact with zero behavioral regression.
- Update `transform` (or add a clean `:reducer true :result :control` callable) to follow `dao.stream.flow`'s control-map contract:
  - Signature: `(fn [state item] ...)` returning `{:dao.stream.flow/state next-state :dao.stream.flow/emit {:yang.postgraphics/artifact [...] :yang.postgraphics/diagnostic [...]}}` (omitting or passing empty vectors when nothing is emitted).
  - Preserve every existing validation rule and error reason (`:after-seal`, `:generation`, `:generation-size`, `:complete`, `:seal-count`, duplicate member, cyclic dependency, invalid material).
  - Remove `:prepared` buffering completely:
    - On `:complete`: validate empty `:members` and `(<= (count (:members item)) 4096)`, compile, and return `{:dao.stream.flow/state (assoc state :sealed true) :dao.stream.flow/emit (compile-emissions pins (:members item))}`.
    - On `:seal`: validate `(= (count members) (:count item))`, compile, and return `{:dao.stream.flow/state (assoc state :sealed true :members []) :dao.stream.flow/emit (compile-emissions pins members)}` **without** `:dao.stream.flow/halt true`.
    - On default member item: validate and accumulate into `:members`, returning `{:dao.stream.flow/state next-state}` (no emissions).
    - Any item (member, `:complete`, or duplicate `:seal`) arriving when `(:sealed state)` is truthy throws `(ex-info "Item after seal" {:reason :after-seal})`.
- Replace `open-stage` / `advance` with `dao.stream.flow`-backed wiring:
  - Build the pipeline spec programmatically using `(list '-> ...)` (never via `clojure.edn/read-string` on list literals, which attaches `{:line :column}` metadata in Jolt).
  - Ensure `:init` state `{:pins pins :generation generation :members [] :bytes-used 0}` is pure inert data with no collection metadata.
  - Configure input stream edge with `:retention :complete` so `:dao.stream/gap` enforces `dao.stream.flow`'s `:gap-policy :halt` fault behavior.
  - Wire the declared output ports (`:yang.postgraphics/artifact` and `:yang.postgraphics/diagnostic`) and expose the `:lifecycle` stream on the returned runner/handle so callers and tests can observe `:complete` vs `:partial` settlement.
  - Support stepping (`advance` -> `flow/step!`) and explicit cleanup (`flow/close!` if needed) without any manual `:status :end` interception or `:outbox` injection.
- **4-runtime portability (CLJ, CLJS, CLJD, Jolt)**:
  - Never use `array-map` (undefined in `cljd.core`).
  - If any reader conditionals are added, keep strict order: `:cljd` -> `:jolt` -> `:clj`/`:default`.

### 2. Update `test/yang/postgraphics/stage_test.cljc`
Preserve and strengthen all four test cases against the `dao.stream.flow` contract:
1. `lossless-output`:
   - Test both `[complete]` and `[member seal]` under output backpressure (`:dao.stream/full` on `:yang.postgraphics/diagnostic`).
   - Verify `dao.stream.flow` latches pending output across retries without re-invoking `transform` or duplicating already-accepted items on `:yang.postgraphics/artifact`, produces exact output parity with an uninterrupted run, and settles `:lifecycle` with `:dao.stream.flow/disposition :complete`.
2. `finite-tail`:
   - Verify `[member seal seal]` and `[member seal member]` fault the stage on the trailing item and publish `:dao.stream.flow/disposition :partial` with `:dao.stream.flow/reason :producer-fault` on `:lifecycle` (confirming downstream can distinguish a faulted post-seal stream from a `:complete` one).
   - Verify an unsealed premature end (`[member]` followed by `stream/close!` on input) emits zero artifacts and zero diagnostics.
   - Verify all remaining validation faults (count mismatch, duplicate member, cyclic dependency, wrong generation, invalid material) fault the stage, emit no artifact, and settle `:lifecycle` `:partial` (`:producer-fault`).
   - Verify on an unclosed input stream after `[member seal]`: the compiled artifact and diagnostic are emitted on `:seal`, while `:lifecycle` remains unsettled (open / no `:complete` record yet) until `stream/close!` is called on the input and `advance` runs to settlement.
3. `lossless-gap`:
   - Verify `:dao.stream/gap` on the input stream faults the stage under `:retention :complete` (`:gap-policy :halt`) and settles `:lifecycle` `:partial`.
4. `dependency-closure-before-publication`:
   - Verify dependent `:indices` compiles after `:mesh`, emits expected artifact/diagnostic, and settles `:lifecycle` `:complete`.

Do NOT weaken existing assertions or drop fault scenarios.

## Self-Verification

Run these checks and include their exact command lines and results in your report:
1. Focused Clojure test:
   ```bash
   clojure -M:test -n yang.postgraphics.stage-test
   ```
2. Related `dao.stream.flow` regression test (confirm zero unintended impact):
   ```bash
   clojure -M:test -n dao.stream.flow-test
   ```
3. Additional runtimes (CLJS and/or Jolt) if configured in this checkout for `yang.postgraphics.stage-test`, plus lint/format check (`clj-kondo` / `cljstyle` if available).
4. Inspect final diff:
   ```bash
   git status -s
   git diff --stat
   ```

## Constraints & Handoff

- Work only in `src/cljc/yang/postgraphics/wgpu.cljc` and `test/yang/postgraphics/stage_test.cljc`.
- Preserve any unrelated working-tree changes.
- Do NOT commit, merge, or push.
- Begin your final response with `Completed-GMT:` and `Completed-Local:` timestamps, followed by a concise summary of changes, verification output, and any follow-up note needed for `docs/design/dao.postgraphics.v11.md` §5.0.

---

## SPEC-REVIEW AMENDMENTS (codex 1797914376161...spec-review.gpt-6.2-sol.findings.md — DISPATCH-WITH-AMENDMENTS; BINDING, read the findings file in full)

The following corrections supersede conflicting text above:

1. **Preserve :premature-end separately from flow settlement.** The caller-facing WGPU result must report :premature-end for cleanly-settled input (empty or member-only, no :seal) with zero records on both ports — derived from completed output evidence / ended reducer state, NOT by intercepting physical EOF inside the reducer. Do NOT weaken the existing :premature-end assertions (v11 §5.0 requires them).
2. **Consumer commitment rule (replaces the brief's commitment text).** Treat emitted artifact+diagnostic records as PROVISIONAL. Commit requires: exactly one expected pair for the run AND complete dispositions on BOTH corresponding output streams matched by ::flow/stream + :dao.stream/identity with tail coverage. NEVER commit on the input's complete record, a single output, or an OK diagnostic.
3. **Bootable topology (replaces "open-stage/advance wiring" text).** Normalize {::flow/version 1 :streams ... :interpreters [...]} via (list '-> ...); wrap declarations in dao.stream.literal/stream-literal; ::flow/retention :complete on the INPUT declaration; one created ::flow/boundary :ingress memory-log + two created :egress logs; ordered tagged output refs (::flow/ref + ::flow/port, artifact then diagnostic); flow/boot! with qualified stage symbol, distinct complete-retention :lifecycle log, :boundary-writers {input-id {:settlement-stream settlement-log}}; signal the settlement log ({... ::flow/writer-settled? true}) instead of closing the ingress writer; bound flow/step! loops (a single turn or :busy? false does NOT prove settlement); drain+close egress readers, verify flow/close! ::flow/ok resuming from returned runtime on ::flow/pending; close host-owned logs separately.
4. **Retry semantics (BLOCKING correction).** Backpressure retry must return {:dao.stream/outcome :dao.stream/full :dao.stream/retry? true} — a bare :dao.stream/full is TERMINAL under flow (unlike yang.stage/step). Count reducer invocations via a host binding; assert stable cursor, identical pending diagnostic, one accepted item, exactly one artifact across ≥2 failed attempts.
5. **Validation reasons**: empty :complete members / >4096 / duplicates → :membership; unresolved/cyclic dependencies → :closure; preserve wgpu.cljc:225-270 validation order (cumulative canonical bytes incl. seal, member cap, artifact cap, specialization). compile-emissions returns a PORT MAP of singleton vectors (a raw vector broadcasts to every port). Keep :halt absent on both completion forms. Test reasons directly against the reducer (flow discards exception data). Add malformed-:complete and mixed member/:complete fixtures.
6. **Gap fixture**: return a valid successor cursor with :dao.stream/gap; assert oldest-anchor requested, no adoption, stage fault :dao.stream/gap, zero data, both outputs partial.
7. **Scope**: two files confirmed sufficient (repository search: stage callers only in stage_test.cljc). array-map ban stands (cljd core lacks it). Reader-conditional order: :cljd → :jolt → :cljs → :default. Flow rejects collection metadata recursively — keep :init pure inert data. Add the configured CLJD lane to self-verification; report unavailable lanes individually.
8. Explicitly document the provisional→commit gate as the runner contract (no existing downstream consumer implements it) — note for the §5.0 follow-up.
