# DaoStream Topology DSL Design

Status: agreed design target (v1). This document specifies a
declarative, data-oriented topology DSL and its inert normalized representation
for wiring [`dao.stream`](./dao.stream.md) media and pure-fold
interpreters—including polyglot `yang.*`-compiled functions and composable,
commutative, associative `ikota` views—into explicit, inspectable, acyclic
stream graphs.

## Purpose

This specification derives from the foundational axioms and non-negotiable
invariants of [`datom.world.md`](./datom.world.md), the passive stream
substrate of [`dao.stream.md`](./dao.stream.md), the single-boundary doctrine
of [`datom.world.abi.md`](./datom.world.abi.md), and the durability,
checkpoint, and replication contracts of
[`dao.space.transactor.md`](./dao.space.transactor.md),
[`dao.space.index.as-observer.md`](./dao.space.index.as-observer.md) §4.2,
`dao.space.store`, and `dao.space.dht`:

1. **Everything is a Stream** — all portable data, events, storage writes, and
   view projections flow through explicit `dao.stream` media.
2. **Interpretation Creates Semantics** — streams carry passive data; every
   meaningful artifact (indexes, pricing, Hiccup/HTML views, SSE frames) is
   produced by an independent interpreter observing one or more streams.

`dao.stream` deliberately specifies only streams, cursors, and handles; it
defines no wiring syntax and no observer registry. The Topology DSL makes the
entire **bipartite graph of streams and interpreters** explicit plain data,
using `dao.stream`'s own creation-specification and portable-descriptor envelopes
without introducing a parallel stream schema.

## Invariants

- **Explicit stream at every boundary.** There is always an explicit
  `dao.stream` between any two interpreters. Consecutive interpreters are never
  silently fused; every intermediate artifact sits on an observable stream.
- **No interpreter-to-interpreter backdoors.** An interpreter never references
  another interpreter's internal state or queries a peer interpreter directly.
  All communication crosses a declared `dao.stream`.
- **Streams are `#dao/stream` values.** Every stream in surface syntax uses the
  explicit `#dao/stream` tagged literal carrying a native `dao.stream` creation
  specification, portable descriptor, or named reference.
- **Inert normalized representation.** Every surface topology lowers
  deterministically at parse time into a versioned, plain-data Normalized
  Topology IR containing zero live closures, host objects, or handles.
- **Interpreters are pure functions.** Guest interpreters are pure fold
  functions compiled by any `yang.*` compiler (`yang.clojure`,
  `yang.typescript`, `yang.python`, `yang.php`) and executed in `yin.vm` under
  explicit per-tick read, append, and step budgets.
- **Host seams stay at the edges.** Host-native seams (HTTP boundaries, UDP
  DHT sockets, durable files, `ikota` rendering) obey the same explicit
  stream-attachment contract and are supplied via host-owned dispatch tables—no
  ambient global registries.
- **Non-blocking, bounded, fair stepping.** Every owner-loop tick bounds reads,
  staged appends, and host-seam work per interpreter, never blocking or
  spawning callbacks.
- **Strict DAG in v1 (one host-boundary exception).** Intra-topology feedback
  cycles are rejected at validation time after transport-independent
  logical-identity canonicalization. Host-composed interpreters (such as
  `dao.star`) may close request/response cycles across the host boundary, as
  long as those boundary streams are not also consumed inside the topology in
  a way that creates a second, invisible cycle.
- **Close authority belongs to the topology owner.** The owner waits for all
  writers to settle and publishes their disposition on the declared lifecycle
  stream before closing the data stream.
- **Restart is a publication-level contract.** Automatic continuation requires
  recoverable inputs, destinations and publication state. An outstanding
  attempt awaits reconciliation across process death.
- **Algebraic view composition.** Views operate at the `ikota` component
  function level via portable component references and compose commutatively,
  associatively, and idempotently (`⊕`) under explicit per-slot merge laws—even
  under conflicting event deltas.

## The `#dao/stream` Tagged Literal

