Created-GMT: 2026-12-15 04:38:00 GMT
Created-Local: 2026-12-15 11:38:00 +07
Coding-Agent: glm
Session-ID: c51f1133-b5e4-45b3-881f-7ee9235daad2
# Task: p0-fixes-triage-consensus-r2-review
Role: Reviewer (Adversarial Consensus Follow-up)
Implementers:
- Model: glm-5.4 | Assigned: 2026-12-15 10:18:38 +07 | Status: active | Rationale: Cross-family consensus re-review of Track B1 r2 fixes (author family: GPT/codex)
- Status-Event: 2026-12-15 04:25:47 GMT | Model: glm-5.4 | Status: failed | Rationale: first dispatch (PID 63632, prompt 1797304718808-reviewer-p0-fixes-triage-r2.prompt.md) died mid-turn on API "Connection error." before flushing its buffered text response; 38 verification tool calls preserved in session JSONL
- Model: glm-5.4 | Assigned: 2026-12-15 11:28:35 +07 | Status: active | Rationale: session resumed per delegate-recovery procedure (prompt 1797308897000-reviewer-p0-fixes-triage-r2-resume.prompt.md); transcript context intact

Provenance: review body below is the complete final response captured verbatim from
`1797308897000-reviewer-p0-fixes-triage-r2-resume.glm-5.4.stdout.log` (resumed session; stdout buffer
flushed cleanly at exit 0). Findings file promoted per artifact protocol.

---

Completed-GMT: 2026-12-15 04:30 GMT
Completed-Local: 2026-12-15 11:30 Asia/Ho_Chi_Minh (+07)

**Verdict: READY for P0 Track B1 exit.** Both P1s and all four P2s are closed, and the P3 cleanups claimed in r2 are in place. I found no P0/P1/P2 regression and no old-wire growth in the r2 edits. Four P3s stay open and three verification limits remain.

I modified nothing. The tree is the same 18-file diff I reviewed before the connection loss; the only new step was finishing the Jolt lint comparison.

## Disposition of prior findings

| Finding | Disposition | Evidence |
|---|---|---|
| **P1-1** red CLJD clip assertions | Closed | `test/dao/postgraphics/flutter_cljd_test.cljd:47,69,76` now require `w > ε` plus approximate equality to `ε`. The namespace was in your CLJD run (115 passed). |
| **P1-2** emulator exclusion deleted | Closed | `src/cljd/dao/postgraphics/flutter/gpu.cljd:168-175` restores `is-emulator?`; `probe-engine` (`:178-191`) returns `:unavailable :emulator` before touching `gpu/gpuContext`; `gpu-status` (`:194-199`) wires it. Test: `test/dao/postgraphics/flutter_test.cljd:200-208`. |
| **P2-1** blank picture while a decode is pending | Closed | `src/cljd/dao/postgraphics/flutter/canvas.cljd:90-101`: frames without 3D draws paint the clear colour and return true; pending 3D frames paint clear colour plus the previous image (`:94-99`). The overlay and ack follow only `painted?` (`flutter.cljd:481-483`). Tests: `flutter_test.cljd:302-316`, `:319-343`. |
| **P2-2** `[]` rejected | Closed | The rejection is gone: `flutter.cljd:357-367` and `:532-537`; the painter guard is `(some? frame)` at `:448`. Test: `flutter_test.cljd:302-316`, first case `[] → [0 0 0 255]` with ack. `dao_gui.cljd:67` `clear-frame!` works again. |
| **P2-3** stale triage, vacuous demo gate, profiling prints | Closed | `demo/postgraphics_mac.jolt:172,178-180` throws `No window frames presented` when `--frames N` presents nothing without `--allow-occluded`; `--profile` gates the timing prints (`:99,133,150`). `bb.edn:53` drops the phantom `--auto-close`. Triage line 9 is relabeled "Superseded by B1, do not cherry-pick"; lines 26-35 record both the live and the occluded runs. |
| **P2-4** missing cross-host runs | Closed | Your independent runs cover every lane I listed, including `cargo test --features layout-2,…` and both Jolt layouts. |

## P3 items

