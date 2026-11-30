Created-GMT: 2026-11-28 10:31:39 GMT
Created-Local: 2026-11-28 17:31:39 +0700 (+07)
Coding-Agent: agy (gemini-4-hydrogen-high)
Session-ID: 833de471-02ef-4fe6-b211-3e38a60928f0

Confirmed commit `e25811a0` on `/Users/sto/workspace/jolt-guile-design` updating [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md). All 9 r1 findings are addressed cleanly and introduce no new contradictions.

### Per-Finding Disposition

1. **P1-1 — Shared mutable tables and inline caches lack synchronization on Guile native pthreads: RESOLVED**
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L57-L66) mandates writer-mutex synchronization at the registry/cache accessor for every mutable structure read (hits, size, key enumeration, nested weak-key lookups), single critical sections for lookup-and-install and multi-table updates, nonrecursive lock-held helpers, target-selected accessors to preserve Chez/Gambit fast paths, coverage across `keyword`, `intern-symbol-cell-slow` (`values.ss`), `meta-table-get`/`meta-table-empty?` (`natives-meta.ss`), `type-registry`/`type-method-index`/`resolve-by-host-tags`/`satisfies-memo-ref` (`protocols.ss`, `records-dispatch.ss`), and `reify-class-memo`/`instance-kind-memo` (`records-interop.ss`), plus immutable-snapshot CAS updates for shared callback-keyed tables so user equality/hash functions run outside mutexes.
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L68) and [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L198) require stable GC-traced atomic boxes for Guile `_picv$` / `jolt-pic-add` and `jolt-instance-site` / `instance-site-miss` (including hoisted emitter cells and lock-free epoch reads), privately initialized, atomically published, and snapshot-read once before slot testing, gated on arm64 forcing/race verification in `3a` ([host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L178)).

2. **P1-2 — Slice table and Datomworld coordination contradict brief §5: RESOLVED**
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L176-L184) explicitly justifies bringing the `:guile` emitter target forward to `3b · guile/adapter-gates` (`guileseed`/`guileeval`/`guileboot` dependency) and restores the missing `5a · guile/ffi`, `5b · guile/stores`, and `6 · guile/parity` slices.
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L186-L192) restores the Datomworld coordination and landing requirements across Phase 1 (`mise.toml`, `jolt-toolchain.edn`, warning-only `check-guile`), Phase 4 (`jolt_launch.clj`, `yin_repl_launch.clj`, fatal `check-guile`, `bb.edn` smoke/REPL tasks), Phase 5 (refusal recording), and Phase 6 (six-backend matrix with evidence paths, `yin.repl.md`, `known-gaps.md`, §10.1 relay, re-merge of `origin/gambit-ffi-p1-store-swap` and `origin/gambit-ffi-p2final`, D1–D6 recheck including Chez/Gambit suites, clean-clone `bb bootstrap:jolt`, remote quick tri-host `bb test`, cross-family ACCEPT + gate rerun, Architect sign-off, §6.9 failure classification, and pin-change relay). Per-slice cross-family ACCEPT with gate reruns and shared-file relays are explicit on every slice.

3. **P1-3 — CI gate and environment contract gaps (`§6.5` naming, `adaptercheck`, `guilesourceload`): RESOLVED**
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L140), [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L170), and [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L172) align variable/marker names with brief §6.5 (`JOLT_GUILE`, `GUILE_GUILE`, `JOLT_REQUIRE_GUILE=1`, `GUILE-SKIP`).
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L157) adds `guilesourceload`, scheduled in Phase 4 ([host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L170), [L181](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L181)).
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L166) extends `adaptercheck` to retain the Chez assertion and add detection-gated `$(GUILE_GUILE)` execution of `host/scheme-adapter/guile.ss` against the captured Jolt boot module.

4. **P2-4 — CI workflow violates repo privacy boundary and hosted macOS runner availability: RESOLVED**
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L170-L172) keeps public fork CI (`tests.yml`) self-contained on Linux x86-64 `CI-GATES` (`Phase 3` checks, `guilesourceload` in Phase 4, fork-local `guileffi` fixtures in Phase 5) without Datomworld checkouts or credentials, moves hosted Darwin arm64 qualification outside the required `test` dependency graph, and runs `guileyinrepl`, `guiledht`, `guiledht-durable`, and `guileyinequivalence` from private Datomworld verification with acceptance logs from `darkstar` and `shiva`/`jupiter`.

5. **P2-5 — Phase 4 `guileyinrepl` qualification mismatches Phase 4 vs Phase 5 FFI/store split: RESOLVED**
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L94), [L126](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L126), [L130](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L130), [L158](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L158), and [L181-L183](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L181-L183) stage Phase 4 `guileyinrepl` on the memory store and `(jolt.ffi/sizeof :int32)` (`=> 4`), `(lang :yang/python)` `unavailable-parser` refusal, divide-by-zero error, `(use-store ...)` reset-first inline refusal with surviving state, `reset`, `Bye`, and clean EOF/quit, deferring the remaining public FFI calls/refusals and store/DHT operations to `5a` and `5b`.

6. **P2-6 — Generator cross-mint pipeline and drift/hygiene gates miss `remint.sh` and `host/guile` targets: RESOLVED**
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L39) extends `host/chez/remint.sh` to run the `:guile` cross-mint into `host/guile/seed/` alongside Gambit, propagate failures from either generator, and run seed and record drift checks for both targets.
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L168) extends `mirrordrift` (`rt-core.ss`, `hasheq.ss`, per-target/pair/procedure exceptions), `deadhost` (handwritten `host/guile/` runtime definitions with generated records/seeds counted as references), `portcheck` (target-owned exceptions only), and `emittedheads` (including split `ffi.clj` / PIC branches and `rt-emitted-names` updates) while keeping `selfhost` and both Gambit drift checks in regression.

7. **P2-7 — Single-argument `eval` / `interaction-environment` binding breaks module scoping in Guile: RESOLVED**
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L24) captures the Jolt module once at boot, saves Guile's native evaluator in `prelude-shims.ss` before binding Jolt's `eval`, routes one-argument `eval` through native `eval` with the captured Jolt module, forwards two-argument `eval` explicitly, returns the captured module from `(interaction-environment)`, and specifies tests across `jolt.host/scheme-eval-string`, `define-module` file loads, cross-module workers, and second-module explicit evaluation.

8. **P3-8 — Missing `stdlib/jolt/socket/native.clj` close-path audit and fixed-signature `:varargs` C wrappers: RESOLVED**
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L86) schedules the Phase 5 audit of `#?(:gambit ... :default ...)` close paths in `stdlib/jolt/socket/native.clj` on Guile and routes its POSIX `:varargs` `c-ioctl` and `c-fcntl` declarations through fixed-signature C wrappers calling the native variadic APIs with platform headers.

9. **P3-9 — `free-callable` quiescence protocol and Linux `libcrypto.so.3` SONAME probing: RESOLVED**
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L102) and [L201](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L201) define the quiescence protocol: detach registration, wait outside the registry mutex until every caller that could hold the address has returned out of the C trampoline, then unroot once and release closure/CIF synchronously (and raise a catchable in-use error if invoked from inside the active callback while keeping it rooted).
   - [host/guile/DESIGN.md](file:///Users/sto/workspace/jolt-guile-design/host/guile/DESIGN.md#L134) requires probing the runtime SONAME `libcrypto.so.3` on Linux (including hosts without unversioned dev symlinks) and verifying required EVP symbols on that handle.

### Verdict

**ACCEPT**

