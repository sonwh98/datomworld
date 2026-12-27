# DaoStream Flow v2 consistency ruling, pass 2

**INCONSISTENT — sign-off withheld** on master `508943c1e`. All eight blocker corrections passed. The remaining issues are the missing Postgraphics cross-reference and a new attribution error in Ratification. No new behavioral conflict was found in the A1–A11 layering.

## Remaining corrections

**Major | [dao.postgraphics.v11.md §5.0, lines 297–320](./dao.postgraphics.v11.md#L297)**

The merge left §5.0 unchanged from both parents. Apply the [Cross-reference](./dao.stream.flow.v2.consistency-ruling.md#cross-reference) block in three places.

- **297** attributes the lowering function to a manifest `:interpreter` key. The example pins `:yang.frontend/lowering-profile` at 310 and keeps local bindings separate at 315. Replace the first sentence with “The frontend manifest’s `:yang.frontend/lowering-profile` pins the lowering profile. The selected local lowering function serves as the [Flow interpreter](./dao.stream.pipe.md#interpreter).” Keep the A9 quotation.
- **318** describes only the prior adapter and offers collection or delivery as alternatives. Replace with “Under A11 the adapter constructs a pipeline expression with `dao.stream.pipe/pipe`, placing any upstream stages before the initialized wgpu reducer. It passes declarations and that value to `dao.stream.pipe/evaluate`. Consumers inspect the named output and settlement disposition. A final writer receives a provisional copy. The merged adapter still uses the prior calling convention.” The [current adapter](../../src/cljc/yang/postgraphics/wgpu.cljc#L276) confirms the migration is pending.
- **320** leaves terminal shapes ambiguous. Replace the opening subject with “A seal item with `:kind :seal` or a self-contained item with `:kind :complete`”. Preserve emission and trailing-item rejection. A9 consumes bare keywords upstream, while the [reducer](../../src/cljc/yang/postgraphics/wgpu.cljc#L255) reads maps. Keep the exact gate at 321 and the distinct legacy `yang.stage` rules at 323–339.

**Minor | Lines 211–213 and 218 of the original `dao.stream.flow.v2.md` ([current design](./dao.stream.pipe.md))**

Compared with second parent `30d6c5fe7`, the merge changed only A4 in v2. It replaced the fixed return map with “return map pinned: superseded by A11 keyed returns” but retained the claim of exact reproduction. Replace 211–213 with “A1–A8 below reproduce the historical amendments with A4 annotated for A11. See the original ruling at `collab/dao-postgraphics/1797917000000-architect-flow-v2-pipe-spec-ruling.qwen4-max.findings.md` for source citations.” End 218 with “A11 supersedes collect-or-sink exclusivity and the fixed return map. Writer delivery preserves the named vector (§6).” Keep the original ruling intact.

## Application audit

Rows identify the [pass-1 table](./dao.stream.flow.v2.consistency-ruling.md#section-corrections) by file line. Locations refer to [v2](./dao.stream.pipe.md) unless specified. Six replacement blocks occur verbatim, as does the separate §7 feasibility decision. Only **Cross-reference** is absent.

| Row | Severity | Result and current evidence |
|---|---|---|
| 15 | Minor | Pass. 1–3, 207–209 distinguish ratification, directives, pending implementation and frozen v1. |
| 16 | Blocker | Pass. **Names and calls** 18–38. Distinct aliases and endpoints. No example writes back to `:numbers`. |
| 17 | Minor | Pass. 7–16, 40–56, 117–150, 228–230 distinguish topology, expression, stream and execution. |
| 18 | Major | Pass. 42–44, 203, 219 require live bindings, explicit graphs and application joins without a barrier. |
| 19 | Major | Pass. 48–50, 230 allow multiple emissions on one stream. No final state publication or end callback. |
| 20 | Major | Pass. **Interpreter boundary** 54–56, 132–135, 228–230 distinguish nil, bare controls, domain maps and reducers. |
| 21 | Blocker | Pass. **Consumer gate** 60–73, 115, 221 require exact records before effects, reject partial, classify premature end and require lifecycle publication. |
| 22 | Blocker | Pass. 36, 88, 166, 234–236, 249 specify wrapped declarations, embedded input, tagged specs, role checks, finite conversion including nil and empty data, string refusal and binding limits. |
| 23 | Blocker | Pass. **Binding and settlement** 88–94, 203, 218, 249 preserve keyed observations on sink failure, bound safe retries and pumping, resume pending close and retain teardown responsibility. |
| 24 | Blocker | Pass. 80–83, 243–246 use unary arithmetic and return the named intermediate. |
| 25 | Blocker | Pass. **Generation example** 98–113 uses initialized transform, intact member maps, both terminal forms, matching records and trailing rejection. |
| 26 | Blocker | Pass. 108–115 preserve named input and accepted output on producer fault without committing. |
| 27 | Major | Pass. 117–136 use wrapped compiler and arithmetic calls and preserve terminal maps before initialized render. |
| 28 | Blocker | Pass. 36, 138–148, 249 capture once. No eval, intern, trailing options, construction-time ingress or strict caller alternation. |
| 29 | Minor | Pass. 150 correctly limits the vertical-bar claim to infix semantics. |
| 30 | Major | Pass. 154–180 separate live and inert lowering, preserve the stop rule and host limits, scope metadata restrictions and exclude replay and distribution. |
| 31 | Major | Pass in v2. 184–197, 220–222 use initialized render and enumerate migration obligations. The external update remains open under row 33. |
| 32 | Major | Pass for semantics. **Precedence** 199–203 precedes A1 and is linked at 209 and 240. A11 governs calls, bindings and results. See the minor attribution finding above. |
| 33 | Major | Incomplete. v11 §5.0 retains the correct anchor, quote, gate and legacy scope but lacks all three edits above. |
| 34 | Minor | Pass. [DaoStream Composition, 792](./dao.stream.md#L792) identifies streams as carriers. |

## Merge and scope checks

All current result examples use `::engine/` for engine keys and include every named stream. Lines 32–36 and 94 cover implicit `:results` for omitted final names and direct writers. A2 at 216 retains `::flow/` only under the historical alias explicitly scoped at 209. The retired-key line references at 203 refer to the earlier draft per 201. Neither reintroduces caller bindings. A4’s historical wording cannot override §§1 and 6 under Precedence.

This was a document and source review. The pending A11 implementation and four-runtime behavior were outside the verdict. No frozen v1 change is needed.
