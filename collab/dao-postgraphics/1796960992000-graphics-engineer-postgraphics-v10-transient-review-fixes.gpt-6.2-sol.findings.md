<!-- Promoted from the codex stdout log by the orchestrator. Role: graphics engineer (implementer). Model: gpt-6.2-sol. Thread: 01a26303-994b-7611-a744-cd4f65a940b2. Subject: answers to the Architect's transient-buffers review (1796959281000-*). -->
I’ll read both review records and the graphics-engineer role, then make the requested fixes and run the verification lanes.

The four findings are addressed in code and docs. The new regression test exercises the secondary-surface acknowledgement timeout and checks that a later frame can use the released cap slot. The Jolt dispatch check reached GPU initialization but found no Metal adapter in the sandbox. The portable Jolt suite is still running.

>The JVM and portable Jolt suites passed, including the new timeout test. CLJS is still running. The worktree’s `.jolt/cpcache/` hashes match the pre-change snapshot.

Completed-GMT: 2026-12-11 03:54:30 GMT  
Completed-Local: 2026-12-11 10:54:30 Asia/Ho_Chi_Minh

All four review findings are addressed. JVM, CLJS, and the portable Jolt suite passed. The native Jolt dispatch check stopped at GPU initialization because the sandbox exposed no Metal adapter. The edits remain uncommitted and unstaged, and the worktree’s `.jolt/cpcache/` hashes match the pre-change snapshot.

## Findings

| Finding | Result |
|---|---|
| 1. Geometry follow-up | Done. Both specs now cover default-mode 2D shapes, screen-anchor text, `:screen-aa` images, and clip paths under non-translation transforms. |
| 2. Detached pending entries | Done. Detach removes that surface’s pending transient entries. Added `v10-transient-secondary-timeout-releases-pending-slot`, which verifies that an acknowledgement timeout releases the cap slot and the next frame presents. [Regression test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3894) |
| 3. Host restrictions | Done. The v10 spec documents refusal at the cap until loss or reset on hosts with neither capability, the 17-frame drain cadence for unfenced static scenes, and the recommendation to enable extension bit 1. [Host restrictions](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:168) |
| 4. Event effects | Done. The `handle-event` docstring requires callers to flush `:outbound-pending`. The spec records the Mac demo’s lack of transient retirement. [Docstring](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:2399), [spec note](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:169) |

## NITs

- **Skipped the separate tombstone map** because it would change the ledger structure.
- **Done** for role-before-usage argument order, local names that avoid shadowing `transient-ids`, and named constants for defaults 16 and 4.
- **Done** for Test 8. `v10-transient-destroy-error-stays-charged` now asserts that the retry presents frame 5.
- **Done** for §3.2.4. It now covers reap on submit acknowledgement, pending submissions counting toward the cap, refusal starting at the cap, and XR detach using normal grace-based retirement.

## Verification

| Command | Actual result |
|---|---|
| `git diff --check` | Passed |
| `cljstyle check src/cljc/dao/postgraphics test/dao/postgraphics` | Passed |
| `clj -M:kondo --lint src/cljc/dao/postgraphics test/dao/postgraphics` | 0 errors, 4 existing warnings. Exit 2 for warnings. |
| `bb test:sub:clj dao.postgraphics` | 14 namespaces, 336 tests, 53,885 assertions, 0 failures, 0 errors |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 400 tests, 54,351 assertions, 0 failures, 0 errors |
| `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt` | Exit 1 at context creation. `No suitable graphics adapter found` and `metal found no adapters`. |
| `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj` with the nine requested namespaces | 265 tests, 53,520 assertions, 0 load failures, 0 failures, 0 errors |

Both Jolt commands used the requested dylib and an isolated project under `target/` to protect the worktree’s `.jolt/` directory. Dart and the Mac window demos were skipped as directed.

## Files changed in this round

- `docs/design/dao.postgraphics.v10.md`
- `docs/design/dao.postgraphics.wgpu.md`
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc`
- `test/dao/postgraphics/wgpu_renderer_test.cljc`
