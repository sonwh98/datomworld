Completed-GMT: 2026-12-19 13:48:51 GMT
Completed-Local: 2026-12-19 20:48:51 +0700 (Indochina Time)
Coding-Agent: qwen (qwen4-max)
Session-ID: pending (qwen4-max session)
# Confirmation round — `open-gpu!` fixes (0fe2efc38) vs FIX-ROUND items 1–5

## VERDICT: **CONFIRMED-READY**

All five items from `1797686341000-reviewer-open-gpu-impl.qwen4-max.findings.md` are
closed at the new tip. Item 1 (the P2 composition-hygiene driver) is fixed exactly as
prescribed — boundary-owned public accessor, no reach-through — and now value-locked by
tests. Items 2–4 are closed with genuine contract-level fixtures (sentinel ratification +
driven deposit path, custody-after-gap + foreign-cursor locks, truly independent second
reader). Item 5 is closed by disclosure. No new deviation was introduced by the fix.
Targeted JVM lane independently re-run: **8 tests / 83 assertions, 0 failures, 0 errors.**

## Object, scope, method

- Branch `feat/postgraphics-v11-open-gpu` @ `0fe2efc380a7b466abd7559a0296a0a3a347af71`,
  worktree `/Users/sto/workspace/datomworld-open-gpu`, directly above `4e331fb7e`.
  Fix diff: `src/cljc/dao/nao/wgpu.cljc` (+15/−7 net across 3 hunks),
  `test/dao/nao/wgpu/open_gpu_test.cljc` (+49/−3), `docs/design/dao.nao.wgpu.md` (+4).
  No other production file touched.
- Fix report: worktree `collab/dao-postgraphics/1797687206000-engineer-open-gpu-fixes.gpt-6.2-sol.findings.md`.
- Method: READ-ONLY. Full static re-read of facade + test at the new tip; grep audit for
  residual reach-through; structural read of the public APIs the fix relies on
  (`mock/accounting`, `ledger/summary`, `ring/attach!`, `ring/make-attacher`); independent
  JVM run `clojure -M:test -n dao.nao.wgpu.open-gpu-test` (no suites); read-only
  `clojure -M -e` probes P6/P7 (no file writes). Node / Dart / Jolt lanes were **not**
  re-run (constraint: targeted JVM only); their 8/83 results are implementer-reported and
  I flag them as such rather than independently confirmed.

All path:line references are worktree-relative unless noted.

## Item-by-item closure

### Item 1 — P2 composition hygiene — CLOSED (verified, exact prescribed fix)

`src/cljc/dao/nao/wgpu.cljc:252` now reads:
```clojure
:dao.nao.wgpu/budget-bytes (get-in (mock/accounting @cell) [:budgets :device])
```
- **Boundary-owned accessor, not reach-through.** The chain is two public, owner-defined
  APIs: `mock/accounting` (`mock.cljc:16–24`, public `defn`, the same inspector used by
  `composer_test`/`boundary_test`) delegates to `ledger/summary` (`ledger.cljc:101–107`,
  public `defn` returning `{:budgets budgets …}`). The facade no longer traverses the
  mock's private cell layout or the boundary's private ledger representation.
- **Grep audit:** `grep -n ":boundary\|:ledger" src/cljc/dao/nao/wgpu.cljc` → **no matches**.
  The only production reach-through in the repo is gone. Imports unchanged
  (`wgpu.cljc:9–13`: `dao.host.bytes`, `dao.jing`, `dao.nao.wgpu.mock`, `dao.nao.wgpu.word`,
  `dao.stream`) — still nothing forbidden, no registry/global state introduced.
- **Regression lock.** The nil-read failure mode I flagged is now test-fatal:
  `open_gpu_test.cljc:133` asserts `[536870912 0]` (512 MiB default) and `:134–135` asserts
  `[65536 0]` for a caller-selected `:budgets {:device-bytes 65536}` override
  (`:123–124`). A silent `nil` from any future internal-shape refactor fails both. The
  override path also proves the value is the *real clamped ledger budget*, not an echo of
  the request (`mock-options`:155–165 → ledger → accounting).

### Item 2 — P3 diagnostic bounding / §3.1 tension — CLOSED (ratified + driven)

- **Strategy:** `deposit!` (`wgpu.cljc:172–179`) now replaces an oversized `:detail` with
  the sentinel `:dao.nao.wgpu/detail-omitted` (`assoc`, not `dissoc`). The §3.1 field set
  (`:reason` + `:detail`) is **preserved** — this resolves the tension I flagged in the
  direction I advised (keep the field present rather than silently missing), with an
  explicit marker instead of partial data masquerading as full.
- **Ratification:** `docs/design/dao.nao.wgpu.md:497–500` (§3.1) documents the sentinel:
  bounded diagnostic keeps reason and envelope and must fit the declared limit. No longer
  a self-decision by fiat.
- **Path now driven, not dead:** new fixture `oversized-diagnostic-deposits-a-bounded-detail`
  (`open_gpu_test.cljc:176–192`) pushes a 4200-char-detail diagnostic through `deposit!`
  into the **real default writer**: asserts `true` return, `:ok` read, and **full equality**
  of the retained fact with the bounded map (reason + envelope + sentinel detail) — a
  contract assertion, not an echo. Then with `:max-diagnostic-bytes 1` (sentinel fact still
  oversized) asserts falsey return **and no append** (`:blocked` at the retained cursor).
  Both branches of the fallback are locked.
