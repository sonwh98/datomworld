# Review Task: Architect Sign-off Check — `dao.star` Mode 2 Slice 1

- Timestamp: 1796380574185 (2026-12-04T10:36:14.185Z)
- Worktree: `/Users/sto/workspace/wt-daostar-m2-s1`
- Branch: `feat/dao-star-mode2-s1`
- Role: Architect (`gpt-6.2-astra`, read-only review)

## Files to Review
- `src/cljc/dao/star/facts.cljc`
- `src/cljc/dao/star/content.cljc`
- `test/dao/star/facts_test.clj`
- `test/dao/star/content_test.cljc`

## Specifications & Contracts
- `docs/design/dao.star.mode2.md` (Slice 1 section, lines 21–35 & N1 channel binding/rotation/decision medium sections)
- `docs/design/dao.star.md` (Mode 2 export & content sections)
- `docs/design/dao.stream.middleware.md` (Gate 3 / `channel-allow-list` / capacity-one snapshot decision medium / append-based per-channel binding)
- `src/cljc/dao/jing/content.cljc`, `src/cljc/dao/stream/middleware.cljc`, `src/cljc/dao/stream/remote.cljc`

## Check List
1. Does the export fact schema/constructor in `src/cljc/dao/star/facts.cljc` match `docs/design/dao.star.mode2.md` (including `:dao.star/custody-occurrence`, closure module pins `:yin.k/modules`, content address, etc.)?
2. Does `src/cljc/dao/star/content.cljc` faithfully implement:
   - Per-lineage `dao.jing.content` service & live-lease gating?
   - One-time per-channel credential binding via append arg replacement (`channel-allow-list` / `:dao.stream.remote/channel` in `ctx`), without leaking the raw credential to the inner store?
   - Capacity-one snapshot decision medium carrying the full authorization index?
   - Rotated credential delivered once on the replacing channel, with old channel/credential rejected?
   - Closure admission restricting reads to continuation bytes + pinned `:yin.k/modules`?
   - Stepped client correlating refusals by request id without hanging or poisoning?
3. Are there any subtle P0/P1/P2 bugs, unhandled edge cases, CLJS/JVM parity issues, or unintended edits (`src/cljc/yin/vm/ucf/rows/` must be clean)?
4. Run `clojure -M:test -n dao.star.facts-test -n dao.star.content-test`, `node target/node-tests.js --test=dao.star.content-test`, and `git diff --check` if possible (read-only sandbox allows read checks; if shadow compile is needed note target/node-tests.js was already built).

Output a concise review with explicit **SIGNED OFF** or **CHANGES REQUIRED** verdict and severity-tagged findings (`file:line`).
