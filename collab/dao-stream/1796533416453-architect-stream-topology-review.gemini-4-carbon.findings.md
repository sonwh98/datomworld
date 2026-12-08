Created-GMT: 2026-12-06 05:03:36 GMT
Created-Local: 2026-12-06 12:03:36 +07
Coding-Agent: interactive
Session-ID: c1e109cd-8b88-4f50-aa8d-61328ad4e75e
# Task: Joint Architecture and DaoStream Protocol Review of dao.stream.topology.md
Role: Lead System Architect & DaoStream and Distributed Protocol Engineer
Implementers:
- Model: gemini-4-carbon | Assigned: 2026-12-06 10:21:42 +07 | Status: active | Rationale: User-requested joint Lead System Architect and DaoStream & Distributed Protocol Engineer review of docs/design/dao.stream.topology.md

Completed-GMT: 2026-12-06 03:25:00 GMT
Completed-Local: 2026-12-06 10:25:00 +07

# Joint Architecture & DaoStream Protocol Review: `docs/design/dao.stream.topology.md`

**Verdict**: **Request Changes** — Strong alignment on stream primacy, inert IR lowering, transport-independent `:dao.stream/identity` canonicalization, and handle-relative port-completion verification, gated by **6 `P1` contract/architectural contradictions** and **6 `P2` protocol/portability gaps** against existing implementations and governing contracts.

---

## 1. `P1` Findings — Architectural & Contract Contradictions

### `P1-1` | `:dao.stream/journal` lacks `create!`, `attach!`, `close!`, and `:dao.stream/end`, contradicting Topology creation/attachment, Close Authority, Port-Completion, and in-process poison recovery
- **Location**: `docs/design/dao.stream.topology.md:203`, `668-698`, `802-810`, `1065-1073`, `1616-1620`, `1646-1648`
- **Role / Evidence**: *Stream Engineer & Architect* — Verified against `docs/design/dao.stream.journal.md:50-58`, `114-140`, and `src/cljc/dao/stream/journal.cljc:25-30`, `202-262`:
  1. **No `create!` or `attach!`**: `journal/open!` is a host act over a backend that mints a UUID in frame `0` when empty and replays that UUID when non-empty; there is no `attach!`. Yet the topology IR forces every stream into `:mode :create` (rejecting `:dao.stream/identity`) or `:mode :attach` (requiring `:dao.stream/identity` up front in the document, before first boot has minted frame `0`).
  2. **No `IDaoStreamClosable` and `:dao.stream/end` is excluded**: `JournalHandle` intentionally implements no `close!` surface and excludes `:dao.stream/end`. Consequently, a journal input port can **never** satisfy Clause 2 of the Port-Completion Rule (`:dao.stream/end` observed), and Close Authority (`docs/design/dao.stream.topology.md:1113`) cannot call `stream/close!` on a journal handle without violating `docs/design/dao.stream.md:418-423` (*Surfaces*).
  3. **Poisoned handle on `transport-error`**: In `src/cljc/dao/stream/journal.cljc:128-129` and `219-229` (`:after-frame-before-visible`), a `transport-error` on `append!` leaves the frame persisted in the backend, **absent** from the live `vlog`, and sets `:poisoned? true` permanently on that `JournalHandle`. In-process reconciliation (`docs/design/dao.stream.topology.md:1065`, `1616-1619`) cannot observe whether the frame persisted or clear the poison without closing the backend and **reopening** `journal/open!`.
- **Recommended Correction**:
  - Introduce an explicit host-opened durable binding mode (or host-supplied pre-opened/reopenable stream binding in `boot!`) rather than forcing `:dao.stream/journal` through `:create`/`:attach`.
  - Amend Port-Completion and Close Authority for non-closable unending logs (`(not (stream/closable? h))`): either exempt non-closable streams from logical close (treating them as unbounded live logs that never exhaust) or define completion over `:lifecycle` disposition's recorded terminal tail cursor/watermark rather than `stream/close!` + `:dao.stream/end`.
  - Specify that reconciling an uncertain `transport-error` on a `:dao.stream/journal` output requires **backend reopen** (`journal/open!`) before querying the tail or attempting further writes.

