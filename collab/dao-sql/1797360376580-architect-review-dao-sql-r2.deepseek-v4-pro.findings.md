Created-GMT: 2026-12-15 18:46 GMT
Created-Local: 2026-12-16 01:46 Asia/Ho_Chi_Minh
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)
Completed-GMT: 2026-12-15 18:46 GMT
Completed-Local: 2026-12-16 01:46 Asia/Ho_Chi_Minh

# Task: Architecture review, round 2 — docs/design/dao.sql.md rev 2

Role: Lead System Architect

Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-16 01:40 Asia/Ho_Chi_Minh | Status: active | Rationale: Round 2 re-review of the rev 2 document that resolves Round 1 findings (collab/dao-sql/1797359268286-architect-review-dao-sql.deepseek-v4-pro.findings.md).

Written directly by the interactive seat per the user's dispatch; no
`.prompt.md` or `.stdout.log` artifacts exist for this round (no CLI
dispatch, no capture). Read-only review; no files edited. Rev 1 artifact is
immutable and untouched; this is a new round.

---

# Round 2 Architecture Review — `dao.sql.md` (The Relational Point), rev 2

Scope: re-review of the rev 2 document (433 → 543 lines) against the same
basis as Round 1. Verification is two-fold: (a) each Round-1 finding checked
against the new text, and (b) the new §3.1/§3.2/§3.4 and Decision 4 checked
for internal consistency and for new defects. The new §4.1 `q-with-state`
mirror claim was verified against code: `src/cljc/dao/space/query.cljc`
docstring `[st driver query & inputs]` → `[state result]`, "result … is nil
once the state is terminal" — the rev 2 sketch matches verbatim, and
`exec/terminal?` exists (used throughout `query.cljc`).

## Round 1 resolution check — all 11 findings resolved

| # | Round 1 finding | Status | Evidence in rev 2 |
| :-- | :--- | :--- | :--- |
| P1 | Identity resolution unspecified for `_id = e` keying; checkpoint lacked `:table-rules` binding | **Resolved** | §3.1 (`dao.sql.md:185-216`): sibling mode matrix and deterministic `:ids` allocation adopted, projection restricted to resolved rows, checkpoint binds `:mode`/`:schema-address`/`:table-rules-address`/`:temporal-address`, refuses `:shared`, `:strong` restore path |
| P2 | Unqualified Rule 2 would project `:db/*`, observer metadata, and discriminators into user tables | **Resolved** | §3.2 carve-outs (`dao.sql.md:234-245`): `:db/*`, `:dao.space.index/*`, `:dao.sql.index/*` excluded from Rule 2; Rule 3 discriminators excluded from Rule 2 by default with explicit opt-in |
| P2 | Semantic-fold divergence from `dao.space.index` and undefined `t 0`/`m`-conflict behaviour | **Resolved** | Decision 4 (`dao.sql.md:62-72`) states the divergence; §3.4 (`dao.sql.md:270-284`) defines per-medium-class valuation, atomic whole-batch `m`-conflict defects, temporal modes rejected over `t 0` media |
| P3 | Phase 0 implied adding bounds `cursor/start` already implements | **Resolved** | Phase 0 (`dao.sql.md:448-450`) wraps the existing dual-bound cursor |
| P3 | `sql-index/drain` missing from §2 | **Resolved** | §2 (`dao.sql.md:159-160`) |
| P3 | `q-with-state` sketch lacked signature/return contract | **Resolved** | §4.1 (`dao.sql.md:355-359`); code-verified match (see scope note) |
| P3 | Phase 2 "equivalent answers" undefined under bags/3VL | **Resolved** | Phase 2 (`dao.sql.md:478-482`): set-equality after `ALL → DISTINCT`, non-`NULL`, kind-homogeneous projections |
| P3 | §6 Invariants omitted unitarity | **Resolved** | §6 (`dao.sql.md:434`): *No information lost (unitarity)* row |
| P3 | Seam 5 cited `dao.stream.http.server` as existing | **Resolved** | Seam 5 (`dao.sql.md:421-425`) cites the *proposed* architecture and `dao.stream.http.wire` |
| P3 | "stateful `dao.stream.observer`" wording | **Resolved** | §2 (`dao.sql.md:143-148`): observer *role*; generic loop config-free, state in the `:consumer` slot |
| P3 | Phase 1 reuse omitted dependency direction and bare-`relation` fallback | **Resolved** | Phase 1 (`dao.sql.md:458-463`) and pipeline step 1 (`dao.sql.md:386-387`): one-way `dao.sql.query → dao.space.index`, bounded full-scan fallback |

The Appendix A table (`dao.sql.md:527-543`) accurately records these 11
findings and their resolutions.

## New findings in rev 2 (all P3 — precision items; none gate Phases 0–1)

