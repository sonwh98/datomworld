# dao.space.schema — A Schema Interpreter over the Tuple Space

Status: implemented in `src/cljc/dao/space/schema.cljc`; the executable
contract is `test/dao/space/schema_test.cljc`. The design review that closed
the first implementation moved every rejection before append, made one
wrapper a serialized writer boundary, retained lax uniqueness ambiguity as
sets, made schema changes effective on the next transaction, replayed
retractions into wrapper state, removed `m` from temporal ordering, and moved
provenance audit to a d5-retaining fold. The earlier revision dropped
index-membership pruning, restated cardinality-one as a
composition over `current`, replaced Datomic tempid/upsert with lookup refs,
and retargeted audit to the raw-current-d5 fold; §8 records the rulings. A completion
pass pinned the interface: the Datomic-style bootstrap (schema as seeded
tuples, §2), the `:db.type/*` vocabulary, the transaction vocabulary
including retraction, the borrowed-realization path, wrapper ownership, and
the test contract (§9). A further ruling stored the schema in the space
itself, Datomic's shape: one source, no side value (§2, §4). A third review
round fixed the extraction surface (history view, not `current` — §4),
registered the published opener and dropped `:schema-address` (§5), ruled
the `:db/*` meta-properties interpreter axioms (§2), and pinned card-many
expansion, sequential lookup-ref resolution, and no-dedup (§3). A final
ruling made strictness a mode: the wrapper rejects only under
`{:strict true}` — the medium never rejects tuples (§3, §6). A
implementation pin pass verified every cited seam against the source
and pinned the remaining mechanics: bootstrap ids and the axiom carve-out
(§2), the extraction query's actual engine shape (§4), retract-row emission
and the unique-requires-card-one ruling (§3), the mode split between
schema-structure and data violations (§3, §8), and `:source` openability
(§4). The motivation
is stated in the doc itself: what schema buys an adopter, and why optional
is the only coherent form (§1). Migrated to dao.stream on 2026-09-09
(`bdbe6f9`, `6ea8bb5`): the wrapper
is a plain map returning the transactor's receipts, and `schema/current`
takes d5 values — relation, opened published index, or snapshot result —
with both v1 opener registrations and the schema-typed published
coordinate deleted.

**Related documents:**

- `docs/design/dao.space.schema.datomic.md` — the proposed strict
  Datomic-compatibility interpreter; what full compatibility would require
  beyond this dialect
- `docs/design/dao.space.md` — the tuple space this interpreter reads; the
  moduli-space framing
- `docs/design/dao.space.query.md` — the source polymorphism the schema view
  plugs into; the *generic relation positional indexes* open item is the hook
  for schema-directed access paths
- `docs/design/dao.space.index.md` — the covered-index realization and the
  structural `covered-indexes` contract this design re-uses
- `docs/design/dao.jing.md` — the storage boundary shared by every
  interpreter point
- `docs/dao.space.stigmergy.md` — cross-stream identity by shared values,
  vocabulary-as-prompt, and the claim-race ruling schema cannot and does not
  replace
- `docs/design/adr/0001-dao-space-as-storage-boundary.md` — the homomorphism
  this design once mis-cited and now cites correctly (§5)
- `docs/design/adr/0002-share-governed-computation-not-data.md` — controlled
  mode, the enforcement boundary for untrusted writers
- `docs/design/datom.md` — schema entities named by `:db/ident`
- `docs/datomic.md` — the schema model being interpreted


## 1. Premise: one thing changes

dao.space deliberately enforces no attribute schema: values are heterogeneous,
cardinality is observed rather than declared, ref-ness is asserted by the
consumer, and `query` "enforces no schema; any schema policy belongs on the
write side" (`dao.space.query.md`). That is identity, not omission — Datomic's
schema is an expression of a centralized transactor's authority, and dao.space
has no such point: every agent appending to its own stream is its own
transactor.

A schema interpreter therefore does not add schema *to* dao.space. It is a
neighboring interpreter point that changes exactly one thing — the
interpretation function — while everything beneath (streams, segments,
tuples, the query engine, the manifest format, the existing
`current`/`history` views) stays untouched. A raw dao.space agent and a
schema'd agent share one medium and read the same log differently; both can
publish manifests over the same datoms. Schema is a lens, not a cage — the
cage exists only for writers who opt in, and even then its latch is a mode
(§3): the medium never rejects tuples, and strictness is an interpretation a
writer declares.

**What opting in buys.** The log is append-only — there is no delete — so a
wrong tuple appended today is eternal, correctable only by interpretation or
compensation. Schema moves mistakes to the one moment they cost nothing:

- **Errors at the only cheap moment.** Strict mode rejects at emission: the
  typo'd attribute, the wrong-typed value, the dangling ref never land. In a
  mutable store schema is a convenience; in an eternal log it is the only
  cheap correctness gate.
- **Declared shape, not observed shape.** Card-one is a contract, not a
  coincidence of what the log holds: the collapse guarantees exactly one
  value, and the shape of an answer stops depending on how many datoms
  happen to be present.
- **Identity by value.** Entity ids are stream-local integers. Unique
  attributes make identity a *value* (`[:person/email "…"]`) — lookup refs,
  upsert-style addressing, and the sanctioned cross-stream bridge.
