# Task: Implement `dao.star` Mode 2 — Slice 1 (`dao.star.content`, export fact in `dao.star.facts`, tests)

- Timestamp: 1796379675317
- Worktree: `/Users/sto/workspace/wt-daostar-m2-s1`
- Branch: `feat/dao-star-mode2-s1`
- Role: Implementer (`gpt-6.2-sol`)
- Specifications (authoritative for this worktree):
  - `docs/design/dao.star.mode2.md` (specifically Slice 1, lines ~1–40 and the N1/decision-medium/content sections)
  - `docs/design/dao.star.md` (Mode 2 export & content sections)
  - `docs/design/dao.stream.middleware.md` (Gate 3 / `channel-allow-list` / capacity-one snapshot decision medium / append-based per-channel binding)

## Strict Scope Guardrails
- Work **ONLY** in `/Users/sto/workspace/wt-daostar-m2-s1`.
- Implement **Slice 1 ONLY**:
  - `src/cljc/dao/star/facts.cljc` — add Mode 2 export fact schema/constructor/helpers per `dao.star.mode2.md` (including `:dao.star/custody-occurrence` and closure module pins `:yin.k/modules` etc. as specified). Update `test/dao/star/facts_test.clj` accordingly.
  - `src/cljc/dao/star/content.cljc` — per-lineage `dao.jing.content` service + Gate 3 channel-bound authorization (`channel-allow-list` / `:dao.stream.remote/channel` in `ctx`, one-time credential append on lineage-binding entry replacing inner arg, capacity-one snapshot decision medium with full authorization index, rotated credential delivered once on replacing channel, module closure admission against `:yin.k/modules`, `put!`/`get!` outcome handling including refused/unauthorized correlation by request id).
  - `test/dao/star/content_test.cljc` — cross-platform `.cljc` test suite covering both JVM (`clojure.test`) and Node CLJS (`cljs.test`), verifying all Slice 1 requirements from `dao.star.mode2.md`:
    - Export fact emission, fields, and `:dao.star/custody-occurrence` / `:yin.k/modules` integrity.
    - Per-lineage `dao.jing.content` store & fetch for continuation canonical CBOR bytes and pinned modules.
    - Gate 3 authorization:
      - Unauthenticated channel or unknown address / wrong lineage rejected cleanly (observable failure correlated by request id; refused get does not poison store or hang client).
      - Channel binding via one-time credential append on lineage-binding entry (inner handle does not receive raw credential), followed by subsequent requests authenticated by `:dao.stream.remote/channel` in `ctx`.
      - Capacity-one snapshot decision medium replacing authorization index; gate visibility enforcement.
      - Credential rotation: rotated credential returned once on replacing channel; old credential/channel rejected after rotation/revoke.
      - Closure admission: modules referenced by exported task (`:yin.k/modules`) admitted; arbitrary unpinned content addresses refused.
- Do **NOT** modify `src/cljc/yin/vm/ucf/rows/` or `docs/design/*.md`.
- Do **NOT** implement Slice 2 namespaces (`custody.cljc`, `dao.star.{driver,router,lease}` handoff state machine, `yin.vm.ucf.holder.*`). (If `dao.star.content` needs nothing from `yin.vm.ucf`, keep dependencies clean as specified in `dao.star.mode2.md`.)

## First Read These Existing Files
- `docs/design/dao.star.mode2.md`
- `docs/design/dao.star.md`
- `docs/design/dao.stream.middleware.md`
- `src/cljc/dao/star/facts.cljc` and `test/dao/star/facts_test.clj`
- `src/cljc/dao/jing/content.cljc`
- `src/cljc/dao/stream/middleware.cljc` and `src/cljc/dao/stream/remote.cljc`

## Verification Required Before Stopping
Run all of the following in `/Users/sto/workspace/wt-daostar-m2-s1` and report exact observed outputs:
1. JVM tests:
   `clojure -M:test -n dao.star.facts-test -n dao.star.content-test`
2. Node CLJS tests (note: Shadow CLJS requires Java 25; use `PATH="/opt/homebrew/opt/openjdk@25/bin:$PATH"` / `JAVA_HOME=/opt/homebrew/opt/openjdk@25` if default `java` is older):
   `npx shadow-cljs compile test && node target/node-tests.js --test=dao.star.content-test`
   (Also check `dao.star.facts-test` on Node if `.cljc` or confirm if `facts_test` is `.clj`.)
3. Linter:
   `clj-kondo --lint src/cljc/dao/star/facts.cljc src/cljc/dao/star/content.cljc test/dao/star/facts_test.clj test/dao/star/content_test.cljc`
4. Whitespace check:
   `git diff --check`
   Plus verify `git status -s` shows no unexpected files or edits to `src/cljc/yin/vm/ucf/rows/`.
