⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
Warning: Tool "skill" requires user approval but cannot execute in non-interactive mode.
To enable automatic tool execution, use the -y flag (YOLO mode):
Example: qwen -p 'your prompt' -y

I've completed a thorough read-only review. Let me note the delivery constraint before presenting the report.

**Delivery note:** This run is in **plan mode** (read-only) and non-interactive, with no `exit_plan_mode`/approval tool available. The review itself is read-only analysis and is complete below. Persisting it to the collab findings file (`collab/dao-star/1798482861000-reviewer-star3-2d-chunk-index.qwen4-max.findings.md`) is a state-modifying write that plan mode blocks, so I'm delivering the report inline rather than writing that file.

---

# Review Report: `star3-2d` — Persistent Chunked Prefix-Sum Extent Index (`dao.gui.layout.index`)

**Scope reviewed:** `src/cljc/dao/gui/layout/index.cljc` (285 lines), `test/dao/gui/layout_index_test.cljc`, against `dao.gui.v2.md` §3.1–3.3, `dao.star.v3.md` §2.4/Gate G6, the engineer prompt, and the self-report. Cross-checked conventions in `src/cljc/dao/gui/layout.cljc` and `dao.gui.event.trace`/`navigation`.

## Checklist verification

**1. Persistent tree & structural sharing — PASS.**
Pure maps/vectors/longs only; no `atom`/`volatile!`/transient/`array-map`/host state (grep confirms zero). Leaf=32, fanout=16 (`index.cljc:7-8`). `replace-row` (`index.cljc:175-194`) path-copies via `assoc` and short-circuits on `identical?`/equal stride, so unchanged subtrees are shared. `build-index` is bottom-up uniform-depth; `fixed-index` uses a compact `uniform-node` expanded lazily along the update path (`uniform-children`, `index.cljc:168-173`), bounded by fanout. Balance/branching invariants hold; no insert/remove is offered (replacement-only, per prompt).

**2. Gate G6 complexity & seek-once — PASS.**
`window` (`index.cljc:237-265`) calls `seek` exactly once, then walks cursors via `move-cursor`/`adjacent-leaf` (`index.cljc:211-235`) with O(1) amortized leaf-boundary crossing. Instrumentation (`layout_index_test.cljc`, `work-counts`) redefs `child-at`/`row-stride`/`seek` and **throws on any warm `build-index`**, so a full-dataset scan or per-row re-seek cannot slip through: it asserts `\s == 1` per window (a per-row-lookup degenerate path would yield `\s == k`), `\n` bounded by `48 + rows`, `\r` by `32 + overscan + 2·rows`. Lookup/replacement counts `[17 21 32]` across N=1k/10k/100k match `~fanout·log₁₆N` (I re-derived 17/21/32 by hand from the tree shape). Randomized oracle (`replacements-match-prefix-oracle`, 150 iterations × full prefix/window/offset agreement) independently confirms correctness. This genuinely proves `O(log N)` and `O(log N + k)`.

**3. Floating-point determinism — PASS.**
Integer micro-ticks eliminate sum drift. `round-even` (`index.cljc:13-19`) is ties-to-even; it only ever sees non-negative values (`extent-ticks` validates `0 ≤ e ≤ 1e9`, `query-ticks` clamps `≥ 0`), where truncation==floor, so it agrees with the canonical `dao.gui.event.trace/round-1e-6`. `-0.0` is normalized (zero-tick → `0.0` via `layout-units`; `-0.0` input exercised in `canonical-rounding`). NaN/Inf/negative/oversize extents and out-of-range rows throw `ex-info` deterministically. Zero-extent rows are rejected (≥1 micro-unit required), consistent with the existing `layout/window` positive-extent contract. Boundary hits (`offset == prefix(i)`) belong to row `i` (gap→preceding row), verified at `offset 5` in `extent-and-window-contract`. Sums bounded ≤2e15 ticks (`check-total`), exact in both long and double (<2^53).

**4. Anchor preservation — PASS.**
`preserve-anchor` (`index.cljc:267-285`) captures intra-row offset from the old prefix and reconstructs from the new prefix, so rows above the viewport growing/shrinking shift the anchor correctly (tests: grown→43.0, shrunk→28.0). Removed anchor/empty old index → clamp to new bounds (6.0, 0.0). Shortened anchor clamps to `stride-1` (31.999999) or row end for the last row. Empty index, anchor-at-0, clamping high/low offsets all covered.

**5. Four-runtime portability — PASS.**
`index.cljc` has **no** reader conditionals and no JVM-only forms (`long`/`double` are the same unguarded portable primitives used by the referenced `layout.cljc` `round-even` and `event.trace`). Test reader conditionals order `:cljd :jolt :cljs :clj` correctly, and the JVM-only instrumentation/benchmark is gated `#?(:cljd nil :jolt nil :cljs nil :clj …)`.

**6. Scope discipline — PASS.**
Only the two authorized files were created. No edits to `layout.cljc`, `yang/gui.cljc`, `text.cljc`, `html.cljc`, or `native/`. Remaining untracked files are collab prompt/log artifacts (orchestrator-owned). Orchestrator JVM run: 7 tests, 1180 assertions, 0 failures/errors (matches self-report).

## Findings

No `BLOCKER`. No `MAJOR`. The items below are strictly optional.

- **NIT — `index.cljc:13-19` (`round-even`).** Unlike `layout.cljc`/`event.trace`, this variant omits the negative-floor adjustment and the integral-collapse. *Why it (doesn't) matter:* inputs are provably non-negative here, so behavior is identical today; this is only a robustness/consistency note if the helper is ever reused with signed inputs. *Optional fix:* mirror `layout.cljc`'s floor-adjusted `round-even` for uniformity. No action required.

- **NIT — estimated-total granularity (`index.cljc:57-58, 100-104`).** The model is a whole-index `:estimated?` tag (exact→number, estimated→`{:total-extent … :estimated? true}`), rather than per-row known-vs-unseen tracking. *Why it's acceptable:* the engineer prompt explicitly scoped this to an `:estimated?` flag, and the docstring specifies approximation/correction (rebuild to declare exact)/anchor/invalidation semantics, which is what §3.2 requires of a valid estimated implementation. *Optional future enhancement:* if a mixed measured/estimated index is later needed, track known vs estimated subtrees separately. Not required for G6.

- **NIT — integration/naming pending.** Design §3.2 names `layout/build-index`/`layout/update-extent`/`layout/window`, but the code lives in `dao.gui.layout.index` with no callers yet (grep confirms). *Why it's fine:* the prompt authorized this dedicated namespace and forbade touching `layout.cljc`; wiring/aliasing into `dao.gui.layout` is a downstream integration step outside `star3-2d`. No action required here.

- **NIT — public surface size.** 9 public fns / ~30 total vs `malleability.md`'s 2–5 entry-point guidance. *Why it's fine:* every public fn is mandated by the prompt's required surface and the namespace is highly cohesive; splitting now would be premature. Optional to revisit at integration time.

## Verdict

Zero `BLOCKER`, zero `MAJOR`; all `MINOR`/`NIT` items are strictly optional. The implementation is pure, persistent, seek-once, deterministically rounded, anchor-preserving, four-runtime portable, and backed by rigorous instrumented + oracle tests.

**CONFIRM: CLEAN**

---

*Pending action blocked by plan mode:* writing this report to `collab/dao-star/1798482861000-reviewer-star3-2d-chunk-index.qwen4-max.findings.md`. Re-run outside plan mode (or approve the write) to persist it; the report content above is complete and final.
