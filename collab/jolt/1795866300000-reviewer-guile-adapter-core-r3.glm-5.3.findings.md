All verification work is complete. Here is the findings report:

---

**Created-GMT** 2026-11-28 16:39 GMT
**Created-Local** 2026-11-28 23:39 +0700 (Asia/Ho_Chi_Minh)
**Coding-Agent** glm
**Session-ID** pending (provider-generated)
**Role** Independent confirmation reviewer, r3 (Phase 3a, `guile/adapter-core` at `c02320c5`)

## Method and constraints

This sandbox denied process execution (`guile`, `make`, `mise`, `cc`, `objdump` all refused), so I could not regenerate the JIT dump, disassemble the helper, or re-run the live repros. Per instructions I relied on the orchestrator-verified results (`guilecheck` 132/0, both `adaptercheck` legs, `/usr/bin/true` exit 2, `unit` 2511/2511) and did the rest by reading both fix ranges (`4ad79e85..58b4fe3c`, `58b4fe3c..c02320c5`) and by artifact-level cross-verification that needs no execution. The engineer's run artifacts survive under `build/guile/`; I verified their mutual consistency rather than trusting any single file.

## Item (a) — native JIT fence ordering (r2 item 6a): **RESOLVED**

`host/guile/witnesses/w2-fence-jit.scm` compiles the same compound forms the gate checks at VM level, forces the JIT (`GUILE_JIT_THRESHOLD=0`), matches each program's VM entry to `GUILE_JIT_LOG`'s `vcode`/`mcode` lines, and dumps the live machine code. I verified the full chain:

- The disassembly artifacts show exactly the claimed instructions at the claimed offsets: producer payload `STR x21, [x20, #0x8]` at `0x78`, fence dispatch `BL` at `0x188` (continuation `0x18c`), publication `STLR x21, [x20]` at `0x1c4`; consumer observation `LDAR` at `0x4c`, fence dispatch `BL` at `0x160`, payload `LDR x20, [x20, #0x8]` at `0x1b8` — i.e. initialization strictly before the release-fence call and publication after it; observation strictly before the acquire-fence call and payload read after it.
- The chain is mechanically consistent: `.asm` opcodes match the `.s` `.inst` words at every offset I checked (including all six key sites); `.s` word counts (240/236) match `bytecode.log`'s "960/944 bytes"; those match `jit.log`'s `mcode: 0x10bcfc430,+960` and `0x10bcfc8d0,+944` for the `vcode` starts the witness printed.
- `bytecode.log`'s VM disassembly annotates the two `static-ref`s as the `(jolt runtime)` variables for `memory-order-release`/`memory-order-acquire`, proving the dispatched closure is the C11-helper wrapper; `jit.log` shows `foreign-call` programs compiled immediately after each producer/consumer entry, corroborating that the fences actually executed.
- The witness's parser is correct for Guile's log format: the address parse uses radix 16 (hex) and the size parse uses no radix (decimal). I confirmed the size field is decimal beyond doubt — across 89,621 `mcode` lines in the r5 log, zero size fields contain a hex digit.
- An independent second run (`build/guile/r5/`, older script variant) shows the same ordering, so the result is reproducible across runs.
- Optimized C: `host/guile/ffi/platform.c:12-22` contains exactly `atomic_thread_fence(memory_order_release/acquire)`, built `-std=c11 -O2 -Werror` (`Makefile:1933`). I could not re-disassemble the dylib in this session; the `DMB ISH`/`DMB ISHLD` claim is clang's standard arm64 lowering for these fences at `-O2` and I have no evidence against it.

