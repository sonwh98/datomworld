Completed-GMT: 2026-12-18 12:12:50 GMT
Completed-Local: 2026-12-18 19:12:50 +07 (Indochina Time)
Coding-Agent: qwen (qwen4-max)
Session-ID: current ZCode session (confirmation round of my own D1 review 1797593393000; same role/model)
# Confirmation — Wave D1 P2 fix round (branch tip c2878486)

Role: Senior Code Reviewer (adversarial; custody/security lens). READ-ONLY except this file.
Object: worktree `/Users/sto/workspace/datomworld-p2-wave-d1` @ `c2878486d01f46aaa6514a4cb30ffe408a712eeb`
(parent `b6647de6`, my original review tip). Fix report
`1797594755000-engineer-p2-wave-d1-fixes.gpt-6.2-sol.findings.md` was **not** trusted; every
claim below was re-derived by re-running my original probes against the new tip and reading the
full delta. Contract: `docs/design/dao.nao.wgpu.md` §5.1 / §4.

**VERDICT: CONFIRMED-READY.** All seven of my P2s (P2-1…P2-7) and the assigned P3-1 are closed
by code that matches my failure scenarios, each pinned by a regression test whose body is faithful
(not weakened). The +363/−102 five-file diff introduces no custody regression I could reproduce.
The remaining non-blocking P3s (P3-2…P3-5) were outside this fix brief; P3-2 was nonetheless
addressed as a bonus. Merge to master may proceed; the suite-scale four-runtime differential and
the pinned Jolt eight-suite lane remain chain6's merge gate (Architect ruling 2) — I did not run
them and this confirmation does not discharge them.

## Method

- Read the full `b6647de6..c2878486` diff (5 files: `boundary.cljc` +223/−… , `command.cljc`,
  `mock.cljc`, `boundary_test.cljc`, `composer_test.cljc`; `git diff --stat` confirms +363/−102)
  and the changed regions in context (`reference`, `image-range`, `resource-plan`, `program-plan`,
  `bind-resource`, `render-step`, `pass-plan`, `append!`/`admit-command`/`refusal`/`remember-refusals`,
  `settle-prefix`, `failed-writes`, `discard-readback`/`discard-retired-readback`, `reap`, `event`).
- Re-ran my original inline JVM probes (`clojure -M -e`, no files written) against the new tip for
  each finding; exact outputs below.
- Targeted namespace runs (allowed): `dao.nao.wgpu.boundary-test` → **48 tests, 448 assertions,
  0 failures, 0 errors**; `command-test` + `word-test` + `yang.postgraphics.wgpu.composer-test` →
  **19 tests, 106 assertions, 0 failures, 0 errors**; `yang.postgraphics.dependency-test` →
  **2 tests, 37 assertions, 0 failures, 0 errors**.
- Attestation greps re-run: `:dao.stream.wgpu/`, `deprecated-until`, `nwgp` (case-insensitive) over
  `src test tools` → all empty. No live residue.

## Per-finding confirmation (probe evidence at c2878486)

### P2-1 — failed program/surface creates leak realized charges → CLOSED
`failed-writes` now quarantines every unpublished realized row (`boundary.cljc:858-877`):
`unpublished` set excludes only the provider backing and the command's own readback staging, then
`update :retirement into` + `reduce ledger/quarantine`. `program-plan`/`bind-resource` add a `:busy`
guard against a quarantined module/backing so a retry cannot reuse an orphan mid-cleanup.
- Failed program #1: `:programs {}`, module phase `:quarantined-destroy`, in `:retirement`;
  device prospective `[327680 0]` held (correct — charge stays until confirmed cleanup, §4).
- Failed program #2 (distinct digest, no destroy): device `[655360 0]`, **both** modules in
  `:retirement` — reclaimable, not the original non-reclaimable orphan.
- `completed` auto-emits `:destroy`; after `:destroyed` proofs device prospective → `[0 0]`,
  `:programs {}`, `:retirement #{}`.
- Failed surface configure: `[:surface :a 1]` quarantined, device `[131072 0]` → second `[262144 0]`
  → after destroy both `[0 0]`, `:surfaces {}`.
- Same-digest program retry while quarantined → `:dao.stream/full` (busy); retry **after** destroy
  → `:dispatch`. The original interning-orphan reuse is gone.
Regression `failed-program-and-surface-creates-release-only-after-destroy` asserts charge held
(`pos?` device prospective) + `:quarantined-destroy` before retirement + `:destroy` effect +
`[0 0]`/empty after destroy — faithful to my scenario, not weakened to mere eventual cleanup.

### P2-2 — intra-step read/write hazards accepted → CLOSED
`reference` (`boundary.cljc:116-146`) now keeps a per-step `:step-access` scope (reads set + single
write ref per backing) and refuses `:validation` pre-effect on read-vs-write or write-vs-write
aliasing; textures use `subresources-overlap?` so disjoint mips/layers remain legal.
- Compute op binding same buffer `[0 0] :read-only-storage` + `[0 1] :storage` → `:validation`,
  0 effects (was accepted+dispatched).
