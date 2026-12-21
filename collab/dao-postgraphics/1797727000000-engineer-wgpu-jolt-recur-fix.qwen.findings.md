Completed-GMT: 2026-12-21 08:33:03 GMT
Completed-Local: 2026-12-21 15:33:03 +07

# P3 fix — jolt invalid-recur in dao/postgraphics/wgpu.jolt (qwen seat)

Brief: `collab/dao-postgraphics/1797727000000-engineer-wgpu-jolt-recur-fix.prompt.md`
Worktree: `/Users/sto/workspace/datomworld-fix-recur`, branch `fix/jolt-invalid-recur` (off origin/master `389d1dcb3`). NO master ops performed.
Clock note: header readings are the real `date` outputs taken at the end of the final execution round (this seat has no shell of its own; see Execution path).

## Status

- **Fix applied and verified**: one line at `src/jolt/dao/postgraphics/wgpu.jolt:317`. Minimal trigger red→green, fixed namespace loads clean under the pinned host jolt, JVM dependency test green (44 assertions), and the fix shape proven at the regression commit `403b45d72` itself (G5).
- **G3 jolt batch check: environmentally blocked in this seat** (Metal "no adapter" under the executor's OS sandbox). The correct batch-ABI dylib was built from worktree sources and ABI-verified; the check fails at device open, before any `poll!`/recur code path. Owner command below.
- **Commit + push: BLOCKED by the executor sandbox** (writes to the shared `.git` denied). The fix is applied in the worktree, unstaged. Copy-pasteable delivery commands below. This is the one deliverable this seat could not complete.

## Fix choice

Chosen shape (brief option 1): `(recur snapshot (boolean false))` at line 317.

```diff
diff --git a/src/jolt/dao/postgraphics/wgpu.jolt b/src/jolt/dao/postgraphics/wgpu.jolt
index 942ff83c6..7b625e47e 100644
--- a/src/jolt/dao/postgraphics/wgpu.jolt
+++ b/src/jolt/dao/postgraphics/wgpu.jolt
@@ -314,7 +314,7 @@
                          (let [n (checked (c-poll (ctx-id ctx) (if w? 1 0) p capacity))]
                            (if (> n capacity) n (ffi/read-array p n)))))]
           (if (number? snapshot)
-            (recur snapshot false)
+            (recur snapshot (boolean false))
             (let [events (binary/decode-poll snapshot layout)]
               (if (seq slot-map)
                 (mapv (fn [ev]
```

Why: the v10 Phase 1 change initialized the loop local as `w? (boolean wait?)`, which jolt's analyzer infers as a **primitive boolean** local. Wrapping the recur argument in `(boolean …)` matches that primitive and keeps the wait flag unboxed across the capacity-retry loop — preserving the primitive-inference intent. The alternative (dropping `boolean` from the binding init) would instead abandon the intent and re-box `w?` on every iteration; rejected for that reason. Both shapes analyze clean per the discovery round; this is the one that keeps the semantics the regression commit intended.

## Execution path (disclosure)

This qwen session has **no shell**: `run_shell_command` and `monitor` are both turned off session-wide (confirmed for subagents too), and the `claude-code` adapter is not installed (`spawn claude-agent-acp ENOENT`). All commands below were executed by the **codex executor lane** (Agent tool, `subagent_type: codex`, foreground) in the worktree, under its OS sandbox. Outputs are its verbatim captures. The sandbox blocked exactly two things: GPU access (G3) and writes to the shared git dir `/Users/sto/workspace/datomworld/.git` (worktree metadata, `index.lock` → commit/push). No sandbox escape was attempted.

**jolt used:** `/Users/sto/workspace/datomworld/build/tools/jolt/bin/jolt` — the repo-pinned host build (fork pin `45fe5194b76c25bb94175b9eb3bff122916c82a8` per `jolt-toolchain.edn`, materialized by `bb bootstrap:jolt` in the main tree), with `JOLT_CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme` (mise-pinned Chez 10.4.1) via `. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh`. All jolt commands ran from the worktree root so `-Srepro -M:jolt` resolves the worktree's `deps.edn` source paths. The Android binary `/tmp/w5e-e1/jolt-v0.8.32-aarch64-android/jolt` was NOT used (Android ELF, not runnable on this macOS host).

## Gates

### G1 — minimal trigger (discovery-round reproduction) — PASS

From the worktree root, `$JOLT` as above.

a) BAD shape — **rc=1** (regression reproduced):
```sh
$JOLT -Srepro -M:jolt -e '(loop [w? (boolean true)] (if w? (recur false) :done))'
```
```text
error[analyze/invalid-recur]: recur arg for primitive local: w? is not matching primitive, had: java.lang.Boolean, needed: boolean
 --> 1:34
```

