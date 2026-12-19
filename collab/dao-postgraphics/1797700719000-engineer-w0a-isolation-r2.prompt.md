Created-GMT: $(date -u '+%F %T') GMT
Created-Local: $(date '+%F %T %z')
Coding-Agent: qwen
Session-ID: pending (Start Plan glm-5.4 ZCode subagent)
# Task: w0a capability-matrix probe isolation fix (shiva RTX 4070 evidence)
Role: QA & Verification Engineer
Implementers:
- Model: account:zai-start-plan/GLM-5.4 (Start Plan) | Assigned: $(date '+%F %T +07') | Status: active | Rationale: owner routing directive 23:35 (GLM work via Start Plan subagent lane)
## Defect (evidence first — read these)
Ledger row (known-gaps.md, commit ceb3687e8): `w0a_hdr_format_matrix` in native/jolt-wgpu probes/w0a_capability_matrix.rs FAILS in the full cargo test run on shiva (RTX 4070 SUPER, driver 580.196.07) with "create_context failed (-5): Parent device is lost"; PASSES isolated. Evidence: shiva ~/ci/logs/gpu-recheck/run.log + isolated.log (read both via ssh shiva.stigmergy.systems). Root cause is cross-test contamination (shared instance/device or thread interleaving).
## Fix scope (HARD limits)
ONLY files under native/jolt-wgpu (test/probe files; probe binary only — NO lib/src API changes, no other crates). Choose per evidence: give each test its own wgpu Instance/device, OR explicit device-lost recovery + serialization (--test-threads=1 discipline in the test harness or per-test guards). Prefer the isolation fix; keep runtime sane.
## Verify (both hosts, exact commands)
1. SHIVA (GPU): full `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic` TWICE, both fully green (record test counts + driver via nvidia-smi). Use the login shell so cargo resolves (~/.cargo/env).
2. JUPITER (no GPU): same command once — confirm the existing 21/0 software path still green (no regression).
## Deliver
Commit fix(native): w0a capability-matrix probe isolation ... on branch fix/w0a-probe-isolation (worktree /Users/sto/workspace/datomworld-w0a-fix), push origin, NO master ops. Findings -> /Users/sto/workspace/datomworld/collab/dao-postgraphics/${N}-engineer-w0a-isolation.glm-5.4-standsub.findings.md : standard Completed header (Coding-Agent: glm-5.4-startplan-subagent, Session-ID of your run), chosen approach + why, diff stat, both-host run logs quoted with counts. If a verification run fails twice, revert to draft state, document honestly, no push.

## R2 ADDENDUM — upstream evidence (incorporate; supersedes free choice of fix shape)
Web-grounded research (collab/dao-postgraphics/1797700294000-gemini-nvidia-deviceloss.gemini-4-neon.findings.md) identifies the CURRENT per-test-Instance pattern as the known worst case on NVIDIA 580.196.07 (driver-side vkCreateDevice hang / VK_ERROR_DEVICE_LOST + Xid 32; gfx-rs#6177 EGL leak; #8365 exit-time SIGSEGV). Mandated fix shape: single shared wgpu::Instance+Device+Queue (OnceLock/Mutex) across the w0a probe binary, tests serialized (--test-threads=1 or harness-forced), each test ends with device.poll(PollType::WaitInDefinitely) + resource cleanup; join all device-holding threads before returning. FIRST: capture `dmesg -T | grep -iE "nvrm|xid"` on shiva — if Xid 32 present pre-fix, quote it in findings and attribute the defect partly to the driver (tests must tolerate it). Acceptance unchanged: full cargo suite twice green on shiva + once green on jupiter; commit+push; findings with Completed header.
