Created-GMT: 2026-11-27 23:10:31 GMT
Created-Local: 2026-11-28 06:10:31 +07
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: adversarial review of docs/design/dao.postgraphics.v5.md (AAA gap-analysis design)

Role: Review (adversarial flavor — new-design review)

Implementers:
- Model: gemini-4-argon-high | Assigned: 2026-11-28 06:10 +07 | Status: active | Rationale: reviewer independence (GPT authored v5; Gemini reviews); argon available per routing-status

Review the NEW design document `docs/design/dao.postgraphics.v5.md` (472 lines, status
design/plan) — a gap analysis and v5 proposal for closing ~half the AAA graphics gap while
preserving datom.world's determinism model. The author claims: 24 capability families split
12 in-scope / 12 deferred + 2 incompatible; layout=2 with the SAME 18 production symbols;
command-byte equality preserved with GPU-result equality explicitly waived; v5-0..v5-7 slices.

Read first:
1. docs/design/dao.postgraphics.v5.md (review target)
2. docs/design/dao.postgraphics.wgpu.md (r4 — v5 must layer onto it, not fork; check every
   claim v5 makes about r4 mechanisms: ordered pass segments, capabilities blob, 18-symbol ABI,
   subresource rules, max-in-flight, 2 ms encode budget)
3. docs/design/dao.postgraphics.v4.md + dao.postgraphics.md (backward-compat baseline)
4. docs/design/datom.world.abi.md, docs/design/dao.stream.host-boundary.md (Test 2, freezing law)
5. src/cljc/dao/postgraphics/*.cljc where grounding is claimed

Adversarial lenses:
A. **Grounding**: does every r4 claim in v5 match the actual r4 text? (The author itself flags
   one r4 gap — shader-source delivery has no cfg field in r4 despite r4 assigning WGSL to
   Jolt. Verify that and hunt for others.)
B. **Determinism honesty**: is the command-byte-equality vs pixel-equality split rigorous?
   Does the "strict CPU math profile" requirement (the author says r4's f32 serializer alone
   cannot establish it) actually get specified, or hand-waved? Are compute-pass nondeterminism
   boundaries drawn at the right place per the freezing-publication law?
C. **Vocabulary soundness**: are the EDN examples valid, plain-data, and implementable under
   r4's binary encoding? Any hidden host state, callbacks, or raw pointers?
D. **ABI arithmetic**: layout=2 with 18 symbols — does adding compute/storage bindings really
   need no new symbols? Check the claimed cfg/cmd versioning scheme against r4's two-phase
   validation.
E. **Slices**: are v5-0..v5-7 gates falsifiable and correctly ordered after W0-W5?
F. **Scope honesty**: are the 12 deferred families genuinely deferred with stated triggers, or
   silently required by an in-scope one (e.g. does PBR/IBL secretly require texture streaming
   or MSAA)?

Do not edit files. Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: severity | file:line | invariant/evidence | recommended correction; confirm what
passed; and the verdict (feasible as written / feasible with corrections / infeasible) incl.
whether "half the AAA gap" is a fair characterization of the in-scope set.
