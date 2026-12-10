Created-GMT: 2026-12-10 07:15:07 GMT
Created-Local: 2026-12-10 14:15:07 +07
Coding-Agent: glm
Session-ID: e35f7d37-10e9-4450-a09a-e4911b17eecb
Role: Lead System Architect
Model: glm-5.4
Prompt: collab/dao-postgraphics/1796886000000-architect-postgraphics-v10-p1-p2-cross-review-r2.prompt.md

Completed-GMT: 2026-12-10 07:14:27 GMT
Completed-Local: 2026-12-10 14:14:27 Asia/Ho_Chi_Minh (+07)

## 1. Verdict

**APPROVED WITH CONDITIONS.** GLM MAJOR-1..3 and Codex MAJOR-1 are closed by code and tests. Codex MAJOR-2 is closed by code and by inspection only, because its Dart arm has not executed. No BLOCKER or MAJOR remains.

**Commit is authorized now, and Phase 3 may start now.** One condition applies (C1, below) and gates the Phase 3 review, not the commit.

This was a read-only source review. I took the orchestrator's suite counts as given and re-ran only `git diff --check` and `cljstyle check` on all 10 files, both exit 0. The follow-up list is in `/Users/sto/.claude-glm/plans/read-users-sto-workspace-datomworld-coll-cached-wozniak.md`.

## 2. Findings

MAJOR: none.

**Condition C1** | (verification) | No `.cljc` change from either round has executed on ClojureDart: the lane failed in `cljd.compiler/mk-live-analyzer-info` on a pub.dev TLS error. Tri-host portability therefore holds by inspection plus two of three hosts, and the "run the binary fixtures on ClojureDart" half of Codex MAJOR-2 is still owed. | Run `dao.postgraphics` on the Dart lane on a host that can reach pub.dev or has a warm pub cache, and fix any Dart-only fallout before Phase 3 leaves for review. If no host can run it, the owner should waive it explicitly.

MINOR | `src/cljc/dao/postgraphics/wgpu_renderer.cljc:1510` | `quarantine-destroy-batch-tex` can strand ledger bytes. It emits the parent destroy in the same batch as the view destroys, and on any error it drops the `:evicting-resources` entry (1591) while the ledger entry stays quarantined. `:wgpu/destroy-persistent-target` (441) and `detach-xr-surface` (507) call it for targets whose creation is still in flight, without the `:drop-on-settle?` routing used at 1997 and 2074. If a view was never created, its destroy returns `-2`, the parent destroy still succeeds, and the bytes are never debited. This path is untested. LRU eviction itself keeps the §3.2.2 child-first gating. | Route in-flight targets through `:drop-on-settle?` at both call sites, and add a `:destroying-batch` failure-order test.

MINOR | `tools/jolt-wgpu-build.sh:61` | The `exports.darwin` fix is correct and necessary: `build.rs:8` links the production macOS cdylib with `-exported_symbols_list`, so the four Phase 1–2 symbols were hidden in every production image until now. The counts are stale, though. Still saying 18/22: `tools/jolt-wgpu-build.sh:19,61`, `bb.edn:7`, `native/jolt-wgpu/README.md:3-5,95`, `probes/win32_demo.rs:1`, `probes/android/README.md:25`, `tools/earth-moon-app/main.c:2`. | Update to 22 ABI symbols / 26 total and record the additive ABI extension.

MINOR | `tools/jolt-wgpu-build.sh:17` | Carried from round 1, unaddressed: there is still no layout-2 image target, and `wgpu_dispatch_check.jolt` is in no lane or doc. The jolt-crypto load prerequisite is still undocumented for `bb demo:postgraphics-mac`. The mock's layout-1 path still emits `[ok reconfigured]` where the Jolt dispatcher emits `[reconfigured]` (`mock_wgpu.cljc:480`). | Add a layout-2 target and a bb task for the fixture before Phase 3's Jolt verification; document the prerequisite; align layout-1.

MINOR | `test/dao/postgraphics/wgpu_renderer_test.cljc:2555` | No compressed atlas or region case covers the new block-alignment validation (`wgpu_renderer.cljc:678`) or the mock's `:bytes-per-block` fix (`mock_wgpu.cljc:315`), which returned nil on every compressed region write before this round. The `poll!` retry loop and submit-triggered reconfigure racing resize are also still unasserted. | Add a BC7 atlas patch through the mock plus a compressed rejection case.

MINOR | (verification) | Not executed for the remediation: the layout-1 Jolt demo smoke with the production/demo library. `demo:postgraphics-mac`, `demo:postgraphics-input-mac` and `demo:earth-moon-mac` use the direct `submit!`/`attach!` entry points that are now wrapped in `locking`. | Run one demo smoke before or right after commit.

## 3. Confirmation

- **GLM MAJOR-1 (rollback): closed.** `:failed-frames` makes the wipe order-independent (2105–2124). `wipe-non-texture-caches` restores `:texture-views`. Clamp views are pending-tracked and enter the ledger only on ack (905–923, 1676–1693). Two new tests assert that the next frame presents.
- **GLM MAJOR-2 (ledger debits): closed.** Persistent destroy, lifecycle failure, pool rollback and XR detach all debit now (441, 507, 2070–2078, 1992–2001). A new test asserts create→destroy→reuse within budget.
- **GLM MAJOR-3: closed.** All four requested assertion groups are present and non-vacuous: writer-initiated unfenced drain, both destroy failure orders, detach during eviction with duplicate patch, and two-surface competition against a non-evictable target.
- **Codex MAJOR-1 (web correlation): closed.** The positive id and `:surface-epoch` are captured before submit (`web.cljs:218`). `tick!` resets `binding*` per step. The terminal's sync `:req-id` now matches the attempt's id (`terminal.cljc:261`). That terminal change reaches only sync bindings (web, Flutter); async bindings are unaffected. Multi-frame tick tests pass.
- **Codex MAJOR-2 (binary fixture): closed in code, not in execution.** The `:cljd`-first Dart `ByteData` arm and the `:jolt` Scheme arm read correctly. The Jolt binary tests ran green; the Dart arm did not run (C1).
- **Also closed from round 1:** atlas patch validation before the claim, `:atlas/generation` bound, cache artifact removed, cljstyle clean.
- **Portability:** no `case` on sets, every new reader conditional is `:cljd`-first, sort keys are homogeneous, and `dao.host.hash` exists on all hosts. Green by execution on JVM (302 tests), CLJS (356 tests, 18 namespaces), Jolt (124 tests, 4 namespaces) and Rust (67 tests in each of three profiles, exports 22/26). Dart is the only host not executed.
- **Authorization:** commit the Phase 1–2 remediation on `feat/postgraphics-v10-phase2` now, and start Phase 3 now. C1 must be green, or waived by the owner, before the Phase 3 review.
