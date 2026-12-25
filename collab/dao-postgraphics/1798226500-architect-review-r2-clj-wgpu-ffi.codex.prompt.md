# Lead System Architect Round-2 Review — Hardened JVM WGPU FFI (FFM + JNA) & Unified `earth_moon_host.cljc`

- Role: Lead System Architect (`docs/agents/roles/architect.md`)
- Worktree: `/Users/sto/workspace/datomworld-clj-wgpu-integration` (branch `feat/clj-wgpu-ffm-jna-demo`, off `19a9a1367`)
- Mode: Read-only Round-2 verification & formal commit sign-off (do NOT edit any files)

## Changes Since Round-1 REJECT
All Round-1 P1, P2, and P3 findings have been addressed, and the Boundary 1 ringbuffer driver + offscreen `dao.nao.wgpu.native` causal readback state machine were unified into a portable `.cljc` module (`src/cljc/datomworld/demo/earth_moon_host.cljc`) shared across JVM, Flutter CLJD, and Web CLJS:

1. **P1.1 (Causal submission tracking)**: `src/cljc/datomworld/demo/earth_moon_host.cljc` (`submit-pass!`, `poll-pass!`, `prune-request-facts!`) retains outstanding pass requests and planned resource revisions across > 8 ms poll windows without clearing `@facts`, committing revisions via `batch/finish-frame!` only upon `:dao.nao.wgpu/submitted` and rolling back on `:dao.nao.wgpu/refused`. Regression-tested in `test/datomworld/demo/earth_moon_host_test.cljc`.
2. **P1.2 (Originating-frame readback attribution)**: `start-readback!`, `poll-readback!`, `advance-window-pending!`, and `render-window!` bind `{:render-id :frame :epoch :width :height :req}` to pending pass & readback state, settling `:presented` against the originating render request and discarding stale readbacks on `:epoch`/dimension changes. Regression-tested in `test/datomworld/demo/earth_moon_host_test.cljc`.
3. **P1.3 (AWT-free headless execution)**: `src/clj/datomworld/demo/earth_moon_jvm.clj` has zero `javax.swing.*` or `java.awt.*` references; Swing/AWT/`BufferedImage` live in `src/clj/datomworld/demo/earth_moon_jvm_swing.clj` loaded dynamically via `requiring-resolve` only for windowed mode. Verified live under `--limit-modules java.base,java.logging,java.management,java.naming,java.sql,java.xml,jdk.unsupported` (no `java.desktop`).
4. **P2.1 (Exception-safe native context ownership)**: `src/clj/dao/nao/wgpu/native.clj` wraps post-open init in `try/catch Throwable` calling `cleanup-context!` (`:close` + bounded `:poll` drain up to 1024 iterations) before rethrowing. Regression-tested in `test/dao/nao/wgpu/native_clj_smoke_test.clj`.
5. **P2.2 (Close-failure propagation)**: `close-device!` in `earth_moon_host.cljc` inspects `stream/close!` outcome, retains `gpu*` ownership on error, and propagates failure into `:phase :close-failed` (and non-zero exit in `earth_moon_jvm.clj` / `earth_moon_jvm_swing.clj`). Regression-tested in `earth_moon_host_test.cljc`.
6. **P2.3 (Enforceable dual-backend coverage)**: `native_clj_smoke_test.clj` fails loudly if `JOLT_WGPU_LIBRARY` is set and backend fails to load, and asserts exact `:jna` / `:ffm` backend when forced; `native_ffm_test.clj` drains retired contexts after close. Verified live on forced JNA (JDK 21), forced FFM (JDK 21 preview + JDK 25), and JDK 17.
7. **P2.4 (Consistent unsigned `u32` contract)**: Both `native_jna.clj` and `native_ffm.clj` enforce explicit `0 <= cap <= Integer/MAX_VALUE` and `u32` bounds, use `Integer/toUnsignedLong` for `:abi-version` and `written`, validate `written <= cap`, and handle zero-length slices cleanly.
8. **P3.1 & P3.2**: `test/dao/nao/wgpu/dependency_test.clj` now scans `src/clj/dao/nao/wgpu/*.clj` and forbids `datomworld.*`, `javax.swing.*`, and `java.awt.*`. `bb.edn` and `earth_moon_jvm.clj` docstrings updated for auto FFM → JNA + explicit override.
*(Note: P2.5 about `earth_moon_runner.cljc` / `earth_moon_batch.jolt` is already resolved on Branch 1 `feat/earth-moon-web-flutter-effect-boundary`, which will land before this branch.)*

## Output Format
Verify each fix directly against the files in `/Users/sto/workspace/datomworld-clj-wgpu-integration`, report any remaining P0/P1/P2/P3 findings with exact file:line citations, and end with:
`COMMIT SIGN-OFF: APPROVE` or `COMMIT SIGN-OFF: APPROVE-WITH-NOTES` or `COMMIT SIGN-OFF: REJECT`.
