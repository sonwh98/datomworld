Completed-GMT: 2026-12-23 19:51:39 GMT
Completed-Local: 2026-12-24 02:51:39 +07
Coding-Agent: ZCode / qwen4-max (Lead System Architect delegate)
Session-ID: host session id not exposed to delegate; review keyed to subject commits 899190459 + fd09f5a1b

# RULING: Retro-architect review — dao.nao.wgpu composition refactor

## VERDICT: CHANGES (forward-fix; NOT a revert; NOT sign-off-able as landed)

The new boundary is architecturally RIGHT and is ratified in principle.
The landing is regression-bearing on the jolt lane (P0, empirically
reproduced) and carries three surface-hygiene defects. Retro SIGN-OFF is
WITHHELD until the exact corrections in §6 land and the gates in §7 pass.
The orchestrator's self-certification covered only the JVM lane; the jolt
lane was not exercised. Process deviation is recorded in §0.

Subject: `899190459` (refactor) + `fd09f5a1b` (device requires fix), on
master at review time (`HEAD = fd09f5a1b`).

---

## 0. Process deviation and scope corrections

- The refactor landed on master without Architect review. Per
  `docs/agents/roles/architect.md:14-17`, commit sign-off on completed,
  review-reconciled work precedes the orchestrator's commit/merge (trivial
  direct edits exempt; an API-boundary restructure is not trivial). The
  orchestrator self-certified. This ruling is the post-hoc review the
  coordination contract requires; the deviation is noted, not cured by
  this document.
- Brief scope correction 1: `test/dao/nao/wgpu/open_gpu_test.cljc` was NOT
  touched by the refactor commits (git stat of 899190459 lists only
  `wgpu.cljc`, `device.cljc`, `wgpu_batch_check.jolt`). The test already
  required `[dao.nao.wgpu :as wgpu]` (open_gpu_test.cljc:4) through the old
  umbrella aliases and survived because the refactor preserved the four
  surface names. No repoint was needed; none happened.
- Brief scope correction 2: the `p3_jolt.clj` repoint to
  `dao.nao.wgpu.device` is an UNCOMMITTED working-tree modification
  (`git status`: `M src/dev/dao/postgraphics/p3_jolt.clj`), not part of the
  landed refactor. It is reviewed here because the brief names it; it is
  independently wrong (§4.3) and must not be committed as-is.

## 1. Malleability governance — the boundary is RIGHT

Design authority (primary sources):

- `docs/design/dao.nao.wgpu.md:133-135` (§1.2): "the top-level
  `dao.nao.wgpu` namespace provides `open-gpu!`". The composition belongs
  in `dao.nao.wgpu` by design, not in a sub-namespace.
- `docs/design/dao.nao.wgpu.md:935` (§8.1 disposition table):
  `dao.nao.wgpu` = "host-local `open-gpu!` composition (§1.2) with declared
  facts retention, cursor minting before creation, and direct calls to the
  selected boundary constructor". The refactor implements exactly this row.
- `dao.nao.wgpu.device` appears NOWHERE in the §8.1 disposition table
  (dao.nao.wgpu.md:933-944). It is an unratified implementation-detail
  namespace; its content is governed by malleability, not by design law.

Cohesion (malleability.md:15-16, "things that change together live together"):

- The composition call chain `open-gpu! → open-with! → create-default-facts!`
  plus `deposit!` (wgpu.cljc:86-94, 67-83, 24-58, 61-64) changes as a unit:
  admission policy, cursor-before-create ordering, and close-ownership
  (§1.2, dao.nao.wgpu.md:152-199) are one contract. Co-locating them in
  `dao.nao.wgpu` is high cohesion.
- The validation cluster `valid-selection? / valid-facts? / valid-budgets? /
  bounded-natural?` (device.cljc:20-65) shares the `word` / `boundary` /
  `stream` primitive set and the selection-map data shape — a natural
  cluster per malleability.md:124-130 (call each other, same data, same
  external deps). Keeping it in `device` is defensible.
