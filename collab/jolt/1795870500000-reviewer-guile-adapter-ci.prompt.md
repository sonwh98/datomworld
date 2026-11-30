Created-GMT: 2026-11-29 01:30:00 GMT
Created-Local: 2026-11-29 08:30:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: glm
Session-ID: pending (provider-generated)
# Task: Cross-family review of Phase 3c (`guile/adapter-ci`)

Role: Reviewer (adversarial, implementation review)

Implementers:
- Model: glm-5.3 | Assigned: 2026-11-29 08:30 +07 | Status: active | Rationale: GLM-family reviewer against the GPT-family implementer (codex gpt-6.2-sol); agy quota exhausted until ~2026-12-04

## Object under review

Fork branch `guile/adapter-ci`, commits `0018f9f0` + `04ed5699` on base
`guile/adapter-gates@e0ccc87a`, read-only clone
`/Users/sto/workspace/jolt-guile-adapter-ci`. Implementer report:
`build/1795869500000-engineer-guile-adapter-ci.gpt-6.2-sol.findings.md`
(copied into the worktree). Note: the branch does NOT contain the two
post-review commits on `guile/adapter-gates` (`e0ccc87a` gambitgencheck
fail-fast, `e4a17301` gen-seed python3 fallback) — they will merge forward
at slice close; judge 3c on its own delta but flag any interaction you
see.

## Governing documents

- `host/guile/DESIGN.md` — "Emitter target and qualification", "Gates and
  CI", slice-3c row.
- `host/guile/AUDIT.md`.

## Review focus (adversarial)

1. **Conditional audit completeness.** The implementer's table claims every
   `:gambit`/`:chez` conditional in `jolt-core/jolt/backend_scheme*` takes
   the generic path on `:guile`. Grep for reader conditionals and target
   branches the table does NOT list; check the `:guile` target
   (`:unsafe-prefix ""`) is actually selected in `target-prims` and that
   Chez remains the default. The pre-existing `stdlib/jolt/socket/native.clj`
   reader conditionals (kondo-red, pre-existing) are out of 3c scope —
   confirm 3c did not touch that file.
2. **CI wiring honesty.** `tests.yml` + `ci/build-guile.sh` +
   `ci/guile-witnesses.sh` + `setup-chez` action: self-contained (no
   datomworld checkout, no credentials), Guile 3.0.11 checksum-pinned,
   `JOLT_REQUIRE_GUILE=1` on provisioned jobs, Guile gates behind required
   `test`, Darwin independent of required test, no gate that can read green
   while skipping. Validate the yaml (ruby -ryaml) and the shard lists.
3. **Emitter/eval qualification.** The new emitted-form and evaluation
   assertions in the gates (refusals for pointer/variadic/layout/callable
   FFI, generic dispatch paths, case-lambda arities) must match
   DESIGN.md's degradation matrix and AUDIT.md verdicts; refusals must be
   message-carrying.
4. **P3 riders.** All four accepted-review P3 debts claimed complete
   (kernel record ops, profiling probes, `>=1` pass floor, records header)
   — verify each landed and is asserted, not decorative.
5. **Regression integrity.** Orchestrator-verified on the tip: guilecheck
   141 passed 0 failed (up from 132), adaptercheck both legs satisfied,
   tests.yml valid yaml. Do not re-run those. `make unit` runs only if you
   find jolt-core files changed beyond emitter branches (diff first).

## Rules

Read-only (modify no file, commit nothing); findings in your final
message with severity + file:line evidence; foreground with explicit
timeouts; no owner questions.

## Deliverable

Final message: standard header fields, per-focus findings, verdict
**ACCEPT**, **ACCEPT-WITH-NOTES**, or **REJECT** (exact blockers). The
orchestrator promotes it to
`collab/jolt/1795870500000-reviewer-guile-adapter-ci.glm-5.3.findings.md`.
