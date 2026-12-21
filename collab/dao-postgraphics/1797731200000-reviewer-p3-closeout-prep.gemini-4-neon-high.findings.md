Completed-GMT: 2026-12-21 18:35:00 GMT
Completed-Local: 2026-12-22 01:35:00 +0700
Coding-Agent: agy
Model: Gemini 4 Neon (High)

# Cross-family review — `feat/p3-closeout-prep` (`197771aa0`)

**Verdict: CHANGES-REQUIRED** — **0 P0**, **2 P1**, **3 P2**, **4 P3**.

Gating integrity is intact (strictly additive PREP-only round; zero baseline files touched), the local `wgpu` checkout verification is high-quality and independently confirmed, and the WGSL `pow`-site ledger is exact. However, two P1 defects in `tools/u7-retirement-manifest.json` (and the findings manifest table) block U7 readiness: (1) six surviving files — including the P3 batch-ABI test `native/jolt-wgpu/probes/batch_abi_capability_matrix.rs:1693` and core Layer-1/CPU-oracle/SDL3 modules — directly depend on manifest `delete` targets (`mesh.wgsl`, `validation.cljc`, `binary.cljc`) while omitted from `rewrite`; and (2) `test/dao/postgraphics/{math,packing}_test.cljc` are marked `test-delete` even though `src/cljc/dao/postgraphics/{math,packing}.cljc` survive and the cited Yang tests do not exercise the `dao.postgraphics` implementations.

---

## Independent verification executed

- **Git / gating**: inspected `git diff --name-status origin/master...origin/feat/p3-closeout-prep` and `git show --stat 197771aa0` (parent `56a7bbc49`, 3 collab-doc commits behind `origin/master` `ad37048fc`).
- **Manifest & references**: programmatically verified all 66 entries in `tools/u7-retirement-manifest.json` against `56a7bbc49`, `origin/master`, `2da7f24a0` (historical 21 tests), the markdown table in `1797730000000-engineer-closeout-prep.gpt-6.2-sol.findings.md`, all 16 cited collab/design files + line anchors, all 16 cited replacement tests, and repo-wide `git grep` of callers of every deleted namespace and legacy WGSL/ABI symbol.
- **LOC-audit script**: executed `tools/u7-retirement-audit.py` in an isolated read-only temp harness against `56a7bbc49` and `origin/master` (`--dry-run`, no args, bad ref), and built a synthetic git repo in `/tmp` to exercise `--audit BEFORE AFTER` (including unterminated EOF lines, late-offset NUL bytes past 8 KiB, `test-migrate` deletion, and reversed commit arguments).
- **wgpu checkout**: independently verified commits, tags, diffs, and source in `/tmp/wgpu-check` (`v31.0.1` + `v29.0.0`–`v29.0.4`, `v30.0.0`–`v30.0.2`, `v31.0.0`–`v31.0.1`).
- **Pow ledger**: ran repo-wide `git grep` for `pow(` across `src/cljs/dao/postgraphics/`, `src/cljc/dao/postgraphics/`, `src/cljc/yang/postgraphics/`, `native/jolt-wgpu/`, `src/shaders/`, `src/cljd/dao/postgraphics/`, and `src/jolt/dao/postgraphics/`.

---

## Checklist summary

