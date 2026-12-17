Created-GMT: 2026-12-15 11:48:41 GMT
Created-Local: 2026-12-15 18:48:41 +0700
Coding-Agent: qwen
Session-ID: e27310fd-716d-4818-a9ca-4b58fb95f50c
# Task: dao-postgraphics-v11-p1-shared-shaders-r3-review
Role: Reviewer
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 18:48:41 +0700 | Status: completed | Rationale: Cross-family consensus re-check of P1 R3 (native macOS Metal demo bb demo:p1-shaders-mac + N1/N2/N3 Chrome demo fixes)

---

Completed-GMT: 2026-12-15 12:26:05 GMT
Completed-Local: 2026-12-15 19:26:05 Asia/Ho_Chi_Minh (+07)

# R3 Review — dao-postgraphics-v11-p1-shared-shaders

**Verdict: READY** for P1 exit. **N1 Closed, N2 Closed, N3 Closed — and N3 was a false positive in my R2 review**, which I retract below. One new P2 (a wrong SDL event constant in the native demo) and five new P3s. No P0/P1. The shader corpus, portable tests and frozen baseline are untouched in R3, so the P1 exit evidence from R2 stands unchanged.

## Method and tool limits

Unchanged from R1/R2: **no shell, no `agent`, no `skill`** — all denied by the non-interactive runtime. I could not run `git diff`, `date`, `cargo`, or any demo. Everything below is `read_file`/`grep_search`/`glob` plus the Orchestrator's reported post-R3 runs. The timestamp above is **estimated** from the prompt's `Created-GMT: 11:48:41`, not a clock reading. Frozen-source and `Cargo.lock` preservation rests on the Orchestrator's `git diff --exit-code ede6506e -- native/jolt-wgpu/Cargo.lock native/jolt-wgpu/src src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/jolt/dao/postgraphics` → empty; I independently confirmed the new code references no frozen namespace and adds no dependency.

## 1. Closure of N1, N2, N3

### N1 — demo forked the perspective math → **Closed**

`demo/p1_shaders_demo.clj:10-15` now defines `camera`, calling `(depth/perspective 1.5 2.4 1 30 mode)` and `(math/mat4-invert projection)`, and exports `:projection` / `:inverse` alongside the convention. The hand-built `a`/`b`/inverse JS is gone: `demo/p1_scene.js:167-169` consumes `payload.depth[i].projection/inverse` directly. The native path shares it: `demo/p1_mac.mjs:24-25` writes `compare clear projection… inverse…` to `camera.txt`, and `p1_mac_demo.rs:222-241` parses exactly that. Both hosts now derive the camera from one portable source, and `demo/p1_geometry.mjs` shares the knot, lights and checkerboard.

I verified the reuse is sound rather than merely present: `math/mat4-invert` (`src/cljc/dao/postgraphics/math.cljc:185-232`) is the standard cofactor inverse with an `approx-zero?` singularity refusal. For this projection its determinant reduces to `3.6·b` (≈ ∓3.724 for near=1/far=30), and the leading inverse entries come out `1/1.5` and `1/2.4` as required. The reported AO count of 604 non-uniform pixels is only reachable if the inverse reconstruction is correct.

### N2 — headless gate blind to previews → **Closed**

`demo/p1_scene.js:198-224` now collects `{main, ao, bloom, cascade}` and `:226-256` reads back **each** surface with a correctly aligned stride (`ceil(width*4/256)*256`). `:262-264` issues all four copies via `Promise.all` before any await — so every copy is encoded in the same task as the render, before the browser retires the canvas textures — and requires exactly four results.

The blank check is stronger than a brightness threshold: it counts pixels whose L1 distance from the corner pixel exceeds 24, so a **uniformly white AO canvas or uniformly turquoise cascade canvas is rejected**, not just a black one. Thresholds are ao ≥ 10, others ≥ 500. Reported counts (main 110726/110726/115044, ao 604, bloom 12808/10116/10174, cascade 8109) are coherent: AO and cascade are output-independent, HDR differs because tone mapping changes brightness.

The implementer's caveat is correct and I endorse it: these detect *missing content*, not numerical parity for the post effects.

