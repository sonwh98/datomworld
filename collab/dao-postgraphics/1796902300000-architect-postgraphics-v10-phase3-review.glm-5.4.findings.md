Created-GMT: 2026-12-10 12:09:13 GMT
Created-Local: 2026-12-10 19:09:13 +07
Coding-Agent: glm
Session-ID: e35f7d37-10e9-4450-a09a-e4911b17eecb
Role: Lead System Architect
Model: glm-5.4
Prompt: collab/dao-postgraphics/1796902300000-architect-postgraphics-v10-phase3-review.prompt.md

Completed-GMT: 2026-12-10 12:08:06 GMT
Completed-Local: 2026-12-10 19:08:06 Asia/Ho_Chi_Minh (+07)

## 1. Verdict

**CHANGES REQUESTED.** The wgpu-pipeline implementation of §4.1–§4.3 is correct and well tested. Two MAJOR defects block commit: non-wgpu hosts advertise Phase 3 capabilities they do not implement, and the new dash walker does not terminate on spec-valid input.

This was a read-only source review. I took the orchestrator's suite counts as given and re-ran only `git diff --check` and `cljstyle check` on the ten Clojure files, both exit 0. The follow-up list is in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cached-wozniak.md`.

## 2. Findings

MAJOR | `src/cljs/dao/postgraphics/web.cljs:69` | The browser capability maps claim support that was never implemented. `webgpu-capabilities` says `:stencil-clip true` and `:instanced-2d true` (69–70); `canvas2d-capabilities` says `:stencil-clip true` (86). `web/gpu/draw.cljs:297–319` draws one quad from `:rect` and never reads `:instances` or `:stencil-clips`; `web/pipeline.cljs:60` allocates only `depth24plus`; `web/canvas.cljs:131–136` applies clips as rectangles. Phase 3 made `:clip/push-path`, `:clip/push-oriented-rect` and `:instances` valid ops, so they now pass `frame-supported?` and render wrongly: unclipped content, one instance, bounding-box clip. `:draw/mesh-2d` is refused late on WebGPU and silently dropped by the `nil` default of the `case` on Canvas2D and Flutter. This violates the §2.5.1 whole-frame predicate. | Either implement on WebGPU (the §2.5.1 table says `true`) or set the three flags `false` and add an explicit `:draw/mesh-2d` refusal. Add web tests asserting `:wgpu/unsupported`. If declining, record the deviation from the table.

MAJOR | `src/cljc/dao/postgraphics/path.cljc:714` | The dash walker does not terminate on input the validator accepts. If every dash interval is `<= 1e-12`, `dash-subpath` cycles through intervals in the `rem <= 1e-12` branch without consuming edge length: an infinite loop. Example: `:stroke-dash [1e-13 1e-13]`, which `check-stroke-style!` (`lowering.cljc:445–465`) passes. Small periods above the threshold are also O(length / period) iterations. | Validate a minimum period, or floor tiny entries to zero, and skip whole periods in the walker. Add a termination test.

MINOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:54` | `frame-supported?` treats an absent flag as supported. Layout-1 hosts therefore accept stencil clips and fail at `encode-commands` ("Unknown opcode", reported as `:validation-failure`) instead of `:wgpu/unsupported` with `:capability :stencil-clip`. The policy predates Phase 3; Phase 3 makes it reachable. | Treat absent layout-2-only flags as unsupported unless the profile is layout-2.

MINOR | `src/cljd/dao/postgraphics/flutter.cljd:179` | §4.1 styling is validated and then ignored on Flutter (`:179`) and Canvas2D (`web/canvas.cljs:209`): `:stroke-join`, `:stroke-cap`, `:miter-limit`, `:stroke-dash`, `:stroke-dash-offset`, `:fill-rule`. A dashed stroke renders solid there. | Implement through the native canvas APIs or document and refuse.

MINOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1497` | Unbounded buffer growth for dynamic content, outside the LRU ledger. One storage buffer per distinct instance payload (1497). Mesh geometry is never retired (1176–1180). One clip vertex buffer per distinct non-translation transform (1303). | Tessellate clip paths in local space with the GPU transform for all affine matrices. Retire or ring dynamic buffers.

MINOR | `test/dao/postgraphics/wgpu_renderer_test.cljc:3141` | §7 Phase 3 is mostly covered; these assertions are still owed. The `:destroying-batch` failure order (the retire routing is fixed and tested, the failure test is not). `Uint16` at exactly 65535 vertices. Even-odd thin-feature recovery (`thin-quads`). A closed dashed seam with more than one piece. Layout-1 refusal. A portable-encoded stencil or instancing frame through Jolt on Metal; the Metal probe uses hand-built commands. | Add these tests.

MINOR | `tools/jolt-wgpu-build.sh:17` | Carried from the Phase 1–2 review and now due. No build target produces a layout-2 Jolt image, and stencil clips are layout-2 only. `wgpu_dispatch_check.jolt` is in no lane. `tools/jolt-wgpu-build.sh:19,61` and `bb.edn:7` still say 18/22 symbols. | Add a layout-2 target and a bb task for the fixture; update the counts to 22/26.

MINOR | (verification) | The ClojureDart lane has not run on the Phase 3 `.cljc` edits. | Run it on jupiter as for Phase 1–2 before Phase 4.

NIT | `src/cljc/dao/postgraphics/mock_wgpu.cljc:236` | A kind 4 draw is not checked against the bound header count, and `:instances` on other draw kinds is ignored rather than rejected. | Check `:instance-count` equals the bound `:count`; reject `:instances` elsewhere.

## 3. Confirmation

- **§4.1 Stroke & fill grammar: implemented in the shared tessellator.** Join, cap and miter-limit handling, odd-length doubling, zero-entry skipping and negative-offset normalisation are correct, and the closed seam merges the straddling pieces. `:fill-rule :evenodd` reaches `sweep`, core validation and thin recovery, while strokes keep the `:nonzero` union. The only defect is the dash hang above.
- **§4.2 Mesh and instancing: correct.** `Uint16` for 65535 or fewer vertices, the 2-byte pad on odd index counts with the logical count preserved, and the empty-mesh no-op all hold. The 48-byte header and 48-byte instance layout match the WGSL. `0.5` quantises to 128. Chunking follows `floor((max_binding - 48) / 48)` with aligned offsets.
- **§4.3 Stencil clipping: correct.** The chain planner allocates `Depth24PlusStencil8` from the first pass of a chain. Push, draw and pop reference values come out as `[0 1 2 2 1 1]`. Kind 16 draws bind no op 9 or op 10. Pops replay push-time geometry, transform and scissor. The 3D depth state is enabled for depth attachments 1 and 2.
- **Carried `:drop-on-settle?` MINOR: closed in code.** In-flight targets route through it on persistent-target destroy, XR detach, surface detach, resize and pool rollback.
- **§7 coverage:** the path, lowering and renderer suites cover the required assertions, with the gaps listed above. The Metal probe verifies exact pixels for indexed meshes, instancing, and a 3D → offscreen → nested-stencil-2D → 3D sequence including the stencil-zero invariant. The production `INSTANCED_2D` shader is identical to the probe's copy modulo whitespace.
- **Tri-host portability:** holds by inspection. There is no `case` on sets, new reader conditionals are `:cljd`-first, and no new heterogeneous `sort-by`. It is green on JVM (312 tests), CLJS (367), Jolt (190) and Rust (67 per profile). Dart has not run.
- **Commit readiness: not ready.** Fix MAJOR-1 and MAJOR-2, then send a round-2 review. The Dart lane must be green before Phase 4 starts.
