**Created-GMT** 2026-11-28 12:55 GMT  
**Created-Local** 2026-11-28 19:55 +0700  
**Coding-Agent** Codex  
**Session-ID** Pending, resumes `14711323-499e-4fc4-8fe6-06d3ea0618a5`  
**Role** Engineer, r5  
**Branch** `guile/adapter-core` at `c02320c5`

All four findings are addressed. The worktree is clean. `DESIGN.md` and `AUDIT.md` are untouched.

| Finding | Disposition and evidence | Commit |
|---|---|---|
| P1-6 native JIT ordering | Captured and disassembled Guile 3.0.11’s native code on macOS arm64. The producer executes the payload `STR` at `0x78`, fence dispatch at `0x188`, then publication `STLR` at `0x1c4`. The consumer executes observation `LDAR` at `0x4c`, fence dispatch at `0x160`, then payload `LDR` at `0x1b8`. The optimized C helper emits `DMB ISH` and `DMB ISHLD`. The gate points to the reproducible witness. Native verification covered arm64. [Witness](/Users/sto/workspace/jolt-guile-adapter-core/host/guile/witnesses/w2-fence-jit.scm) | `c02320c5` |
| P1-6 cache validation | The PIC probe compares all six dispatch answers with `protocol-resolve` after each of 240 registrations, tracks a completion watermark per tag, and checks every descriptor/method pair in each sampled payload. The instance-site probe compares against `instance-check-walk`, bypassing the verdict memo, after each hierarchy or class-arm registration and after the live verdict flip. It also checks all six state fields in sampled payloads. [Cache probes](/Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss:782) | `c02320c5` |
| P1-5 prerequisite failures | Both recipes exit immediately on helper-build or cache-directory failure. Each injected failure returned make exit `2`, and the wrapper confirmed neither probe started. [Makefile](/Users/sto/workspace/jolt-guile-adapter-core/Makefile:1517) | `2d8f8232` |
| P2-7 subprocess cleanup | All six pipe endpoints remain in cleanup scope through configuration, which now finishes before spawn. The reviewer’s injected fault returned `(11 11 ECHILD)`, confirming the same descriptor count and no child. The gate also injects a fault on the third port. The successful UTF-16 repro returned `("UTF-16" (1 1 1))`. [Runtime](/Users/sto/workspace/jolt-guile-adapter-core/host/guile/scheme-adapter-runtime.ss:200) | `29284d0e`, `c02320c5` |
| P2-10 thread probes | The broadcaster waits for all four workers to enter the condition wait under the shared mutex. The timed self-acquire uses native `lock-mutex` with a deadline on an adapter-created mutex and checks both the timeout result and elapsed time. [Thread probes](/Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss:283) | `c02320c5` |

**Foreground verification**

- `gtimeout 135s make guilecheck` → **132 passed, 0 failed**.
- `CHEZ="$(mise exec chezscheme@10.4.1 -- which scheme)" gtimeout 75s make adaptercheck` → Chez and Guile passed all 149 contract names. Guile expanded 20 syntax forms.
- `GUILE_JIT_THRESHOLD=0 gtimeout 135s make guilecheck` → **132 passed, 0 failed** with eager JIT.
- `gtimeout 30s "$G" --no-auto-compile -s host/guile/witnesses/w2-threads.scm` → `W2-VERDICT: PASS`, with `G="$(mise where guile@3.0.11)/bin/guile"`.
- `gtimeout 30s "$G" --no-auto-compile -l host/guile/boot.ss -s build/guile/r5/repros.scm` → exit `0`. Escape reuse raised the expired-continuation error, the multimethod miss returned `#f`, and both subprocess repros produced the results above. Guile accepted the invalid encoding string at setup, so the injected exception exercised the failure path.
- For each `target` in `guilecheck adaptercheck`, the commands below returned make exit `2`. The prerequisite runs left the probe-start marker absent.

```sh
JOLT_REQUIRE_GUILE=1 gtimeout 30s make "$target" GUILE_GUILE=/usr/bin/true
gtimeout 30s make "$target" GUILE_GUILE="$PWD/build/guile/r5/guile-wrapper" MAKE=/usr/bin/false
PATH="$PWD/build/guile/r5:$PATH" gtimeout 30s make "$target" GUILE_GUILE="$PWD/build/guile/r5/guile-wrapper" MAKE=/usr/bin/true
```

The exact JIT capture and `xcrun llvm-objdump` commands are recorded in the witness. [Native reproduction commands](/Users/sto/workspace/jolt-guile-adapter-core/host/guile/witnesses/w2-fence-jit.scm:5)
