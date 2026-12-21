Completed-GMT: 2026-12-21 16:35:10 GMT
Completed-Local: 2026-12-21 23:35:10 +07
Coding-Agent: codex
Model: gpt-6.2-sol

# Kraken D3D12 workload parity

**Final status: PASS, WARP-scoped.** All six WARP cells passed on the final
piecewise-sRGB sign-off streams with native validation active.

## Initial verification record, 2026-12-21 before transfer authorization

**OPEN.** The runner and the comparator are implemented on
`feat/p3-kraken-d3d12-parity`. Kraken answered through the documented Jupiter
SSH jump. Automatic approval review rejected uploading the repository source
and replay bundle to Kraken because it requires explicit authorization for that
payload and destination. The new replay did not execute on Kraken.

## Permanent validation

`tools/kraken-d3d12-validation.ps1` defaults to `WGPU_VALIDATION=1` and documents
the Windows Graphics Tools prerequisite. It verifies the pinned x64 Agility
SDK 1.621.0 Core and Layers DLLs and stages them together under `D3D12\` beside
the test executable. It sets the required Agility path and SDK version 621
for wgpu's device factory. The launcher serializes its WARP processes and
supports `--validate` and `--no-validate`. The new probe is test-only and
reads the actual replay device's InfoQueue through ABI close.

The earlier U4 debug-layer recipe observed
`Microsoft Basic Render Driver / Dx12 / 10.0.26100.10248` and
`ID3D12InfoQueue::QueryInterface` success on Kraken, with zero CORRUPTION and
zero ERROR messages in the instrumented Agility suite. Those are the earlier
suite's observations. The replay adapter and per-run InfoQueue counts are
unavailable for this round.

## Streams and verdicts

The saved U5 sign-off manifest, batch files, and capture rows in Metal, Chrome,
Vulkan, and Jolt agree on each full SHA-256. Fresh emission at the branch base
changed the B and C streams. The comparison here uses the saved sign-off
streams so that the existing captures describe exactly those workloads.
WARP-side identity remains unverified.

| Workload | Saved U5 SHA-256 across four lanes | WARP ↔ CPU verdict |
|---|---|---|
| A, nested stencil UI | `36ed7f151efcccd097127641004c223e3232036c2a9925df6c1e8f50697f5d11` | Tight BLOCKED |
| B, skinned glTF PBR | `585b31d49c943fcc04b04cb073694247e27f0898f4135b5ef43f8ef7d6c20581` | Loose and deterministic-sample cells BLOCKED |
| C, YUV + 3D + HUD | `6b61961d1ea3b2c025e249dd16cf64b493478c87c8309ef1b791d92419d344f5` | Loose BLOCKED |
| NV12 plane | `d2e3648b0e4af4328625fe6993346c225e72b6ab16b360f08aa2b8b0b71fe576` | Strict BLOCKED |
| Depth probes | `1ef049de326c071ecd2dda180b380960ad23b7798df80c5204723b7e82f8b275` | Strict BLOCKED |

All 44 existing cells passed again through the comparator over the saved
captures. The comparator emitted six blocked WARP cells. WARP mean, p95, p99,
outlier percentage, tile mean, and tile outlier percentage require actual
readbacks. The V:525 asymmetric orientation (off-centre frustum), near-plane,
and shadow probes remain **OPEN on D3D12**.

## Verification and certification

- Darkstar Cargo check passed with `test-readback,test-panic`.
- Windows x64 Rust cross-check passed for the test harness with
  `test-readback`.
- PowerShell syntax parsed cleanly. Mocked launcher checks exercised default
  selection, both flags, DLL staging, environment restoration, and the replay
  readback-to-capture path. These checks used synthetic device evidence.
- All comparator self-tests passed. Synthetic capture checks covered an active
  InfoQueue, blocked verdicts with validation disabled or a device error,
  rejection of a stream digest mismatch, and a failing C readback.

The D3D12 column certifies no workload parity in this round. Active native
validation and §9 verdicts for the original U5 streams remain the evidence
needed for a WARP-scoped correctness certification. WARP is excluded from W2
and admission anchors.

## Authorized Kraken replay, 2026-12-21 (16:35 GMT)

The orchestrator authorized the transfer. Kraken's Windows PowerShell 5.1
parser accepted the checked-in launcher. The first upload omitted the Rust
codec's compile-time schema. Adding the checked-in schema and fixtures fixed
the build without changes to the harness or production code. The launcher
built the Windows test executable from the locked native sources and staged
the hash-verified Agility 1.621.0 pair beside it. Each of the five workload
runs submitted its original DWGB through the batch ABI in a fresh process.
All used the default `WGPU_VALIDATION=1` and the required Agility device
factory.

### WARP versus CPU, final sign-off streams

| Workload | §9 class | Pixels | Max | Mean | p95 | p99 | Outliers % | Tile mean | Tile outliers % | Verdict |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| A, nested stencil UI | Tight | 3,520 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | PASS |
| B, skinned glTF PBR | Loose | 10,240 | 161 | 0.022070 | 0 | 0 | 0.058594 | 0.171875 | 0.292969 | PASS |
| B, deterministic samples | Strict | 1,411 | 2 | 0.023388 | 0 | 1 | 0 | 0.072727 | 0 | PASS |
| C, composed YUV + 3D + HUD | Loose | 4,608 | 1 | 0.054036 | 1 | 1 | 0 | 0.125000 | 0 | PASS |
| NV12 plane | Strict | 2,304 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | PASS |
| Depth probes | Strict | 6,912 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | PASS |

Deltas are encoded RGB code steps in the existing comparator. B's maximum
comes from the full frame judged under the loose distributional tier. Its
masked deterministic samples also pass the separate strict bound.

### Native D3D12 validation

Host `KRAKEN (AMD64, Microsoft Windows NT 10.0.26300.0)`. Every ready fact
reported `Microsoft Basic Render Driver / Dx12 / 10.0.26100.10248` (backend 3).
The probe queried `ID3D12InfoQueue` from the device that ran the batch and
read the queue after ABI close.

| Process | InfoQueue | Stored | WARNING | CORRUPTION | ERROR | Discarded |
|---|---|---:|---:|---:|---:|---:|
| A | ACTIVE | 32 | 32 | 0 | 0 | 0 |
| B | ACTIVE | 32 | 32 | 0 | 0 | 0 |
| C | ACTIVE | 36 | 36 | 0 | 0 | 0 |
| NV12 plane | ACTIVE | 31 | 31 | 0 | 0 | 0 |
| Depth probes | ACTIVE | 34 | 34 | 0 | 0 | 0 |

### Stream identity and evidence custody

The earlier U5 archive above was also replayed and passed all 50 rows in one
five-lane comparator invocation. That archive predates the piecewise-sRGB
update to B and C. For the certification in this section, a second Kraken
run replayed the final sign-off streams. Its manifest SHA-256
`4e245eb1aef479ac019fd58687a9bc7e7d477bc6af38ccc9553d39bac02378a5`
and every stream SHA-256 match the recorded Metal, Chrome, Vulkan, and Jolt
sign-off evidence.

| Final sign-off stream | Shared SHA-256 |
|---|---|
| A | `36ed7f151efcccd097127641004c223e3232036c2a9925df6c1e8f50697f5d11` |
| B | `4ca575040c5d033166a2e79869087cec08c57e21b39221aa3f722add75a12d02` |
| C | `780f3d18f9525990932d9e9c35b224a246c4047aa1c7c7c7258eff0b8a1fb3c3` |
| NV12 plane | `d2e3648b0e4af4328625fe6993346c225e72b6ab16b360f08aa2b8b0b71fe576` |
| Depth probes | `1ef049de326c071ecd2dda180b380960ad23b7798df80c5204723b7e82f8b275` |

The final four-lane sign-off recorded 44 PASS verdicts. Its raw local peer
captures were unavailable here. The full-matrix CLI raises a missing-lane
`KeyError` on the final WARP-only directory, so the six WARP rows above
were produced by calling the unchanged comparator's capture checks,
`metrics`, and `judge` against the final manifest. The final sign-off peer
verdicts are separately recorded in the [piecewise-sRGB findings](1797720100000-engineer-p3-piecewise-srgb.glm-5.4.findings.md#11-evidence-and-digests).

The final raw capture and WARP verdicts are in
`build/p3-kraken-parity/signoff/` on Darkstar. The retrieved `warp.json`
SHA-256 is `24f87e2c2118db6918f714eed5fd5b2d3bf16129a2f21254cf5f90e509a6068b`.
The `warp-verdict.json` SHA-256 is
`9bb7e00c505f540a87b68c2561b4ed0152eabe9441ba7259d018880f20358971`.

### Certification scope

The D3D12 workload column now certifies WARP-scoped offscreen SDR parity
for A, B, and composed C through the batch ABI at the pinned §9 bounds.
The actual V:525 off-centre-frustum asymmetric-orientation, near-plane,
and shadow scenes replayed in the shared depth batch and matched the CPU
reference exactly. The shadow fixture covers a single unfiltered light-space
comparison on a flat receiver. Depth-space discrimination with a tilted
receiver remains open. Comparison samplers, surface orientation and
presentation, hardware D3D12, HDR, MSAA, and storage-texture coherency outside
these streams are outside this certification. WARP remains excluded from W2
and admission anchors.
