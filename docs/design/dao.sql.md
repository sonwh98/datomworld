# DaoSQL: The Relational Point

Status: design plan, 2026-12-16 (approved Round 3; trailing P3 precision items folded).

`dao.sql` is **not a monolithic database server** and **not a second query verb
grafted onto `dao.space`**. It is the **relational point in Datom.world's moduli
space of databases** that emerges when a `dao.stream` observer
(`dao.sql.index`) materializes table or columnar coordinates into
[`dao.jing`](dao.jing.md) and an embeddable Peer library (`dao.sql.query`)
evaluates SQL over them.

Where [`dao.space`](dao.space.md) observes `[e a v t m]` datoms through exact
positional unification (Datalog, set semantics, two-valued logic, kind-strict
content equality) and [`dao.field`](dao.field.md) observes tuples through metric
proximity, `dao.sql` observes the **exact same `dao.stream` of datoms** through
the relational algebra: named tables and columns, bag (multiset) semantics,
three-valued logic (`TRUE` / `FALSE` / `UNKNOWN` with `NULL`), ordered and
windowed operators, and optional SQL:2011 bitemporal intervals.

Storage holds opaque bytes; the stream holds uncommitted `[e a v t m]` datoms;
`dao.sql` is those datoms *under a relational interpretation*.

**Related documents:**
- `docs/design/dao.space.md` — the tuple-space sibling point, three boundaries, and moduli-space framing
- `docs/design/dao.field.md` — the metric sibling point in the moduli space
- `docs/design/dao.space.index.as-observer.md` — the `dao.stream.observer` mechanics `dao.sql.index` mirrors (and where it deliberately diverges)
- `docs/design/dao.space.schema.md` — in-stream `:db/*` schema representation and cardinality/type vocabulary
- `docs/design/dao.space.query.md` — the Datalog Peer library and source-ownership contract
- `docs/design/dao.jing.md` — semantic-neutral content-addressed storage shared by all database points
- `docs/design/dao.stream.md` — the append-only log primitive all writers and observers share
- `docs/design/datom.md` — canonical `[e a v t m]` datoms and arbitrary n-tuples

---

## 0. Decisions

1. **Sibling point in the moduli space, never a mode inside `dao.space`.**
   Datom.world's core axiom is that *interpretation is external to the stream*,
   and each point in the moduli space is defined by explicit restrictions on
   observation. `dao.space` is defined by exact positional unification, set
   semantics, two-valued logic, and kind-strict `dao.jing.cbor/content=`
   equality (`1 ≠ 1.0`, `1.0M ≠ 1.00M`). Full SQL parity requires bag
   semantics, three-valued logic with `NULL`, numeric promotion (`1 = 1.0`),
   and table/column projection. Putting both inside `dao.space` would collapse
   two distinct observation algebras into one blurred contract. `dao.sql` sits
   beside `dao.space` and `dao.field` as a sibling interpreter.
2. **One `[e a v t m]` write stream; independent observer materializations.**
   Writers continue appending canonical `[e a v t m]` datoms (or atomic
   `{:dao.space/transaction {:t :datoms}}` records) to their own `dao.stream`
   with zero awareness of tables or SQL. `dao.space.index` and `dao.sql.index`
   are symmetric observer roles driven by `dao.stream.observer/run-on-stream`
   over the same stream: one materializes covered `EAVT`/`AEVT`/`AVET`/`VAET`
   B-trees into `dao.jing`, the other materializes table/columnar segments into
   the same `dao.jing`. No dual writes, no ETL, and no writer coupling.
3. **Both direct tuple tables and projected entity tables are supported.**
   - Any `[e a v t m]` stream or fixed-arity n-tuple relation is directly
     queryable as a SQL table (`datoms(e, a, v, t, m)` or a named relation).
   - To eliminate EAVT self-join overhead for wide-entity and analytical
     workloads, `dao.sql.index` incrementally projects **resolved** `[e a v t m]`
     batches into table structures (wide rows or columnar blocks) according to
     an explicit table-mapping contract.
4. **Deliberate semantic fold in `dao.sql.index` (explicit divergence from `dao.space.index`).**
   `dao.sql.index` mirrors `dao.space.index`'s observer mechanics
   (`run-on-stream`, atomic per-batch fold, `:resolved`/`:unresolved` identity
   discipline, `:rejected`/`:defects`, `:strong` root pinning, verified
   checkpoint/restore), **not** its payload-agnosticism. Whereas
   `dao.space.index/fold-batch` deliberately defers `m=0` retraction and
   greatest-`t`-wins resolution to the read side
   (`dao.space.index.as-observer.md` Decision 6, §2.3), `dao.sql.index/fold-batch`
   is a **semantic fold**: it inspects attribute namespaces/table rules and
   resolves `m`/`t` during folding to maintain materialized row versions and
   `_system_to` bounds.
5. **Pure, in-process Peer library first; wire protocol is a separate edge.**
   `dao.sql.query` is pure and stateless—matching `dao.space.query`'s ownership
   discipline (never opens or closes caller handles implicitly, never mutates
   storage, explicit bounded sources only). Networked access (e.g., a
   PostgreSQL wire-protocol adapter) lives in a separate transport edge over
   `dao.stream`, never inside the query kernel.
