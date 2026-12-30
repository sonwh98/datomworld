Created-GMT: 2026-12-29 23:16:49 GMT
Created-Local: 2026-12-30 06:16:49 +07
Coding-Agent: agy
Session-ID: 094ff38d-eb12-4a55-8de5-10dad2211d01
# Task: engineer-star3-2f-layout-integration-r3
Role: Software Engineer
Implementers:
- Model: gemini-4-neon-high | Assigned: 1798586209000 | Status: active | Rationale: Resume original Gemini author session to resolve final 3 surgical R2 items

# R3 Fix Prompt: `star3-2f` — Resolve Final 3 Surgical R2 Items

Codex (`gpt-6.2-sol`) verified Items 4–8 and the zero-capacity blocker are resolved, narrowing the remaining issues to **3 surgical items** in `collab/dao-star/1798586085000-reviewer-star3-2f-layout-integration-r2.gpt-6.2-sol.findings.md`:

1. **[MAJOR · Item 1] Validate `:rows` type BEFORE numeric comparison (`layout.cljc:1585`):**
   - A malformed root with `{:rows :bad :ticks 1 :stride 1 :capacity 32}` throws `ClassCastException` in `window` (4-arity & 5-arity) and `update-extent` because the capacity guard compares `:rows` before checking `(integer? (:rows root))`.
   - Validate all node field types (`integer?`, `number?`, etc.) BEFORE any `<`/`<=`/`>` comparison. Add `{:rows :bad :ticks 1 :stride 1 :capacity 32}` to the malformed-index regression tests.

2. **[MAJOR · Item 2] Reject ambiguous same-origin text placements even on in-order branch (`draw2d.cljc:3796, 3838`):**
   - When multiple unclaimed text placement entries match the same node's text & snapped origin (e.g., two self-consistent entries for `"Hi"` at `[x, y]` with different baselines `12` vs `24`), do NOT silently take the first entry on the in-order branch!
   - Also validate the entry's `:ascent` / `:baseline` against the draw op's own font/ascent (when known) and check for ambiguity across ALL unclaimed entries matching `(text, origin)` — if more than one distinct unclaimed placement matches ambiguously, fall back cleanly to unsnapped placement!
   - Add a repeated-text regression fixture with identical origins and reversed entries verifying order-independent behavior.

3. **[MAJOR · Item 3] Convert caller-supplied `:clip-bounds` & `:clip` transforms ONCE at public `lower-ui-node` boundary (`draw2d.cljc:4050, 4191, 4421`):**
   - When `lower-ui-node` is called directly with `:physical-placements` at `2×` and a caller-supplied logical `:clip-bounds [0 0 5 5]` (or caller-supplied parent `:clip`), convert caller-supplied `:clip-bounds` and `:clip` transforms into physical coordinates (`[0 0 10 10]`) ONCE at the public `lower-ui-node` entry boundary, then keep inherited clips in physical coordinates throughout traversal!
   - Add a direct `lower-ui-node` regression test at `2×` with caller-supplied `:clip-bounds [0 0 5 5]` and a snapped rect at `[6 6 10 10]` verifying the emitted `:clip-bounds` is `[0 0 10 10]` (physical, matching the vertices).

## Verification Requirements
1. Run `clojure -M:test -n dao.gui.layout-integration-test -n dao.star.wgpu-ui-stream-test` (0 failures, 0 errors).
2. Run `git diff --check` (exit 0); keep `.jolt/` clean.
3. Keep changes strictly within your 4 owned files and include standard header fields + 1–3 mapping.
