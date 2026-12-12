# Orchestrator Handoff — `dao.postgraphics` v10 Track (Phase 4 Verification/Review -> Phase 5)

**Handoff Timestamp:** 2026-12-10 22:05 +07 (`15:05 GMT`)
**Outgoing Orchestrator:** `agy` (`b940ecf0-29da-4bba-84e1-f3d760f060a9`) — handing off due to low credits / `agy` `pro` 429 quota exhaustion (resets in ~61h).
**Incoming Orchestrator Role:** `docs/agents/roles/orchestrator.md`
**Master Architecture Spec:** `docs/design/dao.postgraphics.v10.md` (§5 Phase 4 & §6 Phase 5 & §7 Verification Matrix)
**Orchestrator Work Log:** `orchestrator-logs/1796880694-agy-gemini-4-neon-postgraphics-v10.md`

---

## 1. Current Repository & Worktree State

| Tree / Branch | Location | HEAD | Status |
| --- | --- | --- | --- |
| `master` | `/Users/sto/workspace/datomworld` | `807bbf6f` | **Keep untouched.** Phases 1–2 merged here per user (`merged into master and cleanup`). Holds user-staged `collab/dao-postgraphics/` (19 earlier files) plus untracked `collab/dao-postgraphics/*` Phase 3–4 files, `orchestrator-logs/1796880694-agy-gemini-4-neon-postgraphics-v10.md`, and unrelated pre-existing local files (`r3-fix-wt`, `test/yang/call/depth_probe.edn`, `.claude/settings.local.json`, `collab/general/1796525000000-architect-nightly-floor-and-i32-family.prompt.md`, `mem/content.jing`, `mem/lock`). Do **not** commit or modify `master` unless the user explicitly directs it. |
| `feat/postgraphics-v10-phase3` | `/Users/sto/workspace/wt-postgraphics-v10-p3` | `f244bfb0` | **Done & Pushed (`origin/feat/postgraphics-v10-phase3`).** `glm-5.4` Round-3 `APPROVED WITH CONDITIONS`; Condition C1 cleared on `jupiter.stigmergy.systems` (`bb test:sub:cljd dao.postgraphics` -> `17` namespaces, `325` tests, `0` failures, `121 s`, log `/home/sto/ci/logs/v10-p3-cljd-20261210-085826`). |
| `feat/postgraphics-v10-phase4` | `/Users/sto/workspace/wt-postgraphics-v10-p4` | `f244bfb0` (base) | **Active Phase 4 implementation (uncommitted, 21 files modified, `+1891/-167`)** + `?? .jolt/cpcache/k1392141558.edn` (do NOT stage cpcache). `mise` already trusted. |
| `feat/postgraphics-v10-phase5` | *(not created yet)* | — | Create `/Users/sto/workspace/wt-postgraphics-v10-p5` stacked on committed `feat/postgraphics-v10-phase4` after Phase 4 passes review, commit/push, and `jupiter` `cljd` gate. |

---

## 2. Modified Files in `/Users/sto/workspace/wt-postgraphics-v10-p4`

