Created-GMT: 2026-12-29 23:28:08 GMT
Created-Local: 2026-12-30 06:28:08 +07
Coding-Agent: agy
Session-ID: deaaf0c4-c595-4297-bc1d-129550040404
# Task: engineer-html-2-datastar-router-r5
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798586888000 | Status: active | Rationale: Resume original Gemini author session to add monotonic projection revision check rejecting stale delayed POST/SSE pairs

# R5 Fix Prompt: `html-2` — Add Monotonic Projection Revision to Prevent Delayed Pair Rollback

Codex (`gpt-6.2-sol`) verified 4 of 5 R4 items are resolved and left **1 single remaining item** in `collab/dao-star/1798586797000-reviewer-html-2-datastar-router-r4.gpt-6.2-sol.findings.md`:

- **[MAJOR] Include a monotonic projection revision (`daoProjectionRevision`) on subscription patches and POST reprojections, and reject older pairs BEFORE applying either elements or signals (`router.cljc:377, 3624`):**
  1. On the server (`render-sse-events` / `apply-ui-snapshot` / `stale-reprojection` / `render-html-document`): include a monotonically increasing integer `"daoProjectionRevision"` in the emitted `:signals` map (tracking `:projection-revision` in session state, incremented on every published snapshot / projection, and reflected in initial HTML shell signals + SSE patches + 409 POST reprojections).
  2. In `adapter-script-source` (`createStreamPairer` / `applyPair`): track `state.lastAppliedRevision` (initialized from initial shell signals or `-1`). When a complete `(elements, signals)` pair (or standalone signals frame) arrives, inspect `signals.daoProjectionRevision`:
     - If `typeof rev === 'number' && rev < state.lastAppliedRevision`, **DROP the entire pair** BEFORE morphing the DOM and BEFORE merging signals (so a delayed older POST response can NEVER roll back a newer SSE subscription patch's DOM or `daoFocusId`!).
     - Otherwise update `state.lastAppliedRevision = rev` (if numeric) and apply the pair atomically.
  3. Add the exact inverse-interleaving Node.js behavioral regression test:
     - Older POST elements frame (rev 1) arrives → complete newer SSE pair (rev 2, `daoFocusId: "new"`) arrives & applies → older POST signals frame (rev 1, `daoFocusId: "old"`) arrives → assert DOM and `daoFocusId` remain at rev 2 (`"new"`), completely unrolled-back!

## Verification Requirements
1. Run `clojure -M:test -n yang.html.router-test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0); keep `.jolt/` clean.
3. Include standard header fields.
