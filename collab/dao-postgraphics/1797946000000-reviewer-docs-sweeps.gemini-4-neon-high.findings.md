Completed-GMT: 2026-12-23 18:28:00 GMT
Completed-Local: 2026-12-24 01:28:00 +0700
Coding-Agent: agy
Model: gemini-4-neon-high
Session-ID: fa345440-23d3-41e6-8769-689a67dc3d3e
Reviewed-Commits:
  - c79af405d6637488a9a6d82d947b39ffb85118f5 (merge: interpreter exact-definition sweep, 10 files, +65/-29)
  - f475de4ec1f8e3d7f8a9f4aa644c3a7d6cfb0181 (merge: v11 §5.0 doc follow-up, 2 files, +40/-3)
Checked-Against-Origin-Master: a548cdc59a43fb18ec35b68ee57a4d03af212656
Reviewed-Files:
  - docs/design/dao.stream.flow.v2.md
  - docs/design/dao.stream.md
  - docs/design/dao.postgraphics.v11.md
  - public/chp/blog/ast-datom-streams-bytecode-performance.blog
  - public/chp/blog/datomworld-as-kernel-os.blog
  - public/chp/blog/from-hilbert-space-to-godel.blog
  - public/chp/blog/many-syntaxes-one-ast.blog
  - public/chp/blog/plan9-datomworld.blog
  - public/chp/blog/structure-vs-interpretation.blog
  - src/cljc/yang/postgraphics/wgpu.cljc (read-only cross-check)
  - src/cljc/dao/stream/flow.cljc (read-only cross-check)
  - test/yang/postgraphics/stage_test.cljc (read-only cross-check)

# VERDICT: CHANGES-REQUIRED

Cross-family independent forward-fix review (Gemini reviewing two retroactively ratified Codex docs merges) against `origin/master` (`a548cdc59`), the original task prompts (`1797922500000-engineer-interpreter-definition-sweep.prompt.md`, `1797930000000-engineer-v11-s50-followup.prompt.md`), and the merged code in `src/cljc/yang/postgraphics/wgpu.cljc`, `src/cljc/dao/stream/flow.cljc`, and `test/yang/postgraphics/stage_test.cljc`.

## Executive Summary

Both Codex merges (`c79af405d` and `f475de4ec`) showed **strong minimal-diff discipline** at merge time: zero code files modified, clean `git diff --check`, all six edited `.blog` files valid EDN preserving essay voice, exact 204-file / 1,582-line sweep counts verified, zero broken cross-references at merge time, and **byte-for-byte preservation** of `docs/design/dao.postgraphics.v11.md` outside §5.0 (including §9 and every gate/tier).

