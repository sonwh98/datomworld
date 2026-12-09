Created-GMT: 2026-12-09 06:16:15 GMT
Created-Local: 2026-12-09 13:16:15 +07

# Task: Review `/Users/sto/workspace/dao.commerce` for Proper Usage of `dao.stream.flow` v1

Role: Reviewer / Architect (`gpt-6.2-astra`)
Mode: Read-only (`-s read-only`) — DO NOT edit or modify any files in either repository.

## Reference Truth (in `/Users/sto/workspace/datomworld`)
Read these first to inspect the exact landed `dao.stream.flow` v1 and `dao.stream.literal` contracts:
1. `/Users/sto/workspace/datomworld/docs/design/dao.stream.flow.md`
2. `/Users/sto/workspace/datomworld/docs/design/dao.stream.literal.md`
3. `/Users/sto/workspace/datomworld/src/cljc/dao/stream/flow.cljc`
4. `/Users/sto/workspace/datomworld/src/cljc/dao/stream/literal.cljc`

## Review Target (in `/Users/sto/workspace/dao.commerce`)
Inspect EVERY relevant file in `/Users/sto/workspace/dao.commerce`:
1. `deps.edn`, `bb.edn`, `shadow-cljs.edn`
2. All source files under `src/cljc/dao/commerce/` and `src/cljs/dao/commerce/` (plus any CLJ files if present)
3. All tests under `test/dao/commerce/`
4. `docs/design/dao.commerce.md`

## Evaluation Criteria
Determine whether `/Users/sto/workspace/dao.commerce` is using `dao.stream.flow` v1 correctly, and report strictly factual findings with exact `file:line` citations:

1. **Current Code State & Dependency Pin**:
   - Does `dao.commerce` code currently require/use `dao.stream.flow` or `dao.stream.literal` at all, or does it still wire `dao.stream` (`memory-log`, `ringbuffer`, cursors, `append!`, `next`) / callbacks / atoms / custom loops manually?
   - Does `deps.edn` pin a `datomworld` SHA that includes `dao.stream.literal` and `dao.stream.flow` (landed at `5fa4e2b3`), or an older SHA?
2. **Code & Spec Mismatches Against Landed `dao.stream.flow` v1 (`flow.cljc` & `dao.stream.flow.md`)**:
   - Inspect both the running code (what dataflow exists today and whether it violates `dao.stream.flow` or `dao.stream` principles) AND `docs/design/dao.commerce.md` (which outlines the intended `dao.commerce` flow wiring!).
   - Specifically check against `dao.stream.flow.md` and `flow.cljc`:
     - `normalize` / `normalize-live` / `validate-ir` / `boot!` / `step!` / `close!`
     - `#dao/stream` reader usage (`dao.stream.literal/readers` on CLJ vs `cljs.reader` on CLJS, no `^meta`)
     - `(-> ...)` pipeline syntax: streams at both ends (no zero-input `:edge/http-ingress` / zero-output `:edge/http-egress` — must use `:dao.stream.flow/boundary :ingress` / `:egress` + `:boundary-writers`)
     - Stage definitions: `:fn` / `:reducer` / `:init` / `:input` / `:result :value`/`:control` / `:args` factories vs stale pre-rescope `:exec {:kind :host/:yang :seam ... :mode :fold ...}`
     - `:dao.stream.flow/control` emit maps vs raw return values, single-use linear runtime threading across `step!`/`close!`
     - Retention & gap policies (`:complete`/`:halt`, `:evicting-snapshot`/`:adopt`, `:evicting-command-with-reconcile`/`:reconcile`) and `:boundary-writers` settlement/teardown
     - What features `dao.commerce.md` mentions that belong to `dao.stream.flow.durable.md` (not yet implemented in v1) vs what v1 already supports directly.
3. **Prioritized Actionable Recommendations (`P1`, `P2`, `P3`)**:
   - Concrete step-by-step migration/fix plan (exact files, lines, and target changes) for both `dao.commerce` code and `docs/design/dao.commerce.md` so `dao.commerce` uses `dao.stream.flow` v1 cleanly and idiomatically.

Begin the final response with a concise **Verdict / Executive Summary**, followed by **Code Review (`src/` & `test/` & `deps.edn`)**, **Design Spec Review (`docs/design/dao.commerce.md`)**, and **Prioritized Migration Plan (P1/P2/P3)** with exact `file:line` evidence.
