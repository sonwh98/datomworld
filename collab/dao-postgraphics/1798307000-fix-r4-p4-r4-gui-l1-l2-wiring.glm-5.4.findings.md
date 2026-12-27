Completed-GMT: 2026-12-26 18:26:01 GMT
Completed-Local: 2026-12-27 01:26:01 +07
Coding-Agent: ZCode (Engineer delegate, Z.AI Start Plan lane)
Model: GLM-5.4 (account:zai-individual-coding-plan/GLM-5.4)

# Fix R4 — P4-R4 GUI Layer 1/Layer 2 wiring (`feat/p4-r4-gui-l1-l2-wiring`, baseline `f9a2075de`)

Worktree: `/Users/sto/workspace/datomworld-p4-r4-wiring`. Nothing committed, merged, or pushed;
HEAD is still `f9a2075de`. `native/jolt-wgpu/` and `collab/` (other than this file) untouched.

## Result

All 5 failures are fixed. The tests were right; the R4 implementation was incomplete.

| Gate | Result |
|---|---|
| `clojure -M:test -n dao.postgraphics.gui-semantics-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.wgpu.ui-test -n yang.postgraphics.dependency-test` | **Ran 47 tests containing 2024 assertions. 0 failures, 0 errors.** (was 47 / 1999 / 5 failures / 0 errors) |
| `clojure -M:kondo --lint <4 files>` | errors: 0, warnings: 0 |
| `mise exec -- cljstyle check <4 files>` | exit 0, clean |
| `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | exit 0, no output |
| `git diff --check` | exit 0, no output |

The 25 added assertions are new regressions (12 in gui-composition-test, 13 in gui-semantics-test);
no existing assertion was changed or removed. Per namespace: gui-semantics-test 7, dependency-test 2,
gui-composition-test 14, ui-test 24.

## Diagnosis: tests encode the correct contract

Both failing tests (`drop-and-inner-shadow-lowering-and-refusal` at `gui_composition_test.cljc:614-615`,
`p4-r4-review-fixes-regressions` at `:2036-2039`) are pre-existing baseline tests that assert: with the
profile declaring `:ui/shadow [:derive :hash/no-shadow]` and the sink authorizing `:hash/no-shadow`,
a shadowed shape lowers `:approximate` with exactly `[{:effect :ui/shadow :derive :hash/no-shadow}]`.

That is the written contract. v11 §2.1.1: "Optional downgrade requires authorized derivation **and a
fresh coverage check**." v11 §2.1 rule 3: "A policy-approved approximation yields a distinct derived
root and diagnostic." R4 folded the *underived* node's Layer 1 requirements into one request and
performed no fresh check.

Root cause, all five assertions (one cause): R4 added `(world/node-descriptors node)` to the shape
request. For a shadowed shape with a solid fill, `world/node-descriptors` returns `#{:vector/rich-styling}`
*solely because of* `:shadow`. `:vector/rich-styling` has no fallback of its own, so `gui-effect-coverage`
refused it (`:effect-unsupported {:effects [:vector/rich-styling]}`) before the authorized shadow
derivation could matter. Probe on the R4 tree confirmed it: the same request without
`:vector/rich-styling` answered the expected `:approximate`; the derived node (`dissoc node :shadow`)
requests `#{}` descriptors, `#{}` combinations and no mandatory isolation. The nested-group assertions
(:2037, :2039) are downstream of the leaf's status.

I did not touch the two tests. Weakening them would have made an authorized derivation fail closed
forever, which contradicts the design.

## Fix

**`src/cljc/dao/postgraphics/profile.cljc`** — `gui-effect-coverage` (line 1473) gains a 4-arity
`[view sink requested-effects carried]` (3-arity delegates with `nil`). After classification of the
missing items it performs the fresh check: derived effects and every item all of whose carriers are
derived leave the request; each remaining missing item is re-evaluated against what is left. This is
what lets an effect a derivation removes stop contributing its combination to isolation. `:ui/isolation`
is structurally never a derivation; it leaves the request only by carrier release or by re-evaluation,
and is still refused while any cause of it is uncovered.

