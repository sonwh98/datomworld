You are resuming as Lead System Architect (`docs/agents/roles/architect.md`) for a targeted **Revision 2.1 polish pass** on `docs/design/dao.postgraphics.v11.md` (currently 534 lines).

Both Round-2 cross-family sign-offs (`glm-5.4` and `qwen4-max`) returned `APPROVE WITH MINOR NOTES` (0 BLOCKERs, 0 MAJORs):
- `collab/dao-postgraphics/1797234300000-architect-postgraphics-v11-review-r2.glm-5.4.findings.md`
- `collab/dao-postgraphics/1797234300000-graphics-engineer-postgraphics-v11-review-r2.qwen4-max.findings.md`

Read those two Round-2 sign-offs (and `docs/design/dao.nao.md` lines 1–60 if needed) before editing.

## Hard Constraints
- Edit **ONLY** `/Users/sto/workspace/datomworld/docs/design/dao.postgraphics.v11.md`.
- Do **NOT** undo or regress any of the 32 Round-1 resolutions or the `dao.postgraphics` → `yang.postgraphics.*` compiler framing.
- Do **NOT** modify `docs/design/dao.postgraphics.v10.md`, `docs/design/dao.nao.md`, or any source/test/doc/collab file.
- Do **NOT** run any git write commands (`git add`, `git commit`, `git checkout`, `git reset`, etc.).

## Required Revision 2.1 Updates

### 1. Rename Layer 3 `dao.wgpu.*` → `dao.nao.wgpu.*` Consistently Across §§1–9
- **Owner architectural naming decision:** `dao.nao` is the general compute umbrella (`dao.nao.wgpu` for portable WGPU compute + rendering terminals, alongside future compute backends such as CUDA/ROCm or high-level inference under `dao.nao.*`).
- **Strict dependency-isolation invariant:** State explicitly that `dao.nao.wgpu.*` has **zero dependency** on `dao.postgraphics.*`, `yang.*`, OR `dao.nao`'s higher-level `yin.vm`/vLLM inference modules (`docs/design/dao.nao.md`), so any compute or graphics compiler can target `dao.nao.wgpu` independently.
- Update EVERY namespace, EDN key, profile ID, file path, diagram, and doc reference consistently:
  - `dao.wgpu.stream` → `dao.nao.wgpu.stream` (including `:dao.wgpu.stream/version` → `:dao.nao.wgpu.stream/version` and `:runtime-profile :hash/wgpu-stream-v1` → `:hash/nao-wgpu-stream-v1` or matching runtime profile)
  - `dao.wgpu.schema` → `dao.nao.wgpu.schema`
  - `dao.wgpu.custodian` → `dao.nao.wgpu.custodian`
  - `dao.wgpu.mock` / `headless` / `remote` / `codec` → `dao.nao.wgpu.{...}`
  - `src/cljc/dao/wgpu/...` → `src/cljc/dao/nao/wgpu/...`
  - `src/cljs/dao/wgpu/web.cljs` → `src/cljs/dao/nao/wgpu/web.cljs`
  - `src/jolt/dao/wgpu.jolt` → `src/jolt/dao/nao/wgpu.jolt`
  - `dao.wgpu.md` → `dao.nao.wgpu.md`
  - Run a grep after editing to confirm **zero** stray `dao.wgpu` or `dao/wgpu` occurrences remain anywhere in `docs/design/dao.postgraphics.v11.md` (NOTE: `yang.postgraphics.wgpu` keeps its Layer-2 name; native crate `native/jolt-wgpu/src/` and `test/dao/postgraphics/wgpu_dispatch_check.jolt` stay as existing repo paths unless noted as migrated destinations).

### 2. Fold All Remaining Non-Blocking Round-2 MINOR Notes & NITs
1. **Layer-3 agnosticism & VRAM ledger accounting (`§6.2:408`, `§6.3:417, 433`, `§3.3`, `§5.2`):**
   - Move authored drop/wait policy, conversion-step ownership, and NV12 (`R8`/`RG8`) / P010 (`R16Uint` interleaved chroma words, discard 6 low bits) plane unpacking details out of `§6.3:433` into `§3.3` / `§5.2` (`dao.video` + `yang.postgraphics.wgpu.media`). Keep `§6.3` strictly about opaque external-import lease pinning, honoring recorded conversion obligations as opaque lease evidence (`§3.3`), and lease retirement.
   - Reword `§6.2:408` (*"Notify the presentation terminal to publish or discard geometry"*) so the custodian emits a neutral presentation-outcome fact observed independently by the presentation driver (preserving *"The reducer never inspects scene nodes, eye order, glyphs or video policy"*).
   - In `§6.3:417`, explicitly enumerate **shader modules and compiled pipeline binaries (estimated / under P0 negotiated accounting rules)** alongside textures, buffers, and imports so native VRAM residency cannot be undercounted at two-surfaces-full-budget gates.
