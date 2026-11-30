Created-GMT: 2026-11-28 10:26:00 GMT
Created-Local: 2026-11-28 17:26:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated; designer thread task-478, session 01a21f67-era worktree /Users/sto/workspace/jolt-guile-design)
# Task: Resolve the cross-family review findings on `host/guile/DESIGN.md` (r2)

Role: Architect (design fix round)

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-11-28 17:26 +07 | Status: active | Rationale: original designer; resume by state in the design worktree

## State

You designed `/Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md`,
committed on fork branch `guile/design` as `9e276d1c` (parent `f5c80d00`).
The worktree is clean at that commit. The cross-family reviewer (agy
`gemini-4-hydrogen-high`, conversation
`833de471-02ef-4fe6-b211-3e38a60928f0`) returned **REJECT** with three P1,
four P2 and two P3 findings.

## Input

Read the full review:
`/Users/sto/workspace/datomworld/collab/jolt/1795860954000-reviewer-guile-design.gemini-4-hydrogen-high.findings.md`

## Required work

1. Amend `host/guile/DESIGN.md` in the worktree
   `/Users/sto/workspace/jolt-guile-design` (branch `guile/design`) so every
   P1 and P2 finding is resolved:
   - P1-1: extend slice 3a's threading plan to cover the shared `host/chez/`
     unlocked `hashtable-ref` read paths (values.ss keyword interning,
     symbol-string-pool, natives-meta.ss seqlock meta-table) racing
     mutex-serialized writers under Guile's native pthreads — name the
     mechanism (e.g. reader-locked tables or publication through atomic
     boxes) and cite the specific sites.
   - P1-2: add the omitted Phase 6 (`guile/parity`) slice, the D7 deliverables
     (feature matrix, `bb yin-repl --help`/`yin.repl.md` docs, known-gaps
     rows, pin advance), and the datomworld-side obligations per phase
     (`jolt_launch.clj`, `yin_repl_launch.clj`, `bb.edn`, relays).
   - P1-3: fix naming to the brief §6.5 board (`GUILE_PREFIX`, `GUILE_GUILE`,
     `JOLT_REQUIRE_GUILE`, `JOLT_GUILE`), add `guilesourceload` to the gate
     list, and specify the `adaptercheck` wiring for Guile.
   - P2-4 through P2-7: address each as the reviewer specifies (CI plan,
     guileyinrepl refusal checks and the Phase 4/5 FFI dependency, host
     hygiene gates `mirrordrift`/`deadhost`/`portcheck`/`emittedheads` and
     `remint.sh` coverage for `host/guile/`, the one-arg `eval` environment
     capture).
   - P3-8, P3-9: note the intentional emitter-slice move in 3b, and either
     specify the `free-callable` drain semantics or mark it as a Phase 5
     qualification item; note the Linux `libcrypto` SONAME probe and the
     `:varargs` socket FFI sites.
2. Do not change any file outside `host/guile/DESIGN.md`.
3. Keep the document's existing structure and formatting rules (ASCII box
   tables for any .md tables are for datomworld docs; DESIGN.md's existing
   pipe-table style is what it is — stay consistent with itself).
4. Commit on `guile/design` with a conventional message
   (`design(guile): ...` or similar per the fork's conventions — lowercase
   imperative, no AI attribution).
5. Verify: re-run your own structural check (17+ gate names now including
   `guilesourceload` and the parity/Phase 6 gates you add, slice branch
   names, local links resolve, table column consistency).

## Rules

- Foreground work only, explicit timeouts; do not background anything.
- Do not modify any other file. Do not push.
- Do not ask the owner questions; if a finding's resolution requires a
  choice, choose the option most consistent with the governing brief
  (`/Users/sto/workspace/datomworld/collab/jolt/1795762587351-orchestrator-guile-port-handoff.prompt.md`,
  sections 5 and 6) and record it in the design.

## Deliverable

Final message: standard header fields, then a per-finding disposition list
(P1-1 … P3-9: resolved how, where in DESIGN.md), the commit SHA, and the
output of your structural verification.
