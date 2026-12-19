Completed-GMT: 2026-12-19 13:27:13 GMT
Completed-Local: 2026-12-19 20:27:13 +0700 (Indochina Time)
Coding-Agent: qwen (qwen4-max)
Session-ID: pending (qwen4-max session)
# Cross-family adversarial review — `open-gpu!` impl (4e331fb7e) vs §1.2 contract

## VERDICT: **FIX-ROUND**

One P2 composition-hygiene deviation (item 1) with a verified one-line apply-ready
fix; the remainder are P3 test-hardening / scope advisories. **Functionally the
implementation is conformant**: every §1.2 bullet was verified by static read, the
targeted JVM run (7 tests / 68 assertions, 0 failures / 0 errors), and read-only
adversarial probes. The round is a small hygiene + test-locking pass, not a redesign.
No P0/P1 correctness defect was found.

## Object, scope, method

- Branch `feat/postgraphics-v11-open-gpu` @ `4e331fb7ec3b5286f9231927d6a251991d4d2c8e`,
  worktree `/Users/sto/workspace/datomworld-open-gpu`, directly above `2c6a4e506`.
  Diff: `src/cljc/dao/nao/wgpu.cljc` (+284) and `test/dao/nao/wgpu/open_gpu_test.cljc` (+171).
- Contract: `docs/design/dao.nao.wgpu.md` §1.2 (lines 127–199, committed `fc6cbe692`),
  §3.1 (474–495), §4 (547–585), §4.1 (587–596), §9 gate 1 (982–992). Prior contract
  review `1797683700000` Sections A/B (the required edits). Implementer findings
  `1797685260000-engineer-open-gpu-impl.gpt-6.2-sol.findings.md` (worktree).
- D1 composition APIs read for correctness: `dao.nao.wgpu.mock` (`open`, `stream-handle`,
  `accounting`, `dispatch-facts`), `dao.nao.wgpu.boundary` (`open`, `readback-plan`,
  `surface-plan`, `plan`), `dao.nao.wgpu.ledger` (`open`, `charge`, `summary`),
  `dao.nao.wgpu.word`, `dao.stream` (protocols + outcome sets), `dao.jing/canonical-bytes`,
  `dao.host.bytes/length`, `dao.stream.ringbuffer/create!`.
- Method: READ-ONLY. Independent JVM run `clojure -M:test -n dao.nao.wgpu.open-gpu-test`
  (no suites). Read-only `clojure -M -e` probes (no file writes) for custody-after-gap,
  correlation cap, shared-facts identity, surface binding, and fix equivalence. Node /
  Dart / Jolt lanes were **not** re-run (constraint: targeted JVM only); those 7/68 results
  are implementer-reported and I flag them as such rather than independently confirmed.

All path:line references below are worktree-relative unless noted.

## 1. §1.2 bullet-by-bullet conformance

