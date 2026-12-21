Completed-GMT: 2026-12-21 08:26:14 GMT
Completed-Local: 2026-12-21 15:26:14 +07
Coding-Agent: engineer-bootstrap
Model: GLM-5.4
Session-ID: sess_subagent_agent_430a3d7a-8461-4e48-890b-da99ea8301d3

# Findings: bootstrap gap, jolt aarch64-android for the earth-moon Android demo (P1 runtime evidence)

## 0. Verdict

1. **The briefed command on master does not pass.** `mise exec -- bb demo:earth-moon-android --tick 0 --frames 3` in
   `/Users/sto/workspace/datomworld` failed twice (run 1 rc=5, run 2 rc=5). The W5-E-era jolt binary is staged and good;
   master itself is the blocker (section 5): every jolt that exists rejects
   `src/jolt/dao/postgraphics/wgpu.jolt:317`, a regression since 2026-12-10 (`403b45d72`). The coordinator has taken that
   fix as its own dispatch. I edited no tracked file.
2. **The W5-E-era reproduction (coordinator-approved option B) passes and is bit-exact against the Nov-30 record**
   (section 4): 3 frames, `hemisphere= PASS texture-tint= PASS`, `readback=PASS device-pull=ok`. It validates every
   staged artifact. It is evidence about the W5-E-era tree (`afba5e6d1`), not about master.
3. The gap was four gaps, not one (section 2): the emulator was fresh, the readback cdylib was gone, the demo script's
   sync loop could not provision a fresh device (since fixed on master as `389d1dcb3`), and master does not compile.

## 1. Release download (the briefed recipe)

| Item | Value |
|---|---|
| Release | `jolt-lang/jolt` v0.8.32, published 2026-11-30T01:00:25Z (the W5-E era) |
| Tarball URL | https://github.com/jolt-lang/jolt/releases/download/v0.8.32/jolt-v0.8.32-aarch64-android.tar.gz |
| Sidecar | https://github.com/jolt-lang/jolt/releases/download/v0.8.32/jolt-v0.8.32-aarch64-android.tar.gz.sha256 |
| Tarball sha256 | `f7511a52dee006bc88a1bcabc13bc041a7964e39d6ff557c7f826c3ef1874d98` (computed == sidecar == GitHub API digest); 33,797,931 bytes |
| Binary sha256 | `b80f434444a5fc68e8ec328668d65b03ffbd449e97bc035e9339f93fd7d96f94`; 49,508,560 bytes |
| Staged at | `/tmp/w5e-e1/jolt-v0.8.32-aarch64-android/jolt`, mode 755 (NOTICE, LICENSE, README, licenses/ beside it) |
| Binary | ELF64 aarch64 PIE, interpreter `/system/bin/linker64`; NEEDED `libncursesw.so.6 libdl.so libm.so libc.so libuuid.so libiconv.so` |
| Fork | `sonwh98/jolt` has no v0.8.32 release (API 404); upstream is the published source |

Tarball listing was checked before extracting: one top-level directory, 21 regular files, 2 directories, no symlinks,
no absolute or `..` paths. Extracted and verified in a fresh directory, then copied to the staged path.

Newer Android assets exist and were tried as alternatives (section 5): v0.8.33, v0.8.34, v0.8.35 (stable), vnightly.

## 2. Local build feasibility (coordinator's revised step order) and the wider gap

`~/workspace/jolt` is `jolt-lang/jolt` (fork `sonwh98/jolt` as origin), HEAD `83d323cb7` = `v0.8.34-392`, clean, tags
v0.8.25..v0.8.34 present. Its only Android route is `ci/termux-build.sh` inside `termux/termux-docker:aarch64` on an
arm64 Linux runner, with Chez provisioned from source; the Makefile decides bionic by asking `cc -dumpmachine`. darkstar
has no docker/podman/colima/orbstack/lima, so that route is infeasible here and no jolt build was attempted. The release
asset was available, so the release route was used.

State found on the host and device at the start (it changed the shape of the task):

- `emulator-5554` (`myandroid`) was already running, so the script reused it rather than auto-starting one.
- `/data/local/tmp` on the emulator was empty (directory dated 2026-12-02): no `w5e-jolt`, `w5e-lib`, `w5e-cdylib`,
  `w5e-e3`. Nothing W5-E survives there.
- `/tmp/w5e-e1` and `/tmp/w5e-demo-target` did not exist on the host.

So all three artifact sets `run.sh` needs had to come from the host:

