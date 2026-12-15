Created-GMT: 2026-12-15 05:03:25 GMT
Created-Local: 2026-12-15 12:03:25 +07 (Indochina Time)
Coding-Agent: glm
Session-ID: not-applicable (interactive seat)

# Task: Postgraphics v11 — P0 Landing Completion & P1 (Seat Handoff from GLM)

Role: Lead Engineering Orchestrator

Implementers:
- Status-Event: 2026-12-15 12:03:25 +07 | Model: glm-5.3-flash | Status: reassigned | Rationale: owner-directed seat rotation to agy while the P0 landing gates were still in flight on shiva; merge/push/archive intentionally NOT performed by the glm seat
- Model: agy | Assigned: 2026-12-15 12:03:25 +07 | Status: active | Rationale: owner seat rotation ("hand back this seat to agy"); confirm the concrete agy model with `agy models` at seat start (claude lane at 98% per routing-status 2026-12-10; the prior-previous seat ran gemini-4-neon at 23%)

Coordinate finishing the P0 landing and P1 preparation in `/Users/sto/workspace/datomworld`.

Read first:
- `docs/design/dao.postgraphics.v11.md` (§8 P0 exit, §9 verification matrix)
- `docs/agents/roles/orchestrator.md`
- `docs/agents/team.md`
- `docs/agents/build-n-test.md`
- `docs/agents/routing-status.md`
- `docs/agents/delegate-invocation-reference.md`
- `orchestrator-logs/1797308866-glm-glm-5.3-flash-postgraphics-v11-p0-closeout.md` (the glm seat's log — historical claims; the authoritative record of this handoff's state)
- `orchestrator-logs/1797244774-agy-gemini-4-neon-postgraphics-v11-p0.md` (historical only; never append)

Every claim in this brief, in any prior orchestrator log, and in routing-status.md is something the outgoing seat believed at handoff time, not verified fact — re-derive tree state yourself from `git log`, `git status`, and the real diff before acting on any of it, as required by the Work log section.

## Handoff State Snapshot (verified by the glm seat at 12:03 +07 2026-12-15)

