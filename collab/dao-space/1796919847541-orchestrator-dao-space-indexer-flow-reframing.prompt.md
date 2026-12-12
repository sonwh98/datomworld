Created-GMT: 2026-12-10 16:24:07 GMT
Created-Local: 2026-12-10 23:24:07 +07
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)

# Task: Reframe `dao.space.index` publication for `dao.stream.flow` (output-side decoupling)

Role: Lead Engineering Orchestrator

Implementers:
- Model: pending (Architect review / adjudication) | Assigned: 2026-12-10 23:24:07 +07 | Status: active | Rationale: Architectural adjudication and review of output-side reframing in `dao.space.index` before landing

## Owner's words (2026-12-10, verbatim)

> "> Inside dao.stream.flow: No, because the mismatch is on the output side, not the input side."
> "This is what I want to fix."

> "dao.space indexer is an observer of dao.stream that folds the stream into btree index and sends those bytes into via dao.stream dao.jing for storage"

(Owner instructions quoted verbatim above; the analysis, reframing, and review
scope below are this seat's working-out of them, subject to Architect
adjudication and independent review per `docs/agents/roles/orchestrator.md`.)

## Follow-up owner questions (2026-12-10, verbatim)

> "When a dao.space indexer folds over the dao.stream, why does it need publish! ? it can send that folded data structure bytes directly to dao.jing. right?"
> "It seems if we remove the legacy publish! , would transact! work?"
> "So no functionality is lost if we remove publish! ?"
> "Would yin.repl be able to store code on dao.space with publish! removed?"

## Caller audit & removal analysis for `dao.space.index/publish!`

Following the owner's questions, this seat audited every caller of
`dao.space.index/publish!` across `datomworld` and `dao.commerce`:

1. **`transact!` is completely unaffected**:
   - `dao.space.transactor/transact!` (`src/cljc/dao/space/transactor.cljc:264`)
     only writes `{:dao.space/transaction {:t :datoms}}` to `:local-stream`.
   - `dao.space.transactor/publish!` (`transactor.cljc:313`) and
     `dao.space.schema/publish!` (`schema.cljc:1091`) call
     `dao.space.index/publish-index!` (the bulk publication path), not
     `dao.space.index/publish!`.
2. **Only one production caller in `datomworld/src` — `yin.repl.index`**:
   - `src/cljc/yin/repl/index.cljc:537` (`enqueue-publication`) is the sole
     production caller of `dao.space.index/publish!` in `datomworld`.
   - `yin.repl.index` allocates a fresh complete-retention `memory-log`
     (`intake`) per round in `open-publication`, passes it to
     `restore-session`, calls `index/publish!`, and immediately throws on any
     status other than `:ok` or `:refused` — it never uses `flush-staged` or
     `:full` backpressure resumption.
   - Its bulk fallback (`bulk!`, line 523) calls `transactor/publish!` ->
     `dao.space.index/publish-index!`, which is unaffected.
   - Migrating `yin.repl.index` to `(index/publish consumer)` and appending
     `(:payloads pub)` to the round's `intake` preserves 100% of `yin.repl`
     code storage on `dao.space` (including policy-refusal fallback to `bulk!`).
3. **Downstream `dao.commerce/src`**:
   - Only legacy `src/cljc/dao/commerce/indexer.cljc:104` still calls
     `index/publish!`; the active `dao.commerce/flow.cljc` path already uses
     `index/publish` in the uncommitted prototype.
4. **What `publish!` + `flush-staged` actually existed for**:
   - `publish!` and the `:staged` / `:next` / `flush-staged` `:full`-resumption
     state machine only existed because `dao.stream.observer/run-on-stream` had
     no outbound stream abstraction and therefore required an injected `:intake`
     writer inside the consumer state.
   - Under `dao.stream.flow`, Flow owns outbound `dao.stream` appends and
     backpressure. Keeping `fold-batch` separate from `publish` still provides
     write-amplification / cadence control (fold *N* batches before CBOR/SHA-256
     serialization) and zero-storage-cost live-query-only observers
     (`index/db-value`), without needing imperative `publish!` or `flush-staged`.
   - Removing `publish!` + `flush-staged` + `:intake`/`:staged` session machinery
     loses no production functionality once `yin.repl.index:537` is migrated to
     `index/publish`.

