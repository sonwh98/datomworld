Created-GMT: 2026-11-29
Coding-Agent: codex (gpt-6.2-sol, round 2 dispatch)
Session-ID: 01a22702-4869-7ad2-a5bb-f5d9ca46b7b3 (Codex rollout JSONL session_meta.payload.id)

# Re-review of the durable Gambit store fixes

Reviewed `060d0d43..a825dcb6` on `gambit-ffi-p2-final` in `/Users/sto/workspace/jolt-ffi-p2final`. The commit changes seven files, +265/-60. Read the original Codex review and the implementer's report before adjudicating the committed code. The original report's Coding-Agent field reflects the dispatch collision.

## Prior findings

| Finding | Verdict | Evidence |
| --- | --- | --- |
| P1-1 — Lock stranding | PARTIAL | `host/gambit/yin/file.ss:86–140` leaves both table entries intact on pre-start failure and retries once. The real bridge probe confirmed that one injected pre-start failure led to two invocations and successful removal of both entries. The alias branch checks device/inode and returns `:held` before opening a second fd when the existing owner is tracked. This matters because closing another descriptor on that inode can release the process's POSIX record lock. Three failure paths remain below. |
| P1-2 — Crash recovery of indexed datoms | PARTIAL | `test/gambit/yin-dht-durable.py:30–40,242–271` starts a new process session, acknowledges the tagged payload, SIGKILLs that exact group, requires `-SIGKILL`, and starts a distinct reader via `state.edn`. It compares the recovered manifest to HEAD and verifies a new blob after reopen. The fixture's `:put-kill` / `:get-kill` only call `jing/materialize!` / `jing/get` on the byte store (`test/gambit/fixtures/yin-durable.jolt:62–76`, `dao/jing.cljc:413–435,483–502`). They never insert or query a datom through the recovered code index. The earlier definition is never evaluated after restart, and the crash leg never requires a changed HEAD. A missing indexed witness, or a HEAD still pointing at the prior valid index, can pass. Publish a distinct definition before SIGKILL and query it through the installed index after restart, for example by adapting the `dao.space.query/q` history query in `test/yin/repl/dht_process_test.clj:282–285` to the unique value. The peer's crash reopen and a pre-rename interruption remain outside the added legs. |
| P1-3 — Peer replication | FIXED for the gate assertion | The previous compiled retry established that the peer log remained empty with both sockets bound and local bytes present. It had no packet/deadline trace. The implementer's debug receipt `run.gyu8hxe1/dht-write.stdout:493,544` shows a failed first publication and a seen peer, consistent with a matched response at some point and exhaustion of a replication attempt. It does not establish the precise timing or exclusive cause of the older compiled failure. `dao/jing/dht.cljc:78–79,1204–1234` confirms 500 ms per query and three tries. The fixture announces the witness and allows the normal publication repair to re-offer its already-local content. The local store's content-addressed idempotence makes repeats sound. The Python gate still checks the binary digest in the peer log and decodes the exact value on the peer (`test/gambit/yin-dht-durable.py:105–126,203–213`). Both implementer receipts and my independent source gate contain the binary digest and the peer reply. My writer reported delivery to one peer out of the two required for publication acknowledgment, which meets the gate's single-peer persistence criterion. This run establishes delivery with the new harness and does not isolate whether a repair cycle was essential on this run. The serial legs reduce contention. |
| P2-1 — Closed-handle truncation | FIXED | `host/gambit/yin/file.ss:226–245` rejects a closed handle before delegating truncation to the worker. A native probe closed a synced six-byte log, reopened it, observed `Content log handle is closed` from the stale handle, and confirmed the new log still measured six bytes. |
| P2-2 — Port identity | PARTIAL | `host/gambit/yin/file.ss:159–187` compares before and after pathname device/inode for existing files, retries observed changes, and the truncate worker checks its own opened descriptor with fstat. These checks mitigate a single replacement on the existing-file path. With absent-before creation, the comparison is bypassed and the subsequent stat can still record a replacement rather than the opened port. On an existing path the replace-and-restore gap spans the two stats and can straddle the open. Both require a noncooperating path mutation. The implementer's Gambit port API probes are consistent with the stated limitation, but the document overstates descriptor binding. |
| P3 — Canonicalization comments | FIXED | The Scheme, overlay and README now match the prior Gambit 4.9.8 symlink/path-normalize probe. |
| P3 — Held-table growth | FIXED on successful unlock | Scheme uses two-argument `table-set!` to delete entries. The successful retry probe left both table lengths at zero. |
| P3 — Launcher copy | PARTIAL | `git apply --check` passed from Datomworld. The supplied patch describes all four store modes and the public blocking-FFI refusal. Datomworld itself still needs the patch at integration. |
| P3 — Receipt debug-print flags | PARTIAL | The gate's receipt output is intentional. The fix also introduces opt-in DHT diagnostics. See the new P3 below. |
| P3 — C4 explanation | PARTIAL | The new bridge comment describes the owner-approved worker isolation. The filesystem syscalls run on the detached worker, which holds no Scheme objects. The blanket claim that the wrappers make no syscalls is too strong for allocator and pthread calls. Same-thread direct C entry is unchanged, so the original literal-brief P0 is NOT-FIXED if that wording controls. The code path still satisfies the narrower filesystem-worker/no-foreign-callback interpretation traced in the first review. |
| P3 — DIGESTS regeneration | FIXED | The bridge digest was updated and both gate invocations passed source digest verification and all seven darwin-arm64 toolchain provenance checks. |

