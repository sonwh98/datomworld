Created-GMT: 2026-12-21 18:46:26 GMT
Created-Local: 2026-12-22 01:46:26 +07
Coding-Agent: codex
Session-ID: 01a299df-e79d-73a2-a802-8164677f028f

# Task: Lead System Architect Review (r2 Verification) — `dao.html` Specification & Unified `dao.star` Design Doc Alignment

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-22 01:46:26 +07 | Status: active | Rationale: Resume r1 architect review session (`01a299df-e79d-73a2-a802-8164677f028f`) to verify resolution of all 13 findings (1 BLOCKER, 12 MAJOR)

## Constraints
- **Read-only review.** Do NOT modify any files or run git write commands.
- All paths below are relative to `/Users/sto/workspace/datomworld`.

## Prior Round Reference
- r1 prompt: `collab/dao-star/1797877825647-architect-dao-html-and-daostar-alignment-review.prompt.md`
- r1 findings (`CHANGES REQUESTED`, 1 BLOCKER + 12 MAJOR): `collab/dao-star/1797877825647-architect-dao-html-and-daostar-alignment-review.gpt-6.2-astra.findings.md`

## Files Updated Since r1
Inspect the updated files directly (do not trust this summary without verifying the actual text and `git diff -- docs/design/dao.gui.v2.md`):
1. `docs/design/dao.html.md` (12 findings addressed)
2. `docs/design/dao.gui.v2.md` (1 finding addressed in §2)

Unchanged since r1 (already confirmed aligned in r1): `docs/design/dao.star.md`, `docs/design/dao.star.mode2.md`, `docs/design/dao.star-standalone.md`, `docs/design/dao.stream.http.server.md`.

