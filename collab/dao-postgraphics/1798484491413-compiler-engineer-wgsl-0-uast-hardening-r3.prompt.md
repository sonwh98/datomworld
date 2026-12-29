Created-GMT: 2026-12-28 19:01:31 GMT
Created-Local: 2026-12-29 02:01:31 +07
Coding-Agent: qwen
Session-ID: 89f6444b-a070-4d50-af50-181a452ab66c

# Task: wgsl-0 R3 — Fix All P0, P1, P2, and P3 Findings from Independent Codex Review

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: qwen4-max | Assigned: 2026-12-29 02:01:31 +07 | Status: active | Rationale: Addressing all 5 P0, 10 P1, 4 P2, and 1 P3 findings from independent Codex adversarial review (Session-ID 01a2be04-13f9-7ac3-8e1c-34bfb4da7d1e)

Resume session `89f6444b-a070-4d50-af50-181a452ab66c` in `/Users/sto/workspace/datomworld-wgsl-0`.

The independent adversarial code & security review (`gpt-6.3-astra`) reproduced 5 P0, 10 P1, 4 P2, and 1 P3 defects with concrete JVM counterexamples. Read the full findings report in:
- `collab/dao-postgraphics/1798484249956-reviewer-wgsl-0-uast-hardening.gpt-6.3-astra.findings.md`

Authorized files (edit ONLY these two files):
- `src/cljc/dao/postgraphics/uast.cljc`
- `test/dao/postgraphics/uast_test.cljc`

Fix EVERY single finding cleanly (do NOT weaken any existing test or touch frozen baseline files `wgpu_test.cljc`, `engine_test.cljc`, `catalog_test.cljc`):

### All 5 P0s (mandatory):
1. **Fold accumulator uniformity fixpoint (`uast.cljc:857, 912–933`):** Re-infer the fold body under stabilized `:acc-uniform` (or conservatively classify `:fold/acc` as varying if the body is varying), ensuring the path-only memo (`uast.cljc:664–668`) cannot reuse the optimistic first-pass proof. Add the uniform-init / varying-body `:dpdx` counterexample to `uast_test.cljc`.
2. **Fold initializer work (`uast.cljc:1167–1170`):** Include `init` work once via checked saturating arithmetic `(+ (work init) (* count (max 1 (work body))))`, even when `count = 0`. Add the `bigf + (fold 0 :init bigf)` counterexample.
3. **Policy limit validation (`uast.cljc:541–553, 907–909, 1391–1395`):** Reject `##NaN`, `nil`, floats, negative numbers, and unknown limit keys structurally before admission; validate all five limits as exact finite nonnegative integers within local policy ceilings. Add `{:limits {:max-work ##NaN}}` and `{:limits {:max-work nil}}` regressions.
4. **Stage mismatch refusal (`uast.cljc:1337–1338, 1352`):** Validate definition `:stage` independently and reject any mismatch against trusted `:stage` option before creating proof context. Add `(u/admit (probe :f32 (call :dpdx zero) :stage :compute) {:stage :fragment})` regression.
5. **Single fail-fast bounded validation traversal (`uast.cljc:448–453, 495–517, 669–672, 1045–1047, 1121–1123`):** Bound child enumeration, use a shared decrementing budget across outputs/functions/inline expansions, abort immediately on exhaustion, and skip subsequent passes (`infer`, `check-functions`) after structural failure.