b) FIXED shape — **rc=0**:
```sh
$JOLT -Srepro -M:jolt -e '(loop [w? (boolean true)] (if w? (recur (boolean false)) :done))'
```
```text
:done
```

c) control (unboxed-init binding) — **rc=0**:
```sh
$JOLT -Srepro -M:jolt -e '(loop [w? true] (if w? (recur false) :done))'
```
```text
:done
```

### G2 — the fixed file loads under jolt — PASS

`dao.nao.wgpu` (the batch-check lane) does **not** require `dao.postgraphics.wgpu`, so this is the leg that loads the fixed file (analyzer + top-level load, demo dylib via `JOLT_WGPU_LIBRARY`):

```sh
JOLT_WGPU_LIBRARY=/Users/sto/workspace/datomworld/build/native/macos/jolt-wgpu/lib/demo/libjolt_wgpu.dylib \
  $JOLT -Srepro -M:jolt -e "(require 'dao.postgraphics.wgpu) (println :wgpu-ns-loaded)"
```
**rc=0**, output:
```text
:wgpu-ns-loaded
```
No analyzer errors.

### G3 — jolt batch check — ENVIRONMENTALLY BLOCKED (not a code failure)

Command (per `native/jolt-wgpu/README.md`, from repo root):
```sh
JOLT_WGPU_BATCH_LIBRARY=/Users/sto/workspace/datomworld-fix-recur/native/jolt-wgpu/target/release/libjolt_wgpu.dylib \
  $JOLT -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt
```
**rc=1**, verbatim:
```text
Unhandled exception (AssertionError): Assert failed: [#:dao.nao.wgpu{:device :batch-check, :epoch 0, :event :dao.nao.wgpu/lost, :reason :unsupported, :detail "open: no adapter: No suitable graphics adapter found; noop support not compiled in, vulkan support not compiled in, metal found no adapters, dx12 support not compiled in, gl support not compiled in, webgpu support not compiled in"}]
(= 1 (count (evidence :dao.nao.wgpu/ready)))
 at ./test/dao/nao/wgpu_batch_check.jolt:39:1
```

Three environment obstacles were worked through to reach this point:
1. Fresh worktree lacked the gitignored crypto wrapper `dao.host.hash` loads → symlinked the main tree's qualified build (see Setup).
2. The main tree's `build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib` AND `native/jolt-wgpu/target/release/libjolt_wgpu.dylib` are **stale legacy-ABI builds** (identical sha256 `0b3eb8ff63fa321863a6700d537a740845e18dfd9d654163bd5ea7e502e5c54a`, 18-symbol r4/v10 ABI, no `jolt_wgpu_abi_version`) → first G3 attempt failed with `foreign-procedure: no entry for "jolt_wgpu_abi_version"`.
3. Rebuilt the production crate **from worktree sources**: `cargo build --release --locked --manifest-path native/jolt-wgpu/Cargo.toml` (34s, rc=0). Resulting dylib `native/jolt-wgpu/target/release/libjolt_wgpu.dylib`, sha256 `8fee218e46c2acd4738c609dba33e88ee37dece779a8b58b7a54c60ef09f20a6`, `nm -gUj` verified the batch ABI: `_jolt_wgpu_abi_version`, `_jolt_wgpu_open`, `_jolt_wgpu_submit_batch`, `_jolt_wgpu_poll_facts` (+ `_attach_surface`, `_close`, `_detach_surface`, `_last_error` and the 4 objc2 registration globals).

With the correct dylib, the check reaches device open and Metal reports no adapters — the codex executor's OS sandbox blocks GPU access (the P3 sign-off lineage ran this check green on this machine in an unsandboxed interactive session). The failure is at `open`, before any `poll!`/recur path, so it neither validates nor invalidates the fix; the analyzer regression is independently proven fixed by G1/G2/G5.

**Owner completion command** (interactive macOS session, from the worktree root):
```sh
. /Users/sto/workspace/datomworld/build/tools/jolt-env.sh
JOLT_WGPU_BATCH_LIBRARY=/Users/sto/workspace/datomworld-fix-recur/native/jolt-wgpu/target/release/libjolt_wgpu.dylib \
  "$JOLT_HOME/bin/jolt" -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt
# expect rc=0 and a line starting P3U2_JOLT_CHECK
```

### G4 — JVM lane unaffected — PASS

