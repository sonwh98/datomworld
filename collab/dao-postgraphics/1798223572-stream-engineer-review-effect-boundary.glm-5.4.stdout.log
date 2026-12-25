[claude-code:unrecognized_model] {"model":"glm-5.4","query_source":"sdk"}
We're changing auto mode to no longer charge for classifier requests in Claude Code. However, this session isn't eligible because your requests go through open.bigmodel.cn, which isn't compatible with this update. Auto mode works for now, and its classifier requests are billed as before. These classifier requests will end by February 16, 2027. After that, in sessions like this one, actions that need a check ask you first or don't run. Auto mode will need a Claude model. Otherwise, use another permission mode. To fix it and access the new version of auto mode, ask your gateway to implement: https://code.claude.com/docs/en/auto-mode-classifier-billing
[claude-code:unrecognized_model] {"model":"glm-5.3","query_source":"auto_mode"}
Completed-GMT: 2026-12-25 18:52:37 GMT
Completed-Local: 2026-12-26 01:52:37 +07

# DaoStream Protocol Review — Earth/Moon Boundary 1 + 2 (post-P3)

Branch `feat/earth-moon-web-flutter-effect-boundary` @ base `19a9a1367`. All 12 listed files were read in full, plus the governing contracts and the code they call into (`dao.nao.wgpu.web`, `native.jolt`, `device`, `batch-abi`, `command`, `ledger`, `ringbuffer`, the Jolt host, `batch.rs`, `p2_trace.cljc`). No files were modified.

I re-ran no suites; the engineers' reported runs are unverified by me. My own checks were static, plus two read-only ones:
- **Base64 parity:** a brute-force comparison of the two validators found 0 mismatches.
- **Whitespace:** `git diff --check` on `src` and `test` is clean.

## Findings

**1. P2 | `src/cljs/datomworld/demo/earth_moon.cljs:254-260`, `:162-224`; `src/cljc/datomworld/demo/earth_moon_batch_core.cljc:41-52`; `src/jolt/datomworld/demo/earth_moon_batch.jolt:28-31`; `src/cljd/datomworld/demo/earth_moon.cljd:156-161` | Stream primacy: Boundary-2 facts never enter a `dao.stream` | Deposit onto a facts ring and fold it by cursor**
- **Web:** `:facts` is a pseudo-writer whose `append!` schedules `queueMicrotask #(gpu-fact! host canvas req fact)`. The callback carries the fact; no position is assigned and no cursor exists. `gpu-fact!`/`command-fact!` then mutate `gpu*`, and `command-done!` invokes a `:finish!` closure stashed in that atom (`:179-181`).
- **Native:** the portable core defines the destination as a vector atom. Jolt and Flutter `reset!` it before each append and read it by deref and request filter, which is a destructive read. The Jolt half predates this branch; the Flutter port and the core mirror it.
- **Invariant:** `dao.stream.md` *Surfaces* (449–462) and *Reading* (587–590: "no drain, no take"); `dao.nao.wgpu.md` §1 (29–35) and Axiom 2 (114–120); `datom.world.md` 28–29.
- **Consequence:** `completed`, `diagnostic`, `evicted` and teardown evidence are discarded, so no trace or peer interpreter can hold a cursor on GPU evidence for this composition.
- **Correction:** follow the existing harness pattern (`p2_trace.cljc:102-104`, `dao.postgraphics.wgpu.terminal/open`). Give each device a facts ring and a cursor minted before the first append, make the correlator a pure fold like `session/consume`, and let the microtask only schedule a drain. On native, read from the pre-append position instead of `reset!`. Derive the completion action from the pending request rather than a stored closure. If deferred, record it as a known gap.

**2. P3 | `src/cljd/dao/nao/wgpu/native.cljd:212-214` | `close!` can answer `:dao.stream/transport-error`, outside `{ok}` | Return `ok` once appends are fenced; report teardown failure as facts**
- `dao.stream.md` 630–639 allows only `ok`; `dao.nao.wgpu.md` 78–80 keeps closed-to-writes and teardown proof distinct.
- The arm mirrors `native.jolt:235-237`. `earth_moon_host.jolt:23-28` throws on the non-ok outcome, while Flutter ignores it (`earth_moon.cljd:292`). Fix both together, filed against `native.jolt` as well.

