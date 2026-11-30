Created-GMT: 2026-11-28 00:13:30 GMT
Created-Local: 2026-11-28 07:13:30 +0700 (+07)
Coding-Agent: agy
Session-ID: pending (provider-generated)

# Task: guile-design

Role: Software Architect

Implementers:
- Model: gemini-4-argon-high | Assigned: 2026-11-28 07:13:30 +0700 (+07) | Status: active | Rationale: Phase 2b Architect design for the Guile port based on accepted Phase 2a AUDIT.md (f5c80d00)

Produce the Phase 2b Architecture & Implementation Design for the Guile 3.0.11 port in `host/guile/DESIGN.md` on branch `guile/design` in `/Users/sto/workspace/jolt-guile-design` (branched from `guile/audit` `f5c80d00`).

Read first:
- `host/guile/AUDIT.md` (the accepted Phase 2a capability matrix and findings)
- `host/scheme-adapter/TARGET-CONTRACT.md`, `host/scheme-adapter/CONTRACT.txt`, `host/scheme-adapter/THREADS.md`
- `host/gambit/` (reference implementation: `scheme-adapter-runtime.ss`, `rt-core.ss`, `prelude-shims.ss`, `hasheq.ss`, `gen-records.ss`, `gen-seed.ss`, `source-loader.ss`, `yin-repl-boot.ss`, `build-yin-session.py`, `ffi/`)
- `jolt-core/jolt/backend_scheme.clj` (`target-prims` and `:gambit`/`:chez` conditionals)
- `Makefile` (`gambit*` gate targets)

Design deliverables in `host/guile/DESIGN.md`:
1. **Layout under `host/guile/`:** runtime files, generated/minted artifacts (`records-guile.ss`, `host/guile/seed/`), C shim(s) if needed (e.g. `fcntl` lock / `atomic_thread_fence` / `stat` if not pure FFI).
2. **Generalization vs mirroring:** which Gambit-lane pieces are generalized to take a target parameter (e.g. `gen-records.ss`, `gen-seed.ss`, `source-loader.ss`, `yin-repl-boot.ss`, `build-yin-session.py`) and which are Guile-specific.
3. **Contract & pinned-semantics implementation plan:**
   - Reader boot options (`r6rs-hex-escapes`, `r7rs-symbols`)
   - Threads (`(ice-9 threads)` + `(make-mutex 'allow-external-unlock)`, fluid-based `make-thread-parameter` fork-inheritance, numeric `get-thread-id` + `sa-thread-id-of`)
   - Standalone `memory-order-acquire` / `memory-order-release` fences (must establish ordering in `seq.ss`'s publication pattern, e.g. compiled C `atomic_thread_fence` helper)
   - One-shot `sa-call-with-escape-continuation` (`call-with-prompt` with per-call prompt tag + `dynamic-wind` out-guard `spent` flag)
   - FFI (`#:return-errno? #t`, callable `<pointer>` registry for `sa-foreign-callable-entry-point`, `sa-foreign-procedure-blocking` collect-safety)
   - `sa-bytes-allocated` live-heap estimate (`gc-stats` occupied heap)
   - Signed FFI `stat` for `sa-file-mtime-ms`
4. **Emitter target:** `:guile` in `backend_scheme.clj` `target-prims` (`:unsafe-prefix ""`) and audit of every `:gambit`/`:chez` conditional so `:guile` takes the generic path.
5. **Degradation matrix:** `sa-compile-file` / `sa-make-boot-file` (raising per `CONTRACT.txt:312-319`, while noting `.go` bytecode/JIT), `sa-fasl-write`/`read`, `sa-profile-*`, `sa-stack-walk`, `sa-term-open`, etc.
6. **Gate list & CI wiring:** `guilegen`, `guilegencheck`, `guileseed`, `guileseedcheck`, `guilecheck`, `guilekernel`, `guileeval`, `guileboot`, `guileunbound`, `guilevars`, `guilestatics`, `guiletwins`, `guileprofile`, `guileyinrepl`, `guileffi`, `guiledht`, `guiledht-durable` (with `JOLT_REQUIRE_GUILE=1` in CI).
7. **Slice plan for Phases 3–5** (3a `guile/adapter-core`, 3b `guile/adapter-gates`, 3c `guile/adapter-ci`, 4 `guile/repl`, 5 `guile/ffi` & `guile/stores`) and **Risk register**.

Commit `host/guile/DESIGN.md` on `guile/design` (imperative message, no AI attribution). Do not edit code outside `host/guile/DESIGN.md`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Report the commit SHA and a concise summary of the design decisions and slice plan.
