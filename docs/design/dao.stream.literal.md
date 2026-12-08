# `#dao/stream` Tagged Literal Design (`dao.stream.literal`)

Status: agreed design target (v1). This document specifies the `#dao/stream` EDN
tagged literal (`src/cljc/dao/stream/literal.cljc`), its canonical plain-data
representation, validation rules, envelope-partitioning helpers, and
cross-platform reader contract.

## Purpose

This specification derives from the foundational axioms of
[`datom.world.md`](./datom.world.md), the passive stream substrate of
[`dao.stream.md`](./dao.stream.md), and the single-boundary doctrine of
[`datom.world.abi.md`](./datom.world.abi.md).

`dao.stream` defines creation specifications, portable descriptors, anchors,
and transport envelopes, while higher-level compositions (such as
[`dao.stream.flow.md`](./dao.stream.flow.md)), host configuration files,
CLI tooling, wire metadata, and tests need a uniform syntactic form to denote a
stream creation specification, portable descriptor, or named stream reference in
plain EDN documents. Specifying `#dao/stream` independently in
`dao.stream.literal`:

1. **Decouples EDN syntax from topology runtime semantics** — any EDN document
   or host tool can read, validate, inspect, classify, and format `#dao/stream`
   values without depending on `dao.stream.flow` or instantiating streams.
2. **Avoids mandatory process-global reader mutation** — hosts read `#dao/stream`
   with the per-host reader installation below rather than relying on global
   `data_readers.cljc` side effects.
3. **Preserves `dao.stream`'s open-map envelope contract** — extension keys
   can ride alongside transport envelopes in qualified namespaces and be cleanly
   partitioned out before reaching transport constructors or envelope validators.

## Invariants

- **Pure inert data.** Reading or constructing a `#dao/stream` literal never
  creates handles, attaches to transports, opens files or sockets, mutates
  registries, or embeds host closures/objects.
- **Structural disjointness.** Every `#dao/stream` literal wraps its payload in
  `{:dao.stream.literal/value <payload>}` so stream literals (including keyword
  shorthands such as `#dao/stream :app/events`) remain structurally disjoint
  from plain maps, keywords-as-functions (`IFn`), and surrounding DSL nodes.
- **Open-map compliance & namespace hygiene.** Map payloads may carry only
  **qualified keywords** (unqualified keys are rejected at read/construction
  time). Core stream keys belong in `:dao.stream/*`, transport keys belong in
  the transport's own namespace (e.g., `:dao.stream.ringbuffer/*`), and
  enclosing consumers (such as `dao.stream.flow`) attach extension keys
  strictly under their own qualified namespaces.
- **Explicit per-host reading.** Surface EDN documents are read across CLJ, CLJS,
  CLJD, and Jolt by passing `dao.stream.literal/readers` explicitly to
  `clojure.edn/read-string`, `cljs.reader/read-string`, or a scoped
  `*data-readers*` binding on CLJD (detailed below).
- **Round-trip fidelity.** Every valid `#dao/stream` literal satisfies
  `(= lit (-> lit pr-literal (edn/read-string {:readers literal/readers})))`
  using the corresponding per-host read operation, subject to the reader caveats
  below. Inert payload values must round-trip through canonical dao.jing CBOR
  and EDN. Characters, instants and UUIDs are outside this domain.
- **Numeric domain.** Portable numbers are EDN integers within the host-safe
  range and finite IEEE-754 doubles that retain their representation through
  the reader and codec. Host-specific EDN numbers such as BigInt (`N`),
  BigDecimal (`M`), and Ratio (`a/b`) are supported where the host EDN reader
  and `dao.jing.cbor` preserve them. Non-finite IEEE floats (`##NaN`,
  `##Inf`, and `##-Inf`) are outside the inert domain and rejected with
  `:non-inert` on every host.

## Syntax and Payload Forms

Every valid `#dao/stream <payload>` tag reads into the canonical single-key map:

```edn
{:dao.stream.literal/value <payload>}
```

### Valid `<payload>` Forms