### N3 — glyph vertical mirroring → **Closed; my R2 finding was wrong**

I need to retract this. The demo's screen transform is `screen = [2/960,0,0,0, 0,2/600,0,0, 0,0,1,0, -1,-1,0,1]`, i.e. **ndc.y = 2Y/600 − 1, a y-up Cartesian map**. In R2 I assumed a y-down screen map and concluded that `quad`'s `uv=(u, 1−v)` mirrored the atlas. Under the actual y-up transform, `v=1 → Y=y+h` is the *top* edge and carries `uv.y=0` = atlas row 0. **The R2 quad was already correct.** The implementer's note at findings line 112 says exactly this, and it is right.

The R3 `quad` (`demo/p1_scene.js:11-15`) is an equivalent clarity refactor: I checked all four (position, uv) corner pairs and the winding against the R2 version — identical. What R3 genuinely adds is a regression gate at `:246-250`. I verified its two probe points by hand:

- Screen (86, 496) → local (86.5, 103.5) → atlas ≈ (32.5, 16.5), inside the P top stroke `[12,10,42,12]`; winning channels `[20.5, 5.5, 5.5]`, median +5.5 → `sd ≈ +5.5` → `fill_a = 1` → **white** ✓
- Screen (86, 544) → local (86.5, 55.5) → atlas ≈ (32.5, 64.5), outside every stroke; best distance −7.5, channels `[−7.5, 5.5, −7.5]`, median −7.5 → `fill_a = 0` → **not white** ✓

So the gate is meaningful and would catch a real inversion. My R2 N3 should not have been raised; the useful outcome is that the orientation is now pinned by a test rather than by inspection.

## 2. Native macOS Metal demo

**Registration and contamination — clean.** `Cargo.toml:43-45` adds `[[bin]] p1-shaders-mac-demo` with no `required-features`, matching the existing `android-gpu-probe` / `win32-wgpu-demo` convention. It uses only `wgpu`, `pollster` and `std` — all already dependencies (`Cargo.toml:10-14`) — so no `Cargo.lock` change is needed. `bb.edn:14-16` registers the launcher with the controls documented. `tools/jolt-wgpu-build.sh:46,50,54` builds default targets, so the bin is now compiled in production/demo/release builds, but the ABI gate at `:60-64` diffs `nm -D` on **the cdylib only** against `exports.darwin`; a bin cannot change those 22 symbols.

**Non-macOS compilation — clean by inspection.** `p1_mac_demo.rs:1-5` is a self-contained `#[cfg(not(target_os = "macos"))]` stub (`eprintln!` + `exit(1)`), and *everything* else — the `extern "C"` dlopen block, the SDL macro, the Metal code — lives inside `#[cfg(target_os = "macos")] mod mac`. This mirrors `probes/win32_demo.rs:15-26`. No macOS-only symbol is reachable from a Linux build.

**SDL3 dynamic loading — sound.** `dlopen(path, 2)` = `RTLD_NOW` ✓; path resolution `SDL3_LIBRARY` → `JOLT_SDL3_LIBRARY` → `/opt/homebrew/lib/libSDL3.dylib` ✓; null-handle and null-symbol checks with actionable messages ✓. `Library`'s `Drop` calls `dlclose`, and because `_library` is the **last** declared field of `Sdl`, the function pointers are dropped before the library closes ✓. `Window`'s manual `Drop` destroys the Metal view, then the window, then `SDL_Quit`, and the partial-construction failure paths are null-guarded ✓. All 13 signatures match SDL3's ABI (notably `SDL_Init → bool`, `SDL_CreateWindow` flags `u64`, `SDL_GetWindowFlags → u64` — SDL3, not SDL2).

I cross-checked the constants against the repo's own audited table (`src/cljc/dao/sdl3/events.cljc:6-16`, audited against SDL release-3.4.0): `SDL_INIT_VIDEO = 0x20` ✓, `SDL_WINDOW_METAL|RESIZABLE = 0x20000000|0x20` ✓, `OCCLUDED|HIDDEN|MINIMIZED = 0x4|0x8|0x40` ✓, `KEY_DOWN = 0x300` ✓, scancodes D=7 / O=18 / Space=44 / Esc=41 ✓. The `Event` struct (`:80-95`) is 128 bytes with `align(8)` and field offsets 0/4/8/16/20/24/28/32/34/36/37 — **exactly** the audited `SDL_CommonEvent` + `SDL_KeyboardEvent` layout, and 128 matches the audited union size, so `SDL_PollEvent` cannot overflow it.