| # | Area | Status | Notes |
|---|---|---|---|
| 1 | **Gating integrity (CRITICAL)** | **PASS** | 3 added files only (`A`); 0 baseline files modified/moved/deleted/disabled; script is strictly read-only; PREP-only & V:498 owner-ratification gating stated in findings and `--dry-run`. |
| 2 | **Manifest correctness** | **FAIL (2 P1, 1 P2)** | All 66 paths, 21 historical tests, and 16 cited docs/tests exist and match the findings table 1:1, but 6 surviving hard-break callers are omitted from `rewrite` (**P1-1**) and `math_test.cljc`/`packing_test.cljc` overclaim `test-delete` (**P1-2**). |
| 3 | **LOC-audit script** | **NEEDS HARDENING (2 P2, 1 P3)** | Dry-run reproduces exact published counts (`33 files, 13474 LOC`, `1 binary` across `owner-delete`). `--audit` mixes `loc()` and `git diff --numstat` binary detection, reads manifest from uncommitted working tree, and lacks ancestry validation (**P2-1**); `test-migrate` path-presence coupling (**P2-2**). |
| 4 | **wgpu checkout verification** | **PASS (2 P3 nits)** | `#9551` (v30.0.0, 0 matches in v29.0.0–v29.0.4) and `#9624` (v31.0.0, excluded from v30.x) confirmed; §6.5 corrections (`#9361`, `#9321` vs `#9351`, `Features` split in v25, `Queue::submit` in v31 `#10218`, and `STRICT_WEBGPU_COMPLIANCE` `EXEMPT_FEATURES` contradiction) all independently confirmed. |
| 5 | **Pow-site ledger** | **PASS (1 P3 nit)** | Every line number and sRGB expression in `web/wgsl.cljs` and `native/jolt-wgpu/src/{ui,mesh,mesh_unlit}.wgsl` matches `origin/master` verbatim; 0 missed WGSL sRGB `pow` calls; all 4 files are `delete` in the manifest. |

---

## Severity-ranked findings

### P0 — Blockers
None. Gating integrity is preserved.

### P1 — Must fix before U7 sign-off / merge

#### P1-1 · Manifest omits six surviving files that hard-break compilation/runtime when `delete` targets (`mesh.wgsl`, `validation.cljc`, `binary.cljc`) are removed
Executing the manifest's `delete` set without rewriting the following surviving files breaks the P3 batch-ABI test suite, Layer-1 core modules, the retained CPU oracle, SDL3 input decoding, and both Canvas peers:

1. **`native/jolt-wgpu/probes/batch_abi_capability_matrix.rs:1693`** — executes `include_str!("../src/mesh.wgsl")` inside a **surviving P3 batch-ABI test** (`[[test]] name = "batch_abi_capability_matrix"` in `native/jolt-wgpu/Cargo.toml`). Deleting `native/jolt-wgpu/src/mesh.wgsl` immediately breaks `cargo test` for the P3 batch-ABI capability matrix. It is neither in the manifest's `rewrite` list nor named in "Cutover integration checks" (which refers only to "native predecessor probes").
2. **`src/cljc/dao/postgraphics/math.cljc:7`** — `:require`s `[dao.postgraphics.validation :refer [EPSILON reject! finite-number?]]`. `dao.postgraphics.math` is a surviving module imported by 43 files, including Layer-1 `geometry.cljc`, `query.cljc`, `uast.cljc`, `view.cljc`, `dao.gui.{compiler,event.xr,foreign_surface}`, and both Canvas peers.
3. **`src/cljc/dao/postgraphics/path.cljc:6`** and **`src/cljc/dao/postgraphics/raster.cljc:9`** — both `:require` `dao.postgraphics.validation`. `raster.cljc` is explicitly kept per v11 §7 as the CPU oracle; `path.cljc` is kept/split and imported by `web/canvas.cljs`.
4. **`src/cljc/dao/postgraphics/constructed.cljc:3-4`** — `:require`s both `dao.postgraphics.binary` (`binary/command-layouts`) and `dao.postgraphics.validation`, and is required by `src/cljc/dao/postgraphics/packing.cljc:8` (which is required by surviving `web/canvas.cljs:11` and `flutter/canvas.cljd:5`). `constructed.cljc` is absent from the manifest altogether (neither `delete` nor `rewrite`; note also `test/dao/postgraphics/constructed_audit_test.clj`).
5. **`src/cljc/dao/sdl3/events.cljc:3`** — `:require`s `dao.postgraphics.binary` (`read-uint`, `read-i32`, `read-f32`). The manifest puts `src/jolt/dao/sdl3/sdl3.jolt` in `rewrite` but omits `src/cljc/dao/sdl3/events.cljc`.

