# DaoStream Flow durable and ordered extensions

These opt-in protocols extend the [process-local core](./dao.stream.flow.md). A core-only host rejects extension options before acquisition. Stage declarations and payload results follow the core grammar. Internal checkpoint, lifecycle and transport records below have their own schemas.

## Control-stream claim

Control envelopes:
- **`[:persistence i]` initial claim (`:op :claim`)**: Before issuing `:read` or
  `:replace`, the flow runtime sends `{:execution-id eid :interpreter-id i :request-id r :op :claim}`
  on `[:persistence i] :requests`; the store answers
  `{:execution-id eid :interpreter-id i :request-id r :op :claim :owner-epoch <pos-int> :revision <rev> :record <rec-or-nil>}`,
  granting an exclusive fencing epoch for all subsequent transitions.
Producerless inputs in every mode use the [core settlement binding](./dao.stream.flow.md#boot-bindings-and-runtime-records).

### Replay Guarantees Scoped by Input Sequence, Fan-In, and Mode

Replay determinism is explicitly scoped—never claimed unconditionally across
arbitrary interleavings:

| Topology / Interpreter Class | Final Folded State | Projected / Emitted Sequence |
| --- | --- | --- |
| Single-input (or fixed recorded interleaving), 1-arg stateless or stateful fold | Identical across any tick grouping | Identical emission sequence for deterministic callables across any tick grouping |
| Single-input (or fixed recorded interleaving), reducer with `:result :control` snapshot emissions | Identical across any tick grouping | Identical emissions for the fixed input sequence |
| Multi-input, **commutative + associative** fold (`⊕`) | **Identical across any arrival interleaving** and any tick grouping | Quiescent projection identical; intermediate projections depend on interleaving |
| Multi-input, **non-commutative** fold with `:fan-in-order :logical-t` | **Identical** across any arrival timing (gated by strict watermark/progress evidence) | Stateful fold emits identical sequence; control emissions match at quiescence |
| Multi-input, **non-commutative** fold with `:round-robin` or `:declaration-order` | Deterministic only for a **fixed recorded interleaving** | Deterministic only for a fixed recorded interleaving |


## Delta streams

**`:evicting-delta-with-snapshots`** — bounded evicting transport carrying
   qualified snapshot and delta envelopes:
   `{:dao.stream.flow/kind :snapshot :dao.stream.flow/watermark w :dao.stream.flow/state ...}`
   and `{:dao.stream.flow/kind :delta :dao.stream.flow/t t :dao.stream.flow/patch ...}`.
   - **Producer obligation**: Producers must emit an initial `:snapshot` before
     any `:delta` (and a final `:snapshot` before settlement if uncommitted
     deltas followed the last snapshot).
   - **Port-level delivery gate (`:gap-policy :await-snapshot`)**: Observing
     `:dao.stream/gap`—or reading a `:delta` as the first element after late
     cursor minting—places that **port** in `:status :awaiting-snapshot`,
     suppressing `:delta` envelopes on that port until a `:snapshot` arrives.
     When a `:snapshot` with `:dao.stream.flow/watermark w` arrives, the
     runtime delivers the `:snapshot` event to the reducer callable `(f s v)` with `:input :event` as normal
     port input (never overwriting multi-port interpreter `state` directly),
     records `:snapshot-watermark w` on the port, exits `:awaiting-snapshot`,
     and requires the callable to replace its fold state with the snapshot state. Validate exactly one input, `:input :event` and `:reducer true` for this policy. The runtime skips any subsequent stale/duplicate `:delta` with `t <= w` while
     requiring strictly increasing admitted delta times. Fault before invocation on any other non-increasing time.

### Fan-In Ordering, Strict Watermarks, and Equal-Time Tie-Breaking

Every interpreter declares `:fan-in-order`; it is forced to `:single` when
`(count :in) <= 1`. All `:in` ports participate:

- **`:round-robin`**: Maintains a persisted `:next-port-index` across ticks and
  reads one event per ready port in rotation (skipping `:blocked`,
  `:read-stalled`, `:awaiting-settlement`, `:reattaching`, and settled-exhausted ports) up to `:max-events-per-tick`.
  Guarantees fairness when one input is continuously ready.
- **`:declaration-order`**: Drains ports in `:in` order with a
  per-port quantum `(max 1 (quot max-events-per-tick (count :in)))`. Resumes at
  the next port if the total budget ends before a rotation completes.
- **`:logical-t`**: Globally ordered merge across single-writer input streams
  carrying monotonic integer logical time extracted via `:t-path` (default
  `[:t]`, or e.g. `[:dao.space/transaction :t]`).
  - A live producer callable runs only on input and need not synthesize idle watermarks. Consumers wait for a qualifying watermark or for that producer to settle before releasing a cached head.
  - **Single-writer watermark provenance & record classification**: Because a
    monotonic watermark promise over a stream cannot hold across uncoordinated
    concurrent writers, `validate-ir` rejects any `:logical-t` `:in` port whose
    canonical stream has `> 1` producers
    (`:dao.stream.flow/multi-writer-logical-t-input`). After unwrapping any
    `:wire :identified` outer envelope:
    1. A map containing `:dao.stream.flow/watermark` is classified as a
       watermark control record (its value `w` must be an exact integer, else
       fault with `:invalid-watermark`), consumed by the `:logical-t` scheduler
       and **never passed to the callable**. Per `datom.world.md` (*Peer observers,
       one stream*), watermark maps on a stream are ordinary data visible to any
       peer observer of that stream, so peer observers ignore
       `:dao.stream.flow/watermark` or consume dedicated media.
    2. Every other element is classified as a data record and must carry an
       exact integer `t` at `(get-in value t-path)` (per-port `:t-path` override
       or interpreter `:t-path`); missing or non-integer `t` faults the
       interpreter with `{:dao.stream.flow/defect :invalid-logical-t :port p :t-path t-path :cursor c}`.
  - **Cached head peeks**: Peeking an unconsumed data head on port `p` via
    `next h C` counts `1` toward `:max-events-per-tick` on the tick it is read
    and caches `{:before-cursor C :after-cursor C' :value val :t t}` in port
    scheduler state; subsequent ticks reuse the cached head without re-calling
    `next h C`, advancing the port cursor to `C'` only when `(t, p)` is
    eligible and folded.
  - **Full sort key**: Every data record on port `p` (0-based `:in` declaration
    index) at logical time `t` has full sort key `K(t, p) = (t, p)` under
    lexicographic order: `(t_1, p_1) < (t_2, p_2)` iff `t_1 < t_2` or
    `(t_1 == t_2 and p_1 < p_2)`. Equal `:t` therefore always breaks ties
    strictly by `:in` declaration index (`0 < 1 < ...`), then within-stream
    position.
  - **Strict inclusive watermark contract**: A watermark control record
    `{:dao.stream.flow/watermark w}` on port `p` is a monotonic producer
    promise that **all future data records on port `p` have `t > w`** (i.e.,
    `t <= w` is permanently excluded on port `p`, and watermarks themselves
    must satisfy `w_new >= w_prev`). Because `t` is discrete integer logical
    time, the minimum possible future full sort key on a `:blocked` port `p`
    with watermark `w_p` is `(w_p + 1, p)`.
  - **Full sort-key eligibility rule**: A cached data head `(t_A, p_A)` on port
    `p_A` is **eligible** to be folded **if and only if** every other input
    port `p != p_A` satisfies at least one of:
    1. `p` is **settled-exhausted** per the [Port-Completion Rule](./dao.stream.flow.md#port-completion-rule)
       (a bare handle `:dao.stream/end` without settled tail verification does
       **not** satisfy this clause), OR
    2. `p` holds a cached data head `(t_p, p)` with `(t_A, p_A) < (t_p, p)`
       (i.e., `t_p > t_A`, or `t_p == t_A` and `p_A < p`), OR
    3. `p` is not settled-exhausted (`:blocked`, `:read-stalled`,
       `:awaiting-settlement`, or `:reattaching`) and already holds a prior
       watermark `w_p` such that `(t_A, p_A) < (w_p + 1, p)`—equivalently:
       - `w_p >= t_A` when `p < p_A` (excluding any future `(t_A, p)` which
         would precede `(t_A, p_A)`), and
       - `w_p >= t_A - 1` when `p > p_A` (even if `p` later emits `t_A`,
         `(t_A, p_A) < (t_A, p)` still holds).
  - If any port fails this condition (including a port in `:reattaching`,
    `:awaiting-settlement`, `:read-stalled`, or `:faulted` without a qualifying
    watermark), `(t_A, p_A)` is **not** consumed; the interpreter retains
    `before-cursor` in port state and yields waiting for watermark evidence (or
    faults if a port reached terminal `:faulted`).
  - **Producer watermark-violation handling**: If a producer violates its
    contract by emitting a data record with `t <= w_p`, an out-of-order record
    `t < last_t` on the same port, or a regressive watermark `w_new < w_prev`,
    the runtime **never** silently folds or reorders the late record. It
    records `{:dao.stream.flow/defect :watermark-violation :port p :stream s :watermark w_p :observed-t t :cursor c}`
    and transitions the interpreter to faulted.
  - **`:logical-t` across restart**: Like every `:restartable` interpreter, a
    `:restartable` `:logical-t` consumer requires every input stream to have
    `:durable-identity? true` (such as `:dao.stream/journal` opened via
    `:mode :open`—never `:dao.stream/memory-log`). Its durable checkpoint
    freezes per-port `{:watermark w_p :last-t t_p :cached-head ...}` alongside
    opaque cursors and verifies every input identity before resuming.

## Staged Publication, Wire Identity, and Crash Recovery

### Payloads, Emission Identity, and `:effect-key-path`

By default, the runtime appends each interpreter's emitted value verbatim
(`:wire :raw`). An edge requiring generic deduplication may declare
`:dao.stream.flow/wire :identified` on its stream declaration (lowered to
`:wire :identified` on the IR stream record, omitting `:wire` for `:raw`).
`validate-ir` checks wire agreement across aliases, producers, and consumers.
On `:wire :identified` ports, the runtime wraps each appended item as:

```edn
{:dao.stream.flow/emission-id [:run-7 :router 42 :out-b 0]
 :dao.stream.flow/value       {:order 81}}
```

and unwraps `:dao.stream.flow/value` only on `:in` ports whose canonical
stream declares `:wire :identified`.

The emission ID tuple is
`[execution-id interpreter-id publication-seq out-port item-index]`:
- `execution-id` equals the required host option `:run-id`, stable on resume and unique per independent rebuild in the destination scope. Store and verify SHA-256 digests of canonical CBOR IR and of the host-supplied symbol-to-immutable-code-version map (`:code-identity`).
- One `publication-seq` is allocated per prepared publication (one invocation’s control emission), with
  items numbered densely per output port (`0, 1, ...`).
- On a `:wire :raw` edge requiring remote-receipt reconciliation under
  `:replay-policy :restartable`, the output port **must** declare an inert
  `:dao.stream.flow/effect-key-path` (lowered to `:effect-key-path`, a
  non-empty vector of keywords or non-negative integers such as
  `[:tx/correlation-id]`) extracting a non-nil portable deduplication key from
  each emitted value; omitting `:effect-key-path` on a `:wire :raw`
  remote-receipt port fails `flow/boot!`, and emitting a value missing a
  portable key at `:effect-key-path` faults the interpreter before sending. On
  `:wire :identified` edges, `[:dao.stream.flow/emission-id]` serves as the
  default `:effect-key` without modifying external `:raw` wire formats.

DaoStream cursors are opaque and stored intact in checkpoints. Because a cursor
frontier can correspond to multiple arrival interleavings, `emission-id`
identifies a specific prepared publication: retrying a prepared publication
reuses the exact stored wire payloads and IDs, whereas an independent rebuild
gets a fresh `execution-id`.

### Publication and Restart Protocol

`:replay-policy :process-local` retains pending publication state in
memory across turns; after process death, a fresh runtime starts from the
domain's declared bootstrap.

To continue an interrupted publication across process death, declare
`:replay-policy :restartable` on the interpreter. For **every** `:restartable`
interpreter (under `:single`, `:round-robin`, `:declaration-order`, or
`:logical-t`), `flow/boot!` requires:
1. Exclusive publication ownership (epoch-fenced).
2. A durable persistence record store supporting atomic conditional transitions.
3. **Durable, stable-identity inputs (`:durable-identity? true`) on every `:in`
   port** (e.g., `:dao.stream/journal` opened via `:mode :open`—never
   `:dao.stream/memory-log` or volatile `:dao.stream/ringbuffer`).
4. **A recoverable acceptance boundary for every `:out` destination** (a
   volatile output queue with no durable acceptance evidence disqualifies the
   entire fan-out; split volatile projections into separate `:process-local`
   observers).

#### Restartable Control Streams

For each `:restartable` interpreter `i`, supply the following bindings in
`flow/boot!`. Each pair binds independent request and result streams (polled
within `:max-control-events-per-tick`), with the flow runtime writing requests
and reading results, the backing service owning the opposite surfaces, and the host
owning logical close. Mint result cursors before issuing requests. Missing or
incompatible bindings fail `boot!` before any handle steps.

| Binding path | Service and required operations |
| --- | --- |
| `[:persistence i]` | `{:requests h1 :results h2 :store-id sid}`. Supports authoritative `:read` and atomic conditional `:replace` (`:expected-revision`) of the checkpoint and pending publication under `[execution-id i]`. |
| `[:remote-receipts i out-port]` | `{:requests h3 :results h4 :destination-id did}`. Required for each output whose host transport declares `:requires-remote-evidence? true`; resolves `:op :lookup` by `:effect-key` and `:attempt`. |

Except for the epoch on the initial claim request, every control request and result carries `:execution-id`, `:interpreter-id`,
`:owner-epoch`, `:request-id`, and `:op`. The store assigns a fresh
`:owner-epoch` when granting exclusive ownership and fences writes from older
epochs. `:replace` answers `:stored` with the successor revision only after
durable atomic replacement; conflicts or uncertain outcomes require
authoritative `:read` back before continuing.

For `:op :lookup`, both request and result carry `:publication-seq`,
`:out-port`, `:destination-id`, `:item-index`, `:attempt`, and the extracted
`:effect-key` (from `:emission-id` on `:identified` edges or `:effect-key-path`
on `:raw` edges). The destination service answers `:present` (durable
acceptance proven), `:absent` (durable exclusion of late acceptance from that
`:attempt` proven—requiring destination-side fencing or idempotence on
`:effect-key`), or `:unknown` (attempt remains suspended).

#### Publication and Compute State Transitions

Stage the complete ordered output vector in declared `:out` port order and
within-port item order. Freeze exact payloads, output identities, `execution-id`
and canonical `:code-identity`, `publication-seq`, candidate fold and scheduler
state (port rotation, watermarks, `last_t`, cached `:logical-t` heads, and
input cursor progress), and opaque `before`/`after` cursors. Let `k` be the accepted
prefix length and `n` the staged vector length. At most one publication per
interpreter may be pending:

| Interpreter / Durable State | Next Operation (Including After Restart) |
| --- | --- |
| Clean checkpoint | Drain eligible input(s) and invoke the stage callable within the core callable work bound. Callables complete within the core bounded invocation; Once outputs are computed, persist **Prepared (`k = 0`)** before any output `append!`. (A crash before Prepared resumes from the clean checkpoint's `before` cursors.) |
| Prepared, `k < n`, no attempt outstanding | Preserve accepted prefix `0..k-1`. Persist an in-flight marker (incrementing durable `:attempt`) for item `k` before calling `append!` with its stored payload. |
| In flight or awaiting destination receipt | On recovery, suspend item `k` and reconcile. Confirmed `:present` advances to Prepared at `k + 1`. Confirmed `:absent` (with late effect of old `:attempt` excluded) permits a new attempt at `k`. `:unknown` keeps item `k` suspended. |
| Prepared, `k = n` (including `n = 0`) | Atomically promote candidate fold state, scheduler state, `after` cursors, and `publication-seq + 1`, clearing the pending publication. |
| Terminal failure | Persist failed item, outcome, and accepted prefix `k`; stop producer and settle outputs per *Close Authority*. Reopening preserves the terminal failure. |

Before resuming any `:restartable` record after restart, verify `execution-id`,
canonical `:code-identity`, every input and output `:dao.stream/identity`,
retained input suffix, and destination recoverability; suspend on mismatch.

| `append!` Outcome | Transition |
| --- | --- |
| `:dao.stream/ok` | Counts as acceptance on this writer surface. Advance `k` when that surface meets the declared durability boundary; otherwise await correlated receipt. |
| Transient `:full`, or `:refused` with `:dao.stream/retry? true` | Persist Prepared at the same `k`, yield, and retry the stored item on a later tick. |
| `:dao.stream/transport-error` *(only when `boot!` resolves `:clean-failure? true` on the output transport, per `dao.stream.md` lines 615–617)* | Effect proven absent. Persist Prepared at `k` and retry if configured, else settle as terminal failure. |
| `:closed`, `:invalid-value`, permanent `:full`, terminal `:refused` | Record terminal failure. |
| `:dao.stream/transport-error` *(output transport without `:clean-failure? true`, e.g., `:dao.stream/journal`)* or unrecognized outcome | Retain in-flight marker and reconcile; **never** auto-retry (`dao.stream.md` lines 604, 622). On `:dao.stream/journal`, `transport-error` permanently poisons the live `JournalHandle` (`journal.cljc:209-210`) and omits any `:after-frame-before-visible` frame from `vlog`: reconciliation **must first close the backend and reopen via `journal/open!`** to clear `:poisoned?` and replay actual persisted frames before checking whether item `k` landed or attempting any new write. |

For poisoned journal recovery pause every reader and writer on the canonical
journal, including boundary adapters. Close the old backend (file/close! releases
the directory lock), acquire the same backend once and call journal/open! once.
Verify identity and atomically redirect every port and boundary surface to that
same reopened handle, retaining opaque cursors. Keep all users suspended on
failure. Only then inspect the replayed log and reconcile the pending item.

At `flow/boot!`, `:clean-failure?` resolves from the host `:transports`
table (`true` only for `:dao.stream/ringbuffer`, `:dao.stream/memory-log`, and
`:dao.stream/ws`; note `:dao.stream/memory-log` itself excludes
`transport-error`, making its `:clean-failure?` vacuously true). Any transport
omitting `:clean-failure?` (including `:dao.stream/journal`) resolves to
`false`, keeping the two `transport-error` rows strictly disjoint.

## Operational Walkthroughs

### 1. Restart Between Outputs, During an Append, and Over a Poisoned Journal

A `:restartable` router folds one durable journal input (`:mode :open`) at `C0`.
Publication `42` holds outputs `A` and `B`, candidate state `S1`, and cursor
`C1`. The last committed checkpoint is `S0/C0`. Both destinations retain
durable evidence under their original identities. Inject process death (or
in-process `transport-error`) at each boundary:

| Last durable record | Recovery |
| --- | --- |
| Clean `S0/C0` (including crash before prepared publication) | Re-read at `C0`, recompute outputs, and persist Prepared at `k = 0`. |
| Prepared with prefix `0` | Persist in-flight marker (`:attempt 1`) for `A` and call `append!` for `A`. |
| `A` in flight (or `transport-error` on journal `A`) | If `A` is a `:dao.stream/journal` whose handle poisoned on `transport-error` (e.g., `:after-frame-before-visible`), close backend and **reopen via `journal/open!`** first to clear `:poisoned?` and replay persisted frames. Reconcile `A` while keeping `S0/C0`. |
| Prepared with prefix `1` | `A`'s acceptance is durable. Persist in-flight marker for `B` and attempt only `B`. |
| `B` in flight, including after a lost reply | Keep `S0/C0` and prefix `1`. `:present` advances to prefix `2`. `:absent` (excluding late effect of old `:attempt` via `:effect-key`) permits a fresh `:attempt` for `B` with the stored payload. `:unknown` waits. |
| Prepared with prefix `2` | Promote `S1/C1` and `publication-seq 43` without re-sending either value. |
| Promoted | Start the next publication at `C1`. |

If either the input or `A` is a `:dao.stream/memory-log` (regardless of
`:fan-in-order`), `boot!` rejects the `:restartable` binding. If a durable
destination is replaced with a different `:dao.stream/identity`, resume
suspends on identity mismatch.

### 2. `:logical-t` Fan-In: `:t-path`, Strict Watermark Exclusion, and Tie Order

Setup: Interpreter `:merger` with `:in [{:port :p0 :stream :s-0} {:port :p1 :stream :s-1}]`
(single-writer streams `:s-0` and `:s-1`, port indices `0` and `1`),
`:fan-in-order :logical-t`, `:t-path [:meta :t]`, `:reducer true`.

1. **Case A — Port `0` `:blocked` with watermark `10`, Port `1` cached head at `t = 10`**:
   - Watermark `{:dao.stream.flow/watermark 10}` on port `0` is consumed by
     the scheduler (never passed to the callable) and strictly excludes `t <= 10`,
     making `(11, 0)` the earliest possible future sort key on port `0`.
   - Since `(10, 1) < (11, 0)`, port `1`'s cached head `(10, 1)` folds
     immediately. If port `0` later emits `t <= 10`, `:merger` faults with
     `:dao.stream.flow/defect :watermark-violation`.
   - Contrast: if port `0` holds watermark `9`, `(10, 0) < (10, 1)` remains
     possible, so port `1` retains its cached head at `before-cursor` without
     re-polling `next` and yields waiting for watermark evidence.
2. **Case B — Both port `0` and port `1` hold cached heads at `t = 10`**:
   - Because `(10, 0) < (10, 1)`, `(10, 0)` folds **first** and `(10, 1)` folds
     **second**.
3. **Schedule invariance**: Across every admitted arrival schedule containing
   both `(10, 0)` and `(10, 1)`, port `0` cannot emit watermark `>= 10` before
   `(10, 0)`, guaranteeing the identical output order `[(10, 0), (10, 1)]`.

### 3. Identity Across Interleavings

A fold concatenates one letter from each of two ports. Both arrival orders reach
the same cursor pair with outputs `"AB"` vs. `"BA"`. Run `R` prepares `"AB"` as
`[R :join 42 :out 0]`; resume re-sends that stored payload and ID. An
independent rebuild in run `Q` preparing `"BA"` receives a distinct
`execution-id` even at sequence `42`. Compare quiescent projections under the
replay table, and compare emission IDs only when resuming the same prepared
publication.

### 4. Shared Output and Failed `:lifecycle` Publication

`:writer/a` faults while `:writer/b` finishes draining onto `:app/derived`. Once
`:writer/b` settles, the owner stages a `:partial` disposition
`{:dao.stream.flow/stream sid :dao.stream/identity id :dao.stream.flow/disposition :partial :dao.stream.flow/closable? true ...}`
for `:app/derived`. On transient refusal from `:lifecycle` `append!`, the owner
yields in `:awaiting-settlement` and keeps `:app/derived` open so tail readers
observe `:dao.stream/blocked`. Once `:lifecycle` accepts the record, the owner
closes `:app/derived`; live and late readers observe `:end`, read the `:partial`
disposition, and apply `:on-partial-upstream`.

### 5. Early-Ended Attachment on `:logical-t` Merge and Non-Closable Journal Tail

Setup: `:logical-t` `:reducer true` interpreter reading port `0` (`A`, cached head
`t = 10`) and port `1` (`B`, attached ringbuffer handle `h_B`, no qualifying
watermark, cursor `C_B`).

1. **Early attachment close + owner append + settle**: Close `h_B` (freezing
   `h_B` before `t = 5`), append `t = 5` through `B`'s owner handle, fence the host writer and signal its settlement binding. The topology owner publishes
   `{:dao.stream.flow/stream sid_B :dao.stream/identity id_B :dao.stream.flow/disposition :complete :dao.stream.flow/closable? true}`
   on `:lifecycle`, and the external owner closes its handle.
2. **`:lifecycle` before or after `h_B` `:end`**: In both orders, observing
   `:dao.stream/end` on pre-settlement attachment `h_B` closes `h_B`, keeps
   `C_B`, withholds `A`'s `t = 10`, and reattaches `h_B'` once `:lifecycle` is
   present. `next h_B' C_B` drains `t = 5` (`(5, 1) < (10, 0)` → emits `5`),
   then observes `:dao.stream/end` on `h_B'`, **closes `h_B'`**, marks `B`
   settled-exhausted, and emits `10` → exact output `[5, 10]`.
3. **Failed recovery**: Permanent `attach!` failure, identity mismatch, or
   `:dao.stream/gap` on `:logical-t` closes `h_B'` if open, preserves `C_B`,
   faults `B`, and **withholds `10`**.
4. **Non-closable `:dao.stream/journal` owner exhaustion**: When `B` is instead
   a `:mode :open` journal, owner settlement fences writers and publishes
   `:closable? false` with `:dao.stream.flow/tail-cursor C_tail` (never
   calling `close!`). Once `B`'s reader reaches `C == C_tail`, `B` marks itself
   settled-exhausted and `A`'s `t = 10` emits cleanly.

