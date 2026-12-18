# Orchestrator Handoff Prompt: `dao.postgraphics` v11 — P1 Landing & Phase P2 Execution (`zcode` GLM Seat)

Take over the **Lead Engineering Orchestrator** seat (`docs/agents/roles/orchestrator.md`) from the `agy` (`gemini-4-neon`) seat for `docs/design/dao.postgraphics.v11.md`.

Do **not** append to the outgoing seat's log. Create your own new orchestrator log first:
`orchestrator-logs/<unix-ts>-glm-<model>-postgraphics-v11-p1-landing-p2.md`.

---

## 1. Read-First Files
1. `docs/design/dao.postgraphics.v11.md` (master plan §§1–9)
2. `docs/design/dao.nao.wgpu.md` (Layer 3 spec, already updated with Track 3 P2/P3 polish merged at `81c9a588`)
3. `docs/agents/roles/orchestrator.md`
4. `docs/agents/team.md`
5. `docs/agents/delegate-invocation-reference.md`
6. `docs/agents/build-n-test.md`
7. `orchestrator-logs/1797351782-agy-gemini-4-neon-postgraphics-v11-p1-landing-p2.md` (outgoing seat log — context only)
8. `collab/dao-postgraphics/1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md` (authoritative `:spin` / `:sleep` + boundary-successor Rulings 1–3)

---

## 2. Exact Repository & Branch State (`2026-12-15T23:34+07`)
- **Main checkout (`/Users/sto/workspace/datomworld`)**: on `master` @ `81c9a588` (`== origin/master`).
  - Phase **P0** is 100% landed, archived, and worktrees removed.
  - **Track 3** (`feat/postgraphics-v11-nao-wgpu-p2-polish`) is merged (`81c9a588`), archived (`8876ac08`), and worktree `/Users/sto/workspace/datomworld-pg-v11-p1-spec` removed.
  - Pre-existing unrelated dirty items on `master` (NEVER stage or touch): `r3-fix-wt`, `test/yang/call/depth_probe.edn`, `.jolt/cpcache/`, `mem/`, `collab/dao-space/*`, `collab/general/*`, `orchestrator-logs/1797239696-*`.
- **Track 2 / Phase P1 (`feat/postgraphics-v11-p1-shaders`)**:
  - Worktree: `/Users/sto/workspace/datomworld-pg-v11-p1-shaders`, committed & pushed @ `dd193013` (31 files, `+3440/-2`).
  - Conflict-free `git merge-tree --write-tree master dd193013` verified against `81c9a588`.
  - Cross-family `qwen4-max` R3 review rated `READY`; post-edit `M1` fix + post-commit `cljstyle check`, `clj -M:kondo --lint` (`0/0`), and `clj -M:test -n dao.postgraphics.p1-shaders-test` (`7 tests, 54 assertions, 0 failures`) passed.
  - User already spot-checked both Chrome WebGPU (`bb demo:p1-shaders`) and macOS Metal (`bb demo:p1-shaders-mac`) demos and replied `"authorized"`.
  - 18 untracked `collab/dao-postgraphics/` files remain in `/Users/sto/workspace/datomworld-pg-v11-p1-shaders` to archive after P1 merges onto `master`.
- **Active P2 worktrees branched from `master` (`81c9a588`)**:
  - `/Users/sto/workspace/datomworld-pg-v11-p2-custody` (`feat/postgraphics-v11-p2-custody`)
  - `/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling` (`feat/postgraphics-v11-p2-bench-ruling`)

### Standing User Rules & Constraints
- **Phase-Exit Visual Demo**: Deliver a runnable visual spot-check demo at the completion of each remaining phase (P2–P4) with exact launch instructions.
- **Worktree Cleanup**: Once a branch/worktree is merged into `master` (and its `collab/dao-postgraphics/` archive is committed and pushed), remove its local worktree (`git worktree remove <path>`). Never touch pre-v11 worktrees.
- **Suite Gates**: Never run full `bb test` locally (run suite-scale gates on `shiva.stigmergy.systems`).
- **Delegate Pool**: Never run two local Codex (`gpt-6.2-sol`) processes concurrently (`team.md` single-pool rule).
- **Commits**: Never include `Co-Authored-By:` in any commit message.
- **Conflict-Marker Check**: Use `grep -En '^(<<<<<<< |=======$|>>>>>>> )'` (so `.patch` `====` lines do not false-trigger).
- **CLJD Proxy Workaround**: Always unset proxy env vars (`env -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY -u http_proxy -u https_proxy -u all_proxy NO_PROXY=localhost,127.0.0.1,::1 no_proxy=localhost,127.0.0.1,::1`) before `bb src/dev/cljd_agg.clj` or `bb test:cljd`.

