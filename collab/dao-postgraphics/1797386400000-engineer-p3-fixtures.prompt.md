Created-GMT: 2026-12-18 01:25:00 GMT
Created-Local: 2026-12-18 08:25:00 +07 (Indochina Time)
Coding-Agent: glm
Session-ID: e64c6aa6-a421-4bf4-b5ec-bd7b7b06cebb
# Task: P3 offline-fixture preparation (§9 fixtures, data-only, zero source contact)
Role: QA & Verification Engineer (fixture engineering)
Implementers:
- Model: glm-5.4 | Assigned: dispatch on approval | Status: pending | Rationale: multi-file Clojure data engineering with invariant rigor; codex reserved for the Wave D pipeline; glm pool recovered

## Context
`docs/design/dao.postgraphics.v11.md` §9 "P3 offline fixtures" (:541) + the three-workload gate (:536) define the fixtures P3 needs so NO gate depends on production importers/decoders. Prepare them NOW against the spec — this is fixture/data engineering only. Do NOT create `dao.gltf` / `dao.video` namespaces (that's P4 per §7 ledger), do NOT touch any existing src/test file, do NOT touch `bb.edn`/`shadow-cljs.edn`/`subsystems.edn`.

## Worktree
New `feat/postgraphics-v11-p3-fixtures` branch off `origin/master` (>= 03bc13ff). Deliverables live entirely under:
- `test/fixtures/postgraphics/v11/p3/{gltf,video}/` (data + EDN descriptors + manifests)
- `tools/p3-fixtures/` (pure prep scripts, any language already available in-repo; NO network fetches — synthesize data)

## Deliverables
1. **Workload B — glTF 2.0 pre-parsed fixture** (fox-style skinned PBR scene, synthesized, not downloaded): EDN nodes for scenes/meshes/materials/animations per §3.2 shapes; little-endian typed binary buffers (position f32, joint u16, weight f32, indices u16, animation samplers) in sidecar `.bin` files with byte-precise extents; skin/joint hierarchy incl. inverse-bind matrices; morph target example; material bindings using profile `:models` address slots; animation channels/keys with explicit interpolation.
2. **Workload C — video plane fixtures**: predecoded NV12 (R8+RG8 planes) and P010 (R16Uint, 10-bit in high bits, six low bits zero) little-endian plane files for ≥3 frames each, with EDN sample descriptors exactly per §3.3 (`:extent :primaries :matrix :transfer :range :chroma-siting :alpha`), BT.709 + BT.2020/PQ + HLG variants, straight AND premultiplied alpha cases, plus matched external-import vs plane-path result files (same visible pixels both ways).
3. **Manifests**: every fixture hashed via `dao.jing/canonical-bytes`+BLAKE3 (run it on the JVM to produce addresses; no dao.jing source changes — scripts may require it) and pinned into `manifest.edn` per fixture dir with preparation-tool revision, source addresses, golden outputs; SDR/HDR switch pairs sharing one authored scene; include deliberate negative fixtures: one misaligned buffer, one descriptor claiming wrong chroma-siting (admission must refuse it later), one cycle-through-prototype instance.
4. **Loader-free validation**: a `tools/p3-fixtures/validate.clj` that loads EVERY fixture with plain `slurp`/`io!`-free byte reads + edn/read-string, verifies hashes reproduce, binary extents match declared element counts, and prints a summary table. Its output is the acceptance evidence.

## Rules
No commits/pushes; scripts run on JVM only; never run full `bb test`; keep total fixture size sane (< ~5 MB). Findings to `collab/dao-postgraphics/1797386400000-engineer-p3-fixtures.glm-5.4.findings.md` with Completed header: inventory table (path, purpose, size, digest), validation summary output, spec ambiguities found while authoring (these are P3 design inputs — list each with file:line), and anything you could NOT represent per spec (honest gaps over silent fudge).
