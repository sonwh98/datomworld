Created-GMT: 2026-12-13 03:3x GMT
Created-Local: 2026-12-13 10:3x +0700
Dispatched-By: master-green orchestrator seat (interactive)
Destination: codex exec -m gpt-6.1-terra on jupiter (implementation round; Architect ruling 2)
Task-ID: 1796560000000-engineer-i32-constructor-invariant

# Task: implement the checked-record constructor invariant (Architect ruling 2)

Role: Implementation Engineer

## Ruling context (READ THE ARCHITECT FINDINGS FIRST)

`collab/general/1796525000000-architect-nightly-floor-and-i32-family.findings.md`
(archived on master, astra ruling, decision basis 5abaffcd). The full plan is
in its "Enforce each representation when its producer constructs it" section
— follow it, including the four numbered implementation points and the gate
specification. Summary:

Four nightly reds were one mechanism: ClojureDart doubles/maps reaching
`:i32` fields in `src/cljc/dao/postgraphics/binary.cljc` `encode_commands`.
Per-site fixes landed (c7222d57, 3c194708, f7a61a0d); the Architect ruled
the durable answer is a checked-record constructor at construction time.

## Mission (per the ruling's plan)

1. Add the eager, pure checked-record constructor shared by the renderer and
   direct demo builders, derived from `binary/command-layouts` (today:
   `:scissor` `:x :y :w :h`; `:draw-indexed` `:vertex-offset`). Fields must
   satisfy `integer?` + inclusive i32 range. Return the ordinary record —
   no blanket cast; pixel quantization stays at the established callers.
2. Apply it at `wgpu-renderer/draw-records` and
   `datomworld.demo.earth-moon-mac/commands` (the demo builds its own stream
   — a check only in `lowering/append-draw` does not cover it).
3. Validate each completed Packed12F row at geometry construction (12 finite
   numbers, fractional UVs allowed; reuse
   `dao.postgraphics.validation/finite-number?`) on cache miss — no per-frame
   cache-hit cost.
4. Diagnostics through the existing postgraphics validation reason: producer,
   op kind, field/row index, expected shape/range, observed value/type.
   Keep the strict `binary` encoder as the independent check for raw callers.

## Verification (per the ruling's gate — this is the bar)

- Direct constructor tests: both signed endpoints (incl. valid negative
  vertex offsets), both overflow directions, missing and fractional fields,
  an integer-valued double; on JVM and Dart. Node: fractional + range
  counterexamples (JS numbers share one representation). Accept fractional
  UVs; reject an appended map AND a map occupying one of 12 slots; check
  diagnostic location.
- On shiva: `bb src/dev/cljd_agg.clj --only` for `dao.postgraphics.path-test`,
  `dao.postgraphics.wgpu-renderer-test`,
  `datomworld.demo.earth-moon-mac-test` individually — 0F twice.
- Matching JVM tests 0F twice; portable cases on Node 0F.
- Malformed examples fail AT CONSTRUCTION; valid examples keep decoded
  scissor/UVs/deterministic bytes.
- kondo clean.

## Deliverables

Branch `fix/i32-constructor-invariant`, push. Findings
`collab/general/1796560000000-engineer-i32-constructor-invariant.codex-gpt-6.1-terra.findings.md`.
Never merge to master yourself.

Begin the final response exactly with:
Completed-GMT / Completed-Local lines.
