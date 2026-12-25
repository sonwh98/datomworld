⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
# Cross-Family Code Review — Complete Earth/Moon Boundary 1 + Boundary 2 Symmetry Refactor

Reviewer: `qwen4-max` (read-only). Branch `feat/earth-moon-web-flutter-effect-boundary` @ base `19a9a1367`. All 20 listed files read in full, plus supporting references (`native/jolt-wgpu/src/batch/ffi.rs`, `dao/stream/base64.cljc`, `dao/nao/wgpu/web.cljs`, `earth_moon_batch_test.jolt`, `earth_moon_desktop.jolt`). No files modified.

## 1. Architecture & Boundary 1 / 2 Symmetry — PASS

- **Facade dispatch** `src/cljc/dao/nao/wgpu.cljc:57-72` (`open-stream`) and `:74-88` (`poll!`) provide `:jolt` (lazy `require`+`resolve`), `:cljs` (`web/open-stream`), `:cljd` (`native/open-stream`). `open-gpu!` constructors are host-conditional at `:99-118` (Jolt `.exists` on `library`; CLJD `native/available?`).
- **No circular requires.** Conditional requires at `wgpu.cljc:10-15` pull `device`/`mock`/`web`/`native`. Grep for `[dao.nao.wgpu :as …]` inside `src/cljc/dao/nao/wgpu/` returns **zero** matches — sub-namespaces (`boundary`, `batch-abi`, `device`, `mock`, `command`, `ledger`) require only each other and `dao.stream`, never the facade. `earth_moon_batch_core.cljc:3` requires the facade one-way.
- **Load-safe on CLJD without dylib.** `native.cljd:11-13` `available?` → `ffi.dart:129` `isAvailable()` → `ffi.dart:116-127` `_tryLoad()` catches all exceptions and returns `null` when the file is absent; the `static final _bindings` (`ffi.dart:101`) is lazy, so importing the library performs no native call.
- **Session epoch gating** `earth_moon_session.cljc`: `:surface` `:111` (`> epoch`), `:stop` `:116` (`= epoch`), `:input` `:117-123` (`= epoch` + not `:stop?`), `:tick` `:124` (`= epoch`), `:reply` `:84-86` (`= epoch req epoch state`). 1-arity `frame` at `:47-49`; `:orbit` default at `:92`. Jolt desktop confirms 1-arity `session/frame` (`earth_moon_desktop.jolt` `oracle!`) and default orbit (`EARTH_MOON_READY drag=orbit`).
- **Runner deleted.** `earth_moon_runner.cljc` absent from `src/` (glob + grep), `test/`, and `demo/` — zero live hits. (The 158 raw grep hits are entirely a frozen repo copy under `collab/ld1-lint-baseline/`, not live source.)
- **`ring-darkness` single source.** Defined once at `earth_moon_scene.cljc:44-56`; consumed identically by `earth_moon.cljs:118`, `earth_moon.cljd:103`, `earth_moon_mac.cljc:60`. Identical by construction.

## 2. Dart FFI & Native Safety — PASS

- **All 8 C-ABI signatures match** `native/jolt-wgpu/src/batch/ffi.rs`:
  | Rust | Dart typedef (`ffi.dart`) |
  |---|---|
  | `abi_version() -> u32` | `_AbiVersionN` `:6` `Uint32 Function()` |
  | `last_error(*mut u8, u32) -> i64` | `_LastErrorN` `:7` |
  | `open(*const u8, u32, *mut u64) -> i64` | `_OpenN` `:8-13` |
  | `close(u64) -> i64` | `_CloseN` `:14` |
  | `attach_surface(u64, *const u8, u32) -> i64` | `_AttachN` `:15-16` |
  | `detach_surface(u64, u32) -> i64` | `_DetachN` `:17` |
  | `submit_batch(u64, *const u8, u32) -> i64` | `_SubmitN` `:18-19` |
  | `poll_facts(u64, *mut u8, u32, *mut u32) -> i64` | `_PollN` `:20-26` |
  `malloc`/`free` use `IntPtr`/`Pointer<Void>` (`:27-28`), correct for `size_t`/`void*`.
