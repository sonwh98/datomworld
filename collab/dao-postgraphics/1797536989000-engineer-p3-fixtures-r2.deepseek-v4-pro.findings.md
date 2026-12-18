Completed-GMT: 2026-12-17 20:32:30 GMT
Completed-Local: 2026-12-18 03:32:30 +07 (Indochina Time)
Coding-Agent: deepseek-v4-pro
Session-ID: 1797536989000-engineer-p3-fixtures-r2
Prior-Run: glm-5.4 (weekly quota 429 mid-run; resumed by state, not silently restarted)

# Engineer P3 fixtures r2 — completion report (resumed by state)

## 1. Resume-by-state audit (what was banked, what this round added)

Banked by the interrupted glm-5.4 run and **verified, not duplicated**:

- Workload B glTF tree — `test/fixtures/postgraphics/v11/p3/gltf/`: asset
  (fox.gltf.edn, fox.bin, 6 textures), semantic (12 EDNs + studio-probe),
  golden (joints/skin/pose), negatives (misaligned pair, cycle-prototype),
  manifest.edn.
- Tools `tools/p3-fixtures/`: prepare.clj + lib/{binr,binw,common,fox,gltf,
  golden,semantic,build,verify,verify_gltf,video}.clj.

SHA-256 audit before/after this round's rebuild: all 27 glTF data files are
byte-identical to the banked state. Exactly two glTF files changed, both
recorded fixes (§4): `gltf/manifest.edn` (tool block) and
`gltf/negative/misaligned-buffer.edn` (bounds).

Written by this round:

- Workload C video tree — `test/fixtures/postgraphics/v11/p3/video/`:
  146 files + manifest, 2,518,362 bytes.
- Finished `tools/p3-fixtures/lib/build_video.clj` (was half-written, not
  wired into prepare.clj, not in the banked tool inventory).
- New `tools/p3-fixtures/lib/verify_video.clj` (independent plane decode +
  rules).
- New required entry point `tools/p3-fixtures/validate.clj`.
- Wired video into `build.clj`/`prepare.clj`: one entry builds both
  workloads; two consecutive runs write the same bytes.

## 2. Deliverables