- **A queryable vocabulary treaty.** Stigmergy's precondition is a shared
  vocabulary; schema-as-datoms makes it a query a joining agent runs at
  startup — machine-readable, attributed, versioned on the `t` axis —
  instead of folklore in READMEs and hand-written prompts.
- **Definable violations.** "Breaks the schema" is a predicate only if a
  schema is held. Lax mode plus audit is trust-but-verify: data violations
  append, conformance remains measurable per writer through the `m` slot;
  structurally uninterpretable schema and non-denoting lookup refs still
  reject as specified in §3.
- **Honest history for everyone.** The wrapper's supersession emission keeps
  raw readers coherent too; without it, writers hand-roll retraction logic,
  mostly don't, and every reader pays for the incoherence.

Underneath all six: **declared invariants are assumptions readers stop
re-checking** — each constraint validated once at the gate is a check that
thousands of reads do not perform. Schema amortizes validation:
check-once, assume-many.

**Why optional is the point, not a dilution.** A mandatory schema needs an
enforcer with authority over every writer — a central transactor,
precisely the component dao.space deleted. No such point exists, so
optional is the only form schema can take in a decentralized medium: a
treaty among signatories, not a law over subjects. And the medium serves
mixed populations — telemetry, traces, mechanical tuples that never asked
for a vocabulary, beside schema'd facts — where forcing schema on every
tuple would kill the generativity that *is* the tuple space. The
dynamically-open medium stays open; participants opt into as much static
meaning as pays for itself: none, services-only (lax), or teeth
(`{:strict true}`). The value of a shared vocabulary scales with adoption —
a schema used by one agent is private lint; used by a fleet, it is the
coordination contract. That is why it lives in the space rather than beside
it: opting in is also joining.

The interpreter is two clients, one per boundary: the **schema transactor**
(§3) interprets desired-state transactions into validated appends, and the
**schema view** (§4) interprets the log into schema-resolved facts. Both are
ordinary consumers of dao.space — both read the schema tuples through the
public `q` surface, never through a private fold over raw rows.

The Datomic feature mapping, settled up front:

| Datomic schema feature | dao.space.schema's answer |
|---|---|
| `:db/valueType` | Write-time type predicate on `v` (validating wrapper, §3.1) |
| `:db/cardinality` | A **view rule, not a write constraint** (§3.2, §4) |
| `:db.type/ref` | Write-time existence check against the current view *plus entities backed by assertions in the same record* — beyond Datomic, which has no referential integrity; here restrictions are a feature |
| `:db/unique` | Lookup-ref resolution before append + duplicate rejection (§3.1); no id minting |
| `:db/index` | **Deferred** — published covered sets remain complete (§5); schema-directed membership waits on the generic relation positional indexes open item |
| `:db/isComponent` | **Declined** (§8): cascading retraction has no append-only write form; any revival is a view-rule derivation, never read-side writes |
| `:db/ident` | Schema entities are ordinary datoms stored in the same space as the data, named by `:db/ident` value |
| `alterSchema` | Appends. Schema evolution is datoms at new `t`; semantic time travel via `as-of` on the schema itself (§2) |


## 2. Schema representation: schema-as-datoms, named by value

The datom spec already sanctions the representation: "a schema entity in e
position takes an ordinary stream-local id named across streams by its
`:db/ident`" (`src/cljc/dao/datom.cljc`, `first-user-id`). Schema lives in the
medium it describes:

```clojure
;; t/m elided for readability — these rows are bounded d5, [e a v t m],
;; exactly like any other datom source (see below)
[se :db/ident :person/name]
[se :db/valueType :db.type/string]
[se :db/cardinality :db.cardinality/one]
[re :db/ident :person/friends]
[re :db/valueType :db.type/ref]
[re :db/cardinality :db.cardinality/many]
```

**The schema lives in the space, Datomic's shape.** Schema rows are stored in
the same bounded d5 physical source as the data — one authoring stream, never
an implicit union of independent histories and never a side value. A fleet
composes those sources as separate query db-values because `e` and `t` are
source-local. Schema rows are distinguished by the
fixed `:db/*` attribute vocabulary; installing schema is transacting schema
tuples through the ordinary write path (the bootstrap first, below, then user
attributes). A raw reader sees them as ordinary tuples; the schema reader
finds them by vocabulary.

**The source must be d5, not a flat d3 relation.** Everything this design
does with the schema travels its `t` axis: "what did this attribute mean
last Tuesday?" is an `as-of` query over the same source, and §4's
`:schema-as-of` is only well-defined because the rows carry `t`. A d3
relation cannot be `as-of`'d.

The schema is also **self-hosting**: it is read through the same machinery it
describes. Schema attributes are themselves card-one — re-asserting
`:person/name`'s cardinality at a new `t` supersedes the earlier declaration,
resolved by the same §4 rule that resolves data. One interpretation function,
applied twice.