### `P1-2` | Suspending `yin.vm` on `:yin/budget` mid-fold leaves cursor state, `:fold-project` boundaries, and `:restartable` checkpoints undefined
- **Location**: `docs/design/dao.stream.topology.md:490-501`, `605-609`, `1029-1046`
- **Role / Evidence**: *Architect & Stream Engineer* — Verified against `src/cljc/yin/vm.cljc:43-75` and `src/cljc/dao/stream/observe.cljc:23-27`:
  1. `IVM` currently exposes `(step [vm])` and `(run [vm])` with no built-in `:yin/budget` argument; the topology runner must step `yin.vm/step` under a loop counter.
  2. If `entry(state, event)` or `project(state)` exceeds `50000` VM steps in one tick and suspends mid-computation as a live `yin.vm` continuation, the Publication State Machine (`docs/design/dao.stream.topology.md:1039-1046`) has **no `:computing` state**:
     - If the input cursor `C` has not advanced and `event` is not frozen in scheduler state, an evicting input (`:evicting-snapshot` / `:evicting-command-with-reconcile`) can evict `C` between Tick 1 and Tick 2 while `event` is already half-folded.
     - If `C` advanced before `entry`/`project` finished staging outputs, crash recovery loses `event`, violating `observe/step`'s effect-before-commit law.
     - In `:mode :fold-project`, if two events fold on Tick 1 and `project(state)` suspends across Tick 1 -> Tick 2, draining new events on Tick 2 before `project` finishes violates the per-tick projection contract.
     - An infinite loop in guest code yields cleanly every `50000` steps forever without ever faulting unless a total per-invocation step ceiling exists alongside the per-tick slice budget.
- **Recommended Correction**:
  - Add an explicit in-memory `:computing` interpreter phase holding the latched input batch `(C_before, C_after, event)` and live `yin.vm` state; prohibit reading new inputs while `:computing` or `:publishing`.
  - Keep durable `:restartable` checkpoints purely at quiescent/prepared boundaries (so a process crash during `:computing` simply replays from `C_before` on durable complete/journal inputs, without persisting mid-turn VM continuations unless UCF serialization is explicitly invoked).
  - Separate `:max-vm-steps-per-tick` (fairness slice) from `:max-vm-steps-per-call` (runaway guest fault guard -> `:faulted`).

### `P1-3` | Host-file `:exec {:source {:file ...}}` in Normalized IR violates Axiom 3 (Code as Datoms / Unitarity) and breaks Browser CLJS & CLJD portability
- **Location**: `docs/design/dao.stream.topology.md:296-314`, `370-398`, `455-456`, `473`, `1030`, `1355-1362`
- **Role / Evidence**: *Architect* — Verified against `docs/design/datom.world.md:21-32` (*Axiom 3: Code and State are Datoms* and *Unitarity*) and `src/cljc/yang/io.cljc:6-31`:
  1. `yang.io` only supports JVM `java.io` and Node `"fs"`; Browser CLJS and CLJD have no source filesystem to slurp `"src/cljc/..."` or `"src/ts/promo_view.ts"`, contradicting the `CLJ: Yes | CLJS: Yes | CLJD: Yes` claim at `docs/design/dao.stream.topology.md:473`.
  2. A mutable relative file path `{:file "..."}` is neither content-addressed nor self-verifying: `:restartable` recovery requires verifying *"execution and code identity"* (`docs/design/dao.stream.topology.md:1030`, `1047`), which a file path cannot guarantee if the file changed on disk between runs.
  3. View components at `docs/design/dao.stream.topology.md:528-530` already use content-addressed `dao.jing` Universal AST references (`:component/address :segment/blake3-...`), whereas `:exec` only specifies `{:file "..."}`.
- **Recommended Correction**:
  - Make **content-addressed Universal AST** (`:ast-address :segment/blake3-...` resolved via `dao.jing` / `dao.space`, or inline AST datoms) the primary portable `:exec` source across CLJ/CLJS/CLJD, using that content address as the durable `:code-identity` in `:restartable` checkpoints.
  - Classify `:source {:file "..."}` explicitly as a **host-local loader/compiler seam** (unsupported on Browser CLJS and fileless hosts, returning `:unsupported-host-seam` or lowered ahead-of-time into `:ast-address` during build/packaging).