| Artifact | `run.sh` default | What I did |
|---|---|---|
| jolt binary | `/tmp/w5e-e1/jolt-v0.8.32-aarch64-android/jolt` | release download (section 1) |
| 4 runtime libs | `/tmp/w5e-e1/lib` | downloaded from the official Termux repo (section 3) |
| readback cdylib | `/tmp/w5e-demo-target/aarch64-linux-android/release/libjolt_wgpu.so` | rebuilt into `/tmp` (section 3) |

The demo cannot run on the 18-symbol production cdylib: `docs/demo/mac-terminal.md` says so and I confirmed it. Both
Android images on this host (`e329a953…` main checkout, `abc7f6f1…` pt-android worktree) are 18-symbol production
images; W5-E's readback image (`83f20d9a…`) lived in the wiped `/tmp`.

## 3. Other artifacts staged

### 3.1 Termux runtime libraries (coordinator-approved)

Source: `https://packages.termux.dev/apt/termux-main`. Index
`dists/stable/main/binary-aarch64/Packages.gz` sha256
`df18abca2190303467de31946a8b8b4722f37afc1bcf8b5f06c596e8bab79aec`, equal to the repo `Release` row (confirmed by
`openssl` and `hashlib`). Each `.deb` matched its SHA256 from that index.

| Package | .deb sha256 | Staged file | File sha256 |
|---|---|---|---|
| libandroid-posix-semaphore 0.1-4 | `0efa8677a0166315ba4e685863712eba0ca0a1732827492f38226e2723730c7a` | `libandroid-posix-semaphore.so` | `bee8c749ff4a87c06c4f6316a380f179f607de7d904418a20d879eea74be345e` |
| libuuid 2.42.4 | `ecbaab0afd7f4c2c84d687c8e4ba46794d71001866efc261a7015f663eec4e85` | `libuuid.so` | `f6a537868ff4553b66e0814532e8b3774c2db4c7c66b225bb03a780059216e70` |
| libiconv 1.19.1 | `a1c6323eff4f660e16ae6f5832356444b3269c19a4f61146355a49e7c4be5ed1` | `libiconv.so` | `540df15e445f9117ce757dedf54fefd93c4db34ecf2caf06ef1cb397ac6fc940` |
| ncurses 6.6.20260307+really6.5.20250830 | `f44bbfdc3d42ec0217bffa978309390e59cea5a48a9a83226d4a496c42ad0b99` | `libncursesw.so.6.5` | `795f855f5a988d9e89116847b2c9aa03720cedbc02026259ca735be25398c4c5` |

All four in `/tmp/w5e-e1/lib`, mode 755, regular files, ELF64 aarch64 shared objects. Dependency closure: each needs only
`libc.so`, plus `libandroid-posix-semaphore.so` for `libuuid.so`. Not verified: the repo's OpenPGP signature. `InRelease`
is signed by RSA key `CC72CF8BA7DBFA0182877D045A897D96E57CF20C`, but the key URL I assumed (`dists/termux.gpg`) returns
404 and no `termux/termux-keyring` repo exists, so integrity rests on the SHA-256 chain Release -> Packages.gz -> .deb
over TLS.

On-device check of the binary and libs, pushed to the paths `run.sh` uses (device sha256 equal to host for all five files):

```
HOME=/data/local/tmp LD_LIBRARY_PATH=/data/local/tmp/w5e-lib /data/local/tmp/w5e-jolt --version   -> jolt v0.8.32   EXIT=0
... /data/local/tmp/w5e-jolt -e "(reduce + (range 10))"                                           -> 45               EXIT=0
... without LD_LIBRARY_PATH: CANNOT LINK EXECUTABLE ... library "libncursesw.so.6" not found        EXIT=1   (negative control)
```

### 3.2 Readback cdylib, rebuilt into `/tmp` (coordinator-approved; reported loudly)

`native/jolt-wgpu/probes/android/build.sh` (NDK 27 `aarch64-linux-android28-clang`, `--locked`), with
`CARGO_TARGET_DIR` under `/tmp`. The repo's `target/` and its production image are untouched: still `e329a953…`,
mtime 2026-11-30 20:18:53, 0 dirty files under `native/jolt-wgpu`.