### All 10 P1s (mandatory):
6. **Binary32 float→int cast range proof (`uast.cljc:698–700, 626–629, 714–723`):** Quantize float literals/ranges to binary32 (or drop uncertain float→int cast ranges near integer boundaries) so `(call :i32 (lits 0.99999999 :f32))` cannot prove `[0 0]` for a length-1 field.
7. **Overflow-safe u32/i32 multiplication (`uast.cljc:612–613, 1648–1658, 1732`):** Use overflow-safe checked interval multiplication (dropping uncertain proof instead of throwing `long overflow`) and exact portable low-32-bit limb multiplication (16-bit split `lo`/`hi` so CLJS binary64 never loses low bits!) for evaluation. Add `4294967295u * 4294967295u -> 1u` regression.
8. **Bind parameter types on `:invoke` (`uast.cljc:1809–1813, 1842–1844, 1854–1858`):** Derive argument types in caller env and install them alongside parameter values when evaluating invoked functions so `7i / 2i` inside `:invoke` returns `3`, not `3.5`. Add regression.
9. **Float `:mod` by zero (`uast.cljc:789–800, 1738–1746`):** Guard zero divisors across float and integer scalar/vector `:mod` and `:div` with structured refusal (never throwing uncaught `ArithmeticException`), and implement float `mod` via `x - y * floor(x / y)` with explicit zero check. Add `(call :mod (lits 1 :f32) zero)` regression.
10. **Jolt reader conditional ordering (`uast.cljc:1535–1545, 1082, 1241, 1377–1380`):** Place `:jolt` BEFORE `:clj` in every `#?` reader conditional (since Jolt matches both `:jolt` and `:clj`, first branch wins).
11. **Boolean logical ops (`uast.cljc:1716–1717, 1594–1597, 1782–1784`):** Delay numeric float conversion until a numeric operator needs it so `:not`, `:and`, `:or` on booleans work without `ClassCastException`. Add `:not`, `:and`, `:or` execution tests.
12. **Complete primitive signature & arity enforcement (`uast.cljc:286–308, 359–372, 381–394, 1752–1760`):** Reject scalar `:length`/`:dot`/`:normalize`, integer `:mix`, and wrong arities on `:mix`/`:clamp`/`:step` at admission. Add regressions.
13. **Integer vector validation & `:combine` (`uast.cljc:157–170, 742–765, 1841`):** Validate each vector lane against its declared scalar type (reject `[-1 0.5]` for `[:vec :u32 2]`) and preserve exact integers in integer `:combine`. Add regressions.
14. **Host-shareable buffer type validation (`uast.cljc:78–85, 102–109, 209–215, 1126–1134`):** Recursively reject `:bool`, `[:vec :bool n]`, and arrays thereof in `:fields` and uniform `:inputs` while keeping boolean expressions and outputs legal. Add regressions.
15. **Malformed top-level input refusal (`uast.cljc:1339–1349, 1371–1380`):** Return immediately with structured refusal for non-map definitions like `(u/admit 123)`, malformed limits, and invalid nested arrays. Add `(u/admit 123)` regression.

### All 4 P2s + 1 P3 (mandatory):
16. **Off-by-one `:max-inline-depth` (`uast.cljc:949–951, 961`):** Check prospective incremented depth (`>= depth max-inline-depth` before recursing) so `:max-inline-depth 0` rejects any `:invoke`. Add regression.
17. **Signed zero in `round(-0.5)` (`uast.cljc:1556–1558, 1567–1577`):** Preserve `-0.0` when negative values round to zero; add sign-sensitive test (`(= (/ 1.0 -0.0) (/ 1.0 (round -0.5)))` or equivalent).
18. **Strict `derivation-record?` validation (`uast.cljc:1487–1519`):** Use `world/content-address?` for `:segment/...` addresses, require canonical qualified keywords for `:policy`/`:lowering`, require 64 lowercase hex chars `[0-9a-f]{64}` for `:wgsl-hash`, reject extra unknown keys, and update `uast_test.cljc` to use valid canonical addresses & 64-hex hash.
19. **Validate runtime parameter types and ranges in `evaluate` (`uast.cljc:1825–1827, 1934–1948`):** Validate supplied runtime parameter values against declared types and declared `:range` before evaluating, returning structured refusal on violation. Add regression.
20. **Direct `:digest` assertions (`uast_test.cljc:1169–1191`):** Compare `:digest` directly and assert exact `[0-9a-f]{64}` format for every specialization test.

Note: your shell tool may be unavailable in `--safe-mode`, so focus 100% of your time on clean, careful, paren-balanced edits to `src/cljc/dao/postgraphics/uast.cljc` and `test/dao/postgraphics/uast_test.cljc` — the orchestrator will run all tests and lint immediately upon your completion! Do NOT commit or push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: qwen
Session-ID: 89f6444b-a070-4d50-af50-181a452ab66c

List every finding #1–#20 with the exact file:line changes you made and any subtle notes for the orchestrator's verification run.
