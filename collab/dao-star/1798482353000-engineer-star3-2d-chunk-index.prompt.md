Created-GMT: 2026-12-28 18:25:53 GMT
Created-Local: 2026-12-29 01:25:53 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: `star3-2d` — Balanced Persistent Chunk Tree $O(\log N)$ Variable-Height Virtualization Index

Role: Compiler & UI Engineer

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-29 01:25:53 +07 | Status: active | Rationale: Implement `star3-2d` (Gate G6) in a dedicated cohesive namespace `src/cljc/dao/gui/layout/index.cljc` (zero overlap with concurrent `star3-2b`).

## Authorities (Read First)

- `docs/design/datom.world.md` & `docs/design/datom.world.abi.md`
- `docs/design/dao.gui.v2.md` (§3.2–§3.3 — balanced persistent chunk tree, complexity table, exact vs. estimated totals, `[stable-row-id intra-row-offset]` anchor preservation, invalidation dependencies)
- `docs/design/dao.star.v3.md` (§2.4, §5 `star3-2d`, Gate G6)
- `src/cljc/dao/gui/layout.cljc` (inspect existing `layout/window` for conventions and `1e-6` rounding helpers)

## Working Directory & Bounded File Ownership

Work strictly inside `/Users/sto/workspace/datomworld-star3-2d` (branch `feat/star3-2d-chunk-index` off `master@3ab8f67fe`).
- **Authorized files to create/edit:**
  - `src/cljc/dao/gui/layout/index.cljc` (new)
  - `test/dao/gui/layout_index_test.cljc` (new)
- **Do NOT touch:** `src/cljc/dao/gui/layout.cljc`, `src/cljc/yang/gui.cljc`, `src/cljc/dao/gui/text.cljc`, `src/cljc/yang/html.cljc`, `native/jolt-wgpu/`.
- **Do NOT** run `git commit`, `git push`, or `git merge`.

## Requirements (`dao.gui.v2.md` §3.2 & Gate G6)

1. **Balanced Persistent Chunk Tree (`src/cljc/dao/gui/layout/index.cljc`):**
   - Pure, immutable balanced tree of bounded chunks (e.g., leaf chunk size 32–64, internal branching factor 16–32) storing subtree row counts and subtree extent sums (in canonical `1e-6` ties-to-even micro-units so sums never drift!).
   - Clean bounded public surface (per `malleability.md`):
     - `(build-index extents)` / `(build-index extents opts)` — `O(N)` cold construction for exact vector/seq of extents (including optional `:row-spacing` and `:estimated?` flag keeping exact known totals distinct from estimated totals).
     - `(fixed-index item-count item-extent opts)` — `O(1)` representation for uniform fixed extents.
     - `(total-extent index)` — `O(1)` exact (or explicitly tagged estimated) total extent.
     - `(offset->row index offset)` — `O(log N)` (or `O(1)` for fixed) returning `{:row i :row-offset ... :intra-offset ...}`.
     - `(row->offset index row)` — `O(log N)` (or `O(1)` for fixed) returning exact prefix offset of `row`.
     - `(update-extent index row new-extent)` — `O(log N)` persistent single-row replacement (and batch update helper).
     - `(window index offset viewport-height overscan)` — **`O(log N + V + overscan)` seek-once** traversal (seek once to first visible row, then walk adjacent chunks forward without per-row tree lookups!) returning `{:first ... :last ... :rows [{:index i :offset ... :extent ...} ...] :total-extent ... :estimated? ...}`.
     - `(preserve-anchor old-index new-index scroll-offset anchor-row-id row-id->index)` — computes `[stable-row-id intra-row-offset]` before replacement and reconstructs clamped scroll offset after replacement (including when rows above the viewport change height!).
2. **Purity & Four-Runtime Portability:**
   - Zero atoms, volatiles, transients, `array-map`, callbacks, or hidden mutable state; `:cljd` before `:jolt`/`:cljs`/`:clj`; canonical `1e-6` ties-to-even rounding and `-0.0` normalization.
3. **Gate G6 Tests (`test/dao/gui/layout_index_test.cljc`):**
   - 100,000-row variable-height table: one explicit cold construction; warm `window` scroll queries make **zero** full-dataset scans and visit only `O(log N + V + overscan)` nodes (verify via instrumented operation counts!).
   - Instrumented `offset->row`, `row->offset`, and `update-extent` grow logarithmically across e.g. `N = 1,000`, `10,000`, `100,000`.
   - Random sequence of `update-extent` replacements agrees 100% with a naïve prefix-sum oracle within `1e-6`.
   - Anchor preservation verified when rows *above* the viewport grow or shrink, keeping the anchored row fixed in the viewport and clamping out-of-range offsets cleanly.
   - Include a pinned JVM timing report (cold build vs. warm 100k-row scroll query p50/p95 in ms, clearly noting hardware/runtime/visible rows/overscan).

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n dao.gui.layout-index-test`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <exact thread_id if known>
```