| Image | Source | Features | Exports | sha256 | Size |
|---|---|---|---|---|---|
| master-built | master `c8acc3de2` (crate identical through `389d1dcb3`) | `legacy-abi,test-readback` | 23 | `6fb66edc7a55a7dbd681e50c7fe18119a1df3bb93664fb963ea2004b4d371e2d` | 8,224,120 |
| era-matched | `afba5e6d1` export | `test-readback` | 19 | `83f20d9a2957141665a3d2a497d0692d730ed9a38612d3c9f762d16bbdff9aaa` | 8,049,880 |

Paths: `/tmp/w5e-demo-target/aarch64-linux-android/release/libjolt_wgpu.so` (master-built) and
`/tmp/w5e-demo-target-w5e/aarch64-linux-android/release/libjolt_wgpu.so` (era-matched). Both: ELF64 aarch64, NEEDED
`libandroid.so libdl.so libm.so libc.so`, all frozen 18 symbols present (none missing).

- **Master-built is 23 symbols, not the 19 I predicted.** 18 frozen + `jolt_wgpu_test_readback` + 4 added after W5-E, all
  four by `403b45d72` (2026-12-10, verified with `git log -S` per symbol): `jolt_wgpu_device_epoch`,
  `jolt_wgpu_extension_bits` (`cfg_attr(legacy-abi)`), `jolt_wgpu_enable_extensions`,
  `jolt_wgpu_write_texture_region` (`abi!` macro). Superset only.
- **Era-matched hashes to `83f20d9a…`, the prefix the W5-E findings recorded for its readback image.** It is that
  binary, rebuilt bit-for-bit (same lockfile, wgpu 29.0.0, `rustc 1.100.1 (20ddd0171 2026-11-25)`, NDK 27).

Three things the build taught, for anyone repeating it:

1. `mise exec --` does not work for this build. `mise.toml` pins `rust = "1.100.1"` and that rustup toolchain has no
   `rust-std-aarch64-linux-android` (`E0463`, rc=101). The rustup `stable` toolchain is the same compiler build and has
   it. I built outside `mise exec`; no toolchain was modified.
2. `--features test-readback` alone, the flag W5-E used, now produces the wrong image: 8 symbols, the new batch ABI, no
   readback. The legacy 18-symbol ABI moved behind `legacy-abi` (the feature gate was introduced by `b2431b01b`,
   2026-12-20); the repo's demo feature set is `legacy-abi,test-readback` (`tools/jolt-wgpu-build.sh`).
3. A background task that wraps a build must propagate the real exit code. My first wrapper did not, and its
   "exit 0" hid `BUILD_RC=101`.

## 4. Demo runs

All on `emulator-5554`. Logs are filed with the evidence (section 7).

| Run | Tree / script | jolt | cdylib | Textures | rc | Outcome |
|---|---|---|---|---|---|---|
| 1 | master `c8acc3de2`, briefed command | v0.8.32 | (not reached) | - | 5 | `Could not locate dao/host/bytes.jolt`; 1 of 409 sources pushed |
| 2 | master `389d1dcb3`, briefed command | v0.8.32 | master-built | - | 5 | `analyze/invalid-recur` at `wgpu.jolt:317` |
| 3 | `afba5e6d1` export, its own script | v0.8.32 | master-built (23) | procedural | 5 | encode, submit, present OK; pixel oracle FAIL |
| 4 | `afba5e6d1` export, `ANDROID_WGPU_LIBRARY`=era image | v0.8.32 | era-matched (19) | procedural | **0** | **PASS**, bit-exact vs W5-E findings |
| 5 | same as 4, real textures | v0.8.32 | era-matched (19) | real | **0** | **PASS**, byte-identical to the Nov-30 evidence file |

Run 2 ran on the coordinator's fixed script: the sync phase ran through with no PUSH lines and the sources were found.
Its failure:

```
PHASE encode tick=0
error[analyze/invalid-recur]:  recur arg for primitive local: w? is not matching primitive, had: java.lang.Boolean, needed: boolean
  --> ./src/jolt/dao/postgraphics/wgpu.jolt:317:13
EARTH_MOON_ANDROID ERROR: encode failure at tick=0
```

Run 4 (era pairing), key lines:

```
EARTH_MOON_ANDROID frames=3 tick=0 textures=procedural readback=PASS device-pull=ok
tick 0: commands-chk= 375539707  lit= [18.042316258351892 70.64810690423162 125.4543429844098]  shadow= [0.5217391304347826 2.217391304347826 14.73913043478261]  hemisphere= PASS  texture-tint= PASS  readback chk= 2932152473
tick 1: lit= [18.279017857142858 70.63616071428571 125.64285714285714]  shadow= [0.26666666666666666 1.9777777777777779 14.977777777777778]  PASS PASS  chk= 1001475408
tick 2: lit= [18.40222222222222 70.44222222222223 125.31555555555556]  shadow= [0.08 1.66 17.46]  PASS PASS  chk= 7134174
```