Every stream declaration and stream reference in surface syntax uses the
`#dao/stream` tagged literal. Its payload is either a native `dao.stream`
envelope map (obeying `dao.stream`'s open-map rule with qualified keywords) or
a keyword shorthand referencing a stream declared in `:streams`.

### Three Forms

1. **Creation specification** — creates a new logical stream via
   `dao.stream/host-dispatch-create!` (carries `:dao.stream/type` and no
   external `:dao.stream/identity`; the topology rejects an explicit `:create`
   envelope carrying `:dao.stream/identity`):

   ```edn
   #dao/stream {:dao.stream/type :dao.stream/memory-log}

   #dao/stream {:dao.stream/type :dao.stream/ringbuffer
                :dao.stream.ringbuffer/capacity 256}
   ```

2. **Portable descriptor** — attaches to an existing local or remote stream via
   `dao.stream/host-dispatch-attach!` (carries `:dao.stream/type`,
   `:dao.stream/identity`, and all transport-required reachability keys). For
   example, a WebSocket descriptor satisfying `dao.stream.ws/descriptor?`
   (`src/cljc/dao/stream/ws.cljc`):

   ```edn
   #dao/stream {:dao.stream/type     :dao.stream/ws
                :dao.stream/identity "ws://peer.datom.world:8443/orders"
                :ws/host             "peer.datom.world"
                :ws/port             8443
                :ws/path             "/orders"}
   ```

3. **Named reference** — attaches a reader cursor or writer surface to a stream
   declared in `:streams`. A map reference may name the `:port`. On input it
   may also specify `:dao.stream/anchor` (default `:dao.stream/oldest`),
   `:gap-policy` and `:on-partial-upstream`.

   ```edn
   #dao/stream :commerce/tx-log

   #dao/stream {:dao.stream/identity :commerce/tx-log
                :dao.stream/anchor   :dao.stream/newest
                :port                :tx
                :gap-policy          :halt
                :on-partial-upstream :fault-downstream}
   ```

### Why Explicit `#dao/stream` Everywhere

- **Zero ambiguity with keywords-as-functions.** In Clojure, a keyword is also
  an `IFn` (`(:orders m)`). Tagging every stream literal with `#dao/stream` keeps
  stream nodes and interpreter executables syntactically and structurally
  disjoint.
- **Unambiguous fan-in vs. anchored references.** A fan-in of two streams
  `[#dao/stream :a #dao/stream :b]` never collides with a single anchored
  reference `#dao/stream {:dao.stream/identity :a :dao.stream/anchor :dao.stream/newest}`.
- **Native `dao.stream` envelopes.** Because `dao.stream` transports validate
  qualified keys and ignore foreign qualified keys per the open-map rule,
  creation specs and portable descriptors pass directly to
  `dao.stream/valid-creation-spec?`, `dao.stream/valid-descriptor?`,
  `host-dispatch-create!`, and `host-dispatch-attach!`.
- **Portable EDN.** `#dao/stream` registers via `data_readers.cljc` for
  Clojure/ClojureScript source and `{:readers {'dao/stream ...}}` for
  `clojure.edn/read-string`.

## Surface Syntax and Deterministic Normalization

The Topology DSL separates human-friendly **surface syntax** from the **inert
Normalized Topology IR** (`:dao.stream.topology/version 1`) that validators,
checkpoints, serializers, and host runtimes consume.

### Surface Syntax (`:streams` and `:interpreters`)

A surface topology document is a plain map with `:dao.stream.topology/version`,
`:streams`, and `:interpreters`:

- `:streams` maps logical stream aliases (keywords) to `#dao/stream` creation
  specifications or portable descriptors, optionally carrying qualified
  topology metadata `:dao.stream.topology/retention` and
  `:dao.stream.topology/wire`. Extract both before transport dispatch.
  Every port inherits its canonical stream's wire format.
- `:interpreters` is a vector of pipelines written with the topology `->` form:

  ```text
  (-> <node-0> <node-1> <node-2> ...)
  ```

  Every `->` form **must strictly alternate** between `<stream-expr>` and
  `<exec-ref>`:
  - `<stream-expr>` is a single `#dao/stream` literal or a non-empty vector of
    `#dao/stream` literals.
  - `<exec-ref>` is an **inert executable reference** (never a live closure):
    a plain map carrying `:exec` and optional `:id`, `:fan-in-order`,
    `:max-events-per-tick`, `:max-appends-per-tick`, `:max-host-steps-per-tick`,
    `:gap-policy` (shorthand default for `:in` ports that omit per-port
    `:gap-policy`), `:close-on-fault`, `:replay-policy`, and `:on-partial-upstream`.
  - Consecutive `<exec-ref>`s without an intervening `#dao/stream` are
    rejected.
  - Consecutive `<stream-expr>`s without an intervening `<exec-ref>` are
    rejected.
  - Inline `#dao/stream` creation specs inside `->` create private single-hop
    streams; any stream shared by more than one pipeline must be declared in
    `:streams` (or share an explicit `:dao.stream/identity`).

### Deterministic Defaulting Rules

Lowering a surface document to Normalized Topology IR applies these exact,
deterministic defaults:

| Field | Default when omitted |
| --- | --- |
| Stream `:id` (inline anonymous spec) | `:dao.stream.topology/anon-<k>` in pre-order traversal of `:interpreters` (`k = 0, 1, ...`) |
| Stream `:mode` | `:attach` if envelope has `:dao.stream/identity`, else `:create` (an explicit `:mode :create` carrying `:dao.stream/identity` is rejected at `validate-ir`) |
| Stream `:wire` | Surface `:dao.stream.topology/wire` defaults to `:raw`. Omit `:wire` in canonical IR for both omitted and explicit `:raw`. Lower `:identified` to `:wire :identified`. |
| Stream `:retention` | `:complete` for `:dao.stream/memory-log`; required explicitly for evicting transports (`:evicting-snapshot`, `:evicting-delta-with-snapshots`, `:evicting-command-with-reconcile`) |
| Interpreter `:id` | `:dao.stream.topology/pipe-<p>-hop-<h>` (0-based pipeline index `p`, 0-based interpreter hop `h`) |
| Input / Output `:port` | `:in-<i>` / `:out-<j>` (0-based position in `<stream-expr>`) when `:port` is omitted |
| Input `:anchor` | `:dao.stream/oldest` |
| Input port `:gap-policy` | Per-port explicit value > interpreter-level shorthand `:gap-policy` > port's canonical stream `:retention` default (`:complete -> :halt`, `:evicting-snapshot -> :adopt`, `:evicting-command-with-reconcile -> :reconcile`, `:evicting-delta-with-snapshots -> :await-snapshot`) |
| `:fan-in-order` | `:round-robin` for multi-input interpreters (`(count :in) > 1`); `:single` (forced) when `(count :in) <= 1` |
| Guest `:exec :yin/budget` | `50000` |
| `:max-events-per-tick` | `64` |
| `:max-appends-per-tick` | `64` |
| `:max-host-steps-per-tick` | `16` (for `:kind :host` interpreters) |
| `:max-reattach-attempts` | `16` (post-settlement tail-verification bound per port) |
| Interpreter `:replay-policy` | `:process-local` (default), or explicit `:restartable` subject to host capability checks (permitted with `:fan-in-order :logical-t` only over durable inputs with stable identities such as `:dao.stream/journal`—never `:dao.stream/memory-log`—persisting per-port `{:watermark :last-t}` in checkpoint scheduler state) |
| `:close-on-fault` | `:record-when-settled` |
| Input port `:on-partial-upstream` | Port override, then interpreter shorthand, then `:fault-downstream` for `:complete`/`:evicting-delta-with-snapshots` inputs; `:end-with-warning` for `:evicting-snapshot`/`:evicting-command-with-reconcile` |

Lower `:gap-policy` and `:on-partial-upstream` independently onto each
`:in` port. Resolve each from the port override, interpreter shorthand,
then canonical retention default. Remove the shorthands from the interpreter
record. Validate every supplied policy before defaulting, including overrides.

### Alias Canonicalization (Transport-Independent, Pre-DAG and Pre-Close-Authority)

Per `dao.stream.md`, `:dao.stream/identity` is the **transport-independent
logical identity** of an attached stream: two descriptors may reach the same
logical stream through different endpoints or transports while carrying equal
`:dao.stream/identity`. Normalization canonicalizes attachments by
**`:dao.stream/identity` alone** (independent of `:dao.stream/type`) **before**
DAG cycle detection, retention validation, and producer close-authority
counting:

1. Group all `:mode :attach` stream declarations (both `:streams` entries and
   inline portable descriptors) by equal `:dao.stream/identity`.
2. **Same transport, consistent fields**: All aliases sharing
   `:dao.stream/identity` with equal `:dao.stream/type`, equal reachability
   fields, equal `:retention` and equal effective `:wire` merge into one canonical stream record using
   the lexicographically smallest alias key as `:id` and recording all alias
   names in `:aliases #{...}`.
3. **Cross-transport aliases rejected**: If two aliases share the same
   `:dao.stream/identity` with **different** `:dao.stream/type` values, v1
   still maps both to the same logical stream node for cycle detection **and**
   rejects the document at `validate-ir` with
   `:dao.stream.topology/cross-transport-alias` (preventing ambiguous
   multi-transport attachment ownership in v1).
4. **Conflicting fields rejected**: If two same-transport aliases sharing
   `:dao.stream/identity` declare conflicting reachability fields or
   conflicting `:retention` classes or effective wire formats, reject with
   `:dao.stream.topology/alias-conflict`.
5. All interpreter `:in` and `:out` references are rewritten to canonical
   logical stream IDs before DAG acyclicity and close-authority checks. A cycle
   or shared-writer edge hidden behind two descriptors for the same logical
   stream is therefore always detected.

#### Alias-Hidden Cycle Example

Both aliases describe the same readable and writable ringbuffer attachment.
The identity stands for the value obtained from the owner's descriptor.
Pure validation detects the cycle before the host consults its resolver.

```edn
{:dao.stream.topology/version 1
 :streams
 {:orders/a #dao/stream {:dao.stream/type     :dao.stream/ringbuffer
                         :dao.stream/identity "urn:dao:stream:orders-1"
                         :dao.stream.topology/retention :evicting-command-with-reconcile}
  :orders/b #dao/stream {:dao.stream/type     :dao.stream/ringbuffer
                         :dao.stream/identity "urn:dao:stream:orders-1"
                         :dao.stream.topology/retention :evicting-command-with-reconcile}
  :mid      #dao/stream {:dao.stream/type :dao.stream/memory-log}}
 :interpreters
 [(-> #dao/stream :mid      {:id :step/first :exec {:kind :host :seam :ex/a}} #dao/stream :orders/a)
  (-> #dao/stream :orders/b {:id :step/second :exec {:kind :host :seam :ex/b}} #dao/stream :mid)]}
```

Both `:orders/a` and `:orders/b` canonicalize to `:orders/a` (`:aliases #{:orders/a :orders/b}`)
via `:dao.stream/identity "urn:dao:stream:orders-1"`. Rewriting `:step/second`'s
input from `:orders/b` to `:orders/a` exposes the cycle
`:mid -> :step/first -> :orders/a -> :step/second -> :mid`, which `validate-ir` rejects
with `:dao.stream.topology/cycle-detected`. If `:orders/b` instead used a
different `:dao.stream/type` with the same `:dao.stream/identity`, `validate-ir`
reports both `:dao.stream.topology/cross-transport-alias` and
`:dao.stream.topology/cycle-detected`.

### Surface Example and Exact Normalized IR

#### Surface Input

```edn
{:dao.stream.topology/version 1
 :streams
 {:commerce/tx-log #dao/stream {:dao.stream/type :dao.stream/memory-log}
  :view/fragments  #dao/stream {:dao.stream/type :dao.stream/memory-log
                                :dao.stream.topology/wire :identified}
  :view/storefront #dao/stream {:dao.stream/type :dao.stream/ringbuffer
                                :dao.stream.ringbuffer/capacity 64
                                :dao.stream.topology/retention :evicting-snapshot}
  :remote/orders   #dao/stream {:dao.stream/type :dao.stream/ringbuffer
                                :dao.stream.ringbuffer/capacity 64
                                :dao.stream.topology/retention :evicting-command-with-reconcile}}

 :interpreters
 [(-> [#dao/stream {:dao.stream/identity :commerce/tx-log :port :tx}
       #dao/stream {:dao.stream/identity :remote/orders :dao.stream/anchor :dao.stream/newest :port :remote}]
      {:id :view/catalog
       :fan-in-order :round-robin
       :exec {:kind       :yang
              :compiler   :yang.clojure
              :source     {:file "src/cljc/dao/commerce/views/catalog.cljc"}
              :entry      dao.commerce.views.catalog/fold-tx
              :project    dao.commerce.views.catalog/project-fragment
              :mode       :fold-project
              :init       {:products {} :stock {}}
              :yin/kernel :register
              :yin/budget 50000}}
      #dao/stream :view/fragments
      {:exec {:kind       :yang
              :compiler   :yang.clojure
              :source     {:file "src/cljc/dao/commerce/views/compose.cljc"}
              :entry      dao.commerce.views.compose/fold-fragment
              :project    dao.commerce.views.compose/project-root
              :mode       :fold-project
              :init       {:slots {}}
              :yin/kernel :register
              :yin/budget 50000}}
      #dao/stream :view/storefront)]}
```

#### Exact Normalized IR Output

This normalized output passes `topology/validate-ir` directly: `:view/catalog`
receives per-port `:gap-policy :halt` on `:tx` (`:complete`) and per-port
`:gap-policy :reconcile` on `:remote` (`:evicting-command-with-reconcile`).

```edn
{:dao.stream.topology/version 1
 :streams
 {:commerce/tx-log
  {:id        :commerce/tx-log
   :aliases   #{:commerce/tx-log}
   :mode      :create
   :retention :complete
   :envelope  {:dao.stream/type :dao.stream/memory-log}}

  :remote/orders
  {:id        :remote/orders
   :aliases   #{:remote/orders}
   :mode      :create
   :retention :evicting-command-with-reconcile
   :envelope  {:dao.stream/type :dao.stream/ringbuffer
               :dao.stream.ringbuffer/capacity 64}}

  :view/fragments
  {:id        :view/fragments
   :aliases   #{:view/fragments}
   :mode      :create
   :wire      :identified
   :retention :complete
   :envelope  {:dao.stream/type :dao.stream/memory-log}}

  :view/storefront
  {:id        :view/storefront
   :aliases   #{:view/storefront}
   :mode      :create
   :retention :evicting-snapshot
   :envelope  {:dao.stream/type :dao.stream/ringbuffer
               :dao.stream.ringbuffer/capacity 64}}}

 :interpreters
 {:view/catalog
  {:id                   :view/catalog
   :role                 :transform
   :in                   [{:port :tx     :stream :commerce/tx-log :anchor :dao.stream/oldest :gap-policy :halt :on-partial-upstream :fault-downstream}
                          {:port :remote :stream :remote/orders   :anchor :dao.stream/newest :gap-policy :reconcile :on-partial-upstream :end-with-warning}]
   :out                  [{:port :out-0  :stream :view/fragments}]
   :fan-in-order         :round-robin
   :max-events-per-tick  64
   :max-appends-per-tick 64
   :replay-policy        :process-local
   :close-on-fault       :record-when-settled
   :exec                 {:kind       :yang
                          :compiler   :yang.clojure
                          :source     {:file "src/cljc/dao/commerce/views/catalog.cljc"}
                          :entry      dao.commerce.views.catalog/fold-tx
                          :project    dao.commerce.views.catalog/project-fragment
                          :mode       :fold-project
                          :init       {:products {} :stock {}}
                          :yin/kernel :register
                          :yin/budget 50000}}

  :dao.stream.topology/pipe-0-hop-1
  {:id                   :dao.stream.topology/pipe-0-hop-1
   :role                 :transform
   :in                   [{:port :in-0  :stream :view/fragments  :anchor :dao.stream/oldest :gap-policy :halt :on-partial-upstream :fault-downstream}]
   :out                  [{:port :out-0 :stream :view/storefront}]
   :fan-in-order         :single
   :max-events-per-tick  64
   :max-appends-per-tick 64
   :replay-policy        :process-local
   :close-on-fault       :record-when-settled
   :exec                 {:kind       :yang
                          :compiler   :yang.clojure
                          :source     {:file "src/cljc/dao/commerce/views/compose.cljc"}
                          :entry      dao.commerce.views.compose/fold-fragment
                          :project    dao.commerce.views.compose/project-root
                          :mode       :fold-project
                          :init       {:slots {}}
                          :yin/kernel :register
                          :yin/budget 50000}}}}
```

### Pure Validation vs. Host Resolution

Validation splits cleanly into two phases:

1. **Pure Validation (`topology/validate-ir`) — host-independent (CLJ, CLJS, CLJD)**:
   Requires zero host tables and performs zero IO:
   - Supported `:dao.stream.topology/version`.
   - Generic `dao.stream` envelope shape (`valid-creation-spec?` / `valid-descriptor?`),
     inertness (no live functions, atoms, or handles).
   - Strict alternation in `->`, arity rules (Source: `0 in, >=1 out`; Sink:
     `>=1 in, 0 out`; Transform: `>=1 in, >=1 out`; `0 in, 0 out` rejected),
     unique interpreter IDs and per-interpreter `:port` names.
   - Stream-reference resolution and transport-independent `:dao.stream/identity`
     canonicalization (`:alias-conflict` and `:cross-transport-alias` rejected).
   - **DAG acyclicity** over canonical logical stream IDs
     (`:dao.stream.topology/cycle-detected`).
   - **Per-port retention vs. `:gap-policy` compatibility** (see *Edge
     Retention and Replay Requirements*).
   - Effective `:wire` is `:raw` or `:identified`. Compare defaulted formats
     before merging aliases. Every producer and consumer uses the canonical
     stream record. Reject port-level wire overrides and unknown formats.
   - Interpreter `:replay-policy` is `:process-local` or `:restartable`.
     `:close-on-fault` is `:record-when-settled`. Each input port's
     `:on-partial-upstream` is `:fault-downstream` or `:end-with-warning`.
     Reject explicit nil and unknown enum values with the offending field path.
   - `:fan-in-order` is one of `:single`, `:round-robin`, `:declaration-order`,
     or `:logical-t`: forced to `:single` when `(count :in) <= 1` (rejecting
     multi-input policies on `<= 1` inputs and rejecting `:single` on `> 1`
     inputs). Positive integer bounds (`:max-events-per-tick`,
     `:max-appends-per-tick`, `:max-reattach-attempts`, and
     `:yin/budget` / `:max-host-steps-per-tick`).

2. **Host Resolution (`topology/boot!`) — host-composed dispatch tables**:
   Receives transport, seam, compiler and codec tables, the lifecycle stream,
   and any declared publication store and receipt bindings. Record the logical
   identities and surfaces of these control streams in the resolved composition
   alongside the application graph. Reject aliases between control and domain
   streams. These bindings are ordinary composition inputs.
   - Resolves each `:dao.stream/type` in `:transports` and runs transport-owned
     gates (e.g., `dao.stream.ws/descriptor?` against the selected `:codec`).
   - Resolves `:kind :host` `:seam` entries in `:seams` and `:kind :yang`
     `:compiler` entries in `:compilers`.
   - Each seam binding declares `:seam-owned-out` (a set of output port
     names, default `#{}`). Validate it against the declared ports, required
     surfaces and effective wire formats. Bind one append authority per port.
     Register all ports in the producer table. In v1 a direct seam writer
     requires `:process-local` and accounts for its attempts within the
     interpreter's append budget. For `:restartable` validate the control
     bindings in the [publication protocol](#restartable-control-streams).
   - Checks the declared surfaces for each use, retention, lifecycle binding
     and replay capabilities. The WebSocket handle supplies a writer surface.
     A reader consumes a separately composed ingress such as the ringbuffer
     in the normalization example. Validate actual handles before stepping,
     unwinding acquired resources by ownership on failure.
   - Compiles guest `yang.*` sources to `yin.vm` bytecode before creating any
     stream handles.
   - If any transport, seam, or compiler is absent on this host, returns a
     structured data outcome without creating partial handles:

     ```edn
     {:dao.stream.topology/outcome :dao.stream.topology/unsupported-host-seam
      :host                        :cljd
      :interpreter                 :edge/ikota-html
      :seam                        :stigmergy.ikota/hiccup->html-str}
     ```

### Cross-Platform Portability (CLJ, CLJS, CLJD)

| Layer | CLJ | CLJS | CLJD | Notes |
| --- | --- | --- | --- | --- |
| `#dao/stream` reader, normalization & `validate-ir` | Yes | Yes | Yes | Pure data; identical across hosts |
| `:dao.stream/memory-log`, `:dao.stream/ringbuffer` | Yes | Yes | Yes | Portable reference transports |
| `yang.*` guest fold interpreters on `yin.vm` | Yes | Yes | Yes | Portable bytecode + portable values |
| Algebraic `⊕` view composition | Yes | Yes | Yes | Pure data semilattice |
| `:stigmergy.ikota/hiccup->html-str` | Planned | Planned | No | Planned seam (slice `ikota-view-seams`; not yet in `src/`; `boot!` returns `:unsupported-host-seam` until implemented) |
| `:stigmergy.ikota/hiccup->dom` | No | Planned | No | Planned browser DOM seam (slice `ikota-view-seams`; not yet in `src/`; `boot!` returns `:unsupported-host-seam` until implemented) |
| `:dao.stream/http`, `:dao.space.dht` (`:dir`/UDP) | Yes | Node only | Native | Host-local seams; never migratable |

## Interpreters as Pure Fold Functions (`yang.*` + `yin.vm`)

Guest interpreters are **pure fold functions** compiled by any `yang.*`
compiler (`yang.clojure`, `yang.typescript`, `yang.python`, `yang.php`) and
executed inside `yin.vm` under explicit per-tick budgets.

### Runtime-Owned Cursors and Fold Modes

Guest code never holds `dao.stream` handles, cursors, or host resources. The
runtime owns all cursor minting, draining, VM stepping, and output appending.

1. **`:mode :fold` (event-by-event)**:
   - `entry(state, event) -> {:state state', :emit outputs}`
   - `event` is `{:port <port-kw>, :stream <stream-id>, :value <val>}`.
   - `outputs` is a vector of values (single `:out` port) or a map
     `{<port-kw> [v1 v2 ...]}` (multi-port `:out`).
2. **`:mode :fold-project` (materialized view)**:
   - `entry(state, event) -> state'` runs for each drained event in the tick.
   - `project(state) -> outputs` runs **at most once per tick**, only when at
     least one event was folded during that tick.
3. **`:mode :stateless`**:
   - `entry(val) -> val'` (single-input, single-output stateless transform).

### Replay Guarantees Scoped by Input Sequence, Fan-In, and Mode

Replay determinism is explicitly scoped—never claimed unconditionally across
arbitrary interleavings:

| Topology / Interpreter Class | Final Folded State | Projected / Emitted Sequence |
| --- | --- | --- |
| Single-input (or fixed recorded interleaving), `:mode :fold` | Identical across any tick grouping | **Identical 1-to-1** emission sequence across any tick grouping |
| Single-input (or fixed recorded interleaving), `:mode :fold-project` | Identical across any tick grouping | **Identical quiescent projection**; intermediate projected count depends on tick grouping |
| Multi-input, **commutative + associative** fold (`⊕`) | **Identical across any arrival interleaving** and any tick grouping | Quiescent projection identical; intermediate projections depend on interleaving & tick grouping |
| Multi-input, **non-commutative** fold with `:fan-in-order :logical-t` | **Identical** across any arrival timing (gated by strict watermark/progress evidence) | `:fold` emits identical sequence; `:fold-project` matches at quiescence |
| Multi-input, **non-commutative** fold with `:round-robin` or `:declaration-order` | Deterministic only for a **fixed recorded interleaving** | Deterministic only for a fixed recorded interleaving |

### Portable Component References Across Encoding Boundaries

Per `datom.world.abi.md` §3, live host functions and closures **never** cross a
stream encoding boundary or appear in inert normalized documents. In view
streams, an `ikota` component invocation is a **portable component reference**:

```edn
{:component/ref   :dao.commerce.views/catalog-grid
 :component/props {:products [:bread] :stock {:bread 2}}}
```

or a content-addressed `dao.jing` Universal AST reference:

```edn
{:component/address :segment/blake3-9f86d0...
 :component/props   {:discount 0.1}}
```

The `ikota` boundary interpreter (`:edge/ikota-html` on server or
`:edge/ikota-dom` in browser) resolves `:component/ref` against its explicit
host-supplied component map (or compiles `:component/address` in `yin.vm`),
constructs the live Reagent-style `[component-fn props]` vector locally inside
its host process, and invokes `ikota/hiccup->html-str` or `ikota/hiccup->dom`.

## Edge Retention and Replay Requirements

Per `dao.stream.md` *Cursors* and *Retention and Gaps*, a freshly minted
`:dao.stream/oldest` cursor on an evicting transport starts at the earliest
*retained* position and reports **no `:dao.stream/gap`** for prior evictions.
Every edge in the Normalized IR must therefore declare one of four retention
and recovery classes, validated **per input port**:

1. **`:complete`** — backed by a transport that excludes `:dao.stream/gap`
   (e.g., `:dao.stream/memory-log` or a durable complete-history journal).
   **Required** for authoritative transaction logs (`:commerce/tx-log`),
   storage intake (`:jing-intake`), candidate checkpoints
   (`:storage/candidates`), DHT publication event logs (`:dht/publications`),
   incremental view fragments (`:view/fragments`), and process-lifetime receipt
   logs (`:shop/confirms`). Wiring a `:gap-policy :halt` port to any evicting
   transport is a pure validation error.
2. **`:evicting-snapshot`** — bounded evicting transport (e.g.,
   `:dao.stream/ringbuffer`) where **every element is a complete,
   self-contained snapshot** (`:view/storefront`, `:view/html`, `:http/sse`).
   Consumers use per-port `:gap-policy :adopt`. A first read on a
   created-but-empty snapshot stream returns `:dao.stream/blocked` (not
   `:dao.stream/gap`), and the first arriving snapshot is adopted.
3. **`:evicting-delta-with-snapshots`** — bounded evicting transport carrying
   tagged `{:kind :snapshot :watermark t :state ...}` and
   `{:kind :delta :t t :patch ...}` envelopes. Any consumer port with
   `:gap-policy :await-snapshot` observing `:dao.stream/gap`—or whose first
   read after late cursor minting is a `:delta`—enters
   `:status :awaiting-snapshot` and discards deltas until a `:snapshot` arrives.
4. **`:evicting-command-with-reconcile`** — bounded evicting transport carrying
   **individual requests, commands, or receipts** (`:http/in`, `:shop/events`,
   `:shop/effects`, `:remote/orders`). An evicted command or receipt is
   **never** recovered by reading the next element as a snapshot:
   - Consumers declare per-port `:gap-policy :reconcile`, adopt the recovery
     cursor so later traffic proceeds, and emit a structured gap diagnostic
     `{:gaps-observed n :recovery-cursor c}`.
   - **Commands / inbound requests**: eviction leaves the caller uncertain about commitment, and
     the external caller recovers via lease/timeout expiry and idempotent retry
     carrying the same `:tx/correlation-id`.
   - **Receipts**: a consumer missing a receipt reconciles pending correlation
     IDs against the authoritative durable state (`dao.space.query/q` over the
     verified `HEAD` manifest), never by treating a later receipt as a
     snapshot of the missed one.

Mint initial cursors at their declared anchors before enabling producers.
An oldest cursor minted before the first append to a new stream can detect
eviction across its position. On external streams an oldest cursor begins
at the retained suffix. A newest cursor begins after the current tail.
Resume uses saved cursors after identity checks.

## Bounded Turns, Fairness, Fan-In Ordering, and DAG Rules

### Bounded Per-Tick Work and Yielding

`topology/step! [runtime now-ms]` executes **one bounded, non-blocking pass**
over the DAG in topological order. Every interpreter is subject to **three
explicit per-tick bounds**:

1. **Read bound (`:max-events-per-tick`)**: Maximum input events drained across
   `:in` ports during this tick, including watermark records. Bound empty
   probes to one rotation without progress.
2. **Append bound (`:max-appends-per-tick`)**: Maximum `dao.stream/append!`
   calls attempted from `:staged` during this tick. If `(count payloads)`
   exceeds `:max-appends-per-tick`, the interpreter appends up to the bound,
   advances `:accepted-prefix`, retains `:status :publishing` and `:more-work? true`, and
   yields to sibling interpreters—resuming from `:accepted-prefix` on the next tick before
   reading any new input.
3. **Compute / Host-seam bound (`:yin/budget` / `:max-host-steps-per-tick`)**:
   Guest `yin.vm` interpreters suspend cleanly on `:yin/budget` exhaustion;
   host seams execute at most `:max-host-steps-per-tick` bounded work units
   per turn and return `{:status :ok | :idle | :more-work | :ended | :faulted, :emit [...]}`.

If any interpreter reports `:more-work? true` (due to read bound, append bound,
VM budget, or host-seam bound), `topology/step!` returns
`{:runtime rt' :busy? true :diagnostics [...]}` so the host cadence driver
knows whether to step again immediately or sleep.

#### Read Outcomes and Failure Transitions

Every `dao.stream/next` call on input port `p` with opaque cursor `C` returns
an outcome map per `dao.stream.md` *Reading* and *Result Convention*. A failed
read supplies **no successor cursor** and **never rolls back** earlier
committed work in the same turn (including already-committed outputs,
checkpoints `S_1/C_1`, and any pending candidate state, analogous to
`dao.space.index-test/a-resumed-publication-then-read-failure-carries-the-completed-session`).

| `next` Outcome | Cursor | Port Status | Diagnostic & Retry Rule |
| --- | --- | --- | --- |
| `:dao.stream/ok` | Adopt `:dao.stream/cursor` (`C'`) | `:active` | Fold `:dao.stream/value` within read/step budget. |
| `:dao.stream/blocked` | Keep `C` | `:blocked` | Nothing yet; skip port for this rotation and retry on a later tick. |
| `:dao.stream/end` | Keep `C` | Per [Port-Completion Rule](#port-completion-rule) | Enter port-completion verification; never treat an unverified attachment `:end` as logical exhaustion. |
| `:dao.stream/gap` | Per `:gap-policy` | Per `:gap-policy` | `:halt` keeps `C` and faults port; `:adopt`/`:reconcile`/`:await-snapshot` adopts recovery `:dao.stream/cursor`, increments `:gaps-observed`, and emits gap diagnostic. On `:fan-in-order :logical-t`, any gap breaks monotonic ordering and faults the port (keeping `C`). |
| `:dao.stream/refused` with `:dao.stream/retry? true` | Keep `C` | `:read-stalled` | Record `{:stage :read :port p :stream s :outcome :dao.stream/refused :retry? true :cursor C}`; yield and retry at `C` on a later tick. |
| `:dao.stream/refused` without `:dao.stream/retry? true` | Keep `C` | `:faulted` | Record `{:stage :read :port p :stream s :outcome :dao.stream/refused :retry? false :cursor C}`; terminal, no auto-retry. |
| `:dao.stream/transport-error` | Keep `C` | `:read-stalled` if `:dao.stream/retry? true`, else `:faulted` | Record `{:stage :read :port p :stream s :outcome :dao.stream/transport-error :retry? <bool> :cursor C}`; retry at `C` only when `:dao.stream/retry? true`. |
| `:dao.stream/invalid-cursor` or `:dao.stream/cursor-mismatch` | Keep `C` | `:faulted` | Record `{:stage :read :port p :stream s :outcome <o> :cursor C}`; terminal, never auto-retry. |
| Unrecognized outcome *(forward-compatible rule)* | Keep `C` | `:read-stalled` if `:dao.stream/retry? true`, else `:faulted` | Treat as not `ok`, nothing observed, never throw; record `{:stage :read :port p :stream s :outcome <o> :unknown? true :retry? <bool> :cursor C}`; retry at `C` only when `:dao.stream/retry? true`. |

- **Preserving committed work**: When a read fails after earlier committed work
  in the same turn (e.g., output `X` and checkpoint `S_1/C_1` committed, then
  the next read at `C_1` fails), `S_1/C_1` and any pending candidate state
  remain intact. On `:read-stalled`, the interpreter yields and resumes at
  `C_1` on a subsequent tick (emitting the next value `Y` once → `[X, Y]`).
  On terminal `:faulted`, the interpreter preserves `S_1/C_1`, reports the
  port, stream, outcome, and `C_1`, and settles its outputs per *Close
  Authority*.
- **Effect on `:logical-t` eligibility and sibling work**:
  - Under `:fan-in-order :logical-t`, a port in `:read-stalled`, `:reattaching`,
    `:awaiting-settlement`, or `:faulted` is **not** settled-exhausted and
    supplies no new head or watermark; sibling heads whose full sort keys are
    not already excluded by that port's prior watermark `w_p` must wait, and a
    terminal `:faulted` port faults the `:logical-t` interpreter so out-of-order
    emission cannot occur.
  - Across the DAG, healthy sibling **interpreters** continue making bounded
    progress on the same tick. Within a non-`:logical-t` multi-input
    interpreter (`:round-robin` or `:declaration-order`), a `:read-stalled`
    port is skipped for the remainder of the tick so ready sibling ports can
    proceed; a terminal `:faulted` port transitions the interpreter to
    `:faulted` while preserving `S_1/C_1` and leaving healthy sibling writers
    on shared output streams unaffected.

#### Port-Completion Rule

Per `dao.stream.md` *Close* and `ringbuffer_test.cljc`
(`close-freezes-attachment`), `:dao.stream/end` is **handle-relative**: closing
an attachment freezes what that handle can observe at the attachment's close
position, hiding any suffix appended through the owner before the logical
stream itself closes. One unified rule therefore governs input exhaustion for
both `:logical-t` merge eligibility and final consumer draining:

A reader port `p` on logical stream identity `sid` is **settled-exhausted**
(`:exhausted-complete` or `:exhausted-partial`) **if and only if**:

1. A terminal disposition `{:stream-identity sid :disposition :complete|:partial ...}`
   for `sid` has been observed on the bound `:lifecycle` stream, **AND**
2. The reader has observed `:dao.stream/end` from its preserved opaque cursor
   `C` through a handle proven to cover the settled logical tail:
   - **Owner handle** (when the reader holds the logical-stream owner handle
     directly, e.g., `:dao.stream/memory-log`): `:dao.stream/end` on the owner
     handle directly proves the logical stream is closed past `C`.
   - **Attachment handle**: `:dao.stream/end` on an attachment opened *before*
     the `:lifecycle` disposition was observed does **not** prove tail
     coverage. The reader preserves `C`, transitions the port to
     `:awaiting-settlement` (if `:lifecycle` has not yet arrived) or
     `:reattaching` (once `:lifecycle` is present), and withholds exhaustion.
     Once the `:lifecycle` disposition for `sid` is observed, the reader
     executes bounded tail verification with an attempt counter initialized to
     `0` on entering `:reattaching`: call `attach!` with the stream's portable
     descriptor to obtain a post-settlement handle `h'` (incrementing the
     counter by `1` on each `attach!` call), verify
     `(= sid (:dao.stream/identity (descriptor h')))`, and drain from the
     preserved opaque cursor `C` via `next h' C` within bounded turns. If `h'`
     initially returns `:dao.stream/blocked` because owner close has not yet
     finished after the `:lifecycle` record, increment the same counter by `1`
     per `:blocked` poll (a successful `attach!` followed by `:blocked` does
     not reset the counter) and poll in bounded turns up to
     `:max-reattach-attempts` (default `16`). Only when this post-settlement
     handle `h'` returns `:dao.stream/end` (with no unresolved gap or read
     failure) is port `p` **settled-exhausted**. For ordinary owner exhaustion
     where no suffix was missed, `next h' C` immediately returns
     `:dao.stream/end` in one step.

**Reattachment and recovery failures** (preserving `C` and withholding
exhaustion):
- **Bound exhausted or early `:lifecycle` close**: When the counter reaches
  `:max-reattach-attempts`, preserve `C`, withhold exhaustion, and transition
  port `p` to `:faulted` with
  `{:stage :reattach :reason :settlement-unreachable :port p :stream s :attempts n :cursor C}`
  (where `:attempts n` is the counter value). Separately, as a guard against
  the host closing the `:lifecycle` stream early (violating the teardown rule
  under *Close Authority and Faulted Producer Settlement*, where the lifecycle
  stream outlives the data streams it describes), if `:lifecycle` closes while
  **any** port
  reading a stream still lacks a disposition for `sid`—whether `:active`,
  `:blocked`, `:awaiting-settlement`, or `:reattaching`—that port preserves
  `C`, withholds exhaustion, and faults with the same `:settlement-unreachable`
  diagnostic.
- **`attach!` fails** (`:not-found`, `:invalid-descriptor`,
  `:transport-error`): keep `C`; if retryable (`:dao.stream/retry? true` or
  transient `:transport-error` under host retry policy) and the counter
  remains `< :max-reattach-attempts`, remain `:reattaching` and yield;
  otherwise transition port `p` to `:faulted` with
  `{:stage :reattach :port p :stream s :outcome <o> :attempts n :cursor C}`.
- **Identity mismatch** (`(not= sid (:dao.stream/identity (descriptor h')))` or
  `next h' C` returns `:dao.stream/cursor-mismatch`): close `h'`, keep `C`,
  never adopt the foreign stream, and fault port `p` with
  `{:stage :reattach :reason :identity-mismatch :expected sid :observed sid' :cursor C}`.
- **Gap prevents ordered recovery** (`next h' C` returns `:dao.stream/gap`):
  apply the port's `:gap-policy` (and on `:fan-in-order :logical-t`, treat any
  gap as fatal to ordered merge, keeping `C` and faulting port `p`).

Once settled-exhausted, `:exhausted-partial` applies the port's
`:on-partial-upstream` policy (`:fault-downstream` or `:end-with-warning`).

### Explicit Zero-Input Source Protocol

A `:role :source` interpreter has no `:in` ports and therefore cannot use input
exhaustion to signal completion. Instead, each bounded host-seam step returns
an explicit lifecycle status:

- `:idle` — temporarily no external work (e.g., no incoming HTTP requests this
  tick). The source remains `:active`, `:more-work?` is `false`, and its `:out`
  stream(s) stay open.
- `:ok` / `:more-work` — emitted values are staged onto `:out` (subject to
  `:max-appends-per-tick`); the source remains `:active`.
- `:ended` — explicit permanent completion (e.g., listener shutdown / EOF).
  The source transitions to `:draining` until `:staged` is empty, then `:ended`.
- `:faulted` — terminal source failure (settled per *Close Authority and
  Faulted Producer Settlement*).

### Fan-In Ordering, Strict Watermarks, and Equal-Time Tie-Breaking

Every interpreter declares `:fan-in-order`; it is forced to `:single` when
`(count :in) <= 1`. The multi-input policies are:

- **`:round-robin`**: Maintains a persisted `:next-port-index` across ticks and
  reads one event per port in rotation (skipping `:blocked`, `:read-stalled`,
  `:awaiting-settlement`, `:reattaching`, and settled-exhausted ports) up to
  `:max-events-per-tick`. Guarantees fairness when one input is continuously
  ready.
- **`:declaration-order`**: Drains ports in `:in` order with a per-port
  quantum `(max 1 (quot max-events-per-tick (count :in)))`. Resume
  at the next port if the total budget ends before a rotation completes.
- **`:logical-t`**: Globally ordered merge across input streams carrying
  monotonic integer logical time `:t` (e.g., `{:dao.space/transaction {:t n ...}}`).
  - **Full sort key**: Every data record on port `p` (0-based `:in` declaration
    index) at logical time `t` has full sort key `K(t, p) = (t, p)` under
    lexicographic order: `(t_1, p_1) < (t_2, p_2)` iff `t_1 < t_2` or
    `(t_1 == t_2 and p_1 < p_2)`. Equal `:t` therefore always breaks ties
    strictly by `:in` declaration index (`0 < 1 < ...`), then within-stream
    position.
  - **Strict inclusive watermark contract**: A watermark control record
    `{:dao.stream.topology/watermark w}` on port `p` is a monotonic producer
    promise that **all future data records on port `p` have `t > w`** (i.e.,
    `t <= w` is permanently excluded on port `p`, and watermarks themselves
    must satisfy `w_new >= w_prev`). Because `t` is discrete integer logical
    time, the minimum possible future full sort key on a `:blocked` port `p`
    with watermark `w_p` is `(w_p + 1, p)`.
  - **Full sort-key eligibility rule**: A peeked data head `(t_A, p_A)` on port
    `p_A` is **eligible** to be folded **if and only if** every other input
    port `p != p_A` satisfies at least one of:
    1. `p` is **settled-exhausted** per the [Port-Completion Rule](#port-completion-rule)
       (a bare handle `:dao.stream/end` without settled tail verification does
       **not** satisfy this clause), OR
    2. `p` has a readable head `(t_p, p)` with `(t_A, p_A) < (t_p, p)`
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
    watermark), `(t_A, p_A)` is **not** consumed; the interpreter retains the
    unconsumed cursor before `(t_A, p_A)` and yields `:status :waiting-watermark`
    (or faults if a port reached terminal `:faulted`).
  - **Producer watermark-violation handling**: If a producer violates its
    contract by emitting a data record with `t <= w_p`, an out-of-order record
    `t < last_t` on the same port, or a regressive watermark `w_new < w_prev`,
    the runtime **never** silently folds or reorders the late record. It
    records `{:dao.stream.topology/defect :watermark-violation :port p :stream s :watermark w_p :observed-t t :cursor c}`
    and transitions the interpreter to `:status :faulted`.
  - **`:logical-t` across restart**: A stream has a **stable identity** if and
    only if reattaching after process restart yields the same
    `:dao.stream/identity`—which `:dao.stream/journal` provides (persisted in
    header frame 0) and `:dao.stream/memory-log` does not (`random-uuid` per
    creation). A `:logical-t` consumer may declare `:replay-policy :restartable`
    only when every input stream is durable and has a stable identity
    (otherwise `topology/boot!` rejects the binding); the durable checkpoint
    freezes per-port `{:watermark w_p :last-t t_p}` in scheduler state
    alongside opaque cursors and verifies every input identity before
    resuming. Under `:process-local` restart over a recreated/re-seeded
    `memory-log` (fresh logical identity, e.g., `dao.commerce` `HEAD`
    bootstrap), old cursors, watermarks, and `last_t` are discarded and
    re-initialized cleanly from origin on the new identity—never applied to
    the fresh log.

### Feedback Cycles (Rejected in v1)

Topology v1 requires the canonicalized interpreter graph to be a **strict DAG**;
intra-topology cycles are rejected at `topology/validate-ir` with
`:dao.stream.topology/cycle-detected`. The sole sanctioned exception is a
request/response loop closed across the external host boundary by a
host-composed interpreter (such as `dao.star` driving `:http/in` and
`:http/sse` across external HTTP boundary ticks per OD-1). Such host-boundary
streams must not also be consumed inside the topology in a way that creates a
second, invisible intra-topology cycle.

## Staged Publication, Crash Recovery, and Confirmation Provenance

### Atomic domain mutations and retry responses

The commerce composition binds one `dao.space.transactor` to the local
`:commerce/tx-log`. The `:tx` output of `:tx/commit` declares that binding.
At boot the seam declares `:seam-owned-out #{:tx}` and requires raw T1 values.
Its `transactor/transact!` call is the sole append on that port. The step
returns its result under `:write-results {:tx receipt}` when attempted.
The runner accounts for that result and stages emissions only on `:retries`
and `:rejects`. Emitting a staged item for `:tx` faults the binding.
Boot rejects additional writers to this log. The producer remains registered
until direct writes and staged outputs settle. The composition owns close.

Use an application-scoped correlation ID and a canonical command fingerprint
covering the principal and mutation arguments. Validate them before admission.
In one T1 transaction include the domain datoms and an immutable receipt
entity with `:tx/correlation-id`, `:tx/command-hash` and `:tx/outcome`.
The transactor allocates the shared `:t`. The following request illustrates
the receipt part of the transaction data passed to `transact!`.

```edn
[{:db/id 901 :tx/correlation-id "cid-1001"
  :tx/command-hash "example-command-digest" :tx/outcome :committed}]
```

The single owner serializes lookup, validation, append, and installation of
the result. Its table is a projection of the transaction datoms. Boot and
owner replacement finish hydration from recovered history and the live suffix
before dequeuing commands. For each command apply the following transitions.

| Condition | Owner action and observable response |
| --- | --- |
| New ID, valid mutation | Call `transact!` once. On `:ok`, install the fingerprint, outcome and returned time before yielding to the next command. The independent accepted observer emits a receipt from the log. |
| ID already committed, same fingerprint | Emit a lookup request with the original ID and time on `:shop/retries`. The receipt observer responds on `:shop/confirms`. The transaction count and allocator stay fixed. |
| ID reused with different fingerprint, or validation fails | Emit a rejection on `:rejects` for this request. A validation rejection is an attempt-level response. It consumes no transaction time. |
| Append refused or failed | Install an entry only upon proven acceptance. A clean failure follows the append policy. An uncertain result suspends admission until the log is reconciled. |

If the owner loses control between append and table installation, rehydrate
before accepting another command. A process death before publication may lose
an accepted transaction in the memory log. Clients requiring persistence wait
for durable evidence. A retry after restart is evaluated against recovered
history. Effects requiring durability must be driven from verified outcomes.

### Confirmation provenance and DHT replication

The accepted observer extracts the correlation and outcome from T1 datoms.
A durable receipt requires both named transaction evidence and a successful
commit of the manifest that contains it. The storage owner materializes blobs,
runs `index/verify-candidate` through the durable read path over all four roots
including leaves, and calls the store's `:head-fn` after verification. It
serializes HEAD promotion in publication order. Incomplete verification or
failed promotion leaves the candidate pending or faulted. From a committed
manifest it emits `{:manifest-address m :verified-outcomes {cid {:t n :outcome
:committed}}}` on `:storage/verified-checkpoints`, with membership established
by the correlation and outcome datoms on the same entity in that snapshot.
`:max-t` alone proves no individual membership.

The indexer emits candidates in publication order. The storage owner holds
one pending candidate (FIFO capacity one) across turns, including its manifest,
verification progress and any staged verified record. While occupied, pause
the candidate cursor before the next record and keep draining intake within
its quantum. The complete candidate log retains the backlog. This bounds the
owner's pending work. Total log retention follows the transport contract.
An incomplete read-back keeps the head pending. Retry after materialization
progress or a scheduled storage retry, yielding between attempts. Dispatch
at most one verification at a time and match its result to the pending
manifest. Release the slot only after HEAD promotion and publication of its
verified record. If intake ends with missing content after a final read-back,
or storage reports terminal failure, fault with the manifest address and
preserve the last committed HEAD. No later candidate may overtake the head.

`:tx/confirm-durable` folds verified records and retry requests from separate
ports. It indexes verified evidence by correlation ID and time. On a retry
it emits the strongest local witness it has observed for that pair, including the
original time. The retry request itself establishes in-process acceptance.
If verification is still pending, the response is `:witness/accepted` and
the later verified record emits `:witness/durable` with the manifest address.
On verification first, a subsequent retry returns the durable receipt.
Clients retain the strongest observed evidence for each pair within a run.
Across process death only evidence backed by the recovered HEAD survives.
Boot seeds verified outcomes from the validated HEAD and drains the receipt
fold through that bootstrap record before enabling commands. Bind the response
reader before submitting a retry or replay the complete receipt log by ID.

The optional replication observer joins `:storage/verified-checkpoints` and
`:dht/publications` by manifest address. Retain the outcome set and the
acknowledgement independently in its fold state. Either may arrive first.
An acknowledgement is a `:published` or `:republished` event with
`:result :acknowledged`. When both facts exist emit `:witness/replicated`
once per manifest and named correlation. Repeated reports are idempotent.
This witnesses the DHT publication protocol's acknowledgement during this
run. Its complete memory logs support lagging observers. The DHT retires
completed live publications, so after restart replication is unknown until
a fresh acknowledgement is joined to verified evidence. With replication
disabled omit the two DHT interpreters and their publication log at assembly.

### Payloads and emission identity

By default append the interpreter's value verbatim. Correlation belongs to
the payload contract of the edge. An edge that needs generic deduplication
may declare `:dao.stream.topology/wire :identified` on its stream declaration
(default `:raw`). Lower this metadata to `:wire` on the IR stream record,
omitting the default. Validate agreement across aliases, producers and
consumers. For `:identified` append the following value, and decode the
outer envelope only on ports declared to use this format.

```edn
{:dao.stream.topology/emission-id [:run-7 :router 42 :out-b 0]
 :dao.stream.topology/value {:order 81}}
```

Use `[execution-id interpreter-id publication-seq out-port item-index]`.
The composition assigns an execution ID unique in the destination's
deduplication scope and binds it to the topology and executable versions.
The owner allocates one sequence per publication, including a source turn
or a grouped projection, and numbers items within each output port.
For restartable publication persist the prepared sequence and exact wire
values before sending. Promote the next sequence with the checkpoint.
A retry of prepared work uses the stored bytes or equivalent portable values
and the same ID. A new run or independent rebuild gets a fresh execution ID.
A raw edge requiring deduplication supplies its own domain key. Consumers
that deduplicate across crashes commit the key with the effect they protect.

DaoStream cursors are opaque. Store them intact in checkpoints. A cursor
frontier describes progress and can correspond to several input orders.
The ID above identifies a particular prepared publication. Recomputing a
projection from a different interleaving or tick grouping is a new
publication, even when the frontier matches. Replay equivalence of the
*values* follows the fold laws above. Cross-run deduplication requires
a stable application key and a reproducible effect. For a replayable source
the host must retain the input or resume token until preparation is durable.

### Publication and restart protocol

`:replay-policy :process-local` retains staged work in memory across turns.
A fresh runtime starts from the domain's declared bootstrap. To continue an
interrupted publication across process death, declare `:restartable` on the
interpreter. Boot requires an exclusive publication owner, a durable record
store supporting atomic transitions, recoverable input positions and state,
and a recoverable acceptance boundary for **every** destination. A volatile
destination or outbound queue with no durable acceptance evidence disqualifies
the entire fan-out. Split such work into independently rebuilding observers
if necessary. A clean transport error describes the returned operation.
It gives no evidence for an interrupted call. For remote outputs, declare
which durable receipt settles the attempt and how to reconcile it by ID.
Reject restartable bindings that cannot meet these requirements.

#### Restartable control streams

For each restartable interpreter `i`, supply the following bindings to
`topology/boot!`. Paths are in the host options. Each pair binds independent
request and result streams, with the runner writing requests and reading
results. The named service owns the opposite surfaces and the host owns
logical close. Mint result cursors before issuing requests. Validate stream
identities, surfaces, service identity and the recovery capabilities below
before enabling publication. Missing or incompatible bindings fail boot with
the interpreter, binding path and reason.

| Binding path | Service and required operations |
| --- | --- |
| `[:persistence i]` | `{:requests h1 :results h2 :store-id sid}`. The record store supports authoritative read and atomic conditional replacement of the checkpoint and pending publication under one key. |
| `[:remote-receipts i out-port]` | `{:requests h3 :results h4 :destination-id did}`. Required for each output whose declared acceptance boundary needs remote evidence. The service can query durable acceptance and resolve an outstanding attempt at that destination. |

Every request and result carries `:execution-id`, `:interpreter-id`,
`:owner-epoch`, `:request-id` and `:op`. Request IDs are unique within
an ownership epoch. The store assigns a fresh epoch when granting exclusive
ownership and fences writes from previous epochs. For persistence, key
records by execution and interpreter in the bound store. A `:read` returns
the revision and record after prior writes have settled or been fenced.
A `:replace` carries `:expected-revision` and the entire proposed record.
Its `:stored` result carries the successor revision only after durable
atomic replacement. A conflict or uncertain result requires authoritative
read-back. Serialize transitions per interpreter. Match replies to the
outstanding request before authorizing the dependent action. A missing
record for a resumed execution suspends recovery. Initial creation requires
a fresh execution ID and conditional creation against absence.

For `:op :lookup`, include `:publication-seq`, `:out-port`,
`:destination-id`, `:item-index`, `:attempt` and the stable `:effect-key`
in both request and result. The send adapter binds that key and attempt
to the exact stored payload. The service answers `:present` with durable
evidence, `:absent` with evidence excluding late acceptance of that
attempt, or `:unknown`. A new owner may query an earlier attempt using
its current epoch. Ignore stale replies. A missing receipt, timeout or
unreachable service leaves the attempt unresolved. The owner advances the
prefix only through a persisted transition.

Control streams may be process-local when the backing services retain the
authoritative record and destination evidence across process death. On
restart acquire ownership, open fresh cursors, read the record and query
any outstanding attempt. With durable control streams resume matching
cursors only on the same identities and apply the same ownership and
read-back rules. A lost result, gap or closed channel suspends dependent
work until the channel is rebound and evidence recovered. Request-stream
acceptance means enqueued. Poll in bounded turns and yield while awaiting
the service result. Teardown releases the runner's attachments after
quiescence or ownership fencing.

#### Publication transitions

Stage the complete ordered output vector in declared port order and within-port
item order. Freeze exact payloads, output identities, execution and code
identity, publication sequence, candidate fold and scheduler state (including
port rotation, watermarks and source progress), and opaque before/after cursors. Let `k` be
the accepted prefix length and `n` the vector length. One publication per
interpreter may be pending. The following transitions are durable for
`:restartable`. The host drives persistence through explicitly bound request and
result streams with bounded turns. A pending flush yields. A failed or uncertain
flush suspends the transition until the last committed record is read back.

| Durable state | Next operation, including after restart |
| --- | --- |
| Clean checkpoint | Read the next input and prepare the entire publication at `k=0`. Persist it before any output attempt. |
| Prepared, `k<n`, no attempt outstanding | Preserve the prefix. Persist an in-flight marker for item `k` before calling append with its stored value. |
| In flight or awaiting destination receipt | On recovery suspend item `k`. Confirmed presence at the declared boundary advances to prepared at `k+1`. Confirmed absence permits a new attempt at `k` after excluding a late effect from the old attempt. Inconclusive evidence keeps the item suspended. |
| Prepared, `k=n` (including empty output) | Atomically install candidate state, scheduler state, after-cursors and next sequence, clearing the publication. A restart observes the prepared record or the promoted checkpoint. |
| Terminal failure | Persist the failed item, outcome and prefix. Stop the producer and follow fault settlement. Reopening this state preserves the failure. |

Before resuming any row, verify execution, input and output identities,
retained input suffix and recoverability of the accepted prefix. Suspend
on mismatch or missing evidence. Reconcile against the original destination.
A recovered in-flight marker covers both death before sending and death
after sending. An empty lookup while an old request can still arrive is
inconclusive. Reconciliation results name the execution, publication,
destination, item and attempt. Apply them only to that outstanding attempt,
using a durable attempt counter incremented before each send. Fence the
previous owner before resuming and ignore obsolete replies. No new input is read until promotion. These transitions provide
ordered progress per publication. Different output streams may expose their
prefixes independently.

| Append result | Transition |
| --- | --- |
| `:dao.stream/ok` | Counts as acceptance on this writer surface. Advance `k` when that surface meets the declared boundary. Otherwise await its correlated receipt. |
| Transient `:full`, or a known clean refusal with `:dao.stream/retry? true` | Persist prepared at the same `k`, yield and retry the stored item. |
| `:dao.stream/transport-error` *(only when `boot!` resolves `:clean-failure? true` on the output transport, per `dao.stream.md` lines 615–617)* | Effect absent. Resume at the same `k` if retry is declared, otherwise settle as terminal. |
| `:closed`, `:invalid-value`, permanent `:full`, terminal `:refused` | Record terminal failure. |
| `:dao.stream/transport-error` *(output transport without `:clean-failure? true`)* or any other unknown effect | Retain the in-flight marker and reconcile; never auto-retry (`dao.stream.md` lines 604, 622). A retry hint alone gives no evidence of absence. |

At `topology/boot!`, the runtime resolves `:clean-failure?` from each output's
transport declaration in the host transport table (currently `true` only for
`:dao.stream/ringbuffer`, `:dao.stream/memory-log`, and `:dao.stream/ws` per
`dao.stream.md` lines 615–617). A transport absent from the host table, or
present without the `:clean-failure?` key (e.g., `:dao.stream/journal`),
resolves `:clean-failure?` to `false` (never an error and never `true`). The
two `transport-error` rows above are therefore strictly disjoint.

In process-local mode an unknown effect also suspends the producer. A fresh
process cannot reconstruct an outstanding attempt from RAM. Compositions
with external effects must supply domain reconciliation before re-enabling
them or select restartable publication. A recreated memory log receives a
fresh identity. For commerce, `store/open` returns validated recovery datoms
and a manifest. The host groups the recovered datoms by original transaction time and seeds
the fresh local log in ascending time with T1 envelopes, reconstructs the
correlation projection and allocator, and emits the verified bootstrap record.
This reconstructs indexed facts. Consumers requiring the original command
order within a batch or unindexed events need a retained event history. Mount the transactor
after seeding and mint fresh cursors. Replay for hydration is isolated from
live command admission and external effects.

## Close Authority and Faulted Producer Settlement

The composition owns logical close on created streams and closes only its
attachments on external streams. Track each declared writer, including host
sources. An idle source stays active. Exhaustion enters draining until staged
work completes. A terminal failure settles that producer as faulted. An
unresolved attempt remains suspended and keeps the stream open. Healthy
siblings continue until they settle. A source with external writers needs
their explicit settlement before owner close.

The composition supplies an explicit complete-retention `:lifecycle` stream
in its boot bindings, available to all topology readers for the lifetime of
the data they can reopen. Its retention and durability must cover the data
stream's recovery scope. Validate this binding before enabling writers.
The owner records one terminal disposition per logical stream identity after
all producers have settled and further writes are excluded. Use a record
such as the following on the lifecycle stream.

```edn
{:stream-identity "frag-7" :disposition :partial
 :faults [{:producer :view/orders :outcome :dao.stream/invalid-value}]}
```

A stream whose producers finished successfully with complete inputs
records `:disposition :complete`. Require observable
acceptance at the lifecycle stream's declared boundary before closing the
data handle. Transient refusal leaves the owner in `:awaiting-settlement`
and yields. A terminal failure suspends closure. Ambiguous acceptance
requires reconciliation by logical identity. Repeating the same disposition
is idempotent. Conflicting records suspend completion. After a crash between
record and close, recover the disposition and finish the idempotent close
under exclusive ownership. The lifecycle stream is host-owned and outlives
the data streams it describes. Bind it as a separate control stream and
reserve its writer surface for the owner. Its readers fold terminal records
from origin, keeping an independent cursor within their turn budget.
The host owns control-stream teardown after the last data reader releases it.

Each topology reader, including a late reader, determines input completion
solely through the [Port-Completion Rule](#port-completion-rule): pairing a
`:lifecycle` disposition for that exact logical identity with `:dao.stream/end`
from a handle proven to cover the settled logical tail (reattaching from the
preserved opaque cursor whenever an attachment ended early). Missing lifecycle
evidence yields `:awaiting-settlement`; unverified attachment exhaustion
triggers bounded tail verification rather than premature draining. Once
settled-exhausted, a `:partial` disposition applies the port's
`:on-partial-upstream` policy: `:fault-downstream` faults the consumer, while
`:end-with-warning` finishes the affected port, drains healthy ports, and
propagates partiality to output dispositions. A bare transport end conveys
only handle exhaustion. External inputs needing completion evidence must
supply a corresponding lifecycle binding. This protocol preserves arbitrary
domain payloads and works with a capacity-one snapshot stream.

## Algebraic View Merge Laws (`⊕`)

Views compose at the `ikota` component-reference level over a closed set of
deterministic join-semilattice slot types declared on the composer's schema.
Every merge law is **associative**, **commutative**, and **idempotent** under
reordering, repeated delivery, and conflicting deltas.

### Slot Types and Exact Merge Laws

1. **`:lww-slot` (Last-Writer-Wins Register with Tombstone Precedence)**
   - Entry shape:
     `{:t <non-neg-int>, :writer <string>, :op :assert|:retract, :component <portable-ref-or-nil>}`
   - Total order `prefer(a, b)` for two entries targeting the same slot key:
     1. Higher `:t` wins (`(> (:t a) (:t b))`).
     2. On **tied `:t`**: `:retract` (tombstone) beats `:assert`.
     3. On **tied `:t` and equal `:op`**: lexicographically greater `:writer`
        wins.
     4. On **tied `:t`, `:op`, and `:writer`**: greater canonical CBOR bytes
        (`dao.jing.cbor/encoded-compare`) wins.
     This order is strict: entries equal on all four levels are byte-identical
     (the same entry), which makes the merge law idempotent.
   - **Tombstone retention**: Retracted slots remain in state with
     `:op :retract` (omitted by the root `ikota` shell) so a late-arriving
     older `:assert` with smaller `:t` cannot resurrect a deleted slot.

2. **`:event-sum-map` (Convergent Conflict-Preserving Event Counter)**
   - Each `<event-id>` maps to a join-semilattice value:
     - Clean: `{:status :ok :delta <int>}`
     - Conflicting: `{:status :conflict :deltas #{<int> ...}}`
   - **Merge law** for `(a, b)` on the same `<event-id>`:
     - Identical clean deltas (`(= d1 d2)`) → `{:status :ok :delta d1}`
       (idempotent).
     - Distinct deltas (`(not= d1 d2)`) or either side `:conflict` →
       `{:status :conflict :deltas (clojure.set/union (deltas-of a) (deltas-of b))}`.
   - **Projection**:
     - Clean `:ok` events sum into `:qty` (clamped `(max 0 sum)`).
     - Conflicting events contribute `0` to `:qty` and surface deterministically
       under `:conflicts {<event-id> #{d1 d2 ...}}` for UI/diagnostic display.
   - Because set union is associative, commutative, and idempotent, conflicting
     deltas converge to the **exact same state and projection** under every
     arrival order.

3. **`:keyed-collection` (LWW-Element-Map of Entities)**
   - Maps `<entity-id>` to an `:lww-slot` entry (carrying `:sort-key` and
     `:component`), merging pointwise by `<entity-id>`, retaining tombstones,
     and sorting non-retracted entries by `[:sort-key :entity-id]` in the root
     `ikota` shell.

### Worked Merge Examples

#### A. Tied Versions, Tombstone, and Repeated Delivery

Fragments on `:view/fragments`:
- `e1`: `{:slot/promo {:t 10 :writer "promo-a" :op :assert  :component {:component/ref :views/promo-10}}}`
- `e2`: `{:slot/promo {:t 10 :writer "promo-b" :op :retract :component nil}}`
- `e3`: `{:slot/promo {:t 9  :writer "promo-z" :op :assert  :component {:component/ref :views/promo-old}}}`
- `e4`: `{:stock/sourdough {:events {"seed-1" {:status :ok :delta 12}, "ord-1001" {:status :ok :delta -2}}}}`

Both **Order A** `[e1, e2, e3, e4, e4, e1]` and **Order B** `[e4, e3, e2, e1]`
converge to the identical state:
- `:slot/promo` = `{:t 10 :writer "promo-b" :op :retract :component nil}` (not
  rendered; `:retract` beats `:assert` at tied `t = 10`, and `t = 10 > t = 9`
  blocks resurrection by late `e3`).
- `:stock/sourdough` = `{"seed-1" {:status :ok :delta 12}, "ord-1001" {:status :ok :delta -2}}`
  → projected `{:qty 10 :conflicts {}}` (repeated `e4` is idempotent).

#### B. Conflicting Event Deltas vs. Identical Duplicate

Starting from `{"seed-1" {:status :ok :delta 12}}`:
- **Identical duplicate** `["inv-7" -2]` followed by `["inv-7" -2]`:
  `{:status :ok :delta -2}` → projected `{:qty 10 :conflicts {}}`.
- **Conflicting deltas — Order A** (`["inv-7" -2]` then `["inv-7" -5]`):
  `"inv-7"` → `{:status :conflict :deltas #{-5 -2}}` → projected
  `{:qty 12 :conflicts {"inv-7" #{-5 -2}}}`.
- **Conflicting deltas — Order B** (`["inv-7" -5]` then `["inv-7" -2]`):
  `"inv-7"` → `{:status :conflict :deltas #{-5 -2}}` → projected
  `{:qty 12 :conflicts {"inv-7" #{-5 -2}}}`.

Both orders produce the exact same state and projection.

## Commerce topology example (`dao.commerce`)

This is a proposed composition. Seam names and guest source paths specify
implementation targets. The host supplies the lifecycle log, ingress writer
and validated storage bootstrap at boot. The example enables
replication and uses process-local publication throughout. The storage owner
opens one directory store, supplies the bootstrap, and performs materialization,
verification and HEAD promotion through its host binding. Filesystem operations
with unbounded latency require a host driver with explicit request and result
streams. The runner yields between submission and completion. The indexer
emits intake and candidates through its two output ports.

```edn
{:dao.stream.topology/version 1
 :streams
 {;; Bounded ingress & command edges (evicted commands dropped -> client retry with same :tx/correlation-id)
  :http/in                      #dao/stream {:dao.stream/type :dao.stream/ringbuffer
                                             :dao.stream.ringbuffer/capacity 1024
                                             :dao.stream.topology/retention :evicting-command-with-reconcile}
  :shop/events                  #dao/stream {:dao.stream/type :dao.stream/ringbuffer
                                             :dao.stream.ringbuffer/capacity 256
                                             :dao.stream.topology/retention :evicting-command-with-reconcile}
  :shop/effects                 #dao/stream {:dao.stream/type :dao.stream/ringbuffer
                                             :dao.stream.ringbuffer/capacity 256
                                             :dao.stream.topology/retention :evicting-command-with-reconcile}

  ;; Single authoritative atomic transaction stream (complete retention; T1 {:dao.space/transaction {:t :datoms}})
  :commerce/tx-log              #dao/stream {:dao.stream/type :dao.stream/memory-log}

  ;; Complete-retention receipt log (process lifetime; durable state reconciled via HEAD on restart)
  :shop/retries                 #dao/stream {:dao.stream/type :dao.stream/memory-log}
  :shop/confirms                #dao/stream {:dao.stream/type :dao.stream/memory-log}

  ;; Durable dao.space + dao.jing + verification + per-manifest DHT publication logs (complete retention)
  :jing-intake                  #dao/stream {:dao.stream/type :dao.stream/memory-log}
  :storage/candidates           #dao/stream {:dao.stream/type :dao.stream/memory-log}
  :storage/verified-checkpoints #dao/stream {:dao.stream/type :dao.stream/memory-log}
  :dht/publications             #dao/stream {:dao.stream/type :dao.stream/memory-log}

  ;; Incremental view fragments require complete retention
  :view/fragments               #dao/stream {:dao.stream/type :dao.stream/memory-log}

  ;; Downstream self-contained snapshot / rendered frame streams
  :view/storefront              #dao/stream {:dao.stream/type :dao.stream/ringbuffer
                                             :dao.stream.ringbuffer/capacity 64
                                             :dao.stream.topology/retention :evicting-snapshot}
  :view/html                    #dao/stream {:dao.stream/type :dao.stream/ringbuffer
                                             :dao.stream.ringbuffer/capacity 64
                                             :dao.stream.topology/retention :evicting-snapshot}
  :http/sse                     #dao/stream {:dao.stream/type :dao.stream/ringbuffer
                                             :dao.stream.ringbuffer/capacity 256
                                             :dao.stream.topology/retention :evicting-snapshot}}

 :interpreters
 [;; 1. HTTP ingress -> decode -> auth -> deduplicating atomic transactor
  (-> #dao/stream :http/in
      {:id :edge/decode :gap-policy :reconcile
       :exec {:kind :host :seam :http/decode-request}}
      #dao/stream :shop/events
      {:id :auth/verify :gap-policy :reconcile
       :exec {:kind :host :seam :dao.commerce/verify-oauth}}
      #dao/stream :shop/effects
      {:id :tx/commit :gap-policy :reconcile
       :exec {:kind :host :seam :dao.commerce/transact-atomic}}
      [#dao/stream {:dao.stream/identity :commerce/tx-log :port :tx}
       #dao/stream {:dao.stream/identity :shop/retries   :port :retries}
       #dao/stream {:dao.stream/identity :shop/confirms   :port :rejects}])

  ;; 2a. Accepted witness (extracts :tx/correlation-id + :tx/outcome :committed from :datoms)
  (-> #dao/stream :commerce/tx-log
      {:id :tx/confirm-accepted :gap-policy :halt
       :exec {:kind :yang :compiler :yang.clojure :mode :fold
              :source {:file "src/cljc/dao/commerce/confirm.cljc"}
              :entry dao.commerce.confirm/accepted-witness
              :init {}}}
      #dao/stream :shop/confirms)

  ;; 2b. Durable dao.space + dao.jing + verify-candidate + HEAD commit -> named-tx durable witness
  (-> #dao/stream :commerce/tx-log
      {:id :storage/indexer :gap-policy :halt
       :exec {:kind :host :seam :dao.space/indexer
              :config {:mode :dht}}}
      [#dao/stream {:dao.stream/identity :jing-intake :port :intake}
       #dao/stream {:dao.stream/identity :storage/candidates :port :candidates}])

  (-> [#dao/stream {:dao.stream/identity :jing-intake :port :intake :gap-policy :halt}
       #dao/stream {:dao.stream/identity :storage/candidates :port :candidates :gap-policy :halt}]
      {:id :storage/jing-verify :fan-in-order :declaration-order
       :exec {:kind :host :seam :dao.jing/materialize-verify-and-commit-head
              :config {:store :commerce/store}}}
      #dao/stream :storage/verified-checkpoints)

  (-> [#dao/stream {:dao.stream/identity :storage/verified-checkpoints :port :verified}
       #dao/stream {:dao.stream/identity :shop/retries :port :retry}]
      {:id :tx/confirm-durable :fan-in-order :round-robin :gap-policy :halt
       :exec {:kind :yang :compiler :yang.clojure :mode :fold
              :source {:file "src/cljc/dao/commerce/confirm.cljc"}
              :entry dao.commerce.confirm/durable-witness
              :init {}}}
      #dao/stream :shop/confirms)

  ;; 2c. DHT replication announce -> per-manifest replicated witness (:published and :republished)
  (-> #dao/stream :storage/verified-checkpoints
      {:id :storage/dht-announce :gap-policy :halt
       :exec {:kind :host :seam :dao.space.dht/announce-and-step}}
      #dao/stream :dht/publications)

  (-> [#dao/stream {:dao.stream/identity :storage/verified-checkpoints :port :verified}
       #dao/stream {:dao.stream/identity :dht/publications :port :report}]
      {:id :tx/confirm-replicated :fan-in-order :round-robin :gap-policy :halt
       :exec {:kind :yang :compiler :yang.clojure :mode :fold
              :source {:file "src/cljc/dao/commerce/confirm.cljc"}
              :entry dao.commerce.confirm/replicated-witness
              :init {:manifests {}}}}
      #dao/stream :shop/confirms)

  ;; 3. Parallel polyglot view interpreters -> portable ikota component fragments
  (-> #dao/stream :commerce/tx-log
      {:id :view/catalog :gap-policy :halt
       :exec {:kind :yang :compiler :yang.clojure :mode :fold-project
              :source {:file "src/cljc/dao/commerce/views/catalog.cljc"}
              :entry dao.commerce.views.catalog/fold-tx
              :project dao.commerce.views.catalog/project-fragment
              :init {:products {} :stock {}}}}
      #dao/stream :view/fragments)

  (-> #dao/stream :commerce/tx-log
      {:id :view/orders :gap-policy :halt
       :exec {:kind :yang :compiler :yang.clojure :mode :fold-project
              :source {:file "src/cljc/dao/commerce/views/orders.cljc"}
              :entry dao.commerce.views.orders/fold-tx
              :project dao.commerce.views.orders/project-fragment
              :init {:orders {}}}}
      #dao/stream :view/fragments)

  (-> #dao/stream :commerce/tx-log
      {:id :view/promo :gap-policy :halt
       :exec {:kind :yang :compiler :yang.typescript :mode :fold-project
              :source {:file "src/ts/promo_view.ts"}
              :entry foldPromoTx
              :project projectPromoFragment
              :init {:baskets {}}}}
      #dao/stream :view/fragments)

  ;; 4. Commutative/associative composition -> ikota render -> Datastar SSE
  (-> #dao/stream :view/fragments
      {:id :view/compose :gap-policy :halt
       :exec {:kind :yang :compiler :yang.clojure :mode :fold-project
              :source {:file "src/cljc/dao/commerce/views/compose.cljc"}
              :entry dao.commerce.views.compose/fold-fragment
              :project dao.commerce.views.compose/project-root
              :init {:slots {}}}}
      #dao/stream :view/storefront
      ;; Planned host seam (slice ikota-view-seams; returns :unsupported-host-seam until implemented)
      {:id :edge/ikota-html :gap-policy :adopt
       :exec {:kind :host :seam :stigmergy.ikota/hiccup->html-str
              :config {:component-set :dao.commerce/storefront}}}
      #dao/stream :view/html
      {:id :edge/sse-frame :gap-policy :adopt
       :exec {:kind :yang :compiler :yang.clojure :mode :stateless
              :source {:file "src/cljc/dao/commerce/sse.cljc"}
              :entry dao.commerce.sse/wrap-patch}}
      #dao/stream :http/sse)]}
```

## Operational Walkthroughs

### 1. Restart between outputs and during an append

A restartable router folds one durable input at C0. Publication 42 holds
outputs A and B, candidate state S1 and cursor C1. The last committed
checkpoint is S0/C0. Both destinations retain evidence under their original
identities. Inject process death at each boundary.

| Last durable record | Recovery |
| --- | --- |
| Prepared with prefix 0 | Mark A in flight and attempt A. |
| A in flight | Reconcile A, even if death preceded the call. Keep S0/C0. |
| Prepared with prefix 1 | A's acceptance is durable. Mark B in flight and attempt only B. |
| B in flight, including after a lost reply | Keep S0/C0 and prefix 1. Present advances to prefix 2. Definitive absence permits B with the original ID and value. Unknown waits. |
| Prepared with prefix 2 | Promote S1/C1 and next sequence 43 without sending either value. |
| Promoted | Start the next publication at C1. |

If A is a memory log, boot rejects this restartable binding. If a durable
destination has been replaced, resume suspends on identity mismatch. The
process-local commerce example uses a separate bootstrap from verified HEAD.

### 2. Lost receipt, partial storage publication and restart

1. The transactor accepts command X at time 5 and installs its fingerprint
   and result. The accepted receipt is lost. A same-command retry sends a
   lookup on `:shop/retries`. The receipt fold emits accepted for X at 5.
   There is one mutation and one allocation. A different command reusing X
   receives a conflict response.
2. The indexer stages 33 blobs and candidate M. With a 32-event intake
   quantum, M can reach the owner while the last leaf awaits materialization.
   Keep M in the pending slot, pause before candidate M2, and continue
   intake. Incomplete verification leaves M pending. The previous HEAD
   stands and the durable observer
   has no evidence for X. If the process dies here, the fresh memory log
   is seeded from the previous HEAD. A retry of X absent from that snapshot
   can be admitted again. Only verified transactions drive durable effects.
3. After materializing the leaf, verify M, commit HEAD, and publish its named
   outcomes before admitting M2.
   Inject death immediately after HEAD replacement and before the receipt.
   Recovery opens M, seeds X at 5 in the fresh log and emits M's verified
   outcomes. After hydration a retry returns durable for X at 5 without
   allocating a time or repeating the mutation. A crash after receipt delivery
   gives the same answer.
4. In a separate history the index rejects batch 5 for Y and admits batch 6
   for Z. The verified manifest at max-t 6 proves Z by its receipt datoms.
   Y has no durable witness. A missing receipt in HEAD means durable
   inclusion is unproven. A validation rejection before append is a
   separate case and consumes no time.

### 3. `:logical-t` Fan-In: Strict Watermark Exclusion and Equal-Time Tie Order

Setup: Interpreter `:merger` with `:in [{:port :p0 :stream :s-0} {:port :p1 :stream :s-1}]`
(port indices `0` and `1`), `:fan-in-order :logical-t`, `:mode :fold`.

1. **Case A — Port 0 `:blocked` with watermark `10`, Port 1 ready at `t = 10`**:
   - Because watermark `10` strictly excludes `t <= 10` on port `0`, the
     earliest possible future full sort key on port `0` is `(11, 0)`.
   - Since `(10, 1) < (11, 0)`, port `1`'s head `(10, 1)` is eligible and folds
     immediately. If port `0` later emits a record at `t = 10` (or `t < 10`),
     that history is inadmissible and halts `:merger` with
     `:dao.stream.topology/defect :watermark-violation`.
   - Contrast: if port `0` is `:blocked` with watermark `9` (so `(10, 0)` is
     still possible), `(10, 0) < (10, 1)`, so port `1`'s `(10, 1)` is **not**
     eligible and waits in `:status :waiting-watermark`.
2. **Case B — Both port `0` and port `1` have readable `t = 10` heads**:
   - Port `0` has key `(10, 0)` and port `1` has key `(10, 1)`.
   - Because `(10, 0) < (10, 1)`, `(10, 0)` folds **first**, and `(10, 1)`
     folds **second**.
3. **Schedule invariance**: In every admitted history containing both `(10, 0)`
   and `(10, 1)`, port `0` cannot emit watermark `>= 10` before `(10, 0)`.
   Therefore, whether `(10, 1)` arrives before `(10, 0)` (port `0` blocked with
   watermark `< 10` → port `1` waits) or both arrive together, every admitted
   arrival schedule produces the **exact same tie order `[(10, 0), (10, 1)]`**.

### 4. Identity across interleavings

A fold concatenates one letter from each of two ports. Both orders reach
the same pair of cursors, with results "AB" and "BA". Run R prepares "AB"
as `[R :join 42 :out 0]`. Resume sends that stored value and ID. A rebuild
in run Q preparing "BA" has a distinct ID even at sequence 42. A source
preparing two successive turns allocates sequences 42 and 43. A projection
grouping both letters in one tick prepares one publication. Two ticks can
prepare two publications. Compare quiescent values under the replay laws,
and compare IDs when resuming the same prepared publication.

### 5. Shared output and failed lifecycle publication

The orders producer faults while catalog continues appending to fragments.
After catalog drains, the owner stages a partial disposition for the
fragments identity. Inject transient refusal on the lifecycle append. The
owner yields and the data stream stays open. A reader at the tail observes
blocked. Once the disposition is accepted, close the data stream. Live and
late readers observe end and consult the retained disposition. Both apply
the same partial-input policy. Permanent refusal suspends closure. With a
capacity-one snapshot edge the last snapshot remains readable throughout.

### 6. DHT repair, reader lag and process death

Verified M1 contains X. An initial partial report for M1 produces no
replication receipt. An acknowledgement for M2 arrives before its verified
record, so retain it pending the join. When verified M2 names Y, emit the
M2/Y receipt. An acknowledged repair for M1 then emits M1/X. Duplicate
reports emit no further receipts. A lagging reader can rebuild both joins
from the two complete logs in this process. After process death, HEAD can
establish durability. Replication becomes known again only for a manifest
with a fresh acknowledgement and matching verified outcomes.

### 7. Bounded Staged Appends and Idle Zero-Input Source

1. **Large staged output alongside a ready sibling**: `:producer-a` stages 10
   items with `:max-appends-per-tick 3`; sibling `:producer-b` has 1 ready
   input. On Tick 1, `:producer-a` appends `0..2`, yields with
   `:status :publishing`, `:accepted-prefix 3`, `:more-work? true`; sibling
   `:producer-b` runs on Tick 1; `topology/step!` returns `:busy? true`. Ticks
   2–4 finish `:producer-a` at `:accepted-prefix 10`.
2. **Zero-input source temporarily idle**: `:edge/http-source` polls with no
   requests → `{:status :idle :emit []}`; producer stays `:active` and
   `:http/in` stays open. On shutdown → `{:status :ended :emit []}` → drains
   `:staged` → `:ended` → runtime closes `:http/in`.

### 8. Early-Ended Attachment on `:logical-t` Merge and Clean Owner Exhaustion

Setup: `:logical-t` `:mode :fold` interpreter reading port `0` (`A`, readable
head `t = 10`) and port `1` (`B`, attached ringbuffer handle `h_B`, no
qualifying watermark, cursor `C_B`).

1. **Early attachment close + owner append + settle**: Close `h_B` (freezing
   `h_B` before `t = 5`), append `t = 5` through `B`'s owner handle, then
   record `:lifecycle` `{:stream-identity id_B :disposition :complete}` and
   close `B`'s owner handle.
2. **Case 1 — `:lifecycle` arrives *before* reader observes `h_B` `:end`**:
   Reading `h_B` at `C_B` returns `:dao.stream/end`. Because `h_B` is an
   attachment opened prior to `:lifecycle`, the [Port-Completion Rule](#port-completion-rule)
   withholds `A`'s `t = 10`, keeps `C_B`, and reattaches `h_B'` after
   `:lifecycle` (verifying `identity == id_B`). `next h_B' C_B` returns `t = 5`
   (`C_B -> C_B'`); `(5, 1) < (10, 0)` folds and emits `5`. Next read on `h_B'`
   at `C_B'` returns `:dao.stream/end`, marking `B` settled-exhausted; `A`'s
   `t = 10` now becomes eligible and emits `10` → exact output `[5, 10]`.
3. **Case 2 — `:lifecycle` arrives *after* reader observes `h_B` `:end`**:
   `next h_B C_B` returns `:dao.stream/end` while no `:lifecycle` record exists.
   `B` enters `:awaiting-settlement`, keeps `C_B`, and withholds `A`'s `t = 10`.
   When `:lifecycle` arrives for `id_B`, `B` reattaches `h_B'`, drains `t = 5`,
   then observes `:dao.stream/end` on `h_B'`, emitting the same `[5, 10]` once.
4. **Failed recovery**: If `attach!` fails permanently, returns a mismatched
   identity, or `next h_B' C_B` reports `:dao.stream/gap` on `:logical-t`,
   `B` preserves `C_B`, faults with a structured diagnostic, and **withholds
   `10`** (never emitting `10` out of order).
5. **Ordinary owner exhaustion**: When `B` is read via its owner handle (or via
   a live attachment with no missed suffix), once `:lifecycle` arrives and
   owner/post-settlement verification returns `:dao.stream/end` with no extra
   records, `B` becomes settled-exhausted cleanly and `A`'s `t = 10` emits.

### 9. Failed Read After Committed Work in the Same Turn

Setup: Single-input `:mode :fold` interpreter with `:max-events-per-tick 4`.
In Tick 1, read 1 returns `X`, emits `X`, and commits checkpoint `S_1/C_1`.
Read 2 at `C_1` in the same turn fails (no successor cursor returned).

1. **Retryable failure** (`:dao.stream/refused` or `:dao.stream/transport-error`
   or an unrecognized outcome carrying `:dao.stream/retry? true`): `S_1/C_1`
   is preserved intact, port enters `:read-stalled` with diagnostic naming port,
   stream, outcome, and `C_1`, and the interpreter yields. On Tick 2, `next`
   at `C_1` succeeds with `Y` → emits `Y` once, yielding output `[X, Y]`.
2. **Terminal cursor or policy failure** (`:dao.stream/invalid-cursor`,
   `:dao.stream/cursor-mismatch`, or `:dao.stream/refused` / unrecognized
   outcome without `:dao.stream/retry? true`): `S_1/C_1` is preserved intact
   (never rolled back), the interpreter records a structured diagnostic naming
   the port, stream, outcome, and `C_1`, never auto-retries, and settles as
   `:faulted`.

## Disposition of Open Decisions

- **OD-1 (Per-Session Stream Templates / `dao.star` Integration) — Deferred to
  v2 with explicit v1 scope**: In Topology v1, all declared `:streams` are
  node-level streams. `dao.star` integrates as a host-composed interpreter
  whose node-level boundary streams (`:http/in`, `:http/sse`, `:commerce/tx-log`)
  are declared in the topology while per-session `vm-in`/`vm-out` streams stay
  inside `dao.star.driver`.
- **OD-2 (Multi-Stream Fan-In Ordering) — Resolved**: Interpreters declare
  `:fan-in-order` (`:single` forced for `<= 1` inputs; `:round-robin`,
  `:declaration-order`, or `:logical-t` for `> 1` inputs, with strict
  inclusive watermark exclusion, full sort-key eligibility `(t, port-index)`,
  and `:watermark-violation` fault handling).
- **OD-3 (Algebraic Lattice Declaration) — Resolved**: View composition uses a
  closed set of built-in join-semilattice slot laws (`:lww-slot`,
  `:event-sum-map` with conflict-preserving set union, and `:keyed-collection`).
- **OD-4 (DHT Replication Witness Scope) — Retained in v1**: `:witness/replicated`
  is scoped to one process lifetime. Join verified outcomes to reports on
  `:dht/publications` by manifest, accepting `:result :acknowledged` from both `:published`
  and `:republished`.

## Runtime Conformance Tests (Implementation Checklist)

1. **Deterministic Normalization, Per-Port Policy & Alias Canonicalization**:
   - Surface → Normalized IR golden test passes `validate-ir` directly,
     verifying per-port `:gap-policy` on mixed-retention fan-in (`:tx` `:halt`
     + `:remote` `:reconcile`), stable IDs, default bounds, and EDN round-trip
     compared structurally with `=` after `edn/read-string` (never as printed
     text, since `:aliases #{...}` set print order varies across hosts); also
     reject an explicit `:mode :create` envelope carrying `:dao.stream/identity`.
   - Transport-independent `:dao.stream/identity` canonicalization exposes
     alias-hidden cycles (`:cycle-detected`), rejects `:cross-transport-alias`,
     and rejects `:alias-conflict`.
   - Check that explicit raw and omitted wire normalize identically, identified
     survives lowering, and mixed formats on aliases fail. Exercise per-port
     policy precedence. Reject nil and unknown values for wire, replay,
     close and partial-input policies. Reject the ringbuffer alias cycle
     before invoking a host resolver.
   - Rejects consecutive interpreters, consecutive streams, 0-in/0-out
     interpreters, undeclared stream refs, and `:gap-policy :halt` on any
     evicting port.
2. **Host Resolution & Portability**:
   - Valid `dao.stream.ws/descriptor?` passes host resolution; malformed WS
     descriptor (missing `:ws/host`/`:ws/port`/`:ws/path` or non-canonical path)
     is rejected.
   - Missing transport, seam, or compiler returns `:unsupported-host-seam`
     without leaking handles.
   - Portable component references (`:component/ref`, `:component/address`)
     survive CBOR/EDN stream encoding and resolve only at the `ikota` seam.
3. **Restartable publication**. Inject death before and after each durable
   transition in walkthrough 1, including prefix 1 with no item in flight,
   terminal failure, and a zero-output promotion. Assert the exact calls,
   IDs, cursors and candidate state. Include delayed remote delivery, failed
   intent flush, absent evidence and destination replacement. Reject a mixed
   volatile/durable restartable fan-out. Exercise transient full in process.
   Drop a persistence result after durable replacement, recreate the local
   control streams, and recover the revision by read-back. Repeat with durable
   result streams carrying an obsolete reply. Drop a remote receipt and query
   the original attempt. Check stale epochs, revision conflicts and unknown
   results. Verify that missing control bindings fail before any send.
   Exercise `transport-error` at item `k` on a restartable output whose
   transport does not declare `:clean-failure? true` (including
   `:dao.stream/journal` omitted or lacking the key: assert marker retained,
   reconciliation required, no second append) and the twin case on a
   `:clean-failure? true` transport (resumes at `k` once).
4. **Wire identity**. Round-trip raw maps and scalars intact. Decode identified
   envelopes only on declared ports. Use opaque cursors. Exercise walkthrough
   4 and a restart with a pending source publication. Assert stable stored
   IDs on retry and distinct IDs on independent rebuild.
5. **Commerce and replication**. Exercise walkthroughs 2 and 6. Assert the
   mutation count, allocated time, receipt stream and manifest evidence
   before publication, after failed verification, after HEAD commit and
   after restart. Inject owner loss between append and table installation.
   Check both join arrival orders, repeated reports, multiple manifests and
   an acknowledgement retired before restart.
   Hold M pending across the intake quantum with M2 queued, then release
   the missing leaf. Check bounded pending state, intake progress and HEAD
   order. End intake with a missing leaf and check terminal failure. Count
   one direct append on the seam-owned port, reject duplicate runner staging,
   and check producer settlement before logical close. Check both receipt
   observers declare round-robin.

6. **`:logical-t` Strict Watermarks, Equal-Time Tie Order & Violation Handling**:
   - Port `0` `:blocked` with watermark `10` + Port `1` ready at `t = 10`
     admits `(10, 1)`; Port `0` `:blocked` with watermark `9` + Port `1` ready
     at `t = 10` waits in `:waiting-watermark`.
   - Both Port `0` and Port `1` readable at `t = 10` folds `[(10, 0), (10, 1)]`,
     matching every admitted arrival schedule.
   - Late record `t <= w` on a port triggers `:watermark-violation` fault
     (never silently reordered).
   - Reject `:logical-t` + `:replay-policy :restartable` over a
     `:dao.stream/memory-log` input at `topology/boot!`, and permit it over
     `:dao.stream/journal` inputs with persisted per-port `{:watermark :last-t}`.
7. **Bounded Turns, Zero-Input Sources & Lifecycle Evidence**:
   - Large `:staged` output respects `:max-appends-per-tick` and yields fairly
     to ready siblings; `:round-robin` prevents port starvation.
   - Zero-input source returning `:idle` keeps `:out` open; `:ended` drains
     and closes.
   - Exercise walkthrough 5 with transient, terminal and ambiguous lifecycle
     writes, including a crash after disposition publication. Verify that
     sibling writers can finish and that live and late readers agree.
   - Verify a first read on a created-but-empty `:evicting-snapshot` stream
     with `:gap-policy :adopt` returns `:dao.stream/blocked` (not `:gap`) and
     adopts the first arriving snapshot.

8. **Algebraic View Laws & Conflicting Event Deltas (Property Tests)**:
   - Associativity, commutativity, and idempotence across `:lww-slot` (tied
     `:t`, tombstone precedence, late older assert blocked), `:event-sum-map`
     (identical duplicate idempotent; conflicting deltas for same `<event-id>`
     converge to identical `{:status :conflict :deltas #{...}}` and projection
     in both arrival orders), and `:keyed-collection`.
9. **Port-Completion Verification & Failed Reads After Committed Work**:
   - Exercise Walkthrough 8: `A` ready at `t = 10`, `B` attachment closed early,
     `t = 5` appended via `B`'s owner, then `B` settled; verify both `:lifecycle`
     before and after attachment `:end` withhold `10` until post-settlement
     reattach drains `5` and emit `[5, 10]` once; verify failed reattach,
     identity mismatch, and `:logical-t` gap preserve `C_B` and withhold `10`;
     verify ordinary owner exhaustion finishes cleanly.
   - Exercise stalled owner close after `:lifecycle` disposition: verify port
     exits `:reattaching` at `:max-reattach-attempts` (or `:lifecycle` close)
     into `:faulted` with `{:stage :reattach :reason :settlement-unreachable ...}`
     while preserving `C` and withholding exhaustion.
   - Exercise Walkthrough 9: commit `X` and `S_1/C_1`, then fail the next read
     in the same turn across `:refused` (with/without `:dao.stream/retry? true`),
     `:transport-error`, `:invalid-cursor`, `:cursor-mismatch`, and an
     unrecognized outcome (with/without `:dao.stream/retry? true`); verify
     retryable failures yield and emit `[X, Y]` once, terminal failures
     preserve `S_1/C_1` and report port/outcome, and sibling scheduling obeys
     the `:logical-t` vs. non-`:logical-t` rules.
