# Lead System Architect Review — JVM Clojure WGPU FFI (Java FFM + JNA) & Earth/Moon Demo

- Role: Lead System Architect (`docs/agents/roles/architect.md`)
- Worktree: `/Users/sto/workspace/datomworld-clj-wgpu-integration` (branch `feat/clj-wgpu-ffm-jna-demo`, off `19a9a1367`)
- Author family: AGY (Gemini)
- Reviewer family: OpenAI (`codex`, read-only)
- Mode: Read-only review & formal commit sign-off (do NOT edit any files)

## Scope to Review
1. `deps.edn` (added `net.java.dev.jna/jna 5.16.0`)
2. `bb.edn` (added `demo:earth-moon-jvm` task)
3. `src/cljc/dao/nao/wgpu.cljc` (strict `#?(:jolt → :cljd → :clj → :cljs → :default)` reader-conditional order; JVM `open-gpu!` default `{}`)
4. `src/clj/dao/nao/wgpu/native.clj` (unified JVM dispatcher: auto `:ffm` → `:jna`, `-Ddao.nao.wgpu.jvm.ffi` / `DAO_NAO_WGPU_JVM_FFI`, `available?`, `ffi-backend`, `open-stream`, `poll!`, `create!`)
5. `src/clj/dao/nao/wgpu/native_ffm.clj` (Java FFM `java.lang.foreign.*` dynamic reflection / `MethodHandle` backend, load-safe on JDK 17/21/22+)
6. `src/clj/dao/nao/wgpu/native_jna.clj` (JNA 5.16.0 backend, zero top-level FFI, `Memory.clear` + `Memory.close()` in `finally`)
7. `src/clj/datomworld/demo/earth_moon_jvm.clj` (Boundary 1 `earth_moon_session.cljc` over cap-64 `dao.stream` rings + Boundary 2 `dao.nao.wgpu.native` + Swing `JFrame` single-worker-thread presentation + `--headless` oracle)
8. `test/dao/nao/wgpu/native_clj_smoke_test.clj`, `test/dao/nao/wgpu/native_ffm_test.clj`, `test/datomworld/demo/earth_moon_jvm_test.clj`

## Architectural Checklist
1. **Two-stage algebraic effect symmetry**: Does `earth_moon_jvm.clj` cleanly sit as the 3rd consumer of `dao.nao.wgpu.native` (alongside Jolt and Flutter CLJD) without duplicating scene/input/session logic or leaking Swing/FFI handles into `earth_moon_session.cljc`?
2. **Reader-conditional safety**: Since both Jolt (`#{:jolt :clj}`) and CLJD (`#{:cljd :clj}`) enable `:clj`, verify `src/cljc/dao/nao/wgpu.cljc` never lets Jolt or CLJD fall into the JVM `:clj` arm, and JVM `open-gpu!` default remains `{}`.
3. **FFM + JNA dual-backend transport contract**: Verify both `native_ffm.clj` and `native_jna.clj` implement the exact 8-symbol `jolt_wgpu_*` C ABI (`native/jolt-wgpu/src/batch/ffi.rs`) with bit-exact `u64`/`u32` handling, deterministic native memory cleanup, and load-safety on JDK 17, JDK 21 (with & without `--enable-preview`), and JDK 22+.
4. **Dependency closure**: Confirm `dao.nao.wgpu.dependency-test` invariants hold (no upward leakage from `dao.nao.wgpu.native*` into `datomworld.*` or Swing).
5. **Thread & lifecycle safety**: Check `earth_moon_jvm.clj` single-worker-thread ownership of session/ringbuffer/GPU state, Swing EDT separation, headless AWT-free path, and clean shutdown/close idempotency.

## Output Format
Provide:
- Severity-ranked findings (`P0` blocker, `P1` major, `P2` moderate, `P3` minor/nit) with exact file:line citations.
- Final line: `COMMIT SIGN-OFF: APPROVE` or `COMMIT SIGN-OFF: APPROVE-WITH-NOTES` or `COMMIT SIGN-OFF: REJECT`.
