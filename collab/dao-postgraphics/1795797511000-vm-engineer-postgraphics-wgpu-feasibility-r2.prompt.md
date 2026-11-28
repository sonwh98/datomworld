Created-GMT: 2026-11-27 16:38:31 GMT
Created-Local: 2026-11-27 23:38:31 +07
Coding-Agent: glm
Session-ID: fa082d30-bbd7-41b6-b33b-cdc1b1a13f0a (resume of round 1)
# Task: dao.postgraphics.wgpu VM/runtime feasibility review — round 2 (deepen)

Role: Yin.VM Runtime Engineer (read-only feasibility review, round 2)

Implementers:
- Status-Event: 2026-11-27 23:09 +07 | Model: glm-5.3 | Status: completed | Rationale: round 1 verdict "feasible with corrections"; findings promoted to 1795795157000-vm-engineer-postgraphics-wgpu-feasibility.glm-5.3.findings.md
- Model: glm-5.3 | Assigned: 2026-11-27 23:38 +07 | Status: active | Rationale: owner asked for a second review round; resuming your session to deepen and verify your round-1 findings

This is round 2 of a READ-ONLY review of `docs/design/dao.postgraphics.wgpu.md`
(the document is UNCHANGED since round 1). Do not edit any file.

Your round-1 review produced F1–F10. For this round:
1. **Deepen F2 and F3 (the P2s)**: sketch the concrete design for the typed-LE encoding seam
   (the injected per-host `put!` writer shape à la packing.cljc:104–110) — what profile
   entries, what jolt override, how the f32 round-to-nearest-even conversion is expressed
   on JVM/JS/jolt, and what the W1 exact-byte fixtures must assert. For F3, estimate the
   per-frame packing cost more concretely from the packing.cljc code and state the measured
   budget the W2 gate should carry.
2. **Deepen F1**: specify the corrected diagnostics ABI precisely — process-scoped buffer vs
   TLS vs caller out-buffer on create_context — and pick one with reasoning grounded in the
   existing jolt.ffi constraints and file.jolt precedent.
3. **Hunt for what you missed**: round 1 covered §3–§8 well; look again at
   - the `:wgpu/destroy-resource` effect: ordering vs in-flight frames (destroying a buffer
     a pending submit references), and whether the handler-side native table needs refcounts
     the vocabulary cannot express;
   - resize mid-frame (`:wgpu/resize` + `:surface/resized` interleaving with `submit_frame`);
   - the device-lost teardown path (§3.2 `:wgpu/device-lost`) vs Jolt's cached resource-ID
     state machine — can the renderer recover to a clean re-init without a new vocabulary?
   - anything in W1's no-GPU gate that silently depends on handler-side state round 1 assumed.

Read first (same as round 1):
- docs/design/dao.postgraphics.wgpu.md, docs/design/datom.world.abi.md,
  docs/design/dao.stream.host-boundary.md, docs/design/yin.repl-jolt-implementation.md,
  build/tools/jolt/stdlib/jolt/ffi.clj, src/jolt/dao/posix/file.jolt,
  src/jolt/dao/host/hash.jolt, src/cljc/dao/postgraphics/{terminal,lowering,packing}.cljc,
  src/jolt/dao/host/{bytes,float}.jolt, src/cljc/dao/host/bytes.cljc.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report the deepenings, new findings (severity | file:line | evidence | correction), and
whether your round-1 overall verdict (FEASIBLE WITH CORRECTIONS) still stands. Do not claim
to have run or edited anything you did not.
