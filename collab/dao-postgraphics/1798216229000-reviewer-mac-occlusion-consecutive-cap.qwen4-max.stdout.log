Warning: Tool "skill" requires user approval but cannot execute in non-interactive mode.
To enable automatic tool execution, use the -y flag (YOLO mode):
Example: qwen -p 'your prompt' -y

Warning: Tool "read_file" requires user approval but cannot execute in non-interactive mode.
To enable automatic tool execution, use the -y flag (YOLO mode):
Example: qwen -p 'your prompt' -y

Warning: Tool "read_file" requires user approval but cannot execute in non-interactive mode.
To enable automatic tool execution, use the -y flag (YOLO mode):
Example: qwen -p 'your prompt' -y

Warning: Tool "web_fetch" requires user approval but cannot execute in non-interactive mode.
To enable automatic tool execution, use the -y flag (YOLO mode):
Example: qwen -p 'your prompt' -y

Completed-GMT: 2026-12-25 (HH:MM:SS unobtainable — no shell tool; `web_fetch` to timeapi.io denied in this non-interactive run)
Completed-Local: 2026-12-25 Asia/Ho_Chi_Minh +07 (time unobtainable, same reason; date from session context, not the brief's `Created-*` stamps)

# Review: fix/mac-occlusion-consecutive-cap — earth_moon_batch.jolt occlusion consecutive-skip cap

Role: independent adversarial reviewer (qwen4-max; author of the fix is Gemini Helium). Read-only review; no repository files modified, nothing committed. Per the read-only dispatch convention this chat report is the deliverable (plan mode active — no `exit_plan_mode`, no findings file invented under `collab/`).

**Verdict: READY-WITH-NITS** — one P2 (no committed regression test for the new semantics), two P3 nits. No P0/P1 defects found.

## Method and evidence honesty (what was NOT run)

This session has no shell tool, and reads outside the worktree root (including the gitdir at `/Users/sto/workspace/datomworld/.git/worktrees/...`) are denied, so:

- `git diff` / `git status -s`: **NOT RUN**. Diff scope taken from the frozen session-start git snapshot: exactly one modified file, `src/jolt/datomworld/demo/earth_moon_batch.jolt`, on `fix/mac-occlusion-consecutive-cap` at `2bf1cbc40` (= the brief's base `master@2bf1cbc40`); the only untracked files are this dispatch's prompt and a warning-only stdout log. All line numbers below are **post-fix worktree numbers I read directly**.
- `git show d47a6bf86:demo/earth_moon_mac.jolt`: **NOT RUN** (blob unreachable). Pre-U7 parity is *corroborated* from the brief's quotation (`max-consecutive-skips 10000`, consecutive counter reset on `:presented`, cumulative kept), not independently verified. The current `demo/earth_moon_mac.jolt` is the post-U7 thin shell delegating to `desktop/main!`.
- Pre-fix baseline corroborated by an earlier in-repo review: `collab/dao-postgraphics/1798192339935-review-linux-earth-moon-gui.qwen4-max.findings.md:71-72` cites the old throw at `earth_moon_batch.jolt:150-156` after 50 occlusion refusals — consistent with the brief's root-cause description.
- `clj -M:test -n datomworld.demo.windowed-refusals-test`: **NOT re-run** (brief reports 3 tests / 11 assertions green). Corroborated by reading `test/datomworld/demo/windowed_refusals_test.cljc`: exactly 3 `deftest`s and 11 `is` forms (5+4+2).
- The ad-hoc Jolt stubbed `BATCH_OCCLUSION_TEST`: **NOT re-run**, and it is **not committed** — zero hits for `occluded-skips` / `Persistent occlusion` anywhere under `test/`.
- Live macOS render (crash repro or post-fix unoccluded window): **NOT verified** — cannot execute `bb demo:earth-moon-mac` without a shell.
- I read this seat's own prior `*.stdout.log` (12 lines of tool-approval warnings only, no review content); no peer review logs exist for this dispatch and none were consulted.

## Q1 — cumulative vs consecutive separation: CORRECT

All in `src/jolt/datomworld/demo/earth_moon_batch.jolt`:

- Cumulative `:occluded` increments only in the occlusion branch (:169) and is never reset — lifetime accounting preserved, and still consumed by the summary lines at `earth_moon_desktop.jolt:87` and `:138`.
- Consecutive `:occluded-skips` increments at :170, is cap-checked at :171, and resets **only** in the `:presented` else-branch (:192, together with `:stale-skips`). This matches the pre-U7 reset-on-present semantics quoted in the brief.
- `:stale` skips (:178–188) deliberately do **not** reset `:occluded-skips`. That is the right reading of "consecutive since last successful presentation": a stale skip presents nothing, so an occlusion run spanning a stale skip is still one uninterrupted failure stretch. Interleaving cannot mask a persistent failure either — `:stale-skips` has its own cap of 50 (:185) and also resets only on `:presented`, so alternating occluded/stale refusals hit the stale cap first and stay loud.
- Offscreen oracle: the command carries no `:present?` when offscreen (:157–159), so surface occlusion cannot arise there; the success path resets both counters (:192) regardless. Oracle behavior is untouched.
- Initialization is safe (`fnil inc 0` / `get … 0` defaults); the three separate `swap!` calls are non-atomic as a group but the render loop is single-threaded per connection. No defect.

## Q2 — cap value 10000: appropriate, parity restored (corroborated)

- `max-consecutive-occlusion-skips` is a named top-level def (:34) replacing the hardcoded 50 — good hygiene, consistent with the file's other public defs.
- 10000 equals the pre-U7 value quoted in the brief; the reset-on-`:presented` shape matches too. I could not byte-verify `d47a6bf86` (see above).
- Responsiveness/liveness invariant preserved: the throw still fires on persistent refusal. Note the interactive loop keeps submitting every ~16 ms while occluded (`earth_moon_desktop.jolt:117–133`; only `:presented-count` advances toward `--frames`, `earth_moon_session.cljc:83–88`), so 10000 consecutive skips ≈ **2.8 minutes of continuous occlusion still crashes** an interactive session. That is exactly pre-U7 behavior and fixes the reported failure modes (51 lifetime refusals / 0.8 s occluded). A pause-on-occlusion policy would be a separate design change (already flagged for Linux in the 1798192339935 findings) — not required here.
- Off-by-one: the check is `>` after increment, so the 10001st consecutive refusal throws (10000 skips tolerated), with `ex-data {:cap 10000 :occluded-skips 10001 …}` as the stub test pinned. The pre-U7 comparison operator is unverifiable from here; flagging only as an unverified parity detail, not a defect.

## Q3 — findings

**P2 — no committed regression test for the new counter semantics.**
`src/jolt/datomworld/demo/earth_moon_batch.jolt:167–193`. The only exercise of reset/cap behavior is the ad-hoc stub test described in the brief; nothing under `test/` references it (`earth_moon_host_test.jolt` covers close-order only). Concrete fix: commit the stubbed test as `test/datomworld/demo/earth_moon_batch_test.jolt` (Jolt-test precedent exists in that directory; lane: `bb test:jolt-postgraphics` → `src/dev/jolt_j2_lane.clj postgraphics`), asserting: (a) 60 consecutive occluded sends → `:skipped`, `:occluded` 60, `:occluded-skips` 60; (b) one `:presented` resets `:occluded-skips` to 0, keeps `:occluded` 60; (c) 10001st consecutive refusal throws `"Persistent occlusion refusals"` with `{:cap 10000 :occluded-skips 10001}`; (d) an interleaved `:stale` skip does not reset `:occluded-skips`; (e) offscreen success resets both counters.

**P3 — enriched `ex-data` never reaches the user-visible crash.**
`src/jolt/datomworld/demo/earth_moon_host.jolt` `exchange!` (rethrow at :124) catches the render exception and keeps only `(ex-message e)`, rethrowing `{:operation op :id req}` — precisely the `{:operation :earth-moon/render :id 54}` the user saw. The new `:occluded`/`:occluded-skips`/`:cap` keys are correct at the batch level but invisible at the top level. Pre-existing boundary behavior, not a regression of this diff. Optional fix: merge `(ex-data e)` into the rethrown `ex-info` (or the `:failed` reply) in `exchange!`.

**P3 (out of scope, symmetry) — stale cap remains an inline literal.**
`earth_moon_batch.jolt:185` still hardcodes `50` while occlusion got a named constant. A follow-up could name it `max-consecutive-stale-skips`; do not block this fix on it.

Edge cases checked and clean: mixed-refusal batches stay fatal via the pure predicates (`windowed_refusals.cljc:18–45`, covered by the 11 committed assertions); `:lost` is never benign; occlusion-before-stale `cond` ordering means an outdated+occluded batch skips reconfiguration, but the next stale frame self-heals via `configure!` (:183–184); resize mid-occlusion correctly does not reset the consecutive count; `:skipped-frames`/session `:skipped-count` accounting is unchanged.

## Q4 — explicitly not verified live

- No live macOS run of any kind on this host: neither the original `:id 54` crash repro, nor a post-fix unoccluded interactive render, nor a >10000-frame occlusion endurance run.
- `git diff`, `git status`, `git show d47a6bf86:…` not run; pre-fix and pre-U7 blobs unreachable from this session.
- No test suite re-run; counts corroborated by reading only.
- Report clock time unobtainable (no shell; `web_fetch` denied) — headers carry the session date with that caveat rather than an invented time or the brief's drifted `Created-*` stamps.

## Verdict

**READY-WITH-NITS.** The single-file change correctly separates lifetime `:occluded` from consecutive `:occluded-skips`, resets only on `:presented`, restores the pre-U7 10000 cap as a named constant, and preserves the oracle and loud-failure invariants. Merge-bar nits: commit the stubbed regression test (P2); optionally surface `ex-data` through `exchange!` (P3).

Copy-pasteable verification for a seat with a shell:

```bash
cd /Users/sto/workspace/datomworld-mac-occlusion-fix
git diff -- src/jolt/datomworld/demo/earth_moon_batch.jolt
git show d47a6bf86:demo/earth_moon_mac.jolt | sed -n '70,110p'   # parity check I could not run
clojure -M:test -n datomworld.demo.windowed-refusals-test
bb demo:earth-moon-mac --frames 3 --auto-close                  # repro host: expect no crash post-fix
bb demo:earth-moon-mac                                          # interactive: cover window >1 s, uncover, expect continued rendering
```