| Sev | Location | Finding / evidence | Recommended correction |
| :-- | :--- | :--- | :--- |
| **P3** | `docs/design/dao.sql.md:280-284` | **§3.4 residual semantics on `t 0` media are incomplete.** An assert folded cleanly in batch *n* followed by its retract in batch *n*+1 (same `[e a v]`, `t 0`) defects out batch *n*+1 atomically — but the earlier assert batch remains folded, so the asserted value stays live in the current table view with the partial state visible only through `:rejected`/`coverage`, never through the query value. Also "session construction **or** fold rejects temporal modes over `t 0`-only media" leaves the rejection mechanism ambiguous (construction throw vs per-batch defect vs terminal status). | State the residual explicitly: the earlier assert remains current, the index is partial per `:rejected` (consistent with the sibling's partial-index doctrine). Pick one rejection mechanism for temporal-over-`t 0` and name it (construction throw, matching "fixed mode at construction"). |
| **P3** | `docs/design/dao.sql.md:431-439` | **§6 invariant table omits two of the six non-negotiable invariants** the sibling table covers: *No callbacks* and *No shared mutable state*. Neither is violated by the design (`fold-batch` is a pure function; trees are persistent `dao.data.btree` values, allocator a value threaded serially), but the table is the doc's claim of completeness. | Add the two rows: the driver is `run-on-stream`, not callbacks; persistent structure + threaded-value allocator, no shared mutable state. |
| **P3** | `docs/design/dao.sql.md:222-223` vs `204-208` | **`datoms()` row identity is unspecified relative to projected tables.** Rule 1 says *every admitted* row remains queryable in `datoms(e, a, v, t, m)`; §3.1 says *projection consumes resolved rows only*. If `datoms()` exposes rows with negative tempids (pre-resolution), then `datoms.e` and projected `_id` are two different identity spaces and a SQL join between the raw table and a projected table silently misses tempids on `:unresolved` media. | State that `datoms()` exposes the same **resolved** rows the fold holds (tempids only via resolution facts / system catalog views), so `e` and `_id` are one coordinate. |
| **P3** | `docs/design/dao.sql.md:205-208` | **Where resolution facts live is unspecified.** "recorded … in the observer's own metadata log/table" could mean the same trees as projections (sibling §3.2 folds them into its own trees) or a separate log with its own query path — which decides whether provenance queries (`[?e :dao.sql.index/batch ?n]`) work through `dao.sql.query`, and whether the §3.2 carve-out is load-bearing or defensive. The sibling's medium-reservation contract (`a medium must not assert :dao.space.index/*`) is also not restated for `:dao.sql.index/*`. | Specify: resolution facts fold into the same trees (carved out by §3.2), or name the separate log and its query path. Restate the media-reservation contract for `:dao.sql.index/*`. |
| **P3** | `docs/design/dao.sql.md:165-166` vs `209-216` vs `471-473` | **Checkpoint binding terminology differs across the doc.** §2 says "`:table-rules` and `:temporal` configuration hashes"; §3.1 candidate fields are `:schema-address` / `:table-rules-address` / `:temporal-address`; Phase 2 says "`:mode`, `:schema`, `:table-rules`, and `:temporal` hashes". | Unify: one term (content `-address` fields, which *are* the hashes) and one bound-set enumeration across §2, §3.1, and Phase 2. |
| **P3** | `docs/design/dao.sql.md:298` | **Manifest keying comment omits the system-time variant.** The comment names `(_id)` and `(_id, _valid_from, _system_from)` only; the plain system-time mode keyed `(_id, _system_from)` (without valid-time) is the middle case. | Name all three keyings in the comment: `(_id)` current-state, `(_id, _system_from)` system-time, `(_id, _valid_from, _system_from)` bitemporal. |

## Confirmed properties (passed review, round 2)

- Round 1 P1/P2 are genuinely closed: identity discipline is adopted by
  reference to the sibling's mode matrix rather than restated, and the
  checkpoint/restore contract now fully binds to content (config addresses)
  and refuses `:shared` allocators — the verified-promotion and `:strong`
  discipline match `dao.space.index.as-observer.md` §4.
- The semantic-fold divergence is now *stated*, not hidden: Decision 4 names
  the payload-agnosticism boundary it crosses and why, and §3.4's
  medium-class table assigns loud, atomic semantics consistent with the
  sibling's partial-index doctrine.
- The carve-outs close the projection leak completely, including the Rule 3
  discriminator double-projection case.
- No new invariant violations, no layer collapse, no hidden state, no
  implicit control flow introduced by the rev 2 changes; the §4.1
  `q-with-state` mirror is verified against the implementation, not merely
  asserted.

## Ruling

**APPROVE.** All 11 Round-1 findings are resolved as claimed. The six new
P3 findings are precision items that do not block Phase 0–1 implementation
and may be folded after approval, matching the standing practice for
trailing P3s. The design in rev 2 is consistent with `datom.world.md`'s
axioms, `dao.space`'s sibling doctrine, and the observer/execution
implementation as it exists today.

## Artifact provenance and filing

- Filed in the existing `collab/dao-sql/` topic; rev 1 artifact
  (1797359268286-…) is immutable and untouched.
- Left untracked per the Artifact protocol; not committed, not staged, no
  files outside `collab/dao-sql/` modified.