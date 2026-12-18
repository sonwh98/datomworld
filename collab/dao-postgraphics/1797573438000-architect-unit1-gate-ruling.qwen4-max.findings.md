Completed-GMT: 2026-12-18 08:17:10 GMT
Completed-Local: 2026-12-18 15:17:10 +07 (Indochina Time)
Coding-Agent: qwen (qwen4-max)
Session-ID: current ZCode session (continuation of the Layer-3 ruling thread: 1797535037000 → 1797536356000 → 1797537305000 → 1797564978000; brief 1797573438000)
# Architect ruling — precise Unit-1 deletion gate (pixel-parity circularity resolved)

Role: Lead System Architect. READ-ONLY except this findings file. No doc, code, test, tracker
or registry was edited. Naming/Shape-B not re-litigated (closed, owner-ratified).

**VERDICT: GATE-DEFINITION FIX, not a capability failure.** Codex's three honest partials are
correct: full three-workload final-pixel parity is **structurally unproducible in Unit 1** and
is a **Unit-2 obligation** per owner errata Fix-1. The ratified §8.2 sentence "CPU-oracle pixel
parity" is undefined and was over-specified by the completion brief into "workload-level …
final pixels"; that is the residual of the Fix-1 circularity. This ruling (1) defines the
Unit-1 CPU-oracle pixel obligation precisely as the executor-free proofs, (2) partitions every
Deferred §5.1 row — **all remaining §5.1 invariant proofs are in-worktree Unit-1 obligations;
none legitimately waits on chain6 or Unit 2** — (3) states the exact deletion condition, and
(4) gives the corrected D1 completion scope. **No owner decision is required**: the errata does
not genuinely require a Unit-1 draw executor (verified below); building one would re-introduce
the exact circularity Fix-1 removed.

## Object and method (opened, not delegated)

Cites: `NW:` = `docs/design/dao.nao.wgpu.md` @ master `4b8bb4ea`; `V:` =
`docs/design/dao.postgraphics.v11.md` @ master; `Err:` =
`1797564968315-orchestrator-shape-b-ratification-errata.prompt.md`; `Packet:` =
`1797537305000-architect-shape-b-revision.qwen4-max.findings.md`; `Fid:` =
`1797564978000-reviewer-fold-fidelity.qwen4-max.findings.md`; `D1:` =
`1797567945000-engineer-p2-wave-d1-completion.gpt-6.2-sol.findings.md`; `B1:` =
`1797564472000-engineer-p2-wave-d1-cutover.prompt.md`; `B2:` =
`1797567945000-engineer-p2-wave-d1-completion.prompt.md`; `D2:` =
`1797567747000-engineer-p2-wave-d2-exit-minimal.prompt.md`; `T:` =
`1797364200000-orchestrator-p2-gate-tracker.md`; `WT:` = worktree
`/Users/sto/workspace/datomworld-p2-wave-d1` @ `2eea763c` + uncommitted rounds 1–3; `FX:` =
worktree `/Users/sto/workspace/datomworld-pg-v11-p3-fixtures` (untracked fixture data).

Verified blocker claims (each opened at source):

1. **Mock has no draw executor — CONFIRMED.** `WT:src/cljc/dao/nao/wgpu/mock.cljc:124-127`:
   readback data is `(or readback-data (base64/encode (bytes/alloc …)))` — caller-injected or
   zero-filled. This is exactly the ratified mock shape: "Pure command-map interpreter with
   deterministic accounting and injected … schedules" (`NW:657-658`). The contract never gave
   the mock a rasterizer; its `execute`/`replay` produce dispositions, facts and accounting,
   not pixels.
