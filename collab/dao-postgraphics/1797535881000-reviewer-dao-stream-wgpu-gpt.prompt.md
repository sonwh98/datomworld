Created-GMT: 2026-12-17 19:31:21 GMT
Created-Local: 2026-12-18 02:31:21 +07 (Indochina Time)
Coding-Agent: codex
Session-ID: pending (provider-generated; capture `thread.started.thread_id` from stdout log)
# Task: Third cross-family review — `docs/design/dao.stream.wgpu.md` (independent pass, then differential)
Role: Senior Code Reviewer (adversarial; GPT family, independent of the qwen/deepseek passes)
Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-12-18 02:31 +07 | Status: active | Rationale: owner instruction "I want codex to also review dao.stream.wgpu.md"; third-family lens on a design about to enter owner ratification; single-codex-pool sequencing noted (DaoStar demo dispatch may queue behind this)

## Two-phase protocol (order is binding)
**Phase 1 — INDEPENDENT.** Review the draft WITHOUT reading the two closed review artifacts (`collab/dao-postgraphics/1797535037000-architect-dao-stream-wgpu-review.qwen4-max.findings.md`, `1797535038000-reviewer-dao-stream-wgpu-engineering.deepseek-v4-pro.findings.md`). Write your Phase-1 verdict to the findings file first. Any contamination defeats the cross-family purpose.
**Phase 2 — DIFFERENTIAL.** Only after Phase-1 verdict is written: read both closed findings and produce an agreement/disagreement table — explicitly including places where qwen4-max and deepseek AGREE, which is where unanimity blind spots live; you may uphold, refute (with evidence), or extend each.

## Read-first (Phase 1)
1. `docs/design/dao.stream.wgpu.md` — draft under review (§§1–9)
2. `docs/design/dao.stream.md`, `docs/design/dao.stream.host-boundary.md`, `docs/design/dao.stream.datagram.md` — contracts it must satisfy
3. `docs/design/dao.postgraphics.v11.md` §§2–6, §9 — the workloads and gates it must carry
4. `src/cljc/dao/nao/wgpu/{word,schema,ledger,custodian,mock}.cljc` + tests — merged Slice B (supersession target)
5. `src/cljc/yang/stage/cadence.cljc` + `src/cljc/yang/postgraphics/wgpu/composer.cljc` — merged C composer (re-target subject)
6. `collab/dao-postgraphics/1797534711960-orchestrator-dao-stream-wgpu-wave-d-hold.prompt.md` — owner directive + required rulings 1–5

## Review lenses (rule on all; concrete amendments with apply-ready text where broken)
1. **Conformance:** command/fact stream shape vs `dao.stream.md` + host-boundary Test 2 + non-blocking outcome discipline; descriptor purity; no blocking drain.
2. **Sufficiency:** walk real cadences (UI quad/text/mask incl. nested stencil, skinned 3D PBR frame, NV12/P010 video frame, offscreen readback, swapchain present, compute ping-pong) through the five command kinds AS DRAFTED; list every invention required.
3. **Residency & retirement safety:** which Slice B guarantees (`ledger.cljc` zero-effect refusal, eviction determinism, `word.cljc` checked u64 carry, `custodian.cljc` child-before-parent teardown, budget accounting) lack a stated boundary-side replacement; what parity gate must precede deletion.
4. **Host seams:** Chrome same-task `getCurrentTexture`/`requestAnimationFrame`, async-validation reality of `queue.submit`, Jolt foreign-call crossing budget vs §9 per-runtime admission rows (5–8, 24 — per-runtime semantics are owner-ratified; do not re-litigate, check the draft preserves them).
5. **Cutover economics:** the migration blast radius on merged code — what survives untouched (A? C's closed-plan discipline? P1 shader corpus? NWGP wire? mock?), minimal-change ordering, and whether the draft's §7–§9 are implementable as written for a browser-first Wave D.
6. **Determinism/parity:** 4-runtime differential story — fact ordering, encoding canonicality, replay equality.

## Constraints
- READ-ONLY: `-s read-only`; your only write is the findings file. No `bb test`; targeted source reads only.
- Do not opine on whether dao.stream is the right direction (owner decided). Concrete rulings, not option menus. Cite `path:line`.

## Deliverable
Findings file: `collab/dao-postgraphics/1797535881000-reviewer-dao-stream-wgpu-gpt.findings.md`, standard Completed header (Completed-GMT/Completed-Local/Coding-Agent/Session-ID), then:
- `PHASE-1 VERDICT: RATIFY` | `RATIFY-WITH-EDITS` (exact edits inline) | `REJECT-WITH-COUNTERPROPOSAL`
- Findings by severity P0–P3, each `path:line` + failure scenario + fix
- `PHASE-2 DIFFERENTIAL` table: prior finding → position (AGREE / AGREE-EXTEND / DISAGREE-with-evidence / NEW), covering at minimum the deepseek 1×P0/5×P1 set and the architect's E1.1–E4.2 + A5.1–A5.6 edit list, plus your verdict on OQ-1…OQ-5c with a recommendation where you differ.
