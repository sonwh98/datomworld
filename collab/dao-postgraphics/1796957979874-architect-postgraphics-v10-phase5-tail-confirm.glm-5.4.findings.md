<!-- Promoted from the glm-5.4 stdout log by the orchestrator. Role: Architect. Subject: Phase 5 head 3932e691 tail confirmation. -->
Completed-GMT: 2026-12-11 03:07:16 GMT
Completed-Local: 2026-12-11 10:07:16 Asia/Ho_Chi_Minh (+07)

## 1. F1: confirmed

- **The fix is in.** `win32_demo.rs:723-725` now encodes the sun as `[-0.4, 0.7, 0.9]`. The comment at `:718` reads "surface-to-light direction", and the header at `:1` says 22-symbol.
- **It matches the verified paths.** That is the scene's own vector (`earth_moon_scene.cljc:151`) and what the shared Jolt encoder now packs (`earth_moon_mac.cljc:46`). No source at `3932e691` negates a light direction any more.
- **This is by inspection.** The Win32 demo is a live-window binary with no pixel oracle. The Windows native run compiles it but does not render it.

## 2. F2: the convention is ratified; the markers are accurate where placed, but not complete

The v10 §6 paragraph (`dao.postgraphics.v10.md:245`) states the decision correctly: `:direction` is the surface-to-light vector used as authored, and `:material/specular` is used as authored. All four implementations do this; Flutter does it through the shared raster (`flutter/canvas.cljd:121`).

Markers exist at the three places I named first: `v4.md:272`, `wgpu.md:93` and `flutter.md:1048`. The old convention still appears unmarked in six other places, and three of those are instructions:

| Severity | file:line | What it still says | Correction |
|---|---|---|---|
| MINOR | `dao.postgraphics.wgpu.md:458` | §6.2 authoring requirement: "negated `-normalize(direction)` diffuse; `:material/specular` linearized from sRGB". | Mark both clauses superseded. Normal renormalization is unaffected. |
| MINOR | `dao.postgraphics.wgpu.md:574` | P0-4: raster "oracle fixes … (directional sign → black on the aligned probe, non-white specular, equal-depth `<=` pass)". | Mark the first two superseded. Keep the equal-depth item. |
| MINOR | `dao.postgraphics.wgpu.md:94` | "Fix `raster.cljc` … (directional-light sign, non-white specular color, equal-depth pass)". | Same. |
| MINOR | `dao.postgraphics.v10.md:245` | Over-supersedes. It retires "sRGB treatment of `:material/*`" and lists only light `:color` and `:fill` as linearized. `:material/emissive` is still sRGB-linearized everywhere (`mesh.wgsl:43`, `raster.cljc`, `wgsl.cljs`). | Narrow it to `:material/specular`. Add `:material/emissive` to the linearized list. |
| NIT | `dao.postgraphics.wgpu.md:93` | "Only the strict `<` depth-comparison item … remains historical context." That is the one item the decision did not touch. | Say it is unaffected and still stands. |
| NIT | `dao.postgraphics.wgpu.md:436` | Reuse table: direction sign and specular colour space "deviate from v4". | Now inverted; mark it. |
| NIT | `v4.md:294-295`, `flutter.md:1031`, `v5.md:38` | `:material/*` as an sRGB input; `ks = sRgbToLin(specular)`; the same P0 listing. | Same marker. |

In the same v10 paragraph, "the specular scalar" should read "the specular colour"; `:material/specular` is a vector.

**Canvas2D row: right.**
- `canvas.cljs:44` sets `:mesh-3d-lit true`, the software raster lights meshes, and Flutter's map agrees.
- Recording it settles the intent question I raised.
- It is a §6 bullet (`v10.md:246`), not a §2.5 table row. That is consistent with how the other mesh capabilities were recorded this round, so it is fine.
- No test pins it.

**Status line.** `v10.md:3` already calls Revision 7 Architect-approved. That was not true when it was committed; it is true from this sign-off.

**The commit itself.** It holds the 29 files I reviewed in round 2, with the same line counts and the key lines spot-checked, plus the five F1/F2 files. The `.jolt/cpcache` files are not in it, and `git diff --check` is clean. I took the Dart, Linux, Windows and Mac demo results as given; I found no local logs for them.

## 3. Verdict

**SIGN-OFF.** `3932e691` is cleared for merge to `master`.

The seven doc items above do not hold the merge. The code is right, v10 records the decision, and the readbacks and `raster_test` would fail any attempt to bring the negation back. Land them in one doc-only commit; that needs no re-review from me.

One unrelated leftover: `docs/demo/mac-terminal.md:4,139,146` still say eighteen-symbol ABI. That is older drift, not from this round.

Notes for this round are in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cosmic-teapot.md`.