**Fix:** Add these surviving callers to `rewrite` in `tools/u7-retirement-manifest.json` and the findings table (or explicitly move `constructed.cljc`/`packing.cljc` to `delete` only if Canvas peers are simultaneously rewritten off them, and record `batch_abi_capability_matrix.rs` as a mandatory `rewrite` to load a shared Yang/fixture shader instead of `../src/mesh.wgsl`).

#### P1-2 · Overclaimed `test-delete` disposition for `test/dao/postgraphics/math_test.cljc` and `test/dao/postgraphics/packing_test.cljc` (V:528 coverage gap)
The manifest marks `test/dao/postgraphics/math_test.cljc` and `test/dao/postgraphics/packing_test.cljc` as `test-delete`, citing `test/yang/postgraphics/wgpu/math_test.cljc` (49 matching `deftest`s) and `test/yang/postgraphics/wgpu/packing_test.cljc` (11+ matching `deftest`s).

However, inspection confirms:
- `test/yang/postgraphics/wgpu/math_test.cljc` imports only `yang.postgraphics.wgpu.scene` (an independent implementation copy); it does not load or test `dao.postgraphics.math`.
- `test/yang/postgraphics/wgpu/packing_test.cljc` imports only `yang.postgraphics.wgpu.{scene,packing}`; it does not load or test `dao.postgraphics.packing`.
- Meanwhile, `src/cljc/dao/postgraphics/math.cljc` **survives** (43 callers across Layer-1, `dao.gui`, and Canvas peers) and `src/cljc/dao/postgraphics/packing.cljc` **survives** (`web/canvas.cljs`, `flutter/canvas.cljd`).

Compare with `test/dao/postgraphics/raster_test.cljc`, which the manifest correctly classifies as **`test-keep`** for the exact same reason: *"Yang raster_test.cljc has corresponding named checks... Retain direct coverage of the surviving dao raster implementation."* Deleting `math_test.cljc` and `packing_test.cljc` leaves surviving `dao.postgraphics` code without direct unit coverage, contradicting V:528's zero-lost-coverage requirement.

**Fix:** Reclassify `test/dao/postgraphics/math_test.cljc` as `test-keep` (or `test-migrate` gated on deduplicating `dao.postgraphics.math` onto `yang`), and reclassify `test/dao/postgraphics/packing_test.cljc` as `test-keep`/`test-migrate` unless `src/cljc/dao/postgraphics/packing.cljc` itself is retired in the same cutover.

---

### P2 — Should fix for defensible execution-time audit and completeness

#### P2-1 · `tools/u7-retirement-audit.py`: `audit()` mixes `loc()` and `git diff --numstat` binary detection, reads manifest from the working tree, and skips ancestry verification
1. **Inconsistent binary/LOC accounting (`tools/u7-retirement-audit.py:113-131`)**: `before_loc` is summed via `loc(before, path)` (which flags binary if `b"\0"` appears *anywhere* in the blob), while `added`/`removed` come from `git diff --numstat` (which sniffs only the first 8,000 bytes and obeys `.gitattributes`), and `after` is inferred as `before_loc + net`. In a synthetic test with a NUL byte past offset 8,000, `git diff --numstat` reported text line deltas while `loc()` returned `None` (`0`), corrupting `before_loc` and `before_loc + net` (which can even go negative on deletion); text↔binary flips are similarly dropped from `before_loc`/`removed`. Compute `before_loc`, `after_loc`, and `net` directly from `loc(before, path)` and `loc(after, path)` over the changed paths (via `git diff --name-only -z --no-renames`) so all reported totals share one exact definition.
2. **Working-tree manifest coupling (`tools/u7-retirement-audit.py:39`)**: `load_manifest()` always reads `ROOT / "tools/u7-retirement-manifest.json"` from the uncommitted working tree rather than from the audited commit (e.g., `blob(after, ...)` or an explicit `--manifest` flag). Running `--audit BEFORE AFTER` from another branch or a dirty worktree can validate committed trees against a mismatched manifest.
3. **Missing ancestry check**: `audit()` does not assert `git merge-base --is-ancestor BEFORE AFTER`. Reversed arguments fail only incidentally via `verify_baseline`; two unrelated commits satisfying path presence/absence would produce a bogus whole-range LOC delta.