- **Probe P6:** canonical CBOR size original = **4488 B** (> 4096 limit), bounded =
  **334 B** (≤ 4096). The bounded fact genuinely fits; the default writer's independent
  `fact-size` enforcement (`wgpu.cljc:138`) corroborates.
- **Seam note (not a finding):** `deposit!` moved from `defn-` to `defn ^:no-doc` so the
  fixture can drive it. Consistent with the namespace's existing seam pattern
  (`create-default-facts!`:100, `open-with!`:261 are already `^:no-doc` public). No API
  contract expansion; `open-gpu!` remains the entry point.

### Item 3 — P3 custody-after-gap + cursor-mismatch locks — CLOSED (exact prescribed fixes)

- **Custody after gap:** `open_gpu_test.cljc:169–170` appends `buffer-command 256` after
  the gap/recovery assertions and asserts `:dao.stream/ok` — precisely my apply-ready line.
  A future auto-close-on-gap change now fails the suite. The test then closes explicitly
  and locks the owned tail `[[:dao.nao.wgpu/closed] :dao.stream/end]` (`:171–174`).
- **Foreign cursor:** `open_gpu_test.cljc:136` reads GPU-1's default reader with the peer
  GPU's startup cursor (minted on a *different* default stream, distinct `random-uuid`
  identity) and asserts `:dao.stream/cursor-mismatch` — exercising `wgpu.cljc:124–125`.
  Both previously probe-only behaviors are now regression-locked.

### Item 4 — P3 gate-1 second reader — CLOSED (truly independent, probe-strengthened)

- **Fixture rebuild** (`open_gpu_test.cljc:32–45`): one caller-supplied ring
  (`ring/create!`), two attaches via `ring/make-attacher` → `reader-a` / `reader-b`; two
  `open-with!` calls on the shared writer with distinct readers; `second-read` is now
  `(stream/next (:facts peer) cursor)` — **reader-b observing GPU-1's fact at GPU-1's
  cursor**, not a second read on one handle. Asserts both opens `:ok`, handles
  non-`identical?`, each reader sees its own constructor fact, and cross-reader equality
  `(= first-read second-read)`. Reversed-order control retained (`:46–49,56`).
- **Structural independence verified:** `ring/attach!` (`ringbuffer.cljc:173–191`) mints a
  fresh `random-uuid` attachment id per call, registers its own `:open?` flag, and returns
  a **new** `RingHandle` over the shared state; reader ops gate on that attachment's own
  flag (`:58`). `make-attacher`'s resolver is a local literal map in the test — its
  docstring explicitly designates it composition/test infrastructure, never a registry.
  No global state, no ownership violation (`owned?` false on override; shared writer
  closed only explicitly at `:61–64`).
- **Probe P7 (stronger than the fixture):** two attaches → distinct handles, cross-read
  agreement `true`, value correct; after closing reader-a, its cursor returns
  `:dao.stream/closed` while reader-b **still reads `:ok` at the same cursor**. Independent
  handles *and* independent lifecycles — a genuine second reader, not a wrapper alias.

### Item 5 — P3 informational target specialization — CLOSED (disclosure)

`open-gpu!` docstring (`wgpu.cljc:280–285`) now records the future static wiring:
`:webgpu`/`:wgpu-rs` → owning constructors when available on target; `:headless` →
compiled-in real constructor, no surface bindings, `:headless` preserved in descriptor.
Dispatch itself unchanged (`:289–291`, `not-found` for real backends, locked by
`open_gpu_test.cljc:100–101`). Conformant mock-first scope per prior review Section B.1;
follow-up tracked, not a blocker.

## Verification evidence

- `clojure -M:test -n dao.nao.wgpu.open-gpu-test` (worktree, JVM, independent re-run):
  **Ran 8 tests containing 83 assertions. 0 failures, 0 errors.** Matches the fix report
  (7/68 → 8/83, +1 test / +15 assertions).
- Grep: no `:boundary`/`:ledger` traversal remains in `src/cljc/dao/nao/wgpu.cljc`.
- Probe P6: bounded-diagnostic canonical size 334 B ≤ 4096 (original 4488 B refused).
- Probe P7: cross-reader agreement + independent attachment lifecycle (close a ⇒ b reads).
- Fix scope: `git show --stat 0fe2efc38` = exactly docs + facade + test; commit sits
  directly on `4e331fb7e`; worktree carries only untracked collab artifacts.

## Residual notes (non-blocking, no action required this wave)

1. **Wording nuance (§3.1):** the doc says "the boundary *may* set" the sentinel, while in
   this mock-first slice the facade's `deposit!` applies it when depositing boundary
   facts. The permissive "may" ratifies the strategy regardless of applier; harmless, but
   when real boundaries land, confirm who owns bounding (boundary vs composition) and
   tighten the sentence then.
2. **Portable lanes:** Node / Dart / Jolt 8/83 remain implementer-reported (JVM-only
   constraint this round). The new fixture uses `str/join`, `ring/make-attacher`,
  `random-uuid`-backed attaches and `^:no-doc` seams — all previously exercised portable
   patterns; the Jolt reader-conditional catch noted last round is unchanged.
3. **Item 5 follow-up** stays on the books for the browser/Jolt legs (target-specialized
   dispatch), as disclosed.

## Bottom line

The P2 hygiene deviation is cleared with the exact verified one-line fix and is now
value-locked against regression; every P3 advisory was closed with real contract-level
fixtures or ratification, and the independent-reader gate-1 fixture is now genuinely
second-reader (probe-confirmed down to attachment lifecycle). No new defects, no new
composition deviations, no contract invented by fiat. **CONFIRMED-READY** for merge of
`0fe2efc38`.
