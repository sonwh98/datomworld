I've completed the review. All primary sources examined: DESIGN.md/AUDIT.md governing rows, the full 26-file diff at 8597bb9e, the gate and fixtures, and the recorded evidence. Verification executed read-only (execution of `mise`/guile is denied in this sandbox, so no gate re-run; the review rests on code reading plus post-commit recorded artifacts). Here is the findings report.

---

# Review — Phase 5a `guile/ffi` (public FFI qualification on Guile)

**Role:** Reviewer (adversarial, per brief scope)
**Reviewer:** glm-5.3 (this session)
**Date:** 2026-11-30 (+07)
**Under review:** `guile/ffi` @ `8597bb9e` (= `origin/guile/ffi`, working tree clean, verified `git rev-parse` × 3 agree) — "feat(guile): qualify public fixed-signature ffi", 26 files, +1521/−290
**Brief:** `build/guile-5a/brief.md` in this worktree. Process note: the tasking's named files `build/1795884000000-engineer-guile-ffi.prompt.md` and `build/1795884000000-engineer-guile-ffi.gpt-6.2-sol.findings.md` **do not exist in this sandbox** (exhaustive `find`); the brief above is content-identical (Phase 5a, Engineer, gpt-6.2-sol). The engineer's findings report — the claimed linux-x86_64 evidence paths among them — was therefore not reviewable here. This review works from primary sources: the diff, the governing docs, and recorded run artifacts.
**Method:** Read-only. Execution probes denied (`mise`/guile blocked by session policy, consistent with prior review sessions on this track), so no reviewer gate re-run; all evidence cited below is from the worktree's recorded artifacts, with post-commit timestamps preferred.

## Verdict: **ACCEPT-WITH-NOTES**

The implementation is sound, matches the design and audit matrix point-for-point, and every brief-scoped claim I could check against a primary source checks out — on **darwin-arm64**. The one thing I cannot verify is the **linux-x86_64 leg of the milestone** (guileffi, the two-pthread test, the extended transcript, D4 closure): no linux artifact exists in this sandbox and the engineer's report is absent. Per the brief's own §12.2 rule ("a result on one platform is reported as one platform"), the 5a exit criterion is half-evidenced *as reviewable here*. Promotion should be conditioned on the orchestrator confirming the linux paths from the engineer's report / the pushed CI (guileffi is now in the Linux shard pool and the darwin job — see P1). Nothing in the code review argues against the linux leg passing.

---

## Findings (ranked)

### P1 — Linux-x86_64 milestone evidence unverifiable in this review
The brief's milestone is conjunctive over both ABIs; pre-work D4/D6 additionally required recording both platforms' `guileyinrepl` output paths. Findings:
- All recorded evidence in this worktree is darwin-arm64: `build/guile/guileffi/run.XIFEQl` (15:13, post-commit, full PASS), `build/guile/guileyinrepl/run.AvKORJ` (14:20, post-commit, 17/17 rows), `guilecheck` 141/0 and `adaptercheck` (14:03), `build/guile/phase5a-final/*` (14:09–14:12). Every transcript in `build/guile/guileyinrepl/run.*/` reports `Host: jolt / Guile 3.0.11` with no linux marker anywhere under `build/guile/`.
- CI wiring is correct and pushed (see strengths), so linux evidence *will* exist independently — but no completed-run artifact is available to this review, and the engineer's report with the shiva paths is not in the sandbox.
**Disposition required:** before the milestone is declared, the orchestrator must confirm from the engineer's report or CI: `guileffi` green on linux (incl. the two-pthread callable test and the `[-1 37]`/errno rows), extended `guileyinrepl` transcript 17/17 on linux, and the D4 both-platforms output paths. If those exist, this note closes with no code change.

