All 6 R3 review findings (2 `BLOCKER`s + 4 `MAJOR`s) have been resolved strictly within [router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc) and verified in [router_test.cljc](file:///Users/sto/workspace/datomworld-html-2/test/yang/html/router_test.cljc).

### 1–6 Fix Mapping

1. **[BLOCKER] Terminal observations preserve the active occurrence token** ([default-consume-observations](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L54-L60), [handle-action-post](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L4581-L4690)):
   - Default one-shot occurrence consumption now applies only to admitted application transitions (`#{"click" "activate"}`, configurable via `:consume-observations`), while terminal observations (`focus`, `blur`, `tab`, `shift-tab`, `scroll`, `wheel`, `ime-start`, `ime-preedit`, `ime-end`, `ime-cancel`, `text-input`, `text-commit`) preserve the active occurrence.
   - Removed all `{:consume-occurrence? false}` test workarounds and added default-config tests for `focus → 200 → click → 200 → duplicate click → 409` and full IME `focus → start → update → end → paired input/change → click submit` on the same occurrence.
2. **[BLOCKER] Fenced, transition-identified fact acknowledgements & zero fabricated `:ok`** ([stage-ui-snapshot](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L3099-L3182), [ack-fact-append](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L3206-L3367), [apply-ui-snapshot / preview-ui-snapshot](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L3370-L3424)):
   - `stage-ui-snapshot` assigns an immutable `:append-id` (`[seq lineage occurrence]`) + `:predecessor` and refuses to stage a second transition while `:unpublished` is pending (`:yang.html.router/append-already-pending`, never overwriting).
   - `ack-fact-append` requires a transition-identified outcome (`:append-id` or `:dao.star/lineage` + `:dao.star/occurrence`, rejecting unqualified `{:dao.stream/outcome :dao.stream/ok}` and mismatched IDs), and rechecks both active `dao.lease` authority (`lease-holding?`) and current-index predecessor/fact-fold validity before publishing (rejecting post-retirement or diverged acks with `:published? false`).
   - Authoritative `apply-ui-snapshot` never fabricates `:dao.stream/ok`; pure local preview fixtures use the separate explicit `preview-ui-snapshot` helper.
3. **[MAJOR] Fail-closed lease custody** ([exchange-holding? / flush-staged-subscriptions / observe-tick](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2446-L2563), [handle-sse-connect](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L3514-L3634), [handle-request](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L4730-L4768)):
   - Gated `GET /` on `lease-holding?` when leases are enabled (refusing with `409` before grant or after expiry/retirement).
   - `exchange-holding?` fails closed on missing/ungranted exchange holders; `handle-sse-connect` stages opens (`:staged? true`, `effects []`) until the matching exchange lease grant is observed, and `flush-staged-subscriptions` / `observe-tick` emits `[:http/head :http/chunk]` once granted.
   - `observe-tick` renews the lineage lease only when active (a held non-staged SSE subscription or an admitted input via `:lineage-activity?`), emitting zero renewals on an idle lineage.
4. **[MAJOR] Adapter SSE reconnection, explicit focus clear & signal-ordered restoration** ([adapter-script-source](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L172-L545)):
   - `connectSse` retries unexpected EOF / fetch errors with bounded exponential backoff (`baseDelayMs * 2^retryCount`, capped at `maxDelayMs`/`maxRetries`), resets backoff on valid frames, and stops cleanly on terminal `[data-dao-stale="true"]` recovery, terminal 4xx, or `stop()`.
   - `mergeSignals` / `applyFocusAndScrollSignals` applies explicit `daoFocusId: null` clears via `activeElement.blur()`, and `dispatchSseFrame` defers focus/scroll restoration from `datastar-patch-elements` (`awaitingSignals = true`) until the matching `datastar-patch-signals` frame arrives.
5. **[MAJOR] Edit-identity IME deduplication, ordered adapter queue, UTF-16→scalar selection & late-update rejection** ([adapter-script-source](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L230-L515), [record-closed-composition / cancel-ephemeral-ime](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2117-L2156), [normalize-text-or-ime-obs](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L4014-L4330)):
   - Adapter queues all observation POSTs sequentially via `state.postQueue`, converts UTF-16 offsets to Unicode scalar offsets via `utf16ToScalarOffset` (handling astral surrogate pairs like `"a😀b"`), and shares `{compositionId, editId}` across `compositionend` and paired follow-up `input`/`change`.
   - Server normalizer deduplicates follow-up `text-input`/`text-commit` by shared `editId`/`compositionId`/`text`/`value` (single commit for mid-text composition inside `"a😀b"`) and tracks bounded `:closed-compositions` to reject late updates/ends after cancellation (`:yang.html.router/stale-ime-composition`).
   - Extracted `normalize-observation` into focused private helpers (`normalize-click-focus-blur-obs`, `normalize-tab-or-key-obs`, `normalize-text-or-ime-obs`, `normalize-scroll-obs`, `normalize-wheel-obs`) to stay well under JVM method bytecode limits.
6. **[MAJOR] Strict bounds on decoded maps, EDN char literals & non-string query** ([validate-decoded-value / decode-body-bytes / parse-query-params / char-disallowed-control?](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1025-L1195)):
   - Enforced depth (`<= 64`), node-count, and UTF-8 byte caps on already-decoded map bodies (`validate-decoded-value`) before walking them.
   - Added `char-disallowed-control?` to `value-contains-disallowed-control?` (rejecting EDN character control literals such as `\u0000`, `\u0007`) with depth bounding.
   - Validated `(string? query)` (or `nil`) before `str/split`, returning `400 :yang.html.router/malformed-request` cleanly on non-string queries.

### Verification Results
- `clojure -M:test -n yang.html.router-test -n yang.html-test`: **Ran 21 tests containing 725 assertions. 0 failures, 0 errors.**
  - `yang.html.router-test`: **9 tests, 249 assertions, 0 failures, 0 errors.**
  - `yang.html-test`: **12 tests, 476 assertions, 0 failures, 0 errors.**
- `jolt -Srepro -M:jolt:test -n yang.html.router-test`: **Ran 9 tests. 230 assertions passed, 0 failures, 0 errors.**
- Node.js ES-module behavioral verification of emitted `adapter-script-source` (UTF-16→scalar `"a😀b"`, signal-ordered restoration, explicit `daoFocusId: null` blur, sequential `postQueue`, bounded-backoff SSE reconnect + terminal stale stop): **NODE-ADAPTER-BEHAVIOR-OK** (exit 0).
- `git diff --check`: **exit 0**; zero untracked `.jolt/` files remain and zero tracked files modified.

### Completion Metadata
- **Completed-GMT:** 2026-12-29T23:18:42Z
- **Completed-Local:** 2026-12-30T06:18:42+0700
- **Coding-Agent:** Antigravity (Gemini)
- **Session-ID:** `deaaf0c4-c595-4297-bc1d-129550040404`