Two inaccuracies that originated in `c79af405d` / `f475de4ec` (`v11.md:297` misattributing the lowering function to a manifest `:interpreter` key instead of `:yang.frontend/lowering-profile`, and `f475de4ec`'s bare `:seal`/`:complete` wording at `v11.md:320`) were already fixed on `origin/master` by `25b2070d6`.

However, **3 Major (P1) doc defects are active on `origin/master` (`a548cdc59`)** — one from post-`f475de4ec` code merges (`8ab7d30a5`, `d308c29f4`, `a548cdc59`) leaving `v11 §5.0` factually stale against `yang.postgraphics.wgpu.cljc`, and two regressions introduced by the subsequent consistency pass (`30d6c5fe7`/`508943c1e`) that undid invariants established by `c79af405d`. All three require a small, surgical docs-only forward-fix (~10 lines across 3 design docs).

---

## Active Forward-Fix Findings on `origin/master` (`a548cdc59`)

### F1 [Major — Round 2 / `v11 §5.0` accuracy vs merged `wgpu.cljc` & `flow.cljc`]
**Location:** `docs/design/dao.postgraphics.v11.md:317–318`

**Current text on `origin/master` (`a548cdc59`):**
> The [wgpu reducer](../../src/cljc/yang/postgraphics/wgpu.cljc) compiles **one lossless input per stage** under the standard [dao.stream.flow settlement rules](./dao.stream.flow.v2.md).
> Under A11 the adapter constructs a pipeline expression with `dao.stream.flow/pipe`, placing any upstream stages before the initialized wgpu reducer. It passes declarations and that value to `dao.stream.flow/evaluate`. Consumers inspect the named output and settlement disposition. A final writer receives a provisional copy. The merged adapter still uses the prior calling convention.

**Defects vs merged code:**
1. **`"The merged adapter still uses the prior calling convention."` is false.** `8ab7d30a5` migrated WGPU to A11, `d308c29f4` removed `yang.postgraphics.wgpu/evaluate` completely (concept-budget law), and `a548cdc59` consolidated `pipe` and `evaluate` into `dao.stream.flow`.
2. **`"Under A11 the adapter constructs a pipeline expression ... It passes declarations and that value to dao.stream.flow/evaluate."` misstates module ownership.** `src/cljc/yang/postgraphics/wgpu.cljc` exports `transform` (`:254–274`) and `stage` (`:277–280`, returning `{:fn transform :reducer true :result :control :init {...}}`), and does not call `dao.stream.flow/pipe` or `dao.stream.flow/evaluate`. **Callers** construct `(dao.stream.flow/pipe ... (yang.postgraphics.wgpu/stage generation pins) ...)` and invoke `dao.stream.flow/evaluate` directly (see `test/yang/postgraphics/stage_test.cljc:16–19, 80–81, 103–104, 141–142, 228–229`).
3. **`"A final writer receives a provisional copy."` disagrees with merged `dao.stream.flow/evaluate`.** In `src/cljc/dao/stream/flow.cljc` (`borrow`, `surface`, `run-booted!`), a caller-bound writable log on the egress name is borrowed directly as the topology output stream (requiring reader, writer, and descriptor surfaces) and receives provisional appends live during pumping — not as a post-settlement copy (`stage_test.cljc:136–148` confirms provisional records land in the bound log before the trailing item faults and yields `:partial`).

**Prescribed forward-fix (minimal replacement for line 318 only):**
> Callers construct a pipeline expression with `dao.stream.flow/pipe`, placing any upstream stages before `(yang.postgraphics.wgpu/stage generation pins)`, and pass `{:streams declarations}` and that expression to `dao.stream.flow/evaluate`. Consumers inspect the named output and settlement disposition; any caller-bound egress log receives provisional appends directly during pumping.

---

### F2 [Major — Round 1 / broken cross-reference coverage in `dao.stream.md`]
**Location:** `docs/design/dao.stream.md:792` (`## Composition`)

**Current text on `origin/master` (`a548cdc59`):**
> DaoStream defines only streams, cursors, and the operations above. In a pipeline, Flow reads with its cursor, applies the interpreter and appends emitted values to an ordinary output stream. Streams carry the values between stages.

**Defect:**
`c79af405d` fulfilled the owner sweep requirement by adding `[interpreter](./dao.stream.flow.v2.md#interpreter)` in `docs/design/dao.stream.md` §Composition. Subsequent commit `30d6c5fe7` (merged in `508943c1e`) reworded §Composition to clarify that streams (not a "pipe") carry values between stages, but inadvertently **dropped the markdown link**. `docs/design/dao.stream.md` now has zero cross-reference link to the canonical definition in `docs/design/dao.stream.flow.v2.md#interpreter`.

**Prescribed forward-fix (1-line edit at `docs/design/dao.stream.md:792`):**
> DaoStream defines only streams, cursors, and the operations above. In a pipeline, Flow reads with its cursor, applies the [interpreter](./dao.stream.flow.v2.md#interpreter) and appends emitted values to an ordinary output stream. Streams carry the values between stages.

---

### F3 [Major — Round 1 / canonical A9 `#### Interpreter` definition stripped on `origin/master`]
**Location:** `docs/design/dao.stream.flow.v2.md:226–230` (`### A9` / `#### Interpreter`)

**Current text on `origin/master` (`a548cdc59`):**
> #### Interpreter
>
> An interpreter is a curried function. Applied to a value it answers a value. A partially applied function awaiting one argument qualifies. The [interpreter boundary](#4-law-2--payload-agnosticism-inherited-restated) in §4 defines the plain adapter’s nil and reserved-value rules.
>
> Use `(flow/stateful reducer init)` for stateful or aggregating stages. Evaluation passes each item to the explicit reducer with its state. The reducer returns `::engine/state` and may supply `::engine/emit`. Only emitted records are published. Evaluation manages cursors, pumping, backpressure and settlement.

**Defect:**
At `c79af405d`, `#### Interpreter` contained the owner directive's full canonical definition verbatim. Commit `30d6c5fe7`/`508943c1e` validly fixed the "publishes the state the pipe reaches at settlement" ambiguity (v1 reducers publish only explicitly emitted records, not an implicit end-of-stream state flush), but over-trimmed `#### Interpreter` and **dropped two load-bearing clauses from the owner's canonical definition**:
1. **Boundary algebraic-effect clause:** settled outputs are interpreted as algebraic effects only at the boundary (never inside flow or pipe).
2. **Canonical instances (especially the Jolt runtime):** `inc` is an interpreter; a partially-applied parser awaiting its input is one; **the Jolt runtime is one (`program → state → input → next state + boundary effects`) — the runtime executes interpreters; it is not a different concept.** Without this clause in A9, the sweep's decision to retain the term "interpreter" for the Jolt runtime across 204 files loses its canonical grounding.

**Prescribed forward-fix (minimal additive 2 sentences under `#### Interpreter` at `docs/design/dao.stream.flow.v2.md:228–230`):**
Keep the consistency-ruling's explicit-emission correction intact, and restore the boundary-effect rule and canonical instances:
> Settled outputs are interpreted as algebraic effects only at the boundary (never inside `flow/pipe` or `flow/evaluate`). Instances: `inc` is an interpreter; a partially-applied parser awaiting its input is one; the Jolt runtime is one (`program → state → input → next state + boundary effects`) — the runtime executes interpreters; it is not a different concept.

---

## Round-by-Round Detailed Verification

### Round 1: `c79af405d` — Interpreter-Definition Sweep

| Check | Result | Evidence |
|---|---|---|
| Minimal-diff discipline | **PASS** | `git diff --numstat c79af405d^1 c79af405d`: 10 files (1 findings report `+28/-0`, 9 content files `+37/-29`; 55 changed lines excluding the 11-line canonical block, under `<60` target). Zero code files, zero `.chp` files, `git diff --check` clean. |
| 204-file sweep & grep counts | **PASS** | Independently verified via `git ls-tree` + line scan across `docs/` and `public/` (`*.md`, `*.blog`, `*.chp`): `c79af405d^1` = 335 files, 204 matching files, 1,582 matching lines; `c79af405d` = 335 files, 204 matching files, 1,585 matching lines (exact match to engineer report). |
| Category D completeness & Jolt disambiguation | **PASS** | Full corpus pattern scan on `origin/master` (43 definitional-pattern hits, 13 Jolt+interpreter co-occurrences) surfaced zero missed competing definitions and zero ambiguous Jolt runtime first uses. `AGENTS.md` and `docs/design/datom.world.md` have no glossary and are consistent with A9. |
| Canonical definition accuracy vs A9 | **PASS at `c79af405d`; REGRESSED on `origin/master` (F3)** | `c79af405d` matched the owner directive verbatim. Subsequent `30d6c5fe7`/`508943c1e` stripped the algebraic-effect boundary clause and canonical instances (including Jolt runtime) — see **F3**. |
| Site `.blog` EDN validity & voice | **PASS** | All 6 edited `.blog` files (`ast-datom-streams-bytecode-performance.blog`, `datomworld-as-kernel-os.blog`, `from-hilbert-space-to-godel.blog`, `many-syntaxes-one-ast.blog`, `plan9-datomworld.blog`, `structure-vs-interpretation.blog`) unchanged since `c79af405d`, parse cleanly via `clojure.edn/read-string` as `PersistentArrayMap` with keys `[:blog/title :blog/date :blog/abstract :blog/content]`. Each edit removes a conflicting "X is/are Y" definition while preserving essay voice and introducing no terminology drift. |
| Cross-references | **PASS at `c79af405d`; REGRESSED on `origin/master` (F2)** | At `c79af405d`, all relative links and anchors (`#interpreter`, `./dao.stream.flow.v2.md#interpreter`) resolved with 0 broken links. On `origin/master`, `v11.md:297` still resolves cleanly, while `dao.stream.md:792` lost its link in `30d6c5fe7` — see **F2**. |
| Historical defects originated in `c79af405d` | **RESOLVED on `origin/master`** | (1) `v11.md:297` claimed `The manifest’s :interpreter pins the lowering function...`, but the frontend manifest uses `:yang.frontend/lowering-profile` (fixed in `25b2070d6`). (2) `flow.v2.md` follow-on text cited informal `fn-with-:reducer-map` instead of `::flow/reducer` metadata (superseded by `(flow/stateful reducer init)` in `508943c1e`). |

### Round 2: `f475de4ec` — `dao.postgraphics.v11.md` §5.0 Follow-Up

| Check | Result | Evidence |
|---|---|---|
| Minimal-diff discipline | **PASS** | `git diff --numstat f475de4ec^1 f475de4ec`: 2 files (`docs/design/dao.postgraphics.v11.md` `+9/-3` = 12 lines, under `<20` target; plus findings file `+31/-0`). Zero code files touched; `git diff --check` clean. |
| Gate text fidelity (§9 & non-§5.0 byte equality) | **PASS** | Programmatic byte-for-byte comparison of `docs/design/dao.postgraphics.v11.md` before `### 5.0` and from `### 5.1` through EOF (including §9 Verification Matrix, W2 encode, Sparse/Game admission, SDR/HDR parity tiers, and all gates) confirmed `before_5.0_equal=True` and `after_5.0_equal=True` across `f475de4ec^1 -> f475de4ec` AND `f475de4ec^1 -> origin/master (a548cdc59)`. |
| A9 quote fidelity (`v11.md:297`) | **PASS** | `"An interpreter is a curried function. Applied to a value it answers a value."` matches `dao.stream.flow.v2.md` A9 verbatim, with valid `./dao.stream.flow.v2.md#interpreter` link. |
| Pipe/evaluate architecture accuracy vs `wgpu.cljc` | **PASS at `f475de4ec`; STALE/FALSE on `origin/master` (F1)** | At `f475de4ec`, line 318 matched the pre-A11 `yang.postgraphics.wgpu/evaluate` wrapper. On `origin/master` (`a548cdc59`), `yang.postgraphics.wgpu/evaluate` was deleted (`d308c29f4`), `pipe`/`evaluate` consolidated into `dao.stream.flow` (`a548cdc59`), and line 318 falsely states both that an adapter constructs/evaluates the pipe and that `"The merged adapter still uses the prior calling convention."` — see **F1**. |
| Provisional records, trailing-item fault, commitment gate & `:premature-end` (`v11.md:320–321`) | **PASS** | Verified line-for-line against `src/cljc/yang/postgraphics/wgpu.cljc:254–274` (`transform`: `:kind` `:seal`/`:complete` emits `[[:artifact ...] [:diagnostic {:status :ok :source (:source pins)}]]`, sets `:sealed true`, faults trailing items via `(check (not sealed) :after-seal)`), `test/yang/postgraphics/stage_test.cljc:45–53, 112–119, 136–153` (`consume` gate: `:complete` + exact `{:artifact 1 :diagnostic 1}` commits; `:partial` commits nothing even when both records arrived; `:complete` without `:artifact` reports `:premature-end`), and `docs/design/dao.stream.flow.v2.md` §5 (`verdict`). |
| `yang.stage` retention & `:prepared` check (`v11.md:323–341`) | **PASS** | Line 323 (`For stages that still use [yang.stage]...`) and line 339 (`A yang.stage transform either emits...`) cleanly preserve v10 frozen-baseline `yang.stage` semantics while scoping them away from the migrated wgpu reducer. Zero occurrences of `prepared` in `v11.md` before or after. |
| Historical defects originated in `f475de4ec` | **RESOLVED on `origin/master`** | (1) Retained `c79af405d`'s `:interpreter` manifest misattribution at line 297 (fixed in `25b2070d6`). (2) Line 320 wrote `A :seal for accumulated members or a self-contained :complete input`, blurring map items (`:kind :seal` / `:kind :complete`) with A9 bare control keywords (fixed in `25b2070d6`). |

---

## Minor / Informational Observations (Non-Blocking)

1. **`docs/design/dao.postgraphics.v11.md:320`** — `"The reducer keeps reading so any trailing item faults the generation."` mirrors `wgpu.cljc:255–256`'s docstring (`Keep reading so any trailing item faults the generation`), though strictly under A9/DaoStream, **Flow** owns the cursor and keeps reading while the reducer stays open and faults on any trailing item (`:after-seal`). Fine as-is or tighten opportunistically when applying **F1**.
2. **`docs/design/dao.postgraphics.v11.md:39` & `:489`** — The Layer 2 ASCII diagram (`sealed definitions → yang.stage transforms → static artifacts`) and §7 Transplant ledger (`Use existing yang.frontend and yang.stage`) still mention `yang.stage` broadly. Leaving them untouched in `f475de4ec` was correct per the strict §5.0-only brief; track if a later whole-doc v11 cleanup pass runs.
3. **`docs/design/dao.stream.md:552–553, 567`** — `"hand a cursor to another interpreter"` remains in the standalone-DaoStream Cursors section (outside Flow pipes). Consistent with DaoStream's transport layer where standalone readers may be interpreters/drivers; no change required.
