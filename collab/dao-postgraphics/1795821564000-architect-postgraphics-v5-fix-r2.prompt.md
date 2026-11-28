Created-GMT: 2026-11-27 23:19:24 GMT
Created-Local: 2026-11-28 06:19:24 +07
Coding-Agent: codex
Session-ID: 01a21f3d-1236-7c43-8eac-e67634fdb2b5 (resume of your v5 authoring thread)
# Task: apply the argon reviewer's corrections to docs/design/dao.postgraphics.v5.md

Your v5 design was adversarially reviewed (gemini-4-argon-high, fresh conversation). Verdict:
feasible with corrections — 6 High (F1-F6), 5 Medium (F7-F11), 1 Low (F12), plus one
re-characterization requirement. Read the full review at
collab/dao-postgraphics/1795821031000-reviewer-postgraphics-v5-review.gemini-4-argon-high.findings.md,
then apply ALL corrections to docs/design/dao.postgraphics.v5.md. You own only that file.

Apply exactly (details/evidence in the review):
- **F1**: BIND_GROUP_DATA — offset AND dynamic_offset individually aligned to the kind's
  alignment limit; dynamic_offset must be 0 when cfg flags bit 0 unset; min_size <= size <=
  max binding size; offset + dynamic_offset + size <= buffer.size (Phase 2, -7).
- **F2**: whole-buffer RW storage exclusivity is MANDATORY in Phase 2 (wgpu tracks STORAGE_READ_WRITE
  per whole buffer per compute pass, not per byte range): a buffer bound kind=2 may appear in no
  other binding entry in that segment; compute RW outputs never share a wgpu::Buffer arena with
  compute inputs; at most one producing compute segment and no write-after-read per :storage
  resource per frame.
- **F3**: partition validation — Jolt validate-frame! owns vertex/index values, joint indices vs
  palette count, CPU instance :palette/base bounds, :storage/init :zero upload emission; replay.rs
  Phase 2 owns only what is encoded: byte ranges, buffer bounds via stride arithmetic, alignment,
  usage bits, bind-group completeness vs cfg, workgroup limits.
- **F4**: add an sRGB-linear downsample pipeline kind for 8-bit color maps (textureLoad 4 taps,
  srgbToLinear per texel, average in linear, linearToSrgb on write) — hardware bilinear on
  RGBA8_UNORM averages in stored sRGB space and cannot satisfy your §5.2 linear-average rule.
- **F5**: allow :draw3d/mesh-v5 on :rgba16f/:rgba32f/:depth targets (reject :rgba8/swapchain);
  specify DEFORM_DEPTH :alpha/mode :mask (base-color factor/map + UV0 bind, discard < cutoff) and
  :blend behavior in depth targets (skip depth write or reject — pick one).
- **F6**: re-sequence freezes — v5-1 freezes ONLY the layout=2 container grammar, two-phase
  decoder validation, strict CPU derivation, and a minimal probe shader corpus; each domain
  kernel's -r1 WGSL + cfg_bytes goldens freeze in its owning slice (v5-2/v5-3/v5-4/v5-6).
- **F7**: :numeric/strict-r1 pins math.cljc's exact cofactor mat4-invert/mat4-mul parenthesization
  with |det| < 1.0e-6; explicit rigidity predicate + tolerance for :skin-palette;
  :animation/fixed-r1 switched to pinned binary64 non-FMA operation order (drop Q16.16), or Q32.32
  if quantization is retained — pick one and state it.
- **F8**: add a pre-admitted mesh asset-reference form on :resource/define (:mesh/asset
  content-hash key + counts + attribute mask, O(1) cache resolution) alongside inline vectors;
  static-mesh caching and the 2 ms budget apply to the asset form.
- **F9**: drop the per-frame CPU zero-upload for :storage/init :zero — require
  :particles-analytic-r1 to write neutral records for padded invocations i >= count (and draws
  bind instance_count <= count), OR add a CLEAR_BUFFER cmd v2 opcode — pick one.
- **F10**: cfg v2 offset 11 must be 0 for kind 7..10; reject (-7) legacy opcodes 0x0008..0x000A
  inside compute segments or under kind 7..10 pipelines; BIND_PIPELINE before BIND_GROUP_DATA;
  exceeding enabled-device limits returns -8 (:wgpu/unsupported), structural violations -7.
- **F11**: add uncompressed resident-texture + CPU recovery-byte ceilings to §9's desktop/mobile
  baseline profiles (exceeding = trigger for D23 compression); note normal-variance roughness
  clamping for single-sample PBR + bloom in v5-2.
- **F12**: clarify :target/id uniqueness per push (pool reuse after last consuming segment, or
  nested resumption) vs lowering.cljc:393's same-id rejection; only open/close a render segment
  around :compute/dispatch when prior draws/clears exist in the segment (preserve pending initial
  CLEAR); pin a fixed slice-layout formula for :latlong-roughness-atlas-r1 or add explicit slice
  fields to :environment.
- **Re-characterization**: reclassify S11 (sorting) and S12 (LOD selection) as producer utilities,
  not terminal capability families, and restate the headline as the reviewer's wording: "a
  complete glTF-class forward PBR, skeletal/morph animation, post-processing, and bounded-compute
  game baseline (~50% of a classic forward-renderer checklist; ~15-20% of a modern AAA rendering
  engine)".

Keep §1-§3.1-style stability: do not rewrite sections that are not touched by a correction; keep
numbering, cross-references, and byte-size arithmetic consistent (re-verify all record sizes after
edits). When done, verify headings and emit a completion report listing each correction with its
new line number.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
