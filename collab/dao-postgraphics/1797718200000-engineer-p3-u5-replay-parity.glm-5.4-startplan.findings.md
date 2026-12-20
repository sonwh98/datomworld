Completed-GMT: 2026-12-20 01:20:54 GMT
Completed-Local: 2026-12-20 08:20:54 +07 +0700
Coding-Agent: glm-startplan-subagent
Model: GLM-5.4
Brief: `collab/dao-postgraphics/1797718200000-engineer-p3-u5-replay-parity.prompt.md`
Status: COMPLETED — §9.5 gate CLOSES on the brief's matrix; branch pushed; no master ops.

# P3 U5 — replay + cross-host parity (the §9.5 gate-closing unit)

Continuation of the codex round that stopped on its usage limit. The preserved WIP
`ed80bc28e` is the parent of this work; nothing in it was reset. Base of the branch:
`2a2c4ccaa`.

## Verdict

**§9.5 gate CLOSES.** Three portable programs were emitted once as U1 batches and
replayed unchanged on four lanes. Every cell of the brief's matrix passes its declared
class: 21 of 21. The rows of a fourth lane, the Jolt host seam, pass as well: 7 of 7.
Every row judged under a tier also passes under the other tier, so no verdict depends on
how the workload letters are mapped onto the tiers (§5).

| | Cells | PASS | FAIL |
|---|---:|---:|---:|
| Brief matrix: metal, chrome, vulkan × A, B, C | 21 | 21 | 0 |
| Jolt host evidence (`dao.nao.wgpu.jolt` on darkstar) | 7 | 7 | 0 |

The short form of the numbers:

| Workload | Same hardware, two API layers (metal ↔ chrome) | Cross hardware (metal ↔ vulkan) | Against the CPU reference |
|---|---|---|---|
| A skinned PBR, `depth32float` | max 0 on 10240 pixels | max 1, mean 0.0388, p95 0, p99 1, outliers 0 % | full frame max 161 on 6 edge pixels (0.059 %), mean 0.027–0.057; 1411 deterministic samples max 2 |
| B nested stencil text | max 0 on 3520 pixels | max 0 | max 0 on every lane |
| C NV12 planes to RGB | max 0 on 2304 pixels | max 0 | max 0 on every lane |

## 1. One program text per workload

`dao.postgraphics.p3-replay` builds each program with the P2 fixture builders, encodes it
with the U1 codec and writes it before any handler opens. No host has a workload of its own.

