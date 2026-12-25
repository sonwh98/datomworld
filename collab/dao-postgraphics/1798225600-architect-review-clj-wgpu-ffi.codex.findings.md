Completed-GMT: 2026-12-25 19:04:49 GMT  
Completed-Local: 2026-12-26 02:04:49 Asia/Ho_Chi_Minh

# Lead System Architect Review

**Branch** `feat/clj-wgpu-ffm-jna-demo`  
**Base** `19a9a1367`  
**Reviewer** OpenAI Codex · Read-only

The two-stage architecture is fundamentally sound. However, the current implementation has correctness and lifecycle defects that prevent formal commit authorization.

## Severity-ranked findings

### P0 — Blocker

None identified.

### P1 — Major

**P1.1 — A delayed GPU pass can lose submission evidence and desynchronize resource revisions.**

- `src/clj/datomworld/demo/earth_moon_jvm.clj:192-226`
- `src/cljc/datomworld/demo/earth_moon_batch_core.cljc:165-172,196-197`

`send!` gives commands an 8 ms deadline. A pass that has not received `:submitted` by then returns its current events without retaining its pending request. The next command clears the fact accumulator.

The batch interpreter commits planned resource revisions only upon observing submission. A subsequently accepted pass can therefore advance native resource revisions while the JVM retains obsolete references.

This violates explicit causality across Boundary 2.

**Required correction:** Retain outstanding pass requests and their planned revisions until authoritative submission or refusal evidence arrives. Add a delayed-submission regression test exceeding 8 ms.

**P1.2 — Windowed presentation can attribute an earlier GPU image to a later scene frame.**

- `src/clj/datomworld/demo/earth_moon_jvm.clj:285-299,439-443`
- `src/cljc/datomworld/demo/earth_moon_session.cljc:95-100`

When a readback remains pending, `gpu-render-window!` bypasses rendering the current frame and resumes the previous readback. If it succeeds, the current request receives `:presented`.

The session consequently records the current frame as `:last-presented`, although Swing received pixels from an earlier frame. Matching dimensions cannot establish frame identity.

**Required correction:** Preserve the originating render ID, frame and epoch with pending readback state. Settle presentation against that originating request and test delayed readback across animation ticks, input changes and resize.

**P1.3 — Headless execution is not AWT-free.**

- `src/clj/datomworld/demo/earth_moon_jvm.clj:276-282,535-558,598-606,732-738`

The headless and Swing implementations reside in the same namespace. Clojure resolves desktop classes while compiling it, before `-main` selects the execution mode.

I reproduced this on JDK 17 with `java.desktop` excluded:

```text
Syntax error (ClassNotFoundException) compiling new
at (datomworld/demo/earth_moon_jvm.clj:278:13).
java.awt.image.BufferedImage
```

Ordinary `java.awt.headless=true` operation remains possible on a full JDK.

**Required correction:** Move Swing, AWT events and `BufferedImage` construction into a window-specific namespace loaded dynamically only for windowed execution.

### P2 — Moderate

**P2.1 — Native context acquisition lacks exception-safe ownership transfer.**

- `src/clj/dao/nao/wgpu/native.clj:108-124,210-220`
- `native/jolt-wgpu/src/batch.rs:626-632,884-895,984`

After acquiring a native context, `open-stream` performs initial polling, decoding, boundary initialization and surface attachment before returning the closable handle. An exception during these operations can strand the context.

The Rust registry permits only 64 combined active and retired contexts. Repeated acquisition failures can exhaust it.

**Required correction:** Protect initialization with an exception-safe ownership guard that closes and drains an acquired context whenever construction fails.

**P2.2 — Shutdown suppresses device-close failures.**

- `src/clj/datomworld/demo/earth_moon_jvm.clj:357-365,586-597`
- `src/clj/dao/nao/wgpu/native.clj:169-183,251-262`

The demo clears `gpu*` before closing the device, ignores the close outcome and returns `:closed`. Windowed shutdown additionally suppresses thrown exceptions.

A native transport error can therefore produce a successful session-close fact and zero process exit status.

**Required correction:** Inspect the close result, propagate failure through the session, preserve diagnostic evidence and retain sufficient ownership information for safe cleanup.

**P2.3 — The dual-backend contract lacks enforceable regression coverage.**

- `test/dao/nao/wgpu/native_clj_smoke_test.clj:30-54,84`
- `test/dao/nao/wgpu/native_ffm_test.clj:31-59`
- `src/clj/dao/nao/wgpu/native.clj:24-50`

The smoke test accepts either backend and skips when loading fails, even with an explicitly supplied library. Consequently, a broken forced JNA configuration can produce a passing test suite.

The FFM-specific test exercises open, poll and close, but does not drain the retired context after close.

