Created-GMT: 2026-12-28 18:57:29 GMT
Created-Local: 2026-12-29 01:57:29 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Adversarial Code & Security Review of wgsl-0 (dao.postgraphics.uast Hardening)

Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: gpt-6.3-astra | Assigned: 2026-12-29 01:57:29 +07 | Status: active | Rationale: Independent GPT-family adversarial review of Qwen-authored wgsl-0 implementation (+ 1-word Gemini orchestrator fix at uast.cljc:1507)

Perform a read-only adversarial code and security review of the uncommitted `wgsl-0` diff in `/Users/sto/workspace/datomworld-wgsl-0` (branch `feat/wgsl-0-uast-hardening` against `master@3ab8f67fe`) against `docs/design/yang.postgraphics.wgsl.md` (§5.1, §5.2, §6.1, §6.5, §10 `wgsl-0`).

Read first:
- `docs/design/yang.postgraphics.wgsl.md` (§5.1, §5.2, §6.1, §6.5, §10 `wgsl-0`)
- `git diff` covering `src/cljc/dao/postgraphics/uast.cljc` and `test/dao/postgraphics/uast_test.cljc`
- `src/cljc/dao/postgraphics/uast.cljc` (as needed around changed functions)

Verified locally by the orchestrator (no need to re-run unless checking a specific security counterexample):
- `clj -M:test -n dao.postgraphics.uast-test -n yang.postgraphics.wgpu-test -n dao.engine-test -n yang.postgraphics.catalog-test`: **83 tests, 1909 assertions, 0 failures, 0 errors**.
- `clj -M:kondo --lint src/cljc/dao/postgraphics/uast.cljc test/dao/postgraphics/uast_test.cljc`: **0 errors, 0 warnings**.
- `git status -s`: ONLY `src/cljc/dao/postgraphics/uast.cljc` and `test/dao/postgraphics/uast_test.cljc` modified (frozen baselines `wgpu_test.cljc`, `engine_test.cljc`, `catalog_test.cljc` untouched).

Audit with a skeptical eye:
1. **Static-proof soundness (§5.1 items 1–6):** Are ALL six proof bugs genuinely closed without subtle bypasses (fold `count <= field.length`, `:fold/acc` uniformity propagation including iterative fixpoint or sound non-uniformity when body depends on varying inputs, aggregate cumulative work across sibling folds/multiple outputs/inlined `:invoke`, zero-count fold range = `:init`, wrap-sound modular integer interval transfer + `:clamp` disjoint interval + inverted-interval rejection in `within?`, unified fold-count proof between admission and work budgeting)? Try to construct counterexamples!
2. **Ingress hardening & portability (§5.1 items 7–10):** Closed descriptor keys, trusted policy limits (can a caller raise limits above hard ceilings?), bounded validation traversal (early abort on depth/node overflow), and CLJ/CLJS/CLJD/Jolt portability (check reader conditionals, `double`, `long`, bit-ops, `mod`/`rem`/`quot`, `Math/*` across all four runtimes!).
3. **Operator-by-type CPU parity (§6.5):** `:round` ties-to-even (incl. negative half-integers and `-0.0`), float+int `:mod` and zero-divisor refusal, integer `:div` truncation-toward-zero and `INT_MIN / -1`, vector comparisons `[:vec :bool n]` and `:bool` outputs in `check-output`, 32-bit modular i32/u32 wrap, float→int cast clamping, `:pow` negative base refusal.
4. **`specialization-key` & two-stage derivation provenance (§5.2, §6.1):** Backwards compatibility, canonical lowercase-hex `:digest`, distinct digests for `:output-transfer`/`:alpha-mode`/`:binding-realization`/`:workgroup-size`, derivation record constructors & validators.
5. **Malleability & layer boundaries:** No upward dependencies from `dao.postgraphics.uast` onto `yang.*`, clean `defn-` hygiene, no hidden mutable state.

Do not edit any files. Cite exact `file:line` repository evidence for every finding. Produce the complete deliverable without waiting for a human.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <leave as pending or omit if unknown; orchestrator records captured thread_id>

Report actionable findings as:
`P0-P3 | file:line | evidence | concrete fix`
State "No actionable findings" when appropriate. Explicitly state whether `wgsl-0` is ready for Architect sign-off and merge to `master` (pending cross-runtime CLJS/CLJD/Jolt verification if needed).
