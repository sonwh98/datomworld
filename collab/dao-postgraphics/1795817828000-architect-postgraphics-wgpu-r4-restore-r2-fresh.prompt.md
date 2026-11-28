Created-GMT: 2026-11-27 22:14:14 GMT
Created-Local: 2026-11-28 05:14:14 +07
Coding-Agent: codex
Session-ID: cec41825-db45-48a6-aca7-2025482838cb
# Task: restore truncated sections 4-10 of docs/design/dao.postgraphics.wgpu.md (r4)

Role: Lead System Architect

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-28 05:14 +07 | Status: active | Rationale: strongest architectural authoring; authored nothing in this track before (independence preserved — the restorer must not be the reviewer of the same text); fresh write session because the round-1/2 architect thread is sandboxed read-only

## Situation

`docs/design/dao.postgraphics.wgpu.md` was revised to **r4** (mtime 2026-11-28 05:09:39), but the
write was truncated: the file is 123 lines and ends mid-sentence inside §3.1 ("...packs every
draw's 192-byte uniform header into a single per-frame uniform"). **Sections 4 through 10 are
lost** — the ABI table, binary formats, namespace layout, build matrix, slice plan, and open
risks — even though r4's §1 commitments still reference them ("18 extern C fns", "Slices
W0a/W0b/W1", feature-gated test readback symbol, etc.). The prior r3 text was overwritten and is
not preserved anywhere. The owner has confirmed the truncation was accidental and asked for
restoration.

## Your job

Restore §4–§10 of `docs/design/dao.postgraphics.wgpu.md` so the document is complete and
SELF-CONSISTENT with the r4 §1–§3.1 text already on disk. You are restoring a lost revision, not
redesigning: every section must implement the decisions r4 §1–§3.1 already states, and must
resolve the round-1/round-2 review findings as r4 claims to.

Read first (in this order):
1. `docs/design/dao.postgraphics.wgpu.md` — the surviving r4 §1–§3.1 is NORMATIVE for your
   restoration: keep its vocabulary (`:req/id`, `:res/id` safe-integer domain, `:device-epoch`,
   `:surface-epoch`, dynamic uniform buffer offsets with 192-byte binding, per-frame uniform
   arena, 18-symbol ABI, `jolt_wgpu_attach_surface`, subresource-aware mipmap handling,
   `dao.postgraphics.gui-adapter`, pacing `max-in-flight = 1`, W0a/W0b/W1 pre-freeze fixtures).
   Do NOT contradict or renumber what §1–§3.1 says; extend downward from it.
2. All four findings files in `collab/dao-postgraphics/`:
   - 1795795157000-architect-postgraphics-wgpu-feasibility.gpt-6.1-sol.findings.md (r1 architect)
   - 1795797511000-architect-postgraphics-wgpu-feasibility-r2.gpt-6.1-sol.findings.md (r2 architect — includes the r3-era W0a gate text at its reference "r3:337-339" and the subresource mipmap fix)
   - 1795795157000-vm-engineer-postgraphics-wgpu-feasibility.glm-5.3.findings.md (r1 VM — F1/F2/F3 + F4-F10)
   - 1795797511000-vm-engineer-postgraphics-wgpu-feasibility-r2.glm-5.3.findings.md (r2 VM — concrete f32-bits seam, W2 budget, F11-F16)
3. `docs/design/datom.world.abi.md`, `docs/design/dao.stream.host-boundary.md` (boundary laws your restored text must respect).

## Required restored sections (follow the structure the surviving text implies)

- **§4 Native crate specification** (`native/jolt-wgpu`): directory/Cargo.toml (wgpu `=29.0.0`
  pin), the **18-symbol ABI table** consistent with §1/§3.1 — the original 14 functions plus,
  per r4: `jolt_wgpu_attach_surface` (surface-epoch semantics), a capability query
  (`query_capabilities` reporting enabled-device features/limits), a headless surface mode
  (`SURF_HEADLESS`), and the feature-gated `test-readback` symbol. Decide and document ONE
  last-error mechanism (r4-era notes favored thread-local; glm r2 argued process-scoped — pick
  whichever §3.1's single-step-owner contract supports best and state the reasoning in one
  sentence; either is acceptable if justified). Error-code table extended for epochs
  (`-2` prior-epoch/destroyed id), malformed stream `-7` with two-phase validation (§1/§3.1
  mention replay.rs 2-phase validator), `-99` caught panic.
- **§5 Binary formats**: little-endian cfg (pipeline config) and cmd (frame command stream)
  layouts, updated for r4 decisions: ordered pass segments, dynamic uniform offsets (per-frame
  uniform arena base + 192-byte strides), `CMD_GEN_MIPMAPS`-equivalent or mip downsample pass
  encoding per the **overlapping-subresource rule** (disjoint mip levels permitted; overlapping
  sampled/writable ranges rejected), `-7` validation-before-submission semantics, scissor clamp
  contract.
- **§6 Reuse of existing contracts & WGSL**: the narrowed round-2 reuse statement (layouts,
  packing algorithms, matrix uniform block, sRGB helpers, vertex-stage core reusable;
  blend state and conforming fragment/sampler code NOT — must be authored in the new
  `dao.postgraphics.wgsl` namespace per §2's diagram), variable-length light layout replacing
  the 8-light truncation, widened 3D lines via projected expansion.
- **§7 Namespaces & jolt.ffi integration**: the six namespaces from §2's diagram, the injected
  `:f32-bits` adapter seam (per glm r2: JVM/JS/jolt/Dart variants, NaN canonical 0x7fc00000),
  `with-native` memory discipline, layout gate, iOS static `Sforeign_symbol` path.
- **§8 Build matrix**: iOS/Android/macOS/Linux (Windows deferred post-W5 per r4 status line),
  blocking-FFI GC progress constraint (`yin.repl-jolt-implementation.md` §935), single-drain/
  step-owner thread contract, toolchain pins in `jolt-toolchain.edn` + `bb.edn` tasks.
- **§9 Slice plan**: P0 (shared prerequisites from §2.1) then W0a/W0b (pre-freeze native
  capability spikes — disjoint-mip same-texture passes, depth sampling, dynamic uniform
  offsets, storage-buffer light lists, non-sRGB UNORM blending, HDR capabilities, headless
  readback ±1/255) then W1-W5, each with falsifiable acceptance gates; the ABI layout version
  stays `= 1` but is FROZEN only after W0a/W0b/W1 prove every ABI-sensitive feature.
- **§10 Open decisions & risks** (updated: font rasterization, Android media, SDL3 vs native
  shells, whatever genuinely remains open).

## Constraints

- Edit ONLY `docs/design/dao.postgraphics.wgpu.md`. Append the restored sections after the
  surviving §3.1 text; complete the truncated sentence so §3.1 reads whole (finish the uniform
  arena bullet naturally), then continue with §4-§10.
- Preserve the surviving §1-§3.1 bytes except: you may complete the truncated final sentence.
- Keep every claim consistent with the governing docs; mark anything you cannot ground as
  explicit `Open:` items in §10 rather than inventing mechanism detail.
- Prose style: match the existing document (tables, code fences, dated status line, authority
  links). Do not add or remove the Status header.
- When done, state a one-line completeness checklist (sections present, line count).

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>

Then report: the diff summary (sections restored, decisions taken where r3 text was unrecoverable),
exact file changed, and any r4-claims you could NOT ground (listed for the reviewers).

## Addendum — dispatch context (fresh session; prior session cec41825-db45-48a6-aca7-2025482838cb was lost before writing)

The instructions above remain fully in force. A prior codex session researched everything and
then ended before writing; its thread is unrecoverable ("no rollout found"). Its useful findings
are carried forward here so you do not need to redo the research:

- The surviving document prefix was already backed up to /tmp/dao.postgraphics.wgpu.r4-prefix
  (18809 bytes) — read it back if you want to double-check you preserve §1-§3.1 exactly.
- Uniform arena detail: each draw's binding is 192 bytes, but arena slots must be padded to the
  device's `minUniformBufferOffsetAlignment` (commonly 256 bytes) — document that explicitly
  in §5/§4 as appropriate.
- Exact production symbol count is 18; the test-readback symbol is additional/feature-gated;
  `SURF_HEADLESS` is a surface-kind/mode value, not an extra symbol.

Work directly and completely in THIS turn: complete the truncated §3.1 sentence, append §4-§10
per the brief above, edit ONLY docs/design/dao.postgraphics.wgpu.md, then verify (line count
well past 123; `grep -c '^## '` shows §1-§10) and emit the completion report starting with the
Completed-GMT header. Do not stop after planning; do not merely produce the text in chat —
write it to the file.
