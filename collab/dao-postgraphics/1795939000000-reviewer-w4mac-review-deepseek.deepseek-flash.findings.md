# W4-mac Earth/Moon adversarial review — verdict (worktree datomworld-pt-w4m)

Completed-GMT: 2026-11-29 09:27:58 GMT
Completed-Local: 2026-11-29 16:27:58 +0700
Coding-Agent: deepseek
Session-ID: bdd2ca2e-60d9-4399-883f-acb2b8dca894

Reviewer: deepseek (independent family). Authors: phase 1 (Rust) codex gpt-6.1-sol;
phase 2 (CLJC/Jolt) glm-5.3. Neither author is related to the reviewer.

Subject: uncommitted working-tree diff vs HEAD `19461132` — 9 files:
`bb.edn` (+7), `native/jolt-wgpu/probes/headless_readback.rs` (+183),
`native/jolt-wgpu/src/context.rs` (+30/-1), `native/jolt-wgpu/src/lib.rs` (+1/-1),
`src/cljc/dao/postgraphics/validation.cljc` (+3), and new
`demo/earth_moon_mac.jolt`, `native/jolt-wgpu/src/mesh.wgsl`,
`src/cljc/datomworld/demo/earth_moon_mac.cljc`,
`test/datomworld/demo/earth_moon_mac_test.cljc`.
Spec: `docs/design/dao.postgraphics.wgpu.md` (r4) §5.1–§5.6, §6.1, §7.1.

## Verdict: APPROVE (commit + merge)

Both required gates and the added unit test are green on this worktree. No blocking
defect. Every checklist item passes; nine non-blocking ledger observations (all
pre-existing or cosmetic, none introduced as a correctness regression by this slice) are
recorded below.

## Static checklist matrix