```sh
clojure -M:test -n dao.nao.wgpu.dependency-test
```
**rc=0**, verbatim summary (two pre-existing codox deprecation warnings from latte-kernel's deps.edn elided; they are unrelated to this change):
```text
Running tests in #{"test"}

Testing dao.nao.wgpu.dependency-test

Ran 1 tests containing 44 assertions.
0 failures, 0 errors.
```

### G5 — proof at the regression commit 403b45d72 — PASS

`git worktree add` was sandbox-denied (`could not create directory of '/Users/sto/workspace/datomworld/.git/worktrees/recur-regress-403b45d72': Operation not permitted`), so the scratch was materialized read-only from the object store:
```sh
mkdir -p /tmp/recur-regress-403b45d72
git archive 403b45d72 | tar -x -C /tmp/recur-regress-403b45d72   # both pipeline stages rc=0
```
All commands below ran from `/tmp/recur-regress-403b45d72` with the same jolt env.

a) BEFORE the fix, BAD trigger — **rc=1** (red at the regression commit):
```text
error[analyze/invalid-recur]: recur arg for primitive local: w? is not matching primitive, had: java.lang.Boolean, needed: boolean
 --> 1:34
```
b) The recur sat at **line 289** in that commit's file (the file grew to 317 by master tip). One substitution applied:
```sh
grep -n '(recur snapshot false)' src/jolt/dao/postgraphics/wgpu.jolt   # → 289: (recur snapshot false)
perl -pi -e 's/\(recur snapshot false\)/(recur snapshot (boolean false))/' src/jolt/dao/postgraphics/wgpu.jolt
grep -c '(recur snapshot (boolean false))' src/jolt/dao/postgraphics/wgpu.jolt   # → 1
grep -c '(recur snapshot false)' src/jolt/dao/postgraphics/wgpu.jolt             # → 0 (rc=1, zero matches)
```
c) AFTER the fix, namespace load (same G2 command, demo dylib) — **rc=0**, `:wgpu-ns-loaded`. No crypto wrapper needed for this ns.
d) Cleanup: `rm -r /tmp/recur-regress-403b45d72` rc=0; `test ! -e` confirmed absent. (The executor's policy rejected `rm -rf` style; the non-force form succeeded.)

This proves the chosen fix shape matches the regression: red at `403b45d72` before, green after the identical one-liner.

## Commit + push — BLOCKED, handback commands

The codex executor's sandbox denies writes to the shared git dir. Single authorized attempt:
```sh
git add src/jolt/dao/postgraphics/wgpu.jolt
```
```text
fatal: Unable to create '/Users/sto/workspace/datomworld/.git/worktrees/datomworld-fix-recur/index.lock': Operation not permitted
```
rc=128. No commit, no push, no workaround attempted. `git status --short` still shows exactly ` M src/jolt/dao/postgraphics/wgpu.jolt`; HEAD remains `389d1dcb3`.

**Owner/orchestrator delivery commands** (from `/Users/sto/workspace/datomworld-fix-recur`; the fix is already applied in the worktree):
```sh
git add src/jolt/dao/postgraphics/wgpu.jolt
git commit -m "fix(p3): jolt invalid-recur in wgpu.jolt recur (red since 403b45d72)"
git push -u origin fix/jolt-invalid-recur
# then commit this findings file on the same branch, e.g.:
git add collab/dao-postgraphics/1797727000000-engineer-wgpu-jolt-recur-fix.qwen.findings.md
git commit -m "docs(collab): qwen findings - jolt invalid-recur fix verified (G1/G2/G4/G5 green; G3 + commit/push handback)"
git push
```
Per the fix-branch merge bar (previously-failing test re-running green), the analyzer regression is proven fixed by G1b/G2/G5; G3 is the remaining integration confirmation for an interactive session.

## Setup performed in the worktree (all gitignored, no tracked changes)

- `build/native/darwin-arm64/jolt-crypto` → symlink to `/Users/sto/workspace/datomworld/build/native/darwin-arm64/jolt-crypto` (qualified wrapper; `dao.host.hash` resolves it from repo root, no env override). `git check-ignore build/native` confirmed ignored.
- `native/jolt-wgpu/target/` — fresh production cargo build from worktree sources (batch ABI dylib above). `git status` confirms neither appears as a change.
- Main tree left untouched (its stale dylibs were only read/nm'd; the worktree build used its own target dir).

## Gate summary

| Gate | Result |
|---|---|
| G1a BAD trigger | rc=1 invalid-recur (reproduced) |
| G1b FIXED trigger | rc=0 `:done` |
| G1c control | rc=0 `:done` |
| G2 fixed ns load | rc=0 `:wgpu-ns-loaded`, no analyzer errors |
| G3 jolt batch check | blocked: Metal no-adapter under executor sandbox (correct batch dylib built + ABI-verified; owner command above) |
| G4 JVM dependency-test | rc=0, 1 test / 44 assertions, 0 failures, 0 errors |
| G5 regression-commit proof | red before / green after at 403b45d72, exactly one substitution |
| Commit + push | blocked: sandbox denies shared-.git writes (handback commands above) |