**3. P3 | `src/cljs/datomworld/demo/earth_moon.cljs:169-172`, `:330-331` | Web driver treats `full` + `retry?` as fatal and has no evidence timeout | Retain and retry; add a 2 s teardown deadline**
- `send!` throws on every non-`ok`, including `:dao.stream/full` with `:dao.stream/retry? true` (`boundary.cljc:1012`, `:1038`). `dao.nao.wgpu.md` §7 (925–927) says to retry while the attempt stays valid.
- A command admitted with no facts or effects (`:waiting-budget`, `boundary.cljc:982-985`) leaves `:pending` set, so `render!` never issues another frame and nothing tears down. This needs ledger pressure, so it is practically unreachable in the demo.
- The §7 default evidence timeout (991) is absent.

**4. P3 | `src/cljd/datomworld/demo/earth_moon.cljd:173-182` | Flutter `send!` reads silence as `:skipped` for a pass; no readback delivery deadline | Throw or stash-and-repoll; add a 5 s delivery deadline**
- At the 8 ms deadline a pass without `submitted` returns its events (`:181`), which `settle-present!` classifies `:skipped` (`earth_moon_batch_core.cljc:196-197`) without committing `refs` (`:171-172`). Every other op throws (`:182`). `dao.nao.wgpu.md` §2 (229–230) says never to infer from silence.
- This needs a native `-6` stall (`native.cljd:122`) to be reachable. Recovery is then a fatal `busy`, or about 50 `:stale` skips before the cap throws.
- A retained readback (`:180`) re-parks 8 ms per tick indefinitely if it never becomes ready (§7: 5 s).

**5. P3 | `lib/jolt_wgpu/ffi.dart:134-146`; `src/cljd/dao/nao/wgpu/native.cljd:115` | Every poll mallocs and zero-fills the whole capacity, which never shrinks | Keep one scratch buffer per capacity; drop the fill**
- After the first full-frame readback the capacity stays at record size, about 3.4 MB for 800×800 and 5.6 MB for 1024×1024.
- Each `append!` makes two polls (`:189`, `:195`) and each wait makes up to about 32, all memsetting multi-MiB on the UI isolate. Only the `written` bytes are read (`ffi.dart:214`).

**6. P3 | `src/cljc/datomworld/demo/earth_moon_session.cljc:164`; callers `earth_moon.cljs:58`, `earth_moon.cljd:66`, `earth_moon_host.jolt:21` | A `gap` or read failure throws but no host tears down | Route a `drain!` failure into `stop!`**
- The throw is correct (no silent skip). The exception leaves the cursor behind inside `swap!`, and Web's `tick!` (`earth_moon.cljs:369-373`) then throws uncaught every interval with the timer running and the device open.
- `dao.nao.wgpu.md` §4.1 (602–604) requires teardown. This is reachable only after a persistent fold exception, for example the diagnostic error at `earth_moon_input.cljc:478-479`.

**7. P3 | `src/cljc/dao/nao/wgpu.cljc:67-74`; `src/cljs/dao/nao/wgpu/web.cljs:234-240` | `:facts` shape differs by host, now behind one facade | Validate the shape and answer `invalid-spec`**
- CLJD and Jolt accept a bare writer or `{:writer :admission}` (`native.cljd:89-93`).
- CLJS accepts only a writer. A map makes every deposit throw and get caught, so facts are dropped silently, the device closes itself, and the session stays `:opening` with no error.
- `batch/open-device!` accepts only the map form (`earth_moon_batch_core.cljc:49-51`).

**8. P3 | `src/cljc/dao/nao/wgpu/boundary.cljc:1392-1397`; `src/cljc/dao/nao/wgpu/command.cljc:141-145`; `src/cljc/dao/stream/base64.cljc:15-20` | Base64 validation is forked at one call site | Move the linear form into `base64/text?`; add an offline CLJD parity test**
- The arm is `:cljd`-first and equivalent.
- The repeated-group pattern that overflowed Dart's regexp stack remains on CLJD for string-form command data and `base64/decode`.
- The only coverage is the smoke test, which skips without the dylib (`native_smoke_test.cljd:41`, `:104`).

**9. P3 | `src/cljs/datomworld/demo/earth_moon.cljs:190-224` | The Web correlation state machine has no automated test | Extract it as a pure fold and test a scripted fact schedule**
- There is no `test/cljs` namespace for this host; only a manual headless-Chrome smoke covers it.
- The schedule should cover dispatched→submitted→presented→completed, pre-dispatch outdated, refused, completed-before-presented, and facts after close.
- The native smoke also lacks the §9.1 post-close assertions (`append!` → `closed`, `descriptor` after close).

