Created-GMT: 2026-11-28 (dispatched by the Gambit orchestrator seat, glm)
Coding-Agent: agy
Session-ID: codex (CODEX_SESSION_ID; report captured from the colliding agy path before overwrite)

# Cross-family review of the p2final consolidation

Role: VM Runtime Engineer (adversarial cross-family review)  
Review runtime: Codex. The Coding-Agent field preserves the dispatch header. The session identifier comes from `CODEX_SESSION_ID`.  
Scope: `4edb3460..060d0d43`, Jolt `gambit-ffi-p2-final`. HEAD resolved to `060d0d43ee8fe1d1308196ea4e2202ebbd4f9212`. This is one first-parent consolidation merge with second parent `5c302a30`. Diff is 16 files, +1030/-112. Datomworld source checkout was `93efffef57d3b1f8ef73f1fcd38fbf26f7c3b7e1`, with no tracked changes under `src/` at inspection.

## Claim verdicts

1. **Native durable file and DHT stores — normal-path mechanism verified, error handling fails Q1.** The shared `dao/space/store/fs.cljc:367–398` writes a uniquely named same-directory temp, then renames it over HEAD and syncs the directory. Gambit opens the temp exclusively, writes through a native port, uses `force-output` level 1 (the installed Gambit manual specifies POSIX `fsync`), and closes in `dynamic-wind` before rename (`host/gambit/yin/file.ss:175–179,208–242`). A process killed before rename leaves the prior HEAD. A torn content-log frame remains possible, as expected for length-prefix plus payload, and Gambit stops further appends after write/sync failure; the shared scanner handles the validated recovery cut. Recursive mkdir accepts a competing mkdir only when reclassification sees a directory (27–39). Chez's corresponding adapter is Datomworld `src/jolt/dao/posix/file.jolt` with the Jolt native POSIX library. Its exclusive create, checked full write, sync, close, rename, and directory sync sequence (586–649) agrees in the ordinary case. Two handle-lifecycle defects below affect failure behavior. The private bridge meets the traced blocking/callback portion of C4 and fails the review brief's literal C-entry criterion.
2. **Composition and compiled-boot coexistence — wiring preserved.** The Gambit overlay wraps the shared composition and merges Gambit host modules into its engine inputs (`host/gambit/yin/jolt/gambit/yin.jolt:27–75`). The shared `yin/repl/main.cljc:449–507` checks quiescence and transport admission, opens and installs the replacement, and only then retires the old store. Failed installation releases the new store. Startup alone handles `state.edn` (616–625, 730). Local driver dispatch handles `use-store` before the remote queue (`yin/repl/driver.cljc:439–449`), and the server rejects it (`yin/repl/serve.cljc:355`). The special `dht:` memory path still joins a solo node over `:mem`, with its existing payload budget. The diagnostic gate still witnesses selected-store put/get, the portable request ring, native UDP loopback and close, and the public C4 refusal. It drops the erstwhile durable-refusal and empty-scratch assertions because durable opens are enabled. `eval-test.ss` adds the random-bounds witness, `rt-core.ss` preserves exact-integer RNG draws and adds the real draw branch, and `yin-repl-driver.ss` adds the file seam include. The strict compiled warm probe switched from mem to a fresh file store, evaluated a definition, got the expected quiescence refusal, reset, switched to mem, and reopened the same file store. It reported the recovered HEAD and one transaction, and its saved startup profile still read `{:index-store "mem"}`.
3. **Seed and load path — verified for the seed and checked for session cache invalidation.** `gambitseedcheck` passed a fresh Chez mint against both checked-in Gambit artifacts. `build-yin-session.py:36–49,71–80,109–111` hashes source path names and contents, including the Gambit file overlay, the newly globbed `yin/file.ss`, bridge source and object, and the kernel. It keeps locked, verified cache lookup and rechecks the inputs before publish. `yin-repl-driver.ss:6,97–107` loads the Scheme seam and orders the Gambit overlay ahead of shared POSIX sources. Live input deliberately clears the initializer table (32–37), so any never-initialized namespace first needed after startup uses the normal source loader. The new key was `138902745b339d2893e3c2241a2b68f275793e63f87bd774056cac90eefeb226`. The completed capture included the Gambit `dao.posix.file` initializer. The bounded continuation rechecked that key and used the checked-in compilation and artifact-manifest helpers to compile 42 units. The stock launcher then reported this compiled key and completed the warm switch probe. The initial strict launcher had hit its watchdog during the cold capture. The warm startup timing itself was outside this review's measurements.
4. **Crash durability gate — fails the stated acceptance claim.** `test/gambit/yin-dht-durable.py:231–240` sends `(quit)`, requires `Bye` and exit 0, then creates a distinct process that resumes from `state.edn`. Process-group SIGKILL appears only in exceptional cleanup (46–50). The restart checks a manifest address from HEAD and a concrete Jing value; it checks more than exit status. Shared recovery eagerly walks the manifest's index trees and checks their counts (`dao/space/store.cljc:192–253`), so successful open is evidence of traversability. The gate never checks the user witness among the recovered datoms. The Jing value is materialized independently of the code index (`test/gambit/fixtures/yin-durable.jolt:57–67`), and the restart fixture exposes only the recovered manifest field. The gate also stops the UDP peer cleanly after live value and on-disk digest checks and does not reopen the peer. The stock source gate timed out at the review's outer deadline. Its file writer produced the expected value and HEAD, and the DHT writer's log contained the witness. The peer's log was empty. A compiled diagnostic launcher reran the same assertions and raised `dht-peer: missing replicated …` at line 204. Its file leg also reached cross-process rival refusal. The process-restart legs remained unverified in these runs.

