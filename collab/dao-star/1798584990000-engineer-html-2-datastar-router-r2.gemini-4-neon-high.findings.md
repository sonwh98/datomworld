All 9 R2 review findings (2 `BLOCKER`s + 7 `MAJOR`s) have been fixed strictly within [router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc) and verified in [router_test.cljc](file:///Users/sto/workspace/datomworld-html-2/test/yang/html/router_test.cljc).

### 1–9 Fix Mapping

1. **[BLOCKER] CSP-compatible bootstrap & eval-free browser adapter** ([router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L48-L410), [render-html-document](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1682-L1730)):
   - Kept strict CSP (`script-src 'self'`, zero `unsafe-eval` / zero inline scripts) and served a self-contained ES module adapter (`adapter-script-source` / `adapter-script`) at `GET /assets/dao-html-adapter.js` (configurable `:adapter-script-url`) with zero `eval` or `new Function`.
   - Wires click/tap, scoped `Tab`/`Shift-Tab`, focus/blur, text/IME (`compositionstart`/`compositionupdate`/`compositionend` + `compositionId` + selection), scroll offsets/anchors, wheel deltas/units/modifiers (`phase: 'discrete'`), `<meta name="dao-csrf">` → `x-dao-csrf` header forwarding, multiline `datastar-patch-elements` + `datastar-patch-signals` consumption (including `409` stale reprojections and `[data-ignore-morph]` preservation), and `daoFocusId` / `daoScrollCorrections` restoration. Verified ES module syntax with `node --check`.
2. **[BLOCKER] Authoritative Mode 1 replay classification, serialized consumption & append-before-publish** ([router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L898-L1085), [stage-ui-snapshot / ack-fact-append / apply-ui-snapshot](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1983-L2164), [handle-action-post](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2831-L2966)):
   - Live `/k/<occ>` requests classify against complete-history `:facts-index` (`classify-path`), enforce serialized one-shot consumption (`mark-occurrence-consumed`) so concurrent requests for the same occurrence never both emit `:dao.star/input`, and deliver `409 Conflict` `text/event-stream` stale reprojection directly on the input exchange (`:response :http/body` + `[:http/head :http/chunk :http/end]`).
   - Added `export-fact`, `route-ingress`, `apply-router-forward-outcome`, `stage-ui-snapshot`, and `ack-fact-append`: candidate facts are validated against `fold-fact` *before* rendering/publishing (rejected transitions never render or advance), and publication is gated on `:dao.stream/ok` append acknowledgement.
3. **[MAJOR] Canonical `dao.lease` enforcement, exact lineage/exchange matching & gap reconciliation** ([router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1308-L1355), [lease-holding? / observe-tick / apply-lease-event / reconcile-ingress-gap](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1737-L1977)):
   - Required `dao.lease` directly; lease enforcement defaults **ON** whenever `:lease-config` or lease options are provided.
   - Uses canonical `dao.lease/initial-holder`, `observe-grant`, `observe-renewal`, `holding?`, `at-bound?`, `due-to-renew?`, `stop`, and drained `:dao.lease/tick` readings (removing nonexistent `:dao.lease/bound`).
   - Matches exact lineage/exchange subjects, holder identities, and lease IDs so foreign grants/lapses cannot grant or revoke authority; connects renewals, SSE comment keep-alives (`observe-tick`), failed-forward loss (`apply-router-forward-outcome`), egress failure (`apply-egress-outcome`), stream gaps (`handle-stream-gap`), and two-way ingress inventory reconciliation (`reconcile-ingress-gap`).
4. **[MAJOR] Pre-read EDN/JSON limits, exact single-form EOF, canonical targets & overflow-safe selection** ([router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L604-L742), [parse-selection](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2300-L2313)):
   - Added pure single-pass pre-read EDN structural scanner (`scan-edn-form` / `validate-single-edn-form`) enforcing byte & nesting-depth caps, refusing tagged literals/reader aliases (`#_`, `#:`, `#uuid`, `::alias`), and verifying exactly one form + EOF before calling `edn/read-string`.
   - Added `decode-target-id-strict` enforcing byte/nesting/single-form validation and exact canonical round-trip `(= raw (html/encode-target-id decoded))`.
   - Guarded `parse-selection` with `(safe-int? s)`, `(safe-int? l)`, `(<= 0 s n)`, `(<= 0 l (- n s))` so `Long/MAX_VALUE` never overflows on JVM.
5. **[MAJOR] Accurate rendered-binding permissions, server-bound focus & trap/intercept-checked wheel routing** ([click-binding-present? / extract-html-targets](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1140-L1229), [select-wheel-target](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2347-L2388), [normalize-observation](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2583-L2604)):
   - Click/activate permissions derive strictly from rendered `data-on:click` / checkbox `data-on:change` / `data-dao-a11y-actions`, excluding text editors' `data-dao-action` metadata.
   - Text/IME focus admission binds strictly to server-side URL `target-id` (`(= target-id active-focus)`), rejecting spoofed body `focusId`.
   - `select-wheel-target` filters ancestor paths to the active modal trap and non-`:wheel`/`:all`-intercepted nodes and drops unmatched / zero-delta wheel observations with zero `:dao.star/input`.
6. **[MAJOR] Adapter observation fields & peer-reducer parity** ([router.cljc](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L54-L55), [router_test.cljc](file:///Users/sto/workspace/datomworld-html-2/test/yang/html/router_test.cljc#L714-L765)):
   - Aligned wheel phases with canonical `dao.gui.event.pointer` (`#{:began :changed :ended :momentum :discrete}` with default `:discrete`), aligned adapter payload fields with normalizer fields, dropped unmatched wheel events, and verified direct trace parity against `dao.gui.event.pointer/step-wheel` and `dao.gui.event.text/step-text`.
7. **[MAJOR] Strict IME lifecycle, single-commit deduplication, unrelated blur ignore & uncapped commits** ([render-snapshot](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1562-L1629), [normalize-observation](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2492-L2752)):
   - Tracks active composition by editor + `:composition-id`; rejects unmatched `ime-end` with `:yang.html.router/unmatched-ime-end` and zero `:text-commit`.
   - Deduplicates follow-up `text-input`/`text-commit` repeating the completed IME/input edit via bounded `[:ephemeral :last-commit]`.
   - Ignores `blur` from unrelated elements; emits exactly one canonical `:ime-preedit :cancel` on active blur, focus change, snapshot-driven focus loss, editor unmount, or terminal lifecycle event.
   - Applies `:max-preedit-chars` strictly to provisional preedit (and ephemeral mirror), never truncating committed `:text-commit` text.
8. **[MAJOR] True memory-releasing FIFO eviction, unmount pruning & per-view `nil` clears** ([bounded-assoc / prune-bounded-map](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1301-L1324), [finalize-signals](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L1455-L1486)):
   - `bounded-assoc` copies remaining keys into a fresh vector `(into [] (drop drop-n) order1)` on eviction (zero JVM `SubVector` retention).
   - `render-snapshot` prunes unmounted scroll and text ephemeral state.
   - `finalize-signals` emits per-view `{removed-key nil}` entries inside `daoScrollCorrections` when one virtual view unmounts while another remains, and `"daoScrollCorrections": nil` when all virtual views unmount.
9. **[MAJOR] Lineage-checked SSE subscriptions, idempotent exchange open, strict Origin & wired CSRF** ([handle-sse-connect](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2218-L2282), [handle-action-post](file:///Users/sto/workspace/datomworld-html-2/src/cljc/yang/html/router.cljc#L2851-L2860)):
   - `handle-sse-connect` verifies `(= (:lineage session) (:lineage classified))` (foreign lineage tokens return `stale-subscribe`) and makes exchange open idempotent (rehandling an open exchange emits `:http/chunk` only, never a second `:http/head`).
   - Configured `:origin` rejects absent or blank `Origin` headers with `403`, and `<meta name="dao-csrf">` is wired to `x-dao-csrf` in the served browser adapter and tested.

### Verification Results
- `clojure -M:test -n yang.html.router-test -n yang.html-test`: **Ran 21 tests containing 777 assertions. 0 failures, 0 errors.**
  - `yang.html.router-test`: **9 tests, 301 assertions, 0 failures, 0 errors.**
  - `yang.html-test`: **12 tests, 476 assertions, 0 failures, 0 errors.**
- `jolt -Srepro -M:jolt:test -n yang.html.router-test`: **Ran 9 tests. 283 assertions passed, 0 failures, 0 errors.** (`.jolt/` left untracked and uncommitted.)
- `node --check` on emitted `adapter-script`: **JS-SYNTAX-OK** (exit 0).
- `git diff --check`: **exit 0**.

### Completion Metadata
- **Completed-GMT:** 2026-12-29T23:07:34Z
- **Completed-Local:** 2026-12-30T06:07:34+0700
- **Coding-Agent:** Antigravity (Gemini)
- **Session-ID:** `deaaf0c4-c595-4297-bc1d-129550040404`