**The bootstrap is seeded tuples, Datomic's move.** Datomic creates every
database with its core schema entities already installed — `:db/ident`,
`:db/valueType`, `:db/cardinality` are themselves entities, queryable like
anything else. dao.space.schema ships the same shape: a fixed **bootstrap
relation**, a small vector of d5 tuples declaring the `:db/*` vocabulary's
own properties (every `:db/*` attribute is card-one; `:db/ident` is unique;
`:db/unique` and `:db/index` are card-one booleans/keywords). The bootstrap
is data — the stream's genesis transaction, publishable and inspectable like
any other tuples — never a code-level constant. The interpreter's code
understands the fixed `:db/*` *names* the way `q` understands its query
vocabulary; everything above those names is tuples.

**The `:db/*` meta-properties are interpreter axioms — this grounds
self-hosting without regress.** The seeded tuples are provenance —
queryable, publishable, honest history — but not authority: any writer can
append rows re-declaring or retracting them, so the stream cannot be what
pins them. Rows describing the `:db/*` attributes themselves resolve from a
fixed axiom set in code (the way `q` understands its query vocabulary);
re-declaring or retracting them in a user transaction is rejected at the
wrapper, and the view's fold resolves meta-properties from the axioms
regardless of what the stream says. User attribute declarations
(`:person/name` and friends) are data and evolve by append. The vocabulary
is frozen: the five property names enumerate the extraction patterns; an
unknown `:db/*` row is rejected at the wrapper and ignored by the view.
There is no schema-of-schema-of-schema to need.