### P2 — Crypto Yin overlays shipped but never gate-exercised at the Jolt layer
`host/guile/yin/dao/host/hash.jolt` (`sha256-bytes` → `guile-sha256`) and `dao/host/sign.jolt` (full Ed25519 keypair/sign/verify with `check-bytes!` validation, `bytes/slice`, `alength`) are rewired from refusals to real implementations, but no gate row calls them: the ffi gate KATs the Scheme primitives directly (`guile-sha256`, `guile-ed25519-*`, `test/guile/ffi-gate.ss:245-259`), and the extended transcript exercises neither overlay. A break in the overlay layer (e.g. a wrong arity or the `bytes/slice` wiring) would surface only in 5b. Recommend one transcript or gate row through `dao.host.hash`/`dao.host.sign` when 5b lands at latest.

### P3 — Adapter backstop refusal message drifts from the documented message
`host/guile/host-ffi.ss:38` refuses adapter-level variadic conventions with `"jolt.ffi/foreign-fn: variadic signatures are unsupported on the guile target"`, while the emitter (`jolt-core/jolt/backend_scheme/ffi.clj:630`), the README table, and the gate row assert `"…variadic **and by-value** signatures are unsupported…"`. Unreachable from emitted code (the emitter refuses `vi`/by-value for `:guile` first, `ffi.clj:628-630`), so no behavioral risk — but the two strings should agree or the backstop should be documented as a distinct message.

### P3 — `guilesourceload`/`guileunbound` artifacts predate the final tree
Their logs in `build/guile/phase5a-regressions/` are timestamped 12:42–12:46; the final commit (with the regenerated `seed/image.ss`) is 14:04. Neither gate is in the 5a milestone regression list, so this is a staleness observation only — but if the engineer's report cites those paths as final-tree regressions, they should be re-run or re-dated. Likewise the Chez leg of `adaptercheck` has no archived log (only the Guile leg lands in `build/guile/adaptercheck/run.008z9s/`); its success is inferable from make's ordering (the Guile gate runs after the Chez leg in the same target) but not archived.

### P3 — `cst.jolt`'s rewritten refusal is asserted by no gate
The 5a change (`unavailable-parser: native ANTLR parser is unqualified on the guile target`, `host/guile/yin/yang/antlr/cst.jolt:8`) is more honest than the old text (which claimed blocking FFI was unqualified — now false), but the transcript's `unavailable-parser` row actually matches the upstream frontend-catalog message, so this specific string is unpinned. One gate row pinning it would prevent silent drift.

### Note — deferred with the design's blessing: fixed-arity file-lock shim
DESIGN.md's files table says platform.c gets "fixed-arity file locks in Phase 5"; that belongs to the 5b durable-store work, and the 5a slice row and brief do not require it. Recorded as **deferred-to-5b**, consistent with the README's store row.

---

## Capability dispositions vs the audit matrix (all asserted by name in `guileffi`)

