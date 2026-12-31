# Independent Adversarial Code Review — `wgsl-8` (`yang.postgraphics.yin-to-uast`)

You are acting as an **independent senior compilers, graphics & security reviewer** (OpenAI/Codex family) auditing the final slice **`wgsl-8`** authored by a Gemini engineer in worktree `/Users/sto/workspace/datomworld-wgsl-8` (branch `feat/wgsl-8-yin-to-uast`, base `master@ae95e4e39`).

**Mode:** Read-only review mode. Do NOT modify any tracked repository files.

## Authoritative Specification & Files
1. `/Users/sto/workspace/datomworld-wgsl-8/docs/design/yang.postgraphics.wgsl.md` — §5.2 (Unitarity & Two-Stage Provenance), §7.4 (Polyglot Authoring), §9 (Negative Contract), §10 (`wgsl-8`).
2. Created files (2 files only):
   - `/Users/sto/workspace/datomworld-wgsl-8/src/cljc/yang/postgraphics/yin_to_uast.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-8/test/yang/postgraphics/yin_to_uast_test.cljc`
3. Author findings report:
   - `/Users/sto/workspace/datomworld-wgsl-8/collab/dao-postgraphics/1798661000000-graphics-engineer-wgsl-8-yin-to-uast.gemini-4-neon-high.findings.md`

## Adversarial Review Checklist
1. **Polyglot Equivalence (`yang.clojure` + `yang.python.antlr.*`):**
   - Verify that equivalent `:hash/heat-ramp` (and conditional/velvet) shaders authored in Clojure (`yang.clojure/compile`) and Python (`yang.python.antlr.*`) genuinely compile through BOTH frontends, produce DISTINCT `:source-ast` addresses and `:frontend` tags, and lower to **IDENTICAL** normalized `dao.postgraphics.uast` graphs, **IDENTICAL** `specialization-key` digests, and **BYTE-IDENTICAL** WGSL (and validate the emitted WGSL against Naga 31.0.1 / Chrome WebGPU if available!).
   - Probe subtle semantic differences between Clojure & Python AST lowering (e.g., variable shadowing in `let`/assignments, unary `-`, `/` vs `//`, operator precedence, `if`/`elif`/`else`, helper calls, numeric literal coercions, dead-code/unused bindings).
2. **Static Refusals with Exact Node-Path Diagnostics:**
   - Probe closures (`fn` / `lambda`), direct & mutual recursion, unbounded loops (`while`, `loop`/`recur`, unbounded `for`), host effects (`print`, `set!`, `dao.stream/put!`, unknown calls), heap allocation (dicts/maps/lists/sets/arbitrary vectors), sorted maps, nonfinite numbers, and deeply nested/oversized ASTs (confirming bounded walk BEFORE `world/address` so no uncaught exceptions or unbounded recursion can occur!).
3. **Unitarity, Two-Stage Provenance & Replay After Cache Eviction (§5.2):**
   - Verify Stage-1 `source-admission-record` passes `uast/derivation-record?` and chains cleanly into Stage-2 `wgpu-uast/compile-wgsl` `target-lowering-record` via `:parent`.
   - Verify `store-provenance`, `retrieve-source-ast`, and `replay-from-derivation` genuinely retrieve the original Yin Universal AST from ONLY the Stage-2 target derivation after cache eviction, verify content-address integrity (refusing tampered store entries!), and replay to the exact same normalized graph, `specialization-key`, and byte-identical WGSL!
4. **Negative Contract, Layer Boundaries & 4-Runtime Portability:**
   - Confirm ZERO `dao.nao.wgpu.*` imports and ZERO raw WGSL strings in `yin_to_uast.cljc`.
   - Confirm ZERO unauthorized files touched and clean 4-runtime behavior.

## Required Verdict Format
List every defect by severity (`P0` / `P1` / `P2` / `P3`) with exact file/line references and concrete reproduction/fix. End with `VERDICT: APPROVED` or `VERDICT: CHANGES REQUESTED`.