- The OLD split was an alias-only facade (9 lines, 4 `def` aliases of
  device fns) over an implementation ns named `device` that actually held
  the composition. That is indirection without isolation: the facade added
  a hop but bounded nothing, and the ns consumers require by name
  (`dao.nao.wgpu`) held no real code. The refactor formalizes structure that
  had already emerged (malleability.md:131, "you're just formalizing what
  exists"). The commit message's "owner correction applied (kept ns, not a
  pure delegate)" is consistent with this direction.

`valid-selection?` placement — CORRECT as `^:no-doc` in device:

- device.cljc:45 exposes it `^:no-doc`; its single external caller is the
  composition layer (wgpu.cljc:90). Per malleability.md:80-84, a fn called
  from another ns is public; `^:no-doc` correctly marks it mechanics, not
  API. Validation is a predicate over the selection data shape consumed by
  the boundary primitives — it belongs with the mechanics, and the
  composition calls DOWN into it. Moving validation up into `wgpu.cljc`
  would dissolve `device` entirely (also legitimate: one ~160-line ns,
  9 fns, under the ~12-fn extraction trigger of malleability.md:122) but is
  NOT required. Either shape satisfies the design; the landed shape is
  accepted.

Concept budget — NO new concepts:

- Before: 2 namespaces (umbrella + implementation). After: 2 namespaces
  (composition + mechanics). Same count, clearer meaning: `dao.nao.wgpu`
  is the API you call; `device` is internal validation. Public entry points
  in `dao.nao.wgpu`: 4 `defn` (multiple arities of `open-gpu!` count as one,
  malleability.md:74) — inside the 2–5 bound.
- Observation, not defect: `device` now has 1 public var (`^:no-doc`), below
  the 2–5 target. That target bounds API namespaces; an internal mechanics
  ns with a single `^:no-doc` seam is acceptable. If `device` ever gains a
  second independent public consumer, re-evaluate merging it into
  `dao.nao.wgpu`.

## 2. Coupling check

- `dao.nao.wgpu` requires boundary/device/mock/stream/ring
  (wgpu.cljc:9-13). All are stable bedrock except `mock`, which is
  architectural coupling (malleability.md:45-47): `open-gpu!` injects
  `mock/create!` as the `:mock` constructor (wgpu.cljc:92), unchanged from
  the pre-refactor device body. No accidental coupling, no cycle: `device`
  does not require `dao.nao.wgpu`. Direction composition → mechanics is
  correct.
- `device` requires boundary/word/stream (device.cljc:10-12). Note:
  899190459 trimmed this to `word` only, which broke `valid-facts?`
  (uses `stream/reader?`, `stream/writer?`, `boundary/valid-admission?`,
  device.cljc:29-31); `fd09f5a1b` restored the two requires. The fix is
  correct, but the need for a same-hour follow-up fix shows the refactor
  was committed without a load check of the trimmed ns.
- The `^:no-doc` exposure of `valid-selection?` is the right minimal seam
  (one caller, mechanics-marked). No internals leak beyond it.
- JOLT SIDE: the boundary is NOT honored there — `wgpu.jolt` still wraps
  `device` for composition that no longer lives in `device`. This is the
  P0 regression, §4.1.

## 3. Public-surface audit

`dao.nao.wgpu` (post-split):

| Var | Line | Disposition |
|---|---|---|
| `create-default-facts!` | wgpu.cljc:24 | public, external callers (open_gpu_test.cljc:59,92-94,203,222) — correct |
| `deposit!` | wgpu.cljc:61 | public, external caller (open_gpu_test.cljc:209,215) — correct |
| `open-with!` | wgpu.cljc:67 | public, external callers (open_gpu_test.cljc:50,53,95-103) — correct |
| `open-gpu!` (2 arities) | wgpu.cljc:86 | public, design-mandated entry (§1.2) — correct |
| `default-admission` | wgpu.cljc:16 | **DEFECT P1-1: over-exposed.** Was `^:private` in device pre-refactor (899190459^ device.cljc:16); the move silently promoted it to public. Zero external callers (repo-wide grep; the `default-admission` in test/dao/stream/http/dart_test.cljd:31 is an unrelated private def). Per malleability.md:95-96 ("0 results … mark it private or delete"), restore `^:private`. No docstring, no `^:no-doc`, no consumer — the promotion is accidental surface growth. |

`device` (post-split): 1 public var (`valid-selection?` `^:no-doc`,
device.cljc:45 — justified, §1) + 4 privates.

- **DEFECT P2-1: dead private `ok?`** (device.cljc:15-17). Its only callers
  were the composition fns that moved out; the moved code inlined
  `(= :dao.stream/ok (:dao.stream/outcome …))` (wgpu.cljc:32,72,76,79)
  because `ok?` was `defn-` and unreachable. `ok?` now has zero callers
  anywhere. Delete it (malleability.md:95-96, delete-or-privatize rule;
  the inlined form in the composition is acceptable and keeps device's
  surface minimal).
- `bounded-natural?`, `valid-facts?`, `valid-budgets?` remain correctly
  `defn-` (device.cljc:20,25,34) — internal callers only. No over-exposure.
- **DEFECT P2-2: stale ns docstring** (device.cljc:2-9). Still claims
  "admission defaults" and repeats the full default-admission paragraph,
  but `default-admission` was removed from device. The paragraph now lives
  where the data lives (wgpu.cljc:2-8) and is duplicated verbatim in device.
  Rewrite device's docstring to describe selection validation mechanics
  only; delete the duplicated admission paragraph.

Straggler scan for moved/deleted defs (repo-wide grep, src/test/demo/bench):

- `device/create-default-facts!`, `device/deposit!`, `device/open-with!`,
  `device/open-gpu!`: 4 straggler references, ALL in
  src/jolt/dao/nao/wgpu.jolt:7,8,9,31 — the P0 (§4.1).
- `device/default-admission`: zero references (was private; clean removal).
- No other consumer anywhere used the old umbrella aliases or device's
  moved fns. JVM/CLJS lanes are clean.

## 4. Regression scan — empirical results

### 4.1 P0-1: jolt lane cannot load dao.nao.wgpu (introduced by 899190459)

Mechanism: the `:jolt` alias puts `src/jolt` before `src/cljc`
(deps.edn:95; src/jolt/README.md:4-5), so on jolt `dao.nao.wgpu` resolves
to `src/jolt/dao/nao/wgpu.jolt`, while `dao.nao.wgpu.device` has no `.jolt`
override and resolves to the shared `device.cljc`. The refactor moved the
composition out of `device.cljc` but did not touch `wgpu.jolt`, whose
aliases and dispatch still name the moved vars:

- wgpu.jolt:7 `(def ^:no-doc create-default-facts! device/create-default-facts!)`
- wgpu.jolt:8 `(def ^:no-doc deposit! device/deposit!)`
- wgpu.jolt:9 `(def ^:no-doc open-with! device/open-with!)`
- wgpu.jolt:31 `(device/open-gpu! selection …)`

Reproduced (targeted probe, this review):

```text
$ jolt -Srepro -M:jolt -e "(require 'dao.nao.wgpu)"
error[analyze/no-such-var]: No such var: device/create-default-facts!
  --> src/jolt/dao/nao/wgpu.jolt:7:1
```

Blast radius: every jolt-lane consumer of `dao.nao.wgpu` fails at load.
That includes the committed `src/dev/dao/postgraphics/p3_jolt.clj:21`
(`[dao.nao.wgpu :as gpu]`, run via `-M:jolt:jolt-test` per its docstring and
tools/p3-replay.py:62). The demos are unaffected (they require
`dao.postgraphics.wgpu`, the separate FFI ns); `dao.postgraphics.wgpu/
terminal.cljc` requires only `dao.nao.wgpu.word`. Pre-refactor, device.cljc
held all four fns (899190459^ device.cljc:77,114,120,139), so this is a
regression introduced by the subject commit, not a pre-existing gap.

This also violates the src/jolt override law (src/jolt/README.md:7-8):
a `.jolt` override carries "the same public surface … as the portable
namespace they replace". The portable surface changed; the override was
not reconciled.

### 4.2 P0-2: wgpu_batch_check.jolt repoint is wrong (introduced by 899190459)

The commit repointed `test/dao/nao/wgpu_batch_check.jolt:2` from
`[dao.nao.wgpu :as gpu]` to `[dao.nao.wgpu.device :as gpu]`. But the script
calls `gpu/open-stream` (line 35), `gpu/poll!` (line 75) and
`gpu/open-gpu!` (line 105). `open-stream`/`poll!` are jolt-host entries
defined in `wgpu.jolt:18-23` over `native.jolt` — they NEVER existed in
`device.cljc`, before or after the refactor. `open-gpu!` no longer exists
in device either. The premise "they use device-level ops, so point them at
device" misreads the two-layer structure: the device-level ops live in the
jolt `dao.nao.wgpu` override, not in the portable mechanics ns.

Reproduced:

```text
$ jolt -Srepro -M:jolt test/dao/nao/wgpu_batch_check.jolt
error[analyze/no-such-var]: No such var: gpu/open-stream
  --> test/dao/nao/wgpu_batch_check.jolt:35:13
```

The pre-refactor require (`dao.nao.wgpu`) was correct and must be restored.

### 4.3 P0-3: uncommitted p3_jolt.clj repoint is wrong (working tree only)

The working-tree diff changes p3_jolt.clj:21 to
`[dao.nao.wgpu.device :as gpu]`, but the script calls `gpu/open-stream`
(p3_jolt.clj:61) and `gpu/poll!` (p3_jolt.clj:75) — same error as §4.2.
Do NOT commit this change. The committed require (`dao.nao.wgpu`) is the
correct one; it works again once P0-1 is fixed.

### 4.4 JVM lane — green (re-run by this review)

```text
$ clojure -M:test -n dao.nao.wgpu.open-gpu-test
Ran 8 tests containing 83 assertions. 0 failures, 0 errors.
```

Confirms the reported 8/83. The JVM/CLJS portable lane is sound; the
regression is confined to the jolt lane, which the self-certification did
not exercise (open-gpu-test is not in the jolt applicability manifest,
test/resources/yin/repl/jolt-applicability.edn — no wgpu rows).

## 5. Invariant posture (6 non-negotiables)

No change vs pre-refactor: the moved bodies are byte-equivalent modulo
`ok?` inlining; no hidden global state (`default-admission` is an immutable
def), no implicit control flow, no callbacks, no shared mutable state, no
layer collapsing (composition still calls only boundary/stream/ring/mock
public entries and the one `^:no-doc` validation seam), no assumed graphs
(constructor map is explicit, `:mock` injected by name). The refactor is
invariant-neutral. The defects are coupling-reconciliation and surface
hygiene, not invariant violations.

## 6. Exact corrections (required for retro SIGN-OFF)

C1 (P0-1) — reconcile `src/jolt/dao/nao/wgpu.jolt` with the new boundary.
The composition now lives in the portable ns that `wgpu.jolt` shadows, so
the override can no longer alias it from `device`. Recommended shape
(keeps the ratified boundary, no new namespace, no duplication):

1. In `src/cljc/dao/nao/wgpu/device.cljc`: restore the three composition
   mechanics `create-default-facts!`, `deposit!`, `open-with!` as
   `^:no-doc` fns (their pre-refactor bodies, 899190459^ device.cljc:77-137),
   using device-local `ok?` (which un-deads it, resolving P2-1 without
   deletion) and a device-private `default-admission` copy OR — preferred —
   take the admission map as an argument so the single source of truth
   stays in `dao.nao.wgpu`. Keep `valid-selection?` where it is.
2. In `src/cljc/dao/nao/wgpu.cljc`: keep `open-gpu!` and `default-admission`
   as the real owned API; define `create-default-facts!`, `deposit!`,
   `open-with!` as thin delegations to the device mechanics (the public
   surface names and contract are unchanged; `dao.nao.wgpu` remains "not a
   pure delegate" — it owns the design-mandated entry point, the admission
   policy, and the backend dispatch).
3. `wgpu.jolt:7-9,31` then resolve again unchanged.

   Alternative (equally acceptable, larger): keep the composition bodies in
   `dao.nao.wgpu` as landed and give the jolt seam its own namespace
   `dao.nao.wgpu.jolt` — the name the design already uses
   (dao.nao.wgpu.md:942) — ending the shadowing; repoint p3_jolt.clj and
   wgpu_batch_check.jolt to it for `open-stream`/`poll!`/native-wired
   `open-gpu!`. This is a redesign of the seam naming and requires an
   architect-approved follow-up brief; do not improvise it inside the fix.

   Either way: the jolt override must present the same public surface as
   the portable ns (src/jolt/README.md:7-8), and the fix must be proven by
   a jolt load probe, not by JVM tests alone.

C2 (P0-2) — revert `test/dao/nao/wgpu_batch_check.jolt:2` to
`[dao.nao.wgpu :as gpu]`. No other change to that file.

C3 (P0-3) — discard the uncommitted `src/dev/dao/postgraphics/p3_jolt.clj`
repoint (restore `[dao.nao.wgpu :as gpu]`). It was never committed; do not
commit it.

C4 (P1-1) — `default-admission`: restore `^:private` if it stays in
`dao.nao.wgpu` with no external caller (wgpu.cljc:16), or keep it public
only with a docstring and a named external consumer. Under C1's preferred
shape the single source of truth is `dao.nao.wgpu`'s private def, passed
into the device mechanics.

C5 (P2-1) — `ok?` (device.cljc:15-17): delete if the composition stays
inlined in `dao.nao.wgpu`; retained automatically under C1's recommended
shape. No dead private may remain.

C6 (P2-2) — rewrite device.cljc:2-9 docstring to "Selection validation
mechanics for the host-local GPU stream composition in dao.nao.wgpu" (or
similar); delete the duplicated admission paragraph. The admission
contract text belongs only where `default-admission` lives.

