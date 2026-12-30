Created-GMT: 2026-12-29 22:53:03 GMT
Created-Local: 2026-12-30 05:53:03 +07
Coding-Agent: codex
Session-ID: 01a2c3f3-9f2e-7d62-924a-6bb8a54fddbb
# Task: engineer-star3-2c-paragraph-breaking-r2
Role: Software Engineer
Implementers:
- Model: gpt-6.2-sol | Assigned: 1798584783000 | Status: active | Rationale: Resume original Codex author session to fix all 6 review findings (1 BLOCKER, 4 MAJOR, 1 MINOR) from Gemini R1 review

# R2 Fix Prompt: `star3-2c` — Address All 6 Review Findings

Your `star3-2c` implementation was reviewed by Gemini (`gemini-4-neon-high`) in:
`collab/dao-star/1798584314000-reviewer-star3-2c-paragraph-breaking.gemini-4-neon-high.findings.md`

Read that full review report carefully and fix **all 6 findings** (1 `BLOCKER`, 4 `MAJOR`, 1 `MINOR`) strictly within `src/cljc/dao/gui/layout/paragraph.cljc` and `test/dao/gui/layout_paragraph_test.cljc`:

1. **[BLOCKER]** Fix the infinite loop and silent content drop in incremental greedy (`greedy-break`, `affected-line`, `greedy-lines`): use `(>= i n)` / `(>= (:next previous) (count items))`, prevent `affected-line` from freezing a line across a zero-width break at `dirty`, and validate that the frozen prefix boundary (`from` and the preceding break item) remains valid against `items` before reusing `prefix`. Add regression tests for shrunk item vectors and zero-width break edits.
2. **[MAJOR]** Fix ragged alignments (`:left`/`:ragged-right`, `:right`/`:ragged-left`, `:center`) in `fit` and `materialize-line`: never shrink inter-word glue on non-justified lines (always `:target nil`, `delta < 0` is overfull), and apply finite ragged stretch scoring on non-final lines in Knuth–Plass DP so ragged/centered paragraphs are balanced rather than front-starved. Add multi-line ragged/center DP and non-shrinking tests.
3. **[MAJOR]** Fix empty forced-line `:start`/`:end` reporting in `materialize-line` to use `(:start selected)` instead of `(:offset break)` so consecutive newlines produce distinct `[0 0]`, `[1 1]`, `[2 2]` ranges for caret realization. Update the existing test assertion and add a consecutive-newline test.
4. **[MAJOR]** Guard `reuse?` in `greedy-lines` against `terminal-line?` mismatches when `(:next line) == common-start == (count items)` (require `(< (:next line) (count items))` or matching `terminal-line?`). Add a regression test.
5. **[MAJOR]** Validate `break-lines` option maps (`:mode`, `:align`, budgets, penalties, tolerance, looseness) and emit a structured diagnostic (`::invalid-options` or equivalent) instead of throwing `NullPointerException` or propagating `NaN` / accepting unknown `:mode`. Also verify non-map items in `items` return a structured diagnostic without throwing. Add negative tests.
6. **[MINOR]** Add a missing-binding guard to `shape-text` and align `round-even` with `dao.gui.layout`'s `-0.0` guards.

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.layout-paragraph-test` (0 failures, 0 errors).
2. Run `jolt -Srepro -M:jolt:test -n dao.gui.layout-paragraph-test` if available (do not leave untracked `.jolt/` changes).
3. Run `git diff --check` (exit 0).
4. Report exact test/assertion counts and a concise 1–6 mapping with standard header fields.
