# Postgraphics P0 worktree triage

The inventory was collected on 2026-12-14 at 10:40:13 GMT against master `b663c49f`, which is also this worktree’s base. The statuses below describe that snapshot. The [inventory](1797244813249-p0-worktree-inventory.md) lists exact modified and untracked paths. The [captured patch](1797244813249-p0-worktree-diffs.patch) contains tracked changes for five worktrees. The acquire commit was reviewed separately with `git show dca4f272`.

| Worktree | HEAD | Status and diff summary | Recommended disposition |
| --- | --- | --- | --- |
| `wt-postgraphics-flutter-smoke` | `4148cad9` (detached) | In master. Four tracked changes and one untracked smoke entry point. Xcode project, scheme and plist enable the smoke setup. Flutter GPU edits change startup and diagnostics. | **Keep for later.** Preserve the Xcode and smoke harness as device-test material. Use B1’s submit-phase policy for Flutter fallback. |
| `wt-postgraphics-rawctx` | `a19e2107` (`docs/postgraphics-v10-followups-archive`) | In master. Untracked Jolt classpath cache only. No tracked diff. | **Stale-delete candidate.** The source history is reachable from master. |
| `datomworld-pt-acquire` | `dca4f272` (detached) | One commit outside master. No dirty tracked files. Three untracked prompt/log artifacts. The commit creates an SDL window hidden, prepares the first-frame resource effects there, then shows and pumps the window before presenting. It discards the prepared submission on resize. | **Superseded by B1, do not cherry-pick.** B1 adapts the preparation sequence while retaining master’s raw context selection and cross-platform SDL bindings. |
| `datomworld-pt-android` | `afba5e6d` (detached) | In master. Eight untracked prompts/logs for Android W5a, the Babashka Android task, and W5e Termux and self-contained builds. No tracked diff. | **Stale-delete candidate** after deciding whether to archive the logs. |
| `datomworld-pt-docs` | `7c1d3d20` (detached) | In master. Six untracked prompts/logs for the Mac terminal documentation iterations. No tracked diff. | **Stale-delete candidate** after deciding whether to archive the logs. |
| `datomworld-pt-input` | `dc5570be` (detached) | In master. Clean, no diff. | **Already in master.** |
| `datomworld-pt-p0fix` | `c773cea3` (detached) | In master. Clean, no diff. | **Already in master.** |
| `datomworld-pt-resize` | `3b7caa36` (detached) | In master. Untracked resize prompt and log. No tracked diff. | **Stale-delete candidate** after deciding whether to archive the artifacts. |
| `datomworld-pt-skipfix` | `7c1d3d20` (detached) | In master. Untracked prompt, log and stale-base input/GUI reference patch. No tracked diff. | **Stale-delete candidate** after reviewing or archiving the untracked reference patch. Its contents are outside the captured tracked diff. |
| `datomworld-pt-tex` | `7c1d3d20` (detached) | In master. Clean, no diff. | **Already in master.** |
| `datomworld-pt-w3bc` | `d47a6bf8` (detached) | In master. Clean, no diff. | **Already in master.** |
| `datomworld-pt-w4m` | `7823045e` (detached) | In master. Clean, no diff. | **Already in master.** |
| `postgraphics-v10-complete` | `a19e2107` (`codex/postgraphics-v10-complete`) | In master. Four tracked files add a layout-2 Mac demo lane, wider Jolt effect/dispatch handling and post-stream verification. Untracked cache, collaboration records and legacy dispatch check. | **Keep for later.** Retain dispatch and legacy checks as references. B1 takes the exact u32 epoch binding and a focused check. |
| `postgraphics-v10-hosts` | `a19e2107` (`codex/postgraphics-v10-hosts`) | In master. Sixteen tracked files cover Flutter initialization, capability/refusal handling, iOS/Mac setup, browser Canvas/WebGPU/XR behavior and tests. Two untracked Flutter smoke files. The captured Flutter fallback catches errors across GPU submission and can advance terminal presentation at ingress. | **Keep for later.** B1 uses the initialization and whole-frame preflight ideas, limits fallback to the pre-submit phase, and acknowledges after painting. Keep browser/XR and platform-runner work available for separate review. |
| `postgraphics-v10-native` | `a19e2107` (`codex/postgraphics-v10-native`) | In master. Eleven tracked files cover native depth/shadow shaders, headless readback, capability probes, surface/configuration, completion events, replay and build scripts. Five untracked probe or Windows build files. | **Keep for later.** B1 takes the depth shader and matching probe corrections. Preserve the surface, event and ABI experiments as references for the generic terminal. |
| `postgraphics-v10-renderer` | `a19e2107` (`codex/postgraphics-v10-renderer`) | In master. Five tracked files change lowering, mock replay, terminal and renderer with layout-2 post passes, resource/revision handling and submission settlement. One untracked pass test. | **Keep for later.** Evaluate the algorithm and test coverage against the generic renderer and custody design before transplanting it. |

