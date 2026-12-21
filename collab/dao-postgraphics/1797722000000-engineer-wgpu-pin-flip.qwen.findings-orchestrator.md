Completed-GMT: 2026-12-20 04:15:00 GMT
Completed-Local: 2026-12-20 11:15:00 +0700
Coding-Agent: qwen
Model: qwen4-max (dispatch) + orchestrator verification

# WGPU facade pin flip 29.0.0 → 29.0.4

Flip executed per the web-verified research (1797721400000): Cargo.toml `wgpu = "=29.0.4"`,
lock updated. The qwen session correctly WITHHELD its commit: its auto-edit sandbox (Seatbelt)
denies GPU/IOKit, Metal enumeration returned empty, and the mandated 137/0 Metal gate could not
run green inside the sandbox — 57/57 failures were the identical environmental "no adapters"
error with the exact baseline per-target shape, zero other-cause failures, all 20 pure-logic
tests passing.

Orchestrator verification (outside sandbox, real Metal on darkstar M1 Pro):
rc=0; per-target: 22/0, 0/0, 0/0, 22/0, 40/0, 23/0, 1/0, 1/0, 28/0 = 137 passed / 0 failed —
the exact U2/chain11 baseline shape, now on the flipped facade. Fixture exporter rc=0 (13 SDR
frames). No other-cause failures.

Routing lesson recorded: GPU-requiring verification legs cannot run inside qwen's auto-edit
sandbox; the orchestrator (or a lane without Seatbelt GPU denial) runs them.
