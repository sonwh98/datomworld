Created-GMT: 2026-11-29 00:10:00 GMT
Created-Local: 2026-11-29 07:10:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: Cross-family review of Phase 3b (`guile/adapter-gates`)

Role: Reviewer (adversarial, implementation review)

Implementers:
- Model: gemini-4-argon-high | Assigned: 2026-11-29 07:10 +07 | Status: active | Rationale: Gemini-family reviewer against the GPT-family implementer (codex gpt-6.2-sol)

## Object under review

Fork branch `guile/adapter-gates`, commit `73d6fdca` on base
`guile/adapter-core@c02320c5`, read-only clone
`/Users/sto/workspace/jolt-guile-adapter-gates`. Implementer report:
`/Users/sto/workspace/datomworld/collab/jolt/1795866400000-engineer-guile-adapter-gates.gpt-6.2-sol.findings.md`.

## Governing documents

- `host/guile/DESIGN.md` in the clone — the accepted ruling; its "Gates and
  CI" section and slice-3b row govern the gate inventory, allowlist rules
  and content-assertion requirements.
- `host/guile/AUDIT.md` — the capability matrix.

## Review focus (adversarial)

1. **Gate honesty.** Each new gate (`guilegen`, `guilegencheck`,
   `guileseed`, `guileseedcheck`, `guilekernel`, `guileeval`, `guileboot`,
   `guileunbound`, `guilevars`, `guilestatics`, `guiletwins`,
   `guileprofile`) must assert on output content with a watchdog. Check
   for: verdicts printed unconditionally, exit-code-only checks, checks
   that can pass while skipping work, missing `JOLT_REQUIRE_GUILE`
   escalation on skips. Required mode must reject an absent executable AND
   a wrong interpreter.
2. **Byte-stability mechanics.** `guilegencheck`/`guileseedcheck`
   regenerate into a temp dir and diff. Orchestrator note: in one run on
   the committed tip, `make gambitgencheck` reported "STALE" with
   `diff: tmp.../records-gambit.ss: No such file or directory` — the tmp
   generation produced no output and the gate called that stale. A
   regeneration then produced byte-identical output (tree clean). Judge
   whether the generator/check scripts can fail to emit under plausible
   conditions (environment, concurrency, missing JOLT_CHEZ) and whether
   the gate distinguishes "generation failed" from "output drifted". This
   is either a P1 (gate can mislead) or a P2/P3 depending on
   reproducibility — try to reproduce both branches.
3. **Generated provenance.** `records-guile.ss` from the four Chez records
   files and `host/guile/seed/{prelude,image}.ss` cross-mint: same source
   provenance and drift rules as Gambit; `remint.sh` propagates failure
   from either generator; allowlists name only target-owned files.
4. **Semantics behind the gates.** `guileboot` reaching BOOT-OK, the
   `guileeval` assertions (compiler reset, atomic protocol/instance cache
   emission, traced catches, once closures, named FFI refusal) and
   `guileprofile`'s public-regex refusal must match the design's
   degradation matrix — the regex refusal must be message-carrying and
   the compiler's internal regex use must stay internal.
5. **Regression integrity.** The delegate claims `gambitgencheck`,
   `gambitseedcheck`, `gambitcheck`, `deadhost`, `portcheck`, `mirrordrift`,
   `emittedheads`, `selfhost` green. The orchestrator independently re-ran:
   `guilegencheck` rc=0 ("records-guile.ss is current"),
   `guileseedcheck` rc=0 ("both Guile seed files are current"), `guileboot`
   rc=0 BOOT-OK, `guileeval` rc=0 PASS (full), `guilekernel` rc=0,
   and after a `make gambitgen` producing byte-identical output:
   `gambitgencheck` rc=0. Do not re-run those; read code instead.
6. **Design conformance.** Anything built that the design does not
   sanction, or required by the design and silently missing. Note the
   implementer's own open item: `guilesourceload` remains Phase 4 work
   because no source-loader driver existed on the base — verify the
   design's slice-3b row actually permits that deferral.

## Verification you may run

Foreground, generous timeouts. You may run the individual gates and
focused probes; do not run `make unit` (orchestrator already verified the
tip's unit gate 2511/2511 on the base and the commit touches no
jolt-core file — confirm that by diff). mise tools under
`~/.local/share/mise/installs/{chezscheme/10.4.1,gambit/4.9.8,guile/3.0.11}`;
pass `CHEZ=`/`GAMBIT_PREFIX=`/`GUILE_PREFIX=`/`JOLT_CHEZ=` explicitly.

## Rules

- Read-only: modify no file, commit nothing; findings in the final
  message.
- Severity (P1/P2/P3) with file:line evidence; no speculation.
- Do not ask the owner questions.

## Deliverable

Final message: standard header fields, per-focus findings, verdict
**ACCEPT**, **ACCEPT-WITH-NOTES**, or **REJECT** (exact blockers). The
orchestrator promotes it to
`collab/jolt/1795867500000-reviewer-guile-adapter-gates.gemini-4-argon-high.findings.md`.