---

## 3. First Duty: Harvest `shiva` Pre-Merge Gates (`p1-gates`) & Land P1
On `shiva.stigmergy.systems`:
- Detached tmux session: `p1-gates` (script `~/ci/p1-gates.sh`, clone `~/ci/datomworld-p1` @ `dd193013`)
- Logs dir: `~/ci/logs/p1-gates/` (`summary.txt`, `DONE` sentinel)
- Status at handoff (`1797352448`): `TMUX_RUNNING`, `DONE_NOT_YET`, `tip=dd193013`, `antlr_rc=0`, `npm_rc=0`, `peer_rc=0` (currently executing `dao_stream` -> `test:changed` -> auto-escalated `clj` / `cljs` / `cljd` on `rc=2` -> `cargo test --locked --features test-readback,test-panic`).

**Rules**:
1. **Never restart a gate that is in flight or finished.** Wait until `~/ci/logs/p1-gates/DONE` exists, then read `~/ci/logs/p1-gates/summary.txt`.
2. **If and only if all required lanes are `0`** (`dao_stream_rc=0`, and either `test_changed_rc=0` or `clj_rc=0`, `cljs_rc=0`, `cljd_rc=0`, plus `cargo_rc=0`):
   - In `/Users/sto/workspace/datomworld`, verify `git branch --show-current` is `master` and clean of P1 files, then run:
     `git merge --no-ff feat/postgraphics-v11-p1-shaders -m "Merge branch 'feat/postgraphics-v11-p1-shaders' (P1 shared WGSL shaders and visual demos)"`
   - Verify `git show --stat HEAD` (31 files, `+3440/-2`) and `git merge-base --is-ancestor origin/master HEAD`.
   - Push `git push origin HEAD:master`.
   - In `/Users/sto/workspace/datomworld-pg-v11-p1-shaders`, conflict-marker check and archive the exact 18 `collab/dao-postgraphics/` files:
     - `collab/dao-postgraphics/1797321046236-graphics-engineer-p1-shared-shaders.findings.md`
     - `collab/dao-postgraphics/1797321046236-graphics-engineer-p1-shared-shaders.gpt-6.2-sol.stdout.log`
     - `collab/dao-postgraphics/1797321046236-graphics-engineer-p1-shared-shaders.prompt.md`
     - `collab/dao-postgraphics/1797322310506-reviewer-p1-shared-shaders.prompt.md`
     - `collab/dao-postgraphics/1797322310506-reviewer-p1-shared-shaders.qwen4-max.findings.md`
     - `collab/dao-postgraphics/1797322310506-reviewer-p1-shared-shaders.qwen4-max.stdout.log`
     - `collab/dao-postgraphics/1797323031596-graphics-engineer-p1-shared-shaders-r2.gpt-6.2-sol.stdout.log`
     - `collab/dao-postgraphics/1797323031596-graphics-engineer-p1-shared-shaders-r2.prompt.md`
     - `collab/dao-postgraphics/1797325102381-graphics-engineer-p1-shared-shaders-r2-resume.gpt-6.2-sol.stdout.log`
     - `collab/dao-postgraphics/1797325102381-graphics-engineer-p1-shared-shaders-r2-resume.prompt.md`
     - `collab/dao-postgraphics/1797325965561-reviewer-p1-shared-shaders-r2.prompt.md`
     - `collab/dao-postgraphics/1797325965561-reviewer-p1-shared-shaders-r2.qwen4-max.findings.md`
     - `collab/dao-postgraphics/1797325965561-reviewer-p1-shared-shaders-r2.qwen4-max.stdout.log`
     - `collab/dao-postgraphics/1797334473605-graphics-engineer-p1-shared-shaders-r3.gpt-6.2-sol.stdout.log`
     - `collab/dao-postgraphics/1797334473605-graphics-engineer-p1-shared-shaders-r3.prompt.md`
     - `collab/dao-postgraphics/1797335321018-reviewer-p1-shared-shaders-r3.prompt.md`
     - `collab/dao-postgraphics/1797335321018-reviewer-p1-shared-shaders-r3.qwen4-max.findings.md`
     - `collab/dao-postgraphics/1797335321018-reviewer-p1-shared-shaders-r3.qwen4-max.stdout.log`
     Commit `docs(collab): archive postgraphics v11 P1 shared shaders artifacts`, push `origin HEAD:feat/postgraphics-v11-p1-shaders`, verify `git status --short` is empty, then `git worktree remove /Users/sto/workspace/datomworld-pg-v11-p1-shaders`.
3. **If any lane fails**: Do NOT merge. Report the failing lane and log path under `~/ci/logs/p1-gates/` to the user.

---

