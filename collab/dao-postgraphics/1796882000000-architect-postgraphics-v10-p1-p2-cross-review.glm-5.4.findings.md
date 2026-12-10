Created-GMT: 2026-12-10 06:25:51 GMT
Created-Local: 2026-12-10 13:25:51 +07
Coding-Agent: glm
Session-ID: e35f7d37-10e9-4450-a09a-e4911b17eecb
Role: Lead System Architect
Model: glm-5.4
Prompt: collab/dao-postgraphics/1796882000000-architect-postgraphics-v10-p1-p2-cross-review.prompt.md

Completed-GMT: 2026-12-10 06:25:25 GMT
Completed-Local: 2026-12-10 13:25:25 Asia/Ho_Chi_Minh (+07)

## 1. Verdict

**APPROVED WITH CONDITIONS.** All 11 Round-1 findings (5 BLOCKER + 6 MAJOR) are resolved. The remediation introduces one MAJOR regression (MAJOR-1), and the independent read found pre-existing ledger and test debt from the committed phases. Nothing is a BLOCKER.

This was a read-only source review: I took the orchestrator's suite counts as given and ran only `cljstyle check`. The follow-up plan is in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cached-wozniak.md`; no repo file was changed.

## 2. Findings

MAJOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1904` | **New regression in the diff.** The narrowed pre-submit rollback is order-dependent. (a) The first error of a frame clears `:pending-submission`; if it is a texture-request error the wipe is skipped (1911), and a later non-texture failure of the same frame matches nothing (`p` nil, 1884). (b) 1-mip clamp views are minted untracked (`texture-view-for` 863–880: cached and added to ledger `:child-views` before ack), and the wipe no longer drops `:texture-views`. Either leaves dead ids in `:pipeline-ids`, `:static-buffers`, `:geometry-cache`, `:sampler-ids` or `:texture-views`. Every later frame using them fails at submit with its own req id, which never wipes, so frames are rejected until device loss. `26311484` recovered via the full wipe. | Make the rollback order-independent: remember the failed frame's `:request-ids` until its submit settles and wipe the non-texture caches when any non-texture request fails. Track clamp-view creation as pending (ledger `:child-views` only on ack, removed on error). Add two recovery tests asserting the next frame presents: texture-write failure then sampler failure, and clamp-view failure.

MAJOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:421` | **Pre-existing in `26311484`, not in Round 1's list.** The §3.2.2 ledger never debits target-class textures. `allocate-target` adds color/depth to `:live` (285–287), but nothing removes them: `:wgpu/destroy-persistent-target` (421–428), lifecycle failure (1882), the rollback's `:target-pool {}` (1912) and `detach-xr-surface` (496). Each create/destroy cycle leaks non-evictable `live-bytes` until device loss. Under `:gpu-texture-budget-bytes` that ends in permanent `:wgpu/resource-budget-exceeded`. | Debit on the destroy ack, on lifecycle failure, and for pool entries dropped by rollback or XR detach (destroying their native resources too). Add a create→destroy bucket assertion.

MAJOR | `test/dao/postgraphics/wgpu_renderer_test.cljc:2554` | §7 Phase 2 assertions are still absent for paths this diff restructured: the writer-initiated unfenced drain (`dispatch-atlas-write-if-ready` 574–578, `promote-atlas-readers` 1423), both destroy-failure orders including `:awaiting-eviction :failed?` (1487, 1499, 2214), reservation release on detach, and the already-committed no-op. | Add: an unfenced frame reading an atlas, then a patch, drain and write; child-view-fail and parent-destroy-fail with bucket assertions; detach during `:awaiting-eviction`; duplicate committed patch as a no-op.

MINOR | `src/cljs/dao/postgraphics/web.cljs:220` | `:req/id (:submission-id @binding*)` is stale for the second and later frames of a tick, because `tick!` (321) resets `binding*` only after `step-until-blocked`. They carry frame 1's id. The facts also lack `:surface-epoch`. | Emit `frame-submitted` from the pending attempt's `:req-id` per step, or step one frame per iteration, and add `:surface-epoch`.

MINOR | `src/cljc/dao/postgraphics/mock_wgpu.cljc:477` | Host parity: the reference mock still emits a synthetic generic `:wgpu/ok` before the reconfigure for attach and resize. The Jolt dispatcher (`wgpu.jolt:457`) no longer does, per §2.1. | Drop the synthetic `ok` for the two controls.