Run 5 (real textures): `frames=3 tick=0 textures=real readback=PASS device-pull=ok`; tick 0
`lit= [17.648106904231625 27.97327394209354 49.363028953229396]`, `chk= 3484880798`.

**Bit-exact matches against the historical record (four independent ones):**

| Record | Recorded value | Run 4 / 5 value |
|---|---|---|
| W5-E E2/E3 findings, pulled tick-0 frame | `2d57d84abee8abac…` | run 4 tick 0: `2d57d84abee8abac4b10e2e387497d2b47fe87aad175e958a2b2a726621cbe5e` |
| W5-E E2/E3 findings, readback | `chk= 2932152473`, `commands-chk= 375539707`, same lit/shadow means | identical |
| W5-E findings, readback cdylib | `83f20d9a…` | era-matched build: `83f20d9a2957…` |
| Nov-30 15:49 evidence file in `build/demo/earth-moon-android/` | `2f5e77000e43…` | run 5 tick 0: same hash; `cmp` byte-identical |

Run 3 is a finding in its own right: the W5-E-era encoder queries the cdylib's capabilities, and with the master-built
cdylib it negotiated a different set (`commands-chk= 1230933231`) and produced `lit=[0.37 2.14 15.04]`,
`shadow=[46.85 64.48 89.20]`, `hemisphere= FAIL`, `texture-tint= PASS`. So W5-E-era sources and the current-master cdylib
are not render-compatible through the legacy ABI. I did not isolate which crate change causes it (between the eras:
`legacy.rs` +629, `context.rs` +473, `mesh.wgsl` edited, wgpu 29.0.0 -> 29.0.4).

## 5. Master blocker: `dao.postgraphics.wgpu` has not loaded under jolt since 2026-12-10

**Minimal trigger** (repo-materialized host jolt `dev-g25c3a8b7`, `-Srepro -e`):

| Snippet | rc |
|---|---|
| `(loop [w? (boolean true)] (if w? (recur false) :done))` | 1 `analyze/invalid-recur` |
| `(loop [w? true] (if w? (recur false) :done))` | 0 |
| `(loop [w? (boolean true)] (if w? (recur (boolean false)) :done))` | 0 |
| `(loop [n 1 w? (boolean true)] (if w? (recur 2 false) [n w?]))` | 1 |
| `(loop [n 1 w? true] (if w? (recur 2 false) [n w?]))` | 0 |

A binding initialized with `(boolean …)` is inferred primitive `boolean`; the `false` literal in `recur` position is typed
boxed. Both clean shapes above are candidate one-line fixes; I did not apply either (tracked source, not my brief).

**Every jolt fails on master's file** (same error, same line, rc=1):

| jolt | Where run | Result |
|---|---|---|
| v0.8.32 aarch64-android | emulator (run 2) | fail |
| fork `25c3a8b7` (`dev-g25c3a8b7`, Nov 23) = `build/tools/jolt` here | host, `-Srepro -M:jolt` | fail |
| fork `45fe5194` (`v0.8.27-325`, Dec 2) = the repo pin, run from source on Chez | host, private `/tmp` export | fail |
| v0.8.33, v0.8.34, v0.8.35, vnightly (`v0.8.35-48`) aarch64-macos, sha256-verified | host | fail |

**Regression window** (full `src/{jolt,cljc,clj}` exports per commit, materialized host jolt, `(require 'dao.postgraphics.wgpu)`):

| Commit | Date | Result |
|---|---|---|
| `dc5570be4` | 2026-11-29 | OK |
| `afba5e6d1` | 2026-11-30 (W5-E) | OK |
| `403b45d72` | 2026-12-10 "v10 Phase 1" | FAIL (introduced `w? (boolean wait?)` and `(recur snapshot false)`) |
| `45c383bbc`, `f244bfb05` | 2026-12-10 | FAIL |
| `cde4c26b7` | 2026-12-15 | FAIL |
| `b2431b01b` | 2026-12-20 | FAIL |
| `389d1dcb3` | 2026-12-21 (HEAD) | FAIL |

