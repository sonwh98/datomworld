Completed-GMT: 2026-12-21 16:25:00 GMT
Completed-Local: 2026-12-21 23:25:00 +07
Coding-Agent: codex
Model: gpt-6.2-sol

# Kraken D3D12 workload parity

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
