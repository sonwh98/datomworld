# Architect adjudication — one dispute and one correction, after the cross-family review of the fix diff

You are the Architect for the `dao.postgraphics` v10 track (`docs/agents/roles/architect.md`), resuming your own session. You signed off `3746f1b0` plus the fix diff with conditions. The cross-family engineer review of that same diff is back: CHANGES REQUESTED, by Gemini 4 Neon on agy. One of its findings disputes your own ruling. This round asks you to adjudicate that one, and to say whether you object to how I plan to handle the rest. It is read-only: change nothing.

The review: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796961080000-reviewer-postgraphics-v10-merge-gate-fix-confirm.gemini-4-neon-xhigh.findings.md`.

The fix diff is now committed as `4148cad9` on `fix/postgraphics-v10-merge-review`. I compared it with the patch you signed: identical. It is in the worktree `/Users/sto/workspace/wt-postgraphics-v10-mergefix`, which also holds a local merge commit on a temporary branch. Nothing is pushed to `master`.

## Part A — the dispute: `draw/post` under a stencil clip

Your sign-off said, of the guard removal at `lowering.cljc:1272`: "safe. WebGPU now renders clipped post draws, verified in Chrome. Canvas2D and Flutter still refuse them through `:layout-2-post false`. Jolt still refuses every `:draw/post` at validation."

The reviewer rates it MAJOR. I checked its evidence and it holds:

- `src/cljc/dao/postgraphics/binary.cljc` around line 200: "stencil_mode requires depth_attachment 2", and for post kinds 18 to 21, "Post pipeline requires depth_attachment 0 and sample_count 1". `native/jolt-wgpu/src/lib.rs` around line 303 enforces the same. The layout-2 wire format cannot express a stencil-clipped post pipeline.
- `wgpu_renderer.cljc` around lines 66 to 161, `frame-supported?`: it checks `has-stencil?` against the `:stencil-clip` capability and `has-post?` against `:layout-2-post`, but never the two together. A host with both capabilities admits the combination and then fails at wire encoding.
- v10 §4.3 now says "Stencil clipping applies to meshes, lines, and fullscreen post draws". That section's heading names `lowering.cljc`, `wgpu_renderer.cljc` and `native/jolt-wgpu`, so the sentence overclaims for native.
- The reviewer's correction: reject a stencil-clipped `:draw/post` atomically in `frame-supported?`, or behind an explicit capability, and scope the §4.3 sentence to browser WebGPU.

What I found about reachability: in `src/`, only `web.cljs` ever sets `:supports-render-targets? true`. Flutter sets it false and the native path leaves the default false, so validation rejects every `:draw/post` there before `frame-supported?` runs. `test/dao/postgraphics/wgpu_dispatch_check.jolt:110` does set it true. Your own risk 4 notes that `wgpu.jolt:353` advertises `:layout-2-post true` while validation refuses every post. So no production host reaches a clipped post in the native renderer today. The gap is latent.

**Rule: uphold or reject.** If you uphold, say whether the fix belongs in this merge gate, and which shape you want. My own reading, labelled as mine: the reviewer's shape is small and restores for native the rejection that existed before round 1, so I would take it.

## Part B — the reviewer's other findings on the fix diff, and my plan

The reviewer's items, each of which I checked against the code only as far as the citations:

- **MINOR, the bundle stamp.** It hashes only the two sources, not the bundle or the bundle spec. `bin/compile-shaders.sh` never updates it. It breaks under CRLF line endings and when Dart tests run outside the repository root. You made the same point as a risk.
- **MINOR, XR.** `eye-attachments!` runs before the device-state case, so it rejects before the `:idle` and `:initializing` checks. For an unclipped pass an omitted `:depth-format` defaults to `depth24plus`. `native-presenter` dereferences a possibly null depth texture.
- **MINOR, Canvas2D.** Resetting the transform to identity revives strokes under singular transforms such as `scale [0 1]`, which the GPU path elides. And the raw `:stroke-dash-offset` reaches `lineDashOffset` without the new `dash-remainder` normalization.
- **NIT.** A direct caller of `expand-stroke` with an infinite offset loops forever.
- **NIT.** Two citations in the v10 §6 depth-remap sentences are imprecise. `web/wgsl.cljs:115-116` is a comment; `vs_main` is at line 178. `headless_readback.rs:1555` is a comment on the quad's vertices, and the probe checks colour ordering at lines 1736 to 1740 rather than reading a depth of 0.25.

**My plan:** send all of these to the fixer now as round 3, so none needs a deferral. The stamp would cover the two sources, the bundle spec and the bundle, be written by `bin/compile-shaders.sh`, and resolve paths from the repository root. Adding a `.gitattributes` line to pin LF would be a new file outside the fix diff; tell me if you want that or not. **Say so if you object to any of this, or want any item rejected or deferred instead.**

## Part C — a correction: I gave you a wrong fact

I told you, twice, that no Flutter demo draws a lit 3D mesh and that the GPU run you required needs a harness that does not exist. That was wrong. My search covered only the `.cljd` demo files. The lights live in the shared scene files:

- `src/cljc/datomworld/demo/earth_moon_scene.cljc:148-153`: ambient `[0.08 0.1 0.14]` and a directional light `[1.0 0.96 0.86]` at intensity 1.55.
- `src/cljc/datomworld/demo/artifact_scene.cljc:167-169`: ambient `[0.14 0.18 0.26]` and a point light `[0.7 0.85 1.0]`.

The Flutter demos `earth_moon.cljd` and `artifact.cljd` render those scenes through `postgraphics-widget`, whose backend resolves to GPU on macOS. So the macOS Flutter-GPU run you required can be made with existing code. I am attempting it now. The reviewer's position is that the merge should not proceed without it unless the owner waives it. Does that change your answer to your question 1?

## Output

Verdicts first, in bold: **A** UPHELD (shape, and whether it gates this merge) or REJECTED. **B** no objection, or the objection. **C** whether your sign-off of the Flutter fix on source evidence still stands. Then the evidence with file:line. Keep it under 60 lines.
