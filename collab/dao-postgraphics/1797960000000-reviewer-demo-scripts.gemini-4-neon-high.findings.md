Completed-GMT: 2026-12-24 05:13:44 GMT
Completed-Local: 2026-12-24 12:13:44 +0700
Coding-Agent: agy
Model: gemini-4-neon-high
Session-ID: 461570ec-c820-4f92-8d58-3a9a62d2bfc8
Reviewed-Commits:
  - Linux lineage: 0dca171be51a228d82b781ada8d47c51a727e277 (merge of 10b479a5a5c3bdfb5eaefbe02dafa1d1b514b57c + 715ed40104471bf25e08dbb0b6239aa5e4b1db3d; evidence log added in 9982ccd0ee5946ec86a4a6eb2f0c384a639de04e)
  - Windows lineage: 37724aae90bf400bd656b99379de1defd19483f1 (merge of 057795269db5b7bbfbe458b7f5eebf80e14d8f4d; stdout log added in 9982ccd0ee5946ec86a4a6eb2f0c384a639de04e)
  - Verified against origin/master tip: caf383dffe57baf13420a07e4846ebb4febd2c90
Reviewed-Files:
  - tools/earth-moon-linux/run.sh (89 lines)
  - tools/earth-moon-linux/render.clj (333 lines)
  - bb.edn:78-82 (demo:earth-moon-linux task)
  - collab/dao-postgraphics/1797738000000-linux-demo-evidence/linux-tick0.png (131,733 bytes)
  - collab/dao-postgraphics/1797738000000-linux-demo-evidence/run-evidence.log (12 lines)
  - collab/dao-postgraphics/1797738000000-engineer-linux-earth-moon-demo.prompt.md + .qwen.stdout.log
  - tools/earth-moon-windows/run.ps1 (13 lines)
  - tools/earth-moon-windows/render.clj (119 lines)
  - collab/dao-postgraphics/1797738100000-engineer-windows-earth-moon-demo.gpt-6.2-sol.findings.md (48 lines)
  - collab/dao-postgraphics/1797738100000-engineer-windows-earth-moon-demo.prompt.md + .codex.stdout.log

# VERDICT: CHANGES-REQUIRED

