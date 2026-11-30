Created-GMT: 2026-11-28 11:50:00 GMT
Created-Local: 2026-11-28 18:50:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
# Task: Cross-family review of Phase 3 slice 3a (`guile/adapter-core`)

Role: Reviewer (adversarial, implementation review)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-11-28 18:50 +07 | Status: active | Rationale: GPT-family reviewer against the Gemini-family implementer (agy gemini-4-hydrogen-high)

## What you are reviewing

Fork branch `guile/adapter-core`, commits `207e58f6`, `df21e8ce`,
`4ad79e85` on base `guile/design@e25811a0` (24 files, +4600/−880). A
read-only clone of the branch is at `/Users/sto/workspace/jolt-guile-adapter-core`
(do not modify anything there). Designer-implementer's report:
`/Users/sto/workspace/datomworld/collab/jolt/1795862500000-engineer-guile-adapter-core-r3.gemini-4-hydrogen-high.findings.md`.

## Governing documents

- `/Users/sto/workspace/jolt-guile-adapter-core/host/guile/DESIGN.md` (the
  accepted ruling — slice 3a row, threading/publication sections, gates)
- `host/guile/AUDIT.md` + `host/guile/witnesses/` (capability matrix)
- `host/scheme-adapter/TARGET-CONTRACT.md`, `CONTRACT.txt` (pinned semantics)

## Review focus (adversarial)

1. **Pinned semantics.** Each implemented `sa-*` capability in
   `host/guile/scheme-adapter-runtime.ss`, `prelude-shims.ss`, `rt-core.ss`,
   `hasheq.ss`, `boot.ss` must match TARGET-CONTRACT.md's pinned semantics —
   not just compile and pass a happy-path probe. Check the escape/one-shot
   continuation wrapper, thread-parameter inheritance, mutex/condvar,
   errno-style refusals (message-carrying, never fake success), GC hook,
   masked continuations (`jolt-masked-*`), multi-value returns.
2. **The shared-table/publication macro layer** (`df21e8ce`): the
   `sa-shared-*`, `sa-seqlock-read`, `sa-site-cell-*`, `sa-epoch-*`,
   `sa-pub-*`, `sa-mm-*` macros must preserve Chez/Gambit behavior
   bit-for-bit (zero-overhead expansion) while giving Guile real
   synchronization. Check the epoch-bump reordering fix in
   `host/chez/protocols.ss` (`register-protocol-method`): is the new single
   critical section actually complete, and does `jolt-pic-add` racing it
   now pair epochs correctly? Any remaining unlocked read path the design
   requires locking?
3. **CONTRACT.txt coverage.** The adaptercheck claims 149/149 names bound
   and 20 syntax forms expanded. Verify the binding check actually
   exercises the captured `(jolt runtime)` module (not the stock `(guile)`
   module) and that no tier in scope was stubbed with a constant.
4. **Refusals.** Every unimplemented tier raises the documented
   message-carrying error; grep for any capability that returns a
   success-looking constant instead.
5. **Design conformance.** Slice 3a's row and the design's "Files,
   ownership and boot order" — anything the slice built that the design
   did not sanction, or anything the design requires that the slice
   skipped silently?
6. **Regression integrity.** `records-gambit.ss` was regenerated — check
   `gambitgencheck` consistency logic and that the regeneration is the
   only drift.

## Verification you may run (foreground, generous timeouts)

In the clone: `make adaptercheck` (Chez+Guile legs), `make guilecheck`
(105 checks), `make deadhost emittedheads portcheck mirrordrift`,
`GAMBIT_PREFIX=... make gambitcheck`. The orchestrator has already run
`guilecheck` (105/0, exit 0) and `make unit` (2511/2511 incl. winsock
11/11) on the branch tip — do not re-run `make unit`; spend your budget
reading code. Host: mise Guile 3.0.11 at
`~/.local/share/mise/installs/guile/3.0.11/bin/guile`, Chez 10.4.1 and
Gambit 4.9.8 under the same mise installs tree.

## Rules

- Read-only: modify no file, create no commits. Findings in your final
  message only.
- Every finding: severity (P1 blocking / P2 should-fix / P3 note), file
  and line evidence. No speculative findings.
- Do not ask the owner questions.

## Deliverable

Final message: standard header fields, then per-focus findings and a
verdict: **ACCEPT**, **ACCEPT-WITH-NOTES**, or **REJECT** (with exact
blocking items). The orchestrator promotes it to
`collab/jolt/1795863500000-reviewer-guile-adapter-core.gpt-6.2-sol.findings.md`.