### `P1-4` | `:mode :create` streams with external host writers (`:http/in`, `:commerce/tx-log` in Surface Example) have zero declared topology writers and will be immediately closed by Close Authority
- **Location**: `docs/design/dao.stream.topology.md:281-290`, `326-340`, `1090-1114`, `1223-1238`
- **Role / Evidence**: *Stream Engineer & Architect* — Verified against `src/cljc/dao/stream/http.cljc:26-37`:
  1. In both the Surface Example (`:commerce/tx-log`, `:remote/orders`) and `dao.commerce` (`:http/in`), those streams carry no `:dao.stream/identity`, lowering to `:mode :create` (topology-owned logical close) with **zero producers in `:interpreters`**.
  2. Under Close Authority (`docs/design/dao.stream.topology.md:1090-1114`), *"The owner records one terminal disposition per logical stream identity after all producers have settled... before closing the data handle."* With zero registered producers in the producer table, a `:mode :create` stream settles immediately on Tick 1 and closes before any external writer appends.
  3. Furthermore, `dao.stream.http/make-boundary` (`src/cljc/dao/stream/http.cljc:26-37`) enforces `:lifetime :outlives-boundary` on `:ingress`. While `docs/design/dao.stream.topology.md:1095-1096` mentions *"A source with external writers needs their explicit settlement before owner close"*, neither the IR nor `topology/boot!` declares external writer tokens or a settlement mechanism for `:mode :create` streams.
- **Recommended Correction**:
  - Either require externally written ingress streams (`:http/in`, `:remote/orders`) to be host-created outside the topology and wired via `:mode :attach` (so the host owns their close after the HTTP boundary stops, matching `:outlives-boundary`), **or** add an explicit `:external-writers #{...}` declaration on `:streams` / `boot!` with an explicit stream-based settlement signal so zero-producer `:mode :create` streams without `:external-writers` are rejected at `validate-ir` as dead/unwritten streams.

### `P1-5` | `dao.commerce` storage/DHT split (`:storage/jing-verify` + `:storage/dht-announce`) and `:tx/commit` violate `dao.space.dht`, `dao.space.transactor`, and Topology cursor/backdoor rules
- **Location**: `docs/design/dao.stream.topology.md:830-924`, `1282-1335`, `1409-1433`
- **Role / Evidence**: *Architect & Stream Engineer* — Verified against `src/cljc/dao/space/dht.cljc:24-31`, `675-712`, `950-958`, and `src/cljc/dao/space/transactor.cljc:68-77`, `195-205`:
  1. **Selective port pausing vs runtime-owned `:declaration-order` cursors**: `docs/design/dao.stream.topology.md:888-890` requires `:storage/jing-verify` to *"pause the candidate cursor before the next record and keep draining intake within its quantum"* while holding pending candidate `M1`. Yet `:storage/jing-verify` uses `:fan-in-order :declaration-order` (`docs/design/dao.stream.topology.md:1307`), where the **runtime** owns cursor draining (`docs/design/dao.stream.topology.md:488`, `758-760`) and drains up to `32` candidates per tick — advancing past `M2` — because no host-seam `:active-in-ports` / `:seam-owned-in` protocol exists in the spec.
  2. **Hidden coupling or 1-blob bug between `:storage/jing-verify` and `:storage/dht-announce`**: In `src/cljc/dao/space/dht.cljc:675-712`, `dao.space.dht/announce!` does **not** walk a manifest from disk; it closes `(:window node)` populated by writes through `(dht/store node)`. If `:storage/jing-verify` writes to a plain `dao.space.store` (`:commerce/store`), `:storage/dht-announce` has an empty window and replicates only the 1 manifest blob (zero btree nodes). Conversely, if both seams secretly share one mutable `dao.space.dht` node/ledger behind `:commerce/store`, that violates **No interpreter-to-interpreter backdoors** (`docs/design/dao.stream.topology.md:38-40`), *and* draining `M2`'s intake blobs while `M1` awaits verification mixes `M2`'s blobs into `M1`'s unannounced DHT window!
  3. **`dao.space.transactor` T16 & receipt entity ID collision**: `transactor/create!` (`src/cljc/dao/space/transactor.cljc:195-205`) throws unless given a non-empty `:intake-pool` (even when `:storage/indexer` observes `:commerce/tx-log` separately), and `entity->datoms` (`src/cljc/dao/space/transactor.cljc:68-77`) requires caller-allocated `:db/id` (`901` at `docs/design/dao.stream.topology.md:850`). On restart hydration (`docs/design/dao.stream.topology.md:1080-1083`), `:tx/commit` must also recover its entity-ID (`:e`) high-water mark from the validated snapshot datoms (not only `:t` and correlation map), or post-restart transactions will reuse `:db/id 901` and overwrite prior receipt entities.
