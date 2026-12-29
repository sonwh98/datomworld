Created-GMT: 2026-12-28 18:24:42 GMT
Created-Local: 2026-12-29 01:24:42 +07
Coding-Agent: qwen
Session-ID: 89f6444b-a070-4d50-af50-181a452ab66c

# Task: Implement wgsl-0 — dao.postgraphics.uast Admission Hardening, Parity & Provenance

Role: Yang Compiler and Universal AST Engineer

Implementers:
- Model: qwen4-max | Assigned: 2026-12-29 01:24:42 +07 | Status: active | Rationale: Complex multi-file compiler/AST hardening slice per routing-status.md; cross-family review will be performed by GPT/Gemini

Implement slice **`wgsl-0`** in `/Users/sto/workspace/datomworld-wgsl-0` (branch `feat/wgsl-0-uast-hardening`).

Read first:
- `docs/design/yang.postgraphics.wgsl.md` (§5.1, §5.2, §6.1, §6.5, §10 `wgsl-0`)
- `src/cljc/dao/postgraphics/uast.cljc`
- `test/dao/postgraphics/uast_test.cljc`
- `test/yang/postgraphics/wgpu_test.cljc` (read-only frozen baseline)

Authorized files (edit ONLY these two files):
- `src/cljc/dao/postgraphics/uast.cljc`
- `test/dao/postgraphics/uast_test.cljc`

If a required dependency demands expansion outside these two files, STOP and report why without editing other files. Do NOT edit `wgpu_test.cljc`, `engine_test.cljc`, or `catalog_test.cljc` — they are frozen baseline regressions in `wgsl-0`. Do NOT commit or push.

Acceptance criteria (every item is required for `wgsl-0`):
1. **Six static-proof soundness fixes (§5.1 items 1–6):**
   - Fold field bounds: statically prove `count <= field.length` (reject folding 2 iterations over a length-1 field).
   - Fold accumulator uniformity: propagate actual uniformity of `:init` and `:body` for `:fold/acc` (fixing unconditional `true` at `uast.cljc:724`), rejecting divergent derivatives inside fold-dependent branches.
   - Aggregate work budget: sum cumulative work across sibling folds, multiple outputs, and inlined `:invoke` expansions against `:max-work` (4096), rejecting e.g. two independent `64 x 64` folds (8192 > 4096).
   - Zero-count fold range: when `:count` is proved `0`, propagate `:init`'s interval range rather than `:body`'s range (fixing `uast.cljc:783`).
   - Wrap-sound interval proofs & inverted-interval refusal: fix `:clamp` (`uast.cljc:516–518`) so disjoint clamp `clamp([-10,-10], 5, 10)` infers sound `[5, 5]` rather than inverted `[5, -10]`; explicitly reject inverted intervals in `within?`; for modular 32-bit integer arithmetic (`:add`/`:sub`/`:mul`/`:neg`/`:mod`), use wrap-aware interval transfer OR conservatively drop the range proof (returning unknown) whenever the mathematical interval leaves `[i32-min, i32-max]` / `[0, u32-max]` so dependent `:read` index / `:fold` bounds are refused (covering counterexample `1u - min(x + 1u, 1u)` where `x = 4294967295u`).
   - Unified fold-count proof representation: compute fold admission (`uast.cljc:741–755`) and work budgeting (`count-value`, `uast.cljc:984–991`) from the exact same verified count representation so non-literal proved singleton counts either receive consistent work accounting or are conservatively refused.
2. **Four ingress-hardening & portability fixes (§5.1 items 7–10):**
   - Closed descriptor key sets: reject unknown keys inside `:constants`, `:fields`, and `:textures` descriptors (`uast.cljc:166–191`).
   - Trusted policy ownership: limits and target stage are governed by local policy (defaulting to canonical limits and verifying consistency with the definition/role; do not allow untrusted callers to raise hard ceilings above policy bounds).
   - Bounded validation work: abort traversal immediately upon depth/complexity overflow (`uast.cljc:891–926`) and return structured refusals for malformed/oversized inputs.
   - Four-runtime portability: add explicit `:jolt` reader conditional support wherever CLJ/CLJS/CLJD are enumerated (e.g. `mceil` at `uast.cljc:1236–1240`).