2. **glTF fixture has no rendered SDR frame — CONFIRMED.** `FX:test/fixtures/postgraphics/v11/p3/gltf/golden/`
   contains exactly `joints.bin`, `pose.edn`, `skin.bin` (+ asset/negative/semantic dirs). No
   rendered-frame golden exists anywhere in the fixture set. The plane-oracle tool states its
   own limit verbatim: "This probe exercises plane transfer and conversion. A workload renderer
   must separately establish scene composition and final pixel parity"
   (`WT:tools/wgpu_p3_plane_oracle.clj:3-6`).
3. **The ratified gate already carries the Fix-1 split; only "CPU-oracle pixel parity" is
   undefined.** `NW:833-838` (folded via `164ab227` per `Fid:` F4) already says the browser-leg
   ≤2/255 Chrome spot-check "is a Unit-2 gate … not a Unit-1 deletion precondition" and
   cross-host stays open to P3. The defect is the bare phrase "CPU-oracle pixel parity"
   (`NW:835`), which `B2:17` then over-specified as "workload-level CPU-oracle pixel parity for
   the retargeted command sequences (use the accepted P3 fixtures; ≤2/255 SDR)". With no
   executor and no frame goldens, that reading is unsatisfiable — the circularity residue.
4. **The CPU oracle is a Layer-1 interpreter, not a command-stream executor.** `V:268`:
   "Canvas2D, Flutter Canvas and the CPU pixel oracle consume Layer 1 independently through
   their own interpreters … None decodes GPU commands." `V:468` keeps `raster.cljc` reference
   functions behind `software.cljc`. So even the CPU oracle cannot consume the retargeted
   command stream to produce comparison pixels; a command-stream draw executor (CPU or GPU)
   does not exist in Unit 1 and is not scheduled there.