- **Recommended Correction**:
  - Specify the formal `:kind :host` seam step contract (including explicit per-port read eligibility `:ready-in-ports` or `:seam-owned-in` so `:storage/jing-verify` can pause `:candidates` while draining `:intake`).
  - Either fold local `dao.jing` materialization, `verify-candidate`, `HEAD` commit, and `dao.space.dht` node stepping into **one cohesive storage-owner host seam** (which reflects how `dao.space.dht/join {:dir ...}` already owns `dao.space.store` in `src/cljc/dao/space/dht.cljc:16-31`), or have `:storage/dht-announce` walk the verified manifest's reachable blob closure from the immutable content store rather than sharing a hidden mutable DHT put-window.
  - Document the entity-ID watermark recovery for `:tx/commit`, the exact `dao.space.dht` report shape (`{:dao.space.dht/event :published|:republished :manifest m :result :acknowledged}`), and the `transactor/create!` optional-`:intake-pool` prerequisite.

### `P1-6` | `#dao/stream` tagged-literal value representation is undefined, overloads `:dao.stream/identity` for local aliases, and mixes unqualified topology keys into `dao.stream` envelopes
- **Location**: `docs/design/dao.stream.topology.md:75-142`, `154-181`, `291-316`
- **Role / Evidence**: *Stream Engineer* — Verified against `src/cljc/dao/stream.cljc:287-309`, `src/cljc/dao/stream/memory_log.cljc:50-64`, and `src/cljc/dao/space/store.cljc:21-25`:
  1. **Undefined parsed value of `#dao/stream`**: The spec never defines the plain-data value produced by the `#dao/stream` reader function (e.g., `{:dao.stream.topology/stream-ref payload}` or `TaggedLiteral`). Without a canonical parsed value, `normalize` cannot distinguish `#dao/stream {...}` from `<exec-ref>` `{...}` in memory, and surface topologies written in `.cljc` source (where unquoted `(-> ...)` would also collide with `clojure.core/->` and unquoted `:entry` symbols would resolve as Vars!) cannot interoperate across CLJ, CLJS (`cljs.reader`), and CLJD (`clojure.edn`).
  2. **Overloading `:dao.stream/identity` & unqualified keys**: Form 3 (`docs/design/dao.stream.topology.md:118-123`) uses contract-owned `:dao.stream/identity` to hold a topology-local `:streams` map key (`:commerce/tx-log`) whose actual stream is `:mode :create` (no logical identity yet!), and puts **unqualified** `:port`, `:gap-policy`, and `:on-partial-upstream` keys inside `#dao/stream {...}`. If those keys are placed on an inline creation spec or inline portable descriptor inside `->`, `memory-log/create!` (`src/cljc/dao/stream/memory_log.cljc:50-55`) rejects unqualified keys with `:dao.stream/invalid-spec`! Meanwhile, `docs/design/dao.stream.topology.md:156-157` only specifies stripping `:dao.stream.topology/retention` and `:dao.stream.topology/wire` on `:streams` entries, not on inline `#dao/stream` envelopes.
- **Recommended Correction**:
  - Define the exact plain-data map returned by `#dao/stream` (e.g. `{:dao.stream.topology/literal v}`) and state that surface topologies are EDN data (or quoted in `.cljc` source, with explicit `{:readers {'dao/stream ...}}` passed to `edn/read-string` / `cljs.reader/read-string`).
  - Qualify all topology envelope keys under `:dao.stream.topology/*` (`:dao.stream.topology/ref`, `:dao.stream.topology/port`, `:dao.stream.topology/gap-policy`, `:dao.stream.topology/on-partial-upstream`, `:dao.stream.topology/retention`, `:dao.stream.topology/wire`) and strip **all** `:dao.stream.topology/*` keys from `:envelope` during normalization (for both `:streams` and inline `#dao/stream` literals) before `valid-creation-spec?` / `valid-descriptor?` / transport dispatch, keeping `:dao.stream/identity` strictly for true `dao.stream` logical identities.

