Created-GMT: 2026-12-10 07:18:00 GMT
Created-Local: 2026-12-10 14:18:00 +07
Coding-Agent: agy
Session-ID: pending
# Task: Implement `dao.postgraphics` v10 Phase 3 — Vector Path Styling, Batched Geometry & Depth-Preserving Stencil Clipping
Role: Frontend & Graphics Engineer
Implementers:
- Model: gemini-4-pro | Assigned: 2026-12-10 14:18:00 +07 | Status: active | Rationale: codex at 1% until ~15:05 +07; agy implements and glm-5.4 reviews cross-family

## Working Tree & Strict Boundaries
- Work ONLY in `/Users/sto/workspace/wt-postgraphics-v10-p3` (branch `feat/postgraphics-v10-phase3`, HEAD `45c383bb`).
- Do NOT modify `/Users/sto/workspace/datomworld` (`master`) or `/Users/sto/workspace/wt-postgraphics-v10-p2`.
- Do NOT commit — leave changes verified and `cljstyle`-clean in `/Users/sto/workspace/wt-postgraphics-v10-p3` for Lead System Architect review.
- Read first:
  - `/Users/sto/workspace/wt-postgraphics-v10-p3/docs/design/datom.world.md`
  - `/Users/sto/workspace/wt-postgraphics-v10-p3/docs/design/dao.postgraphics.v10.md` (§4 Phase 3 & §7 Verification Matrix)
  - Existing code in `src/cljc/dao/postgraphics/{path,lowering,binary,mock_wgpu,wgpu_renderer}.cljc`, `native/jolt-wgpu/src/{lib.rs,context.rs,replay.rs,ui.wgsl}`, and `src/cljs/dao/postgraphics/web/{wgsl,pipeline,gpu/draw}.cljs`.

## Requirements (`docs/design/dao.postgraphics.v10.md` §4 & §7)

### 1. §4.1 Stroke & Fill Grammar (`path.cljc`, `lowering.cljc`, `wgpu_renderer.cljc`)
- Support `:stroke-join` (`:bevel` / `:miter` / `:round`), `:stroke-cap` (`:butt` / `:square` / `:round`), `:miter-limit` (finite `>= 1.0`), `:stroke-dash` (finite non-negative sequence with at least one positive entry; odd-length doubled), `:stroke-dash-offset` (normalized via `(mod offset total-dash-len)` including negative offsets), and `:fill-rule` (`:nonzero` / `:evenodd`).
- Propagate `:fill-rule` through all `path.cljc` stages (`sweep`, boundary extraction, core validation, thin-feature recovery) while preserving `:nonzero` union for stroke overlaps.
- Dash splitter resets per subpath, handles closed-seam joins cleanly, and advances deterministically past `0.0` entries without infinite loops or degenerate zero-length caps.

### 2. §4.2 Indexed `:draw/mesh-2d` & Quantized 48B GPU Instancing (`lowering.cljc`, `wgpu_renderer.cljc`, `mock_wgpu.cljc`, `native/jolt-wgpu`, WebGPU if touched)
- **`:draw/mesh-2d`:**
  - Validate required `:vertices`, `:indices` (`0 <= i < count(vertices)`), optional `:color`, `:colors` (overrides `:color`), `:uvs`, sampler keys, `:resource/id`.
  - Empty vertices or empty indices = valid no-op (no GPU allocation / draw).
  - `Uint16` (`format = 0`) when `(<= (count vertices) 65535)`, `Uint32` (`format = 1`) otherwise.
  - Pad `Uint16` upload bytes with 2 trailing zero bytes when `(* 3 (count indices))` (or index count) makes byte length `2 mod 4` (`len % 4 == 0` required by `native/jolt-wgpu/src/lib.rs:282`), while passing the logical index count to `:draw-indexed`.
- **GPU Instancing (`:instances` on `:draw/image` and `:draw/mesh-2d`):**
  - Quantize `[r g b a]` (finite in `[0.0, 1.0]`, rejected outside) via round-half-up `u8 = floor(c * 255.0 + 0.5)` and pack little-endian into `u32 color_rgba8` (`unpack4x8unorm` in WGSL).
  - Exact 48B `InstanceHeader` (`count: vec4<u32>, reserved0: vec4<f32>, reserved1: vec4<f32>`) + 48B `Instance2D` (`pos_scale: vec4<f32>, uv_rect: vec4<f32>, rotation: f32, color_rgba8: u32, pad0: u32, pad1: u32`), bound via opcode `10` (`48 + 48 * count`).
  - Independent chunking: `max_per_chunk = floor((max_storage_buffer_binding_size - 48) / 48)`. Place each chunk `c` at its own `min_storage_buffer_offset_alignment`-aligned offset `off_c` with its own 48B `InstanceHeader` (`count.x = k_c`), bind via opcode `10` (`offset = off_c, count = k_c`), and issue instanced draw with `instance_count = k_c`.
  - Implement matching native Rust/WGPU + `ui.wgsl` support (`lib.rs`, `context.rs`, `replay.rs`, `ui.wgsl`), plus `mock_wgpu.cljc` validation/execution! Also check whether `web/gpu` or `web/wgsl.cljs` needs matching updates or explicit unsupported handling so tests stay green.

