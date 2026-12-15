Completed-GMT: 2026-12-14 18:27:04 GMT
Completed-Local: 2026-12-15 01:27:04 Asia/Ho_Chi_Minh

**Both P1 findings, all four P2 findings, and the requested P3 cleanups are addressed.**

### Fixes

| Finding | Resolution |
|---|---|
| P1-1 | Updated both CLJD clipping assertions to require `w > ε` and approximate boundary equality. |
| P1-2 | Restored emulator exclusion before GPU initialization and added probe tests. |
| P2-1 | Software rendering paints 2D-only frames immediately, retains the previous image during 3D decoding, and acknowledges only the matching decoded frame. Added pixel and acknowledgement tests. |
| P2-2 | Restored `[]` as clear-to-default with immediate acknowledgement and regression coverage. |
| P2-3 | Mac demo fails on zero presentations unless `--allow-occluded` is supplied. Profiling requires `--profile`. Corrected the demo task documentation and triage report. |
| P2-4 | Completed focused cross-host verification, including JVM/Jolt assertion-count parity. |
| P3 | Restored placeholder support and frozen Impeller depth behavior, removed redundant GPU preflight, recorded overlays before submission, added shader initialization and far-triangle clipping tests, and enabled epoch checks on both layouts. |

### Verification

| Check | Outcome |
|---|---|
| CLJ math, raster, GUI compiler | **130 tests, 406 assertions passed** |
| CLJD Flutter, Flutter CLJD, math, raster | **115 tests passed** |
| `bb test:sub:cljs dao.postgraphics` | **429 tests, 54,555 assertions passed** |
| Jolt postgraphics suites | **347 tests, 53,837 assertions passed** across 13 namespaces, matching JVM counts exactly |
| Cargo `test-readback,test-panic` | **67 passed** |
| Cargo `layout-2,test-readback,test-panic` | **67 passed** |
| Jolt layout 1 | Epoch checks passed |
| Jolt layout 2 | Epoch and dispatcher checks passed |
| Mac `--frames 2 --allow-occluded` | Exit 0, `presented=0 skipped=2`, overlay and pixel checks passed |
| Mac `--frames 1` | Exit 1 as required under occlusion |
| `cljstyle fix` and `check` | Passed on all 13 modified Clojure and Jolt source/test files |
| Kondo | Zero errors, two pre-existing warnings, zero new warnings. Exit 2 |
| `git diff --check` | Passed |

### Changed files

- **Flutter:** `flutter.cljd`, `flutter/canvas.cljd`, `flutter/gpu.cljd`, `flutter_test.cljd`, `flutter_cljd_test.cljd`.
- **Portable geometry:** `math_test.cljc` and formatting in `raster.cljc`.
- **Mac and Jolt:** `demo/postgraphics_mac.jolt`, `bb.edn`, `wgpu_dispatch_check.jolt`, and formatting in `sdl3.jolt`.
- **Report:** [Updated worktree triage and verification results](/Users/sto/workspace/datomworld-pg-v11-p0-baseline/collab/dao-postgraphics/1797249683562-p0-worktree-triage.md).

### Remaining verification limitations

- The reviewer recorded live `presented=2 skipped=0`. My reruns encountered Metal surface occlusion (`-13`). The strict failure gate behaved correctly.
- The Jolt manifest wrapper has two unlisted namespaces. Direct execution of all 13 listed suites passed with matching JVM counts.
- `bb.edn` has existing formatting differences across unrelated tasks. The two existing Kondo warnings remain in `compiler.cljc`.
- CLJD verification used cached dependencies and direct loopback access. Physical-device presentation remains unverified.

No old wire opcodes or kinds were added. No commit, worktree deletion, or full `bb test` run occurred.