Phase 4 engineering brief: `collab/dao-postgraphics/1796912000000-graphics-engineer-postgraphics-v10-phase4.prompt.md`.
`V10 Phase 4 Engineer` (`agy` `pro`, `c0b06f42-77db-4e82-8b7e-f11fd7dfe0f3`) completed edits across these 21 files before `429 RESOURCE_EXHAUSTED` hit after finishing:
- `native/jolt-wgpu/src/ui.wgsl` (`-18` / `+...` delta, 18 lines changed)
- `native/jolt-wgpu/probes/headless_readback.rs` (`+249`)
- `src/cljc/dao/postgraphics/font.cljc` (`+468` total diff lines)
- `src/cljc/dao/postgraphics/lowering.cljc` (`96` diff lines)
- `src/cljc/dao/postgraphics/math.cljc` (`+21`)
- `src/cljc/dao/postgraphics/mock_wgpu.cljc` (`2` diff lines)
- `src/cljc/dao/postgraphics/validation.cljc` (`124` diff lines)
- `src/cljc/dao/postgraphics/wgpu_renderer.cljc` (`198` diff lines)
- `src/cljd/dao/postgraphics/flutter.cljd` (`103` diff lines)
- `src/cljs/dao/postgraphics/web/canvas.cljs` (`62` diff lines)
- `src/cljs/dao/postgraphics/web/gpu/draw.cljs` (`66` diff lines)
- `src/cljs/dao/postgraphics/web/gpu/resources.cljs` (`37` diff lines)
- `src/cljs/dao/postgraphics/web/pipeline.cljs` (`8` diff lines)
- `src/cljs/dao/postgraphics/web/wgsl.cljs` (`+66`)
- `test/dao/postgraphics/flutter_test.cljd` (`35` diff lines)
- `test/dao/postgraphics/font_test.cljc` (`138` diff lines)
- `test/dao/postgraphics/lowering_test.cljc` (`+62`)
- `test/dao/postgraphics/web/canvas_test.cljs` (`+51`)
- `test/dao/postgraphics/web/gpu_test.cljs` (`34` diff lines)
- `test/dao/postgraphics/web_test.cljs` (`23` diff lines)
- `test/dao/postgraphics/wgpu_renderer_test.cljc` (`+197`)

*(Review the diff carefully yourself and via the Lead System Architect — these edits have only partially been verified so far!)*

---

## 3. Verification Already Completed vs Remaining in Phase 4

**Already verified on current uncommitted `wt-postgraphics-v10-p4`:**
- `git diff --check`: exit `0`
- `cljstyle check src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/cljd/dao/postgraphics src/jolt/dao/postgraphics test/dao/postgraphics`: exit `0`
- `clj -M:kondo --lint src/cljc/dao/postgraphics src/cljs/dao/postgraphics src/cljd/dao/postgraphics test/dao/postgraphics`: `0` errors in `.cljc`/`.cljs` (`flutter.cljd` has 10 expected pre-existing cljd-macro unresolved symbol diagnostics + 7 warnings)
- `bb deps:npm`: completed in `wt-postgraphics-v10-p4`
- `bb test:sub:clj dao.postgraphics`: **`14` namespaces, `318` tests, `0` failures, `51 s`, `pass`**

**Still needed before Architect Review:**
1. Finish `bb test:sub:cljs dao.postgraphics` in `/Users/sto/workspace/wt-postgraphics-v10-p4` (it was started and cleanly cancelled at handoff).
2. Run Metal GPU & ABI probe using `bash`:
   ```bash
   export PATH="$HOME/.local/share/mise/shims:$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:$PATH"
   cd /Users/sto/workspace/wt-postgraphics-v10-p4
   bash ./tools/jolt-wgpu-build.sh probe --layout-2
   ```
   *(Note: `./tools/jolt-wgpu-build.sh` lacks executable bit locally -> `permission denied` if invoked without `bash`.)*
3. Run Jolt `wgpu_dispatch_check.jolt` and Jolt `dao.postgraphics.*` tests (`jolt` binary / `bb` task — inspect how `wt-postgraphics-v10-p3` ran it or run `jolt` directly per `docs/agents/build-n-test.md` and `orchestrator-logs/1796880694-agy-gemini-4-neon-postgraphics-v10.md`).

---

## 4. Provider Routing, Remote Dart (`cljd`), and Review Continuity

- **Model Routing (`docs/agents/routing-status.md`, `docs/agents/delegate-invocation-reference.md`):**
  - Do **NOT** use `agy` `pro` (`429 RESOURCE_EXHAUSTED`, ~61h reset).
  - **Implementer / Fixer:** Use `codex exec -m gpt-6.2-sol ...` (reset completed around 15:05 +07).
  - **Independent Cross-Family Lead System Architect:** Keep **`glm-5.4`**, resuming **Session-ID `e35f7d37-10e9-4450-a09a-e4911b17eecb`** with `--permission-mode plan` and `--allowed-tools` per `docs/agents/delegate-invocation-reference.md` (`Read,Grep,Glob,Bash(git diff*),Bash(git status*),Bash(git log*),Bash(cljstyle*)`). That preserves full cross-family context across Phases 2, 3, and 4!
  - *(Note: if the incoming Orchestrator itself is `codex`, pair with `glm-5.4` for Architect review; if `glm` is Orchestrator, pair with `codex` for implementation/review so implementer and Architect remain cross-family.)*
