⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
I've read the prompt and every required file directly, plus the supporting code needed to make the blueprint exact (`batch.rs` ABI semantics, `earth_moon_host.jolt`, `earth_moon_batch.jolt`, the CLJS/CLJD drivers, `bytes.cljc`, `dependency_test.clj`, the test lanes in `bb.edn`/`jolt_j2_lane.clj`, and the asset converter). Below is the complete blueprint. No files were modified.

---

# Architect Blueprint — JVM Clojure (`:clj`) `dao.nao.wgpu.native` FFI & Earth/Moon JVM Demo

**Role:** Lead System Architect (read-only). **Target:** add JVM Clojure as the third `dao.nao.wgpu.native` consumer (alongside Jolt `jolt.ffi` and CLJD `dart:ffi`) plus a runnable JVM Earth/Moon demo on the identical two-stage effect architecture.

## 0. Verified ground truth (load-bearing facts)

| Fact | Evidence |
|---|---|
| **Jolt enables BOTH `:jolt` and `:clj`** reader features | `src/cljc/dao/host/bytes.cljc` `bytes?` has only `:cljd`/`:clj`/`:cljs` arms (no `:jolt`, no `:default`) yet is required by `src/jolt/dao/nao/wgpu/native.jolt`. It can only work on Jolt if `:clj` is active. `dao/stream/codec.cljc` comments confirm `:cljd`-first ordering and use `java.lang.Long` under `:jolt`. |
| **CLJD enables BOTH `:cljd` and `:clj`** | Documented in `bytes.cljc`, `number.cljc`, `float.cljc`, `codec.cljc`: "Every reader conditional names `:cljd` first, because the ClojureDart build also reads `:clj`." |
| **Feature sets** | JVM `#{:clj}` · CLJS `#{:cljs}` · CLJD `#{:cljd :clj}` · Jolt `#{:jolt :clj}` (each plus `:default`). |
| **`open_gpu_test` runs on JVM, NOT Jolt** | `bb test:clj` = `clojure -M:test -e :slow`; cognitect test-runner scans all of `test/` for `-test$` ns → picks up `test/dao/nao/wgpu/open_gpu_test.cljc`. The Jolt lane (`src/dev/jolt_j2_lane.clj`) scans only `dao/postgraphics` (+ core dirs), never `dao/nao`. |
| **The test contract that constrains `open-gpu!`** | `open_gpu_test.cljc` `selection-validation-and-static-backends` asserts `(= :dao.stream/not-found (wgpu/open-gpu! {:backend b}))` for `:webgpu :wgpu-rs :headless`. On JVM this MUST stay `:not-found` even when the dylib exists. |
| **8-symbol C ABI** (`native/jolt-wgpu/src/batch/ffi.rs` + `batch.rs`) | `abi_version()→u32`; `last_error(*mut u8,u32)→i64`; `open(*const u8,u32,*mut u64)→i64`; `close(u64)→i64`; `attach_surface(u64,*const u8,u32)→i64`; `detach_surface(u64,u32)→i64`; `submit_batch(u64,*const u8,u32)→i64`; `poll_facts(u64,*mut u8,u32,*mut u32)→i64`. `ABI_VERSION=1`, `OPEN_DESCRIPTOR=24`, `ERROR_CAP=4096`. |
| **rc codes** | `0 OK`, `-1 INVALID_ARGUMENT`, `-2 INVALID_CONTEXT`, `-3 CLOSED`, `-4 BAD_VERSION`, `-5 REFUSED`, `-6 CAPACITY`, `-7 UNAVAILABLE`, `-8 ACCEPTANCE_UNKNOWN`, `-9 LOST`, `-10 BUSY`, `-11 OUTDATED`, `-12 UNSUPPORTED`, `-13 LIMIT`, `-99 PANIC`. |
| **`poll_facts` semantics** | Returns `0` when nothing pending, else the **required length of the first record that did not fit**; a short buffer copies nothing of that record and consumes no fact. `written` = bytes actually copied. Drives the `(max 4096 rc)` capacity growth in `progress!`. |
| **`last_error` two-call protocol** | `cap==0` measures (returns byte length); then allocate `n+1`, call with that buffer, read `n` bytes, UTF-8 decode. |
| **Windowed surfaces need owner/main thread; offscreen does not** | `batch.rs` `attach_surface` kind 2 calls `surface::main_thread()`. Kind 1 (offscreen, `surfaces {:main nil}`) has no thread constraint → the JVM demo renders **offscreen + readback + Swing blit**, avoiding all AppKit/`-XstartOnFirstThread` friction (exactly the CLJD approach). |
| **Assets** | `tools/convert-earth-moon-assets.sh` → `build/assets/earth_1024.rgba` (1024×512), `build/assets/moon_512.rgba` (512×256), top-first straight RGBA8 α=255. Ring always procedural. |
| **JNA cached** | `~/.m2/repository/net/java/dev/jna/jna/5.16.0`; `mise.toml` `java=["21","17"]` (21 active). |
| **`dependency_test.clj` static guard** | `test/dao/nao/wgpu/dependency_test.clj` reads each `dao.nao.wgpu.*` ns with `{:read-cond :allow :features #{target}}` for `:clj/:cljs/:cljd/:jolt` and forbids any closure edge into `dao.postgraphics|yang|dao.gui|yin.vm|dao.nao.(inference|vllm)`, and forbids cycles. New `:clj` code must keep that closure clean. |

---

## 1. JVM FFI mechanism (`deps.edn` & JDK 17/21)

### Evaluation

| Mechanism | JDK 17 | JDK 21 | `bb test:clj` / CI friction | Verdict |
|---|---|---|---|---|
| **JNA 5.16.0** | ✅ works | ✅ works (no flags) | Zero: pure Maven jar, already cached; no native glue to compile; loads lazily | **RECOMMENDED** |
| JDK FFM (`java.lang.foreign`) | ❌ **absent** (API lands 22) | ⚠️ preview → needs `--enable-preview --release 21` | Breaks the shared `java=["21","17"]` lane: cannot compile/run on 17; preview flags pollute every JVM alias | Rejected |
| JNI | ✅ | ✅ | Requires a compiled C glue shim per platform + `System/loadLibrary`; defeats "prebuilt dylib only" | Rejected |