**10. P3 | `earth_moon.cljd:316-319`; `earth_moon.cljs:319-320`; `earth_moon_host.jolt:122-124` | Failed-reply teardown drifts across hosts | Align**
- Jolt throws on any `:failed` reply.
- Flutter stops on a failed render.
- Web stops only on WebGPU renders; a Canvas2D `put-frame!` failure logs on every tick.

**Notes (no action required):**
- Textures reach the renderer through `textures*` and decoded images through `image*`, not stream-derived state. This is safe because `asset-reply!` gates on pending id and epoch, and a `ui.Image` is a non-portable host handle.
- Flutter's `io/sleep` pump inside `interpret!` is host policy under OD-5 and is bounded.
- `:retention`, `:max-entries` and `:max-retained-bytes` in `facts-admission` are inert while the destination is an atom; only `:max-fact-bytes` and `:max-diagnostic-bytes` are consulted.

## Properties that passed review

**1. Stream primacy (except finding 1)**
- Every Boundary-1 request and fact crosses a `dao.stream.ringbuffer` handle through `append!`/`next` with a cursor.
- Image `onload`/`onerror`, `Timer.periodic`, pointer and key listeners, and asset futures all become facts.
- The session is a pure fold with an origin cursor (`earth_moon_session.cljc:34-37`) and epoch gating (`:86`, `:105-133`).
- Stale-epoch replies retire pending work without counting.
- Async asset replies are admitted only against the exact pending request (`earth_moon.cljs:93-98`, `earth_moon.cljd:81-86`).
- Boundary-2 commands go through `stream/append!` only, with request ids from checked `word/add` and host bytes sealed to Base64 in `command/normalize`.
- `poll!` is non-blocking and deposits only through `stream/append!`.

**2. Descriptors and mobility**
- Both seams declare `#{:writer :closable}` plus descriptor.
- The descriptor holds only type, identity and backend; canvases and window bytes stay host-local.
- CLJD `open-gpu!` constructors are gated at call time on `native/available?`, so load is safe without the dylib.
- `append!` outcomes stay inside the contract set.

**3. Ordering, retention, admission**
- The rings are evict-oldest and never answer `full`. Each `publish!`/`exchange!` drains in the same turn, so cursors trail the tail by at most one element and the 64-entry cap cannot be reached by pointer storms, resizes or async image replies.
- Flutter's 8 MiB admission gives a `limit-readback` raw cap of 6,291,072 B. That is above the largest frame (1024×1024×4 = 4,194,304 B), whose Base64 is 5,592,408 chars plus at most a 512 B envelope, inside 8,388,608.
- An over-size fact fails the deposit and fences the device.
- On Web, `completed` is a prefix watermark with no request id. It is accepted only when `issued ≤ sequence` via `word/<=?` (`earth_moon.cljs:210`).
- A presenting command completes only after both `presented` and `completed`.
- Single frame in flight holds: `render!` is gated on an empty `:pending`, the boundary independently answers `busy` as `full` + `retry?`, and microtask order settles a command's facts before the next `send!`.

**4. Lifecycle**
- Close order is GPU device, then host resources, then the close reply, then `requests`, then `facts`, then drain to `:facts-ended?`, on all three hosts.
- Device close is idempotent; the smoke asserts exactly one `:closed`.
- Late microtasks are dropped by the cleared `gpu*` (`earth_moon.cljs:235`).
- Late image and asset callbacks are stopped by the pending-id, epoch and phase guards, and late `ui.Image`s are disposed.
- Restart builds fresh rings and a fresh device.
- `stop!` resets `connection*` first, so the failed-render path cannot re-enter. `start!` re-checks identity before arming the timer (`earth_moon.cljd:431`).
- **P3-1:** the deadline is re-checked after the 250 µs sleep, so no poll lands past it. A readback that completes in the last window keeps its request identity and is picked up next tick; nothing is dropped or reordered.
- **P3-3:** the token and `started-us` latch only disposes a superseded or post-dispose image. The decode path emits no facts, so it cannot affect ordering.

**5. Cross-host isolation**
- `native.cljd` matches `native.jolt` step for step, with `:cljd`-first conditionals and `catch Object`.
- The only differences are the lazy `available?` gate (`:26`, mapped to −4) and the Base64 arm of finding 8.
- The readback-ready gate still requires correlation, a string, at most `2×blob-max` and the declared length.

VERDICT: APPROVE-WITH-NOTES