- Render op sampling `:image` and writing it via `:storage-texture` → `:validation`, 0 effects.
- Regression: two **reads** of the same buffer in one op → `:dispatch` (no over-refusal);
  sampled mip0 + storage-texture mip1 on one texture → `:dispatch` (disjoint subresources preserved).
Regression `one-step-refuses-read-plus-write-aliases` covers both alias shapes with correlated
validation refusals before dispatch; `planar-bindings-and-authored-mip-order` pins the disjoint case.

### P2-3 — duplicate write claims collapsed → CLOSED
Same `:step-access` write slot refuses a second write claim to one backing within a step.
- One compute step, two ops both `:source` expected `[1 0]`/next `[2 0]` → `:validation`, 0 effects
  (was accepted+collapsed to one revision).
- Legal consecutive across **two** steps (`[1 0]→[2 0]` then `[2 0]→[3 0]`) → `:dispatch`,
  `:writes {[1 1] [3 0]}` (two distinct revisions preserved).
Regression `two-ops-cannot-collapse-the-same-write-revision` matches exactly (refuse duplicate,
accept ordered consecutive across steps).

### P2-4 — texture `:dimension` discarded/unenforced → CLOSED
`resource-plan` retains `:dimension` in desc (inferring `:2d`/`:2d-array` from layers when omitted),
enforces creation consistency (`:2d`⇒layers=1, `:cube`⇒w=h∧layers=6, `:cube-array`⇒w=h∧layers%6=0),
and `image-range` constrains view dimension against the creation dimension; restore equality now
includes `:dimension`.
- `:put :texture :dimension :2d :extent [4 4 6]` → `:validation` (was accepted).
- desc `:dimension` survives publication (`:2d`); a `:2d-array` view over a `:2d` resource → `:validation`.
- `:cube [4 4 5]` → `:validation`; `:cube-array [4 2 12]` → `:validation`.
The view-dimension matrix (`:2d`→{nil,:2d}; `:2d-array`→{nil,:2d,:2d-array}; `:cube`→{nil,:2d,
:2d-array,:cube}; `:cube-array`→any) matches WebGPU's texture/view dimension compatibility.
Regression `texture-creation-dimension-bounds-view-dimensions` covers all four negatives +
publication survival + exact restoration.

### P2-5 — depth/stencil `:clear` without a clear value accepted → CLOSED
`command/depth-attachment?` (`command.cljc:282-289`) now mirrors `color?`:
`(or (not= :clear depth-load) (contains? x :depth-clear))` and likewise stencil.
- Render step `:depth-load :clear` with no `:depth-clear` → `command/valid?` **false**,
  `:dao.stream/invalid-value` (was valid + dispatched).
- With `:depth-clear 0.5` → `command/valid?` true, `:dispatch`.
Regression `depth-and-stencil-clear-loads-require-their-quantities` checks each independent clear
field and that the valid command still dispatches.

### P2-6 — retired readback stubs retained forever → CLOSED
`discard-retired-readback` (`boundary.cljc:826-835`) drops staging + pending stub when a retired
readback is cancelled or terminally failed (without pending `readback-failed` delivery) and has no
blockers; wired into `settle-prefix`, `execution-failed`, `readback-cancel`, and the
unmap/delivery-settled paths. Retired stubs also strip `:command`/`:command-bytes` (keeping
`:attempt`), bounding retained memory.
- Retired readback then `readback-cancel` → `:pending` **nil**, readback prospective `[0 0]`,
  `readback-failed` fact emitted (was stub retained, `:pending ([2 0])`).
- `execution-failed` + `completed` → `:pending` nil, readback prospective `[0 0]`.
- Late `readback-ready` on a failed retired stub → inert (`identical?` state), stub gone.
- Healthy submitted retired readback retains staging (`[65536 0]`) until `readback-ready` delivery
  (`readback-staging-outlives-retirement` still green) — no premature drop.
Regression `retired-readback-cancel-and-failure-drop-staging` covers cancel-after-completion,
failure before/after completion, inert late success, and retention under pre-retirement cancel /
unmap / delivery blockers.

### P2-7 — `mock/open-stream` `close!` used open-time epoch → CLOSED
`mock.cljc` splits `stream-handle` (attaches to a host-owned cell); `close!` reads
`(get-in m [:boundary :epoch])` at close time. `open-stream` is now a thin wrapper preserving the
`{:device :mock}` default via `mock/open`.
- After `lost` + `ready` epoch 2, close through the original handle → close fact epoch **2**
  (was inert epoch 1); subsequent append → `:dao.stream/closed`; second close → 0 facts (idempotent).
Regression `recovering-mock-handle-closes-current-epoch` reproduces recovery-then-close through the
original handle and fences later appends.

