Created-GMT: 2026-12-15 18:26 GMT
Created-Local: 2026-12-16 01:26 Asia/Ho_Chi_Minh
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)
Completed-GMT: 2026-12-15 18:26 GMT
Completed-Local: 2026-12-16 01:26 Asia/Ho_Chi_Minh

# Task: Architecture review of docs/design/dao.sql.md (The Relational Point)

Role: Lead System Architect

Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-16 01:15 Asia/Ho_Chi_Minh | Status: active | Rationale: Initial architecture review of the dao.sql design plan, invoked from the interactive seat.

Written directly by the interactive seat per the user's dispatch; no
`.prompt.md` or `.stdout.log` artifacts exist for this round (no CLI
dispatch, no capture). Read-only review; no files edited.

---

# Architecture Review — `dao.sql.md` (The Relational Point)

Scope: read-only review of `docs/design/dao.sql.md` against
`docs/design/datom.world.md`, the sibling design docs, and the actual
implementation (execution kernel, observer, btree cursor, query peer, cbor,
datom). The core theses — a third point in the moduli space, sibling observers
over one stream, pure embedded Peer, shared bounded execution — are sound and
correctly grounded in doctrine. The findings below are two specification gaps
(P1/P2) that Phase 2 cannot start without, and a set of wording/precision
defects (P3).

## Findings

| Sev | Location | Finding / evidence | Recommended correction |
| :-- | :--- | :--- | :--- |
| **P1** | `docs/design/dao.sql.md:135-138,176-184` | **Identity resolution is unspecified, but `_id = e` keying is correctness-critical.** The design claims `dao.sql.index` mirrors the sibling observer's `session`/`:resolved`/`:unresolved`/checkpoint contract, yet never specifies the identity discipline from [`dao.space.index.as-observer.md:271-330`](../design/dao.space.index.as-observer.md) — the `:ids` allocator, the mode matrix over `e`/declared-ref `v`/`m`, resolution facts, and batch ordinals. In `:unresolved` mode, per-batch tempids repeat (`-16` in batch N+1 is a *different* entity), and table rows keyed by `_id = e` would silently merge unrelated entities — the exact silent-wrong-data case the sibling §3.1 exists to prevent. Checkpoint/restore is claimed "same contract" but there is no `:schema-hash` analog (`:table-rules` hash) binding resumption. | Add an identity subsection: table projection consumes **resolved** rows only (`_id` from the shared/owned allocator), resolution facts are excluded from projection (see P2), and `restore` refuses a checkpoint whose `:table-rules`/`:schema` hash differs — mirrored from sibling §3.1/§4.2. Until then, state that entity-table projection is correct only over `:resolved` media. |
| **P2** | `docs/design/dao.sql.md:176-184` | **Rule 2 as written constitutes observer-internal namespaces as tables.** "Namespaced keywords `:ns/attr` map to table `ns`" is unqualified, so in-stream `:db/*` schema axioms (`[se :db/valueType …]`, `dao.space.schema.md:142-165`) project into a table named `db`, the sibling's observer-emitted resolution facts (`:dao.space.index/*`, `as-observer.md:336-351`) project into `dao.space.index`, and the discriminator row `[e :entity/type :order]` lands both in an `entity` table (rule 2) and in `order` (rule 3). None is stated. | State the carve-outs explicitly: schema namespaces and observer-metadata namespaces are excluded from rule 2 (or named as first-class tables, as a stated decision); state whether the discriminator attribute itself is a projected column of its namespace table. |
| **P2** | `docs/design/dao.sql.md:204-207,239-242` | **The index fold interprets `m` and `t`, a deliberate divergence from the sibling's payload-agnostic fold, and the t-0 case is undefined.** Deriving `_system_to` from "retractions" requires the fold to resolve `m=0` retracts (`datom.md:198`) and greatest-t-wins per `[e a v]` — valuation `dao.space.index` deliberately leaves to the read side (`as-observer.md` decision 6, §2.3). And on media without writer-allocated `t` (all rows `t 0`), assert-then-retract is an `m`-conflict the sibling documents as a query-time throw. dao.sql never says which media get temporal/current semantics, or whether a conflicting batch is a defect or a throw. | State the divergence explicitly: `dao.sql.index/fold-batch` is a *semantic* fold (reads namespaces for table rules, resolves `m`/`t` for row versioning) — its "mirroring" of the sibling extends to mechanics, not to payload-agnosticism. Define the t-0/`m`-conflict case per sibling §2.3 (defect, loud, never silent merge). |
| **P3** | `docs/design/dao.sql.md:331-334` vs `363-367` | Seam 3 says `cursor/start` "already supports" `{:lower … :upper}` bounds (verified true, `src/cljc/dao/data/btree/cursor.cljc:127-158`), but Phase 0 says to "add a … helper … supporting both `:lower` and `:upper` bounds with `:inclusive?` flags" — implying new capability. | Reword Phase 0: wrap the existing dual-bound cursor in a shared scan helper; bounds already exist. |
| **P3** | `docs/design/dao.sql.md:136-149` vs `382-386` | `drain` appears in Phase 2's API list but is missing from §2's enumeration of `sql-index/*`. | Add `sql-index/drain` to §2. |
| **P3** | `docs/design/dao.sql.md:278` | The `sql/q-with-state` sketch gives no argument order or return shape (`[state' result]`?), though it names an API that must thread execution state. `dao.space.query/q-with-state` exists (`src/cljc/dao/space/query.cljc:2690`); the sketch should match its signature or be marked a sketch. | Align the sketch with `q-with-state`'s actual signature, or mark it illustrative. |
| **P3** | `docs/design/dao.sql.md:389-392` | Phase 2's acceptance test "verify equivalent answers between Datalog … and SQL" is undefined under bag vs set multiplicity and 3VL: `SUM` of empty group differs, `NULL` rows differ, numeric promotion differs (`1 = 1.0`). | Name the equivalence relation: set-equality after `ALL→DISTINCT`, restricted to non-NULL projections over kind-homogeneous columns. |
| **P3** | `docs/design/dao.sql.md:349-357` | The invariants table omits the unitarity basis for current-state projections: superseded values and retracted facts leave the materialized tables while every fact remains in the stream and the always-available `datoms()` table — the `datom.world.md:107` "derive, don't persist / facts may be dropped only because the source remains" rule. | One row: "No information lost — table projections are derived views; the append-only stream and `datoms(e,a,v,t,m)` retain every fact." |
| **P3** | `docs/design/dao.sql.md:339-343` | Seam 5 cites `dao.stream.http.server`'s architecture as precedent; that server design is "Status: Proposed" and no `dao.stream.http.server` namespace exists (only the `http/wire` parser, boundary, and host edges exist today). | Cite it as a *proposed* architecture the pattern of which pgwire would follow. |
| **P3** | `docs/design/dao.sql.md:132` | "stateful `dao.stream.observer`" heading can be read as the config/state living in the generic observer; the generic `dao.stream.observer` is config-free (`attach`/`observe-next`/`run-on-stream` only) and all statefulness lives in the index side (`src/cljc/dao/space/index.cljc:953+`, which is also how the sibling note words it: "a role `dao.space.index` plays when so driven, not a module"). | Borrow the sibling's exact wording so implementers keep the generic loop ignorant of every index field. |
| **P3** | `docs/design/dao.sql.md:375-377` | Phase 1's reuse of `dao.space.index` covered B-trees for `e/a/v` predicates is a good cross-point move, but the resulting sibling dependency direction (`dao.sql.query → dao.space.index`) is unstated, and the scan fallback for bare `relation` sources (no published index) isn't named. | State the dependency direction and that no-index sources fall back to full scans under the same bounded execution state. |

