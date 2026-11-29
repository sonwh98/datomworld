# W2 demo adversarial review — verdict (worktree datomworld-pt-w0a)

Completed-GMT: 2026-11-28 21:21:26 GMT
Completed-Local: 2026-11-29 04:21:26 +07
Coding-Agent: deepseek
Session-ID: 4d8a8e52-3f76-480c-adef-f1b8fe772ee5

Reviewer: deepseek (independent family). Author: codex gpt-6.1-sol.
Subject: uncommitted working-tree diff vs HEAD `c0166266`:
`src/jolt/dao/postgraphics/wgpu.jolt`, `src/jolt/dao/sdl3/sdl3.jolt`,
`native/jolt-sdl3/shim.m`, `demo/postgraphics_mac.jolt` (new), additive `bb.edn` +
`tools/jolt-wgpu-build.sh` edits.
Spec: `docs/design/dao.postgraphics.wgpu.md` (r4) §2.2, §4.2, §5.1/§5.4/§5.5, §7.3.

## Verdict: APPROVE (commit + merge)

No blocking defect. Every checklist item passes. Eight non-blocking observations are
recorded below for the ledger. Both repository gates plus the live demo were run by me on
this worktree; exact output in the transcript.

## Checklist matrix

| # | Requirement | Evidence | Result |
|---|---|---|---|
| 1 | defcfn signatures exactly §4.2 | All 18 bound in order at `src/jolt/dao/postgraphics/wgpu.jolt:15,27-43`; vectors match the §4.2 table one-for-one (incl. `attach` `ctx,kind,w,h,handle,handle_len` at `:30`, `view` `ctx,view,texture,desc,len` at `:35`). Exactly four `:blocking` (create-context `:28`, pipeline `:37`, submit `:42`, poll `:43`), none carries `:string` (§7.3). Layout gate: `assert-layout! 1` at load `:26` and re-asserted `:75`/`:69`. Feature-gated `test_readback` vector `:128` matches §4.2's 9-arg signature. | PASS |
| 2 | Memory discipline | `with-native` allocates and frees in `finally` (`.jolt:50-54`); `copy-in` is the single copy-in path (`:57-60`); every pointer-taking call routes through `with-native`/`copy-in` (`:81,86,91-92,97,102,107,113-116,122,129-130`). No bytevector is handed to native — `ffi/write-array` block-copies into caller-owned `ffi/alloc` memory. `last-error` sizes the buffer to the returned untruncated length +1 and reads exactly that (`:63-66`), the §4.4 retry contract. | PASS |
| 3 | No pointers/native objects onto a stream | `poll!` decodes to plain maps via `binary/decode-poll` (`:117`; `src/cljc/dao/postgraphics/binary.cljc:235-248`); `exit-requested?` reads raw SDL bytes into a Chez bytevector only (`sdl3.jolt:37-45`). The only pointer value is the handler-local 32-byte SURF_WINDOW blob (`sdl3.jolt:30-34`), explicitly allowed by §5.4 and consumed by `attach_surface`, never a stream. | PASS |
| 4 | Shim chain sound + documented; additive build glue | `native/jolt-sdl3/shim.m:5-9`: `SDL_GetWindowProperties` → `SDL_PROP_WINDOW_COCOA_WINDOW_POINTER` (NSWindow) → `.contentView` (NSView*), returned borrowed; Rust retains (`native/jolt-wgpu/src/surface.rs:110-129`). Blob matches §5.4 byte-for-byte: `u32 version=1, u32 platform=1, u64 NSView*, u64 display=0, u64 reserved=0` = 32 B (`sdl3.jolt:34`; validated `surface.rs:13-22`). Two-line rationale comment. `tools/jolt-wgpu-build.sh` diff is 9 insertions, 0 deletions (`:15-23`), compiled via `pkg-config sdl3` + `-framework Cocoa`. | PASS |
| 5 | Demo loop/exit/self-check/refusal | Bounded by `--frames` (default 300, positivity check `demo/postgraphics_mac.jolt:73-74`); drains SDL events every iteration (`:85`) and during acquisition retries (`:58`); retries bounded at 300 (`:56`); clean teardown: context destroy in inner `finally` `:97`, window destroy + `SDL_Quit` in outer `finally` `:98`. Readback asserts **both** rect and background, ±1 (`:43-45`). `--layout-mismatch` refusal at `:68-72`, demonstrated in transcript. | PASS |
| 6 | bb.edn strictly additive | `git diff --numstat`: `bb.edn 7 0`, `tools/jolt-wgpu-build.sh 9 0` — zero deletions. One new task only (`bb.edn:10-15`); no other task touched. | PASS |
| 7 | Gates run by reviewer | See transcript: `bb build:jolt-wgpu` = 0; `bb demo:postgraphics-mac --frames 30 --auto-close` = 0 (real window, 30 frames, readback PASS); 10-frame repeat = 0; `--layout-mismatch` = 0 with refusal printed; `bb probe:jolt-wgpu` = 0 (7+8 tests, corpus 274/274, exports 18+4=22). | PASS |
| 8 | Offscreen-pixel caveat documented honestly | Module docstring `demo/postgraphics_mac.jolt:2-4` states the presented swapchain image is released and not a readback source; the summary prints `readback=offscreen-identical-scene` (`:96`) and the self-check line repeats it (`:44`). | PASS |

