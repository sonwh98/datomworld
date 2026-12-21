Completed-GMT: 2026-12-21 18:31:15 GMT
Completed-Local: 2026-12-22 01:31:15 +07 (Indochina Time)
Coding-Agent: qwen
Model: qwen4-max (qwen CLI)

# Relay hardening — all six review fixes implemented; execution gates BLOCKED (no shell in this session)

Worktree `/Users/sto/workspace/datomworld-android-app`, branch `feat/android-launcher-app` at
`915bd581c32a8388b7c74be8d4a1d607328a608d` (verified live via the worktree gitdir). Two files
modified, **uncommitted**. Fixes 1–2 (mandatory P2-1/P2-2) and 3–6 (all four optional P3s — each
was trivial) are implemented exactly as the reviewer prescribed, with two strengthenings noted
below.

**Blocker, stated plainly:** this session's runtime turned off `monitor` and `run_shell_command`
("Turned-off tools cannot be found or called here … If your task needs any of them, tell the user
what you could not do"). Therefore **no gate was executed**: no `cargo test`, no Gradle/APK build,
no JVM run, and **no commit, no push**. I did not route around the restriction through subagents
or any other indirection. Everything below marked RUN was actually performed (file reads, header
checks, code-path analysis); everything marked NOT RUN needs a shell-enabled seat. Copy-pasteable
commands, including the commit and push, are at the bottom. NO master ops were performed; the main
checkout received only an untracked copy of this findings file.

Stamp note: the brief's hand-written `Created-GMT: 2026-12-20 19:10:00` predates the review it
dispatches (completed 2026-12-21 18:22:03 GMT) by ~23 h — stamp drift; the completion stamps above
are a real reading (timeapi.io, no shell available for `date`).

## Per-fix diff summary

### Fix 1 — P2-1 (mandatory): relay length slot cross-checked against the delivered payload

`native/host_shim.c`, two hunks. The slot table gains the `in_len` column (same layout the stub's
own table already uses):

```diff
 static const struct {
     int8_t in;
+    int8_t in_len;
     int8_t out;
     int8_t out_cap;
 } relay_slots[] = {
-#define RELAY_SLOTS(id, name, in, in_len, out, out_cap, call) {in, out, out_cap},
+#define RELAY_SLOTS(id, name, in, in_len, out, out_cap, call) {in, in_len, out, out_cap},
     RELAY_ABI_FUNCS(RELAY_SLOTS)
 #undef RELAY_SLOTS
 };
```

`serve_client`, immediately after the payload is received, before `sync_surface` and dispatch:

```diff
         in = S.in_buf;
     }

+    /* The call's length argument must describe exactly the bytes delivered:
+     * the real library builds its input slice from that slot, so a client
+     * claiming more than it sent would read past the payload. The legitimate
+     * stub always frames the two equal. */
+    if (fn < RELAY_ABI_COUNT && relay_slots[fn].in >= 0 &&
+        a[relay_slots[fn].in_len] != (uint64_t)in_len) {
+        set_shim_error("relay: payload length does not match the length argument");
+        rc = -1;
+        goto respond;
+    }
+
     /* Every request, host calls included, first brings the real surface in step
```

Two deliberate strengthenings of the reviewer's snippet, both semantics-preserving on the target:

- `fn < RELAY_ABI_COUNT` guards the table index: host calls (fn 100/101) must not index the
  23-entry `relay_slots` table. The reviewer's snippet, placed literally anywhere before the
  `fn >= RELAY_ABI_COUNT` check, would itself be an OOB read for host calls.
- The comparison is `uint64_t` vs `(uint64_t)in_len` rather than `(size_t)a[...] != in_len`:
  identical on arm64 (64-bit `size_t`), and it also refuses a length slot wrapped past 2^32.

The refusal reuses the existing `goto respond` pattern (rc=-1, out_len=0, no payload): the stream
stays framed (header and payload were fully consumed), the connection stays up, and the refusal is
describable through `jolt_wgpu_last_error`'s shim-error branch. The malicious case from the review
(in_len=4 delivered, length slot claiming 2^31) is now refused before any slice is built.

**Happy-path proof (RUN, by full read of `relay_stub.c`):** every input-bearing export sets the
length slot and the wire `in_len` from the *same* length — `RELAY_IN_LEN(fn, len)` plus
`relay(fn, a, ptr, (uint32_t)len, …)` — so a legitimate frame always satisfies the cross-check,
including FN_7 attach (whatever handle/len the driver passes) and zero-length calls (0 == 0).
Functions without an input slot (`in == -1`) are exempt; their dispatch never references `in`.

### Fix 2 — P2-2 (mandatory): surfaceDestroyed aborts on the 10 s timeout

`native/host_shim.c`, tail of `Java_world_datom_earthmoon_Native_surfaceDestroyed`:

```diff
     if (timed_out) {
-        LOGE("surface release did not complete within %d ms", RELEASE_WAIT_MS);
+        LOGE("surface release did not complete within %d ms; aborting", RELEASE_WAIT_MS);
+        abort();
     }
```

`timed_out` is set only on `ETIMEDOUT` with `S.thread_alive` still true; `abort()` runs after the
mutex unlock and the orphan-window release, on the UI thread. `stdlib.h` was already included.
Both doc comments updated (the `RELEASE_WAIT_MS` definition comment and the function comment) to
state the crash-on-timeout contract.

**Behavior change, disclosed:** a release wedged past 10 s now crashes the app cleanly (SIGABRT,
one `EarthMoon` logcat line) instead of returning while the swapchain may still own the window —
an ABI-respecting detach cannot happen off the attaching thread, so returning would let the
framework free a surface the program may still present to (device-lost/UB). Normal
background/rotation releases complete in milliseconds and are unaffected. This is exactly the
trade the reviewer prescribed; the round's own one-off ANR + dequeueBuffer timeout is the
plausibility evidence.

### Fix 3 — P3-1 (optional, included): authenticate the client and close the listener

`native/host_shim.c`, `render_main` accept path — both halves of the reviewer's "and/or":

```diff
             } else {
-                client = accepted;
-                LOGI("program connected");
+                struct ucred cred;
+                socklen_t cred_len = sizeof cred;
+                if (getsockopt(accepted, SOL_SOCKET, SO_PEERCRED, &cred, &cred_len) != 0 ||
+                    cred.pid != S.child) {
+                    LOGW("refusing a relay client that is not the jolt child");
+                    close(accepted);
+                } else {
+                    client = accepted;
+                    /* The child connects once; closing the listener ends any
+                     * unauthenticated reconnection after it dies. */
+                    close(S.listen_fd);
+                    S.listen_fd = -1;
+                    unlink(S.sock_path);
+                    LOGI("program connected");
+                }
             }
```

- **Header availability verified (RUN)** against the exact NDK 27 sysroot `build.sh` uses
  (`~/.local/share/mise/installs/android-sdk/1.0/ndk/27.0.12077973/…/sysroot/usr/include`):
  `sys/socket.h:121` defines `struct ucred { pid_t pid; uid_t uid; gid_t gid; }` unconditionally;
  `SO_PEERCRED` is 17 via `asm-generic/socket.h`. No new include needed; `pid_t` vs `pid_t`
  comparison, no unused variables — clean under `-std=c11 -Wall -Wextra -Werror` by inspection.
- An impostor connecting before the child is refused (listener stays open for the real child).
  After the first authenticated accept the listener is closed and the socket file unlinked, so no
  reconnection is possible for the rest of the run. `shutdown_render`'s close/unlink is guarded by
  `listen_fd >= 0` (no double close/unlink), and the poll set is rebuilt from `S.listen_fd` each
  iteration, so the closed listener drops out naturally.
- **No legitimate functionality lost:** nothing respawns the child (the stub `_exit(70)`s on
  transport loss; the README documents the child self-exiting ~100 ms after the host socket
  closes), so after child death + disconnect the render thread idles until stop, exactly as before.
- `S.child` is read on the render thread under the file's existing "set by start(), read-only while
  the render thread runs" contract (same pattern as `reap_child`); the child cannot connect before
  a full execve + jolt startup, long after `start()` stores the pid.

### Fix 4 — P3-2 (optional, included): chmod 0600 after bind

`native/host_shim.c`, `start()`:

```diff
     rc = bind(S.listen_fd, (struct sockaddr *)&addr, sizeof addr);
     if (rc == 0) {
+        /* Owner-only, independent of the process umask: this socket is the
+         * child's door to the GPU. */
+        rc = chmod(S.sock_path, 0600);
+    }
+    if (rc == 0) {
         rc = listen(S.listen_fd, 1);
     }
```

A chmod failure propagates through the existing error path (close fd, return -1). `sys/stat.h`
already included.

### Fix 5 — P3-3 (optional, included): spawn failure stops the half-started shim

`native/host_shim.c`, `start()`:

```diff
     S.child = spawn_child();
     if (S.child < 0) {
         LOGE("could not start the program");
+        /* Stop the half-started shim on the render thread instead of leaving
+         * it waiting for a child that will never connect. */
+        pthread_mutex_lock(&g_mu);
+        S.stopping = 1;
+        S.release_request++;
+        pthread_mutex_unlock(&g_mu);
+        wake_render();
         return -1;
     }
```

Mirrors `stop()` exactly (stopping + release_request bump + wake, under `g_mu`). The render thread
wakes, `sync_surface` returns 1, `shutdown_render` releases any window, closes/unlinks the
listener, frees the input buffer and broadcasts; the next `start()`'s `join_previous` joins it.
No half-started shim left behind the crash dialog.

### Fix 6 — P3-4 (optional, included): zip-slip guard compares root + separator

`app/src/main/java/world/datom/earthmoon/MainActivity.kt`, `installProgram()`:

```diff
-                require(target.canonicalPath.startsWith(root)) { "Earth/Moon: bad zip entry ${entry.name}" }
+                require(target.canonicalPath.startsWith(root + File.separator)) { "Earth/Moon: bad zip entry ${entry.name}" }
```

`canonicalPath` on both sides plus the separator defeats both `../` traversal and the
sibling-prefix case (`…/home-evil` no longer passes a `…/home` prefix test). **Minor behavior
change, disclosed:** an entry resolving to the home directory itself (e.g. name `.`) is now
rejected; no legitimate `program.zip` entry does this (all entries are files/dirs under home).

## Verification

### RUN in this session (static, no shell available)

- Full read of `relay_stub.c`: the length-slot/wire-length equality proof for Fix 1 (above).
- NDK 27 sysroot header check for `struct ucred` / `SO_PEERCRED` (exact paths above).
- Re-read of every edited region in context: brace/paren balance, declaration placement, the
  `goto respond` path (all locals declared at function top; `out=NULL`, `cap=0`, `out_len=0` at
  the new refusal point), listener lifecycle, chmod error path, spawn-failure teardown path,
  abort placement after unlock. No compiler was available; this is inspection, not a build.
- Branch tip verified live: `915bd581c32a8388b7c74be8d4a1d607328a608d` on
  `feat/android-launcher-app`; the two modified files are the only worktree changes.

### NOT RUN — blocked by the session's disabled shell tools

| Gate | Command | Baseline to expect |
| --- | --- | --- |
| Rust (JNI shim's Rust side) | `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback` | prior rounds: 67–68 passed, 0 failed (with `test-panic` added). **No Rust file changed** — the fix is C-side; this is a regression check of the untouched slice-building code (`legacy.rs:49-55`). |
| Full APK | `EARTHMOON_ASSETS=/Users/sto/workspace/datomworld/build/assets bash tools/earth-moon-launcher-app/build.sh build` | BUILD_RC=0; 23 exports; LOAD alignment 0x4000; 8 libs in the APK. The script compiles `host_shim.c` with the NDK clang (`-std=c11 -Wall -Wextra -Werror`) and runs `gradle --no-daemon -q assembleDebug` — this is the established path. Note: the brief says "via mise flutter", but the repo's established launcher-APK path is `build.sh` with the mise-managed NDK/SDK and Android Studio's JBR; the README explicitly says **do not run the build under `mise exec`** (pinned Rust lacks the android target). The Flutter module's `android/` project is separate and untouched. |
| JVM earth-moon namespaces | `clojure -M:test -n datomworld.demo.earth-moon-scene-test -n datomworld.demo.earth-moon-input-test -n datomworld.demo.earth-moon-mac-test` | 24 tests / 191 assertions, 0 failures, 0 errors (both prior rounds). **No cljc file changed** — unaffected by construction, still owed as a gate. |
| Relay "mocked launcher checks" | — | **No such committed harness exists in this tree.** Searched: `bb.edn` (no relay task), `tools/earth-moon-launcher-app/` (no test files), `native/jolt-wgpu/probes/android/` (a cdylib probe, not a relay mock), glob `**/*relay*test*` (nothing). The reviewer's own "What the reviewer RAN" list contains no relay mock tests either (JVM, event machines, readelf, unzip, merge fidelity). The brief's item appears to refer to the engineering round's emulator lifecycle checks (Home/rotation/Recents/force-stop), which need the emulator + adb. If a mocked relay harness is wanted, it does not exist yet and would be new scope. |
| Commit + push | see below | not executed — no shell. |

## Commands for the orchestrator (or a shell-enabled seat)

```bash
cd /Users/sto/workspace/datomworld-android-app

# gates
cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback
EARTHMOON_ASSETS=/Users/sto/workspace/datomworld/build/assets \
  bash tools/earth-moon-launcher-app/build.sh build
clojure -M:test -n datomworld.demo.earth-moon-scene-test \
  -n datomworld.demo.earth-moon-input-test -n datomworld.demo.earth-moon-mac-test
git diff --check

# commit on the branch + push (NO master ops)
git add tools/earth-moon-launcher-app/native/host_shim.c \
        tools/earth-moon-launcher-app/app/src/main/java/world/datom/earthmoon/MainActivity.kt \
        collab/dao-postgraphics/1797730400000-engineer-relay-hardening.qwen.findings.md
git commit -m "fix(android): harden the launcher relay per cross-family review

P2-1: serve_client cross-checks the call's length slot against the delivered
payload before dispatch (closes the malicious-client OOB read).
P2-2: surfaceDestroyed aborts on the 10 s release timeout instead of returning
while the swapchain may still own the window.
P3-1: SO_PEERCRED.pid == child on accept; listener closed after the first
authenticated accept.
P3-2: chmod 0600 on the relay socket after bind.
P3-3: spawn_child failure stops the half-started shim (stopping + wake).
P3-4: zip-slip guard compares root + File.separator."
git push origin feat/android-launcher-app
```

The emulator lifecycle re-check (Home release/re-adopt, rotation, Recents dismissal) is owed on
the rebuilt APK before real-device rollout, per the review's gating; it needs the shared emulator
and was not reachable from this session.

## Files

Modified (2):

```
tools/earth-moon-launcher-app/native/host_shim.c                                    (915 -> 957 lines, +42)
tools/earth-moon-launcher-app/app/src/main/java/world/datom/earthmoon/MainActivity.kt (1 line)
```

New (this report, identical copies):

```
collab/dao-postgraphics/1797730400000-engineer-relay-hardening.qwen.findings.md   (worktree, beside the committed prompt — ready to commit)
/Users/sto/workspace/datomworld/collab/dao-postgraphics/1797730400000-engineer-relay-hardening.qwen.findings.md   (main checkout, beside this seat's stdout.log — untracked, not a master op)
```

No other file touched. No test weakened (no test file changed at all). No commit, no push, no
master ops, nothing staged.
