Created-GMT: 2026-11-28 16:45:00 GMT
Created-Local: 2026-11-28 23:45:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Phase 3 slice 3b — `guile/adapter-gates`, the generated layer and the Guile gate family

Role: Engineer (implementation)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-11-28 23:45 +07 | Status: active | Rationale: primary coding agent; 3a implementer rounds proven on this track

## Governing documents (read first, in this order)

1. `/Users/sto/workspace/jolt-guile-adapter-gates/host/guile/DESIGN.md` — the
   accepted ruling. Its "Gates and CI" section and the slice-3b row govern
   this slice; follow the gate inventory and allowlist rules exactly.
2. `host/guile/AUDIT.md` — nothing may contradict the capability matrix.
3. The Gambit precedent on `origin/gambit-ffi-p2final`:
   `gen-records.ss` → `records-gambit.ss`, the seed mint (`gen-seed.ss` →
   `host/gambit/seed/`), and the corresponding Makefile gates. Generalize
   rather than rewrite; the shared-table and macro layer from 3a
   (`guile/adapter-core@c02320c5`) is your base.

## Your sandbox

Worktree `/Users/sto/workspace/jolt-guile-adapter-gates`, branch
`guile/adapter-gates`, base `guile/adapter-core@c02320c5`. Work and commit
here only. Submodules are initialized. Guile 3.0.11 under mise
(`~/.local/share/mise/installs/guile/3.0.11/bin/guile`), Chez 10.4.1 and
Gambit 4.9.8 under the same mise installs tree; pass `CHEZ=`/`GAMBIT_PREFIX=`
explicitly (the Makefile expects worktree-local defaults that fresh
worktrees do not have). FFI toolchain provenance was recorded for this
clone's Gambit lane by the Phase 0 seat — if a worktree-local fail-closed
digest check fires, re-run `sh host/gambit/ffi/record-toolchain.sh` with the
mise Gambit prefix rather than bypassing it.

## Scope (slice 3b, from the design)

- `gen-records` for Guile: generate `records-guile.ss` from the four
  `host/chez` records files (same provenance and drift rules as the Gambit
  generator).
- The seed mint: `host/guile/seed/` minted from the Chez compiler
  (`remint.sh` cross-mint per the design — Guile seeds minted at Chez seed
  convergence, failures propagated from either generator).
- Gates: `guilegen`, `guilegencheck`, `guileseed`, `guileseedcheck`,
  `guilekernel`, `guileeval`, `guileboot`, `guileunbound`, `guilevars`,
  `guilestatics`, `guiletwins`, `guileprofile` (the design's full inventory;
  `guilecheck` and `guilesourceload` already exist from 3a — wire, don't
  duplicate). All detection-gated through `GUILE_PREFIX`, `GUILE_GUILE`,
  `GUILE-SKIP`, `JOLT_REQUIRE_GUILE`; never bare `guile` from PATH.
- Gates assert on output content with watchdogs (the Gambit pattern);
  a verdict printed unconditionally is not a gate; exit codes alone are not
  evidence.
- Allowlists may name only target-owned files (the design's rule).
- Byte-stability: `guilegencheck` and `guileseedcheck` keep generated
  artifacts current — after changing jolt-core or the clojure.core overlay,
  re-mint and confirm both checks.

## Milestone (slice exit criteria, per the design)

On darwin-arm64 (mise Guile 3.0.11):

1. Every gate in the 3b inventory runs green (or, where the design marks a
   gate conditional — e.g. profile — it reports its conditional skip
   honestly and `JOLT_REQUIRE_GUILE=1` makes that skip fatal).
2. `guilekernel`, `guileeval`, `guileboot` pass: jolt compiles and
   evaluates on Guile; the boot reaches BOOT-OK per the design.
3. Generated artifacts byte-stable: `guilegencheck`, `guileseedcheck`.
4. Chez and Gambit regression: `adaptercheck` (both legs), `gambitgencheck`,
   `deadhost`, `emittedheads`, `gambitcheck` still green.

## Method rules

- Doc first; decisive witnesses before relying on behavior; watchdogs on
  everything that can hang.
- An absent capability refuses with a documented message; never fake
  success.
- Foreground only, explicit timeouts; do not background anything.
- Do not ask the owner questions; conservative choice + record (6.13
  pattern) when the design is silent.
- Do not modify `host/guile/DESIGN.md` or `AUDIT.md`.
- Commit in coherent conventional messages (no AI attribution) and push
  `guile/adapter-gates` to origin at the end.

## Deliverable

Final message with standard header fields: files built per gate, exact
commands and outcomes (gate output paths), 6.13-style decisions, commit
SHAs, unfinished work with reasons.