## Track B1 verification

### Windowed Mac demo

The [reviewer’s live run](1797253866153-reviewer-p0-fixes-triage.glm-5.4.stdout.log) on the B1 patch recorded `presented=2 skipped=0`. The following R2 checks ran in a session where Metal returned `-13` (surface occluded). Both passed the overlay and identical-scene offscreen pixel checks. Only the live run confirmed visible presentation.

| Command | Window result | Exit |
| --- | --- | --- |
| `bb demo:postgraphics-mac --frames 2 --allow-occluded` | `presented=0 skipped=2` | 0 |
| `bb demo:postgraphics-mac --frames 1` | `presented=0 skipped=1`, raised `No window frames presented` | 1 as required |

Use `--frames 2` for the live gate. `--allow-occluded` explicitly permits a run with zero presentations. `--profile` enables the preparation and first-present timing lines. Rebuild both native variants after WGSL edits because Rust embeds the shaders. B1 rebuilt both libraries and R2 reused them.

### Focused cross-host results

| Check | R2 outcome |
| --- | --- |
| `clojure -M:test -n dao.postgraphics.math-test -n dao.postgraphics.raster-test -n dao.gui.compiler-test` | 130 tests, 406 assertions, zero failures or errors |
| `bb src/dev/cljd_agg.clj --only dao.postgraphics.flutter-test,dao.postgraphics.flutter-cljd-test,dao.postgraphics.math-test,dao.postgraphics.raster-test` | 115 passed across four shards with cached Flutter dependencies and direct loopback for the test socket. The painter tests check pixels and acknowledgement timing. The emulator exclusion is tested through an injected probe. |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 429 tests, 54,555 assertions, zero failures or errors after installing the locked Node dependencies offline |
| `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic` | 67 passed with Metal access |
| Same Cargo command with `--features layout-2,test-readback,test-panic` | 67 passed with Metal access |
| `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt` | Epoch range and stability passed on both `libjolt_wgpu.dylib` and `libjolt_wgpu_layout2.dylib`. Layout 2 also passed the multi-surface and rendering dispatch checks. |
| `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj` with all 13 names from `postgraphics-suites` | 347 tests, 53,837 assertions, zero failures, errors or load failures |
| `cljstyle fix` and `cljstyle check` | All 13 modified CLJC, CLJD and Jolt source and test files passed. A separate check including the task documentation in `bb.edn` reports existing indentation differences across unrelated tasks. |
| `clj -M:kondo --lint` | Zero errors, two existing redundant-let warnings in `compiler.cljc` at lines 1217 and 1634, exit 2. `git diff --check` passed. |

The Jolt lane wrapper stopped at manifest validation because it omits `dao.postgraphics.binary-test` and `dao.postgraphics.constructed-audit-test`. Calling its comparison mode directly produced four JVM load failures at `dao/host/hash.cljc`. Running the JVM comparison separately with `clojure -M:jolt-test src/dev/jolt_j2_jvm_runner.clj` restored the normal JVM classpath. Its 13 namespace count lines matched the direct Jolt run exactly, including 347 tests and 53,837 passing assertions.
