Created-GMT: 2026-12-27 15:31:56 GMT
Created-Local: 2026-12-27 22:31:56 +07
Coding-Agent: qwen
Session-ID: 93131c5b-eecf-46f0-a030-f59e59e95438

# Task: Phase A Specification Reconciliation — Apply Architect Audit Amendments to `dao.star.v3.md` and Sibling Specs

Role: Scoped / Subagent (Documentation & Specification Editor)

Implementers:
- Model: qwen4-max | Assigned: 2026-12-27 22:31:56 +07 | Status: active | Rationale: Cross-family doc-amendment author (Qwen) implementing the GPT/Codex Lead System Architect's Phase A specification reconciliation findings so the Codex Architect can independently verify the resulting diff.

## Owner Instruction

The Owner confirmed `docs/design/dao.star.v3.md` is the definitive application architecture spec and authorized applying the Architect's Phase A specification reconciliation amendments before any code changes.

## Authorized Files (Bounded Write Scope — Docs Only)

You may edit **ONLY** these 5 design documentation files inside the current worktree (`/Users/sto/workspace/datomworld-dao-star-v3-reconcile`):
1. `docs/design/dao.star.v3.md`
2. `docs/design/dao.gui.md`
3. `docs/design/dao.gui.v2.md`
4. `docs/design/dao.gui.event.v2.md`
5. `docs/design/dao.html.md`

Do **NOT** edit any source files (`src/`), test files (`test/`), or any other files. Do **NOT** run `git commit`, `git push`, or `git merge`.

## Source of Truth to Apply

Read the full Lead System Architect audit report at:
`/Users/sto/workspace/datomworld/collab/dao-star/1798366760000-architect-dao-star-v3-spec-audit.gpt-6.3-astra.findings.md`

Apply **all** Phase A amendments (Sections 2, 3, 4, 5, 10, and 13 Phase A of that report) surgically and faithfully:

### 1. Amendments to `docs/design/dao.star.v3.md`
- **Governance status (§2 of audit):** Mark `dao.star.v3.md` as **definitive** for unified application architecture & semantic UI topology (while explicitly distinguishing inherited specialist contracts — `datom.world.md`, `datom.world.abi.md`, `dao.postgraphics.v11.md`, Mode 1/2 session/custody/lease proofs — from superseded historical implementation descriptions).
- **C-01 (Software terminal topology):** Fix the Stage 3/4 diagram and prose (`dao.star.v3.md:61–64, 119`) so `yang.postgraphics.software` (CPU oracle / Canvas) is an independent Layer 1 consumer parallel to `yang.postgraphics.wgpu` → `dao.nao.wgpu`, NOT a consumer of `dao.nao.wgpu` commands.
- **C-02 (Polyglot execution & portability envelope):** Qualify `dao.star.v3.md:34, 104, 142–159` to distinguish the three implementation categories: (1) Admitted Yin pass (portable on `yin.vm`), (2) Local pure compiler (explicitly local installed binding, e.g., `yang.stage`), and (3) Host realization terminal — rather than claiming every pure Yang stream transformer is universally executable on `yin.vm`.
- **C-06 (Platform accessibility bridges):** Update the Stage 2/3 diagram and prose (`dao.star.v3.md:53–58, 121`) so direct Stage 2 observers see semantic accessibility metadata/intent, while platform accessibility bridges requiring screen bounds and spatial interaction join confirmed presented geometry (`dao.gui.v2.md` §7, `dao.postgraphics.v11.md` §4.1).
- **C-07 (BoxConstraints keywords):** Fix `:min/max-width` / `:min/max-height` (`dao.star.v3.md:88`) to spell out `:min-width`, `:max-width`, `:min-height`, `:max-height` (preserving `:unbounded`).
- **C-08 (ABI filename & closure custody):** Replace abbreviated `abi.md` with `datom.world.abi.md` (`dao.star.v3.md:94, 134`) and clarify that the negative contract excludes **host closures and inadmissible executable values** while permitting admissible portable plain-data VM closures/continuations under custody rules.
- **G-01 (Direct agent writes):** Replace the ambiguous phrase "direct agent datom writes" (`dao.star.v3.md:169` and Stage 3/4 prose) with explicit admission semantics: AI/headless agents submit data intents through the **exact same serialized application admission and occurrence-checking gate** as Peer View A and Peer View B — never bypassing occurrence/custody rules to mutate canonical state directly.
- **G-02 (Publication linearization):** Explicitly state Mode 1's publication barrier (lineage grant observation, serialized multi-peer ingress order, occurrence recheck, `:dao.stream/ok` on complete-history session-facts before publishing UI bearing the successor token, and stale re-projection without advancement).
- **G-03 (Mode 2 migration cut):** Explicitly state what Stage 0 UCF migration excludes (live stream handles, device writers, local compiler bindings, terminal arenas/attempts, host-local leases) and preserve the distinction between public occurrence `O` and custody occurrence `K`.
- **G-04 (Custom pixel/shader contributors):** Clarify `:gui/surface` contributor admission: separate verified semantic and lowering manifests, `dao.postgraphics.v11.md` §2.1.2 UAST restrictions (no captured functions, indirect calls, effects, recursion, or unproven indexing — avoid loose "closure" wording), and single-owner sealed-revision custody (distinct from foreign-surface `:view/surface`).
- **G-05 (`:gui/portal`):** Clarify `:gui/portal` (either as Stage 1 syntax sugar for `:gui/viewport-3d` or its explicit Stage 2 lowering) and keep `:gui/surface` distinct from `:gui/foreign-surface` (`:view/surface`).
- **G-06 (Action declaration vs. invocation):** Distinguish `:dao.ui/action` (declarative command definition) from qualified invocation envelopes (`:dao.star/occurrence` + `:dao.star/input` carrying `:action/id`, `:node-id`, `:arguments`), preserving the four distinct identities (`:gui/id`, `:node-id`, `:action/id`, `:dao.star/occurrence`).
- **G-07, G-08, G-09, G-10:**
  - Document the deterministic policy evaluation order for focus/intercept policies (cross-referencing `dao.gui.event.v2.md` and `dao.html.md`).
  - Explicitly distinguish `yang.stage` (driver-owned stream transforms), Flow v2 (`flow/pipe` + `flow/evaluate` for finite static compilation), and Flow v1 (live multi-port cadence/device graphs).
  - Clarify visibility/managed semantics, cache invalidation dependencies, and edit-coalescing boundaries.
  - Fix the "Four-Stage" heading vs Stage 0–4 (rename to five stages or explicitly classify Stage 0 as application core + Stages 1–4 as UI pipeline), add CLJD to shared conformance gates (`star3-1`), tighten `star3-1`..`star3-5` acceptance wording per audit §10 (e.g., behavioral arrow-key claim rather than coupling to `navigation/step-keyboard`, qualified `< 1 ms` variable-height lookup after explicit index construction, zero compiler-kernel change scoped to syntactic container expansions, exact texel-mapping parameters in `star3-4`, and `html-3` + Mode 2 dual-attach proof in `star3-5`).