MINOR | `tools/jolt-wgpu-build.sh:17` | No task builds a layout-2 image (production and demo builds use default features), and `wgpu_dispatch_check.jolt` is wired into no lane or doc. Three native-boundary BLOCKER fixes and the serialization MAJOR are guarded only by a hand-run script against a hand-built library. | Add a layout-2 image target and a bb task for the dispatch check; document both in build-n-test.md.

MINOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:6` | The portable core's cache key now needs the crypto profile. On Jolt, `dao.host.hash` is a load-time native gate (`jolt-crypto` plus qualified libcrypto; the library was built at 12:45 during the fix session) and is not listed as a prerequisite of `bb demo:postgraphics-mac`. The digest is recomputed per anonymous-image draw per frame (794, 834, 2084, 2091), the same O(payload) class as before. | Document the prerequisite, or use a bounded non-crypto key or memoize per `:resource/id`.

MINOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:652` | Pre-existing: patch mip/x/y/w/h/data-bytes are not validated before the revision is claimed. One bad patch fails natively and marks the whole atlas `:lost`. `:atlas/generation` has no upper bound. | Validate both in the portable core before claiming.

MINOR | `.jolt/cpcache/k1885010713.edn` | Commit hygiene: an untracked Jolt classpath cache from the 12:52 verification run (a sibling is already tracked). `cljstyle check` fails on 5 of 6 changed cljc/cljs files and on `wgpu.jolt`, so the pre-commit hook will rewrite them after verification. | Exclude the cache and ignore `.jolt/cpcache/`. Run `cljstyle fix` and re-run the lanes before committing.

MINOR | verification | Not run for the remediation: the CLJD lane; the Jolt J2 lane for `wgpu-renderer-test`; the layout-1 Jolt demo smoke (`demo:postgraphics-mac`, `demo:postgraphics-input-mac`, `demo:earth-moon-mac` now take the new `locking` wrappers). Remaining §7 assertions are also untested: two surfaces competing for freed bytes, a non-evictable render-target fixture, two-surface pinning, the `poll!` retry loop, and submit-triggered reconfigure racing resize. | Run these before declaring Phases 1–2 closed.

Out of scope, pre-v10: the uniform arena buffer is content-keyed (`wgpu_renderer.cljc:1333`), so each distinct frame payload allocates a GPU buffer that is never retired. The 1,000-frame §7 test counts only vertex buffers.

## 3. Confirmation

**Round-1 closure (all 11):**
- **Poll ack (B1):** Jolt now returns records plus a correlated `:wgpu/ok` after a blocking poll, so an empty drain delivers an event. A native timeout still maps to an error (`-5`).
- **Slot encoding (B2):** Attach writes a 40-byte v2 descriptor with the host slot; resize and detach use the slot-control form; slot reuse bumps the native epoch.
- **Dispatcher (M3):** One per-context reentrant monitor serializes poll and surface controls. Pre-drain records carry `:req/id nil`, the control's own reconfigure carries the request id, and detach includes `:surface-epoch`.
- **WebGPU completion (M4):** `onSubmittedWorkDone` emits `:wgpu/submission-completed`, gated on device state and epoch.
- **Atlas dimensions (B5):** Jolt reads `:w` and `:h`.
- **Atlas claim (B6):** Revision is validated, `next = expected + 1`, a committed duplicate is a no-op, and competing claims get `:target-revision-mismatch`.
- **Eviction reader (B7):** The `:eviction` admission token reserves the revision before suspension and transfers to the pending reader on resume.
- **Atlas creation failure (M8):** A created parent is quarantined until its destroy ack.
- **Texture promotion (M9):** Each texture is promoted by its own acknowledgments.
- **Bounded keys (M10):** Anonymous images key on a 32-byte digest.
- **Tests (M11):** The 1,000-frame/16-image test, the Rust distinct-mip readback and the conflicting-writer sequences are present and meaningful.

**Portability:** no `case` on sets, `:cljd` first in every new reader conditional, no heterogeneous `sort-by`. `dao.host.hash` exists on all hosts and the CLJS lane is green. CLJD and the Jolt renderer-test lane are unrun.

**Readiness:**
- **Commit:** not as-is. Fix MAJOR-1 in the same diff, apply the hygiene items, then commit.
- **Phase 3:** can start once MAJOR-2 and MAJOR-3 land and the unrun lanes are green, or if the owner explicitly defers them. Send an r3 verification round after that.
