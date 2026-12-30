# Independent Adversarial Code Review — `wgsl-2` (`source.cljc` + `mesh_unlit.cljc`)

You are acting as an **independent senior graphics & compilers reviewer** (GLM family) auditing an implementation authored by a Gemini engineer in worktree `/Users/sto/workspace/datomworld-wgsl-2` (branch `feat/wgsl-2-source-mesh-unlit`, base `master@409644603`).

**Mode:** Read-only plan/review mode. Do NOT modify any tracked repository files. Write your full review findings to the output path below (or if plan mode blocks file writes, output the complete structured markdown report to stdout and the orchestrator will save it).

## Authoritative Specification & Context
Read these files carefully before judging:
1. `/Users/sto/workspace/datomworld-wgsl-2/docs/design/yang.postgraphics.wgsl.md` — specifically **§4 (Migrating existing WGSL modules)**, **§3 (`yang.wgsl` compiler / library pruning)**, and **§10 (`wgsl-2` slice scope & acceptance criteria)**.
2. `/Users/sto/workspace/datomworld-wgsl-2/src/cljc/yang/wgsl.cljc` — the compiler from `wgsl-1`.
3. Modified/created files in this slice:
   - `/Users/sto/workspace/datomworld-wgsl-2/src/cljc/yang/postgraphics/wgpu/shaders/source.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-2/src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-2/test/yang/postgraphics/wgpu/mesh_unlit_wgsl_test.cljc`
   - `/Users/sto/workspace/datomworld-wgsl-2/test/fixtures/postgraphics/p1/hashes.edn` and the 6 updated `.wgsl` snapshots in `test/fixtures/postgraphics/p1/`
4. Unchanged regression oracle (MUST remain untouched):
   - `/Users/sto/workspace/datomworld-wgsl-2/test/yang/postgraphics/wgpu/srgb_transfer_test.clj`
5. Author's findings report:
   - `/Users/sto/workspace/datomworld-wgsl-2/collab/dao-postgraphics/1798611738207-graphics-engineer-wgsl-2-source-mesh-unlit.gemini-4-neon-high.findings.md`

## Review Checklist (Adversarial)
Inspect `git diff master...HEAD` / `git diff` and every modified file for:

1. **Zero raw WGSL string templates in migrated files:**
   - Are `source.cljc` and `mesh_unlit.cljc` 100% free of hand-assembled `(str ...)` WGSL templates?
   - Does `source.cljc` delegate `content-hash` to `yang.wgsl/content-hash` with zero remaining custom SHA-256 / `java.security.MessageDigest` / `#?(:clj ... :cljs ...)` duplication?
2. **Chebyshev sRGB numerical & WGSL fidelity:**
   - Does `chebyshev-fn` emit the exact binary32 Chebyshev coefficients from `yang.postgraphics.srgb-table` without precision loss, truncation, or re-rounding?
   - Does `srgb-library` + `output-transfer-edn` + `mesh-bindings-edn` + `mesh-image-edn` preserve exact WGSL semantics (types, bindings, `@group`/`@binding` numbers, `@location` indices, struct field order, `clamp`/`select` expressions, zero `pow(`)?
   - Are backwards-compatible string exports (`srgb-functions`, `output-transfer`, `srgb-input`, `mesh-bindings`, `mesh-image`) still intact for unmigrated shaders (`mesh.cljc`, `ui.cljc`, `cascades.cljc`, `post.cljc`)?
3. **`mesh_unlit.cljc` migration & dead-helper pruning:**
   - Does `mesh-unlit-module` construct a pure EDN module map and emit via `yang.wgsl/emit` with `{:library source/srgb-library}`?
   - Does library dead-helper pruning actually eliminate unused sRGB helpers (e.g., `srgb_encode` / `srgb_encode_hi` pruned when `:output` is `:attachment` or `:linear`; `srgb_decode` / `srgb_decode_hi` pruned when `:image` is `:none` or `:linear`)?
   - Are all 9 `{:target :image}` combinations (`{:manual :attachment :linear} x {:srgb :linear :none}`), plus `:target :depth` (including depth-only vertex/fragment or vertex-only structure — check against the pre-`wgsl-2` `mesh_unlit.cljc`!), semantically identical to the pre-migration WGSL?
   - **CRITICAL CHECK:** Check `mesh-unlit.wgsl` and `mesh-unlit-depth.wgsl` diffs in `test/fixtures/postgraphics/p1/` carefully! Verify that every single binding, struct, entry point (`vs`, `fs`), return type, and computation is valid WGSL and semantically equivalent to before.
4. **Cross-runtime portability (CLJ / CLJS / CLJD / Jolt):**
   - Check `source.cljc`, `mesh_unlit.cljc`, and `mesh_unlit_wgsl_test.cljc` for any host-specific leaks, reader conditional ordering bugs (`:jolt` / `:cljd` before `:clj`), or non-portable constructs.
   - Check that `mesh_unlit_wgsl_test.cljc` hard-coded SHA-256 digests actually guard cross-runtime byte-for-byte identity.
5. **Scope discipline & P1 fixture diff:**
   - Did the slice stay strictly within `wgsl-2` (no premature edits to `mesh.cljc`, `ui.cljc`, `post.cljc`, `cascades.cljc`, `wgpu.cljc`, `yang.wgsl.cljc`, or `srgb_transfer_test.clj`)?
   - Are the `test/fixtures/postgraphics/p1/` diffs purely expected formatting/parenthesization/dead-helper pruning deltas from `yang.wgsl/emit`, with zero semantic regressions? (Note: `.flutter-plugins-dependencies` is an incidental untracked/dirty artifact from running `cljd_agg.clj` and will not be staged.)

## Verification Already Run by Orchestrator
- CLJ: `dao.postgraphics.p1-shaders-test`, `yang.postgraphics.wgpu.mesh-unlit-wgsl-test`, `yang.postgraphics.wgpu.srgb-transfer-test` (including `:slow` exhaustive binary32 check), `yang.postgraphics.wgpu-test` — 20 tests / 401 assertions, 0F/0E.
- CLJS (Node): `yang.postgraphics.wgpu.mesh-unlit-wgsl-test` — 4 tests / 232 assertions, 0F/0E.
- CLJD (Dart): `yang.postgraphics.wgpu.mesh-unlit-wgsl-test` — 4/4 passed.
- Jolt (Chez Scheme): `yang.postgraphics.wgpu.mesh-unlit-wgsl-test` — 5 tests / 240 assertions, 0F/0E.
- `clj-kondo`: 0 errors, 0 warnings.

## Required Verdict Format
End your review with one of:
- `VERDICT: APPROVED` (if zero P0/P1/P2 defects; P3 nits optional)
- `VERDICT: CHANGES REQUESTED` (list every P0/P1/P2 defect with file, line, exact failure mode, and concrete fix)

Be thorough, skeptical, and cite exact file paths and line numbers for every finding.
