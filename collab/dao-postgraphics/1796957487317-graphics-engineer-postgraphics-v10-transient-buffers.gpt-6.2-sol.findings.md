<!-- Promoted from the codex stdout log by the orchestrator. Role: graphics engineer (implementer). Model: gpt-6.2-sol. Thread: 01a26303-994b-7611-a744-cd4f65a940b2. -->
I’ll read the architect’s contract and repository rules, then trace buffer ownership through frame compilation, submission, and completion before making changes.

The renderer already tracks fenced submissions and blocking drains. I’ll use those for retirement and keep destroy acknowledgements outside frame accounting. The contract uses `:bytes` in two senses, so ledger entries will store the numeric byte count and keep no CPU payload.

The first full runs exposed two fixture issues. The tests share mutable streams, so effect assertions need request-ID bounds. XR multiview also carries eye matrices outside the uniform arena, so the changing-pose test needs per-eye passes to exercise changing arena bytes. I’ll fix both fixtures and rerun the lanes.

The JVM lane passed all 335 tests, and the native Jolt dispatch check passed with Metal access. The full CLJS and portable Jolt suites are still running. The worktree’s `.jolt/cpcache/` hashes match the starting snapshot.

Completed-GMT: 2026-12-11 03:02:21 GMT  
Completed-Local: 2026-12-11 10:02:21 Asia/Ho_Chi_Minh

Implemented write-once transient buffers for the uniform, lighting, and instance uploads in `dao.postgraphics` v10. JVM, CLJS, and both Jolt checks passed. Changes are uncommitted and unstaged on `feat/postgraphics-v10-transient-buffers`. The worktree’s `.jolt/cpcache/` hashes match the starting snapshot.

## Acceptance criteria

| # | Result | Location |
|---|---|---|
| 1 | Fixed. The 256-frame test holds the uniform arena at four live entries after warm-up. | [Bounded-count test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3861), [reap](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:248) |
| 2 | Fixed. Delayed submit acknowledgements and unretired submissions protect their buffers. | [Pinning test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3874), [command-stream pins](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:1973) |
| 3 | Fixed. Each transient ID gets one create and one write before its first submit. | [Write-once test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3894), [upload](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:224) |
| 4 | Fixed. Digest hits repin without uploading. | [Digest-hit test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3910), [frame resource IDs](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:3114) |
| 5 | Fixed. At cap 3, the blocking drain follows frame 4’s submit. | [Drain test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3924), [drain trigger](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:2523) |
| 6 | Fixed. A host with neither capability refuses new content at the cap with zero effects, and a digest hit still presents. | [Refusal test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3938), [rejection payload](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/terminal.cljc:274) |
| 7 | Fixed. Instance storage is transient and pin-checked. | [Instance test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3956), [instance upload](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:1698) |
| 8 | Fixed. A failed destroy stays charged without retry or frame rollback. | [Destroy-error test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3970), [acknowledgement handling](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:276) |
| 9 | Fixed. An upload error drops the entry without a destroy, and a later encode mints a fresh ID. | [Upload-error test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3988) |
| 10 | Fixed. Device loss clears the ledger without destroy effects. Epoch 2 remints and ignores the late epoch 1 acknowledgement. | [Device-loss test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:4002), [discard](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:2338) |
| 11 | Fixed. Sixty-four model matrices share a single mesh vertex upload. | [Mesh test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:4025), [mesh key](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:1324) |
| 12 | Fixed. XR uses the shared transient arena. The 10,000-frame soak stays flat, and the changing-pose test verifies write-once behavior. | [XR soak](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:1989), [pose test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:4042), [shared arena](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:1966) |
| 13 | Fixed. The mock returns `-7` for in-flight buffer destruction and for writes after a submit bound the buffer. Retirement returns the updated watermark state. | [Mock test](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:4078), [mock watermark](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/mock_wgpu.cljc:82) |
| 14 | Local criteria passed and the static-buffer assertion was updated. Dart was deferred to the orchestrator after push as directed. | [Updated assertion](/Users/sto/workspace/wt-postgraphics-v10-p5/test/dao/postgraphics/wgpu_renderer_test.cljc:3238) |

## Spec amendments

1. Transient scope, write-once, pins, grace, host behavior, and failure orders. [v10 §3.2.4](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:164)
2. Transient keys and static-only buffer retention wording. [v10 §3.2.1](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:143)
3. Every bound transient ID is included in the pin set. [v10 §3.2.3](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:156)
4. Retirement reap, drain trigger, and no-drain refusal. [v10 §2.2](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:88), [v10 §2.3](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:96)
5. Rejection vocabulary includes `:budget :transient-buffers`. [v10 rejection](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:161)
6. Mesh geometry key and the open follow-up for transform-baked geometry. [v10 §3.1](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:139)
7. Transient upload verification row. [v10 §7](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.v10.md:270)
8. The previous arena strategy is marked superseded and both sections point to v10. [WGPU §3.1](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.wgpu.md:127), [WGPU §5.3](/Users/sto/workspace/wt-postgraphics-v10-p5/docs/design/dao.postgraphics.wgpu.md:382)

## Verification

| Command | Result |
|---|---|
| `git diff --check` | Passed |
| `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics` | Passed |
| `clj -M:kondo --lint src/cljc/dao/postgraphics src/cljs/dao/postgraphics test/dao/postgraphics` | 0 errors, 4 existing warnings. The bare command printed usage because it requires lint paths. |
| `bb test:sub:clj dao.postgraphics` | 14 namespaces, 335 tests, 53,879 assertions, 0 failures, 0 errors |
| `bb test:sub:cljs dao.postgraphics` | 17 namespaces, 399 tests, 54,345 assertions, 0 failures, 0 errors |
| `jolt -Srepro -M:jolt test/dao/postgraphics/wgpu_dispatch_check.jolt` | Passed with Metal access |
| `jolt -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj` with the nine requested namespaces | 264 tests, 53,514 assertions, 0 load failures, 0 failures, 0 errors |

## Architect notes

The ledger uses numeric `:bytes` for telemetry and retains no packed CPU payload. For legacy hosts that only emit `:wgpu/frame-presented`, that correlated fact confirms acceptance for transient pins. There are no unresolved conflicts requiring an Architect ruling. [Ledger entry](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:239), [acceptance handling](/Users/sto/workspace/wt-postgraphics-v10-p5/src/cljc/dao/postgraphics/wgpu_renderer.cljc:2514)
