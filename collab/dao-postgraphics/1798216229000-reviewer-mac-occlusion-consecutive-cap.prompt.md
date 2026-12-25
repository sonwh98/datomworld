Created-GMT: 2026-12-25 16:30:29 GMT
Created-Local: 2026-12-25 23:30:29 +07
Coding-Agent: qwen
Session-ID: 6325c5a4-7a43-41ec-a180-4410288e828b
# Task: Review fix/mac-occlusion-consecutive-cap (earth_moon_batch.jolt)
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: qwen4-max | Assigned: 2026-12-25 23:30:29 +07 | Status: active | Rationale: Independent cross-family review (author is Gemini Helium) of the Earth/Moon macOS occlusion consecutive-skip cap fix

Review the uncommitted diff in the current working tree (`/Users/sto/workspace/datomworld-mac-occlusion-fix`, branch `fix/mac-occlusion-consecutive-cap` based on `master@2bf1cbc40`).

This is a read-only review. Produce the complete deliverable without waiting for a human; do not modify repository files.

Context:
- User ran `bb demo:earth-moon-mac` (interactive, no `--frames`/`--auto-close`) and hit:
  `Unhandled exception: Persistent occlusion refusals` with `ex-data: {:operation :earth-moon/render, :id 54}`.
- Root cause: in `src/jolt/datomworld/demo/earth_moon_batch.jolt`, `submit-present!` checked the cumulative `:occluded` counter (never reset on `:presented`) against a hardcoded cap of `50` (~0.8s at 60 FPS), crashing whenever a window accumulated 51 occlusion refusals across its lifetime or stayed occluded for >0.8s. Pre-U7 (`d47a6bf86:demo/earth_moon_mac.jolt:87`) used `max-consecutive-skips 10000` with a separate consecutive counter reset to `0` on `:presented`, while keeping cumulative `:occluded` intact.
- Local repro on this macOS host (`bb demo:earth-moon-mac --frames 3 --auto-close`) reproduced the exact crash at `:id 54` (`wgpu::CurrentSurfaceTexture::Occluded` returned on every startup frame here).

Checks already passed (do not re-run suites unnecessarily):
- `clj -M:test -n datomworld.demo.windowed-refusals-test` in `/Users/sto/workspace/datomworld-mac-occlusion-fix`: `Ran 3 tests containing 11 assertions. 0 failures, 0 errors.`
- Jolt stubbed `submit-present!` test loading the worktree `src/jolt/datomworld/demo/earth_moon_batch.jolt` with `with-redefs [batch/send! ...]`: verified 60 consecutive occluded skips return `:skipped`, one `:presented` resets `:occluded-skips` to `0` while keeping cumulative `:occluded` at `60`, and the `(inc 10000)`-th consecutive occlusion refusal throws `"Persistent occlusion refusals"` with `{:cap 10000 :occluded-skips 10001 :occluded 10061}` -> `BATCH_OCCLUSION_TEST PASS`.

Files to inspect:
- Run `git diff` and `git status -s` in this worktree.
- Read `src/jolt/datomworld/demo/earth_moon_batch.jolt` (around `max-consecutive-occlusion-skips` and `submit-present!`).
- Optionally check `src/jolt/datomworld/demo/earth_moon_desktop.jolt` and `src/cljc/datomworld/demo/windowed_refusals.cljc` for caller/predicate interaction.

Review questions:
1. Is the separation between cumulative `:occluded` and consecutive `:occluded-skips` correct, including on `:presented` and on `:stale` skips?
2. Is `max-consecutive-occlusion-skips = 10000` appropriate, and does it preserve pre-U7 parity (`git show d47a6bf86:demo/earth_moon_mac.jolt`) and oracle/responsiveness invariants?
3. Are there any P0-P3 defects, edge cases (e.g., offscreen oracle, `:stale` interleaved with occlusion, `ex-data` contents, malleability/hygiene), or missing tests?
4. Note honestly what was NOT verified live (e.g., live unoccluded macOS window render on this host).

Conclude with a clear verdict: `READY`, `READY-WITH-NITS`, or `BLOCKED`, listing each finding with severity (P0-P3), file:line, and concrete fix if any.
