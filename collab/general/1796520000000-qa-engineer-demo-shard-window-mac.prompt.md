Created-GMT: 2026-12-09 03:3x GMT
Created-Local: 2026-12-09 10:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (the red is deterministic there: demo shard 19F+22E, twice identical)
Task-ID: 1796520000000-qa-engineer-demo-shard-window-mac

# Task: attribute and fix the demo-shard JVM red (19F+22E, deterministic — show-window-mac unresolvable)

Role: QA, TDD and Verification Engineer

## Evidence of record (jupiter nightlies 20261208-1353 AND 20261208-2126 — identical counts, deterministic)

Shard `demo`: 91 tests, **19 failures + 22 errors**, all dying with:

```
ERROR in (scripted-input-resize-uses-live-viewport-once) (Compiler.java:7397)
actual: clojure.lang.Compiler$CompilerException ... :source "NO_SOURCE_PATH"
Caused by: java.lang.RuntimeException: Unable to resolve symbol: show-window-mac in this context
```

All other quick shards pass (yin.vm 1308/0F, yang.base 94093/0F, …).
Introduced by the recent earth-moon/jolt-sdl3 demo landings (8da39be2 era).

## Orchestrator pre-attribution facts (verified)

- `show-window-mac` exists ONLY in `src/jolt/dao/sdl3/sdl3.jolt:31` — a jolt
  Scheme FFI defcfn (`dao_sdl3_show`). NO Clojure test or src file references
  it (git grep over test/ and src/ — only the .jolt hits).
- The failure is at NO_SOURCE_PATH — a RUNTIME EVAL of a string/form
  containing the symbol, i.e. some demo test helper or fixture evals
  platform-specific code that references the sdl3 jolt function on a leg
  where it cannot resolve.
- Deterministic: identical 19F+22E in two consecutive nightlies, host solo
  the second time (not load, not OOM).

## Mission

1. Fresh worktree at `origin/master`. Reproduce the shard:
   `clojure -M:test -n datomworld.demo.window-resize-test` (and the other
   failing demo rows the shard lists — run the full demo shard to enumerate).
2. Find the eval site: which fixture/helper builds or evals the form
   referencing `show-window-mac` (likely a mac-window helper shared by
   earth_moon_mac/window-resize tests; NO_SOURCE_PATH suggests `(eval …)`
   or `load-string` of a constructed form).
3. Classify:
   - The JVM leg (or the cljd leg, if applicable) executing a
     mac/jolt-sdl3-only helper unconditionally — the fix is a reader
     conditional / platform gate at the CALL SITE (mirroring the
     `#?(:cljd nil :default …)` gate precedents, e.g. 4d0d3e70) so the
     sdl3-jolt function is only reached where the sdl3 jolt backend exists.
   - If instead a landed commit renamed/moved the helper and left a stale
     reference, fix the reference (c), minimal diff.
4. Fix authority: the minimal test-side or call-site platform gate per the
   above; NO production behavior changes beyond the gate; no weakening of
   what the tests assert on the platform where they run.

## Verification (scoped only)

The full demo shard 0F/0E, TWICE in fresh JVMs; kondo clean; and one dart
leg run of the demo shard (cljd_agg --only for the affected namespaces) to
prove no cross-leg regression.

## Deliverables

Branch `fix/demo-shard-window-mac`, push. Findings
`collab/general/1796520000000-qa-engineer-demo-shard-window-mac.codex-gpt-6.1-terra.findings.md`
(the eval site, the causal commit, the fix, every rc). Never merge to master
yourself — the master-green seat countersigns and lands.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