| # | Requirement | Evidence (`file:line`) | Result |
|---|---|---|---|
| 1 | Blinn-Phong v4 fidelity: negated direction, sRGB specular linearization, normal renorm, no directional attenuation; probe really separates hemispheres | `mesh.wgsl:34` `direction=-unit(light.vector.xyz)` (normative v4 `-normalize(direction)`); `mesh.wgsl:39` diffuse `dot(n,direction)`; `mesh.wgsl:40` Blinn half-vector `unit(direction+view)`; `mesh.wgsl:43` `linear(Ks)*specular + linear(Ke)`; `mesh.wgsl:28` `unit(f.normal)`; `mesh.wgsl:35-37` attenuation only for `kind>1.5` (point), directional `attenuation=1`; light colours sRGB-decoded at `mesh.wgsl:31`. CPU oracle intentionally differs at `raster.cljc:237` (positive direction) and `:287` (un-linearized Ks) — both are the spec's own P0-4 defects, to be fixed in raster, not the GPU. Probe evidence run: `MESH_READBACK lit=[51, 85, 202, 255] shadow=[2, 19, 68, 255]` — blue margin 134 > assert 40 (`headless_readback.rs:521`), tint lit B 202 > R 51+60 and > G 85+30 (`:522-525`). Hemisphere separation is real, not a wash. | PASS |
| 2 | MESH_LIT cfg: §5.1 bytes 9–11, Packed12F vertex layout, u32 indices, cache keys cover depth/sample kind | `context.rs:420-441` selects embedded `mesh.wgsl` for kind 2/3 when no WGSL appended, resolving `color_format 0` to the surface and substituting `srgb(result)` only for UNORM targets 1/2 (`:432-439`); `lib.rs:193` permits empty WGSL only for kinds 2\|3. Depth: `context.rs:590-604` `b[9]==1` → `Depth24Plus`, `b[10]&1` → `LessEqual`, `b[10]&2` → write (all four §5.1 combinations expressible). Vertex: `context.rs:443-447` stride 48, attrs `Float32x3\|2\|3\|4` at 0/12/20/32 = pos/uv/normal/color, matching `packing.cljc` vertex order (`earth_moon_mac_test.cljc:86-108` invariant test). Index: demo binds `:fmt 1` (`earth_moon_mac.cljc:104`) → `wgpu::IndexFormat::Uint32` (`replay.rs:266-270`). Demo cache key (`earth_moon_mac.jolt:44-49`) is `[format [lighting depth-test depth-write]]`; `texture_sample_kind`/`depth_attachment` are constant here (N6). | PASS |
| 3 | BIND_LIGHTS: `48+count*48` payload, align-up stride to `min_storage_buffer_offset_alignment`, packing field order verbatim, no 8-light cap | Client `earth_moon_mac.cljc:31-44` emits header `[cx cy cz n \| Ks \| shininess \| Ke \| lit]` + 12 floats/light; `:59-73` pads each segment to `align-up(size, min_storage_buffer_offset_alignment)`, records aligned byte offsets, uploads once per frame, and refuses when `size > max_storage_buffer_binding_size` (`:67`). Server binds exactly `48 + count*48` (`replay.rs:274-285`) and WGSL indexes `lighting.lights[i]` from header count (`mesh.wgsl:30`). Order matches `packing.cljc:52-54` verbatim. No legacy 8 cap: `light-floats` has none, and the test proves 11 lights → header count 11 and `12+12*11` floats (`earth_moon_mac_test.cljc:110-123`, passing). | PASS (server hardening N1) |
| 4 | Uniform header order + per-draw immutable dynamic offsets | `earth_moon_mac.cljc:31-44` order camera-pos → lightCount → Ks → shininess → Ke → lightingEnabled, identical to `packing.cljc:52-54`; `:59-73` packs `packing/packed-vertex-uniforms` (48 f32 = 192 B) into a distinct slot per draw padded to `align-up(192, min_uniform_buffer_offset_alignment)`; `:105` emits each draw's `arena-offset`; binding size is exactly 192 (`context.rs:495`), one `write_buffer` before submit. No draw can observe another's write. | PASS |
| 5 | DRAW_INDEXED: u32 indices + §5.6 bounds arithmetic | u32 confirmed (`earth_moon_mac.cljc:104`, `replay.rs:266-270`) and `draw_indexed(first..end, vertex_offset, 0..instance)` at `replay.rs:332-338`. The explicit `offset+(first+count)*stride <= size` arithmetic is not written in replay; wgpu's index-range validation runs inside the pushed validation scope, so an overrun fails closed with `-7`. Client counts match realized index buffers (`earth_moon_mac_test.cljc:146-171`). | PASS (N2) |
| 6 | Procedural textures deterministic; write-texture extent; sampler §5.4 | `earth_moon_mac.cljc:11-27` is pure `x,y` arithmetic (`m/msin`/`m/mcos`, integer noise, `ring-darkness`), no time/global state; test re-realizes each kind twice and compares bytes, asserts `128·64·4` length and opaque alpha (`earth_moon_mac_test.cljc:72-84`, passing). `write_texture` writes the full mip extent with row pitch `w·pixel` and `rows_per_image=h` (`lib.rs:204-213`); demo uses mip 0 at full size (`earth_moon_mac.jolt:35-36`). Sampler is mag/min linear with clamp defaults per §5.4 (`earth_moon_mac.jolt:38-39`; descriptor validation `lib.rs:178-186`). | PASS |
| 7 | `validation.cljc` `:jolt` branch: justified, minimal, no test weakening | `src/cljc/dao/postgraphics/validation.cljc:20-23`: three-line reader branch with a two-line rationale; `(zero? (- x x))` is correct on Chez — finite ⇒ exact 0, NaN and ±∞ ⇒ NaN ⇒ `zero?` false. Pure addition, no existing branch or test altered. | PASS |
| 8 | Demo resource discipline: realization cache, monotonic ids, post-ack reuse, event drain, teardown; non-trivial pixel assertions | Monotonic ids `earth_moon_mac.jolt:12-15`; textures realized once `:31-41`; vertex buffers grow geometrically and the old id is destroyed only after the prior request presented (synchronous `submit-present!` `:51-82`); mesh/index cache `:88-96`; every submit drains `poll!` and requires the matching `:wgpu/frame-presented` `:68-72`; teardown context/stream/textures/window at `:160-162,180-181`. Pixel oracle classifies visible normals with the same negated convention (`earth_moon_mac.cljc:125-144`) and requires both a lit/shadow gap and blue tint (`:146-162`); live run printed `lit=[19.57 41.83 72.13] shadow=[0.32 2.09 15.02] hemisphere=PASS texture-tint=PASS`. | PASS |
| 9 | Reviewer-run gates | `cargo test --locked` → 7 unit + 8 integration pass; `bb build:jolt-wgpu` → exit 0; `bb demo:earth-moon-mac --frames 60 --auto-close` → exit 0, 60/60 presented, pixel PASS; extra JVM unit run → 7 tests / 57 assertions, 0 failures. Transcript below. | PASS |
| 10 | Accepted items not re-flagged | Procedural textures (documented substitution), avg-present-ms (74.4 ms observed on spheres; perf tuning deferred), pre-existing `yang.clojure-float-kind-test` failure (JVM, unrelated, not run/needed here). | ACCEPTED |

## Gate transcript (reviewer-run on this worktree)

Env: `. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh`
(`JOLT_HOME=/Users/sto/workspace/datomworld/build/tools/jolt`, plus `JOLT_CHEZ`,
`JOLT_GAMBIT`, `JOLT_PATCHES`); the worktree has no `build/tools/jolt-env.sh`.