**Metal surface, resize, occlusion — sound.** `SDL_Metal_CreateView` → `SDL_Metal_GetLayer` → `create_surface_unsafe(CoreAnimationLayer)` is the correct wgpu Metal path (`:150-157`). `Surface<'_>` borrows `Window`, and local drop order in `run()` (surface before window before instance) plus the borrow checker guarantee the CAMetalLayer outlives the surface ✓. The `Lost` branch recreates the surface from the still-live window ✓. Resize reconfigures on any extent change; `Suboptimal`/`Outdated` force reconfiguration, `Occluded`/`Timeout` skip, `Validation` is a hard error ✓. Letterboxing preserves the 16:10 aspect via `min(w/960, h/600)` and a centered viewport ✓.

Occlusion honesty is good: a **bounded** 350 ms startup grace (`:653-656`), `frames` vs `presented` tracked separately, `skipped` reported, and a bounded run with zero presentations **fails** unless `--allow-occluded` (`:785-787`) — which still requires SDL, Metal and a passing offscreen readback. `frames == 0` also fails explicitly. This is the right shape.

**Shader and matrix sourcing — sound.** `p1_mac.mjs:18-23` verifies all 12 live SHA-256 digests against **both** the frozen corpus and the freshly emitted hashes before writing the bundle, and refuses an incomplete corpus. The Rust side reads only those files plus `camera.txt`, `vertices.bin`, `lights.bin`, `checker.bin`. I verified `transforms()` (`:186-215`) reproduces the JS `Rx(0.42)·Ry(angle)` product element-for-element, including `inv[11]=0` and the `10×` translation column, and that `multiply` is the same column-major product as the JS. `checkerPixel` is shared, and `floor(x/32) == floor((x+0.5)/32)` for integer x, so the native and Chrome checkerboards are byte-identical.

## 3. New findings

### P2

**M1. Wrong SDL close-requested constant; the handler subscribes to HIT_TEST.**
`native/jolt-wgpu/probes/p1_mac_demo.rs:624` breaks the render loop on `0x100 | 0x211`. The repo's audited table gives **close-requested = 0x210 (528)** and quit = 0x100 (256) (`src/cljc/dao/sdl3/events.cljc:12-13`, and `exit-requested?` at `:51` uses `#{256 528}`). `0x211` = 529 = `SDL_EVENT_WINDOW_HIT_TEST`. So the close-button path is dead code and the loop instead listens for a hit-test event.

Practical impact today is masked: SDL's default close handling destroys the window and still emits `SDL_EVENT_QUIT`, which is handled, and HIT_TEST is not emitted without a hit-test callback. But this is precisely the misparse class that previously produced a false-quit bug in `sdl3.jolt` (recorded in `orchestrator-logs/1795795157-…-review.md:819`: "misparsed SDL event 526 (focus-gained) as close-requested (528)"). If SDL ever emits 0x211, a bounded run would exit early and report "Window closed before pixel verification". Fix: use `0x210`, and cite the audited header next to the literals.

### P3

**M2. Magic SDL literals with no reference comment.** `p1_mac_demo.rs:120` (`0x20`), `:126` (`0x20000000|0x20`), `:165` (`0x4|0x8|0x40`), `:624-630` (event kinds and scancodes) are bare hex/decimal. I verified every one against SDL 3.4 and they are correct *except* M1 — but `events.cljc:6-16` carries an explicit header citation for exactly this reason. The Rust demo re-implements event decoding instead of sharing the audited constants; at minimum it should cite the same source.

**M3. Native demo coverage is narrower than Chrome.** `p1_mac_demo.rs:436-540` builds only mesh ×6, SSAO ×2, bloom extract, two blurs, Reinhard+bloom and the `fs_taa_init` blit. There is **no UI pass** (rrect/gradient/MSDF/stencil) and **no cascades pass** on Metal. MSDF halos, stencil masking and cascade shadows therefore remain Chrome-only visual evidence; the Metal window cannot spot-check them.