6. **Reuse the clause-agnostic bounded-execution kernel.**
   `dao.space.query.execution` (`IDriver`, `step-units`, `phases`, `read-step`,
   `charge`) names no Datalog clause and no Client option. `dao.sql.query`
   threads the exact same immutable execution state for step budgets,
   deadlines, and one-in-flight storage reads (extracted to a shared
   `dao.query.execution` namespace when both consumers exist).
7. **Temporal and bitemporal semantics are explicit coordinates, not storage mandates.**
   Transaction time (`_system_from`, `_system_to`) derives directly from
   `[e a v t m]`'s monotonic `t` and retractions. Valid time (`_valid_from`,
   `_valid_to`) is an optional, explicitly declared attribute convention that
   `dao.sql.index` materializes into interval-indexed table versions when
   enabled. `dao.jing` remains completely ignorant of time.

---

## 1. Siblings in the Moduli Space

`dao.space`, `dao.field`, and `dao.sql` are three sibling points observing the
same `dao.stream` substrate and persisting opaque coordinates in the same
`dao.jing`:

| Dimension | [`dao.space`](dao.space.md) — Tuple Space | [`dao.field`](dao.field.md) — Vector Field | `dao.sql` — Relational Point |
| :--- | :--- | :--- | :--- |
| **Observation algebra** | Exact positional unification | Metric proximity (`ℓ²` inner product) | Relational algebra (tables, bags, 3VL) |
| **Logic & equality** | 2VL; kind-strict `cbor/content=` | Continuous similarity / distance | 3VL (`NULL`/`UNKNOWN`); SQL numeric promotion |
| **Result multiplicity** | Sets (deduplicated) | Ranked top-k sequences | Bags (multisets), optional `DISTINCT` |
| **Native query surface** | `match`, `q` (Datalog), `pull` | `near` (k-NN / threshold) | `SELECT` / SQL:2011 (joins, aggregates, windows, CTEs) |
| **Coordinates in `dao.jing`** | Covered `EAVT`/`AEVT`/`AVET`/`VAET` B-trees | `d_k` coordinate tuples / ANN indexes | Materialized table / columnar / interval segments |
| **Primary strength** | Stigmergy, graph/EAV joins, code-as-data | Semantic / geometric search | Wide-entity queries, BI/OLAP, SQL tooling parity |

`dao.space` and `dao.sql` are **siblings, not layers**: `dao.sql` does not
compile into `dao.space.query/q` (which would lose bag semantics, 3VL, outer
joins, and range/columnar execution), and `dao.space` does not sit on top of
SQL tables. Both observe the same `[e a v t m]` datoms.

---

## 2. Architecture: Three Boundaries Mapped to SQL

`dao.sql` preserves Datomic's and `dao.space.md`'s three abstraction boundaries
over `dao.stream` and `dao.jing`:

```
  Writer (agent / transactor)
         │  appends [e a v t m] datoms / tx records
         ▼
     dao.stream  (pure syntax, single-writer append-only log)
         │
         ├───────────────────────────────┐
         ▼                               ▼
  dao.space.index                 dao.sql.index
  (observer: EAVT/AEVT/AVET/VAET) (observer: tables / columns / intervals)
         │  opaque blobs + manifest      │  opaque blobs + manifest
         ▼                               ▼
     dao.jing  (semantic-neutral content-addressed KV store)
         │                               │
         ▼                               ▼
  dao.space.query                 dao.sql.query
  (Peer: Datalog / match / pull)  (Peer: SQL / bags / 3VL / ranges)
```

1. **Write Path (`dao.stream`) — unchanged.**
   Every writer owns its single-writer `dao.stream`. No schema lock-in, no
   central SQL leader, and no write contention.
2. **Materialization (`dao.sql.index`) — observer role over `dao.stream.observer`.**
   The generic `dao.stream.observer` loop (`attach` / `observe-next` /
   `run-on-stream`) remains completely config-free and ignorant of every SQL
   index field. All statefulness lives in the `:consumer` slot owned by
   `dao.sql.index`, mirroring `dao.space.index`'s observer role
   (`docs/design/dao.space.index.as-observer.md`):
   - `sql-index/session` — construct initial consumer state with explicit
     `:mode` (`:resolved` | `:unresolved`), `:medium-class` (`:monotonic-t` |
     `:t-zero`, default `:monotonic-t`), `:ids` (`:unresolved` only),
     `:table-rules`, `:schema`, `:temporal` policy, and `:publication-policy`
     (`:branching-factor`, `:max-payload-bytes`).
   - `sql-index/fold-batch` — pure, atomic per-batch semantic fold of admitted
     `[e a v t m]` rows into persistent table structures; malformed input or
     same-`t` `m`-conflicts are recorded as monotonic `:rejected` + drainable
     `:defects` rather than head-of-line throwing.
   - `sql-index/publish` — emit only dirty `datoms` and table/index segment
     blobs in children-before-parent order, manifest last, obeying
     `:max-payload-bytes`.
   - `sql-index/drain` — clear drainable `:defects` and return
     `[state' defects]`, leaving monotonic `:rejected` untouched.
   - `sql-index/db-value` — expose the live persistent table structures as an
     immutable in-process query value for `dao.sql.query`.
   - `sql-index/coverage`, `sql-index/checkpoint`, `sql-index/restore` — the
     same verified-promotion and `:strong`-pinned resumption contract as
     `dao.space.index`, bound to `:mode`, `:medium-class`, `:schema-address`,
     `:table-rules-address`, and `:temporal-address` (§3.1).