## Findings

### P0

- **The review brief's literal same-thread C-entry criterion fails.** The Gambit thread executing `joltffi-await-file` calls the private `start`, `poll`, and `release` wrappers directly through `c-lambda` (`host/gambit/ffi/joltffi-bridge.scm:470–496`). The emitted C wrappers call those functions directly (`build/gambit-ffi/joltffi-bridge.c:2313,2352,2379`). This is a traced failure of the brief's explicit P0 criterion for C entry from the GC-capable Gambit thread.
- The owner's earlier p2 brief (`collab/jolt/1795240000000-engineer-p2-durable-dht-gambit.prompt.md:22–35,80–84`) defines C4 in terms of GC-unsafe blocking FFI and foreign-thread callbacks. Under that boundary this trace shows no worker-side Scheme entry and no filesystem syscall in the three C wrappers. Submission allocates/copies and creates a detached pthread. The worker performs lock/open/close, truncate, directory fsync, and access entirely in C. Gambit sleeps between atomic polls (`189–315,470–496`). Ordinary file operations and file fsync use the documented Gambit-native I/O exception for regular local files. I observed no GC freeze and did not qualify latency on stalled or network filesystems. Public blocking declarations still route to the refusal.

### P1

- **A failed unlock submission strands a real POSIX lock until process exit.** `host/gambit/yin/file.ss:97–103` erases both ownership entries before it submits the close. The submit path can fail before any worker runs (allocation, pthread setup or creation at `host/gambit/ffi/joltffi-bridge.scm:267–298,478–491`). The Jolt close marks the handle closed before calling unlock (`host/gambit/yin/dao/posix/file.jolt:49–53`). Shared FS teardown swallows that exception and removes its separate claim (`dao/space/store/fs.cljc:222–226,257–272`). The injected submission failure cleared the fd entry to `#f` and a real rival process was refused until Gambit exited. This failure can make a completed switch away from a store appear to release it while peers still cannot acquire it. Retain ownership until the worker accepts disposal, and preserve a way to retry a submission failure. The acquisition side also needs unwind protection for an exception during the second identity lookup after the worker has handed over the fd (82–95). That additional path was reviewed statically.
- **The gate does not test kill-and-reopen or the identity of recovered datoms.** This is the release-gate gap in claim 4. Kill the exact writer process group after an acknowledged publication, check its signal status, reopen in a fresh process, and check the expected witness in the installed index. Exercise the pre-rename interruption separately if atomic replacement is part of the acceptance proof. The existing clean restart and UDP assertions are useful and should stay.

- **Peer persistence failed the existing assertion on the compiled retry.** Both nodes reported bound UDP ports and the source log contained the witness. The peer log remained empty through the gate's bounded polling. The failure reports `test/gambit/yin-dht-durable.py:204`. This review did not isolate the cause within the gate, transport, or environment. Treat replicated durability as unqualified for the pin.

