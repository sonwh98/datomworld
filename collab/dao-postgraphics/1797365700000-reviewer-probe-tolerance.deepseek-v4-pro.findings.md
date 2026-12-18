Completed-GMT: 2026-12-16 02:38:37 GMT
Completed-Local: 2026-12-16 09:38:37 +07 (Indochina Time)
Coding-Agent: deepseek (deepseek-v4-pro)
Session-ID: 1797365700000-reviewer-probe-tolerance

# Task: Review probe-tolerance fix (one-block test change)

Role: Adversarial Code Reviewer and Security Auditor
Diff: `fix/jolt-headless-probe-tolerance` @ `90caa3b1` (base `81c9a588`)
File: `native/jolt-wgpu/probes/headless_readback.rs` (+6 / -1)

## Verdict: READY

The change correctly widens a host-fragile half-integer UNORM assertion to the
file's established, documented ±1/255 tolerance. The tolerance is not vacuous,
is consistent with the file idiom and the design error budget, and no other
exact-color assert in the file shares the failure mode. Two P3s (documentation
mislabel + a coverage note) are non-blocking.

## Evidence trail (shiva, read-only)

- `~/ci/logs/p1-master-cargo.log`: `panicked at probes/headless_readback.rs:684:5`
  `left: [0, 127, 255, 255]` vs `right: [0, 128, 255, 255]`; adapter
  `NVIDIA GeForce RTX 4070 SUPER (Vulkan)`; `MASTER-CARGO-RC=101`. Confirms the
  failure is pre-existing on origin/master and host-dependent (Metal yields 128,
  Vulkan/NVIDIA yields 127).
- `~/ci/logs/p1-gates/cargo.log`: identical panic at `:684` with `[0,127,255,255]`
  vs `[0,128,255,255]`. P1 branch does not touch this probe, so P1 gates are red
  on shiva for the same pre-existing reason.
- Both logs show `W0A_CHECK {"check":"view_ranges_and_depth_poisoning","status":"pass","cases":7}`
  immediately before the panic — the real depth-poisoning block passes; the
  failing assert is in a different (resolve+copy) block.

## Mandate verification

1. **Semantics preserved, not vacuous.** The block (base :660-:690) renders clear
   color `[0.0, 0.5, 1.0, 1.0]` into view 72 (texture 70, Rgba8Unorm, samples 1),
   discards the transient MSAA attachment (`resolve[31] = 1`), resolves into the
   persistent target (`0x16`+72, `0x17` rev 0→1), then `0x15`-copies texture 70 →
   texture 71 and reads back `pixel(71, 8, 8)`. Green 0.5 is the only component at
   the 127.5 unorm rounding boundary, hence the vendor split 127/128. The new
   per-channel bound (`abs_diff <= 1`) still pins R∈{0,1}, G∈{127,128,129},
   B∈{254,255}, A∈{254,255}: it still proves the half-green/full-blue clear color
   survives resolve+copy, and rejects any genuine corruption (e.g. a dropped or
   swapped channel). Not a P1 vacuous widening.

2. **Idiom + budget consistent.** Matches the file's own ±1 loop idiom at base
   :950 (now :953, `shader kind`) and :1049 (now :1053, temporal `[153,76,38,255]`
   — itself guarding the 0.3→76.5 boundary). Matches `native/jolt-wgpu/README.md:158`
   ("Non-sRGB UNORM half-white blending: 0.5 ±1/255") and
   `docs/design/dao.postgraphics.wgpu.md:293` (W0a ±1/255 comparisons). Within the
   documented SDR budget `docs/design/dao.nao.wgpu.md:474` (absolute error
   ≤2/255 per channel). Note: the prompt's `:952/:1049/:1775` anchors are ~2 lines
   off the actual base-file anchors (`:950/:1049/:1780`) — substance matches, no
   repository defect.

3. **No other host-fragile exact asserts silently skipped.** Full `assert_eq!(pixel`
   inventory: base :656/:657, :684 (fixed), :720/:721, :811/:812/:814/:815, :973/:974,
   :1083, :1127, :1133, :1157, :1169, :1438/:1439, :1471/:1472, :1549, :1741/:1743/:1745,
   :1769, plus the `compare` sites (already ±2). All remaining exact sites use pure
   colors (0/255) or exact multiples `[204,102,51,255]` (0.8/0.4/0.2 → 204/102/51, no
   .5 boundary); the only other half-integer boundaries (0.3 at :1053, 0.5 red at
   :1548/:1551) are already `abs_diff <= 1`-guarded. None share this failure mode.

4. **Metal unaffected.** The tolerance only widens; the Metal-proven value 128
   satisfies `abs_diff(128) <= 1`, and R/B/A are exact 0/255/255. No behavior claim
   weakened beyond ±1. No build needed (per brief).

## Findings

- P3 | native/jolt-wgpu/probes/headless_readback.rs:683-685 (and commit subject) |
  The added comment and commit message label this the "depth-poisoning" probe, but
  the assert guards the resolve-into-persistent-target (discarded MSAA) + `0x15`
  copy path — no depth attachment (pass depth view = `-1`) and no failed-upload
  poisoning semantics. The actual depth-poisoning check is
  `view_ranges_and_depth_poisoning` at :348, which passes on shiva. |
  Fix: reword the comment to "resolve+copy half-green unorm rounding" and correct
  the commit subject's first line; no code change required.

- P3 (coverage note, not a blocker) | native/jolt-wgpu/probes/headless_readback.rs:690+ |
  The shiva panic at :684 aborts `layout_two_readback` before its later exact-color
  asserts (:720/:721, :811/:812/:814/:815, :973/:974, :1083, :1127, :1133, :1157,
  :1169, and the phase3/4/5 asserts) ever run on NVIDIA/Vulkan. Audited by
  inspection: none use a half-integer boundary, so none share this failure mode. |
  Fix: after this lands, a single shiva run of the headless probe would extend
  cross-host coverage to those sites; no code change required for this diff.
