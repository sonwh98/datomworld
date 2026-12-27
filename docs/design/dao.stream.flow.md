# DaoStream Flow v1

A flow binds independent readers and writers to passive streams. A renderer
can tap a stream of Hiccup values and publish HTML while another reader folds
the same values into an index. Each reader owns its cursor. Flow assigns no
meaning to a Hiccup vector, an order map, or any other domain value.

The core provides process-local execution. See the [stream contract](./dao.stream.md),
[tagged literal](./dao.stream.literal.md), and [durable extensions](./dao.stream.flow.durable.md).

## Declaring a pipeline

Read one EDN map with the explicit literal reader. The symbol `->` heads an
inert list. Alternate streams and callables, starting and ending with streams.
A nonempty vector of stream literals declares ports in vector order.
Adjacent stages share the intervening stream. A named stream can appear in
any number of pipelines. Each occurrence as an input has an independent cursor.

```edn
{:dao.stream.flow/version 1
 :streams
 {:app/orders #dao/stream {:dao.stream/type :dao.stream/memory-log
                           :dao.stream.flow/boundary :ingress}
  :app/model #dao/stream {:dao.stream/type :dao.stream/memory-log}
  :app/html #dao/stream {:dao.stream/type :dao.stream/memory-log
                         :dao.stream.flow/boundary :egress}}
 :interpreters
 [(-> #dao/stream :app/orders
      {:fn commerce/fold :reducer true :init {} :id :view/orders :result :control}
      #dao/stream :app/model
      view/html
      #dao/stream :app/html)]}
```

Pinned Jolt (`jolt-toolchain.edn`, commit `45fe5194`, nearest release `v0.8.23`)
attaches `{:line ... :column ...}` metadata to non-empty EDN lists read via
`clojure.edn/read-string`. Strict metadata validation therefore rejects EDN-read
`(-> ...)` pipelines on pinned Jolt. Construct pipeline lists programmatically
with `(list '-> ...)` until upstream Jolt omits source metadata on EDN lists.

A bare qualified symbol abbreviates `{:fn symbol}`. Stage options are ordinary
map entries. An optional inert vector `:args` selects a factory invoked once
at boot with those arguments, including when the vector is empty.
The equivalent list shorthand is `(qualified/factory arg ...)`.
Never evaluate the pipeline or its arguments.

A stream position takes a keyword reference wrapped in the tag, an inline
creation spec or descriptor, or a tagged reference map. For example:

```edn
#dao/stream {:dao.stream.flow/ref :app/model
             :dao.stream.flow/port :model
             :dao.stream.flow/feedback true}
```

## Lowering and binding

`flow/normalize` is pure. It unwraps `:dao.stream.literal/value`, partitions
flow keys and `:dao.stream/anchor` away from transport envelopes, resolves
references, and rejects unknown flow keys and options in the wrong position.
Keep transport extensions intact. The IR is ordinary inert data with version,
canonical stream and interpreter maps keyed by ID, and `:interpreter-order`.

- Each stream record carries `:id :aliases :mode :envelope :retention` and
  optional `:boundary`. Infer attach from identity, otherwise create. An
  explicit open spec names a backend. Reject identity on create or open.
- Inline declarations receive `:dao.stream.flow/anon-<k>` in zero-based pipeline, position, then port-vector order.
  Each hop defaults to `:dao.stream.flow/pipe-<p>-hop-<h>` (zero-based).
  Reserve the dao.stream.flow namespace for generated IDs. Reject duplicate IDs, including collisions with generated names.
- Each interpreter carries its ID, qualified `:fn`, options, and ordered
  `:in` and `:out` vectors of maps with `:stream` and `:port`. Default port
  names are `:in-0`, `:out-0`, etc. Reject duplicate names within a direction.
  Lower qualified port attributes to unqualified keys.
- Input anchor defaults to `:dao.stream/oldest`. Resolve policies in order
  of port override, stage shorthand, then retention default. Remove shorthands
  from stage records. Validate supplied values even when overridden.
- `:replay-policy` defaults to `:process-local`. Core rejects unsupported
  policies and extension fields. Validate bounds as positive integers.
### Alias Canonicalization (Transport-Independent, Pre-DAG and Pre-Close-Authority)

