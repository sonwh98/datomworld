Created-GMT: 2026-12-30 21:53:20 GMT
Created-Local: 2026-12-31 04:53:20 +07
Coding-Agent: codex
Session-ID: 01a2c8f1-854c-7750-98a9-3d6e7be6c94a
# Task: reviewer-malleability-html
Role: Code Reviewer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798667600000 | Status: active | Rationale: Cross-family read-only review of glm-5.3-flash Slice 3 (html) API surface reduction (yang.html 30 -> 4 public defns)

# Review Prompt: Malleability Slice 3 — `yang.html` (30 → 4 public `defn`s)

Perform a read-only cross-family review of **Slice 3 (`html`)** in `/Users/sto/workspace/datomworld-malleability-html` (branch `feat/malleability-html`, authored by `glm-5.3-flash`, Session-ID `de5a73da-be38-4479-a902-9207aebfdfeb`).

## Files to Inspect
- `collab/dao-star/1798664060000-engineer-malleability-html.prompt.md`
- `src/cljc/yang/html/numeric.cljc` (new)
- `src/cljc/yang/html/wire.cljc` (new)
- `src/cljc/yang/html/viewport.cljc` (new)
- `src/cljc/yang/html.cljc` (modified)
- `src/cljc/yang/html/router.cljc`, `router/request.cljc`, `router/ingress.cljc` (modified)
- `test/yang/html_test.cljc`, `test/yang/html/router_test.cljc`, `test/dao/star/dual_peer_test.cljc`, `test/dao/star/driver_peer_test.cljc` (modified)

## Review Checklist
1. **Exact Public API & Dependency Direction:**
   - `yang.html` exports **EXACTLY 4 public `defn`s**: `render`, `scoped-focus-order`, `tab-step`, `restore-focus-target`.
   - `yang.html.numeric` has zero repo requires; `yang.html.wire` exports the 15 wire functions and does NOT require `yang.html`; `yang.html.viewport` exports the 7 extent functions + `admit-extent-index-warm` + `compute-virtual-window*` and does NOT require `yang.html`.
   - `router/request.cljc` and `router/ingress.cljc` depend on `yang.html.wire` (not `yang.html`); `router.cljc` keeps only the 4 public functions on `yang.html`.
2. **No Dead Code, Zero Coverage Loss & Semantics Preserved:**
   - Demoted/removed helpers (`validate-css-declaration` 4-arity only, `focus-order-key`, `sort-focus-entries`, removed `active-trap-root` & dead `compute-virtual-window`) leave zero dead/uncalled private helpers or unused arities.
   - `:yang.html/extent-index` and `:yang.html/malformed` preserved verbatim across the moved boundary (including anchor fallback).
   - Hostile CSS tests genuinely exercise `render` and assert diagnostics + absence in HTML; trap tests assert `[:focus-model :active-trap :id]`; all JVM `with-redefs` instrumentation retargeted to `yang.html.viewport`; source audit checks exact export sets and every `:require` clause across all 4 reader branches.
   - Zero stale references anywhere in `src/` or `test/`.

## Output
Emit structured findings (BLOCKER / MAJOR / MINOR / NIT) and an explicit final verdict (`CONFIRM: CLEAN` or `REQUEST_CHANGES`) directly to stdout. Do NOT edit any files.
