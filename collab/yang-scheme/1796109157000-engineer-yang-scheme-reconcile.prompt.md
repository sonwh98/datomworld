Created-GMT: 2026-12-01 07:12:37 GMT
Created-Local: 2026-12-01 14:12:37 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Apply the glm-5.4 Architect reconciliation plan to docs/design/yang.scheme.md

Role: Compiler Engineer (design-doc revision; docs-only)

Implementers:
- Model: gemini-4-neon-xhigh | Assigned: 2026-12-01 14:12:37 +07 | Status: active | Rationale: Owner-directed mob round (agy + glm); Gemini family independent of the GPT-authored document; agy quota restored this hour

Repository: `/Users/sto/workspace/datomworld` (absolute paths; edit in place).

Target: **`/Users/sto/workspace/datomworld/docs/design/yang.scheme.md`** (385 lines, untracked).
Docs-only: do NOT edit anything under `src/`.

Read first:
- `/Users/sto/workspace/datomworld/collab/yang-scheme/1796107869000-architect-yang-scheme-design-revision-glm54.glm-5.4.reconciliation-plan.md` — the governing plan; apply it exactly.
- `/Users/sto/workspace/datomworld/collab/yang-scheme/1796107869000-architect-yang-scheme-design-revision-glm54.glm-5.4.stdout.log` — the Architect findings behind the plan (evidence columns).
- `/Users/sto/workspace/datomworld/docs/design/yang.scheme.md` — the document to edit.
- Ground truth as needed: `/Users/sto/workspace/datomworld/src/cljc/yang/rt/effect.cljc`, `/Users/sto/workspace/datomworld/src/cljc/yang/clojure/prelude.cljc`, `/Users/sto/workspace/datomworld/docs/design/yang.preludes.md`.

Apply ALL edits from the plan:
- The 3 BLOCKING items: P1 (§7.1 foreign-entry confinement rule, mechanism **(a) fail-closed** `:scm/continuation-crosses-foreign-entry`, `:scm/foreign-entry` marker wind frames pushed ONLY at `yang.call` entries — must not break §6.1's zero-`%capture` Scheme→Scheme claim or §7.2's LCA walk with thunk-less marker frames; plus §13.2 risk row + S3 gate assertion), P2 (§8 clojure-core-v1 control row: `raise-continuable`/returning handlers → `:refused` `:control/raise-continuable`; `guard`→`try-orelse`, `dynamic-wind`→`try-finally`, `parameterize`→swap+`try-finally`; capability keys `:control/call-cc :full|:escape-only`, `:mutation/pairs|vectors|strings :cell|:refused`; S5 refusal fixture), P2 (§5.2: `(scheme base)` compiled by `yang.scheme` from a pinned R7RS source bundle, syntax interface ships in the frontend closure; expander built-ins limited to the plan's primitive-syntax list + §6 core; S1 grep gate "no hard-coded derived-form transformer in `expand.cljc`").
- All 11 NON-BLOCKING P3 ride-alongs, each per the plan's "Edit" direction.

Constraints:
- Keep the document's voice, section numbering, and front-matter; do not leave contradicting text.
- Respect the plan's own Verification section (narrow re-review will check the 3 edited sections + S1/S3/S5 rows).
- A second mob seat (the Architect's glm-5.4 session) will review your diff immediately after; make the edits self-explanatory.

Final message: per-item confirmation (P1, P2×2, P3×11) naming the section/line where each landed.
