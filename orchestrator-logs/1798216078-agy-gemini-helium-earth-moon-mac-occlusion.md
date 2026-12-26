# Orchestrator Session Log — earth-moon-mac Persistent occlusion refusals

## 2026-12-25 23:27:58 +07 — Session start and state derivation
Completed-GMT: 2026-12-25 16:27:58 GMT
Coding-Agent: agy
Session-ID: not-applicable (interactive seat)
Tree: master@2bf1cbc40, uncommitted changes: pre-existing untracked files and `D r3-fix-wt` (untouched)
Done: Read `docs/agents/roles/orchestrator.md`, `demo/earth_moon_mac.jolt`, `src/jolt/datomworld/demo/earth_moon_desktop.jolt`, `src/jolt/datomworld/demo/earth_moon_host.jolt`, `src/jolt/datomworld/demo/earth_moon_batch.jolt`, `src/cljc/datomworld/demo/earth_moon_session.cljc`, `src/cljc/datomworld/demo/windowed_refusals.cljc`, `test/datomworld/demo/windowed_refusals_test.cljc`, `test/datomworld/demo/earth_moon_host_test.jolt`, `docs/agents/routing-status.md`, and `collab/dao-postgraphics/1798190000000-reviewer-mac-demo-occlusion-confirm.gemini-4-neon-high.findings.md`. Checked `git branch --show-current` (`master`), `git log -n 10 --oneline`, and `git worktree list` (22 worktrees total: 1 main master + 21 other seats'/tracks' — all reported, none removed).
Decisions: Wait for local repro `bb demo:earth-moon-mac --frames 3 --auto-close` (task-28) before finalizing the root-cause contract and routing.
Verification: `bb demo:earth-moon-mac --frames 3 --auto-close` in flight (task-28). `which bb agy codex qwen` all present locally.
Delegates: none
Next: Analyze task-28 output, define exact fix contract (separation of total `:occluded` count vs consecutive `:occluded-skips`, resetting on `:presented`, and cap aligned with interactive/pre-U7 semantics or architect ruling if needed), route implementation and independent cross-family review.

## 2026-12-25 23:35:38 +07 — Fix implemented, verified, and reviewed (READY-WITH-NITS, P2 fixed)
Completed-GMT: 2026-12-25 16:35:38 GMT
Coding-Agent: agy
Session-ID: not-applicable (interactive seat)
Tree: fix/mac-occlusion-consecutive-cap@2bf1cbc40 (worktree `/Users/sto/workspace/datomworld-mac-occlusion-fix`), uncommitted changes: `src/jolt/datomworld/demo/earth_moon_batch.jolt`, `test/datomworld/demo/earth_moon_batch_test.jolt` (plus untracked `collab/dao-postgraphics/1798216229000-reviewer-mac-occlusion-consecutive-cap.*`)
Done:
- Reproduced the exact user crash locally via `bb demo:earth-moon-mac --frames 3 --auto-close` (`Unhandled exception: Persistent occlusion refusals`, `{:operation :earth-moon/render, :id 54}`).
- Fixed `src/jolt/datomworld/demo/earth_moon_batch.jolt`: defined `max-consecutive-occlusion-skips 10000` (matching pre-U7 `d47a6bf86:demo/earth_moon_mac.jolt:87`), separated consecutive `:occluded-skips` from cumulative `:occluded`, checked the cap against `:occluded-skips`, enriched thrown `ex-data` with `:occluded`, `:occluded-skips`, and `:cap`, and reset `:occluded-skips` to `0` on `:presented` alongside `:stale-skips`.
- Ran independent cross-family review via `qwen4-max` (`--auth-type qwen-subscription --approval-mode plan`, session `6325c5a4-7a43-41ec-a180-4410288e828b`): verdict `READY-WITH-NITS` (0 P0/P1, 1 P2 missing committed test, 2 P3 nits).
- Addressed P2 by adding `test/datomworld/demo/earth_moon_batch_test.jolt` covering 60 consecutive occlusion skips, interleaved `:stale` skip not resetting `:occluded-skips`, reset on `:presented` preserving cumulative `:occluded`, offscreen submit reset, and throw after `max-consecutive-occlusion-skips`.
- Promoted review stdout to `collab/dao-postgraphics/1798216229000-reviewer-mac-occlusion-consecutive-cap.qwen4-max.findings.md`.
Decisions: Kept scope minimal — deferred the two P3 nits (`ex-data` forwarding in `earth_moon_host.jolt/exchange!` and naming the inline `50` stale cap). Did not commit/merge/push because no commit authorization has been granted yet (waiting on user approval).
Verification:
- Repro pre-fix: `bb demo:earth-moon-mac --frames 3 --auto-close` -> exit 1, `Persistent occlusion refusals {:operation :earth-moon/render, :id 54}` (26s).
- `clj -M:test -n datomworld.demo.windowed-refusals-test` (in worktree) -> `Ran 3 tests containing 11 assertions. 0 failures, 0 errors.`
- Jolt test `datomworld.demo.earth-moon-batch-test` (loading worktree `earth_moon_batch.jolt` + `earth_moon_batch_test.jolt`) -> `Ran 3 tests. 10082 assertions passed, 0 failures, 0 errors.`
- Unrun / not verified live: live unoccluded macOS window render on this host (this host returns `wgpu::CurrentSurfaceTexture::Occluded` on every startup frame right now). Full suites not run (single-namespace change).
Delegates: Reviewer `qwen4-max` (plan mode), prompt `collab/dao-postgraphics/1798216229000-reviewer-mac-occlusion-consecutive-cap.prompt.md`, findings `collab/dao-postgraphics/1798216229000-reviewer-mac-occlusion-consecutive-cap.qwen4-max.findings.md`, session `6325c5a4-7a43-41ec-a180-4410288e828b`.
Next: Await user authorization to commit, merge `fix/mac-occlusion-consecutive-cap` into `master`, push `origin HEAD:master`, and remove `/Users/sto/workspace/datomworld-mac-occlusion-fix` (or request any follow-up such as the 2 P3 nits or a live unoccluded window check).