1. **Named reference shorthand (keyword)** — a qualified keyword identifying a stream
   declared or bound in an enclosing context (e.g., `:streams` in a topology
   document or a local config map):

   ```edn
   #dao/stream :app/events
   ```

2. **Creation specification (map)** — carries `:dao.stream/type` and **no**
   `:dao.stream/identity`, plus any transport-owned keys, intended for
   `dao.stream/host-dispatch-create!`:

   ```edn
   #dao/stream {:dao.stream/type :dao.stream/memory-log}

   #dao/stream {:dao.stream/type                :dao.stream/ringbuffer
                :dao.stream.ringbuffer/capacity 256}
   ```

3. **Portable descriptor (map)** — carries `:dao.stream/type` and
   `:dao.stream/identity`, plus transport-owned reachability keys, intended for
   `dao.stream/host-dispatch-attach!`. Handle surfaces match port/consumer
   capabilities (for example, `:dao.stream/ws` in `src/cljc/dao/stream/ws.cljc`
   produces a `WsHandle` with writer and closable surfaces only—no
   `IDaoStreamReader`—so it is valid only on writer/`out` roles, whereas
   `:dao.stream/remote` in `src/cljc/dao/stream/remote.cljc` provides a
   reflection handle implementing both `IDaoStreamReader` and `IDaoStreamWriter`):

   ```edn
   #dao/stream {:dao.stream/type     :dao.stream/ws
                :dao.stream/identity "ws://peer.datom.world:8443/orders-out"
                :ws/host             "peer.datom.world"
                :ws/port             8443
                :ws/path             "/orders-out"}

   #dao/stream {:dao.stream/type           :dao.stream/remote
                :dao.stream/identity       "urn:dao:stream:peer-orders"
                :dao.stream/channel {:dao.stream/type     :dao.stream/ws
                                            :dao.stream/identity "ws://peer.datom.world:8443/ch"
                                            :ws/host             "peer.datom.world"
                                            :ws/port             8443
                                            :ws/path             "/ch"}}
   ```

4. **Extension / parameterized map** — any qualified-key map carrying
   consumer-owned extension keys alongside (or in place of) core stream keys.
   For example, a consumer may annotate a host-opened durable stream or a named
   stream reference with its own qualified keys (such as `:dao.stream.flow/*`)
   and cursor anchors:

   ```edn
   #dao/stream {:dao.stream/type               :dao.stream/journal
                :dao.stream.flow/mode      :open
                :dao.stream.journal/backend-id :app/audit-log}

   #dao/stream {:dao.stream.flow/ref                 :app/events
                :dao.stream/anchor                       :dao.stream/newest
                :dao.stream.flow/port                :in
                :dao.stream.flow/gap-policy          :halt
                :dao.stream.flow/on-partial-upstream :fault-downstream}
   ```

   Extension semantics (such as `:mode :open`, `:ref`, or `:gap-policy`) belong
   strictly to the enclosing consumer spec (for instance
   [`dao.stream.flow.md`](./dao.stream.flow.md)), never to
   `dao.stream.literal`.

### Rejected Payloads

`read-literal` and `stream-literal` validate payload shape eagerly and reject:

- `nil`, booleans, numbers, strings, characters, symbols, vectors, lists, and
  sets;
- maps containing any non-keyword key or **unqualified** keyword key (e.g.,
  `:type` instead of `:dao.stream/type`, or `:capacity` instead of
  `:dao.stream.ringbuffer/capacity`);
- non-inert host objects, functions/closures, or references inside the payload
  map (including nested maps).

Reject unqualified shorthand references and recursively reject any collection with non-nil metadata before copying its contents. Report the offending path (map keys or sequence indices from the payload root). Causes are `:unqualified-reference`, `:invalid-key`, `:metadata`, `:non-inert`, or the shape error below.

Any rejected payload throws `ex-info` deterministically with data:

```edn
{:dao.stream.literal/error :invalid-payload
 :dao.stream.literal/cause :expected-keyword-or-qualified-map
 :dao.stream.literal/path []}
```

## Why Explicit `#dao/stream` Everywhere

