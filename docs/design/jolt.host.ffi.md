# Design: `dao.host.ffi` — One Native Binding Contract for Jolt on Chez, Gambit and Guile

Status: **design/plan**, r1 (2026-11-29). Proposed contract; no implementation or backend qualification is claimed. Adversarial review precedes implementation.

Authorities:
- [datom.world.md](./datom.world.md): explicit ownership, no hidden globals, no callbacks, portable effects through streams.
- [dao.stream.host-boundary.md](./dao.stream.host-boundary.md) §§2.2–2.4, 4.2: Test 2, P/M laws, exact manifests and runtime prerequisites.
- [dao.postgraphics.wgpu.md](./dao.postgraphics.wgpu.md) r4 §§3.5, 4.2, 4.4, 7–8: eighteen-symbol ABI, diagnostics, transport, memory and owner discipline. This proposal does not revise r4 or freeze its ABI.
- [yin.repl-jolt-implementation.md](./yin.repl-jolt-implementation.md) §7.5 (the task's “§935” is the blocking-call discussion around line 935): synchronous calls, non-fiber dispatch and unrelated-thread collection progress.
- [ffi.clj](../../build/tools/jolt/stdlib/jolt/ffi.clj): current Chez-facing `load-library`, `defcfn`, native allocation/copies and `:blocking` rules (foreign-functions commentary near line 1545).
- [file.jolt](../../src/jolt/dao/posix/file.jolt), [hash.jolt](../../src/jolt/dao/host/hash.jolt): layout/provenance refusal, lexical native memory, error handling.
- [packing.cljc](../../src/cljc/dao/postgraphics/packing.cljc) lines 104–110: platform-injected destination writer. The **`:f32-bits` option itself is proposed by r4 §7.2**, not already implemented in this packing file.
- Jolt's vendored [target contract](../../build/tools/jolt/host/scheme-adapter/TARGET-CONTRACT.md), [Gambit FFI README](../../build/tools/jolt/host/gambit/ffi/README.md), [Gambit adapter](../../build/tools/jolt/host/gambit/scheme-adapter-runtime.ss), [Guile stub](../../build/tools/jolt/host/scheme-adapter/guile.ss), and [Gambit stage-2 design](./yin.repl-jolt-gambit-ffi-stage2.md).

Evidence labels: **Grounded** = inspected source/document, not execution; **Proposed** = normative design here; **Open** = qualification/spike required. Backend names never imply that their public Jolt host or every platform is ready.

## 1. Scope and placement

The same shared CLJC signature data, byte codecs and native-handler wrapper source must work unchanged on Jolt/Chez 10.4.1, Jolt/Gambit and Jolt/Guile. Only carriers, generated call stubs, bootstrap and deployment composition differ. A platform-specific library locator is injected data, not a renderer fork. AOT generation from the table is allowed; hand-maintained copies of its signatures are not.

The floor is deliberately small: fixed-width integers, `size_t`, opaque pointers, caller-owned `(ptr,len)` bytes and integer returns. No callbacks, C strings, variadics, aggregates by value, automatic struct layout, float ABI arguments, automatic resource finalizers or native pointers on `dao.stream`. Rust-internal callbacks may enqueue facts inside Rust; they never enter Jolt. Polling carries outcomes back through the handler's event stream.

### 1.1 “Profile” does not authorize arbitrary portable I/O

`dao.host.ffi` is a **host-local carrier profile**, explicitly local and non-migratable. It is not an unreviewed expansion of host-boundary §4.2 table A's pure primitive profile. Loading libraries and arbitrary foreign calls can observe or change the world; giving them a `dao.host.*` name does not turn them into P entries. They belong to explicit local composition/handlers, with an exact separate capability manifest. Portable renderer logic receives only stream handles and pure writer seams.

A deterministic hash over supplied bytes can implement a reviewed P primitive through this carrier (the `hash.jolt` precedent); GPU submission, file access and entropy remain effects under Test 2. Alloc/copy/free mutate exclusively owned private runtime state and obey §2.4's ownership laws; they confer no permission to publish mutable native state. The proposed manifest classification is `:local-native` for all eight carrier entries below, with per-entry ownership laws. The existing 76-entry table A is untouched. **Open D1:** review the separate manifest's placement/name before implementation; do not silently relabel arbitrary `call` as P or M in table A.

## 2. Fixed carrier entry set

These eight names and arities are proposed public carrier requirements. Runtime tokens below are opaque, not EDN, serializable values or numeric pointer arithmetic surfaces. A composition explicitly owns the profile instance; no ambient “last loaded library.”

| entry | signature | law / refusal |
|---|---|---|
| `load-library` | `[locator] -> library` | Locator is `{:kind :shared :path absolute-path}` or `{:kind :static :id keyword}`. Shared opens that exact artifact; static selects an explicitly bootstrap-installed registry. Missing/unsupported refuses. Library and stubs live for the composition/process lifetime; v1 has no unload. |
| `resolve-symbol` | `[library declaration] -> entry` | Declaration is one row of §3. Captures library identity, full signature and blocking flag. Resolve by name inside that library/registry only; missing shape/symbol or unqualified blocking refuses before binding publication. AOT can implement this as lookup of a generated typed stub. |
| `call` | `[entry arguments] -> integer` | Synchronous exact-arity invocation. Validate scalar ranges and pointer provenance first. `:blocking` is captured from the declaration, not a caller override. Never converts a negative C result into a host exception automatically. |
| `alloc` | `[byte-count] -> block` | Positive exact count within `size_t` and host allocation bounds; returns zero-filled, at least 16-byte-aligned stable native storage or throws allocation refusal. Block has known capacity, carrier/owner identity; never a movable Scheme bytevector address. |
| `free` | `[block] -> nil` | Release one live allocation exactly once with the allocating carrier's allocator. Refuse duplicate/wrong-owner release before invoking C. No null token needed. |
| `copy-in!` | `[block offset source start length] -> nil` | Checked byte copy from host bytes into owned native memory, including embedded NUL. No pointer escape; no mutation of source. |
| `copy-out` | `[block offset length] -> fresh-host-bytes` | Checked copy, never a view of native memory. Zero length allowed; checked additions prevent overflow. |
| `null-pointer` | `[] -> pointer` | Explicit typed NULL for ABI positions permitting it; distinct from allocation failure and integer zero. |

`call` accepts an owned block at `:pointer` positions (base address only), the NULL token, or a carrier-imported OS pointer supplied by explicit local bootstrap. OS pointer import is not a public portable entry: e.g. the shell authors r4's retained surface blob. Bounds of bytes C accesses are the declaration/wrapper's obligation; arbitrary pointer signatures cannot be made memory-safe by this floor. Wgpu context/resource IDs remain integers, never pointer tokens. Blocks remain live until every call using them returns. No free-on-timeout while C is still running.

Refusals throw `ex-info` with at least `{:dao.host/entry qualified-symbol :dao.host/refusal reason}` and operation-specific non-pointer data. Reasons: `:unsupported-capability`, `:unsupported-signature`, `:missing-library`, `:missing-symbol`, `:out-of-range`, `:invalid-owner`, `:released`, `:allocation-failed`, `:wrong-layout`. Do not print raw addresses. Native status codes remain ABI data, not these carrier refusals.

### 2.1 Derived operations, not additional backend entries

Shared `with-native [ffi n f]` allocates `(max 1 n)`, establishes `try/finally` immediately, invokes `f`, and frees once on every exit. Each nested acquisition establishes its own release before another operation may fail. Allocation failure throws before the release scope: see `file.jolt`; no freeing NULL. This is an ordinary lexical function, not a native callback passed to C.

Shared `bind-library [ffi locator table]` validates all declarations, loads the library, resolves/calls **only the layout row**, checks exact version equality, then resolves all remaining rows into a private candidate map. It publishes that map only if every resolution succeeds. Failure publishes no usable binding; already-loaded images remain pinned. Layout functions must be side-effect-free, zero-argument `:uint32` queries with `:blocking? false`; schema validation enforces this shape. The error row must have `[:pointer :size_t] :int64` with `:blocking? false` for this wgpu-specific diagnostic protocol. `layout-gate` is thus shared support, not a ninth backend primitive.

There is **no universal `last-error` entry**: three different things must stay distinct:
1. Carrier load/resolve/argument failures are structured host refusals.
2. OS errno/GetLastError requires capture atomically at the native call boundary (target contract); a future opt-in capture mode needs its own schema and gates. Reading it later is forbidden. The wgpu floor does not require errno.
3. `jolt_wgpu_last_error` is an ordinary ABI row. Its wrapper reads/copies it immediately following the failed shim call, on the same sole drain thread, before any other shim operation; r4 §4.4's process-scoped buffer is not a host-global error facility.

## 3. One declarative signature table

Proposed location at implementation time: a shared CLJC namespace, e.g. `dao.postgraphics.wgpu-abi`, containing literal EDN below. This document creates no namespace. Keywords keep current `jolt.ffi` exact-width spellings to avoid needless translation in consumers.

Schema v1: top-level keys exactly `:ffi/schema`, `:abi/id`, `:abi/layout`, `:abi/error`, `:abi/symbols`. Symbol map keys are local entry keywords; each row has exactly `:symbol` (C name string), `:args` (vector), `:ret` (keyword), `:blocking?` (boolean). Allowed types are `:int32`, `:uint32`, `:int64`, `:uint64`, `:size_t`, `:pointer`; pointer returns are excluded. Signed/unsigned domains are their exact C bit widths; `size_t` is the qualified target's unsigned pointer width. Integers must not pass through floating point. Unknown keys/types, duplicate C names, unknown layout/error keys or malformed declarations refuse before loading. Argument count/order is literal; no implicit casts or promotions.

`layout` references a declared row and expected version; `error` only identifies the ABI diagnostic row (no automatic status policy). Table bytes contain no paths, function values, runtime tokens or reader conditionals. Blob endian/layout codecs remain shared CLJC, not FFI type descriptors. The target manifest records ABI widths, backend version/build, library identity, generated-shape digest, available modes and qualification evidence; it must not persist pointers or computed renderer state.

```clojure
{:ffi/schema 1
 :abi/id :jolt-wgpu
 :abi/layout {:entry :layout-version :expected 1}
 :abi/error {:entry :last-error}
 :abi/symbols
 {:layout-version
  {:symbol "jolt_wgpu_layout_version" :args [] :ret :uint32
   :blocking? false}
  :last-error
  {:symbol "jolt_wgpu_last_error" :args [:pointer :size_t] :ret :int64
   :blocking? false}
  :create-context
  {:symbol "jolt_wgpu_create_context" :args [:pointer :size_t] :ret :int64
   :blocking? true}
  :destroy-context
  {:symbol "jolt_wgpu_destroy_context" :args [:int64] :ret :int64
   :blocking? false}
  :attach-surface
  {:symbol "jolt_wgpu_attach_surface" :args [:int64 :uint32 :uint32 :uint32 :pointer :size_t] :ret :int64
   :blocking? false}
  :detach-surface
  {:symbol "jolt_wgpu_detach_surface" :args [:int64] :ret :int64
   :blocking? false}
  :query-capabilities
  {:symbol "jolt_wgpu_query_capabilities" :args [:int64 :pointer :size_t] :ret :int64
   :blocking? false}
  :create-buffer
  {:symbol "jolt_wgpu_create_buffer" :args [:int64 :uint64 :uint32 :uint64] :ret :int64
   :blocking? false}
  :create-texture
  {:symbol "jolt_wgpu_create_texture" :args [:int64 :uint64 :pointer :size_t] :ret :int64
   :blocking? false}
  :create-texture-view
  {:symbol "jolt_wgpu_create_texture_view" :args [:int64 :uint64 :uint64 :pointer :size_t] :ret :int64
   :blocking? false}
  :create-sampler
  {:symbol "jolt_wgpu_create_sampler" :args [:int64 :uint64 :pointer :size_t] :ret :int64
   :blocking? false}
  :create-pipeline
  {:symbol "jolt_wgpu_create_pipeline" :args [:int64 :uint64 :pointer :size_t] :ret :int64
   :blocking? true}
  :write-buffer
  {:symbol "jolt_wgpu_write_buffer" :args [:int64 :uint64 :uint64 :pointer :size_t] :ret :int64
   :blocking? false}
  :write-texture
  {:symbol "jolt_wgpu_write_texture" :args [:int64 :uint64 :uint32 :pointer :size_t] :ret :int64
   :blocking? false}
  :destroy-resource
  {:symbol "jolt_wgpu_destroy_resource" :args [:int64 :uint64] :ret :int64
   :blocking? false}
  :resize
  {:symbol "jolt_wgpu_resize" :args [:int64 :uint32 :uint32] :ret :int64
   :blocking? false}
  :submit-frame
  {:symbol "jolt_wgpu_submit_frame" :args [:int64 :pointer :size_t] :ret :int64
   :blocking? true}
  :poll
  {:symbol "jolt_wgpu_poll" :args [:int64 :uint32 :pointer :size_t] :ret :int64
   :blocking? true}}}
```

All eighteen are transcribed from r4 §4.2, including the six-argument attach and five-argument view-creation shapes. The only blocking rows are create-context, create-pipeline, submit-frame and poll. Test readback is a separate feature-specific table/allowlist; it never leaks into production resolution. This example targets **r4 layout 1**. V5 §7 changes payload layout to 2 while retaining symbol shapes: select an explicitly versioned table with expected 2 and matching shared codecs; never accept either version indiscriminately or change r4's example to 2 without its payload changes.

### 3.1 Shared wrapper shape

The following is proposed CLJC code shape, not an existing API. `ffi` is the explicitly supplied eight-function map, `signatures` the literal table. Public renderer code never receives `ffi` or `binding`.

```clojure
(defn with-native [ffi n f]
  (let [p ((:alloc ffi) (max 1 n))]
    (try (f p)
         (finally ((:free ffi) p)))))

(defn bind-handler [ffi locator signatures]
  ;; bind-library implements §2.1; no per-backend macro in this file.
  {:ffi ffi :entries (bind-library ffi locator signatures)})

(defn create-context! [{:keys [ffi entries]} cfg-bytes]
  (let [n (bytes/length cfg-bytes)]
    (with-native ffi n
      (fn [p]
        ((:copy-in! ffi) p 0 cfg-bytes 0 n)
        (let [r ((:call ffi) (:create-context entries) [p n])]
          ;; Copy diagnostics here on failure, before a further shim call.
          (if (neg? r)
            (throw (wgpu-error ffi entries :create-context r))
            r))))))

(defn poll! [{:keys [ffi entries]} ctx capacity]
  (with-native ffi capacity
    (fn [p]
      (let [n ((:call ffi) (:poll entries) [ctx 0 p capacity])]
        (cond
          (neg? n) (throw (wgpu-error ffi entries :poll n))
          (> n capacity) {:needed n} ; consume nothing; retry on sole drain
          :else {:bytes ((:copy-out ffi) p 0 n)})))))
```

`bytes/length` denotes the existing byte profile. `wgpu-error` is shared ABI-specific code: allocates a bounded scratch buffer, calls `:last-error`, retries when its returned untruncated length requires `length + 1`, copies only message bytes (excludes NUL) and decodes UTF-8. Apply a composition-configured diagnostic bound; truncated diagnostics retain full reported length. Negative diagnostic returns are handled without recursive error lookup. Check all lengths before allocation. `poll!` caller bounds/retries `:needed` per r4 §5.5, decodes complete records in shared code and retains frozen facts under stream pressure; `call` does not silently retry or consume stream messages.

Only the native handler uses these direct calls, after receiving effects or during explicit shell bootstrap. Renderer success remains an epoch-correlated event; a synchronous zero return is not presentation acknowledgment. Table interpretation does not replace r4 §3.5 FIFO, deduplication, retention, recovery or immutable publication rules.

## 4. Common `:blocking` contract and dispatch

`:blocking? true` means “this call may take long; retain stream-owner responsiveness and permit unrelated-thread collection.” It is a required semantic mode, not an optimization hint a backend may ignore. It does not mean async, spawn a worker, poll with wait=1, invoke a callback, release ownership, or return a future. `call` still returns synchronously to its caller. Bind refuses an unsupported blocking mode even when that invocation would use poll wait=0. A backend may implement blocking and ordinary calls identically **only after proving the common GC/progress laws**.

Two independent responsibilities:
- **Carrier:** stable arguments, correct runtime release/reclaim or equivalent transition, rooting/lifetime, native error discipline, and unrelated-thread GC progress for the entire C call. No C-to-Jolt re-entry is part of this contract.
- **Composition/handler:** do not run an unbounded/long call on the responsive stream step owner. Dispatch effect work to a qualified single native drain owner through explicit bounded work/result lanes; keep lifecycle/input, ticks and retry queues advancing. Back-pressure the queue; never discard accepted operations or reorder create/write/submit. Setup before the loop may be synchronous, but recovery setup during the loop must also preserve responsiveness.

A plain thread blocked synchronously still stops **that thread's** event loop even when GC is safe. Likewise a green-thread worker sharing the same blocked VM is insufficient. The existing parser §7.5 synchronous non-fiber handoff is evidence for GC and fiber discipline, not proof that an SDL step owner waiting for its result remains responsive.

### 4.1 Chez 10.4.1

**Grounded:** `ffi.clj`'s foreign-functions commentary maps `:blocking` to collect-safe, explains active-thread collection stalls and forbids `:string` arguments in that mode. `sa-foreign-procedure-blocking` / Chez `__collect_safe` carry this obligation. Native allocated copies survive a moving collection. No callback means the callback-induced GC deadlock path described there is absent; it does not prove every thread/lifecycle path safe.

**Proposed:** generate literal `defcfn`/`foreign-fn` stubs from the common table at build time where runtime signature construction is unnecessary. A library-scoped adapter must preserve binding identity: the current stdlib loader/defcfn context is an implementation mechanism, not permission to resolve from an ambient or unrelated library. Use a non-fiber native owner for long work; scheduling a fiber onto a pinned carrier is not sufficient.

**Open C1:** qualification on each actual Chez machine type/platform: full collection finishes while a watchdog-held C call is still active, an independent owner heartbeat advances, and cleanup runs after release. iOS interpreter-mode types and static resolution remain r4 W0b proofs. No platform is certified by this document.

### 4.2 Gambit

**Grounded:** the vendored FFI README qualifies stage 1 only on provisioned **single-threaded Gambit 4.9.8 / macOS arm64**; it provides registered ordinary shapes, scoped loading, native memory and invocation-local errno. It explicitly refuses blocking, callbacks, runtime signatures and other shapes. Generated `c-lambda` shims derive from `shapes.json`; exact pointers currently cross that internal bridge as integers with LP64 assertions. The new profile must wrap them as opaque tokens. Existing registration coverage does not imply the eighteen wgpu shapes are registered.

On that single-threaded runtime, a C call occupies the VM's executing OS thread; sibling Scheme green threads do not continue executing while it is parked in C. A Scheme `thread-start!` around a long call is therefore **not** a dispatch solution. The stage-2 note reports serialized second-thread callback entry and forbids generic concurrent foreign-thread re-entry; it explicitly disclaims blocking qualification. [Gambit 4.9.8 manual](https://gambitscheme.org/4.9.8/manual/) §§10, 16 describes threads and C compilation; it does not establish a release/claim protocol for this Jolt build.

**Required dispatch:** retain refusal until either (a) a runtime-supported VM release/reclaim bridge is implemented and proven, with C-only work on a worker and no worker Scheme entry, or (b) an explicitly composed separate native handler/VM process owns the shim and communicates by streams. Option (b) qualifies a remote wgpu handler, **not** an in-process `dao.host.ffi` carrier on the original VM. All shim calls and diagnostic reads still use one drain. Poll wait=0 avoids deliberate GPU waiting; it does not make context/pipeline creation or submission bounded.

**Open G1:** which supported runtime configuration can implement (a), its exact transition APIs, rooting and scheduler/GC behavior. No invented release API or silent dropping of `:blocking`. SMP/multiple-VM configure options are not proof for the provisioned build. **Verdict:** ordinary carrier foundation grounded; complete common contract blocked on a spike, independent of callbacks.

### 4.3 Guile

**Grounded:** vendored `scheme-adapter/guile.ss` is a stub in this checkout: it identifies `(system foreign)` / `pointer->procedure`, bytevector views and Boehm non-moving GC as candidates, and marks blocking/memory implementation unqualified. The target contract permits native runtime signature construction but still requires blocking GC progress.

The [GNU Guile manual, threads/blocking](https://www.gnu.org/software/guile/manual/guile.pdf) describes OS-thread operation and blocking in Guile mode; `scm_without_guile` excludes use of libguile APIs while outside that mode. Guile's Boehm–Demers–Weiser collector being non-moving does **not** mean it never coordinates/stops threads, that blocking is automatically responsive, or that roots may be dropped. Use registered Guile OS threads, preserve root lifetimes and keep the step owner separate from any long foreign call. If a C bridge leaves Guile mode, its work must be C-only until the documented return transition.

**Open U1:** pinned Guile/BDW versions and build options, actual `pointer->procedure` call transition, collection and independent heartbeat while C is blocked, and embedding thread registration on mobile. The official HTML/full-manual fetches were unavailable during authoring; indexed official manual excerpts and the local stub support candidate names, not executed qualification. Do not infer a no-op blocking mapping from the GC family. **Verdict:** standard primitives plausible/partly documented, public Jolt carrier and complete blocking mode need spikes.

## 5. Per-backend carrier checklist

| concern | Chez | Gambit | Guile |
|---|---|---|---|
| Shared load/resolve | Existing `ffi/load-library`, typed `defcfn`/`foreign-fn`; preserve per-library scope | Stage-1 bridge scoped load/resolve and registered generated `c-lambda` shapes; generate missing shapes from the one table | `(system foreign)` and `pointer->procedure` identified by local target contract; dynamic library/symbol lookup must be qualified against pinned Guile |
| Static/iOS | Shell registers eighteen `Sforeign_symbol` entries in `SDL_AppInit`; r4's nil/process loader path is a candidate needing W0b | Generate C-compiled Scheme stubs plus explicit static address registry linked with Rust archive; retain referenced symbols against dead stripping. No Chez registration API | Resolve loaded process symbols to pointers then `pointer->procedure`; exact lookup spelling/version and static registration fallback Open U2 |
| Native alloc/free | `ffi/alloc` / `ffi/free`, known zeroing/alignment; scoped release | Stage-1 native alloc/free bridge exists; verify zero-fill/alignment/size checks meet §2 | Explicit native malloc/free bridge or equivalent stable foreign allocation with deterministic release; bytevector allocation plus GC finalization alone does not implement `free` |
| Host bytes → native | `ffi/write-array`, `ffi/read-array` with checked sizes; caller-owned native copies | Bridge bulk byte transfer, no exposing movable u8vector storage to long calls; confirm complete shapes/bounds | Candidate `pointer->bytevector` view + `bytevector-copy!`; view stays private and copy-out returns fresh bytes; establish ownership/rooting |
| Blocking | Map true to collect-safe, then C1 gates | Currently refused; G1 is mandatory | U1 must decide/qualify actual transition, not assume a no-op |

For Guile, **do not standardize `dynamic-pointer` on hearsay**: the task names it, but the vendored stub names `dynamic-func` and the modern lookup API is version-dependent. `dynamic-pointer` is historically also a foreign-variable lookup name; neither spelling establishes iOS executable-symbol visibility. **Open U2:** pin and inspect Guile sources, choose the supported `dynamic-link`/function-pointer lookup (or C registration table), prove all eighteen static symbols after dead stripping, and bind them with `pointer->procedure`. Static linking is a deployment mode, not permission to dlopen an unsigned module on iOS. For all three backends, iOS legality, embedding/startup, platform thread affinity and on-device execution require independent gates.

### 5.1 Shared float writer seam

`packing.cljc` already injects `put!`; generalize this pattern, not a Scheme `eval-string` in shared CLJC. Composition supplies `:f32-bits`, a pure synchronous function from supported host numeric input coerced to double to exact unsigned u32 IEEE single bits. Round to nearest/even; canonical NaN `0x7fc00000`; preserve signed zero and infinities. Shared LE codec emits four bytes. No profile amendment for this option and no float argument types in the native ABI.

| carrier | grounded primitive / implementation candidate | remaining gate |
|---|---|---|
| Chez | r4 §7.2 snippet: `inexact`, `flnan?`, `bytevector-ieee-single-set!`, `bytevector-u32-ref`, explicit little endianness | Exercise under public Jolt, exact inputs/ratios, halfway/subnormal/overflow rounding and signed zero |
| Gambit | Actual adapter macros `sa-ubytevector-ieee-single-native-set!` / `...-ref`, around line 1147, use `##flonum->ieee754-32` / `##ieee754-32->flonum` and byte helpers. `f32vector-set!` also exists in the manual; R5RS itself has no IEEE-single primitive | Prefer the existing integer-bit conversion seam with explicit NaN canonicalization; verify its input coercion and rounding. The macro's byte helper writes LE despite “native” in its name; audit big-endian assumptions rather than copy the name as a law |
| Guile | Official [floating bytevector procedures](https://www.gnu.org/software/guile/manual/guile.pdf), §6.6.12.5: `bytevector-ieee-single-set!`; use an unsigned u32 read over the same explicitly LE bytes | Confirm imports/u32 reader spelling in pinned host, NaN test/coercion and exact-bit fixture parity; the stub alone is not implementation |

Each conversion uses private fresh scratch or explicitly owned scratch, never a hidden shared mutable 4-byte global. No host string/hex allocation in the hot path. Native endian layouts and LE wire layouts are separate concerns.

## 6. Single drain, step ownership and transport

One step owner advances each terminal/renderer state machine. Exactly **one native drain OS thread per process** calls the wgpu shim, including bootstrap, poll, teardown and diagnostics, because r4's error buffer is process-scoped even across contexts. Single-threaded serialization by a mutex across arbitrary callers is insufficient for same-thread diagnostics/affinity. No SDL callback or Rust callback enters the evaluator or shim; foreign callbacks only deposit raw data into a staging queue.

The step owner and native drain may be the same thread only for a qualified bounded path. For long work the drain is separate; the owner sends frozen operation values and receives copied facts, never live pointers. Explicit local lanes have bounded capacity and custody rules. Native allocations stay drain-owned until return; stream values are fresh copied immutable snapshots. Owner transfer between bootstrap and steady state, if needed, requires a quiescent explicit handover before any context operation; never overlap drains.

R4's SDL main-thread placement cannot be blindly retained while moving GPU operations to a worker. **Open T1:** qualify surface creation/attach/present affinity per platform. Any main-thread-only operation must use a bounded proven main-thread path or revise shell/shim placement through review; do not quietly violate SDL/OS affinity. A long main-thread operation that cannot be dispatched is a responsiveness failure, not an exception hidden under `:blocking`.

Retain r4 §3.5: separate reader/writer handles; autonomous handler polling; wait=0 in production; wait=1 only controlled test/headless points; epoch/request correlation; reliable terminal signals; full/retry retention; gaps/closed/non-retryable errors trigger recovery. No synchronous per-tick poll effect is added. GC/progress probes are local qualification machinery, not new portable effects. No callback mechanism is added to this contract.

## 7. Jolt-host prerequisites

A working **Jolt Clojure host** must exist on each Scheme backend before this contract is exercisable there. Being able to run standalone Scheme `c-lambda` or `pointer->procedure` fixtures does not prove shared CLJC binding execution. The Guile-port track is in flight; the vendored Guile stub and reports of adapter gates are not evidence that its public Jolt FFI is ready. Gambit has a partial public host/FFI path with the explicit limits in §4.2.

Each host must provide namespace loading and portable CLJC analysis/lowering; exact signed/unsigned integer transport; byte-profile operations and immutable publication; exceptions with data; correct `try/finally` unwind; explicit composition and backend identity; callable injected functions; required owner/thread/queue semantics; reproducible builds and generated signature registration. Carrier bootstrap may use target Scheme/C; shared consumers must contain no `eval-string`, Scheme primitive names, backend conditionals or per-backend ABI vectors. Unsupported capability fails at binding, never at the first production frame. No claim is made for JVM/CLJS native FFI; their renderer/mock handlers continue independently.

## 8. Migration checklist (future edits only)

This document intentionally changes neither r4 nor existing consumers. **Twelve r4 edit groups** cover all direct FFI/Chez assumptions found by searching `jolt.ffi|defcfn|Sforeign_symbol|Chez`; line numbers below refer to the inspected 616-line r4, not stable anchors.

| # | r4 location | required rewording |
|---|---|---|
| 1 | Authorities line 12 | Make this common contract authoritative; retain Jolt implementation doc as Chez carrier evidence |
| 2 | §1 lines 18, 25 | Separate Jolt language from Chez implementation; common ABI versus carrier-specific justification |
| 3 | §2 diagram line 49 | Replace direct `jolt.ffi/defcfn` edge with shared table → `dao.host.ffi` carrier |
| 4 | §2.2 line 105 | Runtime initialization/static registry is backend-specific; preserve SDL_AppInit ordering, name `Sforeign_symbol` only for Chez |
| 5 | §4.2 lines 268–290 | Rename vector column to common signature args/result; collect-safety belongs to carrier; reference the single literal table and four flags |
| 6 | §7 heading and §7.1 lines 474, 488 | Shared native wrapper/table via injected carrier, generated backend stubs; remove direct defcfn requirement |
| 7 | §7.2 lines 510–525 | Replace generic “Jolt = Chez eval-string” with three carrier float seams; retain unchanged pure byte encoders |
| 8 | §7.3 lines 529–532 | Common with-native/copies/layout/allowlist laws; Chez alloc and defcfn become examples |
| 9 | §7.4 lines 534–536 | Three static registration/linking paths and separate proof gates; nil loader is Chez-local |
| 10 | §8.1 and §8.3 lines 544–560 | Backend × platform matrix with explicit unsupported/unqualified cells; Chez pin stays a carrier pin |
| 11 | §8.2 line 556 | Replace Chez-only GC argument with §4/§6: separate owner responsiveness, GC progress and thread affinity; single native drain maintained |
| 12 | §9 W0b line 588 and §10 line 608 | Backend-specific static/GC/host proof gates and performance risks; retain Chez interpreter uncertainty as one lane, not all Jolt |

Other migration targets (separate from the twelve groups):
- `src/jolt/dao/posix/file.jolt`: loader/defcfn declarations, scoped memory/copies and layout checks; preserve exact errno/status/EINTR, fail-closed sync and filesystem effect semantics. It needs a broader schema revision for any shapes/types outside this wgpu floor, not forced conversion into the eighteen-symbol table.
- `src/jolt/dao/host/hash.jolt`: common signatures/copies without weakening layout 4, libcrypto provenance, P laws or fresh byte results; paths stay explicit composition data.
- `docs/design/yin.repl-jolt-implementation.md` §7.5 and FFI integration discussion: cross-reference common laws while retaining carrier facts and parser's synchronous contract.
- `docs/design/dao.postgraphics.v5.md` §7: layout 2 is a payload-version change over the same symbols; use the shared table variant and common carrier wording where applicable.
- `build/tools/jolt/stdlib/jolt/ffi.clj` and Scheme adapters: remain implementation authorities, not blanket textual renames. Implement adapters/generation upstream through the pinned Jolt workflow; do not edit generated build/tools copies as the delivery source.
- `packing.cljc`: preserve injected-writer API; add no backend primitive imports. Existing GPU/Dart writer consumers need no FFI migration solely because this contract exists.

## 9. Slice plan and falsifiable acceptance gates

All gates report backend/version/configuration, OS/architecture, public Jolt entry path, table digest and library provenance. A skipped/missing toolchain is unqualified, never green. Test fixture ABI is minimal C with integer sentinels, deterministic byte copying and a controllable long call; no GPU needed until F5.

| slice | deliverable | acceptance / negative controls |
|---|---|---|
| F0 — contract review | Freeze schema, eight entries, local manifest classification, dispatch/affinity decisions | Adversarial review resolves D1 and prevents arbitrary call being labeled P; parse literal EDN, exactly 18 unique rows/four blocking flags match r4; expected layout 1 versus v5 2 remains explicit |
| F1 — mock first | Shared table validator, bind/layout transaction, scoped memory/wrapper code using fake carrier | Wrong layout resolves/calls no operational entry and publishes nothing; missing symbol/shape/blocking capability leaves binding unavailable; allocation/copy/call failures release every prior acquisition exactly once; bad ranges/duplicate free refuse; zero-length/NUL/high-bit bytes preserved |
| F2 — Chez carrier | Generated typed stubs, scoped loader, allocation/copies and float seam | Public Jolt runs all 18 fixture shapes, signed minima/unsigned maxima and pointer-width limits (including high-arity attach/view); wrong library with same symbol cannot hijack binding; zero-fill/alignment; bit fixtures identical; C1 long-call/GC/heartbeat gates and failing negative control without collect-safe |
| F3 — Gambit spike then carrier | G1 decision, generated registered shapes from same table, memory/float parity | First assert current blocking refusal; qualify transition with unrelated green-thread heartbeat and real GC **before** long C returns, or mark in-process carrier unsupported. A separate process does not pass this carrier gate. No concurrent Scheme re-entry; shape digests regenerate identically |
| F4 — Guile host + carrier | Public Jolt prerequisite, pin/inspect lookup and call transition, native memory/float parity | All F2 ABI/memory fixtures via Jolt/Guile, not just Scheme; U1 progress/root tests; wrong mode fails closed; U2 symbol loading and cleanup proven with target identity |
| F5 — wgpu integration | Same wrapper/table/codecs on each qualified backend; per-platform static/shared proof | r4 W0a/W0b/W1–W5 retained: exact exports, layout mismatch, headless attach, capabilities, NUL payload, poll capacity retry non-destructive, no callback, error read without live context, single drain; GPU result/fact and packed-byte parity; recovery/input continues while pipeline creation is artificially delayed |

Float fixtures are independent golden bits: ±0, ±infinity, canonical NaN, 1.5, halfway ties of both parity, minimum normal/subnormal, underflow and overflow, exact integer/ratio input coercion. Do not compare only one implementation to another. Native memory stress holds input/output live across forced collection, releases only after the C latch returns and proves mutation cannot affect already-published event bytes. Watchdog gates distinguish “GC requested” from completed collection and assert heartbeat movement **during**, not after, the blocked interval. Deliberately stalled/incorrect variants must fail the harness.

Static/mobile gates must execute on the actual target: all eighteen symbols resolve after link-time stripping, mismatched layout fails before context creation, no runtime compiler dependency, correct startup/affinity, bounded owner work and long-call GC/progress. Desktop success does not qualify iOS/Android or another backend. Production feature allowlists exclude readback; test builds allow exactly the additional fixture symbol. A backend remains unsupported until its full applicable gate set passes; shared source parity is the objective, not a waiver of runtime requirements.

## 10. Open decisions and risks ledger

| id | unresolved fact/decision | closure evidence / consequence |
|---|---|---|
| D1 | Separate local carrier manifest versus pure primitive profile terminology | Architecture review accepts classification and exact entry laws; no silent 76-entry profile expansion |
| D2 | Lifetime-pinned library policy; possible future unloading | v1 deliberately pins images/stubs. Any unload design must prove no calls/resources/diagnostic accesses survive; not required for this floor |
| C1 | Chez per-platform collect-safe/static proof, interpreter machine types | Target-identified forced-GC and heartbeat/static fixtures; missing proof keeps lane unqualified |
| G1 | Gambit supported release/reclaim or equivalent GC/progress transition | Runtime-source audit + public Jolt long-call gate; current adapter refuses, no substitution of green thread for OS isolation |
| U1 | Guile version/build, BDW interaction and exact foreign transition | Pinned source audit and public Jolt blocking/GC/root/lifecycle tests; documentation family alone insufficient |
| U2 | Guile modern symbol lookup versus historical dynamic-pointer, static/iOS embedding | Source-confirmed API and stripped on-device eighteen-symbol fixture; no invented portable API spelling |
| T1 | Worker placement versus SDL/surface main-thread affinity | Platform-specific architecture/spike; no concurrent drain or owner stall hidden by collect-safety |
| M1 | Carrier bounds, alloc alignment/zeroing, LP64 and endian assumptions | Fixture/static assertions per target; future 32-bit support requires checked widths and independent qualification |
| N1 | Float coercion/rounding and canonical NaN parity | Independent golden bits on each public host; do not assume R5RS specifies binary32 |
| A1 | Runtime table resolution versus AOT registered shape inventory | Deterministic generator consumes one table, includes result/flag/ABI identity and fails unknown shape; no hand-maintained second table |
| E1 | Process-scoped wgpu diagnostic interference | One drain for all contexts, read/copy immediately; concurrent external shim users must be forbidden or ABI revised before adoption |
| H1 | Guile/Gambit Jolt hosting maturity | Separate host milestones and target-identified public execution; standalone FFI tests cannot close hosting prerequisite |

Grounding limits: no backend binary, GC/progress probe, GPU fixture or mobile app was executed while authoring. Local source proves mechanisms and explicit refusals, not end-to-end portability. Gambit blocking transition, Guile modern lookup/embedding and public FFI readiness, per-backend iOS static startup, surface worker affinity and exact float parity remain open. The contract is intentionally exercisable only on qualified hosts; it does not turn pending ports into supported backends by declaration.