**Required correction:** Exercise forced JNA, forced FFM and automatic selection in separate JVM processes. Fail explicitly configured integration gates when their backend cannot load. Drain closed contexts in the direct FFM test.

**P2.4 — The unsigned transport contract is incomplete.**

- `src/clj/dao/nao/wgpu/native_jna.clj:75-76,81-92`
- `src/clj/dao/nao/wgpu/native_ffm.clj:197-199,206-219`
- `native/jolt-wgpu/src/batch/ffi.rs:33,43-49`

Both implementations use checked `int` conversions for unsigned slot or capacity arguments. JNA additionally interprets `written` as a signed integer, whereas FFM converts it with `Integer/toUnsignedLong`.

Current bounded demo values fit signed JVM integers. The broader claim of bit-exact `u32` handling remains unverified.

**Required correction:** Define and enforce the supported numeric domain consistently, including explicit JVM allocation bounds, unsigned conversion and validation of returned byte counts.

**P2.5 — Shared rendering logic has been duplicated.**

- `src/cljc/datomworld/demo/earth_moon_scene.cljc:39-56`
- `src/cljc/datomworld/demo/earth_moon_runner.cljc:59-76`
- `src/cljc/datomworld/demo/earth_moon_batch_core.cljc:94-126,228-278`
- `src/jolt/datomworld/demo/earth_moon_batch.jolt:98-127,206`

The ring brightness function has two identical implementations. The new portable batch core also reproduces substantial existing Jolt rendering logic, while only the JVM consumer currently requires it.

**Recommended correction:** Establish one authoritative ring profile and migrate common batch construction and settlement into the portable implementation consumed by the applicable hosts.

### P3 — Minor

**P3.1 — Dependency closure test has a JVM coverage gap.**

`test/dao/nao/wgpu/dependency_test.clj:68-80`

The test passes, but its roots exclude `src/clj/dao/nao/wgpu/*.clj`. Its forbidden namespace expression also omits `datomworld.*`, and it does not inspect Java imports.

Manual inspection found no upward dependency in the new native namespaces. Extend the test to protect that property.

**P3.2 — Backend documentation is stale.**

`bb.edn:69` and `src/clj/datomworld/demo/earth_moon_jvm.clj:2-3` describe the implementation as JNA-only. Document automatic FFM preference, JNA fallback and explicit selection.

## Architectural checklist

| Property | Assessment |
|---|---|
| Boundary 1 session and capacity-64 rings | PASS |
| Portable session free of Swing and FFI handles | PASS |
| Boundary 2 native stream composition | PASS structurally |
| Frame and submission causality | FAIL |
| Jolt/CLJD reader-conditional precedence | PASS |
| JVM `open-gpu!` default `{}` | PASS |
| Eight native ABI symbols and carrier widths | PASS by inspection |
| Full unsigned numeric contract | INCOMPLETE |
| Per-call FFM arena and JNA memory cleanup | PASS by inspection |
| Native context lifecycle | FAIL |
| Native dependency isolation | PASS by inspection |
| Single-worker GPU/session ownership | PASS |
| Swing EDT isolation | PASS |
| AWT-free headless execution | FAIL |
| Shutdown error propagation | FAIL |

The reader-conditional dispatch at `src/cljc/dao/nao/wgpu.cljc:54-114,121-128` correctly gives Jolt and CLJD precedence over JVM Clojure. The JVM default constructor map remains empty.

## Verification performed

| Verification | Result |
|---|---|
| JDK 17 unit, dependency and session tests | **17 tests, 4,251 assertions, 0 failures, 0 errors** |
| JDK 17 FFM capability probe | Safely unavailable |
| JDK 21 without preview | FFM resolved and selected |
| JDK 21 with preview | FFM resolved and selected |
| JDK 26 | FFM resolved and selected |
| JDK 17 without `java.desktop` | Reproduced namespace-load failure |
| Live FFM GPU transport | Blocked by unavailable Metal adapter |
| Live JNA transport | Blocked by read-only JNA temporary directory |
| Interactive Swing presentation | Unverified |
| Headless pixel oracle | Unverified |

The initial passing suite skipped both live native tests. Subsequent FFM integration attempts used an existing sibling-checkout library whose Rust source matched this worktree. Native `open` returned `-7` because Metal exposed no suitable adapter. Those integration failures do not establish a transport implementation defect.

The review also included the modified shared boundary, scene and session files and the untracked batch core because they affect the requested architectural guarantees.

No files were edited, staged or committed.

## Sign-off decision

The architectural direction is acceptable. Commit authorization is withheld pending correction of the three P1 findings, reconciliation of native lifecycle failures, and sufficient regression evidence for both transports.

COMMIT SIGN-OFF: REJECT