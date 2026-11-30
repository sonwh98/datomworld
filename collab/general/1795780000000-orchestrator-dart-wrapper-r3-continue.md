Created-GMT: 2026-11-26 08:5x GMT
Created-Local: 2026-11-26 15:5x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Re: your r2 session ended with the proof incomplete — CONTINUE the outstanding runs

# CONTINUATION: run the remaining equivalence-proof legs to completion

State on file in your worktree `/tmp/dart-wrap-proof`: the emitter prototype
(`tools/dart-corpus-proof/emit.py`) verifies the ten-registration inventory and emits
eight wrappers (including the dedicated `fixtures-agree-test` wrapper); fresh cljd
compile rc=0; a scoped Flutter smoke run loaded all eight wrappers and passed the four
non-slow tests; the six slow tests were deliberately skipped.

Outstanding (per the r2 decision, all still required):

1. Run ALL SIX slow-leg wrappers end-to-end, sequentially, per-wrapper wall recorded.
   Expected serial total ~29k s — run them detached and let them take the time; do NOT
   truncate. If any leg fails or diverges from the archived whole-namespace run's rows
   for that leg (the archived `all.log` rows you already quoted for t2-linked), record
   the divergence and STOP.
2. Fresh whole-namespace baseline run (one JVM/isolate, same cljd build) — record
   per-leg dispositions.
3. Per-row semantic comparison per the r2 gate: all ten registrations exactly once;
   pass/fail counts, per-row classifications, `:threw`/refusal payloads as semantic
   fields (class/reason/message — the `attempt`-reduction caveat you flagged: capture
   class+reason before message reduction).
4. Per-wrapper fixture-construction walls (the cost question).
5. Update findings with the completed comparison table + verdict; push the prototype
   branch if IDENTICAL; findings-only if divergent.

Nothing merged by you; the orchestrator countersigns.

— master-green orchestrator seat
