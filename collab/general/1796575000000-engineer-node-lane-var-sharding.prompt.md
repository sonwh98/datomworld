Created-GMT: 2026-12-20 09:0x GMT
Created-Local: 2026-12-20 16:0x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.2-sol on jupiter (driver work; node-lane speed treatment)
Task-ID: 1796575000000-engineer-node-lane-var-sharding

# Task: var-split the node lane's heavy shards — the node nightly wall is ONE 9.6h job (Architect-style treatment, node edition)

Role: Implementation Engineer

## Measured problem (shiva nightly 20261218-0454, node lane 9.75h total)

Per-shard walls from `~/ci/nightly-results/20261218-0454/node-shard.log`
(`rc=N secs=N` lines) — the node lane shards by SUBSYSTEM, and the wall is
one mega-shard:

| node shard | wall |
|---|---|
| **uncovered.yang.typescript.antlr.corpus-test** | **34,619 s = 9.62 h** — THE critical path |
| yin.vm (whole subsystem, one job) | 24,432 s = 6.8 h |
| yang.python (whole subsystem, one job) | 21,603 s = 6.0 h |
| yin.repl | 7,946 s = 2.2 h |
| uncovered…typescript source-call-test | 5,300 s |
| yang.base | 4,307 s |
| remaining shards | <40 min each |

Serial-equivalent ~27-28 h compressed to 9.75 h — but the 9.6 h ts-corpus
mega-shard runs essentially alone for the whole lane. This is the node
edition of the exact problem the JVM lane solved with var-sharding + weights
(runs-ndjson-measured, LPT schedule, work-stealing pool).

## Mission

1. **Split the ts-corpus mega-shard** into its discrete vars
   (t1/t2/t3-bundled-matches-node, t1/t2/t3-linked-matches-node — the
   `yang.typescript.antlr.corpus-test` vars) as separate parallel node jobs,
   mirroring the JVM lane's per-var php corpus split (fix/php-corpus-partition
   precedent, 5,932-ID corpus → 4 shards).
2. **Split the `yin.vm` and `yang.python` subsystem shards** by namespace
   groups (e.g. 2-4 jobs each, split by the measured per-namespace walls
   inside those subsystems — balance by wall, LPT-style).
3. **Reconcile like the JVM lane**: node manifest var identities reconcile
   against discovery; nothing silently dropped; the uncovered.* residual
   shard pattern stays.
4. **Worker count**: raise the node-lane worker count within shiva's 24
   cores (the shard children are independent processes; pick a sensible
   default and document it in usage).

## MISE TOML NODE REQUIREMENT (owner directive)

**Every sharded node job must run the node toolchain managed by mise —
resolved from the repo's mise.toml — not a system node or a hardcoded path.**
The driver process itself inherits the mise environment (`eval
"$(mise env -s bash)"` at launch); the shard spawn must inherit that PATH (or
explicitly resolve the mise node), and each shard must log the `node
--version` it runs so the pin is verifiable per shard. Verify in the dry plan
that the resolved node binary path is the mise one (e.g.
`~/.local/share/mise/installs/node/<ver>/bin/node`) and that it matches the
mise.toml pin.

## Verification (scoped only)

- Planner self-tests green (`bb -cp src/dev src/dev/nightly_test.clj` or the
  current self-test entry); kondo clean on edited files.
- Dry plan (`--list-slow` node mode or your mechanism's print): the ts-corpus
  vars as separate child commands, yin.vm/yang.python split into their
  groups, per-shard `node --version` logged/verifiable = mise pin.
- Replay against the 20261218-0454 node-shard walls: projected makespan
  (before: 9.62h mega-shard critical path).
- No JVM/dart lane changes.

## Deliverables

Branch `fix/node-lane-var-sharding`, push. Findings
`collab/general/1796575000000-engineer-node-lane-var-sharding.codex-gpt-6.2-sol.findings.md`
(the split scheme, dry-plan outputs, mise-node verification, replay makespan,
every rc). Never merge to master yourself — the master-green seat countersigns
and lands, then the next shiva node/dart nightly measures the real wall.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
