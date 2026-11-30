# Chez Scheme and Jolt on iOS — cross-build and static registration guide

This guide records a Linux arm64-iOS Rust archive build, a Chez Scheme
10.4.1 machine-name check, and a static registration audit. No Apple hardware
was attached. App linking, Scheme symbol resolution at runtime, Metal rendering,
and garbage collection during foreign calls have **not** been run on iOS.
The final section gives their acceptance plan.

## Checkout and toolchain

Verified on 2026-11-30, Linux x86_64 (kernel 7.0.0-38-generic), against
`origin/master` at `1fac29fad3ac816e284e1287b2c495397568e467`.
`~/ci/datomworld` had unrelated uncommitted work; it was left untouched.
The clean linked worktree `/home/sto/ci/dw-ios-w0b` was used:

```sh
cd /home/sto/ci/dw-ios-w0b
timeout 120s git fetch origin master
git checkout --detach origin/master
git rev-parse HEAD
# 1fac29fad3ac816e284e1287b2c495397568e467
```

The repository's `mise.toml` has no Rust entry and this revision has no
`rust-toolchain.toml`. Use the existing rustup installation under `$HOME`,
without changing mise or a global default. Exact provisioning commands run:

```sh
export PATH="$HOME/.cargo/bin:$HOME/.local/bin:$PATH"
timeout 300s rustup toolchain install 1.100.1 --profile minimal
timeout 300s rustup target add --toolchain 1.100.1 aarch64-apple-ios
timeout 300s rustup component add --toolchain 1.100.1 llvm-tools-preview
rustc +1.100.1 --version --verbose
cargo +1.100.1 --version
rustup target list --toolchain 1.100.1 --installed
```

The toolchain was already installed; the first command verified it unchanged.
The iOS standard library and matching LLVM tools were installed here. Versions:

```text
rustup 1.29.3
rustc 1.100.1 (20ddd0171 2026-11-25)
binary: rustc
commit-hash: 20ddd01716a87c0fcf06ae4752d85a4abc15bcdf
commit-date: 2026-11-25
host: x86_64-unknown-linux-gnu
release: 1.100.1
LLVM version: 23.1.5
cargo 1.100.1 (3acc79c0c 2026-11-05)
installed targets:
  aarch64-apple-ios
  x86_64-unknown-linux-gnu
llvm-nm: LLVM version 23.1.5-rust-1.100.1-stable
```

All long-running commands were foreground commands with explicit `timeout`
bounds. No background jobs, device commands, or Apple SDK installation were used.

## Build the Rust static archive

A Rust `staticlib` packages object code and its Rust dependencies into an ar
archive. It does **not** perform final Apple SDK linking. This is why this build
works on Linux: framework and system-library references can remain undefined
until the later iOS app link, which will need Xcode and its SDK.

There is a command-selection qualification. The exact requested command was run:

```sh
cd /home/sto/ci/dw-ios-w0b/native/jolt-wgpu
timeout 600s cargo +1.100.1 build --release --locked --target aarch64-apple-ios
```

It exited **101**. `Cargo.toml` declares both `staticlib` and `cdylib`, plus the
`android-gpu-probe` binary. Default `cargo build` tries to link the latter two
as well. Relevant failure output (the long linker argument lists are omitted):

```text
warning: invoking "xcrun" "--sdk" "iphoneos" "--show-sdk-path" to find iPhoneOS.sdk failed: No such file or directory (os error 2)
error: linking with `cc` failed: exit status: 1
  = note: cc: error: unrecognized command-line option '-framework'
          cc: error: unrecognized command-line option '-target'
error: could not compile `jolt-wgpu` (bin "android-gpu-probe") due to 1 previous error; 1 warning emitted
warning: build failed, waiting for other jobs to finish...
error: could not compile `jolt-wgpu` (lib) due to 1 previous error; 2 warnings emitted
```

Select only the static archive using Cargo's supported crate-type override.
No `Cargo.toml`, target configuration, lockfile, build script, or Rust source
changes are required:

```sh
export PATH="$HOME/.cargo/bin:$PATH"
timeout 600s cargo +1.100.1 rustc --lib --crate-type staticlib \
  --release --locked --target aarch64-apple-ios
```

Successful initial build tail:

