Created-GMT: 2026-12-13 10:3x GMT
Created-Local: 2026-12-13 17:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (JVM work; Architect ruling 1 rollout, step 1)
Task-ID: 1796565000000-engineer-php-corpus-partition

# Task: partition the permutation corpus into 4 deterministic shards (Architect ruling 1, rollout step 1)

Role: Implementation Engineer

## Ruling context (READ THE ARCHITECT FINDINGS FIRST)

`collab/general/1796525000000-architect-nightly-floor-and-i32-family.findings.md`
(archived on master c57ab370, astra ruling). Ruling 1 rollout step 1, verbatim
requirements:

> Have the PHP seat partition the existing ordered program IDs, e.g. by index
> modulo four, preserving the source, oracle lookup, and mismatch assertions.
> Check exact ID frequencies against `perms/full` (every ID once). Keep
> throw/refusal detection for every program. The full oracle lives under
> `build/yang-php/` and the current full test compares only available entries.
> Record executed, compared, missing and mismatched counts. Claim complete
> oracle parity only with 5,932 comparisons and zero mismatches.

Source anchors at the decision SHA (5abaffcd):
`test/yang/php/antlr/{e2e_test.clj,permutations.cljc,e2e_harness.clj,phpt_selection.edn}`.

## Mission

1. Fresh worktree at `origin/master`; `bb gen:antlr` first.
2. Split `permutation-corpus-full-test` into four deterministic slow vars —
   `permutation-corpus-full-shard-1..4` (or the naming the existing var
   structure prefers) — partitioning the ordered program IDs by index modulo
   four. Each shard: same `run-raw` fresh VM/session pattern, preserving
   source, oracle lookup, and mismatch assertions; throw/refusal detection
   per program; executed/compared/missing/mismatched counts recorded per
   shard (aggregating to the full test's totals).
3. The OLD `permutation-corpus-full-test` var is REPLACED by the four shards
   (the corpus content is identical — only the scheduling granularity
   changes). ID frequencies must check exact against `perms/full`: every ID
   exactly once across the four shards.
4. Keep every other test in the namespace untouched.

## Verification (scoped only)

- All four shards pass: `clojure -M:test -n yang.php.antlr.e2e-test -v
  …/permutation-corpus-full-shard-1` … `-shard-4`, each 0F, twice across
  fresh JVMs.
- ID frequency audit: 5,932 IDs, every ID exactly once across shards
  (assert or print the audit in findings).
- Aggregated executed/compared/missing/mismatched counts equal the old full
  test's counts.
- kondo clean.

## Deliverables

Branch `fix/php-corpus-partition`, push. Findings
`collab/general/1796565000000-engineer-php-corpus-partition.codex-gpt-6.1-terra.findings.md`
(the partition scheme, ID frequency audit, per-shard counts, every rc).
Never merge to master yourself — the master-green seat countersigns and lands
(the nightly cadence exception follows this landing).

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