**M4. AO inset gamma differs by output mode.** `p1_mac_demo.rs:735-741` composites the SSAO inset into `&raw` (the non-sRGB view) with `LoadOp::Load` in all three modes. In attachment mode the rest of the image is sRGB-encoded but the inset is written linear, so the inset's mid-tones render differently than in manual mode. Cosmetic, demo-only.

**M5. Carried residuals from R2 N7/N8, still open.** Auto layout persists at `p1_mac_demo.rs:269` (`layout: None`), `p1_scene.js:131` and `browser.mjs:37`, so explicit bind-group-layout reflection for UI/post/cascades is still unexercised (§6.1 rejects `layout:"auto"` in the portable contract). `p1_mac.mjs:15` and `p1_server.mjs:15` still take the **last stdout line** as JSON, so a trailing Clojure warning breaks startup. `p1_scene.js:269` resets the depth select but leaves output at index 2.

**M6. `verify()`'s comment overstates what it excludes.** `p1_mac_demo.rs:378-384` says "Exclude the AO inset and dark clear color", but it only takes the first 440 rows; it excludes the inset by row range, not the clear color by value (the clear is dark, so the `> 90` test happens to reject it). The count is sound — I confirmed the inset at viewport y 450–581 lies entirely outside rows 0–439 — but the comment should say "rows above the inset".

## 4. Remaining verification limits

1. No live git/clock/build/test execution was possible. All green results (Chrome 12/12 + four-surface counts, Metal `frames=6 presented=6 skipped=0 bright=96598 pixel=PASS`, CLJ 105/364, CLJD 7, CLJS 437/54648, Jolt 359/54047 with parity, Cargo 68 on both layouts, rustfmt/cljstyle/kondo, frozen + lockfile diff empty) are the Orchestrator's and implementer's reported runs.
2. **`bb build:jolt-wgpu` was not re-run after adding the `[[bin]]`.** The bin is now in the default `cargo build` target set for the production, demo and release builds. I verified by inspection that it adds no cdylib exports, needs no new dependency, has no feature-gated code, and that the non-macOS stub is self-contained — but its compile under the *production* feature set on macOS and Linux is unexercised.
3. **Physical key presses and manual resize were not exercised** (the implementer states this). M1 lives in exactly that unexercised path, which is why it survived the green runs.
4. Preview effects still have **no per-pixel CPU parity** on either host. The Chrome gate now proves non-blankness and non-uniformity of all four surfaces; the Metal gate proves ≥1000 bright pixels in the scene. Neither establishes correctness of SSAO, bloom, Reinhard or cascades numerically.
5. UI and cascades have **no Metal visual evidence at all** (M3); `vs_instanced` is still only pipeline-validated in Chrome, never rendered on either host.
6. The `reference` oracle's transformed normal and texel choices remain pinned constants (verified by hand in R2), and the linear HDR tolerance is still pinned only in test code, not a design doc.
7. Single-device evidence: Apple M1 Pro Metal / Chrome 159 Apple Metal 3. No Vulkan, D3D12 or non-Apple adapter. `Cargo.lock` immutability is reported, not re-checked.
8. §9's "Three workloads" gate remains a P3 item. The two demos are a real human spot-check surface now, but they are not a substitute.

## 5. Verdict

**READY.** R3 changes no shader, no portable test and no frozen source: the 12 hashes, the nine-frame numeric mesh parity and the full baseline inventory are exactly as verified in R2, and the Orchestrator re-confirmed them. N1 and N2 are genuinely closed with shared sourcing and a four-surface gate; N3 is closed and was my error, now corrected and pinned by a real orientation assertion. The native Metal demo is well-built — correct SDL3 ABI, sound library/surface lifetimes, honest presentation accounting, and live hash-verified shader and matrix sourcing — and it adds the windowed human spot-check that R1/R2 listed as missing.

**M1 should be fixed before the next round** (one constant, `0x211` → `0x210`, with a header citation), and M2/M3 are worth picking up alongside it. None of the new findings touches a P1 exit criterion, so they do not block exit.
