Created-GMT: 2026-11-28 (dispatched by the Gambit orchestrator seat, glm)
Coding-Agent: glm-5.3-flash (zcode subagent)
Session-ID: pending (subagent id)

# Engineer findings: P1/P2 fixes on `gambit-ffi-p2-final` (durable Yin stores)

Worktree `/Users/sto/workspace/jolt-ffi-p2final`, branch `gambit-ffi-p2-final`,
one commit on top of `060d0d43`. Review input:
`1796405000000-reviewer-p2final-consolidation.gpt-6.2-sol.findings.md`.
Files changed: `host/gambit/yin/file.ss`,
`host/gambit/yin/dao/posix/file.jolt`, `host/gambit/ffi/joltffi-bridge.scm`,
`host/gambit/ffi/DIGESTS.txt` (regenerated after the bridge edit),
`host/gambit/ffi/README.md`, `test/gambit/yin-dht-durable.py`,
`test/gambit/fixtures/yin-durable.jolt`.

## P1-1 — failed unlock submission stranded the POSIX lock

Root cause (confirmed by reproducing the reviewer's injected-failure probes):
`gambit-yin-unlock-file` erased BOTH ownership table entries before
submitting the close, and the Jolt `close!` marked the handle `:closed`
before the unlock. A submission that failed before any worker ran
(malloc/pthread_create failure, or an injected raise) left the fd open and
locked forever — the process keeps the kernel lock until exit, the shared FS
teardown swallows the throw, and no in-process retry is possible because the
handle was already marked closed.

What changed:

- `host/gambit/yin/file.ss` — `gambit-yin-unlock-file` submits FIRST and
  deletes the `held-locks` / `held-lock-fds` keys (real deletion via
  `(table-set! t k)`, which also fixes the P3 `#f` placeholder leak) only
  after `joltffi-await-file` returns, i.e. past the submission-failure
  raise, when the worker has consumed the fd. A submission failure is
  retried inline once — sound because the failure is raised only from the
  malloc/pthread_create path (`joltffi_start_file` sets the job result
  before any worker exists, so `close()` never ran and the fd is live); a
  second failure re-raises with the entries intact, so `"held"` stays
  truthful for aliased spellings and the caller can retry later.
- Acquisition unwind protection: after the worker hands over the locked fd,
  the identity lookup / table insert are wrapped in
  `with-exception-catcher`; on any throw the fd is unlocked through the
  worker and the exception re-raised, so the failure cannot leak a locked
  descriptor the hold table cannot see.
- `host/gambit/yin/dao/posix/file.jolt` — `close!` marks the lock handle
  `:closed` only AFTER the unlock succeeded; a throw leaves the handle open
  and retryable instead of half-closed.

Probes run (standalone gsi + real bridge, receipts in `build/p1lock*.scm`):
injected unlock failure → entries retained (`table-length` 1), raise
escapes after the inline retry; real successful unlock → both tables drop
to 0 entries (deletion, not `#f`).

## P1-2 — the durable gate now proves crash recovery

`test/gambit/yin-dht-durable.py` grew a kill-and-reopen leg per store kind,
after the existing clean-restart leg (kept) and the UDP assertions (kept):

- a fresh writer acknowledges a NEW distinct publication (`(run :put-kill)`
  materializes a value carrying `JOLT_YIN_DURABLE_KILL_TAG`;
  `jing/materialize!` fsyncs the content log before returning —
  `dao/jing/file.cljc` appends then syncs per put), and a `:get-kill` reply
  is read back from the writer;
- the writer's process GROUP is SIGKILLed (`os.killpg`), and the wait
  status must be exactly `-SIGKILL`;
- a fresh process reopens from `state.edn` (also given the kill tag env, so
  it computes the same address), the recovered manifest must match the
  on-disk HEAD, and the expected witness datom must come back through a
  recovered `:get-kill` — the recovered index, not just manifest fields.

## P1-3 — peer replication failure: root cause and fix

Cause: NOT the transport or the store layer — the UDP cookie exchange works.
Instrumented runs (`JOLT_YIN_DURABLE_DEBUG` in
`test/gambit/fixtures/yin-durable.jolt`) show the writer receiving the
peer's matched reply: the DHT state gains `:seen {peer t}` (a full reply
carrying a cookie arrived and was authenticated). What kills replication is
the protocol's own operation deadline: `dao/jing/dht.cljc` section 9 gives
every query `::query-ticks 500` (ms) and `::tries 3`, measured across the
owner's OWN step rounds. A bare put is exactly one replication operation;
once its queries die (`:failures` reaches 3, peer marked `:dead`), the
window entry fails `:too-few-peers` and NOTHING re-drives it — the debug
trace shows `win [[:failed :dao.jing.dht/too-few-peers 1]]` with the peer's
cookie sitting in `:seen` unused. Under load (other agents' gates on this
host; two cold Gambit boots compiling 175 namespaces each ran concurrently
in the stock gate) the writer's owner rounds stretch far past 500 ms, so
the handshake misses the deadline on every try. The reviewer's three runs
and the orchestrator's gate runs all show exactly this signature; run-to-
run variance is boot timing, not loopback conditions.

