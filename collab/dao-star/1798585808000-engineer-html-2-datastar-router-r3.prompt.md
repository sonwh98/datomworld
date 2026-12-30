Created-GMT: 2026-12-29 23:10:08 GMT
Created-Local: 2026-12-30 06:10:08 +07
Coding-Agent: agy
Session-ID: deaaf0c4-c595-4297-bc1d-129550040404
# Task: engineer-html-2-datastar-router-r3
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798585808000 | Status: active | Rationale: Resume original Gemini author session to resolve all 6 R2 review findings (2 BLOCKER, 4 MAJOR)

# R3 Fix Prompt: `html-2` — Resolve All 6 R2 Review Findings

Codex (`gpt-6.2-sol`) reviewed R2 and confirmed the eval-free module, strict typed action decoding, server-bound text focus, trap-checked wheel selection, FIFO eviction/per-view clears, and subscription lineage + Origin/CSRF checks are all solid. Resolve the **6 remaining items** in `collab/dao-star/1798585685000-reviewer-html-2-datastar-router-r2.gpt-6.2-sol.findings.md` strictly within `src/cljc/yang/html/router.cljc` and `test/yang/html/router_test.cljc`:

1. **[BLOCKER] Terminal observations (focus, blur, scroll, IME preedit) must NOT consume the one-shot occurrence token (`router.cljc:385, 405, 3961`):**
   - Only an admitted application transition (e.g., `:click`/`:activate`, committed form/text submission when configured as consuming, or explicit transition) should consume the one-shot occurrence token! Terminal observations (`focusin`, `focusout`, `blur`, `scroll`, `wheel`, `compositionstart`, `compositionupdate`) MUST preserve the active occurrence so `focus → 200` followed by `click → 200` (and full IME `compositionstart → compositionupdate → compositionend`) work under the **default** router configuration (remove the test workaround that disabled occurrence consumption!).
   - Add default-config tests for `focusin → click` and full IME sequence on the same occurrence token.

2. **[BLOCKER] Fence & identify pending fact acknowledgements (`router.cljc:2794, 2801, 2840, 2920`):**
   - Give every staged pending transition an immutable transition/append ID (`:append-id` / `:occurrence-id` + `:predecessor`).
   - Refuse a second `stage-ui-snapshot` while an append is already outstanding (do NOT silently overwrite the pending candidate!).
   - In `ack-fact-append`, require the acknowledgement to match the pending transition's ID/occurrence AND recheck predecessor validity + active lease authority BEFORE publishing (a late/unqualified ack or an ack after retirement MUST return `:published? false`!).
   - Never fabricate a fake `:dao.stream/ok` ack on the authoritative path (keep an explicit helper only for pure local preview tests if needed, clearly separate from authoritative publication).

3. **[MAJOR] Close fail-open lease custody paths (`router.cljc:2408, 2439, 3067, 4140`):**
   - Gate `GET /` document serving on active lineage lease when leases are enabled.
   - Do NOT treat a missing exchange holder as live in `exchange-holding?` — retain pending SSE opens until an exchange lease grant is observed, and gate SSE writes on that active exchange holder.
   - On tick handling, renew the lineage lease ONLY when there is active activity (held SSE subscription or admitted/consumed input), NOT on an idle lineage!

4. **[MAJOR] Adapter SSE reconnection, explicit focus clear & signal-ordered restoration (`router.cljc:223, 280, 366`):**
   - In `adapter-script-source`, retry unexpected SSE EOF/fetch errors with bounded exponential backoff (stopping on terminal recovery/shutdown), and test reconnection with a mocked stream in Node or JS check.
   - Apply explicit `daoFocusId: null` clears to DOM focus (`activeElement.blur()` when appropriate), and defer focus/scroll restoration until the matching `datastar-patch-signals` frame arrives (never reapplying the *previous* frame's focus/scroll to a newly morphed DOM).

5. **[MAJOR] Edit-identity IME deduplication, ordered adapter queue & UTF-16→scalar selection conversion (`router.cljc:328, 338, 426, 3651, 3693`):**
   - In the adapter, queue observation POSTs sequentially (preserving order instead of firing independent racing fetches), carry a shared `compositionId` / `editId` across `compositionend` and its paired `input`/`change` event, and convert browser UTF-16 `selectionStart`/`selectionEnd` offsets to Unicode scalar offsets (handling astral/emoji surrogate pairs!).
   - On the server normalizer, deduplicate by shared edit/composition identity (so composing inside existing text like `"a😀b"` commits once even though `compositionend` carries the fragment and `input` carries the full value) and reject late updates after cancellation.
   - Add regression tests for mid-text composition with an astral emoji (`"a😀b"`) and a late update after cancellation.

6. **[MAJOR] Strict bounds on already-decoded maps, EDN char literals & non-string query (`router.cljc:1033, 1040, 1069`):**
   - Enforce equivalent depth & size caps on already-decoded map bodies (not just string bodies) before walking them.
   - Check `char?` literals in the control-character walk (rejecting control characters like `\u0000`–`\u001f`, `\u007f`).
   - Validate `(string? query)` (or `nil`) BEFORE calling `str/split`, returning `400 Bad Request` cleanly on non-string query values. Add regression tests for all three.

## Verification Requirements
1. Run `clojure -M:test -n yang.html.router-test -n yang.html-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0); verify no untracked `.jolt/` files remain.
3. Include Completed-GMT, Completed-Local, Coding-Agent, Session-ID, exact test/assertion counts, and a concise 1–6 mapping.
