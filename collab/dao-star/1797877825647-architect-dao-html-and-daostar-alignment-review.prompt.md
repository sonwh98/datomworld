Created-GMT: 2026-12-21 18:30:25 GMT
Created-Local: 2026-12-22 01:30:25 +07
Coding-Agent: codex
Model: gpt-6.2-astra

# Task: Lead System Architect Review — `dao.html` Specification & Unified `dao.star` Design Doc Alignment

Role: Lead System Architect
Implementers:
- Model: gemini | Drafted `docs/design/dao.html.md`, deprecated old framing in `docs/design/dao.star.md`, and aligned `dao.gui.v2.md`, `dao.star.mode2.md`, `dao.star-standalone.md`, and `dao.stream.http.server.md`

## Constraints
- **Read-only review.** Do NOT modify any files or run git write commands.
- All paths below are relative to `/Users/sto/workspace/datomworld`.

## Context & Objective
Under the unified architecture published in `public/chp/blog/daostar-unified-app-development.blog`:
- **`dao.star`** is `datom.world`'s unified application development architecture across desktop, mobile, web, gaming, and VR (a single terminal-agnostic `yin.vm` app core emitting semantic `dao.gui` datoms onto `dao.stream`).
- **`dao.postgraphics`** (Peer View A: Layer 1 semantic visual IR → Layer 2 `yang.postgraphics.*` compilers → Layer 3 `dao.nao.wgpu` WGPU-as-a-`dao.stream` substrate) and **`dao.html`** (Peer View B: semantic HTML5/ARIA + Datastar SSE compiler over `dao.stream.http.server`) are **peer views** of the exact same `dao.gui` stream.
- Neither `dao.nao.wgpu` nor `dao.stream.http.server` is a peer view — both are graphics/network-agnostic `dao.stream` substrates.

We drafted the new canonical `docs/design/dao.html.md` specification, marked the old HTML-only framing in `docs/design/dao.star.md` as deprecated (while preserving historical Mode 1/2 proofs and rulings), and aligned four related design docs (`dao.gui.v2.md`, `dao.star.mode2.md`, `dao.star-standalone.md`, `dao.stream.http.server.md`).

## Files Under Review
Inspect the new file and the git diffs of the modified files (`git diff -- docs/design/`):
1. `docs/design/dao.html.md` (new)
2. `docs/design/dao.star.md` (deprecation & supersession header)
3. `docs/design/dao.gui.v2.md` (peer-view alignment with `dao.postgraphics.v11.md` and `dao.html.md`)
4. `docs/design/dao.star.mode2.md` (unified `dao.star` / `dao.html` alignment note)
5. `docs/design/dao.star-standalone.md` (`dao.html` Mode 1 framing alignment)
6. `docs/design/dao.stream.http.server.md` (example reference alignment to `dao.html`)

## Authoritative References to Cross-Check Against
- `docs/design/datom.world.md` & `docs/design/datom.world.abi.md`
- `docs/design/dao.postgraphics.v11.md` (§2 negative contract, Layer 1/2/3 split, `dao.gui.compiler`)
- `docs/design/dao.gui.event.v2.md`
- `docs/design/dao.lease.md`
- `public/chp/blog/daostar-unified-app-development.blog`

## Specific Audit Focus Areas
1. **Axiom & boundary integrity:** Does `dao.html.md` cleanly separate (a) `dao.star` app core, (b) `dao.gui` semantic UI datoms, (c) `dao.html` peer view, and (d) `dao.stream.http.server` substrate, with zero layer collapsing and exact symmetry with `dao.postgraphics` over `dao.nao.wgpu`?
2. **`dao.gui.v2` → `dao.html` lowering & event parity:** Are there any semantic mismatches, missing `dao.gui.v2` primitives, or broken invariants between `dao.html.md` §3 (`render` + `decode-signals` + canonical `dao.gui.event` normalization) and `dao.gui.v2.md` / `dao.gui.event.v2.md` (e.g. `:node-id` vs `:gui/id`, focus/IME causality, scroll/virtualization, GPU-node fallback slots, XSS escaping)?
3. **Session/lineage/lease preservation:** Did the migration of Mode 1 session/lineage/lease rules into `dao.html.md` §4 accidentally drop, weaken, or contradict any owner/architect rulings from `dao.star.md` (e.g., direct-handle drain before unknown classification, stale-subscribe event-stream rule, `:dao.lease/max` cap on subscriptions, gap reconciliation, Mode 2 UCF carrier separation, namespace rename `:dao.star/lineage` vs `:dao.html/lineage`)?
4. **Cross-doc consistency & non-destructive deprecation:** Are `dao.star.md`, `dao.gui.v2.md`, `dao.star.mode2.md`, `dao.star-standalone.md`, and `dao.stream.http.server.md` internally consistent with `dao.html.md` and `dao.postgraphics.v11.md` without breaking existing implemented code contracts (such as Mode 2 Slices 0–2)?
5. **Acceptance gates (`html-1`–`html-4`):** Are the slices falsifiable, properly ordered, and free of hidden dependencies or scope creep?

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide:
1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`).
2. Any findings in exact format: `severity | file:line | invariant/evidence | recommended correction` (using severities `BLOCKER`, `MAJOR`, `MINOR`, or `NIT`; or explicitly state `None` if there are no findings).
3. Brief confirmation summary covering `dao.html.md` readiness and cross-doc alignment.
