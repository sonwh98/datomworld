Created-GMT: 2026-11-29 07:30:00 GMT
Created-Local: 2026-11-29 14:30:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Phase 4 — `guile/repl`, yin.repl on Guile

Role: Engineer (implementation)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-11-29 14:30 +07 | Status: active | Rationale: primary coding agent; Phases 3a/3b/3c rounds delivered and reviewed green on this track

## Governing documents

1. `/Users/sto/workspace/jolt-guile-repl/host/guile/DESIGN.md` — the ruling.
   Slice-4 row, "Yin and stores" and "Gates and CI" sections govern. The
   slice-4 exit is `guilesourceload` and D4 (the `guileyinrepl` transcript).
2. `host/guile/AUDIT.md` — capability matrix; nothing may contradict it.
3. The Gambit precedent on `origin/gambit-ffi-p2final`: `source-loader.ss`
   (namespace load order: overlays, datomworld source, stdlib, core, with
   the booted-namespace shortcut), `yin-repl-native.ss`,
   `yin-repl-driver.ss`, `yin-repl-boot.ss`, `yin-capture.ss`,
   `build-yin-session.py`, and `test/gambit/yin-repl-session.sh` (the
   12/20-step ordered state machine over real replies). Generalize rather
   than rewrite; the 3a-3c adapter, gates and CI wiring on your base are
   done and green.

## Your sandbox

Worktree `/Users/sto/workspace/jolt-guile-repl`, branch `guile/repl`, base
`guile/adapter-ci@0b1e9059`. Work and commit here only; push
`guile/repl` to origin at slice end. mise tools under
`~/.local/share/mise/installs/`; pass `CHEZ=`/`GAMBIT_PREFIX=`/
`GUILE_PREFIX=`/`JOLT_CHEZ=` explicitly (fresh worktree). FFI provenance:
run `sh host/gambit/ffi/record-toolchain.sh <mise gambit prefix>` if the
fail-closed digest check fires.

## Scope (slice 4, from the design)

- Port or generalize the source loader for Guile (`guilesourceload` gate:
  namespace lookup, reader feature selection, failed loads, cycles,
  reload, captured-module raw eval, fork-local fixtures; runs without
  DATOMWORLD_ROOT when the resolver lands here — the 3b review noted the
  design assigns the resolver to slice 4).
- The Guile REPL driver + boot (source-backed session; the compiled
  session boot is a Phase 5+ item per the design — `guileyinequivalence`
  stays conditional/inapplicable for source-only boot, recorded honestly).
- The `guileyinrepl` gate: ordered state machine over real `yin>` replies
  covering, per the design: evaluation, an evaluation error, a frontend
  refusal, the Phase 4 FFI qualification (`(jolt.ffi/sizeof :int32)` => 4),
  an inline `(use-store ...)` refusal with the session surviving, `reset`,
  and clean quit (exact transcript rows in the design's "Yin and stores"
  section — follow them literally).
- The `guilesourceload` + `guileyinrepl` Makefile targets, detection-gated
  per the established convention.
- The P3 rider from the 3c review if cheap: the conditional-audit table
  additions (hoist.clj:390, calls.clj:494 gate line, calls.clj:517,
  ffi.clj:628 attribution) — the calls.clj:494 gate line may land as part
  of guileeval/guileyinrepl assertions; record what you do.

## Milestone (slice exit criteria, per the design)

On darwin-arm64 (mise Guile 3.0.11):

1. `guilesourceload` passes.
2. `guileyinrepl` passes: the ordered transcript over real replies,
   including the refusal rows with the session surviving.
3. `bb yin-repl --backend jolt-guile` reaches a real `yin>` prompt and
   evaluates — REQUIRES the datomworld side (`src/dev/yin_repl_launch.clj`
   + `jolt_launch.clj` + `bb.edn`). Implement these in the datomworld
   worktree `/Users/sto/workspace/dw-guile-repl-dw` (create it: `git
   worktree add` from datomworld master on a branch `guile/repl-dw`),
   commit there, and note in your final message that the orchestrator
   will land it separately. The fork-side work stays on `guile/repl`.
   Follow 6.4: this is the first feature consuming JOLT_GUILE, so
   `check-guile` flips to fatal in the datomworld commit
   (`:guile :warning-only false`), and the relay note for the
   cross-cutting files ships in the same batch.
4. Chez/Gambit regression green: `adaptercheck` both legs, `guilecheck`
   141/0, `gambitcheck`, `deadhost`, `emittedheads`, `gambitseedcheck`.

## Method rules

Foreground only, explicit timeouts; no backgrounding. No owner questions;
conservative choice + record (6.13). Do not modify DESIGN.md/AUDIT.md.
Gates assert on output content with watchdogs. Conventional commits, no
AI attribution. Budget the long gates generously (the Gambit lane's
interpreted source load was slow; Guile's audit numbers are in AUDIT.md —
plan the transcript run's timeout from those).

## Deliverable

Final message with standard header fields: what was built (loader, driver,
gates, datomworld launcher changes), exact commands and outcomes (gate
output paths, the `yin>` transcript), 6.13 decisions, commit SHAs (fork
+ datomworld branches), unfinished work with reasons.
