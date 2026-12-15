Created-GMT: 2026-12-15 19:26 GMT
Created-Local: 2026-12-16 02:26 Asia/Ho_Chi_Minh
Coding-Agent: interactive
Session-ID: not-applicable (interactive seat)
Completed-GMT: 2026-12-15 19:26 GMT
Completed-Local: 2026-12-16 02:26 Asia/Ho_Chi_Minh

# Task: Architecture review, round 3 — docs/design/dao.sql.md rev 3

Role: Lead System Architect

Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-16 02:20 Asia/Ho_Chi_Minh | Status: active | Rationale: Round 3 re-review of the rev 3 document that folds the six trailing Round 2 P3 findings (prior rounds: 1797359268286-…, 1797360376580-…).

Written directly by the interactive seat per the user's dispatch; no
`.prompt.md` or `.stdout.log` artifacts exist for this round (no CLI
dispatch, no capture). Read-only review; no files edited. Rev 1 and rev 2
artifacts are immutable and untouched; this is a new round.

---

# Round 3 Architecture Review — `dao.sql.md` (The Relational Point), rev 3

Scope: re-review of the rev 3 document (543 → 573 lines) that folds the six
trailing Round 2 P3 findings after the Round 2 APPROVE. Verification: (a)
each Round 2 P3 checked against the new text, (b) the folded changes checked
for internal consistency and new defects. No new code claims were introduced
that require re-verification against the implementation; the Round 2
code-verified seams (`q-with-state` mirror, `cursor/start` dual bounds,
observer split) are untouched.

## Round 2 resolution check — all six P3s resolved

| # | Round 2 finding | Status | Evidence in rev 3 |
| :-- | :--- | :--- | :--- |
| 1 | §3.4 residual state after `t 0` assert-then-retract unspecified; temporal-over-`t 0` rejection mechanism ambiguous | **Resolved** | `dao.sql.md:296-301` states the earlier assert stays live with partial state in `:rejected`/`coverage`; `dao.sql.md:291` pins rejection to a throw at `sql-index/session` construction |
| 2 | §6 omitted *No callbacks* and *No shared mutable state* | **Resolved** | `dao.sql.md:454-455`: both rows added |
| 3 | `datoms()` identity unspecified relative to projected `_id` on `:unresolved` media | **Resolved** | `dao.sql.md:204-207` and `dao.sql.md:228-234`: `datoms()` and projected tables consume the same resolved rows; tempids reachable via resolution facts |
| 4 | Resolution-facts storage location and `:dao.sql.index/*` media reservation unspecified | **Resolved** | `dao.sql.md:207-214`: facts fold into the observer's `datoms` tree; reservation stated as a contract on media |
| 5 | Checkpoint binding field names differed across §2/§3.1/Phase 2 | **Resolved** | `dao.sql.md:163-166`, `215-222`, `491-492`: unified on `:mode`, `:schema-address`, `:table-rules-address`, `:temporal-address` |
| 6 | Manifest `:primary-root` comment omitted the system-time keying | **Resolved** | `dao.sql.md:315`: all three keyings named |

The Appendix A Round 2 table (`dao.sql.md:564-573`) accurately records these
six findings and their resolutions.

## New findings in rev 3 (all P3 — precision items; none gate any phase)

| Sev | Location | Finding / evidence | Recommended correction |
| :-- | :--- | :--- | :--- |
| **P3** | `docs/design/dao.sql.md:291` vs `149-152` | **The construction-time refusal references a "medium declaration" the session surface never defines.** §3.4 says `sql-index/session` throws when a temporal mode is requested "over a non-monotonic (`t 0`) medium declaration" — but §2's session fields (`:mode`, `:ids`, `:table-rules`, `:schema`, `:temporal`, `:publication-policy`) contain no medium-class declaration, so the throw's precondition is not named anywhere. | Add an explicit medium-class input to `sql-index/session` (e.g. `:medium-class` `:monotonic-t` l `:t-zero`, or fold it into the `:temporal` policy value) and restate §3.4's refusal against that field. |
| **P3** | `docs/design/dao.sql.md:448-459` | **§6 still omits one of the six non-negotiable invariants: *Do not assume graphs*.** Round 2 finding #2 added *callbacks* and *shared mutable state*; the sixth invariant (no assumed graphs: table assignment, Rule 3 discriminators, and ref-ness come only from `:table-rules`/`:schema`, never inferred from value shape) was missed in that round and remains absent, although §3's opening already states the behavior for tables. | Add the row: the observer never infers tables, discriminators, or refs — only the supplied `:table-rules` and `:schema` decide; unconfigured shapes remain in `datoms()` only. |
| **P3** | `docs/design/dao.sql.md:207-210` vs `308-320` vs `486-494` | **The resolution-fact `datoms` tree has no publication coordinate.** §3.1 folds resolution facts into "its `datoms` tree" so provenance queries "work directly through `dao.sql.query`", and §3.2 Rule 1 holds `datoms()` "always available" — but §3.5's manifest carries only per-table roots (`:primary-root`, `:indexes`, `:column-chunks`) plus `:branching-factor`, and Phase 2 names only entity-table materialization. Nothing says how `datoms()` (including resolution facts) is served from a **published** manifest via `open-published!`, as opposed to a live `db-value`. | Add a top-level `:datoms-root` to the manifest and to Phase 2's materialization list — or, if `datoms()` is deliberately live-source-only over published stores, state that restriction explicitly. |

## Confirmed properties (passed review, round 3)

- All six Round 2 P3s are genuinely closed; the residual semantics for `t 0`
  assert-then-retract (assert stays live, partial index recorded in
  `:rejected`/`coverage`) now matches the sibling's partial-index doctrine
  exactly, and construction-time rejection is the architecturally sound
  choice (configuration error, not stream data).
- The unified identity coordinate (`datoms.e` = projected `_id`) plus the
  resolution-fact storage location close the join-identity and provenance
  gaps from Round 2 without weakening unitarity: raw tempids remain
  recoverable through `:dao.sql.index/tempid` facts and the append-only
  stream.
- The checkpoint-binding vocabulary is now consistent across all four sites,
  and content-addressed config binding (`-address` fields) is stable.
- No new invariant violations, no layer collapse, no hidden state, and no
  implicit control flow introduced by the rev 3 changes.

## Ruling

**APPROVE.** Six of six Round 2 P3s resolved as claimed. The three new P3
findings are precision items (one dangling config input; two completeness
rows/paths) that do not block implementation of any phase and may be folded
after approval per standing practice. The design remains consistent with
`datom.world.md`'s axioms and the sibling subsystem contracts.

## Artifact provenance and filing

- Filed in the existing `collab/dao-sql/` topic; round 1
  (1797359268286-…) and round 2 (1797360376580-…) artifacts are immutable
  and untouched.
- Left untracked per the Artifact protocol; not committed, not staged, no
  files outside `collab/dao-sql/` modified.