---

## 2. `P2` Findings — Protocol, Recovery, and Portability Gaps

### `P2-1` | `:restartable` durability requirement applies to **all** fan-in policies, and `:effect-key` extraction on `:wire :raw` outputs is unspecified
- **Location**: `docs/design/dao.stream.topology.md:203`, `949`, `963-975`, `1006-1015`
- **Role / Evidence**: *Stream Engineer* —
  1. Line 203 parenthetically restricts `:restartable` to durable stable-identity inputs *"with `:fan-in-order :logical-t`"*, whereas **every** `:restartable` interpreter with `>= 1` inputs persists opaque cursors and verifies input `:dao.stream/identity` on restart (`docs/design/dao.stream.topology.md:1047`) — so `memory-log` or volatile `ringbuffer` inputs (which mint fresh UUIDs on recreate) must be rejected at `boot!` for **every** `:restartable` interpreter regardless of `:fan-in-order`.
  2. Line 1007 requires `:op :lookup` on `[:remote-receipts i out-port]` to send `:effect-key` and says *"The send adapter binds that key and attempt to the exact stored payload."* On `:wire :identified`, `:dao.stream.topology/emission-id` exists; on default `:wire :raw`, no rule specifies how `:effect-key` is extracted from an opaque payload without breaking payload opacity.
- **Recommended Correction**: State explicitly that *every* input and output of any `:restartable` interpreter must have a stable, durable identity/acceptance boundary, and either require `:wire :identified` on remote-receipt `:restartable` outputs or require an explicit key-extractor / `:effect-key-path` in the `[:remote-receipts i out-port]` binding.

### `P2-2` | `:logical-t` does not specify how logical time `t` is extracted from stream elements
- **Location**: `docs/design/dao.stream.topology.md:761-801`
- **Role / Evidence**: *Stream Engineer* — Line 762 gives `{:dao.space/transaction {:t n ...}}` as an example (`[:dao.space/transaction :t]`), whereas `:evicting-delta-with-snapshots` (`docs/design/dao.stream.topology.md:561`) uses top-level `{:t t ...}` and d5 datoms carry `t` at index `3`. Two implementations cannot agree on how `:logical-t` extracts `t` or what happens when a non-watermark element lacks a non-negative integer `t`.
- **Recommended Correction**: Require an inert `:t-path` (vector of keys/indices, e.g. `[:dao.space/transaction :t]` or default `[:t]`, applied after `:wire :identified` unwrapping) on `:logical-t` interpreters or per `:in` port, validated at `validate-ir`, and transition to `:faulted` (`:invalid-logical-t`) if a data element lacks a non-negative integer at `:t-path`.

### `P2-3` | `:evicting-delta-with-snapshots` lacks post-snapshot watermark gating and multi-input state isolation rules
- **Location**: `docs/design/dao.stream.topology.md:560-566`
- **Role / Evidence**: *Stream Engineer* —
  1. When a consumer exits `:awaiting-snapshot` on `{:kind :snapshot :watermark w :state s}`, the spec does not define whether subsequent `{:kind :delta :t t ...}` with `t <= w` are skipped as already-covered or faulted, nor does it require the producer to emit an initial/closing snapshot so an origin reader doesn't discard all deltas before closing.
  2. On a multi-input interpreter, if the runtime replaced interpreter `state` directly with `(:state snapshot)`, it would wipe state folded from sibling ports!
- **Recommended Correction**: Specify that `:await-snapshot` is purely a **port-level delivery gate** (suppressing `:delta` envelopes while `:awaiting-snapshot`, then delivering the `:snapshot` envelope to `entry(state, event)` as normal port data), define post-snapshot `t <= watermark` duplicate/stale-delta filtering, and require producers on `:evicting-delta-with-snapshots` streams to emit a snapshot at startup and before settlement if uncommitted deltas were emitted.