## 4. In-Flight Local Phase P2 Delegates (Monitor, Do Not Restart While Running)
Three non-overlapping P2 tracks are currently running locally (`task-1271` timer watch was cancelled, leaving processes alive):

1. **Track P2-0 — Architect Blueprint (`qwen4-max`, read-only)**
   - **PID**: `97658` | **Session ID**: `90277156-1930-4BE4-9435-96E7F492262C`
   - **CWD**: `/Users/sto/workspace/datomworld`
   - **Prompt**: `collab/dao-postgraphics/1797352138-architect-p2-blueprint.prompt.md`
   - **Stdout Log**: `collab/dao-postgraphics/1797352138-architect-p2-blueprint.qwen4-max.stdout.log` (buffered until exit)
   - **When finished**: Save its blueprint to `collab/dao-postgraphics/1797352138-architect-p2-blueprint.qwen4-max.findings.md` (if interrupted before completion, resume with `qwen --resume 90277156-1930-4BE4-9435-96E7F492262C` or inspect partial session state).

2. **Track P2-B — Layer 3 Pure `dao.nao.wgpu.*` (`gpt-6.2-sol`)**
   - **PID**: `97673` | **Codex Thread ID**: `01a27a8a-4169-7831-9fca-8524b666c57c`
   - **Worktree**: `/Users/sto/workspace/datomworld-pg-v11-p2-custody` (`feat/postgraphics-v11-p2-custody`)
   - **Prompt**: `collab/dao-postgraphics/1797352138-engineer-p2-custody.prompt.md`
   - **Findings Target**: `collab/dao-postgraphics/1797352138-engineer-p2-custody.findings.md`
   - **Live JSON Log**: `collab/dao-postgraphics/1797352138-engineer-p2-custody.gpt-6.2-sol.stdout.log` (already wrote `src/cljc/dao/nao/wgpu/{word,schema}.cljc`)
   - **Resume if needed**: `codex exec resume 01a27a8a-4169-7831-9fca-8524b666c57c --json -` (remember: max 1 local Codex at a time).
   - **Cross-family review on completion**: `qwen4-max` or a fresh review subagent/process (NOT OpenAI). Pay special attention to its Packet E BLAKE3 digest audit!

3. **Track P2-Pre — Benchmark Pacing Ruling + Jolt Sparse UI `:spin` (`glm-5.4`)**
   - **PID**: `97766` | **Session ID**: `1136223C-A295-4BE0-B803-597B534E73DB`
   - **Worktree**: `/Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling` (`feat/postgraphics-v11-p2-bench-ruling`)
   - **Prompt**: `collab/dao-postgraphics/1797352138-engineer-p2-bench-ruling.prompt.md`
   - **Findings Target**: `collab/dao-postgraphics/1797352138-engineer-p2-bench-ruling.findings.md`
   - **Live progress**: `ps -p 97766` + `~/.claude-glm/projects/-Users-sto-workspace-datomworld-pg-v11-p2-bench-ruling/1136223C-A295-4BE0-B803-597B534E73DB.jsonl` (stdout log buffers until exit).
   - **Cross-family review on completion**: `qwen4-max` or `gpt-6.2-sol` (NOT GLM).

---

## 5. Next Steps After Harvesting P1, P2-0, P2-B, and P2-Pre
1. Land P1 onto `master` (`shiva` green) and clean up `/Users/sto/workspace/datomworld-pg-v11-p1-shaders`.
2. Run cross-family reviews on P2-B (`qwen4-max`) and P2-Pre (`qwen4-max` or `gpt-6.2-sol`), resolve any findings, run `shiva` gates, merge to `master`, archive, and clean up their worktrees (or ask user before landing if protocol requires — check `orchestrator.md`).
3. Execute P2 Waves **A**, **C**, and **D** from P2-0's blueprint in disjoint parallel worktrees branched off updated `master` (containing P1 shaders + P2-B `dao.nao.wgpu.*`):
   - **Wave A**: Layer 1 `dao.postgraphics` profiles + `dao.gui.compiler` World emission (keeping v10 CLJS `lowering.cljc` untouched & buildable until P3 sign-off).
   - **Wave C**: Layer 2 `yang.postgraphics` catalog, static stages, 4 sibling compilers (`ui`, `scene`, `post`, `composite/blit`), cadence composer, and `dao.nao.wgpu.stream` manifest handoff.
   - **Wave D**: Chrome thin executor candidate, `web/canvas.cljs` + `flutter.cljd` / `flutter/canvas.cljd` peer migration, custom material contract, P2 Sparse UI + Game `:spin` admission benchmarks, and a runnable P2 Chrome visual spot-check demo (`bb demo:p2-*`) for the user before Phase P2 sign-off.
