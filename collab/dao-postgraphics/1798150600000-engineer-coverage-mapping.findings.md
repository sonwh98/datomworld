All evidence is gathered. Here is the complete deliverable.

**Handback (write blocker):** this session has `write_file`, `edit`, `run_shell_command`, and `monitor` turned off; the `codex` subagent failed at the adapter level ("Codex turn ended with status failed"), the `claude-code` adapter is missing its executor module, and a `general-purpose` probe confirmed subagents inherit the same no-shell/no-write restriction. I therefore could not create `collab/dao-postgraphics/1798150600000-engineer-coverage-mapping.findings.md` myself, and could not run `git show ea2c05241:` byte-identity diffs. The full findings content follows, ready to save verbatim to that path. Minimal unblock: a seat with `write_file` (or shell) saves this report; byte-identity verification is the one outstanding mechanical check.

---

```markdown
# U7 deferred-verification coverage correspondence — P2-1 and P2-3

- Intended artifact: collab/dao-postgraphics/1798150600000-engineer-coverage-mapping.findings.md
- Task: coverage paperwork for the two deferred P2 clauses of the U7 confirm review
  (1798144000000-reviewer-u7-final-confirm.gemini-4-neon-high.findings.md). Read-only analysis;
  no replacement tests written this round — owner rules on every (c) row.
- Lane: qwen4-max (analysis). Delivery note: this session had no shell and no file-write tools;
  both CLI subagent adapters were broken. The report was delivered as chat text for the
  orchestrator to save (see §Verification log).
- Baseline: master ea2c05241 (pre-deletion; manifest baseline_test_inventory 2da7f24a0).
  Deletion merge: d40f4baf2. Current master HEAD observed live: e85dca8f6
  (.git/refs/heads/master; the session-start snapshot e67feaf11 was advanced by another seat
  mid-task). All three audited files are absent at current master (test/dao/postgraphics glob).
- Deleted-file source: /Users/sto/workspace/datomworld-wgpu-retarget worktree
  (branch feat/wgpu-a11-retarget; reflog shows reset to origin/master 419efb20fa at 1798090577,
  then A11 commits; 419efb20fa is an ancestor of ea2c05241 per .git/logs/refs/heads/master
  lines 598→602). Line counts match the manifest's ea2c05241 counts EXACTLY:
  wgpu_renderer_test.cljc 4,148; lowering_test.cljc 1,232; lowering_ordered_segments_test.cljc 98
  (grep_search `^` oracle). CAVEAT: equal line counts ≠ equal bytes; byte-identity against
  `git show ea2c05241:` was NOT verified (no shell — see §Verification log). All deleted-file
  line numbers below cite the worktree copies.
- Ledger authority: docs/design/dao.postgraphics.v11.md §7 "The v11 transplant ledger":
  "Historical fixtures may document old behavior outside v11 execution"; raster row
  "Use independent fixtures for uncovered effects"; Retirement-audit gate falsifies on
  "lost behavioral coverage". Manifest rows: tools/u7-retirement-manifest.json
  (wgpu_renderer_test "Audit each still-supported XR, external texture, MSAA and target
  lifecycle assertion before retirement"; lowering_test "independently map XR, TAA, SSAO,
  MSAA and validation refusal cases"; lowering_ordered_segments "Preserve clear/camera
  transitions and empty depth clear cases pending a target-by-target mapping").
- Dispositions: (a) surviving coverage on current master (exact file + deftest cited);
  (b) history-only / superseded-by-retirement — acceptable per ledger §7 (the pinned behavior
  no longer exists in the v11 stack; Yang/batch parity fixtures or the §9 gates are the
  successor evidence); (c) LOST — the behavior (or a still-claimed gate) survives but is
  untested. Mixed rows carry the dominant disposition plus an explicit residual note.

## P2-1 — wgpu_renderer_test.cljc (4,148 lines; 118 deftests total; 42 in the four audited categories)

### XR (12 rows)

| # | Deleted deftest (line) | What it pins | Disp. | Surviving citation / risk + replacement |
|---|---|---|---|---|
| X1 | xr-stereo-session-and-frame-causality (1723) | attach→:xr-stereo; stale frame-seq / wrong session-epoch → :stale-xr-frame, zero submits; session-lost cleanup + terminal reset + generation re-mint; re-attach without frame-begin refused | **(c)** | Enforcement SURVIVES: src/cljs/dao/postgraphics/web.cljs:94-107 (frame-ops throws :stale-xr-frame); terminal.cljc:277 propagates :xr/session-epoch/:xr/frame-seq in rejection signals. Zero test hits for "stale-xr" in test/. web_test.cljs covers attach gating/input but not causality. Risk: stale or cross-session XR frames submitted after loss/re-attach without refusal. Replacement: YES — web_test.cljs cases for stale-seq, wrong-epoch, no-active-frame. |
| X2 | xr-stereo-ack-deadline-timeout-detaches-session (1790) | ack deadline armed by surface tick; expiry detaches session + frame-skipped | (b) | XR-specific detach-on-timeout retired with the renderer (no deadline/timeout code in web/xr.cljs). Generic ack-deadline machinery survives and is tested: terminal_async_accounting_test.cljc loss-and-tick-deadline:77, ingress-and-retry-deadline:92, retries-and-final-drop:168. Owner ratification requested that XR timeout-detach is intentionally retired. |
| X3 | xr-refuses-unsupported-session-options (1818) | inline / additive / fixed-high / multiview options → -8, no surface | (a) | web_test.cljs xr-capability-gating-refuses-unsupported-modes-with-minus-8:511 — same four cases, -8, fail-closed, session ended. (Browser-lane execution is the separate P3 deferral; the test exists on master.) |
| X4 | xr-compositor-layer-submission (1829) | layer order/submission-index; view vs external resource kinds; :xr/layers wire round-trip; max-quad-layers -8 (mock + e2e zero submits); missing view -2 / non-view -7 / non-XR -7; presented-geometry :xr/layer? nodes; same-frame persistent init → layer at rev 2 | (a) | Geometry/order: canvas_projection_test.cljc xr-compositor-layer-geometry:371; interaction_test.cljc xr-raycast-composition-and-distance:1202, xr-lowered-head-locked-cylinder-wins-over-eye-pass:1297. max-quad-layers -8: canvas_projection_test.cljc xr-compositor-layer-refusals:392. (b) sub-parts: :xr/layers submit-frame wire + mock resource-kind codes (-7/-2) retired with binary.cljc/mock_wgpu.cljc. Residual: same-frame persistent-init→sample acceptance dropped in transplant (canvas refuses in-frame target creation by design); command-level write/read ordering covered by composer_test.cljc authored-order-and-hazards:306, backward-request-after-receipt-eviction:90. Persistent revision-match acceptance residual → R1. |
| X5 | xr-multiview-validation (1938) | multiview grammar: capability opt-in (-8), bracket/eye/view-index/target-depth refusals | **(c)** | Grammar SURVIVES: canvas.cljc check-xr-multiview!:509, validate-multiview-eyes!:519, rules 587-635. No multiview grammar deftest anywhere in test/ (name sweep). Risk: malformed multiview frames admitted by the portable validator. Replacement: YES — pure grammar test in canvas_projection_test.cljc. |
| X6 | xr-multiview-uses-the-same-clip-transforms-as-dual-pass (1958) | multiview per-view MVP == dual-pass MVP | **(c)** | canvas.cljc start-segment propagates :xr/multiview-eyes (1042-1086) but no test compares projections. Risk: multiview per-eye clip transforms diverge from dual-pass. Replacement: YES. |
| X7 | xr-10000-frame-lifecycle-soak (1999) | 2×5000 frames; retained-resource baseline flat; paused/resumed stale refusal; detach debits; device-loss recovery | **(c)** | §9 "Flow and endurance" gate names "10,000 changing XR frames" as a release criterion — not an executed test. Closest analog: boundary_test.cljc thousand-frame-pan-reuses-image-vertex-and-pipeline-backing:758 (1000-frame custody, not XR). Risk: XR-frame retention growth/leak undetected. Replacement: implement when the XR endurance lane runs (owner scheduling). |
| X8 | xr-multiview-refusal-does-not-submit (2084) | multiview frame on non-opted-in surface → -8, zero submits | **(c)** | Same gap as X5 (canvas.cljc:509-514 opt-in check untested). Risk: multiview submitted to a non-multiview surface. Replacement: fold into X5. |
| X9 | xr-multiview-mesh-submission (2100) | mesh-3d pipeline in multiview pass; camera nil in multiview draws; "Multiview cameras must match the active XR frame"; external view-id in submit | (b) | Renderer encode-frame enforcement retired: "Multiview cameras" string absent from src/; mesh pipeline selection + external view-id are legacy submit-frame wire. Surviving enforcement point is canvas multiview grammar (X5). Owner ratification requested that camera-match enforcement is intentionally retired. |
| X10 | mock-rejects-direct-multiview-submission-on-non-multiview-surface (2142) | mock device -8 for multiview on non-multiview surface | (b) | mock_wgpu.cljc deleted; new dao.nao.wgpu.mock is a command-map mock with no multiview-passes vocabulary. Ledger §7 historical-fixture clause. |
| X11 | xr-uniform-arena-is-transient (4082) | XR pose updates use transient arena; write-once per frame; 6 frames → 6 in-flight buffers; no destroys | (a) | Transient-arena mechanics: boundary_test.cljc transient-staging-deduplicates-throttles-and-reaps:397. (b) sub-part: XR pose-driven arena specifics retired with the renderer. |
| X12 | destroy-of-in-flight-buffer-is-rejected (4118) | -7 for destroy/write of in-flight buffer; admitted after retirement | (a) | boundary_test.cljc readback-staging-outlives-retirement:101, deterministic-eviction-waits-for-confirmation:123, retired-readback-cancel-and-failure-schedule-staging-destruction:1179. Typed :refused/:validation facts replace -7 codes. |

### External / compressed textures (13 rows)

| # | Deleted deftest (line) | What it pins | Disp. | Surviving citation / risk + replacement |
|---|---|---|---|---|
| E1 | external-texture-import-and-sampling (754) | import effect → :external-texture resource; draw-before-import refused; no write-texture for external; presented | (a) | Lease/custody: boundary_test.cljc external-lease-returns-once-after-fence-and-destroy:185, lease-count-ceiling-includes-all-resident-imports:325. External resolution: canvas.cljc resolve-source!:949-952 (:external-texture resource), exercised by canvas_projection_test.cljc xr-compositor-layer-geometry:371 ([:external :foreign/id] quad). (b) sub-part: :wgpu/import-external-texture effect wire retired. |
| E2 | external-texture-validation-and-lifetime (776) | payload shapes (native/pointer, local/token, cbor/bytes, hash); detach gen-mismatch keeps resource; detach/destroy releases; device-lost clears externals; import failure -7 | (a) | boundary_test.cljc external-lease:185, gap-fences-the-epoch-and-stale-evidence:205, pending-and-unknown-planar-consumers-survive-epoch-loss:467, planar-lease-remains-until-both-members-retire:495, pending-thirty-second-import-rejection-and-fresh-credit-reuse:1034; generation/revision matrix:812. (b) sub-part: payload-shape vocabulary (native/pointer, local/token) absent from src/ — retired transport. |
| E3 | local-token-requires-local-transport (816) | local/token import refused on ws/remote transports | (b) | local/token vocabulary absent from src/; transport-locality rule retired with the legacy import effect. |
| E4 | legacy-profile-refuses-lit-meshes (830) | layout-1 profile refuses lit mesh → :wgpu/unsupported | (b) | Layout-1/2 retired (manifest delete rows; native replay.rs rewritten per §7). |
| E5 | validate-frame-rejects-malformed-external-sources (839) | [:external] [:external 123] [:external ""] [:external :id :extra] → validation-failure for draw/image AND draw3d/mesh | **(c)** | Rule SURVIVES: canvas.cljc validate-external-source!:121-125 ("External source requires a logical foreign ID"). Only the layer-source [:external] case is tested (canvas_projection_test.cljc xr-compositor-layer-refusals:402); image/mesh cases untested. Risk: non-keyword foreign IDs admitted for image/mesh draws. Replacement: YES — extend canvas_projection_test.cljc. |
| C1 | compressed-format-table-and-descriptors (1042) | b/compressed-texture-formats table; wire codes 10-19; descriptor round-trip; invalid codes -7 | (b) | Compressed format codes absent from flat_v1.cljc/command.cljc vocabulary; binary.cljc deleted. Ledger: "Obsolete byte vectors can stay historical." |
| C2 | compressed-mip-byte-length-and-pbr-scene-math (1068) | compressed mip byte arithmetic; v8-1 10-material PBR budget math | (b) | Compressed mip arithmetic retired. Successor: §9 workload B parity (test/fixtures/postgraphics/v11/p3/gltf fox asset). General mip handling survives: command.cljc :mips validation; composer_test.cljc planar-bindings-and-authored-mip-order:375. |
| C3 | compressed-capability-gating (1102) | BC/ASTC/ETC2 feature gating -8; no silent decode | (b) | Upload gating retired. NOTE (new-surface gap, not lost coverage): batch_abi.cljc feature-bits:238-250 still negotiates :texture-compression-bc [1 4] / :external-texture [0 2147483648]; requested-words has zero test hits. Flag for owner. |
| C4 | compressed-block-alignment-and-mip-poisoning (1142) | block alignment validation; mock poisoning | (b) | Legacy mock + wire retired. |
| C5 | compressed-mip-chain-upload-and-caching (1184) | chain upload; residency accounting; cache hit no re-upload; partial chain | (b) | Upload path retired. Custody analog (a): boundary_test.cljc atlas-successors-wait-in-order-and-partial-write-isolates:343, thousand-frame-pan:758, transient-staging-deduplicates:397. |
| C6 | residency-accounting-budgets-and-lifecycle (1232) | gpu/cpu ledgers; budget refusal -7; destroy decrements; view-only destroy releases CPU copy; device loss keeps CPU recovery | (a) | boundary_test.cljc standalone-ledger-estimates:260, surfaces-share-device-budget:309, budget-admission-resumes-after-certified-retirement:377, failed-staging-and-rollover-retain-charges-until-cleanup:961, mixed-eviction-tie-break-and-exact-restore:930. (b) sub-part: renderer dual gpu/cpu-recovery ledger wire. |
| C7 | ten-material-pbr-residency-accounting (1287) | 50 textures; exact byte accounting; ≥4× under RGBA8 | (b) | v8-1 acceptance scene; successor §9 workload B parity gate (fox glTF fixture). |
| C8 | compressed-texture-edge-cases-and-async-failure-cleanup (1311) | over-mip -7; poisoned view -2; ETC2 gating; multi-texture budget refusal zero effects; async create failure releases bytes | (a) | Zero-effect refusal + async-failure cleanup: boundary_test.cljc zero-effect-refusals-and-duplicate-disposition:70, budget-admission:377, provisional-destroy-failure-keeps-only-realized-rows-charged:1328, failed-staging-and-rollover:961. (b) sub-part: compressed-specific edges. |

### MSAA (5 rows)

| # | Deleted deftest (line) | What it pins | Disp. | Surviving citation / risk + replacement |
|---|---|---|---|---|
| M1 | msaa-hardware-resolve-round-trip (1421) | persistent 1x resolve target; 4x color+depth attachments; pipelines cached per sample-count; begin-pass-msaa resolve-id; downstream sampling reads resolve; revision 1 | **(c)** | Resolve machinery SURVIVES: flat_v1.cljc color record ?resolve:48-49; command.cljc:360; boundary.cljc:669-682 validates :resolve attachments (format match + [4 1] sample pair). NO test exercises :resolve (grep zero in boundary_test.cljc). §9 Composition gate names MSAA (release criterion, unexecuted). Risk: resolve attachment validation / round-trip regressions undetected. Replacement: YES — boundary/mock resolve test. |
| M2 | msaa-pipeline-attachment-mismatch-rejects-with-minus-seven (1460) | doctored cfg sample-count → -7, no present | (a) | boundary_test.cljc metadata-pitch-attachment-and-stale-version-mutation-matrix:812 (line 839 refuses :multisample {:count 4} against 1x attachment); boundary.cljc:696-711 sample-count consistency. |
| M3 | msaa-mock-validates-pipeline-and-resolve-attachments (1479) | mock: sample-count match; resolve format match; multisampled resolve refusal (-7) | **(c)** | Pipeline-mismatch half covered (M2). Resolve-format / 4x-receiver refusal: boundary.cljc:681-682 implements, untested. Risk: wrong-format or 4x resolve receiver admitted. Replacement: fold into M1. |
| M4 | msaa-unsupported-format-rejects-with-minus-eight (1524) | rgba32f outside 4x set → -8; host format-set gating; mock -8; e2e zero submits | (b) | Legacy capability surface (b/msaa-4x-formats, host format sets) retired; new stack gates samples via command.cljc samples enum + boundary usage checks. |
| M5 | msaa-wire-cfg-and-command-domains (1551) | cfg byte-12 sample-count domain; begin-pass-msaa opcode 13; descriptor samples=2 refusal; mip>1/compressed/usage refusals for 4x; depth 4x refusal | (b) | Legacy wire domains retired. Successors: command_test.cljc closed-envelope:29 (samples 2 invalid, line 35); flat_codec_test.cljc; boundary_test.cljc multisampled-target-refuses-patch-and-inline-upload:1231 (4x patch/upload refusal). |

### Target lifecycle (12 rows)

| # | Deleted deftest (line) | What it pins | Disp. | Surviving citation / risk + replacement |
|---|---|---|---|---|
| T1 | persistent-target-lifecycle-and-dirty-rect (400) | create/destroy effects; uninitialized-sample refusal; dirty-rect scissor load | (a) | Resource put/release + revisions: boundary_test.cljc metadata-matrix:812, deterministic-eviction:123. Uninitialized refusal via XR-layer path: canvas_projection_test.cljc xr-compositor-layer-refusals:450. (b) sub-part: dirty-rect scissor load optimization (renderer-specific; canvas scissor is stencil-clip, canvas_projection_test.cljc:600). Direct draw/image persistent-sampling residual → R1. |
| T2 | persistent-target-epoch-invalidation (451) | device-lost invalidates targets; re-create after recovery | (a) | boundary_test.cljc gap-fences-the-epoch-and-stale-evidence:205, pending-and-unknown-planar-consumers-survive-epoch-loss:467, recovering-mock-handle-closes-current-epoch:1104, isolated-epoch-continues-its-cleanup-after-reopen:1139. |
| T3 | persistent-target-revision-publishes-on-ack (470) | revision advances only on ack; expected-revision match/mismatch | (a) | boundary_test.cljc presentation-credit-fences-outdated-generation:638, settled-acceptance-cannot-be-replaced-by-contradictory-evidence:624, early-readback-is-delivered-once-after-certified-prefix:608, metadata-matrix next-revision:812. Residual (c): revision-MATCH acceptance on persistent sampling untested (only mismatch tested, canvas_projection_test.cljc:452) → R1. |
| T4 | persistent-target-frame-validation (481) | unknown-target expected-revision refusal; uninitialized refusal; mismatch reason | (a) | canvas.cljc check-revision!:138, resolve-source!:955-965; tested via XR-layer path (canvas_projection_test.cljc:450,452). Residual (c): direct draw/image path (uninitialized + unknown-target) untested → R1. |
| T5 | persistent-target-stream-reset (509) | stream reset clears target state | (a) | terminal_async_accounting_test.cljc epoch-loss-and-recovery:143; boundary epoch tests (T2). |
| T6 | persistent-target-failed-frame-preserves-revision (519) | failed frame does not advance revision | (a) | boundary_test.cljc failed-staging-and-rollover-retain-charges-until-cleanup:961, provisional-destroy-failure-keeps-only-realized-rows-charged:1328; terminal_async_accounting_test.cljc transient-error-retry:126. |
| T7 | persistent-target-lifecycle-outcomes (532) | create failure → no target, pending cleared; dimension-cap refusal | (a) | boundary_test.cljc texture-creation-dimension-bounds-view-dimensions:239, failed-program-and-surface-creates-release-only-after-destroy:1208, zero-effect-refusals-and-duplicate-disposition:70. |
| T8 | stale-lifecycle-error-preserves-recreated-target (551) | stale error cannot mutate a recreated target | (a) | batch_ownership_test.cljc stale-generation-cannot-read-a-recreated-resource:9 (the 21-line replacement itself); boundary_test.cljc settled-acceptance:624, stale-dedup-floor-never-reexecutes:1290, presentation-credit:638. |
| T9 | v10-target-class-ledger-debits-and-budget-recovery (2837) | class-ledger debits; budget refusal; recovery after retire; XR detach debit | (a) | boundary_test.cljc surfaces-share-device-budget:309, budget-admission-resumes-after-certified-retirement:377, child-destruction-precedes-parent-debit:734, failed-staging-and-rollover:961. (b) sub-part: renderer class-ledger wire; XR-detach debit → X7. |
| T10 | phase5-render-target-mesh-albedo (3815) | mesh samples render-target albedo; depth-format albedo refusal (:mesh-albedo-requires-color-texture) | (b) | Canvas refuses physical targets (canvas.cljc:896-897). CPU-oracle analog: yang raster_test.cljc render-3d-mesh-and-msaa-attachment-resolve:877, shade-mesh-fragment-texture-modulation:766, depth-test-and-backface-culling:824. :mesh-albedo-requires-color-texture reason absent from src/ (albedo hits only in dev/p2_fox.clj shader). |
| T11 | nested-segments (102) | target push/pop pass nesting; load/store ledger; color-id sequence | (a) | composer_test.cljc authored-order-and-hazards:306, sealed-render-target-hazards:320; canvas_ordered_segments_test.cljc clear-and-camera-boundaries:25. (b) sub-part: legacy load/store wire ledger. |
| T12 | mid-frame-clear-and-resolved-format-cache (289) | mid-frame clear splits passes; resolved-format cache | (a) | Mid-frame clear: canvas_ordered_segments_test.cljc clear-and-camera-boundaries:25. (b) sub-part: resolved-format-cache (renderer MSAA resolve cache) retired. |

## P2-3 — lowering_test.cljc (1,232 lines; 48 deftests) + lowering_ordered_segments_test.cljc (98 lines; 6 deftests)

### Transplant baseline
37 of 48 lowering_test deftests were transplanted VERBATIM (modulo `lower/`→`plan/`,
lowering.cljc→canvas.cljc) into canvas_projection_test.cljc (727 lines) — all pure
validation/lowering predicates plus the four XR deftests. The 11 NOT transplanted are exactly
the full-effect + render-target cases below. Two physical-target acceptance deftests were also
dropped: accepts-target-push-when-supported (131) and
lower-frame-with-render-targets-produces-multiple-passes (250) — superseded by the canvas
blanket refusal, which IS tested: canvas_projection_test.cljc
canvas-refuses-physical-targets-and-post-processing:282 (:target/push, :draw/post taa/ssao →
:unsupported-op; canvas.cljc:896-897).

### Full-effect cases (11 rows — the untransplanted set)

| # | Deleted deftest (line) | What it pins | Disp. | Surviving citation / risk + replacement |
|---|---|---|---|---|
| F1 | msaa-push-pop-records-resolve-and-pass-sample-counts (339) | pass [:hdr :scene-msaa :default], sample-counts [1 4 1], resolve-to registry, resolved-from backlink | (b) | Lowering pass-derivation retired (canvas refuses target/push). Authored pass structure: composer_test.cljc authored-order-and-hazards:306. Resolve registry validation survives untested → M1. |
| F2 | msaa-grammar-refusals (352) | 10 invalid MSAA target descriptor refusals | (a) | Blanket refusal tested: canvas_projection_test.cljc canvas-refuses-physical-targets-and-post-processing:282. Per-rule grammar no longer exists in the portable compiler (architectural retarget, not a gap). |
| F3 | msaa-resolve-descriptor-mismatch-refusals (378) | width/height/format mismatch refusal; multisampled resolve receiver refusal; second 4x→same persistent resolve | **(c)** | Rule SURVIVES: boundary.cljc:681-682 (format match + [4 1] pair). Untested (no :resolve in boundary_test.cljc). Risk: mismatched resolve descriptors admitted. Replacement: fold into M1. |
| F4 | sampling-unresolved-multisampled-target-refuses (413) | sampling 4x target (produced/persistent, active/inactive, 2D/3D) refuses | **(c)** | Rule SURVIVES: canvas.cljc:155-160 and 967-968 ("Cannot sample an unresolved multisampled target"). Zero test hits for that string. Risk: unresolved 4x target sampled. Replacement: YES — canvas_projection_test.cljc. |
| F5 | msaa-persistent-resolve-target-sampling-and-revisions (449) | persistent resolve sampling; revision match/mismatch; lifecycle-owned sample-count refusal on persistent push | **(c)** | Mismatch tested via XR-layer path only (canvas_projection_test.cljc:452). Match acceptance + uninitialized + lifecycle-owned refusal untested → R1. Replacement: YES. |
| F6 | csm-shadow-source-lowering-and-refusals (474) | 4-cascade lowering; >4 / non-monotonic / negative-bias / non-depth / bad-matrix / bad-filter refusals; v5 single-map normalization | (b) | :shadow/source lowering retired from portable compiler. CPU oracle SURVIVES: yang raster_test.cljc v8-3-csm-and-ssao-reference-gates:1021 (cascade selection, 2x2 PCF, texel-density step-down, bias boundary). §9 workload B/C parity is the successor gate. |
| F7 | draw-post-ssao-and-bilateral-blur-lowering (546) | ssao-r1 + bilateral blur lowering; depth-state non-mutation; v5 post chain; kernel/input refusals | (b) | :draw/post retired from canvas (blanket refusal tested, :282). CPU oracle: yang raster_test.cljc v8-3-csm-and-ssao-reference-gates:1021 (ssao-r1-occlusion + ssao-bilateral-blur-r1, range check, edge preservation). |
| F8 | taa-resolve-lowering-and-history-causality (639) | ping-pong history revisions; expected-revision causality; jitter/blend-factor boundaries; input refusals | (b) | Lowering retired. CPU oracle: yang raster_test.cljc v8-4-halton-jitter-and-taa-resolve-gates:1160 (Halton sequence, 8-frame convergence, 3x3 neighborhood clamp, PSNR≥38dB). Revision causality analog: boundary metadata-matrix:812. |
| F9 | phase5-msaa-mesh-resolves-before-ordered-overlay (1220) | mesh resolves 4x→hdr before ordered 2D overlay | (b) | Pass-derivation retired; composer authored-order:306 covers ordering; resolve round-trip → M1. |
| F10 | v8-3-legacy-ssao-post-encode-and-cycle-rig (wgpu_renderer_test 1616) | legacy SSAO post encode + cycle rig | (b) | Legacy wire encode retired; yang raster v8-3 oracle:1021. (Cross-listed from P2-1 file for effect completeness.) |
| F11 | v8-4-taa-persistent-ping-pong-and-recovery (wgpu_renderer_test 1656) | TAA ping-pong + device-loss recovery | (b) | Legacy encode retired; yang raster v8-4 oracle:1160; recovery analog boundary epoch tests (T2). |

### XR-refusal correspondence (5 transplanted deftests)

| # | Deleted deftest (line) | Transplant (canvas_projection_test.cljc) | Disp. | Correspondence |
|---|---|---|---|---|
| G1 | xr-asymmetric-eye-projection (770) | xr-asymmetric-eye-projection:292 | (a) | Verbatim modulo lower→plan: per-eye MVP, NDC [-0.2 0.3], screen-x [40 65], alpha-blend clear [0 0 0 0], frame/clear override. |
| G2 | rejects-invalid-xr-eye-scopes (797) | rejects-invalid-xr-eye-scopes:315 | (a) | Verbatim: all 10 scope-refusal cases (non-XR surface, stray end, duplicate/unclosed brackets, :center eye, target/transform inside eye). |
| G3 | rejects-invalid-explicit-projection (817) | rejects-invalid-explicit-projection:335 | (a) | Verbatim: short/zero projection refusal; large-scale ortho |det|<1e-6 admitted; view-matrix derives camera-pos; :opaque defaults clear. |
| G4 | xr-compositor-layer-geometry (849) | xr-compositor-layer-geometry:371 | (a) | Verbatim: world/head-locked/cylinder quad3d, submission-index, :xr/cylinder payload. |
| G5 | xr-compositor-layer-refusals (870) | xr-compositor-layer-refusals:392 | (a) + delta | All malformed-layer refusals + max-quad-layers -8 + quaternion-norm boundary + head-pose refusal preserved. SEMANTIC DELTA (intentional retarget): original ACCEPTED frame-local color / resolved-1x layer sources and same-frame persistent pre-write read; transplant asserts :unsupported-op for ALL physical target sources (canvas refuses physical targets, :282), and drops the revision-match acceptance + pre-write-read cases. Mismatch refusal (:target-revision-mismatch) and uninitialized refusal preserved. Residual acceptance coverage → R1. |

### Ordered segments (6 rows — lowering_ordered_segments_test.cljc vs canvas_ordered_segments_test.cljc)

| # | Deleted deftest (line) | What it pins | Disp. | Surviving citation / risk + replacement |
|---|---|---|---|---|
| O1 | ancestor-sampling-order (31) | nested target sampling → 3 passes [:A :B :A]; load-op preservation; per-target viewport; op-index ordering | (b) | Implicit pass-splitting from target push/pop retired (canvas refuses target/push). Ordering/hazard guarantees: composer_test.cljc authored-order-and-hazards:306, sealed-render-target-hazards:320 (manifest row's stated successor). |
| O2 | clear-and-camera-boundaries (45) | frame/clear + camera split passes; load ops; clear-value | (a) | canvas_ordered_segments_test.cljc clear-and-camera-boundaries:25 — verbatim modulo lower→plan. |
| O3 | target-relative-state-and-clipped-geometry (55) | camera+clip+target → target-relative screen-y 38.0, clips [[0 35 5 5]], zero-area geometry-report | (a) | Clip/screen-y assertions survive: canvas_projection_test.cljc lower-frame-clip-rect:254 (:clips at 261), lower-frame-text:264 (:screen-y at 275). (b) sub-part: target-relative variant inexpressible in canvas (physical targets refused); zero-area region reporting not separately re-asserted. |
| O4 | realized-cache (68) | resource-cache realization; missing-image refusal | (a) | canvas_ordered_segments_test.cljc realized-cache:34 — verbatim. |
| O5 | camera-and-target-properties (76) | per-target mvp (build-camera at target dims); target-registry metadata; :mesh-3d pipeline rebind | (b) | Registry/rebind are retired renderer concepts. Camera math survives: yang math_test.cljc build-camera:67,77 (arbitrary dimensions). |
| O6 | empty-depth-clear-is-not-lost-on-target-transition (91) | empty depth-clear pass retained across target transition | (a) | canvas_ordered_segments_test.cljc empty-depth-clear-is-retained:41 — retargeted to single-target camera transition (depth :clear, color :load, empty draws preserved). |

## Summary

| Scope | Rows | (a) surviving | (b) history-only/superseded | (c) LOST |
|---|---|---|---|---|
| P2-1 XR | 12 | 4 | 3 | 5 |
| P2-1 external/compressed | 13 | 4 | 8 | 1 |
| P2-1 MSAA | 5 | 1 | 2 | 2 |
| P2-1 target lifecycle | 12 | 11 | 1 | 0 (+R1 residual) |
| P2-3 full-effect | 11 | 1 | 7 | 3 |
| P2-3 XR correspondence | 5 | 5 | 0 | 0 (+R1 residual) |
| P2-3 ordered segments | 6 | 4 | 2 | 0 |
| **Total** | **64** | **30** | **23** | **11** |

Plus 37 pure/validation lowering_test deftests transplanted verbatim (all (a), context row).
**Total genuinely-lost cases: 12** — 11 deleted deftests marked (c) plus 1 cross-cutting
residual (R1) shared by T3/T4/X4/G5/F5.

### Genuinely-lost cases — owner ruling requested (no replacement tests written this round)

1. **X1 — XR frame causality (:stale-xr-frame).** Enforcement lives in web.cljs:94-107; zero
   tests. Risk: stale/cross-session XR frames submitted after loss/re-attach. Replace: YES
   (web_test.cljs; browser lane).
2. **X5 — multiview grammar validation.** canvas.cljc:509-635 untested. Risk: malformed
   multiview frames admitted. Replace: YES (pure, cheap).
3. **X6 — multiview vs dual-pass clip-transform parity.** Untested. Risk: per-eye projection
   divergence. Replace: YES.
4. **X7 — 10,000-frame XR soak.** §9 Flow-and-endurance release criterion, unexecuted. Risk:
   XR retention growth/leak. Replace: at gate execution (owner scheduling).
5. **X8 — multiview surface opt-in refusal.** Untested. Risk: multiview on non-opted-in
   surface. Replace: fold into X5.
6. **E5 — malformed external sources for draw/image + draw3d/mesh.** canvas.cljc:121-125
   survives; only layer case tested. Risk: non-keyword foreign IDs admitted. Replace: YES.
7. **M1 — MSAA resolve round-trip.** boundary.cljc:669-682 :resolve validation untested
   end-to-end. Risk: resolve regressions undetected. Replace: YES (boundary/mock).
8. **M3 — resolve format / 4x-receiver refusal.** Same rule, untested. Replace: fold into M1.
9. **F3 — resolve descriptor mismatch refusals.** Same rule, untested. Replace: fold into M1.
10. **F4 — unresolved-multisampled-target sampling refusal.** canvas.cljc:155-160,967-968
    untested. Risk: unresolved 4x target sampled. Replace: YES.
11. **F5 — persistent resolve sampling + revisions.** Match acceptance / lifecycle-owned
    refusal untested. Replace: YES (part of R1).
12. **R1 (residual across T3/T4/X4/G5/F5) — persistent-target sampling via draw/image.**
    Initialized + revision-match acceptance, uninitialized refusal, unknown-target
    expected-revision refusal untested (only XR-layer mismatch path tested). Risk: correct
    revision wrongly refused (fails-closed) or uninitialized sampling admitted. Replace: YES.

Retired-behavior ratifications requested (counted (b), NOT lost): X2 XR ack-timeout detach;
X9 multiview camera-match enforcement; C1-C5 compressed upload path (only batch_abi
feature-bit negotiation survives — itself untested, flagged as a new-surface gap at C3).

## Verification log

RUN (read-only):
- Deleted-file inventories: 118 / 48 / 6 deftests (grep `^\(deftest`); line counts 4,148 /
  1,232 / 98 via grep `^` oracle — exact match to manifest ea2c05241 counts.
- Provenance: worktree reflog (.git/worktrees/datomworld-wgpu-retarget/logs/HEAD) shows base
  419efb20fa; master reflog lines 598→602 show 419efb20fa ancestor of ea2c05241.
- Current-master absence of all three files (test/dao/postgraphics glob); HEAD e85dca8f6 read
  live from .git/refs/heads/master.
- Category symbol sweeps across src/ and test/ (multiview, begin-pass-msaa, resolve-to,
  compressed/bc7/astc/etc2, external, stale-xr, native/pointer, local/token,
  texture-compression, "Cannot sample an unresolved", "uninitialized persistent", albedo).
- Read of ledger §7, manifest rows, confirm review, and all cited surviving deftests.

NOT RUN:
- Byte-identity diff of worktree copies vs `git show ea2c05241:` — no shell in this session;
  codex subagent failed at adapter level; claude-code adapter missing executor module;
  general-purpose probe confirmed subagents inherit the no-shell/no-write restriction.
  Line-count + ancestry evidence is strong but equal counts ≠ equal bytes.
- No test gates run (read-only analysis task; none required). Browser lane = separate P3.
- Findings file NOT written by this lane (write_file/edit/shell disabled); delivered as chat
  text for the orchestrator to save to the named path.
```

---

**Summary for the orchestrator:** 64 category rows mapped — 30 (a) surviving, 23 (b) history-only/superseded per ledger §7, 11 (c) lost + 1 cross-cutting residual = **12 genuinely-lost cases**, all listed with one-sentence risks and replacement recommendations for owner ruling. The two highest-value cheap wins are the multiview grammar tests (X5/X6/X8, pure canvas validation) and the MSAA resolve/sampling refusal tests (M1/M3/F3/F4, boundary + canvas rules that survive but have zero test hits). The one outstanding mechanical check is byte-identity of the worktree copies against `ea2c05241` (needs a shell-enabled seat); everything else is verified read-only against current master `e85dca8f6`.