Deferred review (retroactively ratified merges) of the Linux (`0dca171be`) and
Windows (`37724aae9`) Earth/Moon offscreen demo scripts and committed evidence
on `origin/master` (`caf383dff`), auditing:
1. **Script correctness** (env handling, failure modes, ABI signatures, hold-baseline discipline in the scripts' own gates).
2. **Evidence integrity** (SHA-256 digests, verbatim oracle lines, pixel/checksum cross-checks, committed artifacts).
3. **WARP-scoped / real-GPU honesty** (Windows: no hardware-GPU claims; Linux: Vulkan on real GPU + windowed-vs-offscreen disclosure).

**Per-lane breakdown:**
- **Windows (`37724aae9`):** 0 P0 / **0 P1** / 3 P2 / 1 P3 — scripts, JNA ABI bindings, evidence integrity, and WARP-scoped honesty all **PASS**; P2/P3 hardening items ledgered below.
- **Linux (`0dca171be`):** 0 P0 / **2 P1** / 3 P2 / 2 P3 — the core tick-0 PNG and readback numbers are independently verified to 17 significant digits, but **2 P1 forward-fixes** are required (poll error/device-loss gate + unknown-mode exit-0 in `render.clj`; truncated/filtered `run-evidence.log` + unsubstantiated shiva `--orbit` claim in the committed evidence record).

---

## Independent Read-Only Verification Executed

1. **Linux PNG cryptographic + pixel-level + oracle verification (`collab/dao-postgraphics/1797738000000-linux-demo-evidence/linux-tick0.png`):**
   - `shasum -a 256`: `ed27bad7bd55459bd450f002571c336a5bac7931223b30ec2eac8f2c3e432dc7` — **exact match** to `ed27bad7` cited in `715ed4010`, `0dca171be`, and tracker L196.
   - Python PNG decode: `800x600`, bitdepth `8`, colortype `6` (RGBA), `rgba_len = 1920000`, FNV-1a `chk(rgba) = 1658920712` — **exact match** to `run-evidence.log:12` (`EARTH_MOON_LINUX_READBACK bytes= 1920000  chk= 1658920712`).
   - JVM `datomworld.demo.earth-moon-mac/pixel-oracle` run directly on `linux-tick0.png` decoded RGBA:
     ```clojure
     {:lit [29.13140311804009 77.15367483296214 129.46547884187083],
      :shadow [0.5217391304347826 2.152173913043478 14.717391304347826],
      :hemisphere true, :texture-tint true, :pass? true}
     ```
     **Digit-for-digit exact match** to `run-evidence.log:11` across all 6 floats.
   - Visual inspection of `linux-tick0.png`: procedural Earth (blue ocean, green continents, lit side + specular highlight, dark right shadow limb), vertical banded tan ring, gray Moon to the right on deep-space background.
2. **Linux encode-identity cross-verification:**
   - Re-derived tick-0 commands on JVM via `scene/frame-from-seconds`, `lower/lower-frame`, `mac/arenas`, `mac/commands`:
     - `min_uniform_buffer_offset_alignment ∈ {32, 64}`, `min_storage_buffer_offset_alignment = 32` (NVIDIA Ada Lovelace / RTX 4070 SUPER hardware Vulkan limits): `len = 580`, `chk = 1230933231`, `slices = [{:uniform-offset 0, :light-offset 0} {:uniform-offset 192, :light-offset 160} {:uniform-offset 384, :light-offset 320}]` — **exact match** to `run-evidence.log:4,9`.
     - Contrast `256/256`: `len = 580`, `chk = 375539707`.
3. **Linux orbit-drag calculation verification:**
   - Re-ran `orbit-drag` from `tools/earth-moon-linux/render.clj:252-256` through `datomworld.demo.earth-moon-input` on JVM: `{:yaw -0.3926990816987242, :pitch 0.0}`, `expected-yaw: -0.39269908169872414`, `seconds = 0.0`, `animating? = true` — matches `test/datomworld/demo/earth_moon_input_test.cljc:153-171`.
4. **Static syntax / lint checks:**
   - `bash -n tools/earth-moon-linux/run.sh`: exit `0`.
   - `clj-kondo --cache false --lint tools/earth-moon-windows/render.clj`: `0 errors, 0 warnings`.
   - `clj-kondo --cache false --lint tools/earth-moon-linux/render.clj`: `2 warnings` (unused requires `dao.postgraphics.math` at L20 and `dao.postgraphics.packing` at L21); the 4 `Unresolved symbol` errors (`c-open`, `c-write`, `c-close`, `c-read`) are expected `jolt.ffi/defcfn` macro-defined symbols.
5. **Windows JNA & `BufferedImage` verification:**
   - Audited all 15 `jolt_wgpu_*` JNA invocations in `tools/earth-moon-windows/render.clj` 1:1 against `native/jolt-wgpu/src/legacy.rs` (Microsoft x64 ABI: `Long` for `i64`/`u64`/`usize`, `(int ...)` for `u32`, `byte[]`/`nil` for pointers) — all parameter types and widths match.
   - Live JVM verification of `BufferedImage.TYPE_4BYTE_ABGR` + `.setDataElements (.getRaster image) 0 0 w h rgba`: input RGBA `[20 80 140 255]` read back via `.getRGB` as ARGB `[255 20 80 140]` (RGBA `[20 80 140 255]`), confirming `render.clj:49`'s band-order comment is accurate.
6. **Windows verbatim log cross-check:**
   - Verified `collab/dao-postgraphics/1797738100000-engineer-windows-earth-moon-demo.gpt-6.2-sol.findings.md` against `1797738100000-engineer-windows-earth-moon-demo.codex.stdout.log`:
     - Adapter line (`headless adapter: Microsoft Basic Render Driver (Dx12)`): verbatim match (log L2190, L2199, L2201).
     - All 5 `EARTH_MOON_*` oracle/summary lines for ticks 0 and 120: verbatim match across two independent Kraken runs (log L2430-2434 and L2509-2513).
     - Both PNG SHA-256 digests (`71b53945...ae709c` tick0, `3d471fed...547e1` tick120): exact match across Kraken Run 1 (L2435-2436), post-SCP `shasum -a 256` on darkstar (L2487-2488), and Kraken Run 2 after `cljstyle fix` (L2514-2515).
     - Base-diff claim (`ae9cf34f..51249975` touched only 3 collab files + `mise.toml`): independently confirmed via `git diff --name-only`.

---

## Summary Matrix

| Axis | Linux (`0dca171be`) | Windows (`37724aae9`) |
|---|---|---|
| **Script correctness (env, failure modes, ABI)** | **CHANGES-REQUIRED** (P1-1: poll gate ignores `:wgpu/error`/`:wgpu/device-lost`; unknown mode exits 0. P2-1: stale PNG glob. P3-1/2: env & FFI nits) | **PASS with P2/P3 hardening** (JNA ABI + `BufferedImage` verified; P2-2: `CARGO_TARGET_DIR` & `-Srepro`; P2-3: layout/caps return check) |
| **Hold-baseline discipline in script gates** | Shared `scene`/`lower`/`mac`/`pixel-oracle` unmodified, byte-exact encode match + manifest checksum match enforced; weakened only by P1-1 poll-error omission | Shared `scene`/`lower`/`mac`/`pixel-oracle` unmodified; rejects `:wgpu/error` + `:wgpu/device-lost`, asserts presentation, exact readback size, tick-0 & tick-120 pixel oracles, and pixel-array motion |
| **Evidence integrity (sha256s, oracle lines)** | **CHANGES-REQUIRED** (P1-2: `linux-tick0.png` itself is cryptographically + numerically verified, but `run-evidence.log` is a truncated 12-line excerpt missing `ed27bad7` + header/summary lines, qwen findings file uncommitted, and shiva `--orbit` claim has 0 committed GPU evidence) | **PASS** (all oracle lines, adapter line, and both SHA-256s match `.codex.stdout.log` verbatim across 2 runs; P2-4 notes PNGs stayed in gitignored `build/` as disclosed) |
| **WARP-scoped / real-GPU & window honesty** | Windowed-vs-offscreen honesty is explicit (`dao.sdl3` verified macOS/Win32-only); P1-2 orbit scope overstated in `0dca171be` commit msg; P2-4 lacks direct shiva adapter-name capture in demo evidence | **EXEMPLARY** — explicitly scoped to offscreen D3D12/WARP (`Microsoft Basic Render Driver (Dx12)`), zero hardware-GPU / desktop-screenshot / interactive-orbit / performance claims, Win32 session-0 limitation honestly disclosed |

---

## Findings

### P0 — None

No fabricated evidence, no modified oracle thresholds, no broken JNA/FFI ABI
layout, and no dishonest hardware-GPU claim on Windows. Both offscreen demos
genuinely rendered on their respective hosts.

---

### P1 — Blocking (Forward-Fix Required)

#### P1-1: Linux `render.clj` poll gate fails to reject `:wgpu/error` and `:wgpu/device-lost`, and unknown/missing CLI mode silently exits `0`

- **Location:** `tools/earth-moon-linux/render.clj:214-224`, `:234`, `:288`, `:328-333`
- **Cross-references:**
  - `tools/earth-moon-windows/render.clj:89-91` (`(not-any? #(#{:wgpu/error :wgpu/device-lost} (:event %)) facts)`)
  - `demo/earth_moon_mac.jolt:138-140` (`(when (some #(contains? #{:wgpu/error :wgpu/device-lost} (:event %)) events) (throw ...))`)
- **Problem:**
  1. In `submit-readback!` (`tools/earth-moon-linux/render.clj:214-224`):
     ```clojure
     (defn submit-readback!
       [ctx frame]
       (gpu/submit! ctx (:commands frame))
       (let [facts (gpu/poll! ctx true)
             _ (println "EARTH_MOON_LINUX_SUBMIT facts=" (pr-str facts))
             presented (some (fn [f] (and (= :wgpu/frame-presented (:event f)) (= 1 (:req/id f)))) facts)
             pixels (gpu/readback! ctx 0 width height)
             oracle (mac/pixel-oracle (:lowered frame) pixels width height)]
         (b/check! presented "missing frame-presented fact")
         {:pixels pixels :oracle oracle}))
     ```
     Neither `submit-readback!` nor the post-attach polls in `render!:234` and
     `orbit!:288` reject `:wgpu/error` or `:wgpu/device-lost` events. If an
     async uncaptured Vulkan validation error or device-loss event is queued
     alongside `:wgpu/frame-presented`, the Linux runner silently passes.
     (Note: in the recorded shiva `run-evidence.log`, both `ATTACH` and `SUBMIT`
     poll vectors contained no error/lost events, so the historical tick-0 pass
     is not invalidated — this is a script-gate defect on future runs.)
  2. `submit-readback!` invokes `gpu/readback!` and `mac/pixel-oracle` before
     `(b/check! presented ...)`, so a presentation failure can be obscured by a
     downstream readback or oracle exception.
  3. At `tools/earth-moon-linux/render.clj:328-333`, the default `case` branch
     prints usage to stdout and **exits `0`** instead of failing non-zero on a
     missing or unknown mode argument.
- **Required forward-fix:**
  - Add a shared poll-check helper used on attach (`render!`, `orbit!`) and
    submit (`submit-readback!`) that throws when any fact has
    `(:event f) ∈ #{:wgpu/error :wgpu/device-lost}`.
  - Check `presented` and absence of GPU errors **before** calling
    `gpu/readback!` and `mac/pixel-oracle`.
  - Throw an `ex-info` (non-zero exit) in the default branch of `(case mode ...)`.

---

#### P1-2: Linux committed evidence record is incomplete/truncated (`run-evidence.log`) and overstates shiva `--orbit` GPU coverage (`0dca171be`)

- **Location:**
  - `collab/dao-postgraphics/1797738000000-linux-demo-evidence/run-evidence.log` (12 lines, added in `9982ccd0e`, omitted from `715ed4010` / `0dca171be`)
  - Commit `715ed4010` (`docs(demo): linux earth-moon evidence — tick-0 PNG (sha256 ed27bad7) + run log from shiva Vulkan RTX 4070 SUPER`, which committed only `linux-tick0.png`)
  - Merge `0dca171be` (`... RTX 4070 SUPER; encode identity canonical; readback PASS; PNG ed27bad7; orbit probe yaw -pi/8 ...`)
  - Tracker `collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md:196`
  - Missing deliverable: `collab/dao-postgraphics/1797738000000-engineer-linux-earth-moon-demo.qwen.findings.md` (referenced by `.qwen.stdout.log:23`, absent from `origin/master`)
- **Problem:**
  1. **Truncated/filtered run log:** `run-evidence.log` is not a verbatim
     `run.sh` transcript. It begins with `RUN-RC=0` *before* `PHASE encode tick=0`
     and omits all of `run.sh`'s own contract lines:
     - `DISPLAY=... WAYLAND_DISPLAY=...` (`run.sh:34`)
     - `SURFACE SURF_HEADLESS ...` (`run.sh:35`)
     - `LAYOUT PASS actual= 1` (`render.clj:326`)
     - `sha256sum` of `earth-moon-gpu-tick0.rgba` (`run.sh:49`)
     - `EARTH_MOON_LINUX frames=1 tick=0 textures=procedural readback=PASS surface=SURF_HEADLESS orbit=...` (`run.sh:59`)
     - `PNG ...` (`run.sh:85`) and `sha256sum "$stage/out"/*.png` (`run.sh:89`, where `ed27bad7...` would appear verbatim).
  2. **Unsubstantiated shiva `--orbit` claim:** Both `0dca171be` and tracker
     L196 cite `orbit probe yaw -pi/8` inside the shiva Vulkan PASS summary.
     However, `origin/master` contains **zero shiva `--orbit` execution
     evidence** — `run-evidence.log` has no `PHASE orbit`, no
     `EARTH_MOON_ORBIT_CAMERA`, no `EARTH_MOON_ORBIT_READBACK`, no
     `EARTH_MOON_ORBIT_PIXELS base=... orbit=... distinct=PASS`, and no
     `earth-moon-gpu-orbit-tick0.png`. The only committed orbit-probe output is
     `1797738000000-engineer-linux-earth-moon-demo.qwen.stdout.log:17`, which
     explicitly states it was a **local CPU-only probe** run before shiva.
- **Required forward-fix (choose one):**
  - **Preferred:** After applying P1-1 (and P2-1), re-run
    `bb demo:earth-moon-linux --tick 0 --frames 1 --orbit` on shiva, capture
    the complete verbatim stdout/stderr log (including `DISPLAY`/`SURFACE`,
    `LAYOUT PASS`, `EARTH_MOON_ORBIT_*`, `EARTH_MOON_LINUX`, and both PNG
    `sha256sum` lines) plus a shiva `headless_readback -- --nocapture` adapter
    line (P2-4), and commit the verbatim log + orbit PNG into
    `collab/dao-postgraphics/1797738000000-linux-demo-evidence/`.
  - **Minimal record-correction alternative:** Commit the verbatim full shiva
    tick-0 transcript (without filtering) and add a tracker/evidence erratum
    explicitly scoping the recorded orbit probe as local CPU-only (`--orbit` on
    shiva unverified).

---

### P2 — Non-Blocking (Hardening / Follow-Up Ledger)

#### P2-1: `tools/earth-moon-linux/run.sh:89` hashes stale PNGs via `*.png` glob

- **Location:** `tools/earth-moon-linux/run.sh:37, 89`
- **Problem:** `mkdir -p "$stage/out"` preserves prior outputs across runs, and
  line 89 runs `sha256sum "$stage/out"/*.png`. Any older tick or `--orbit` PNG
  left in `build/demo/earth-moon-linux/out/` is silently included in the new
  run's SHA-256 evidence block.
- **Fix:** Hash only the exact PNG paths produced by the current invocation
  (e.g., build an explicit Bash array of generated PNG paths or print SHA-256
  from the Python loop that iterates `names`).

#### P2-2: `tools/earth-moon-windows/run.ps1` ignores `$env:CARGO_TARGET_DIR`, omits `-Srepro`, and relies on PS 5.1-only quoting

- **Location:** `tools/earth-moon-windows/run.ps1:7, 9`
- **Problem:**
  1. Line 7 hardcodes `native/jolt-wgpu/target/debug/jolt_wgpu.dll`. When
     `$env:CARGO_TARGET_DIR` is set, `cargo build` writes the fresh DLL to
     `$env:CARGO_TARGET_DIR\debug\jolt_wgpu.dll`, so `Resolve-Path` either
     fails or **silently loads a stale DLL** from the default path.
  2. Line 9 runs `clojure -Sdeps ... -M` without `-Srepro`, permitting user
     `~/.clojure/deps.edn` aliases/deps to affect the demo run (contrast Linux's
     `-Srepro`).
  3. Line 9's `\"5.16.0\"` inside single quotes is PowerShell 5.1-specific and
     fails EDN parsing under PowerShell 7.3+ (`pwsh`). Line 1 honestly scopes
     `# Windows x64, PowerShell 5.1.`, so this is non-blocking, though avoiding
     native quote-escaping ambiguity (e.g. via a small `deps.edn` alias or
     `PSVersionTable` check) makes it resilient across PowerShell versions.
- **Fix:** Resolve `$targetDir = if ($env:CARGO_TARGET_DIR) { $env:CARGO_TARGET_DIR } else { 'native/jolt-wgpu/target' }`, join `$targetDir/debug/jolt_wgpu.dll`, and add `-Srepro` to the `clojure` invocation.

#### P2-3: `tools/earth-moon-windows/render.clj:55-56` omits `jolt_wgpu_layout_version()` assertion and discards `query_capabilities` return length

- **Location:** `tools/earth-moon-windows/render.clj:55-56`
- **Cross-reference:** `tools/earth-moon-linux/render.clj:326` (`gpu/assert-layout! 1`); `native/jolt-wgpu/src/legacy.rs:58-64` (`output(buf, cap, data)` returns `data.len()` without writing when `cap < data.len()`).
- **Problem:** `render.clj` never calls `jolt_wgpu_layout_version()` to verify
  layout 1, and discards the return value of `(call! "query_capabilities" ctx caps 37)`.
  If a `layout-2` DLL is ever passed, `query_capabilities` returns `72` (non-negative,
  so `call!` accepts it) while leaving `caps` all zeroes, causing a confusing
  `"Unknown version"` failure in `b/decode-capabilities` instead of an explicit
  layout-version refusal.
- **Fix:** Assert `(= 1 (.invokeInt (.getFunction dll "jolt_wgpu_layout_version") (object-array 0)))` at startup and check `(= 37 (call! "query_capabilities" ctx caps 37))`.

#### P2-4: Cross-platform evidence parity — Linux demo bundle lacks direct adapter-name capture; Windows PNGs are not committed

- **Location:**
  - `collab/dao-postgraphics/1797738000000-linux-demo-evidence/` and `tools/earth-moon-linux/run.sh:2`
  - `collab/dao-postgraphics/1797738100000-engineer-windows-earth-moon-demo.gpt-6.2-sol.findings.md:41-45`
- **Problem:**
  1. **Linux adapter provenance:** `native/jolt-wgpu` does not export adapter
     name over the legacy ABI (`Context::new` prints `headless adapter:` only
     under `#[cfg(test)]`) and on Linux `lib.rs:46` / `context.rs:193` does not
     reject software Vulkan (`llvmpipe`/Lavapipe). While shiva's RTX 4070 SUPER
     is strongly corroborated indirectly (chain13 `p3_plane_media` non-CPU
     assert, NVIDIA alignment `ua ∈ {32,64} / sa=32` matching `chk=1230933231`,
     and `lit` delta vs WARP), the Linux demo evidence bundle itself contains no
     direct adapter-name line (unlike Windows's explicit `headless_readback`
     capture). Also `run.sh:2` unconditionally states *"on a real Vulkan GPU"*
     without checking adapter type.
  2. **Windows PNG archival:** `tick0.png` and `tick120.png` were kept in
     gitignored `build/earth-moon-windows/` (explicitly disclosed in the
     findings). Their hashes and oracle lines match `.codex.stdout.log` verbatim
     across two runs, but an independent reviewer of `origin/master` cannot
     re-hash, visually inspect, or re-run `mac/pixel-oracle` on the Windows PNGs
     from git alone.
- **Fix:** When refreshing Linux evidence for P1-2, record a shiva
  `headless_readback -- --nocapture` adapter line alongside the demo log. For
  Windows, optionally archive `tick0.png` and `tick120.png` under a
  `collab/dao-postgraphics/1797738100000-windows-demo-evidence/` directory on
  the next kraken touch.

#### P2-5: U7 retirement dependency on legacy built-in `mesh.wgsl` and `legacy-abi`

- **Location:** `tools/earth-moon-linux/render.clj:211`, `tools/earth-moon-windows/render.clj:78`, `tools/earth-moon-windows/run.ps1:5`
- **Problem:** Both runners pass empty WGSL to layout-1 `create_pipeline` with
  built-in mesh kinds (`2`/`3`), relying on `native/jolt-wgpu/src/mesh.wgsl` and
  `--features legacy-abi,test-readback`. Already inventoried for U7 in
  `collab/dao-postgraphics/1797951000000-engineer-u7-execution.gpt-6.2-sol.findings.md:97-99`;
  ledgered here so U7 cutover migrates or retires both runners cleanly alongside
  `tools/earth-moon-android/render.clj`.

---

### P3 — Minor / Cleanliness

- **P3-1 (`tools/earth-moon-linux/run.sh:10, 24-26, 38-39`):**
  - Sourcing `build/tools/jolt-env.sh` unconditionally overwrites a caller-set
    `JOLT_HOME` because `jolt-env.sh` executes `export JOLT_HOME=...` (matches
    other `bb.edn` tasks, but `if [[ -z "${JOLT_HOME:-}" && -f build/tools/jolt-env.sh ]]`
    is cleaner).
  - `cd "$(dirname "$0")/../.."` runs before checking `$JOLT_WGPU_LIBRARY`, so a
    relative caller override breaks if invoked outside repo root.
  - `: "${JOLT_HOME:?...}"` exits `1` without the `EARTH_MOON_LINUX ERROR:`
    prefix instead of calling `fail 3`.
  - No `--textures procedural|real` flag to force deterministic procedural mode
    when `build/assets/{earth_1024,moon_512}.rgba` are present.
- **P3-2 (`tools/earth-moon-linux/render.clj:20-21, 66-75, 104-110, 127-139, 229, 260-280`):**
  - Two unused requires flagged by `clj-kondo`: `dao.postgraphics.math` (L20)
    and `dao.postgraphics.packing` (L21).
  - `texture` (L104-110) allocates the 2 MiB `ffi/alloc` buffer `p` before
    `(b/check! (>= fd 0))`, leaking `p` if the file open fails.
  - `c-read`/`c-write` perform single-shot POSIX syscalls without looping on
    short transfers or `EINTR`.
  - `frame-model` calls `(texture k 128 64)` again after `lowered-frame` already
    built `(texture-cache)`, doubling procedural generation / disk reads.
  - `render!:229` uses `read-string` instead of `clojure.edn/read-string`.
  - `orbit-camera!:274-276` checks `seconds = 0.0` and `animating? = true` but
    omits `(false? (get-in st [:playback :scrubbing?]))` from the test fixture.
- **P3-3 (`tools/earth-moon-windows/render.clj:14, 28, 78-81, 96-99` & `run.ps1:11`):**
  - `pipelines` (`render.clj:78-81`) creates 3 identical GPU pipelines (one per
    draw, all keyed `[true true true]`) and overwrites 2 map entries.
  - `Native/toString msg` (`render.clj:28`) uses the JVM default charset rather
    than explicit `"UTF-8"`.
  - On oracle failure (`render.clj:97-98`), `hemisphere` and `texture-tint`
    booleans are not printed before throwing.
  - `NativeLibrary/getInstance (first *command-line-args*)` (`render.clj:14`)
    does not explicitly guard a missing CLI argument.
  - `Get-FileHash` (`run.ps1:11`) relies on PowerShell's implicit default
    `SHA256` algorithm rather than specifying `-Algorithm SHA256`.