```text
   Compiling jolt-wgpu v0.1.0 (/home/sto/ci/dw-ios-w0b/native/jolt-wgpu)
warning: function `configuration` is never used
  --> src/surface.rs:48:15
   |
48 | pub(super) fn configuration(
   |               ^^^^^^^^^^^^^
   |
   = note: `#[warn(dead_code)]` (part of `#[warn(unused)]`) on by default

warning: `jolt-wgpu` (lib) generated 1 warning
    Finished `release` profile [optimized] target(s) in 1.04s
```

The warning reflects unused window-surface configuration on iOS; it does not
prevent archive generation. The production artifact is:

```text
native/jolt-wgpu/target/aarch64-apple-ios/release/libjolt_wgpu.a: current ar archive
```

An extracted crate object additionally reports:

```text
/tmp/w0b-ios-member.o: Mach-O 64-bit arm64 object, flags:<|SUBSECTIONS_VIA_SYMBOLS>
```

Build and retain a separate feature-enabled archive before restoring production:

```sh
cp target/aarch64-apple-ios/release/libjolt_wgpu.a /tmp/chez-ios-production.a
timeout 600s cargo +1.100.1 rustc --lib --crate-type staticlib \
  --release --locked --target aarch64-apple-ios --features test-readback
cp target/aarch64-apple-ios/release/libjolt_wgpu.a /tmp/chez-ios-readback.a
timeout 600s cargo +1.100.1 rustc --lib --crate-type staticlib \
  --release --locked --target aarch64-apple-ios
```

Feature-enabled build tail:

```text
   Compiling jolt-wgpu v0.1.0 (/home/sto/ci/dw-ios-w0b/native/jolt-wgpu)
warning: function `configuration` is never used
  --> src/surface.rs:48:15
   |