### P3-1 — refused requests record no dedup disposition → CLOSED (dispositioned by implementation)
`append!` now records device-refusal receipts: `remember` stores `{:digest …}`, `remember-refusals`
attaches the refusal fact; replay returns `:duplicate? true` with the identical refusal facts and no
effects; a conflicting digest at the same request refuses `:validation`. Stale-epoch / stale-request
/ `:invalid-value` / `:full` leave receipt history unchanged (verified: a corrected-epoch command at
the same request still dispatches; `:invalid-value` does not remember). Host terminal refusals are
recorded via `remember-refusals` in the `event` pipeline.
- Stale readback at `[2 0]` refused `:stale`; replay → `:duplicate? true`, facts match, state
  `identical?`; corrected buffer at `[2 0]` → `:validation` conflict, state `identical?`; fresh
  request `[3 0]` → `:dispatch`.
Regression `refused-request-replays-and-cannot-be-reused` covers refusal/replay/same-ID conflict/
fresh-ID dispatch/host pre-dispatch refusal replay.

**Ruling on the doc ambiguity:** the implementer's reading is accepted. A well-formed current-epoch
append returning `:dao.stream/ok` with a device refusal consumes its ingress identity and stores its
digest + disposition; "zero effect" (§5.1 inv 2) governs GPU work, allocations and committed custody,
all of which my probes confirm stay byte-identical on refusal (`:ledger`/`:resources`/`:backings`
unchanged). Recording the receipt is ingress bookkeeping, not custody, so it does not violate inv 2,
and "Conflicting duplicates refuse" (§2) is satisfied. This is the safe coherent reading and matches
legacy request-id reuse. **Non-blocking follow-up:** gloss the §2 sentence to state refusal-ok receipt
semantics explicitly (the fix report defers the ratified text to a separate doc row). No custody risk;
P3-1 is closed for merge purposes.

## Regression scan of the +363/−102 delta — no reproducible regression

- **Step-access over-refusal:** two reads of one buffer accepted; disjoint texture mips accepted;
  legal consecutive writes across steps accepted; copy steps exempt (`:step-access` only for
  non-copy) and retain their own `copy-step` hazard checks. Render attachments register as writes,
  so target-vs-storage aliasing is doubly covered (existing `render-step` overlap check + scope).
- **Buffer whole-buffer usage scope:** refusing any read+write / write+write alias on a buffer
  regardless of offset range is correct WebGPU usage-scope parity (buffer scopes are per-buffer).
- **Multisample (DeepSeek P2-1, in-diff):** `upload` adds `(= 1 (:samples desc))`; multisampled
  patch probe → `:validation`. `resource-plan` put-with-data already required `(= 1 samples)` at
  base (unchanged by this diff). Regression `multisampled-target-refuses-patch-and-inline-upload`
  pins both paths with ledger intact and no executable work.
- **Retired presentation stub:** `:command` stripped but `:attempt` retained; `presented` after
  retirement still correlates and delivers the fact, then dissocs the stub (probe confirmed).
- **`failed-writes` published-create guard:** `unpublished` is nil when status `:submitted`, so the
  new quarantine is disjoint from the pre-existing `put` branch; a published create followed by
  `execution-failed` follows the unchanged legacy put-retirement path (not a new behavior).
- **Receipt-history vs custody:** test equality switched from `identical?`/full-boundary to a
  `custody` helper that dissocs only `:last-request`/`:requests`/`:request-order`. This excludes
  exactly the receipt keys the P3-1 fix intentionally mutates; all resource custody (backings,
  ledger, resources, pending, surfaces, programs) is still compared exactly. Not a weakening.
  Existing tests that bumped request numbers after refusals (import-reuse, atlas-successors,
  drain-failure) do so consistently with refusals now consuming ingress identity.
- **`append!` outer catch:** normalize/canonical-bytes failures map to `:invalid-value`; the inner
  `admit-command` catch still classifies `:invalid`/`:busy`/device-refusal. Stale-epoch and
  stale-request moved to direct refusals that do not remember (verified above).
- **`mock/open-stream` signature:** `[epoch options]` passes through to `mock/open`, which defaults
  `:device :mock`; no src caller outside `mock.cljc` relies on the old destructuring.
- **P3-2 bonus:** `lease-is-not-provider` now mutates a fresh request `[2 0]` + fresh id `:ext/other`
  on the warm state, reaching provider validation rather than the dedup-conflict path; composer-test
  green.

## Bottom line

The fix round closes every assigned finding with code and regressions that match my original failure
scenarios; the boundary reducer's custody is now correct against §5.1 invariants 2/3/4/7/11 and the
§4 `execution-failed` settlement rule, and the delta introduces no reproducible regression.
**CONFIRMED-READY** for merge, subject to chain6's standing four-runtime differential and pinned Jolt
eight-suite merge gate (not run here). The only residual is a non-blocking §2 doc gloss for refusal-ok
receipt semantics (P3-1) and the previously noted non-blocking P3-3/P3-4/P3-5, all outside this brief.