## Gate transcript (reviewer-run, this worktree)

Env from `/Users/sto/workspace/datomworld/build/tools/jolt-env.sh` (worktree `build/tools` not materialized); `JOLT_HOME=/Users/sto/workspace/datomworld/build/tools/jolt`.

```
$ bb build:jolt-wgpu
    Finished `release` profile [optimized] target(s) in 0.20s
    Finished `release` profile [optimized] target(s) in 0.05s
    Finished `release` profile [optimized] target(s) in 0.04s
BUILD_EXIT=0

$ bb demo:postgraphics-mac --frames 30 --auto-close
LAYOUT PASS actual= 1
READBACK offscreen-identical-scene rect= [204 102 51 255] background= [26 51 77 255] pixel= PASS
DEMO frames=30 avg-present-ms=20.066666666666666 pixel=PASS readback=offscreen-identical-scene
DEMO_EXIT=0

$ bb demo:postgraphics-mac --frames 10 --auto-close
DEMO frames=10 avg-present-ms=23.1 pixel=PASS readback=offscreen-identical-scene
DEMO10_EXIT=0

$ bb demo:postgraphics-mac --layout-mismatch
LAYOUT mismatch REFUSED expected=2 actual=1
MISMATCH_EXIT=0

$ bb probe:jolt-wgpu
test result: ok. 7 passed  (W0a unit)
test result: ok. 8 passed  (integration; headless Apple M1 Pro Metal)
W0A_CHECK validator_structure cases:274 accepted:2 rejected:272
center [204, 102, 51, 255], corner [26, 51, 77, 255]; tolerance ±1/255
W0A_CHECK exports pass abi:18 runtime:4 total:22
PROBE_EXIT=0
```

`git diff --check` clean. Working tree contains exactly the five declared files + two
additive edits.

## Non-blocking observations (ledger only)

1. `--auto-close` is advertised in `bb.edn:11` but never parsed by the demo; the run is
   bounded by `--frames` alone. Harmless (`--frames 30 --auto-close` passes the extra arg
   through), but the flag is inert. (`demo/postgraphics_mac.jolt:73`.)
2. `src/jolt/dao/sdl3/sdl3.jolt:7` hardcodes `/opt/homebrew/lib/libSDL3.dylib` with no env
   override, unlike the wgpu dylib which honors `JOLT_WGPU_LIBRARY`. Fine for the macOS
   gate; non-portable to Intel/other prefixes.
3. `capabilities` (`wgpu.jolt:120-122`) ignores `c-caps`'s return and always decodes 37 B.
   Correct today (§5.4 freezes the blob at 37 B) but would silently decode garbage if the
   size ever diverges; §4.2 permits "size needed" returns.
4. `build:jolt-wgpu` now unconditionally requires `pkg-config sdl3`/SDL3 for every build
   (line 21-23), adding a host dependency to the non-demo gate. Additive, but worth noting.
   Also the probe's `window_attach_present_e2e` line still prints `"real_window_tested":false`
   (`tools/jolt-wgpu-build.sh:29`) even though this demo now exercises a real window — stale.
5. The demo initialises SDL from the Chez process rather than via §2.2's
   `SDL_EnterAppMainCallbacks`/`SDL_AppIterate` shell. Sound on macOS and appropriate for a
   demo gate, but the production terminal slice must still adopt §2.2's startup path; do not
   read this merge as that item being done.
6. `exit-requested?` compares offset 24 to 41. Offset 24 is `scancode`, and 41 is
   `SDL_SCANCODE_ESCAPE` — functionally correct, but the variable/comment names it a keycode
   and the constants 256/528/768 are uncommented magic numbers. (`sdl3.jolt:44`.)
7. `last-error` sizes its allocation from the library-returned untruncated length with no
   upper bound; safe against our own crate, but not a fixed cap.
8. `readback!` declares its `defcfn` inside the function body (`wgpu.jolt:128`), so it
   re-registers on every call. Works for the demo's single call; hoisting to a lazy
   top-level would be safer for repeat use.

## Post-approval action proposed

Write this stamped review verbatim to
`/Users/sto/workspace/datomworld/collab/dao-postgraphics/1795897600000-reviewer-w2demo-review-deepseek.deepseek-flash.findings.md`
and re-print the verdict. **No source/worktree edits and no commit/merge** — per the task
prompt, commit+merge is the orchestrator's action.