| Surface | Disposition | Evidence |
|---|---|---|
| Fixed scalar/pointer calls, signed widths, float/double/bool, UTF-8 strings | **Qualified** | `run.XIFEQl/gate.log` rows "named fixed signature"…"UTF-8 argument"; adapter `scheme-adapter-runtime.ss` `%guile-ffi-procedure` via `pointer->procedure` |
| Memory: alloc/free/zero/sizeof, typed read/write, overlap-safe copy, sliced byte transfers, byte arrays, string round-trip | **Qualified** | gate rows 114–138; `memmove`/`memset`/`malloc`/`free` through fixed libc signatures; `keep-live` discipline per w8's ADAPTER DISCIPLINE note |
| Two colliding libraries, scoped vs by-name resolution, missing symbol/library/dependency | **Qualified** | `[11 22]`, `sa-foreign-entry?` rows, declaration-order address equality, three error rows incl. `libremoved` loader cause |
| Boundary errno (`w4` — `#:return-errno?`, never slot reads) | **Qualified**; late lookup **refused by name** (`jolt.ffi/errno: Guile requires :capture-native-error at the call boundary`, `stdlib/jolt/ffi.clj:1974-1979`) | two threads × 200 rounds, distinct codes 17/18, post-capture clobber (w4 E2/E3b pattern) |
| Blocking (`w5` — collapses to ordinary path) | **Qualified through the public binding** | bracketed C-active flag, GC-count delta mid-block, live-data intact, captured `[-1 37]`, post-drain negative control `0` |
| Same-thread callable (`w4` CL2a — registry mandatory) | **Qualified** | registry `%guile-callables` roots the `<pointer>` by address; idempotent `jolt-ffi-register-callable!`; same entry point for adapter + public paths, per design |
| Attached foreign-thread callable (`w7` — `scm_with_guile` + C libffi closure) | **Qualified**, admitted signature `[:int32] :int32` only; failure result 0; exception barrier; missing-helper refusal asserted by dynamically unbinding the helper | `host/guile/ffi/callback.c` (`ffi_prep_closure_loc`, `scm_with_guile`, `scm_gc_protect_object`, rollback on setup failure) |
| Variadic + by-value procedures; by-value callables; layouts; C `char`; other attached sigs; ordinary string-returning callables; typed bulk arrays/buffers/arenas/GC-stall/stack-probe/system-lib helpers | **Refused by name** (12 typed `…: unsupported on the guile target` rows + 7 signature/variadic/layout/char/helper rows) | `ffi-gate.ss:67-112`,140; matches `host/guile/ffi/README.md` table exactly |
| Crypto (w11 + r4 fix) | **Qualified**: linux SONAME-first probe; darwin brew-prefix → watchdogged child `dladdr` probe excluding `/usr/lib` stub → absolute-path-only parent load; symbol-presence check over the SHA-256+Ed25519 EVP set; missing provider refused by name | SHA-256 FIPS "abc" KAT; Ed25519 RFC 8032 TEST-1 public key/signature KATs, verify + tamper rejection; 600-byte multi-chunk `getentropy` (> the 256-byte chunk cap); BLAKE3 empty KAT; resolved image path recorded (`/opt/homebrew/Cellar/openssl@3/…`) |
| Socket `:varargs` (3c review P3-8; design line 86) | **Routed through fixed-signature wrappers** — `c-ioctl`→`jolt_guile_ioctl_int_pointer` (FIONBIO/FIONREAD, EINVAL otherwise), `c-fcntl`→`jolt_guile_fcntl_int` (F_GETFD/F_SETFD/F_GETFL/F_SETFL, EINVAL otherwise), in both `stdlib/jolt/socket/native.clj` and `io_poller.clj` | all in-tree call sites verified to fit the admitted sets; exercised through the real namespace on a live pipe fd (`[0 5]`, `[0 true]`), out-parameter + fd flags both per design |

## The free-callable protocol test — verified adversarially

