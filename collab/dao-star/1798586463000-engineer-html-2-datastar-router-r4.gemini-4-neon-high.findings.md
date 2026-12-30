All 5 R4 surgical review items (1 `BLOCKER` + 4 `MAJOR`s) have been resolved strictly within [router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc) and verified in [router_test.cljc](file:///Users/sto/workspace/datomworld-html-2/test/yang/html/router_test.cljc).

### 1–5 Fix Mapping

1. **[BLOCKER] Freeze lineage, occurrence & render inputs at staging; require exact `:append-id`; use current observed lease reading at ack** ([stage-ui-snapshot](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L3154-L3217), [ack-matches-staged? / ack-opts-conflict? / ack-fact-append](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L3220-L3406)):
   - `stage-ui-snapshot` freezes `:frozen-opts` (stripping `:reading`/`:tick`/`:fact-append-outcome` and pinning `:occurrence` and `:lineage`).
   - `ack-fact-append` requires exact `:append-id` match, rejects conflicting `:occurrence`/`:dao.star/occurrence`/`:lineage` in ack `opts`, renders strictly with `(:frozen-opts staged)`, and evaluates `lease-holding?` strictly against the session's **current** observed tick `(get-in session [:lease :reading])` (never a stale staging-time reading).
   - Added regressions verifying `{:occurrence "different"}` override refusal, missing-`:append-id` rejection, and lease expiry between stage and ack.
2. **[MAJOR] Join exchange grants and SSE subscription requests in either arrival order** ([apply-lease-event](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2917-L3005), [handle-sse-connect](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L3620-L3695), [handle-terminal-event](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L4659-L4667)):
   - Added `:pending-exchange-grants` to hold observed canonical exchange lease holders when a grant arrives before `handle-sse-connect`, joining immediately on subscribe (`[:http/head :http/chunk]`, `:staged? false`) and clearing on lapse, close, gap, retirement, or reconciliation.
   - Added regressions verifying grant-first → immediate SSE open and pending-grant cleanup on `:dao.lease/lapsed` and `:http/closed`.
3. **[MAJOR] Per-response elements/signals pairing in adapter** ([adapter-script-source](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L341-L450)):
   - Introduced per-response `createStreamPairer(streamKind)` local to each `consumeSseResponse` reader (`'sse'` vs `'post'`), buffering each response's `datastar-patch-elements` until its own matching `datastar-patch-signals` frame arrives and applying the pair atomically.
   - Verified with a Node.js behavioral test interleaving chunks across an SSE stream and a POST response stream with zero cross-stream contamination.
4. **[MAJOR] Retire IME `editId` pairing when ordinary typing begins** ([adapter-script-source](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L597-L694), [normalize-text-or-ime-obs](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L4285-L4402)):
   - Adapter tracks `{ value, consumedInput }` on `state.lastCompletedEdit`, retiring it immediately after the single paired `input` or whenever `val` changes / `change` / `focusout` occurs.
   - Server deduplicates at most one paired post-IME `input` whose value equals the post-composition value (`:input-deduped? true`), admitting any subsequent ordinary typing edit immediately.
   - Verified in both Clojure (`IME commit → paired input (deduped) → ordinary typing "x" (commits!) → blur`) and Node.js adapter tests.
5. **[MAJOR] Incremental budget enforcement on decoded maps & pre-normalization explicit query validation** ([split-path-and-query / normalize-request / validate-decoded-value / decode-signals-strict](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1185-L1522)):
   - `validate-decoded-value` accepts only concrete EDN collections (`map?`, `vector?`, `set?`, `list?`), rejecting arbitrary/lazy `seq?` values immediately in O(1) and charging `(count v)` against `max-nodes` *before* pushing elements onto the work stack.
   - `normalize-request` validates explicit `:http/query`/`:query`/`:query-string` before inline URI query extraction so non-string explicit queries are never masked.
   - Added regressions for `(repeat 1)`, `(vec (range 100000))`, and non-string explicit `:http/query` / `:query` with inline URI query.

### Verification Results
- `clojure -M:test -n yang.html.router-test -n yang.html-test`: **Ran 22 tests containing 758 assertions. 0 failures, 0 errors.**
  - `yang.html.router-test`: **10 tests, 282 assertions, 0 failures, 0 errors.**
  - `yang.html-test`: **12 tests, 476 assertions, 0 failures, 0 errors.**
- Node.js ES-module behavioral verification of emitted `adapter-script-source` (interleaved SSE/POST stream pairing isolation + IME `editId` retirement on ordinary typing): **NODE-R4-ADAPTER-BEHAVIOR-OK** (exit 0).
- `git diff --check`: **exit 0**; zero untracked `.jolt/` files and zero tracked files modified.

### Completion Metadata
- **Completed-GMT:** 2026-12-29T23:26:03Z
- **Completed-Local:** 2026-12-30T06:26:03+0700
- **Coding-Agent:** Antigravity (Gemini)
- **Session-ID:** `deaaf0c4-c595-4297-bc1d-129550040404`