**`src/cljc/yang/postgraphics/wgpu/ui.cljc`**
- `node-layer1-requirements` (2114): descriptors + isolation combinations, the single source being
  `world/node-descriptors` / `world/node-combinations`.
- `shape-coverage-request` (2129), `group-coverage-request` (2142), `text-coverage-request` (2153): one
  request builder per node kind, used by the three `lower-ui-node*` branches.
- `effect-attributes` (2163): the node attribute each derivable effect is carried by.
- `carried-requirements` (2177): `{request-item #{effect}}` for items that only derivable attributes
  cause, found by difference against `world/node-descriptors` / `world/node-combinations` themselves
  (the request of the node minus the attribute) — no second table. An item with any cause of its own
  (`:opacity-group`, a gradient's `:vector/rich-styling`) gets no entry and stays mandatory.
- `check-effects-coverage` (1399) threads `carried`; direct entry points keep the 2-arity.

R4's separate canonical `blend-mode` conj was dropped: `node-isolation-combinations` already supplies
the exact raw combination keyword from `world/node-combinations`, which is what Layer 1 itself requests.

## Verification beyond the suites

- Codex R1 P2 #1 table, end-to-end through `lower-ui-node`: shadow without `:vector/rich-styling` → refused;
  opacity 0.5 with only `:shadow` → refused; multiply with `:multiply` → `:ok`; multiply without → refused.
  All four now match Layer 1.
- Fresh-check corners: shadow-only isolation derived on a bare Layer 1 sink → `:approximate`; shadow +
  gradient without rich-styling → `:refused :effect-unsupported` (the gradient's requirement is not
  released by the shadow); shadow + opacity 0.5 with `:opacity-group` → `:approximate`, without it →
  `:refused :mandatory-isolation-cannot-be-disabled`; derivation declared but not sink-authorized →
  `:refused`. All pinned in the new regression blocks.
- Mutation check: with `carried-requirements` forced to answer `{}`, exactly the original 5 assertions
  plus 7 of the new ones fail (12); file restored byte-exact (`cmp`).
- Neighbors that load `profile.cljc` / `world.cljc`: `profile-test` + `world-test` + `wgpu-test` →
  Ran 104 tests containing 1941 assertions, 0 failures, 0 errors.

## Codex R1 P2 disposition

| P2 | Status |
|---|---|
| #1 exact Layer 1 descriptor/combination matching | Closed. R4's matching kept; completed so it coexists with the authorized-derivation contract. |
| #2 root identity in `resolve-node-ref` | Closed (R4). Re-verified: `[:root/b :x]` against a `:root/a` World → `:refused :child-root-mismatch`. |
| #3 paint kind before effect coverage | Closed (R4). Re-verified: `:conic` + dashed stroke under a sink lacking rich styling → `:unsupported-paint`. |

## Honest notes

- A regression I introduced mid-flight was caught by the existing test at
  `gui_semantics_test.cljc:192-196`: classifying before the isolation guard let `:ui/isolation` be
  treated as a derivation when a profile declares one. Fixed structurally (not a special-case order)
  and that pre-existing test still pins it.
- The fresh check runs in the 3-arity too (without `carried`, nothing is released, so a bare
  `:ui/isolation` is still refused). The gui-semantics fixtures are unchanged with it; the node
  lowering always supplies `carried`.
- `cljstyle fix` was applied to the two source files (indentation of the two-arity body; one line in
  `carried-requirements`). Verified whitespace-only with `diff -w` before/after.
- JVM only. CLJS, CLJD and Jolt were not run (the brief named the JVM command only); the edits add no
  reader conditionals and no new requires.
- Observed, not changed (outside scope): `world/node-combinations` emits the *raw* `:blend` keyword,
  so `:blend :normal` is a `:normal` combination request at Layer 1. Layer 2 does not request it (not
  an isolation combination). Flagging for the Architect.