48 | pub(super) fn configuration(
   |               ^^^^^^^^^^^^^
   |
   = note: `#[warn(dead_code)]` (part of `#[warn(unused)]`) on by default

warning: `jolt-wgpu` (lib) generated 1 warning
    Finished `release` profile [optimized] target(s) in 1.11s
```

The final production rebuild succeeded in 0.05s and was byte-identical to the
saved initial archive. SHA-256 values of the artifacts actually audited:

```text
production  9ed5542132c7033add7a6328a9c3b01356e6278b7e86096e42331aa2acc600f1
readback    c8524ec576ee56419df4955c5176e22312849b0d71c08ed4fa62ac9d1cf062e3
```

The literal default-build gate fails; the intended release, locked, arm64-iOS
**staticlib gate passes** through the command above. Changing the crate's
existing output types just to make the default command green would alter other
platform builds unnecessarily.

## Check the eighteen-symbol ABI

At this revision only `exports.darwin` exists; the design's `exports.ios` has
not yet been added. Its eighteen names were independently compared with the
numbered symbol rows in design §4.2 and found identical. The audit uses that
existing allowlist and strips the Mach-O leading underscore. Register the C
name without that underscore in Chez.

The NDK 27 `llvm-nm` (LLVM 18.0.1) printed the shim symbols, but exited nonzero
on Rust standard-library LLVM 23 bitcode members (`Unknown attribute kind`).
That partial output was rejected. The final audit uses the toolchain-matched
`llvm-nm` installed above, with no reader errors.

Reproduce from `native/jolt-wgpu` after retaining the two archives:

```sh
export LLVM_BIN="$HOME/.rustup/toolchains/1.100.1-x86_64-unknown-linux-gnu/lib/rustlib/x86_64-unknown-linux-gnu/bin"
timeout 60s "$LLVM_BIN/llvm-nm" --extern-only --defined-only --format=posix \
  /tmp/chez-ios-production.a > /tmp/chez-ios-production.nm
timeout 60s "$LLVM_BIN/llvm-nm" --extern-only --defined-only --format=posix \
  /tmp/chez-ios-readback.a > /tmp/chez-ios-readback.nm
sed 's/^_//' exports.darwin | LC_ALL=C sort > /tmp/chez-ios-allowlist.symbols
for variant in production readback; do
  awk '$1 ~ /^_?jolt_wgpu_/ {sub(/^_/, "", $1); print $1}' \
    "/tmp/chez-ios-$variant.nm" | LC_ALL=C sort > "/tmp/chez-ios-$variant.symbols"
done
cp /tmp/chez-ios-allowlist.symbols /tmp/chez-ios-readback.expected
printf '%s\n' jolt_wgpu_test_readback >> /tmp/chez-ios-readback.expected
LC_ALL=C sort -o /tmp/chez-ios-readback.expected /tmp/chez-ios-readback.expected
diff -u /tmp/chez-ios-allowlist.symbols /tmp/chez-ios-production.symbols
diff -u /tmp/chez-ios-readback.expected /tmp/chez-ios-readback.symbols
```

Actual results (both diffs produce **zero bytes**, not a suppressed mismatch):

```text
production: 18 symbols; diff exit=0; diff stdout=''
readback: 19 symbols; diff exit=0; diff stdout=''
defcfn audit: 18 production + 1 gated; zero unresolved; 4 blocking
```

Production exported definitions, sorted (no deduplication; duplicate definitions
would also fail the diff):

```text
jolt_wgpu_attach_surface
jolt_wgpu_create_buffer
jolt_wgpu_create_context
jolt_wgpu_create_pipeline
jolt_wgpu_create_sampler
jolt_wgpu_create_texture
jolt_wgpu_create_texture_view
jolt_wgpu_destroy_context
jolt_wgpu_destroy_resource
jolt_wgpu_detach_surface
jolt_wgpu_last_error
jolt_wgpu_layout_version
jolt_wgpu_poll
jolt_wgpu_query_capabilities
jolt_wgpu_resize
jolt_wgpu_submit_frame
jolt_wgpu_write_buffer
jolt_wgpu_write_texture

```

The feature build adds exactly `jolt_wgpu_test_readback`, absent in production.
This equality concerns the public **`jolt_wgpu_*` namespace**. A static Rust
archive also contains Rust/runtime/dependency definitions and undefined Apple
system references; it is not a dylib whose entire global symbol table has only
eighteen entries. Nothing here proves final app-link symbol visibility or
successful execution of any entry.

## Confirm the Chez machine-type name

**CONFIRMED** against the design's `tpb64l` / `pb64l` class and the repository's
Chez **10.4.1** pin in `jolt-toolchain.edn`. Use **`tpb64l`** for the threaded
shell and GC-progress probe. `pb64l` is the nonthreaded variant and cannot
satisfy the unrelated-Scheme-thread collection requirement.

A fresh `git clone --depth 1 --branch v10.4.1
https://github.com/cisco/ChezScheme.git` was inspected at commit
`e95a7efbafa2cf3bd5343ea542e6bc909a7ab2c4`. This version's source mapping is
in `s/cmacros.ss`, not a checked-in `s/cmachine.h`.

Exact source lines from [s/cmacros.ss:376–382](https://github.com/cisco/ChezScheme/blob/e95a7efbafa2cf3bd5343ea542e6bc909a7ab2c4/s/cmacros.ss#L376-L382):

```scheme
(define-machine-types
  any
  pb        tpb
  pb32l     tpb32l
  pb32b     tpb32b
  pb64l     tpb64l
  pb64b     tpb64b
```

The macro creates `machine-type-alist` at line 373. The generated-name rule at
[configure:613–619](https://github.com/cisco/ChezScheme/blob/e95a7efbafa2cf3bd5343ea542e6bc909a7ab2c4/configure#L613-L619) is:

```sh
if [ $pbarch = yes ] ; then
    m=pb$bits$pbendian
    if [ "$defaultthreads" = yes ] ; then
        m=t$m
        defaultflagsm=t$defaultflagsm
    fi
fi
```

`configure:113` initializes `pbendian=l`; lines 524–525 recognize `aarch64` /
`arm64` as 64-bit. Thus the portable-bytecode name for arm64 little-endian is
`pb64l`, prefixed with `t` for threading. The machine name encodes bytecode
word width, endianness and threading, not an iOS OS suffix.
[s/machine.zuo:19–43](https://github.com/cisco/ChezScheme/blob/e95a7efbafa2cf3bd5343ea542e6bc909a7ab2c4/s/machine.zuo#L19-L43) maps the `t` prefix to
threading, `64` to word width, and `l` to `little`, then fills `tpbarch.def` /
`pbarch.def`. Those templates include `pthreads` only for the threaded form.
[BUILDING:149–151](https://github.com/cisco/ChezScheme/blob/e95a7efbafa2cf3bd5343ea542e6bc909a7ab2c4/BUILDING#L149-L151) explicitly documents `-m=tpb64l`
for a threaded 64-bit little-endian target without native-code compilation.
The same file's `tarm64ios` cross-build example is a native-code machine;
it does not change the portable-bytecode pin.

This retires uncertainty about the name, not iOS packaging, FFI availability,
performance, or the runtime's actual `(machine-type)` result. No Chez iOS
interpreter was compiled or run on this Linux host.

## Static registration manifest

A scan of every file under `src/cljc/` and `src/jolt/` found the following
nineteen `jolt_wgpu_*` `defcfn` forms, all in
`src/jolt/dao/postgraphics/wgpu.jolt`. No CLJC binding adds another wgpu
symbol. Names below are qualified by `dao.postgraphics.wgpu`.

| Jolt name | Source line | C name / registration string | Build | Blocking |
|---|---:|---|---|---|
| `layout-version` | 16 | `jolt_wgpu_layout_version` | production | no |
| `c-last-error` | 28 | `jolt_wgpu_last_error` | production | no |
| `c-create-context` | 29 | `jolt_wgpu_create_context` | production | yes |
| `c-destroy-context` | 30 | `jolt_wgpu_destroy_context` | production | no |
| `c-attach` | 31 | `jolt_wgpu_attach_surface` | production | no |
| `c-detach` | 32 | `jolt_wgpu_detach_surface` | production | no |
| `c-caps` | 33 | `jolt_wgpu_query_capabilities` | production | no |
| `c-buffer` | 34 | `jolt_wgpu_create_buffer` | production | no |
| `c-texture` | 35 | `jolt_wgpu_create_texture` | production | no |
| `c-view` | 36 | `jolt_wgpu_create_texture_view` | production | no |
| `c-sampler` | 37 | `jolt_wgpu_create_sampler` | production | no |
| `c-pipeline` | 38 | `jolt_wgpu_create_pipeline` | production | yes |
| `c-write-buffer` | 39 | `jolt_wgpu_write_buffer` | production | no |
| `c-write-texture` | 40 | `jolt_wgpu_write_texture` | production | no |
| `c-destroy-resource` | 41 | `jolt_wgpu_destroy_resource` | production | no |
| `c-resize` | 42 | `jolt_wgpu_resize` | production | no |
| `c-submit` | 43 | `jolt_wgpu_submit_frame` | production | yes |
| `c-poll` | 44 | `jolt_wgpu_poll` | production | yes |
| `c-readback` | 140 | `jolt_wgpu_test_readback` | test-readback | no |

Cross-check: **18/18 production forms match the production archive; 1/1 optional
form matches the readback archive; zero unresolved names in their intended
builds**. Calling `readback!` against production would fail to resolve
`jolt_wgpu_test_readback` by design. It defines that binding only when called,
so production namespace loading does not require it.

The shell must provide the C prototypes from design §4.2 and reference the
actual functions (which also makes the static linker pull their archive
members). After Chez initialization and boot-heap setup, register the following
inside `SDL_AppInit`, before loading user Scheme/Jolt code. `SDL_main` must
only enter `SDL_EnterAppMainCallbacks`; do not initialize Chez before it.

```c
/* Requires scheme.h and matching jolt-wgpu function declarations. */
#define REGISTER_WGPU(symbol) Sforeign_symbol(#symbol, (void *)(symbol))
REGISTER_WGPU(jolt_wgpu_layout_version);
REGISTER_WGPU(jolt_wgpu_last_error);
REGISTER_WGPU(jolt_wgpu_create_context);
REGISTER_WGPU(jolt_wgpu_destroy_context);
REGISTER_WGPU(jolt_wgpu_attach_surface);
REGISTER_WGPU(jolt_wgpu_detach_surface);
REGISTER_WGPU(jolt_wgpu_query_capabilities);
REGISTER_WGPU(jolt_wgpu_create_buffer);
REGISTER_WGPU(jolt_wgpu_create_texture);
REGISTER_WGPU(jolt_wgpu_create_texture_view);
REGISTER_WGPU(jolt_wgpu_create_sampler);
REGISTER_WGPU(jolt_wgpu_create_pipeline);
REGISTER_WGPU(jolt_wgpu_write_buffer);
REGISTER_WGPU(jolt_wgpu_write_texture);
REGISTER_WGPU(jolt_wgpu_destroy_resource);
REGISTER_WGPU(jolt_wgpu_resize);
REGISTER_WGPU(jolt_wgpu_submit_frame);
REGISTER_WGPU(jolt_wgpu_poll);
#ifdef JOLT_WGPU_TEST_READBACK
/* Define this shell macro only when Cargo used --features test-readback. */
REGISTER_WGPU(jolt_wgpu_test_readback);
#endif
#undef REGISTER_WGPU
```

Chez [c/foreign.c:188–204](https://github.com/cisco/ChezScheme/blob/e95a7efbafa2cf3bd5343ea542e6bc909a7ab2c4/c/foreign.c#L188-L204) inserts these name/address
pairs into `S_G.foreign_static`; lines 98–106 look up the same strings, and
lines 301–305 make `foreign-procedure` fail if a name has no entry. This supports
the registration design but is not an on-device resolution proof.

There is a known integration gap in the current handler: `wgpu.jolt:10–15`
unconditionally chooses a dylib filename and calls `(ffi/load-library library)`.
An environment variable supplies a string, so it cannot express Scheme/Jolt
`nil`. The later iOS integration must select the design's process-symbol path
(`load-library nil`, or skip the dylib load when explicitly using registered
symbols) before requiring this namespace. The name audit does not make the
current handler directly loadable on iOS. No handler changes were made here.

Also, `native/jolt-wgpu/src/surface.rs:230–237` deliberately returns `-8` for
`SURF_WINDOW` on targets other than macOS and Android; UIKit attachment is not
implemented yet. A headless Metal clear/draw/readback probe can exercise this
archive, but it does not prove SDL/UIKit window presentation.

## Collection during blocking foreign calls: device acceptance plan

**PLAN WRITTEN — NOT RUN.** Design §8.2 and
`docs/design/yin.repl-jolt-implementation.md:926–950` require a full collection
on another Scheme thread to complete while a long native call is still active.
Four current bindings carry `:blocking`: context creation, pipeline creation,
frame submission and polling. None has a `:string` argument. Caller-owned
`ffi/alloc` buffers, freed only after return, avoid moving-GC pointer hazards.

The pinned Jolt checkout (`25c3a8b7fd4b833412bd708a664e57b6ad67153f`) was inspected
read-only under the existing main checkout's `build/tools/jolt`:

- `stdlib/jolt/ffi.clj:1550–1570` explains collector safety and rejects string
  arguments on blocking calls.
- `jolt-core/jolt/backend_scheme/ffi.clj:473–495` selects
  `sa-foreign-procedure-blocking` / `foreign-procedure __collect_safe`.
- `host/chez/scheme-adapter-runtime.ss:930–932` expands that adapter to
  `(foreign-procedure __collect_safe name args res)`.

In Chez 10.4.1, [s/syntax.ss:9014](https://github.com/cisco/ChezScheme/blob/e95a7efbafa2cf3bd5343ea542e6bc909a7ab2c4/s/syntax.ss#L9014) maps `__collect_safe`
to `adjust-active`. [s/pb.ss:1611–1632](https://github.com/cisco/ChezScheme/blob/e95a7efbafa2cf3bd5343ea542e6bc909a7ab2c4/s/pb.ss#L1611-L1632) preserves it
in the portable-bytecode FFI descriptor; lines 1909–1937 route such calls to
the arena/libffi path rather than the ordinary prototype fast path.
[c/ffi.c:472–495](https://github.com/cisco/ChezScheme/blob/e95a7efbafa2cf3bd5343ea542e6bc909a7ab2c4/c/ffi.c#L472-L495) locks the descriptor, calls
`Sdeactivate_thread()`, runs `ffi_call`, then reactivates the thread and unlocks
the descriptor. That code is guarded by `PORTABLE_BYTECODE`, `ENABLE_LIBFFI`
and (for deactivation) `PTHREADS`. The later iOS Chez build must therefore use
`tpb64l` **with `--enable-libffi` and a working arm64-iOS libffi**, not assume
that a plain portable-bytecode build implements these blocking signatures.
No libffi cross-build or link proof was attempted here.

The SDL loop calls into Scheme once per `SDL_AppIterate`. Only that owner
thread calls the GPU shim. `SDL_AppEvent` stages observations without entering
Scheme; Rust polls completion and does not call Scheme back. This avoids the
native-callback cycle described by the design. Whether these properties hold
in a packaged app remains the following falsifiable device test:

1. On Apple hardware, link the readback archive and threaded bytecode Chez with
   libffi into an SDL3 development shell. Record hardware, OS, SDK, Rust, Chez,
   Jolt, libffi and archive hashes. Enforce `(machine-type) => tpb64l`; refuse a
   nonthreaded image or unavailable blocking FFI. Set a 30-second external
   watchdog for each trial, and collect monotonic native timestamps. Run long
   waits in a controlled headless test phase, outside the normal SDL tick. Keep
   the iOS main run loop responsive: a C test driver enters Scheme on one
   registered, plain non-fiber owner thread; only that owner calls the shim.
2. Initialize Chez and register the manifest inside `SDL_AppInit`, then load the
   handler through its explicit process-symbol path. Enumerate all nineteen
   names with `foreign-entry?` and bind them through the actual Jolt `defcfn`
   declarations, including explicitly defining the optional readback binding.
   Assert layout version `1`. An omitted registration in an isolated negative
   control must cause a missing-entry error. Prevent process-dynamic lookup
   from finding that omitted entry in the control (for example, restrict its
   final executable export visibility); otherwise the lookup test is not
   isolating static registration.
3. Exercise all entries safely: create a headless context/target, query caps,
   create/write resources, compile a pipeline, clear, draw, submit, poll and
   read back, then resize/detach/destroy and read diagnostics. Assert no
   missing-entry or ABI errors; clear/quad pixels must match the specified
   values within ±1/255. A headless success does not satisfy the separate
   future UIKit surface test; a UIKit attach returning current `-8` is a failure
   of that window test, not a symbol-resolution failure.
4. Add a **test-shell-only native gate** with pointer/integer arguments and the
   same collect-safe calling convention as `c-poll`. It sets a C atomic
   `entered` flag and holds the foreign call open until a separate native
   watchdog/coordinator releases it. It never enters Scheme. Use a 5-second
   observation window and a bounded native timeout so even a broken collector
   cannot leave a permanently stuck test. This sentinel validates the
   bytecode/libffi convention; it does not alone prove the real shim call.
5. Start the collector Scheme thread before the owner enters the gate. It waits
   for the C `entered` flag, records `gc-start`, performs `(collect
   (collect-maximum-generation))`, then records `gc-end` and sets a C atomic
   completion flag. The native coordinator releases the owner after observing
   that flag or the deadline. The flags live in native memory, with explicit
   atomic ordering; no Scheme mutex is held across the foreign call.
   **Pass only if `entered < gc-start < gc-end < native-exit`, with GC completing
   within 5 seconds and the native call still active.** Activity only after
   native return, deadline expiry, a deadlock, or a crash fails the trial.
6. Run an isolated negative control using the identical native gate bound
   without `:blocking`. Expect collection to remain incomplete while the native
   call is held, then complete after its bounded release. A positive control
   with no parked call must collect normally. If these controls do not behave
   as expected, reject the harness instead of claiming GC progress.
7. Repeat with the **real `c-poll(ctx, 1, ...)` binding** and pending GPU work.
   Record native entry/exit and the GC interval with test-only instrumentation
   inside the poll entry (added only in the later test build). Increase bounded
   GPU work until a collection fits within the real call. If GPU waits are too
   short, a test-only native gate inside that real entry may lengthen its
   lifetime; label that result as an instrumented boundary proof and report
   natural GPU-wait overlap separately. Require the same strict ordering as
   step 5 while the real Rust entry is active. A call that returns before GC
   finishes is inconclusive, never a pass. Repeat at least 20 times, checking
   output-buffer canaries, return codes, subsequent Scheme allocation and
   unrelated-thread progress. Exercise the other three blocking bindings too;
   report each observed overlap or lack of overlap separately.
8. Run with no native-to-Scheme callbacks and audit that only the SDL iteration
   owner invokes the shim. Save registration results, layout, pixels, control
   outcomes and the ordered timestamp records. Only then can the runtime
   static-resolution and collection risks be closed. The sentinel, source
   inspection and archive audit alone do not close them.

## Recorded gates and remaining work

| Gate | Result |
|---|---|
| Rust toolchain and iOS target installed | PASS; versions above |
| Release/locked iOS static archive | PASS with explicit staticlib selection; literal default `cargo build` FAILS on additional SDK-dependent outputs |
| Exact ABI allowlist, production and readback | PASS; 18 / 19 definitions; both diffs empty |
| Chez interpreter machine name | CONFIRMED: threaded `tpb64l`, nonthreaded `pb64l` |
| Registration manifest and binding audit | COMPLETE; zero unresolved names in corresponding builds; runtime resolution pending |
| On-device blocking-FFI collection probe | PLAN WRITTEN; NOT RUN |

The machine-name uncertainty is resolved. Static registration is bounded by a
complete name/address manifest and matching archive definitions; execution
remains unproven. The loader selection, bytecode/libffi packaging, SDK app
link, UIKit support, GPU behavior and GC proof remain later integration work.
Only this new build guide was changed; no Rust, CLJC, Jolt, demo, app or
configuration source was changed.

## W0b stage 2 — arm64 iOS Simulator substitution (2026-12-01)

**Owner-directed substitution:** no physical iPhone was available, so this
stage used the installed iPhone 17 Pro simulator (iOS 26.2) on an Apple-silicon
Mac running Xcode 27.2. This is simulator evidence only. It proves no behavior
on a physical iPhone. Device-only items remain device machine-type runtime
behavior and real-device GPU, lifecycle, and UIKit presentation.

The requested Rust target spelling `aarch64-apple-ios-simulator` is not in the
installed Rust 1.100.1 target list. That compiler names its arm64 simulator
target `aarch64-apple-ios-sim`; this canonical target was installed and used
for the same frozen Rust sources. No source or ABI changes were made. Exact
build command:

```sh
timeout 600s cargo rustc --lib --crate-type staticlib --release --locked \
  --target aarch64-apple-ios-sim
timeout 600s cargo rustc --lib --crate-type staticlib --release --locked \
  --target aarch64-apple-ios-sim --features test-readback
```

Both builds passed. `llvm-nm` from the matching Rust 1.100.1 LLVM 23 toolchain
was used; Xcode's LLVM reader rejected LLVM 23 bitcode in Rust standard
library archive members, so its partial output was not used. Exact namespace
diffs against `exports.darwin` (plus the gated readback symbol) were empty:

```text
production: 18 definitions; diff -u expected actual -> empty (0 bytes), exit 0
readback:   19 definitions; diff -u expected actual -> empty (0 bytes), exit 0
```

The audited archive SHA-256 values were:

```text
production  8f575a65e9b43096a50c112eef25216d2e0b9a9bc042761f31592ddbec966511
readback    73ae4d8f61e37773a454acf5404b47fd8a3110af8ce37d75ae6aa7d8d0ae49e3
```

The Chez substitution is narrower than a runtime result: the host's
Homebrew Chez 10.4.1 package supplies the `tarm64osx` machine and a macOS
library, not an iOS Simulator Chez library. Its host machine type is relevant
to a macOS-host process probe only. The DESIGN's `tpb64l` source-level
confirmation remains intact, but no `(machine-type)` was observed in an iOS
Simulator Chez process; runtime behavior of the device image also remains
unverified. The installed simulator runtime is iOS 26.2, not macOS userland,
and a macOS Chez library cannot be substituted for a simulator-linked Chez
runtime without invalidating this gate.

### Stage 2 gate record

| Gate | Result |
|---|---|
| Simulator-target release staticlib | PASS using Rust's canonical `aarch64-apple-ios-sim` spelling |
| Exact public-symbol audit | PASS: production 18/18 and readback 19/19; both diffs empty |
| Chez static registration and calls from interpreter | NOT RUN: no simulator-built Chez runtime/library or simulator harness was available; archive symbol equality is not runtime resolution |
| `SURF_HEADLESS` Metal clear/draw/readback from interpreter | NOT RUN: no simulator interpreter harness; no pixels or ±1/255 claim are made. The simulator GPU path is real Metal and this probe remains meaningful when run. |
| GC during blocking FFI strict timestamp ordering | NOT RUN: requires the threaded simulator Chez/libffi runtime and its native gate harness; no GC progress claim is made |
| Physical-device checks | NOT RUN: physical iPhone unavailable; device `tpb64l` runtime, GPU, UIKit, and lifecycle remain device-only |

The static archive gates close only the simulator-target build and exported
namespace checks. They do not close any runtime gate. The requested
interpreter-driven probe plan must be resumed once a simulator-compatible
threaded Chez 10.4.1 plus libffi build is available. No C-ABI, Rust, CLJC,
demo, app, dependency, or configuration files were changed for this stage.
