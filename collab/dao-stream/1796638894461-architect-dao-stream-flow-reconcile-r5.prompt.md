Created-GMT: 2026-12-07 10:21:34 GMT
Created-Local: 2026-12-07 17:21:34 +07
Coding-Agent: codex
Session-ID: 01a24fe5-968c-7690-939a-641a5c6143c5

# Task: Resolve Remaining 3 Narrow P2s and 14 P3s from glm-5.4 Verification Pass r3

Role: Lead System Architect

Implementers:
- Model: gpt-6.2-astra | Assigned: 2026-12-07 17:21:34 +07 | Status: active | Rationale: Resume the clean r4 Lead System Architect session to close the 3 remaining P2s and P3 polish items identified in glm-5.4 r3.

`glm-5.4` verified that all 4 P1 blockers and 18 of 20 r2 P2s are resolved (**0 P1 remaining**), returning `NEEDS REVISION (narrow)` on **3 new P2s** and **14 remaining/new P3s** in `collab/dao-stream/1796636965467-reviewer-dao-stream-flow-v1-verify-r3.glm-5.4.findings.md`.

## Read First
- `collab/dao-stream/1796636965467-reviewer-dao-stream-flow-v1-verify-r3.glm-5.4.findings.md` (read Section 2 and Section 1 partials in full)
- `docs/design/dao.stream.literal.md`
- `docs/design/dao.stream.flow.md`
- `docs/design/dao.stream.flow.durable.md`

## Resolution Requirements
Resolve **all 3 P2s** and **all 14 P3s** listed in `1796636965467-reviewer-dao-stream-flow-v1-verify-r3.glm-5.4.findings.md`:
1. **The 3 narrow P2s in `docs/design/dao.stream.flow.md`**:
   - `flow.md:381`: `:transports` dispatch keys — use `dao.stream`'s existing contract keys `:dao.stream/create` and `:dao.stream/attach` plus one named open key (and clarify reuse of the existing host dispatch table).
   - `flow.md:382, 392-394`: Producerless `:mode :open` journal input — allow the external-input settlement binding to declare `{:finite true}` so the owner mints `:tail-cursor` via `(stream/cursor h :dao.stream/newest)` before enabling producers and publishes it on signal (avoiding the file-lock / pre-boot cursor impossibility).
   - `flow.md:402`: Read outcome `:dao.stream/transport-error` — branch on `:dao.stream/retry? true` (`:read-stalled` when true, `:faulted` when absent/false) just like `:dao.stream/refused`.
2. **All 14 P3s (including the 3 r2 P3 leftovers/partials noted in Section 1 & the 11 new P3s in Section 2)** across `docs/design/dao.stream.literal.md`, `docs/design/dao.stream.flow.md`, and `docs/design/dao.stream.flow.durable.md`:
   - `flow.md`: ASCII / UTF-8 byte ordering for canonical alias comparison; `:dao.stream.flow/pending` outcome in `close!` API row + `:interrupted` reason + adapter reader-handle close as release signal; scoping retention requirement to in-topology read streams + noting `:await-snapshot` is the only valid policy for delta class; defining who writes `:evicted` + naming `:on-partial-upstream` in core; enumerating port status vocabulary (`:active`, `:blocked`, `:read-stalled`, `:awaiting-settlement`, `:reattaching`, `:faulted`, etc.) in core; requiring settlement binding for any input with an external writer; naming exact keys in IR and `host-opts` tables (`:anchor`, pipeline/hop indices, backend factories option, budget keys, `:run-id`, code-version map).
   - `durable.md`: specifying `:logical-t` idle watermark behavior cleanly (either runtime-synthesized idle watermarks or consumer waits until settlement); renaming `"Admission"` and replacing `"source progress"` with `"input cursor progress"`.
   - `literal.md`: marking `read-literal` and `payload` private in the API table (so public count is cleanly 6); updating checklist lines `216-218, 233` (reject `^` metadata and unqualified refs; per-host CLJD `*data-readers*` round-trip); changing `"extension metadata"` -> `"extension keys"`, `"topology key"` -> `"flow keys"`, and `"preserving all :dao.stream/*"` -> `"all other :dao.stream/* keys"`.
3. **Permitted write scope**: ONLY `docs/design/dao.stream.literal.md`, `docs/design/dao.stream.flow.md`, and `docs/design/dao.stream.flow.durable.md` (landing pointers in `datom.world.md` and `dao.stream.md` stay deferred until commit). Do **NOT** edit code or commit.

## Verification Required Before Responding
1. Parse every fenced `edn` block in all three docs via `clojure -M -e` with `{:readers {'dao/stream (fn [x] {:dao.stream.literal/value x})}}`.
2. Verify all internal anchors (`Missing anchors: []`) and relative file links (`Missing files: []`).
3. Confirm zero `^{` in EDN blocks and zero forbidden `:runner`/`:exec`/`:yin/`/`yang.` keys in `dao.stream.flow.md`.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then list each P2 (1–3) and P3 resolution concisely, file line counts, and exact verification outputs.
