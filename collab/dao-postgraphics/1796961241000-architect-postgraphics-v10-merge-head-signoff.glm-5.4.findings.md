<!-- Promoted from the glm-5.4 stdout log by the orchestrator. Role: Architect (resumed session ee6b955e). Subject: sign-off on the merge head 3746f1b0 plus the uncommitted merge-gate fix diff. -->
Permission allow rule (--allowed-tools): Bash(git -C *:*) mixes * with the trailing :* prefix syntax, so it is matched as a literal prefix (the * is not expanded) and matches only commands containing a literal * at that position. Replace that * with the exact value you mean.
[claude-code:unrecognized_model] {"model":"glm-5.4","query_source":"sdk"}
We're changing auto mode to no longer charge for classifier requests in Claude Code. However, this session isn't eligible because your requests go through open.bigmodel.cn, which isn't compatible with this update. Auto mode works for now, and its classifier requests are billed as before. These classifier requests will end. After that, in sessions like this one, you'll be asked to approve each action that needs a check, or it will be denied. To fix it and access the new version of auto mode, ask your gateway to implement: https://code.claude.com/docs/en/auto-mode-classifier-billing
[claude-code:unrecognized_model] {"model":"glm-5.3","query_source":"auto_mode"}
Completed-GMT: 2026-12-11 04:05:15 GMT
Completed-Local: 2026-12-11 11:05:15 Asia/Ho_Chi_Minh (+07)

**SIGN-OFF WITH CONDITIONS on `3746f1b0` plus the frozen fix diff.** Nothing in the diff blocks the commit.

**Conditions**

1. **Gates the commit:** commit exactly this diff. The worktree diff equals the patch copy; I compared them, and the patch adds only a header and the new stamp. `native/` and `web/wgsl.cljs` are byte-identical to `3746f1b0`. Leave `.jolt/cpcache/*` out. Any later edit comes back to me.
2. **Gates the merge:** five ledger rows on master (`docs/agents/known-gaps.md`):
   - The Flutter GPU lit path has never been executed by a test or demo. The `simple_mesh.frag:54` fix is verified by compile and source only.
   - Float-target colour for native kind 22 and WebGPU unlit is deferred to the "native depth contract" slice.
   - Removal of the native depth remap goes to the same slice; tie it to the SSAO row at `:600`.
   - Two valid, different atlas snapshots under one `[id generation]` can alias the geometry cache. This is a producer contract violation.
   - WebXR now requests a `depth24plus-stencil8` projection layer for every session, and no real session has been run.
3. **Gates the push:** lanes, Dart on jupiter, the Mac demo gates and the Metal probe on the merge commit. This is your condition and I agree with it.
4. **Not mine to clear:** the cross-family engineer review.

**The two questions**

1. **Flutter:** I sign off the fix on source evidence, with the first ledger row. Withholding Phases 3–5 for a harness that does not exist is disproportionate. The defect is already on master, no demo uses the path, and `srgbToLinear` is the function the shader already applies to `Kd` and `Ke` (`simple_mesh.frag:40,43`). The rebuild proves all four runtime stages compile.
2. **Deferrals:** yes, the three rulings stand as proposed. They need the owner's approval and ledger rows 2 to 4.

**Evidence**

Line numbers are in the fix diff. I took the suites, the Dart run and the Chrome run as given.

- **astra 1:** `draw.cljs:572-573` sets the stencil reference for post, mesh and lines. The three encoders keep the dispatched plan (`:380-394`, `:422-434`, `:451-464`; `pipeline.cljs:469-476`). Tests are at `gpu_test.cljs:1085` and `:1133`. The pixel test is browser-only (`:1136`) and fails on readback error, so it cannot pass vacuously in Chrome.
- **astra 2:** `gpu.cljs:143-157` resolves eye attachments before any GPU work and refuses a clipped eye without a declared stencil format. `:337` runs it before the device-state case. `xr.cljs:255,268` requests and reports the format. Test at `gpu_test.cljs:1154`.
- **astra 3:** `lowering.cljc:566-568,882` is the object-identity memo. Tests at `lowering_test.cljc:1110,1127`. The shared-object cost is 1.6, 3.8 and 12.0 ms.
- **astra 4:** `validation.cljc:196-197`. Test at `font_test.cljc:92`.
- **astra 5:** `canvas.cljs:209-224` strokes under the identity transform. Each draw sits in save and restore (`:264`, `:331`). Test at `canvas_test.cljs:449`.
- **astra 6:** `path.cljc:636-649,674-675`. The divisor list is built largest first, so every subtraction lies in [d, 2d) and is exact. Test at `path_test.cljc:341`.
- **Flutter:** `simple_mesh.frag:54`. I ran `shasum -c` on the stamp myself and both sources are OK. Tests at `flutter_test.cljd:12,20`. v10 §6 (`:249`) now names both Flutter paths.
- **Demo NIT:** `earth_moon_mac.cljc:40,108`. The byte-equivalence test is at `earth_moon_mac_test.cljc:136`.
- **Depth remap:** documented at v10 `:246`.
- **`draw/post` guard (`lowering.cljc:1272`):** safe. WebGPU now renders clipped post draws, verified in Chrome. Canvas2D and Flutter still refuse them through `:layout-2-post false`. Jolt still refuses every `:draw/post` at validation (`:1270-1271`). No host gains a silent wrong result.

**Risks not listed**

1. **WebXR startup.** `xr.cljs:255` asks for `depth24plus-stencil8` in every session, not only stencil-clipped ones. A runtime that rejects it loses XR where it worked without stencil. A fallback to `depth24plus` would let preflight refuse clipped frames instead.
2. **The stamp ties the sources to a hash, not to the bundle.** Edit a source and refresh the stamp without rebuilding, and the Dart test still passes. The rebuild is reproducible, so a third line hashing the bundle would close that.
3. **Bundle provenance.** Neither bundle contains readable shader text, so I could not inspect the compiled stage. It rests on your rebuild check. The bundle grew from 31,920 to 32,992 bytes.
4. **Jolt advertisement, older than this diff.** `wgpu.jolt:353` says `:layout-2-post true`, but validation refuses `:draw/post` because Jolt never sets `:supports-render-targets?`. The refusal is explicit, so this is an optional sixth row.

Notes are in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cosmic-teapot.md`.