Per `dao.stream.md`, `:dao.stream/identity` is the **transport-independent
logical identity** of an attached stream: two descriptors may reach the same
logical stream through different endpoints of the same owning transport while carrying equal
`:dao.stream/identity`. Normalization canonicalizes `:mode :attach` declarations
by **`:dao.stream/identity` alone** (and `:mode :open` declarations by
`[:dao.stream/type :dao.stream.journal/backend-id]`) **before** DAG cycle
detection, boundary-path checks, retention validation, and producer
close-authority counting:

1. Group all `:mode :attach` stream declarations (both `:streams` entries and
   inline portable descriptors) by equal `:dao.stream/identity`.
2. **Same transport, consistent fields**: All aliases sharing
   `:dao.stream/identity` with equal `:dao.stream/type`, equal reachability
   fields, equal `:retention`, equal `:boundary`, and equal effective `:wire`
   merge into one canonical stream record, selecting the alias whose `(str alias)`
   is smallest by unsigned UTF-8 bytewise lexicographic order as `:id` and
   recording all alias names in `:aliases #{...}`.
3. **Cross-transport aliases rejected**: If two aliases share the same
   `:dao.stream/identity` with **different** `:dao.stream/type` values, v1
   still maps both to the same logical stream node for cycle detection **and**
   rejects the document at `validate-ir` with
   `:dao.stream.flow/cross-transport-alias` (preventing ambiguous
   multi-transport attachment ownership in v1).
4. **v1 restriction for deterministic attachment**: If two same-transport aliases sharing
   `:dao.stream/identity` declare conflicting reachability fields, conflicting
   `:retention` classes, conflicting `:boundary` roles, or conflicting effective
   wire formats, reject with `:dao.stream.flow/alias-conflict`.
5. All interpreter `:in` and `:out` references are rewritten to canonical
   logical stream IDs before forward-graph acyclicity (excluding `:feedback true`
   edges), `:interpreter-order` computation, and close-authority checks. An
   undeclared cycle or shared-writer edge hidden behind two descriptors for the
   same logical stream is therefore always detected.


Pure `validate-ir` checks references, port directions, options and declared
order even for IR supplied directly. Break Kahn-sort ties by original hop
order (retain the pipeline and hop indices in each interpreter record).
Every created stream needs a writer and reader, counting ingress as an
external writer and egress as an external reader. Reject unused attach/open declarations.

## Live callables

In host source, construct lists and stream literals as values. For example,
`(list '-> orders {:fn fold-order :reducer true :init {}} model)` embeds
the actual function bound to `fold-order`. Quoting an entire pipeline instead
preserves symbols. A live builder accepts host functions, Vars and explicitly
installed callable objects in stage positions. Parse surface maps and symbols
as syntax first, since maps and keywords can implement IFn.

`flow/normalize-live` takes a surface document and returns the normal success
result plus a host-only `:fns` table. Replace each direct callable by a fresh
qualified symbol derived from its hop coordinates in the reserved
`dao.stream.flow.local` namespace. Reject user references in that namespace.
Pass the resulting IR and bindings to the same validator and boot path.
Export requires replacing local symbols with stable application symbols and
providing their bindings on each target. A closure never enters the IR.

During live lowering, optional Var and function metadata under
`:dao.stream.flow/reducer` and `:dao.stream.flow/init` supplies defaults.
Explicit stage fields win, then Var metadata, then function metadata.
For a live symbol resolve metadata only through the supplied binding table.
Treat unavailable metadata as nil on any host. Ignore metadata init for effective stateless stages. Copy effective options into IR before validation. Both normalize and direct IR validation reject collections with non-nil metadata recursively, reporting the offending path. Reject non-inert init data.

## Invocation and publication

`:reducer` defaults to false. Invoke a stateless stage as `(f v)`, and a
reducer as `(f s v)`, with initial state from `:init` (default nil).
Reject init on stateless stages. By default v is the raw payload. For a join
that needs provenance, `:input :event` supplies `{:port p :stream sid :value v}`
instead (default `:input :value`). Plain functions, yin.vm callables and
host IO functions use these same signatures.

The declared `:result` selects one grammar for **every** invocation:

