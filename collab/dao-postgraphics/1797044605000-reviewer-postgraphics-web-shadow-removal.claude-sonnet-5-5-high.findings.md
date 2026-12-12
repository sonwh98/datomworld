I'll start with the diff and the author's reports. This review is read-only.
# Review: removal of the dormant browser shadow pipeline

**Verdict: APPROVED.** No blockers or majors. Two stale-citation MINORs and a few NITs are worth a follow-up, and none of them block landing.

I read `git diff` at `f6727d54`, traced callers at the baseline commit with `git grep`, and read the surrounding source. I ran nothing: no tests, no builds, no shader byte comparison.

## 1. Completeness
- Nothing is left that is dead and browser-shadow related. A grep for `dummy-depth`, `:shadow?`, `shadow-uniforms`, `shadow-bind-group`, `shadow-declarations` and `camera-view-matrix` over `src`, `test` and `dev` finds only the shared `math.cljc` `camera-view-matrix`. Native and lowering still use that one.
- The remaining `shadow` strings in `src/cljs` are as expected:
  - the `:mesh-3d-shadowed false` maps in `canvas.cljs:47` and `gpu.cljs:43`;
  - two strings inside emitted shader text, `wgsl.cljs:212` (a comment) and `:596` (the glyph `Parameters.shadow` member).
- Every removed definition was reachable only from the shadow path at `f6727d54`:
  - `shadow-uniforms` and `shadow-bind-group!` had one caller, `encode-mesh!`, behind `(when shadow? …)`.
  - `draw.cljs`'s private `camera-view-matrix` had one caller, the `shadow-uniforms` upload.
  - `res/dummy-depth!` had one caller, `shadow-bind-group!` (draw.cljs:357).
  - The `:dummy-depth` state key was written only by `dummy-depth!`, so removing its three cache references in `device.cljs` is safe.
  - `shadow-declarations` and the `SHADOW_VISIBILITY` token were reached only when `shadow?` was true.
- Dropping the `:shadow?` plan key is safe. `dispatch` produced it only for `:mesh`. `encode-mesh!` overwrote it. The `:line-3d` family never carried it. Nothing else reads it.

## 2. Key-shape change
- **Producers.** There are exactly two producers of `[:mesh …]` modules, both in `pipeline.cljs`: the `:else` fragment branch (`:544`) and the depth-only vertex fallback (`:547`). Both now emit `[:mesh encode depth-source?]`. No other producer exists at baseline, and no test constructs one (`git grep` of `test/dao/postgraphics`).
- **Consumers.** There are two consumers. `wgsl/source` (`wgsl.cljs:663-667`) takes `(= 3 (count module))` and calls `(mesh (nth 1) (nth 2))`. `res/module!` (`resources.cljs:418-423`) caches under the opaque key. Both agree on the new shape.
- **Fallback rewrite.** `(get fragment :module [:mesh :linear false])` is equivalent to the old `(:module (or fragment {…}))`. A nil fragment gives the default. A non-nil fragment always has a `:module`.
- **Semantics unchanged.** For every non-shadow draw, the old key `[:mesh enc false ds]` and the new `[:mesh enc ds]` select the same source, and the old key's `shadow?` slot was false for every reachable draw. The pipeline-cache key is the whole descriptor, so it changes consistently with the module slot. The author's 48-descriptor comparison matches what I see.
- **Stricter `source`.** The new `(= 3 (count module))` guard makes a stale 4-element key throw "Unknown shader module" instead of being silently accepted. That is the right behaviour, and nothing produces 4-element keys.
- **Mesh shader text.** `\\n` in the diff is a single `\n` escape in the file (the diff was JSON-escaped). It restores the old `"     " + "" + "\n     let Kd"` bytes, so the mesh fragment is unchanged for every non-shadow variant. I checked this by reading the string, not by executing it.

## 3. Refusals
- `frame-supported?`, both capability maps (`canvas.cljs:47`, `gpu.cljs:43`) and `wgpu_renderer.cljc` are outside the six-file diff, so nothing in them changed.
- `submit-webgpu!` (`gpu.cljs:339-341`) preflights `frame-supported?` and rejects before any device or encoder work. `encode-draw!` is reached only through `encode-pass!` after that. `web.cljs:170` and `canvas.cljs:451` also call `frame-supported?`. I found no other route to `encode-draw!`.
- `phase5-shadow-materials-refuse-before-webgpu-submit` (`gpu_test.cljs:652`) still pins the refusal.
- One behaviour change, in an unreachable path: a shadowed op that somehow bypassed the preflight would now render unshadowed instead of shadowed. The preflight is now the only guard. I rate this acceptable and recorded it as NIT 1, not a defect.

## 4. Doc line
- `v10.md:256` is accurate. It says shadows are native-only, WebGPU advertises `false`, the pipeline was removed on 2026-12-12, and future browser shadows need a new slice. It matches the code.
- Two nearby line citations are now stale (MINOR 1 and 2 below).

## Findings

**MINOR 1 — `docs/design/dao.postgraphics.v10.md:257` cites the wrong lines.**
- The line cites `web/wgsl.cljs:176–178`. At baseline that was the `vs_main` `out.position = u.mvp …` line (`:178`). This slice removed 6 comment lines above it, so the line is now `wgsl.cljs:171`.
- The doc file is already in the diff.
- Fix: cite `wgsl.cljs:169–171`.

**MINOR 2 — `docs/agents/known-gaps.md:602` is still an open "pending an owner decision" row.**
- The row says the browser shadow pipeline is "unreachable, pending an owner decision (port … or delete)". The decision is now made and the doc line says "removed".
- This file is outside the six allowed files.
- Fix: close the row, or reword it to "removed 2026-12-12, native-only", as a follow-up or an owner-approved seventh file.

**MINOR 3 — `docs/agents/known-gaps.md:611` cites `web/wgsl.cljs:286-288`.**
- That was the unlit early return at baseline. This slice moved it to `wgsl.cljs:188-190`.
- Fix: update the citation. It could go in the same follow-up as MINOR 2.

**NIT 1 — The preflight is now the only barrier against shadowed ops** (`gpu/draw.cljs encode-mesh!`).
- It is the same barrier as before for every reachable path. If you want defence in depth, a `(when (:shadow/source op) (throw …))` assertion would cost one line. I don't require it.

**NIT 2 — Dead but byte-pinned shader residue** (`wgsl.cljs:190-191`, `:212-217`).
- `var visibility = 1.0` is never reassigned. The `firstDirectional` / `mask` plumbing and the "Cascaded shadow visibility…" comment remain. The author documented this as deliberate, because removing it changes shader bytes. Clean it in a later shader-bytes slice if wanted.
- The `\\n` trick at `:191`, with its preceding comment, is understandable but unusual.

**NIT 3 — The `draw.cljs` header docstring has an odd line wrap** (`draw.cljs:5`: "meshes, 3D lines and" followed by "the revisioned post kernels"). This is cosmetic.

**NIT 4 — No retained test pins the mesh-shader bytes or the key shape.**
- The author's byte-identity and 48-descriptor checks were ad hoc and are not kept. The existing suites cover this behaviourally. I don't ask for a new test.

## What I could not check
- Byte-identity of the non-shadow shaders, because I executed no code.
- clj-kondo, cljstyle, the 421-test CLJS lane and the 55-test headless Chrome run. I rely on the author's and orchestrator's reports. `git diff --check` is clean.
- The three author round reports. I verified the claims directly from the diff and the baseline source instead.


---
Session-ID: agy claude-sonnet-5-5-high conversation 4c26fc15-9a7b-4567-9ca2-90f4f02ec922
