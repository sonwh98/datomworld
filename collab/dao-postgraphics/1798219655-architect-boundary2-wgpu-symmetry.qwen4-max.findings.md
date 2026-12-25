⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
Warning: Tool "glob" requires user approval but cannot execute in non-interactive mode.
To enable automatic tool execution, use the -y flag (YOLO mode):
Example: qwen -p 'your prompt' -y

I've finished reading all the required files and the supporting evidence (host shims, Boundary 1 findings, build/test lanes, callers). One note before the blueprint: I attempted to inspect the pinned ClojureDart compiler sources under `~/.gitlibs` to verify generic-method type-argument support for `dart:ffi`; that read was declined (outside workspace), so the blueprint routes all generic `lookupFunction` code through a plain-Dart shim — the repo's established `lib/` + `package:datomworld_cljd/...` pattern (as used by `yang.python.antlr.parser`) — which is guaranteed to compile regardless.

---

# Architect Blueprint: Boundary 2 Two-Adapter Symmetry (`dao.nao.wgpu` → `.native` [Jolt + Flutter `dart:ffi`] & `.web`)

Branch: `feat/earth-moon-web-flutter-effect-boundary` @ `19a9a1367`. Read-only architect pass; no files modified.

## 0. Verified ground truth (what the code actually says)