| Mode | Stateless | Reducer |
| --- | --- | --- |
| `:value` (default) | Broadcast the entire return value once to each output. | Install the entire return value as state and emit nothing, including at settlement (write-only fold). |
| `:control` | Require the control map below, without a state field. | Require the control map with a state field, even for nil or unchanged state. |

In control mode accept only these qualified keys. Validate the whole result
before any append. A reducer's state slot and all emitted slots are opaque.

- `:dao.stream.flow/state` carries the candidate state.
- `:dao.stream.flow/emit` is a vector broadcast to all outputs, or a map
  from declared output port to a vector for routing. Missing ports receive
  nothing. Visit ports in declaration order, and values in vector order.
- Nil or omitted emit or an empty vector emits nothing. `:dao.stream.flow/halt true`
  settles the stage after its candidate publication completes.
- Unknown keys, unknown ports, wrong shapes and halt values outside true, false and nil (absent, false and nil continue)  fault
  the stage at its pre-call cursor. No automatic retry of a throwing callable.

```edn
{:dao.stream.flow/state {:state :paid}
 :dao.stream.flow/emit {:receipt [nil] :audit [{:dao.stream.flow/halt true}]}}
```

Here the receipt port gets one nil and the audit port gets one ordinary map.
In value mode the entire example map would itself be a single payload or
reducer state. No inspection of domain keys or host-specific sentinel is needed.

## Bounded scheduling

Each `step!` visits each interpreter once in forward order. Host callables
must finish bounded work and return finite bounded results without blocking.
A blocking IO operation belongs behind an independently driven stream.
A scheduler cannot preempt arbitrary host code. Host effects have process-local
failure semantics and may already have happened if a call faults.

Boot options budget input probes and output attempts separately (defaults of 64 each,
`:max-events-per-tick` and `:max-appends-per-tick`). Limit lifecycle polls
runtime-wide with `:max-control-events-per-tick` (default 16). Retain scan positions
across turns. Stop probing after one rotation without progress.

Read and append budgets apply per interpreter per step. The stage option is `:fan-in-order`. Single-input stages use `:single`. Multi-input stages default to
`:round-robin`, advancing after each probe. Optional `:declaration-order`
uses a quantum of max(1, floor(read budget / input count)) per port before
rotating. Neither provides global ordering across independent arrivals.

On a successful read latch the successor cursor, candidate state and ordered
emissions. Keep the input committed cursor unchanged until every append
succeeds. Retain the accepted prefix across turns. Resume publication before
reading again. A retryable, known-unaccepted append yields at that item.
In process-local mode an uncertain append immediately faults the producer with its accepted prefix and uncertain item recorded. Fence the writer and settle partial without retry. Never repeat an
accepted prefix or reinvoke a callable to retry its publication. A terminal
failure records the prefix and marks output partial. Process loss discards
local bookkeeping. Other readers can observe an accepted prefix immediately.

Blocked reads preserve the cursor. Retryable read failures preserve the cursor
and yield that port. Terminal failures fault the stage at that cursor. Earlier
commits survive. Healthy sibling stages keep progressing. Return busy when
work remains immediately runnable or a budget cut a pass short. A blocked
input alone waits for the next host cadence.

## Shared ordered delivery

Flow calls `dao.stream.forward/emit-step` for each pending publication.
Standalone publishers can call the same function with a single writer.
Flow's lifecycle settlement also uses `dao.stream.forward/append-class`
to classify append results.

```clojure
(forward/emit-step destinations
                   {:items [[:a blob-1] [:a blob-2] [:b manifest]]
                    :accepted 0}
                   {:write-budget 2})
```

`destinations` maps a destination id to `{:handle h :capabilities caps}` — the
shape Flow's runtime streams carry, where `caps` holds the transport's
`:clean-failure?` capability. `progress` is caller-owned and resumable:
`{:items [[dest value] ...] :accepted n}`. `:write-budget` counts accepted appends
only; a retryable or failed attempt consumes no budget. The result carries
`:status` (`:complete`, `:continue`, `:retry`, `:terminal`, `:uncertain`),
`:accepted` (cumulative prefix), `:forwarded` (accepted this call), and, when it
stops at an item, `:item`, `:outcome` and the raw `:result`.

