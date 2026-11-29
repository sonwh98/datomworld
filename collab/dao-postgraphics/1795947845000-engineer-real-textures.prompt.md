Created-GMT: 2026-11-29 16:22:25 GMT
Created-Local: 2026-11-29 23:22:25 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: real textures — load the actual earth/moon images on the mac wGPU terminal

Role: Clojure/Jolt engineer

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 23:22 +07 | Status: active | Rationale: authored the earth_moon mac demo; the real-asset slice replaces its procedural substitution

## Working directory
Local mac worktree /Users/sto/workspace/datomworld-pt-tex (detached at origin/master
7823045e — includes all merged W3/W4 work). The dylib builds here (bb build:jolt-wgpu).
Display/Metal access is available — RUN THE DEMO as part of verification.

## Goal

Replace the procedural texture stand-ins in `bb demo:earth-moon-mac` with the REAL earth and
moon imagery: assets/images/earth_land_ocean_ice_1024.jpg (1024x512) and
assets/images/moon_texture_512.jpg (512x256) — the same files the cljs webGPU demo loads.
The rendered spheres must show the real earth continents/oceans and the real moon surface.

## Why offline conversion (not runtime decode)

wgpu consumes raw pixels only; JPEG is a compressed bitstream (see the owner's question and
the queued-slice decision). macOS `sips` converts losslessly-enough to raw RGBA offline at
build time. NO runtime JPEG decoder is added; NO new dependencies.

## Scope (files you may create/edit)

- `tools/convert-earth-moon-assets.sh` (NEW): uses `sips` to convert
  assets/images/earth_land_ocean_ice_1024.jpg -> build/assets/earth_1024.rgba and
  assets/images/moon_texture_512.jpg -> build/assets/moon_512.rgba (raw RGBA bytes, top-row
  first; document the exact byte layout + orientation you produce — sips raw output may be
  bottom-up or premultiplied: VERIFY by decoding a known-color probe or by visual readback).
- `bb.edn`: additive task `assets:earth-moon-rgba` running that script (plus any build glue).
- `demo/earth_moon_mac.jolt`: load the two .rgba files at startup via the file-read
  precedent (src/jolt/dao/posix/file.jolt — read bytes, or file.jolt's read functions);
  replace the procedural :texture/:data-bytes for earth and moon with the loaded files'
  bytes + their dimensions (adjust the texture descriptors: width 1024/height 512, width
  512/height 256; mind write-texture row alignment — 1024*4=4096 and 512*4=2048 are both
  256-aligned, fine). Keep the procedural ring texture (the ring stays procedural — it's a
  generated gradient by design). Keep the procedural generator as FALLBACK when the .rgba
  files are absent, printing one line "procedural textures (assets not converted; run bb
  assets:earth-moon-rgba)".
- `src/cljc/datomworld/demo/earth_moon_mac.cljc`: if texture dimensions feed any lowering
  or assertions, update; the hemisphere/readback assertions must remain valid with real
  textures (the lit-hemisphere brightness check works on any textured earth; texture-tint
  may need its expected tint adjusted to real earth colors — keep asserting a blue-dominant
  tint, adjusting thresholds only if genuinely needed, and say so).
- Do NOT touch: src/cljc/dao/postgraphics/*, native/jolt-wgpu/src (no ABI/symbol changes),
  voxel_input.cljc, input-gui files, docs/, deps.edn (STOP if needed).

## Gates (run all; report exact outputs)

1. bb assets:earth-moon-rgba produces both .rgba files with the documented byte counts
   (1024*512*4 and 512*256*4).
2. bb build:jolt-wgpu green; bb probe:jolt-wgpu green (corpus 274/274, exports 22).
3. bb demo:earth-moon-mac --frames 120 --auto-close exit 0: hemisphere PASS, texture-tint
   PASS, pixel PASS — and the rendered earth visibly shows the real land/ocean texture in
   the readback (assert a known ocean-vs-land pixel pair from the actual asset if you can
   compute one deterministically; otherwise state the visual evidence path).
4. Fallback path: delete the .rgba files, re-run — procedural mode activates with the
   one-line notice, demo still exit 0.
5. JVM: datomworld.demo.earth-moon-mac-test green (update if texture dims changed
   assertions).

## Orientation verification (important)

Verify texture orientation: v1/v3 UVs expect the image TOP row at v=1 (or v=0 — check the
web demo's image upload orientation in src/cljs/dao/postgraphics/web/gpu.cljs and match it).
If the first render shows the earth upside-down, flip the conversion (sips flip) and say so.

FOREGROUND only, explicit timeouts. Commit on a branch? The sandbox .git may be read-only —
if so, leave the working tree + /tmp/real-textures.patch and report. No push.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