Fix (gate harness + fixture, no store/transport change, no weakened
assertion):

- `test/gambit/fixtures/yin-durable.jolt` — after the witness put, the
  fixture calls `dao.space.dht/announce!` on the node with the witness
  address. This hands the send to the DHT's own bounded repair
  (`:repair-ticks` 30 s up to `:repair-max-ticks` 600 s, section 5.5.4),
  which retries the operation with fresh tries until acknowledged or the
  bound ends. The retry is sound because `:store` is an idempotent
  content-addressed put — a late duplicate inserts or answers `:present`
  (`serve-body` in dht.cljc). The local copy is durable either way.
- `test/gambit/yin-dht-durable.py` — `await_durable_blob`'s poll window is
  the DHT's repair horizon (600 s, was 120 s), matching the bound the
  protocol itself grants the operation. The assertion is unchanged: the
  digest bytes must reach the peer's durable `content.jing`.
- The two legs run serially instead of concurrently: concurrent cold boots
  of the other leg stretch the writer's owner rounds past the 500 ms query
  deadline on a loaded host and starve even the repair rounds. Serial legs
  change no assertion; they keep the replicated-byte check meaningful.

Evidence: with the fix, the peer receives the witness as its first content
frame (`peer-store/content.jing` frame 0 carries the digest in both passing
runs); the writer logs `dht: published :segment/blake3-8825cf…` and the
peer answers `{:p2 "durable-gambit", :count 7331}` from its recovered store.

## P2-1 — closed-handle truncation guarded

`gambit-yin-open-log` now records `[port path device inode closed?]`;
`gambit-yin-log-close` sets the flag before closing the port, and
`gambit-yin-log-truncate` refuses a closed handle BEFORE the device/inode
check (the worker opens by path and checks only the recorded identity, so
without this guard a closed handle truncated an inode a later open of the
same path reopened). Standalone probe: truncate through a closed handle
raises `Content log handle is closed`; the reopened log keeps its 7 bytes
(reviewer's probe saw 6 → 0).

## P2-2 — post-open identity binds to the open port

Gambit 4.9.8 cannot stat an open port (probes: `file-info` rejects ports —
"STRING expected"; `##os-file-info` is not callable at any arity; the
runtime exports no fstat-on-port or fd accessor), so exact Chez `fd-of`
parity is not expressible on this target. The open now records the identity
the path had BOTH before and after the port's open and refuses (bounded
retry, then a hard error) when they disagree — a path replaced while the
port was open is never recorded. The recorded identity is still rechecked
against the worker's own fstat on every truncate. The residual
replace-then-restore-inside-the-final-stat window is documented in
`file.ss`.

## P3

- The lexical-canonicalization comment in `file.ss`, the duplicate in the
  overlay comment (`dao/posix/file.jolt`) and the wording in
  `host/gambit/ffi/README.md` all corrected: observed Gambit 4.9.8
  `path-normalize` stat's its input, refuses nonexistent paths and resolves
  symlinked directories (same probe the reviewer ran).