- **Memory management.** `_withBuffer` `ffi.dart:134-146`: `malloc(length==0?1:length)`, `nullptr` → `StateError`, zero-fill, `try`/`finally` `free` (`:143-145`). No pointer escapes: `open` computes the context inside the closure (`:185`); `pollFacts` copies out via `Uint8List.fromList(out.asTypedList(written.value))` (`:214`) **before** the enclosing `finally` frees; `lastError` decodes inside the buffer scope. `_copyIn` (`:148-156`) frees the input buffer after the call.
- **Lazy availability / u64 round-trip.** `_tryLoad` try/catch `:116-127`; `isAvailable` `:129`. `open` reconstructs `lo + hi*4294967296` (`:185`); values with bit 63 set wrap to negative Dart `int` but are passed back through `ffi.Uint64` typedefs bit-exact (comment `:183`), and CLJD `when-let`/`if-let` on `@handle` treat negative/zero as truthy, so round-trip is safe.
- **CLJD base64 validator equivalence** `boundary.cljc:1393-1396`: `(and (zero? (rem (count data) 4)) (re-matches #"^[A-Za-z0-9+/]*={0,2}$" data))`. Proven equivalent to `base64/text?` (`base64.cljc:18-22,33-36`): with length≡0 mod 4, 0 pads ⇒ 4k alphabet; 1 pad ⇒ 4k+3 alphabet; 2 pads ⇒ 4k+2 alphabet — exactly the strict tails; 3+ pads, interior pads, and non-alphabet chars all rejected by `={0,2}$`. The `(string? data)` guard precedes it in the same `and` chain. The single greedy `[A-Za-z0-9+/]*` avoids the per-group recursion that overflowed Dart's regex stack on the old `(?:…{4})*` pattern. Scoped `:cljd`-only; JVM/JS keep `base64/text?` (no cross-platform regression).

## 3. Web CLJS & Flutter CLJD GPU Drivers — PASS

**Web (`earth_moon.cljs`):**
- Async `:ready` gating: `open-gpu!` `:280-292` facts-writer `queueMicrotask` → `gpu-fact!` `:227-249`; `:ready` installs program then `activate!`. Adapter delivers `:ready`/`:lost`/`:closed` asynchronously (`web.cljs:280-318`).
- Single frame in flight: `render!` `:325-331` guards `(nil? (:pending @gpu*))`; `send!`/`command-done!` `:150-176` set/clear `:pending`.
- Sequence correlation: `command-fact!` `:190-225` stores `:sequence` on `:dispatched`, certifies completion by `(word/<=? issued sequence)` `:210` (completed carries no request id, matching `web.cljs:152`).
- RGBA conversion `rgba-texture` `:73-82` (`getImageData` → `Uint8Array`); resize generation advance via `surface!` `:333-347` + `batch/configure!`; missing-adapter/`:lost`/`:refused` cleanup `gpu-fact!` `:243-249` → `stop!`; Canvas2D fallback gated by `pg/gpu-available?` (`web.cljs:18-19`, `canvas-view` `:480-490`); `animating?*` reactivity `publish!` `:55-61` + `main-view`; unmount cleanup `close-host!` `:135-142` (timer, canvas listeners + `ResizeObserver.disconnect`, window listeners, input) via `dispose!`→`stop!`→`component-will-unmount`.