3. **Operator-by-type CPU parity conformance (§6.5):**
   - `:round`: update CPU evaluator from `round-half-up` to IEEE 754 **ties-to-even** (`0.5 -> 0.0`, `1.5 -> 2.0`, `2.5 -> 2.0`, `-0.5 -> 0.0`, `-1.5 -> -2.0`).
   - `:mod` & integer `:div`: pin integer `:div` on CPU to truncation-toward-zero matching WGSL (`7/2 -> 3`, `-7/2 -> -3`); refuse provable zero divisors and signed `INT_MIN / -1` statically (and guard/refuse cleanly at runtime); keep float/int `:mod` consistent (floor-mod) and document negative-divisor unproved range.
   - Vector comparisons (`:less`, `:greater`, `:equal`, `:less-equal`, `:greater-equal`): extend `vector-type?` (`uast.cljc:78–83`) and `primitive-type` to type vector comparisons as `[:vec :bool n]`; require scalar `:bool` for `:if` test; allow `:bool` and `[:vec :bool n]` outputs in `check-output` (no `:nonfinite-output` refusal on booleans).
   - Integer `:add`/`:sub`/`:mul`/`:neg`: apply explicit 32-bit modular wrap (`i32` signed 32-bit wrap / `u32` unsigned 32-bit wrap) in CPU evaluator matching WGSL.
   - `:i32` / `:u32` float casts: clamp float operands identically to representable target integer bounds (`[-2147483648, 2147483647]` for `:i32`, `[0, 4294967295]` for `:u32`) before truncation.
   - `:pow`: refuse unproven negative base at admission (or guard domain cleanly per §6.5).
4. **Canonical `specialization-key` & two-stage derivation provenance schemas (§5.2, §6.1):**
   - Extend `specialization-key` to fold `:output-transfer`, `:alpha-mode`, `:binding-realization`, and `:workgroup-size` (when present) plus typed `:attribute-signature` while remaining backwards-compatible with existing callers/tests; confirm lowercase-hex `:digest`.
   - Add pure helper constructors/validators for the two-stage derivation record schemas (`:source-admission` and `:target-lowering`, omitting `:wgsl-hash` for `:backend :software`) in `dao.postgraphics.uast` without adding any upward dependencies.
5. **Comprehensive falsifiable tests & frozen baseline verification (§10 `wgsl-0`):**
   - Add negative regression tests in `test/dao/postgraphics/uast_test.cljc` for EVERY `B2` and `R2-B1` counterexample (over-length fold, divergent derivative via fold acc, `2 x 64x64` aggregate work overflow, zero-count fold OOB init, modular overflow index `1u - min(x + 1u, 1u)`, disjoint clamp `[-10,-10]` to `[5,10]` inferring `[5,5]`, non-literal singleton fold count, unknown descriptor keys, oversized AST).
   - Add a table-driven operator × edge-case parity test suite (`:round` ties, `7/2`, `-7/2`, `INT_MIN/-1`, `:mod`, vector-bool comparisons & bool outputs, i32/u32 wrap, `:i32`/`:u32` cast clamping, `:pow` negative base).
   - Add tests verifying distinct `:output-transfer` / `:binding-realization` / manifest / attribute-signature produce distinct lowercase-hex `specialization-key` digests while runtime param changes preserve the key, plus two-stage derivation record round-trips.
   - Run FOREGROUND ONLY (no backgrounding!) focused tests and lint:
     - `clj -M:test -n dao.postgraphics.uast-test`
     - `clj -M:test -n yang.postgraphics.wgpu-test`
     - `clj -M:test -n dao.engine-test`
     - `clj -M:test -n yang.postgraphics.catalog-test`
     - `clj-kondo --lint src/cljc/dao/postgraphics/uast.cljc test/dao/postgraphics/uast_test.cljc` (if `clj-kondo` is available)
   - Inspect `git diff --stat` and `git status -s` before finishing.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: qwen
Session-ID: 89f6444b-a070-4d50-af50-181a452ab66c

Report changed files, exact test/check commands and assertion counts, any unresolved concerns, and any incomplete work. Do not claim edits or tests that did not occur.
