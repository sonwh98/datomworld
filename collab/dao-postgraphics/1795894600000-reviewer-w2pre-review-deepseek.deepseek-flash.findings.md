# W2-pre adversarial review — FINAL (APPROVE-FINAL)

> **Harness note:** the requested artifact path
> `/Users/sto/workspace/datomworld/collab/dao-postgraphics/1795894600000-reviewer-w2pre-review-deepseek.deepseek-flash.findings.md`
> is blocked by plan mode (`Cannot write … while in plan mode`). `ExitPlanMode` is not exposed
> in this session. The complete, stamped review is below, ready to copy verbatim to that path
> once plan mode is exited.

Completed-GMT: 2026-11-28 20:35:24 GMT
Completed-Local: 2026-11-29 03:35:24 +07
Coding-Agent: deepseek
Session-ID: 6253e6d2-3116-4842-90c6-142298aacb99
# Adversarial review — W2-pre SURF_WINDOW (commit 4619bb5c)

Reviewer: deepseek (independent family). Author: codex gpt-6.1-sol.
Subject: `4619bb5c` "Implement macOS AppKit wgpu surface attach and presentation lifecycle".
Worktree: `/Users/sto/workspace/datomworld-pt-w0a`.
Base for intent: approved W0a part-2 `8a84c489`.

## Verdict: APPROVE-FINAL (merge)

Both repository gates were run by me on this exact commit and exited 0.
No blocking defect was found. Four non-blocking observations are recorded for the ledger below.

## Scope

The prompt's range `8a84c489..4619bb5c` is a superset: it contains `cc360153`
(merge of the already-merged P0 slice 1) and `5a0d91a9` (collab docs) between the
part-2 base and the W2-pre tip. The W2-pre change is **`4619bb5c` alone**:
`native/jolt-wgpu/{README.md,src/context.rs,src/lib.rs,src/replay.rs,src/surface.rs}`
and `tools/jolt-wgpu-build.sh`. This review targets that commit; no source file was
modified by the reviewer.

## Checklist matrix

| # | Requirement | Evidence (file:line) | Result |
|---|---|---|---|
| 1 | NSView retention | `surface.rs:4-11` declares `surface` before `_view` (struct fields drop in declaration order → surface first); `surface.rs:92-101` `Drop` calls `objc_release`; exactly one `objc_retain` per `WindowSurface` at `surface.rs:117`, moved into the owner at `:132-137`; every failure path drops the local owner. Release paths: detach `context.rs:180-186`, headless attach `context.rs:329`, window replacement `context.rs:258`, context destroy `lib.rs:134`. Main thread required at `surface.rs:82-91`, `context.rs:174-179`; off-main-thread destroy is refused (`lib.rs:134`) rather than releasing on the wrong thread. | PASS |
| 2 | Configuration per §5.4/§4.3 and format surfacing | `surface.rs:24-55` selects `Bgra8Unorm` then `Rgba8Unorm` (non-sRGB UNORM), Opaque, FIFO, `desired_maximum_frame_latency: 2`, and refuses `-8` otherwise; `surface.rs:145-151` maps to §4.3 codes 2/1; `context.rs:373-381` resolves cfg format `0` and is used for the pipeline color target at `context.rs:420-435`. Format-change cache invalidation is caller/renderer-owned per §7.1 and is explicitly documented at `README.md:242-244`. | PASS |
| 3 | Acquire/present mapping §4.4 | `surface.rs:57-69`: Timeout `-12`, Occluded `-13`, Lost `-9`, Outdated `-10`, Validation `-7`, Success/Suboptimal accepted. `context.rs:334-372`: Lost latched, zero-sized returns `-11` before `get_current_texture`, Outdated reconfigures then returns `-10`, target clone cleared on every guard drop (`surface.rs:161-167`). `replay.rs:118-166`: full structural decode precedes acquisition, one drawable services all ordered segments, submit then present. Suboptimal presents once → kind-1 fact → reconfigure → kind-2 fact; a reconfigure failure is emitted as an unsolicited kind-4 diagnostic and the ack is preserved (`surface.rs:168-189`). | PASS |
| 4 | Epoch semantics | Window attach increments `:surface-epoch` exactly once and commits only on success (`context.rs:244-259`); headless attach likewise (`context.rs:303-330`). Resize preserves (`context.rs:224-231`; `configure_window`/`configure_headless(false)` never bump). Reconfigure preserves (`context.rs:289-297`). `:device-epoch` is untouched by attach/detach/resize (`context.rs:27,169`; `lib.rs:129-132`). Probe asserts resize preserves the epoch. | PASS |
| 5 | Resize recreates depth and clamps scissor/targets | `context.rs:198-216` recreates the default `DEPTH24_PLUS`; `context.rs:263-288` reconfigures surface+depth and releases depth at zero extent; `replay.rs:225-240` clamps scissor to the acquired attachment extent; attachments resolve through `context.rs:145-165`. | PASS |
| 6 | Regression safety | Headless submit is behaviourally unchanged: `acquire` no-ops when `window == None` (`context.rs:338`, `replay.rs:124`) and `present` still records the same kind-1 fact (`surface.rs:179`). Decode/corpus are untouched; no new `#[no_mangle]` exports (allowlist diff empty). | PASS |
| 7 | Gates run by reviewer | `bb build:jolt-wgpu` exit 0; `bb probe:jolt-wgpu` exit 0. 7 unit + 8 integration tests pass, corpus 274/274 (2 accept/272 reject), exports 18 ABI + 4 runtime = 22, no symbol diff. Details below. | PASS |
| 8 | Retain/release balance and poisoning interactions | One retain per `WindowSurface`, one release per drop, all install/release sites main-thread-guarded. Window lifecycle never touches the `poisoned` set; failed-write poisoning is unchanged. A failed acquisition/submit after acquisition discards the drawable (`SurfaceTexture` drop → `texture_discard`) and emits no success fact. | PASS |