## Read first

- `docs/design/dao.space.index.as-observer.md` (especially §2.1, §4.1, §4.2, §6)
- `src/cljc/dao/space/index.cljc` (`session`, `build-publication`, `publish`, `publish!`, `flush-staged`, `restore`)
- `src/cljc/yin/repl/index.cljc` (`restore-session`, `enqueue-publication` lines 465–560)
- `src/cljc/dao/space/transactor.cljc` (`transact!`, `publish!`)
- `test/dao/space/index_test.cljc`
- Downstream consumer illustrating the impedance: `/Users/sto/workspace/dao.commerce/src/cljc/dao/commerce/flow.cljc` (`make-space-indexer-fn`)

Every claim about uncommitted tree state below is something this seat observed
at handoff time, not verified fact — re-derive state from `git log`,
`git status`, and the real diff before acting.

## Problem: output-side adapter impedance with `dao.stream.flow`

`dao.space.index` is already framed as a pure `dao.stream` observer on the
**input** side (`docs/design/dao.space.index.as-observer.md`):
`fold-batch : index-state batch -> index-state'` is a pure persistent fold over
the four covered `dao.data.btree` indexes (`:eavt`, `:aevt`, `:avet`, `:vaet`),
requiring no stream handle and performing no I/O.

On the **output** side, however, `dao.space.index/publish!` coupled two
distinct responsibilities in one function:

1. **Delta publication construction**: storing dirty B-tree subgraphs through
   the session's persistent recording storage (`bt/store-tree`), constructing
   the manifest, enforcing `publication-policy` (`::uncertified-reuse`,
   `::oversize-payload`), and assembling the ordered payload vector
   (children-before-parents node blobs, manifest last).
2. **Imperative stream delivery**: calling `stream/append!` onto an injected
   `:intake` `IDaoStreamWriter` (`attempt-publication`) and managing `:staged` /
   `:next` backpressure resumption for `dao.stream.observer/run-on-stream`.

In `dao.stream.flow`, stages are pure value-returning reducers
(`{:dao.stream.flow/state s' :dao.stream.flow/emit {...}}`) and the Flow
runtime owns every outbound `#dao/stream` edge, append, backpressure boundary,
and close/fencing contract. Because `publish!` required an `IDaoStreamWriter`
on `:intake` (and `restore` likewise rejected `:intake nil`), downstream Flow
compositions like `dao.commerce/flow.cljc` were forced to fabricate a fake
atom-backed `IDaoStreamWriter` (`collector-writer`) to intercept `publish!`'s
imperative appends, reset the atom each turn, and re-emit the captured blobs
onto Flow's `:intake` output port.

## Reframing

Align `dao.space.index`'s output boundary with the owner's model:

> A `dao.space` indexer is a `dao.stream` observer that folds an observed
> `dao.stream` into persistent covered `dao.data.btree` indexes and emits the
> resulting delta node blobs and manifest onto a `dao.stream` bound for
> `dao.jing` storage.

Concretely, separate **publication construction** from **imperative stream
delivery**:

1. **Shared core (`build-publication`)**: private helper in `dao.space.index`
   that stores dirty subgraphs via `:storage`/`:recorder`, builds the manifest,
   enforces `publication-policy`, and returns either
   `{:status :ok :manifest m :payloads [...]}` or `{:status :refused ...}` —
   without touching `:intake` or draining `:recorder`.
2. **Value-returning `dao.space.index/publish`**: public companion to
   `publish!` for `dao.stream.flow` and any composition that owns outbound
   `dao.stream` appends:
   - Requires no `:intake` writer on the session.
   - Enforces the same staged-publication guard (throws if a `publish!`
     publication is currently staged) and the same `publication-policy` checks.
   - On `:ok`, drains `:recorder`, updates `[:publish :manifest]` on the
     returned `:state` (so `checkpoint` works directly), and returns:
     `{:status :ok, :state s', :manifest m, :manifest-address addr, :payloads [...]}`.
   - On `:refused`, returns the refusal map unchanged.