Before each append, the step checks that the destination has a writer.
Flow uses the injected `:writer-handle` when supplied, falling back to `:handle`.
A missing destination or invalid handle throws `ex-info` with code
`:dao.stream.forward/invalid-destination`, the offending `:destination` and
the cumulative `:accepted` count. Earlier writes remain accepted.

Only confirmed acceptance advances the prefix. Keep the original items and
pass the returned `:accepted` count into the next call on `:continue` (budget
spent) or `:retry` (known refusal with an explicit retry flag). A bare
`:dao.stream/full` is terminal. Stop on `:terminal` or `:uncertain`.
An empty batch completes even at zero budget. Completion also wins when
the final item consumes the last write credit.

Flow owns scheduling, read budgets, port validation, producer diagnostics,
halt, fencing and close. While output is pending, the stage consumes no new
input. Flow commits the successor state and input cursor once all items are
accepted and carries the remaining write allowance to the next transition
in the same step.

Acceptance establishes enqueue progress only. Materialization, checkpoint
verification, HEAD promotion and recovery after process loss belong to the
composition; `emit-step` makes no exactly-once or durability claim.

## Edge Retention and Replay Requirements

Per `dao.stream.md` *Cursors* and *Retention and Gaps*, a freshly minted
`:dao.stream/oldest` cursor on an evicting transport starts at the earliest
*retained* position and reports **no `:dao.stream/gap`** for prior evictions.
Streams read by in-topology ports declare surface key `:dao.stream.flow/retention` (lowered to `:retention`), validated per input port at `validate-ir` and cross-checked against the host `:transports` entry’s `:retention-classes` at `boot!`. `validate-ir` rejects omissions for streams read in-topology outside memory logs and journals. Writer-only streams need no reader retention class. The three core policies (`:halt` for `:complete`, `:adopt` for `:evicting-snapshot`, and `:reconcile` for `:evicting-command-with-reconcile`) are the only valid policies for their classes; the durable delta class permits only `:gap-policy :await-snapshot`.

1. **`:complete`** (default for memory logs and journals; gap policy `:halt`) — backed by a transport that excludes `:dao.stream/gap`
   (e.g., `:dao.stream/memory-log` or `:dao.stream/journal`). **Required** for
   authoritative transaction/event logs, durable intake and candidate
   checkpoints, replication publication logs, incremental derived fragments, and
   process-lifetime receipt logs. Wiring a `:gap-policy :halt` port to any
   evicting transport—or declaring `:retention :complete` on
   `:dao.stream/ringbuffer`—is rejected before any handle is created.
2. **`:evicting-snapshot`** — bounded evicting transport (e.g.,
   `:dao.stream/ringbuffer`) where **every element is a complete,
   self-contained snapshot** (e.g., materialized state snapshots or boundary
   output frames). Consumers use per-port `:gap-policy :adopt`. A first read on a
   new empty stream blocks. After a gap adopt the supplied recovery cursor
   and deliver the next retained snapshot as normal input.
3. **`:evicting-command-with-reconcile`** — bounded evicting transport carrying
   **individual requests, commands, or receipts** (e.g., inbound boundary
   requests, control commands, side-effect requests, or remote commands). An
   evicted command or receipt is **never** recovered by reading the next element
   as a snapshot:
   - Consumers declare per-port `:gap-policy :reconcile`, adopt the recovery
     cursor so later traffic proceeds, and return a step diagnostic outside callable/data output
     `{:dao.stream.flow/pre-gap-cursor before :dao.stream.flow/recovery-cursor c}`.
   - **Commands / inbound requests**: eviction leaves the caller uncertain about
     commitment, and the external caller recovers via lease/timeout expiry and
     idempotent retry carrying the same application correlation key.
   - **Receipts**: a consumer missing a receipt reconciles pending correlation
     IDs against the authoritative durable state store, never by treating a later
     receipt as a snapshot of the missed one.

Mint initial cursors at their declared anchors before enabling producers.
An oldest cursor minted before the first append to a new stream can detect
eviction across its position. On external streams an oldest cursor begins
at the retained suffix. A newest cursor begins after the current tail.
Resume uses saved cursors after identity checks.

## Port-Completion Rule

