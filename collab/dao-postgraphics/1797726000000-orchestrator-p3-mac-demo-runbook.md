Completed-Local: 2026-12-20 20:05:00 +07
Coding-Agent: qwen
Session-ID: not-applicable (interactive seat)

# P3 SIGN-OFF MAC DEMO — RUNBOOK (darkstar / M1 Pro)

What the demo shows: the SAME serialized command stream (three §9 workloads + probes) rendered through the NATIVE batch-ABI handler (Metal ctypes) AND Chrome's WebGPU handler, judged by the tiered §9 comparator — plus the live Metal window path. This is the P3 analog of the P2 exit demo you ran and approved.

## Act 1 — the four-lane parity replay (the §9.5 gate, live on your Mac)
```sh
bb demo:p3-replay build/p3-replay          # emit batches + CPU references
bb demo:p3-replay build/p3-replay metal    # native batch-ABI lane (Metal)
bb demo:p3-replay build/p3-replay chrome   # web handler lane (headless Chrome)
bb demo:p3-replay build/p3-replay jolt     # Jolt host seam lane
bb demo:p3-replay build/p3-replay compare  # tiered judge → verdict
```
Expected (from the merged U5-R2 evidence, same artifacts): `verdict.json` reports
**gate: CLOSES, 44 rows, 44 PASS, 0 FAIL** — workloads A/B/C plus nv12-plane and
depth-probes; stream SHA-256 identical across lanes. B and C are exact 0-delta.

## Act 2 — the live Metal window (native presentation path)
```sh
bb demo:p1-shaders-mac --frames 6         # SDL3/Metal window, 6 depth/output pairs
bb demo:p2-chrome --headless              # P2 browser terminal spot-check (re-closed on the conforming piecewise program)
```
Expected: live Metal window presents; headless Chrome exits 0 with the same probe deltas P2 closed with (0,0,0,1,2,1).

## Pass criteria (what "approve" means)
- Act 1 compare exits 0 with 44 PASS and `gate: CLOSES` in the verdict
- Act 2 window presents and headless exits 0
- Any FAIL cell or non-zero exit = the demo fails and the pipeline stops for triage

## Notes
- The batches are the CONFORMING piecewise program bytes (post-rebuild linchpin) — what the gates verified is what the demo renders.
- Chrome version: CfT-pinned discipline applies (159.0.8154.112/.113 at U5 evidence time); if your Desktop Chrome auto-updated past it, expect the LOW-risk drift the evolution scan documented.
- Runtime ~10-15 minutes total including Chrome headless.
