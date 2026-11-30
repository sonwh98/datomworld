Created-GMT: 2026-11-29 00:55:00 GMT
Created-Local: 2026-11-29 07:55:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Phase 3 slice 3c — `guile/adapter-ci`, the `:guile` emitter target and CI wiring

Role: Engineer (implementation)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-11-29 07:55 +07 | Status: active | Rationale: primary coding agent; 3a/3b rounds proven on this track

## Governing documents

1. `/Users/sto/workspace/jolt-guile-adapter-ci/host/guile/DESIGN.md` — the
   ruling. Slice 3c row and the "Emitter target and qualification" and
   "Gates and CI" sections govern. Also honor the accepted 3b review's P3
   coverage debts if they fall inside 3c's scope (see below).
2. `host/guile/AUDIT.md` — the capability matrix.

## Your sandbox

Worktree `/Users/sto/workspace/jolt-guile-adapter-ci`, branch
`guile/adapter-ci`, base `guile/adapter-gates@e0ccc87a`. Work and commit
here only. mise tools under `~/.local/share/mise/installs/`; pass
`CHEZ=`/`GAMBIT_PREFIX=`/`GUILE_PREFIX=`/`JOLT_CHEZ=` explicitly (fresh
worktree has no `.cache` provisioning).

## Scope (slice 3c, from the design)

- The `:guile` emitter target in `target-prims` with `:unsafe-prefix ""`,
  plus the audit of every `:gambit`/`:chez` conditional in the emitter so
  `:guile` takes the generic path (the design requires this audit; record
  each conditional you touch or verify generic).
- CI wiring per the design's "Gates and CI" section: self-contained Phase 3
  checks in the public Linux x86-64 `CI-GATES` shard matrix behind the
  required `test` status (`.github/workflows/tests.yml` and
  `.github/actions/setup-chez` provisioning: Guile 3.0.11, matching
  headers, a C11 compiler, libffi, pkg-config); hosted Darwin arm64
  qualification stays independent of the required `test` dependency graph;
  `JOLT_REQUIRE_GUILE=1` on provisioned-Guile jobs; datomworld-dependent
  gates stay in private two-platform verification (no datomworld checkout
  or credentials in the public fork CI).
- P3 coverage debts from the accepted 3b review, if cheap and in 3c's
  blast radius: a record-op row in the `guilekernel` profile; profiling
  degradation probes (`sa-profile-instrument!` family) in `guilecheck`;
  the `>=1` pass-count floor in guilecheck's marker regex; the
  records-guile.ss header regeneration instruction. Do them if small;
  record any you leave as Phase 4 riders.
- Re-mint discipline: after touching `jolt-core` or the clojure.core
  overlay, re-mint and confirm `gambitseedcheck` + `gambitgencheck` and
  the Guile equivalents.

## Milestone (slice exit criteria, per the design)

On darwin-arm64:

1. `:guile` emitted forms compile and evaluate through the existing gates
   (`guilecheck`, `guileeval`, `guileboot` green with the emitter
   exercised).
2. The Gambit and Chez gates still green (`adaptercheck` both legs,
   `gambitgencheck`, `gambitseedcheck`, `gambitcheck`, `deadhost`,
   `emittedheads`, `selfhost`).
3. CI workflow changes are complete and internally consistent (yaml valid,
   shard matrix sane, no credential or datomworld dependency); local
   evidence for the Guile legs, CI greenness verified by the orchestrator
   on the pushed branch.
4. Conventional commits, pushed to origin.

## Method rules

Foreground only, explicit timeouts; no backgrounding. No owner questions;
conservative choice + record (6.13). Do not modify DESIGN.md/AUDIT.md.
Reproduce failures with the failing test only.

## Deliverable

Final message with standard header fields: the conditional-audit table
(each `:gambit`/`:chez` conditional and what `:guile` takes), CI diff
summary, P3 riders done/deferred, exact commands and outcomes, commit
SHAs, unfinished work with reasons.