### P2

- **A closed Gambit content handle can truncate the reopened inode.** The Jolt `truncate!` wrapper skips `:closed`, and the Scheme implementation opens by path and checks only inode/device (`host/gambit/yin/dao/posix/file.jolt:18–24,49–53`, `host/gambit/yin/file.ss:162–173`). I closed a synced 6-byte log, reopened it, then truncated through the original closed Scheme handle. The live handle saw length fall from 6 to 0. Chez truncates through `fd-of` (`src/jolt/dao/posix/file.jolt:274–280`), which rejects release. The normal recovery caller invokes truncate on the newly opened log, so no ordinary Yin data-loss path was established. Guard operations that bypass the Gambit port's closed check.
- **The log’s post-open stat checks the pathname, leaving a replacement window.** `host/gambit/yin/file.ss:114–126` can record the identity of a replacement instead of the open port, and `162–164` can then truncate the replacement. Chez works with the opened descriptor. The directory lock excludes cooperating writers. An external path replacer is required, so this is a parity and hardening issue.

### P3

- **The canonicalization commentary is wrong on the reviewed runtime.** The local Gambit 4.9.8 probe resolved a symlink to the real directory and resolved `alias/../target` through the symlink target's parent. `path-normalize` also refused a nonexistent input. The description of this call as lexical in `host/gambit/yin/file.ss:41–54`, the overlay comment, and the FFI README misstates the observed behavior. The direct alias test still exercises the raw lock seam, which also tracks inode/device.
- The checked-out Datomworld launcher banner and manual still describe the previous Gambit capabilities. `git apply --check` accepted the supplied launcher patch. The pin decision should account for those user-facing descriptions.
- Successful unlock replaces holding-table entries with `#f` instead of removing keys (`host/gambit/yin/file.ss:97–101`). A Gambit `table-length` probe confirmed `#f` occupies an entry. A long-lived session that cycles through distinct lock inodes retains those keys. Deleting keys after successful disposal would also address this during the P1 fix.
- The static scanner's two debug-print flags are the gate receipts and their directory path.

## Commands and outcomes

Commands below ran in the Jolt worktree except the Datomworld launcher patch check. Read-only inspection used `nl`, `sed`, and `rg` on the paths cited above, the installed Gambit manual, and the earlier p2 owner brief.

**Target, full diff, and merge fidelity**

```sh
git status --short
git show --stat 060d0d43
git rev-parse HEAD
git diff 4edb3460 HEAD
timeout 45s git show 060d0d43
timeout 45s git diff 4edb3460 HEAD -- host/gambit/eval-test.ss host/gambit/rt-core.ss host/gambit/yin-repl-driver.ss host/gambit/build-yin-session.py test/gambit/fixtures/yin-dht-probe.jolt test/gambit/yin-dht-probe.sh host/gambit/yin/jolt/gambit/yin.jolt
git diff --check 4edb3460 HEAD
git -C ../datomworld rev-parse HEAD
git -C ../datomworld status --short -- src
```

Reviewed combined and first-parent diffs. No whitespace findings. The read-only sandbox emitted xcrun cache warnings during these reads.

**Automated review**

```sh
timeout 60s python3 /Users/sto/workspace/datomworld/.agents/skills/code-review-pr/scripts/pr_reviewer.py analyze --target 4edb3460..060d0d43 --repo-dir "$PWD"
```

Exit 0. Reported 16 files and two benign receipt-print flags.

**Requested foreground gate run**

```sh
export JOLT_CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme
export GAMBIT_PREFIX=/Users/sto/.local/share/mise/installs/gambit/4.9.8
export TMPDIR="$PWD/build"
timeout --kill-after=10s 1800s make CHEZ="$JOLT_CHEZ" GAMBIT_PREFIX="$GAMBIT_PREFIX" gambitdht-durable gambityinrepl
```

Exit 124 at the 1,800-second outer deadline while running gambitdht-durable. Source digests and seven local toolchain inputs verified on darwin-arm64. The combined make did not reach the REPL target. Receipts are build/gambit-dht-durable/run._k5ge0tx.

**Byte-fixpoint**

```sh
export TMPDIR="$PWD/build"
timeout --kill-after=10s 240s make CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme gambitseedcheck
```

Exit 0. gambitseedcheck reported that both checked-in seed files are current with the sources.

