Created-GMT: 2026-12-29 23:21:03 GMT
Created-Local: 2026-12-30 06:21:03 +07
Coding-Agent: agy
Session-ID: deaaf0c4-c595-4297-bc1d-129550040404
# Task: engineer-html-2-datastar-router-r4
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798586463000 | Status: active | Rationale: Resume original Gemini author session to resolve final 5 surgical R3 items (1 BLOCKER, 4 MAJOR)

# R4 Fix Prompt: `html-2` — Resolve Final 5 Surgical R3 Items

Codex (`gpt-6.2-sol`) verified the occurrence-consumption blocker and other R2 fixes, narrowing the remaining issues to **5 surgical items** in `collab/dao-star/1798586356000-reviewer-html-2-datastar-router-r3.gpt-6.2-sol.findings.md`:

1. **[BLOCKER] Freeze lineage, occurrence & render inputs at staging; use current observed lease reading at ack (`router.cljc:2208, 3185, 3222, 3335`):**
   - Do NOT merge caller ack `opts` over staged `:lineage`, `:occurrence`, or `:render-opts`! Freeze them at `stage-ui-snapshot`.
   - Require exact `:append-id` match in `ack-fact-append`, and ALWAYS evaluate lease authority against the session's **current** observed tick/reading (never a stale staging-time reading).
   - Add a regression test acknowledging a staged root `lin-main` with `{:occurrence "different"}` and asserting it CANNOT override the rendered occurrence (either rejected or renders strictly `lin-main`), plus a test where the lease expires between stage and ack.

2. **[MAJOR] Join exchange grants and SSE subscription requests in EITHER arrival order (`router.cljc:2888, 3566`):**
   - Store observed exchange grants keyed by exchange identity (`:exchange-leases` / `:pending-exchange-grants`) even when the grant arrives BEFORE `handle-sse-connect`!
   - When `handle-sse-connect` arrives for an exchange whose grant was already observed, immediately honor that active grant (emit `[:http/head :http/chunk]`) instead of staying staged; clear pending grant state on lapse or close.
   - Add a regression test delivering grant-first, then subscribe-request, verifying immediate HTTP SSE open + patch.

3. **[MAJOR] Per-response elements/signals pairing in adapter (`router.cljc:336, 389, 417, 517`):**
   - Keep `awaitingSignals` / pending patch pairing state **per response stream** (local to each SSE/POST response reader, NOT shared global state across concurrent streams!), and apply each complete elements+signals pair atomically in occurrence order so an interleaved stale POST response cannot restore focus/scroll against the subscription stream's DOM (or vice versa).
   - Add a regression test verifying interleaved chunks from both streams keep pairing isolated.

4. **[MAJOR] Retire IME `editId` pairing when ordinary typing begins (`router.cljc:594, 617, 646, 4264`):**
   - In the adapter: clear/retire the post-composition `editId` immediately after the single paired `input` event (or whenever the editor value differs from the post-composition value, or on any new non-composing input/change/blur) so subsequent ordinary typing emits fresh edit observations and is NEVER swallowed!
   - On the server: only deduplicate the single paired `input`/`change` whose `editId` matches AND whose value equals the post-composition value (if value changed, accept the new typing edit!).
   - Add a regression test: IME commit → paired `input` (deduplicated) → ordinary typing `"x"` (MUST emit new edit!) → `blur` in the same editor.

5. **[MAJOR] Truly incremental budget enforcement on decoded maps & pre-normalization explicit query validation (`router.cljc:1155, 1186, 1218`):**
   - In the decoded-map validator: refuse arbitrary lazy `seq?` values immediately (only accept concrete EDN collections: `map?`, `vector?`, `set?`, `list?`), and check/charge `(count coll)` (or bounded `take` / per-element step) AGAINST the remaining node budget BEFORE pushing elements onto the work stack so a 100,000-element vector or infinite `(repeat 1)` fails immediately in O(1)/O(budget) without unbounded work!
   - Validate explicit `:query` / `:query-string` is `nil` or `string?` BEFORE URI inline-query normalization so a non-string explicit query is never masked by an inline query string. Add regression tests for `(repeat 1)` and non-string explicit `:query` with inline URI query.

## Verification Requirements
1. Run `clojure -M:test -n yang.html.router-test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0); keep `.jolt/` clean.
3. Keep changes strictly in `src/cljc/yang/html/router.cljc` and `test/yang/html/router_test.cljc`, with standard header fields and 1–5 mapping.
