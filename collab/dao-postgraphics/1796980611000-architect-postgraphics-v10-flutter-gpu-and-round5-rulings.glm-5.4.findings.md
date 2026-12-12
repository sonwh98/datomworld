Completed-GMT: 2026-12-11 09:24:57 GMT
Completed-Local: 2026-12-11 16:24:57 Asia/Ho_Chi_Minh (+07)

## 1. Round 5: confirmed. All four belong in this gate; none goes to the ledger.

- **A must be in the gate.** It is the only true regression. At `4148cad9` the dash validator only checked that the period was at least the minimum, so an infinite period passed. Round 4's `dash-phase` (`path.cljc:659-660`) now throws on it, and Canvas calls it inside paint (`canvas.cljs:230`), after the blit (`:453`). Rejecting a non-finite period at validation is the right layer.
- **D must be in the gate.** Round 3 wrote the preflight and left out `:view`.
- **B and C could have been ledgered.** Both are older Canvas2D elision gaps, not regressions. Taking them is still right: each is a few lines in a painter this gate has already changed, they have the shape of parity the round-3 reviewer required, and Chrome pixels can pin them.
- **Not overruled.** Dispatching without me was within your remit, since everything is uncommitted and reversible.
- **What I read.** I read the finder's findings, the round-3 and round-4 records, and round 5's edits as they stand mid-flight (`validation.cljc:104-109`, `canvas.cljs:167`, `:267-268`, `gpu.cljs:162-163`). I did not review the round-3 and round-4 diffs line by line.
- **Stop rule for the closure re-check.** A new finding blocks only if it is a regression from rounds 1 to 5, or a P0 or P1 inside v10's scope. Anything older goes to the ledger.
- **Sign-off.** Mine covers `4148cad9`. The combined rounds 3 to 5 diff over it comes back to me once, before the commit.

## 2. Flutter GPU: I recommend option C. Use the flag now for the gate, and make enablement its own slice.

**2.1 Why C.**
- Enabling Flutter GPU on the other platforms inside this merge would change the default backend of every desktop app built from the repository. That is the owner's decision, and it needs runs on iOS, Linux and Windows that this gate does not have.
- Option A unblocks the merge with evidence that is honest as long as it is recorded. Option D is not needed if A works.

**2.2 Does a run with the harness flag satisfy my condition? Yes, for the shader fix.**
- The flag sets the same engine state as the Info.plist and manifest keys. The Dart GPU path, the bundle and the painter are the repository's own.
- I need four things from the run:
  - no "must be enabled" line in the log, and `SMOKE: backend gpu`;
  - a capture of the lit scene compared with the software backend at the same tick;
  - the run on the `4148cad9` build, which stays valid for the final head only if the shader sources, the bundle, `src/cljd/dao/postgraphics/flutter/` and the runners are not touched again;
  - the ledger row below, saying that macOS reaches the GPU backend only with the flag.
- What it does not establish: that a normally launched macOS app renders. That is not a claim of this merge.
- If the switch cannot be made to work, I will not waive the run myself. The choice is then between waiting for the enablement slice and an owner waiver.

**2.3 Separate track, not a Phase 5 platform gap.**
- App manifests and runners are outside v10's scope line (`dao.postgraphics.v10.md:4`).
- It predates the branch: I confirmed the manifests and `gpu.cljd` are identical on `master`, and the Android key is the only switch there.
- One part is a host-boundary defect that belongs to the same track. `gpu-available?` (`gpu.cljd:180-185`) is true when the engine has not enabled Flutter GPU. `resolve-backend-mode` (`flutter.cljd:452`) then picks `:gpu`, and the painter's catch (`:436`) turns the failure into one line per frame. That breaks v10 §1's rule of explicit refusals.
- Add one sentence to v10 §6 saying the repository enables Flutter GPU only for Android.

**What I checked, and could not.**
- The log has 200 lines, 198 of them `Paint failed`.
- The engine check is at Flutter 3.47.8-stable `bin/cache/pkg/flutter_gpu/context.cc:48-63`. The tool has a first-class flag (`flutter_command.dart:1285-1295`) that it forwards to desktop apps (`desktop_device.dart:305-307`).
- I did not run anything. iOS, Linux and Windows are inferred from identical manifests and probe. That this predates the branch is the same kind of inference. I have not seen the packaged app honour the switch.

## 3. Ledger rows

| # | Gap | Owner seat | Closing slice | Severity |
|---|---|---|---|---|
| 1 | Flutter GPU is enabled only for Android. On macOS the default widget selects `:gpu` and paints nothing; iOS, Linux and Windows are inferred. | `dao.postgraphics`, with owner approval for the default change | New slice, "Flutter GPU enablement and fallback" | P1 |
| 2 | `gpu-available?` is true when the engine has not enabled Flutter GPU, so `:auto` cannot fall back and the painter logs one failure per frame. | `dao.postgraphics` | Same slice | P2 |
| 3 | No lane executes the Flutter GPU backend on any platform. | `dao.postgraphics` | Same slice | P2 |

- **Row 1 does not gate the v10 merge.** Under the ledger's rule a P1 blocks inside its slice, and that slice is the new one. Your P1 stands.
- **Keep row 2 separate.** It outlives the enablement wherever the engine refuses, and its fix is code, not manifests.
- **Row 3 replaces my earlier row** that the Flutter GPU lit path has never executed. Its evidence should name the harness run and its date.
- **`datomworld.demo.main` needs no row.** `bb gen:antlr` is a documented prerequisite (`docs/agents/build-n-test.md:269`, `:717`). I could not find it in the namespace docstring you cite; I searched `main.cljd` for the literal only.
- **Still owed from my sign-off:** the rows for float-target colour, the depth-remap removal, atlas cache aliasing and the WebXR stencil layer.

Notes are in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cosmic-teapot.md`.
