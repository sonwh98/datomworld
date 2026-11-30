Running `make guilecheck` with the r4 fixes and expanded verification probes, waiting for it to finish.
Running `make guilecheck` after fixing the `let*` binding in the unwind-escape check, waiting for completion.
Running `make guilecheck`, `make adaptercheck` (positive, `/usr/bin/true` fake-interpreter rejection, missing-interpreter failure under `JOLT_REQUIRE_GUILE=1`, and optional skip), plus `gambitgencheck`, `deadhost`, `emittedheads`, `portcheck`, and `mirrordrift`.
`gambitcheck` passed with 0 failures (`gambitcheck: PASS — gambit adapter + shims verified on native gsi`), and I'm waiting for Chez `threadsafety` and `pic` suites to finish.
**Created-GMT** 2026-11-28 12:12 GMT  
**Created-Local** 2026-11-28 19:12 +0700 (Asia/Ho_Chi_Minh)  
**Coding-Agent** antigravity  
**Conversation-ID** 14711323-499e-4fc4-8fe6-06d3ea0618a5  
**Task** Resolve 3a adversarial review findings (r4) on `guile/adapter-core` (`7ae7754a`, `32fb47e3`, `58b4fe3c`)

All 6 P1 and 4 P2 findings from [1795863500000-reviewer-guile-adapter-core.gpt-6.2-sol.findings.md](file:///Users/sto/workspace/datomworld/collab/jolt/1795863500000-reviewer-guile-adapter-core.gpt-6.2-sol.findings.md) have been resolved and verified on branch `guile/adapter-core` ([DESIGN.md](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/DESIGN.md) and [AUDIT.md](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/AUDIT.md) untouched; clean working tree).

### Per-Finding Disposition

1. **P1 — Escape reuse during unwind (Fixed)**:
   - [scheme-adapter-runtime.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/scheme-adapter-runtime.ss#L477-L483): Set `spent` to `#t` before calling `abort-to-prompt` inside `sa-call-with-escape-continuation`, so invoking the same escape inside an inner `dynamic-wind` cleanup raises `"jolt.guile: escape continuation has expired"`.
   - [guilecheck.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss#L404-L433): Added the exact `dynamic-wind` unwind repro verifying cleanup retry raises while `'first` is still delivered, plus nested inner-first unwind order, enclosing-escape expiration, and exception-unwind expiration.
2. **P1 — Premature GC heap-ceiling advertisement (Fixed)**:
   - [scheme-adapter-runtime.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/scheme-adapter-runtime.ss#L329-L331): Updated `sa-gc-install-after-collect!` to return `#f` until the ceiling policy in [rt.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/chez/rt.ss) is qualified per `DESIGN.md`.
   - [guilecheck.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss#L466-L488): Asserted `sa-gc-install-after-collect!` returns `#f`, and added real 16 MiB large-bytevector retention/release checks across `sa-gc-collect` measuring `sa-bytes-allocated` and `sa-total-memory-bytes`.
3. **P1 — Normal multimethod constructor `make-multifn` (Fixed)**:
   - [multimethods.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/chez/multimethods.ss#L109-L111): Changed `make-multifn`'s cache initialization from `(new-mm-table)` to `(sa-mm-cache-make key-hash jolt=)`.
   - [guilecheck.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss#L925-L936): Switched `7f` to construct multimethods via `jolt-defmulti-setup` and added a direct non-exact dispatch assertion on a freshly built `defmulti`.
4. **P1 — Stale instance verdict publication (Fixed)**:
   - [records-interop.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/chez/java/records-interop.ss#L30-L47), [host-class.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/chez/java/host-class.ss#L23-L27), and [rt-core.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/rt-core.ss#L405-L409): Updated `register-instance-check-arm!`, `register-instance-check-user-arm!`, and `register-class-arm!` to store the updated arm lists/hooks before `memory-order-release` and `sa-epoch-bump!`, preventing a miss from stamping an old-arm verdict with the bumped epoch.
   - [guilecheck.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss#L859-L893): Added a concurrent `register-instance-check-arm!` dynamic `#f -> #t` verdict-flip race under `jolt-instance-site`.
5. **P1 — Required-mode `adaptercheck` / `guilecheck` recipe (Fixed)**:
   - [Makefile](file:///Users/sto/workspace/jolt-guile-adapter-core/Makefile#L1517-L1557) and [Makefile](file:///Users/sto/workspace/jolt-guile-adapter-core/Makefile#L1946-L1957): Added `GUILE-CHECK-INTERP` verifying the configured `$(GUILE_GUILE)` responds as GNU Guile `3.0.11` under a 10s watchdog, wrapped `adaptercheck` (60s) and `guilecheck` (120s) under [watchdog.sh](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/witnesses/watchdog.sh), and asserted positive output tokens (`adaptercheck (guile): guile adapter contract satisfied` / `guilecheck summary: <n> passed, 0 failed`).
6. **P1 — Publication suite exit criteria (Fixed)**:
   - [guilecheck.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss#L549-L710): Added the `cseq-lazy` thunk invocation count assertion (`250` on the 8-thread chain walk, `120` on the 2-OS-thread fresh-cell round race), 16-element vector payload construction & verification, incomplete-payload and failed-CAS negative controls, explicit plain-tail-set (`cseq-publish-tail!` + `cvec`) 2-thread unbarriered races, and monotonic generation tracking (`>= completed-gen` and non-regressing per-tag generation) in Section `7c` ([guilecheck.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss#L791-L828)).
   - [guilecheck.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss#L504-L547): Disassembled compound producer and consumer functions verifying actual Guile VM opcode ordering (`(scm-set!/immediate)` < `memory-order-release` `(call ...)` < `(atomic-scm-set!/immediate)` and `(atomic-scm-ref/immediate)` < `memory-order-acquire` `(call ...)` < `(heap-tag=? ... ;; vector?)` `(scm-ref/immediate)`), explicitly documenting that disassembly establishes Guile bytecode/VM ordering while runtime hardware/JIT ordering is tested empirically by Section `7a` and [w2-threads.scm](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/witnesses/w2-threads.scm).
7. **P2 — Subprocess pipes (`sa-run-process`) (Fixed)**:
   - [scheme-adapter-runtime.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/scheme-adapter-runtime.ss#L180-L233): Allocates pipes inside cleanup scope, sets `FD_CLOEXEC` via `fcntl` on all created pipe descriptors, closes all opened fds on error, and applies explicit transcoder encodings/error-handling modes (tested with `(r6io:make-transcoder (r6io:utf-16-codec))` and `#f` binary mode in [guilecheck.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss#L347-L370)).
8. **P2 — `class-method-array` reflection locking (Fixed)**:
   - [natives-array.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/chez/java/natives-array.ss#L1543-L1579): Snapshots `type-registry` protocol and method tables under `(sa-shared-read rec-tbl-mu ...)` before building `reflect-method` host objects outside the lock.
9. **P2 — Contract fallback values (Fixed)**:
   - [scheme-adapter-runtime.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/scheme-adapter-runtime.ss#L335): Changed `sa-current-stack-bytes` to return `#f` (per `CONTRACT.txt:168`).
   - [scheme-adapter-runtime.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/scheme-adapter-runtime.ss#L519): Changed `sa-block-profile-dump!` to return `0` without writing a file (per `DESIGN.md:120`).
10. **P2 — Thread lifecycle & condition-variable probes (Fixed)**:
    - [guilecheck.ss](file:///Users/sto/workspace/jolt-guile-adapter-core/host/guile/guilecheck.ss#L252-L326): Added synchronized parent `(sa-thread-id-of child)` verification while child is live, post-join `#f` verification, `condition-signal`, 4-waiter `condition-broadcast`, and timed `condition-wait` mutex re-acquisition checks.
- **P3 items**: Reviewed `jolt-masked-body` single-value convention (vs multi-value escape wrapper), `valAt` post-epoch masking, `adaptercheck` boot-module assertion, and Gambit `records-gambit.ss` byte-identity; no changes needed.

### Commits on `guile/adapter-core`

- `7ae7754a` — `fix(host): align multimethod constructor, arm publication order, and reflection locking`
- `32fb47e3` — `fix(guile): fix escape unwind, gc hook qualification, process pipes, and fallbacks`
- `58b4fe3c` — `test(guile): enforce required interpreter checks and expand publication probes`

### Verification Commands and Outcomes (Run After Final Edit)

- `make guilecheck`: **`guilecheck summary: 127 passed, 0 failed`** (up from `105 passed, 0 failed`), exit 0.
- `CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme make adaptercheck`: **passed** — Chez `149 contract names checked`, Guile `149 contract names checked (20 syntax forms expanded) against (jolt runtime)`.
- `CHEZ=... JOLT_REQUIRE_GUILE=1 GUILE_GUILE=/usr/bin/true make adaptercheck`: **failed non-zero as required** (`adaptercheck: /usr/bin/true is not GNU Guile 3.0.11 (got '')`, exit 1).
- `CHEZ=... JOLT_REQUIRE_GUILE=1 GUILE_PREFIX=/nonexistent make adaptercheck`: **failed non-zero as required** (`adaptercheck: no guile at /nonexistent/bin/guile and JOLT_REQUIRE_GUILE is set`, exit 1).
- `CHEZ=... GUILE_PREFIX=/nonexistent make adaptercheck`: **skipped cleanly** (`adaptercheck: guile not installed (GUILE_PREFIX=/nonexistent) — skipped`, exit 0).
- `CHEZ=... make gambitgencheck deadhost emittedheads portcheck mirrordrift`: **all passed** (`gambitgencheck` current; `deadhost`: 7543 procedures scanned, passed; `emittedheads`: 249 OK; `portcheck`: 178 files scanned, passed; `mirrordrift`: 130 shared / 82 identical / 48 diverged, passed).
- `GAMBIT_PREFIX=/Users/sto/.local/share/mise/installs/gambit/4.9.8 make gambitcheck`: **`gambitcheck: 0 failure(s)`** (`gambitffi-public: 50 check(s), 0 failure(s)`).
- `CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme make threadsafety pic`: **`thread-safety-test: 61 checks, 0 failure(s)`**, **`pic gate: 27/27 passed`**.

Unfinished: none for Phase 3a.

