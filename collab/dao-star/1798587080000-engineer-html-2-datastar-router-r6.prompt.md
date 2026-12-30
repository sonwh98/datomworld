Created-GMT: 2026-12-29 23:31:20 GMT
Created-Local: 2026-12-30 06:31:20 +07
Coding-Agent: agy
Session-ID: deaaf0c4-c595-4297-bc1d-129550040404
# Task: engineer-html-2-datastar-router-r6
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798587080000 | Status: active | Rationale: Resume original Gemini author session to discard incomplete buffered elements at EOF instead of applying them without a revision

# R6 Fix Prompt: `html-2` — Discard Incomplete Buffered Elements at EOF

Codex (`gpt-6.2-sol`) verified R5's revision propagation and complete-pair rejection, leaving **1 single 1-line item** in `collab/dao-star/1798587007000-reviewer-html-2-datastar-router-r5.gpt-6.2-sol.findings.md`:

- **[MAJOR] Discard incomplete ordinary `(elements)` buffers at EOF (`router.cljc:399, 463`):**
  - At EOF, if `p.pendingElements` is buffered without its revision-bearing `datastar-patch-signals` frame having arrived, **discard `p.pendingElements = null`** (incrementing `p.droppedIncompletePairs++` or similar) instead of morphing the DOM without a valid revision!
  - Require a valid revision before morphing any ordinary patch (the explicit `stale-subscribe` recovery frame already has its own handler).
  - Add an EOF-between-frames Node.js regression test: apply rev 2 complete pair → feed a delayed older rev 1 response containing ONLY the elements frame followed by EOF → assert DOM stays at rev 2 and `p.droppedIncompletePairs >= 1`.

## Verification Requirements
1. Run `clojure -M:test -n yang.html.router-test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0); keep `.jolt/` clean.
3. Include standard header fields.
