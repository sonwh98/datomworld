**Task:** Phase 3 slice 3c — Guile adapter CI  
**Role:** Engineer (implementation)  
**Coding agent:** Codex (`gpt-6.2-sol`)  
**Branch:** `guile/adapter-ci` from `e0ccc87a`  
**Status:** Pushed to `origin` with a clean worktree. Darwin arm64 qualification passed locally. Hosted CI verification remains with the orchestrator.

### Conditional audit

Slice 3b already added `:guile {:unsafe-prefix ""}` and selected it for mint and boot. I verified the branches below and added emitted-form and evaluation assertions without changing the compiler sources.

| Emitter site under `jolt-core/jolt/` | Guile branch verified |
|---|---|
| `backend_scheme/session.clj:76–84` | Explicit Guile entry selects checked primitives. Chez remains the default target. |
| `backend_scheme.clj:865` | Generic indexed lookup emits `jolt-nth`. |
| `backend_scheme.clj:978` | Traced catch saves and restores virtual registers 2 and 12. |
| `backend_scheme/interop.clj:214` | Supported host methods use `jolt-host-call`. Other methods and fields use generic dispatch, including proven receivers, with no Chez field cache. |
| `backend_scheme/calls.clj:313` | Tail sites emit quoted pairs. |
| `backend_scheme/calls.clj:371` | Returning calls use the generic two-slot restore. |
| `backend_scheme/lambda.clj:161` | Once closures clear captures with `jolt-nil`. |
| `backend_scheme/lambda.clj:198` | Traced functions use the generic arity clause. |
| `backend_scheme/lambda.clj:284` | Overlapping fixed and rest arities use `case-lambda`. |
| `backend_scheme/lambda.clj:321` | Once-closure capture reads use `vector-ref`. |
| `backend_scheme/ffi.clj:480–504` | Named and scoped forms emit adapter syntax for plain, blocking, and native-error calls. Tests check both emitted branches and evaluate the Phase 3 refusal. |
| `backend_scheme/ffi.clj:635` | Fixed pointer calls use the generic constructor. I bound its Guile address helper to a catchable `jolt.ffi/pointer-fn` refusal. |
| `backend_scheme/ffi.clj:642` | The Guile guard rejects by-value signatures before aggregate emission. |
| `backend_scheme/ffi.clj:652` | The Guile guard rejects both declared and inferred variadic tails before runtime compilation. |
| `backend_scheme/ffi.clj:790` | Layouts raise a named refusal before Chez `ftype` syntax can expand. |
| `backend_scheme/ffi.clj:798–809` | Callables take the Guile refusal before either host-specific callback emitter. |

### CI and P3 follow-ups

- The four Linux x86-64 shards include all 11 self-contained Guile gates and the existing `adaptercheck` behind required `test`. Shard 1 also runs the 13 witnesses. The opt-in setup action builds and caches checksum-pinned Guile 3.0.11 with matching headers, a C11 toolchain, libffi, and pkg-config.
- The independent `macos-15` arm64 job runs the same Guile gates and witnesses. Provisioned jobs use `JOLT_REQUIRE_GUILE=1`. Both platforms archive toolchain details, verdicts, exit status, and transcripts. Witnesses run in scratch copies, preserving the checked-in Darwin baseline. Datomworld verification stays private.
- Completed all four P3 follow-ups. `guilekernel` now exercises record construction and field reads, `guilecheck` probes the profiling fallbacks and requires at least one passing assertion, and the generated record header names `make guilegen`. No P3 riders were deferred.
- Both Gambit and Guile seed and record drift checks passed. Compiler and core-overlay sources were untouched, so verification mints sufficed.

### Darwin arm64 evidence

All Make invocations used `CHEZ="$JOLT_CHEZ"`, `GAMBIT_PREFIX="$p/gambit/4.9.8"`, and `GUILE_PREFIX="$p/guile/3.0.11"`, with `p="$HOME/.local/share/mise/installs"` and `JOLT_CHEZ="$p/chezscheme/10.4.1/bin/scheme"`.

| Command with those assignments | Outcome |
|---|---|
| `gtimeout 1200 make -k adaptercheck guilecheck guilekernel guileeval guileboot guilegencheck guileseedcheck guilevars guilestatics guiletwins guileprofile guileunbound gambitgencheck gambitseedcheck gambitcheck deadhost emittedheads selfhost` | Both adapter legs passed, `guilecheck` reported 141 passed and 0 failed, and all listed targets except the initial `gambitcheck` passed. [Gate log](/Users/sto/workspace/jolt-guile-adapter-ci/build/guile-3c/gates.log) |
| `gtimeout 60 sh host/gambit/ffi/record-toolchain.sh "$p/gambit/4.9.8"` then `gtimeout 480 make gambitcheck` | Recorded the fresh worktree’s missing Gambit toolchain provenance and reran only the failing gate. It passed with zero failures. [Gambit log](/Users/sto/workspace/jolt-guile-adapter-ci/build/guile-3c/gambitcheck.log) |
| `gtimeout 480 make -k guileeval guileboot guileunbound deadhost emittedheads` | All passed after the final pointer-refusal and trace assertions. [Final emitter log](/Users/sto/workspace/jolt-guile-adapter-ci/build/guile-3c/final-emitter-gates.log) |
| `gtimeout 240 make portcheck mirrordrift` | Both passed. [Host checks](/Users/sto/workspace/jolt-guile-adapter-ci/build/guile-3c/host-checks.log) |
| `gtimeout 1200 sh ci/guile-witnesses.sh build/guile-3c/witnesses` with the pinned `GUILE_PREFIX` and OpenSSL library path | All 13 passed. The supplementary native fence disassembly showed `stlr`, `ldar`, `dmb ish`, and `dmb ishld`. [Witness transcript](/Users/sto/workspace/jolt-guile-adapter-ci/build/guile-3c/witnesses/witnesses.log) · [Disassembly](/Users/sto/workspace/jolt-guile-adapter-ci/build/guile/fence-jit/native.log) |
| `make -s ci-shard-list SHARD-SET=test SHARD=<1–4> SHARDS=4`, YAML parsing, shell syntax checks, and `git diff --check` | Passed. Each Guile target and `adaptercheck` appeared exactly once. `guilecheck` skipped an absent interpreter in optional mode and failed for both an absent and a wrong interpreter in required mode. [CI validation](/Users/sto/workspace/jolt-guile-adapter-ci/build/guile-3c/ci-validation.log) |

### Commits and remaining verification

- `0018f9f03b02dfe57b9f73add1e477ccce28a3dd` — `test(guile): qualify generic emitter and adapter behavior`
- `04ed5699cf20fd81ccfd924c65ffc2d7a254ddd7` — `ci(guile): qualify Phase 3 on Linux and Darwin`

Hosted Linux x86-64 ABI results, the required `test` status, and hosted Darwin results are pending orchestrator verification. Real public FFI execution through a scoped address remains Phase 5 work.