1. **Workload C video fixtures** — DONE. 11 sample sets, 36 frames, every
   frame an EDN sample descriptor with the exact seven §3.3:236 keys
   (`:extent :primaries :matrix :transfer :range :chroma-siting :alpha`);
   predecoded little-endian plane files (NV12 luma R8unorm + interleaved
   RG8unorm chroma; P010 luma/chroma R16uint, 10-bit codes in the high bits,
   six low bits zero; alpha R8/R16 straight); BT.709 + BT.2020, SDR + PQ +
   HLG, limited + full range, left/center/top-left siting, straight and
   premultiplied alpha cases; per-set golden `linear.bin` (all frames,
   working-space premultiplied linear RGBA f32) and SDR `encoded.bin`
   (sRGB-encoded RGBA8, the visible pixels); matched external-import files
   (`external-rgb-srgb8.bin`, `external-rgb-srgb8-premultiplied.bin`,
   `external-rgb-pq16f.bin`, `external-rgb-linear16f.bin`,
   `external-rgb-linear16f-premultiplied.bin`) with per-sample match stats;
   `media/colour-facts.edn` (the media contributor's schema), `media/stream.edn`,
   `media/variants.edn`, `world/stage.edn` (the one authored scene: YUV
   picture + fox-hangar portal + overlapping HUD, v11 §9:536), `switch-pairs.edn`
   (SDR/HDR switches sharing one authored scene), and the deliberate negative
   `negative/wrong-chroma-siting.edn`.
2. **Loader-free validator** — DONE. `tools/p3-fixtures/validate.clj` loads
   every fixture of both workloads with plain byte reads + `clojure.edn`
   (no importer/decoder/store), reproduces every hash, checks extents against
   declared element counts, re-decodes the goldens from the planes with an
   independent implementation that reads its constants from the fixtures'
   own colour-facts, and prints a summary table. Exit code 0/1. Output is
   §6, verbatim.
3. **Manifests** — DONE. Both `manifest.edn` files carry canonical-bytes +
   BLAKE3 addresses for every file, the pinned preparation-tool revision and
   inventory, readable aliases, golden outputs and the negatives. The video
   manifest lists the SDR/HDR switch pairs and the wrong-chroma-siting
   negative (admission must refuse).
4. **Findings** — this file.

## 3. Workload C shape (what the new tree holds)

- `media/colour-facts.edn` — :hash/media-schema: primaries, RGB/XYZ and
  linear-between matrices, YCbCr matrices, transfer constants (sRGB/PQ/HLG),
  ranges, chroma-siting offsets, storage layouts, the conversion step order,
  proposed tolerances.
- `media/stream.edn`, `media/variants.edn`, `world/stage.edn`,
  `switch-pairs.edn` — stream, provider-delivery variants, the one authored
  stage World, and the two SDR/HDR switch pairs (frames 0 and 3 of the
  SDR-range scene under NV12-SDR vs P010-PQ/HLG).
- `sets/<set>/f<i>.sample.edn` — one descriptor per frame: id, PTS (index *
  3003 on the 90 kHz clock), plane files with formats/extents/strides,
  the §3.3 descriptor, delivered/completed/remaining conversion steps,
  golden buffer offsets, and per-variant external-import match statistics.
- `sets/<set>/f<i>-{luma,chroma,alpha}.bin` — the predecoded planes
  (stride-padded where declared).
- `sets/<set>/linear.bin` (+ `encoded.bin` for SDR sets) and
  `sets/<set>/external-<variant>.bin` — goldens and modelled imports.
- `negative/wrong-chroma-siting.edn` — the true descriptor of
  nv12-bt709-sdr/f0 with a claimed `:chroma-siting :center` over planes
  encoded at `:left`; consequence max-encoded-delta 69, 504 pixels
  differing; `:expected {:admission :refuse :reason :chroma-siting-claim}`.

Sets: nv12-bt709-sdr (4), nv12-bt709-sdr-full (3), p010-bt709-sdr-padded (3,
stride-align 256), p010-bt2020-pq-a (4), p010-bt2020-hlg-a (4),
p010-bt2020-pq-b (3), p010-bt2020-hlg-b (3), nv12-bt2020-pq-b (3),
nv12-bt2020-hlg-b (3), nv12-bt709-sdr-alpha (3, a8 straight),
p010-bt2020-hlg-alpha (3, a16 straight).

## 4. Fixes to prior-round files (recorded, each demonstrated by a run)

1. `tools/p3-fixtures/lib/video.clj` — `encoded-bytes` flattened pixel
   vectors one level too shallow, feeding vectors to the byte encoder;
   fixed to double mapcat. `(partial clamp 0.0 1.0)` filled clamp's first
   two args (signature `clamp x lo hi`), so every sRGB-encoded byte was 255
   (white) at both sites (`encoded`, `delivered-pixel`); fixed to
   `#(clamp % 0.0 1.0)`.
2. `tools/p3-fixtures/lib/build_video.clj` — was never loaded by prepare.clj
   and absent from the banked tool inventory; `sample`'s `:golden` was a
   syntactically broken placeholder; `write-goldens`' initial entry was not
   wrapped (files mixed a flat entry with vector entries) and its
   alias/size destructure had one underscore too many; `(filter #(% 3) …)`
   invoked entries as functions. Finished the file (repaired `sample` with
   golden file/offset/length; added the directory build and the manifest
   value) and wired it into prepare.clj and build.clj. The sample's plane
   entries now also carry `:interleave`.
3. `tools/p3-fixtures/lib/golden.clj` — the misaligned negative declared the
   true triangle bounds while the misaligned read yields different values,
   so two rules fired although the negative's own `:expected` claims the
   alignment defect alone. `:min`/`:max` now declare the misread values;
   exactly `:accessor-misaligned` fires.
4. `tools/p3-fixtures/lib/verify.clj` — `slurp-edn`: clojure.edn refuses the
   generated `;;` comment headers; strip comment lines before reading.
5. `tools/p3-fixtures/lib/verify_gltf.clj` — `:accessor-bounds` compared
   declared vs read with `=`; the §2.1 normalization writes integral doubles
   as integers while the reader answers doubles (0 vs 0.0), so an integral
   bound can never match. Compare numeric values (`mapv double`).
6. `test/fixtures/postgraphics/v11/p3/gltf/manifest.edn` — the banked
   manifest pinned a tool inventory from before `lib/build_video.clj`
   existed and named a validator that did not exist. Regenerated by the
   unchanged glTF build; every source address and every other key is
   byte-identical to the banked manifest (proved by the §1 SHA-256 audit).
7. The wrong-chroma-siting negative moved from frame 2 to frame 0: frame 2
   (the checker at the chroma Nyquist frequency) is siting-insensitive —
   every chroma sample is the same mean, so no wrong claim is visible there
   (measured consequence 0/0/0). Frame 0 (colour bars, hard edges) shows
   max-encoded-delta 69 over 504 differing pixels.

## 5. Inventory (path | purpose | size | digest)

Workload B — gltf (manifest :segment/blake3-543da8545c78ef4a9c4f323f33a390a0a7b02b4748c38b1163061e6cc55a71ba; tool revision :segment/blake3-5312dee86af43027d375879fa1bd3a8e3a787c158fb1845a0cbbcd38134426ca)

| path | purpose | size | digest |
|---|---|---:|---|
| gltf / asset/fox.bin | The glTF asset's buffer 0: every vertex, index, morph, inverse-bind and animation bufferView, little-endian | 163272 | 2ab67fe0d63e7838cf7bb465d67aca10733cf779a9a90ec952aef81813d8e432 |
| gltf / asset/fox.gltf.edn | The pre-parsed glTF 2.0 document of the synthesized fox | 55784 | 559030eca096ca7fa9d39cc9b43c36e5a75db941190f903765e563eedda8d4e7 |
| gltf / asset/textures/FoxCharmBaseColor.rgba8 | Decoded RGBA8 rows of texture FoxCharmBaseColor | 4 | 28574f348a1db11682e310af0182e5a8aa1bec55fe91587fc2702e7c995b6df4 |
| gltf / asset/textures/FoxCollarBaseColor.rgba8 | Decoded RGBA8 rows of texture FoxCollarBaseColor | 4 | 2738566fc52c941d2cf981ee94f4f7dc6a6457b5c2282f554481b7991f666fb6 |
| gltf / asset/textures/FoxEarInnerBaseColor.rgba8 | Decoded RGBA8 rows of texture FoxEarInnerBaseColor | 4 | 5e94cc4f267848695538356f6403e67f072d8ec66fbe3b67e2a1bfa0f0e9e6eb |
| gltf / asset/textures/FoxEyeBaseColor.rgba8 | Decoded RGBA8 rows of texture FoxEyeBaseColor | 4 | 47fc53ea8c56b922582c9364b94bc319b9e59d17a3f8ddced6a1d5f1745c90b1 |
| gltf / asset/textures/FoxFurBaseColor.rgba8 | Decoded RGBA8 rows of texture FoxFurBaseColor | 16384 | d6ffc3b47d349aa2786d79e6bb2270f4f8cfbdcb7b768cfbfd7e7ad22679a9c4 |
| gltf / asset/textures/FoxFurNormal.rgba8 | Decoded RGBA8 rows of texture FoxFurNormal | 16384 | e1a1571312e9139bf0edc65bfc09b68055a33cb9d9bb14905bedd327baa77158 |
| gltf / asset/textures/FoxFurOcclusionRoughnessMetallic.rgba8 | Decoded RGBA8 rows of texture FoxFurOcclusionRoughnessMetallic | 16384 | 360ada55fb6abf1b674b1220d73afd9dac95dc008f38f832c40090a023836cb1 |
| gltf / golden/joints.bin | CPU reference: every golden entry's joint skin matrices, f64 column-major | 18432 | 573c57c6896ed7b434055932542d2e041322f2a5d8715ce1f8e68d1de89db5a7 |
| gltf / golden/pose.edn | The pose golden: entries, extents, morph weights and proposed tolerances | 4831 | 31f9fac1b4bb3f64a7bed8e1510178ea7154d300da3e08ac8917a6362676a6e0 |
| gltf / golden/skin.bin | CPU reference: every golden entry's posed vertex positions, then unit normals, f32 | 248112 | f313a9e84bb1e899bdf4e31b0e131d168c1b548797cfb1857b4dda5943e03b99 |
| gltf / negative/cycle-prototype.edn | Deliberate negative: an instance whose prototype closure is a cycle | 2590 | 3efbafb7ae4039c9a6d358411401ea9f8948d42f58e605dbbb59b2868421020c |
| gltf / negative/misaligned-buffer.bin | Deliberate negative: the bytes of the misaligned accessor's bufferView | 40 | 3ffeeb5aff95dbb8330438a94224194cac5505df94d3b1418bcface7c41819ce |
| gltf / negative/misaligned-buffer.edn | Deliberate negative: a glTF document whose float accessor is misaligned | 2029 | adac73b5179d1bd8011719ab5c4695e49dde2c4bae440b0195ef3e908625b889 |
| gltf / semantic/bindings.edn | The cross-walk between glTF indices and semantic aliases | 11283 | 422cdb344213e133c2b26406802f153fc743ffc0d9f23180a47123f1497c85a5 |
| gltf / semantic/fields.edn | The semantic field table: one typed view over a buffer per glTF accessor | 69734 | 5bef6316505855b114ea97adbe07c06349675ed1c0b5dc91592e0761d9f9b21e |
| gltf / semantic/images.edn | The decoded images the materials and the environment bind | 5951 | 6b2490bdb0104537dbbcb57d6d135c1c1765d0c0788cf071d56c02b9434f9f16 |
| gltf / semantic/materials.edn | The fox's materials in §3.2 form | 2317 | 3b3135c9902041a84ab59c7f42537ff39c219cc3eadeca9b1532b91d955dba8e |
| gltf / semantic/meshes.edn | The fox's mesh prototypes | 4416 | a669c9f289cb45325de282e8710e8822bb961266b972ff54d10399051ce98c5d |
| gltf / semantic/models.edn | The emissive closure and the custom scattering model | 8880 | b3d17cadb2099a028751cf7a8bfb5ada1455f437c6eac8a42d3142a2430c63a5 |
| gltf / semantic/profile.edn | The semantic profile both Worlds are admitted under | 2217 | 2eb0501f41d5f7a9143958750074ed763e414ba36a85543736493887fc9fa357 |
| gltf / semantic/prototype.edn | The fox as an asset prototype, a World in scoped form | 9136 | 523ec583be8e515c9ca51cb15b0b82b827523ed8e9e40a6642b6ae8201115135 |
| gltf / semantic/rig.edn | The fox's rig: joint hierarchy, bind local TRS and bone segments | 10118 | e3b7260be569f70c6fb21c912fd3db81096cf029519e5a2a124d49a6eff0fbaa |
| gltf / semantic/scene-schema.edn | The scene contributor's schema: handedness, topology, index domain and the per-semantic attribute types | 2610 | 35c81267b4dc39a0d98a99133e30f60e96990d620d1af64383b99219733fee31 |
| gltf / semantic/studio-probe.rgba8 | The hangar environment's 4x2 RGBA8 environment probe | 32 | 24307193b26fc32743c242dc8a9f4ba8d9e6b6519efd5d892520ad859876a13a |
| gltf / semantic/tracks.edn | The two animation clips as tracks over typed key fields | 21255 | 2678d6af37db1eddec32f0eeffa969a73d6fd7eac5085acd0f83e6e63e4c96e5 |
| gltf / semantic/world.edn | The hangar: a World that places the fox prototype | 2289 | 73586c89b5d6d11688f10e57773ab4ff58293a67cbd7ea1b8ecee6b94530d8cd |

Workload C — video (manifest :segment/blake3-ae2e88466b87d002e90a481a9d1862021dea68f0357a17644c040eabeb669dd4; tool revision :segment/blake3-5312dee86af43027d375879fa1bd3a8e3a787c158fb1845a0cbbcd38134426ca)

| path | purpose | size | digest |
|---|---|---:|---|
| video / media/colour-facts.edn | The media contributor's colour schema: every constant the planes and the reference decode rely on | 7937 | cb7467aea7b9b9a9c9d75312bcd4c4359db19031950f2402ff298878cbf4b64c |
| video / media/stream.edn | The media stream every sample belongs to | 395 | 57616016a27ee339785c024ff18570bd88b52a15d3eb738b5e8c45f5ce621807 |
| video / media/variants.edn | The modelled external import variants: what a provider delivers in place of planes | 2411 | 04894a4131976643bb20753733f754da7be2193d5c41aacb3da5d4b528d6c7c8 |
| video / negative/wrong-chroma-siting.edn | Deliberate negative: a sample descriptor claiming the wrong chroma siting | 2075 | 1c037146a1b036778fe67db774fac95a5e32362db724bf8dd0dd543f483f895f |
| video / sets/nv12-bt2020-hlg-b/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 55296 | 55fe1f5cdae3bfb45ed6ecf902e1acf1b078b62f79f3d95456d8a22a09a41e37 |
| video / sets/nv12-bt2020-hlg-b/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set nv12-bt2020-hlg-b | 1152 | e7157bab82862f9e7408f7caf1c25f0e2b950dd82c44ec25c8ab6f766d979012 |
| video / sets/nv12-bt2020-hlg-b/f0-luma.bin | Predecoded luma plane of frame 0 of sample set nv12-bt2020-hlg-b | 2304 | b010dd5ec78f18d10af57deefe13c7c26c4bebd471bb21d72ab1476d77820362 |
| video / sets/nv12-bt2020-hlg-b/f0.sample.edn | Sample descriptor of frame 0 of set nv12-bt2020-hlg-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4112 | b1521d0c9ffc1a2bb4003bf9e96d124e4ec9c25c9897b412e9ac30cb14147eb4 |
| video / sets/nv12-bt2020-hlg-b/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set nv12-bt2020-hlg-b | 1152 | 40be1ab64efa624d15e7bee04b38ac5070dcd566dce7aecdd5a579bb2b4c812c |
| video / sets/nv12-bt2020-hlg-b/f1-luma.bin | Predecoded luma plane of frame 1 of sample set nv12-bt2020-hlg-b | 2304 | be1ececa8bbccc2a13a9aa56cfbd6d42d9ee2baab5d4fc0bc67641e365287191 |
| video / sets/nv12-bt2020-hlg-b/f1.sample.edn | Sample descriptor of frame 1 of set nv12-bt2020-hlg-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4126 | 86dea77d1d9bd7ca3fd4c03e45bd5cb0110db1f5c49143632790f73b53734288 |
| video / sets/nv12-bt2020-hlg-b/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set nv12-bt2020-hlg-b | 1152 | 9884fb18ef833932b5e2e469d5ee1919ccdf6ea2c0cef13298ec3755e54791dd |
| video / sets/nv12-bt2020-hlg-b/f2-luma.bin | Predecoded luma plane of frame 2 of sample set nv12-bt2020-hlg-b | 2304 | fd0c88b3bc74387c651ed7f4167bc473c8d2f91655d6db95a616b409517ff5fe |
| video / sets/nv12-bt2020-hlg-b/f2.sample.edn | Sample descriptor of frame 2 of set nv12-bt2020-hlg-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4128 | e7040532e67ad18e53271820a13586bbbce29dc44013ca4a5d0090bbf37e09ce |
| video / sets/nv12-bt2020-hlg-b/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 110592 | 211cd082b6ecc406fd432d3aca6797ee0fe3f1883803c0e254bfa0868d1ca55c |
| video / sets/nv12-bt2020-pq-b/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 55296 | 7a27508f3e313bb729b1275cc56b603ae2ddbbd3caf3892a92b3ab55fce10c9e |
| video / sets/nv12-bt2020-pq-b/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set nv12-bt2020-pq-b | 1152 | 5472d1849acc062fa88723548aac8be6a689ae3387b8c5a1bf68db8c30083598 |
| video / sets/nv12-bt2020-pq-b/f0-luma.bin | Predecoded luma plane of frame 0 of sample set nv12-bt2020-pq-b | 2304 | da3a1c4fe9c869e414719cf18d9d3a4e77b66dfda3edbec2bcb93b1acf75167f |
| video / sets/nv12-bt2020-pq-b/f0.sample.edn | Sample descriptor of frame 0 of set nv12-bt2020-pq-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4086 | 44201b80c7cb63ef1144a695a46a1d607c612a9efd315a6d48e70f62c1365085 |
| video / sets/nv12-bt2020-pq-b/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set nv12-bt2020-pq-b | 1152 | a6a0baf118bf35e492aa380e72a4c04f5b904ccb08c60ce49703f71f9d962036 |
| video / sets/nv12-bt2020-pq-b/f1-luma.bin | Predecoded luma plane of frame 1 of sample set nv12-bt2020-pq-b | 2304 | e53fa3f2eee4e2633099545086250c53f4808f030f108e6320519a3317f88d0b |
| video / sets/nv12-bt2020-pq-b/f1.sample.edn | Sample descriptor of frame 1 of set nv12-bt2020-pq-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4102 | f517e324f90ca29a60408ea9f5c698d244dd8fa0fcbde611f2974d02b42d3612 |
| video / sets/nv12-bt2020-pq-b/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set nv12-bt2020-pq-b | 1152 | 6d80fd960134c827ca6451fbfda0fe57be423b3d9f498f2623be78c7580fbf1f |
| video / sets/nv12-bt2020-pq-b/f2-luma.bin | Predecoded luma plane of frame 2 of sample set nv12-bt2020-pq-b | 2304 | 2d38df64c74ff0d1eeab7f9f64cf3f3d5dc7af68633aed763abe4f6708210e9e |
| video / sets/nv12-bt2020-pq-b/f2.sample.edn | Sample descriptor of frame 2 of set nv12-bt2020-pq-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4103 | 99a865d9da8efaa577873e7d453016c5d2f4526093b305d95ba94796a82f04a6 |
| video / sets/nv12-bt2020-pq-b/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 110592 | 21347c5426f3e9b5ea296a98f3a001a5ea310fd9d839cb7fc7782f91999cc5d6 |
| video / sets/nv12-bt709-sdr-alpha/encoded.bin | CPU reference: every frame's linear decode as sRGB-encoded RGBA8, the visible pixels | 27648 | 2d5fd878b4259beb70a67bc35b41c4f119c317de123a37083c775fd7e917372d |
| video / sets/nv12-bt709-sdr-alpha/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 27648 | 8d248b97a74c2d58617128385d3007d1bbfa120fdb3b3551546a6233a11c7020 |
| video / sets/nv12-bt709-sdr-alpha/f0-alpha.bin | Predecoded alpha plane of frame 0 of sample set nv12-bt709-sdr-alpha | 2304 | 4e2d566d2c40520c0e1a4877b41ad7a5f901324e0dffa611931b55603bca1b46 |
| video / sets/nv12-bt709-sdr-alpha/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set nv12-bt709-sdr-alpha | 1152 | cc9fa225aa8cc377ebc795e81104a3f6ab59037ff9976112164c2f3d0b352a0d |
| video / sets/nv12-bt709-sdr-alpha/f0-luma.bin | Predecoded luma plane of frame 0 of sample set nv12-bt709-sdr-alpha | 2304 | 839eb86b6b62aaffe216b3a505edce13aa4351abe056107ff1bbec8905000eb9 |
| video / sets/nv12-bt709-sdr-alpha/f0.sample.edn | Sample descriptor of frame 0 of set nv12-bt709-sdr-alpha: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4837 | 489bf7ddad93103ab59e19f09f69b35fbc1c264a58f26fd48bd78d0338dd3ede |
| video / sets/nv12-bt709-sdr-alpha/f1-alpha.bin | Predecoded alpha plane of frame 1 of sample set nv12-bt709-sdr-alpha | 2304 | d18bdf0d49ba8602f351d45667e3f388a4c93215989f68fb6ae8f5a910130871 |
| video / sets/nv12-bt709-sdr-alpha/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set nv12-bt709-sdr-alpha | 1152 | 989701d740acc05b551a1780e058d4fdded0e2bbfcd0afaa90f7da13c3b6457a |
| video / sets/nv12-bt709-sdr-alpha/f1-luma.bin | Predecoded luma plane of frame 1 of sample set nv12-bt709-sdr-alpha | 2304 | 02e7b6746bae878d9c228cbe406cd5462525fcc131e75ccc79df1aafff1ac8b1 |
| video / sets/nv12-bt709-sdr-alpha/f1.sample.edn | Sample descriptor of frame 1 of set nv12-bt709-sdr-alpha: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4854 | f5f950f3723d215bde75d6850e33af1b5d7f3dc86945bfe1d12e2ed20145e83c |
| video / sets/nv12-bt709-sdr-alpha/f2-alpha.bin | Predecoded alpha plane of frame 2 of sample set nv12-bt709-sdr-alpha | 2304 | a1a3547096cf45ad10e4cb7c443b2b45ef682762d711de73172e2d42554393cd |
| video / sets/nv12-bt709-sdr-alpha/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set nv12-bt709-sdr-alpha | 1152 | d73ce3f577194dd21e4e3c444faae1b82ff7455594e9a59979b4c4b9ff212c7e |
| video / sets/nv12-bt709-sdr-alpha/f2-luma.bin | Predecoded luma plane of frame 2 of sample set nv12-bt709-sdr-alpha | 2304 | 191106ce750814ceeb8b55f27cdb0611ca1fdefb62aa52675eb6140e6601a84c |
| video / sets/nv12-bt709-sdr-alpha/f2.sample.edn | Sample descriptor of frame 2 of set nv12-bt709-sdr-alpha: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4858 | 73aa13f84668215aa373ddbc263eaa918a18fe048e1983bfbd525c4573cb1b97 |
| video / sets/nv12-bt709-sdr-alpha/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 110592 | b5ab1ce4d4c05febdae113bd786810c30327ab054e2da316388a75f04fc312b6 |
| video / sets/nv12-bt709-sdr-full/encoded.bin | CPU reference: every frame's linear decode as sRGB-encoded RGBA8, the visible pixels | 27648 | 7a680330d942995710631589d8abba8f1bb0bb4d31d5961fcdf121c8fca8f499 |
| video / sets/nv12-bt709-sdr-full/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 27648 | 7a680330d942995710631589d8abba8f1bb0bb4d31d5961fcdf121c8fca8f499 |
| video / sets/nv12-bt709-sdr-full/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set nv12-bt709-sdr-full | 1152 | 3407c9f99ecd013982695ce0fe2e55f5d238350542dc8a5f94f10637288fa068 |
| video / sets/nv12-bt709-sdr-full/f0-luma.bin | Predecoded luma plane of frame 0 of sample set nv12-bt709-sdr-full | 2304 | 2bcae0e206b7530d1b008fb794881231987c8f696a42b28630111c8d47afed51 |
| video / sets/nv12-bt709-sdr-full/f0.sample.edn | Sample descriptor of frame 0 of set nv12-bt709-sdr-full: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3394 | 0277dbb29b88c25abade5f7a5444c90bb44fe4530e299ca4ff9015babc88f998 |
| video / sets/nv12-bt709-sdr-full/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set nv12-bt709-sdr-full | 1152 | 6e0340182d9effddb3671aef9c18c56a24656f84696c6d15b7fd336656bc4823 |
| video / sets/nv12-bt709-sdr-full/f1-luma.bin | Predecoded luma plane of frame 1 of sample set nv12-bt709-sdr-full | 2304 | 74eb81422d215ddc594f80b0945264de97731da7a99af78502f6f49a5b8bbf3a |
| video / sets/nv12-bt709-sdr-full/f1.sample.edn | Sample descriptor of frame 1 of set nv12-bt709-sdr-full: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3408 | ad0e82bca25635e54864aee8b29ebbe407afb4a80887113c1e3c6770a0a72135 |
| video / sets/nv12-bt709-sdr-full/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set nv12-bt709-sdr-full | 1152 | d73ce3f577194dd21e4e3c444faae1b82ff7455594e9a59979b4c4b9ff212c7e |
| video / sets/nv12-bt709-sdr-full/f2-luma.bin | Predecoded luma plane of frame 2 of sample set nv12-bt709-sdr-full | 2304 | b620a100d186658c73a5faf11489d7fa6585e0d3ca8da906192335d9a44f727a |
| video / sets/nv12-bt709-sdr-full/f2.sample.edn | Sample descriptor of frame 2 of set nv12-bt709-sdr-full: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3412 | 3a04a2994936a519a7f1c54a237a267990c66267fce129b26fe47beae0c593cc |
| video / sets/nv12-bt709-sdr-full/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 110592 | 490efd92a14dc966a4698b852696df17e515768514ddb941448180b93c05500c |
| video / sets/nv12-bt709-sdr/encoded.bin | CPU reference: every frame's linear decode as sRGB-encoded RGBA8, the visible pixels | 36864 | 7a92cd08d89de3bcff2069cd3aaa745e5b91a8b92c1d3a955d18aaf006fc141c |
| video / sets/nv12-bt709-sdr/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 36864 | 7a92cd08d89de3bcff2069cd3aaa745e5b91a8b92c1d3a955d18aaf006fc141c |
| video / sets/nv12-bt709-sdr/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set nv12-bt709-sdr | 1152 | cc9fa225aa8cc377ebc795e81104a3f6ab59037ff9976112164c2f3d0b352a0d |
| video / sets/nv12-bt709-sdr/f0-luma.bin | Predecoded luma plane of frame 0 of sample set nv12-bt709-sdr | 2304 | 839eb86b6b62aaffe216b3a505edce13aa4351abe056107ff1bbec8905000eb9 |
| video / sets/nv12-bt709-sdr/f0.sample.edn | Sample descriptor of frame 0 of set nv12-bt709-sdr: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3338 | f732fe04dae0a3ba6605aa1121fa62f0a6566c10713968d150cad6bdfc724e20 |
| video / sets/nv12-bt709-sdr/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set nv12-bt709-sdr | 1152 | 989701d740acc05b551a1780e058d4fdded0e2bbfcd0afaa90f7da13c3b6457a |
| video / sets/nv12-bt709-sdr/f1-luma.bin | Predecoded luma plane of frame 1 of sample set nv12-bt709-sdr | 2304 | 02e7b6746bae878d9c228cbe406cd5462525fcc131e75ccc79df1aafff1ac8b1 |
| video / sets/nv12-bt709-sdr/f1.sample.edn | Sample descriptor of frame 1 of set nv12-bt709-sdr: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3351 | fc0b4e08b37aec8d34971ddf249fe808296d87903143bdd57fb410e6d680fcfb |
| video / sets/nv12-bt709-sdr/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set nv12-bt709-sdr | 1152 | d73ce3f577194dd21e4e3c444faae1b82ff7455594e9a59979b4c4b9ff212c7e |
| video / sets/nv12-bt709-sdr/f2-luma.bin | Predecoded luma plane of frame 2 of sample set nv12-bt709-sdr | 2304 | 191106ce750814ceeb8b55f27cdb0611ca1fdefb62aa52675eb6140e6601a84c |
| video / sets/nv12-bt709-sdr/f2.sample.edn | Sample descriptor of frame 2 of set nv12-bt709-sdr: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3354 | 9ccc8b6a13c9867b808a96d95d0160f170b32dfe04e59ddfc8586673a2743ac7 |
| video / sets/nv12-bt709-sdr/f3-chroma.bin | Predecoded chroma plane of frame 3 of sample set nv12-bt709-sdr | 1152 | c5c4b47c743af9266e97298df4acd2ddc4ae7ea3f6dfe556e38cc58352d5e285 |
| video / sets/nv12-bt709-sdr/f3-luma.bin | Predecoded luma plane of frame 3 of sample set nv12-bt709-sdr | 2304 | a46ff96473b2184d0c9073c680111bb4e62f77d4e267b21172e743968358a018 |
| video / sets/nv12-bt709-sdr/f3.sample.edn | Sample descriptor of frame 3 of set nv12-bt709-sdr: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3355 | 7e7b42131c05c579369febed8080fe341951b67eaf833b5dd93f8595b29ee2c7 |
| video / sets/nv12-bt709-sdr/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 147456 | cb938c3ac339ebc1aa08fc5dfef08296f554dca4ae4bb41834ec0864827be11c |
| video / sets/p010-bt2020-hlg-a/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 73728 | af38034f5c6caef06c952675baf46cf078d29bdf337bf5c2d25b407f253f3e5a |
| video / sets/p010-bt2020-hlg-a/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set p010-bt2020-hlg-a | 4608 | 6a8f6304c8b3fb3da06e617ebbe28dcb4b38d148486a167d76d839a80a5d298c |
| video / sets/p010-bt2020-hlg-a/f0-luma.bin | Predecoded luma plane of frame 0 of sample set p010-bt2020-hlg-a | 9216 | f9a506455a52306a0d6f81cc3b0d08c7f0dfd889e2809e23e9dd2a1b66479128 |
| video / sets/p010-bt2020-hlg-a/f0.sample.edn | Sample descriptor of frame 0 of set p010-bt2020-hlg-a: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4106 | 758ca6a371960c599ed144a4ef046f78f5d0f8bf87d8ae931a1b39d85501de74 |
| video / sets/p010-bt2020-hlg-a/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set p010-bt2020-hlg-a | 4608 | b819e2b220395cbf95c1d5753ba6f5ca85a056a6525df3796d8d86716e02438d |
| video / sets/p010-bt2020-hlg-a/f1-luma.bin | Predecoded luma plane of frame 1 of sample set p010-bt2020-hlg-a | 9216 | 2fe9e13f0c9a53afdaf0861d26727e5cb5e4e45d1d9c02fdbd0fb94a10635c15 |
| video / sets/p010-bt2020-hlg-a/f1.sample.edn | Sample descriptor of frame 1 of set p010-bt2020-hlg-a: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4121 | 80862882f938fd48ecea95b1590961fd688bebb2e30be565f76f9bc6cf87e101 |
| video / sets/p010-bt2020-hlg-a/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set p010-bt2020-hlg-a | 4608 | 73eb623d372691012ff3c5f7e51d249e7bdfa68296af3c902ab4b490ad23b618 |
| video / sets/p010-bt2020-hlg-a/f2-luma.bin | Predecoded luma plane of frame 2 of sample set p010-bt2020-hlg-a | 9216 | da1f53f5555515517f386702db20c2ad870b8be475d8639233b00119c74d7496 |
| video / sets/p010-bt2020-hlg-a/f2.sample.edn | Sample descriptor of frame 2 of set p010-bt2020-hlg-a: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4123 | 5596198d003ae7217ab4f16c88ce2d94e8a55e23dbb7790141a1a914b3918511 |
| video / sets/p010-bt2020-hlg-a/f3-chroma.bin | Predecoded chroma plane of frame 3 of sample set p010-bt2020-hlg-a | 4608 | 3f6f67b5e26093a520e26f9e82a035cb05ca45644c5cdde02ab3afaf761c1790 |
| video / sets/p010-bt2020-hlg-a/f3-luma.bin | Predecoded luma plane of frame 3 of sample set p010-bt2020-hlg-a | 9216 | 5606b213ebebfc140f94c3bca1111e02e2210e4e81c6b5263781b4026362520a |
| video / sets/p010-bt2020-hlg-a/f3.sample.edn | Sample descriptor of frame 3 of set p010-bt2020-hlg-a: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4123 | c1b4d06d90ce1352b9c8ca01acbdf8e577744b690ba75ced900d52f25af458c9 |
| video / sets/p010-bt2020-hlg-a/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 147456 | 321f2a9a156dea5ad45d7cf7a3b5e33397bbe4ff4b4c8f8cb8518d6c29a06747 |
| video / sets/p010-bt2020-hlg-alpha/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 55296 | 2b3fa5cbaf5c26299e76dd75dc984cf8efdc50545f741b17f7b8a56da77268f2 |
| video / sets/p010-bt2020-hlg-alpha/f0-alpha.bin | Predecoded alpha plane of frame 0 of sample set p010-bt2020-hlg-alpha | 9216 | 6f1632aa7bcc3ab87d989dd21b86a7d767614844c0a38069171a205fdc49159f |
| video / sets/p010-bt2020-hlg-alpha/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set p010-bt2020-hlg-alpha | 4608 | d64f04c80187c340d2a0d249157988e8942acb62c7e00a55674451adbd695778 |
| video / sets/p010-bt2020-hlg-alpha/f0-luma.bin | Predecoded luma plane of frame 0 of sample set p010-bt2020-hlg-alpha | 9216 | 2b885c94a393727f11d7bb6f58812a8a1208a14db7cfa5bf0275d187ac3ef556 |
| video / sets/p010-bt2020-hlg-alpha/f0.sample.edn | Sample descriptor of frame 0 of set p010-bt2020-hlg-alpha: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4493 | a10b33ad06854d6f83b536cdd2a7313c88bd206f5ed4285e15f621cfb95cadb3 |
| video / sets/p010-bt2020-hlg-alpha/f1-alpha.bin | Predecoded alpha plane of frame 1 of sample set p010-bt2020-hlg-alpha | 9216 | 4b18ce82cf5c8139a3bf1a84a9487b5c579a47bcbf722db6e46a105419f4a69f |
| video / sets/p010-bt2020-hlg-alpha/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set p010-bt2020-hlg-alpha | 4608 | 03fe012cd27f90239fb8dadc75ff9746a2ea98aed10229b7384ffbf95b9f146f |
| video / sets/p010-bt2020-hlg-alpha/f1-luma.bin | Predecoded luma plane of frame 1 of sample set p010-bt2020-hlg-alpha | 9216 | 72a6714712f76fa90adb86576376984e65e758b8581c1bc6529fffdf6a51dfff |
| video / sets/p010-bt2020-hlg-alpha/f1.sample.edn | Sample descriptor of frame 1 of set p010-bt2020-hlg-alpha: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4507 | 0b59ecdc9aacb9345792190deb5799117bf37c7e412701206a4b6a66006e63fa |
| video / sets/p010-bt2020-hlg-alpha/f2-alpha.bin | Predecoded alpha plane of frame 2 of sample set p010-bt2020-hlg-alpha | 9216 | 28897d16dc14d04da6cf1f687b678232da23cfd6f168e0166265743d49ff042b |
| video / sets/p010-bt2020-hlg-alpha/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set p010-bt2020-hlg-alpha | 4608 | 73471724d3e2de819f284b42247486f68fc7cc2a1a3c2f3544c6997c0fd588d8 |
| video / sets/p010-bt2020-hlg-alpha/f2-luma.bin | Predecoded luma plane of frame 2 of sample set p010-bt2020-hlg-alpha | 9216 | 1052ed445e5dde93289e9f2be589ec384b094434ff837014b8a87e0256c6c2e0 |
| video / sets/p010-bt2020-hlg-alpha/f2.sample.edn | Sample descriptor of frame 2 of set p010-bt2020-hlg-alpha: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4508 | 073e24033e2c93d41150a2c4df8d9d5140613c558c5b34a181a14bbcee6d57cb |
| video / sets/p010-bt2020-hlg-alpha/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 110592 | b3597bec431676298f531aff8ee2ad3344ebd3f933bd0e8b2cbcb2092cd11ed9 |
| video / sets/p010-bt2020-hlg-b/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 55296 | 32a3c1c7061326c808b6d2e340cf13ab39d62a15df327181d31844768810cb6c |
| video / sets/p010-bt2020-hlg-b/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set p010-bt2020-hlg-b | 4608 | d64f04c80187c340d2a0d249157988e8942acb62c7e00a55674451adbd695778 |
| video / sets/p010-bt2020-hlg-b/f0-luma.bin | Predecoded luma plane of frame 0 of sample set p010-bt2020-hlg-b | 9216 | 2b885c94a393727f11d7bb6f58812a8a1208a14db7cfa5bf0275d187ac3ef556 |
| video / sets/p010-bt2020-hlg-b/f0.sample.edn | Sample descriptor of frame 0 of set p010-bt2020-hlg-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4107 | 01ff999268031dabca3513312150debeb18912c0c53042b70363a2d169cbbc06 |
| video / sets/p010-bt2020-hlg-b/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set p010-bt2020-hlg-b | 4608 | 03fe012cd27f90239fb8dadc75ff9746a2ea98aed10229b7384ffbf95b9f146f |
| video / sets/p010-bt2020-hlg-b/f1-luma.bin | Predecoded luma plane of frame 1 of sample set p010-bt2020-hlg-b | 9216 | 72a6714712f76fa90adb86576376984e65e758b8581c1bc6529fffdf6a51dfff |
| video / sets/p010-bt2020-hlg-b/f1.sample.edn | Sample descriptor of frame 1 of set p010-bt2020-hlg-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4119 | 081b3d6bb48fbe604534d0b8b19cd4bc44a599f89f06b87465b36a37944ee8ae |
| video / sets/p010-bt2020-hlg-b/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set p010-bt2020-hlg-b | 4608 | 73471724d3e2de819f284b42247486f68fc7cc2a1a3c2f3544c6997c0fd588d8 |
| video / sets/p010-bt2020-hlg-b/f2-luma.bin | Predecoded luma plane of frame 2 of sample set p010-bt2020-hlg-b | 9216 | 1052ed445e5dde93289e9f2be589ec384b094434ff837014b8a87e0256c6c2e0 |
| video / sets/p010-bt2020-hlg-b/f2.sample.edn | Sample descriptor of frame 2 of set p010-bt2020-hlg-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4122 | abb478babdf9558e62d423e193923e39f62706da8563974cc728957c39641ad8 |
| video / sets/p010-bt2020-hlg-b/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 110592 | dfa532aaf85ddee6af5b4171717b96632589af9af85d02394f335612b46c7db9 |
| video / sets/p010-bt2020-pq-a/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 73728 | d1142ced372686f510f3a9a75a47c1486916f6ecdc4b3258402895606a638ee4 |
| video / sets/p010-bt2020-pq-a/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set p010-bt2020-pq-a | 4608 | 21deb5c4a16a36f11db3252eacbe1b32c210d20574ad5ef0b230381cf1e74924 |
| video / sets/p010-bt2020-pq-a/f0-luma.bin | Predecoded luma plane of frame 0 of sample set p010-bt2020-pq-a | 9216 | 6ccf3264db90df2dde6210bd60a0204f449c814767d1095dbe7b8abdf93bf59e |
| video / sets/p010-bt2020-pq-a/f0.sample.edn | Sample descriptor of frame 0 of set p010-bt2020-pq-a: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4104 | 0e08be5e14788e36ed7e72e7bb265862bbfb9972596704411ac4c2404e5d750b |
| video / sets/p010-bt2020-pq-a/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set p010-bt2020-pq-a | 4608 | 714894852f67ae754011c1c67952f22733c81d94c0129b5af0f20d38a399f5bf |
| video / sets/p010-bt2020-pq-a/f1-luma.bin | Predecoded luma plane of frame 1 of sample set p010-bt2020-pq-a | 9216 | 1a6935c838ccadf0a90de5e57c58dd2281abb62d50e74439529870204dd62081 |
| video / sets/p010-bt2020-pq-a/f1.sample.edn | Sample descriptor of frame 1 of set p010-bt2020-pq-a: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4120 | 882f3afa875d739b6d754580fa895cfef3f86ef65d22b0969afff2c7ab6c2d43 |
| video / sets/p010-bt2020-pq-a/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set p010-bt2020-pq-a | 4608 | 5c53f278473f8adc53f6d44d0c9ca9c4297cdbd0e8e8b8efea83a92d2a005243 |
| video / sets/p010-bt2020-pq-a/f2-luma.bin | Predecoded luma plane of frame 2 of sample set p010-bt2020-pq-a | 9216 | 93e41d315c1782395489079344287341badd886ed38b0617868fd5d5e53d8e69 |
| video / sets/p010-bt2020-pq-a/f2.sample.edn | Sample descriptor of frame 2 of set p010-bt2020-pq-a: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4121 | be18d083c4b6fb97a4fb8bafe80b43af145184cddde3252aca745248ed6a5723 |
| video / sets/p010-bt2020-pq-a/f3-chroma.bin | Predecoded chroma plane of frame 3 of sample set p010-bt2020-pq-a | 4608 | f775268fbd7a7c08022bdedb56ce169fe043a6f7c790ed2b43ea7000eac29aa2 |
| video / sets/p010-bt2020-pq-a/f3-luma.bin | Predecoded luma plane of frame 3 of sample set p010-bt2020-pq-a | 9216 | 74811813bc760ef93011af85999ac573d08518c4d248a052062ada21572e26dd |
| video / sets/p010-bt2020-pq-a/f3.sample.edn | Sample descriptor of frame 3 of set p010-bt2020-pq-a: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4122 | 74da002549a2a06d4310bad54e4d7a4878d5f552eb2437f0fc518c362f4cd51b |
| video / sets/p010-bt2020-pq-a/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 147456 | f136f7d241d7b2ac707dee1c1d9a14a3a2dc8757bd6d96db6b7a46d74f72e8af |
| video / sets/p010-bt2020-pq-b/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 55296 | 735142ff63e6307c7e534016f72901b62e8d0d4aeac6271783f34bcb020aabe2 |
| video / sets/p010-bt2020-pq-b/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set p010-bt2020-pq-b | 4608 | f20d9a59b5e654039005bfc9314c986790785bd4d1fe7b9205e85bc85527ec76 |
| video / sets/p010-bt2020-pq-b/f0-luma.bin | Predecoded luma plane of frame 0 of sample set p010-bt2020-pq-b | 9216 | 94297f05f42e91a5e634a5910f0253be7b897a47546f997e91405512a21fe5ee |
| video / sets/p010-bt2020-pq-b/f0.sample.edn | Sample descriptor of frame 0 of set p010-bt2020-pq-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4107 | 909c59c81902e404c899056f34d351eb20b0be0bf9616de735b7742572859134 |
| video / sets/p010-bt2020-pq-b/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set p010-bt2020-pq-b | 4608 | ca463a4072d1f63414c8aed921bb2fb82a8569760d5a03d3381e680317c0c074 |
| video / sets/p010-bt2020-pq-b/f1-luma.bin | Predecoded luma plane of frame 1 of sample set p010-bt2020-pq-b | 9216 | fc087c43cb792b00589bf26502c18a575a1f1ddef4b7fda2a63629f5637e2ce1 |
| video / sets/p010-bt2020-pq-b/f1.sample.edn | Sample descriptor of frame 1 of set p010-bt2020-pq-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4118 | 9690c705c29ceb620464685fe7231ea5c6104c21dab906396b50ed628102a8bf |
| video / sets/p010-bt2020-pq-b/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set p010-bt2020-pq-b | 4608 | 73e06836770cb03f81b6ffb4a8fdb1be620f38f8e73bf3aa3fb7462e16ee6c67 |
| video / sets/p010-bt2020-pq-b/f2-luma.bin | Predecoded luma plane of frame 2 of sample set p010-bt2020-pq-b | 9216 | 76b706060bdc099e05224f324c3fef85ca4756b23b8ea0322aa43cc5fa1fd21a |
| video / sets/p010-bt2020-pq-b/f2.sample.edn | Sample descriptor of frame 2 of set p010-bt2020-pq-b: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 4121 | 0dc5947b11a3a80bf83addef8b44d90ca88016b6bfa32305782744376a063ffd |
| video / sets/p010-bt2020-pq-b/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 110592 | 4975759eb56f02653e283bf7d2efb5927e591b16a81397f4b2aa57805eb15259 |
| video / sets/p010-bt709-sdr-padded/encoded.bin | CPU reference: every frame's linear decode as sRGB-encoded RGBA8, the visible pixels | 27648 | f53a0a6c9aa1e713b1a852c709b063a748881a5438a9fdab36d345ad70586f9a |
| video / sets/p010-bt709-sdr-padded/external-.bin | Modelled external import : what a provider delivers in place of the planes, every frame | 27648 | f53a0a6c9aa1e713b1a852c709b063a748881a5438a9fdab36d345ad70586f9a |
| video / sets/p010-bt709-sdr-padded/f0-chroma.bin | Predecoded chroma plane of frame 0 of sample set p010-bt709-sdr-padded | 4608 | 1e41331a14cd52ced34f903f5e8e005ac33d3bd7a9dfd0e679dd6c153add235d |
| video / sets/p010-bt709-sdr-padded/f0-luma.bin | Predecoded luma plane of frame 0 of sample set p010-bt709-sdr-padded | 9216 | 946a2290c67a212d221deb861714f4b76bc79ad668541c4dd3cc19eab56434c3 |
| video / sets/p010-bt709-sdr-padded/f0.sample.edn | Sample descriptor of frame 0 of set p010-bt709-sdr-padded: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3436 | 6e064ec5c24b45068eedf768ddd1af2a55a0393dc3079e2dea5abf368fbcfede |
| video / sets/p010-bt709-sdr-padded/f1-chroma.bin | Predecoded chroma plane of frame 1 of sample set p010-bt709-sdr-padded | 4608 | 924d796207d62eadc8b460225cbc6132deb73901c3c48384670d77363f17b5f0 |
| video / sets/p010-bt709-sdr-padded/f1-luma.bin | Predecoded luma plane of frame 1 of sample set p010-bt709-sdr-padded | 9216 | 11289c2ff1518315229d8cc0fc076ddc2971ecdfe0bee4c0fa7918c9d510d6fe |
| video / sets/p010-bt709-sdr-padded/f1.sample.edn | Sample descriptor of frame 1 of set p010-bt709-sdr-padded: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3448 | 66c1f60086e0ca71917c04b9e0ab925fd87574be7fc2e741c6dbfe5cea23832b |
| video / sets/p010-bt709-sdr-padded/f2-chroma.bin | Predecoded chroma plane of frame 2 of sample set p010-bt709-sdr-padded | 4608 | 75743ff03a82102c8395533c1dad7ab5da34f8ff82e462463a03c2c5f83757cb |
| video / sets/p010-bt709-sdr-padded/f2-luma.bin | Predecoded luma plane of frame 2 of sample set p010-bt709-sdr-padded | 9216 | 1051c662a934fc01cb181bc6e627a3dcb2785a144f6681978f3c01d28113d2e5 |
| video / sets/p010-bt709-sdr-padded/f2.sample.edn | Sample descriptor of frame 2 of set p010-bt709-sdr-padded: the §3.3 descriptor, its plane files, conversion steps, goldens and imports | 3453 | 269fcd94181e0debc61f1afd749090229d78082b2cdd883f680850891025e582 |
| video / sets/p010-bt709-sdr-padded/linear.bin | CPU reference: every frame decoded from its planes to premultiplied working-space linear RGBA, f32 | 110592 | a0cc0ee4304f316f0294cc464f6290be9525c5983f2fe6cf558ab7f451280e6b |
| video / switch-pairs.edn | The SDR/HDR switch pairs: the same authored frame under an SDR and an HDR delivery | 1845 | 27260f5e205312686da72c889025d2654b49ff96e558442efc040a715239ffa6 |
| video / world/stage.edn | The one authored scene of Workload C: the stage World at presentation tick 0 | 2410 | 3af2480ea96db3ff4962a1c9728435615e5069fd62e3b542ec49f0fe4650fd52 |


## 6. Validation summary (verbatim, `clojure -M -e '(load-file "tools/p3-fixtures/validate.clj")'`)
```
P3 offline fixtures — loader-free validation (v11 §9 "P3 offline fixtures")
gltf  manifest address  :segment/blake3-543da8545c78ef4a9c4f323f33a390a0a7b02b4748c38b1163061e6cc55a71ba
video manifest address  :segment/blake3-ae2e88466b87d002e90a481a9d1862021dea68f0357a17644c040eabeb669dd4

               check-group    checks    failed
:alias                           352         0
:descriptor                      288         0
:document                          1         0
:external                        571         0
:golden                          208         0
:manifest                          2         0
:negative                         13         0
:plane                           607         0
:sample                          216         0
:schema                           10         0
:sets                             34         0
:source                          580         0
:stage                             5         0
:stream                            1         0
:switch                           14         0
:tool                             32         0
:variants                          1         0

TOTAL checks 2935 failed 0
RESULT PASS
```

## 7. Spec ambiguities found while authoring (P3 design inputs)

1. `docs/design/dao.postgraphics.v11.md:236` — §3.3 names the seven
   descriptor keys but gives the media contributor's colour facts no home in
   the §2.1.1 profile; the fixtures bind them as a contributor schema via the
   World's `:schema` slot (`:hash/media-schema`). Ratify that this is the
   intended binding.
2. `docs/design/dao.postgraphics.v11.md:536` — "Pin separate linear HDR
   tolerances before runs": the fixtures' HDR tolerances are placeholder
   proposals (1e-3 relative/absolute working units). The matched
   external-import evidence measured here exceeds the proposed absolute
   bound for `:rgb-pq16f` deliveries (max ≈ 8.4e-3 working units on
   p010-bt2020-pq-b/f1; ≈ 2.4e-4 for `:rgb-linear16f`). The Architect must
   pin the HDR bounds; each sample now carries the measured maxima.
3. `docs/design/dao.postgraphics.v11.md:236` vs the fixture schema — P010
   chroma storage is named `:r16uint` + `:interleave [:cb :cr]` in
   colour-facts but emitted as `:rg16uint` + `:interleave` in the sample
   planes. Same layout, two names; admission must accept both or the spec
   must pick one.
4. `docs/design/dao.postgraphics.v11.md:541` — "SDR/HDR switches": only the
   SDR-range scene has both an SDR and an HDR delivery; the HDR-range scene
   (3.5 working units ≈ 710 nits) has no SDR representation, so no switch
   pair covers it. Recorded as a gap, not fudged.
5. `docs/design/dao.postgraphics.v11.md:536` workload C — the nyquist
   checker frame has constant chroma, so it cannot discriminate chroma
   siting; the wrong-siting negative therefore uses the colour-bar frame
   (see §4.7).
6. v11 §2.1 numeric normalization vs glTF accessor min/max — integral
   doubles normalize to integers, so a declared bound of exactly 0.0 cannot
   round-trip; verify_gltf compares numeric values (fix §4.5). Any future
   fixture with an integral bound hits the same corner.
7. `docs/design/dao.postgraphics.v11.md:541` — "EDN PTS, stride, extent,
   siting, range, primaries, matrix and transfer descriptors": the fixtures
   carry one sample EDN per frame (the seven §3.3 keys plus plane files,
   conversion steps, goldens, imports); PTS and stride ride on the sample
   descriptor, not on the plane files.

## 8. Honest gaps

- Tolerances remain proposals in both workloads (gltf golden/pose.edn
  `:tolerances`, video colour-facts `:tolerances`). P3/Architect must pin
  them; validate checks only the pinned SDR gate bound (2/255 encoded,
  §9:536) and never silently compares against a proposal.
- The HDR-range scene participates in its own sets but in no switch pair
  (§7.4).
- The validator's independent decode reproduces the reference arithmetic
  exactly (same operations driven by the schema's own constants, no shared
  code with the writer) — independent implementation, not a different
  algorithm. Exact reproduction held for all 36 frames, linear and encoded
  goldens.
- Neither manifest can carry its own address; validate prints both (§6).
- No commits made anywhere; all fixture and tool writes are untracked files
  in the worktree, per the brief.
- Total fixture data: gltf 694,496 bytes + video 2,518,362 bytes =
  3,212,858 bytes (< 5 MB). Runs are JVM-only; no src/test/bb.edn/
  subsystems.edn edits; no dao.gltf/dao.video namespaces.
