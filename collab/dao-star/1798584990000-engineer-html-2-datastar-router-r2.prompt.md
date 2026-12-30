Created-GMT: 2026-12-29 22:56:30 GMT
Created-Local: 2026-12-30 05:56:30 +07
Coding-Agent: agy
Session-ID: deaaf0c4-c595-4297-bc1d-129550040404
# Task: engineer-html-2-datastar-router-r2
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798584990000 | Status: active | Rationale: Resume original Gemini author session to address all 9 review findings (2 BLOCKER, 7 MAJOR) from Codex R1 review

# R2 Fix Prompt: `html-2` — Address All 9 Review Findings

Your `html-2` implementation was reviewed by Codex (`gpt-6.2-sol`) in:
`collab/dao-star/1798584758000-reviewer-html-2-datastar-router.gpt-6.2-sol.findings.md`

Read that full review report carefully and fix **all 9 findings** (2 `BLOCKER`s + 7 `MAJOR`s) strictly within `src/cljc/yang/html/router.cljc` and `test/yang/html/router_test.cljc`:

1. **[BLOCKER] CSP-compatible bootstrap & fixed browser adapter (`router.cljc:47, 1447`):**
   - Do NOT emit a CSP that blocks the shipped Datastar client OR rely on `new Function` / inline `eval` expressions under strict CSP!
   - Emit a clean, CSP-compatible HTML5 shell + self-contained external/fixed browser adapter script (served via a pure router asset route or clean declarative adapter contract) that wires: click/tap activation, scoped `Tab`/`Shift-Tab`, text/IME (`compositionstart`/`compositionupdate`/`compositionend` + selection), scroll/wheel deltas, CSRF header forwarding from the meta tag, SSE patch consumption, and focus restoration + scroll-correction application from `:signals` (`daoFocusId`, `daoScrollCorrections`) without requiring `unsafe-eval`.
2. **[BLOCKER] Authoritative Mode 1 replay classification, consumption recheck & append-before-publish (`router.cljc:1566, 1603, 2585, 2669`):**
   - Require complete-history classification (compose with `dao.star.facts` / `dao.star.driver` transitions or model the exact state machine: root, successor, consumed, stale, ended).
   - Prevent double-consumption: two requests for the same occurrence MUST NOT both emit `:dao.star/input` (serialized consumption-time recheck).
   - Require append acknowledgement BEFORE publishing a successor snapshot, and never render a successor rejected by its own fact fold.
   - Return stale reprojection cleanly on the input exchange response where the client receives it.
3. **[MAJOR] Canonical lease enforcement & lineage/exchange matching (`router.cljc:1096, 1487, 1515, 1556`):**
   - Default lease enforcement ON when leases are configured, reading canonical `dao.lease` holder state and observed ticks (not a nonexistent `:dao.lease/bound` field — inspect `src/cljc/dao/lease.cljc:519`).
   - Match exact lineage and exchange lease identities so unrelated acceptances/lapses cannot grant or revoke this session's authority.
   - Gate every projection and consumption on active lease authority; connect renewal, keep-alives, egress outcomes, and bidirectional ingress gap/inventory reconciliation.
4. **[MAJOR] Strict pre-read EDN/JSON limits, EOF check, canonical target validation & safe selection arithmetic (`router.cljc:391, 506, 1841, 2567`):**
   - Enforce byte AND nesting-depth limits BEFORE reading EDN/JSON; require exactly ONE form followed by EOF (reject trailing forms / reader aliases).
   - Validate decoded typed targets against their canonical `yang.html` encoding.
   - Range-check selection start/end integers before any arithmetic so huge/unbounded integers never throw `ArithmeticException` on JVM.
5. **[MAJOR] Accurate target permissions, server-bound focus & trap-checked wheel routing (`router.cljc:862, 1883, 2177`):**
   - Derive click vs text vs focus permissions strictly from actual rendered bindings (do NOT treat a text editor's `data-dao-action` as a click binding).
   - Bind text/focus admission to the server-side URL target's focus identity (never trust a body-supplied focus ID over the URL target).
   - Recheck the resolved wheel scroll ancestor against the active modal trap and `:event/intercept` policy; drop unmatched wheel observations (do NOT emit a fallback event when no direction or capable target exists).
6. **[MAJOR] Terminal adapter observation fields & peer-reducer parity (`router.cljc:2075`):**
   - Ensure the adapter & normalizer agree on exact observation payload fields (composition data, selection, scroll offsets, wheel deltas, Tab/Shift-Tab) and drop unmatched wheel observations matching the peer reducer.
7. **[MAJOR] Strict IME lifecycle, single-commit deduplication & canonical cancel (`router.cljc:1333, 2057, 2247, 2298`):**
   - Track active composition per editor + lifecycle ID; reject `compositionend` without an active matching composition.
   - Deduplicate subsequent `input`/`change` events so a completed IME edit commits ONCE (never twice).
   - Ignore blur from an unrelated element; emit exactly ONE canonical cancel on active editor focus loss, snapshot-driven focus loss, unmount, or reset.
   - Apply the preedit length limit ONLY to provisional preedit text, NOT to committed text.
8. **[MAJOR] Real FIFO eviction (no subvec retention), unmount pruning & per-view `nil` clears (`router.cljc:965, 1212, 1336`):**
   - Use a persistent queue (`clojure.lang.PersistentQueue/EMPTY` on JVM / portable persistent queue across runtimes, or fresh vector copy on eviction) so evicted keys are NOT retained in a backing `subvec`.
   - Prune terminal-local scroll/ephemeral state on unmount, and emit explicit `{view-key nil}` in `daoScrollCorrections` when one virtual view unmounts while another remains.
9. **[MAJOR] Lineage-checked subscriptions, idempotent exchange open, strict Origin & CSRF wiring (`router.cljc:1757, 1769, 2541`):**
   - Check resolved lineage on SSE subscription admission (reject foreign tokens).
   - Make exchange opening idempotent (rehandling the same exchange never emits a second `:http/head`).
   - When origin checking is configured, reject absent `Origin` headers; wire and test the configured CSRF meta tag → request header check.

## Verification Requirements
1. Run `clojure -M:test -n yang.html.router-test -n yang.html-test` (0 failures, 0 errors).
2. Run `jolt -Srepro -M:jolt:test -n yang.html.router-test` if available (keep `.jolt/` clean).
3. Run `git diff --check` (exit 0).
4. Include Completed-GMT, Completed-Local, Coding-Agent, Session-ID, exact test/assertion counts, and a concise 1–9 mapping.