#### P2-2 · `KEEP` enforces original-path presence on all 15 `test-migrate` files during `--audit`
`KEEP = {"rewrite", "test-migrate", "test-keep"}` causes `audit()` to fail (`rewrite or coverage path missing`) if a `test-migrate` file (e.g., `lowering_test.cljc`, `wgpu_renderer_test.cljc`, `web/gpu_test.cljs`) has its surviving assertions transplanted into `test/yang/...` or `test/dao/nao/...` and the legacy-named file is deleted. The findings document that the operator must rewrite the manifest disposition when moving a test out of its original path; however, mutating `u7-retirement-manifest.json` inside the cutover commit mixes manifest edits into `Actual whole-range LOC` and shifts `Manifest deletions` relative to the pre-ratification projection. Supporting an explicit replacement-path field (or excluding manifest metadata edits / documenting a two-field `test-moved` disposition) would make post-ratification execution cleaner.

#### P2-3 · Unlisted Rust `legacy-abi` cfg sites and non-baseline test/demo callers of deleted namespaces
- `native/jolt-wgpu/Cargo.toml` is in `rewrite` ("Remove predecessor features and migrate dependent probe targets"), but `native/jolt-wgpu/src/{batch/ffi.rs,events.rs,surface.rs}` still contain `#[cfg(... feature = "legacy-abi" ...)]` / `feature = "legacy-headless-readback"` gates (which will trigger `unexpected_cfgs` once those features are removed), `native/jolt-wgpu/probes/headless_readback.rs` requires `legacy-headless-readback` and calls legacy FFI symbols, and `native/jolt-wgpu/README.md:93` documents `exports-legacy.darwin`.
- Outside the 21 baseline tests, additional live callers import manifest `delete`/`owner-delete` namespaces: `test/dao/gui/interaction_test.cljc` (`lowering`), `test/dao/host/number_jolt_test.jolt` (`validation`), `test/datomworld/demo/{earth_moon_mac_test.cljc,window_resize_test.clj,windowed_skip_test.clj}` (`binary`, `lowering`, `wgpu-renderer`), `src/cljd/datomworld/demo/{earth_moon,solar_system,voxel}.cljd` (`flutter.gpu`), `src/dev/jolt_j2_lane.clj` (deleted test runner lists), and `bench/postgraphics/{p0_w2,p2_w2,p0_game,p0_sparse}.cljc`. Enumerating these in "Cutover integration checks" (or `rewrite`) closes the remaining cutover blind spots.

---

### P3 — Nits

- **P3-1 · `v30.0.1` macOS color-space PR attribution (`findings.md` Version floor row)**: Findings state *"The v30.0.1 notes already include the Vulkan acquire-fence fix `#9855` and dynamic loading for the macOS startup failure `#10067`."* In `/tmp/wgpu-check`, `v30.0.1`'s `CHANGELOG.md` and commits (`5e1084c3e` / `93e009760`) cite **`#9819`** (`fix(metal): Resolve some color space constants dynamically (#9819)`). `#10067` does not appear in the `wgpu` repository's `CHANGELOG.md` or git log (carried over unverified from §6.5). Update the row to cite `#9819` (noting `#10067` as the unverified §6.5 issue reference).
- **P3-2 · `#9351` (`VertexState::buffers` optional slots) native call site**: Findings correctly disentangle `#9321` (`@interpolate(flat)`) from `#9351` (optional vertex buffer slots), and note the extra v31.0.0 descriptor-literal fields below the table, but do not note that surviving `native/jolt-wgpu/src/batch/execute.rs:1803` constructs `wgpu::VertexState` directly and will require `Some(...)` wrapping for `buffers` in the v30+ upgrade PR.
- **P3-3 · Binary count omitted from summary lines & `UnicodeDecodeError` handling (`tools/u7-retirement-audit.py:87,128,158`)**: `Projected gross deletion: 33 files, 13474 LOC` and `Manifest deletions: 33 files, 13474 LOC` include the 1 binary file (`assets/shaders/simple_mesh.shaderbundle`, 0 LOC) without printing `, 1 binary` (unlike the per-disposition lines directly above). Also catch `UnicodeDecodeError` alongside `(ValueError, subprocess.CalledProcessError)` in `main()`.
- **P3-4 · GLSL sRGB `pow` footnote**: `src/shaders/simple_mesh.frag:23,29` (GLSL, not WGSL) also contains sRGB `pow(..., 2.4)` / `pow(..., 1.0/2.4)`. It is legitimately out of scope of the WGSL pow ledger (`1797723800000`) and already classified `owner-delete` in the manifest; a one-line footnote ensures it is not overlooked if Flutter GPU is ever retained.

