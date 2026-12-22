# dao.stream.flow.v2 design session — record of agreements

Session: 2026-12-22, orchestrator seat + owner. Trigger: the wgpu stage migration brief was
paused for a design review — "does dao.stream.flow meet its purpose: a DSL wiring interpreters
on dao.stream, like `->`?" Every decision below is the owner's; ratified and merged unless
noted parked.

## 1. Purpose verdict
Flow's `(-> streams interpreters ...)` topology delivers the declaration layer. It lacked the
SHELL — the unix part that creates the streams, connects them, and blocks until completion.
Verdict: keep flow v1 frozen; build the shell as v2.

## 2. Manual wiring — rejected
Hand-rolling the pump per consumer re-implements flow's engine (retry latch, cursors, fault
containment, settlement) piecemeal — the divergent-implementations debt the shared-core law
forbids. The wgpu `:prepared`/EOF hack was that debt's product.

## 3. `:lifecycle` stays in flow's core
Global settlement is computable only by the engine; it is plumbing vocabulary (payload-
agnostic); it is the standard replacement for EOF gates. Future seam: settlement PUBLICATION
could become optional for trivial topologies (filed, not built).

## 4. North star: unix pipes → the shell
Flow had the pipe syntax but no shell. The shell is `flow/evaluate`: takes a streams map +
the `->` form, creates all plumbing, close-is-EOF, blocks to settlement, faults propagate
SIGPIPE-style, returns records + disposition.

## 5. Naming
The `->` form IS the pipe (threading-macro behavior) — the runner is therefore not "pipe";
it is `flow/evaluate` (the argument is an expression; effects only at the boundary).
`defstage` was cut from the spec (Architect: not portable across CLJS/CLJD/Jolt).

## 6. The exact interpreter definition — A9
"An interpreter is a curried function. Applied to a value it answers a value; placed in a
pipe it interprets a dao.stream; the state at settlement is interpreted as an algebraic
effect only at the boundary. Returning nil drops the value. Stateful interpreters take the
reducer form as the escape hatch. The Jolt runtime is an instance, not a different concept."
Plain unary functions are the DEFAULT interpreter form; the reducer contract is the declared
escape hatch; control items (:seal/:complete) are visible only to reducer stages. Swept
across 204 files / 1,582 occurrences (merged c79af405d).

## 7. The unary normal form
One stream in, one stream out is the NORMAL FORM (currying: n-ary stages decompose into
unary pipelines). Joins live at the graph layer (explicit ports); "two outputs" are tagged
records on one stream, split where consumed; the commitment gate (provisional records; commit
only on :complete; :partial commits nothing) is a consumer pattern, never core.

## 8. Ratified + implemented
docs/design/dao.stream.flow.v2.md -> Architect RATIFIED-WITH-AMENDMENTS (A1-A8, source-
verified: settlement internalization, terminal-vs-retry backpressure, bootable topology,
single-stream gate; defstage cut) -> dao.stream.pipe implemented (pipe/evaluate, 292 lines)
-> agy review fixes applied -> merged (e005ef6f7 lineage). Gates: pipe tests 14/193, flow
regression 27/211. Orchestrator verification caught a load-bearing `interleave` bug
(nil-on-empty-seq drops stages) — fixed, reason documented in place.

## 9. Parked by owner directive
The wgpu migration (first production consumer; partial diff preserved uncommitted on
feat/dao-stream-pipe) — HELD. Resumes only on explicit owner instruction. Also open:
v11 §5.0 doc follow-up, demo-script reviews, P2 soak (hardware), wgpu upgrade prep
(post-U7 gate).

## 10. Standing track item
Owner ratification -> U7 — the last act of the v11 track (one audited command; dry-run
31 files / 12,746 LOC via the closeout-prep manifest + audit script).
