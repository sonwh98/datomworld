Created-GMT: 2026-11-28 11:10:00 GMT
Created-Local: 2026-11-28 18:10:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Phase 3 slice 3a — `guile/adapter-core`, the Guile runtime adapter

Role: Engineer (implementation)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-11-28 18:10 +07 | Status: active | Rationale: primary coding agent per routing board; pool 1 reset passed

## Governing documents (read first, in this order)

1. `/Users/sto/workspace/jolt-guile-adapter-core/host/guile/DESIGN.md` — the
   accepted design (fork `guile/design@e25811a0`, cross-family ACCEPT). It is
   the ruling for this slice. Follow its slice-3a row, its "Files, ownership
   and boot order", "Threading, publication and control" (including the
   shared-table lock plan) and "Capability and degradation matrix" sections.
2. `/Users/sto/workspace/jolt-guile-adapter-core/host/guile/AUDIT.md` and
   `host/guile/witnesses/` — the capability matrix and the 13 witnesses.
   Nothing may contradict them.
3. `/Users/sto/workspace/jolt-guile-adapter-core/host/scheme-adapter/TARGET-CONTRACT.md`
   and `CONTRACT.txt` — the pinned semantics and the tier inventory.
4. The Gambit reference implementation on `origin/gambit-ffi-p2final`
   (`host/gambit/**`): generalize rather than rewrite where the design says
   so.

## Your sandbox

You are in the worktree `/Users/sto/workspace/jolt-guile-adapter-core`, on
branch `guile/adapter-core`, base `guile/design@e25811a0`. Work here; commit
here. Do not touch any other worktree, branch or `main`.

## Scope (slice 3a, from the design)

- The Guile boot module, `prelude-shims.ss`/`scheme-adapter-runtime`
  equivalents under `host/guile/`: the `sa-*` surface for the threads,
  system, eval, misc, unchecked and degraded capability tiers, per
  CONTRACT.txt tiers — each capability either implemented or raising the
  documented message-carrying refusal (never a fake success value).
- The shared-table publication plan: writer-mutex synchronization at the
  accessors for every shared mutable table the design names
  (`keyword-table`, `symbol-string-pool`, `meta-table`, type registry and
  inline-cache sites), target-selected so Chez/Gambit keep their fast paths.
- The eval binding: capture the Jolt module at boot; one-arg `eval` through
  the captured module, two-arg forwards, `(interaction-environment)`
  returns the captured module.
- Reader setup before any emitted form is read (case sensitivity, brackets,
  datum/block comments, string escapes, numbers, bytevector literals) per
  the audit's reader rows.
- Threads: `(ice-9 threads)` surface, thread-parameter fork-inheritance,
  numeric stable thread ids, the escape/one-shot continuation wrapper, GC
  semantics (`sa-gc-collect` real; `sa-lock-object`/`sa-unlock-object` per
  the audit's non-moving-collector evidence).
- Platform helper for darwin-arm64 + linux-x86_64 differences the audit
  lists.
- The Guile leg of `adaptercheck` per the design's "Gates and CI" section:
  load the bootstrap shims and adapter, run
  `host/scheme-adapter/guile.ss` against the captured Jolt boot module,
  parse CONTRACT.txt, check bound variables, expand syntaxes, report every
  missing name, propagate the exit status. Shared driver with `guilecheck`.
- Makefile targets this slice names (detection-gated via `GUILE_PREFIX`,
  `GUILE-SKIP`, `JOLT_REQUIRE_GUILE`; never bare `guile` from PATH).

## Milestone (slice exit criteria, per the design)

On darwin-arm64 with mise Guile 3.0.11 (`$(GUILE_GUILE)` — resolve via the
bootstrap-exported `JOLT_GUILE` or mise prefix):

1. The Guile leg of `adaptercheck` passes (missing-name list empty for the
   tiers in scope).
2. The gate-time assertion pass loads on Guile.
3. The Chez and Gambit gates the slice touches still pass
   (`adaptercheck`, `gambitcheck`, `deadhost`, `emittedheads` minimum).
4. Every new/changed file committed on `guile/adapter-core` with
   conventional messages (`<type>(<scope>): <lowercase imperative>`, no AI
   attribution).

## Method rules (from the governing brief, section 4)

- Doc first: cite the Guile manual before reading Guile source.
- Decisive witnesses before relying on behavior; a watchdogged probe beats
  an assumption. Reuse the audit's witnesses where they cover you.
- An absent capability refuses with a documented message; never a value
  that reads as success.
- Reproduce failures with the failing test only, never the full suite.
- Foreground work only, explicit timeouts on every command; do not
  background anything. Gate runs get generous timeouts (the adapter gates
  are minutes, not hours, at this slice).
- Do not ask the owner questions. If a choice arises that the design and
  audit do not settle, choose the more conservative option (refuse honestly
  over possibly-wrong success; keep existing behavior unchanged) and record
  the choice and reason in your final report.
- Do not modify `host/guile/DESIGN.md` or `AUDIT.md`.

## Deliverable

Final message with standard header fields:
- what was built (files, with the capability tier each covers),
- the exact commands run and their outcomes (adaptercheck Guile leg output
  path, Chez/Gambit regression outputs),
- every 6.13-style decision taken,
- the commit SHAs on `guile/adapter-core`,
- anything left unfinished and why.

The orchestrator promotes this to
`collab/jolt/1795861700000-engineer-guile-adapter-core.gpt-6.2-sol.findings.md`
and reads the diffs and gate outputs itself before review dispatch.
