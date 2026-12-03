Created-GMT: 2026-12-02 03:30:00 GMT
Created-Local: 2026-12-02 10:30:00 +0700 (Asia/Ho_Chi_Minh)
Coding-Agent: interactive (ZCode, glm-5.3-flash)
Session-ID: not-applicable (interactive seat)
# Final Report: the Guile port — yin.repl on jolt under GNU Guile 3.0.11

Seat: orchestrator-logs/1795860869-zcode-glm-5.3-flash-guile-port.md
(continuing the agy seat's log 1795770612 and the Gambit seat's governing
brief 1795762587351). Takeover briefs: 1795762587351 (Gambit seat) and
1795845258000 (agy seat).

## 1. Parity matrix across the six backends

The authoritative matrix is committed in the fork:
`guile/parity@6ad2a9d6` → `host/guile/PARITY.md` (15 capability rows × 6
backends: jvm, node, dart, jolt-chez, jolt-gambit, jolt-guile; every cell
carries an evidence path or a documented refusal). Summary of what is NOT
consistent with the full backends (owner directive 7: "let me know"):

- `jolt-guile` capabilities (both darwin-arm64 and linux-x86_64 unless
  noted): Clojure frontend; `mem`, durable `file:` (restart recovery to
  the same bytes), `dht:` stores with two-node signed UDP replication and
  publish/fetch; qualified fixed-signature FFI (loader, memory, calls with
  boundary errno, same-thread + attached `[:int32]→:int32` callables,
  socket `ioctl`/`fcntl` wrappers, SHA-256/Ed25519/entropy/BLAKE3);
  `free-callable` quiescence protocol proven with two concurrent foreign
  pthreads through forced GC.
- Gaps (each a message-carrying refusal asserted by name in `guileffi`/
  `guileyinrepl`; exact strings in `host/guile/ffi/README.md`; rows filed
  in datomworld `docs/agents/known-gaps.md`, 513→518): by-value/variadic
  FFI signatures, aggregate layouts, typed bulk arrays, direct buffers,
  AOT boot-file export, auto arenas, GC-stall reporting, Chez stack probe,
  generic system-library discovery, `:yang/python` frontend
  (unavailable-parser), WebSocket serving (no listener; signed names flow
  through the DHT publisher instead), first-prompt timing (archived
  whole-session bound recorded; exact measurement open).
- Windows/Android: excluded from Guile qualification claims per the
  governing brief §6.6; CI shards skip by detection.

## 2. Pins

- Guile: 3.0.11, mise-managed via the mise-plugins/mise-guile asdf plugin
  (pinned full HEAD SHA), GPG-verified tarball; darwin needs the
  `ac_cv_func_pipe2=no` override (macOS 26 SDK pipe2 — the 2026-11-18
  crash root-caused in Phase 1).
- Fork branch SHAs: `guile/integration@ea3cee3c`, `guile/audit@f5c80d00`,
  `guile/design@e25811a0`, `guile/adapter-core@c02320c5`,
  `guile/adapter-gates@e0ccc87a`(+e4a17301), `guile/adapter-ci@0b1e9059`,
  `guile/repl@86911e22`, `guile/stores@45fe5194`,
  `guile/parity@6ad2a9d6` — all pushed to sonwh98/jolt.
- datomworld pin: `25c3a8b7` → **`45fe5194`**, landed on master at
  `f70d1106` (branch guile/pin-advance@d63e98da + master re-merges
  5f0cad62/f70d1106). Manifest records the per-host scope.

## 3. How to run it

- Toolchain: `bb bootstrap:jolt` (exports JOLT_GUILE, requires the pinned
  3.0.11 — fatal since Phase 4).
- REPL: `bb yin-repl --backend jolt-guile` (source-backed session; `--help`
  lists the capability notes). Docs: `src/cljc/yin/vm/docs/yin.repl.md`
  §"Uniform launcher".
- Gates (jolt clone): `make guilecheck` (141/0), `make guilesourceload`,
  `make guiledht`, `make guiledht-durable` (7200s budgets), `make
  guileyinrepl` (ordered state machine), `make guileffi`; adaptercheck
  covers Chez+Guile legs.

## 4. §6.13 decisions (recorded)

All logged in the seat log per entry; notable: resume-by-state after every
quota death (codex r1/r3/r4, agy r5); the claude→claude-cloud→muse reviewer
lane walk when both Anthropic lanes failed; gate execution consolidated to
the orchestrator for sandboxed delegates (acceptEdits Bash denial, muse
sandbox); target-local fixes over shared-protocol changes throughout
(5f34a52d precedent); stale-base failures classified by controlled
comparison before landing.

## 5. What was not done, and why

- Fork-main reconciliation with the host lineages: explicitly deferred by
  the governing brief §6.2 — recorded as the open upgrade-gate item. The
  pre-sync lineage lacks upstream's newer frontend catalog (`:typescript`
  catalog fix landed on master mid-track; my pin branch re-merged master
  to pick it up — the datomworld-side tests now pass).
- Gambit battery "all three platforms": windows excluded per §6.6;
  darwin+linux Gambit evidence stands.
- Exact Guile first-prompt timing: archived whole-session bound recorded;
  measurement open (parity matrix row).
- Upstreaming to jolt-lang/jolt: not attempted (§6.6), recorded as
  possible follow-up.

## 6. Unresolved risks

- None known in the landed code. The CI failures on `guile/*` branches are
  the two documented pre-existing lineage reds (clj-kondo reader
  conditionals in stdlib/jolt/socket/native.clj; test-3/4 Clojure-download
  infra flake) plus the postgraphics seat's in-flight Dart W3/W5D reds on
  master (reproduce at tip; owned by that seat).

## 7. Known-gaps rows added

datomworld `docs/agents/known-gaps.md` 513→518 (five jolt-guile rows,
landed 6490e8f5 with union count check).

## 8. Delegate rounds (models, sessions, artifacts)

Per-round detail in the seat log; summary: codex gpt-6.2-sol (design
task-478; adapter-core r5; adapter-gates 3b; adapter-ci + r2/r3/r4 CI
fixes; Phase 4 r1/r2; 5b r1/r3/linux; Phase 6 parity), agy gemini-4-argon/
hydrogen (audit r3-r6, toolchain r3-r4, 3a r1-r4, 5b r4-agy deadline fix),
glm-5.3 (3a confirm, 3b review+confirm, 3c review, Phase 4 review, 5a
review, 5b r2-r5 rounds — later reserved for orchestration per owner),
claude/claude-cloud/muse (5b review — muse delivered ACCEPT-WITH-NOTES),
muse (5b review ACCEPT). All prompts/findings/stdout under
`collab/jolt/` (committed).