## Confirmed properties (passed review)

- **Sibling point, not a mode**: bag semantics, 3VL, numeric promotion, and table projection are genuinely distinct observation-semantics; decision 1 matches `dao.space.md`'s moduli-space doctrine verbatim in spirit.
- **One write stream, independent materializations**: matches the peer-observers commitment; no writer coupling, no dual writes. `dao.jing` stays semantically ignorant of tables/columns/time (verified: opaque payloads, strict content addressing).
- **Pure, stateless Peer**: the ownership mirror to `dao.space.query` is accurate — `open-published!`/`close-published!`, `relation`, and `q-with-state` all exist with the "opens nothing, closes nothing, owns no durable state" contract the design claims.
- **Shared bounded execution**: verified `dao.space.query.execution` is clause-agnostic (`IDriver`, `step-units`, `phases`, `read-step`, `charge` all present; no Client option, no Datalog clause). Staging the `dao.query.execution` extraction behind "both consumers exist" with a backwards-compatible shim is the right sequence.
- **Kind-strict equality boundary is real**: `dao.jing.cbor/content=` is kind-strict (`1 ≠ 1.0`, `1.0M ≠ 1.00M`), so Open Question 3 (SQL promotion vs exact carriers) is correctly framed as a genuine decision rather than waved away.
- **Invariants §6**: no hidden global state, no implicit control flow (materialization only in `fold-batch` under `run-on-stream`), no layer collapsing, explicit source boundaries, explicit table mapping — all consistent with the six invariants, subject to the P2 valuation-divergence note.
- **Temporal as coordinates, not storage mandate**: `t`-derived `_system_*` and optional valid-time attributes correctly keep `dao.jing` time-ignorant.
- **Deferred work is properly separated** from the design: numeric promotion (OQ3), cross-stream identity (OQ4), and controlled-mode metering (OQ5) are implementation/design decisions deliberately deferred, not defects.

## Ruling

**Request changes before Phase 2, approve Phases 0–1 as written (with the P3 wording fixes).** The P1 identity finding is the showstopper: entity-table projection over `:unresolved` media without the sibling's allocation/resolution discipline produces silent entity merging, which the architecture treats as the cardinal sin. The P2 carve-out and valuation-divergence findings should be resolved in the same edit since both rewrite §3's projection rules. The design is otherwise a faithful, well-grounded instantiation of "one stream, many interpretations" — the first draft's failure mode is under-specifying exactly the parts where `dao.sql.index` *diverges* from the sibling observer it claims to mirror.

## Artifact provenance and filing

- Filed under the new durable topic `collab/dao-sql/`, following the subsystem dots→dashes folder convention (`dao.space` → `collab/dao-space/`, `dao.jing` → `collab/dao-jing/`). `dao.sql` is not yet registered in `src/dev/subsystems.edn` (design-stage subsystem); no existing topic folder fit (the `dao-space` folder belongs to the dao.space subsystem, and this doc defines dao.sql as its sibling, not its part).
- Left untracked per the Artifact protocol; not committed, not staged, and no file outside `collab/dao-sql/` was created or modified.