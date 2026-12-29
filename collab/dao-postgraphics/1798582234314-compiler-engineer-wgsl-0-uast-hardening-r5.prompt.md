Created-GMT: 2026-12-29 22:10:34 GMT
Created-Local: 2026-12-30 05:10:34 +07
Coding-Agent: agy
Session-ID: 2532706b-b8ef-4997-9c5d-cef9a96a4137

# Task: wgsl-0 R5 — Close Remaining 4 Codex R2 Findings (R2-01..R2-04)

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-30 05:10:34 +07 | Status: active | Rationale: Resuming session 2532706b-b8ef-4997-9c5d-cef9a96a4137 to close final 4 Codex R2 findings (R2-01..R2-04)

Resume session `2532706b-b8ef-4997-9c5d-cef9a96a4137` in `/Users/sto/workspace/datomworld-wgsl-0`.

Codex R2 closed 16 of 20 Round 1 findings and identified only 4 remaining localized items in `collab/dao-postgraphics/1798582052947-reviewer-wgsl-0-uast-hardening-r2.gpt-6.3-astra.findings.md`. Read that report and fix all 4 cleanly in `src/cljc/dao/postgraphics/uast.cljc` and `test/dao/postgraphics/uast_test.cljc` ONLY (do NOT touch `world.cljc` or any frozen test file; do NOT commit or push):

1. **R2-01 (P0) — Malformed child values bypass validation depth & node accounting (`U:509–534, 1184–1198, 1201–1242, 1443–1445`):**
   - Require every single expression slot to contain a map (if present and not a map, refuse structurally immediately!).
   - Require every ordered expression slot (`:args`, `:of`) to be a vector whose elements are ALL expression maps — reject malformed non-map elements before filtering or enumerating!
   - Apply structural validation to every retained function, including unreachable/unused functions (so `{:f/unused {:params [] :body (call :neg (nth (iterate vector 42) 60))}}` and `(call :neg 42)` are refused immediately before normalization!).
   - Bound descriptor and parameter collection sizes (`:inputs`, `:outputs`, `:fields`, `:textures`, `:constants`, `:functions`, `:bodies`, `:params`) before unrestricted enumeration (`U:1272–1283, 1585–1602`).
   - Add regressions for malformed single slots, malformed ordered slots, unused functions with `(call :neg 42)` and 60-level nested vectors under `{:max-nodes 3 :max-depth 2}`, and oversized descriptor/parameter collections.

2. **R2-02 (P1) — Binary32 cast proof disagrees with CPU evaluation (`U:711–726, 749–750, 2074–2091`):**
   - Apply `f32-round` to float operands at the CPU's discrete integer cast boundary (`cast-i32` and `cast-u32` when `float?` is true) BEFORE clamping and truncation, so CPU and binary32 proof agree on `(call :sub (call :i32 (lits 0.99999999 :f32)) (lits 1 :i32))` → `0` (and reading a length-1 field succeeds without `:index-out-of-range`).
   - Add literal and parameter regressions for both `:i32` and `:u32`, including subtraction after conversion (`idx` reading a length-1 field), asserting that evaluated discrete results lie within admitted intervals.

3. **R2-03 (P2) — Policy and lowering provenance digest validation (`U:1749–1800`):**
   - Tighten `derivation-record?` so `:policy` and `:lowering` must be canonical digest keywords (e.g. `world/content-address?` OR `:hash/blake3-<64-hex>` / `:hash/sha256-<64-hex>` — rejecting `:garbage/placeholder`, wrong namespaces, or malformed hex payloads).
   - Update `uast_test.cljc` derivation fixtures to use real canonical digests and add rejection tests for `:garbage/placeholder`, wrong-namespace, and malformed-digest values.

4. **R2-04 (P2) — Signed-zero literal policy (`U:1443–1445, 1938–1955`):**
   - Do NOT alter global `world/normalize` addressing invariants. Document clearly in `uast.cljc` that `world/normalize` canonicalizes integral float literals (including `-0.0`) to canonical `0` (`+0.0`) for content-addressed graph identity, while runtime parameters (`-0.0`) and computed negative fractions (`round(-0.5)`, `round(-0.2)`) preserve `-0.0` sign. Add an explicit test documenting and asserting both sides of this contract.

Run FOREGROUND ONLY:
1. `clj -M:test -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu-test -n dao.engine-test -n yang.postgraphics.catalog-test` (must be 0 failures, 0 errors)
2. `clj -M:kondo --lint src/cljc/dao/postgraphics/uast.cljc test/dao/postgraphics/uast_test.cljc` (must be 0 errors, 0 warnings)
3. `git diff --stat && git status -s`

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: 2532706b-b8ef-4997-9c5d-cef9a96a4137

Report the exact resolution of R2-01..R2-04 and exact test/lint results.
