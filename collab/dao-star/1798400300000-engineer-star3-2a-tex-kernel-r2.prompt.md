Created-GMT: 2026-12-27 19:38:07 GMT
Created-Local: 2026-12-28 02:38:07 +07
Coding-Agent: codex
Session-ID: 01a2b8f5-82da-70f0-9028-5a49acf95b1b

# Task: Fix Cross-Family Review Findings on `star3-2a` TeX Layout Kernel

Role: Compiler & UI Engineer (Review Reconciliation)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-28 02:38:07 +07 | Status: active | Rationale: Fix all 5 findings (1 HIGH, 2 MEDIUM, 2 LOW) from cross-family Gemini Neon High adversarial review (`e2dbb3a2-4979-41aa-92f9-ede1217f5ed7`) in `/Users/sto/workspace/datomworld-star3-2a`.

## Findings to Fix

Read the full findings at `collab/dao-star/1798399717000-reviewer-star3-2a-tex-kernel.gemini-4-neon-high.findings.md` and fix all 5 items cleanly in `src/cljc/dao/gui/layout.cljc` and `test/dao/gui/layout_tex_test.cljc` (do NOT commit, push, or merge):

1. **HIGH (`layout.cljc:248–287`) — Phantom `:overfull`/`:underfull` and `:badness 10000` on exact `1e-6` inputs:**
   - Resolve `delta` in `resolve-glue` from canonical rounded micro-unit ticks (`target-ticks = (round-even target)`, `natural-ticks = (round-even natural)`, `delta = (double (- target-ticks natural-ticks))`, `reached` on the canonical tick grid), and compare finite order-0 shrink `distance` against `(double (round-even coefficient))` so exact `1e-6` sums/shrinks never emit spurious `:overfull`/`:underfull` with `:residual 0.0` or `:badness 10000`.
2. **MEDIUM (`layout.cljc:248–265, 372–375`) — Large-magnitude shrink loses sub-tick precision on trailing rigid boxes:**
   - Resolved by the canonical-tick `delta` fix above (`(- target-ticks natural-ticks)` is exact in IEEE-754 double up to `±2e15 < 2^53`). Verify both reproducers pass:
     - `(hpack [[:glue 999999999.999998 0 0 1 :fil] [:box :b 0.000002 1 0]] 0.000001499999)` → `:box :b` keeps `:extent 0.000002`.
     - `(vpack [[:glue 999999985.0 0 0 1 :fil] [:box :a 10 12 3]] 15.000001499999)` → `:box :a` keeps `:extent 15.0`, vbox `:depth 3.0`.
3. **MEDIUM (`layout.cljc:142–167, 343–345`) — Negative zero (`-0.0`) leaks in CLJS:**
   - Normalize zero to `+0.0` in `micro-units` (`(if (zero? x) 0.0 (* (double x) micro-scale))`) and guard zero in `round-even` / `layout-units` (`(if (zero? ticks) 0.0 (/ ticks micro-scale))`).
4. **LOW (`layout.cljc:386–389`) — `vpack` baseline drops Kahan compensation term:**
   - Compute the compensated prefix via `(first (add-natural natural (micro-units c)))` before adding `applied`.
5. **LOW (`layout_tex_test.cljc`) — Add Gate G1 regression tests:**
   - Exact `1e-6` decimal sums/shrinks (all 4 reproducers from the HIGH finding), large-shrink + trailing rigid box (both reproducers), `-0.0` normalization, odd-to-even badness tie (`r = 1.5` → `337.5` → `338`), penalty cost beyond `±9007199254740991`, and boxless `vpack` baseline-at-bottom-edge (`:height == :extent`, `:depth == 0.0`).

## Verification (Foreground Only)

Run and report exact outputs:
- `clojure -M:test -n dao.gui.layout-tex-test -n yang.gui-test -n yang.gui.world-test`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: 01a2b8f5-82da-70f0-9028-5a49acf95b1b
```