| Fact | Evidence |
|---|---|
| The 8 C exports live in `native/jolt-wgpu/src/batch/ffi.rs` (not `lib.rs`, which is 46 lines of helpers). Signatures: `abi_version() -> u32`; `last_error(*mut u8, u32) -> i64`; `open(*const u8, u32, *mut u64) -> i64`; `close(u64) -> i64`; `attach_surface(u64, *const u8, u32) -> i64`; `detach_surface(u64, u32) -> i64`; `submit_batch(u64, *const u8, u32) -> i64`; `poll_facts(u64, *mut u8, u32, *mut u32) -> i64` | `batch/ffi.rs:5-49`; matches `native.jolt` `ffi/defcfn` exactly |
| `library.jolt` resolves `JOLT_WGPU_BATCH_LIBRARY` → `JOLT_WGPU_LIBRARY` → `build/native/{macos,linux}/jolt-wgpu/lib/libjolt_wgpu.{dylib,so}`. `tools/jolt-wgpu-build.sh:36-38` copies the crate artifact to **both** `lib/` and `lib/demo/`; bb demo tasks export the `lib/demo/` path | `library.jolt`, `bb.edn:40,65` |
| `pubspec.yaml` has **no `package:ffi`**. Dart SDK `>=3.7.0 <4.0.0` | `pubspec.yaml` |
| The whole shared wgpu tree is already CLJD-shaped: `boundary.cljc`, `command.cljc`, `flat_codec.cljc` use `#?(:cljd Object :cljs :default :default Exception)`; `dao.host.bytes`/`text`/`float`, `dao.stream.base64`, `dao.jing` all have `:cljd` arms; `word.cljc` is pure u32-pair arithmetic (no `bit-shift` on >32-bit values; the only `bit-shift-left` uses are small enum masks in `flat_codec.cljc:408,445`) | direct reads |
| `earth_moon_mac.cljc`, `payload.cljc`, `windowed_refusals.cljc`, `earth_moon_scene.cljc`, `earth_moon_session.cljc` are **already portable CLJC** and compile on CLJD (Boundary 1 verified). The only host seam in the packing path is `(:f32-bits config)`; `earth_moon_mac_test.cljc:26-38` already contains the ratified JVM/Node/**Dart** stand-in (`ByteData.setFloat32/getUint32`) | direct reads; Boundary 1 findings |
| `earth_moon_batch.jolt` is ~90% pure logic. Host-specific parts: `f32-bits` (Chez `scheme/eval-string`), `with-native` (`jolt.ffi`), `send!` (`Thread/sleep 1` blocking loop). Everything else (`open-device!`, `put!`, `buffer!`, `put-depth!`, `configure!`, `install-program!`, `textures!`, `write-ref!`, `submit-present!`, `readback!`, `present-frame!`, `limits`, `max-consecutive-occlusion-skips`) is host-agnostic once `send`/`configure` are parameters | direct read |
| Jolt callers pin the batch API: `earth_moon_host.jolt`, `earth_moon_scheme_assets.jolt` (`batch/with-native`), `demo/postgraphics_input.jolt` (`batch/config`, `batch/send!`, …), `demo/earth_moon_{headless,ios,android}.jolt` (`batch/with-native`, `batch/limits`). `earth_moon_batch_test.jolt` uses `with-redefs [batch/send! batch/configure!]` around `batch/submit-present!` — **var-rebinding must keep working** | grep of all `batch/*` callsites |
| Only production caller of `dao.nao.wgpu.web` is `dao.postgraphics.web` (`web.cljs:3`). `src/dev/dao/postgraphics/p2_browser.cljs` and `test/dao/nao/wgpu/web_test.cljs` also require it directly (dev harness + adapter-level test — leave untouched) | grep |
| `open_gpu_test.cljc` (portable, runs on JVM/Node/Dart) asserts `open-gpu! {:backend :webgpu/:wgpu-rs/:headless}` → `:dao.stream/not-found` on hosts without constructors. **Do not register a `:webgpu` constructor on CLJS**; register native constructors on CLJD only when the library is actually loadable | `open_gpu_test.cljc` `selection-validation-and-static-backends` |
| `/lib/` is fully gitignored; `lib/antlr/*` is generated (`bb gen:antlr`), `lib/cljd-out/` is compiler output. A committed Dart shim under `lib/` needs a gitignore negation | `.gitignore:4,34-35` |
| ClojureDart enables `:cljd` **and** `:clj` (so `#?(:clj (defmacro pipe …))` in `wgpu.cljc` is fine on CLJD); `:cljd` must be named first in shared conditionals | `dao.host.bytes` docstring |
| Verification lane commands (from Boundary 1, reuse verbatim): `cljstyle check`, `clj -M:kondo --lint`, `clj -M:test -n …`, focused shadow `compile test --config-merge`, `bb src/dev/cljd_agg.clj --only …`, `clj -M:clojuredart:cljd compile --offline datomworld.demo.earth-moon`, `dart --suppress-analytics analyze --no-fatal-warnings lib/cljd-out/…` | Boundary 1 findings |

---

## 1. Unified `dao.nao.wgpu` facade — `src/cljc/dao/nao/wgpu.cljc`

### 1.1 Reader conditionals (exact)

NS form changes only:

```clojure
(:require [dao.nao.wgpu.device :as device]
          [dao.nao.wgpu.mock :as mock]
          [dao.stream :as stream]
          [dao.stream.flow :as flow]
          #?(:jolt [dao.nao.wgpu.library :refer [library]])
          #?(:cljs [dao.nao.wgpu.web :as web])
          #?(:cljd [dao.nao.wgpu.native :as native]))
```

- **No circular requires.** `dao.nao.wgpu.web` requires `boundary`, `web.encode`, `stream`, `base64`; the new `dao.nao.wgpu.native` (CLJD) requires `batch-abi`, `boundary`, `word`, `dao.host.bytes/text`, `stream` and the Dart shim. Neither requires `dao.nao.wgpu`. The Jolt branch keeps its existing runtime `require`/`resolve` indirection unchanged.
- `#?(:clj (defmacro pipe …))` and `#?(:cljs (:require-macros …))` stay exactly as they are (CLJD reads `:clj`; macros are compile-time JVM Clojure — verified pattern).

Function arms:

```clojure
#?(:jolt (defn open-stream [options] ((native 'dao.nao.wgpu.native/open-stream) options)))
#?(:cljs (defn open-stream [options] (web/open-stream options)))
#?(:cljd (defn open-stream [options] (native/open-stream options)))

#?(:jolt (defn poll! [handle] ((native 'dao.nao.wgpu.native/poll!) handle)))
#?(:cljs (defn poll! [_handle] nil))   ; browser evidence is callback-driven; no-op for call-site symmetry
#?(:cljd (defn poll! [handle] (native/poll! handle)))

#?(:jolt (defn- create-native! [selection facts] ((native 'dao.nao.wgpu.native/create!) selection facts)))
#?(:cljd (defn- create-native! [selection facts] (native/create! selection facts)))
```

`open-gpu!` 1-arity default constructors:

```clojure
#?(:jolt (if (.exists (java.io.File. ^String library))
           {:wgpu-rs create-native! :headless create-native!}
           {})
   :cljd (if (native/available?)
           {:wgpu-rs create-native! :headless create-native!}
           {})
   :default {})
```

Everything else (`create-default-facts!`, `deposit!`, `open-with!`, `evaluate`, 2-arity `open-gpu!`, `:mock` default) is untouched. `:mock` therefore works on CLJD out of the box (`mock.cljc` is portable; `random-uuid` already compiles on CLJD via `dao.stream.ringbuffer`).

**Load-safety invariant:** requiring `dao.nao.wgpu` on CLJD must never throw when `libjolt_wgpu` is absent. `native/available?` and all shim entry points resolve/open the library **lazily inside try/catch**; no top-level FFI call in `native.cljd` or the shim. This keeps `open_gpu_test.cljc` green on the Dart lane (constructors absent → `:not-found`, exactly like Jolt CI without the dylib).

### 1.2 `dao.postgraphics.web` migration

In `src/cljs/dao/postgraphics/web.cljs`:
- `[dao.nao.wgpu.web :as batch]` → `[dao.nao.wgpu :as gpu]`
- `open-device!` body: `(batch/open-stream …)` → `(gpu/open-stream …)` (same options map; the facade CLJS arm delegates 1:1, behavior identical).
- Nothing else changes; `put-frame!`, widget, tick, XR paths untouched.
- **Leave untouched:** `src/dev/dao/postgraphics/p2_browser.cljs` (P2 dev harness, legitimately adapter-direct) and `test/dao/nao/wgpu/web_test.cljs` (adapter-level conformance). State this in the findings so the reviewer doesn't flag them as missed migrations.

### 1.3 `batch_abi.cljc` / `boundary.cljc` / `word.cljc` on CLJD

**Expected: zero edits.** All three are already CLJD-clean (catch conditionals name `:cljd Object`; `bytes`/`text`/`base64`/`jing` seams exist; `word` math is pure pair arithmetic within 64-bit Dart ints; `powers`/`u32-bytes` use `quot`/`mod`, no 32-bit overflow). The implementer must **prove** this by compiling the CLJD lane (§4.3) before touching anything. If a genuine CLJD fault appears (e.g. an `integer?` edge or `ex-info` shape), fix it with a `:cljd`-first reader conditional in place — never fork the file. `random-uuid`, `compare-and-set!`, `volatile!`, `reify` on `dao.stream` protocols are all already exercised on CLJD by Boundary 1.

---

## 2. `src/cljd/dao/nao/wgpu/native.cljd` — the `dart:ffi` adapter

### 2.1 Shape decision: monomorphic Dart shim + ClojureDart adapter

Dart's `DynamicLibrary.lookupFunction<NativeSig, DartSig>` requires **explicit generic type arguments that cannot be inferred from arguments**. The pinned ClojureDart compiler (`sonwh98/clojuredart@128b6863`) could not be verified for generic-method type-argument support from this workspace, and no `dart:ffi` precedent exists in `src/`. The repo's established escape hatch is a Dart library under `lib/` required as `package:datomworld_cljd/…` (`yang.python.antlr.parser` precedent). Therefore:

- **New committed Dart shim `lib/jolt_wgpu/ffi.dart`** — owns every generic `lookupFunction`, all `Pointer` memory, and exposes a monomorphic `Uint8List`/`int`/`String` API. Plain Dart: guaranteed to compile, `dart analyze`-clean.
- **New `src/cljd/dao/nao/wgpu/native.cljd`** — the ClojureDart adapter: a structural mirror of `native.jolt`'s `open-stream`/`poll!`/`create!` (same boundary state machine, same volatiles, same `letfn` effect loop), calling the shim instead of `jolt.ffi`.
- **`.gitignore`**: replace `/lib/` with `/lib/*` and add `!/lib/jolt_wgpu/` (keeps `lib/cljd-out/`, `lib/antlr/` ignored; re-includes only the shim directory). Two-line change, listed in scope.

This satisfies "zero new pub dependencies": **no `package:ffi`**. The shim binds libc `malloc`/`free` through `DynamicLibrary.process()` (libSystem on macOS/iOS, libc on Linux/Android, ucrtbase on Windows — all resident in a Flutter process).

### 2.2 Exact C-ABI bindings (inside `lib/jolt_wgpu/ffi.dart`)

```dart
import 'dart:ffi' as ffi;
import 'dart:io' show File, Platform;
import 'dart:typed_data';
import 'dart:convert' show utf8;

// Native signatures — 1:1 with native/jolt-wgpu/src/batch/ffi.rs
typedef _AbiVersionN = ffi.Uint32 Function();
typedef _LastErrorN  = ffi.Int64 Function(ffi.Pointer<ffi.Uint8>, ffi.Uint32);
typedef _OpenN       = ffi.Int64 Function(ffi.Pointer<ffi.Uint8>, ffi.Uint32, ffi.Pointer<ffi.Uint64>);
typedef _CloseN      = ffi.Int64 Function(ffi.Uint64);
typedef _AttachN     = ffi.Int64 Function(ffi.Uint64, ffi.Pointer<ffi.Uint8>, ffi.Uint32);
typedef _DetachN     = ffi.Int64 Function(ffi.Uint64, ffi.Uint32);
typedef _SubmitN     = ffi.Int64 Function(ffi.Uint64, ffi.Pointer<ffi.Uint8>, ffi.Uint32);
typedef _PollN       = ffi.Int64 Function(ffi.Uint64, ffi.Pointer<ffi.Uint8>, ffi.Uint32, ffi.Pointer<ffi.Uint32>);
// Dart signatures: int/Pointer replacements, e.g.
typedef _OpenD = int Function(ffi.Pointer<ffi.Uint8>, int, ffi.Pointer<ffi.Uint64>);
// … likewise for the other seven (Uint32→int, Uint64→int, Int64→int).
// libc: typedef ffi.Pointer<ffi.Void> Function(ffi.IntPtr) _MallocN;  (free: Void Function(Pointer<Void>))
```

Lookup (lazy, once, inside `try`): `_lib.lookupFunction<_AbiVersionN, int Function()>('jolt_wgpu_abi_version')`, … for all 8 symbols; `malloc`/`free` from `ffi.DynamicLibrary.process()`.

**Monomorphic public surface consumed by `native.cljd`:**

| Dart API | Semantics (mirrors `native.jolt`) |
|---|---|
| `static String resolveLibraryPath()` | `Platform.environment['JOLT_WGPU_BATCH_LIBRARY']` → `['JOLT_WGPU_LIBRARY']` → default `build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib` / `linux/…/libjolt_wgpu.so` / `windows/jolt-wgpu/jolt_wgpu.dll` (parity with `library.jolt`; both `lib/` and `lib/demo/` copies exist after `bb build:jolt-wgpu`) |
| `static bool isAvailable()` | cached try-load (path exists + `DynamicLibrary.open` + all 8 lookups succeed); never throws |
| `static int abiVersion()` | `jolt_wgpu_abi_version` |
| `static OpenResult open(Uint8List descriptor)` | `copy-in` desc → `jolt_wgpu_open` → read `out` u64 as two LE u32s → `context = lo + hi*4294967296` (same as `open-context`); `rc<0` → `detail = lastError()` |
| `static NativeResult close(int ctx)` | `jolt_wgpu_close` |
| `static NativeResult attachSurface(int ctx, Uint8List desc)` | `copy-in` → `jolt_wgpu_attach_surface` |
| `static NativeResult detachSurface(int ctx, int slot)` | `jolt_wgpu_detach_surface` |
| `static NativeResult submitBatch(int ctx, Uint8List data)` | `copy-in` → `jolt_wgpu_submit_batch`; `data == null` refusal mapping stays in `native.cljd` (`-13`/`-1`) |
| `static PollResult pollFacts(int ctx, int cap)` | alloc `cap` out + 4 written; `jolt_wgpu_poll_facts`; `rc<0` → detail; else `records = Uint8List.fromList(out.asTypedList(written))` (fresh copy — `dao.host.bytes` ownership contract), `rc` preserved (positive rc = suggested next capacity) |
| `static String lastError()` | two-call length probe (`null,0` → `n`), guard `0<=n<=4096`, alloc `n+1`, re-call, `utf8.decode` — exact mirror of `native.jolt` `last-error` |

Result classes: `NativeResult { int rc; String detail; }`, `OpenResult extends NativeResult { int context; }`, `PollResult extends NativeResult { Uint8List records; }`.

**Memory discipline (mirrors `native-buffer`/`copy-in`):** `_alloc(n)` = `malloc(max(n,1))`, null-check → throw; zero-fill via `ptr.asTypedList(n).fillRange(0, n, 0)`; copy-in via `.setAll(0, bytes)`; every allocation freed in `finally`. Copy-out always materializes a **fresh Dart-owned `Uint8List`** before `free`, so no native pointer escapes into Clojure data.

**u64 context round-trip:** Dart `int` is signed 64-bit; a `ctx` with the high bit set reads negative in Dart but round-trips bit-exact when passed back through `ffi.Uint64` (two's-complement wrap). Document; do not "fix" the sign.

### 2.3 `native.cljd` public signatures (mirror of `native.jolt`)

```clojure
(ns dao.nao.wgpu.native
  (:require ["package:datomworld_cljd/jolt_wgpu/ffi.dart" :as wgpu]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu.batch-abi :as abi]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream]))

(defn available? [] (wgpu/JoltWgpu.isAvailable))          ; facade constructor gate
(defprotocol INativeProgress (poll! [handle]))
(defn open-stream [{:keys [identity facts surfaces feature-words features backend] :as options …}])
(defn create! [selection facts])
```

`open-stream` keeps `native.jolt`'s exact structure: `abi/requested-words` → `abi/open-descriptor` → `wgpu/open` → initial `pollFacts` 4096 → ready-record check → `boundary/open` with `:synchronous-presentation? true :aligned-upload-staging? true` and per-slot `{:backings 1 :milestone :none}` for nil windows → slot zipmap `sort-by pr-str` → attach loop → the same `letfn` (`output!`/`event!`/`status!`/`records!`/`progress!`/`dispatch!`/`close-context!`/`effect!`/`turn!`) and the same `reify` of `INativeProgress` + `stream/IDaoStreamDescriptor`/`Writer`/`Closable`. Deltas only where the host differs:

- `sample-facts` → one `wgpu/pollFacts` call; `(abi/records (.records result))` (Uint8List **is** the `dao.host.bytes` host array on CLJD — no conversion).
- `submit` → `(wgpu/submitBatch ctx bytes)`; refusal branch identical (`-13` bounds / `-1`).
- `last-error`/`result` → shim `lastError()`; `abi/status-evidence` unchanged.
- `open-context` version gate `(not= 1 (wgpu/abiVersion))` → `{:rc -4 …}` identical.
- Every `(catch Exception …)` → `(catch Object …)`; `ffi/null` checks disappear (shim owns pointers).
- `create!` identical, including `(str (random-uuid))` identity and `power`/`limits` → `:not-found`.
- No `Thread/sleep`, no `require`/`resolve` at runtime (ClojureDart has no dynamic ns loading — static require only).

`facts` may be a writer or the `{:writer … :admission …}` map — same dual handling as `native.jolt` (`boundary/deposit!` vs `stream/append!`), with `catch Object`.

---

## 3. Flutter Earth/Moon rendering through `dao.nao.wgpu` → `.native`

### 3.1 Shared batch encoding — new `src/cljc/datomworld/demo/earth_moon_batch_core.cljc`

`earth_moon_batch.jolt`'s logic is portable except three seams. Move it to ns `datomworld.demo.earth-moon-batch-core` (a **new ns name**, so the Jolt override keeps its identity and all existing callers/tests stay valid):

- **Moved verbatim (pure):** `limits`, `max-consecutive-occlusion-skips`, `open-device!` (now host-neutral: `gpu/open-stream` through the facade + facts-atom writer + ready check), `put!`, `buffer!`, `put-depth!`, `configure!`, `install-program!`, `textures!`, `write-ref!`, `submit-present!`, `readback!`, `present-frame!`.
- **Parameterized seams:** every function that called `send!` takes `send` as an explicit first arg; `submit-present!`/`present-frame!` also take `configure` (used on stale reconfigure). `config`/`f32-bits` become reader-conditional in the core:

```clojure
(def f32-bits
  #?(:cljd (fn [x] (let [bd (ByteData. 4)] (.setFloat32 bd 0 x) (.getUint32 bd 0)))
     :jolt (scheme/eval-string "…existing Chez lambda…")
     :clj #(Float/floatToIntBits (float %))
     :cljs (fn [x] (let [buf (js/ArrayBuffer. 4)]
                     (aset (js/Float32Array. buf) 0 x)
                     (aget (js/Uint32Array. buf) 0)))))
(def config {:f32-bits f32-bits})
```

  (`:cljd` arm is byte-identical to the ratified stand-in in `earth_moon_mac_test.cljc:29-32`; `#?(:jolt [jolt.scheme :as scheme])` and `#?(:cljd (:import ["dart:typed_data" ByteData]))` in the ns form.)
- **`present-frame!` catch:** `(catch #?(:cljd Object :cljs :default :default Exception) e …)`.
- **Stays Jolt-only:** `with-native` (used by `earth_moon_scheme_assets`, headless/ios/android demos) and the blocking `send!` (`Thread/sleep 1`).

**`src/jolt/datomworld/demo/earth_moon_batch.jolt` becomes a thin wrapper** preserving every public signature and var:

```clojure
(def f32-bits core/f32-bits)  (def config core/config)
(def limits core/limits)      (def max-consecutive-occlusion-skips core/max-consecutive-occlusion-skips)
(def open-device! core/open-device!)
(defn send! …unchanged blocking loop…)
(defn put! [ctx id descriptor] (core/put! send! ctx id descriptor))
(defn submit-present! [ctx state lowered slices req]
  (core/submit-present! send! configure! ctx state lowered slices req))
(defn present-frame! [ctx state cache caps frame]
  (core/present-frame! send! configure! ctx state cache caps frame))
;; … likewise buffer!, put-depth!, configure!, install-program!, textures!, readback!
(defn with-native …unchanged…)
```

Because wrappers pass the **vars' current values at call time**, `earth_moon_batch_test.jolt`'s `with-redefs [batch/send! batch/configure!]` keeps working with **zero test edits**. `demo/postgraphics_input.jolt`'s `batch/config`, `batch/send!`, `batch/write-ref!` etc. all resolve unchanged.

### 3.2 `src/cljd/datomworld/demo/earth_moon.cljd` — GPU driver

Keep the Boundary-1 session/request/fact skeleton (`connection`, `exchange!`, `publish!`, `reply!`, `surface!`, input handlers, ticker) **exactly**; replace only the render interpretation and the widget child:

1. **Device lifecycle.** On `:earth-moon/open` reply-ready, build `ctx` via `core/open-device!` with `:surfaces {:main nil}` (offscreen — Flutter supplies no native window handle; this is the `SURF_HEADLESS` shape already proven by `wgpu_batch_check.jolt` and the Jolt headless demos), then `core/install-program!`. Store `ctx` + a `batch-state` atom (`{:next-req 1 …}`) in the host map. GPU open/install runs once per start, not per frame.
2. **Assets.** `read-asset!` keeps using `dao.postgraphics.flutter.texture` (`PgTexture` already carries raw `:rgba` `Uint8List` + `:width`/`:height` — no `dart:ui` software painting involved). At render time map `PgTexture` → `{:width w :height h :data-bytes (:rgba tex)}` for `core/textures!` (same shape the Jolt host feeds from `.rgba` files; procedural `mac/texture` fallback identical).
3. **Render path (per tick/input).** `interpret! :earth-moon/render`:
   - ensure metrics/depth/output configured: on metrics change call `core/put-depth!` + put `:output` `rgba8unorm` `{:render-attachment :copy-src}` texture at `[w h 1]` (mirror `earth_moon_host.jolt` offscreen branch); `:offscreen true` in batch-state.
   - `core/present-frame! send configure ctx batch-state cache limits frame` with the Flutter `send` below.
   - On `:presented`: `core/readback! send ctx w h` → tight RGBA bytes → **`ui/decodeImageFromPixels`** (RGBA8888, `w`, `h`, rowBytes `w*4`) → store `ui.Image` in a holder atom → reply `{:status :presented}`. On `:skipped`: reply `{:status :skipped}` (session already counts skips).
4. **Flutter `send` — bounded synchronous pump (no `Thread/sleep`, no unbounded spin).** Same loop shape as Jolt `send!` (append → inspect facts → `gpu/poll!` → recur) but the wait is a **wall-clock deadline** (`DateTime.now().microsecondsSinceEpoch`, budget ≈ 8 ms) instead of 5000×1 ms sleeps. `poll_facts` is a non-blocking C call; wgpu progresses on its own threads. Deadline expiry returns the facts gathered so far → `submit-present!` classifies `:skipped`, retried next tick. This keeps the whole shared core synchronous and identical across hosts while bounding main-isolate occupancy to one frame budget. (Async `Future`-pump variant is the documented evolution path if profiling shows jank — it would require splitting `submit-present!` into command-build/fact-classify halves; not needed for the demo workload, which completes in <1–2 ms on Metal.)
5. **Presentation widget.** Replace `(pg/postgraphics-widget frame-stream)` in `view` with a small managed widget: `m/CustomPaint` painting the latest `ui.Image` via `canvas.drawImage` (or `m/RawImage`), driven by the holder atom; **dispose the previous `ui.Image` when a new frame replaces it and on unmount** (`f/widget :managed` with `:dispose` on the image holder, mirroring `flutter.cljd`'s `image-holder` disposal pattern). The `frame-stream` ring and `terminal/put-frame!` can be retired from this demo's render path (the GPU reply replaces the software presentation); keep `put-frame!` only if the fallback below needs it.
6. **Headless `flutter test` / absent-library fallback.** When `(gpu/open-gpu! …)`/`native/available?` is false (CI, no dylib), the driver falls back to the **existing software path**: keep `pg/postgraphics-widget` + `terminal/put-frame!` as the `:fallback` branch selected once at open. Tests never require the dylib; `open_gpu_test`-style `:mock` admission stays available via `gpu/open-gpu! {:backend :mock}` for unit-level GPU protocol tests on Dart.
7. **Close.** `:earth-moon/close` cancels the ticker, closes the GPU device (`stream/close!` → native drain → `:closed`), disposes the held `ui.Image`, then the existing session/stream teardown. Restart (`start!` → `stop!`) rebuilds everything fresh.

### 3.3 Disposition of `src/cljd/dao/postgraphics/flutter.cljd`

**Leave untouched.** It is the general-purpose software backend used by other demos/tests (`resolve-backend-mode`, `FLUTTER_CAPABILITIES`, painter, texture pipeline). The Earth/Moon demo stops *calling* it on the GPU path but the namespace, its tests, and its other consumers are unaffected. No `dart:ui` 2D software `Canvas` rendering remains on the Earth/Moon GPU path — `dart:ui` is used only for `decodeImageFromPixels` + `drawImage` presentation of GPU-readback pixels.

---

## 4. Exact file list, public signatures & verification

### 4.1 Scoped file list for `gpt-6.2-sol` (zero edits outside)

**Add:**
1. `lib/jolt_wgpu/ffi.dart` — monomorphic dart:ffi shim (§2.2).
2. `src/cljd/dao/nao/wgpu/native.cljd` — CLJD adapter (§2.3).
3. `src/cljc/datomworld/demo/earth_moon_batch_core.cljc` — portable batch core (§3.1).
4. `test/cljd/dao/nao/wgpu/native_smoke_test.cljd` — live dylib smoke test, **skips when `native/available?` is false** (§4.4).

**Edit:**
5. `src/cljc/dao/nao/wgpu.cljc` — facade arms (§1.1).
6. `src/cljs/dao/postgraphics/web.cljs` — require + `open-device!` delegation (§1.2), two lines.
7. `src/jolt/datomworld/demo/earth_moon_batch.jolt` — thin wrapper over core, keeps `send!`/`with-native` (§3.1).
8. `src/cljd/datomworld/demo/earth_moon.cljd` — GPU driver + presentation + fallback (§3.2).
9. `.gitignore` — `/lib/` → `/lib/*` + `!/lib/jolt_wgpu/`.

**Explicitly untouched:** `native.jolt`, `library.jolt`, `web.cljs` (nao), `batch_abi/boundary/word/command/flat_codec/ledger/mock/device` (unless the CLJD compile proves a real fault — then minimal `:cljd`-first fix in place), `flutter.cljd`, `earth_moon_mac.cljc`, `earth_moon_session.cljc`, `p2_browser.cljs`, `web_test.cljs`, `earth_moon_batch_test.jolt`, `pubspec.yaml` (no new deps), all Rust.

### 4.2 Public signatures (new/changed only)

- `dao.nao.wgpu`: `open-stream [options]` (jolt/cljs/cljd), `poll! [handle]` (jolt/cljd real, cljs no-op), `open-gpu!` unchanged signatures; CLJD constructors gated on `native/available?`.
- `dao.nao.wgpu.native` (CLJD): `available? []`, `INativeProgress (poll! [handle])`, `open-stream [{:keys [identity facts surfaces feature-words features backend] :as options}]`, `create! [selection facts]` — identical option/result shapes to `native.jolt`.
- `datomworld.demo.earth-moon-batch-core`: `f32-bits`, `config`, `limits`, `max-consecutive-occlusion-skips`, `open-device! [window]`, `put! [send ctx id descriptor]`, `buffer! [send ctx state key usage data]`, `put-depth! [send ctx extent]`, `configure! [send ctx state metrics]`, `install-program! [send ctx]`, `textures! [send ctx state assets]`, `write-ref! [refs id]`, `submit-present! [send configure ctx state lowered slices req]`, `readback! [send ctx width height]`, `present-frame! [send configure ctx state cache caps frame]`.
- `datomworld.demo.earth-moon-batch` (Jolt): **all existing signatures preserved** (delegation).
- Shim: `JoltWgpu.resolveLibraryPath/isAvailable/abiVersion/open/close/attachSurface/detachSurface/submitBatch/pollFacts/lastError` (§2.2 table).

### 4.3 Verification commands (exact lanes)

```sh
# format + lint (all touched Clojure files)
cljstyle check src/cljc/dao/nao/wgpu.cljc src/cljs/dao/postgraphics/web.cljs \
  src/cljc/datomworld/demo/earth_moon_batch_core.cljc \
  src/jolt/datomworld/demo/earth_moon_batch.jolt src/cljd/dao/nao/wgpu/native.cljd \
  src/cljd/datomworld/demo/earth_moon.cljd
clj -M:kondo --lint <same files>

# JVM: facade + batch-abi + boundary + session + mac suites
clj -M:test -n dao.nao.wgpu.open-gpu-test -n dao.nao.wgpu.batch-abi-test \
  -n dao.nao.wgpu.boundary-test -n datomworld.demo.earth-moon-session-test \
  -n datomworld.demo.earth-moon-mac-test

# Node: focused shadow build preloading the web host (Boundary-1 pattern)
clj -M:cljs -m shadow.cljs.devtools.cli compile test --config-merge \
  '{:ns-regexp "^dao[.]nao[.]wgpu[.](open-gpu|web)-test$", :devtools {:preloads [datomworld.demo.earth-moon]}, :output-to "target/boundary2-tests.js"}'

# Dart: aggregated lane — proves the shared tree + facade compile on CLJD without the dylib
bb src/dev/cljd_agg.clj --only dao.nao.wgpu.open-gpu-test,datomworld.demo.earth-moon-session-test,datomworld.demo.earth-moon-mac-test
# Dart demo compile + generated-Dart analysis
clj -M:clojuredart:cljd compile --offline datomworld.demo.earth-moon
dart --suppress-analytics analyze --no-fatal-warnings lib/cljd-out/datomworld/demo/earth-moon.dart
dart --suppress-analytics analyze lib/jolt_wgpu/ffi.dart

# Jolt regression: batch test (with-redefs must still bite) + live batch check
. build/tools/jolt-env.sh
"$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test test/datomworld/demo/earth_moon_batch_test.jolt
JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/demo/libjolt_wgpu.dylib" \
  "$JOLT_HOME/bin/jolt" -Srepro -M:jolt test/dao/nao/wgpu_batch_check.jolt
# Jolt demo regression (wrapper must not change behavior)
bb demo:earth-moon-mac --frames 120 --auto-close
```

(Use the Boundary-1 proxy-unset env prefix for Flutter lanes if the sandbox requires it.)

### 4.4 Live macOS Dart smoke test (real `libjolt_wgpu.dylib`)

Prereq: `bb build:jolt-wgpu`. `test/cljd/dao/nao/wgpu/native_smoke_test.cljd` (guarded skip when `(native/available?)` false):
1. `gpu/open-gpu! {:backend :wgpu-rs}` → `:dao.stream/ok`; drain facts cursor → `:dao.nao.wgpu/ready` with real adapter name.
2. Append a 4-byte buffer put (`"AQIDBA=="`) → `:dao.stream/ok`; `gpu/poll!` until `:submitted`/`:completed`.
3. Offscreen surface `{:main nil}` configure + render-attachment pass + `:dao.nao.wgpu/readback` → `:readback-ready` with non-zero RGBA payload; assert base64 length = `w*h*4` after de-padding (mirror `wgpu_batch_check.jolt`).
4. `stream/close!` → `:closed`; re-close idempotent.

Run: `JOLT_WGPU_LIBRARY="$PWD/build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib" bb src/dev/cljd_agg.clj --only dao.nao.wgpu.native-smoke-test` (Flutter desktop test binding needs loopback access, per Boundary-1 note). Then the end-to-end pixel gate: run the Flutter demo (`clj -M:clojuredart:cljd compile --offline datomworld.demo.earth-moon` + `flutter run -d macos`), capture a frame, and judge it with the **existing portable oracle** `session/capture-oracle` (`mac/pixel-oracle` hemisphere lit/shadow + texture-tint) against the readback bytes — the same oracle the Jolt headless gate uses, so Flutter pixel evidence is directly comparable.

### 4.5 Top risks / gotchas

1. **ClojureDart generic-method limitation** — the reason for the Dart shim. Do not attempt `(.lookupFunction lib "sym")` without type args in CLJD; it cannot infer `NativeFunction` signatures. If the implementer verifies the pinned compiler supports explicit type args, the shim may be inlined later — not in this scope.
2. **Main-isolate blocking** — bounded 8 ms deadline pump (§3.2.4); never port `Thread/sleep`. Readback of an 800×800 frame is ~2.5 MB base64 through the fact ring: keep `:max-fact-bytes` ≥ padded size (default 131072 is **too small** for full-frame readback facts — the demo must either raise admission via `:facts` override or read back at capture resolution only; note `boundary/limit-readback` clamps readback to admission, so size the override deliberately, e.g. 4 MiB facts for 800×800).
3. **macOS library loading** — `DynamicLibrary.open` needs a readable, signed-or-unsigned-but-local dylib; Flutter macOS sandbox (App Store entitlements) can block arbitrary dylib paths — the demo runs unsandboxed debug. rpath is irrelevant (absolute path open). `DynamicLibrary.process()` will **not** find `jolt_wgpu_*` unless the dylib is already loaded — do not use it as the primary resolver, only for libc `malloc`/`free`.
4. **u64 ctx sign** — negative Dart ints for high-bit handles round-trip correctly through `Uint64`; don't assert `pos?`.
5. **`f32-bits` NaN** — Dart `setFloat32` NaN payload may differ from Chez canonical `0x7fc00000`; the scene never emits NaN (ratified by the mac-test stand-in), but if a future draw does, add the `isNaN → 0x7fc00000` guard in the `:cljd` arm only.
6. **`with-redefs` var capture** — wrappers must pass `send!`/`configure!` as values *at call time*; never `(def submit-present! core/submit-present!)` with an internal core `send!`, which would silently break `earth_moon_batch_test.jolt`.
7. **CLJD load-safety** — no top-level FFI in `native.cljd`/shim; `available?` cached try/catch. Otherwise every Dart test requiring `dao.nao.wgpu` dies in CI without the dylib.
8. **Reader-conditional ordering** — `:cljd` first everywhere (CLJD also reads `:clj`); the core's `f32-bits` must name `:cljd` before `:clj`.
9. **Fact admission for readback** (see 2) and **`ui.Image` disposal** — leak one image per frame and the demo exhausts GPU memory in minutes; dispose-on-replace + dispose-on-unmount are mandatory.
10. **Gitignore negation mechanics** — `/lib/*` + `!/lib/jolt_wgpu/` (directory re-inclusion) is required; a bare `!lib/jolt_wgpu/ffi.dart` under `/lib/` will not work because the parent dir is excluded.

### Open items (owner decisions, none blocking)

- **OQ-1:** Default Dart library path parity — blueprint follows `library.jolt` (`lib/`, not `lib/demo/`); both exist post-build. Confirm no preference for the demo image.
- **OQ-2:** Readback admission sizing for full-frame Flutter capture (raise `:facts` override vs capture-only readback) — implementer picks per §4.5.2 and records the chosen budget in findings.
- **OQ-3:** Whether `demo:p2-chrome`/`p2_browser.cljs` should later migrate to the facade too (out of scope here; adapter-direct is legitimate for a conformance harness).

**Verdict:** READY-FOR-IMPLEMENTATION. The shared boundary/ABI/word tree needs no speculative edits; the two-adapter symmetry is achieved with one facade file, one CLJD adapter + Dart shim, one portable batch core, and surgical demo/driver edits — with every existing Jolt caller and test preserved by construction.
