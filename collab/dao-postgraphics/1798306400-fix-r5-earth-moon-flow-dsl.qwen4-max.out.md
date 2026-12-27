Warning: running headless with --yolo / approval-mode=yolo and no sandbox. All tool calls (shell, write, edit) auto-execute at this process's privilege level. Configure tools.executionSandbox on Linux or a supported legacy sandbox via --sandbox / QWEN_SANDBOX, or set QWEN_CODE_SUPPRESS_YOLO_WARNING=1 to silence this notice.
All gates pass. Final report:

## The fix — dispatch-depth counter replaces the boolean busy flag

**`src/cljc/datomworld/demo/earth_moon_host.cljc`** (1689 → 1690 lines):
- **L858 / L865 (`pump!`)**: `(reset! in-interpret?* true)` → `(swap! dispatch-depth* inc)` on entry; `(finally (reset! … false))` → `(finally (swap! dispatch-depth* dec))`. A nested `pump!` now incs to 2 and decs back to 1 — the guard clears **only at depth 0**, after the outermost interpreter returns.
- **L578 (`attach-vm-connection`)**: busy check is now `(when (some-> (:dispatch-depth* pred) deref pos?) (throw … {:reason :predecessor-busy}))` — still before cursor validation, boot, and retirement.
- **L604 / L662**: both `:yin-vm` constructors initialize `:dispatch-depth* (atom 0)` (renamed from `:in-interpret?* (atom false)`; zero stale references remain — grep-verified).
- Docstrings updated (attach ~L551–554 "in-flight dispatch (including nested pumps)"; `pump!` L839–840).

**`test/datomworld/demo/earth_moon_host_test.cljc`** (2148 → 2218 lines):
- New `deftest r5-nested-dispatch-keeps-ownership-fenced-until-outer-settlement` (L1582–1649, 10 assertions) reproduces the exact Codex sequence: earth `#2`'s `interpret!` calls `pump!` → nested dispatch settles moon `#3` → depth stays 1 → ownership transfer throws `:predecessor-busy` → outer synchronous reply settles (`:ready`, empty pending, reply id 2, nothing stranded), host still operational.
- R4 test updated to depth semantics (L1518, L1535 `= 1`, L1539 `zero?`); named-`fn` self-reference used (last round's lesson).

## Verification results (executed via the Codex CLI adapter — host shell remains off)

| Gate | Command | Result |
|---|---|---|
| Seven JVM namespaces | `clojure -M:test -n datomworld.demo.earth-moon-host-test -n …-session-test -n …-vm-test -n …-jvm-test -n …-mac-test -n …-input-test -n …-scene-test` | exit 0 — **“Ran 77 tests containing 5015 assertions. 0 failures, 0 errors.”** |
| clj-kondo (3 touched files) | `clj -M:kondo --lint src/cljc/datomworld/demo/earth_moon_host.cljc src/cljc/datomworld/demo/earth_moon_vm.cljc test/datomworld/demo/earth_moon_host_test.cljc` | exit 0 — **“linting took 1494ms, errors: 0, warnings: 0”** |
| cljstyle check | `cljstyle check` (same 3 files) | first run exit 2 (named-`fn` params line-split in the new test) → formatting applied → re-run **exit 0, no output** |
| Whitespace | `git diff --check` | exit 0, no output |
| Native untouched | `git diff --exit-code f9a2075de -- native/jolt-wgpu/` | **exit 0**, no output |

Totals delta vs the 76 / 5,005 baseline: **+1 test, +10 assertions** — exactly the new R5 deftest; R4 assertion count unchanged. Post-format re-run of `earth-moon-host-test` alone: 27 tests / 432 assertions, 0 failures, 0 errors.

No commits, merges, or pushes; only the two scope files changed. Static checks (paren counts with negative controls, reference sweeps, `:cljd`-first precedence) also passed before execution.