## Gate transcript (reviewer-run, this commit)

```
$ bb build:jolt-wgpu            # from /Users/sto/workspace/datomworld-pt-w0a
    Finished `release` profile [optimized] target(s) in 0.22s
BUILD_EXIT=0

$ bb probe:jolt-wgpu
running 7 tests     → test result: ok. 7 passed
running 8 tests     → test result: ok. 8 passed
headless adapter: Apple M1 Pro (Metal)
center [204, 102, 51, 255], corner [26, 51, 77, 255]; tolerance ±1/255
W0A_CHECK validator_structure  cases:274 accepted:2 rejected:272
W0A_CHECK exports              abi:18 runtime:4 total:22
W0A_CHECK window_attach_present_e2e → status W2-demo-gated, real_window_tested:false
22 exported symbols, diff against allowlist empty
PROBE_EXIT=0
```

The integration binary includes `src/lib.rs` via `#[path]` (`probes/headless_readback.rs:3-4`),
so its 8 tests are the 7 unit functions plus `abi_and_headless_readback`; 15 executions,
8 distinct test functions, matching `README.md:289-291`. The observed `W0A_CHECK` output is
23 JSON lines / 16 distinct checks (15 pass + 1 explicit `W2-demo-gated`). `git status` is
clean after the gates.

## Non-blocking observations (recorded for the ledger)

1. **Unknown attach kind now `-7`, was `-8`** — `context.rs:240-242`. No caller or test
   depends on the old code; `-7` is the defensible "unknown discriminator" refusal.
2. **cfg-`0` pipeline created before any surface now returns `-11`** — `context.rs:373-381`
   (previously implicit `RGBA8`). The probe and the ready-after-configure design attach
   first, so this only changes an invalid ordering.
3. **Pipeline-cache invalidation on resolved surface-format change is not in this slice** —
   it is caller/renderer-owned per §7.1 and explicitly documented at `README.md:242-244`.
   This is a W1/W2 dependency (no Jolt renderer exists yet), not a W2-pre defect.
4. **`configure_window` error-path state consistency** — `context.rs:275-285`: if a
   validation error were raised after `surface.configure` succeeded, `window.config` and
   `self.depth` are not committed while the surface is already reconfigured. Same shape as
   the pre-existing headless configure; wgpu `configure` panics rather than returning
   validation errors, so this path is practically unreachable.

Also verified as **not** defects: a nonzero NSView pointer is trusted and retained
(`surface.rs:13-22,117`) — §5.4 assigns provenance to the shell and `README.md:244-245`
states it cannot be checked from bytes; and the Validation error scope around `present()`
(`surface.rs:172-177`) is correct because wgpu-core routes a failed `surface_present`
through the error sink, so a caught error means the frame was not presented and returning
`-7` without a fact cannot double-ack.

## Residual risk (honest)

No real NSView/window or drawable presentation was exercised; all window assertions are
display-independent unit probes and the probe summary explicitly marks the end-to-end check
`W2-demo-gated` (`tools/jolt-wgpu-build.sh`, `surface.rs:259`). A compiled implementation is
not a live-window qualification. This is correctly disclosed in `README.md:265-271` and is
not a merge blocker for W2-pre.

## Verdict

**APPROVE-FINAL — merge `4619bb5c`.** The surface attach/present lifecycle matches
§3.1/§4.2/§4.4/§5.4, the headless gates remain byte-identical in successful behaviour, and
the four observations above are ledger notes, not change requests.