## 2026-12-25 23:37:31 +07 — Committed, merged, pushed, and worktree removed
Completed-GMT: 2026-12-25 16:37:31 GMT
Coding-Agent: agy
Session-ID: not-applicable (interactive seat)
Tree: master@b186f3344, synced with origin/master (pre-existing untracked files untouched)
Done:
- Committed fix and regression test: `deb8c09f9` (`fix(earth-moon-mac): track consecutive occlusion skips separately with 10000 cap`).
- Scanned review artifacts (no credential-shaped strings found) and committed archive: `1d9a4752c` (`docs(collab): archive qwen4-max review artifacts for mac occlusion consecutive-cap fix`).
- Verified `master` branch and `0 0` sync with `origin/master`, merged `--no-ff` into `master` as `b186f3344`, verified ancestry for `deb8c09f9`, `1d9a4752c`, and `origin/master`, pushed `git push origin HEAD:master` (`2bf1cbc40..b186f3344`).
- Removed clean worktree `/Users/sto/workspace/datomworld-mac-occlusion-fix`.
Decisions: Executed under explicit user authorization ("yes do it"). Left the 21 pre-existing worktrees from other seats/tracks untouched.
Verification:
- Previously verified: `clj -M:test -n datomworld.demo.windowed-refusals-test` (3 tests, 11 assertions, 0 failures) and Jolt `datomworld.demo.earth-moon-batch-test` (3 tests, 10082 assertions, 0 failures).
- Ancestry checks passed; push succeeded `2bf1cbc40..b186f3344`.
Delegates: Reviewer `qwen4-max`, session `6325c5a4-7a43-41ec-a180-4410288e828b` (archived in `1d9a4752c`).
Next: None; task complete. (Unverified live: unoccluded macOS window render on this host.)