A terminal disposition and proof of tail coverage are both required. Attachment end is handle-relative. After settlement of an ended attachment reattach at the preserved cursor, verify identity and drain to end or fenced tail. Bound attempts and blocked settlement polls independently (defaults 16 and 64). Missing disposition on lifecycle close, identity mismatch or exhausted retries faults the port. Release acquired attachments. Partial records carry `:dao.stream.flow/reason`. The topology owner writes `:evicted` when a reader reports a gap and the producer has not reported a fault. The `:on-partial-upstream` port option accepts `:fault-downstream` (default on complete streams) or `:end-with-warning` (default on evicting streams). Preserve `:upstream-warning` across hops with end-with-warning by default. For `:producer-fault`, `:evicted`, or `:interrupted`, default to fault-downstream on complete streams and end-with-warning on evicting streams. An interpreter continuing with a warning emits partial with reason upstream-warning.

### Feedback Cycles and Checkable Host-Boundary Rules

`validate-ir` distinguishes **undeclared accidental cycles** from **explicitly
declared feedback loops**:

- **Forward-graph acyclicity (undeclared cycles rejected):** Every intra-topology
  `:in` edge without `:feedback true` forms the **forward graph** used to
  compute `:interpreter-order` via Kahn's algorithm. Any cycle remaining in the
  forward graph (including alias-hidden cycles over equal `:dao.stream/identity`)
  is rejected at `flow/validate-ir` with
  `:dao.stream.flow/cycle-detected`.
- **Explicit feedback edges (`:dao.stream.flow/feedback true`):** Fixpoint
  or iterative dataflow pipelines (such as macro expansion loops or iterative
  solvers) explicitly mark back-edge input ports `:dao.stream.flow/feedback true`
  in surface syntax (lowered to `:feedback true` on the IR `:in` port entry).
  Feedback edges are excluded from forward-graph cycle rejection and Kahn's sort,
  enabling bounded strongly connected components (SCCs) inside the graph.
- **Quiescent-cycle settlement.** Reject cyclic SCCs with no external input.
  At boot require `:immediately-readable? true` certifying synchronous local readability on every internal stream after
  writer acceptance, including forward edges in the SCC. Deferred remote
  acceptance cannot participate. Fence all outside writers to internal streams.
  After external inputs of live members settle and drain, run a final probe
  pass. Settled members (including clean halt after publication) abandon their
  remaining inputs and need no probes. Every live member must be idle with no
  cached head, pending publication or callable work. Every remaining live input
  must answer blocked at its current cursor. Any append, successful read or
  member transition invalidates the pass. Carry incomplete probes across budget
  cuts, restarting on change. Only a complete unchanged pass permits fencing
  internal writers and settling streams, preserving faults and warnings.
- **Host-boundary feedback rule:** When an external host-composed responder
  (such as `dao.star`) bridges request ingress and SSE/receipt egress
  across the external HTTP client loop, those node-level boundary streams
  declare `:dao.stream.flow/boundary :ingress` (written by the host, read
  inside the topology) or `:dao.stream.flow/boundary :egress` (written
  inside the topology, read by the host). `validate-ir` enforces that no stream
  declares both roles and **rejects any intra-topology path (including feedback inputs) from an
  `:egress` stream to an `:ingress` stream**
  (`:dao.stream.flow/boundary-feedback-cycle`), making the host-boundary
  exception mechanically checkable without hidden cycles.

## Close Authority and Faulted Producer Settlement

Boundary handles are stable forwarding surfaces so journal recovery can redirect host adapters together with internal ports.

The composition owns logical close on `:mode :create` streams, owns backend
release (private `release!`) on `:mode :open` journals, and closes
only its own attachment handles on `:mode :attach` external streams. Every
`:mode :create` stream is guaranteed by `validate-ir` to have at least one
producer (an in-topology interpreter or a `:boundary :ingress` binding in
`boot!`'s `:boundary-writers`) and at least one reader (an in-topology
interpreter or `:boundary :egress`), so no created stream settles vacuously on
Tick 1.

The composition supplies an explicit complete-retention `:lifecycle` stream in
`boot!`, outliving all data streams it describes and reserving its writer
surface exclusively for the topology owner. Once all registered writers on
logical stream `sid` have settled (`:ended` or `:faulted`, with no unresolved
suspended attempts) and further writes are fenced by the owner, the owner
appends one idempotent terminal disposition record to `:lifecycle`:

