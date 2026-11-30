## Phase 3b · `guile/adapter-gates`

Implemented and pushed commit `73d6fdca650ed1d46c54580ec7c5ccfaa1122888` to `origin/guile/adapter-gates`. The worktree is clean. All 12 slice 3b gates passed on Darwin arm64 with Guile 3.0.11, Chez 10.4.1, and Gambit 4.9.8.

| Gates | Artifacts and outcomes |
| --- | --- |
| `guilegen`, `guilegencheck` | Generated `host/guile/records-guile.ss` from the four Chez record sources. Fresh output matched byte-for-byte. |
| `guileseed`, `guileseedcheck` | Minted `host/guile/seed/{prelude,image}.ss`. Both files matched a fresh cross-mint byte-for-byte. |
| `guilekernel`, `guileboot`, `guileeval` | Built the Guile platform library. Kernel contention ran the thunk once. Full boot reached `BOOT-OK`. Eval verified compiler reset, atomic protocol and instance cache emission, traced catches, once closures, and the named FFI refusal. `guileeval` retained `emitted.ss`. |
| `guileunbound`, `guilevars`, `guilestatics`, `guiletwins` | The injected untaken-branch reference produced a warning. The loaded sources had no unresolved names, and the seed had no unbound var roots. All nine reviewed static or constructor exceptions raised named refusals. Derived call and value-position checks passed. |
| `guileprofile` | Full, repl, and kernel passed in separate processes. The repl profile returned the named public regex refusal. |

`adaptercheck` passed on both hosts, and `guilecheck` passed 132 assertions. `gambitgencheck`, `gambitseedcheck`, `gambitcheck`, `deadhost`, `portcheck`, `mirrordrift`, `emittedheads`, and `selfhost` passed. An absent Guile skipped in optional mode. Required mode rejected both an absent executable and a wrong interpreter. [Gate logs](/Users/sto/workspace/jolt-guile-adapter-gates/build/guile/phase3b-final)

```sh
chez="$HOME/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme"
gambit="$HOME/.local/share/mise/installs/gambit/4.9.8"
guile="$HOME/.local/share/mise/installs/guile/3.0.11"

timeout 900 make remint CHEZ="$chez"
timeout 90 sh host/gambit/ffi/record-toolchain.sh "$gambit"
# Run once for each gate named above.
timeout 480 env JOLT_CHEZ="$chez" make "$gate" CHEZ="$chez" \
  GAMBIT_PREFIX="$gambit" GUILE_PREFIX="$guile" JOLT_REQUIRE_GUILE=1
```

**Decisions.** The repl profile retains regex support internally for the compiler and refuses the public regex operations. Guile publishes protocol cache entries through the atomic site accessors and resolves devirtualized calls without the legacy mutable site cache.

**Open.** The base contained neither a `guilesourceload` target nor a Guile source-loader driver, so there was no existing gate to wire. That remains Phase 4 work.
