# Phase 5a — `guile/ffi`

```text
Created-GMT: 2026-11-30 00:00:00 GMT
Created-Local: 2026-11-30 07:00:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: codex
Session-ID: pending (provider-generated)
```

**Passed on Darwin arm64 and Linux x86-64.** Pushed `guile/ffi` and verified the remote tip at `8597bb9e80b4323adf069d7d901aceec6a7fc118`. The worktree is clean.

- `195c6942` records the Phase 4 D4/D6 transcript and EOF evidence for both platforms.
- `8597bb9e` implements and qualifies the Phase 5a FFI surface.

## Capability disposition

| Capability | Disposition | Gate evidence |
|---|---|---|
| Fixed-signature named, scoped, and pointer calls | Qualified for the tested scalar, pointer, and UTF-8 shapes. Library handles stay rooted. Missing symbols, libraries, and dependencies produce diagnostics. | `guileffi` named call, colliding scoped symbols, signed widths, pointer round trip, and loader failure rows |
| Native memory | Qualified for allocation, zeroing, typed reads and writes, overlap-safe copy, and binary and sliced byte transfers. | `guileffi` memory and byte-transfer rows |
| Boundary errno and blocking calls | Qualified. Both threads retained their own captured errno after clobbering, and GC advanced inside the C-active interval with live data intact. Late lookup refuses with `jolt.ffi/errno: Guile requires :capture-native-error at the call boundary`. | `guileffi` errno and GC rows |
| Callables | Same-thread callables and attached `[:int32] → :int32` callables qualified. Other attached signatures and ordinary string results refuse with `jolt.ffi/foreign-callable: signature is unsupported on the guile target`. | `guileffi` same-thread, two-pthread, exception-barrier, and refusal rows |
| Socket POSIX calls | Qualified through fixed-signature `ioctl` and `fcntl` wrappers. | `guileffi` out-parameter and descriptor-flag rows |
| SHA-256, Ed25519, entropy, and BLAKE3 | Qualified. Ed25519 passed key derivation, signing, verification, and tamper rejection. The Linux runtime-only check passed with `libcrypto.so.3` and no unversioned symlink. Missing EVP support raises a named capability error. | `guileffi`, `guilesourceload`, and `runtime-only-libcrypto.log` |
| Variadics, by-value signatures, layouts, C `char`, typed bulk arrays, direct buffers, AOT exports, auto arenas, GC stall reporting, the Chez stack probe, and generic system-library discovery | Refused with operation-specific messages asserted by name. | `guileffi` refusal rows and the [exact messages](/Users/sto/workspace/jolt-guile-ffi/host/guile/ffi/README.md) |
| Durable file stores, DHT stores, and signed-name and head integration | Deferred to 5b. The Yin transcript asserts `Only the mem index store is available on the guile target` and then evaluates successfully. | `guileyinrepl` post-reset store refusal, subsequent eval, quit, and EOF |

**`free-callable` passed on both ABIs.** Two foreign pthreads invoked the returned address after forced GC with Scheme-local callable references dropped. Both caught `jolt.ffi/free-callable: callable is in use` on self-free. The owner detached while both calls were delayed, joined after both returned out of the trampoline, observed results `41` and `42`, and freed the attached closure synchronously.

## Evidence

Darwin paths are relative to `/Users/sto/workspace/jolt-guile-ffi`. Linux paths are under `jupiter:/home/sto/ci/jolt-guile-5a.WV6qTH`.

| Gate | Darwin arm64 | Linux x86-64 |
|---|---|---|
| Phase 4 transcript and EOF | `/Users/sto/workspace/jolt-guile-repl/build/guile/guileyinrepl/run.kwqNmV/` | `jolt/build/guile/guileyinrepl/run.S3krXo/` and `phase4-provisioned.log` |
| `guileffi` | `build/guile/guileffi/run.VxXKxN/gate.log` | `phase5/build/guile/guileffi/run.uNWQwM/gate.log` |
| Phase 5a transcript and EOF | `build/guile/guileyinrepl/run.AvKORJ/` | `phase5/build/guile/guileyinrepl/run.wuazDa/` and `phase5-yin.log` |
| Regressions | `build/guile/guilecheck/run.qBAIgy/`, `build/guile/adaptercheck/run.008z9s/`, and `build/guile/phase5a-final/` | `phase5/build/guile/phase5a-regressions/` |

`guilecheck` passed **141/0** on each platform. Both `adaptercheck` legs, `gambitffi`, `gambitcheck`, `deadhost`, and `emittedheads` passed. Gambit provenance was recorded under `build/gambit-ffi/provenance/` on each host.

I used jupiter after shiva’s SSH host key could not be verified. Jupiter used a scratch build of Guile 3.0.11 and the paired Datomworld launcher at `20dbfe76`. Yin exposed the pure FFI queries through its host module. The emitted Jolt gate exercised named calls and callbacks. The Yin transcript and its exercised bindings were stable during the runs, and the final FFI-only edits were covered by the later ABI reruns.

The verification used watchdogged `make guileffi`, `make guileyinrepl`, and the regression targets above with `JOLT_REQUIRE_GUILE=1` and explicit `CHEZ`, `JOLT_CHEZ`, `GAMBIT_PREFIX`, and `GUILE_PREFIX`. I recorded the Gambit pins with `sh host/gambit/ffi/record-toolchain.sh "$GAMBIT_PREFIX"` and published with `git push -u origin guile/ffi`.

No Phase 5a checks remain pending.
