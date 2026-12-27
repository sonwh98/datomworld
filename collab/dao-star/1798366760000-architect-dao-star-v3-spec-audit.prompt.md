Created-GMT: 2026-12-27 10:19:20 GMT
Created-Local: 2026-12-27 17:19:20 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Architecture Review — `dao.star.v3.md` Cross-Spec Contradiction Audit & Peer View A Reconciliation

Role: Lead System Architect

Implementers:
- Model: gpt-6.3-astra | Assigned: 2026-12-27 17:19:20 +07 | Status: active | Rationale: Cross-family Lead System Architect read-only audit of `dao.star.v3.md` against all sibling specs and the Gemini-authored Peer View A adapter proposal before any code changes.

## Owner Instruction (Exact Quote)

> "`docs/design/dao.star.v3.md` is the definitive spec. have an architect review it and identify any contradictions it has with other specs . do this before making any code changes"

## Objective

Perform a thorough, read-only architecture review of `docs/design/dao.star.v3.md` against all governing and sibling design specifications in this repository, plus the prior Peer View A adapter proposal (`collab/dao-postgraphics/1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md`).

Do **not** edit any files. Produce the complete deliverable in your final response without waiting for human input.

## Read First

1. Bedrock authorities:
   - `docs/design/datom.world.md`
   - `docs/design/datom.world.abi.md`
2. Definitive target spec under review:
   - `docs/design/dao.star.v3.md`
3. Sibling specs referenced by or overlapping with `dao.star.v3.md`:
   - `docs/design/dao.postgraphics.v11.md`
   - `docs/design/dao.gui.md`
   - `docs/design/dao.gui.v2.md`
   - `docs/design/dao.gui.event.md`
   - `docs/design/dao.gui.event.v2.md`
   - `docs/design/dao.html.md`
   - `docs/design/dao.star.md`
   - `docs/design/dao.star.mode2.md`
   - `docs/design/dao.star-standalone.md`
   - `docs/design/yang.preludes.md`
   - `docs/design/yang.scheme.md`
   - `docs/design/dao.stream.flow.v2.md`
4. Prior Peer View A adapter proposal (for reconciliation):
   - `collab/dao-postgraphics/1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md`
5. Relevant existing implementation boundaries (spot-check where specs claim existing names/behaviors, e.g., `src/cljc/dao/gui/compiler.cljc`, `src/cljc/dao/gui/event.cljc`, `src/cljc/dao/gui/layout.cljc`, `src/cljc/dao/postgraphics/world.cljc`, `src/cljc/dao/star/driver.cljc`, `src/cljc/yang/postgraphics/`).

## Evaluation Criteria

Evaluate foundational invariants, ownership boundaries, explicit state and control flow, concurrency and linearization, dynamic extension, host isolation, CLJ/CLJS/CLJD portability, migration risk, completion criteria, and cross-spec contradictions.

Specifically check and report:

1. **Contradictions with higher-precedence bedrock specs (`datom.world.md`, `datom.world.abi.md`):**
   - Does anything in `dao.star.v3.md` violate the 6 non-negotiable invariants (no hidden global state, no implicit control flow, no callbacks, no shared mutable state, no layer collapsing, no assumed graphs), Axiom 1/2/3/4, "Derive, don't persist", or `datom.world.abi.md` custody/closure/host-boundary rules?
2. **Contradictions with sibling specs (`dao.postgraphics.v11.md`, `dao.gui*.md`, `dao.gui.event*.md`, `dao.html.md`, `dao.star*.md`, `yang.*.md`, `dao.stream.flow.v2.md`):**
   - Schema, key, or tag collisions (e.g., `:gui/surface` vs `:view/surface`, `:dao.ui/action` vs `:dao.star/action`, `:focus/consumes-keys` / `:focus/cycle-root` / `:focus/trap?` / `:event/intercept` vs `dao.gui.event.v2.md` and `dao.html.md`).
   - Ownership boundary clashes (e.g., Stage 1 macro expansion vs `dao.gui.compiler`, Stage 3 theme/pseudo-class pass vs `dao.html`'s CSS lowering, `:gui/surface` pixel/shader contributors vs `dao.postgraphics.v11.md` §2.1/§2.2/§3.2.1/§5.0, `yang.stage` / `dao.stream.flow` v1 vs v2).
   - Mode 1 / Mode 2 (`dao.star.md`, `dao.star.mode2.md`) lineage/occurrence/lease invariants vs Stage 0–4 topology (e.g., publication ordering gate, UCF migration of Stage 0 without migrating Stage 3/4, stale occurrence idempotency).
   - `yang.preludes.md` / `yang.scheme.md` compilation model vs `dao.star.v3.md`'s claim of polyglot Stage 1–3 passes running on `yin.vm` over `[e a v t m]` datoms.
   - Because the Owner declared `dao.star.v3.md` definitive, clearly state for each contradiction whether the sibling spec needs an amendment to conform to `dao.star.v3.md` OR whether `dao.star.v3.md` itself needs a surgical correction (e.g., where it conflicts with bedrock axioms or cites non-existent/mismatched symbols/sections).
3. **Reconciliation with the Peer View A Adapter Proposal (`1798317000-architect-peer-view-a-adapter.gemini-4-neon-high.findings.md`):**
   - Identify every discrepancy between the Peer View A proposal (including `peer-a-1` boundaries and `OD-1..OD-5`) and `dao.star.v3.md` (including `star3-1..star3-5`).
   - State concretely what must change in the Peer View A plan (and which of `OD-1..OD-5` are already decided by `dao.star.v3.md` vs still genuinely open for the Owner).
4. **Distinguish** true architectural contradictions from implementation gaps or intentionally deferred work.

## Required Output Format

Begin the final response exactly with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact thread_id if known, else omit or state pending>
```

Then include:
1. **Executive Summary** (counts of Critical / High / Medium / Low contradictions, plus overall verdict on `dao.star.v3.md` coherence).
2. **Contradictions & Findings Table / Detailed Entries** using:
   `severity | file:line | invariant/evidence | recommended correction`
   (citing exact `file:line` on BOTH `dao.star.v3.md` and the conflicting spec).
3. **Peer View A Proposal (`peer-a-1` & `OD-1..OD-5`) Reconciliation** against `dao.star.v3.md`.
4. **Confirmed Properties That Passed Review** (explicitly list cross-spec contracts verified to be aligned).
5. **Implementation Gaps / Intentionally Deferred Work** (separated from contradictions).