- **Non-blocking Phase 3 MINORs to keep in mind across Phases 4–5:**
  - See `collab/dao-postgraphics/1796910300000-architect-postgraphics-v10-phase3-review-r3.glm-5.4.findings.md` (minor follow-ups: spec sync in `dao.postgraphics.v10.md` where needed, bounded vertex/dash budget / `:dash-piece-limit-exceeded` stall check, dynamic uniform buffer retirement, local clip tessellation in `wgpu_renderer.cljc`, real-browser WebGPU smoke check note).
- **Remote Dart (`cljd`) Verification (Option A Authorized):**
  - Local `cljd` fails in sandboxed runs due to TLS `CERTIFICATE_VERIFY_FAILED` against `pub.dev` / `pub.flutter-io.cn`.
  - User previously authorized **Option A**: push feature branch `feat/postgraphics-v10-phase4` (and later `phase5`) to `origin` after Architect approval, and run `bb test:sub:cljd dao.postgraphics` on `jupiter.stigmergy.systems` in scratch clone `~/ci/datomworld-v10-cljd` (checking load first via `ssh` `uptime`, saving logs under `~/ci/logs/`). **Never push `master`.**

---

## 5. Immediate Next Steps for Incoming Orchestrator

1. Run the remaining local Phase 4 checks in `/Users/sto/workspace/wt-postgraphics-v10-p4`:
   - `bb test:sub:cljs dao.postgraphics`
   - `bash ./tools/jolt-wgpu-build.sh probe --layout-2` (confirm Metal `layout_two_phase4_readback` passes + 22/26 exports)
   - Jolt `wgpu_dispatch_check.jolt` + Jolt `dao.postgraphics.*` tests (`binary`, `path`, `lowering`, `terminal`, `terminal-async-accounting`, `wgpu-renderer`, `wgsl`).
2. Fix any failures via `codex exec -m gpt-6.2-sol` (cross-check §5.1, §5.2, and §7 Phase 4 matrix in `docs/design/dao.postgraphics.v10.md`), then re-run `git diff --check`, scoped `cljstyle check`, `clj -M:kondo`, JVM, CLJS, Metal probe, and Jolt.
3. Write the Phase 4 Lead System Architect review prompt under `collab/dao-postgraphics/` and invoke `glm-5.4` (resume `e35f7d37-10e9-4450-a09a-e4911b17eecb`). Promote findings to `collab/dao-postgraphics/`, resolve all BLOCKER/MAJOR findings via `codex`, re-verify locally, and iterate until `APPROVED` (or `APPROVED WITH CONDITIONS` for remote `cljd`).
4. Commit `feat/postgraphics-v10-phase4` (stage only tracked/intended files; exclude `.jolt/cpcache/`), push `origin/feat/postgraphics-v10-phase4`, run `bb test:sub:cljd dao.postgraphics` on `jupiter.stigmergy.systems` (`~/ci/datomworld-v10-cljd`), and record results in `orchestrator-logs/`.
5. Stack `/Users/sto/workspace/wt-postgraphics-v10-p5` (`feat/postgraphics-v10-phase5`) on `feat/postgraphics-v10-phase4`, implement **Phase 5 (§6 & §7)** (`mesh_unlit.wgsl`, builtin `kind 3` with zero static `@group(2)` reference, `kind 2` lit with zero-light dummy & negotiated alignment/bounds, `kind 22` `cascades.wgsl` shadowed mesh + untextured/unlit rejection, `mock_wgpu.cljc` storage limit checks, 4× MSAA resolve + 2D/text parity, Metal + CLJ + CLJS + Jolt + remote `cljd` + `glm-5.4` review), and deliver the final track report.