## Remaining and new findings

### P1 — Lock handle becomes non-retryable after two failed submissions

`host/gambit/yin/dao/posix/file.jolt:49–62` contradicts the commit description and its own comment. The `compare-and-set!` changes `:closed` from false to true **before** `unlock-file` runs. If both submissions fail, the Scheme tables still truthfully report `:held`, but retrying the public handle does nothing. The shared release path also marks the release performed and swallows the host exception before removing the separate canonical-directory claim (`dao/space/store/fs.cljc:222–226,257–272`). Provide an in-progress reservation distinct from closed, restore a retryable state for known pre-start failure, and ensure the store teardown retains a path to retry disposal.

### P1 — The new retry can resubmit close after the worker already ran

The bridge returns ordinary negative worker errno values and raises for allocation or pthread-start failure (`host/gambit/ffi/joltffi-bridge.scm:182–192,267–299,479–505`). The Scheme catcher covers both the await and its own `error` on a negative close result (`host/gambit/yin/file.ss:121–140`). A probe injected `-9` as a returned close result and counted two submissions. This is distinct from the legitimate two calls after a first pre-start failure. A descriptor number may be reused after a worker close, so a second submission can act on a different descriptor. Restrict retries to a distinguishable pre-start result and process outcomes and table cleanup outside the retry catcher.

### P1 — Acquisition unwind can strand an untracked kernel lock

The acquisition catcher invokes disposal once and suppresses any disposal exception before rethrowing the original error (`host/gambit/yin/file.ss:95–110`). A real-bridge probe injected a second-stat exception followed by one cleanup submission failure. It observed one cleanup call, zero tracked fd entries, and a separate process refused by the live kernel lock. The rival acquired only after the owner exited. A partial table update can also leave inconsistent bookkeeping after a successful cleanup. Make unwind use submission-aware disposal and preserve recoverable ownership until disposal is known to have happened.

### P3 — Repair interval described as a lifetime

The 600 s setting caps exponential backoff between repair cycles (`dao/space/dht.cljc:961–982`), not total repair lifetime. The bounded 600 s gate poll is reasonable, but the comments in `yin-dht-durable.py:109–115` and `yin-durable.jolt:152–156` should distinguish the gate timeout from publication retirement. The fixture also catches and hides announcement errors unless debug mode is enabled (`yin-durable.jolt:159–164`), which can turn an actionable failure into a generic missing-peer timeout.

## Commands and outcomes

Gate commands were launched as foreground recipes on the requested worktree with the requested toolchain and all temporary files redirected to `build/`. The 3,600-second setting is per durable session, so the durable command has a separate four-hour wall bound.

```sh
export JOLT_CHEZ=/Users/sto/.local/share/mise/installs/chezscheme/10.4.1/bin/scheme
export GAMBIT_PREFIX=/Users/sto/.local/share/mise/installs/gambit/4.9.8
export TMPDIR="$PWD/build"
GAMBIT_DHT_TIMEOUT_SECONDS=3600 timeout --kill-after=10s 14400s make CHEZ="$JOLT_CHEZ" GAMBIT_PREFIX="$GAMBIT_PREFIX" gambitdht-durable
timeout --kill-after=10s 3600s make CHEZ="$JOLT_CHEZ" GAMBIT_PREFIX="$GAMBIT_PREFIX" gambityinrepl
```