Design requirement (`DESIGN.md:49`, slice-3a row's arm64 exit) is met.

## Item (b) — per-registration PIC/instance cache validation (r2 item 6b): **RESOLVED**

- PIC: `check-registrations` compares all six dispatch answers against `protocol-resolve` after **each** of the 240 registrations (`guilecheck.ss:846-854`, called at `:868`), the watermark is now per-tag and set immediately after that tag's registration (`:845`, `:867`), readers enforce `got-gen ≥ min-gen` and per-tag monotonicity (`:880-891`), and a post-writer final check pins generation 40 plus uncached agreement (`:895-901`). Payload completeness is real: `validate-pic` (`:796-817`) runs on every site-ref'd vector before use (`:823`) and on every `jolt-pic-add` result before publication (`:833`, `:840`), checking length, header, no holes/duplicates, known descriptors, `procedure?` impls, and **invoking** each impl to confirm the answer. The epoch-understamp argument (`protocols.ss:1231-1235`) still holds, so a stale answer for an updated tag cannot survive its own watermark.
- Instance sites: `check-map` (`:923-933`) compares every answer against `instance-check-walk` — the arm-registry walk with no memo (`records-interop.ss:324-329`), fixing r2's memo-sharing objection — and `validate-state` (`:912-922`) checks all six state fields of every observed payload. The writer runs the full sample comparison after each leaf registration and after each class-arm registration (`:941-943`); six readers race it continuously; the arm-flip phase rejects any post-flip answer that disagrees with the walk (`:976-986`).

## Item (c) — Makefile prerequisite fail-fast (r2 item 5): **RESOLVED**

Both recipes now exit at the failing prerequisite (`Makefile:1520-1522`, `:1542-1544`): `$(MAKE) ... || exit $$?` and `mkdir -p ... || exit $$?` before the probe. The leading `$(GUILE-CHECK-INTERP);` is safe because the macro itself ends in `exit 1` inside its mismatch branch (`Makefile:1939-1944`), so a wrong interpreter still terminates the recipe. The r5 report's three injected-failure shapes (wrong interpreter, failing `MAKE`, skipped helper build) all returned make exit 2 with the probe-start marker absent; the orchestrator independently confirmed the `/usr/bin/true` case. I found no remaining path where a failed prerequisite falls through to the probe.

## Item (d) — subprocess cleanup scope (r2 item 7): **RESOLVED**

All three `%configure-process-port!` calls now complete before `spawn` (`scheme-adapter-runtime.ss:222-232`), while all six pipe endpoints are still owned by the failure handler (`opened` accumulates both ends per pipe at `:210`). A fault at the reviewer's original injection point therefore occurs pre-spawn: no child exists and the handler closes all six fds before rethrowing. Post-spawn, ownership is narrowed to the child-side ends and they are closed before returning. The gate now injects exactly this fault on the third port (`guilecheck.ss:368-387`) and asserts descriptor-count invariance plus `ECHILD` from `waitpid -1 WNOHANG` (`:388-393`); the successful-path UTF-16/CLOEXEC probes are retained (`:351-360`). I traced the code for any remaining fault window between `spawn` success and ownership transfer — there is none (only non-failing `set!`/`close`/`values` forms intervene).

## Item (e) — broadcast synchronization + honest timed self-acquire (r2 item 10): **RESOLVED**

- Broadcast (`guilecheck.ss:283-306`): each waiter increments `ready` and signals `ready-cv` **while holding `mu`**, and releases `mu` only inside `condition-wait cv mu`. The broadcaster waits for `ready = 4` under `mu` before setting `go?`, so it can proceed only after the fourth waiter released `mu` inside the wait — at broadcast time all four are provably parked. A lost wakeup now hangs `join-thread` into the watchdog instead of passing. The 10 ms sleep is gone.
- Timed self-acquire (`:310-317`): native `lock-mutex` with an absolute `(sec . µs)` deadline built by `%deadline-from-timeout` (`scheme-adapter-runtime.ss:117-124`) on an adapter mutex (created `allow-external-unlock` at `:93-96`, the kind that makes owner re-acquisition wait). Both the `#f` result and real elapsed blocking are asserted. The prior try-lock-plus-condition-wait substitute is gone.

## New-defect review of the fix ranges

I read both diffs hunting for regressions introduced by the fixes. In the r4 range I re-verified the arm-publication reorder (`host-class.ss`, `records-interop.ss:31-49` — store, release, bump; user-arm set before registry cons is safe because the live-arm consult and epoch understamp cover the window), the `make-multifn` constructor now calling `sa-mm-cache-make` (defined for all three hosts: `host/chez/scheme-adapter-runtime.ss:2406`, `host/gambit/...:1273`, `host/guile/...:828` — shared file stays portable), and the escape `set! spent #t` before `abort-to-prompt`. In the r5 range I scrutinized the broadcast handshake for missed-signal/deadlock shapes, the fault-injection rebind mechanics (module-variable box, restored by `dynamic-wind`), the PIC validator for false-trip conditions (duplicates/holes cannot arise from `jolt-pic-add`'s fill discipline), and the witness's log parsing (one candidate objection dissolved under re-verification — the size parse is decimal and correct). **No new defect found.**

One P3 observation, non-blocking: `validate-state`'s `(>= (vector-ref state 5) 0)` (`guilecheck.ss:920`) would reject the legitimate `'uncached` sentinel states (`#(t ts tname #f #f -1)`) that `instance-site-miss` publishes when the type argument changes under a registered user arm (`records-interop.ss:310-315`). It cannot fire on this fixture (no instance-check arm is registered before 7d's main race, and the flip site never changes `t`), but a future fixture edit that registers a user arm earlier would turn that publication into a spurious `instance-site-race` failure. Worth a comment or a `-1`-tolerant clause when next touched.

## Verdict

**ACCEPT.** All four r2-open items are genuinely resolved with verifiable evidence, both fix ranges introduce no new P1/P2 defect, and the one residual is the P3 test-fragility note above. The slice-3a exit criteria — arm64 ordering audit and races for seq, PIC and instance sites, the Guile `adaptercheck` leg, and the semantic probes — are met at `c02320c5`.
