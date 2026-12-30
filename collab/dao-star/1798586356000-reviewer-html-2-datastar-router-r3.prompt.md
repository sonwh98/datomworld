Created-GMT: 2026-12-29 23:19:16 GMT
Created-Local: 2026-12-30 06:19:16 +07
Coding-Agent: codex
Session-ID: 01a2c401-a898-7572-8efe-9670e0f230c1
# Task: reviewer-html-2-datastar-router-r3
Role: Code Reviewer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798586356000 | Status: active | Rationale: Resume original Codex reviewer session to verify all 6 R3 fixes by Gemini

# R3 Review Prompt: `html-2` — Verify All 6 R2 Fixes

The engineer (`agy`, `gemini-4-neon-high`) has completed R3 fixes for all 6 findings from your R2 review.
Read:
1. `collab/dao-star/1798585808000-engineer-html-2-datastar-router-r3.gemini-4-neon-high.findings.md`
2. Updated `src/cljc/yang/html/router.cljc` and `test/yang/html/router_test.cljc`

Independent G0 JVM verification by orchestrator already passed:
`clojure -M:test -n yang.html.router-test` → 9 tests, 249 assertions, 0 failures, 0 errors; `git diff --check` clean.

Verify all 6 items from your R2 review:
1. **[BLOCKER]** Terminal observations (`focus`, `blur`, `tab`, `shift-tab`, `scroll`, `wheel`, IME preedit, `text-input`) preserve the active occurrence token; only admitted application transitions (`click`/`activate`) consume the one-shot token under default config (`focus → 200 → click → 200 → duplicate click → 409`, full IME sequence).
2. **[BLOCKER]** `stage-ui-snapshot` assigns an immutable `:append-id` and refuses replacement while pending; `ack-fact-append` requires transition identity and rechecks predecessor + active lease authority before publishing; authoritative `apply-ui-snapshot` never fabricates `:dao.stream/ok`.
3. **[MAJOR]** Fail-closed lease custody: `GET /` gated on `lease-holding?`, `exchange-holding?` fails closed on missing holder, `handle-sse-connect` stages until exchange grant, and `observe-tick` renews lineage only on active subscription/input activity.
4. **[MAJOR]** Adapter SSE bounded backoff reconnection, explicit `daoFocusId: null` DOM blur clear, and signal-ordered focus/scroll restoration (never reapplying prior frame's state to newly morphed DOM).
5. **[MAJOR]** Ordered adapter POST queue, shared edit/composition identity deduplication (including mid-text astral `"a😀b"` composition and late updates after cancellation), and UTF-16→scalar selection conversion.
6. **[MAJOR]** Equivalent depth/size bounds on already-decoded maps, `char?` control-character rejection, and non-string query `400` validation before `str/split`.

## Output Format
Include header fields (`Completed-GMT`, `Completed-Local`, `Coding-Agent`, `Session-ID`).
If all 6 items are resolved with zero remaining `BLOCKER` or `MAJOR` issues, conclude explicitly with **`CONFIRM: CLEAN`**.
Otherwise conclude with **`REQUEST_CHANGES`** and list exact remaining items with file:line references.
