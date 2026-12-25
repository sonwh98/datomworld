Completed-GMT: 2026-12-25 22:14:26 GMT  
Completed-Local: 2026-12-26 05:14:26 Asia/Ho_Chi_Minh

# Lead System Architect — Round-3 Verification

**Decision — REJECT**

The remediation resolves the original asset-settlement failure and restores iOS gesture telemetry. However, an independent migration probe reproduced completed physical operations being executed twice. The teardown changes also introduce a CLJD reader-conditional regression.

Reviewed the current `feat/earth-moon-yin-vm` worktree. No files were edited.

## 1. Remediation verification

| Round-2 finding | Status | Verification |
|---|---|---|
| P1.1 Migrated attachment cursor | ❌ Unresolved | Settled prefixes are skipped correctly. Interleaved pending and settled requests still cause replay. |
| P1.2 Reply settlement before texture validation | ✅ Resolved | Both synchronous and asynchronous publication paths settle replies before callbacks. |
| P2.1 Bounded input overflow | ⚠️ Partial | FIFO carry-over, Web discrete-event ordering, and iOS idle draining are corrected. SDL ingestion remains unbounded. |
| P2.2 iOS gesture telemetry | ⚠️ Partial | Recognizer-produced telemetry is restored and migrates correctly. The backing storage remains unbounded. |
| P3.1 Primary teardown exception | ⚠️ Partial | JVM exception preservation passes. The new reader conditional violates CLJD precedence. |
| GLM — Scan all wait-set entries | ✅ Resolved | `earth_moon_vm.cljc:544–552`. |
| GLM — Validate semantic template | ✅ Resolved | `earth_moon_vm.cljc:666–674`. |

## 2. Remaining findings

### P0 — None

The pure primitive registry and portable gesture recognizer remain architecturally sound.

### P1.1 — Migrated attachment still replays settled requests

**Locations**

- `src/cljc/datomworld/demo/earth_moon_host.cljc:112–129,140–151`
- `src/cljc/datomworld/demo/earth_moon_vm.cljc:802–815,837–855`
- `test/datomworld/demo/earth_moon_host_test.cljc:1238–1302`

`settled-request-cursor` advances past a contiguous prefix of settled requests. It stops at the first pending request. The subsequent request drain interprets everything after that position, including later requests that have already settled.

**Independently reproduced on JVM** through actual CBOR lift/lower and default attachment.

| Request | Before migration | After attachment |
|---|---|---|
| `#1 open` | Settled | Correctly skipped |
| `#2 read-asset :earth` | Pending | Reinterpreted |
| `#3 read-asset :moon` | Settled | **Replayed** |
| `#4 render` | Presented | **Replayed** |

The receiver's pending set contained only `#{2}`.

There is a second ownership problem. The regression test at `earth_moon_host_test.cljc:1280–1298` describes an asynchronously interpreted render as genuinely unconsumed. Its interpreter has already been invoked and returned `nil`. That means the physical operation may still be in flight.

A pending reply does not establish that a request has never been interpreted.

**Required correction:** Preserve the actual consumer position and distinguish outstanding physical operations from undispatched requests. If the receiver lacks sufficient handoff information, require an explicit recovery policy. Add a regression with an earlier pending asset and later settled asset and render requests.

### P1.2 — New teardown helper violates CLJD reader precedence

**Locations**

- `src/cljc/datomworld/demo/earth_moon_host.cljc:186–198`
- `test/datomworld/demo/earth_moon_host_test.cljc:456–478`

`attach-suppressed!` selects `:clj` before providing any `:cljd` branch.

I independently read the source using the repository's established dual-feature configuration, `#{:cljd :clj}`. The selected definition contained:

```clojure
(instance? Throwable primary)
(.addSuppressed ^Throwable primary ^Throwable secondary)
```

This introduces JVM-specific symbols into the Dart source path. The existing reader regression examines only `now-ms` and `now-us`, so it passes without detecting the new violation.

**Required correction:** Put an explicit `:cljd` implementation before `:clj`, and extend the reader-conditional regression to inspect `attach-suppressed!`. Verify the CLJD compilation path.

### P2.1 — Gesture telemetry retains unbounded backing storage

**Locations**

