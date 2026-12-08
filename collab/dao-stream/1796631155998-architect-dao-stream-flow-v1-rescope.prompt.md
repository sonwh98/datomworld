Created-GMT: 2026-12-07 08:12:36 GMT
Created-Local: 2026-12-07 15:12:36 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Rescope dao.stream.flow v1 core and fix metadata/envelope/ergonomics issues

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-07 15:12:36 +07 | Status: active | Rationale: Highest-rigor architectural decomposition and invariant enforcement on an independent GPT family seat (authorized in docs/agents/routing-status.md).

Perform an architectural redesign and specification refinement of `docs/design/dao.stream.flow.md`.

## Read First
- `docs/design/datom.world.md`
- `docs/design/dao.stream.md`
- `docs/design/dao.stream.literal.md`
- `docs/design/dao.stream.flow.md`
- `docs/agents/malleability.md`
- `/Users/sto/workspace/dao.commerce/docs/design/dao.commerce.md` (motivating context: interpreters tapping `dao.stream`s to materialize data structures such as Hiccup -> HTML views)

## Architectural Problems to Resolve and Apply

Following an architectural review with the owner, resolve these four defects in `docs/design/dao.stream.flow.md` and apply the corrected design cleanly:

1. **No `^{...}` metadata for required semantics in EDN**:
   - Standard `pr-str` drops metadata silently unless `*print-meta*` is bound, EDN has no official `^meta` guarantee across serialization boundaries (CBOR/Transit/JSON strip it), and metadata-driven semantics violate inert-data explicitness.
   - Keep `(-> ...)` pipeline syntax with `#dao/stream` literals and callable functions (stateless functions `(f v)` and stateful reducers `(f s v)`, whether regular Clojure functions, `yin.vm` callables, or host IO functions — zero `:runner` / `:exec` wrapper layers).
   - Represent reducer/stage options (`:init`, `:id`, `:fan-in-order`, etc.) as **real EDN data** in serialized/EDN flow documents (for example, explicit plain data form/map/list rather than `^{...}`), while still permitting optional host-side function metadata (e.g., `(defn ^{:dao.stream.flow/reducer true :dao.stream.flow/init 0} ...)`) on resolved Clojure Vars/fns.

2. **Unambiguous return values / no domain-data collision**:
   - Returning a bare `state'` alongside `{:state state' :emit [...]}` collides with domain state maps containing `:state` (common in apps like `dao.commerce`, e.g., `{:state :paid}`), and stateless `(f v) -> v'` leaves `nil` ambiguous ("filter/emit nothing" vs. "append `nil`").
   - Define an unambiguous, collision-free return / emit contract (using qualified control envelopes such as `:dao.stream.flow/state` / `:dao.stream.flow/emit` / `:dao.stream.flow/halt` / `:dao.stream.flow/skip`, or an equally airtight contract) so arbitrary domain maps and `nil` payloads can never collide with flow control signals.

3. **Split v1 core vs. durable/advanced extensions**:
   - Slim `docs/design/dao.stream.flow.md` down to a tight, cohesive, immediately implementable **v1 core** (~250–500 lines) covering:
     - `#dao/stream` wiring, `(-> ...)` pipeline syntax (broadcast forks, routing forks, fan-in joins),
     - `:feedback true` cycles with quiescent-cycle settlement,
     - stateless & reducer callable functions (plain Clojure, `yin.vm` callables, host IO fns — no `:runner`/`:exec` layer),
     - `:process-local` bounded non-blocking `flow/step!`, retention/gap policies (`:complete`, `:evicting-snapshot`, `:evicting-command-with-reconcile`), close authority, and CLJ / CLJS / CLJD / Jolt portability.
   - Extract the heavy durability and global-ordering extensions (`:restartable` two-phase publication with `:op :claim`, `:remote-receipts`, poisoned journal reopen, `:logical-t` monotonic watermarks, `:evicting-delta-with-snapshots`) into a new dedicated specification **`docs/design/dao.stream.flow.durable.md`** so nothing is lost while v1 stays lean for `dao.commerce` and Yin-Yang.

4. **Local Clojure ergonomics + inert EDN**:
   - Support direct callable functions (`fn?` / `IFn`) in live Clojure / CLJS / CLJD / Jolt code alongside inert qualified symbols + `:fns` map when reading/serializing `.edn` flow documents, clearly defining the normalization boundary between live convenience and inert serializable IR.

## Permitted Write Scope
- **Allowed to modify/create ONLY**:
  - `docs/design/dao.stream.flow.md`
  - `docs/design/dao.stream.flow.durable.md` (new)
  - `docs/design/dao.stream.literal.md` (only if cross-reference updates are needed)
- Do **NOT** modify any `.clj`/`.cljc`/`.jolt` code files, other design docs, or `/Users/sto/workspace/dao.commerce/`.
- Do **NOT** run `git add`, `git commit`, or `git push`.

## Verification Required Before Responding
After writing/editing:
1. Parse every fenced `edn` block in `docs/design/dao.stream.flow.md`, `docs/design/dao.stream.flow.durable.md`, and `docs/design/dao.stream.literal.md` (if touched) via `clojure -M -e` with `{:readers {'dao/stream (fn [x] {:dao.stream.literal/value x})}}`.
2. Verify all internal markdown anchor links (`#...`) and all relative file links (`./...`) resolve cleanly.
3. Verify zero `^{...}` metadata reliance in EDN flow blocks and zero `:runner` / `:exec` / `:yin` / `:yang` leakage into `dao.stream.flow.md`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then summarize the exact architectural design decisions made, files created/modified (with line counts), and exact verification outputs.