---

## Verified wgpu checkout table audit (Item 4 details)

All primary claims in the findings' wgpu section were independently verified in `/tmp/wgpu-check`:

- **`#9551` (`d73c7560b4`)**: confirmed first in `v30.0.0` (`8bf3e5ff4`), present in `v30.0.0`–`v30.0.2` and `v31.0.0`–`v31.0.1`, **0 backport matches** across `v29.0.0`–`v29.0.4`. Exact 7-file diff and directional planar→single-plane behavior (`planar_split_ok`, `Texture::with_plane_slice`, `plane_slice_override`, SRV/UAV/RTV plane slices) confirmed.
- **`#9624` (`0a8aefdad0`)**: confirmed first in `v31.0.0` (`a2491cfa2`) and `v31.0.1` (`c1581b33f`), **excluded from all `v30.*` tags** — materially resolves the prior web-snippet uncertainty. Exact 7-file diff confirmed.
- **§6.5 contradictions/corrections confirmed**:
  - `frame.present()` → `queue.present(frame)`: **`#9361`** (not `#9109`), v30.0.0; `present_with_damage` `#10152` in v31.0.0.
  - WGSL integer I/O `@interpolate(flat)`: **`#9321`** (not `#9351`), v30.0.0; `#9351` is optional vertex buffer slots.
  - `Features` split (`features_wgpu`/`features_webgpu`): landed in v25.0.0 (`#6905`, `#7086`), already present in datomworld's pinned `v29.0.4` (`native/jolt-wgpu/Cargo.toml:10`).
  - `Queue::submit` → `Option<SubmissionIndex>`: v31.0.0 (`#10218`); v30.0.2 still returns `SubmissionIndex`.
  - `STRICT_WEBGPU_COMPLIANCE` (`#9586`, v30.0.0): **contradicts §6.5's claim** that the flag masks NV12/P010/EXTERNAL_TEXTURE — both `v30.0.2` and `v31.0.1` mask with `all_webgpu_mask() | limits::EXEMPT_FEATURES`, where `EXEMPT_FEATURES` explicitly retains `EXTERNAL_TEXTURE`, `TEXTURE_FORMAT_NV12`, `TEXTURE_FORMAT_P010`, and `TEXTURE_FORMAT_16BIT_NORM` (`wgpu-core/src/limits.rs:247-250`). Still rightly kept off for native capability probes due to adapter rejection and native limit zeroing.
  - Metal alpha mode (`#9922`), Metal sampler array limit (`#10649`, 1024 → 996 on `Apple7 || Mac2` in `wgpu-hal/src/metal/adapter.rs:923`), `UNRESTRICTED_BYTES_PER_ROW` (`#10619`), v30.0.2 `#10175`, v31.0.0 descriptor/feature notes (`default_queue`, `swizzle`, `texture_binding_view_dimension`, `parking_lot` removal), and v31.0.1 `wgpu-sync` fix (`#11247`) all confirmed.
