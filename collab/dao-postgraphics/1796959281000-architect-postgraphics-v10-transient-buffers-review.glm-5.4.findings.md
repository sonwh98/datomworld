<!-- Promoted from the glm-5.4 stdout log by the orchestrator. Role: Architect (fresh session e8fc3982). Subject: transient-buffers implementation reviewed against its design. -->
**Verdict: APPROVED WITH CONDITIONS.** No blocker and no major defect. The implementation meets the design on all 13 code criteria; Dart is the only part not verified. This was a read-only round: I ran nothing and changed nothing in the worktree.

The full review (117 lines) is in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-polymorphic-sundae.md`. `R` is `wgpu_renderer.cljc`, `T` is `wgpu_renderer_test.cljc`, `M` is `mock_wgpu.cljc`, `v10` is `docs/design/dao.postgraphics.v10.md`.

## 1. Acceptance criteria

| # | Criterion | Verdict | Evidence |
|---|---|---|---|
| 1 | Bounded count | MET | `T:3861`; reap `R:248`, run in-encode `R:1974` and at retirement `R:2426`, `R:2448` |
| 2 | No destroy while in flight | MET | `T:3874`; delayed acks stay in `:transient-pending` (`R:2006`, `R:2514`); pin set `R:250-255` |
| 3 | Write once | MET | `T:3894`; write only on a digest miss, `R:228-245` |
| 4 | Digest hit repins | MET | `T:3910`; `R:229`, `R:3116-3118` |
| 5 | Unfenced drain | MET | `T:3924`; trigger `R:2523-2528` queues the reap before the poll; `R:2448` reaps on `:wgpu/ok` |
| 6 | Neither fence nor drain | MET | `T:3938`; refusal `R:231-237`; `terminal.cljc:276` passes `:budget` |
| 7 | Instance storage | MET | `T:3956`; `R:1698`, bound through `:buffer-id` at `R:1754` |
| 8 | Destroy error | MET | `T:3970`; `R:282-283`; destroy kept out of `:request-ids` (`R:3115`, `R:3128`) |
| 9 | Upload error | MET | `T:3988`; `R:284-285` |
| 10 | Device lost | MET | `T:4002`; ledger cleared with no effects `R:2332-2340`; stale epoch `R:2398` |
| 11 | Mesh key | MET | `T:4025`; `R:1324` |
| 12 | XR | MET | soak `T:1991`; pose test `T:4042`; shared arena `R:1966`; `xr-uniform-buffer` has no remaining reference |
| 13 | Mock parity | MET | `T:4078`; `M:82-89`, `M:329-331`, `M:380-387`, `M:514-517` |
| 14 | Lanes | MET; Dart NOT VERIFIABLE | JVM, CLJS and Jolt green per your table; `T:3238-3240` updated; Dart not run |

## 2. Spec amendments

| # | Amendment | Present and accurate |
|---|---|---|
| 1 | §3.2 item 4, transient upload buffers | Yes, `v10:164-168` |
| 2 | §3.2.1 keys and static-only retention sentence | Yes, `v10:145-146` |
| 3 | `pinned` includes every bound transient | Yes, `v10:156` (it is item 3; "§3.2.2.3" in my design was a misnumbering) |
| 4 | Reap per retirement, drain trigger, refusal | Yes, `v10:89-91` and `v10:96` |
| 5 | `:budget :transient-buffers` | Yes, `v10:91`, `v10:161` |
| 6 | Mesh key and open geometry follow-up | Key yes (`v10:139`); the follow-up sentence is too narrow (finding 1) |
| 7 | §7 verification row | Yes, `v10:270` |
| 8 | `wgpu.md` §5.3 superseded, §3.1 pointer | Yes, `dao.postgraphics.wgpu.md:127`, `:130`, `:382` |

## 3. Findings

**What I checked and found sound:**
- **Pin set:** a frame is pinned from encode through its acknowledgement, then as fenced or unfenced in-flight. Nothing unpins it except retirement, a definite pre-submit rejection or discard.
- **Reap and drain order:** fenced hosts reap at each watermark; unfenced hosts queue the reap, then the poll, and reap again on `:wgpu/ok`; hosts with neither refuse at mint and let digest hits through.
- **Failure paths:** all four behave as designed.
- **Write twice or destroy in flight:** no path found. A digest whose buffer left `:live` re-mints under a new id. The mock now rejects both in every suite.
- **Static mint sites:** `ensure-geometry-buffers` (`R:1447`, `R:1453`) is the only remaining `buffer` caller. No arena, lighting or instance buffer goes through `:static-buffers` any more.
- **XR eye matrices:** multiview eye matrices travel in the submit effect (`R:1992-2000`), not the arena, so they need no pin.
- **`:bytes`:** numeric in `:transient-buffers`, as §3.2.4 says and as the texture ledger does (`R:2967`); a payload in `:static-buffers`. The contradiction was in my design, not the code.

**MINOR**
1. **Static vertex buffers are still minted per frame where the geometry key carries a transform.**
   - Default-mode 2D shapes without `:transform-mode :local` (`R:1334-1336`, vertices baked at `path.cljc:1022`).
   - Screen-anchor text (`R:1285-1300`, baselines baked at `lowering.cljc:1930`).
   - `:screen-aa` images (`R:1328`) and non-translation clip paths (`R:1478`).
   - A moving default-mode rect or label mints a vertex buffer every frame and nothing destroys it. This is the deferral in invariant 8, so the code is conformant. But `v10:139` and `dao.postgraphics.wgpu.md:127` name only the last two. Correction: widen both sentences and open the follow-up with that scope.
2. **A pending entry outlives its dropped submission.** `detach-surface` (`R:549-561`) drops the pending submission but leaves that frame's `:transient-pending` entry.
   - If the acknowledgement never arrives (ack deadline on a secondary surface, `R:2765`), the entry pins the frame's buffers until device loss.
   - On a neither-capability host it holds a cap slot for good.
   - Texture pins have no such gap: `pinned-resource-ids` (`R:2886-2891`) counts attached surfaces only.
   - Correction: in `detach-surface`, drop the entries of that surface, with a test.
3. **Two host-model consequences are not in the spec** (`v10:167`).
   - (a) With neither capability, `:in-flight-unfenced` clears only at device loss. Once the cap is reached, new content is refused until loss or reset. No adapter in `src/` is in this class today: the Flutter and web adapters call only `frame-supported?`.
   - (b) On unfenced hosts every frame binds a transient, so a blocking drain runs every 17 frames, even for a static scene. This reaches layout-1 Jolt contexts and libraries without extension bit 1; layout-2 Jolt requests the bit by default (`wgpu.jolt:87-89`).
   - Correction: state both as restrictions and recommend extension bit 1.
4. **`handle-event` now queues effects on routine events.** It appends reap destroys, and on unfenced hosts a drain poll, to `:outbound-pending`, and sets `:awaiting-drain`. A driver that folds it without flushing drops them.
   - `demo/postgraphics_mac.jolt:80-83` is such a driver: after 17 frames it holds one unsent poll and a stuck `:awaiting-drain`, which would later block an eviction or atlas drain (`R:3020-3023`).
   - By reading, the demo still presents, because nothing is ever unpinned there, but it neither reaps nor drains. It was not in the lane list.
   - Correction: state the contract in the `handle-event` docstring, and either flush in the demo or record that this gate does not retire.

**NIT**
- `:transient-buffers` is keyed by digest vectors while live and by resource id once `:destroying` or `:destroy-failed` (`R:262-263`). An id-keyed map for tombstones would give "still counted" an observable set.
- `transient-buffer [s usage role data]` (`R:225`) puts role second; `buffer` (`R:198`) and the key put it first.
- Locals named `transient-ids` (`R:1973`, `R:3114`) shadow the function at `R:212`.
- The defaults 16 and 4 are repeated at `R:234`, `R:256` and `R:2527`.
- Test 8 proves no rollback but not presentation; assert `presented-frame-id` 5 at `retry`.
- §3.2.4 omits that the reap also runs at each submit acknowledgement (`R:2523`) and that pending submissions count toward the cap on neither-capability hosts (`R:233`). "Past the cap" is loose: refusal starts at the cap.
- XR detach no longer destroys the arena; the soak change at `T:2064` (1 to 3 host buffers) records that they wait for the next encode. This is within the design; one clause would make it deliberate.

## 4. Verdict and commit scope

**Commit scope I would sign: all six files, and nothing else.** Leave `.jolt/cpcache/k1392141558.edn` and `.jolt/cpcache/k1885010713.edn` untracked.

Conditions:
- **Before commit:** fold in the doc corrections from findings 1 and 3 (about five lines in `v10:139`, `v10:167` and `dao.postgraphics.wgpu.md:127`).
- **Before merge:** the Dart lane green after the push, and one run of the macOS window gate (`bb demo:postgraphics-mac`), which folds `handle-event` directly.
- **Follow-up fix round, not blocking:** finding 2 with a test, the `handle-event` contract from finding 4, and the NITs the author picks. Schedule the transform-baked geometry follow-up under the scope in finding 1.

`ExitPlanMode` is not available in this session, so plan mode is still active. I also did not save the usual round-status memory note, because plan mode blocks writes outside the notes file.
