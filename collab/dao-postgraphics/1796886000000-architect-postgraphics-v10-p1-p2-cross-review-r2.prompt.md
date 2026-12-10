Created-GMT: 2026-12-10 06:56:00 GMT
Created-Local: 2026-12-10 13:56:00 +07
Coding-Agent: glm
Session-ID: e35f7d37-10e9-4450-a09a-e4911b17eecb
# Task: Lead System Architect Round-2 Sign-Off — `dao.postgraphics` v10 Phase 1 & Phase 2 Remediation
Role: Lead System Architect
Implementers:
- Model: agy (Gemini 4 Pro) + Orchestrator (`exports.darwin`, `tools/jolt-wgpu-build.sh`, `binary_test.cljc` `:jolt` arm) | Uncommitted fixes in `/Users/sto/workspace/wt-postgraphics-v10-p2` on top of `26311484`

## Instructions
- **Read-only review (`--permission-mode plan`).** Do NOT modify any files or run git write commands.
- Working directory: `/Users/sto/workspace/wt-postgraphics-v10-p2` (branch `feat/postgraphics-v10-phase2` @ `26311484` + uncommitted remediation diff).
- Inspect `git status --short` and `git diff` plus `test/dao/postgraphics/wgpu_dispatch_check.jolt` in `/Users/sto/workspace/wt-postgraphics-v10-p2`.

## Summary of Fixes Addressed Since Your Previous Verdict (`APPROVED WITH CONDITIONS`)
1. **GLM MAJOR-1 (`wgpu_renderer.cljc`):**
   - Order-independent pre-submit rollback via `:failed-frames` map + `wipe-non-texture-caches` (wiping `:pipeline-ids`, `:static-buffers`, `:geometry-cache`, `:sampler-id`, `:sampler-ids`, `:texture-views`, `:xr/uniform-arena`, `:pending-buffer-writes`, and `:target-pool` on any non-texture request failure regardless of ordering within the frame).
   - 1-mip clamp views tracked as pending (`:pending-view-creates`, settled via `handle-view-create-event`) so `:child-views` and `:texture-views` are updated only on ack and cleaned up cleanly on error.
   - Added `v10-pre-submit-rollback-order-independent-recovery` and `v10-clamp-view-failure-and-recovery`.
2. **GLM MAJOR-2 (`wgpu_renderer.cljc`):**
   - Target-class textures debited on `:wgpu/destroy-persistent-target` ack (`quarantine-destroy-batch-tex` / `:destroying-batch`), lifecycle failure, `:target-pool` rollback (`drop-target-pool`), and `detach-xr-surface` (destroying native resources). Added `v10-target-class-ledger-debits-and-budget-recovery`.
3. **GLM MAJOR-3 (`wgpu_renderer_test.cljc`):**
   - Added `v10-phase2-writer-initiated-unfenced-drain`, `v10-phase2-destroy-failure-orders-and-buckets`, `v10-phase2-detach-during-eviction-and-duplicate-atlas-patch`, and `v10-phase2-two-surface-pinning-competition-and-non-evictable-target`.
4. **Codex MAJOR-1 + GLM MINOR (`web.cljs`, `terminal.cljc`, `web_test.cljs`):**
   - Captured positive `:next-submission-id` and `:surface-epoch` before `gpu/submit-webgpu!` `:on-accepted!`; propagated both to `:wgpu/frame-submitted` and `:wgpu/submission-completed`; updated `web/tick!` to reset `binding*` after each `terminal/step` (`max-steps 64`). Added `webgpu-two-frame-tick-correlates-positive-req-ids-and-surface-epoch`.
5. **Codex MAJOR-2 (`binary_test.cljc`):**
   - Added `:cljd`-first `dart:typed_data` `ByteData` `f32-bits` and `:jolt` Scheme `f32-bits` (`#?(:cljd ... :jolt ... :clj ... :cljs ...)`).
6. **MINORs & Native Export Allowlist:**
   - Validated atlas patch `mip`/`x`/`y`/`w`/`h`/block alignment/`data-bytes` & `:atlas/generation` before claiming revision in `wgpu_renderer.cljc`.
   - Omitted synthetic generic `:wgpu/ok` on `attach`/`resize` under `:layout 2` in `mock_wgpu.cljc` (matching `wgpu.jolt`).
   - Added the 4 Phase 1–2 C ABI exports (`_jolt_wgpu_device_epoch`, `_jolt_wgpu_enable_extensions`, `_jolt_wgpu_extension_bits`, `_jolt_wgpu_write_texture_region`) to `native/jolt-wgpu/exports.darwin` and updated `tools/jolt-wgpu-build.sh` (`abi:22, total:22` / `abi:22, runtime:4, total:26`).
   - Removed untracked `.jolt/cpcache/*` files and ran `cljstyle fix` across all touched Clojure/CLJS/Jolt files.

## Direct Verification Run by Orchestrator (Post-Final-Edit)
- `git diff --check`: exit 0
- `cljstyle check` on all 10 changed/new Clojure/CLJS/Jolt files: exit 0
- `clj -M:kondo --lint`: 0 errors, 0 warnings
- `clojure -M:test -r 'dao\.postgraphics\..*'`: **302 tests, 52,584 assertions, 0 failures, 0 errors**
- `bb deps:npm && bb test:changed:cljs`: **18 namespaces, 356 tests, 53,547 assertions, 0 failures, 0 errors**
- `bb probe:jolt-wgpu`: **67 Cargo tests (`test-readback,test-panic` on Apple M1 Pro Metal) + 22-symbol ABI / 26 total exports check passed, exit 0**
- `cargo test --offline` and `cargo test --offline --features layout-2` in `native/jolt-wgpu`: **67 passed, 0 failed** in each profile
- `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt`: `Jolt dispatcher checks passed`
- `jolt -Srepro -M:jolt:jolt-test` (`dao.postgraphics.{binary,terminal,terminal-async-accounting,wgpu-renderer}-test`): **124 tests, 51,494 assertions, 0 failures, 0 errors**
- Unrun/blocked check: `bb test:sub:cljd dao.postgraphics` failed at `cljd.compiler/mk-live-analyzer-info` with offline TLS `CERTIFICATE_VERIFY_FAILED` fetching `package:analyzer` from `https://pub.dev`.

## Required Output Format
Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

1. Verdict (`APPROVED`, `APPROVED WITH CONDITIONS`, or `CHANGES REQUESTED`).
2. Findings in exact format: `severity | file:line | invariant/evidence | recommended correction` (or `None`).
3. Brief confirmation on closing MAJOR-1..3, Codex MAJOR-1..2, tri-host `.cljc` portability, and authorization to commit Phase 1–2 remediation on `feat/postgraphics-v10-phase2` and advance to Phase 3.