Consequence beyond Android: there is no `.cljc` twin of this namespace and the `:jolt` alias puts `src/jolt` first, so
the host jolt demos that require `dao.postgraphics.wgpu` do this same `require` at load under the same launcher. I proved
the `require` fails under the pinned jolt; **I did not run the `bb demo:*` host tasks**, so "host jolt demo lane is red"
is an inference from that, not an observed demo failure.

## 6. Demo script defect (pre-existing; fixed on master by the coordinator during this session)

`tools/earth-moon-android/run.sh` line 71, unchanged since `afba5e6d1` (Nov 30):

```
while IFS= read -r source; do sync_file "$source" "$remote/$source"; done < <(find src/jolt src/cljc src/clj -type f)
```

`adb shell` inside `sync_file` drains the loop's own stdin (the file list), so the loop stops after about one entry and a
fresh device gets almost no sources. Controlled test, adb 36.0.2, same loop, no pushes:

| Loop shape | Iterations survived (of 409) |
|---|---|
| A: as written | 1 |
| B: `adb shell -n` | 409 |
| C: no adb call (control) | 409 |
| D: `adb shell </dev/null` | 409 |

Run 1 pushed exactly one source file (`src/jolt/yang/antlr/cst.jolt`) and left the device with 5 files and no
`src/jolt/dao/host`. Which lines get drained is timing-dependent (an instrumented replica saw the first entry; run 1
touched the third), and I am not claiming to explain that detail. The fresh-device path had never worked; the Nov-30
pass was produced with the source tree pushed by hand first. The coordinator landed the fd-3 fix as `389d1dcb3` (one
line), which is HEAD of this checkout now; it moved HEAD under me from `c8acc3de2`. I did not edit the script.

**Disclosure required for runs 3, 4 and 5: they depended on manual provisioning.** I pushed the source roots to the
device myself and verified digests (master: 409 of 409 equal; W5-E-era: 340 of 340 equal) before running a script whose
sync loop cannot do that. Run 2 additionally used the fixed loop on an already-provisioned device, so it does not prove
the fixed loop can provision a fresh device either; that is untested.

## 7. Evidence files

Under `build/demo/earth-moon-android/` (all gitignored; `/Users/sto/workspace/datomworld`):

```
earth-moon-gpu-tick0.rgba                              untouched Nov-30 15:49 file, sha256 2f5e77000e43… (the brief's "PNGs" are not produced by run.sh)
earth-moon-gpu-tick0.PRIOR-20261130-1549.rgba          my preserved copy of the same file (hash-identical), taken before any run could overwrite it
w5e-era-afba5e6d1_jolt-v0.8.32_repro-20261221/
  real-textures/        earth-moon-gpu-tick{0,1,2}.rgba  + earth-moon-gpu-tick{0,1,2}.derived.png     (run 5)
  procedural-textures/  earth-moon-gpu-tick{0,1,2}.rgba  + earth-moon-gpu-tick{0,1,2}.derived.png     (run 4)
  logs/                 demo-run-1..5 logs, 3 cargo build logs for the master-built image, 1 for the era-matched image
  SHA256SUMS
```

| File (run) | sha256 |
|---|---|
| real tick 0 (5) | `2f5e77000e4302a94324e5f6febac64632bad95d2a268a0f732dfff6cea0751e` |
| real tick 1 (5) | `cfaa576709fcbc39bcbf7dde15ece9caab2b96bfcfd4837045cd9f78a8802462` |
| real tick 2 (5) | `65a5042b851828ea193fcb9557bddab349139d9d98b9b4c8f381b2da491468a0` |
| procedural tick 0 (4) | `2d57d84abee8abac4b10e2e387497d2b47fe87aad175e958a2b2a726621cbe5e` |
| procedural tick 1 (4) | `33da63234f0b103ad12c8dacfeefcb5c28e6771bd47595f2adb1857a110e952e` |
| procedural tick 2 (4) | `7bb7cbda1322b5dfe6a2172c8b73b709ad4ecff143513cb58c1cb2353f8d5671` |

Each `.rgba` is a raw 800x600x4 readback (1,920,000 bytes) pulled from the emulator. The `.derived.png` files are host
conversions of the `.rgba` beside them (stdlib-only encoder at `/tmp/w5e-e1/tools/rgba2png.py`), not produced by the
demo. One correction to a filed log, which I have left as written: the `NOTE run 3` line in `demo-run-3-w5e-era.log`
says the cdylib was "rebuilt from master 389d1dcb3"; it was built from `c8acc3de2`, whose crate is identical. I viewed
tick 0 and tick 2 of both sets (real tick 0 through its byte-identical Nov-30 copy): Earth lit from the
left, the ring crossing it, the Moon at right; real textures show photographic continents, procedural ones the blue/green
bands. Adjacent ticks differ by about 42,650 pixels with a mean channel delta of 3.5 (procedural) and about 28,300 pixels
with a mean delta of 4.9 (real), consistent with a slowly animating scene.