| Id | Program text | Depth attachment (pinned at emit) | Class |
|---|---|---|---|
| A | `src/dev/dao/postgraphics/p2_fox.clj`, `fox/input :walk-tick-7` (unchanged by this unit) | `depth32float` | tier `tight` |
| B | `src/dev/dao/postgraphics/p2_stencil.clj`, `stencil/input` (master's text, see §7) | `depth24plus-stencil8`, the stencil exception | tier `loose` |
| C | `nv12` in `src/dev/dao/postgraphics/p3_replay.clj`: `command/plane-resource` puts plus `yang.postgraphics.wgpu.shaders.media/sdr-wgsl` | none | `strict` probe |

Fixtures: `test/fixtures/postgraphics/v11/p3/gltf/` (A) and
`test/fixtures/postgraphics/v11/p3/video/sets/nv12-bt709-sdr/f0` (C, BT.709, limited
range, left-sited, opaque, 64×36). B needs no fixture file.

The emitter refuses to write unless four things hold for every workload:

- the program's pipelines render against exactly the pinned depth formats;
- the portable decoder reads the file back and re-encodes it to the same bytes;
- the U1 codec accepted the batch;
- for C, an independent binary64 reading of the uploaded plane codes
  (`p2-media/decode-planes`, the fixture's matrix and ranges) agrees with the fixture
  golden. Measured delta: 0.

Each CPU reference is computed or verified at emit time and carried in `manifest.json`,
together with the tier table. The comparator reads its classes from the manifest, not from
constants of its own.

## 2. Lanes and adapters

| Lane | What reads the bytes | Machine | Adapter string, verbatim |
|---|---|---|---|
| metal | ctypes to the six C entries this lane crosses (`abi_version`, `last_error`, `open`, `submit_batch`, `poll_facts`, `close`); the independent Rust decoder and executor; no surface | darkstar, macOS 26.7.3 (25G342), Apple M1 Pro | `Apple M1 Pro / Metal /  ` (backend 2; Metal reports no driver string) |
| chrome | `demo/p2_server.mjs --headless --replay`: the page decodes with the portable decoder and dispatches through `dao.postgraphics.wgpu.terminal` to `dao.nao.wgpu.web` | darkstar, Google Chrome 159.0.8154.110, `--headless --enable-unsafe-webgpu` | `apple / metal-3 /  /  / fallback False` (vendor, architecture, device, description, `isFallbackAdapter`) |
| vulkan | same ctypes driver and the same tool file as metal | shiva, Linux 7.0.0-44-generic x86_64 | `NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07` (backend 1) |
| jolt | `src/dev/dao/postgraphics/p3_jolt.clj`: `dao.nao.wgpu.jolt` reads each command with the portable decoder, admits it through the shared boundary, lowers it with `batch-abi` and submits through the same C entries of the same dylib | darkstar | `Apple M1 Pro / Metal /  ` (backend 2) |

The same-hardware claim for metal ↔ chrome rests on one machine with one GPU
(`system_profiler` lists a single Apple M1 Pro), Chrome's adapter being the Metal
architecture and `isFallbackAdapter` false. The comparator refuses the chrome lane unless
both hold.

Toolchains. darkstar: cargo 1.100.1 (3acc79c0c 2026-11-05), rustc 1.100.1, Python 3.9.6,
OpenJDK 21.0.2, node v25.6.1, jolt `dev-g25c3a8b7`. shiva: cargo 1.95.0 (f2d3ce0bd
2026-03-21), rustc 1.95.0 (59807616e 2026-04-14), Python 3.12.3. Both crates build with
the lockfile: wgpu 29.0.0 over wgpu-core, wgpu-hal, wgpu-types and naga 29.0.4.

Libraries. darkstar `libjolt_wgpu.dylib` sha256 `979ff252d282d520e84a6594f2fe1eea651bb48e51ec7fe98fbf48e6903920f4`
from `cargo build --release --locked`; 12 exported symbols, the eight ABI entries and the
four RawWindowMetalLayer globals of `exports.darwin`. shiva `libjolt_wgpu.so` sha256
`5f34877630446254899b653d04f63d6ba7f893f1151bf0cae517da921f7fbd1c` from
`cargo build --release --locked --offline`; eight `jolt_wgpu*` symbols by `nm -D`.

## 3. Stream identity

Every lane records the SHA-256 of the bytes it consumed, and the comparator requires it to
equal the digest of the file on disk and the digest in the manifest.

| Batch | Bytes | SHA-256 | metal | chrome | vulkan | jolt |
|---|---:|---|---|---|---|---|
| `a.dwgb` | 161582 | `585b31d49c943fcc04b04cb073694247e27f0898f4135b5ef43f8ef7d6c20581` | same | same | same | same |
| `b.dwgb` | 265607 | `36ed7f151efcccd097127641004c223e3232036c2a9925df6c1e8f50697f5d11` | same | same | same | same |
| `c.dwgb` | 6522 | `d2e3648b0e4af4328625fe6993346c225e72b6ab16b360f08aa2b8b0b71fe576` | same | same | same | same |

`manifest.json` sha256 `962ba99bbd22db0de8517d6770f0d1b16bb8b2de2b3280c33b518e37f34ab5c1`,
identical on both machines. `tools/p3-replay.py` sha256
`102bc685bc3ce20fba0e0622d129467faedd5b89c3321845168fa0f2c8b8ddb3`, the file committed
here and the file that ran on shiva. The browser also checks its own digest against the
manifest's before it reports a row.

Capture files: `metal.json` and `jolt.json` are the same file, sha256
`0cb188e1e42ac8dea53481074a7a5c2fa14b412192c4aaf1647f8dd912bf1fb3`; the Jolt host seam and
the ctypes lane agree byte for byte on all three readbacks. `vulkan.json` sha256
`0c7fc44af67dbb1151e91cbd6c6b2de72fe3d3fcd1f3322dd210f04926f5b6dd`, reproduced by two runs.
`chrome.json` sha256 `2536bb256d2ba72050ee49d6f931f18fc8f9c1758d9bcef7796a00033c5529df`.

## 4. Verdict table

`python3 tools/p3-replay.py build/p3-replay compare`, exit 0, darkstar 01:17:27Z.
Deltas are per pixel in 1/255 units. "Other tier" judges the same row under the tier the
workload was not assigned to.

## Lanes

| Lane | Adapter | Workload | Stream digest (first 16) |
|---|---|---|---|
| metal | Apple M1 Pro / Metal /   (backend 2) | a | 585b31d49c943fcc |
| metal | Apple M1 Pro / Metal /   (backend 2) | b | 36ed7f151efcccd0 |
| metal | Apple M1 Pro / Metal /   (backend 2) | c | d2e3648b0e4af432 |
| chrome | apple / metal-3 /  /  / fallback False | a | 585b31d49c943fcc |
| chrome | apple / metal-3 /  /  / fallback False | b | 36ed7f151efcccd0 |
| chrome | apple / metal-3 /  /  / fallback False | c | d2e3648b0e4af432 |
| vulkan | NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 (backend 1) | a | 585b31d49c943fcc |
| vulkan | NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 (backend 1) | b | 36ed7f151efcccd0 |
| vulkan | NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 (backend 1) | c | d2e3648b0e4af432 |
| jolt | Apple M1 Pro / Metal /   (backend 2) | a | 585b31d49c943fcc |
| jolt | Apple M1 Pro / Metal /   (backend 2) | b | 36ed7f151efcccd0 |
| jolt | Apple M1 Pro / Metal /   (backend 2) | c | d2e3648b0e4af432 |

## Verdicts

| Workload | Pair | Class | Pixels | Max | Mean | p95 | p99 | Outliers % | Tile mean | Tile outliers % | Verdict | Other tier |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| A | metal ↔ chrome | Strict same-hardware cross-API | 10240 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| A | metal ↔ vulkan | Tier tight cross-hardware | 10240 | 1 | 0.038770 | 0 | 1 | 0.000000 | 0.138672 | 0.000000 | PASS | PASS |
| A | chrome ↔ vulkan | Tier tight cross-hardware | 10240 | 1 | 0.038770 | 0 | 1 | 0.000000 | 0.138672 | 0.000000 | PASS | PASS |
| A | metal ↔ CPU | Tier tight against CPU reference | 10240 | 161 | 0.027344 | 0 | 0 | 0.058594 | 0.200195 | 0.292969 | PASS | PASS |
| A | metal ↔ CPU | Strict deterministic samples | 1411 | 2 | 0.053154 | 1 | 1 | 0.000000 | 0.075000 | 0.000000 | PASS |  |
| A | chrome ↔ CPU | Tier tight against CPU reference | 10240 | 161 | 0.027344 | 0 | 0 | 0.058594 | 0.200195 | 0.292969 | PASS | PASS |
| A | chrome ↔ CPU | Strict deterministic samples | 1411 | 2 | 0.053154 | 1 | 1 | 0.000000 | 0.075000 | 0.000000 | PASS |  |
| A | vulkan ↔ CPU | Tier tight against CPU reference | 10240 | 161 | 0.057227 | 0 | 1 | 0.058594 | 0.306641 | 0.292969 | PASS | PASS |
| A | vulkan ↔ CPU | Strict deterministic samples | 1411 | 2 | 0.236003 | 1 | 1 | 0.000000 | 0.318182 | 0.000000 | PASS |  |
| A | jolt ↔ metal | Strict Jolt host seam over one library | 10240 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| A | jolt ↔ CPU | Jolt host Tier tight against CPU reference | 10240 | 161 | 0.027344 | 0 | 0 | 0.058594 | 0.200195 | 0.292969 | PASS | PASS |
| A | jolt ↔ CPU | Jolt host Strict deterministic samples | 1411 | 2 | 0.053154 | 1 | 1 | 0.000000 | 0.075000 | 0.000000 | PASS |  |
| B | metal ↔ chrome | Strict same-hardware cross-API | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| B | metal ↔ vulkan | Tier loose cross-hardware | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| B | chrome ↔ vulkan | Tier loose cross-hardware | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| B | metal ↔ CPU | Tier loose against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| B | chrome ↔ CPU | Tier loose against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| B | vulkan ↔ CPU | Tier loose against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| B | jolt ↔ metal | Strict Jolt host seam over one library | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| B | jolt ↔ CPU | Jolt host Tier loose against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| C | metal ↔ chrome | Strict same-hardware cross-API | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | metal ↔ vulkan | Strict probe | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | chrome ↔ vulkan | Strict probe | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | metal ↔ CPU | Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | chrome ↔ CPU | Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | vulkan ↔ CPU | Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | jolt ↔ metal | Strict Jolt host seam over one library | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | jolt ↔ CPU | Jolt host Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |

§9.5 gate CLOSES

## 5. Metric and classes

The comparator implements the amended §9 (architect ruling 1797705172000) as written:

- `d(p)` is the per-pixel maximum of the RGB channel deltas. Alpha is checked once per
  image: every capture and every reference must be uniformly opaque, or the comparison is
  refused as a difference of alpha convention.
- A tier is `[mean p95 p99 outlier-percent tile-mean]` with nearest-rank percentiles.
  A row passes when its mean, p95 and p99 are inside the first three bounds, the fraction
  of pixels above 2/255 inside the fourth, the mean of every non-overlapping 32×32 tile
  (edge tiles clipped) inside the last, and each tile's outlier fraction inside four
  times the frame's.
- `tight` is `[1 2 2 0.5 4]`, `loose` is `[2 4 8 2 8]`, `strict` is the zero-outlier bound
  `max ≤ 2`.

Classes as declared. metal ↔ chrome is the same-hardware cross-API comparison and is
strict for every workload. C is an affine NV12→RGB probe with matched siting, range and
filtering and is strict against every lane and against the CPU reference. A and B are
judged by their tier against vulkan and against the CPU reference; A additionally keeps
P2's comparison on its 1411 deterministic interior samples, which excludes triangle edges
and texel ties, under the strict bound.

One discrepancy, recorded because it touches the gate's definition. The brief and the
orchestrator's tracker attach the tight tier to the skinned workload and the loose tier to
the UI and video workloads. The architect's ruling attaches the tight tier to V:525's
workload A, the nested stencil UI, and the loose tier to B and C, the skinned PBR among
them. The two disagree on exactly A and B here. The comparator therefore prints both
verdicts. B is exact on every lane, so it passes the tight tier as well, and a pass under
the tight tier implies one under the loose tier. No cell depends on the mapping. Which
lettering is canonical is for the Architect to say; the harness declares the brief's.

## 6. Verification

| Check | Command | Result |
|---|---|---|
| Emit | `bb demo:p3-replay` | exit 0; three batches, digests as in §3 |
| metal lane | `python3 tools/p3-replay.py build/p3-replay native metal <dylib>` | exit 0 |
| chrome lane | `bb demo:p2-chrome --headless --replay build/p3-replay` | exit 0; build 87 files, 0 compiled, 0 warnings |
| jolt lane | `python3 tools/p3-replay.py build/p3-replay jolt <dylib> --jolt "$JOLT_HOME/bin/jolt"` | exit 0 |
| vulkan lane (shiva) | `python3 tools/p3-replay.py final2 native vulkan <so>` with `PATH="$HOME/.cargo/bin:$PATH"` | exit 0; `journalctl -k -b 0` lines matching `NVRM\|Xid`: 37 before, 37 after |
| Comparator | `python3 tools/p3-replay.py build/p3-replay compare` | exit 0, `§9.5 gate CLOSES` |
| Comparator selftest | `python3 tools/p3-replay.py build/p3-replay selftest` (darkstar 3.9.6 and shiva 3.12.3) | exit 0 on both |
| P2 headless demo | `bb demo:p2-headless` | exit 0; history `:segment/blake3-f0de94f3c8c3918e7f43c9901f4aa5569ed4964b42eddddc62bb84fc7e9132c5` |
| P2 Chrome demo, not replay | `bb demo:p2-chrome --headless` | exit 0; fixture probes at max delta 0, 0, 0, 1, 2, 1 against the references |
| Node, focused | `node target/node-tests.js --test=` ten namespaces: `dao.nao.wgpu.{web,command,boundary,word,flat-codec,batch-abi,open-gpu}-test`, `dao.postgraphics.wgpu.terminal-test`, `yang.postgraphics.wgpu.{composer,media}-test` | 103 tests, 2179 assertions, 0 failures, 0 errors |
| Jolt batch check (U2) | `jolt -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt` against the release dylib | exit 0 |
| clj-kondo | `clj-kondo --config-dir <project .clj-kondo> --lint` the four touched Clojure files | 0 errors, 0 warnings |
| cljstyle | `cljstyle check` on the four touched Clojure files | clean |
| Rust | none touched: `git diff 2a2c4ccaa --stat -- native src/cljc src/jolt` is empty | rustfmt and clippy not applicable |
| JS, Python | `node --check demo/p2_server.mjs`; `python3 -m py_compile tools/p3-replay.py`; `ast.parse(feature_version=(3, 9))` | clean |

The selftest is the ruling's mutation checks on a synthetic frame of axis-aligned
rectangles: identical frames pass every class; one 255/255 pixel at a rectangle corner
fails strict and passes both tiers; one blank 32×32 tile fails both tiers on tile mean,
tile outliers and the global bounds; a frame shifted by one pixel fails strict and both
tiers.

Not completed: the whole Node lane (`bb test:cljs`, 345 namespaces in the bundle) was
started twice and stopped by me before its summary printed. Each run had printed 79
namespaces, through `dao.postgraphics.world-test`, with no failure among them. That test
runs for minutes and I did not wait for the remaining 266. It is not claimed.

## 7. The WIP: kept, fixed, reverted, changed

Kept from `ed80bc28e`:

- the three programs and the emitter's shape: build with the P2 builders, encode with U1,
  write before any handler opens;
- the ctypes driver, essentially as written: six C entries by `ctypes`, a fresh ABI
  process per workload so the batch's epoch 1 is the device's epoch 1, refusal on any
  failed fact, the readback checked against the request, the submitted request list
  checked against the batch;
- the server's `--replay DIR` mode on the existing P2 demo path and the three adapter
  fields added to the web handler's `ready` fact;
- the comparator's skeleton: lane capture files, the digest equality requirement, the
  strict same-GPU pair, a class per workload.

Fixed:

- `p2_browser.cljs` did not compile. The reader stopped at
  `Unexpected EOF while reading item 9 of list, starting at line 97`, so the Chrome leg had
  never run. Rewritten as `sha-256`, `replay-row!`, `replay-batch!`, `replay-probe!` and
  `run-replay!`. The workload list is now read from the manifest instead of being repeated
  in the browser, and the browser refuses a batch whose digest differs from the emitter's.

Reverted:

- `p2_stencil.clj` had `:depth-load :clear :depth-store :discard :depth-clear 1` replaced
  by `:depth-read-only? true`. The original text was submitted to both native executors and
  to Chrome and rendered correctly on all three, so the change was not needed. The file is
  master's again and B's batch encodes the original text.

Changed:

- the comparator now follows the amendment: RGB per-pixel deltas, 32×32 tiles, the tile
  outlier-fraction bound and the tier table pinned in the manifest. The WIP compared
  8×8 tile means only and kept the classes in its own constants.
- both tier verdicts are printed (§5); `verdict.json` is written beside the table.
- the manifest carries the depth pin, the tier table, the tile and outlier constants and
  the re-encode and plane-oracle checks of §1.
- the Jolt host lane and the `jolt` subcommand; the `demo:p3-replay` task; the selftest.

## 8. Peer honesty appendix

Handler-only accommodations. These are the only places a host differs, and each is in a
handler or in the driver around it, never in a program:

1. Web handler, `src/cljs/dao/nao/wgpu/web.cljs`: the `ready` fact's adapter map gained
   `:device`, `:description` and `:fallback?`. Evidence only; no portable code reads them.
2. Native lanes, both: one process per workload. The Rust ABI numbers the epochs of a
   process's contexts from its shared device pool, so a second context in one process is at
   epoch 2 and refuses an epoch-1 batch as `:stale`. That refusal is correct and was
   observed, not inferred: the first Jolt driver replayed all three workloads in one
   process and B came back with seven `:stale` refusals at epoch 2. The batches are not
   rewritten; each replay starts a process of its own, as the WIP's ctypes driver already
   did.
3. Jolt handler, by its own design: it re-encodes admitted commands through `batch-abi`
   with physical backing IDs before `submit_batch`. That is the seam's transport, and it
   produced pixels identical to the ctypes lane's.

Zero executor or workload divergence. No per-host variant of a workload or executor was
written in this unit. The executors are the three that existed: the Rust batch executor,
`dao.nao.wgpu.web`, and the Jolt FFI seam over the same Rust executor. `git diff 2a2c4ccaa
--stat -- src/cljc src/jolt native` is empty: the portable core, the Jolt host sources and
the Rust crate are untouched. `p2_stencil.clj` differs from the WIP only by the revert.

Scope and things not exercised:

- The brief's C is the U3 plane conversion. V:525's workload C is YUV planes composed with
  3D and overlapping UI, and its row also names asymmetric orientation, near-plane and
  shadow probes. None of those were replayed here. The composed scene exists as P2's
  `yuv-3d-hud` fixture and ran on the mock and Chrome in the P2 demo regression, but not
  through this harness on three hosts.
- `depth32float` is pinned and asserted for A at emit, and A is the depth-tested
  comparison the tiers were created for: metal ↔ vulkan differs by at most 1 on the whole
  frame with no outlier, so no silhouette flip appears between the two float-depth
  rasterizers on this scene. A direct readback of the depth aspect is not expressible in
  the portable vocabulary (`:readback-format` admits `rgba8unorm`, `bgra8unorm`, `r32uint`
  and `rgba16float`), so that evidence remains U0's and U4's.
- Offscreen render and readback only. No surface, presentation or scanout. No HDR; the
  linear HDR tolerances are still unpinned.
- No D3D12 or WARP lane; U4 owns that column. No Jolt runtime exists on shiva, so the
  Vulkan leg is ctypes only.
- The pure-software mock host was not replayed from the emitted bytes. Each lane is
  compared against the CPU reference instead, and `demo:p2-headless` was re-run on the same
  three program texts in memory.

Environment, verbatim where it failed:

- `shadow.cljs.devtools.cli release p2-chrome` under the shell's default
  `JAVA_HOME=/opt/homebrew/opt/openjdk@17` fails with
  `java.lang.UnsupportedClassVersionError: com/google/javascript/jscomp/CompilerOptions has been compiled by a more recent version of the Java Runtime (class file version 65.0), this version of the Java Runtime only recognizes class file versions up to 61.0`.
  Every CLJS run here used the mise-pinned OpenJDK 21.0.2.
- A fresh worktree has no `node_modules`: `The required JS dependency "@noble/hashes/blake3.js" is not available`. `bb deps:npm` installs it.
- `bb` and `cljstyle` are mise shims and the worktree's `mise.toml` is untrusted there:
  `mise ERROR Config files in ~/workspace/datomworld-p3-u5-replay/mise.toml are not trusted.` I did not run `mise trust`; I called the installed binaries by path.
- `cljstyle check bb.edn` reports formatting in regions this unit did not touch. `bb.edn`
  is outside the pre-commit formatter's file set; I left those regions alone.
- The Jolt lane needs `libjolt_crypto`, which the worktree lacked. Built there from the
  current `native/jolt-crypto` source with the pinned CMake 4.4.4, against BLAKE3 1.8.7
  (`libblake3.a` sha256 `ee55c921…`, equal to the main checkout's build record) and the
  declared libcrypto; exports match the ten-symbol allowlist.
- shiva received an archive of `native/jolt-wgpu`, `native/jolt-wgpu-codec`,
  `src/cljc/dao/nao/wgpu/flat_v1.cljc`, `test/fixtures/postgraphics/v11/p3-u1` and
  `tools/p3-replay.py` (sha256 `ab90c6aaef3f1242ca21c3bd5095b3051cf0da1d94a62318aa341133045f7579`),
  then the final tool, manifest and batches as single files.

## 9. Reproduction

darkstar, worktree root, with Java 21 and node 25.6.1 on the path:

```sh
cargo build --release --locked --manifest-path native/jolt-wgpu/Cargo.toml
bb demo:p3-replay
python3 tools/p3-replay.py build/p3-replay native metal native/jolt-wgpu/target/release/libjolt_wgpu.dylib
bb demo:p2-chrome --headless --replay build/p3-replay
python3 tools/p3-replay.py build/p3-replay jolt native/jolt-wgpu/target/release/libjolt_wgpu.dylib --jolt "$JOLT_HOME/bin/jolt"
python3 tools/p3-replay.py build/p3-replay selftest
python3 tools/p3-replay.py build/p3-replay compare
```

shiva, from a tree holding the two crates, the codec schema, the U1 fixtures and the tool:

```sh
export PATH="$HOME/.cargo/bin:$PATH"
cargo build --release --locked --offline --manifest-path native/jolt-wgpu/Cargo.toml
python3 tools/p3-replay.py DIR native vulkan native/jolt-wgpu/target/release/libjolt_wgpu.so
```

Copy `DIR/vulkan.json` back beside the other captures, then `compare`.

Evidence. darkstar: `build/p3-replay/` in the worktree (batches, manifest, four capture
files, `verdict.json`; git-ignored). shiva: `~/ci/p3-u5-tIm6cr/` (`final2/`). Logs of every
command above are under `/tmp/p3-u5/logs/` on darkstar, which does not survive a reboot.


---

# ADDENDUM 2026-12-20 — U5 R2: composed workload C, canonical §9 tier mapping, depth probes, amendment application

Completed-GMT: 2026-12-20 02:19:02 GMT
Completed-Local: 2026-12-20 09:19:02 +0700
Coding-Agent: glm-startplan-subagent
Model: GLM-5.4

Branch `feat/p3-u5-replay-parity`, fast-forwarded to `origin/master` `caa1e32f5` before any edit.
Commit `d797e90cd` carries the harness, the probes and the two design documents; the commit after
it carries this addendum. No master operation.

The 362 lines above this heading are the turn-1 record, untouched (sha256
`b800af9b8092350bc1294385285722a64a2882ab3497450b8c3b05bf6297520c`). Where this addendum disagrees with them it supersedes them: the record's letters
were inverted (its "A" was the skinned fox, its "B" the stencil UI) and its workload C was the
affine plane probe, not V:525's composed workload.

## 1. Disposition

**§9.5 gate CLOSES WITH CONDITIONS — conditions met.**

| Condition (architect adjudication 1797718900000) | Status | Where |
|---|---|---|
| (1) `yuv-3d-hud` replayed unchanged on metal, chrome, vulkan and jolt under the loose tier against the CPU composite golden | MET | §4 |
| (2) Canonical tier mapping pinned to V:525 identity in manifest and contract; amendment text applied to V:525 and to W §9 item 5 | MET | §3, §8 |
| (3) V:525's asymmetric-orientation, near-plane and shadow probes and the D3D12 workload-parity leg explicitly replayed or declared OPEN | MET: the three probes are replayed and exact on all four lanes (§6); the D3D12 leg and four further items are declared OPEN (§9) | §6, §9 |

That is the engineer's statement on the evidence below. Accepting the gate, the reading of
"asymmetric orientation" in §6 and the OPEN list belongs to the Architect.

## 2. What changed

| File | Change |
|---|---|
| `src/dev/dao/postgraphics/p3_replay.clj` | Workloads re-keyed to the V:525 letters; workload C is `stage/input` over `p2-headless/plane-input` of the same two fixture samples P2 uses; tiers keyed by bound with A's p95 absent; `parity-tiers` mapping and per-row `v525` and `history` in manifest format 2 |
| `src/dev/dao/postgraphics/p3_depth_probes.clj` | New. One program holding the near-plane, off-centre-frustum and shadow probes, with its CPU reference |
| `src/dev/dao/postgraphics/p2_headless.clj` | `input` made public as `plane-input` so the emitter builds C from P2's own input builder; two call sites renamed, no behaviour change |
| `tools/p3-replay.py` | Keyed tiers; jolt is a required lane; chrome architecture asserted; host fingerprint on every capture and checked for same-hardware rows; V:525 letters in the tables; selftest gained the uniform +3/255 drift case |
| `demo/p2_server.mjs` | Replay route accepts multi-letter batch names; stamps the host on Chrome captures |
| `bb.edn` | `demo:p3-replay` doc names the workloads and probes |
| `docs/design/dao.postgraphics.v11.md`, `docs/design/dao.nao.wgpu.md` | Amendment 1797705172000 §4.1, §4.2, §4.3 and the two §4.4 doc rows applied verbatim (§8) |

`git diff caa1e32f5 d797e90cd -- native src/cljc src/jolt src/cljs test` is empty: the portable
core, the Rust crate, the Jolt sources and the fixtures are untouched. Each program is still
emitted once and consumed as the same bytes by every host.

## 3. Canonical mapping

The manifest (format 2) carries `parity-tiers {"A" "tight", "B" "loose", "C" "loose"}` and each
row its letter and tier; `compare` refuses a lettered row whose tier is not its letter's.

| §9 letter | Program | Content | Depth attachment | Tier | Bounds, 1/255 units |
|---|---|---|---|---|---|
| A | `a.dwgb` | Nested stencil UI with outlined curved text | `depth24plus-stencil8` | tight | mean 1, p99 2, outliers 0.5%, tile mean 4; p95 unbounded |
| B | `b.dwgb` | Animated skinned glTF PBR, fox at walk tick 7 | `depth32float` | loose | mean 2, p95 4, p99 8, outliers 2%, tile mean 8 |
| C | `c.dwgb` | YUV planes plus 3D and overlapping UI (`yuv-3d-hud`) | `depth32float` | loose | as B |
| none | `nv12-plane.dwgb` | Affine NV12 to RGB, a strict probe and not a workload | none | strict | zero outliers, max 2 |
| none | `depth-probes.dwgb` | Near-plane, off-centre-frustum and shadow probes, strict | `depth32float` | strict | zero outliers, max 2 |

The emitter still refuses a program whose depth attachments differ from the pinned ones.

| Program | Bytes | Commands | Extent | sha256 | History address |
|---|---:|---:|---|---|---|
| A | 265607 | 7 | 80x44 | `36ed7f151efcccd097127641004c223e3232036c2a9925df6c1e8f50697f5d11` | `blake3-5ddbec91b9107de1bc0e57fdc3438f2c0ef88ed4c3a87616729a41acd4a9338d` |
| B | 161582 | 11 | 128x80 | `585b31d49c943fcc04b04cb073694247e27f0898f4135b5ef43f8ef7d6c20581` | `blake3-8b714b4e32c0f55a10a0492e27da061c230962565c38004d681da460468bb416` |
| C | 24281 | 14 | 128x36 | `6b61961d1ea3b2c025e249dd16cf64b493478c87c8309ef1b791d92419d344f5` | `blake3-2747ab7d95f05aabe14ebb039ca70dbf59e3667cb0318b255cf001206e281da9` |
| nv12-plane | 6522 | 6 | 64x36 | `d2e3648b0e4af4328625fe6993346c225e72b6ab16b360f08aa2b8b0b71fe576` | `blake3-37005bfd08dc95a71dae1f24bbd18ffb7c5d522a87bc02a3e574fe2bb38f96bc` |
| depth-probes | 6777 | 12 | 192x36 | `1ef049de326c071ecd2dda180b380960ad23b7798df80c5204723b7e82f8b275` | `blake3-cb05e8fad4d3b85e4c7b838e455b3d14430d238b4b03938a912aa116d0f6cab3` |

`a`, `b` and `nv12-plane` are byte-identical to turn 1's `b`, `a` and `c`: the same three programs
under their canonical letters. `c` and `depth-probes` are new to the replay matrix.

## 4. Composed workload C, unchanged

C is built exactly as P2's harness builds it: `stage/input` over `plane-input` of
`sets/nv12-bt709-sdr-full/f0.sample.edn` and `sets/p010-bt709-sdr-padded/f0.sample.edn`. Its CPU
reference is that call's `:fixture :golden`, the composite of `p2_stage.clj:155-173`.

Proof it is P2's program: the manifest's history address of each workload equals the history P2
recorded for it, in the headless smoke and in the Chrome smoke, both regenerated this round by
`bb demo:p2-headless` and `bb demo:p2-chrome --headless` (exit 0 each):

| Workload | P2 sample | History address, P2 headless, P2 Chrome and this manifest |
|---|---|---|
| A | `:nested-stencil/curved-text` | `blake3-5ddbec91b9107de1bc0e57fdc3438f2c0ef88ed4c3a87616729a41acd4a9338d` |
| B | `:fox-body/walk-tick-7` | `blake3-8b714b4e32c0f55a10a0492e27da061c230962565c38004d681da460468bb416` |
| C | `:yuv-3d-hud/sdr` | `blake3-2747ab7d95f05aabe14ebb039ca70dbf59e3667cb0318b255cf001206e281da9` |

P2's Chrome smoke this round reports `:yuv-3d-hud/sdr` at max-delta 1 against the golden, as at
its exit.

### Composed-C verdict table

The required cells are the four "against CPU reference" rows under the loose tier (mean 2, p95 4,
p99 8, outliers 2%, tile mean 8). All eight pass; the four reference rows also pass the tight tier.

```text
| Workload | Pair | Class | Pixels | Max | Mean | p95 | p99 | Outliers % | Tile mean | Tile outliers % | Verdict | Other tier |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| C | metal ↔ chrome | Strict same-hardware cross-API | 4608 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | metal ↔ vulkan | Tier loose cross-hardware | 4608 | 1 | 0.047309 | 0 | 1 | 0.000000 | 0.218750 | 0.000000 | PASS | PASS |
| C | chrome ↔ vulkan | Tier loose cross-hardware | 4608 | 1 | 0.047309 | 0 | 1 | 0.000000 | 0.218750 | 0.000000 | PASS | PASS |
| C | metal ↔ CPU | Tier loose against CPU reference | 4608 | 1 | 0.046224 | 0 | 1 | 0.000000 | 0.125000 | 0.000000 | PASS | PASS |
| C | chrome ↔ CPU | Tier loose against CPU reference | 4608 | 1 | 0.046224 | 0 | 1 | 0.000000 | 0.125000 | 0.000000 | PASS | PASS |
| C | vulkan ↔ CPU | Tier loose against CPU reference | 4608 | 1 | 0.092231 | 1 | 1 | 0.000000 | 0.250000 | 0.000000 | PASS | PASS |
| C | jolt ↔ metal | Strict Jolt host seam over one library | 4608 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | jolt ↔ CPU | Jolt host Tier loose against CPU reference | 4608 | 1 | 0.046224 | 0 | 1 | 0.000000 | 0.125000 | 0.000000 | PASS | PASS |
```

On metal, chrome and jolt 213 of 4608 pixels differ from the golden by 1/255 and none by more; on
vulkan 425 do. No pixel exceeds 2/255 on any lane, so occlusion and order are the reference's on
every host: the near triangle wins over the far one, both over the two planes, the translucent HUD
over all three.

## 5. Whole matrix

`python3 tools/p3-replay.py build/p3-replay compare`: exit 0, 44 rows, 44 PASS, 0 FAIL, 0 BLOCKED
(A 8, B 12, C 8, `nv12-plane` 8, `depth-probes` 8). Stream digests equal the manifest on every
lane and host. Captures of metal, chrome and jolt are pixel-identical for all five programs; the
vulkan capture is pixel-identical for A, `nv12-plane` and `depth-probes` and differs by 1/255 on
single pixels for B and C.

| Lane | Host fingerprint | Adapter |
|---|---|---|
| metal | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) |
| chrome | darkstar (arm64, darwin 25.6.0) | apple / metal-3 /  /  / fallback False |
| vulkan | shiva (x86_64, Linux-7.0.0-44-generic-x86_64-with-glibc2.39) | NVIDIA GeForce RTX 4070 SUPER / Vulkan / NVIDIA 580.196.07 (backend 1) |
| jolt | darkstar (arm64, macOS-26.7.3-arm64-arm-64bit) | Apple M1 Pro / Metal /   (backend 2) |

The strict same-hardware row (metal against chrome) and the strict Jolt-seam row were admitted
because their captures' fingerprints agree on node and machine; the comparator blocks both rows
when they do not.

```text
| Workload | Pair | Class | Pixels | Max | Mean | p95 | p99 | Outliers % | Tile mean | Tile outliers % | Verdict | Other tier |
|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|
| A | metal ↔ chrome | Strict same-hardware cross-API | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| A | metal ↔ vulkan | Tier tight cross-hardware | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | chrome ↔ vulkan | Tier tight cross-hardware | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | metal ↔ CPU | Tier tight against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | chrome ↔ CPU | Tier tight against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | vulkan ↔ CPU | Tier tight against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| A | jolt ↔ metal | Strict Jolt host seam over one library | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| A | jolt ↔ CPU | Jolt host Tier tight against CPU reference | 3520 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS | PASS |
| B | metal ↔ chrome | Strict same-hardware cross-API | 10240 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| B | metal ↔ vulkan | Tier loose cross-hardware | 10240 | 1 | 0.038770 | 0 | 1 | 0.000000 | 0.138672 | 0.000000 | PASS | PASS |
| B | chrome ↔ vulkan | Tier loose cross-hardware | 10240 | 1 | 0.038770 | 0 | 1 | 0.000000 | 0.138672 | 0.000000 | PASS | PASS |
| B | metal ↔ CPU | Tier loose against CPU reference | 10240 | 161 | 0.027344 | 0 | 0 | 0.058594 | 0.200195 | 0.292969 | PASS | PASS |
| B | metal ↔ CPU | Strict deterministic samples | 1411 | 2 | 0.053154 | 1 | 1 | 0.000000 | 0.075000 | 0.000000 | PASS |  |
| B | chrome ↔ CPU | Tier loose against CPU reference | 10240 | 161 | 0.027344 | 0 | 0 | 0.058594 | 0.200195 | 0.292969 | PASS | PASS |
| B | chrome ↔ CPU | Strict deterministic samples | 1411 | 2 | 0.053154 | 1 | 1 | 0.000000 | 0.075000 | 0.000000 | PASS |  |
| B | vulkan ↔ CPU | Tier loose against CPU reference | 10240 | 161 | 0.057227 | 0 | 1 | 0.058594 | 0.306641 | 0.292969 | PASS | PASS |
| B | vulkan ↔ CPU | Strict deterministic samples | 1411 | 2 | 0.236003 | 1 | 1 | 0.000000 | 0.318182 | 0.000000 | PASS |  |
| B | jolt ↔ metal | Strict Jolt host seam over one library | 10240 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| B | jolt ↔ CPU | Jolt host Tier loose against CPU reference | 10240 | 161 | 0.027344 | 0 | 0 | 0.058594 | 0.200195 | 0.292969 | PASS | PASS |
| B | jolt ↔ CPU | Jolt host Strict deterministic samples | 1411 | 2 | 0.053154 | 1 | 1 | 0.000000 | 0.075000 | 0.000000 | PASS |  |
| C | metal ↔ chrome | Strict same-hardware cross-API | 4608 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | metal ↔ vulkan | Tier loose cross-hardware | 4608 | 1 | 0.047309 | 0 | 1 | 0.000000 | 0.218750 | 0.000000 | PASS | PASS |
| C | chrome ↔ vulkan | Tier loose cross-hardware | 4608 | 1 | 0.047309 | 0 | 1 | 0.000000 | 0.218750 | 0.000000 | PASS | PASS |
| C | metal ↔ CPU | Tier loose against CPU reference | 4608 | 1 | 0.046224 | 0 | 1 | 0.000000 | 0.125000 | 0.000000 | PASS | PASS |
| C | chrome ↔ CPU | Tier loose against CPU reference | 4608 | 1 | 0.046224 | 0 | 1 | 0.000000 | 0.125000 | 0.000000 | PASS | PASS |
| C | vulkan ↔ CPU | Tier loose against CPU reference | 4608 | 1 | 0.092231 | 1 | 1 | 0.000000 | 0.250000 | 0.000000 | PASS | PASS |
| C | jolt ↔ metal | Strict Jolt host seam over one library | 4608 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| C | jolt ↔ CPU | Jolt host Tier loose against CPU reference | 4608 | 1 | 0.046224 | 0 | 1 | 0.000000 | 0.125000 | 0.000000 | PASS | PASS |
| nv12-plane | metal ↔ chrome | Strict same-hardware cross-API | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | metal ↔ vulkan | Strict probe | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | chrome ↔ vulkan | Strict probe | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | metal ↔ CPU | Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | chrome ↔ CPU | Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | vulkan ↔ CPU | Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | jolt ↔ metal | Strict Jolt host seam over one library | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| nv12-plane | jolt ↔ CPU | Jolt host Strict probe against CPU reference | 2304 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | metal ↔ chrome | Strict same-hardware cross-API | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | metal ↔ vulkan | Strict probe | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | chrome ↔ vulkan | Strict probe | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | metal ↔ CPU | Strict probe against CPU reference | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | chrome ↔ CPU | Strict probe against CPU reference | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | vulkan ↔ CPU | Strict probe against CPU reference | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | jolt ↔ metal | Strict Jolt host seam over one library | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
| depth-probes | jolt ↔ CPU | Jolt host Strict probe against CPU reference | 6912 | 0 | 0.000000 | 0 | 0 | 0.000000 | 0.000000 | 0.000000 | PASS |  |
```

## 6. The depth probes

V:525 asks the three workloads to "include asymmetric orientation, near-plane and shadow
probes". No such probe existed anywhere in the repository (`grep -ri "near-plane\|asymmetric"` over
`src`, `test` and `tools` finds no probe), so there was nothing to replay; one program was written
for them. It renders three viewports of 64x36 into one 192x36 `rgba8unorm` frame, all depth
attachments `depth32float`, flat colour only:

- **Near plane.** A triangle in a plane that crosses the near plane of a perspective camera
  (near 1, far 20); the half behind the near plane is clipped by the host and the cut is a visible
  edge. A second triangle at eye depth 4 is drawn first and is depth-tested against.
- **Asymmetric orientation.** Two rotated squares under an off-centre frustum
  (l -0.3, r 0.7, b -0.2, t 0.8, near 0.5, far 12). The nearer square is drawn first; the farther
  one, drawn second, must fail the depth test where they overlap.
- **Shadow.** An orthographic light over the camera's shoulder renders a rotated square into a
  32x32 `depth32float` map in the first pass step; the second step samples it with `textureLoad`
  on a `texture_depth_2d` and compares against a constant bias. The occluder itself is then drawn
  over the ground.

The reference rasterizes the same triangles in binary64 and throws at emit if any pixel centre's
coverage rests within 1e-3 pixel of an edge, if any depth decision rests within 1e-5 of clip
depth, or if any receiver centre rests within 1e-3 texel of a shadow-map boundary. The light frame
is aligned so a texel is two pixels on two, offset by a quarter. A scene that fails a margin is
refused rather than tolerated; the first near-plane triangle tried was refused exactly so (an edge
through a pixel centre) and reshaped.

The CPU reference, one character per 2x2 pixels (`F` near-plane triangle, `B` far triangle,
`n` and `f` the squares, `O` occluder, `S` umbra, space lit ground, `.` clear):

```text
.........BBBBBBBFFFFFFFFFF......................................                                
.........BBBBBBBFFFFFFFFFF......................................                                
........BBBBBBBBFFFFFFFFFFF........................fffff........                                
........BBBBBBBBFFFFFFFFFFF................nn...fffffffff.......                  OO    SSS     
........BBBBBBBBFFFFFFFFFFFF...............nnnnnnnnnffffff......               OOOOOOSSSSSSS    
........BBBBBBBBFFFFFFFFFFFF..............nnnnnnnnnnffffff......            OOOOOOOOOSSSSSSS    
.......BBBBBBBBBFFFFFFFFFFFFF.............nnnnnnnnnnfff.........           OOOOOOOOOOSSSSSSS    
.......BBBBBBBBBFFFFFFFFFFFFFF...........nnnnnnnnnn.............           OOOOOOOOOOOSSSSSSS   
.......BBBBBBBBBFFFFFFFFFFFFFF...........nnnnnnnnnn.............            OOOOOOOOOOSSSSSSS   
......BBBBBBBBBBFFFFFFFFFFFFFFF.................nn..............            OOOOOOOOOOSSSSSSS   
......BBBBBBBBBBFFFFFFFFFFFFFFF.................................             OOOOOOOOOOSSSSSSS  
......BBBBBBBBBBFFFFFFFFFFFFFFFF................................             OOOOOOOOOOSSSSSSS  
......BBBBBBBBBBFFFFFFFFFFFFFFFF................................             OOOOOOOOSSSSSS     
.....BBBBBBBBBBBFFFFFFFFFFFFFFFF................................              OOOO   SSSS       
.....BBBBBBBBBBBFFFFFFFFFFFFFFFF................................              OO     S          
.....BBBBBBBBBBBFFFFFFFFFFFFFFFF................................                                
....BBBBBBBBBBBBFFFFFFFFFFFFFFFF................................                                
................FFFFFFFFFFFFFFFF................................
```

Result: 6912 pixels, max 0, on metal, chrome, vulkan and jolt against the reference and in every
pair — the same eight zero rows `nv12-plane` has in §5. The reference holds 2642 clear, 1646 lit,
1014 `F`, 625 `B`, 370 `O`, 288 `S`, 208 `n` and 119 `f` pixels.

**Reading, for the Architect.** §9 does not define "asymmetric orientation". It is read here as an
off-centre frustum. The probes and their reference were written by the agent reporting them and
are unreviewed.

## 7. The reviewer's four P3s (1797717766000)

| P3 | Resolution |
|---|---|
| P3-1, tight tier carried a p95 bound the ruling leaves blank | Tiers are keyed by bound and tight names no p95; the manifest is `{:mean 1 :p99 2 :outlier-percent 0.5 :tile-mean 4}`. No verdict changes |
| P3-2, chrome check asserted vendor and fallback but not the architecture; prose overstated | `load_capture` now requires vendor `apple`, an architecture beginning `metal` (observed `metal-3`) and `fallback?` false. The prose in §5 states exactly that |
| P3-3, selftest lacked the amendment's +3/255 drift falsifier | Case "uniform +3/255 drift" added: tight fails on mean and p99, loose on mean. The edge-pixel case is now a true 255/255 flip (it was 155) |
| P3-4, captures carried no host identity | Every capture row carries `{node, machine, system}`. `compare` refuses a row without one, a lane whose rows come from more than one host, and blocks a same-hardware row whose fingerprints differ |

## 8. Amendment application

Applied verbatim from ruling 1797705172000:

- §4.1: the "Three workloads" row of `dao.postgraphics.v11.md` §9 replaced in full.
- §4.2: the "SDR parity tiers" paragraph inserted after the §9 matrix, before "P3 offline fixtures".
- §4.3: `dao.nao.wgpu.md` §9 item 5 replaced in full.
- §4.4 item 1: W §8.2 Unit-2 spot-check now reads "the browser-leg SDR Chrome spot-check at the v11
  §9 parity tiers (strict ≤2/255 probes plus tiered full-workload bounds)". The Unit-1 NV12/P010
  bound is unchanged.
- §4.4 item 2: V §8 P2 row now reads "at the §9 SDR parity tiers". The P1 row is unchanged.

`grep -n "2/255"` over both documents, every hit reconciled:

| Hit | Disposition |
|---|---|
| v11:496, P1 row "CPU-covered readbacks within 2/255" | Frozen controlled traces; kept per §4.4 |
| v11:530, "SDR parity tiers" paragraph | The §4.2 text |
| wgpu:924, Unit-1 NV12/P010 at ≤2/255 | Affine strict probe; kept per §4.4 |
| wgpu:929, Unit-2 spot-check | The §4.4 item 1 text |
| wgpu:1019, 1023, §9 item 5 | The §4.3 text |

§4.4 item 3 is not applied; see OPEN 2.

## 9. OPEN declarations

Nothing below is claimed as done.

1. **D3D12 workload-parity leg — OPEN**, pending a kraken replay decision. No D3D12 host is in
   this brief. U4's 142/0 is probe correctness, not a three-workload replay. A replay needs one
   lane-specific datum added to the tool (`("d3d12", 3)` in `NATIVE_LANES`, the backend tag the
   ready fact must carry), the emitted directory and the tool on kraken, `native` against the U4
   library, and the capture copied back. Written here, unrun.
2. **`colour-facts.edn` `:tolerances` ratification (amendment §4.4 item 3) — OPEN.** The file is
   generated ("do not edit"); ratifying means changing `tolerances` in
   `tools/p3-fixtures/lib/video.clj`, regenerating every offline fixture through
   `tools/p3-fixtures/prepare.clj` and re-pinning `manifest.edn` `:sources`. No code reads
   `:tolerances` at runtime, so nothing executes its stale `:proposed true`.
3. **The composed workload's sRGB transfer — OPEN, and it contradicts the row just applied.** The
   applied V:525 row requires the exact piecewise IEC 61966-2-1 curve with a bounded-error
   polynomial hi branch, "never WGSL `pow`". The program condition (1) requires replayed unchanged
   uses WGSL `pow` in both directions (`p2_stage.clj:54-64` and `79-89`). The 1/255 deltas in §4
   are consistent with that rounding. Conforming C changes P2's program and its CPU golden and
   needs P2's Chrome leg re-closed; it is a separate change and was not made here.
4. **"Asymmetric orientation" reading — OPEN.** Off-centre frustum is this harness's reading (§6).
5. **Probe coverage limits.** The shadow probe uses an unfiltered `textureLoad` and a constant
   bias: no comparison sampler, no percentage-closer filtering, one light, one cascade. The
   near-plane probe does not approach the far plane. No probe uses MSAA.

## 10. Verification

| Step | Command | Result |
|---|---|---|
| Emit | `bb demo:p3-replay build/p3-replay` | exit 0; five batches, manifest `d61963eb978c4353…` |
| Metal lane | `python3 tools/p3-replay.py build/p3-replay native metal native/jolt-wgpu/target/release/libjolt_wgpu.dylib` | exit 0 |
| Chrome lane | `bb demo:p2-chrome --headless --replay build/p3-replay` | exit 0; build 87 files, 0 compiled, 0 warnings |
| Jolt lane | `python3 tools/p3-replay.py build/p3-replay jolt <dylib> --jolt "$JOLT_HOME/bin/jolt"` | exit 0; one Jolt process per workload |
| Vulkan lane | `python3 tools/p3-replay.py r2 native vulkan native/jolt-wgpu/target/release/libjolt_wgpu.so` on shiva, `PATH="$HOME/.cargo/bin:$PATH"`, same tool and batch digests copied over | exit 0; `journalctl -k -b 0` lines matching `NVRM\|Xid`: 37 before, 37 after |
| Comparator | `python3 tools/p3-replay.py build/p3-replay compare` | exit 0; 44 rows, 44 PASS |
| Comparator selftest | `python3 tools/p3-replay.py build/p3-replay selftest` | exit 0 on darkstar (Python 3.9.6) and on shiva (3.12.3) |
| Lint | `clj-kondo --config-dir <main>/.clj-kondo --lint` on the four touched Clojure files; `cljstyle check` on the same | 0 errors, 0 warnings; clean |
| Syntax | `python3 -m py_compile`, `ast.parse(feature_version=(3, 9))`, `node --check demo/p2_server.mjs` | clean |
| P2 regression | `bb demo:p2-headless`, `bb demo:p2-chrome --headless` | exit 0 each; fixture probes at max delta 0, 0, 0, 1, 2, 1 against their references |
| Emission stability | re-emit after the lint fixes, compare sha256 of manifest and batches | identical |

Selftest, darkstar, verbatim:

```text
PASS identical frames: max 0, mean 0.0000, p99 0, outliers 0.0000%, tile 0.0000; fails loose: -; strict: -; tight: -
PASS one 255/255 edge pixel: max 255, mean 0.0156, p99 0, outliers 0.0061%, tile 0.2490; fails loose: -; strict: max; tight: -
PASS one blank tile, a missing draw: max 200, mean 12.5000, p99 200, outliers 6.2500%, tile 200.0000; fails loose: outliers, tile, tile-outliers, mean, p95, p99; strict: max; tight: outliers, tile, tile-outliers, mean, p99
PASS frame shifted by one pixel: max 200, mean 6.2500, p99 200, outliers 3.1250%, tile 6.2500; fails loose: outliers, mean, p99; strict: max; tight: outliers, tile, tile-outliers, mean, p99
PASS uniform +3/255 drift: max 3, mean 3.0000, p99 3, outliers 100.0000%, tile 3.0000; fails loose: outliers, tile-outliers, mean; strict: max; tight: outliers, tile-outliers, mean, p99
selftest PASS
selftest exit 0
```

Not run in R2: the JVM, Node and Dart test lanes (no portable-core change; see §12), Rust
rustfmt and clippy (no Rust change), the `test:cljs` replay namespaces.

## 11. Environment

- The Clojure CLI 1.12.4.1602 takes `java` from `PATH` ahead of `JAVA_HOME`. The shell's default
  is OpenJDK 17 and the first Chrome attempt failed with
  `java.lang.UnsupportedClassVersionError: com/google/javascript/jscomp/CompilerOptions has been compiled by a more recent version of the Java Runtime (class file version 65.0), this version of the Java Runtime only recognizes class file versions up to 61.0`.
  Every run reported here used OpenJDK 21.0.2 first on `PATH`.
- The worktree's `mise.toml` is untrusted there; `bb`, `clojure`, `clj-kondo` and `cljstyle` were
  called by their installed paths. `mise trust` was not run.
- The batch ABI carries one pass per batch: `submit_batch` refused the probes' first form with
  `Native ABI status -5: a batch carries at most one pass`. The shadow step and the main step now
  share one pass command, as the workloads do.

## 12. Peer-honesty appendix

What this evidence does not show:

- Nothing about D3D12, HDR, MSAA, comparison-sampler shadows, FLIP, or a rotated or pre-transformed
  surface.
- "Cross-hardware" is metal and chrome on one Apple GPU against vulkan on one NVIDIA GPU. The
  strict metal-chrome row is one machine, two API layers.
- The Jolt lane is the host seam over the same Rust library the ctypes lane drives. It proves the
  Jolt lowering of these five batches, not an independent executor.
- The CPU references are P2's and U3's; the fox reference has edge and tie pixels, which is why B
  carries both a tiered full-frame row and a strict row over 1411 masked samples.
- The depth probes' reference and program come from the same hand, in the round that reports them.
  The margins make the reference exact by construction; the design is unreviewed.
- The selftest covers three of the amendment's four falsifiers (edge pixel, blank tile, drift) and
  the drift is uniform, not gamma-curved. The fourth, the affine NV12 probe under mismatched chroma
  siting, needs the fixture decoder and is not implemented in this harness.
- A, B and `nv12-plane` are the turn-1 programs. Their numbers are the same measurements re-run,
  not new evidence.
- shiva's kernel log showed no new `NVRM` or `Xid` lines across the Vulkan run.

## 13. Evidence and digests

darkstar: `build/p3-replay/` in the worktree (git-ignored), copied to `/tmp/p3-u5/r2/final-run/`.
shiva: `~/ci/p3-u5-tIm6cr/r2/`. Logs: `/tmp/p3-u5/logs/r2-*.log` on darkstar, which does not
survive a reboot.

| Artifact | sha256 |
|---|---|
| `manifest.json` | `d61963eb978c4353e593cdaff0af8626fc0b9fabe32472413cf2c75fa49e07c3` |
| `metal.json` | `5c933f53ceaf38a93b440debab45c6454ac78b651cacaa35903d77e84dabccb3` |
| `chrome.json` | `1622cce579a646182d5dc0f7fa195bb0bcdf65d62a120e9418ffb5aba2b2b59e` |
| `vulkan.json` | `0255133f581a7627aa3af383e5aac2afba0b887430fe5164131bf690b1c119d6` |
| `jolt.json` | `0c578002fc7971aad98185e47b05144a2881002d5c09b0535f44de933ca63cf0` |
| `verdict.json` | `9be4417bba78f9429b69e0e4245779cfe41143c73dbe69b52e84e3e92bd3d643` |

| Source or binary | sha256 |
|---|---|
| `tools/p3-replay.py` | `533e9ec22088b6d2948dcbbc4b8f5d79db956d7a488d3035de1a4a3a77230d54` |
| `demo/p2_server.mjs` | `c984ce4e4e715de17f8170b5864ed1121dbc3448c3e8ba05e069ed3e4994b0ed` |
| `src/dev/dao/postgraphics/p3_replay.clj` | `5ca3593d3597d02d9abb90f09d3a835db0a2efb7ebc4a2e3f0ef1ef083e1ec9a` |
| `src/dev/dao/postgraphics/p3_depth_probes.clj` | `d1f62f1cb9b2dc3cae9f5aa3054d80f67c58925326d2c0306e59578f545cbde6` |
| `src/dev/dao/postgraphics/p2_headless.clj` | `0f8113de628171d0cfa281a9a23b951b7c97931637d78336d224532b6e898f1f` |
| `native/jolt-wgpu/target/release/libjolt_wgpu.dylib` | `979ff252d282d520e84a6594f2fe1eea651bb48e51ec7fe98fbf48e6903920f4` |

| `libjolt_wgpu.so` on shiva | `5f34877630446254899b653d04f63d6ba7f893f1151bf0cae517da921f7fbd1c` |

Recipe, darkstar, from the worktree root with OpenJDK 21 first on `PATH`:

```sh
bb demo:p3-replay build/p3-replay
python3 tools/p3-replay.py build/p3-replay native metal native/jolt-wgpu/target/release/libjolt_wgpu.dylib
bb demo:p2-chrome --headless --replay build/p3-replay
python3 tools/p3-replay.py build/p3-replay jolt native/jolt-wgpu/target/release/libjolt_wgpu.dylib --jolt "$JOLT_HOME/bin/jolt"
python3 tools/p3-replay.py build/p3-replay selftest
```

shiva, with the manifest, the five batches and `tools/p3-replay.py` copied into `r2/`:

```sh
export PATH="$HOME/.cargo/bin:$PATH"
python3 tools/p3-replay.py r2 native vulkan native/jolt-wgpu/target/release/libjolt_wgpu.so
python3 tools/p3-replay.py r2 selftest
```

Copy `r2/vulkan.json` back beside the other captures, then `compare`.
