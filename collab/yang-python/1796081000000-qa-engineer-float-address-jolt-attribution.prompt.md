Created-GMT: 2026-12-01 07:4x GMT
Created-Local: 2026-12-01 14:4x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (JVM leg; shiva has guile+jolt installed too)
Task-ID: 1796081000000-qa-engineer-float-address-jolt-attribution

# Task: attribute the float-address golden drift under active jolt backends (3F)

Role: QA, TDD and Verification Engineer

## Evidence of record (jupiter nightly run-id 20261201-01 @ 4cd2bec3, shard yang.python)

`yang.python` rc=1, 287 tests, **3 failures** in
`yang.python.antlr.float-address-test/program-addresses-test`
(`float_address_test.cljc:258/263/268`) — the A / A' / record root-address goldens:

```
expected: :segment/blake3-20cbbfee8cbf2a08...   actual: :segment/blake3-7db4d389...
expected: :segment/blake3-b4fe46fe6799d22b...   actual: :segment/blake3-f43bbb0b...
```

## The critical observation (this is the attribution crux)

The SAME commit (`4cd2bec3`) ran **green** in a standalone
`bb test:quick-sharded` run ~1 hour earlier on the same host (yang.python
exit=0, 288 tests), and **red** in the nightly. The nightly's difference:
`bootstrap:jolt` + `build:jolt-native` ran as prerequisites (jolt-guile era;
guile 3.0.11 installed), and the quick plan differed (different JVM, different
load). The goldens' docstring shows this family re-mints per prelude change;
the addresses are blake3 hashes over artifacts whose bytes may depend on the
active jolt backend state.

## Mission (attribution round — measurement first, stop conditions per the template)

1. Reproduce in your own worktree at `origin/master` (`bb gen:antlr`):
   `clojure -M:test -n yang.python.antlr.float-address-test` — record rc.
2. A/B the hypothesis: run it again in a tree where jolt is NOT bootstrapped
   (no `build/tools/jolt-env.sh`, no native lib) vs with `bb bootstrap:jolt &&
   bb build:jolt-native` first. Does the address change with jolt state?
   Also try `-v yang.python.antlr.float-address-test/program-addresses-test`
   alone in both arms.
3. Classify per row: (a) stale golden re-mint (if jolt-active bytes are the
   NEW contract truth — cite the contract lines that make jolt-active
   canonical), (b) pin drift, (c) production defect (backend changes program
   addresses — addresses must be backend-invariant; if so STOP, findings only),
   (d) order/environment dependence (paired-run proof).
4. Fix authority: (a) only, only within `test/yang/python/antlr/float_address_test.cljc`,
   re-minting from source per the family convention with provenance comment.
   (b)/(c) → STOP, findings only. (d) → report the setup step; driver fix routed
   separately.

## Verification (scoped only)

Per-row reproduction lines with exact addresses; both A/B arms' rc; kondo clean
if you edit.

## Deliverables

Branch `fix/float-address-jolt` if (a) fixes; findings
`collab/yang-python/1796081000000-qa-engineer-float-address-jolt-attribution.codex-gpt-6.1-terra.findings.md`.
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