5. **Deferred-row mechanisms exist in-worktree.** Eviction/opt-in restoration is implemented
   (`WT:src/cljc/dao/nao/wgpu/boundary.cljc:115` `:needs-upload`, `:175-224` exact
   generation/revision/digest restore checks); `boundary/append!` is a pure `[state outcome]`
   reducer (`boundary.cljc:631-633`); the composer explicitly defers arbitration to the caller
   (`WT:src/cljc/yang/postgraphics/wgpu/composer.cljc:48` "The caller owns arbitration and
   append"); `dao.stream` supplies the writer/closable surface predicates
   (`WT:src/cljc/dao/stream.cljc:203-228`). `:dao.stream/transport-error` is in the ratified
   append-outcome table (`NW:483`) and the mock's injected-schedule list (`NW:658`) but has
   **zero occurrences** in the D1 wgpu source/tests today — a small in-worktree addition, not
   a remote-host dependency.

## Ruling 1 — Pixel-parity locus: full-workload final pixels are Unit-2; Unit-1 "CPU-oracle pixel parity" defined

**1a. Full three-workload (A nested-stencil UI / B skinned-glTF PBR / C video+3D+UI)
final-pixel parity is a Unit-2 obligation.** Authority: `Err:` Fix-1 (`Err:23-24`) places the
"3-workload Chrome visual spot-check demo (≤ 2/255 SDR on the browser leg)" in Unit 2 and
forbids leaving "Unit 1 gated on code scheduled in Unit 2"; `NW:835-838` and `NW:912-917`
(§9 item 5: "Unit 2 closes the Chrome leg. Cross-host parity stays open until the P3 … leg")
already encode this. Producing final pixels requires a draw executor — the browser seam
`dao.nao.wgpu.web` (Unit 2) or a native headless executor (P3 territory; the legacy
`headless_readback.rs` probe stays an old-seam regression until P3, `NW:831`). The custody mock
must NOT gain a draw executor in Unit 1: that is new design, re-introduces the Fix-1
circularity, and contradicts the ratified mock shape (`NW:657-658`). **The errata does not
genuinely require a Unit-1 draw executor** — its Unit-1 gate list (`Err:23`) contains only
mock custody parity, migrated suites, the Jolt lane, and "CPU-oracle pixel parity", and its
Unit-2 list owns the three-workload visual proof. No owner-decision flag is raised.

**1b. "CPU-oracle pixel parity" for Unit 1 means exactly two executor-free proofs:**

- **(P) Plane/color-conversion pixel parity.** The retargeted composer's admitted
  NV12/P010 plane commands, decoded by the independent P3 CPU decoder against the encoded SDR
  goldens: ≤2/255 per channel (the `NW:914` budget), measured on the plane bytes and pitches
  the composer actually emitted — not a reference image fed back into the mock. This is the
  video-plane leg of workload C, the one workload leg whose output is fully determined by
  CPU-decodable plane data without rasterization. **Status: already GREEN** — 0/255 on
  NV12×4 + P010×3 (`D1:15`), tool `WT:tools/wgpu_p3_plane_oracle.clj`, fixture validator
  2935/0 (`D1:13`).
- **(R) CPU-oracle raster/material reference parity.** The migrated Slice C suites that pin
  the CPU reference functions and the compiler's CPU-evaluable emission: sRGB transfer,
  Blinn-Phong, triangle coverage/top-left rule, depth reject/write, texture sampling
  (`WT:test/yang/postgraphics/wgpu/raster_test.cljc:28-415`), material specialization/refusal
  (`WT:test/yang/postgraphics/wgpu_test.cljc:47-71`), math/packing/text/ui — green on all four
  runtimes. These establish the reference side of the Unit-2 comparison (the CPU oracle
  Unit 2's Chrome leg compares against, `V:268,468`) and the compiler↔CPU-definition parity
  `V:110` requires. **Status: already GREEN** in the focused lanes (`D1:21-28`).

Anything beyond (P)+(R) — scene composition, occlusion/order, skinned-PBR shading, stencil
outlines, final composed SDR frames for A/B/C — is **Unit-2** (Chrome leg vs CPU oracle + peer,
`D2:18`) and cross-host native parity stays open to P3 (`NW:837-838,916-917`). The glTF
pose/joint/skin goldens are admitted-data fixtures for Unit 1's command/revision proofs and
Unit 2's render comparison; their lack of a rendered frame blocks nothing in Unit 1.

**1c. Apply-ready corrected §8.2 gate text.** Replace `NW:833-838` (the paragraph beginning
"Before deleting old code in the Unit-1 in-place cutover" through "… P3 `dao.nao.wgpu.jolt`
leg.") with:

> Before deleting old code in the Unit-1 in-place cutover, require 4-runtime
> `dao.nao.wgpu.mock` custody parity on every migrated §5.1 behavioral invariant (the Unit-1
> checklist below), the migrated B/C test suites, the pinned Jolt eight-suite lane, and
> CPU-oracle pixel parity. For Unit 1, CPU-oracle pixel parity means the executor-free pixel
> proofs: (a) the retargeted composer's admitted NV12/P010 plane commands decoded by the
> independent P3 CPU decoder against the encoded SDR goldens at ≤2/255 per channel, and
> (b) the migrated CPU-oracle raster/material reference suites green on all four runtimes.
> The custody mock is a command-map accounting oracle, not a draw executor; Unit 1 neither
> builds nor requires one. Full three-workload final-pixel parity (A nested-stencil UI,
> B skinned glTF PBR, C video planes + 3D + overlapping UI) is a Unit-2 gate: the browser-leg
> ≤2/255 SDR Chrome spot-check (`dao.nao.wgpu.web` + portable `dao.postgraphics.wgpu`
> terminal + P2 exit demo) against the CPU oracle and peer, not a Unit-1 deletion
> precondition. The cross-host §9 gate stays open until the P3 `dao.nao.wgpu.jolt` leg.

Companion one-line tracker/brief gloss (orchestrator applies to `T:78` and any re-dispatched
D1 brief): *"Unit-1 CPU-oracle pixel parity = plane probe (≤2/255, independent CPU decoder) +
migrated raster/material CPU-oracle suites; full 3-workload final pixels = Unit-2 Chrome leg."*
No other §8.2 sentence changes; `NW:840-849` (record-in-tracker, delete-last, Unit-2/P3
paragraphs) stays as ratified.

## Ruling 2 — §5.1 invariant partition: definitive Unit-1 checklist vs chain6/Unit-2 remainder

**Partition principle.** §5.1 invariants 1–12 are custody semantics — admission, residency,
pins, revisions, leases, acceptance evidence, staging, determinism — all interpretable by the
pure command-map mock with injected fault schedules (`NW:657-658`). **None requires a draw
executor, a browser, or a remote host.** The errata's Unit-1 gate is "all migrated behavioral
invariants in §5.1" (`Err:23`); `NW:833-834` says "every migrated §5.1 behavioral invariant".
Therefore every Deferred row in `D1:74-85` is an **in-worktree Unit-1 obligation (a)**. The
only legitimate remainders are: **chain6** = suite-scale *execution* of these same green tests
on the orchestrator's remote gate chain (`T:70,74`; `B2:19,24` — "Suite-scale runs stay
remote"), which gates the **merge**, not the in-unit deletion; and **Unit 2/P3** = proofs that
are not §5.1 custody invariants at all (final pixels, browser seam behavior, native codec).
Row-by-row:

| §5.1 inv | Deferred remainder (per `D1:`) | Locus | Unit-1 closure requirement (in-worktree) |
|---|---|---|---|
| 1 single writer | host-composed writer-only handle + competing-producer conformance (`D1:74`) | **(a) Unit-1** | Compose the §4 handle (`NW:473` `#{:writer :closable}`) over `boundary/append!` using the existing `dao.stream` surface predicates (`WT:stream.cljc:203-228`); test two competing producers (display + compute) arbitrated at the single ingress with request assignment after arbitration (`NW:146-147`), stale-floor/dedup under interleaving. Thin portable composition + tests; no host GPU. P4 Flow `:single-writer?` checks + lease fencing (`NW:592-593`) are explicitly P4 — NOT Unit-1, NOT Unit-2. |
| 2 all-or-nothing | complete metadata-bound enforcement + full mutation matrix (`D1:75`) | **(a) Unit-1** | Exhaustive bound-mutation negatives (pitch/storage/attachment/extent/usage/revision fields) asserting byte-identical committed state + zero allocations on pure rejection (`NW:594-597`). Mock-only. |
| 3 one ledger | — closed (`D1:76`) | Unit-1 ✓ | Keep green. |
| 4 pin-through-completion | — closed (`D1:77`) | Unit-1 ✓ | Keep green. |
| 5 child-before-parent | — closed (`D1:78`) | Unit-1 ✓ | Keep green. |
| 6 deterministic eviction | mixed derived/named tie-break + exact restoration (`D1:79`) | **(a) Unit-1** | Combined schedule: derived + opted-in named victims under one budget pressure, ascending `[last-used-frame alloc-seq]` tie-break (`NW:609-611`), `:evicted`/`:needs-upload` fact, use-refused-until-exact-restore, restore validated on generation/revision/digest (`NW:583-587`). Mechanism already implemented (`WT:boundary.cljc:115,175-224`); needs the combined test. |
| 7 revision discipline | partial non-atlas destination failure + full storage mutation matrix (`D1:80`) | **(a) Unit-1** | Indeterminate non-atlas write → destination unreadable until resolved/rebuilt (`NW:616-617`), conflicting read attempts refused, successor closes predecessor, full write-side expected/next-revision mutation negatives. Mock-only. |
| 8 external leases | — closed (`D1:81`) | Unit-1 ✓ | Keep green. |
| 9 acceptance evidence | independent transport-error reconciliation (`D1:82`) | **(a) Unit-1** | Add the `:dao.stream/transport-error` injected schedule to the mock (ratified vocabulary `NW:483`, injection list `NW:658`; currently absent in WT) + reconciliation test: freeze dependent work, never infer rejection from silence, resolve-or-isolate/teardown (`NW:153-154,495`). Portable injection — no real transport needed. |
| 10 transients/atlas | staging failure, rollover, atlas predispatch cancellation (`D1:83`) | **(a) Unit-1** | Failed-staging charge retention + cleanup, arena rollover fault schedule, atlas R→R+1 predispatch rejection followed by competing consecutive successors (only consecutive FIFO queued, duplicate transitions rejected, `NW:631-634`). Mock-only. |
| 11 readback staging | independent unmap + delivery-ownership failures (`D1:84`) | **(a) Unit-1** | Inject unmap failure and delivery-ownership failure independently of timeout: staging charged through retirement/unmap/delivery-or-cancel, release only on confirmation, timeout cancels delivery only (`NW:635-636`). Mock-only. |
| 12 determinism | complete trace/fact/accounting workload differential (`D1:85`) | **(a) Unit-1** focused; **chain6** suite-scale | In-worktree: publish the combined render/presentation/eviction **trace byte golden** (the absent `golden-mock-replay` replacement, `D1:36`) and assert identical dispositions/residency/eviction/retirement accounting + normalized facts across the four focused runtimes under one injected schedule (`NW:637-639,901-906`). Chain6 remainder: the same differential at suite scale on the remote chain — merge gate, not deletion gate. |

**Slice B custody checklist Deferred rows** (`D1:36-53`) map onto the same partition — all
**(a) Unit-1**, each closable with mock schedules in-worktree: `golden-mock-replay` → inv-12
trace golden; `resource-lifecycle` post-release stale-version matrix → inv-7; `atlas-close-
before-publish` predispatch rejection + competing successors → inv-10; `transient-arena-
credits` failed staging + rollover → inv-10; `persistent-revision-and-unknown-acceptance`
indeterminate non-atlas destination → inv-7; `drain-only-reclamation` host drain-failure
schedule → inv-2/4 (injected schedule, not a real host drain); `distinct-imports-hold-all-32-
lease-credits` simultaneous last-pending/rejection/fresh-token reuse → inv-8 (one combined
schedule); `ordered-requirements` + `plan-requirements` full mutation matrices → inv-2/7;
`documented-rejections` (`D1:62`) → the same boundary mutation matrix. **No Slice B row is
legitimately gated on chain6 or Unit 2.**

**Definitive Unit-1 invariant checklist (must be GREEN in-worktree before deletion):**

1. All 28 existing `boundary_test` deftests + 5 `command_test` deftests + `word_test`
   (`unsigned-pairs`, 8 assertions) stay green on JVM/Node/Dart/pinned-Jolt (current focused
   counts `D1:21-28` are the floor, not the ceiling).
2. NEW/EXTENDED tests closing every (a) row above: inv-1 handle+competing producers; inv-2
   full metadata-bound mutation matrix; inv-6 mixed tie-break + exact restoration; inv-7
   indeterminate non-atlas destination + storage mutation matrix; inv-9 transport-error
   reconciliation; inv-10 staging-failure/rollover/atlas-predispatch-cancellation; inv-11
   unmap/delivery-ownership failures; inv-12 combined trace byte golden + four-runtime
   focused differential.
3. Migrated B/C suites green (19 custodian behaviors mapped, 7 schema dispositions, 5 Slice C
   files, dependency audits re-pointed) — `NW:827-831`.
4. Pinned Jolt eight-suite lane green with migrated coverage, unchanged CBOR tests.
5. CPU-oracle pixel parity per Ruling 1b: plane probe ≤2/255 (observed 0/255) + raster/material
   reference suites green.
6. Cargo probe compiles (old-seam regression until P3); kondo + both transitive audits pass.

**Chain6/Unit-2 remainder (NOT Unit-1 deletion preconditions):** suite-scale four-runtime
differential + full admission/§9 lanes on the remote chain (merge gate, `T:74`); Unit-2
three-workload Chrome ≤2/255 final pixels + browser-seam behavior + peer demo (`D2:16-23`);
P3 native codec/dispatch/cross-host parity (`NW:837-838,844-849`); P4 Flow single-writer
checks (`NW:592-593`).

## Ruling 3 — Deletion authorization

**Exact condition.** D1 may delete, in the same atomic unit, `WT:src/cljc/dao/nao/wgpu/schema.cljc`,
`WT:src/cljc/dao/nao/wgpu/custodian.cljc`, the batch entry path in
`WT:src/cljc/dao/nao/wgpu/mock.cljc`, and the legacy tests
`WT:test/dao/nao/wgpu/schema_test.cljc` + `custodian_test.cljc` **iff**:

1. Every item of the Ruling-2 Unit-1 checklist is GREEN in-worktree on all four runtimes
   (focused lanes; exact counts reported), with every legacy behavior slated for deletion
   covered by a migrated equivalent test first (`NW:827-831,840-842`; `B2:18`).
2. The Ruling-1b CPU-oracle pixel proofs are green (plane probe ≤2/255 + raster/material
   suites) — **not** full-workload final pixels.
3. Deletion happens LAST in the unit, after the migrated coverage is green, in the same commit
   series that lands command/boundary/mock+migrated suites (`NW:840-842`; `Packet:269-271`).
4. Manifest validators are relocated to Layer-1 and `dependency_test.clj` re-pointed before
   the schema deletion (`NW:807,814-815`; `D1:64,68` already closed — keep).
5. Attestation greps stay clean: no `:dao.stream.wgpu/*`, no `deprecated-until`, u64 pairs
   enforced (`D1:93-94`).

**No-coexistence confirmation.** Moving full-workload pixel parity to Unit 2 does **NOT**
violate the owner's no-coexistence ruling (`Packet:269-271` §9 item 7; `NW:840-842`). The
no-coexistence rule forbids old NWGP wire + new boundary coexisting **on master**: Unit 1
deletes the legacy implementations in-unit, so master receives exactly one active Layer-3
contract. Unit 2 adds the browser proof **on the already-cut-over tree** — it lands new code
(`web` + terminal + demo), never resurrects the deleted wire. The ratified text already
schedules it this way (`NW:844-846`: "Wave D Unit 2 follows with the browser seam, portable
terminal adapter and three-workload Chrome visual spot-check"). Coverage-before-deletion is
satisfied by the Unit-1 checklist because every deleted behavior's migrated equivalent is
green before deletion; the Unit-2 pixel proof covers **new** capability (real GPU rendering),
not any deleted legacy behavior — the legacy custodian/schema never rendered pixels either.

## Ruling 4 — Corrected D1 completion scope (apply-ready brief for codex)

> **Task: Wave D1 completion under the corrected Unit-1 gate (Architect ruling 1797573438000).**
> Resume worktree `/Users/sto/workspace/datomworld-p2-wave-d1` @ `2eea763c` + your uncommitted
> rounds 1–3. Governing gate = ruling 1797573438000 Rulings 1–3 (this supersedes `B2:17`'s
> "workload-level CPU-oracle pixel parity" clause; everything else in `B2` stands).
>
> **In scope (close, then delete, then commit+push):**
> 1. Close every (a) row of the Ruling-2 checklist with in-worktree mock tests: inv-1
>    writer-only handle composition + competing-producer conformance; inv-2 full metadata-bound
>    mutation matrix; inv-6 mixed derived/named eviction tie-break + exact restoration; inv-7
>    indeterminate non-atlas destination + storage mutation matrix; inv-9 transport-error
>    injection + reconciliation; inv-10 staging-failure/rollover/atlas-predispatch-cancellation;
>    inv-11 unmap/delivery-ownership failures; inv-12 combined trace byte golden + four-runtime
>    focused differential. Also close the mapped Slice B Deferred rows (stale-version matrix,
>    drain-failure schedule, 32-credit simultaneous schedule).
> 2. Confirm the Ruling-1b pixel proofs green: re-run the plane oracle (≤2/255; report exact
>    max-delta) + migrated raster/material suites. Do NOT attempt full-workload final pixels.
> 3. Focused verification on JVM/Node/Dart/pinned-Jolt (report exact counts), Cargo probe
>    compiles, kondo + transitive audits.
> 4. Coverage-before-deletion: delete `schema.cljc`, `custodian.cljc`, the batch-mock entry
>    path, `schema_test.cljc`, `custodian_test.cljc` LAST, in-unit, per Ruling 3.
> 5. Commit on `feat/postgraphics-v11-p2-wave-d1` (format.md), push origin branch. No master
>    merge/push. Findings with all three checklists CLOSED (or deferred-with-reason naming a
>    genuine blocker), deletion manifest, attestation greps.
>
> **Explicitly OUT of scope (Unit-2/chain6/P3/P4 — do not build, do not wait):**
> - Full three-workload final-pixel parity / any draw executor in the mock (Unit-2 Chrome leg).
> - `dao.nao.wgpu.web`, portable terminal, Chrome demo, headless pixel leg (Unit 2, `D2:`).
> - Suite-scale remote runs (orchestrator chain6 fires on your pushed tip; merge gate).
> - P3 native codec/dispatch/cross-host; P4 Flow single-writer checks.
>
> Two-round limit and honest-partial rule from `B2:24` still apply; but with the corrected
> gate, no structural blocker remains — every in-scope item is provable with the pure mock.

## Owner-decision flags

**None.** The errata does not genuinely require a Unit-1 draw executor (Ruling 1a verification);
the gate ambiguity is resolvable inside the ratified Fix-1 split, and this ruling resolves it.
No naming, Shape-B, or substantive ratified ruling is altered.

## Orchestrator notes (non-blocking, outside my READ-ONLY remit)

1. **Apply the Ruling-1c §8.2 text** to `NW:833-838` (doc fold commit), sync `T:78` and the
   re-dispatched D1 brief with the Ruling-4 scope, then re-dispatch codex (resume thread
   `01a2874c`). The tracker's 12:50 escalation row (`T:70`) resolves as GATE-DEFINITION FIX.
2. **`D2:19` wording clarification (P2, non-blocking):** "Headless parity leg: mock-replay vs
   CPU oracle on the same three workloads" cannot mean final pixels from the custody mock
   (no executor, Ruling 1a). Read it as: mock-replay custody/command-stream parity + pixel
   parity through a real executor (the Chrome leg, or the legacy headless native probe while
   it survives to P3). Clarify in the D2 brief before dispatch so D2 does not inherit the same
   circularity; this is within the ratified split, not a new owner decision.
3. **chain6 fires on the pushed tip** per `T:74` — the Ruling-2 chain6 remainder (suite-scale
   differential) is a merge gate; do not hold the in-unit deletion for it.

## Bottom line

The deletion gate is closable in-worktree. Full three-workload final-pixel parity belongs to
Unit 2's browser leg (errata Fix-1, already ratified in `NW:835-838`); Unit-1 "CPU-oracle pixel
parity" = the plane/color-conversion probe (≤2/255, observed 0/255) + the migrated
raster/material CPU-oracle suites — both already green. Every Deferred §5.1 row is an
in-worktree Unit-1 mock proof (mechanisms exist; transport-error injection is the only missing
vocabulary hook); chain6 owns only suite-scale execution, Unit 2 owns only new-capability
pixel/browser proofs. Delete legacy last-in-unit once the Ruling-2 checklist is green, commit,
push; no-coexistence is preserved because Unit 2 adds proof on the cut-over tree, never
resurrects the wire. No owner decision needed; no draw executor in Unit 1.