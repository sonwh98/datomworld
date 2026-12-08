Created-GMT: 2026-12-07 09:00:35 GMT
Created-Local: 2026-12-07 16:00:35 +07
Coding-Agent: codex
Session-ID: 01a24f90-25fb-7643-9336-ba1bb2c7ecca

# Task: Align dao.stream.flow.md headings and dao.stream.flow.durable.md terminology with v1 core

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-07 16:00:35 +07 | Status: active | Rationale: Resume same Lead System Architect thread to complete cross-doc terminology alignment and heading cleanup.

During independent orchestrator verification of your previous round, two cleanup/alignment items were identified. Fix both cleanly within the same write scope (`docs/design/dao.stream.flow.md` and `docs/design/dao.stream.flow.durable.md` only; do not edit code or other docs, and do not commit):

1. **In `docs/design/dao.stream.flow.md`**:
   - Remove the stray empty duplicate heading `## Retention and gaps` right above `## Edge Retention and Replay Requirements` (lines ~209–211). Keep a single clean heading (`## Edge Retention and Replay Requirements` or `## Retention and gaps`) and verify any internal links stay intact.
   - Remove the dangling `per OD-1` reference in `### Feedback Cycles and Checkable Host-Boundary Rules` (line ~285: `(such as dao.star per OD-1)` -> `(such as dao.star)`).

2. **In `docs/design/dao.stream.flow.durable.md`**:
   - Align all terminology and schemas with the revised v1 core contract in `docs/design/dao.stream.flow.md`:
     - Replace stale references to `:mode :fold`, `:mode :fold-project`, `entry(state, event)`, `ready-ports`, `:max-work-per-tick` / `:max-work-per-call`, `:status :computing`, and `:dao.stream.flow/project` with the aligned v1 core grammar (`:reducer true`, `:init`, `:input :value | :event`, `:result :value | :control`, callable `(f v)` / `(f s v)` signatures, or explicitly define any durable extension-only options if required by durable publication).
     - Note: in `Durable`, if `:evicting-delta-with-snapshots` or `:restartable` needs batch/snapshot delivery semantics or multi-tick pause/resume, state them strictly in terms of the v1 core callable and `:result :control` schema rather than leftover pre-rescope keys (`entry`, `ready-ports`, `:mode :fold`, etc.).
   - Renumber Operational Walkthroughs sequentially `1, 2, 3, 4, 5` (fixing the `4` → `6` numbering jump).

3. **Verify before responding**:
   - Parse all fenced `edn` blocks in both `docs/design/dao.stream.flow.md` and `docs/design/dao.stream.flow.durable.md` via `clojure -M -e` with `{:readers {'dao/stream (fn [x] {:dao.stream.literal/value x})}}`.
   - Verify all internal anchors (`Missing anchors: []`) and relative file links (`Missing files: []`).
   - Confirm grep finds zero occurrences of `## Retention and gaps`, `OD-1`, `:mode :fold`, `ready-ports`, `:max-work-per-tick`, `:status :computing`, `:dao.stream.flow/project`, or `entry(`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then summarize exact changes and verification outputs.