3. **Storage (`dao.jing`) — deliberately dumb.**
   Materializes table segment blobs, secondary range-index nodes, and table
   manifests strictly by content hash (`:segment/sha256-...`). `dao.jing` never
   learns what a table, column, or SQL query is.
4. **Query Peer (`dao.sql.query`) — pure, in-process library.**
   Consumes explicitly supplied bounded sources:
   - an opened published SQL manifest (`open-published!` / `close-published!`),
   - a live observer `db-value`,
   - an in-process `relation` (direct n-tuple or `datoms(e, a, v, t, m)` table).

---

## 3. Projecting `[e a v t m]` into Table Structures (`dao.sql.index`)

Because `[e a v t m]` datoms carry no intrinsic table assignment, `dao.sql.index`
never guesses tables implicitly. Every batch passes through identity resolution
first, then through explicit table-mapping and temporal-valuation rules.

### 3.1 Identity Discipline and Checkpoint Binding (Before Projection)

Table rows are keyed by `_id = e`. On an `:unresolved` medium where per-batch
negative tempids repeat (`-16` in batch *n* and `-16` in batch *n*+1 are
distinct entities), projecting raw rows would silently merge unrelated entities.

`dao.sql.index` therefore enforces the exact identity discipline of
`dao.space.index.as-observer.md` §3.1 before any table projection runs:

- **Fixed mode at construction**: `:resolved` (media whose ids are already
  durable; allocates nothing) or `:unresolved` (media carrying per-batch
  negative tempids; allocates from `datom/first-user-id` upward via `:ids`
  `{:next-eid n :ownership :owned|:shared}`).
- **Disjoint id partition & mode matrix**: Applies the identical mode matrix
  over `e`, declared-ref `v` (per `:schema`), and `m` across tempids (`id < 0`),
  reserved ids (`0 ≤ id < datom/first-user-id`), and user-positive ids
  (`id ≥ datom/first-user-id`). Allocation in `:unresolved` mode runs in
  deterministic first-occurrence order (`e`, then declared-ref `v`, then `m`).
  Any matrix violation is an atomic whole-batch defect.
- **Resolved rows, resolution facts, and namespace reservation**: Both the
  `datoms(e, a, v, t, m)` relation and projected entity tables (`_id = e`)
  consume **resolved** rows only—so `datoms.e` and projected `_id` share one
  identity coordinate. For every tempid `τ` mapped to durable `δ` in batch *n*,
  the observer folds resolution facts (`[δ :dao.sql.index/batch n n default-op]`
  and `[δ :dao.sql.index/tempid τ n default-op]`) into its `datoms` tree so
  provenance queries work directly through `dao.sql.query`, while §3.2's
  load-bearing carve-out excludes them from user entity tables. Mirroring
  `dao.space.index.as-observer.md` §3.2's reservation of `:dao.space.index/*`,
  **a medium must not assert attributes in `:dao.sql.index/*`** (a contract on
  media).
- **Bound checkpoint and restore**: A checkpoint candidate captures
  `{:manifest-address :cursor :ids :batch :max-t :ingress-gaps :rejected :mode :medium-class :schema-address :table-rules-address :temporal-address}`.
  Promotion requires verifying the manifest and every reachable blob through
  the durable `dao.jing` read path, and refuses `:shared` allocators.
  `sql-index/restore` refuses any checkpoint whose `:mode`, `:medium-class`,
  `:schema-address`, `:table-rules-address`, or `:temporal-address` differs
  from the session being constructed, and restores persistent trees through a
  session-constructed `:strong` `kv-storage` (never the query read path's
  default eviction policy).

### 3.2 Table Assignment Rules and Namespace Carve-Outs

Three composable rules (explicitly configured in `:table-rules`):

1. **Raw datom table (always available)**: Every admitted, **resolved**
   `[e a v t m]` row (plus observer resolution facts in `:unresolved` mode)
   remains queryable in the canonical 5-column relation `datoms(e, a, v, t, m)`.
   Because `datoms.e` carries the same resolved entity id as projected `_id`,
   SQL joins between `datoms` and projected entity tables agree on both
   `:resolved` and `:unresolved` media (batch-local tempids are queried via
   `:dao.sql.index/tempid` resolution facts).
2. **Attribute-namespace projection**: Namespaced keywords `:ns/attr` map to
   table `ns` and column `attr`, keyed by resolved entity id `_id = e`. For
   example, `[42 :product/name "Widget" 1 1]` and `[42 :product/price 250 1 1]`
   fold into table `product`, row `{:_id 42, :name "Widget", :price 250}`.
3. **Explicit entity-type / predicate projection**: Entities carrying a
   declared discriminator (e.g., `[e :entity/type :order]`) or matching an
   explicit table spec project their configured attributes into a named table.
   An entity with attributes across multiple namespaces may project into
   multiple tables cleanly without duplicating the underlying datom stream.

