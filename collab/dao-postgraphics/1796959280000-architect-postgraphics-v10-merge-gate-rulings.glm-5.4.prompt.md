# Architect rulings — dao.postgraphics v10 merge gate

You are the Architect for the `dao.postgraphics` v10 track (`docs/agents/roles/architect.md`), resuming your own session. This is a read-only ruling round in plan mode: change nothing. Answer with a verdict per part, each backed by file:line evidence. One adjudication from you ends a reviewer–Architect dispute.

## Where things stand (orchestrator's record)

- Phase 5 head `3932e691`: you gave SIGN-OFF (`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979874-architect-postgraphics-v10-phase5-tail-confirm.glm-5.4.findings.md`). Your seven doc items landed in `3746f1b0` on `fix/postgraphics-v10-merge-review` (worktree `/Users/sto/workspace/wt-postgraphics-v10-mergefix`).
- Engineer reviews of that same head both said CHANGES REQUESTED:
  - Phases 3–4, gpt-6.2-astra, six MAJORs: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979876-reviewer-postgraphics-v10-phase3-4-merge-review.gpt-6.2-astra.findings.md`.
  - Phase 5, claude-sonnet-5-5-high, one MAJOR, two MINORs, one NIT: `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796957979875-reviewer-postgraphics-v10-phase5-merge-review.claude-sonnet-5-5-high.findings.md`.
- Codex gpt-6.2-sol is fixing astra findings 1, 2, 4, 5 and 6 in the mergefix worktree right now.
- The owner's authorization to merge into `master` is conditional on Architect sign-off and engineer review. Nothing merges until these are closed.

All code citations below are at `3932e691`, and every file cited below is identical in this worktree. The worktree does carry an uncommitted transient-buffers change in `wgpu_renderer.cljc`, `mock_wgpu.cljc`, `terminal.cljc`, `wgpu_renderer_test.cljc` and the two design docs; that change is not the subject of this round and is being reviewed separately.

## Part A — astra finding 3: the atlas validation memo (reviewer–Architect dispute)

- Code: `src/cljc/dao/postgraphics/lowering.cljc` around line 567. The memo `validated-atlases` is keyed on `[(:atlas/id atlas) (:atlas/generation atlas 0)]`, and `check-font-atlas!` runs only for a key not yet in the memo.
- Your Phase 4 round-2 confirmation (`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1796917662304-architect-postgraphics-v10-phase4-minor-fix-confirm.glm-5.4.stdout.log`): "The memo is identity-based. A malformed atlas that reuses an already validated id and generation is not re-validated in that pass. This is consistent with the immutability contract; a different id or generation is still validated and rejected."
- astra rates it MAJOR. After one valid draw, a second draw with the same `[id generation]` and a different payload skips validation. Example: a string glyph `:advance` reaches `measure-text-advance`, and the JVM throws on a numeric cast of a string instead of the pass being rejected. Two individually valid but different snapshots under one key can also alias the geometry cache. Proposed correction: retain the validated snapshot per key, fast-path identical snapshots, reject conflicting content before lowering, and cover two draws that share a key with different payloads.

Candidate shapes, listed by the orchestrator; the choice is yours:

1. **Keep as is.** The caller broke the documented immutability contract. Record a row in `docs/agents/known-gaps.md`.
2. **Object-identity memo.** Remember the atlas objects validated in this pass, and validate any object not `identical?` to one of them (a small vector in the existing volatile plus a `some`/`identical?` scan; no deep compare, no host interop). This closes the crash for separately built payloads. A caller that rebuilds an equal atlas map for every draw pays validation again; that is a cost, not a correctness issue.
3. **astra's shape.** Deep content comparison per key.

**Rule: uphold or reject.** If you uphold, name the shape and say whether it belongs in this merge gate.

## Part C — Phase 5 MINOR 1: native depth remap

- Reviewer's evidence: `native/jolt-wgpu/src/mesh_unlit.wgsl:13`, `mesh.wgsl:18` and `cascades.wgsl:36` apply `z = (z + w) * 0.5` after projection matrices that are already v2 `[0, w]` (`src/cljc/dao/postgraphics/math.cljc:496`). WebGPU (`src/cljs/dao/postgraphics/web/wgsl.cljs:115`) and the CPU raster do not remap.
- Effect: geometry between the eye and the near plane is not clipped on native, and half the depth range is spent. Shadow casters and receivers agree with each other, so shadows are correct. Same root cause as the known SSAO ledger row. Your tail-confirm note called it "older and outside this phase".
- The reviewer's options: (i) remove the remap in all three shaders; (ii) document the native-only near-plane behaviour in v10 §6 and add a mesh-crossing-near-plane readback.

**Rule: which option for this merge gate** — fix now, document plus ledger (deferred to a named later slice), or something else — **and does it block the merge?**

## Part D — for your information and objection

- **Phase 5 MAJOR.** Flutter's lit shader `src/shaders/simple_mesh.frag:54` never linearizes light colour, and §6's claim that all four implementations follow the convention is false for light colour. I am routing this to the fix round without asking for a ruling, because the spec already requires it. The fix is `srgbToLinear(colorIntensity.rgb)`, rebuilding `assets/shaders/simple_mesh.shaderbundle` (`bin/compile-shaders.sh`), and a non-white light fixture.
- **Phase 5 MINOR 2.** Colour encoding on non-8-bit targets is inconsistent for native kind 22 (`cascades.wgsl:74`) and the WebGPU unlit early return (`web/wgsl.cljs:286-288`). **NIT.** `src/cljc/datomworld/demo/earth_moon_mac.cljc:36-49,116` `light-floats` has no zero-light dummy slot. I plan to put both into the same fix round as small, specified changes. Say so if you want either deferred to the ledger instead, or handled differently.

## Output

For each part give a bold verdict first:

- **A:** UPHELD (with shape) or REJECTED.
- **C:** option, and whether it blocks the merge.
- **D:** no objection, or the objection.

Then the file:line evidence. Then any merge risk you see that neither reviewer listed. Keep it under 80 lines. Write your notes to your plans directory as usual.