### `P2-4` | Port-Completion Rule leaks post-settlement `attach!` handles, leaves owner-handle provenance implicit, and blocks external streams without local `:lifecycle` records
- **Location**: `docs/design/dao.stream.topology.md:668-731`, `1136-1138`
- **Role / Evidence**: *Stream Engineer* — Verified against `src/cljc/dao/stream.cljc:197-228` and `src/cljc/dao/stream/ringbuffer.cljc:185-190`:
  1. `dao.stream` handles expose no `owner?` predicate; whether a port holds an **owner handle** vs an **attachment handle** (`docs/design/dao.stream.topology.md:675-680`) must be tracked explicitly by `boot!` provenance (and `:kind :host` reader seams must not be given raw closable owner handles).
  2. Reattachment (`docs/design/dao.stream.topology.md:686-698`) closes `h'` only on `:identity-mismatch` (`docs/design/dao.stream.topology.md:722`), leaking `h'` (and old `h`) in `ringbuffer` `:attachments` / remote reflections on normal exhaustion or `:max-reattach-attempts` fault.
  3. Line 1136 notes *"External inputs needing completion evidence must supply a corresponding lifecycle binding"*, but `boot!` (`docs/design/dao.stream.topology.md:433-456`) only accepts a single composition `:lifecycle` stream and defines no per-external-stream lifecycle binding.
- **Recommended Correction**: Track handle ownership in `boot!` port metadata; call `stream/close!` (when `closable?`) on `h` and `h'` upon port settlement, terminal port fault, or runtime teardown; and add optional `[:external-lifecycle stream-id]` reader bindings in `boot!`.

### `P2-5` | Algebraic View Merge Laws risk `O(N^2)` memory on `:view/fragments` and cross-host carrier mismatch on `:lww-slot` ties
- **Location**: `docs/design/dao.stream.topology.md:1149-1219`, `1259-1261`
- **Role / Evidence**: *Architect & Stream Engineer* — Verified against `src/cljc/dao/jing/cbor.cljc:37-43`, `929-945`, and `docs/design/dao.stream.md:859-897` (`OD-4`):
  1. In Worked Example A (`docs/design/dao.stream.topology.md:1196`), fragment `e4` carries the entire `:events` map (`"seed-1"` + `"ord-1001"`). Because `:view/catalog` uses `:mode :fold-project` and appends to `:view/fragments` (`:dao.stream/memory-log`, complete retention), emitting the full `:events` map on every order makes `:view/fragments` grow as **`O(N^2)`** in order count! Even with delta-only emissions, `:event-sum-map` event IDs and `:lww-slot` tombstones accumulate unboundedly in state without a snapshot/compaction epoch (`dao.stream.md` OD-4).
  2. In `:lww-slot` tie-breaker 4 (`docs/design/dao.stream.topology.md:1157-1160`), `dao.jing.cbor/encoded-compare` returns `0` for values that normalize to identical CBOR bytes but differ in host carrier (e.g. CLJS `1.5` vs `Float64(1.5)`, JVM `Float` vs `Double`). If `prefer(a, b)` keeps whichever arrived first on `0`, arrival order can leave different host carriers under host `=` unless `:component` values are CBOR-normalized (`cbor/decode-snapshot` or restricted to canonical domain) on admission.
- **Recommended Correction**: Require view producers to emit **delta fragments** (or switch `:view/fragments` to `:evicting-delta-with-snapshots` / per-producer `:evicting-snapshot` since `⊕` over full per-domain slot snapshots is idempotent and bounded!), normalize `:lww-slot` entries into `dao.jing.cbor`'s canonical value domain when tie-breaking, and document the `dao.stream.md` OD-4 compaction dependency for long-lived `:event-sum-map` / tombstone state.

