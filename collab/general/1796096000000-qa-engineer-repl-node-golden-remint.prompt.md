Created-GMT: 2026-12-01 11:0x GMT
Created-Local: 2026-12-01 18:0x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on shiva (the node leg failed there)
Task-ID: 1796096000000-qa-engineer-repl-node-golden-remint

# Task: re-mint the yin.repl node frontend-catalog golden (pre-attributed (a))

Role: QA, TDD and Verification Engineer

## Evidence of record (nightly 20261130-1345 @ 4cd2bec3, node leg; attribution round 1796091000000)

`yin/repl/main_test.cljc:397`
(`the-interactive-composition-holds-every-standard-language`): the expected
refusal message lists installed frontends `:clojure :php :python :typescript`;
node's actual truth is `:clojure :php :python` — **confirmed stale golden**:
`yin.repl.frontends/standard` installs TypeScript only in its `:clj` branch
(by design; `docs/design/yang.typescript.md` portability section — source
parsing is JVM-only, node consumes CST packets).

Prior round note (custody stop): the previous attempt edited this golden
while a build was in progress and discarded the edit. Start clean.

## Mission (your surface: `test/yin/repl/main_test.cljc` ONLY)

1. Fresh worktree at `origin/master`; `bb gen:antlr`, `bb deps:npm`,
   `bb build:yin-repl-node` BEFORE touching any file (the custody lesson).
2. Read node's actual refusal message from a clean build and re-mint the
   expected string per-row with a provenance comment (cite the :clj-only
   typescript install and the design doc line).
3. Check the neighboring rows in the same test for the same :clj/:cljs
   divergence (expected strings naming installed frontends) and re-mint any
   row that provably encodes JVM truth on the node leg. No other files.

## Verification (scoped only)

`node target/node-tests.js --test=yin.repl.main-test` → 0 failures, twice
from fresh builds; kondo clean. Branch `fix/repl-node-golden`, push. Findings
`collab/general/1796096000000-qa-engineer-repl-node-golden-remint.codex-gpt-6.1-terra.findings.md`.
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