## 2026-12-25 23:46:05 +07 — Black screen root cause found, fixed, live-verified, and reviewed (READY-WITH-NITS)
Completed-GMT: 2026-12-25 16:46:05 GMT
Coding-Agent: agy
Session-ID: not-applicable (interactive seat)
Tree: fix/mac-surface-event-pump@b186f3344 (worktree `/Users/sto/workspace/datomworld-mac-surface-pump`), uncommitted changes: `demo/earth_moon_mac.jolt` (plus untracked `collab/dao-postgraphics/1798216986000-reviewer-mac-surface-event-pump.*`)
Done:
- User reported "i only see a black screen" after running `bb demo:earth-moon-mac`.
- Diagnosed root cause live on macOS Apple M1 Pro / Metal: without pumping SDL/AppKit events between `sdl/open!` and `batch/open-device!` (`wgpu::Instance::create_surface_unsafe` attaching `CAMetalLayer`), Metal leaves the drawable permanently in `wgpu::CurrentSurfaceTexture::Occluded` (probe returned `surface occluded` on 1501/1501 frames even after the main event loop ran).
- Verified live that pumping SDL events before `open-device!` immediately yields 10/10 `:dao.nao.wgpu/presented :result :ok`.
- Implemented minimal macOS-only fix in `demo/earth_moon_mac.jolt` (`open-window!` pumps 5 rounds of `sdl/drain-input!` + `sdl/delay-ms 16`, with `try`/`catch` calling `sdl/destroy-window` + `sdl/quit` on exception before rethrowing).
- Ran independent cross-family review via `qwen4-max` (`--auth-type qwen-subscription --approval-mode plan`, session `5b5c7a2b-e985-47cd-87dd-080ed65f66ad`): verdict `READY-WITH-NITS` (0 P0/P1/P2, 2 optional P3 nits: discarded quit event during ~80ms startup pump, undocumented `5 x 16ms` heuristic).
- Promoted review stdout to `collab/dao-postgraphics/1798216986000-reviewer-mac-surface-event-pump.qwen4-max.findings.md`.
Decisions: Kept fix scoped to `demo/earth_moon_mac.jolt` (no changes to shared `sdl3.jolt` or Windows/Linux paths). Waiting for explicit user authorization to commit, merge, push, and remove the worktree.
Verification:
- Pre-fix live probe: `desktop/main!` returned `:skipped` on 1501/1501 frames (`occluded=1501`, black screen).
- Minimal pump probe: 10/10 `:dao.nao.wgpu/presented :result :ok`.
- Worktree full script run (`demo/earth_moon_mac.jolt --frames 5 --auto-close` with real textures): `EARTH_MOON_MAC frames=5 presented=5 skipped=0 occluded=0 avg-present-ms=977.4 pixel=PASS readback=offscreen-identical-scene hemisphere=PASS texture-tint=PASS textures=real`.
Delegates: Reviewer `qwen4-max` (plan mode), prompt `collab/dao-postgraphics/1798216986000-reviewer-mac-surface-event-pump.prompt.md`, findings `collab/dao-postgraphics/1798216986000-reviewer-mac-surface-event-pump.qwen4-max.findings.md`, session `5b5c7a2b-e985-47cd-87dd-080ed65f66ad`.
Next: Await user authorization to commit, merge `fix/mac-surface-event-pump` into `master`, push `origin HEAD:master`, and remove `/Users/sto/workspace/datomworld-mac-surface-pump`.

## 2026-12-25 23:48:00 +07 — macOS surface event-pump fix committed, merged, pushed, and worktree removed
Completed-GMT: 2026-12-25 16:48:00 GMT
Coding-Agent: agy
Session-ID: not-applicable (interactive seat)
Tree: master@19a9a1367, synced with origin/master (pre-existing untracked files untouched)
Done:
- Committed fix: `43c0dbd9b` (`fix(earth-moon-mac): pump AppKit events before Metal surface attach to prevent black screen`).
- Scanned review artifacts (no credential-shaped strings found) and committed archive: `e477c4184` (`docs(collab): archive qwen4-max review artifacts for mac surface event-pump fix`).
- Verified `master` branch and `0 0` sync with `origin/master`, merged `--no-ff` into `master` as `19a9a1367`, verified ancestry for `43c0dbd9b`, `e477c4184`, and `origin/master`, pushed `git push origin HEAD:master` (`b186f3344..19a9a1367`).
- Removed clean worktree `/Users/sto/workspace/datomworld-mac-surface-pump`.
Decisions: Executed under explicit user authorization ("if it's working, yes merge into master").
Verification: Live macOS worktree run with real textures previously passed (`frames=5 presented=5 skipped=0 occluded=0 pixel=PASS hemisphere=PASS texture-tint=PASS textures=real`). Ancestry checks passed; push succeeded `b186f3344..19a9a1367`.
Delegates: Reviewer `qwen4-max`, session `5b5c7a2b-e985-47cd-87dd-080ed65f66ad` (archived in `e477c4184`).
Next: None; task complete. User can now run `bb demo:earth-moon-mac` on `master`.