```edn
{:dao.stream.flow/stream :app/fragments
 :dao.stream/identity "frag-7"
 :dao.stream.flow/reason :producer-fault
 :dao.stream.flow/disposition     :partial
 :dao.stream.flow/closable?       true
 :dao.stream.flow/tail-cursor     nil
 :dao.stream.flow/faults          [{:dao.stream.flow/producer :stage/format
                                        :dao.stream.flow/outcome :dao.stream/invalid-value}]}
```

- For cyclic components apply the collective probe and fencing rule above.
- If all producers finished cleanly with complete inputs, `:dao.stream.flow/disposition`
  is `:complete`.
- **Closable streams (`(stream/closable? owner-handle)` is `true`)**: After
  `:lifecycle` `append!` answers `:dao.stream/ok`, the owner calls `(stream/close! owner-handle)`. Transient
  refusal on `:lifecycle` leaves the owner in `:awaiting-settlement` with the
  data stream still open; terminal failure suspends closure.
- **Non-closable owner streams (`(stream/closable? owner-handle)` is `false`,
  e.g., `:dao.stream/journal`)**: Per `dao.stream.md` *Surfaces*, the owner
  **never** calls `stream/close!`; instead, after fencing all topology writers
  on `sid`, it mints `:dao.stream.flow/tail-cursor` via
  `(stream/cursor owner-handle :dao.stream/newest)` and publishes that cursor in
  the `:lifecycle` record with `:dao.stream.flow/closable? false` so readers
  establish tail coverage under the [Port-Completion Rule](#port-completion-rule) upon
  reaching `:tail-cursor`. Backend file/lock release runs only at
  `flow/close!` after all readers have released the journal.


## Host API and portability

The `dao.stream.flow` namespace exposes six public entry points:

| Function | Arguments | Success outcome | Failure / busy outcome |
| --- | --- | --- | --- |
| `normalize` | `[surface-doc]` | `{:dao.stream.flow/outcome :dao.stream.flow/ok :ir <ir>}` | `{:dao.stream.flow/outcome :dao.stream.flow/invalid-surface :errors [{:code <kw> :path [...] ...}]}` |
| `normalize-live` | `[surface-doc]` | Normalization result plus host callable bindings | Same errors as normalize |
| `validate-ir` | `[ir]` | `{:dao.stream.flow/outcome :dao.stream.flow/ok}` | `{:dao.stream.flow/outcome :dao.stream.flow/invalid-ir :errors [{:code <kw> :path [...] ...}]}` |
| `boot!` | `[ir host-opts]` | `{:dao.stream.flow/outcome :dao.stream.flow/ok :runtime <rt> :boundary <bindings>}` | `{:dao.stream.flow/outcome :dao.stream.flow/<error-kw> ...}` |
| `step!` | `[runtime]` | `{:runtime <rt'> :busy? <bool> :diagnostics [...]}` | (Faults surface on runtime interpreter/port state and `:diagnostics`) |
| `close!` | `[runtime]` | `{:dao.stream.flow/outcome :dao.stream.flow/ok :diagnostics [...]}` | `{:dao.stream.flow/outcome :dao.stream.flow/pending :runtime <rt> :diagnostics [...]}` when bounded teardown awaits evidence or release |

Boot resolves qualified symbols solely through the host's `:fns` table before
acquiring handles. Check transport retention capabilities, reader/writer
surfaces and ingress writer settlement bindings. Unwind partial acquisition
in reverse order. Reserve a complete lifecycle stream distinct from data
streams. Disable producers until initial cursors exist.

CLJ, CLJS, CLJD and Jolt use the same literal reader contract, inert options,
port order and outcome data. Pinned Jolt requires programmatic pipeline lists
because its EDN reader adds source metadata, as described under
[Declaring a pipeline](#declaring-a-pipeline). Hosts supply transport and callable bindings.
No namespace loading, reflection, JVM metadata support or macro evaluation
is required to read or validate a portable document.

## Boot bindings and runtime records

| IR location | Fields |
| --- | --- |
| Root | `:version :streams :interpreters :interpreter-order` |
| Stream | Canonical ID, aliases, mode, stripped envelope, retention and optional boundary as above |
| Interpreter | `:id :fn :pipeline-index :hop-index`, effective stage options and ordered ports |
| Port | Canonical `:stream`, local `:port`, `:anchor`, and direction-specific policies |

| Host option | Binding |
| --- | --- |
| `:fns` | Qualified symbol to callable or factory |
| `:transports` | Existing `dao.stream` host dispatch table, extended with journal key `:dao.stream/open`. Creation and attachment entries use contract keys `:dao.stream/create` and `:dao.stream/attach`. Each entry provides `:retention-classes` and boolean capabilities `:clean-failure? :durable-identity? :immediately-readable? :requires-remote-evidence?`. Reject unsupported modes. Journal open resolves the backend ID through `:backends` and passes that backend to `journal/open!`. |
| `:backends` | Backend ID to journal backend factory |
| `:boundary-writers` | Canonical ID to `{:settlement-stream reader}` for every ingress, every external writer, and each producerless input, including attach/open. For `:mode :open` streams any input binding also supplies external-writer settlement; it cannot be inferred from in-topology writers alone. A strictly producerless opened input may use `{:finite true}`; `boot!` rejects `{:finite true}` if the stream has any in-topology producer or external writer, mints `:tail-cursor` from its opened handle before enabling producers, and returns it for the settlement signal. Missing binding fails boot. |
| `:lifecycle` | Complete stream with exclusive disposition writer |
| Scheduling | `:max-events-per-tick :max-appends-per-tick :max-control-events-per-tick`, positive integers |
| Restart identity | `:run-id` and `:code-versions` map of qualified callable symbols to immutable version identifiers |

Boot returns canonical-ID keyed `:boundary` bindings for host adapters such as
dao.star (plus `:finite {sid {:dao.stream/identity id :dao.stream.flow/tail-cursor c}}`
for each `{:finite true}` input). Ingress receives `{:writer h}` (fenceable writer surface), egress
receives `{:reader h :cursor c}` with an independent oldest cursor minted
before producers start. Mint settlement readers' cursors before handoff too.
External writers fence further appends, then signal their settlement stream
with `{:dao.stream.flow/stream sid :dao.stream/identity id :dao.stream.flow/writer-settled? true :dao.stream.flow/fault nil :dao.stream.flow/tail-cursor c}`
(or a fault map). For `:finite true`, boot returns `{:dao.stream/identity id :dao.stream.flow/tail-cursor c}`
under `:finite` and requires both in the signal. Match both canonical ID and handle identity. For external
attachments the host owns logical close and signals only after fencing and
arranging end or a verified tail. For a non-closable external source include the fenced newest cursor as `:dao.stream.flow/tail-cursor`; the owner copies it into lifecycle. The topology owner alone publishes lifecycle.

| next outcome (dao.stream namespace) | Transition |
| --- | --- |
| ok | Stage value and successor cursor |
| blocked | Preserve cursor, await input |
| gap | Apply retention policy using returned cursor |
| end | Await settlement and verify tail coverage |
| transport-error or refused with `:dao.stream/retry? true` | `:read-stalled`, preserve cursor and retry on later tick |
| transport-error or refused without `:dao.stream/retry? true` | `:faulted` at current cursor |
| Other failure or malformed result | Fault at current cursor |

Port statuses are `:active`, `:blocked`, `:read-stalled`, `:awaiting-settlement`,
`:reattaching`, `:awaiting-snapshot`, `:publishing`, `:ended`, and `:faulted`.

| close! phase | Action |
| --- | --- |
| Fence | Revoke ingress writers and stop new host submissions. |
| Drain | Run up to 64 bounded steps, preserving already accepted prefixes. |
| Settle | Fence remaining producers. Publish complete for clean exhaustion and partial with reason `:interrupted` for host-initiated teardown. Never claim external completion without settlement evidence. |
| Release | After disposition acceptance and reader release, close owned streams and release backend locks. The adapter signals reader release by closing its forwarding reader handle. Preserve egress access until adapters release readers. On missing evidence, outstanding readers or refused disposition return `:dao.stream.flow/pending` with runtime for retry, retaining required resources. |
