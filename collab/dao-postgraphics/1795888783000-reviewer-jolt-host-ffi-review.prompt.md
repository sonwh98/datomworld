Created-GMT: 2026-11-28 17:59:43 GMT
Created-Local: 2026-11-29 00:59:43 +07
Coding-Agent: glm
Session-ID: 2645c259-c451-4418-b046-6f2638a1b813
# Task: adversarial review of docs/design/jolt.host.ffi.md (backend-abstraction contract)

Role: Review (adversarial flavor — new-design review)

Implementers:
- Model: glm-5.3 | Assigned: 2026-11-29 00:59 +07 | Status: active | Rationale: reviewer independence (GPT authored; GLM reviews); glm credits restored per owner 2026-11-29 00:36; your ffi.clj grounding from the r4 restoration makes you well-suited to audit the Chez carrier claims specifically

Review the NEW design document `docs/design/jolt.host.ffi.md` (307 lines, status design/plan) —
the `dao.host.ffi` backend-abstraction contract letting the same native bindings (notably
`dao.postgraphics.wgpu`'s 18-symbol ABI) run on jolt backends Chez Scheme, Gambit, and Guile.
The author claims: eight carrier entries (load-library, resolve-symbol, call, alloc, free,
copy-in!, copy-out, null-pointer) with layout gates/diagnostics as shared derived operations;
one declarative EDN signature table for all 18 symbols verified against r4 §4.2; a common
`:blocking` contract with per-backend interpretation; per-backend carrier checklists; a
12-group r4 migration checklist (listed, not applied); explicit Open spikes for
Gambit-blocking/Guile-hosting/mobile static linking.

Read first (in order):
1. docs/design/jolt.host.ffi.md (review target)
2. docs/design/dao.postgraphics.wgpu.md §4.2 (ABI table — verify the 18-signature transcription
   and the four :blocking flags byte-for-byte) and §3.5 (transport contract the ownership rules
   must compose with)
3. build/tools/jolt/stdlib/jolt/ffi.clj (the Chez carrier: defcfn, :blocking collect-safety,
   Sactivate_thread, load-library semantics — audit every Chez claim against this file)
4. docs/design/yin.repl-jolt-implementation.md (§935 blocking-FFI GC progress constraint)
5. src/jolt/dao/posix/file.jolt, src/jolt/dao/host/hash.jolt, src/cljc/dao/postgraphics/packing.cljc:104-110
6. docs/design/dao.stream.host-boundary.md (profile discipline: pure/deterministic/synchronous =
   internal linkage — check the contract doesn't violate it)

Adversarial lenses:
A. **Signature fidelity**: does the EDN table encode all 18 r4 symbols exactly (names, types,
   order, blocking flags)? Any lossy abstraction that cannot express something r4 needs (e.g.
   the call-blocking hint, ptr+len slices, the test-readback feature gate)?
B. **Chez carrier honesty**: are the Chez rows of the carrier checklist true against ffi.clj?
   Is anything claimed as "grounded" actually unsupported?
C. **Completeness of the entry set**: is any backend capability missing from the eight entries
   (e.g. symbol presence probes for the feature-gated test-readback symbol; error-text reads;
   library unload; thread-aware call variants)? Would a backend need private APIs to implement
   the shared wrappers?
D. **:blocking contract soundness**: does the common hint contract + per-backend interpretation
   actually cover each backend's GC/thread reality? Is the Gambit/Guile unqualified-status
   handled correctly (not silently assumed to behave like Chez)?
E. **Profile discipline**: does any entry violate the pure/deterministic/synchronous
   internal-linkage rule, or leak host objects onto dao.stream?
F. **Migration checklist**: are the 12 r4 edit groups complete and correctly scoped (no missed
   jolt.ffi/defcfn/Sforeign_symbol references)? Verify against r4's actual text.
G. **Slices/gates**: falsifiable and ordered? Does anything gate on an unqualified backend?

Do not edit files. Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: severity | file:line | invariant/evidence | recommended correction; what passed;
and the verdict (feasible as written / feasible with corrections / infeasible).
