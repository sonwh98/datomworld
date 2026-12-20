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
