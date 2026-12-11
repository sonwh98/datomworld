<!-- Promoted from the glm-5.4 stdout log by the orchestrator. Role: Architect (resumed session ee6b955e). Subject: adjudication after the cross-family review of the fix diff. -->
Completed-GMT: 2026-12-11 04:15:35 GMT
Completed-Local: 2026-12-11 11:15:35 Asia/Ho_Chi_Minh (+07)

**A: UPHELD. Fix it in this merge gate, behind an explicit capability.**

- The wire format cannot carry a stencil-clipped post pipeline. `stencil_mode` needs `depth_attachment 2` (`binary.cljc:200`, `lib.rs:287`); post kinds 18–21 need `depth_attachment 0` (`binary.cljc:204-206`, `lib.rs:300-301`).
- `frame-supported?` tests `has-stencil?` and `has-post?` separately (`wgpu_renderer.cljc:120`, `:152`). A host with both capabilities admits the combination and fails later at encode.
- The new §4.3 sentence sits under a heading that names `wgpu_renderer.cljc` and `native/jolt-wgpu`, so it claims too much.
- I was wrong to call the removal safe. I checked that no host renders a wrong result and missed both the predicate hole and the overclaim. That the hole is latent does not matter: this diff created both halves.
- Not the blanket rejection. It would also refuse on WebGPU and undo a fix Chrome has verified (`gpu_test.cljs:1133`).
- A post draw under a stencil clip should require a new capability, true only in `web/gpu.cljs` and false everywhere else.
- The default matters. `cap?` treats a missing layout-2 flag as true on version-2 hosts (`wgpu_renderer.cljc:74-77`).
- Tests: refused with `:stencil-clip true` and `:layout-2-post true` alone; admitted with the new flag; unclipped post unaffected.
- §4.3 should say that meshes and lines take stencil clipping where both are supported, and that post draws take it only on browser WebGPU, with the wire contradiction named.

**B: no objection. Send all of it as round 3.**

- Yes to `.gitattributes`; the repo has none. Scope it to the two shader sources, the bundle spec and the stamp, LF only, and mark the bundle binary. The stamp hashes raw bytes, so a CRLF checkout would fail the Dart test.
- The two imprecise citations are mine. `web/wgsl.cljs:115-116` is the comment; the code is `vs_main` at `:176-178`. The probe never reads a depth of 0.25; it infers the order from colour (`headless_readback.rs:1736-1740`). The conclusion stands and the wording must change.
- Round 3 must leave `native/` byte-identical to `3746f1b0`, and its diff comes back to me.

**C: my sign-off of the Flutter fix on source evidence no longer stands. The macOS Flutter-GPU run gates the merge again, not the commit.**

- Lit 3D Flutter demos exist. `earth_moon.cljd`, `solar_system.cljd` and `voxel.cljd` require the GPU namespace. `earth_moon.cljd:185` and `artifact.cljd:278` mount `postgraphics-widget`, and `:auto` resolves to `:gpu` when Flutter GPU is available (`flutter.cljd:451-452`).
- Both scenes light with non-white colours (`earth_moon_scene.cljc:149-153`, `artifact_scene.cljc:168-170`). They are the fixture I asked for.
- My answer to question 1 rested on "all five demos are 2D" and "no harness exists". You told me both, and I did not check `src/cljd/datomworld/demo`. Both were false.
- Evidence I will accept: one of those demos launched on macOS on the GPU backend with the rebuilt bundle, the shader library loading, frames presenting, and a screenshot or readback of the lit scene compared with the software backend at the same tick. If that cannot be produced, merge only on an explicit owner waiver. I agree with the reviewer.
- One correction of my own. I said neither bundle contains readable shader text. That was wrong: I searched for a function name the compiler inlines. `strings` shows the old bundle feeding raw `lights[_165].xyz` into the sum, and the new one feeding the inlined `srgbToLinear` of it, in the GLSL ES and Metal stages. The bundle content is now first-hand. What the run adds is proof that the engine loads it.

Notes are in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cosmic-teapot.md`.