- **Structural disjointness in memory and on wire.** Wrapping every `#dao/stream`
  payload—including keyword shorthands `#dao/stream :app/a`—as
  `{:dao.stream.literal/value <payload>}` keeps stream nodes unambiguously
  distinct from sibling DSL maps (such as stage option maps or host
  config maps) and avoids colliding with keywords-as-functions (`IFn`).
- **Unambiguous fan-in vs. parameterized references.** In sequences such as
  `[#dao/stream :app/a #dao/stream :app/b]`, each element is an independent stream
  literal, never colliding with a single parameterized reference map
  `#dao/stream {:dao.stream.flow/ref :app/a :dao.stream/anchor :dao.stream/newest}`.
- **Clean `dao.stream` envelope isolation.** Because extension keys live on
  qualified maps inside the literal wrapper, `partition-keys` cleanly separates
  consumer keys (`:stripped`) from the core transport `:envelope` before
  calling `dao.stream/valid-creation-spec?`, `dao.stream/valid-descriptor?`, or
  transport constructors (such as `memory-log/create!`, which rejects unknown
  own-namespace and unqualified keys).
- **Explicit per-host EDN reading (CLJ, CLJS, CLJD, Jolt).** Callers parse
  documents via:
  - `(clojure.edn/read-string {:readers dao.stream.literal/readers} text)` on CLJ and Jolt,
  - `(cljs.reader/read-string {:readers dao.stream.literal/readers} text)` on CLJS,
  - `(binding [*data-readers* (merge *data-readers* literal/readers)] (clojure.edn/read-string text))` on CLJD (one-argument reader, binding scoped to this synchronous read).
  The pinned `sonwh98/clojuredart` fork (`7d00ee2a`) throws EOF in
  `cljd.reader/do-read-ctor` when a tagged bare token ends the input.
  `"#dao/stream :app/events"` therefore requires a surrounding form
  (`"[#dao/stream :app/events]"`) or trailing whitespace
  (`"#dao/stream :app/events "`) until upstream EOF handling is fixed.
  A delimited map payload such as `"#dao/stream {}"` reads directly.
  The formatter emits the keyword shorthand without trailing whitespace.
  Additionally, pinned CLJD's `#inst` reader throws `FormatException` on
  timestamps without fractional seconds (use e.g. `2020-01-01T00:00:00.000Z`).

  Pinned Jolt (`jolt-toolchain.edn`, commit `45fe5194`, nearest release `v0.8.23`) attaches `{:line … :column …}` metadata to non-empty EDN
  lists read by `clojure.edn/read-string`. Strict metadata validation rejects
  these lists. Use vectors in portable `#dao/stream` EDN documents.
  Metadata-free programmatic lists can still be constructed and formatted.

  When embedding documents directly inside `.cljc` source, quote forms or call
  `dao.stream.literal/stream-literal` so surrounding S-expressions (e.g.,
  `(-> ...)`) are preserved as inert EDN data rather than macroexpanded.

The tag callback and payload accessor are private. The six public operations include a separate reader table so hosts can compose tags without exposing the callback. Formatting recursively orders map keys and set elements by canonical CBOR encoded order.

## API (`dao.stream.literal`)

| Symbol | Contract |
| --- | --- |
| `read-literal [payload]` (private) | EDN tag reader function for `dao/stream`. Validates `payload` (keyword or deeply qualified-keyword-only EDN map) and returns `{:dao.stream.literal/value payload}`, throwing `ex-info` (`:dao.stream.literal/error :invalid-payload`) on failure. |
| `readers` | Reader map `{'dao/stream read-literal}` suitable for passing directly to `:readers`. |
| `stream-literal [payload]` | Programmatic constructor with identical validation to `read-literal`. |
| `stream-literal? [x]` | Pure predicate returning `true` iff `x` is a map whose sole key is `:dao.stream.literal/value` and whose value is a valid payload. |
| `payload [lit]` (private) | Validates `lit` satisfies `stream-literal?` and returns `(:dao.stream.literal/value lit)`. |
| `classify [lit]` | Pure classifier returning `:keyword-ref` (keyword payload), `:creation-spec` (map with `:dao.stream/type` and no `:dao.stream/identity`), `:descriptor` (map with `:dao.stream/type` and `:dao.stream/identity`), or `:extension-map` (map without `:dao.stream/type`). |
| `partition-keys [m {:keys [strip-namespaces strip-keys]}]` | Pure helper over a map payload `m` returning `{:envelope clean-map :stripped stripped-map}`. Every top-level entry whose key namespace is in `strip-namespaces` or whose key is in `strip-keys` moves to `:stripped`; remaining keys stay in `:envelope`. |
| `pr-literal [lit]` | Pure formatter returning a deterministic `"#dao/stream ..."` EDN string for any valid `stream-literal?` without mutating global `print-method` or `print-dup`. |

