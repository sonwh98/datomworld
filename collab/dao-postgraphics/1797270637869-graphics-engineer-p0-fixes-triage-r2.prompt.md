Created-GMT: 2026-12-14 17:50:37 GMT
Created-Local: 2026-12-15 00:50:37 +07
Coding-Agent: codex
Session-ID: 01a27471-80c6-74c0-af70-57d89c010f36
# Task: p0-fixes-triage-r2
Role: DaoGUI and Postgraphics Frontend Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-15 00:50:37 +07 | Status: active | Rationale: Reconcile glm-5.4 adversarial review findings (2 P1, 4 P2, key P3s) in Track B1

Resume session `01a27471-80c6-74c0-af70-57d89c010f36` in `/Users/sto/workspace/datomworld-pg-v11-p0-baseline`.

Read `collab/dao-postgraphics/1797253866153-reviewer-p0-fixes-triage.glm-5.4.findings.md` (and full log `1797253866153-reviewer-p0-fixes-triage.glm-5.4.stdout.log` if needed for exact line context).

Fix all P1 and P2 findings and the clean P3s below without adding any old wire opcodes/kinds or committing:

1. **P1-1 (`test/dao/postgraphics/flutter_cljd_test.cljd:70,77`)**:
   - Mirror `test/dao/postgraphics/math_test.cljc:283,290` so both assertions check `clip-w-min` (`approx=`) instead of `(= eps (nth % 3))`.
2. **P1-2 (`src/cljd/dao/postgraphics/flutter/gpu.cljd:167-178`)**:
   - Restore `is-emulator?` and the `{:status :unavailable :reason :emulator}` short-circuit in `probe-engine`, and add the `:emulator` test case in `test/dao/postgraphics/flutter_test.cljd`.
3. **P2-1 (`src/cljd/dao/postgraphics/flutter/canvas.cljd:88-118`, `src/cljd/dao/postgraphics/flutter.cljd:445-469`)**:
   - For frames without 3D draws, skip the 3D image decode: paint backdrop and 2D draws, return `true`.
   - For frames with 3D draws, keep the clear colour and last decoded image on screen while pending, and ack presentation (`finish-paint! binding* nil`) only when the frame's own image is drawn. Add a focused test covering this behavior.
4. **P2-2 (`src/cljd/dao/postgraphics/flutter.cljd:360-361`)**:
   - Accept empty vector `[]` as clear-to-default (matching `lower-frame []` and `dao_gui.cljd` `clear-frame!`), paint backdrop, and ack. Add/update a focused test.
5. **P2-3 (`demo/postgraphics_mac.jolt`, `collab/dao-postgraphics/1797249683562-p0-worktree-triage.md`)**:
   - Make `demo/postgraphics_mac.jolt` exit non-zero when `presented` is 0 under `--frames N` unless `--allow-occluded` is passed; gate/clean the `PREPARE first-frame-ms=` / `FIRST-PRESENT` profiling prints (or document exact args); remove any `--auto-close` claim since the demo doesn't parse `--auto-close`.
   - Update `1797249683562-p0-worktree-triage.md` line 9 (`superseded by B1, do not cherry-pick`) and verification section with the live run (`presented=2 skipped=0`) and multi-host test results below.
6. **P3 cleanups**:
   - Exempt `{:resource/kind :placeholder}` in Flutter texture checks (`flutter.cljd:374-380`, `gpu.cljd:487-491`) + test.
   - Add a `clip-triangle-depth-attrs` far-clip test in `math_test.cljc`.
   - Move the epoch assertions before the layout-2 assert in `test/dao/postgraphics/wgpu_dispatch_check.jolt` so they run under layout 1 too.
   - In `src/cljd/dao/postgraphics/flutter/gpu.cljd:460-465`, revert the unintended per-draw `:depth-test`/`:depth-write` behavior drift (preserve v10 Impeller freeze per §6.4/§7) or keep it only if tested/documented, and avoid redundant `check-frame-supported!` calls where already validated. Also validate 2D overlay draws before `drawImage` (or handle cleanly) and port the `ensure-gpu-ready!` / `finish-paint!` tests if straightforward.
   - Run `cljstyle fix` on modified Clojure files and `clj -M:kondo --lint` to confirm 0 errors (and zero new warnings).
7. **Run focused cross-host verification (P2-4)**:
   - `clojure -M:test -n dao.postgraphics.math-test -n dao.postgraphics.raster-test -n dao.gui.compiler-test`
   - `env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1 bb src/dev/cljd_agg.clj --only dao.postgraphics.flutter-test,dao.postgraphics.flutter-cljd-test,dao.postgraphics.math-test,dao.postgraphics.raster-test`
   - `bb test:sub:cljs dao.postgraphics`
   - `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic`
   - `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features layout-2,test-readback,test-panic`
   - Jolt `wgpu_dispatch_check.jolt` (with `libjolt_wgpu.dylib` and `libjolt_wgpu_layout2.dylib`) and `demo/postgraphics_mac.jolt --frames 2 --allow-occluded` (note: sandboxed runs may get `-13` occlusion; Orchestrator will also verify live presentation outside sandbox).
   - Note: `1797244807494-p0-worktree-inventory.md` has already been deleted.

Do NOT run full `bb test` or `git commit`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report each fixed finding, changed files, exact command outcomes, and `cljstyle check` / `kondo` status.