**No frames from master exist.** Nothing under this heading is evidence about the current master tree.

## 8. Emulator and GPU context

| Item | Value |
|---|---|
| Serial | `emulator-5554` (already running, pid 85795, `-avd myandroid -gpu host`; left running) |
| Device | `sdk_gphone64_arm64`, `arm64-v8a`, API 36 / Android 16, `google/sdk_gphone64_arm64/emu64a:16/BE2A.250530.026.D1/13818094:user/release-keys` |
| HALs | `ro.hardware=ranchu`, `ro.hardware.vulkan=ranchu`, `ro.hardware.egl=emulation`, `ro.hardware.gralloc=ranchu`, gltransport `pipe` |
| Vulkan | `/vendor/lib64/hw/vulkan.ranchu.so`; feature `android.hardware.vulkan.version=4206592`, `vulkan.level=1`, `vulkan.compute` |
| GLES | `Google (Apple), Android Emulator OpenGL ES Translator (Apple M1 Pro), OpenGL ES 3.0 (4.1 Metal - 90.5)`; `ro.opengles.version=196608` |
| Page size | 4096 (`ro.boot.hardware.cpu.pagesize`) |
| adb | 36.0.2 (`~/Library/Android/sdk/platform-tools/adb`, the one `run.sh` selects) |

The demo is offscreen; the adapter name is not printed by `render.clj`. W5-A's probe identified the Vulkan adapter as
Apple M1 Pro via MoltenVK 1.4.0; I did not re-run that probe, so the adapter for these frames is inferred from the GLES
string and the HAL.

## 9. State left behind, and what I did not do

- **No git writes by me**: no commit, stash, checkout, fetch or branch operation. Tracked changes are the two that
  pre-existed (` m r3-fix-wt`, ` M test/yang/call/depth_probe.edn`). `tools/earth-moon-android/run.sh` on disk is the
  coordinator's `389d1dcb3`. `public/chp/blog/beyond-ipfs-datom-world.blog` has a new mtime from today; not mine.
- **Host, `/tmp` (volatile):** `/tmp/w5e-e1/` (jolt, `lib/`, `logs/`, `tools/rgba2png.py`, the `afba5e6d1` export, the
  `45fe5194` export, per-commit exports), `/tmp/w5e-demo-target/` and `/tmp/w5e-demo-target-w5e/` (cargo target dirs),
  download and extraction dirs for the tarball, the four `.deb`s and the triage macOS binaries.
- **Emulator:** `/data/local/tmp/w5e-jolt` (v0.8.32, `b80f4344…`), `w5e-lib/` (4 libs + `libncursesw.so.6` symlink),
  `w5e-cdylib/libjolt_wgpu.so` (era-matched, `83f20d9a…`), `w5e-e3/` (W5-E-era sources, 340 files, plus outputs).
- **Not done:** no from-source jolt or Chez build; no tracked edit; the host `bb demo:*` jolt tasks were not run; the
  fixed sync loop was not tested on a wiped device; the Termux repo signature was not verified; the cause of the run 3
  oracle failure was not isolated beyond the capability-negotiation observation.
- Two items the coordinator relayed as mine are not: the `WGPU_VALIDATION`/`WGPU_DEBUG` note (zero occurrences in the
  crate, demo sources, `tools/` or `docs/demo`) and the depth-probe note. They stay with their own rounds.

## 10. Recommendations

1. **The invalid-recur fix is the gate for the master demo.** After it lands, the briefed command should pass unaided on
   master, since `389d1dcb3` fixes the sync loop. It also needs a readback cdylib at the default path built with
   `legacy-abi,test-readback`, outside `mise exec`.
2. **Stage the three artifact sets somewhere durable.** Everything lives in `/tmp` and was lost once already. All hashes
   are above; both cdylibs rebuild bit-for-bit.
3. Check the host jolt demo lane on master; by section 5 it should be failing at load, and that has not been observed
   directly.
4. `docs/demo/mac-terminal.md` and `tools/jolt-wgpu-build.sh`'s W5-E notes should record the `legacy-abi,test-readback`
   feature set and the `mise exec` Rust toolchain caveat.
