Created-GMT: 2026-12-30 20:54:20 GMT
Created-Local: 2026-12-31 03:54:20 +07
Coding-Agent: glm
Session-ID: de5a73da-be38-4479-a902-9207aebfdfeb
# Task: engineer-malleability-html
Role: Engineer
Implementers:
- Model: glm-5.3-flash | Assigned: 1798664060000 | Status: active | Rationale: Implement Slice 3 (html) of Lead System Architect API surface reduction plan (yang.html 30 -> 4 public defns)

# Implementation Brief: Malleability Slice 3 — `yang.html` (30 → 4 public `defn`s)

You are implementing **Slice 3 (`html`)** of the Lead System Architect's API surface reduction plan (`collab/dao-star/1798659750000-architect-malleability-api-surface-plan.gpt-6.2-sol.findings.md` §3) in `/Users/sto/workspace/datomworld-malleability-html` (branch `feat/malleability-html`, based on `master@cfb5b392e` which already includes Slice 1 `router`).

## Authorized File Scope
- **Create:**
  - `src/cljc/yang/html/numeric.cljc`
  - `src/cljc/yang/html/wire.cljc`
  - `src/cljc/yang/html/viewport.cljc`
- **Modify:**
  - `src/cljc/yang/html.cljc`
  - `src/cljc/yang/html/router.cljc`
  - `src/cljc/yang/html/router/request.cljc`
  - `src/cljc/yang/html/router/ingress.cljc`
  - `test/yang/html_test.cljc`
  - `test/yang/html/router_test.cljc`
  - `test/dao/star/dual_peer_test.cljc`
  - `test/dao/star/driver_peer_test.cljc`
- Do NOT touch any other files.

## Exact Plan Requirements
1. **Create `src/cljc/yang/html/numeric.cljc`:**
   - Owns `finite-number?`, `layout-number?`, `safe-int?`, `format-number`, plus the existing numeric bounds shared by `yang.html`, `wire`, and `viewport`.
   - Zero requires of `yang.html`, `wire`, or `viewport`.
2. **Create `src/cljc/yang/html/wire.cljc`:**
   - Depends on `yang.html.numeric` (and `dao.host.text` as needed); MUST NOT require `yang.html`.
   - Owns and exports the **15 wire functions**:
     `valid-target-id?`, `encode-target-id`, `decode-target-id`, `encode-dom-key`, `decode-dom-key`, `escape-html`, `percent-encode`, `percent-decode`, `action-url`, `decode-action-url`, `sanitize-url`, `encode-json`, `format-sse-signals`, `format-sse-patch`, `sse-head-effect`, along with their private helpers.
3. **Create `src/cljc/yang/html/viewport.cljc`:**
   - Depends on `yang.html.numeric`; MUST NOT require `yang.html`.
   - Owns the **7 extent functions** (`build-extent-index`, `admit-extent-index`, `update-extent-index`, `extent-index-get`, `extent-index-offset`, `extent-index-find`, `extent-index-window`), plus `admit-extent-index-warm` and `compute-virtual-window*` (with `floor-long`, `ceil-long`).
   - Preserve `:yang.html/extent-index` and spell `:yang.html/malformed` explicitly on both sides of the moved window boundary (including anchor fallback). Remove any uncalled dead private wrappers rather than carrying dead code.
4. **Update `src/cljc/yang/html.cljc` (30 → 4 public `defn`s):**
   - **Demote to `defn-` (or remove if uncalled):** `validate-css-declaration`, `focus-order-key`, `sort-focus-entries`, `active-trap-root` — ensure zero uncalled dead helpers or unused arities!
   - **Keep EXACTLY these 4 public `defn`s:**
     `render`, `scoped-focus-order`, `tab-step`, `restore-focus-target`.
   - `yang.html` depends on `wire`, `viewport`, and `numeric`. Zero reverse requires.
5. **Retarget production & test callers (zero coverage loss):**
   - Update `router.cljc`, `router/request.cljc`, `router/ingress.cljc` to require `yang.html.wire` for wire functions (keep `render`, `scoped-focus-order`, `tab-step`, `restore-focus-target` on `yang.html`).
   - Update `test/yang/html/router_test.cljc` shape test allowlists to allow `yang.html.wire` on `router`, `request`, `ingress` (and retarget `action-url` to `yang.html.wire`).
   - Update `test/dao/star/dual_peer_test.cljc` and `test/dao/star/driver_peer_test.cljc` (`action-url` → `yang.html.wire`).
   - Update `test/yang/html_test.cljc`:
     - Test every original hostile CSS value via `[:gui/text {:style {:background-color bad} ...}]` through `render`, asserting the same diagnostic and absence of rejected declaration in emitted HTML.
     - Assert `active-trap-root` via `[:focus-model :active-trap :id]` on the same `render` results (including empty modal).
     - Retarget wire tests (`decode-dom-key`, `action-url`, escaping, SSE) to `yang.html.wire`.
     - Retarget extent tests AND ALL JVM instrumentation (`with-redefs` / call counters) to `yang.html.viewport`.
     - Expand the JVM source audit in `html_test.cljc` to inspect `yang.html` plus all 3 new leaves (`numeric`, `wire`, `viewport`) with exact public export sets and multi-branch `:require` allowlists (checking EVERY `:require` clause across all 4 reader branches!).

## Verification (FOREGROUND only, no backgrounding)
1. JVM: `clojure -M:test -n yang.html-test -n yang.html.router-test -n dao.star.dual-peer-test -n dao.star.driver-peer-test -n dao.gui.layout-integration-test -n yang.gui.stage1-test -n yang.postgraphics.surface-test`
2. Targeted CLJS/Node: build & run the same 7 namespaces with `NODE_PATH=/Users/sto/workspace/datomworld/node_modules` (no untracked `node_modules` symlinks).
3. CLJD/Dart: `bb src/dev/cljd_agg.clj --only yang.html-test,yang.html.router-test,dao.star.dual-peer-test,dao.star.driver-peer-test,dao.gui.layout-integration-test,yang.gui.stage1-test,yang.postgraphics.surface-test` (restore `.flutter-plugins-dependencies` if dirtied).
4. `git diff --check` and `git status --short`. Report exact public `defn` count in `yang.html.cljc` (must be **4**) and exact test counts across all lanes.