### 3. §4.3 Sequence-Planned Stencil Clipping (`lowering.cljc`, `wgpu_renderer.cljc`, `mock_wgpu.cljc`, `native/jolt-wgpu`)
- Support `:clip/push-oriented-rect` and `:clip/push-path`, balanced with `:clip/pop` (max depth `<= 255`; reject unbalanced or overflow cleanly).
- **Whole-sequence attachment planning:** If ANY pass in a depth-preserving chain (primary surface, secondary surfaces, or 4× MSAA targets) uses stencil clipping, allocate that chain's shared depth-stencil attachment as `Depth24PlusStencil8` (`format = 6`, `depth_attachment = 2`) from the **first** pass in the chain.
- **Balanced stencil-zero invariant:** First pass in any depth-preserving chain clears depth+stencil (`1.0`, `0`); every stencil-clipped pass balances pushes and pops, guaranteeing stencil is `0` at every pass exit.
- **Push / draw / pop protocol:**
  - Push (`d -> d+1`): `0x18` (`STENCIL_REF d`), bind kind `16` (`fs_stencil`, `depth_attachment = 2`, `stencil_mode = 2` IncrementClamp, **no** op `9`/`10`), draw **non-overlapping** interior triangulation (zero AA fringe); save `{:geom-key :model-m :scissor}` on clip stack.
  - Clipped draw at depth `d`: `0x18` (`STENCIL_REF d`), bind draw pipeline (`depth_attachment = 2`, `stencil_mode = 1` `Equal`/`Keep`).
  - Pop (`d -> d-1`): `0x18` (`STENCIL_REF d`), bind kind `16` (`stencil_mode = 3` DecrementClamp), replay saved push-time geometry, transform, and scissor.
- Pipeline cache key includes `[kind color-format surface-format depth-attachment depth-state sample-count blend-mode stencil-mode]`; 3D mesh depth state is enabled for both `depth_attachment == 1` and `depth_attachment == 2`.
- Verify `native/jolt-wgpu` (`context.rs`, `lib.rs`, `replay.rs`, `ui.wgsl`), `mock_wgpu.cljc`, and `wgpu_renderer.cljc` support all of `0x18`, `format = 6`, `depth_attachment = 2`, `stencil_mode` `1/2/3`, and kind `16` end-to-end (including actual Metal GPU readback of a `3D -> stencil-clipped 2D -> depth check` sequence!).

### 4. Also Fix Non-Blocking Carried MINOR from Phase 2 Architect Sign-Off (optional but clean if minimal)
- In `wgpu_renderer.cljc:441,507`, route in-flight targets in `:wgpu/destroy-persistent-target` / `detach-xr-surface` through `:drop-on-settle?` cleanly (or add a `:destroying-batch` failure test if straightforward) so Phase 3 ledger state is completely tight.

### 5. §7 Phase 3 Verification Matrix & Portability
Add thorough tests in:
- `test/dao/postgraphics/path_test.cljc` (joins, caps, miter limit, negative-offset dashes, zero-length dash entries, closed seams, nested/self-intersecting/thin `:fill-rule :evenodd`)
- `test/dao/postgraphics/lowering_test.cljc` (validation & lowering for new Phase 3 ops/fields)
- `test/dao/postgraphics/wgpu_renderer_test.cljc` (`:draw/mesh-2d` 6B→8B padded `Uint16`, `Uint16`/`Uint32` 65535/65536 boundary, empty mesh, `:instances` `0.5 -> 128` quantization, `capacity + 1` chunking with distinct final instance & nonzero aligned offset, `3D -> stencil-clipped 2D` sequence verifying numerical 3D depth after overlay, stencil-only draw without op `9`/`10`, nested mixed clips with transform changes)
- `native/jolt-wgpu/probes/headless_readback.rs` (Metal offscreen readbacks: Phase 3 `:draw/mesh-2d`, instanced drawing, `3D -> stencil-clipped 2D -> 3D depth test` numerical pixel verification, stencil `0` invariant).

Maintain strict tri-host `.cljc` portability (`no case on sets`, `:cljd` first in reader conditionals, `trace/edn-compare` on heterogeneous `sort-by`).

### Verification (Run inside `/Users/sto/workspace/wt-postgraphics-v10-p3` AFTER final edits & `cljstyle fix`)
1. `cljstyle fix` then `cljstyle check` on all changed Clojure/CLJS/Jolt files, and `git diff --check`.
2. `clj -M:kondo --lint` on all modified/created `.clj*` files (0 errors, 0 warnings).
3. Clojure: `clojure -M:test -r 'dao\.postgraphics\..*'` (0 failures, 0 errors).
4. CLJS: `bb deps:npm && bb test:changed:cljs` (0 failures, 0 errors).
5. Rust & Metal: `cd native/jolt-wgpu && cargo test --offline && cargo test --offline --features layout-2` and `cargo test --offline --features layout-2,test-readback,test-panic` (plus `bb probe:jolt-wgpu`).
6. Jolt: run `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt` and `jolt -Srepro -M:jolt:jolt-test -e ...` on `dao.postgraphics.{binary,path,lowering,terminal,terminal-async-accounting,wgpu-renderer}-test` with `JOLT_WGPU_LIBRARY` set! Remove any untracked `.jolt/cpcache/*` generated by Jolt before reporting.

Do NOT commit. Report all modified/created files and exact verification results.