## 7. Gates for retro SIGN-OFF

G1. `clojure -M:test -n dao.nao.wgpu.open-gpu-test` — 8 tests / 83
    assertions, 0 failures (JVM lane, already green; must stay green).
G2. `jolt -Srepro -M:jolt -e "(require 'dao.nao.wgpu)"` — loads clean
    (P0-1 probe, this review's reproduction must disappear).
G3. `jolt -Srepro -M:jolt test/dao/nao/wgpu_batch_check.jolt` — runs to
    `P3U2_JOLT_CHECK` with the native library present (needs
    `bb build:jolt-wgpu` / `JOLT_WGPU_LIBRARY`; the load-time no-such-var
    failure at line 35 must be gone regardless of library presence).
G4. p3_jolt.clj committed require restored; `tools/p3-replay.py` driver
    path loads on jolt.
G5. Surface re-count: `dao.nao.wgpu` 4 public defns, `default-admission`
    private (or justified public); device no dead vars; docstrings truthful.

When G1–G5 pass and the fix is review-reconciled, the Architect will issue
RETRO-SIGN-OFF on the corrected state. Until then the landed refactor is
CHANGES-required and the orchestrator must not treat fd09f5a1b as
architect-approved.

## 8. Disposition summary

| Item | Severity | Evidence | Disposition |
|---|---|---|---|
| Boundary direction (composition in dao.nao.wgpu, mechanics in device) | — | dao.nao.wgpu.md:133-135,935; malleability.md:15-16,131 | RATIFIED |
| valid-selection? ^:no-doc in device | — | device.cljc:45; wgpu.cljc:90 | RATIFIED |
| Concept budget / 2–5 bound | — | 2 nses before/after; 4 public defns | PASS |
| jolt wgpu.jolt dangling device aliases | P0 | wgpu.jolt:7-9,31; reproduced no-such-var | FIX C1 |
| batch_check repoint to device | P0 | wgpu_batch_check.jolt:2,35,75,105; reproduced | FIX C2 |
| p3_jolt.clj uncommitted repoint | P0 | p3_jolt.clj:21,61,75 (working tree) | FIX C3 |
| default-admission public promotion | P1 | wgpu.cljc:16; 0 external callers; was ^:private | FIX C4 |
| ok? dead private | P2 | device.cljc:15-17; 0 callers | FIX C5 |
| device stale/duplicated docstring | P2 | device.cljc:2-9 vs wgpu.cljc:2-8 | FIX C6 |
| JVM open-gpu-test | — | re-run: 8 tests / 83 assertions green | PASS |
| 6 invariants | — | bodies moved verbatim; explicit dispatch preserved | PASS |
| Process: commit before review | deviation | architect.md:14-17 | RECORDED |

— Lead System Architect (retro review, CHANGES; sign-off withheld pending §6–§7)