**Explicit carve-outs (mandatory):**
- **Schema and observer-metadata namespaces are excluded from Rule 2**:
  Attributes in `:db/*` (in-stream schema axioms per `dao.space.schema.md`),
  `:dao.space.index/*`, and `:dao.sql.index/*` are **never** projected into
  user entity tables (`db`, `dao.space.index`, `dao.sql.index`) by Rule 2.
  They remain queryable through `datoms(e, a, v, t, m)` and may optionally be
  exposed through explicit system catalog views (e.g., `information_schema`).
- **Rule 3 discriminator carve-out**: Any attribute registered as a Rule 3
  discriminator (such as `:entity/type`) is **excluded** from Rule 2's
  namespace table by default (so `[e :entity/type :order]` does not create a
  spurious `entity` table alongside `order`), unless the table spec explicitly
  opts in to keeping it as a projected column on the target table.

### 3.3 Dynamic Columns, Sparsity, and Cardinality

- **Sparse, wide tables**: Tables require no upfront `CREATE TABLE` DDL. New
  attributes observed on the stream dynamically widen the table's column set;
  entities lacking a column evaluate that column as SQL `NULL`.
- **Dynamic column typing**: Because `[e a v t m]` values are dynamically typed
  unless constrained by `dao.space.schema`, columns store tagged/dynamic values
  (similar to SQLite and XTDB v2) rather than rejecting schema evolution. When
  `dao.space.schema` declares `:db/valueType`, columnar segments can pack
  homogeneous typed arrays for fast vectorized scans.
- **Cardinality-one vs. cardinality-many**:
  - Attributes declared `:db.cardinality/one` (or having a single live value)
    project as scalar column values; later transactions overwrite the current
    row version (and close `_system_to` in temporal mode).
  - Attributes declared `:db.cardinality/many` (or holding multiple live values
    for `[e a]`) project as a **typed array/list value** in the parent table
    (queried via SQL `UNNEST(...)` or array predicates), with an optional
    observer flag to also materialize a normalized child table `<table>_<attr>(_id, value)`.
- **Retractions**: Retracting `[e a v]` (`m = 0`, `:db/retract`) removes `v`
  from the entity's column (yielding `NULL` when no live value remains for that
  attribute, and removing the row from the current table view once no
  attributes of that table remain live on `e`).

### 3.4 Semantic Fold: Valuation, `t = 0` Media, and `m`-Conflicts

Because `dao.sql.index/fold-batch` materializes row state and `_system_to`
intervals during folding, it evaluates greatest-`t`-wins and `m = 0`
retractions per `[e a v]` as batches arrive (Decision 4). This defines clear
rules per medium class:

| `:medium-class` | `t` in rows | Current-state mode | Temporal modes (`:system-time` / `:bitemporal`) |
| :--- | :--- | :--- | :--- |
| **`:monotonic-t`** (transactor-written) | Writer-allocated, monotonic | Greatest-`t`-wins per `[e a v]`; `m = 0` retracts; same `[e a v t]` with differing `m` → **whole-batch defect** | Full `_system_from`/`_system_to` versioning (plus `_valid_from`/`_valid_to` when configured); same-`t` `m`-conflict → **whole-batch defect** |
| **`:t-zero`** (no writer-allocated `t`, all rows `t 0`) | Not meaningful | Assertion-only streams fold cleanly into current rows; an assert-then-retract on the same resolved `[e a v]` at `t 0` is a same-`t` `m`-conflict → **whole-batch defect** (loud, atomic, never silent merge) | **Refused at session construction** — `sql-index/session` throws when `:temporal` is `:system-time` or `:bitemporal` with `:medium-class :t-zero` (a composition needing transaction-time history must route through a transactor) |