| §1.2 requirement | Verdict | Evidence (path:line + scenario) |
|---|---|---|
| Override triple `{:writer w :reader r :admission a}`; pass writer+declaration to boundary; trust same-sequence claim | PASS | `valid-facts?` wgpu.cljc:37–47 checks reader?/writer?/admission; `open-with!`:269 passes `{:writer :admission :owned?}`. Same-sequence is the host's declaration (contract), correctly trusted. Probe P2: two opens on one ring keep distinct identities and the ring stays open. |
| Cursor-before-create `(stream/cursor r :dao.stream/newest)`; first create deposit retained; reversed-order control skips | PASS | `open-with!`:267 mints before `create-gpu!`:269. Test open_gpu_test.cljc:27–46: pre-minted cursor sees `ready`/`lost`; reversed control mints after deposit → `:dao.stream/blocked` (genuinely fails to see it). |
| Default fresh evicting `:local/wgpu-facts` per open; declared count/byte/fact/diagnostic ceilings; evict oldest to enforce both | PASS | `default-admission`:15–20 (64 / 524288 / 131072 / 4096, canonical CBOR incl. envelope); `retain`:80–88 evicts on both ceilings; `fact-size`:90–95 per-fact/diagnostic. Tests :137–149 (entry) and :151–171 (byte + per-fact + diagnostic) force real eviction. Bounds are real and enforced. |
| Bound diagnostics + cap readback before dispatch so every valid fact fits | PASS (with P3 item 2) | Readback cap `mock-options`:155–165 (`raw-limit` from fact budget, ledger 64 KiB rounding ⇒ max 64 KiB raw ⇒ Base64 87384 B < 131072). Test :163–171: 131072 B readback refused `:capacity`, 4 B admitted. Diagnostic detail-drop `deposit!`:172–177 present but unreachable under mock (item 2). |
| Outcome map exact; non-ok passthrough unchanged; failed facts/cursor never start boundary | PASS | Success `{:outcome :ok :gpu :facts :cursor}`:272 (only these keys). `open-with!`:264–275 returns facts/minted/create results unchanged; test :48–72 uses `identical?` and asserts constructor call-count 0 on mint failure. |
| Static dispatch; no registry/registration/discovery; headless surface constraints; `:not-found` paths | PASS | `open-gpu!`:277–284 `case` on `:backend`; no registry/global state. `valid-selection?`:76–78 headless needs empty surfaces + no `:surface`; non-headless named `:surface` needs binding. Test :74–83 + probe P5: unbound→`invalid-spec`, well-formed headless→`not-found`. |
| Fresh identity per open; independent boundary; no pooling; shared caller facts correlated by identity+epoch | PASS | `create-mock!`:242 and `create-default-facts!`:103 `random-uuid` per open. Test :103–123 distinct identities/descriptors; probe P2 shared-ring distinct devices. |
| Close ownership: default closed after final owed deposits, tail readable; caller facts left open; pre-handle failure closes owned default; reader discard / gap never release custody | PASS | `finish-mock!`:179–187 deposits owed facts then `(when owned? close! writer)`; `open-with!`:274 closes owned on pre-handle failure. Tests :103–135 (tail `:end` vs caller `:blocked`/append-ok). Probe P1: append after gap = `:ok` (custody retained). |

§4 handle contract also holds: `mock-handle` declares `#{:writer :closable}` (test :108),
`descriptor` stable before/after close (test :117), `close!` idempotent (test :115–116),
append outcomes within the §4 closed set (`ok`/`full`+retry/`invalid-value`/`closed`/`transport-error`).

## 2. Numbered findings (P0–P3)