**Strict compiled durable switch**

```sh
export TMPDIR="$PWD/build"
export JOLT_GAMBIT_YIN_MODE=compiled
export JOLT_GAMBIT_YIN_CACHE="$PWD/build/gambit-yin"
probe=$(mktemp -d "$PWD/build/p2final-compiled.XXXXXX") || exit
printf 'Compiled probe directory %s\n' "$probe"
{
  printf '(use-store "file:%s/store")\n' "$probe"
  printf '(def p2final-compiled-witness 7331)\n(use-store :mem)\n(reset)\n'
  printf '(use-store "file:%s/store")\n' "$probe"
  printf '(quit)\n'
} | timeout --kill-after=10s 1200s sh host/gambit/ffi/watchdog.sh 1190 /Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi host/gambit/yin-repl-native.ss /Users/sto/workspace/datomworld --dir "$probe/state" --index-store mem
```

Exit 124 at the 1,190-second inner watchdog during cold namespace capture, before a prompt. Capture later completed and the bounded continuation produced the cache verified by the warm smoke.

**Symlink semantics**

```sh
probe=$(mktemp -d "$PWD/build/p2final-native.XXXXXX") || exit
mkdir -p "$probe/actual/child" "$probe/actual/target" "$probe/target"
ln -s "$probe/actual/child" "$probe/alias"
P2_PROBE="$probe" timeout 10s /Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi -e '(let ((root (getenv "P2_PROBE"))) (for-each (lambda (suffix) (write (path-normalize (string-append root suffix))) (newline)) (list "/alias" "/alias/../target" "/actual/target" "/target")))'
```

Exit 0. Printed the resolved actual/child, actual/target, actual/target, and target directories in that order. An additional read-only GSI call to path-normalize on /tmp/link/../ threw no-such-file.

**Injected unlock failure**

```sh
probe=$(mktemp -d "$PWD/build/p2final-lock.XXXXXX") || exit
cat > "$probe/probe.scm" <<'SCM'
(define jolt-nil 'nil)
(define (register-host-methods! . _) #f)
(define (jolt-truthy? x) x)
(define (jolt-nil? x) (eq? x jolt-nil))
(define (jnum->exact x) x)
(load "build/gambit-ffi/joltffi-bridge.o1")
(load "host/gambit/yin/file.ss")
(define path (string-append (getenv "P2_PROBE") "/lock"))
(define fd (gambit-yin-lock-file path))
(define worker joltffi-await-file)
(set! joltffi-await-file
  (lambda (op path fd size dev ino)
    (if (= op 1)
        (error "injected unlock submission failure")
        (worker op path fd size dev ino))))
(with-exception-catcher
 (lambda (e)
   (display-exception e)
   (write (table-ref gambit-yin-held-lock-fds fd #f)) (newline)
   (write (worker 0 path 0 0 0 0)) (newline))
 (lambda () (gambit-yin-unlock-file fd)))
SCM
P2_PROBE="$probe" timeout 20s /Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi "$probe/probe.scm"
```