In all cases, a conflicting batch leaves all table trees, `:ids`, and `:max-t`
unchanged, increments `:rejected`, appends one drainable defect event, and
advances `:batch` by one—matching `dao.space.index.as-observer.md` §2.2.
Specifically on `t 0` media, if batch *n* folds an assertion on `[e a v]` and
batch *n*+1 attempts a retraction on the same resolved `[e a v]` at `t 0`, batch
*n*+1 is rejected atomically while **the earlier assertion remains live in the
current table view**, with the partial state surfaced through monotonic
`:rejected` and `coverage` (never silently merged, consistent with
`dao.space.index`'s partial-index doctrine).

### 3.5 Persisted Manifest and Coordinates in `dao.jing`

Each publication writes immutable segment blobs followed by a plain-data
manifest:

```clojure
{:dao.sql/manifest-version 1
 :datoms-root :segment/sha256-...                   ; persistent B-tree of resolved [e a v t m] rows + resolution facts (serves datoms())
 :tables
 {"product" {:row-count 10420
             :columns {"_id"   {:type :long}
                       "name"  {:type :string}
                       "price" {:type :dynamic}}
             :primary-root :segment/sha256-...      ; B-tree keyed by (_id) current-state, (_id, _system_from) system-time, or (_id, _valid_from, _system_from) bitemporal
             :indexes {"price" :segment/sha256-...} ; optional secondary range B-trees
             :column-chunks [:segment/sha256-...]}  ; optional columnar blocks (Phase 3)
  ...}
 :branching-factor 512}
```

- **Lazy reads**: `dao.sql.query/open-published!` fetches only the manifest;
  queries fault only the B-tree pages (from `:datoms-root` for `datoms()` or
  from `:tables` for projected entity tables) or column chunks their predicates
  and selected columns touch.
- **Byte-budget compliance**: Reuses `dao.space.index`'s generic
  `publication-policy` (`:branching-factor` + `:max-payload-bytes`) so table
  segments work over the same bounded transports (including DHT/file stores).

### 3.6 Temporal and Bitemporal Projection (Optional)

- **Current-state mode (default)**: Each table holds live rows at the observer's
  cursor, matching `current-state-seq` semantics per `[e a v]`.
- **System-time mode**: Each versioned row carries `_system_from` (asserting
  `t`) and `_system_to` (retracting/superseding `t`, or `NULL`/∞ while live),
  enabling `FOR SYSTEM_TIME AS OF t` and `FOR SYSTEM_TIME BETWEEN t1 AND t2`
  without an eager full-stream walk.
- **Bitemporal mode (SQL:2011)**: When the observer is configured with valid-time
  attributes (e.g., `:db/validFrom`, `:db/validTo` or transaction metadata `m`),
  each versioned row carries all four temporal columns (`_system_from`,
  `_system_to`, `_valid_from`, `_valid_to`) and indexes intervals for
  `FOR VALID_TIME AS OF ...` and temporal joins.

---

## 4. The SQL Query Library (`dao.sql.query`)

### 4.1 Pure, Explicit-Source API

`dao.sql.query` mirrors `dao.space.query`'s ownership and purity guarantees
(illustrative API):

```clojure
(require '[dao.sql.query :as sql])

;; Query a live observer db-value or opened published SQL manifest
(sql/collect
  (sql/q "SELECT p.name, p.price
          FROM product p
          WHERE p.price >= ? AND p.price < ?
          ORDER BY p.price ASC
          LIMIT 20"
         db [100 350]))

;; Query raw [e a v t m] datoms directly without entity-table projection
(sql/collect
  (sql/q "SELECT d1.e, d1.v AS name, d2.v AS price
          FROM datoms d1
          JOIN datoms d2 ON d1.e = d2.e
          WHERE d1.a = ':product/name' AND d2.a = ':product/price'"
         datom-source))

;; Bounded execution (mirrors dao.space.query/q-with-state:
;; [st driver query & inputs] -> [st' result], result is nil when st' is terminal)
(let [[st' result] (sql/q-with-state st driver "SELECT p.name FROM product p" db)]
  (when-not (exec/terminal? st')
    (sql/collect result)))
```

Multi-source queries bind multiple databases explicitly (e.g., as named SQL
schemas/catalogs `{"s1" db1, "s2" db2}`, referenced as `s1.product JOIN
s2.inventory ...`). Independent streams are never implicitly merged, so equal
stream-local entity ids never collide silently.

### 4.2 Relational Semantics (Explicitly Distinct from `dao.space.query`)

| Semantic rule | `dao.space.query` (Datalog) | `dao.sql.query` (SQL) |
| :--- | :--- | :--- |
| **Multiplicity** | Sets (`add-distinct`) | Bags (`ALL` default; `DISTINCT` explicit) |
| **Missing value** | Absent tuple fails to unify (2VL) | `NULL` with 3VL (`TRUE`/`FALSE`/`UNKNOWN`) |
| **Equality** | Kind-strict `cbor/content=` (`1 ≠ 1.0`) | SQL equality with numeric promotion (`1 = 1.0`), `NULL = NULL` → `UNKNOWN`, `IS [NOT] DISTINCT FROM` |
| **Empty-group `SUM`/`AVG`** | `sum` folds from `0` | Returns `NULL` (`COUNT(*)` returns `0`) |
| **Ordering & slicing** | Unordered set | `ORDER BY` (with `NULLS FIRST`/`LAST`), `LIMIT`, `OFFSET` |

### 4.3 Execution Pipeline

Unlike `dao.space.query`'s nested-loop unification walk, `dao.sql.query` compiles
parsed SQL ASTs into a standard relational operator pipeline threaded through
the bounded-execution state (`dao.query.execution`):

1. **Scan**: Primary or secondary B-tree range scan via
   `dao.data.btree.cursor/start` using **both `:lower` and `:upper` bounds**
   (supporting `=`, `<`, `<=`, `>`, `>=`, `BETWEEN`, prefix `LIKE`, and indexed
   `ORDER BY`), columnar chunk scan, or bounded full scan for unindexed
   in-process `relation` sources.
2. **Filter**: 3VL predicate evaluation (discarding `FALSE` and `UNKNOWN`).
3. **Joins**: Hash join (equi-joins), merge join (sorted/indexed keys), and
   nested-loop join (theta/non-equi joins), supporting `INNER`, `LEFT`, `RIGHT`,
   `FULL OUTER`, `CROSS`, and semi/anti joins (`EXISTS`, `IN`, `NOT EXISTS`).
4. **Grouping & Windows**: Hash/sort aggregation (`GROUP BY`, `HAVING`,
   `COUNT(*)`, `COUNT(DISTINCT ...)`, `SUM`, `AVG`, `MIN`, `MAX`) and window
   functions (`OVER (PARTITION BY ... ORDER BY ...)`).
5. **CTEs & Recursion**: `WITH` and `WITH RECURSIVE` evaluated via fixed-point
   iteration over immutable tables (reusing the bounded termination discipline
   of `dao.space.query/rule-fixpoint`).
6. **Projection, Sort, Slice**: Column projection, `DISTINCT`, `ORDER BY`,
   `LIMIT`, `OFFSET`, and `UNION` / `UNION ALL` / `INTERSECT` / `EXCEPT`.

---

## 5. Shared Seams & Interoperability

1. **Zero-copy stream sharing**: `dao.space.index` and `dao.sql.index` attach
   independent cursors to the same `dao.stream`. Neither observer knows the
   other exists.
2. **Shared bounded execution (`dao.query.execution`)**: Extract
   `dao.space.query.execution` (or require it cleanly) so step units
   (`:scan-advance`, `:tree-step`, `:node-read`, `:output-row`, plus
   `:hash-probe`, `:sort-step`), `IDriver` deadlines, and `read-step` storage
   brackets are identical across Datalog and SQL.
3. **Shared B-tree range cursor**: `dao.data.btree.cursor/start` already
   supports `{:lower ... :upper ...}` bounds with `:inclusive?` flags. Both
   `dao.space.query` and `dao.sql.query` read persisted B-tree blobs through
   `dao.data.btree.storage/read-node-blob` inside `execution/read-step`.
4. **Cross-point composition**: Results from `dao.sql.query` are plain relation
   values (sequences of tuples/maps) that can be handed directly to
   `dao.space.query/relation` (or emitted onto a `dao.stream` for downstream
   interpreters) without erasing either point's semantics.
5. **Optional PostgreSQL wire edge (`dao.sql.pgwire`)**: Following the proposed
   `dao.stream.http.server` architecture (pure `.cljc` wire parser over thin
   raw-TCP host edges, as in `dao.stream.http.wire`), a PostgreSQL v3
   wire-protocol edge can expose `dao.sql.query` to `psql`, JDBC, Python, and
   BI tools without putting networking inside `dao.sql.query`.

---

## 6. Invariants

| Invariant | How `dao.sql` honours it |
| :--- | :--- |
| **Interpretation external to stream** | `dao.stream` carries `[e a v t m]` datoms; `dao.jing` stores opaque blobs. Neither knows about tables, columns, or SQL. |
| **No information lost (unitarity)** | Materialized table projections (including current-state overwrites and retractions) are derived views; the append-only `dao.stream` and `datoms(e, a, v, t, m)` retain every fact. |
| **No hidden global state** | Observer state, table manifests, and query execution state are explicit immutable values. No global catalog registry. |
| **No implicit control flow** | Table materialization happens only in `dao.sql.index/fold-batch` when driven by `dao.stream.observer/run-on-stream`. |
| **No callbacks** | `fold-batch` is a pure function `(consumer, batch) → consumer'`; cadence and driving belong to `dao.stream.observer/run-on-stream`, never registered callbacks. |
| **No shared mutable state** | Table trees are persistent `dao.data.btree` values; a shared `:ids` allocator is a value threaded serially by the composition, never a shared atom. |
| **Do not assume graphs** | The observer never infers tables, Rule 3 discriminators, or ref-ness from value shape; only the supplied `:table-rules` and `:schema` decide, and unconfigured shapes remain in `datoms(e, a, v, t, m)` only. |
| **No layer collapsing** | `dao.sql` is a sibling of `dao.space`, not a wrapper around `dao.space.query/q` and not a replacement for it. |
| **Explicit source boundaries** | Queries read only caller-named sources; independent streams are never implicitly merged. |
| **Explicit schema/table mapping** | Table projection rules and namespace carve-outs are declared explicitly; undeclared shapes remain queryable via `datoms(e, a, v, t, m)`. |

---

## 7. Phased Implementation Plan

### Phase 0 — Shared execution and range-scan seams
- Keep `dao.space.query.execution` clause-agnostic (optionally alias or
  relocate to `dao.query.execution` with a backwards-compatible shim).
- Wrap the existing dual-bound `dao.data.btree.cursor/start` (`:lower` and
  `:upper` with `:inclusive?` already implemented) in a shared scan helper
  threaded through `execution/read-step`.

### Phase 1 — Core SQL evaluator over direct relations and `datoms(e, a, v, t, m)`
- Implement pure `.cljc` SQL lexer/parser (core `SELECT` grammar) and logical
  planner in `dao.sql.parser` / `dao.sql.query`.
- Implement bag-oriented, 3VL relational operators: scan, filter, `INNER`/`LEFT`/`RIGHT`/`FULL`
  joins, `GROUP BY`/`HAVING`/aggregates, `DISTINCT`, `ORDER BY`, `LIMIT`/`OFFSET`,
  `UNION`/`UNION ALL`, and parameterized queries (`?`).
- Run directly over `relation` values and `datoms(e, a, v, t, m)`. Where a
  caller passes an existing `dao.space.index` covered B-tree source,
  `dao.sql.query` may optionally route `e`/`a`/`v` predicates through those
  B-trees (one-way dependency `dao.sql.query → dao.space.index`, never the
  reverse); unindexed bare `relation` sources fall back to full scans under the
  same bounded execution state.
- Validate 3VL, `NULL`, bag multiplicity, and numeric promotion against a
  focused subset of SQLite Logic Tests (SQLLogicTest).

### Phase 2 — `dao.sql.index` observer and projected entity tables
- Implement `dao.sql.index` as an observer consumer driven by
  `dao.stream.observer/run-on-stream` (`session`, `fold-batch`, `publish`,
  `drain`, `db-value`, `coverage`, `checkpoint`, `restore`) with the full
  §3.1 identity discipline (`:resolved` / `:unresolved`, mode matrix, `:strong`
  root pinning, verified checkpoint promotion bound to `:mode`,
  `:medium-class`, `:schema-address`, `:table-rules-address`, and
  `:temporal-address`) and §3.4 semantic fold (`m`/`t` resolution and
  `m`-conflict defects).
- Materialize both the resolved `datoms` B-tree (`:datoms-root`, including
  resolution facts so `datoms()` is served from published manifests as well as
  live `db-value`s) and namespace-/predicate-projected entity tables (honouring
  the §3.2 `:db/*` and observer-metadata carve-outs) as persistent B-trees in
  `dao.jing` with optional secondary range indexes.
- Composition test: attach `dao.space.index` and `dao.sql.index` to the **same**
  `dao.stream` of `[e a v t m]` datoms and verify equivalence between Datalog
  (`dao.space.query/q`) and SQL (`dao.sql.query/q`) over the same published
  `dao.jing` store, defined precisely as **set-equality after `ALL → DISTINCT`**,
  restricted to **non-`NULL` projections over kind-homogeneous columns**.

### Phase 3 — Full SQL parity and analytical coordinates
- Add `WITH` / `WITH RECURSIVE` CTEs, correlated subqueries (with
  decorrelation), window functions (`OVER (PARTITION BY ... ORDER BY ...)`),
  `UNNEST` for `:db.cardinality/many` array columns, and hash/merge joins.
- Add optional columnar chunk segments in `dao.sql.index` manifests for
  projection pushdown and fast analytical scans without changing SQL semantics.

### Phase 4 — SQL:2011 temporal / bitemporal queries and optional wire edge
- Add `_system_from`/`_system_to` (from `t` and retractions) and optional
  `_valid_from`/`_valid_to` interval indexing in `dao.sql.index`, plus
  `FOR SYSTEM_TIME` and `FOR VALID_TIME` syntax in `dao.sql.query`.
- Build an optional `dao.sql.pgwire` transport edge over `dao.stream` TCP
  sockets so standard PostgreSQL clients (`psql`, JDBC, Python) can query
  published `dao.jing` manifests.

---

## 8. Open Questions

1. **Where should table-mapping rules live?** Supplied as observer config (like
   `dao.space.index`'s `:schema`), stored as in-stream metadata datoms (like
   `dao.space.schema`'s `:db/*` axioms), or both (in-stream declarations
   overridable by observer config)?
2. **Row B-trees vs. columnar chunks in Phase 2?** Starting Phase 2 with
   persistent `dao.data.btree` row tables reuses `dao.data.btree` immediately
   and makes incremental `fold-batch` straightforward; columnar chunks can
   arrive in Phase 3 as an alternative coordinate in the same manifest.
3. **Numeric promotion vs. `dao.jing.cbor` exact carriers.** `dao.space.query`
   refuses non-host numeric carriers in `host-arithmetic`. `dao.sql.query` must
   decide whether SQL arithmetic promotes exact decimals/rationals through a
   portable exact-arithmetic path or coerces to `double` with explicit SQL
   `CAST` rules.
4. **Cross-stream SQL joins and entity identity.** Mirrors `dao.space.index`'s
   open question: stream-local `_id` values from independent writers are not
   comparable across streams unless joined through content-addressed or
   natural-key values.
5. **Controlled-mode execution (`Shibi` / `dao.lease`).** Because `dao.sql.query`
   is pure and threads `dao.query.execution`, a SQL query plan can run as a
   governed, fuel-metered interpreter in controlled mode—exact capability
   attenuation over table/column policies is deferred with `dao.space.security.md`.

---

## Appendix A. Review findings and their resolution

Round 1 (`collab/dao-sql/1797359268286-architect-review-dao-sql.deepseek-v4-pro.findings.md`, Lead System Architect — `deepseek-v4-pro`), ruling: *Request changes before Phase 2, approve Phases 0–1 with P3 wording fixes*. All 11 findings resolved in rev 2:

| Sev | Finding | Resolution |
| :--- | :--- | :--- |
| **P1** | Identity resolution unspecified for `_id = e` keying over `:unresolved` media; checkpoint/restore lacked `:table-rules`/`:temporal` hash binding | Added §3.1: adopts sibling `:resolved`/`:unresolved` mode matrix, deterministic `:ids` allocation, resolved-rows-only projection, and binds checkpoint/restore to `:mode`, `:schema-address`, `:table-rules-address`, and `:temporal-address` (refusing `:shared` allocators) |
| **P2** | Unqualified Rule 2 would project `:db/*` schema rows, observer metadata (`:dao.space.index/*`, `:dao.sql.index/*`), and Rule 3 discriminators into user tables | Added explicit carve-outs in §3.2 excluding `:db/*` and observer-metadata namespaces from Rule 2 and excluding Rule 3 discriminators from Rule 2 by default |
| **P2** | Semantic fold (`m`/`t` resolution) diverges from `dao.space.index`'s payload-agnostic fold, and `t 0` / `m`-conflict behaviour was undefined | Added Decision 4 and §3.4 stating the semantic-fold divergence explicitly, defining same-`t` `m`-conflicts as atomic whole-batch defects, and restricting temporal modes to writer-allocated monotonic `t` media |
| **P3** | Phase 0 wording implied adding `:lower`/`:upper` bounds that `cursor/start` already implements | Reworded Phase 0 to wrap the existing dual-bound `cursor/start` |
| **P3** | `sql-index/drain` appeared in Phase 2 but was missing from §2 | Added `sql-index/drain` to §2 |
| **P3** | `sql/q-with-state` sketch lacked signature and `[st' result]` return shape | Aligned §4.1 sketch with `dao.space.query/q-with-state` signature and `[st' result]` contract |
| **P3** | Phase 2 Datalog-vs-SQL "equivalent answers" was undefined under bags/3VL/promotion | Scoped Phase 2 test to set-equality after `ALL → DISTINCT` over non-`NULL`, kind-homogeneous projections |
| **P3** | §6 Invariants omitted unitarity ("no information lost") for derived table projections | Added the *No information lost (unitarity)* row to §6 |
| **P3** | Seam 5 cited `dao.stream.http.server` as existing rather than proposed | Reworded Seam 5 to cite the *proposed* `dao.stream.http.server` architecture |
| **P3** | "stateful `dao.stream.observer`" wording could imply state lives in the generic observer loop | Reworded §2 to clarify that `dao.stream.observer` stays config-free and state lives in `dao.sql.index`'s `:consumer` slot |
| **P3** | Phase 1 reuse of `dao.space.index` B-trees omitted dependency direction and bare-`relation` fallback | Stated one-way dependency (`dao.sql.query → dao.space.index`) and bounded full-scan fallback for unindexed relations |

Round 2 (`collab/dao-sql/1797360376580-architect-review-dao-sql-r2.deepseek-v4-pro.findings.md`, Lead System Architect — `deepseek-v4-pro`), ruling: **APPROVE** (all 11 Round 1 findings confirmed resolved). Six trailing P3 precision items folded after approval:

| Sev | Finding | Resolution |
| :--- | :--- | :--- |
| **P3** | §3.4 residual state after `t 0` assert-then-retract defect unspecified; temporal-over-`t 0` rejection mechanism ambiguous | §3.4 states explicitly that the earlier assert stays live while `:rejected`/`coverage` records the partial index, and pins temporal-over-`t 0` rejection to a throw at `sql-index/session` construction |
| **P3** | §6 Invariants omitted *No callbacks* and *No shared mutable state* | Added both rows to §6 |
| **P3** | `datoms()` row identity unspecified relative to projected `_id` on `:unresolved` media | §3.1 and §3.2 Rule 1 specify that `datoms(e, a, v, t, m)` exposes the same **resolved** rows as projected tables |
| **P3** | Storage location of resolution facts unspecified and `:dao.sql.index/*` media-reservation contract omitted | §3.1 specifies that resolution facts fold into the observer's `datoms` tree (carved out of user entity tables by §3.2) and states the `:dao.sql.index/*` media-reservation contract |
| **P3** | Checkpoint binding field names differed across §2, §3.1, and Phase 2 | Unified on `:mode`, `:schema-address`, `:table-rules-address`, and `:temporal-address` across §2, §3.1, and Phase 2 |
| **P3** | §3.5 manifest `:primary-root` comment omitted the system-time keying | Named all three keyings: `(_id)` current-state, `(_id, _system_from)` system-time, and `(_id, _valid_from, _system_from)` bitemporal |

Round 3 (`collab/dao-sql/1797362762587-architect-review-dao-sql-r3.deepseek-v4-pro.findings.md`, Lead System Architect — `deepseek-v4-pro`), ruling: **APPROVE** (all 6 Round 2 P3s confirmed resolved). Three trailing P3 precision items folded after approval:

| Sev | Finding | Resolution |
| :--- | :--- | :--- |
| **P3** | §3.4 construction-time refusal referenced a medium declaration not defined in §2's `sql-index/session` inputs | Added `:medium-class` (`:monotonic-t` \| `:t-zero`, default `:monotonic-t`) to `sql-index/session`, bound it in checkpoints/restore (§2, §3.1, Phase 2), and restated §3.4's refusal against `:medium-class :t-zero` |
| **P3** | §6 Invariants omitted the 6th non-negotiable invariant (*Do not assume graphs*) | Added the *Do not assume graphs* row to §6 |
| **P3** | Published manifest (§3.5) and Phase 2 lacked a publication coordinate for the `datoms()` tree (including resolution facts) | Added top-level `:datoms-root` to the §3.5 manifest, updated `open-published!` lazy-read text, and added `:datoms-root` to Phase 2 materialization |
