Created-GMT: 2026-11-28 10:15:54 GMT
Created-Local: 2026-11-28 17:15:54 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: Cross-family review of the Guile port Phase 2b design (`host/guile/DESIGN.md`)

Role: Reviewer (adversarial, design review)

Implementers:
- Model: gemini-4-hydrogen-high | Assigned: 2026-11-28 17:15 +07 | Status: active | Rationale: cross-family reviewer (Gemini) against a GPT-family designer (codex gpt-6.2-astra)

## Context

The Guile port brings `yin.repl` on jolt to GNU Guile 3.0.11 as a third host
Scheme, managed by mise. Phases 0, 1 and 2a are closed:

- Base: fork branch `guile/integration` (`ea3cee3c`, pushed), reviewed ACCEPT.
- Toolchain: `guile/toolchain` (`fecd1828`), ACCEPT + Architect sign-off, pending datomworld landing.
- Audit: `guile/audit` (`f5c80d00`, pushed), 13/13 witnesses pass, ACCEPT. Its report is at `/Users/sto/workspace/jolt-guile-audit/host/guile/AUDIT.md` — the audit output is the capability matrix, and nothing in the design may contradict it.

The Phase 2b deliverable under review is `/Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md`, committed on fork branch `guile/design` as `9e276d1c` (parent `f5c80d00`). Its designer was codex `gpt-6.2-astra`. The accepted design becomes the ruling for the rest of the track (Phases 3–6), the role astra's plan played on the Gambit lane.

## Reference material (read-only)

- The governing brief: `/Users/sto/workspace/datomworld/collab/jolt/1795762587351-orchestrator-guile-port-handoff.prompt.md` (sections 2, 3.4, 3.5, 5, 6; the design must serve its definition of done).
- Fork clone: `/Users/sto/workspace/jolt` (and the design worktree `/Users/sto/workspace/jolt-guile-design`). The Gambit reference implementation lives on `origin/gambit-ffi-p2final` (`host/gambit/**`, `test/gambit/**`).
- Contract files in the fork: `host/scheme-adapter/TARGET-CONTRACT.md`, `host/scheme-adapter/CONTRACT.txt`, `host/scheme-adapter/THREADS.md`.
- The audit: `/Users/sto/workspace/jolt-guile-audit/host/guile/AUDIT.md` and `/Users/sto/workspace/jolt-guile-audit/host/guile/witnesses/`.
- Design doc history: `git -C /Users/sto/workspace/jolt-guile-design show 9e276d1c`.

## What to review (adversarial)

1. **Contradiction with the audit.** Every capability row in the design's degradation/qualification matrix must agree with AUDIT.md's GO / PARTIAL / NO-GO verdicts and the witness evidence. Flag any row where the design claims more than a witness proved, or refuses something the audit proved.
2. **Contradiction with the pinned semantics.** TARGET-CONTRACT.md's pinned semantics are load-bearing. Check the design's threading, publication/fences, callback-lifetime, foreign-thread-entry and GC decisions against both the contract and the audit's witness results — not against plausible Guile folklore.
3. **Serving the definition of done.** D1–D7 in the brief's section 2. Does the gate list (17 gates) actually evidence each D? Is any D unaccounted for (e.g. `guilegencheck`/`guileseedcheck` byte-stability, the `guileyinrepl` ordered state machine, cross-family review per slice)?
4. **Generalize vs mirror.** The design must prefer generalizing existing Gambit-lane machinery (source loader, compiled session boot, launcher, gate harnesses) over rewriting it. Flag anything that silently duplicates Gambit machinery without a reason.
5. **Emitter target.** The `:guile` target in `target-prims` with `:unsafe-prefix ""`, and the plan to audit every `:gambit`/`:chez` conditional so `:guile` takes the generic path. Is the audit plan complete and checkable?
6. **Slice plan and risk register.** Are Phases 3–6 slices landable on their own (never a half-applied tree)? Are the risks the honest ones (Linux execution, publication ordering, public callback bridge — the designer's own flags — plus anything you find)?
7. **Internal consistency.** Boot order, file ownership, gate names vs the `gambit*` family suffixes, branch names per section 6.5 of the brief.

## Rules

- Every finding: severity (P1 blocking / P2 should-fix / P3 note), the DESIGN.md section, and the evidence (file, line, contract clause, or witness name). No speculative findings without evidence.
- Do not modify any file. Read-only review. Do not run long gate suites; you may run `git`/`grep`/`rg` and read files freely.
- Do not re-open decisions the governing brief pre-made in section 6; if the design violates one of them, that is a P1 finding with the decision number.
- Do not ask the owner questions.

## Deliverable

Return the full findings report as your final message, starting with the standard header fields (Created-GMT, Created-Local, Coding-Agent, Session-ID), then a verdict line: **ACCEPT**, **ACCEPT-WITH-NOTES**, or **REJECT**, followed by the findings list. The orchestrator promotes your final message to `collab/jolt/1795860954000-reviewer-guile-design.gemini-4-hydrogen-high.findings.md`.