Exit 0. Injected submission failure, cleared tracked fd entry (#f), and demonstrated the same process could open a second lock descriptor.

**Injected unlock failure with competing POSIX owner**

```sh
probe=$(mktemp -d "$PWD/build/p2final-lock-rival.XXXXXX") || exit
cat > "$probe/probe.scm" <<'SCM'
(define jolt-nil 'nil)
(define (register-host-methods! . _) #f)
(define (jolt-truthy? x) x)
(define (jolt-nil? x) (eq? x jolt-nil))
(define (jnum->exact x) x)
(load "build/gambit-ffi/joltffi-bridge.o1")
(load "host/gambit/yin/file.ss")
(define path (string-append (getenv "P2_PROBE") "/lock"))
(define fd (gambit-yin-lock-file path))
(define worker joltffi-await-file)
(set! joltffi-await-file
  (lambda (op path fd size dev ino)
    (if (= op 1)
        (error "injected unlock submission failure")
        (worker op path fd size dev ino))))
(with-exception-catcher
 (lambda (e)
   (display-exception e)
   (write (table-ref gambit-yin-held-lock-fds fd #f)) (newline))
 (lambda () (gambit-yin-unlock-file fd)))
(display "ready") (newline) (force-output)
(read-line)
SCM
P2_PROBE="$probe" timeout --kill-after=2s 20s python3 - <<'PY'
import fcntl, os, pathlib, subprocess
root = pathlib.Path(os.environ["P2_PROBE"])
gsi = "/Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi"
with subprocess.Popen([gsi, str(root / "probe.scm")], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as owner:
    try:
        for line in owner.stdout:
            print(line.rstrip(), flush=True)
            if line.strip() == "ready":
                break
        with (root / "lock").open("r+") as lock:
            try:
                fcntl.lockf(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                print("rival refused after unlock submission failure")
            else:
                raise AssertionError("rival unexpectedly got the lock")
            owner.communicate("\n", timeout=5)
            assert owner.returncode == 0
            fcntl.lockf(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            print("rival acquired after owner exit")
    finally:
        if owner.poll() is None:
            owner.kill()
            owner.wait(timeout=5)
PY
```

Exit 0. Rival refused while the Gambit process was alive and acquired after it exited.

**Closed log handle**

```sh
probe=$(mktemp -d "$PWD/build/p2final-closed-log.XXXXXX") || exit
cat > "$probe/probe.scm" <<'SCM'
(define jolt-nil 'nil)
(define (register-host-methods! . _) #f)
(define (jolt-truthy? x) x)
(define (jolt-nil? x) (eq? x jolt-nil))
(define (jnum->exact x) x)
(load "build/gambit-ffi/joltffi-bridge.o1")
(load "host/gambit/yin/file.ss")
(define path (string-append (getenv "P2_PROBE") "/content.jing"))
(define old (gambit-yin-open-log path))
(gambit-yin-log-append old (u8vector 1 2))
(gambit-yin-log-sync old)
(gambit-yin-log-close old)
(define next (gambit-yin-open-log path))
(write (gambit-yin-log-length next)) (newline)
(gambit-yin-log-truncate old 0)
(write (gambit-yin-log-length next)) (newline)
(gambit-yin-log-close next)
SCM
P2_PROBE="$probe" timeout 20s /Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi "$probe/probe.scm"
```

Exit 0. The reopened log went from length 6 to length 0 when truncated through the closed handle.

**Datomworld launcher patch**

```sh
timeout 30s git apply --check /Users/sto/workspace/jolt-ffi-p2final/host/gambit/yin/datomworld-launcher.patch
```

The patch applies to this checkout. The current banner and manual still carry the previous capability description. No patch was applied.

**Session input key**

```sh
timeout 60s python3 -c 'from pathlib import Path; import runpy; m=runpy.run_path("host/gambit/build-yin-session.py"); print(m["session_key"](Path("build/gambit-yin/boot-isbl6u2l/kernel.o1").resolve(), Path.cwd(), Path("../datomworld").resolve()))'
```

Exit 0. The key was 138902745b339d2893e3c2241a2b68f275793e63f87bd774056cac90eefeb226.

**Complete and publish the captured startup**

```sh
export TMPDIR="$PWD/build"
timeout --kill-after=10s 2400s python3 - <<'PY'
import fcntl, json, os, runpy, shutil, sys, tempfile, time
from pathlib import Path

runtime = Path.cwd()
datomworld = (runtime / "../datomworld").resolve()
cache = runtime / "build/gambit-yin"
capture = cache / "session-gnl2mmad"
kernel = cache / "boot-isbl6u2l/kernel.o1"
gsc = Path("/Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsc")
key = "138902745b339d2893e3c2241a2b68f275793e63f87bd774056cac90eefeb226"
builder = runpy.run_path(str(runtime / "host/gambit/build-yin-session.py"))
boot = builder["BOOT"]
pointer = cache / f"session-{key}"

with (cache / ".session.lock").open("a") as lock:
    fcntl.flock(lock, fcntl.LOCK_EX)
    if builder["session_key"](kernel, runtime, datomworld) != key:
        sys.exit("session inputs changed since the capture")
    if cached := boot["validated_entry"](pointer, "session.ss"):
        print(f"Verified compiled session already available at {cached}", flush=True)
        sys.exit(0)
    until = time.monotonic() + 630
    ready = ("ready jolt.gambit.yin", "ready dao.space.dht")
    names = ("jolt.gambit.yin.ss", "dao.space.dht.ss")
    while True:
        log = (capture / "capture.log").read_text()
        if all(marker in log for marker in ready) and all(
            (capture / "namespaces" / name).is_file() for name in names
        ):
            break
        if time.monotonic() >= until:
            sys.exit("capture did not finish within the continuation deadline")
        try:
            os.kill(31296, 0)
        except ProcessLookupError:
            sys.exit("capture exited before both required namespaces were ready")
        time.sleep(2)

    directory = Path(tempfile.mkdtemp(prefix="session-review-", dir=cache))
    shutil.copytree(capture / "namespaces", directory / "namespaces")
    units = builder["write_units"](directory, directory / "namespaces")
    print(f"Compiling {len(units)} units from verified capture {capture} into {directory}", flush=True)
    objects = boot["compile_units"](gsc, directory, units)
    entry = directory / "session.ss"
    entry.write_text("".join(f"(load {json.dumps(str(obj), ensure_ascii=False)})\n" for obj in objects))
    if builder["session_key"](kernel, runtime, datomworld) != key:
        sys.exit("session inputs changed during compilation")
    print(boot["publish"](pointer, directory, [entry, *objects]), flush=True)
PY
```

Exit 0. Captured namespace markers and input key matched. The repo compiler helpers built 42 units and published build/gambit-yin/session-review-17q1c60e/session.ss.

**Independent compiled REPL gate**

```sh
export TMPDIR="$PWD/build"
export JOLT_CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme
export GAMBIT_PREFIX=/Users/sto/.local/share/mise/installs/gambit/4.9.8
timeout --kill-after=10s 3600s make -o gambitffi-bridge CHEZ="$JOLT_CHEZ" GAMBIT_PREFIX="$GAMBIT_PREFIX" gambityinrepl
```

Exit 0. `gambityinrepl: PASS` after all 12 ordered replies, including ordinary FFI sizeof 4, public blocking-FFI refusal, 43 and Bye. The reported 1296.675-second time to first prompt includes waiting for the cold compilation and does not measure an isolated warm boot.

**Warm compiled file switch and reopen**

```sh
timeout --kill-after=10s 1500s sh -c 'until test -f build/gambit-yin/session-138902745b339d2893e3c2241a2b68f275793e63f87bd774056cac90eefeb226; do sleep 2; done' || exit $?
export TMPDIR="$PWD/build"
export JOLT_GAMBIT_YIN_MODE=compiled
export JOLT_GAMBIT_YIN_CACHE="$PWD/build/gambit-yin"
probe=$(mktemp -d "$PWD/build/p2final-compiled-warm.XXXXXX") || exit
printf 'Warm compiled probe receipts %s\n' "$probe"
{
  printf '(use-store "file:%s/store")\n' "$probe"
  printf '(def p2final-compiled-witness 7331)\n(use-store :mem)\n(reset)\n(use-store :mem)\n'
  printf '(use-store "file:%s/store")\n(quit)\n' "$probe"
} | timeout --kill-after=10s 420s sh host/gambit/ffi/watchdog.sh 410 /Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi host/gambit/yin-repl-native.ss /Users/sto/workspace/datomworld --dir "$probe/state" --index-store mem >"$probe/stdout" 2>"$probe/stderr"
probe_rc=$?
rg 'compiled Yin boot|failed|TIMEOUT' "$probe/stderr"
rg '^yin> ' "$probe/stdout"
if [ -f "$probe/state/state.edn" ]; then cat "$probe/state/state.edn"; fi
exit "$probe_rc"
```

Exit 0. Strict compiled boot, fresh file store, definition 7331, expected quiescence refusal, reset, mem switch, and file reopen. Recovered HEAD :segment/blake3-4837804f738f22564be3c1d195b61d758328da5336b7444cf333ea34ef5aa107 with 1 transaction. Final saved startup config was {:index-store "mem"}. Receipts are build/p2final-compiled-warm.wSdb34.

**Source-gate byte and child audit**

```sh
timeout 20s python3 -c '
from pathlib import Path
root = Path("build/gambit-dht-durable/run._k5ge0tx")
digest = bytes.fromhex("8825cf13621fc4200884406d5a9f0665e5ae1c9bdc70eee743eddc2cce5c9209")
for name in ("file-store", "dht-store", "peer-store"):
    log = root / name / "content.jing"
    if log.is_file():
        data = log.read_bytes()
        print(name, len(data), "witness digest present" if digest in data else "witness digest absent")
'

timeout 15s python3 - <<'PY'
import os
import signal
import subprocess
import time
prefix = "/Users/sto/workspace/jolt-ffi-p2final/build/gambit-dht-durable/run._k5ge0tx/"
gsi = "/Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi "
def owned():
    for row in subprocess.check_output(["ps", "-axo", "pid=,command="], text=True).splitlines():
        pid, command = row.split(None, 1)
        if command.startswith(gsi) and prefix in command:
            yield int(pid)
for pid in owned():
    try:
        os.kill(pid, signal.SIGKILL)
        print(f"Killed timed-out review child PID {pid}", flush=True)
    except ProcessLookupError:
        pass
for _ in range(30):
    if not list(owned()):
        print("No matching review child remains", flush=True)
        break
    time.sleep(0.1)
else:
    raise SystemExit("review child still present")
PY
```

File log 123,158 bytes and DHT writer log 113 bytes both contained the witness digest. Peer log 0 bytes. Sent SIGKILL to detached review child PID 36644 and confirmed no process for this receipt remained.

**Compiled retry of the durable assertions**

```sh
timeout --kill-after=10s 1500s sh -c 'until test -f build/gambit-yin/session-138902745b339d2893e3c2241a2b68f275793e63f87bd774056cac90eefeb226; do sleep 2; done' || exit $?
export TMPDIR="$PWD/build"
export JOLT_GAMBIT_YIN_MODE=compiled
export JOLT_GAMBIT_YIN_CACHE="$PWD/build/gambit-yin"
export GAMBIT_DHT_TIMEOUT_SECONDS=480
probe=$(mktemp -d "$PWD/build/p2final-durable-compiled.XXXXXX") || exit
cat > "$probe/launcher.ss" <<'SCM'
(##include "/Users/sto/workspace/jolt-ffi-p2final/host/gambit/yin-repl-boot.ss")
(define probe "/Users/sto/workspace/jolt-ffi-p2final/test/gambit/fixtures/yin-durable.jolt")
(gambit-yin-launch
  (lambda (load-ns args)
    (jolt-with-ns-bound
      (lambda ()
        (set-chez-ns! "jolt.gambit.yin")
        (gambit-load-source-file "jolt.gambit.yin" probe)))
    (gambit-yin-start load-ns args)))
SCM
P2_PROBE="$probe" timeout --kill-after=10s 1250s python3 - <<'PY'
from concurrent.futures import ThreadPoolExecutor, as_completed
import os
from pathlib import Path
import runpy
repo = Path.cwd()
run = Path(os.environ["P2_PROBE"])
gate = runpy.run_path(str(repo / "test/gambit/yin-dht-durable.py"))
command = ["/Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi",
           run / "launcher.ss", (repo / "../datomworld").resolve()]

def launch(name, args, extra=None):
    env = dict(os.environ, **(extra or {}))
    if name == "dht-write":
        env["JOLT_YIN_DURABLE_WITNESS"] = str(run / "dht-witness.ready")
    return gate["Session"](run, name, command, repo, env, args)

print(f"Compiled durable gate receipts: {run}", flush=True)
ports = gate["reserve_ports"]()
with ThreadPoolExecutor(max_workers=2) as pool:
    futures = [pool.submit(gate["exercise"], launch, run, kind, ports)
               for kind in ("file", "dht")]
    for result in as_completed(futures):
        result.result()
print("Compiled alternate durable gate: PASS", flush=True)
PY

# Rerun with the Gambit script header restored
export TMPDIR="$PWD/build"
export JOLT_GAMBIT_YIN_MODE=compiled
export JOLT_GAMBIT_YIN_CACHE="$PWD/build/gambit-yin"
export GAMBIT_DHT_TIMEOUT_SECONDS=480
probe=$(mktemp -d "$PWD/build/p2final-durable-compiled.XXXXXX") || exit
cat > "$probe/launcher.ss" <<'SCM'
#!/usr/bin/env gsi-script
(##include "/Users/sto/workspace/jolt-ffi-p2final/host/gambit/yin-repl-boot.ss")
(define probe "/Users/sto/workspace/jolt-ffi-p2final/test/gambit/fixtures/yin-durable.jolt")
(gambit-yin-launch
  (lambda (load-ns args)
    (jolt-with-ns-bound
      (lambda ()
        (set-chez-ns! "jolt.gambit.yin")
        (gambit-load-source-file "jolt.gambit.yin" probe)))
    (gambit-yin-start load-ns args)))
SCM
P2_PROBE="$probe" timeout --kill-after=10s 1250s python3 - <<'PY'
from concurrent.futures import ThreadPoolExecutor, as_completed
import os
from pathlib import Path
import runpy
repo = Path.cwd()
run = Path(os.environ["P2_PROBE"])
gate = runpy.run_path(str(repo / "test/gambit/yin-dht-durable.py"))
command = ["/Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi",
           run / "launcher.ss", (repo / "../datomworld").resolve()]

def launch(name, args, extra=None):
    env = dict(os.environ, **(extra or {}))
    if name == "dht-write":
        env["JOLT_YIN_DURABLE_WITNESS"] = str(run / "dht-witness.ready")
    return gate["Session"](run, name, command, repo, env, args)

print(f"Compiled durable gate receipts: {run}", flush=True)
ports = gate["reserve_ports"]()
with ThreadPoolExecutor(max_workers=2) as pool:
    futures = [pool.submit(gate["exercise"], launch, run, kind, ports)
               for kind in ("file", "dht")]
    for result in as_completed(futures):
        result.result()
print("Compiled alternate durable gate: PASS", flush=True)
PY
```

The first alternate launcher lacked the gsi-script header and did not reach a prompt. I corrected the harness under build and reran. The corrected launcher selected the new compiled key. Exit 1 from test/gambit/yin-dht-durable.py:204 with missing replicated :segment/blake3-8825cf13621fc4200884406d5a9f0665e5ae1c9bdc70eee743eddc2cce5c9209 in peer-store/content.jing. The file leg had reached exclusive-create and alias checks, value retrieval, definition and cross-process rival refusal. No file-restart receipt was produced. Results are in build/p2final-durable-compiled.aklm63.

**Closed-lock table entry semantics**

```sh
timeout 10s /Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi -e '(let ((t (make-table))) (table-set! t 1 #f) (write (table-length t)) (newline) (table-set! t 1) (write (table-length t)) (newline))'
```

Exit 0. Printed 1 for the false-valued entry and 0 after removal.

**Tracked-file audit**

```sh
timeout 30s git status --short
timeout 30s git -C ../datomworld status --short -- src jolt-toolchain.edn collab/jolt/1796400000000-reviewer-p2final-consolidation.gemini-4-argon-high.findings.md
```

No Jolt worktree modifications were reported. The Datomworld paths checked reported only the requested untracked findings file.

**Final process audit**

```sh
timeout 15s sh -c '
ps -p 30182,30650,30651,30652,30653,31216,31220,31237,31294,31296,34344,34380,34381,34382,36644 -o pid,ppid,stat,comm
ps -axo pid=,command= | awk '\''$2 ~ /\/gsi$/ && /run\._k5ge0tx|p2final-durable-compiled\.(aklm63|7tZg9X)|p2final-compiled(\.|-warm\.)/ {print}'\''
'
```

The fixed PID check returned only the header. The receipt-based Gambit scan returned no processes. All review subprocesses had exited.

## Coverage and pin decision

Q1, Q2, Q3, and Q4 were reviewed. Q1 includes live native probes. Q2 is a code trace and the REPL public-refusal assertion when the gate runs. Q5 executed both targets. The requested combined command timed out in the durable leg and the independent REPL target passed. The compiled durable retry failed the peer assertion. Q6 includes cache-key verification, a completed cold capture and compilation, and the live warm file-switch and reopen probe. I did not run `make ci`, the full unit gate, the separate memory-DHT gate, or the source/compiled equivalence matrix. Abrupt-kill recovery, a crafted torn tail, injected HEAD replacement failures, full power-loss behavior, cross-host reopen and Linux execution were not independently exercised. 
   
Hold the Datomworld pin at `25c3a8b7` until lock release can recover from failed submission and the release gate proves crash recovery of a known indexed witness. Green clean-shutdown receipts alone cannot resolve either issue.

RECOMMENDATION: REJECT
The release path can strand a kernel lock, and the durable gate leaves crash recovery of indexed datoms unverified.