## Claimed Resolutions to Verify (All 13 r1 Findings)
1. **BLOCKER (`dao.html.md` §4.1, §4.3, §6, §7 `html-2`):** Restored `:dao.star/*` session facts (`:dao.star/lineage`, `:dao.star/occurrence`, `:dao.star/predecessor`, `:dao.star/ended`, `:dao.star/custody-occurrence`) and `:dao.star/lineage` lease subject/attribution verbatim; gated compatibility replay (root, successor, Mode 2 export, lapse) through existing facts and lease readers.
2. **MAJOR (`dao.html.md` §3.2, §7 `html-2`):** Replaced bespoke `{:event/kind :tap}` / `:scroll` with canonical `dao.gui.event` v1/v2 envelopes (`{:event/kind :gesture :gesture/kind :tap :phase :recognized ...}` / `:dispatch/kind :dao.gui.event/subscriber`, `{:event/kind :wheel ...}`), explicit focus transitions, distinct `:ime-preedit`, `:text-commit`, and `:event/phase :cancel` with active `:focus-id` routing and `:dao.gui.event/focus-mismatch` drop on stale focus; gated trace parity.
3. **MAJOR (`dao.html.md` §3.1, §7 `html-2`):** Replaced `data-on-click` with shipped Datastar `data-on:click` syntax and gated one real end-to-end click from `/` begin document through HTTP request, successor publication, and DOM patch.
4. **MAJOR (`dao.html.md` §3.1, §7 `html-1`):** Replaced HTML-only escaping with four context boundaries: fixed Datastar expressions reading `data-*` attributes, RFC 3986 percent-encoding of dynamic URL components, allowlisted navigation/media schemes (`http:`, `https:`, relative `/`) with `:dao.html/disallowed-url-scheme`, validated CSS style tokens with `:dao.html/invalid-style-value`, and multiline SSE framing (`data: elements <line>\n` per newline); gated round trips for quotes, reserved URL chars, line breaks, disallowed schemes, and invalid styles.
5. **MAJOR (`dao.html.md` §3.1, §7 `html-1`):** Separated DOM/row identity (`:node-id` / `[list-node-id row-index]`), dispatch (`:node-id`), and retained widget state (`:gui/id`); preserved `dao.gui.v2.md` §3.2 visible-plus-overscan evaluation bound, total extent, variable-height anchor stability, and local `:render-item`/`:estimate-extent` closure custody; gated shared `:gui/id` across two `:node-id`s and variable-height virtual table anchor stability across a patch.
6. **MAJOR (`dao.html.md` §3.1, §7 `html-1`):** Forbade direct `:focus/order` → `tabindex` mapping; specified `dao.gui.event.v2.md` §6.2 scoped total order (negative/positive safe integers, `nil` last, `pr-str` `:node-id` tie-break), forward/reverse Tab traversal, focus restoration across DOM patches, and `:a11y/value`, `:a11y/states`, `:a11y/actions`; gated all of them in `html-1`.
7. **MAJOR (`dao.html.md` §3.1, §7 `html-1`):** Added explicit lowering rules for `:gui/toggle`, `:gui/image`, `:gui/overlay` (`:op/precedence` stacking), and v2 box constraints (`:min/max-width`, `:min/max-height`, `:padding [t r b l]`, `:aspect-ratio`, intrinsic sizing); included all in `html-1` fixtures.
8. **MAJOR (`dao.html.md` §1, §3.1, §7 `html-1`/`html-3`):** Named `dao.postgraphics` (not `dao.nao.wgpu`) as the attached GPU peer view, defined stable slot identity (`data-dao-slot` + `data-ignore-morph`) bound by host composition to a `dao.nao.wgpu` surface, and gated mount preservation across HTML patches plus fallback rendering when the GPU peer is absent.
9. **MAJOR (`dao.gui.v2.md` §2):** Labeled the flat-op rules (including `:target/push`, `:target/load`, persistent-target revisions) as the retained v6/v7 implementation profile, specified v11 measured layout + semantic Layer 1 World emission with physical targets/revisions owned below Layer 1, and explicitly preserved the existing v6/v7 producer until v11 migration gates pass.
10. **MAJOR (`dao.html.md` §4.1, §7 `html-2`):** Carried forward complete-history and co-location prerequisites (`dao.star.md:60–64`), ingress-position order, serialized consumption, one input → one successor, driver custody recheck (`:dao.star/custody-occurrence`) when two requests were classified `current`, and the fenced-writer limit on exactly-once effects; gated router rebuild and two already-routed `current` requests for the same occurrence.
11. **MAJOR (`dao.html.md` §4.2, §4.3, §7 `html-2`):** Carried forward `dao.star.md:104–110` normatively: lineage grant observation before first use, stopping consumption/projection past observed lease bound, late-renewal rejection after retirement, failed-forward loss (non-`:dao.stream/ok` `append!`), dropping held exchange on observed `:lapsed`, recording `:lapsed` with cause `:policy` for leased exchanges absent from inventory on ingress `gap`, and `stale-subscribe` starting no lineage and renewing nothing; gated all scenarios in `html-2`.
12. **MAJOR (`dao.html.md` §4.4):** Preserved the implemented Mode 2 Slices 0–2 gated content-pair + `dao.stream.ws` / `dao.stream.remote` contract verbatim, describing `dao.stream.http.upgrade` separately as an optional future server integration.
13. **MAJOR (`dao.html.md` §5, §7):** Declared `html-3`'s live v11 prerequisites (`dao.gui.compiler` World producer, `yang.postgraphics.wgpu`, `dao.nao.wgpu`) and exact comparison oracle (ordered accepted actions, published successor occurrence, semantic UI state); separated `html-4 (Optional)` with named HTML input fixtures, expected `dao.gui` trees, and `:dao.html.projector/unsupported-feature` diagnostics.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then provide:
1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`).
2. Disposition of all 13 r1 findings (confirming closure or listing any remaining/new findings in exact format `severity | file:line | invariant/evidence | recommended correction`, or `None` if all are resolved).
3. Brief readiness confirmation.