### Item 1 — P2 — Facade reaches into boundary ledger internals (composition hygiene)
`src/cljc/dao/nao/wgpu.cljc:250`
```clojure
:dao.nao.wgpu/budget-bytes (get-in @cell [:boundary :ledger :budgets :device])
```
**Failure scenario.** Brief focus #3 and §1.2/§8.1 sanction *direct calls to the selected
boundary constructor*, not reads of boundary-private state. This is the **only production
namespace** in the repo that traverses `[:boundary :ledger …]`: every other production /
composition consumer uses the public `mock/accounting` inspector (e.g.
`test/yang/postgraphics/wgpu/composer_test.cljc:45`, `test/dao/nao/wgpu/boundary_test.cljc:189`);
only white-box *boundary tests* read the raw cell (`boundary_test.cljc:608–609`,
`composer_test.cljc:414`). The facade couples the portable composition layer to the mock's
internal cell layout and the boundary's private ledger representation. If the mock/boundary
internal shape changes (a legitimate D1 refactor), the facade silently reads `nil` for
`:budget-bytes` and the `ready` fact loses its budget — with no import-level dependency audit
catching it (the implementer's audit is namespace-graph only and reported clean).

**Apply-ready fix (verified equivalent).** Replace line 250 with the public inspector:
```clojure
:dao.nao.wgpu/budget-bytes (get-in (mock/accounting @cell) [:budgets :device])
```
Probe confirmed both reads return `[536870912 0]` (512 MiB) for the same cell, so the
`ready` fact is byte-identical and all 68 assertions are unaffected. `mock/accounting` is
pure and called once at open; no behavioral change. This is the FIX-ROUND driver.

### Item 2 — P3 — Diagnostic bounding fallback is unreachable/untested; §3.1 field tension
`src/cljc/dao/nao/wgpu.cljc:172–177` (`deposit!`), contract `docs/design/dao.nao.wgpu.md:493` (§3.1), :160–161 (test)
**Failure scenario.** `deposit!` drops `:dao.nao.wgpu/detail` from an oversized diagnostic and
re-deposits. But the mock/boundary emit **no** `:dao.nao.wgpu/diagnostic` facts (grep of
`boundary.cljc`/`mock.cljc` returns none), so this branch is dead code in the mock-first
implementation. The test only asserts the writer *refuses* an oversized diagnostic
(`invalid-value`, open_gpu_test.cljc:160–161); it never exercises the bound-and-retain path.
§3.1 says a diagnostic "carries `:reason` and `:detail`"; silently omitting `:detail` produces
a fact a peer reconstructing §3.1 shape would see as field-missing. The choice is disclosed in
the implementer findings ("Oversized diagnostic detail is omitted if the remaining envelope
fits"), so it is not a *silent* contract invention — but it is unverified and resolves a
contract tension by fiat.
**Fix (advisory).** Either (a) add a fixture that drives an oversized diagnostic through the
deposit path and asserts the retained fact keeps `:reason` and fits the declaration, or (b)
explicitly mark the fallback as forward-defensive for real boundaries and ratify the
bounding strategy in §1.2/§3.1 (prefer truncating `:detail` to fit over dropping it, so the
§3.1 field set is preserved). Not merge-blocking on its own; rides with item 1.

### Item 3 — P3 — Lock custody-after-gap and cursor-mismatch in tests
`test/dao/nao/wgpu/open_gpu_test.cljc:137–149`; contract `docs/design/dao.nao.wgpu.md:198–199`
**Failure scenario.** The eviction test forces a gap then closes; it never appends *after* the
gap. The contract bullet "reaching a facts gap [does not] release GPU custody" is conformant by
construction and probe-verified (P1: append-after-gap = `:ok`), but a future change that
auto-closes on gap would still pass the current test. Likewise `create-default-facts!` returns
`:dao.stream/cursor-mismatch` for a foreign-identity cursor (wgpu.cljc:124–125) with no test.
**Apply-ready fix.** After the gap assertion at open_gpu_test.cljc:145 add:
```clojure
(is (= :dao.stream/ok (outcome (stream/append! gpu (buffer-command 256)))))
```
and add a small case reading a cursor minted on a *different* default stream, asserting
`:dao.stream/cursor-mismatch`. Both lock already-correct behavior against regression.

### Item 4 — P3 — Gate-1 "second reader" exercised as a second read on one handle
`test/dao/nao/wgpu/open_gpu_test.cljc:33–34,41`; contract `docs/design/dao.nao.wgpu.md:987–988`
**Failure scenario.** §9 gate 1 says "a second reader at the same cursor must observe the same
fact." The test reads the same cursor twice on the *same* reader handle. That proves
non-destructive immutable-cursor reads, but not independence between two reader handles; the
default stream exposes a single reader, so independent-peer coverage is effectively deferred to
gate 4. Minor wording-vs-coverage gap, not a defect.
**Fix (advisory).** On a shared `:facts` override, open two GPUs and assert an independent
reader/cursor on the shared sequence observes the same retained fact without interfering with
the other (full peer matrix stays gate 4). Optional for this wave.

### Item 5 — P3 (informational) — Mock-first dispatch is not yet target-specialized
`src/cljc/dao/nao/wgpu.cljc:282–284`
**Scenario.** The single `.cljc` `case` returns `:dao.stream/not-found` for
`:webgpu`/`:wgpu-rs`/`:headless` on **all** targets, including CLJS where a browser boundary
exists. This is the disclosed mock-first scope and is conformant: prior review
`1797683700000` Section B.1 explicitly endorses "return `:dao.stream/not-found` for
unimplemented real backends," and §9 gate 1 is fixture-driven. **Not a defect now.** When the
browser/Jolt legs land, the facade must gain target-specialized dispatch wiring `:webgpu`→web,
`:wgpu-rs`→jolt, and `:headless`→compiled-in browser/native with `:headless` preserved in the
descriptor (§1.2). Track as follow-up, not a blocker.

## 3. Test strength

- **Fixtures assert CONTRACT, not echo.** The ordering fixture injects a deposit from inside a
  constructor and checks the pre-minted cursor sees it, two reads agree, and the reversed-order
  control *fails* to see it (`:blocked`). Failure fixtures use `identical?` for unchanged
  passthrough and a call-counter to prove the constructor is uncalled on mint failure. Eviction
  fixtures force real entry/byte pressure and assert the §4.1-observable `:gap` + recovery
  cursor == `:oldest`. These are contract assertions, not implementation echoes. Strong.
- **§4.1-observable eviction.** Both ceilings are independently forced (23×3 facts > 64 entries;
  5×~110 KB > 524288 B) and yield `:gap`; per-fact (131072) and per-diagnostic (4096) refusals and
  the readback `:capacity` cap are asserted. Declared bounds are real and enforced.
- **Portable lanes.** JVM independently re-run: 7/68, 0 failures/0 errors (matches claim). Node,
  Dart, Jolt 7/68 are implementer-reported; I did not re-run them (JVM-only constraint). Static
  portable scan found no obvious lane violation (`random-uuid`, `volatile!`, `atom`/CAS, `reify`,
  reader-conditional catch `#?(:cljd Object :cljs :default :default Exception)`); the Jolt catch
  falls to `:default Exception` — worth a glance from the implementer since I could not execute it.
- **7/68 vs §9 gate 1.** Sufficient for gate-1's open-gpu additions (ordering, reversed control,
  failed-mint-uncalled, unavailable/malformed outcomes, forced eviction gap). Residual gaps are the
  P3 advisories above (custody-after-gap lock, independent second reader, diagnostic fallback).

## 4. Composition hygiene

- **Imports nothing forbidden.** Requires only `dao.host.bytes`, `dao.jing`, `dao.nao.wgpu.mock`,
  `dao.nao.wgpu.word`, `dao.stream`. No direct `boundary`/`command`/`ledger`/`web`/`jolt` import.
  Consistent with the implementer's clean dependency audit (18/18/18/22 namespaces).
- **No registry / global state.** Only immutable `def` constants (`default-admission`,
  `envelope-bytes`); all atoms are per-open locals. No registration side effect, no host discovery.
- **Reach into boundary privates.** One deviation — item 1 (`wgpu.cljc:250`). Everything else uses
  documented constructors/inspectors (`mock/open`, `mock/stream-handle`, `stream/*`, `word/*`).

## 5. Self-decided divergences audit (focus #4)

All four decisions listed in the implementer findings were verified against the code; **none
silently invents contract**:
1. Override admission keys `:max-fact-bytes`/`:max-diagnostic-bytes`, 512 B envelope reserve,
   ledger-rounding can block tiny-override readback — `valid-facts?`:37–47, `mock-options`:155–165.
   Disclosed; legitimate discretion (§1.2 delegates numeric defaults to the published policy).
2. Mock simulates requested features/limits at epoch 1, milestone `:none`, power a hint —
   `create-mock!`:246–251. Disclosed; `:budget-bytes` is the *real* clamped ledger budget (good).
3. Concurrent append during deposit → retryable `:full`; close fences new appends and lets the
   active append publish owed facts before the close fact + owned tail — `mock-handle`:228,
   `close!`:231–238, `release-append!`:189–194. Disclosed; conforms to §4 (`full`+retry) and §1.2
   close ownership. The phase CAS machine calls `finish-mock!` exactly once across the
   open/appending/closing/closed transitions (traced; no double-finish, no custody leak).
4. Gap handling is the interpreter's responsibility (freeze ingress, teardown/rebuild under §4.1);
   the facade does not auto-teardown or release custody — probe P1 confirms. Disclosed; conforms to
   §4.1 (the facade correctly retains custody).

The diagnostic detail-drop (item 2) is also disclosed but carries the §3.1 tension and an untested
path; it is the one self-decision worth ratifying explicitly.

## Verification evidence

- `clojure -M:test -n dao.nao.wgpu.open-gpu-test` (worktree, JVM): **Ran 7 tests containing 68
  assertions. 0 failures, 0 errors.**
- Probe P1: gap-outcome `:gap`, append-after-gap `:ok` ⇒ custody retained.
- Probe P3: 200 KB correlation id → `:invalid-value` pre-dispatch; next normal append `:ok` ⇒ no fence.
- Probe P2: two opens on one shared ring ⇒ distinct device identities; caller ring append `:ok` after
  both GPU closes ⇒ caller facts left open.
- Probe P4: `:surface :main` + `:surfaces {:main {:backings 2 :milestone :displayed}}` through
  `open-gpu!` ⇒ surface `:configure` `:ok` (binding flows through the facade).
- Probe P5: named `:surface` without binding ⇒ `:invalid-spec`; well-formed `:headless` ⇒ `:not-found`.
- Fix equivalence: `(get-in @cell [:boundary :ledger :budgets :device])` ==
  `(get-in (mock/accounting @cell) [:budgets :device])` == `[536870912 0]`.

## Bottom line

Conformant mock-first `open-gpu!` with genuine contract-level fixtures and correct custody,
ordering, ownership, retention and dispatch semantics. Apply item 1 (one line, verified) to clear
the composition-hygiene invariant; items 2–5 are P3 hardening/scope notes that can ride along or be
deferred. After item 1, this is READY.