### 1. Main checkout (`/Users/sto/workspace/datomworld`)
- `master @ 0c0c96e4` (== `origin/master` at last fetch), clean of P0 scope. Pre-existing unrelated items (`r3-fix-wt`, `test/yang/call/depth_probe.edn`, `.jolt/cpcache/`, `mem/`, other seats' collab/orchestrator files) must never be staged or cleaned.

### 2. P0 work — COMMITTED AND PUSHED to origin (user authorization received 2026-12-15 ~11:40 +07)
- `feat/postgraphics-v11-p0-arch` @ `a8f3b1b3` — docs(design): dao.nao.wgpu.md device contract (420 lines; architect-reviewed APPROVED by qwen4-max, session `1f6dfee4-2465-47ca-acbc-8410a85cb493`, findings `1797254803504-architect-dao-nao-wgpu-spec-review.qwen4-max.findings.md` in the arch worktree).
- `feat/postgraphics-v11-p0-baseline` @ `cde4c26b` — fix(postgraphics): 18 files +1053/−662; glm-5.4 consensus READY (session `c51f1133-b5e4-45b3-881f-7ee9235daad2`, findings `1797304718808-reviewer-p0-fixes-triage-r2.glm-5.4.findings.md` in the baseline worktree; first dispatch died on API connection error and was recovered by session resume).
- `feat/postgraphics-v11-p0-bench` @ `2e80c81d` — bench(postgraphics): 81 files; glm-5.4 review READY (session `a3d4f648-62d7-4008-849a-df1aeeb80ed1`). NOTE: a pre-commit hook reformatted 4 bench `.cljc` files (+111 lines vs staged); kondo re-verified 0 errors/0 warnings post-hook.

### 3. Pre-merge gates — status at handoff
- GREEN: `bb test:sub dao.stream` tri-host precondition on BOTH tips (b1 rc=0 04:51:30Z: clj 634 / cljs 621 / cljd 557 tests, 0 failures; b2 rc=0 04:53:49Z). Track A docs whitespace lint exit 0.
- ESCALATED, IN FLIGHT: `bb test:changed` refused both branches (rc=2, wide change: `bb.edn` in b1's diff; nested bench configs matched in b2's) → full quick tri-host per build-n-test.md fail-closed rule. Running on shiva tmux session **`p0-gates3`** (started 00:00:53 UTC): split scheme — parallel clj+cljs chains in scratch clones `~/ci/datomworld-p0b1` (tip cde4c26b) and `~/ci/datomworld-p0b2` (tip 2e80c81d), cljd legs serialized via `flock ~/ci/.p0-dart.lock` (one Dart lane per host rule). Logs: `~/ci/logs/p0-gates-split/summary.txt` + per-lane `b{1,2}-{clj,cljs,cljd}.log`; DONE sentinel `~/ci/logs/p0-gates-split/DONE3`.
- **First duty: harvest these gates.** `ssh shiva.stigmergy.systems 'cat ~/ci/logs/p0-gates-split/summary.txt'`. Do NOT restart gates that are running or finished — harvest them. Leftover partial artifacts from superseded runs (`~/ci/logs/p0-gates-full/` without DONE2; `~/ci/logs/p0-gates/` b1/b2 changed+daostream suites) are history, not failures.

### 4. Landing plan (pre-verified, pending gate evidence)
- `git merge-tree --write-tree` dry runs are conflict-free for all three merges into `master@0c0c96e4`; `b663c49f..0c0c96e4` (master's advancement) has zero file overlap with all three branches.
- If (and only if) all six lane rc=0 in the split summary: in the main checkout — `git branch --show-current` hard gate = master, re-run `git status` against the snapshot above, `git merge --no-ff` arch → baseline → bench, verify each landed diff (workflow step 10), then `git push origin HEAD:master` after `git merge-base --is-ancestor` checks.
- If any lane is red: STOP, report to the user with the lane log path, no merge. Failure reproduction is a single-namespace local run per G0.

### 5. Archive wave (after a successful landing, per artifact lifecycle step 11)
- Per originating worktree, `docs(collab):` commits of that track's untracked `collab/dao-postgraphics/` set: baseline (1797244813249, 1797244834597, 1797244911540, 1797247031950, 1797249683562, 1797253866153, 1797270637869, 1797304718808, 1797308897000 prefixes), bench (1797249683562 … 1797270637869 prefixes), arch (1797244834597, 1797253866153, 1797254803504 prefixes); main tree: `orchestrator-logs/1797308866-*.md`, `collab/dao-postgraphics/1797308439533-orchestrator-postgraphics-v11-p0-handoff.prompt.md`, and this handoff prompt.
- Credential/identifier scan already performed by the glm seat: stage set clean except bench r3 log, whose incomplete username redaction the glm seat completed (`[REDACTED]nny` → `[REDACTED]`; surname "To" remains in 3 lines, consistent with the public git identity and 4,565 tracked files already containing `/Users/sto` — acceptable precedent). Run the ledger conflict-marker grep before committing; NEVER stage `.jolt/cpcache/`, `mem/`, or other seats' files; no `git add -A`.

## Open follow-ups (P2/P3, non-blocking for the landing)
- Architect ruling needed before P2 comparisons: `:spin` vs `:sleep` warm-p95 regime (B2 reviewer note).
- `dao.nao.wgpu.md`: 3 P2 clarifications + 4 P3 nits (qwen4-max findings) before P2 codec implementation.
- B1 open P3s: `earth_moon_mac.cljc:163` unclipped `m/project`; `:loading` no deadline; `finish-paint!` reject path untested; dead `resolve-backend-mode` arg / `gpu-available?`; triage-report attribution nit (`1797249683562-p0-worktree-triage.md:28` credits the orchestrator's demo runs to "the reviewer's live run").
- B2 non-blocking: restore explicit W2 end-to-end-unmeasured note; exclude untimed audit/GC rows from deadline-miss counts; archive `/tmp/p0-r5-flat-validation.jolt`; pre-r5 provenance wording.
- Unrun checks: `interaction-test` CLJS/CLJD lanes; occluded `--frames 1` exit-1 path (engineer-reported only); Flutter emulator/real-device presentation; nightly is the master backstop.

## NOT authorized / NOT done by the glm seat
- Worktree cleanup/deletion; P1 kickoff; the `:spin`/`:sleep` Architect ruling dispatch. Each needs explicit user instruction. The user's parting instruction to the glm seat was: finish-close = commits + gates + handoff; "stop orchestrating and hand back this seat to agy".

## Operational Constraints & Gotchas
- **Never commit, merge, push, rewrite history, or delete worktrees** without explicit user authorization (or an Architect sign-off covering exactly the signed-off work) per the coordination contract.
- **Never run full `bb test` locally**; suite-scale lanes belong on shiva/jupiter (this handoff's gate runs already comply).
- **Single Codex pool rule**: never run two Codex sessions concurrently on this host; keep implementer/reviewer across distinct model families.
- **CLJD proxy quirk**: unset proxy env vars for `bb src/dev/cljd_agg.clj` (see orchestrator.md for the exact `env -u` line).
- **Tracked waits only** for long dispatches; never foreground sleep chains; cancelling a wait never stops a remote tmux run — re-check, never restart.
- **Mac demo dylib** needs `JOLT_WGPU_LIBRARY=.../build/native/macos/jolt-wgpu/lib/demo/libjolt_wgpu.dylib`; headless sessions hit Metal occlusion (`-13`).

Required workflow:
- Follow `docs/agents/roles/orchestrator.md#workflow` in order.
- Create your own new session log at `orchestrator-logs/<unix-time-stamp>-<coding-agent>-<model>-<brief-description>.md`; never append to the glm or earlier logs.
- Verify with the harvested shiva gate summaries plus targeted local checks per `docs/agents/build-n-test.md`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: agy
Session-ID: not-applicable (interactive seat)

Then report delegated roles/models, prompts and session IDs, verified findings, test outcomes, unresolved risks, and whether the phase is ready to commit. Append the final handoff entry to your session's new log before responding, referencing the glm seat's log path (`orchestrator-logs/1797308866-glm-glm-5.3-flash-postgraphics-v11-p0-closeout.md`) when continuing this work.