## Cross-Platform Portability (CLJ, CLJS, CLJD, Jolt)

`src/cljc/dao/stream/literal.cljc` is 100% pure portable Clojure (`.cljc` with
no host-specific IO or concurrency primitives), running directly on Jolt with
no `src/jolt/` override required (if any host arm is ever added, reader
conditionals follow `:cljd` → `:jolt` → `:clj`/`:default` order per
`src/jolt/README.md`):

| Concern | CLJ | CLJS | CLJD | Jolt | Notes |
| --- | --- | --- | --- | --- | --- |
| EDN reading via `:readers` | Yes | Yes | Scoped binding and delimited shorthand | Yes | Pass `literal/readers` to `clojure.edn/read-string` (`cljs.reader` on CLJS); no global mutation required |
| Optional `data_readers.cljc` | Optional | Optional | Optional | Optional | Convenience for REPL experiments only; never required by runtime specs |
| `classify` & `partition-keys` | Yes | Yes | Yes | Yes | Pure persistent map inspection |
| `pr-literal` round-trip | Yes | Yes | Wrap keyword shorthand in a vector and take its first element | Pinned Jolt rejects non-empty EDN lists | Canonical string emission and host reader equality with the caveats above |

## Runtime Conformance Tests (Implementation Checklist)

1. **Reader & Constructor Validation**:
   - `#dao/stream :app/foo` and qualified maps read via the host-specific reader
     into `{:dao.stream.literal/value ...}`
     identically across CLJ, CLJS, CLJD, and Jolt. On pinned CLJD, read
     keyword shorthand within a vector and take its first element.
   - `read-literal` and `stream-literal` reject `nil`, primitives, collections,
     maps with unqualified keys (top-level or nested), unqualified keyword references, collections with non-nil metadata, and non-inert objects
     with `{:dao.stream.literal/error :invalid-payload}`.
   - `stream-literal?` rejects maps with extra sibling keys alongside
     `:dao.stream.literal/value` and rejects invalid wrapped payloads.
2. **Classification (`classify`)**:
   - Keyword payload -> `:keyword-ref`.
   - Map with `:dao.stream/type` and no `:dao.stream/identity` -> `:creation-spec`.
   - Map with `:dao.stream/type` and `:dao.stream/identity` -> `:descriptor`.
   - Qualified map lacking `:dao.stream/type` (e.g., `:dao.stream.flow/ref`) -> `:extension-map`.
3. **Envelope Partitioning (`partition-keys`)**:
   - Splitting with `{:strip-namespaces #{"dao.stream.flow"} :strip-keys #{:dao.stream/anchor}}`
     removes every flow key and `:dao.stream/anchor` from `:envelope` while
     preserving all other `:dao.stream/*` and transport-namespace keys intact for
     `dao.stream/valid-creation-spec?` and `dao.stream/valid-descriptor?`.
4. **Formatting Round-Trip (`pr-literal`)**:
   - Every valid keyword, creation spec, descriptor, and extension map satisfies
     `(= lit (host-specific-read (literal/pr-literal lit)))` using the CLJ/Jolt readers map, CLJS readers map, or scoped CLJD `*data-readers*` binding above.
   - On pinned CLJD, surround formatted keyword shorthand with a vector and
     compare its first element. On pinned Jolt, verify that a programmatic
     non-empty list formats as EDN and that reading it fails with `:metadata`.
