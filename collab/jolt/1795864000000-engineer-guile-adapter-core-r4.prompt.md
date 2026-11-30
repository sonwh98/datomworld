Created-GMT: 2026-11-28 12:10:00 GMT
Created-Local: 2026-11-28 19:10:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: pending (resumes conversation 14711323-499e-4fc4-8fe6-06d3ea0618a5)
# Task: Resolve the 3a review findings (r4)

Role: Engineer (fix round, continuation of your 3a implementation)

Your `guile/adapter-core` work (commits 207e58f6, df21e8ce, 4ad79e85 on
`guile/adapter-core`, base `guile/design@e25811a0`) was reviewed
adversarially by codex gpt-6.2-sol and returned **REJECT** with 6 P1, 4 P2
and 3 P3 findings, several with live Guile-3.0.11 reproductions.

## Input

Read the full review:
`/Users/sto/workspace/datomworld/collab/jolt/1795863500000-reviewer-guile-adapter-core.gpt-6.2-sol.findings.md`

## Required work (in the worktree /Users/sto/workspace/jolt-guile-adapter-core)

Resolve every P1 and P2; address P3s where cheap. The review carries file
and line anchors for each:

1. P1 escape reuse during unwind: consume the escape (set `spent`) before
   aborting so a second invocation from a `dynamic-wind` cleanup raises;
   extend guilecheck with the reviewer's repro shape.
2. P1 GC hook ceiling: the installer returns `#f` until the heap-ceiling
   policy is qualified per DESIGN.md:104; fix the probe to not assert
   qualification that has not happened.
3. P1 multimethod constructor: `new-mm-table`'s Guile cache-validator
   contract mismatch (`multimethods.ss:109` vs
   `scheme-adapter-runtime.ss:821`) — a normal `defmulti` must dispatch;
   fix the fixture so the race test exercises the real constructor.
4. P1 stale instance verdict: `register-instance-check-arm!` must bump the
   epoch again (or publish arms before the epoch) so no verdict stamped
   between publication steps survives (records-interop.ss:30).
5. P1 required-mode recipe: `adaptercheck` with `JOLT_REQUIRE_GUILE=1`
   must fail on a fake interpreter (`/usr/bin/true`) — add interpreter
   identity check, positive probe assertion, and timeout per DESIGN.md:166.
6. P1 publication suite: add the missing slice exit criteria — thunk
   counter assertion, plain-tail-set race, failed-CAS and
   incomplete-payload controls, PIC method-generation assertion without
   discarding generations, a fence check that can actually establish
   payload-access ordering (or mark the limitation honestly and keep the
   stronger evidence in the audit witnesses).
7. P2 subprocess pipes: close-on-exec on all fds, honor an explicit
   transcoder, allocate pipes after/inside the cleanup handler.
8. P2 `class-method-array` reflection: locked snapshot per the design rule.
9. P2 fallback values: `sa-current-stack-bytes` refusal semantics per
   CONTRACT.txt:168; `sa-block-profile-dump!` returns 0 per the design
   matrix.
10. P2 thread probes: parent-lookup of live child and after join;
    condition-variable signal and multi-waiter broadcast.

Then re-run, foreground with timeouts, at minimum: `make guilecheck`
(expect a higher pass count with the new assertions),
`make adaptercheck` (both legs), `make deadhost emittedheads portcheck
mirrordrift`, `GAMBIT_PREFIX=~/.local/share/mise/installs/gambit/4.9.8
make gambitcheck`, and `make unit` is NOT required (orchestrator already
ran 2511/2511; run it only if you touch files under jolt-core).

Commit on `guile/adapter-core` in coherent commits (conventional messages,
no AI attribution). Do not modify DESIGN.md or AUDIT.md.

## Deliverable

Final message: standard header fields, per-finding disposition (fixed how,
where, with the new guilecheck counts), commit SHAs, exact commands and
outcomes, and anything left unfinished.
