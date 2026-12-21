Created-GMT: 2026-12-22 10:05:00 GMT
Coding-Agent: codex
Session-ID: pending (fresh codex round — quota burn continues)

# Task: Windows earth-moon demo — the portable program running on kraken (D3D12/WARP), with visual evidence

Role: Graphics Systems Engineer (you hold the kraken context from the U4/parity rounds).

## Owner directive
The earth-moon demo should run on FIVE platforms: android, ios, mac, linux, windows. The first three have launcher apps/runbooks. YOUR job: windows. DEMO RUN round — no new architecture, no shared-core changes.

## Ground truth
- demo/earth_moon_mac.jolt is the "SDL/Metal/Win32" interpreter driver — the Win32 path is claimed; UNPROVEN on kraken.
- kraken: Windows 11, no GPU passthrough (Microsoft Basic Render Driver = WARP, software). The wgpu D3D12 stack RUNS on WARP (U4 evidence: 142/0 x3 configs; the parity replay: 6/6 cells on WARP with the debug layer active). The plane-media probe REFUSES software adapters (chain13 attempt 5/6 evidence) — so do NOT include that probe; the DEMO itself may render fine on WARP.
- Kraken recipe that works (chain13 attempt 5): ssh -4 kraken.datom.world; repo C:\Users\sto\ci\datomworld-d13 (tip-verified); mise trust first; PATH = mise shims + cargo + mingit + scoop shims + java 21 bin + JAVA_HOME; exporter via clojure shim works ("Exported 13 SDR frames"); PowerShell 5.1 (no Get-Date -AsUTC, ASCII-only scripts); wrappers deployed via scp + powershell -ExecutionPolicy Bypass -File.

## Work
1. Survey: does the Win32/SDL path of the demo driver actually compile/run on kraken (MSVC + Visual Studio Build Tools 2022 present)? Is SDL3 buildable there, or does the jolt Windows demo use a different window shell? Check what demo/earth_moon_mac.jolt's windows branch requires.
2. IF windowed is impractical on a remote headless-ish server: the offscreen/readback path (Android pattern) with a D3D12/WARP surface: encode → attach offscreen → submit → readback → PNG + pixel oracle. Name it tools/earth-moon-windows/run.sh (bash via git-bash) or a .ps1 — your call, state it.
3. Run it on kraken: EARTH_MOON evidence — readback tick values, PASS lines, PNG captures, sha256s. Backing capture via PowerShell screen capture only if a real window runs; otherwise the readback PNGs are the visual evidence (state which honestly).
4. Optional (only if trivial): orbit exercise via injected pointer facts.
5. Verify: tools/-only changes; nothing in src/.

## Deliver
Worktree /Users/sto/workspace/datomworld-windows-demo (create, branch feat/windows-earth-moon-demo off origin/master). Scripts + findings -> collab/dao-postgraphics/1797738100000-engineer-windows-earth-moon-demo.gpt-6.2-sol.findings.md (evidence paths, sha256s, WARP-scoped honest statement, windowed-vs-offscreen choice). Commit + push the branch. NO master ops.