### 2. Surgical Amendments to Sibling Specs
Keep changes strictly scoped to resolving the audit's cited contradictions and gaps — do **not** rewrite unrelated sections:
- **`docs/design/dao.gui.md`** (C-03, C-04):
  - Add a clear status/alignment note at the top (preserving historical v1 provenance) noting that under `dao.star.v3.md` and `dao.postgraphics.v11.md`, semantic `dao.gui` is the shared cross-peer boundary, measured Layer 1 `dao.postgraphics` World (`:world`) supersedes flat `:frame` ops for visual compilation, and host function components are strictly local to a compiler invocation (not portable across `dao.stream`; portable forms use data, component addresses, or admissible VM representations per `datom.world.abi.md`).
- **`docs/design/dao.gui.v2.md`** (C-03, C-05):
  - Align the output contract (`compile` returning `{:world :cache-out :diagnostics}`, marking flat `:frame` and `:target/push` / persistent-target GPU metadata as historical v6/v7 provenance superseded by `dao.postgraphics.v11.md` and `dao.star.v3.md`).
  - Align §5 styling/theming to reflect shared pure-data theme & pseudo-class cascade resolution with separate visual-token lowering (`dao.postgraphics`) and HTML/CSS lowering (`dao.html`).
- **`docs/design/dao.gui.event.v2.md`** (G-07):
  - Add a concise section specifying the `dao.star.v3.md` declarative focus/interception policy extensions (`:focus/consumes-keys`, `:focus/cycle-root`, `:focus/trap?`, `:focus/default?`, `:focus/restore-id`, `:event/intercept`) and their deterministic 8-step evaluation order, nested modal push/dismissal/fallback rules, and active-capture behavior when a modal appears.
- **`docs/design/dao.html.md`** (G-07, G-04/C-05):
  - Add alignment notes for `dao.star.v3.md`: shared theme/pseudo-class style intent lowered exclusively by `dao.html` into validated CSS (preserving §3.1 4-boundary escaping), declarative focus-trap/cycle-root/restore-id parity (still forbidding negative HTML `tabindex`), and `:gui/surface` declarative fallback/dual-attach slot handling alongside `:gui/viewport-3d` / `:gui/foreign-surface`.

## Verification Before Finishing

Run `git status --short` and `git diff --stat` to confirm only the 5 authorized design docs were modified.

## Required Output Format

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: qwen
Session-ID: 93131c5b-eecf-46f0-a030-f59e59e95438
```

Then provide a concise checklist mapping each audit ID (`C-01`..`C-08`, `G-01`..`G-10`, plus governance status) to the exact file(s) and line range(s) updated.