**Bootstrap pins.** `(schema/bootstrap)` returns tx-data — one `[:db/add e
a v]` row per axiom fact — not raw d5 (d5 vectors are not in the §3
transaction vocabulary). The five `:db/*` attribute entities take the
conventional genesis ids 16–20: the datom spec rules the reserved block out
("user entities, including all schema, live at 16+ and migrate with data",
`docs/design/datom.md`, Reserved Entities), and a stream whose genesis
is the bootstrap has those ids free by construction. The ids are a
convention, not a reservation — the axioms resolve by `:db/ident` value
through the `a`/`v` slots, so a late-adopting stream may seed equivalent
rows at any free ids. Transacting the bootstrap is the one sanctioned
`:db/*` declaration: the wrapper admits property rows on the `:db/*`
attributes only when they match the axiom relation verbatim (idempotent
re-seeding changes nothing interpretively); every other re-declaration or
retraction of a `:db/*` attribute's own properties is rejected in **both**
modes (§3's mode split).

Consequences:

- **Evolution is appends.** `:person/name` becoming card-many is a new datom
  at a new `t`. Semantic time travel falls out of schema-as-data having a
  `t` axis.
- **Cross-stream identity is by shared value.** Entity ids are stream-local,
  so a schema entity in stream A and the "same" one in stream B are joined by
  their `:db/ident` value — the stigmergy cross-stream identity ruling, with
  no sixth tuple slot and no reserved entity block.
- **No side channel.** The schema is not a second db-value carried next to
  the data; it is read from the same source, and therefore discoverable by
  `q` — the stigmergy "vocabulary is the prompt" convention becomes a
  literal query an agent's runtime runs at startup.


## 3. The write boundary: a validating wrapper

Datomic's schema is enforced by its transactor. Here the schema interpreter
is a library duty wrapping `dao.space.transactor`'s value — the transactor
created by `transactor/create!`, over which the wrapper is the single
writer — the same layering `yin.vm` already demonstrates with its own
Datomic-style schema map (`src/cljc/yin/vm.cljc`, `schema`): a client above
the space declaring and enforcing a vocabulary at its own write boundary.
(The former `datoms->tx-data` projection cited here as precedent was
removed from `yin.vm.cljc` as dead code, yin.vm slice 0A, 2027-01.)

The wrapper validates **before emission** — the only sane order in an
append-only world, because there is no rollback after an append. A rejected
transaction throws with nothing appended; the stream stays clean.

**The transaction vocabulary** follows Datomic's shapes:

- `{:db/id id-or-lookup-ref, attr val, …}` — entity map: desired state. For
  a card-one attribute with a different live value, the wrapper emits §3.3
  supersession; card-many attributes merge.
- `[:db/add e a v]` — bare assert. On a card-one attribute with a different
  live value it is rejected: be explicit (retract first, or use the map
  form).
- `[:db/retract e a]` / `[:db/retract e a v]` — explicit retraction: the
  attribute (or that value) becomes absent. The attribute-wide form emits
  one retraction row `[e a v nil 0]` per live value of `[e a]` in the
  wrapper's current-state index, all at the allocated `t`; an attribute
  with no live values emits nothing (there is no value to name).
- Lookup refs are accepted wherever an entity id is expected — `:db/id`
  position and `:db.type/ref` values alike — and resolve before emission
  (§3.1). Resolution is sequential per item within a record: a `:db/id`
  lookup ref may target an entity created earlier in the same record,
  matching ref-value resolution. An assertion-emitting entity map creates
  such a same-record target; a map whose values all expand to zero assertions
  emits no fact and creates nothing.
- **Card-many collection expansion.** A collection value on a card-many
  attribute (`{:person/friends #{8 9}}`) expands to one datom per element —
  following the historical `yin.vm` precedent (`datoms->tx-data`, removed
  from `yin.vm.cljc` as dead code, yin.vm slice 0A, 2027-01).
- **No dedup.** The wrapper does not detect no-ops: retracting an absent
  fact, or re-asserting the live value, appends as told. The log is history;
  interpretation decides visibility.

An attribute named by the schema but with no `:db/cardinality` declaration is
card-many: schema rows are additive constraints, undeclared means
pass-through.

**Strictness is a mode, not a property of the space.** Generativity is the
tuple space's identity — tuples can be appended with no predefined schema —
so the wrapper rejects only under an explicit strict interpretation:
`(schema/transactor local-stream intake-pool {:strict true})`. The default
is lax: the wrapper provides its services (lookup-ref resolution, §3.3
supersession emission, collection expansion, the current-state index) and
appends transactions that violate declared constraints — valueType
mismatches, dangling refs, unique duplicates, self-contradictory card-one
records — leaving them to the §6 audit. Strict mode
rejects them before emission, as §3.1 details.

**The mode split: schema-structure vs data violations.** Two classes of
rejection behave differently, and the difference is not a mode. A
**schema-structure violation** — an unknown `:db/*` property name, an
illegal `:db.type/*` or `:db.cardinality/*` value in a schema row, a
re-declared or retracted `:db/*` axiom property (§2), a duplicate
`:db/ident` (within the batch or against the live vocabulary), `:db/unique`
on a card-many attribute — rejects in **both** modes: the wrapper cannot
offer even its lax services (lookup-ref resolution needs the unique index,
supersession needs cardinality) over a vocabulary it cannot interpret
unambiguously. A **data-vs-schema violation** — valueType mismatch, dangling
ref, unique duplicate, card-one self-contradiction within one record — is
the strict-only class; lax appends it and the §6 audit measures it. One rejection is
mode-independent: an unresolvable lookup ref, because there is no value to
write and minting is forbidden. An ambiguous lookup ref is likewise rejected
in both modes: lax uniqueness keeps every claimant, so zero or several
claimants do not denote one `e`. The reader never rejects data-vs-schema
violations; structurally uninterpretable schema is an explicit construction
error. Strictness is a writer's stance, never the medium's.

### 3.1 What each declaration checks

Each check below rejects in **strict mode**; in lax mode the transaction
appends and the violation becomes an audit finding (§6).

- `:db/valueType` — type predicate over `v`, from the fixed `:db.type/*`
  vocabulary: `string`, `keyword`, `boolean`, `long`, `double`, and `ref`
  are supported on every host (JVM, ClojureScript, ClojureDart); `uuid`,
  `instant`, and `bytes` are deferred until their representations are pinned
  cross-platform. An unknown `:db.type` in a schema is rejected at
  construction.
- `:db.type/ref` — at admission, target `e` exists in the current view **plus
  entities backed by an emitted assertion in the same atomic record** (an
  assertion-emitting entity map is visible to its own refs, and earlier
  assertions are visible to later items). An empty map or an entity map whose
  collections emit no datoms grants no phantom existence. Lookup-ref values in ref position resolve through the
  same unique index before the check. This is an assertion-time existence
  check, not durable referential integrity: later retractions can make an
  earlier reference dangling, and audit observes that condition.
- `:db/unique` — duplicates rejected; **lookup refs** `[:unique-attr value]`
  supplied in `:db/id` position are resolved against the wrapper's index
  **before emission**. An unmatched lookup ref is a rejection, never a
  minting — the transactor's own ruling forbids it: ":db/id is required: a
  durable log cannot mint per-batch tempids without colliding across
  appends" (`src/cljc/dao/space/transactor.cljc`, `entity->datoms`). New
  entities carry an explicit `:db/id` from the caller. A batch is validated
  against the index *and against itself*: two entities in one record
  asserting the same unique value is a self-conflict. `:db/unique` requires
  the attribute be declared `:db.cardinality/one` — unique on a card-many
  (declared or defaulted) attribute is a schema-structure violation (both
  modes); the wrapper's unique index covers card-one uniques only and maps a
  value to the set of live claimants. Lookup resolution succeeds only for a
  singleton set. **The guarantee boundary:** `:db/unique` is a promise about
  one stream's interpretation, not about the world — two wrappers on two
  streams may assert the same value and neither rejects. World-unique
  identity is §6's claim race, crossed by the §8 value bridges, never
  enforced by the medium.
- **Schema rows themselves** — the wrapper validates `:db/*` rows at
  transact: known property names only, legal `:db.type/*` and
  `:db.cardinality/*` values, keyword `:db/ident`s, `:db/ident` uniqueness
  on the vocabulary itself, and no re-declaration or retraction of a `:db/*`
  attribute's own properties (§2 axioms). These are schema-structure
  checks: both modes reject (§3's mode split), save the verbatim-axiom
  carve-out that lets the bootstrap itself through.

**Wrapper state, declared.** The wrapper maintains one per-wrapper
current-state index, built from a bounded snapshot after the inner transactor
performs its own cursor-zero watermark scan, and advanced per successful
append. A transaction containing schema rows takes another bounded snapshot
to interpret its candidate next schema epoch. Data transactions advance the
projections incrementally; a schema epoch change rebuilds them against the
new declarations. The index serves
three duties at once: uniqueness, current values for supersession (§3.3), and
lookup-ref resolution. It is per-wrapper and single-writer, the same duty
class as the `t` watermark, not new hidden mutability. The whole plan,
validate, append, and state-advance transition is serialized through that one
wrapper, mirroring the inner transactor's single-writer boundary; no check can
race another append through the same wrapper. **The schema is read
from the stream at open, with `q`**: the wrapper drains its retained history
into a relation and runs the same extraction query as the §4 view — one
extraction function, two interpreters. The stream carries its own schema
(§2). A schema transaction is validated as a proposed next epoch before
emission and becomes effective for the following transaction. Assertions and
retractions both update the running wrapper's schema and derived indexes; no
reopen is required. Ownership is explicit: `schema/transactor`
creates the inner transactor value (`dao.space.transactor/create!`) and owns
it — its `close!` closes the inner value, returns the v2 close outcome
`{:dao.stream/outcome :dao.stream/ok}`, and is idempotent — and the inner
value never leaks. The wrapper owns its own closedness flag rather than
delegating inward: the inner transactor has no `closed?` to delegate to
(v2 lists a closed? predicate as *Explicitly Absent*), so the flag lives in
the wrapper's per-wrapper state atom — and the wrapper exposes no `closed?`
predicate either, for the transactor's own reason: a predicate answer is
stale the moment it returns, and operation results are authoritative.
`transact!` on a closed wrapper answers
`{:dao.stream/outcome :dao.stream/closed}` as data, in the inner
transactor's own precedence rather than a schema-specific order: empty
`tx-data` throws regardless of any state, above the lock; every other
argument answers `closed` before it is examined — precisely what a closed
inner transactor does with the same arguments. The
wrapper's state advances only when the inner append answered
`:dao.stream/ok` — a refused or thrown append leaves schema, uniqueness, and
current-value state exactly as it was, and the same `t` is retried.

**`transact!` returns the inner transactor's receipt unchanged** — ok,
refused, or closed — and throws only for defects in the caller's argument.
Publication after close is permitted and reads the caller's still-open
local stream — close rejects further writes, and publication is a read of
that stream plus an enqueue into the caller-owned pool.

### 3.2 The crucial non-check: cardinality

**Cardinality-one is not a write constraint.** In an append-only world,
card-one is temporal supersession — a view rule, not a rejection. Two rows
`[e a v1 t1]` and `[e a v2 t2]` with different values are both legal facts;
the interpretation decides which is visible. This is precisely Datomic's own
semantics (its log is append-only; card-one is resolved as of a db value),
made explicit by putting it where this architecture puts all semantics: in
the view interpreter, §4.

A transaction that would *assert* two values for a card-one attribute within
one atomic record is rejected at the wrapper in strict mode — not because
the log cannot hold it (in lax mode it appends, and the §4 tie resolves it),
but because no interpretation of a single transaction's self-contradiction
is useful. This is a **wrapper-side, strict-mode** ruling; the
**reader-side** rule for a stranger's legal log carrying same-`t` asserts is
the tie-break in §4, which never rejects.

One atomic record may not contain both assertion and retraction of the same
`[e a v]`. Both would receive the same `t`, while raw current-state semantics
correctly treats same-`[e a v t]` rows with different operations as conflicting
history. The wrapper rejects that item-order ambiguity before append in both
modes; callers split the causality across transaction records instead.

### 3.3 The mandated update shape: explicit supersession

When the wrapper translates an update of a card-one attribute, it emits
**retract every other live value + assert desired in one atomic record at the
same `t`**: one `[e a v_old t retract]` per live `v_old != v_new`, followed by
`[e a v_new t assert]`. The plural rule repairs a lax history instead of
silently choosing one predecessor. Retractions are ordered by
`index/compare-vals`, so emitted transaction data is arrival-order independent.
Three
reasons, in decreasing weight:

1. **Explicit causality** is a project invariant, and the transactor already
   preserves explicit `m` ops.
2. **View coherence.** Under the *raw* `current` view the two rows are
   different `[e a v]` keys, so resolution yields exactly `{v_new}`: a raw
   reader and a schema'd reader agree on one value. Assert-only writes would
   leave two live values visible to every raw reader, quietly contradicting
   §1's promise that both interpreters "read the same log differently"
   without divergence.
3. **Role correctness.** The §4 collapse becomes a safety net for foreign
   writers who do not supersede explicitly — its correct role under §6's
   table — rather than the primary mechanism for the wrapper's own writes.

Cost: the wrapper must know the live value set of each card-one attribute it
updates. The per-wrapper current-state index (§3.1) already holds it — no new
duty.


## 4. The read boundary: one new view type

Card-one resolution is a **composition of interpretations**, not a rival
grouping of raw d5. First, the schema is fetched with `q` over the source's
**history** view — not `current`, which projects to d3 and would leave the
fold no `t`/`m` to supersede with. The pinned extraction shape is one
5-ary pattern `[?se ?p ?v ?t ?m]` over the history relation plus a `:fns`
predicate naming the five `:db/*` properties — the history view carries no
fact-index, so `eval-pattern-clause` routes the pattern through the
relation path where arbitrary arity unifies (`query.cljc`, `eval-pattern-clause`);
an `or-join` with the names inlined per branch is equivalent mechanism,
not contract. The interpreter's one private fold then applies retraction and
collapses the surviving property values per property (greatest `t`, tie →
least `v` under `compare-vals`) — rules `q`'s surface cannot express. `m` is
a metadata entity reference and never participates in temporal ordering.
Then the data, in three steps:

1. Interpret via `dao.space.current` — group by `[e a v]`, greatest `t`,
   retractions removed, conflicting same-`[e a v t]`-different-`m` history
   rejected, exactly as today (`current-state-seq`).
2. Collapse the surviving asserts by `[e a]` **for the attributes the schema
   names card-one**: greatest `t` wins; on a same-`t` tie, the
   least `v` under the canonical value comparator (`index/compare-vals`)
   wins — arbitrary but deterministic from the data alone, independent of
   arrival order, and never a rejection. (A stranger's legal log may carry
   same-`t` asserts; a reader must read it.)
3. **Unschematized attributes pass through unchanged** — card-many
   semantics, the raw `current` view. The schema collapses only what it
   names card-one; "a lens, not a cage" holds at attribute grain.

The out-of-order retraction that breaks a naive `[e a]` re-grouping
(`[e a v1 1 assert]`, `[e a v2 2 assert]`, `[e a v1 3 retract]`) resolves
correctly here: step 1 removes `v1` (its own key's latest row is the
retraction), leaving `v2` live; step 2 collapses nothing further. The
same-`t` assert+retract update resolves correctly because the retraction
cancels `v_old` in step 1, before any collapse.

**The view's contract is the value model** (query's Decision 1, applied
here): `schema/current` is a function from a d5 source value to a
fact-relation value. A source is a relation value (`query/relation`), an
opened published index (`query/open-published!`), or a `query/snapshot`
result. The view finds the schema in the same source: rows whose attribute
is one of the fixed `:db/*` names (§2), resolved through the bootstrap.
`:as-of` applies to data and schema alike by default; `:schema-as-of`
optionally resolves the schema at a different point of the same `t` axis.
It opens nothing and closes nothing, and **never closes a source it is
handed**: an opened published index is closed by whoever opened it, and
because `schema/current` forces the rows before returning, the caller may
close the store immediately after it returns and the answer stays valid
(V14). Nested views — a `query/current` or `query/history` view — and the
view's own output (a `:fact?` relation) are rejected as sources; any other
value falls through to `query/history`'s own rejection.

**D4, in full.** A snapshot result whose status is `:gap` or `:defect` is
rejected as an **observed read failure** — a hole opened while the
snapshot was reading, or a transport that answered outside its contract:
the read is known-incomplete and the schema rows may be in the hole. This
detects an observed failure, not completeness. **Completeness is the
caller's declaration, never schema's check** (`dao.stream.md`, *Complete
history*): a suffix read from a transport that evicted before the
snapshot is indistinguishable from complete history — `query/snapshot`
mints a fresh `:oldest`, which on an evicting transport is the earliest
*retained* position — and wiring an evicting transport where complete
history is required is a host-assembly defect of the same kind as the
transactor's T18, knowable at wiring time by the composition that created
the stream and caught at read time by nothing. The two instruments that
make the declaration good are a transport declaring complete retention
(`dao.stream.memory-log`) and a kept origin cursor minted before the
first append and read through with no observed `gap`.

One pull caveat, stated narrowly: card-one attributes now read unambiguously
as scalars, but a card-many attribute holding a single value still presents
as a scalar under the count convention. Schema-aware pull, or a cardinality
marker on the view, is a follow-up — noted in §8, not designed here.


## 5. Access paths: complete covered sets, deferred schema-directed sets

The publisher emits **complete four-tree covered sets** via the standard
`publish-index!` move. Schema-directed membership (a pruned AVET, a
unique-attribute structure) is **deferred**, for two verified reasons and one
corrected citation:

- `select-by-index` routes unconditionally by binding shape — `a`+`v` bound
  goes to AVET, `v` bound to VAET — with **no completeness fallback**; a
  pruned tree answers `∅` where the log has matches. The public `datoms`
  selector post-filters candidates but cannot recover non-candidates.
- The manifest stores a single scalar `:count`, and `restored-indexes`
  threads it to all four trees ("all four restored trees report the same
  count they actually contain") — pruned membership restores with false
  cardinality.
- The ADR 0001 homomorphism licenses *partitioned indexing over the same
  logical set* — it says nothing about changing the indexed set, and cannot
  justify pruning.

Schema-directed membership becomes safe exactly when the *generic relation
positional indexes* open item in `dao.space.query.md` lands: its planner rule
("selects only from those supplied indexes and falls back to a relation scan
when none fits") is the precondition that makes partial membership a cost
decision rather than an answer change.

There is no `:schema-address`: the schema lives in the source (§2), so
there is no standalone schema segment to content-address, and the
provenance of an interpretation is the source itself, optionally `as-of`'d.
The manifest is schema-independent — a complete covered set over the d5 log.

The published coordinate is `index/published-index` — the same value a raw
agent's reader hands to `query/open-published!` — opened by
`query/open-published!` and closed by its caller. `schema/current` over an
opened index forces the rows before returning and does not close the store,
so the caller may close immediately (V14). There is no schema-typed
coordinate, because the lens is the reader's, not the data's name: "a raw
dao.space agent and a schema'd agent share one medium and read the same log
differently" (§1), and both read the same manifest address.


## 6. Enforcement scope: who is bound

| Writer | Enforcement |
|---|---|
| The agent itself | The validating wrapper, opt-in, rejecting only in strict mode — every agent is its own transactor, so schema binds exactly those who adopt it, as tightly as they declare |
| Lax writers and strangers on shared storage | No rejection — but **audit-as-query** (below) |
| Untrusted guests | Controlled mode (ADR 0002): a capability-tokened gatekeeper confines accepted writes to schema-valid ones. Enforcement moves to the capability boundary, not the medium |

**Audit-as-query retains d5 provenance.** The audit starts from `history`,
applies current-state resolution per `[e a v]` without projecting away `t/m`,
and audits that raw-current-d5 relation before schema card-one collapse. Plain
`dao.space.current` is insufficient because it projects to d3 and cannot
attribute a violation through `m`; `schema/current` is insufficient because
it has already hidden card-one multiplicity. Type/ref violations are a
per-datom join against schema datoms, card-one violations group by `[e a]`,
and unique violations group by `[a v]` across distinct `e`. Each finding keeps
the offending row's `t/m`; grouping findings keep the contributing d5 rows.
The
default builtins registry has no type predicates — auditors ship their own
via `{:fns …}`, which `q` merges over builtins; builtins stay closed in this
design.

The one thing schema cannot buy is **multi-writer uniqueness**. Two agents'
streams share no clock and no authority, so a unique attribute *across
streams* is still the claim race, resolved by the documented read-side rules
(leases, tie-breaks — `dao.space.stigmergy.md`). Schema constrains streams,
not fleets; it removes intra-stream anarchy and leaves inter-stream
coordination exactly where it was.


## 7. What it does not touch

`dao.stream`, `dao.jing`, the datom spec, the manifest format, the Datalog
engine, `current`/`history`, `query.cljc` itself, and every existing caller.
The interpreter is four moving parts — schema representation conventions
(§2), the validating wrapper (§3), the read view (§4), the publisher (§5).
The dependency direction is one-way: `dao.space.schema` requires
`dao.space.query` and `dao.space.transactor`; neither ever requires it. The
schema interpreter is two clients of dao.space, not a fork of it:

```clojure
(require '[dao.space.query :as query]
         '[dao.space.schema :as schema])

;; the wrapper — no schema argument; the stream carries its own schema.
;; Lax by default; {:strict true} rejects violations before emission
(def log (schema/transactor local-stream intake-pool))

;; install: schema tuples are transacted through the ordinary write path,
;; bootstrap rows first, then user attributes — the same vocabulary as data
(schema/transact! log (schema/bootstrap))
;; => {:dao.stream/outcome :dao.stream/ok
;;     :dao.space/t t :dao.space/datoms ds}          ; the transactor's receipt
(schema/transact! log [{:db/id 21 :db/ident :person/name
                        :db/valueType :db.type/string
                        :db/cardinality :db.cardinality/one}])
;; 21, not 16: the bootstrap's five entities occupy the genesis ids 16-20
;; by convention (§2); entity ids are a stream-local gauge

;; read — one d5 source value: a drained relation in tests, or a published
;; index opened by query and closed by its caller (open-published! →
;; schema/current → close-published!); the view finds the schema rows by
;; vocabulary and never closes what it is handed
(query/q '[:find ?n :where [?e :person/name ?n]]
         (schema/current data-source))             ; bounded d3 db-value

;; write — same stream, validated against the schema it carries
(schema/transact! log [{:db/id 22 :person/name "…"}
                      {:db/id 23 :person/friend [:person/email "…@…"]}])
;; => {:dao.stream/outcome :dao.stream/ok :dao.space/t t :dao.space/datoms ds}
;; one atomic record; the lookup ref resolves before emission and may
;; target an entity created earlier in the same record

;; publish — complete covered sets over the same d5 log
(schema/publish! log)
;; => {:manifest-address … :manifest …}

;; close — rejects further writes; the caller's local stream stays open
(schema/close! log)
;; => {:dao.stream/outcome :dao.stream/ok}
```


## 8. Rulings and open items

- **Schema-directed covered sets: deferred, not dropped.** Pruning is
  unsound today (no completeness fallback in `select-by-index`; single
  manifest `:count`); the supplied-index planner open item is the
  precondition that makes partial membership safe.
- **`:db/isComponent`: declined.** Cascading retraction has no append-only
  write form, and the view-rule alternative — a recursive visibility fold
  over component closures — depends on stream-local ref resolution and buys
  little where nothing is deleted. Any future revival is a view-rule
  derivation only, never read-side writes.
- **Tie rulings, two sides.** Wrapper side: self-contradictory single
  records are rejected (§3.2). Reader side: a stranger's same-`t` card-one
  asserts resolve by the §4 tie (greatest `t`, then least `v` under
  `compare-vals`) — arbitrary-but-deterministic, never a rejection. Pin both
  by test.
- **Schema epochs.** Wrappers and views name their source — a bounded d5
  source value, optionally `as-of`'d — and read the schema from it. Evolution
  never rewrites history; each `as-of` sees the schema it names. A manifest
  does not encode its schema; there is no `:schema-address` (§5). A wrapper
  validates schema tx N as a candidate epoch and adopts it only after tx N
  commits, so the epoch governs tx N+1. Retractions advance epochs exactly as
  assertions do.
- **Cross-stream refs are interpreter-relative.** An `e` in one stream names
  nothing in another. The sanctioned bridge is unique attributes whose
  *values* are globally meaningful (`:task/id "uuid-…"`) plus explicit query
  unification — the existing ruling; a schema'd database spanning streams is
  a fleet convention, not a mechanism.
- **The current-state index is wholesale today.** Built by the wrapper's
  full-history open scan; incremental maintenance rides the same open item
  as incremental indexing in `dao.space.index.md`.
- **Pull's card-many-single-value ambiguity remains.** Card-one now reads
  unambiguously as a scalar; a card-many attribute holding one value still
  presents as a scalar under the count convention. A cardinality marker on
  the view, or a schema-aware pull, is a follow-up — noted, not designed
  here.
- **The evicted-prefix limit (D4, pinned by V15).** `schema/current` cannot
  detect a prefix evicted before the snapshot: `query/snapshot` mints a
  fresh `:oldest`, which on an evicting transport is the earliest retained
  position, so a surviving suffix is indistinguishable from complete
  history. Completeness is the caller's declaration — a complete-retention
  transport or a kept origin cursor — never schema's check; the test pins
  the limit so a future change that makes it detectable must change a test
  and therefore this design.
- **Implementation verification.** The view is a value: `schema/current`
  takes relation values, opened published indexes and `query/snapshot`
  results (V13a/V13b/V14/V15); the extraction's
  5-ary pattern rides the relation path (history carries no fact-index);
  `select-by-index` has no completeness fallback and the manifest a single
  `:count` (the §5 deferral stands); the transactor preserves explicit `m`
  and owns `t`. Pinned rulings: bootstrap ids 16–20 as convention and the
  verbatim-axiom carve-out (§2); `[:db/retract e a]` emits one retract row
  per live value (§3); `:db/unique` requires declared card-one (§3.1); the
  schema-structure / data-violation mode split (§3); `:source` is a
  d5 source value, never a nested view (§4).


## 9. The executable contract

`test/dao/space/schema_test.cljc`, written first. The matrix pins:

- card-one composition: the out-of-order retraction trace (§4) resolves to
  `v2`; the same-`t` assert+retract update resolves to `v_new`.
- the reader tie: a same-`t` tie collapses to the least `v` under
  `compare-vals`; never throws.
- unschematized attributes pass through; undeclared cardinality is
  card-many; an unknown `:db.type` is rejected at construction.
- wrapper (strict mode): valueType rejection, ref existence including
  assertion-backed same-batch targets, no zero-emission phantom targets,
  batch self-conflict on unique values, lookup-ref
  resolution, map-form supersession emitting retract+assert at one `t`,
  `[:db/add]` collision on a card-one attribute rejected.
- modes: lax appends data violations and the audit query finds them; the same
  transactions reject under `{:strict true}`; unmatched and ambiguous lookup
  refs and same-EAV opposite operations reject in both modes without appending.
- bootstrap: the seed relation reads back as the `:db/*` vocabulary's own
  properties; re-declaring or retracting a `:db/*` property is rejected at
  the wrapper and ignored by the view (axioms, §2); duplicate `:db/ident`
  declarations are rejected.
- schema-in-source: install-by-transact then read; the view and the wrapper
  find schema rows in the same source; `q` over a raw view sees them as
  ordinary tuples.
- extraction: both interpreters fetch the schema through the public `q`
  surface — the same query, pinned once; property collapse supersedes
  re-declarations.
- view: the source is a d5 value — a relation, an opened published index,
  or a `query/snapshot` result; `:gap`/`:defect` snapshots are rejected as
  observed read failures while `:ended`/`:blocked` interpret identically to
  the same rows as a relation (V13a/V13b); `schema/current` closes nothing
  it is handed and its answer stays valid after the owner closes the store
  (V14); an evicted prefix is not detectable — completeness is the
  caller's declaration (V15).
- extraction surface: the schema query runs over the history view and binds
  `?t ?m` — a `current`-view extraction cannot supersede; the fold applies
  retraction, then greatest `t`, with `m` retained as metadata only.
- as-of: `:as-of` bounds data and schema; `:schema-as-of` re-reads the
  schema at a different point of the same `t` axis.
- audit: type-predicate auditors ship `:fns`; card-one and unique violations
  surface only on the raw-current-d5 fold, whose findings retain `t/m`.
- wrapper no-dedup: retract of an absent fact and re-assert of the live
  value append as told; card-many collections expand one datom per element.
- wrapper atomicity: every rejection leaves history and transaction time
  unchanged; concurrent calls through one wrapper serialize; retractions
  update live value, unique, entity, and schema projections; lax unique
  ambiguity survives reopen; desired-state card-one repair retracts every
  predecessor in canonical value order.
- the guarantee boundary (§3.1): the same unique value commits on two
  streams through two wrappers — no cross-wrapper or global state exists —
  while each wrapper still rejects its own stream's duplicates (§6).
- publisher parity: the published coordinate opens through
  `query/open-published!` and answers as a `q` db-input; `q` answers
  identically before and after publish.
