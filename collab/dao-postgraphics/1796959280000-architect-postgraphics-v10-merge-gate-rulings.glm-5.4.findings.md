<!-- Promoted from the glm-5.4 stdout log by the orchestrator. Role: Architect (resumed session ee6b955e). Subject: merge-gate rulings on astra finding 3, the native depth remap, and round-2 plan. -->
Completed-GMT: 2026-12-11 03:29:51 GMT
Completed-Local: 2026-12-11 10:29:51 Asia/Ho_Chi_Minh (+07)

**A: UPHELD — shape 2, the object-identity memo, and it belongs in this merge gate.**

- The memo key is built from fields that have not been validated (`lowering.cljc:566-569`). A second atlas that only claims the same `[id generation]` skips `check-font-atlas!`, and with it the only `:advance` guard (`validation.cljc:144-145`).
- astra's example is real, but it is not a crash on every host. On JVM the cast at `font.cljc:485` throws, and `terminal.cljc:271-278` turns that into a `:validation-failure` rejection (Dart should match). On CLJS `double` is the identity (`cljs/core.cljs:2853`, 1.12.134), so the string becomes NaN and nothing rejects it. That fail-open on one host is the defect.
- The second half stands as a producer contract violation, not a code defect. The geometry cache is identity-keyed by design (`wgpu_renderer.cljc:1212-1216`, §5.1). Record it in the ledger; do not add a deep compare.
- Finding 4's `:atlas/ascent` check protects only objects that are validated, so 3 must land with it.
- My Phase 4 note accepted the identity memo too readily. I had not checked what the skip does on CLJS.
- Shape: the volatile at `lowering.cljc:883` holds the validated objects; validate when none is `identical?` to the atlas; drop the key.
- Tests: a valid atlas followed by a distinct object with the same pair and a string `:advance` is rejected on every host. N draws sharing one object lower as before. The Phase 4 cost probe (5, 12 and 36 ms) still holds.

**C: option (ii) — document and ledger, deferred to a named slice. It does not block the merge.**

- `mesh_unlit.wgsl:14`, `mesh.wgsl:18` and `cascades.wgsl:36` remap; `math.cljc:486-501` is already [0,1]; WebGPU does not remap (`web/wgsl.cljs:115-116`).
- The behaviour is already measured. `headless_readback.rs:1555` draws a quad at raw clip z = −0.5 and reads depth 0.25; that is the near-plane case. The SSAO consequence is on master's ledger (`docs/agents/known-gaps.md:600`).
- Not now: removing the remap re-authors the Phase 3 and Phase 5 depth fixtures and changes `visibility` again, on three backends, right before a merge. It also fixes SSAO, which needs its own readback.
- Now: two sentences in v10 §6 and one ledger row naming the slice "native depth contract". That slice removes the remap in the three shaders, restores the raw compare, re-authors the fixtures, and reads back SSAO over rendered depth and a mesh crossing the near plane.

**D: no objection, with three changes.**

- **Flutter MAJOR: routing it is right.** `simple_mesh.frag:54` is the only deviation in that shader (`:41` raw specular, `:59` positive direction, `:43` emissive linearized). My round-2 line "Flutter follows via the shared raster" was wrong: I checked `flutter/canvas.cljd:121` and never looked at `src/shaders/` or `flutter/gpu.cljd:291`. The §6 "all four" sentence came from that and must be corrected to name both Flutter paths.
- **Add a freshness stamp for the bundle.** `assets/shaders/simple_mesh.shaderbundle` is a committed binary loaded at `gpu.cljd:240`, and nothing ties it to the source. Record a hash of the two shader sources and test it.
- **No headless lane executes GLSL.** The acceptance evidence is one macOS Flutter-GPU run with a non-white light.
- **MINOR 2: defer to C's slice.** `cascades.wgsl:74` and `context.rs:755-756` (no `OUTPUT_COLOR` for kind 22); `web/wgsl.cljs:286-288`. It is the only item that would touch `native/`. Keeping `native/` byte-identical lets the Linux, Windows and Metal results at `3932e691` carry over to the merged head.
- **NIT: ledger it, or do it by reuse.** Do not record a 96-byte minimum. `replay.rs:374-384` has no count rule, and wgpu only records the actual size at bind-group creation (`wgpu-core-29.0.4/src/device/resource.rs:2943-2956`), deferring the minimum to pipeline validation. A `count 0` probe settles it. Touching `earth_moon_mac.cljc` also re-opens the encoder that master's `2de17977` just fixed.

**Merge risks neither reviewer listed**

1. My sign-off covers `3932e691`. The merged head adds `3746f1b0` and the fix round, so it needs its own sign-off and engineer review.
2. Astra's fixes 1 and 2 are browser-only and will land with mock-device tests. Master's ledger row 603 already says nothing has run in a real browser at layout 2. Run one Chrome/WebGPU smoke of stencil clipping and the XR preflight first, or get an explicit owner acceptance.
3. The merge result is untested. Master's `2de17977` changed demos that share `earth_moon_mac.cljc`. Run the Mac demo gates and the lanes on the merge commit.
4. Dart ran at `3932e691`. The fix round changes `.cljc` files, so re-run it on the final head.

Notes are in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cosmic-teapot.md`.
