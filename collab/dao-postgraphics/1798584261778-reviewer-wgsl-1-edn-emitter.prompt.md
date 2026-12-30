Created-GMT: 2026-12-29 22:44:21 GMT
Created-Local: 2026-12-30 05:44:21 +07
Coding-Agent: codex
Session-ID: pending (provider-generated)

# Task: Adversarial Code & Security Review of wgsl-1 (src/cljc/yang/wgsl.cljc)

Role: Adversarial Code Reviewer and Security Auditor

Implementers:
- Model: gpt-6.3-astra | Assigned: 2026-12-30 05:44:21 +07 | Status: active | Rationale: Independent GPT-family adversarial review of Gemini-authored wgsl-1 (src/cljc/yang/wgsl.cljc, src/dev/subsystems.edn, test/yang/wgsl_test.cljc)

Perform a read-only adversarial code and security review of slice **`wgsl-1`** in `/Users/sto/workspace/datomworld-wgsl-1` (branch `feat/wgsl-1-edn-emitter` against `master@f251224f8`) against `docs/design/yang.postgraphics.wgsl.md` (§1.3, §1.4, §2.1–2.5, §3, §4, §9, §10 `wgsl-1`).

Read first:
- `docs/design/yang.postgraphics.wgsl.md` (§1.3, §1.4, §2.1–2.5, §3, §4, §9, §10 `wgsl-1`)
- `src/dev/subsystems.edn` (`git diff src/dev/subsystems.edn`)
- `src/cljc/yang/wgsl.cljc`
- `test/yang/wgsl_test.cljc`

Verified independently by the orchestrator across ALL FOUR RUNTIMES:
- **CLJ (JVM):** `clj -M:test -n yang.wgsl-test` → **11 tests, 871 assertions, 0 failures, 0 errors**.
- **CLJS (Node):** `shadow-cljs compile test --config-merge '{:ns-regexp "^yang\\.wgsl-test$"}'` → **10 tests, 859 assertions, 0 failures, 0 errors, 0 warnings**.
- **CLJD (Dart):** `bb src/dev/cljd_agg.clj --only yang.wgsl-test` → **10/10 All tests passed**.
- **Jolt (Chez Scheme):** `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj yang.wgsl-test` → **10 tests, 859 assertions, 859 pass, 0 failures, 0 errors**.
- **Lint:** `clj -M:kondo --lint src/cljc/yang/wgsl.cljc test/yang/wgsl_test.cljc` → **0 errors, 0 warnings**.
- **Deps:** `clj ./bin/analyze-deps.clj` → exit 0, zero cycles.
- *(Note: standalone `naga` CLI is not on PATH on this laptop; Naga/Chrome WebGPU compilation validation of representative emitted WGSL modules is noted as an environment-dependent check.)*

Audit with a skeptical eye:
1. **WGSL syntax & legality of emitted code:** Does every v1 grammar construct emit valid W3C WGSL (Naga & Tint/WebGPU compliant)? Check `const`, `struct`, `var<uniform>`/`var<storage, read>`/`var<storage, read_write>`, `fn` signatures & attributed returns, `for`/`while`/`switch`/`if`/`let`/`var`/`var-decl`, compound assignments (`+=`, `-=`, `*=`, `/=`), `++`/`--`, `bit-and`/`bit-or`/`bit-xor`/`bit-not`/`shl`/`shr`, unary `-`/`!`/`&`, strict WGSL operator precedence (non-mixing bitwise/shift/comparison/logical), tree-preserving float parens (`a + (b + c)` / `a * (b * c)` vs left-nested Clenshaw lines), `INT_MIN` (`i32(-2147483648)`), and `f32` / AbstractFloat formatting (`-0.0`, `1e-6`, `0.0031308`, `12.92`, `1.0`).
2. **Closed grammar & security/injection resistance:** Can ANY malformed input cause uncaught host exceptions instead of structured `{:status :error ...}` refusals? Can raw WGSL/comment/newline injection sneak through identifiers, `:f32-lit`, struct field names, texture formats/access modes, or `:workgroup-size`? Are `[:wgsl/raw ...]` and all deferred v2+ constructs (atomics, workgroup memory/barriers, `bitcast`, `@align`/`@size`/`@interpolate`/`@invariant`, `@builtin(frag_depth)`) refused?
3. **Context-sensitive Hiccup flattening & `:library` pruning:** Does flattening stay strictly limited to module decl lists and statement blocks (never flattening expression/arg/param/struct-field lists)? Does `:library` splicing handle shadowing, transitive struct/type references, deterministic topological tie-breaking independent of map order, and cycle detection (`:yang.wgsl/cyclic-library`)?
4. **Structural validation:** Duplicate top-level names, duplicate `[group binding]`, duplicate `@location(N)` across entry-point params+structs, runtime-sized `[:array T]` placement, `:bool` / `[:vec :bool n]` rejection in host-shareable buffers and `@location` interfaces.
5. **Cross-runtime determinism & malleability:** Check byte-identical formatting & `content-hash` across CLJ/CLJS/CLJD/Jolt, strict leaf dependencies (`clojure.string` + `dao.host.{bytes,hash,text}` only), no hidden mutable state, clean `defn-` hygiene.

Do not edit any files. Cite exact `file:line` evidence for every finding. Produce the complete deliverable without waiting for a human.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: <leave as pending or omit if unknown; orchestrator captures thread_id>

Report actionable findings as:
`P0-P3 | file:line | evidence | concrete fix`
State "No actionable findings" when appropriate, and explicitly state whether `wgsl-1` is **APPROVED** (ready for commit/merge to `master`, noting Naga/WebGPU validation status) or **BLOCKED**.