| Prior P3 | Disposition | Evidence |
|---|---|---|
| Acquire row wording | Closed | `1797249683562-p0-worktree-triage.md:9` |
| `:image/placeholder` refused | Closed | `flutter.cljd:365,374`; `gpu.cljd:496`; tests `flutter_test.cljd:250-255`, `:319-343` |
| `ensure-gpu-ready!` untested | Closed | `flutter_test.cljd:210-230` |
| Far-triangle clip test | Closed | `test/dao/postgraphics/math_test.cljc:560-568` |
| Epoch asserts after the layout-2 assert | Closed | `test/dao/postgraphics/wgpu_dispatch_check.jolt:33-40`; layout-2 block `:40-129` |
| Per-draw depth-state change, triple validation | Closed | `gpu.cljd:468-469` restored to master's `less` + write; validation runs once per paint (`flutter.cljd:388`) |
| 2D overlay throwing after GPU submit; extra signal keys | Closed | `record-overlay!` records before any submit (`flutter.cljd:419-434`); signals carry `[:event :code]` only (`:414`) |
| cljstyle, profiling prints, stray inventory | Closed | See P2-3; the truncated inventory file is gone |
| `earth_moon_mac.cljc:163` unclipped `m/project` | **Open** | Untouched; only differs for `w ≤ ε`, unreachable with the fixed camera |
| `:loading` has no deadline | **Open** | `flutter.cljd:474-480` unchanged |
| `finish-paint!` reject path untested | **Open** | Only the ack path is covered (`flutter_test.cljd:302-343`) |
| `resolve-backend-mode` availability argument unused in production; `gpu-available?` dead | **Open** | `flutter.cljd:389,518` always pass `true`; `gpu.cljd:202-206` has no caller |

## Regressions and wire growth

None found.

- **Wire:** nothing under `binary.cljc`, `lowering.cljc`, `terminal.cljc`, `wgsl.cljc`, `src/cljc/dao/nao`, `native/jolt-wgpu/src/*.rs`, `src/cljs` or `src/jolt/dao/nao` changed. Added lines under `src/` contain only `:wgpu/unsupported` rejection payloads, master's existing `:op/kind` dispatch (moved), and SDL flag constants.
- **Unchanged since r1:** `math.cljc`, `compiler.cljc`, `wgpu.jolt`, the three WGSL files and `headless_readback.rs` have identical blob hashes, so my r1 confirmation of the depth, epoch and probe fixes still holds.
- **New Flutter code:** overlay recording and picture disposal are safe. `dart:ui` documents `Picture.dispose` as disposing "this reference", and your Dart pixel tests draw the overlay after its handle is disposed and still read the right colour.
- **Public API:** demos use only `postgraphics-widget`, `create-rgba-texture!` and `load-rgba-texture-from-asset!`, whose signatures are unchanged.
- **Dispatch check:** the renamed output strings have no consumers outside prompts and logs.

## My own read-only checks

- **cljstyle:** `cljstyle check` exits 0 on the 13 changed `.cljc`, `.cljd` and `.jolt` files.
- **Whitespace:** `git diff --check` exits 0.
- **Lint:** clj-kondo on the nine `.cljc`/`.cljd` files gives 0 errors and 2 warnings, both the pre-existing `redundant-let`. On the three `.jolt` files, HEAD and the working tree have identical counts (`sdl3.jolt` 17/0, `wgpu.jolt` 23/8, dispatch check 0/0), so the diff adds no findings. I used the standalone 2026.08.04 binary, not the project's 2026.01.19 alias.

## New P3 observations

- **Unrun GUI test.** `test/dao/gui/interaction_test.cljc:635` is the only test of the changed `world-anchor` predicate (`src/cljc/dao/gui/compiler.cljc:912`), and `dao.gui.interaction-test` ran on no host in r1 or r2. Its fixtures are far from the `w ≤ ε` boundary, so I expect it green; run it before commit.
- **Triage attribution.** `1797249683562-p0-worktree-triage.md:28` credits the live `presented=2 skipped=0` run to "the reviewer's live run". I ran no demo; those were your runs, in the r1 prompt and again after r2.
- **Untracked caches.** `.jolt/cpcache/k1885010713.edn` and `k1392141558.edn` are Jolt caches; keep them out of the commit.

## Verification limits

- **Occluded exit-1 path:** the `--frames 1` exit under occlusion is engineer-reported (r2 findings line 31, triage line 33). Your independent list has only the live `--frames 2` and `--layout-mismatch` runs. The code is a plain top-level `throw`.
- **Hardware:** emulator and device presentation are still unverified on real hardware. The emulator policy is covered only by the injected-probe test.
- **Full suite:** no full `bb test` or `datomworld.demo.main` compile was run (r2 findings line 50).

The P0 exit also requires Architect agreement on the device contract, which is outside this review.
