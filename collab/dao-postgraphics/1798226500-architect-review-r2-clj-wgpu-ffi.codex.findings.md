Completed-GMT: 2026-12-25 19:25:57 GMT  
Completed-Local: 2026-12-26 02:25:57 Asia/Ho_Chi_Minh

# Lead System Architect — Round-2 Review

**Branch** `feat/clj-wgpu-ffm-jna-demo`  
**Base** `19a9a1367`  
**Reviewer** OpenAI Codex · Read-only

The JVM implementation has substantially improved. All three original P1 findings are resolved for the JVM. The shared host extraction introduces two new major defects, and native close recovery remains incomplete.

## 1. Remaining findings

### P0 — Blocker

None identified.

### P1.1 — CLJD selects JVM clock implementations

**Locations**

- `src/cljc/datomworld/demo/earth_moon_host.cljc:21-36`
- `src/dev/host_boundary/closure.clj:8-10`
- `src/cljd/datomworld/demo/earth_moon.cljd:100,130,256`

Both `now-ms` and `now-us` place `:clj` before `:cljd`.

The repository explicitly defines the CLJD reader feature set as `#{:cljd :clj}`, with first-match semantics.

I reproduced the selection using that feature set. The reader returned:

```clojure
(defn now-ms ... [] (System/currentTimeMillis))
(defn now-us ... [] (quot (System/nanoTime) 1000))
```

The Dart-specific implementations are unreachable under the documented combined feature set. This violates the same reader-conditional safety requirement enforced in `wgpu.cljc`.

**Required correction:** Place `:cljd` before `:clj` in both functions. Add a reader regression test covering combined features and verify Flutter compilation.

### P1.2 — Unbounded Boundary 2 fact accumulation

**Locations**

- `src/cljc/datomworld/demo/earth_moon_batch_core.cljc:41-46`
- `src/cljc/datomworld/demo/earth_moon_host.cljc:232-243,275-276,377-382`
- `src/cljc/dao/nao/wgpu/batch_abi.cljc:204-206,225`
- `native/jolt-wgpu/src/batch.rs:441-442`

The new causal retention correctly preserves outstanding requests. However, the fact collector appends every fact to an atom-backed vector, while `prune-request-facts!` removes only facts matching a specific request.

Native completion watermarks carry request zero, which the ABI interpreter converts into an absent request ID. These completion facts therefore survive every request-specific pruning operation.

I reproduced the accumulation with a simulated stream issuing 1,000 submitted commands and 1,000 completion watermarks:

```text
Retained facts: 1000
Event frequencies: {:dao.nao.wgpu/completed 1000}
```

The 8 MiB admission configuration does not bound this independent collector. Both `request-events` and `prune-request-facts!` repeatedly scan the growing vector, increasing memory consumption and processing cost throughout a long-running animation.

**Required correction:** Explicitly consume or coalesce completion watermarks, bound unrelated diagnostic retention, and retain request-specific evidence only for outstanding operations. Add a sustained-operation regression test asserting bounded collector size.

### P2.1 — Failed post-close drain loses native recovery state

**Locations**

- `src/clj/dao/nao/wgpu/native.clj:208-222,291-302`
- `src/cljc/datomworld/demo/earth_moon_host.cljc:302-326`
- `native/jolt-wgpu/src/batch.rs:626-632,884-895,984`

`close-device!` now retains `gpu*` when the device reports a transport error. However, `close-context!` clears the underlying native handle immediately after native close succeeds, before draining retired facts.

If that drain fails, a subsequent close sees a nil handle and returns success without retrying the drain.

I reproduced this with a stub backend that successfully closes and fails its first retired-context poll:

| Operation | Observed outcome |
|---|---|
| First close | `:dao.stream/transport-error` |
| Second close | `:dao.stream/ok` |
| Additional drain polls on retry | 0 |

The Rust registry retains undrained contexts against its 64-context capacity.

**Required correction:** Represent successful native close and completed retirement drain as separate lifecycle states. Preserve the retired context ID until draining succeeds. A retry must resume polling without invoking native close twice.

### P2.2 — Flutter deferred rendering bypasses failure handling

**Locations**

- `src/cljd/datomworld/demo/earth_moon.cljd:206-230,254-257,318-320`
- `src/cljc/datomworld/demo/earth_moon_host.cljc:121-138,356-375,430-436`

The Flutter host advances pending GPU work directly from `render!`, outside the exception handling in `host/exchange!`.

