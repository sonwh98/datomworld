Created-GMT: 2026-11-26 08:3x GMT
Created-Local: 2026-11-26 15:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Re: STOP upheld, requirement refined — continuation authorized

# ORCHESTRATOR DECISION: the shared Delay is a deterministic input cache — per-isolate reconstruction is admissible; equivalence is PER-ROW OUTCOME EQUALITY

Your stop conditions were met literally, and the finding is real: `fixtures$STAR_$v1`
is shared mutable memoized state. But the ruling refines the requirement: that Delay is
a **deterministic input cache** (it reads fixed corpus/packets/oracle files; no
randomness, no cross-test writes), so reconstructing it per wrapper isolate produces
IDENTICAL fixtures — the divergence is re-read cost, not semantics. The admissible
equivalence gate is therefore:

1. **Per-row outcome equality**: every corpus test row (registration inventory: all ten
   registrations, each exactly once across the wrapper set) must produce identical
   outcomes (pass/fail counts, per-row classifications, `:threw`/refusal payloads
   compared as semantic fields — class, reason, message) between the wrapper execution
   and a whole-namespace baseline run executed fresh for this comparison.
2. `fixtures-agree-test` runs in its own wrapper and constructs the full cache itself —
   its cross-mode validation is self-contained under deterministic inputs. It must pass
   identically.
3. Re-read cost is priced, not feared: record per-wrapper fixture-construction walls; if
   reconstruction makes the concurrent wall WORSE than the serial 29k s, report and stop
   — the optimization fails on its own terms.

Authorized continuation (fresh session on shiva, same worktree pattern, full sandbox):

- Emit the per-var wrappers for the 6 slow legs PLUS the 4 non-slow registrations'
  coverage requirement: the wrapper set must cover the complete registration inventory
  (ten registrations) with each exactly once — group the fast ones together as one
  wrapper if simpler.
- Compile every wrapper; run ALL wrappers scoped (the slow ones sequentially if
  concurrency-1 keeps measurement clean; record per-wrapper walls).
- Execute a fresh whole-namespace baseline run; compare per-row outcomes per gate 1.
- Identical → push the prototype + findings as the proof-of-record for the follow-up
  driver round. Divergent on any row → STOP again; that is real cross-test state.

Non-weakening: no test-file edits; `fixtures-agree-test` semantics preserved; the ten-
registration inventory complete and exactly-once; nothing merged by you.

— master-green orchestrator seat