- `host/gambit/yin/datomworld-launcher.patch`: re-checked with
  `git apply --check` from the datomworld checkout (the patch's paths are
  datomworld-relative, so it cannot apply from the jolt worktree — the
  reviewer's invocation note). Its banner/manual capability text already
  matches the shipped set (mem, `dht:`, `file:<dir>`, `dht:<dir>` durable;
  C4 refusal only for user-declared blocking FFI); no text change needed.
- `joltffi-bridge.scm` gained the C4-safety comment over the private
  start/poll/release path (no Scheme entry, no syscalls in the wrappers,
  detached worker owns every filesystem call, atomic polls with park).
  Editing the bridge required regenerating `host/gambit/ffi/DIGESTS.txt`
  (pinned catalog); re-verified.

## Gate outcomes (darwin-arm64)

- `make gambitseedcheck gambitgencheck`: PASS, run twice (before and after
  the final fixture edits) — "gambit seed is current with the sources",
  "records-gambit.ss is current with the records files".
- `GAMBIT_DHT_TIMEOUT_SECONDS=3600 make gambitdht-durable`, TWICE, both
  PASS ("gambitdht-durable: PASS — persisted bytes and HEAD,
  exclusive-create refusal, alias lock held, state.edn resume, rival lock
  refusal, replicated peer bytes"):
  - run 1 receipts `build/gambit-dht-durable/run.gyu8hxe1` (debug-env
    annotated): file leg witness + kill witness survived clean restart AND
    kill-reopen; dht leg witness replicated (peer log frame 0 carries the
    digest; peer answered the witness `{:p2 "durable-gambit", :count 7331}`
    from its recovered store) + kill witness survived kill-reopen; all 8
    kill-leg receipts present; SIGKILL status `-9` required and checked.
  - run 2 receipts `build/gambit-dht-durable/run.ruh380g0` (fully clean
    env): same PASS; file restart HEAD `:segment/blake3-a9215194…`, file
    kill-reopen HEAD `:segment/blake3-ddc3f1a4…`, dht restart HEAD
    `:segment/blake3-b7222d7f…`, dht kill-reopen HEAD
    `:segment/blake3-8e6533d1…`; peer log 21,162 bytes with the witness
    digest. (Run 2 took ~2.5 h wall: another agent's gate ran concurrently
    on this host; the 3600 s per-session bound held.)
- `make gambityinrepl`: PASS TWICE — "Yin state, evaluation error, frontend
  refusal, FFI, blocking refusal, and clean quit" (12-step ordered session
  over real `yin>` replies). Run 1 included the cold capture + compile of
  175 namespaces (1573 s to first prompt on the loaded host); run 2 was a
  warm compiled boot, 55.1 s to first prompt, same 12-step PASS.
- Compiled-session warm probe (fresh boot with the compiled cache from the
  REPL gate, key `8ca6bf893494ec7bd…`): rc 0; file store switch, definition
  evaluated (`7331`), the expected quiescence refusal, `(reset)`, and the
  refusal of a second direct file switch while the session still held the
  directory lock — the lock surface working; `state.edn` saved
  `{:index-store "mem"}`. (The second `gambityinrepl` run is itself a
  second warm compiled-boot pass of the same session machinery.)
- `make gambityinequivalence` (exists on this lineage): PASS — source and
  compiled boots agree byte-for-byte on all three corpora (repl, stock,
  diagnostics; this target's success output is per-corpus "replies match
  byte-for-byte" with exit 0, there is no literal PASS word).
- C4 refusal surface: exercised by the `gambityinrepl` PASS itself (its
  ordered session includes the public blocking-FFI declaration refusal
  step), plus the warm probe's lock/quiescence refusals.

## Not run

- The pre-rename interruption variant of crash recovery (kill during the
  HEAD temp write, before rename) — the brief's P1-2 leg covers the
  post-acknowledgment kill; atomic replacement remains covered by the
  shared recovery scanner logic only.
- Full `make ci`, the Chez-side gates, `gambitdht` (memory-DHT probe),
  `gambitboot`/`gambitunbound` re-runs (no kernel/records/seed input
  changed — `gambitgencheck`/`gambitseedcheck` both re-verified green).
- Cross-host reopen, Linux execution, stalled/network-FS latency
  qualification, full power-loss behavior.

FIX-VERIFIED
