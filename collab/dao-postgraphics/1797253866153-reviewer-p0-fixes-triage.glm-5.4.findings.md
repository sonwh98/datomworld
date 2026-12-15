Created-GMT: 2026-12-14 13:11:06 GMT
Created-Local: 2026-12-14 20:11:06 +07
Coding-Agent: glm
Session-ID: c51f1133-b5e4-45b3-881f-7ee9235daad2
# Task: p0-fixes-triage-review
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-14 20:11:06 +07 | Status: active | Rationale: Cross-family adversarial review of Track B1 fixes and triage (authored by qwen4-max + gpt-6.2-sol)

Completed-GMT: 2026-12-14 17:37:15 GMT
Completed-Local: 2026-12-15 00:37:15 +07

**Verdict: NOT READY.** 0×P0, 2×P1, 4×P2, 10×P3. The four P0 fixes are sound in intent, but two P1 blockers and four P2s remain.

## P1
- P1 | `test/dao/postgraphics/flutter_cljd_test.cljd:70,77` | Both assertions use `(some #(= eps (nth % 3)) …)`, while synthesized clip `w` is now `clip-w-min` = `(* 1.0e-6 1.000001)` (`math.cljc:663,678`); `flutter_cljd_test` was missed when `math_test.cljc` updated and wasn't in the focused `cljd_agg.clj` run. | Mirror `math_test.cljc:283` in both assertions.
- P1 | `src/cljd/dao/postgraphics/flutter/gpu.cljd:167-178` | `probe-engine` deleted the `is-emulator?` exclusion present in `postgraphics-v10-hosts`, letting `:auto` select GPU on an emulator and report blank success. | Restore `is-emulator?` and the `:emulator` short-circuit + test case.

## P2
- P2 | `src/cljd/dao/postgraphics/flutter/canvas.cljd:88-118`, `flutter.cljd:445-469` | `paint-3d!` returning `false` on first decode skips backdrop, 2D overlay, and ack (presenting empty picture until decode lands, hitting 2D-only frames too). | Skip 3D image for frames without 3D draws (paint backdrop + 2D, return true); otherwise paint backdrop + last decoded image while pending, acking only when the frame's own image draws.
- P2 | `src/cljd/dao/postgraphics/flutter.cljd:360-361` | Empty vector frame `[]` is rejected with `:validation-failure`, breaking `dao_gui.cljd:67` `clear-frame!` (`(put-frame! [])`) and diverging from `lower-frame []` / browser peer. | Accept `[]` as clear-to-default (or update `clear-frame!` + document).
- P2 | `collab/dao-postgraphics/1797249683562-p0-worktree-triage.md:28`; `demo/postgraphics_mac.jolt:154-163,171-174` | Triage recorded sandbox `-13` (`presented=0 skipped=2`) while live run gave `presented=2 skipped=0`, and demo exits 0 with `pixel=PASS` when `presented=0`. | Re-record live demo result and exit non-zero when `presented=0` under `--frames N` unless `--allow-occluded`.
- P2 | `collab/dao-postgraphics/1797249683562-p0-worktree-triage.md:26-30` | Missing cross-host runs: `flutter_cljd_test`, `math-test`/`raster-test` on CLJD, `bb test:sub:cljs dao.postgraphics`, `postgraphics-suites` on Jolt, and `cargo test --features layout-2,test-readback,test-panic`. | Run all before sign-off.

## P3 (summary)
- Acquire row wording in triage (`superseded by B1, do not cherry-pick`).
- `earth_moon_mac.cljc:163` unclipped `m/project` `w <= eps` risk.
- `:image/placeholder` refused in Flutter texture checks (`flutter.cljd:374-380`, `gpu.cljd:487-491`).
- `:loading` has no deadline in `flutter.cljd:455-461,515`.
- Test gaps (`ensure-gpu-ready!` two-arity, `finish-paint!`, vacuous `resolve-backend-mode` auto cases, `clip-triangle-depth-attrs` far test, WGSL depth remap guard, epoch asserts before layout-2 assert in `wgpu_dispatch_check.jolt`).
- `gpu.cljd:460-465` `:depth-test`/`:depth-write` behavior change & 3× `check-frame-supported!` per paint.
- 2D overlay throw after GPU `drawImage`; extra signal keys `:capability`/`:gpu-failure` vs `terminal.cljc:272-277` allowlist.
- `cljstyle check` failures on 6 edited files.
- `demo/postgraphics_mac.jolt` unconditional profiling prints and `--auto-close` discrepancy.
- Delete truncated 7-line `1797244807494-p0-worktree-inventory.md` (already deleted by Orchestrator).
