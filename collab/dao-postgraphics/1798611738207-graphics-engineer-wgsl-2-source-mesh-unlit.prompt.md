Created-GMT: 2026-12-30 06:22:18 GMT
Created-Local: 2026-12-30 13:22:18 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: Implement wgsl-2 — Migrate shaders/source.cljc & shaders/mesh_unlit.cljc onto yang.wgsl

Role: DaoGUI and Postgraphics Frontend Engineer

Implementers:
- Model: gemini-4-neon-high | Assigned: 2026-12-30 13:22:18 +07 | Status: active | Rationale: Pilot migration of production WGSL shaders onto yang.wgsl; independent GLM / Codex reviewer will perform cross-family review

Implement slice **`wgsl-2`** in `/Users/sto/workspace/datomworld-wgsl-2` (branch `feat/wgsl-2-source-mesh-unlit` from `master@409644603`).

Read first:
- `docs/design/yang.postgraphics.wgsl.md` (§4.1–4.3, §9, §10 `wgsl-2`)
- `src/cljc/yang/wgsl.cljc`
- `src/cljc/yang/postgraphics/wgpu/shaders/source.cljc`
- `src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc`
- `test/yang/postgraphics/wgpu/srgb_transfer_test.clj`

Authorized files (edit/create ONLY these files):
- `src/cljc/yang/postgraphics/wgpu/shaders/source.cljc`
- `src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc`
- `test/yang/postgraphics/wgpu/mesh_unlit_wgsl_test.cljc` (new portable `.cljc` test covering all 9 `{:target :image}` combinations, `source/content-hash` delegation, reachable helper pruning, and zero raw `(str ...)` WGSL templates)
- `test/yang/postgraphics/wgpu/srgb_transfer_test.clj` (ONLY if a formatting regex strictly requires a whitespace adjustment per §4.3 — prefer keeping it 100% unchanged! NEVER weaken any coefficient, recurrence, exhaustive binary32, or no-`pow` assertion!)

Do NOT edit any other files, and do NOT commit or push.

Acceptance criteria (every item is required for `wgsl-2`):
1. **`source.cljc` migration (zero raw `(str ...)` WGSL templates):**
   - Delegate `source/content-hash` directly to `yang.wgsl/content-hash` (removing duplicate SHA-256 code and `dao.host.{bytes,hash,text}` imports from `source.cljc` if no longer needed).
   - Express `chebyshev-fn`, `srgb-library` (`:srgb_encode_hi`, `:srgb_decode_hi`, `:srgb_encode`, `:srgb_decode`, `:linear_rgb`), `output-transfer-edn`, `mesh-bindings-edn`, and `mesh-image-edn` as pure `yang.wgsl` EDN (using plain vector construction, NO syntax-quote).
   - Preserve ALL existing public string exports (`srgb-functions`, `output-transfer`, `srgb-input`, `mesh-bindings`, `mesh-image`) by emitting them via `yang.wgsl/emit` so all unmigrated shader suites (`mesh`, `draw2d`, `post`, `cascades`, `media`) continue working unchanged!
   - Confirm ZERO raw `(str ...)` WGSL templates remain in `source.cljc`.
2. **`mesh_unlit.cljc` migration (zero raw `(str ...)` WGSL templates):**
   - Express `mesh-unlit` via `mesh-unlit-module` (`yang.wgsl` EDN) + `(yang.wgsl/emit ... {:library source/srgb-library})`.
   - Preserve the exact existing public function signatures and return shapes of `mesh_unlit.cljc` across all 9 `{:target :image}` combinations (`{:linear :srgb-target :srgb-unorm}` × `{:linear :srgb-unorm :depth}`).
   - Verify unreachable sRGB helpers are omitted when `:target :linear` and `:image :linear` (or `:depth`) are selected, and spliced once in topological order when needed.
   - Confirm ZERO raw `(str ...)` WGSL templates remain in `mesh_unlit.cljc`.
3. **Tests & verification (FOREGROUND ONLY!):**
   - Write `test/yang/postgraphics/wgpu/mesh_unlit_wgsl_test.cljc` testing all 9 `{:target :image}` combinations, binding/entry-point metadata, reachable helper pruning, `source/content-hash` delegation, and deterministic cross-runtime SHA-256 digests.
   - Run focused CLJ tests covering `srgb_transfer_test`, `mesh_unlit_wgsl_test`, and existing WGPU shader/scene/draw2d tests (check `test/yang/postgraphics/` for all affected namespaces, e.g. `yang.postgraphics.wgpu.srgb-transfer-test`, `yang.postgraphics.wgpu.mesh-unlit-wgsl-test`, `yang.postgraphics.wgpu-test`, `yang.postgraphics.wgpu.scene-test`, `yang.postgraphics.wgpu.draw2d-test`, `dao.postgraphics.p1-shaders-test` — run the ones that exist!).
   - Run `clj -M:kondo --lint src/cljc/yang/postgraphics/wgpu/shaders/source.cljc src/cljc/yang/postgraphics/wgpu/shaders/mesh_unlit.cljc test/yang/postgraphics/wgpu/mesh_unlit_wgsl_test.cljc` (must be 0 errors, 0 warnings!).
   - Check `git diff --stat && git status -s`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: <leave pending if unknown; orchestrator captures conversation_id>

Report changed files, whether `srgb_transfer_test.clj` passed unchanged, exact test/lint commands and assertion counts, and confirm readiness for independent review and 4-runtime + Naga verification.