3. **Preserved imperative `dao.space.index/publish!` (candidate for removal)**:
   currently refactored in the prototype to call `build-publication` +
   `attempt-publication` (preserving 100% of existing `run-on-stream` /
   `flush-staged` / `:full` semantics), pending Architect adjudication on
   whether to remove `publish!`, `flush-staged`, and `:intake`/`:staged`
   machinery outright after migrating `yin.repl.index:537` to `index/publish`.
4. **Symmetric `:intake nil` in `restore`**: `session` already permits
   `:intake nil`; `restore` is updated to permit `:intake nil` as well so
   Flow-managed sessions can checkpoint and restore without fabricating a dummy
   writer (`publish!` still throws if called without a writer).

With this split, a `dao.stream.flow` stage composes directly:
`fold-batch` -> `publish` -> emit `(:payloads pub)` to the `dao.jing` intake
stream port and `(:manifest-address pub)` to the candidate verification port.
No `collector-writer`, no hidden sink atom, and no protocol-impedance shim.

## Current prototype state in working trees (uncommitted; verify from diff)

- `/Users/sto/workspace/datomworld` (`master@807bbf6f`, uncommitted):
  - `src/cljc/dao/space/index.cljc`: extracted `build-publication`, added
    `publish`, refactored `publish!`, allowed `:intake nil` in `restore`,
    updated `session` and `restore` docstrings.
  - `test/dao/space/index_test.cljc`: added
    `publish-returns-delta-payloads-without-intake-writer` and
    `publish-enforces-policy-refusal-and-staged-guard`.
  - Local JVM check: `clojure -M:test -n dao.space.index-test` — 62 tests,
    587 assertions, 0 failures, 0 errors.
- `/Users/sto/workspace/dao.commerce` (`main@790f08b`, uncommitted):
  - `src/cljc/dao/commerce/flow.cljc`: deleted `collector-writer` and `sink`
    atom; `make-space-indexer-fn` creates `(index/session {:mode :resolved :schema {} :branching-factor 32})` and calls `(index/publish folded)`.
  - Local JVM check: `clojure -M:dev:test` — 30 tests, 536 assertions,
    0 failures, 0 errors.

## Questions for Architect adjudication & review scope

1. **Remove `publish!` + `flush-staged` vs. keep `publish` / `publish!` pair**:
   Given the caller audit above (`yin.repl.index:537` is the only production
   caller in `datomworld/src` and never uses `flush-staged` or `:full`
   resumption; `transact!` and `transactor/publish!` are unaffected), should
   we:
   - **Option A (remove legacy imperative path)**: migrate `yin.repl.index` to
     `index/publish`, delete `publish!`, `flush-staged`, `attempt-publication`,
     `publication-terminal`, and `:intake`/`:staged` session machinery from
     `dao.space.index`, and update `docs/design/dao.space.index.as-observer.md`
     §2.1 / §4.1 and `test/dao/space/index_test.cljc` accordingly; or
   - **Option B (keep both)**: retain `publish!` / `flush-staged` for
     `dao.stream.observer/run-on-stream` compatibility alongside `publish`, and
     document both in `docs/design/dao.space.index.as-observer.md`?
2. **Recorder state on policy refusal**: When `build-publication` refuses with
   `::oversize-payload` or `::uncertified-reuse`, `bt/store-tree` has already
   recorded dirty blobs in `:recorder` before the ceiling check (matching
   existing `publish!`). Confirm whether `publish` should keep that exact
   behavior or reset `:recorder` on refusal.
3. **Checkpoint / restore & F2 invariants**: Confirm that allowing
   `:intake nil` in `restore` (or removing `:intake` entirely under Option A)
   and updating `[:publish :manifest]` in `publish` preserves all §4.1
   (`:strong` ref-type, no refault through drained recorder) and §4.2
   (`checkpoint` / `verify-candidate` / `certify-closure!`) invariants.
4. **Cross-host verification**: Before any commit/push (which remains gated on
   Architect sign-off or explicit user instruction per the Coordination
   contract), confirm `dao.space.index-test` (and `yin.repl.index-test` if
   Option A is chosen) passes across `clj`, `cljs`, and `cljd` lanes.

## Deliverable instructions (headless read-only run)

Inspect the referenced files and `git diff` / `git status` directly. Produce
the complete architectural adjudication covering Questions 1–4 without waiting
for human input, and state clearly whether Option A or Option B is approved
(along with any required adjustments before landing).
