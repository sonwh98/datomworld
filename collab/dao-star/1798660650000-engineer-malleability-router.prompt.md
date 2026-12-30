Created-GMT: 2026-12-30 19:57:30 GMT
Created-Local: 2026-12-31 02:57:30 +07
Coding-Agent: glm
Session-ID: f356860e-d549-4612-8ce5-f254475c979f
# Task: engineer-malleability-router
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798660650000 | Status: active | Rationale: Implement Slice 1 (router) of Lead System Architect API surface reduction plan (yang.html.router 40 -> 16 public defns)

# Implementation Brief: Malleability Slice 1 — `yang.html.router` (40 → 16 public `defn`s)

You are implementing **Slice 1 (`router`)** of the Lead System Architect's API surface reduction plan in `/Users/sto/workspace/datomworld-malleability-router` (branch `feat/malleability-router`).

## Authorized File Scope
- **Modify:**
  - `src/cljc/yang/html/router.cljc`
  - `test/yang/html/router_test.cljc`
- **Create:**
  - `src/cljc/yang/html/router/request.cljc`
  - `src/cljc/yang/html/router/ingress.cljc`
- Do NOT touch any other files.

## Exact Plan Requirements
1. **Create `src/cljc/yang/html/router/request.cljc`:**
   - Owns JSON/EDN readers, strict target decoding, HTTP-map normalization, and signal bounds.
   - Move the parser forward declaration with its definitions and the shared `default-max-body-bytes` constant here (reference it from `router.cljc`).
   - Export **9 public `defn`s**: `parse-json`, `parse-edn-map`, `decode-target-id-strict`, `decode-signals-strict`, `normalize-request`, `split-path-and-query`, `contains-ascii-control?`, `finite-number?`, `code-point->str`. Keep all other parser helpers `defn-`.
2. **Create `src/cljc/yang/html/router/ingress.cljc`:**
   - Owns the 10 lineage and routing functions + empty-index value:
     `root-fact`, `consumption-fact`, `ended-fact`, `export-fact`, `fold-fact`, `fold-facts`, `resolve-token`, `classify-path`, `route-ingress`, `apply-router-forward-outcome`.
   - Dependency direction: `router → ingress → request` and `router → request`. Neither leaf requires `router`.
   - Preserve original qualified diagnostic/sentinel keywords (e.g., `:yang.html.router/...`). Do NOT substitute `dao.star.facts/index-step`.
3. **Update `src/cljc/yang/html/router.cljc` (40 → 16 public `defn`s):**
   - **Demote to `defn-`:** `adapter-script`, `render-snapshot`, `sse-chunk-effect`, `sse-comment-keepalive`, `lease-holding?`, `lease-past-bound?`, `flush-staged-subscriptions`, `end-session`, `mark-occurrence-consumed`, `apply-ui-snapshot`.
   - **Keep exactly these 16 public `defn`s:**
     `decode-signals`, `init-session`, `render-sse-events`, `render-html-document`, `observe-tick`, `apply-lease-event`, `apply-renewal-outcome`, `apply-egress-outcome`, `reconcile-ingress-gap`, `handle-stream-gap`, `stage-ui-snapshot`, `ack-fact-append`, `preview-ui-snapshot`, `handle-sse-connect`, `handle-terminal-event`, `handle-request`.
   - Preserve all `:cljd`-first reader conditionals, pure functional style (zero `array-map`, zero mutable state), and exact byte/value semantics.
4. **Update `test/yang/html/router_test.cljc` (zero coverage loss):**
   - Retarget direct parser and ingress tests to `yang.html.router.request` and `yang.html.router.ingress`.
   - Test `adapter-script` via `handle-request` (`GET` adapter route) keeping revision-guard assertions.
   - Test `apply-ui-snapshot` no-ack staging via `stage-ui-snapshot` / `ack-fact-append`.
   - Test `lease-holding?` via `stage-ui-snapshot` grant admission/refusal.
   - Expand the JVM source-shape/negative-contract test to inspect `router.cljc`, `router/request.cljc`, and `router/ingress.cljc` with exact allowed requires.

## Verification (FOREGROUND only, no backgrounding)
1. JVM: `clojure -M:test -n yang.html.router-test -n dao.star.dual-peer-test`
2. Targeted CLJS/Node: `clojure -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge '{:ns-regexp "^(yang\\.html\\.router|dao\\.star\\.dual-peer)-test$"}'` (if autorun needs `NODE_PATH`, run `node target/node-tests.js --test=yang.html.router-test` via babashka with `NODE_PATH=/Users/sto/workspace/datomworld/node_modules`; do NOT leave untracked `node_modules` symlinks).
3. CLJD/Dart: `bb src/dev/cljd_agg.clj --only yang.html.router-test,dao.star.dual-peer-test` (restore `.flutter-plugins-dependencies` with `git checkout -- .flutter-plugins-dependencies` if dirtied).
4. `git diff --check` and `git status --short`. Report exact public `defn` count in `router.cljc` and exact test results.
