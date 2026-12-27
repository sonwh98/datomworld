# Independent Cross-Family CONFIRM Review — R14 Continuation (`feat/p4-r7-engine-readiness`)

**Baseline:** `f9a2075de`
**Tracked diff:** `src/cljc/dao/engine.cljc`, `src/cljc/yang/postgraphics/wgpu/compute.cljc`, `test/dao/engine_test.cljc` (`native/jolt-wgpu/` empty; `compute.cljc` SHA-256 `64d386cec2e58104d445769891e2108dd818ca17c928e70b7aa8d2745701d9f3`, unchanged since R13)
**Scope:** Read-only code review, portability/assertion audit, baseline verification, and independent in-memory JVM + deterministic mock WGPU adversarial probing. (Node/CLJS, Dart/CLJD, Jolt, and physical GPU hardware were not run in this review.)

---

## Findings by Area

### 1. P1 — Unique Reader Registration Tokens (`register-submitted-reader` / `retire-submitted-reader`)
**Status: RESOLVED**

- **Implementation:** [`src/cljc/dao/engine.cljc`](../../src/cljc/dao/engine.cljc#L625-L700) allocates monotonic 64-bit `word` tokens from `:next-reader-registration` (initialized at `word/one` in [`open-stage`](../../src/cljc/dao/engine.cljc#L771) and preserved across both same-epoch and new-epoch [`reset-to-checkpoint`](../../src/cljc/dao/engine.cljc#L1265-L1381)). Published revisions map `{token reader-id}` under `:submitted-readers`; custody tracks `#{token}` under `:submitted-readers`; epoch recovery clears `:submitted-readers` to `{}` across all `:published` entries without resetting the token counter.
- **Adversarial probes (all passed):**
  - Exact Round-8 reproduction (checkpoint key `[:field/dust 0]` across epoch 1 → epoch 2 recovery, re-registration under `:display`, tick 1 completion, late epoch-1 token delivery): refused `:unknown-registration` with state unchanged, `can-reuse-buffer?` on `:buf/a` stays `false`, tick 2 backpressures `:buffers-pinned`; genuine epoch-2 token frees `:buf/a` and tick 2 succeeds on `:buf/a`.
  - Non-checkpoint key (`[:field/dust 1]` on `:buf/b`) across epoch recovery and replay: epoch-1 token refused, `:buf/b` stays pinned across tick 2 and backpressures tick 3, genuine epoch-2 token frees `:buf/b`.
  - Same-epoch retire → re-register → duplicate old token delivery: distinct tokens issued; duplicate old token refused while new token pins `:buf/a`.
  - Same-epoch concurrent registrations under identical `:display` reader-id: retiring first leaves second pinned after active-read rotation; retiring second frees `:buf/a`.
  - Multi-epoch counter monotonicity across epochs 1 → 2 → 3 (`[1 0]`, `[2 0]`, `[3 0]`).
  - Malformed/unregistered tokens (`nil`, `:display`, `[:field/dust 0]`, `[0 0]`, `[999 0]`, `{}`, `"1"`): all refused `:unknown-registration` with state unchanged.
  - Exact-mode `:wgpu` → `:cpu` switch with a live GPU reader on `:buf/a`: CPU tick 2 backpressures `:buffers-pinned` until genuine token retires.
  - `verify-checkpoint` retains a published revision while a live submitted reader is present and prunes it on re-verification once retired.

### 2. P2 — Replay Lease Preservation (`apply-result-fact` / `acquire-reader-lease` / `release-reader-lease`)
**Status: RESOLVED**

- **Implementation:** [`apply-result-fact`](../../src/cljc/dao/engine.cljc#L1129-L1175) compares the new canonical BLAKE3 digest (covering `field-id`, `tick`, `generation`, and exact `f32` bits) against any existing leased published entry before publishing. Identical republication preserves `(get published :leases #{})` without repinning the new epoch's physical buffer; conflicting content (changed inputs, visual 1-ULP drift, or visual generation change) is rejected with `:revision-in-use`, leaving the leased entry intact and calling `release-write-buffer` with `compute-submitted? = true` so `:wgpu` physical `:gpu-revision` reconciles.
- **Adversarial probes (all passed):**
  - Exact Round-8 reproduction: lease on `[:field/dust 1]` survives epoch-2 recovery and identical replay without repinning epoch-2 `:buf/b`; verifying checkpoint 2 retains `[:field/dust 1]`; `release-reader-lease` succeeds (`:ok`, `:buffer nil`); subsequent `verify-checkpoint 2` prunes `[:field/dust 1]`.
  - Coexistence of surviving epoch-1 immutable lease `:l1` and new epoch-2 physical lease `:l2` on `[:field/dust 1]`: releasing `:l1` leaves `:l2`'s custody pin intact (blocking `:buf/b` reuse on tick 3); releasing `:l2` frees `:buf/b`. Same-epoch `reset-to-checkpoint` remains blocked (`:active-readers-present`) while `:l1` is held.
  - Conflicting leased replay on `:wgpu` against deterministic mock: rejected `:revision-in-use` AND `:buf/b` `:gpu-revision` advances `[1 0] → [2 0]` to match the mock device; subsequent retry with authoritative inputs compiles `[2 0] → [3 0]` and publishes without `:stale`, preserving `:l1`.
  - Visual-mode 1-ULP drift on replay of a leased tick (within 2-ULP parity tolerance) and visual generation change with identical inputs: both rejected `:revision-in-use` with leased entry untouched.
  - Checkpoint tick 0 leased prior to epoch recovery survives recovery, ticks 1–2, and `verify-checkpoint 2`, releases cleanly, and prunes on re-verification.

### 3. P2 — Stale Restore Quarantine (`apply-result-fact`)
**Status: RESOLVED**

- **Implementation:** [`apply-result-fact`](../../src/cljc/dao/engine.cljc#L998-L1042) computes `stale-refusal?` for `:wgpu` steps on `:refused` / `:dao.nao.wgpu/refused` (in `:status` or `:acceptance`) with `:reason` or `:dao.nao.wgpu/reason` equal to `:stale`, checked after correlation validation and ahead of the definite-failure path. Matched facts quarantine `write-buf` with `:stale-revision`, clear `:pending-step`, and halt `:halted-quarantine` regardless of `:compute-submitted?` / `:write-failed?` flags.
- **Adversarial probes (all passed):**
  - Exact Round-8 reproduction against deterministic mock: physical patch of `:buf/b` to `[2 0]`, misreported `{:restored-revision [7 0]}`, mock refuses compute pass with `:dao.nao.wgpu/refused` `:dao.nao.wgpu/reason :stale`; forwarding correlated fact with `:compute-submitted? false :write-failed? false` (tested with both `:reason` and `:dao.nao.wgpu/reason`, and also via `:acceptance :dao.nao.wgpu/refused` with `:compute-submitted? true`) quarantines `:buf/a` (`:stale-revision`), sets `:halted-quarantine`, clears `:pending-step`, blocks `submit-tick`, same-epoch `reset-to-checkpoint`, and exact-mode `switch-backend`.
  - Full epoch-2 recovery path verified end-to-end against a fresh epoch-2 deterministic mock (`recover-device` → `confirm-restore` → replay tick 1 → execute tick 2, zero `:refused`/`:stale` events).
  - Foreign request-id / mismatched correlation with `:stale` is rejected `:uncorrelated-fact` with state unchanged.
  - Controls: non-stale `:validation` and `:capacity` refusals with `:compute-submitted? false :write-failed? false` stay retryable (`:step-failed`, `:running`, buffer `:free`).

### 4. P3 — Explicit `nil` `:restored-revision` (`confirm-restore`)
**Status: RESOLVED**

- **Implementation:** [`confirm-restore`](../../src/cljc/dao/engine.cljc#L1403-L1434) uses `(contains? report :restored-revision)` to separate presence from value validity, requiring `(and (word/pair? restored-revision) (not (word/zero? restored-revision)))` whenever the key is supplied.
- **Adversarial probes (all passed):**
  - Exact Round-8 reproduction (after 1 CPU tick, `:buf/b` `:needs-restore`): `{:restored-revision nil}` refused with `:invalid-restored-revision`, state identical, `:buf/b` remains `:needs-restore`.
  - Exhaustive invalid values (`nil`, `[0 0]`, `[]`, `[1]`, `[1 0 0]`, `[-1 0]`, `1`, `"1"`, `:one`, `false`): all refused `:invalid-restored-revision` with restore still pending.
  - Omission forms (`(confirm-restore s)`, `(confirm-restore s {})`, `(confirm-restore s {:unrelated 1})`): all select the default rule identically. Explicit valid `{:restored-revision [2 0]}` succeeds with `:gpu-revision [2 0]`.

### 5. Remaining Paths, Test Quality, and Portability Audit
**Status: CLEAN**

- **Stale-retry / premature-reuse audit:** All failure, rejection, reset, switch, and recovery paths in `dao.engine` maintain consistent logical `:revision` vs. physical `:gpu-revision`, `:gpu-resident?`, `:pins`, and `:submitted-readers` invariants. No bypass of quarantine, active-reader pinning, or restore gating was found.
- **Vacuous assertions audit:** Audited all R14 and updated regression tests in [`test/dao/engine_test.cljc`](../../test/dao/engine_test.cljc#L1848-L2965) (`r7-regression-submitted-readers-are-keyed-by-registration`, `r7-regression-epoch-recovery-fences-published-gpu-readers`, `r7-regression-reader-registration-tokens-are-unique`, `r7-regression-republication-preserves-outstanding-leases`, `r7-regression-stale-revision-refusal-quarantines`, and `confirm-restore` nil/invalid assertions). Assertions exercise real custody transitions (including active-read rotation before checking `can-reuse-buffer?`, mock refusal generation before forwarding, and checkpoint pruning before/after lease release); no vacuous or tautological assertions found.
- **Portability audit:** Every multi-host reader conditional in `src/cljc/dao/engine.cljc` and `test/dao/engine_test.cljc` orders `:cljd` before `:clj` (`:cljd` / `:jolt` / `:clj` / `:cljs`); no bare `#?(:clj ...)` exists; single-host conditionals are strictly host-specific (`:jolt` Scheme f32 helpers, `:cljd` `ByteData` import); `src/cljc/yang/postgraphics/wgpu/compute.cljc` has no reader conditionals.

---

## Independent Verification Log

| Command | Result |
| --- | --- |
| `clojure -M:test -n dao.engine-test` | `Ran 37 tests containing 1280 assertions. 0 failures, 0 errors.` Exit 0 |
| Independent JVM adversarial probe script (mock + engine, 68 checks across P1/P2/P2/P3) | `68 checks, 0 failures` Exit 0 |
| `clojure -M:kondo --lint src/cljc/dao/engine.cljc src/cljc/yang/postgraphics/wgpu/compute.cljc test/dao/engine_test.cljc` | `errors: 0, warnings: 0` Exit 0 |
| `mise exec -- cljstyle check src/cljc/dao/engine.cljc src/cljc/yang/postgraphics/wgpu/compute.cljc test/dao/engine_test.cljc` | Exit 0 (clean) |
| `git diff --check` | Exit 0 |
| `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | Exit 0 (empty) |

---

CONFIRM: CLEAN