### `P2-6` | Cross-Platform Portability table misclassifies `dao.stream.http` as a `:dao.stream/type` transport and misstates CLJD/Jolt/WS support
- **Location**: `docs/design/dao.stream.topology.md:467-478`
- **Role / Evidence**: *Architect & Stream Engineer* — Verified against `src/cljc/dao/stream/http.cljc:1-19`, `src/cljd/dao/stream/http/dart.cljd`, `src/cljc/dao/space/dht.cljc:53-59`, and `src/cljc/dao/stream/ws.cljc:1-21`:
  - `dao.stream.http` is **not** a `:dao.stream/type` `:dao.stream/http` transport (`create!`/`attach!`); it is a host boundary (`make-boundary`) over two ordinary streams (`:ingress` and `:egress`), with implementations in CLJ, CLJS (Node), CLJD (`dart:io`), and Jolt.
  - `:dao.stream/ws` (used in the spec's Form 2 example and conformance checklist, and supported on CLJ, CLJS Browser & Node, CLJD, and Jolt) and `:dao.stream/journal` (CLJ, CLJS Node/memory, CLJD) are omitted from the portability matrix.
- **Recommended Correction**: Rename `:dao.stream/http` to `dao.stream.http` host boundary seam (`Yes | Node only | Yes (dart:io)`), and add rows for `:dao.stream/ws` and `:dao.stream/journal` (memory vs file backend).

---

## 3. `P3` Findings — Malleability, Cohesion & Minor Precision

- **`P3-1` | Namespace cohesion & decoupling (`malleability.md`)** — `docs/design/dao.stream.topology.md:828-924`, `1140-1383`, `1569-1571`: Keep `dao.stream.topology`'s public API small (`normalize`, `validate-ir`, `boot!`, `step!`, `close!`) and payload-agnostic (`out` dependencies limited to `dao.stream` and `dao.jing.cbor` if needed). Clarify that OD-3's join-semilattice merge laws (`:lww-slot`, `:event-sum-map`, `:keyed-collection`) live in a separate view-composition library consumed by ordinary guest fold functions — **not** hardcoded into `dao.stream.topology` IR validation — and move `dao.commerce` witness rules after the generic `:restartable` section (or into a dedicated `dao.commerce.md` composition spec).
- **`P3-2` | Control-stream read budget isolation** — `docs/design/dao.stream.topology.md:596-598`, `988-991`, `1121-1122`: Specify a separate bounded control-poll quantum (e.g. `:max-control-events-per-tick`, default `16`) for `:lifecycle`, `[:persistence i]`, and `[:remote-receipts i out-port]` so configuring `:max-events-per-tick 1` on data ports cannot livelock control-stream progress.
- **`P3-3` | Single-valued `:close-on-fault` enum** — `docs/design/dao.stream.topology.md:204`, `423`: `:close-on-fault` admits only `:record-when-settled` in v1; note explicitly that it is fixed in v1 for forward schema reservation (or omit from surface options until a second policy exists).

---

## 4. Confirmed Properties Passing Review

1. **No Hidden Global State & Single ABI Boundary**: `topology/validate-ir` is pure and IO-free; `topology/boot!` receives explicit `:transports`, `:seams`, `:compilers`, `:codec`, and control-stream tables with zero namespace-load registries or raw callbacks.
2. **No Silent Fusion / Explicit Causality**: Strict alternation `<stream-expr> -> <exec-ref> -> <stream-expr>` guarantees every intermediate value lands on an observable `dao.stream` medium that peer interpreters (such as `dao.space.index`) can independently observe.
3. **Transport-Independent Logical Identity Canonicalization**: Grouping `:mode :attach` descriptors by `:dao.stream/identity` prior to cycle detection and close-authority counting (`docs/design/dao.stream.topology.md:214-243`) faithfully enforces `docs/design/dao.stream.md:279-289` and catches alias-hidden cycles purely at validation time.
4. **Read Failure & Forward-Compatible Outcome Discipline**: Preserving `S_1/C_1` on mid-turn failed reads (`docs/design/dao.stream.topology.md:617-643`) and treating unrecognized outcomes as non-throwing (`:read-stalled` iff `:dao.stream/retry? true`, never auto-retrying unknown write effects) aligns with `docs/design/dao.stream.md:118-125`, `604-622`, and `src/cljc/dao/stream/observer.cljc:227-246`.
5. **`:clean-failure?` Disjointness**: Resolving `:clean-failure?` to `true` only for `ringbuffer`, `memory-log`, and `ws` (and `false` otherwise) matches `docs/design/dao.stream.md:615-622` word-for-word.
6. **`:logical-t` Schedule Invariance**: The lexicographic sort key `(t, port-index)` paired with strict inclusive watermark exclusion (`w_p >= t_A` for `p < p_A`, `w_p >= t_A - 1` for `p > p_A`) is mathematically sound over discrete integer logical time and guarantees schedule-invariant deterministic merge order across all admitted arrival schedules.
7. **Custody Across Encoding Boundaries**: Portable component references (`:component/ref`, `:component/address`) honor `docs/design/datom.world.abi.md:48-52` by keeping live Reagent/host functions strictly inside the edge `ikota` host seam.
