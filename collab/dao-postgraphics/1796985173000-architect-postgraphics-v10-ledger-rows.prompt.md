# Final ledger rows for the v10 merge gate, in the ledger's own format

You are the Lead System Architect for the dao.postgraphics v10 merge gate (glm-5.4). You confirmed the combined fix diff and it is committed as `28cc5cc2` on `fix/postgraphics-v10-merge-review`, local only. You wrote that the merge needs the ledger rows and the owner's approval of the three deferrals. The owner has to approve them, and the orchestrator wants to put exact row text in front of the owner. Give that text. This is read-only: change nothing.

## The ledger

`docs/agents/known-gaps.md` on `master` (now `5d9d48c3`, 530 rows). It is append-only, one row per gap, under this column schema:

```
| gap | evidence | owner seat | closing slice | severity |
```

Severity is P1 to P3. Read the last twenty rows of the file for the house style: one row names the gap with file:line where it helps, cites its evidence, names the seat that owns it and the slice that closes it.

## What I need

A markdown table, ready to append verbatim, with one row for each of these. Keep your rulings as you gave them. Where you gave no severity, give it now.

1. **Float-target colour** for native kind 22 and WebGPU unlit, deferred to the "native depth contract" slice. Your merge-gate ruling, MINOR 2. The fix is kept as a patch: `collab/dao-postgraphics/1796959668000-graphics-engineer-postgraphics-v10-phase5-review-fixes.deferred-float-target-color.patch`.
2. **Removal of the native depth remap**, same slice, tied to the SSAO row at line 600 of the ledger.
3. **Geometry-cache aliasing**: two valid, different atlas snapshots under one `[id generation]` can alias the geometry cache. A producer contract violation.
4. **WebXR**: it now requests a `depth24plus-stencil8` projection layer for every session, and no real session has been run.
5. To 7. **The three Flutter GPU rows** from your ruling of 16:24: enablement, the availability probe, and no lane that executes the Flutter GPU backend. The third should now say what evidence exists. The flagged harness run has not been made.
8. **The Canvas2D direct-submission row** from your confirmation of 17:27, for a `:stroke-join` or `:stroke-cap` that is not a keyword.
9. Your call: the **optional Jolt advertisement row**. `wgpu.jolt:353` says `:layout-2-post true` while validation refuses every `:draw/post`. Include it or leave it out.

The three deferrals, rows 1 to 3, still need the owner's approval. Say in one line which rows need that approval and which only need the Architect's authority.

## Records

All under `/Users/sto/workspace/datomworld/collab/dao-postgraphics/`, now committed on `master`:

- Your rulings: `1796959280000-architect-postgraphics-v10-merge-gate-rulings.glm-5.4.findings.md`
- Your sign-off with the five rows: `1796961241000-architect-postgraphics-v10-merge-head-signoff.glm-5.4.findings.md`
- Your Flutter GPU ruling: `1796980611000-architect-postgraphics-v10-flutter-gpu-and-round5-rulings.glm-5.4.findings.md`
- Your final confirmation: `1796984513000-architect-postgraphics-v10-final-signoff.glm-5.4.findings.md`

## Output

The table, then the one line on approval, then anything you could not check. Nothing else.