```
$ cd native/jolt-wgpu && cargo test --locked
running 7 tests
test result: ok. 7 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out
     Running probes/headless_readback.rs
running 8 tests
test abi_and_headless_readback ... ok
test result: ok. 8 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.05s

$ cargo test --locked --test headless_readback -- --nocapture   # evidence run
W0A_CHECK {"check":"validator_structure","status":"pass","cases":274,"accepted":2,"rejected":272}
W0A_CHECK {"check":"dynamic_uniform_offset","status":"pass","cases":1}
W0A_CHECK {"check":"view_ranges_and_depth_poisoning","status":"pass","cases":7}
MESH_READBACK lit=[51, 85, 202, 255] shadow=[2, 19, 68, 255] hemisphere=PASS texture-tint=PASS
W0A_CHECK {"check":"lit_textured_indexed_sphere","status":"pass","cases":2}
test result: ok. 8 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out

$ bb build:jolt-wgpu
    Finished `release` profile [optimized] target(s) in 0.04s   (x3: prod, demo, prod restore)
BUILD_EXIT=0

$ bb demo:earth-moon-mac --frames 60 --auto-close
LAYOUT PASS actual= 1
EARTH_MOON_READBACK tick=0 lit=[19.565217391304348 41.82608695652174 72.1304347826087] shadow=[0.32293986636971045 2.091314031180401 15.022271714922049] hemisphere=PASS texture-tint=PASS
EARTH_MOON_MAC frames=60 presented=60 occluded=0 avg-present-ms=74.4 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=procedural
DEMO_EXIT=0

$ clojure -M:test -n datomworld.demo.earth-moon-mac-test
Testing datomworld.demo.earth-moon-mac-test
Ran 7 tests containing 57 assertions.
0 failures, 0 errors.
CLJTEST_EXIT=0
```

`git diff --check` is clean; the working tree is exactly the nine declared files (5 modified,
4 untracked), HEAD `19461132`.

## Non-blocking observations (ledger only)

1. **Server bind validation is weaker than §5.6 (pre-existing).** `replay.rs:274-285`
   checks only `offset+size <= buffer.size()`; it does not enforce
   `offset % min_{uniform,storage}_buffer_offset_alignment = 0`, UNIFORM/STORAGE usage, or
   `BIND_LIGHTS.count == header.lightCount`. The client (`earth_moon_mac.cljc:59-73`)
   satisfies all of these, and this code predates the slice (not in the diff). Recommend a
   follow-up hardening of the Phase-2 semantic pass.
2. **DRAW_INDEXED range arithmetic is implicit (pre-existing).** `replay.rs:332-338` relies
   on wgpu's own index-range validation inside the error scope rather than the explicit
   §5.6 `offset+(first+count)*stride` check. Fail-closed today; same follow-up as (1).
3. **Built-in WGSL fallback is an unstated native convention.** `context.rs:421-441` +
   `lib.rs:193` let kinds 2/3 omit WGSL; the embedded shader is color-only, so
   `texture_sample_kind = 1` on kind 2/3 would fail shader/layout creation. Document the
   fallback (or reject sample-kind 1 with empty source).
4. **Light layout is duplicated.** `earth_moon_mac.cljc:31-44` re-implements the §5.3 light
   records rather than extending `packing/packed-lighting-block` (still 8-capped at
   `packing.cljc:22`). Correct and unit-tested, but two copies of one byte contract can
   drift; a shared non-truncating packer would be safer.
5. **Missing camera-pos default.** `earth_moon_mac.cljc:35` concatenates `(:camera-pos draw)`
   with no `[0 0 0]` fallback (unlike `packing.cljc`, which uses `(or … [0 0 0])`); a nil
   would silently drop three header floats. Current draws always carry it.
6. **Demo pipeline cache key omits two §5.1 fields.** `earth_moon_mac.jolt:44-49` keys on
   format + lighting + depth-test + depth-write; `texture_sample_kind` and
   `depth_attachment` are absent but constant in this demo. No behavioral effect here.
7. **Mesh resources keyed only by texture kind.** `earth_moon_mac.jolt:88-96` would let two
   draws sharing a texture `:key` overwrite each other's vertex/index ids. The scene has one
   draw per kind; fragile if reused.
8. **Unit test not on the jolt seat.** `earth_moon_mac_test.cljc:12-22` has no `:jolt`
   branch for `:f32-bits`, and the namespace is not registered in any `test:jolt-*` task.
   The encoder is therefore unit-tested on JVM/Node/Dart (I ran JVM: green), while the Chez
   encoding is only exercised end-to-end by the demo run.
9. **Comment placement.** `headless_readback.rs:286-287`'s new comment about running the
   mesh probe "after the legacy resize assertions below" sits above the out-of-range-mip
   assertions; the call itself is at `:357-359`. Cosmetic.

## Post-approval action

This file is the review deliverable; **no source/worktree edits and no commit/merge were
performed**. Commit + merge is the orchestrator's action.