**Flutter (`earth_moon.cljd`):**
- Offscreen lifecycle `open-device!` `:185-192` (`native/available?` guard, `:offscreen true`); 8 MiB admission `facts-admission` `:120-125` (`:max-fact-bytes`/`:max-retained-bytes` = 8388608); 1024px cap `gpu-render!` `:243-245`; 8 ms deadline `send!` `:147` (`+ 8000` μs) loop `:170`; in-flight readback identity `send!` `:152-156` reuses `@readback*` across ticks, `gpu-render!` `:248` finishes it before replacing target; `ui.Image` dispose-on-replace/unmount/late-decode `decode-frame!` `:203-218` (`:disposed` sentinel disposes late callback) + `dispose-image!` `:196-200` + managed widget `:257-262`; software fallback `interpret!` `:269-271` + `view` `:373-378`; `LayoutBuilder` resize safety `view` `:350-356` + `surface!` epoch advance.

## 4. Zero Jolt Regression — PASS

- `earth_moon_batch.jolt` wrappers evaluate `send!`/`configure!` at call time (`put!`, `configure!`, `submit-present!`, `present-frame!`), so `with-redefs [batch/send! … batch/configure! …]` in `earth_moon_batch_test.jolt:33-34,62,75` rebinds correctly. Findings report 3 tests / 10082 assertions pass.
- All `:earth-moon/stop` emitters pass `:epoch`: `earth_moon.cljd:333`, `earth_moon.cljs:357`, `earth_moon_desktop.jolt:63`; consumer gates at `earth_moon_session.cljc:116`.

## 5. Tests & `.gitignore` — PASS

- `.gitignore:5-6` `/lib/*` + `!/lib/jolt_wgpu/` re-includes the directory so `lib/jolt_wgpu/ffi.dart` is trackable; `lib/cljd-out/` (`.gitignore:38`) and `lib/antlr/` (via `/lib/*`) stay ignored; `build/` (`.gitignore:46`) keeps the dylib path untracked. Matches findings' `git check-ignore -v`.
- `earth_moon_input_test.cljc` exercises the portable input runtime directly (scrub/orbit/tap/keyboard/clamp/wrap); `earth_moon_session_test.cljc` covers epoch gating, resize/retired-epoch, offscreen, capture, close-rejects-in-flight, async assets, mobile suspend/resume. Coverage preserved post-runner.
- `native_smoke_test.cljd:31,118` skips cleanly (`println "SKIP …"`) when unavailable; live path exercises aligned 832×800 multi-MiB readback (the regex-overflow regression) and idempotent close.

## 6. Issues

No **P0**, **P1**, or **P2** issues found.

- **P3** — `earth_moon.cljd:170` poll loop busy-spins (`gpu/poll!` + `recur`, no sleep) for up to 8 ms per command, vs Jolt's `Thread/sleep 1` (`earth_moon_batch.jolt`). Bounded, but CPU-tight on the UI isolate; acknowledged in engineer findings.
- **P3** — `earth_moon.cljd:285-303` `exchange!` does not tear down on a failed render reply, unlike Web (`earth_moon.cljs:319-320` calls `stop!`). A mid-session lost device would keep replying `:failed` each tick rather than closing. Consistent with the portable protocol's tolerance of failed renders (`mobile-suspend-and-resume` test), so not a correctness bug; worth aligning for parity.
- **P3** — `earth_moon.cljd:205-218` `decoding?` is latched `true` until the decode callback fires; if `ui/decodeImageFromPixels` ever failed to invoke its callback, `gpu-render!` would skip permanently. In practice the callback always fires; minor robustness nit.
- **P3** (pre-existing, not introduced) — `src/cljs/dao/postgraphics/web.cljs` zero-arg `defn` layouts flagged by `cljstyle`; findings verified identical to HEAD and excluded from the check.

## Verification context
Engineer findings report green JVM (104 tests/970 assertions), Shadow Node (94/899), CLJD aggregate with and without dylib, CLJD smoke with dylib, Jolt batch (10082 assertions), live Jolt full event trace, macOS windowed pixel=PASS, Flutter 800×800 pixel oracle PASS, and headless-Chrome WebGPU smoke (resize generation 1→2, unmount, Canvas2D fallback, missing-adapter cleanup). I reviewed code statically and did not re-run these suites.

VERDICT: READY-WITH-NITS