2. **`yang.stage` in-band `:seal` trigger (`§5.0:305–319`):**
   - State explicitly that because `yang.stage/step` transitions directly to `:status :end` on `:dao.stream/end` without invoking `transform` (`src/cljc/yang/stage.cljc:82`), multi-item static compilation generations must either process one self-contained dependency-closed work item or accumulate in `state` and emit the atomic artifact-set record only upon an explicit **in-band `:seal` data item** (never expecting `:dao.stream/end` to trigger emission).
3. **Attempt correlation for `yang.postgraphics.terminal` (`§4:234`, `§4.1:259`, `§5.2:336–338`):**
   - Pin explicitly that `yang.postgraphics.terminal` lowers each attempt's presented-geometry candidate from the exact **frozen attempt selection record** `(attempt-id, world-addr, effective-view/pose, profile)` emitted by the display driver / composer, eliminating frame-to-input skew under 120 Hz eviction and late XR poses (while unpresented semantic observers and offline exporters keep independent stream cursors).
4. **`P lowering.cljc` P2 baseline isolation & Flutter disposition (`§7:472, 486`, `§8:496–497`):**
   - Clarify in `§7:472` (`Replace` row for `P lowering.cljc, validation.cljc`) that `P lowering.cljc` remains untouched for the isolated v10 baseline during P2 and is retired only at P3 cutover after replacement gates pass, and confirm that Android GPU disposition in `§7:486` / `§8:497` requires explicit Owner ratification at P3 sign-off.

### 3. Game-Scale Mutable Scene Churn Optimization (`§2.1:73`, `§3.2`, `§9:513`)
Address game-scale heterogeneous scene churn cleanly without violating Layer-1 immutability or global immutability:
- **Local transient / mutable assembly, global immutable publication (`§2.1`, `§3.2`):**
  - Explicitly authorize **owner-local transient / mutable scratch assembly** inside a single producer tick (e.g., Clojure `transient` structural batches for spawned/despawned subtrees AND locally owned mutable typed `f32` pose/transform/joint/parameter scratch buffers sealed to immutable versioned field revisions `[:field/poses tick]` on publication — extending the `§3.2.1` bulk particle field pattern to heterogeneous dynamic scene entities so scene topology stays `O(1)` in the Merkle DAG while thousands of entities move per frame). Zero transients or mutable handles may ever escape across publication boundaries.
- **Decouple 120 Hz ephemeral display snapshots from synchronous CBOR+BLAKE3 hot-path hashing (`§2.1:73`):**
  - Replace the blanket hot-path requirement (*"The incremental root address is required before publication"*) with a clean split:
    - Authoritative roots, archival captures, cache keys, remote replication, and replay checkpoints compute full incremental canonical Jing BLAKE3 digests (`dao.jing/canonical-bytes`).
    - Ephemeral local 120 Hz display snapshots may publish immediately with immutable sealed structural + field-revision handles (preserving deterministic Merkle identity lazily on demand / off the hot path) so moving 2,000+ entities at 120 Hz avoids per-frame synchronous CBOR serialization and crypto hashing of transient float arrays.
- **Tighten & extend `§9:513` Incremental Admission gate:**
  - Keep the sparse 10,000-node / 3-leaf UI edit benchmark (tightening its warm p95 falsifier well below the entire `8.33 ms` frame budget, e.g., `p95 ≥ 1.5 ms`), AND add a **game-scale heterogeneous churn gate**: 10,000-node scene with **2,000 dynamic entity transforms + 100 skinned rigs** updating every frame at 120 Hz for 10,000 frames via sealed local-transient pose fields, falsifying on escaping transients, lazy-digest parity mismatch against full canonical recomputation, unbounded GC growth, or warm admission `p95 ≥ 2.0 ms`.

## Verification
After editing `docs/design/dao.postgraphics.v11.md`:
1. Parse every EDN example and verify every relative Markdown link resolves.
2. Verify `grep -n 'dao\.wgpu\|dao/wgpu' docs/design/dao.postgraphics.v11.md` returns 0 matches.
3. Verify `git status --short docs/ src/ native/ test/ tools/ bb.edn` shows only `docs/design/dao.postgraphics.v11.md` among tracked/repo dirs (besides pre-existing `test/yang/call/depth_probe.edn`).
4. Provide a concise structured summary mapping every Revision 2.1 change to updated section(s) and line range(s).