- `src/cljc/datomworld/demo/earth_moon_vm.cljc:251–273`
- `test/datomworld/demo/earth_moon_vm_test.cljc:599–612`

The telemetry log trims its visible length using `subvec`. On JVM, the resulting `SubVector` retains its underlying vector. Subsequent additions continue extending that backing vector.

I reproduced the exact append-and-trim algorithm over 1,000 entries.

| Measurement | Result |
|---|---:|
| Visible telemetry entries | 32 |
| Retained backing-vector entries | 1,000 |

Thus, the visible history is bounded while retained memory grows with gesture history.

**Required correction:** Materialize a fresh compact vector when trimming, for example with `into []` over the retained slice. Add sustained-input coverage that verifies storage compaction.

### P2.2 — Desktop SDL ingestion remains unbounded

**Locations**

- `src/jolt/datomworld/demo/earth_moon_desktop.jolt:46–65`
- `src/jolt/dao/sdl3/sdl3.jolt:170–194`
- `src/cljc/datomworld/demo/earth_moon_vm.cljc:785–799`
- `src/jolt/datomworld/demo/earth_moon_host_vm.jolt:108–122`

The new helper correctly limits coalescing and publication to 256 raw packets per invocation. Desktop execution still polls SDL until empty and converts the entire accumulated event vector before applying that limit.

Additionally, `bounded-input-batch` incorporates every newly arrived packet into the combined collection before slicing.

Under sustained input pressure, ingestion and allocation can still dominate a frame.

**Recommended correction:** Apply a bounded polling budget at the SDL acquisition boundary. Preserve button-mask continuity and FIFO ordering across successive polls.

## 3. Confirmed improvements

### Reply settlement and texture validation

**Resolved.**

- `earth_moon_vm.cljc:848–855` publishes the reply before raw-reply processing.
- `earth_moon_host.cljc:303–316` establishes the same ordering for asynchronous replies.
- `earth_moon_jvm.clj:230–239` and `earth_moon_host_vm.jolt:67–78` clear the texture cache on validation failure.
- `earth_moon_host_test.cljc:1305–1367` covers failed reads and malformed RGBA lengths.

### FIFO carry-over and iOS idle draining

**Resolved for the reported ordering cases.**

- `earth_moon_vm.cljc:785–799` coalesces only the bounded slice.
- `earth_moon.cljs:435–469` queues discrete events behind retained input.
- `demo/earth_moon_ios.jolt:253–261` services retained backlog during available ticks with no new packets.

### Recognizer-produced iOS evidence

**Functional behavior restored.**

- `earth_moon_vm.cljc:289–320` records actual gesture dispatches.
- `demo/earth_moon_ios.jolt:142–181,253–273` observes those dispatches using the monotonic sequence cursor.
- `earth_moon_vm_test.cljc:556–597` verifies plain-data telemetry and CBOR migration.

### JVM teardown exception preservation

**Resolved on JVM.**

`earth_moon_host.cljc:201–245` independently attempts cleanup and preserves primary exceptions. The regression at `earth_moon_host_test.cljc:1405–1443` passes.

## 4. Independent verification results

Executed all three JVM-compatible test namespaces using the existing cached classpath.

| Round | Tests | Assertions | Failures | Errors |
|---|---:|---:|---:|---:|
| Round 1 | 23 | 4,397 | 0 | 0 |
| Round 2 | 29 | 4,479 | 0 | 0 |
| **Round 3** | **35** | **4,534** | **0** | **0** |

Additional independent probes:

| Probe | Result |
|---|---|
| Mixed pending/settled CBOR migration | **FAIL** — settled requests #3 and #4 replayed |
| Dual-feature CLJD reader selection | **FAIL** — JVM `Throwable` implementation selected |
| Gesture telemetry backing-storage retention | **FAIL** — 1,000 retained entries for 32 visible entries |

CLJS browser execution, CLJD compilation, native Jolt execution, and physical GPU rendering were not independently executed.

## 5. Commit authorization

The implementation has made substantial progress across all three rounds. Both additional GLM recommendations are satisfied.

The remaining migration replay and CLJD portability defects are release-blocking for this cross-platform boundary. The green regression suites do not cover either counterexample. Commit authorization remains withheld until both P1 findings are corrected and the bounded-retention issues are reconciled.

COMMIT SIGN-OFF: REJECT