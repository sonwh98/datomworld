Created-GMT: 2026-12-02 06:30:00 GMT
Created-Local: 2026-12-02 13:30:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Phase 6 — `guile/parity`: parity matrix, docs, known-gaps

Role: Engineer (implementation)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-02 13:30 +07 | Status: active | Rationale: primary coding agent; Phases 3/4/5 rounds delivered green on this track

## Governing documents

1. `/Users/sto/workspace/jolt-guile-parity/host/guile/DESIGN.md` — the
   ruling. Slice-6 row and "Yin and stores" govern. The design's Phase 6
   row: "Assemble the six-backend matrix, finish D7 docs and relays,
   re-merge the moving Gambit branches and qualify the exact pin candidate
   against D1–D6."
2. The governing brief's Phase 6 list (in
   `/Users/sto/workspace/datomworld/collab/jolt/1795762587351-orchestrator-guile-port-handoff.prompt.md`,
   section 5): parity matrix across the six backends (jvm, node, dart,
   jolt-chez, jolt-gambit, jolt-guile) covering stores, DHT, frontends,
   FFI, WebSocket serving, startup time — one row per capability with the
   evidence path in each cell; every gap gets a row in
   `docs/agents/known-gaps.md` (datomworld-side, append-only); update
   `bb yin-repl --help` and `src/cljc/yin/vm/docs/yin.repl.md`
   (datomworld-side).

## Your sandbox

Worktree `/Users/sto/workspace/jolt-guile-parity`, branch `guile/parity`,
base `guile/stores@45fe5194`. Work and commit here; push `guile/parity` at
slice end. mise tools; explicit env vars.

## Scope (fork side)

- The parity matrix as a committed document under `host/guile/`
  (e.g. `host/guile/PARITY.md`): one row per capability (stores: mem /
  file: durable / dht:; DHT replication; frontends; FFI qualified-set and
  refusals; WebSocket serving; startup time), a cell per backend with the
  evidence path or the documented refusal. Evidence paths from this track:
  darwin gate logs under `build/guile-5b/logs-verify/` and the audit
  witnesses; Gambit/Chez evidence from the existing gates; JVM/Node/Dart
  evidence from their existing suites (cite suite names + test namespaces,
  not run output — those lanes are owned elsewhere; run nothing outside
  the fork).
- `docs` updates that live in the FORK (if any `yin.repl` fork-side docs
  exist) — the datomworld-side docs (`bb yin-repl --help`,
  `src/cljc/yin/vm/docs/yin.repl.md`, known-gaps) are the orchestrator's
  separate datomworld commit; do NOT touch datomworld.
- The linux gate evidence recorded: pull nothing remote; cite the
  orchestrator's linux r4 run paths (they are in the meeting notes you
  cannot see — I will paste them in the post-brief addendum file
  `build/guile-6/linux-evidence.txt` if present; otherwise cite the run
  dirs by name from the gate logs convention and mark them
  orchestrator-verified).

## Scope (do NOT do in this round)

- Do not re-merge Gambit branches or advance any pin — the orchestrator
  runs the 6.10 checklist separately.
- Do not modify DESIGN.md or AUDIT.md.

## Milestone

1. `host/guile/PARITY.md` committed: complete capability rows, evidence
   path or refusal per cell, honest about every gap (each gap must
   correspond to a refusal asserted by a gate).
2. Any fork-side doc consistency updates.
3. Regressions: `guilecheck` 141/0, `deadhost`, `emittedheads` green.

## Method rules

Foreground, explicit timeouts, conventional commits, no owner questions.

## Deliverable

Final message: header fields, the matrix's row inventory, evidence-path
conventions used, commit SHAs, regressions, unfinished work.
