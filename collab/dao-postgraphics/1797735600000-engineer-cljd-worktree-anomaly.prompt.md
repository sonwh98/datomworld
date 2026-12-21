Created-GMT: 2026-12-22 02:40:00 GMT
Coding-Agent: qwen
Session-ID: pending (qwen CLI, caller-UUID)

# Task: Diagnose the CLJD fresh-worktree compile anomaly (solar-system / yin.repl.flutter, nil-message Faulty form)

Role: Build Systems Engineer

## Symptom (reproduced 2026-12-22, evidence preserved)
- In a FRESH git worktree (/Users/sto/workspace/datomworld-flutter-packet, branch feat/flutter-ratification-packet, base c4d453e30 — src/ byte-identical to master, verified by diff):
  `mise exec -- clj -M:clojuredart:cljd compile datomworld.demo.solar-system` FAILS:
  "Compilation error … compiling namespace datomworld.demo.solar-system → compiling namespace yin.repl.flutter → === Faulty form === (ns datomworld.demo.solar-system …)" with NO exception message (nil-message throwable).
  `datomworld.demo.dao-gui`, `.earth-moon`, `.voxel`, `.artifact` all compile OK in the same worktree; the full entry `datomworld.demo.main` fails the same way (it requires solar-system).
  rm -rf .clojuredart did NOT help. flutter pub get ran. The cache-clean retest is at /tmp/cljd-solar-clean.log.
- On the MASTER checkout (/Users/sto/workspace/datomworld, same commit lineage, same mise toolchain): the SAME command SUCCEEDS ("All clear! 👌"). Evidence: /tmp/cljd-solar-master.log. Master compiles ALL five demos green.
- Captured logs: /tmp/cljd-datomworld.demo.solar-system.log (worktree fail), /tmp/cljd-solar-master.log (master pass), /tmp/cljd-full.log, /tmp/pubget.log.

## Your job (DIAGNOSIS FIRST, fix only if root cause is in-repo)
1. Identify what differs AT COMPILE TIME between the two checkouts for the yin.repl.flutter compile unit. Sources and deps.edn are identical — so it is compile-time ENVIRONMENT: something gitignored, cached, read from a path, or state-dependent. Candidates to check: .clojuredart cache contents (compare /Users/sto/workspace/datomworld/.clojuredart vs worktree), lib/cljd-out staleness, .dart_tool/package_config.json differences, pub cache resolution (worktree said "41 packages have newer versions incompatible"), classpath/aliases via `clj -P` dry runs in both, and any compile-time file read in yin.repl.flutter's require closure (yin.repl.main, yin.repl.embed).
2. Get the actual exception: the cljd compiler prints "Faulty form" then the throwable's message — here nil. Wrap or instrument (e.g. a small clj -M driver that calls the cljd compile entry with a caught-and-printed stack: ex-data + pst) so we learn WHAT throws nil. Do not modify production src/ to do this; a dev-side driver under src/dev/ or tools/ is fine.
3. If the root cause is in-repo (e.g. a compile-time read of a gitignored path, a macro relying on warm-cache state), fix it so a fresh worktree compiles all five demos; verify by `git worktree add` of a NEW clean worktree and compiling datomworld.demo.main green there.
4. If the root cause is environmental (toolchain/cache state outside the repo), document the exact worktree-recipe step that must precede cljd compile (e.g. a specific pub/copy step) and add it as a note or bb task so the next delegate never hits this.

## Deliver
Worktree /Users/sto/workspace/datomworld-cljd-anomaly (create, branch feat/cljd-worktree-anomaly off origin/master tip). NO master ops. Findings -> collab/dao-postgraphics/1797735600000-engineer-cljd-worktree-anomaly.qwen.findings.md (root cause, evidence, fix or recipe, verification). Commit + push the branch.
NOTE: your session may have no shell tools. If so, do the analysis + instrumented driver code, hand back the exact commands (as the relay-hardening round did), and say so plainly — the orchestrator executes.
