Completed-GMT: 2026-12-10 15:30:04 GMT
Completed-Local: 2026-12-10 22:30:04 Asia/Ho_Chi_Minh (+07)

## 1. Verdict

**APPROVED WITH CONDITIONS.** §5.1 and §5.2 are implemented faithfully, and I found no BLOCKER or MAJOR. Commit on `feat/postgraphics-v10-phase4` is authorized.

This was a read-only review. I took the orchestrator's suite counts as given, re-ran `git diff --check` and `cljstyle check` (both exit 0), and ran small read-only probes of the layout and halo math against the working tree. The follow-up list is in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cached-wozniak.md`.

## 2. Findings

BLOCKER: none. MAJOR: none.

MINOR | (condition C1) | ClojureDart has not run. Phase 4 rewrites the Flutter text painter in `flutter.cljd` and adds a deftest in `flutter_test.cljd`. | After commit and push, run `bb test:sub:cljd dao.postgraphics` on jupiter before Phase 5 starts. Leave the two untracked `.jolt/cpcache/*.edn` files out of the commit.

MINOR | `src/cljc/dao/postgraphics/lowering.cljc:565` | The whole atlas is validated for every `:draw/text` op on every lowering pass. Measured on the JVM per frame:

| Atlas size | Text ops | Time |
| --- | --- | --- |
| 1,000 glyphs | 50 | 86 ms |
| 5,000 glyphs | 100 | 271 ms |
| 20,000 glyphs | 200 | 1.57 s |

| Validate once per `[:atlas/id :atlas/generation]`.

MINOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1507` | Layout-1 hosts route text through the kind-1 image shader (`texel * color`). That is right for the embedded white-RGB atlas, but a custom `:alpha` atlas with dark RGB renders black, and nothing refuses it. | Refuse non-embedded atlases on layout-1 hosts, or document the restriction.

MINOR | `src/cljs/dao/postgraphics/web/gpu/resources.cljs:428` | WebGPU refuses GPU-atlas text (`[:atlas id gen]`) in the middle of encoding, after earlier draws are already encoded, rather than through the whole-frame predicate. | Add the check to `present-frame!` next to `frame-supported?`.

MINOR | `src/cljs/dao/postgraphics/web/canvas.cljs:333` | Canvas2D and Flutter draw text with system fonts. A custom `:alpha` atlas supplies metrics but its glyphs are ignored, with no refusal. | Document this, or refuse custom atlases on those backends.

NIT | `src/cljc/dao/postgraphics/font.cljc:623` | `layout-text-runs` stops at a glyph that resolves to nil. This is unreachable for validated atlases, but `path-glyph-placements` skips such glyphs instead. | Skip, for symmetry.

NIT | `src/cljc/dao/postgraphics/font.cljc:664` | The spec's literal floor maps 0.29, 0.57 and 1.13 px one step down (0.28, 0.56, 1.12). The error is always under 0.01 px and never exceeds the request. | Add a half-step epsilon, or record the behaviour in the spec.

NIT | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1495` | Any texture map under the default atlas identity is given the `:font-atlas` cache key, so a custom map there would collide with the embedded atlas. | Only assign that key to the embedded bytes.

NIT | (verification) | The Jolt run omitted `font-test`, and `wgpu_dispatch_check.jolt` has no portable-encoded halo frame. Carried from Phase 3: buffer growth for dynamic content, and no real-browser WebGPU run. | Add both to the next lane run.

## 3. Confirmation

- **§5.1 atlas snapshot and text layout: implemented.**
  - Validation covers every snapshot key, requires `:atlas/kind :msdf` when `:halo-width` is above 0, and rejects malformed glyphs, paths and offsets.
  - `:path` semantics hold: zero-length segments are skipped, a zero-length path falls back to horizontal, and glyphs are clipped by anchor.
  - The geometry cache key has exactly the 14 elements the spec lists. (Your prompt says 17; the spec lists 14.) My probes found no baked input missing from it.
- **§5.2 halo math: matches the spec formulas.**
  - Probes confirm empty-glyph skipping, the perpendicular edge scales under shear, and the 0.01 px floor.
  - A halo of 1.0 px at scale 1 and under scale 2 with `:glyphs-transform?` both give one screen pixel of padding (one texel, then half a texel).
  - The halo clamps at the padding limit.
- **Shader branches:** `fs_glyph` in `ui.wgsl` and the web `glyph-2d` match the spec's alpha, msdf and fill-over-halo branches. With `halo_w == 0` the arithmetic is the same expression as before, so it is bit-identical.
- **§7 Phase 4 coverage:** every named assertion has a test, across `font_test`, the renderer tests, the web tests and the Metal probe (11 cases, tolerance 2/255).
- **Tri-host portability:** holds by inspection. There is no `case` on sets, new reader conditionals are `:cljd`-first, and no new `sort-by` was added. Green on JVM (318 tests), CLJS (380 tests), Jolt (194 tests) and Rust (67 per profile). Dart has not run.
- **Commit:** authorized on `feat/postgraphics-v10-phase4`, with the two cache files left unstaged.
- **Phase 5:** may start once C1 is green on jupiter.