**Independent durable run:** exit 0, `gambitdht-durable: PASS`. Source receipts are at `build/gambit-dht-durable/run.37b8q4qk`. The exclusive-create and aliased lock probes passed, the rival was refused, both clean reopen checks passed, and both fresh readers read the exact tagged blob after the writer's required process-group SIGKILL. The peer log had 21,162 bytes and contained the raw witness digest. The live peer returned `{:p2 "durable-gambit", :count 7331}`. A separate byte and receipt audit confirmed all four crash tags and the peer digest and reply in all three receipt sets.

| Store | Clean restart HEAD digest | SIGKILL reopen HEAD digest |
| --- | --- | --- |
| file | `9da59f97f359d5aab4238e65138082f2b20e26d99fb3e5d8a719be6c1fab4cf9` | `362c9cde96d2539bbcda72b7c7f16545be1ef1b8eac453a751c9b76e3bad458d` |
| dht | `5725b8c4968fe254b37cb311aa360d7e11919ef17946b9abd394a9a2fe27116d` | `0265f05a0ad3df92f9a78e35b4e71458964f78b08ea2ddbd34315bfd410852fb` |

**Independent REPL run:** selected compiled key `8ca6bf893494ec7bd3bca61e067ac4a9ad9cdb9e73cd42a3c08926a61d1f23ca` and reached its first prompt in 55.682 s. Exit 0 with `gambityinrepl: PASS` and all 12 ordered replies, including sizeof 4, the expected public blocking-FFI refusal, 43 and Bye. This independent invocation ran while the durable gate was loading its first source session. The original sequential shell reached a redundant second REPL invocation after durable exit 0. It started a cold capture in `build/gambit-yin/session-bpv96qhd`. After checking its identity and parent, I stopped that capture with `/bin/kill -KILL -- -80186`. This made the duplicate make exit 2 after capture status 137. The independent REPL PASS above is the completed run.

```sh
git status --short --branch
git show --stat --oneline HEAD
git -c core.fsmonitor=false diff 060d0d43 a825dcb6
git diff --check 060d0d43 a825dcb6
timeout 60s python3 ../datomworld/.agents/skills/code-review-pr/scripts/pr_reviewer.py analyze --target 060d0d43..a825dcb6 --repo-dir "$PWD"
timeout 30s git apply --check ../jolt-ffi-p2final/host/gambit/yin/datomworld-launcher.patch  # from Datomworld
```

The target and branch matched. The whitespace and launcher patch checks passed. The automated reviewer initially failed when passed a relative repo path from Datomworld. Reinvoked from Jolt with an absolute repo path. Exit 0, with one debug-print flag on the intentional gate receipt at line 273. Host read-only Git inspection emitted macOS Xcode cache warnings.

The native probe source is `build/review-r2.vHgONq/probe.scm`. Ran it with `R2_PROBE="$PWD/build/review-r2.vHgONq" timeout --kill-after=2s 20s python3 -`; the inline Python launched `/Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi` with that Scheme file, ran the competing `fcntl.lockf(LOCK_EX | LOCK_NB)` calls, and waited up to five seconds for the child. Exit 0. Key output:

```text
(one-pre-start-failure 2 0 0)
(post-close-error-result-calls 2)
(unwind-calls 1 tracked 0)
Content log handle is closed
(reopened-length 6)
rival refused after acquisition unwind
rival acquired after owner exited
```

The alias follow-up used `build/review-r2.vHgONq/alias.scm` and a symlink from `alias` back to its parent. The initial standalone invocation lacked the Jolt keyword constructor. A read-only sandbox rerun refused native lock access. The corrected native invocation was:

```sh
probe="$PWD/build/review-r2.vHgONq"
R2_PROBE="$probe" timeout --kill-after=2s 20s /Users/sto/.local/share/mise/installs/gambit/4.9.8/bin/gsi -e '(begin (define (keyword _ name) (string->keyword name)) (load (string-append (getenv "R2_PROBE") "/alias.scm")))'
```

Exit 0. It reported two pre-start unlock calls, one entry in each holding table, `held:` from the aliased path, and zero new lock submissions. Restoring the real bridge and explicitly retrying Scheme unlock cleared both tables.

The final scoped process audit (`timeout 15s ps -p 54775,54783,54784,55277,55278,55681,55689,56145,79725,79726,80182,80183,80185,80186 -o pid,ppid,pgid,command` and a receipt/capture path scan) found no review children. `git status --short --branch` showed a clean Jolt worktree. The Datomworld audit of `src`, `jolt-toolchain.edn`, and the findings path showed only this new findings file.

RECOMMENDATION: REJECT
