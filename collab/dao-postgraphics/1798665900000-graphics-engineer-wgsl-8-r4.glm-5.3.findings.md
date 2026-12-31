Both R3 blockers are fixed and verified. Here's the report.

## P1-2 — declaration-time module lowering (`yin_to_uast.cljc` seq-state)

`lower-program` now lowers **every module-level helper def at its declaration position** against the bindings visible up to that point (never the final module env), while helper *name resolution* keeps the full table — this preserves the ping/pong mutual-recursion refusal (`:unsupported-recursion`) and Clojure/Python gate-1 equivalence. The entry function still lowers against the final env (it runs at shader-invocation time). Module initializers now run a **transitive closure walk** over recorded invoke edges: any helper reached directly or transitively that is not yet declared at that point refuses `:unbound-variable` at the exact call node — including on-demand validation of the entry when an initializer invokes it.

- **Repro (b)** `def g(): return h(); x = g(); def h(): ...` → refused `:unbound-variable` "Function 'h' invoked before definition" at the `h()` call node inside `g` ✓
- **Repro (a)** `def g(): return heat; x = g(); heat = 0.75` → refused `:unbound-variable` at g's exact `heat` read: *"Module input 'heat' is read inside helper 'g' before any module-level binding for it is declared"*. **One honest deviation from your primary expectation**: the "admit with external 0.4" arm is structurally unrepresentable — UAST admission inlines function bodies with only their *own* params in scope (`uast.cljc:1215-1224`), so a helper body containing `{:type :param :sim/heat}` fails as an opaque `:unbound-param` (the R2 code hit the same wall whenever such a helper was invoked). Since the frozen-with-external-heat body can never survive admission, I implemented your sanctioned refuse-arm ("OR refuse …") with a clean, exact-path diagnostic; achieving 0.4 admission would require a new initializer-inlining feature (substituting frozen bodies into module bindings), which is well beyond "2 tiny fixes". The R2 defect (oracle returning 0.75) is dead either way.

## P1-3 — canonical ambient projections (`yin_to_uast.cljc:1114` region)

`canonical-ambient-projection?` now accepts **only** the exact shapes `yang.python.antlr.lower/projection-value` emits (verified against the frontend source at `lower.cljc:1184-1187`): a qualified `:variable` (`clojure.core/identity`) or a zero-arg application of a qualified variable (`(clj.py/ex-info)`). Simple-symbol applications like `(println)`/`(rand)` are forgeries. The invalid-`run-main` handler walks resolver-shaped lambdas via `noncanonical-ambient-projections` and **lowers each forged projection at its exact path**, so both variants refuse `:unsupported-effect` at `[:root :operands 1 :body :consequent :operands 2]` — the forged projection's own node, not the lambda. Canonical resolvers (empty and qualified-projection) still admit, byte-for-byte.

## Regression tests (`yin_to_uast_test.cljc`)

Four new blocks: both exact Codex P1-2 repros (with node predicates pinning the offending `py/global-get "heat"` read and the `py/call "h"` forward call), both forged resolver variants with exact node-path equality, **plus** a positive control asserting a canonical namespaced-projection resolver still admits — so the tightened recognizer can't silently over-reject.

## Verification (final state)

- `clj -M:kondo --lint` both files → **0 errors, 0 warnings**
- `clj -M:test -n yang.postgraphics.yin-to-uast-test` → **20 tests, 759 assertions, 0 failures, 0 errors** (715 → 759)

All four R3 behaviors were probed against the live code via a throwaway test namespace (deleted afterward, along with all probe scratch files). Nothing committed, merged, or pushed; zero tracked files modified — only the two target files remain untracked. If you'd rather have repro (a) admit with 0.4, say the word and I'll build the initializer-inlining arm as a follow-up slice.