`test/guile/ffi-gate.ss:178-219` + `test/guile/fixtures/ffi.c:48-110` implement exactly the design's Phase 5 callable test, and the protocol reading is correct:
- Two concurrent **foreign** pthreads invoke the **returned entry address** (`fixture_start`, args 40/41); each copies the address *before* proceed, so both hold it across detach.
- Forced GC ×3 with Scheme holding only the **integer address** — precisely the w4 CL2b-dropped shape that SIGSEGV'd without the registry; the registry (keyed by address, vector → `<pointer>`) is the fix and the test proves it.
- **Self-free inside both callbacks**: each body attempts `free-callable` first, catches, and checks the message `"jolt.ffi/free-callable: callable is in use"` by string; the combined join result 41042 (= 41×1000+42) proves *both* bodies took the in-use branch and got **distinct results** — the catchable-refusal requirement, tested twice concurrently.
- **Delayed foreign return during detach**: both bodies park in `fixture-hold` before returning; `fixture_detach` (producer-side `entry = NULL`) runs with `fixture_returned() == 0` — a C-side counter incremented only *after* the call returns, i.e. proving both callers are still inside the trampoline. Release, `drain`, `join` → `returned == 2` — synchronization through **return out of the trampoline**, not merely callback-body exit (the design's explicit trap). Then owner `free`, then a registry-emptiness assertion.
- Mutex discipline: the wait is the owner's (outside the registry mutex, per design); `free-callable` extracts the release closure under the mutex but runs it outside (`scheme-adapter-runtime.ss` `%guile-free-callable`); no user callback ever runs under the mutex; the in-use throw happens before registration removal so the registration survives for later release. Synchronous reclamation (`ffi_closure_free` + `scm_gc_unprotect_object` + `free`) applies to the attached case; ordinary callables are unrooted atomically, per the design's split.
- The blocking/GC row uses the **public** binding with `:blocking true :capture-native-error true`, which the emitter lowers through the `__collect_safe`-convention native-error constructor — the adapter maps it to the same Guile call path (documented, and asserted in `gates.ss` emitted-form rows).

## Transcript extension (`guileyinrepl`)

`test/guile/yin-repl-session.sh` extends the ordered transcript 12 → 17 steps without removing any Phase 4 row. Added: `alignof :pointer` → 8 (qualified call), `sizeof :char` → `"Guile FFI type char is unsupported"`, `stack-args-correct?` → self-naming refusal (both exact), post-`reset` `(use-store "file:…")` → `"Only the mem index store is available on the guile target"` (the 5a store-operation row; file/DHT are honestly 5b per the README), `42`, `Bye`. Darwin evidence `run.AvKORJ` shows all 17 rows in order. The `jolt.ffi` Yin host module now registers `sizeof`/`alignof`/`stack-args-correct?` (the last as a refusal), so `(require 'jolt.ffi)` resolves all three.

## Regressions (darwin, post-commit unless noted)

`guilecheck` 141/0 (`run.qBAIgy`, 14:03 — the three former FFI refusal checks became positive alloc/zero/ref, fixed-call, callable-entry+free checks, count preserved); `adaptercheck` Guile leg 149 names/20 syntaxes (14:03; Chez leg same invocation, log not archived — P3); `guileseedcheck` both seeds current against the regenerated mint (14:09 — the 124/124-line `seed/image.ss` churn is the emitter change re-minted, as the design predicts); `deadhost` 7732 scanned/4 built-name-only (14:09); `emittedheads` 254 heads none shadowable (14:09); `gambitffi` all stage-1 tiers green with its lane refusal still asserted by name (14:10); `gambitcheck` green (14:11); Gambit FFI provenance recorded (`build/gambit-ffi/`). DESIGN.md and AUDIT.md untouched, per the method rules. CI: `guileffi` added to the Linux shard pool (`CI-GATES`, Makefile:192 — shards deal it automatically) with `libffi-dev libssl-dev pkg-config` provisioned in the setup action, and to the hosted darwin "Guile qualification" job; branch pushed.

## Commands (representative, all read-only)

`git rev-parse HEAD guile/ffi origin/guile/ffi`; `git show 8597bb9e --stat` and per-file diffs; `git show 8597bb9e -- host/guile/scheme-adapter-runtime.ss` (full callable/registry/FFI core); full reads of `test/guile/ffi-gate.ss`, `test/guile/fixtures/ffi.c`, `host/guile/ffi/callback.c`, `host/guile/ffi/platform.c`, `host/guile/crypto.ss`, `test/guile/yin-repl-session.sh`, `host/guile/DESIGN.md`, `host/guile/AUDIT.md`, relevant spans of `jolt-core/jolt/backend_scheme/ffi.clj`; evidence reads under `build/guile/` (guileffi, guileyinrepl, guilecheck, adaptercheck, phase5a-final, phase5a-regressions); grep sweeps of `c-ioctl`/`c-fcntl` call sites, errno consumers, and `ffi-types` mappings.

## Unfinished work (on record)

1. **Linux-x86_64 leg** — evidence confirmation required (P1). 2. Jolt-layer gate row for the crypto overlays (P2). 3. Backstop message alignment (P3). 4. File-lock shim + file/DHT stores — 5b. 5. Beyond-int32 attached callback signatures — remain refused pending ABI fixtures, per the design's qualified-set rule.

**Verdict: ACCEPT-WITH-NOTES** — sound, thorough, honest work; promote once the linux leg is confirmed from the engineer's report or the pushed CI.