A delayed pass refusal, device loss or readback transport failure can consequently escape the periodic timer callback without producing the originating failed reply or invoking `:on-render-failure`.

The JVM worker has an outer exception handler. The Flutter path lacks equivalent protection around deferred progress.

**Required correction:** Route deferred failures through the originating request's settlement and shutdown path. Test a failure delivered during a subsequent polling turn.

## 2. Round-1 remediation verification

| Round-1 finding | Verdict | Evidence |
|---|---|---|
| P1.1 — Delayed submission causality | **Resolved** | `earth_moon_host.cljc:346-406`, `earth_moon_batch_core.cljc:165-172` |
| P1.2 — Originating-frame attribution | **Resolved for JVM** | `earth_moon_host.cljc:467-480,492-546,558-604` |
| P1.3 — AWT-free headless namespace | **Resolved** | `earth_moon_jvm.clj:320-326`, `earth_moon_jvm_swing.clj:9-15` |
| P2.1 — Exception-safe initialization | **Resolved** | `native.clj:105-136,152-155,303-307` |
| P2.2 — Close failure propagation | **Partially resolved** | `earth_moon_host.cljc:302-326`, `earth_moon_jvm_swing.clj:103-113` |
| P2.3 — Enforceable backend coverage | **Resolved in test implementation** | `native_clj_smoke_test.clj:153-168,213-245`, `native_ffm_test.clj:68-80` |
| P2.4 — Unsigned transport handling | **Resolved** | `native_ffm.clj:25-46,208-210,239-255`, `native_jna.clj:20-41,103-104,128-143` |
| P2.5 — Shared rendering duplication | **Deferred to Branch 1** | Both ring implementations remain in this worktree |
| P3.1 — Dependency closure | **Resolved** | `dependency_test.clj:85-109` |
| P3.2 — Backend documentation | **Resolved** | `bb.edn:68-73`, `earth_moon_jvm.clj:1-6` |

The Branch 1 dependency is accepted as an explicit integration-order assumption. I have not independently verified its landing.

## 3. Architectural assessment

| Property | Assessment |
|---|---|
| Portable Boundary 1 cap-64 ringbuffer driver | PASS |
| JVM and Flutter shared offscreen state machine | PASS structurally |
| Web CLJS shared Boundary 1 driver | PASS |
| WebGPU asynchronous presentation separation | PASS structurally |
| Delayed submission revision commitment | PASS |
| Originating-frame and stale-epoch handling | PASS |
| Bounded Boundary 2 fact retention | **FAIL** |
| `wgpu.cljc` reader precedence and JVM default `{}` | PASS |
| New shared host reader precedence | **FAIL** |
| Eight-symbol FFM/JNA transport | PASS by inspection |
| Native initialization cleanup | PASS |
| Native retirement recovery | **PARTIAL** |
| JVM single-worker ownership and Swing isolation | PASS |
| JVM headless desktop-module independence | PASS |
| Flutter deferred failure settlement | **FAIL** |
| Device dependency closure | PASS |

The shared `earth_moon_host.cljc` extraction is architecturally worthwhile. Web CLJS correctly uses the shared Boundary 1 machinery while retaining its asynchronous WebGPU interpreter. The native polling state machine remains specific to JVM and Flutter consumers.

## 4. Independent verification

| Check | Result |
|---|---|
| JDK 17 combined regression suite | **24 tests, 4,368 assertions, 0 failures, 0 errors** |
| Shared host delayed submission tests | PASS |
| Shared host originating-frame attribution tests | PASS |
| Initialization cleanup tests | PASS |
| Close-error propagation tests | PASS |
| Expanded dependency closure test | PASS |
| JVM demo namespace without `java.desktop` | PASS |
| Combined-feature CLJD reader probe | **FAIL — JVM clocks selected** |
| 1,000-command retention probe | **FAIL — 1,000 completion facts retained** |
| Failed retirement-drain retry probe | **FAIL — false success reproduced** |

The native integration tests skipped because no library was configured in this review environment. I therefore distinguish the supplied live JNA/FFM verification from my independently reproduced results. I did not rerun GPU rendering, Flutter compilation or browser execution.

No files were edited, staged or committed.

## 5. Sign-off decision

Round 2 closes the original JVM P1 defects. Formal authorization remains withheld because the newly shared host violates reader portability and bounded retention, with additional lifecycle gaps in retirement recovery and Flutter deferred settlement.

The next review should focus on these four findings and their regression tests. The overall two-boundary architecture does not require redesign.

COMMIT SIGN-OFF: REJECT