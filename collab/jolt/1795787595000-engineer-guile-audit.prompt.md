Created-GMT: 2026-11-27 13:53:15 GMT
Created-Local: 2026-11-27 20:53:15 +0700 (+07)
Coding-Agent: glm
Session-ID: 15308042-67d1-4e81-b847-49f8c98fdafa

# Task: guile-audit

Role: VM & Host Adapter Engineer

Implementers:
- Model: glm-5.3 | Assigned: 2026-11-27 20:53:15 +0700 (+07) | Status: active | Rationale: Phase 2a Guile 3.0.11 semantics audit and decisive executable witnesses

Perform Phase 2a (Semantics Audit) of the Guile port on branch `guile/audit` in `/Users/sto/workspace/jolt-guile-audit`.

Read first:
- `host/scheme-adapter/TARGET-CONTRACT.md`
- `host/scheme-adapter/CONTRACT.txt`
- `host/scheme-adapter/THREADS.md`
- `host/scheme-adapter/guile.ss` (note: its SRFI-18 comments are stale for Guile 3.0.11; `(srfi srfi-18)` is gone and the real surface is `(ice-9 threads)` + fluids)
- `git show origin/gambit-ffi-p1:p1a/AUDIT.md` (format and method precedent)

Method rules (mandatory):
- **Doc first.** Cite the Guile 3.0.11 manual / documented API before reading implementation source. Read source only where the docs leave the pinned semantics undetermined, and state which row it resolves.
- **Decisive witnesses before implementation.** Every "must verify" row gets a small executable program under `host/guile/witnesses/` with a watchdog (a deadlock is a recorded failure) AND a negative control that proves the witness can fail.
- Run the witnesses on `/opt/homebrew/opt/guile/bin/guile` (GNU Guile 3.0.11 on darwin-arm64). Also check `linux-x86_64` via `ssh shiva.stigmergy.systems` or `jupiter.stigmergy.systems` if Guile is available there, or mark Linux-specific items clearly.

Cover all 10 audit areas and give **GO**, **PARTIAL**, or **NO-GO** per capability in `host/guile/AUDIT.md`:
1. **Reader and emit parity:** reader options needed at boot for jolt's emitted Scheme to read identically (case sensitivity — Guile is case-insensitive by default!, square brackets, datum & block comments, string escapes, numbers, bytevector literals).
2. **Threads:** `(ice-9 threads)` + fluids over `CONTRACT.txt` `threads` tier: `fork-thread` parameter inheritance including under nested `parameterize`, non-recursive `make-mutex` re-acquire behavior, no lost wakeups on `condition-wait`, numeric `get-thread-id` + `sa-thread-id-of` mapping, `memory-order-acquire` / `memory-order-release` fence decision.
3. **Continuations:** one-shot `sa-call-with-escape-continuation` wrapper with spent flag (second use raises, post-return raises) + `dynamic-wind` unwind so `finally` runs; fibers tier feasibility vs OS-thread fallback.
4. **FFI:** `(system foreign)` atomic `errno` capture at call boundary (concurrent calls with distinct errnos; post-capture clobber must not leak), whether GC completes on another thread while one thread sits in a C call (witness W2), whether a foreign pthread can enter Scheme or must refuse, callback lifetime under GC, `dlopen`/`dlsym` resolution order and error reporting.
5. **GC and pinning:** Boehm non-moving `sa-lock-object`/`sa-unlock-object` no-ops proven with a GC during a held bytevector pointer; real `sa-gc-collect`; `sa-gc-max-generation`, `sa-bytes-allocated`, `sa-total-memory-bytes`.
6. **I/O:** `realpath` through symlinks, exclusive create (`O_CREAT|O_EXCL`), advisory locking (`fcntl`), directory sync, `sa-file-mtime-ms`, subprocess support (`sa-run-process`), non-blocking sockets, UDP + poller (decides DHT and WebSocket parity).
7. **Native compile:** `compile-file` to `.go`, AOT cache mapping, auto-compile behavior and cache dir, `sa-make-boot-file` raising.
8. **Cryptography:** BLAKE3, SHA-256, Ed25519, and randomness on Guile (native or via FFI/libcrypto).
9. **Performance:** boot and eval wall times, interpreted and compiled, on Guile 3.0.11.
10. **Platform:** darwin-arm64 vs linux-x86_64 differences.

Commit `host/guile/AUDIT.md` and `host/guile/witnesses/` on `guile/audit` (imperative commit message, no AI attribution per `AI_POLICY.md`).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report the capability matrix (GO/PARTIAL/NO-GO), witness pass/fail counts, commit SHA, and any surprises.
