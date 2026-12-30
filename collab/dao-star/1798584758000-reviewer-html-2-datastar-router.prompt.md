Created-GMT: 2026-12-29 22:52:38 GMT
Created-Local: 2026-12-30 05:52:38 +07
Coding-Agent: codex
Session-ID: pending
# Task: reviewer-html-2-datastar-router
Role: Code Reviewer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798584758000 | Status: active | Rationale: Cross-family read-only review of html-2 (Gemini gemini-4-neon-high author, Session-ID deaaf0c4-c595-4297-bc1d-129550040404)

# Review Prompt: `html-2` — Peer View B Datastar SSE Router & `:dao.star/input` Normalizer (`yang.html.router`)

You are reviewing an engineer's implementation of **`html-2`** in this worktree (`/Users/sto/workspace/datomworld-html-2`, branch `feat/html-2-datastar-router`).

## Review Scope & Specs
Read:
1. `docs/design/yang.html.md` (`html-2` gate: HTTP/SSE router, `/k/<occurrence>?action=<target>` dispatch, Datastar SSE framing, observation normalization, session/occurrence custody, security boundaries)
2. `docs/design/dao.star.v3.md` (`:dao.star/ui`, `:dao.star/input`, bounded OD-3A terminal-local ephemeral state)
3. `collab/dao-star/1798583793000-engineer-html-2-datastar-router.prompt.md`
4. `collab/dao-star/1798583793000-engineer-html-2-datastar-router.gemini-4-neon-high.findings.md`
5. `src/cljc/yang/html/router.cljc`
6. `test/yang/html/router_test.cljc`

## Review Checklist (Check Every Item Carefully)
1. **Purity, Dependency Boundary & Portability:**
   - Zero `atom`, `volatile!`, `array-map`, callbacks, blocking I/O, or GPU/wire dependencies.
   - Four-runtime `.cljc` portability (`:cljd` before `:jolt` / `:cljs` / `:clj`, zero Java `(?i)` regex flags, zero unguarded host interop).
2. **Session, Occurrence Custody & Security:**
   - Stale/unknown/malformed `/k/<occurrence>` rejected (`409`/`400`/`403`) with zero `:dao.star/input` emission.
   - Forged/unknown `:action` targets (or background targets outside an active modal trap) rejected cleanly.
   - Pure JSON & EDN decoders enforce byte/depth caps and reject control chars / malformed escapes / trailing junk without throwing or executing arbitrary code.
   - CSP-friendly HTML5 shell escaping & script URL sanitization; SSE multiline framing with zero CRLF header injection.
3. **Typed Observation Normalization (`:dao.star/input`):**
   - Exact typed target preservation (keywords, strings, vectors, integers) via `yang.html/decode-action-url` / `decode-target-id`.
   - Click/tap, scoped focus/blur/Tab/Shift-Tab (`yang.html/tab-step` & `restore-focus-target`), text input/change + IME provisional preedit (OD-3A bounded ephemeral state, zero premature commits, clean cancel), virtualized scroll & `daoScrollCorrections` handoff + explicit clears on unmount/modal close.
4. **Mode 1 Facts & Lease / Stream-Gap Semantics:**
   - Parity with `dao.star.facts` (`root-fact`, `consumption-fact`, `ended-fact`, `fold-fact`, `classify-path`), lease lifecycle, and gap recovery.
5. **Scope & Tests:**
   - Only `src/cljc/yang/html/router.cljc` and `test/yang/html/router_test.cljc` created.
   - Independent G0 JVM verification by orchestrator already passed: `clojure -M:test -n yang.html.router-test` → 7 tests, 334 assertions, 0 failures, 0 errors; `git diff --check` clean.

## Output Format
Produce a concise, concrete review report with header fields (`Completed-GMT`, `Completed-Local`, `Coding-Agent`, `Session-ID`):
- List every finding with severity (`BLOCKER`, `MAJOR`, `MINOR`, `NIT`), exact file path & line numbers, why it matters, and the concrete fix.
- If there are zero `BLOCKER` and zero `MAJOR` findings (and any `MINOR`/`NIT` items are strictly optional), conclude explicitly with **`CONFIRM: CLEAN`**.
- Otherwise conclude with **`REQUEST_CHANGES`** and a numbered action list for the engineer.
