Completed-GMT: 2026-12-25 21:38:10 GMT  
Completed-Local: 2026-12-26 04:38:10 Asia/Ho_Chi_Minh

# Lead System Architect — Round-2 Review

**Decision — REJECT**

The Round-1 P0 is resolved. The pure recognizer implementation and active-gesture migration tests establish a substantially stronger architectural foundation. Two remaining P1 defects prevent commit authorization.

Reviewed the current `feat/earth-moon-yin-vm` working tree directly. No files were edited.

## 1. Round-1 remediation verification

| Finding | Status | Verification |
|---|---|---|
| P0.1 Primitive purity and gesture migration | ✅ Resolved | `earth_moon_vm.cljc:249–286,458–476` — Pure `event/step` and direct primitive bindings. Migration equivalence tests at `earth_moon_vm_test.cljc:379–461` pass. |
| P1.2 Observable state after lowering | ⚠️ Partial | `earth_moon_vm.cljc:499–523,656–674` — State restoration works. Default host attachment replays historical requests. |
| P1.3 Machine-data enforcement | ✅ Resolved | `earth_moon_vm.cljc:137–246,539–541,754–763` — Explicit projection, recursive sanitization, and pre-admission validation. |
| P1.4 Manual command arguments | ✅ Resolved | `earth_moon_host.cljc:286–292`, `earth_moon_vm.cljc:239–243,293–295,371–375`. |
| P1.5 WebGPU submission ownership | ✅ Resolved | `earth_moon_vm.cljc:296–301,313–331`, `earth_moon.cljs:299–309` — Physical submission ownership survives resize. |
| P1.6 Failed-reply ordering | ⚠️ Partial | `earth_moon_host_vm.jolt:54–83` — Deferred throwing works for ordinary failures. Asset processing can still throw before settlement. |
| P2.7 Bounded input processing | ⚠️ Partial | `earth_moon_vm.cljc:689–735` — Incremental contact tracking works. Platform overflow handling remains incomplete. |
| P2.8 Interactive frame limiting | ✅ Resolved | `earth_moon_vm.cljc:386–404,440–449`, `earth_moon_vm_test.cljc:515` — Non-auto-close window rendering continues. |
| P2.9 Independent teardown | ⚠️ Partial | `earth_moon_host.cljc:162–187` — Both streams receive cleanup attempts. Multiple exceptions can mask the original failure. |
| P3.10 Driver validation | ✅ Resolved | `earth_moon_host.cljc:89,138–141` — Unsupported drivers are rejected. |

## 2. Remaining severity-ranked findings

### P0 — None

The previous portability blocker is resolved. The recognizer's state now travels with the continuation, and the `em/*` primitive registry no longer captures mutable host atoms.

### P1.1 — Default migrated host attachment replays completed requests

**Locations**

- `src/cljc/datomworld/demo/earth_moon_host.cljc:112–127`
- `src/cljc/datomworld/demo/earth_moon_session.cljc:34–37`
- `test/datomworld/demo/earth_moon_host_test.cljc:1209–1219`

`attach-vm-connection` defaults to `(session/reader requests)`, which opens a cursor at `stream/anchor-oldest`.

The migration regression test explicitly supplies the original host's request cursor. Consequently, it bypasses the default attachment behavior.

**Independently reproduced on JVM** using CBOR lift/lower and `attach-vm-connection` without a supplied cursor.

| Execution point | Interpreted requests |
|---|---|
| Before migration | `open #1`, `render #2` |
| After migration | `open #1`, `render #2`, `render #3`, `close #4` |

The migrated host executes previously completed physical operations again. Replaying `open` can allocate another native device or window. Replaying render can repeat presentation or other host effects.

The VM's reply matching cannot undo those physical effects.

**Required correction:** Make the request-consumer position an explicit part of host handoff. Restore the correct cursor or reject attachment when the necessary position is unavailable. Preserve genuinely unconsumed requests. Add a regression proving that completed request IDs are never interpreted twice across migration.

### P1.2 — Asset-processing exceptions still precede failure settlement

**Locations**

- `src/jolt/datomworld/demo/earth_moon_host_vm.jolt:67–79`
- `src/clj/datomworld/demo/earth_moon_jvm.clj:226–232`
- `src/cljc/datomworld/demo/earth_moon_session.cljc:13–26`
- `src/cljc/datomworld/demo/earth_moon_vm.cljc:782–789`
- `src/cljc/datomworld/demo/earth_moon_host.cljc:222–228`