FFM is disqualified outright because the toolchain pins **both** 21 and 17 and FFM does not exist on 17. JNA is the cleanest zero-friction path and mirrors the dynamic-symbol lookup style of `jolt.ffi`/`dart:ffi`.

### Placement: **top-level `:deps`** (not an alias)

Decisive reason: the new `test/dao/nao/wgpu/native_clj_smoke_test.clj` is **auto-discovered** by `clj -M:test` (cognitect test-runner). If JNA lived in an alias not composed into `:test`, that test namespace would fail to load in the default lane. Top-level JNA guarantees every JVM lane (test, demo, server, CI) can load the native namespace with no alias composition. JNA on the classpath is inert until used (no native init at class-load).

**Exact `deps.edn` edit** — add one entry to the top-level `:deps` map (e.g. after `org.clojure/data.json`):

```clojure
net.java.dev.jna/jna {:mvn/version "5.16.0"}
```

No alias, no `:jvm-opts`, no `--enable-preview`. The `:jolt` alias uses `:replace-deps {}` so JNA never leaks into Jolt; `:cljs`/`:cljd` lanes never read the `:clj` arm.

### Load-safety contract (two independent guarantees)

1. **`native.clj` is load-safe with the dylib absent:** the ns may `(:import ...)` JNA classes (pure class imports — does **not** load `libjolt_wgpu`), but performs **zero top-level FFI calls**. All `NativeLibrary`/`Function` lookups live inside a memoized lazy thunk guarded by `try/catch`; `available?` forces it and returns a boolean.
2. **`dao.nao.wgpu` is load-safe even if JNA/native is unavailable:** the `:clj` arms use the **same lazy `require`+`resolve` pattern as `:jolt`** (§2), so loading `wgpu.cljc` never hard-loads `native.clj`. Only an actual native call requires it.

---

## 2. `src/cljc/dao/nao/wgpu.cljc` reader-conditional ordering (CRITICAL)

### The hazard