The Jolt remediation correctly delays the explicit `:failed` exception. However, its raw-reply handler calls `session/textures` before recording the failure. The JVM handler has the same ordering.

`session/textures` throws for failed asset replies and invalid RGBA lengths. The shared VM pump invokes that handler before publishing the reply.

**Independently reproduced on JVM** with an Earth `:missing` reply followed by a Moon `:failed` reply.

```text
RGBA asset read failed :pending (3)
```

Request `#3` remained pending after the exception.

This violates the intended causal ordering and leaves a consumed request without its corresponding settled reply.

**Required correction:** Ensure raw-reply processing cannot prevent settlement. Convert texture validation failures into explicit failed replies or defer host exceptions until the corresponding fact has been consumed. Cover both failed reads and malformed RGBA payloads.

### P2.1 — Input overflow handling remains incomplete

**Locations**

- `src/jolt/datomworld/demo/earth_moon_host_vm.jolt:103–127`
- `src/jolt/datomworld/demo/earth_moon_desktop.jolt:46–65`
- `src/jolt/dao/sdl3/sdl3.jolt:170–194`
- `demo/earth_moon_ios.jolt:57,130–140,240–243`
- `src/cljs/datomworld/demo/earth_moon.cljs:438–459`

Three residual issues remain.

1. **Jolt desktop:** SDL drains its entire native queue before the 256-packet VM publication limit applies. The full backlog is also coalesced on every invocation.
2. **iOS:** The native drain permits 512 packets, while VM publication permits 256. Publication occurs only when new packets exist. A retained overflow batch can remain stranded indefinitely after input stops.
3. **Web:** `input!` flushes at most 256 queued packets and then immediately publishes the discrete event. If overflow remains, an up, cancel, or keyboard event can overtake older queued moves.

**Required correction:** Bound ingestion and processing consistently, service retained overflow on subsequent ticks regardless of new arrivals, and preserve discrete-event ordering across batch boundaries.

### P2.2 — iOS VM gesture instrumentation silently disappears

**Locations**

- `src/jolt/datomworld/demo/earth_moon_host_vm.jolt:37–39`
- `demo/earth_moon_ios.jolt:142–162,240–255`
- `src/cljc/datomworld/demo/earth_moon_vm.cljc:263–285`

The pure recognizer correctly eliminates the mutable input runtime. The Jolt VM `input-runtime` accessor now returns `nil`.

The iOS gesture observer still depends on the former runtime's dispatch stream. Its `(when h ...)` guard consequently suppresses all gesture telemetry under `--yin-vm`, including `c-note-gesture`.

Camera updates can continue functioning while gesture evidence disappears.

**Required correction:** Expose the recognizer's actual gesture outputs through an explicit portable observation mechanism, or explicitly retire and document this instrumentation for VM execution. Preserve the distinction between recognizer-produced evidence and inferred camera movement.

### P3.1 — Teardown does not always preserve the original exception

**Location:** `src/cljc/datomworld/demo/earth_moon_host.cljc:162–187`.

Nested `try/finally` guarantees cleanup attempts. If input teardown throws and a subsequent stream close also throws, the later exception replaces the original.

The regression at `test/datomworld/demo/earth_moon_host_test.cljc:1172–1186` covers only successful stream closure following failed input teardown.

**Recommended correction:** Preserve the first failure explicitly and retain subsequent cleanup failures as secondary diagnostics. Alternatively, narrow the docstring's exception-preservation guarantee.

## 3. Verification results

I independently executed the JVM-compatible test namespaces using the existing cached classpath.

| Test suite | Result |
|---|---|
| `datomworld.demo.earth-moon-vm-test` | PASS |
| `datomworld.demo.earth-moon-host-test` | PASS |
| `datomworld.demo.earth-moon-jvm-test` | PASS |

| Tests | Assertions | Failures | Errors |
|---:|---:|---:|---:|
| 29 | 4,479 | 0 | 0 |

Additional independent probes:

| Probe | Result |
|---|---|
| Default host attachment after CBOR migration | **FAIL** — historical requests replayed |
| Failed second asset read | **FAIL** — request remained pending |

CLJS, CLJD, Jolt native execution, and physical GPU behavior were reviewed statically. I did not execute those platform runtimes.

## 4. Commit authorization

The architectural direction is accepted. In particular, the pure `dao.gui.event/step` integration resolves the most significant Round-1 concern and should be retained.

Commit authorization remains withheld pending correction of both P1 findings and reconciliation of the input carry-over defects. The current passing suites do not establish safe request-consumer handoff or unconditional failed-reply settlement.

COMMIT SIGN-OFF: REJECT