Because **CLJD = `#{:cljd :clj}`** and **Jolt = `#{:jolt :clj}`**, a *standalone* `#?(:clj [dao.nao.wgpu.native :as native])` require form **would be read by both CLJD and Jolt**, dragging the JVM JNA namespace into Dart/Scheme builds. Likewise a `:clj` function arm placed before `:cljd`/`:jolt` in a shared `#?` would be stolen by them. **Rule: in every mixed-host `#?`, `:jolt` and `:cljd` must precede `:clj`.** Canonical total order: **`:jolt → :cljd → :clj → :cljs → :default`** (`:jolt`/`:cljd` relative order is immaterial since neither host enables the other's feature; both must beat `:clj`).

### 2a. `(:require ...)` — consolidate host requires into ONE `#?`

Replace the three separate forms

```clojure
#?(:jolt [dao.nao.wgpu.library :refer [library]])
#?(:cljs [dao.nao.wgpu.web :as web])
#?(:cljd [dao.nao.wgpu.native :as native])
```

with a single ordered conditional. **Recommended (lazy `:clj`, mirrors Jolt): omit a `:clj` native require entirely** — the `:clj` function arms resolve it lazily, so `wgpu.cljc` never hard-loads JNA:

```clojure
(:require [dao.nao.wgpu.device :as device]
          [dao.nao.wgpu.mock :as mock]
          [dao.stream :as stream]
          [dao.stream.flow :as flow]
          #?(:jolt [dao.nao.wgpu.library :refer [library]]
             :cljd [dao.nao.wgpu.native :as native]
             :cljs [dao.nao.wgpu.web :as web]))
```

- JVM `#{:clj}`: no branch matches → no native require at load (lazy arms handle it). ✅ load-safe without JNA.
- CLJD `#{:cljd :clj}`: `:cljd` wins → Dart native. ✅ never reads JVM arm.
- Jolt `#{:jolt :clj}`: `:jolt` wins → `library`. ✅ never reads JVM arm.
- CLJS `#{:cljs}`: `:cljs` wins → web. ✅

> If an **eager** `:clj` require is preferred instead, the single form must be `#?(:jolt [library] :cljd [native] :clj [dao.nao.wgpu.native :as native] :cljs [web])` — `:clj` strictly after `:cljd`, and JNA must then be top-level (it is). The lazy form is recommended because it preserves load-safety "when JNA isn't loaded" and matches the proven Jolt pattern. **Never** add a separate `#?(:clj ...)` require form.

### 2b. `open-stream`, `poll!`, `create-native!` — add `:clj` arms via a lazy resolver

Add a `:clj` resolver twin of the existing `:jolt` one, and `:clj` arms ordered after `:jolt`/`:cljd`:

```clojure
#?(:jolt
   (defn- native [entry] (require 'dao.nao.wgpu.native) (resolve entry)))

#?(:clj
   (defn- native-clj [entry] (require 'dao.nao.wgpu.native) (resolve entry)))

#?(:jolt (defn open-stream [options] ((native 'dao.nao.wgpu.native/open-stream) options)))
#?(:cljs (defn open-stream [options] (web/open-stream options)))
#?(:cljd (defn open-stream [options] (native/open-stream options)))
#?(:clj  (defn open-stream [options] ((native-clj 'dao.nao.wgpu.native/open-stream) options)))

#?(:jolt (defn poll! [handle] ((native 'dao.nao.wgpu.native/poll!) handle)))
#?(:cljs (defn poll! [_handle] nil))
#?(:cljd (defn poll! [handle] (native/poll! handle)))
#?(:clj  (defn poll! [handle] ((native-clj 'dao.nao.wgpu.native/poll!) handle)))

#?(:jolt (defn- create-native! [selection facts] ((native 'dao.nao.wgpu.native/create!) selection facts)))
#?(:cljd (defn- create-native! [selection facts] (native/create! selection facts)))
#?(:clj  (defn- create-native! [selection facts] ((native-clj 'dao.nao.wgpu.native/create!) selection facts)))
```

Each `#?` is independent; on JVM only the `:clj` arm is read, on CLJD only `:cljd`, on Jolt only `:jolt`. The lazy resolver means `open-stream`/`poll!`/`create-native!` only touch JNA when actually invoked.

### 2c. `open-gpu!` — **JVM default constructors stay `{}`** (the test-preserving decision)

```clojure
([selection]
 (open-gpu! selection
            #?(:jolt (if (.exists (java.io.File. ^String library))
                       {:wgpu-rs create-native! :headless create-native!} {})
               :cljd (if (native/available?)
                       {:wgpu-rs create-native! :headless create-native!} {})
               :clj {}          ;; <-- JVM: no auto-native registration
               :default {})))
```

**Why `{}` and not `(if (native-clj-available?) {...} {})`:** `open_gpu_test.cljc` runs under `clj -M:test` and asserts `:not-found` for `:wgpu-rs`/`:headless`. Auto-registering native on JVM would return `:ok` in any dev checkout where `build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib` exists, **breaking that test**. Jolt can auto-register safely because the Jolt lane never runs `open_gpu_test`. Keeping JVM `{}` makes the test green **whether or not the dylib exists** — strictly stronger than the "green when absent" requirement.

The native path is still fully reachable on JVM:
- The demo and `batch-core/open-device!` call **`gpu/open-stream` directly** (not `open-gpu!`) — this is already how CLJD/Jolt drive the scene.
- The smoke test uses `open-stream` directly (mirroring `native_smoke_test.cljd`'s second half).
- Callers wanting `open-gpu!` can pass explicit constructors `{:wgpu-rs create-native! :headless create-native!}` (the `:clj` `create-native!` arm exists for this).

### 2d. Static proof

`dependency_test.clj` reads `wgpu.cljc` with `:features #{:clj}` → sees no native require (lazy) → closure unchanged; with `#{:cljd}`/`#{:jolt}` → picks `:cljd`/`:jolt` arms exactly as today. `native.clj`'s own closure (`bytes`, `text`, `batch-abi`, `boundary`, `word`, `stream`, JNA imports) contains **no** forbidden prefix (`dao.postgraphics|yang|dao.gui|yin.vm|...`) and no cycle. Run `clj -M:test -n dao.nao.wgpu.dependency-test` to verify all four targets.

---

## 3. `src/clj/dao/nao/wgpu/native.clj` (new)

A JVM JNA effect handler that is a **structural mirror of `native.jolt`/`native.cljd`**: same `open-stream` letfn machine, same `boundary`/`batch-abi`/`word`/`stream` reuse, only the transport calls differ.

### 3a. Namespace, imports, path resolution, lazy bindings

```clojure
(ns dao.nao.wgpu.native
  "JVM JNA effect handler for the native WGPU command and fact transport."
  (:require [dao.host.bytes :as bytes]
            [dao.host.text :as text]
            [dao.nao.wgpu.batch-abi :as abi]
            [dao.nao.wgpu.boundary :as boundary]
            [dao.nao.wgpu.word :as word]
            [dao.stream :as stream])
  (:import (com.sun.jna Function Memory NativeLibrary Pointer)
           (java.io File)))

(defn- library-path []
  (or (System/getenv "JOLT_WGPU_BATCH_LIBRARY")
      (System/getenv "JOLT_WGPU_LIBRARY")
      (let [os (str/lower-case (or (System/getProperty "os.name") ""))
            base (str (System/getProperty "user.dir") "/build/native/")]
        (cond
          (str/includes? os "mac")     (str base "macos/jolt-wgpu/lib/libjolt_wgpu.dylib")
          (str/includes? os "windows") (str base "windows/jolt-wgpu/jolt_wgpu.dll")
          :else                        (str base "linux/jolt-wgpu/lib/libjolt_wgpu.so")))))
```

> Path mirrors `ffi.dart` `resolveLibraryPath` exactly (note Windows has **no `lib/`** segment and is named `jolt_wgpu.dll`); `library.jolt` is Jolt-only (`src/jolt` not on the JVM `:paths`), so JVM keeps its own resolver. Requires `[clojure.string :as str]` in the ns form.

```clojure
;; Zero top-level FFI. Memoized lazy load; any failure => unavailable.
(def ^:private bindings*
  (delay
    (try
      (let [path (library-path)]
        (when (.isFile (File. ^String path))
          (let [lib (NativeLibrary/getInstance path)]
            {:version (.getFunction lib "jolt_wgpu_abi_version")
             :error   (.getFunction lib "jolt_wgpu_last_error")
             :open    (.getFunction lib "jolt_wgpu_open")
             :close   (.getFunction lib "jolt_wgpu_close")
             :attach  (.getFunction lib "jolt_wgpu_attach_surface")
             :detach  (.getFunction lib "jolt_wgpu_detach_surface")
             :submit  (.getFunction lib "jolt_wgpu_submit_batch")
             :poll    (.getFunction lib "jolt_wgpu_poll_facts")})))
      (catch Throwable _ nil))))

(defn available? [] (some? @bindings*))
(defn- native-fn [k] (or (get @bindings* k)
                         (throw (ex-info "Native WGPU library unavailable" {:fn k}))))
```

### 3b. The 8 JNA binding signatures

JNA `Function.invoke*` maps Java primitives to C widths. **`u64`↔`long` is bit-exact** (two's-complement sign bit round-trips; the context handle is never interpreted as a magnitude, only passed back). **`u32`↔`int`** is bit-exact for the small capacities/slots/lengths used. **`i64` return ↔ `invokeLong`**.

| C symbol | C signature | JNA call | Java shapes |
|---|---|---|---|
| `abi_version` | `()→u32` | `(.invokeInt f (object-array 0))` | → `int` (==1) |
| `last_error` | `(*mut u8,u32)→i64` | `(.invokeLong f (object-array [out (int cap)]))` | `out` `Pointer`/`Pointer/NULL`, `cap` int → long |
| `open` | `(*const u8,u32,*mut u64)→i64` | `(.invokeLong f (object-array [desc (int len) out]))` | `desc`,`out` `Memory` → long |
| `close` | `(u64)→i64` | `(.invokeLong f (object-array [(long ctx)]))` | ctx long → long |
| `attach_surface` | `(u64,*const u8,u32)→i64` | `(.invokeLong f (object-array [(long ctx) desc (int len)]))` | → long |
| `detach_surface` | `(u64,u32)→i64` | `(.invokeLong f (object-array [(long ctx) (int slot)]))` | → long |
| `submit_batch` | `(u64,*const u8,u32)→i64` | `(.invokeLong f (object-array [(long ctx) data (int len)]))` | → long |
| `poll_facts` | `(u64,*mut u8,u32,*mut u32)→i64` | `(.invokeLong f (object-array [(long ctx) out (int cap) written]))` | → long |

### 3c. Memory helpers (alloc/free, copy-in, read-out)

```clojure
(defn- with-buffer [n f]
  (let [m (Memory. (long (max n 1)))]
    (try (.clear m) (f m) (finally (.close m)))))   ; Memory/close frees the peer deterministically

(defn- copy-in [data f]
  (let [n (bytes/length data)]
    (with-buffer n (fn [p] (.write p 0 ^bytes data 0 n) (f p n)))))

(defn- last-error []
  (let [n (.invokeLong (native-fn :error) (object-array [Pointer/NULL (int 0)]))]
    (if (<= 0 n 4096)
      (with-buffer (inc n)
        (fn [p]
          (.invokeLong (native-fn :error) (object-array [p (int (inc n))]))
          (text/utf8-decode (.getByteArray p 0 n))))
      "Native diagnostic unavailable")))

(defn- result [rc] (cond-> {:rc rc} (neg? rc) (assoc :detail (last-error))))
```

> `Memory.getByteArray` returns a JVM `byte[]` — already a `dao.host.bytes` host array, so it feeds `abi/records`, `abi/uint`, `abi/pair`, `text/utf8-decode` directly. `bytes/get` is unsigned (`bit-and 0xff`). `Memory/close()` (JNA 5.16 `Closeable`) frees deterministically; GC `Cleaner` is the backstop. **Gotcha to confirm against the cached jar:** `Memory.close()` exists in 5.16; if a future pin removes it, fall back to explicit `Native/free`-style disposal.

### 3d. Transport operations

```clojure
(defn- open-context [words]
  (if (not= 1 (.invokeInt (native-fn :version) (object-array 0)))
    {:rc -4 :detail "Unsupported native WGPU ABI"}
    (with-buffer 8
      (fn [out]
        (let [rc (copy-in (abi/open-descriptor words)
                          (fn [p n] (.invokeLong (native-fn :open) (object-array [p (int n) out]))))]
          (if (neg? rc)
            (result rc)
            {:rc rc :context (.getLong out 0)}))))))   ; u64 bit-exact as long

(defn- sample-facts [ctx capacity]
  (with-buffer 4
    (fn [written]
      (with-buffer capacity
        (fn [out]
          (let [rc (.invokeLong (native-fn :poll)
                                (object-array [(long ctx) out (int capacity) written]))]
            (if (neg? rc)
              (result rc)
              (let [n (.getInt written 0)]
                {:rc rc :records (abi/records (.getByteArray out 0 n))}))))))))

(defn- submit [ctx {:keys [bytes refusal]}]
  (if bytes
    (result (copy-in bytes (fn [p n] (.invokeLong (native-fn :submit) (object-array [(long ctx) p (int n)])))))
    {:rc (if (= refusal :bounds) -13 -1) :detail (name refusal)}))

(defn- c-close [ctx] (result (.invokeLong (native-fn :close) (object-array [(long ctx)]))))
(defn- c-attach [ctx data] (copy-in data (fn [p n] (result (.invokeLong (native-fn :attach) (object-array [(long ctx) p (int n)]))))))
(defn- c-detach [ctx slot] (result (.invokeLong (native-fn :detach) (object-array [(long ctx) (int slot)]))))
```

### 3e. `INativeProgress`, `open-stream`, `create!`

These are **verbatim mirrors** of `native.cljd`/`native.jolt` with the transport calls swapped to §3d. The protocol and the full letfn machine (`output!`, `event!`, `status!`, `records!`, `progress!`, `dispatch!`, `close-context!`, `effect!`, `turn!`), the `boundary/open` options (`:synchronous-presentation? true :aligned-upload-staging? true`), slot zipmap, capacity growth `(max 4096 rc)`, and the `reify` of `INativeProgress`/`IDaoStreamDescriptor`/`IDaoStreamWriter`/`IDaoStreamClosable` are identical. Key substitutions:

```clojure
(defprotocol INativeProgress
  (poll! [handle] "Give native execution one bounded progress turn."))

(defn open-stream
  [{:keys [identity facts surfaces feature-words features backend] :as options
    :or {surfaces {} backend :wgpu-rs}}]
  ;; ... identical cond guards (nil words / >255 surfaces / invalid window) ...
  ;; open-context words ; sample-facts context 4096 ; boundary/open ...
  ;; letfn machine identical to native.cljd, except:
  ;;   submit  -> §3d submit
  ;;   close   -> (c-close ctx)
  ;;   attach  -> (c-attach context data)
  ;;   detach  -> (c-detach @handle (get slots (second scope)))
  ;;   catch Object _  -> catch Exception _   (JVM)
  ;; reify INativeProgress (poll! [_] (turn!)) + stream protocols (unchanged)
  ...)

(defn create!
  [{:keys [budgets power limits] :as selection} facts]
  ;; identical to native.cljd/create!: refuse power/limits, else open-stream
  ;; with budgets pair-normalized via word/pair? / word/from-number,
  ;; :identity (str (random-uuid)), :facts facts, :admission (:admission facts).
  ...)
```

The only JVM-specific catch clause change: `native.cljd` uses `(catch Object _ false)` in `output!`; JVM uses `(catch Exception _ false)`. Everything else (state machine, evidence reduction via `abi/evidence`/`abi/status-evidence`, `boundary/event`, `boundary/append-command!`, destruction/teardown evidence) is shared portable code already proven on Jolt/CLJD.

---

## 4. JVM Earth/Moon demo — `src/clj/datomworld/demo/earth_moon_jvm.clj` + `bb demo:earth-moon-jvm`

### 4a. Architecture (identical two-stage boundaries)

- **Boundary 1:** `earth_moon_session.cljc` + cap-64 `requests`/`facts` ringbuffers (`dao.stream.ringbuffer/create!`), `session/reader`, `session/emit!`, `session/drain!`, `session/request`, `session/frame`, `session/capture-oracle`, `session/close-input!`. The portable input runtime (`earth_moon_input.cljc` → `dao.gui.event`) is driven by `session/drain!` exactly as on CLJD/Jolt.
- **Boundary 2:** `earth_moon_batch_core.cljc` (`open-device!`, `install-program!`, `textures!`, `configure!`, `present-frame!`, `finish-frame!`, `readback!`, `put-depth!`, `put!`) → `dao.nao.wgpu/open-stream`+`poll!` → `dao.nao.wgpu.native` (§3) → `libjolt_wgpu` → wgpu 31.0.1. **Offscreen** surface `{:main nil}` in both modes.

The host driver is a JVM adaptation of `src/cljd/datomworld/demo/earth_moon.cljd` (offscreen+readback) and `src/jolt/datomworld/demo/earth_moon_host.jolt` (connection/exchange/interpret). Reuse verbatim: `connection`, `publish!`, `reply!`, `asset-reply!`, `exchange!`, `surface!`, `stop!`, `render!`, `tick!`, `input!` (they are host-agnostic). Only `interpret!`, `send!`, `open-device!`, asset reading, and presentation differ.

### 4b. `send!` (request-correlated poll loop, CLJD-shaped)

```clojure
(defn- now-us [] (quot (System/nanoTime) 1000))

(defn- send!
  ([ctx command] (send! ctx command nil))
  ([{:keys [device facts request* readback*]} command {:keys [allow-occluded allow-stale]}]
   (let [deadline (+ (now-us) 8000)
         op (:dao.nao.wgpu/op command)
         readback? (= op :dao.nao.wgpu/readback)
         expected (if readback? :dao.nao.wgpu/readback-ready :dao.nao.wgpu/submitted)
         {:keys [request result]}
         (or (when readback? @readback*)
             (let [request (swap! request* word/add word/one)]
               (reset! facts [])
               {:request request
                :result (stream/append! device (assoc command :dao.nao.wgpu/request request))}))]
     (loop [polled? false]
       (let [events (filterv #(or (= request (:dao.nao.wgpu/request %))
                                  (= :dao.nao.wgpu/lost (:dao.nao.wgpu/event %))) @facts)
             has? (fn [e] (some #(= e (:dao.nao.wgpu/event %)) events))]
         (cond
           (or (and allow-occluded (refusals/occlusion-refusal? events))
               (and allow-stale (refusals/stale-refusal? events))) events
           (or (not= :dao.stream/ok (:dao.stream/outcome result))
               (has? :dao.nao.wgpu/refused) (has? :dao.nao.wgpu/lost))
           (do (when readback? (reset! readback* nil))
               (throw (ex-info "GPU command failed" {:op op :result result :facts events})))
           (or (has? expected) (and readback? (has? :dao.nao.wgpu/readback-failed)))
           (do (when readback? (reset! readback* nil)) events)
           (< (now-us) deadline)
           (do (when (and polled? (< (+ (now-us) 250) deadline)) (Thread/sleep 0 250000))
               (when (< (now-us) deadline) (gpu/poll! device))
               (recur true))
           readback? (do (reset! readback* {:request request :result result}) events)
           (= :dao.nao.wgpu/pass op) events
           :else (throw (ex-info "GPU command timed out" {:op op :facts events}))))))))
```

### 4c. Device open + configure + assets

```clojure
(def ^:private facts-admission
  {:retention :evict-oldest :max-entries 64
   :max-fact-bytes (* 8 1024 1024) :max-retained-bytes (* 8 1024 1024)
   :max-diagnostic-bytes 4096})

(defn- open-device! [gpu*]
  (when (native/available?)
    (let [ctx (assoc (batch/open-device! nil {:facts {:admission facts-admission}})
                     :request* (atom word/zero) :readback* (atom nil))
          state (atom {:next-req 1 :offscreen true})]
      (reset! gpu* {:ctx ctx :state state})
      (batch/install-program! send! ctx))))

(defn- configure! [ctx state {:keys [pixel-width pixel-height] :as metrics}]
  (let [extent [pixel-width pixel-height 1]]
    (batch/put-depth! send! ctx extent)
    (batch/put! send! ctx :output {:dao.nao.wgpu/kind :texture :dao.nao.wgpu/format :rgba8unorm
                                   :dao.nao.wgpu/extent extent
                                   :dao.nao.wgpu/usage #{:render-attachment :copy-src}})
    (swap! state assoc :metrics metrics)))

(def ^:private asset-files {:earth "build/assets/earth_1024.rgba"
                            :moon  "build/assets/moon_512.rgba"})

(defn- read-asset! [{:keys [asset]}]
  (if (= asset :ring)
    {:status :bytes :data (ring-texture-bytes 4 256)}   ; procedural ring (scene/ring-darkness)
    (let [f (java.io.File. ^String (get asset-files asset))]
      (if-not (.isFile f)
        {:status :missing}
        {:status :bytes :data (java.nio.file.Files/readAllBytes (.toPath f))}))))
```

`session/textures` validates `w*h*4` and returns `{}` on any `:missing` → `batch/textures!` falls back to `mac/texture` procedural. `ring-texture-bytes` mirrors the CLJD/CLJS ring generator (`scene/ring-darkness`, 4×256). Asset reply plumbing (`asset-reply!`, `reply!`, `texture-keys`) is verbatim from CLJD; textures are stored as `{:width :height :data-bytes}` and uploaded via `batch/textures!`.

### 4d. Offscreen render → readback → `BufferedImage`

```clojure
(defn- present! [ctx state metrics textures frame]
  (when (not= metrics (:metrics @state)) (configure! ctx state metrics))
  (when (not= textures (:textures @state))
    (swap! state assoc :textures textures
           :cache (batch/textures! send! ctx state textures)))
  (let [{:keys [outcome error]} (batch/present-frame! send! configure! ctx state
                                                      (:cache @state) batch/limits frame)]
    (when error (throw error))
    (= :presented outcome)))

(defn- rgba->argb-ints [^bytes px width height]
  (let [n (* width height) ints (int-array n)]
    (dotimes [i n]
      (let [o (* 4 i)
            r (bytes/get px o) g (bytes/get px (+ o 1))
            b (bytes/get px (+ o 2)) a (bytes/get px (+ o 3))]
        (aset ints i (bit-or (bit-shift-left a 24) (bit-shift-left r 16)
                             (bit-shift-left g 8) b))))
    ints))

(defn- gpu-render! [{:keys [session textures* gpu* image*]} frame]
  (let [{:keys [ctx state]} @gpu*
        metrics (-> (:metrics @session)
                    (update :pixel-width #(min 1024 (int %)))
                    (update :pixel-height #(min 1024 (int %))))]
    (if (or @(:readback* ctx) (present! ctx state metrics @textures* frame))
      (let [{:keys [pixel-width pixel-height]} (:metrics @state)
            pixels (batch/readback! send! ctx pixel-width pixel-height)]
        (if (and pixels (= metrics (:metrics @state)))
          (let [img (java.awt.image.BufferedImage. pixel-width pixel-height
                      java.awt.image.BufferedImage/TYPE_INT_ARGB)]
            (.setRGB img 0 0 pixel-width pixel-height
                     (rgba->argb-ints pixels pixel-width pixel-height) 0 pixel-width)
            (reset! image* img)
            {:status :presented})
          {:status :skipped}))
      {:status :skipped})))
```

**Pixel conversion decision:** use **`TYPE_INT_ARGB` + `.setRGB(int[])`** — packed `0xAARRGGBB` ints are **endianness-independent**, sidestepping the RGBA→ABGR byte-order trap entirely. (`TYPE_4BYTE_ABGR` would require matching the raster's band offsets `{3,2,1,0}` to the RGBA source; rejected as error-prone.) `batch/readback!` already de-pads native stride to tight `width*4` top-first rows, so no row reordering is needed.

### 4e. Windowed interactive mode (Swing) — threading model

**Single GPU/session worker thread owns ALL portable state; the EDT only enqueues events and repaints.** This eliminates atom/ringbuffer races and keeps blocking readback off the EDT. Offscreen surfaces mean no AppKit main-thread constraint, so the worker may be any thread.

- `JFrame` + a `JPanel` whose `paintComponent` draws `@image*` (scaled to fit).
- A `java.util.concurrent.ConcurrentLinkedQueue` `events*` carries raw input/surface/close events from EDT listeners.
- A `ScheduledExecutorService` (`Executors/newSingleThreadScheduledExecutor`) ticks at **60 Hz** (`scheduleAtFixedRate … 16 ms`). Each tick runs **on the worker**: drain `events*` → `publish!` `:earth-moon/input`/`:earth-moon/surface`/`:earth-moon/stop` facts → `tick!` (`:earth-moon/tick`, `time-ms` from `System/currentTimeMillis`) → `render!` → `gpu-render!` → `SwingUtilities/invokeLater` to repaint.
- **Listeners (EDT, enqueue only):**
  - `MouseListener`/`MouseMotionListener` → portable pointer packets (CLJD shape): `{:input/kind :input/pointer :phase :down/:move/:up :id 1 :type :mouse :buttons <bits> :position {:x (.getX e) :y (.getY e)} :pressure … :time-us …}`. Map Swing `BUTTON1`→bit 1 etc. (or `input/pointer-buttons`). Position in surface pixels, top-left origin; `input/admit`→`logical-position` handles the y-flip with `dpi-scale 1.0`.
  - `KeyListener` → keyboard packets `{:input/kind :input/keyboard :phase :down/:up :code <portable> :logical (input/logical-key …) :repeat? … :time-us …}` with a `VK→code` map (`VK_SPACE`→`:space`, `VK_LEFT`→`:arrow-left`, `VK_RIGHT`→`:arrow-right`, `VK_UP`→`:arrow-up`, `VK_DOWN`→`:arrow-down`, `VK_R`→`:key-r`, `VK_ESCAPE`→`:escape`).
  - `ComponentListener` `componentResized` → enqueue a surface-metrics change → worker `surface!` publishes `:earth-moon/surface` with `(inc epoch)`.
  - `WindowListener` `windowClosing` → enqueue `:earth-moon/stop` then `:earth-moon/close`; worker closes the device (`stream/close!`), `session/close-input!`, shuts the executor, and `invokeLater` `(.dispose frame)`.
- `:earth-moon/open` uses `{:mode :window :drag-action :scrub :metrics (metrics 800 600)}`; on `:ready`, read `[:earth :moon :ring]` assets, `tick!`, start the executor.

> Simpler alternative (acceptable for a demo): run everything on the EDT with a `javax.swing.Timer` at 16 ms — mirrors the single-threaded portable demos exactly, at the cost of brief EDT stalls during readback. The worker-thread design above is recommended for smoothness and is what the `ScheduledExecutorService` option in the brief implies.

### 4f. Headless / oracle mode (`--headless --frames N --auto-close`)

No Swing/AWT classes touched (branch before any UI import; optionally `-Djava.awt.headless=true`). Main-thread loop mirrors `earth_moon_desktop.jolt` `oracle!`:

1. `exchange! :earth-moon/open {:mode :offscreen :logical-size [800 600]}` (offscreen metrics).
2. `load-assets!` (real `.rgba` or procedural).
3. Fixed ticks: for `n` in `[0,N)`, publish `:earth-moon/tick` with `time-ms (* n 16)`, `exchange! :earth-moon/render {:frame (session/frame (assoc-in state [:input :playback] input/initial-playback)) :mode :offscreen :textures …}`.
4. `exchange! :earth-moon/capture {:render-id (:id render)}` → `session/capture-oracle` → assert `:pass?`, `:hemisphere`, `:texture-tint` all true on real Metal/Vulkan; print `EARTH_MOON_READBACK … hemisphere=PASS texture-tint=PASS`.
5. Optionally dump GPU/CPU PPMs via `write-artifact` (reuse `earth_moon_desktop.jolt` `dump-frame!`/`dump-oracle!` logic, portable through `dao.postgraphics.raster`).
6. `exchange! :earth-moon/close {}`; exit 0 on PASS, non-zero on FAIL.

### 4g. `-main` and exact `bb.edn` task

`-main` parses `--headless`, `--frames N`, `--auto-close`, `--orbit`, `--output-dir DIR`; dispatches headless vs windowed. Add to `bb.edn` `:tasks` (pure Clojure, no bash/Jolt/SDL needed):

```clojure
demo:earth-moon-jvm
{:doc "JVM Earth/Moon through dao.nao.wgpu.native (JNA) + offscreen wgpu readback. Windowed Swing blit; --headless --frames N --auto-close runs the capture-oracle. Real textures after assets:earth-moon-rgba, procedural fallback; requires build:jolt-wgpu (or JOLT_WGPU_LIBRARY)."
 :task (System/exit
         (:exit (apply shell {:continue true}
                       "clojure" "-M" "-m" "datomworld.demo.earth-moon-jvm"
                       *command-line-args*)))}
```

> Optionally set `JOLT_WGPU_LIBRARY` to the prebuilt dylib inside the task (as `demo:earth-moon-mac` does) so it works without a local `build:jolt-wgpu`. The native resolver already falls back to `build/native/...` and honors `JOLT_WGPU_BATCH_LIBRARY`/`JOLT_WGPU_LIBRARY`.

---

## 5. Exact file list, public signatures, tests & verification

### 5a. File list

| File | Action | Purpose |
|---|---|---|
| `deps.edn` | **modify** | add `net.java.dev.jna/jna {:mvn/version "5.16.0"}` to top-level `:deps` |
| `src/cljc/dao/nao/wgpu.cljc` | **modify** | consolidate host requires (§2a); add `:clj` lazy resolver + `open-stream`/`poll!`/`create-native!` arms (§2b); `:clj {}` in `open-gpu!` (§2c) |
| `src/clj/dao/nao/wgpu/native.clj` | **new** | JNA handler (§3) |
| `src/clj/datomworld/demo/earth_moon_jvm.clj` | **new** | JVM demo driver (§4) |
| `test/dao/nao/wgpu/native_clj_smoke_test.clj` | **new** | load-safe smoke (§5c) |
| `bb.edn` | **modify** | add `demo:earth-moon-jvm` task (§4g) |

No changes to `boundary.cljc`, `batch_abi.cljc`, `word.cljc`, `batch_core.cljc`, `session.cljc`, `native.jolt`, `native.cljd`, `ffi.dart`, or any Rust — they are reused as-is.

### 5b. Public signatures (JVM native)

```clojure
dao.nao.wgpu.native/available?      [] -> boolean
dao.nao.wgpu.native/open-stream     [{:keys [identity facts surfaces feature-words features backend] :as options}] -> handle
dao.nao.wgpu.native/create!         [{:keys [budgets power limits] :as selection} facts] -> {:dao.stream/outcome :dao.stream/ok :dao.stream/handle handle} | not-found
dao.nao.wgpu.native/poll!           [handle] -> nil            ; via INativeProgress
;; handle reifies INativeProgress + IDaoStreamDescriptor/Writer/Closable
dao.nao.wgpu/open-stream            [options]                  ; :clj arm -> native/open-stream
dao.nao.wgpu/poll!                  [handle]                   ; :clj arm -> native/poll!
```

### 5c. `test/dao/nao/wgpu/native_clj_smoke_test.clj` (new)

Load-safe (requires only `dao.nao.wgpu`, which never hard-loads JNA), lazily requires native inside the test, **clean SKIP when dylib absent or JNA missing**, live Metal readback + idempotent close when `JOLT_WGPU_LIBRARY` is set. Mirrors `native_smoke_test.cljd`'s offscreen half (832×800 red-clear readback, `[255 0 0 255]`, double-close yields exactly one `:closed`).

```clojure
(ns dao.nao.wgpu.native-clj-smoke-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.nao.wgpu :as gpu]
            [dao.stream :as stream]))

(deftest live-native-transport
  (let [native (try (require 'dao.nao.wgpu.native)
                    (resolve 'dao.nao.wgpu.native/available?)
                    (catch Throwable _ nil))
        env? (or (System/getenv "JOLT_WGPU_LIBRARY")
                 (System/getenv "JOLT_WGPU_BATCH_LIBRARY"))]
    (if (and native env? (native))
      (let [width 832 height 800 observed (atom [])
            writer (reify stream/IDaoStreamWriter
                     (append! [_ f] (swap! observed conj f) (stream/outcome-result :dao.stream/ok)))
            admission {:max-fact-bytes (* 8 1024 1024) :max-diagnostic-bytes 4096}
            device (gpu/open-stream {:identity :native-smoke :surfaces {:main nil}
                                     :facts {:writer writer :admission admission}
                                     :admission admission})]
        (try
          ;; configure rgba8unorm surface, put :output texture, clear-pass [1 0 0 1],
          ;; readback ; poll via gpu/poll! until :readback-ready (deadline loop)
          ;; assert (= (* width height 4) (bytes/length rgba))
          ;; assert (= [255 0 0 255] (mapv #(bytes/get rgba %) (range 4)))
          (finally
            (is (= :dao.stream/ok (:dao.stream/outcome (stream/close! device))))
            (is (= :dao.nao.wgpu/closed (:dao.nao.wgpu/event (peek @observed))))
            (is (= :dao.stream/ok (:dao.stream/outcome (stream/close! device))))
            (is (= 1 (count (filter #(= :dao.nao.wgpu/closed (:dao.nao.wgpu/event %)) @observed))))))
      (println "SKIP native CLJ WGPU smoke test: library unavailable"))))
```

> Gating the live leg on `env?` (not merely `available?`) keeps the default `bb test:clj` lane **hermetic** even in a dev checkout where `build/native/.../libjolt_wgpu.dylib` exists — matching the brief's "live … when `JOLT_WGPU_LIBRARY` is set". The full configure/put/pass/readback command bodies are copied verbatim from `native_smoke_test.cljd` (with `convert/base64Decode` → `dao.stream.base64/decode`).

### 5d. Verification commands (zero regressions on all four hosts)

```bash
# JVM: load-safety + static dependency closure + the constrained test + new smoke
clojure -M:test -n dao.nao.wgpu.dependency-test          # :clj/:cljs/:cljd/:jolt closures clean
clojure -M:test -n dao.nao.wgpu.open-gpu-test            # :not-found contract holds (dylib present OR absent)
clojure -M:test -n dao.nao.wgpu.native-clj-smoke-test    # SKIP without env; live with JOLT_WGPU_LIBRARY
bb test:clj                                              # full fast JVM lane green

# Live JVM demo (real Metal readback + oracle)
JOLT_WGPU_LIBRARY=/Users/sto/workspace/datomworld/build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib \
  bb demo:earth-moon-jvm --headless --frames 1 --auto-close      # capture-oracle PASS
bb assets:earth-moon-rgba && bb demo:earth-moon-jvm --headless --frames 60 --auto-close  # textures=real
bb demo:earth-moon-jvm                                   # windowed Swing blit

# CLJS (Node) — :cljs arm untouched
bb test:cljs

# CLJD (Dart) — :cljd still wins over :clj; native_smoke_test.cljd unchanged
bb test:cljd                                             # via src/dev/cljd_agg.clj

# Jolt — :jolt still wins; batch test + postgraphics lane unchanged
bb test:jolt-postgraphics
. build/tools/jolt-env.sh && "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test \
  src/dev/jolt_test_runner.clj datomworld.demo.earth-moon-batch-test
```

### 5e. Top risks / gotchas

1. **Reader-feature theft (highest):** CLJD and Jolt both read `:clj`. A standalone `#?(:clj ...)` require or a `:clj`-first arm breaks Dart/Scheme builds. Enforce `:jolt → :cljd → :clj → :cljs → :default`; verify with `dependency_test.clj` (reads each target in isolation).
2. **`open_gpu_test` vs dev-checkout dylib:** auto-registering native in JVM `open-gpu!` flips `:wgpu-rs`/`:headless` from `:not-found` to `:ok` whenever `build/native/.../libjolt_wgpu.dylib` exists, breaking `selection-validation-and-static-backends`. **Fix: JVM `open-gpu!` default `{}`**; reach native via `open-stream`. This is green with the dylib present *and* absent.
3. **Load-safety without JNA:** keep `wgpu.cljc` `:clj` arms lazy (`require`+`resolve`); `native.clj` must do zero top-level FFI (lazy `delay` + try/catch `available?`). The smoke test lazily requires native and catches `Throwable` → SKIP.
4. **`u64` sign bit:** the context handle round-trips as a signed Java `long`; never compare it as a magnitude or convert via `double`. `(.getLong out 0)` and passing `(long ctx)` back are bit-exact. `u32` args use `int` (bit-exact for the small values used).
5. **RGBA→ARGB endianness:** use `TYPE_INT_ARGB` + `.setRGB(int[])` (packed `0xAARRGGBB`), not raw byte blitting into `TYPE_4BYTE_ABGR` (band-offset trap). `batch/readback!` already de-pads stride to tight top-first rows.
6. **Swing EDT vs GPU thread:** all session/ringbuffer/device mutation on the single worker thread; EDT listeners only enqueue into a `ConcurrentLinkedQueue`; repaint via `invokeLater`. Never `swap!` the session atom from the EDT. Offscreen surfaces avoid the AppKit main-thread/`-XstartOnFirstThread` requirement entirely.
7. **`Memory` disposal:** confirm `Memory.close()` in the cached JNA 5.16 jar; free in `finally` (GC `Cleaner` is only a backstop). Zero out-params (`.clear`) to mirror Dart.
8. **`poll_facts` short-buffer:** a positive rc is the *needed* length, not an error; read only `written` bytes and grow capacity `(max 4096 rc)` — mirror `progress!` exactly or facts stall.
9. **FFM temptation:** do not use `java.lang.foreign` — absent on JDK 17, preview on 21; it cannot serve the shared `java=["21","17"]` lane.

---

**Summary of the recommended path:** JNA 5.16.0 in top-level `:deps`; a load-safe `src/clj/dao/nao/wgpu/native.clj` mirroring `native.jolt`/`native.cljd` over the shared `boundary`/`batch-abi`/`word`/`stream` machine; `wgpu.cljc` `:clj` arms added with strict `:jolt→:cljd→:clj→:cljs` ordering and a lazy resolver, with JVM `open-gpu!` kept at `{}` to preserve `open_gpu_test`; and a JVM Earth/Moon driver reusing `earth_moon_session.cljc` + `earth_moon_batch_core.cljc` verbatim, rendering offscreen through `libjolt_wgpu` and blitting RGBA readback into a Swing `TYPE_INT_ARGB` image (windowed) or running `session/capture-oracle` (headless), exposed as `bb demo:earth-moon-jvm`.
