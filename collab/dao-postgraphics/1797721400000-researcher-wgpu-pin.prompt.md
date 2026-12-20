Created-GMT: 2026-12-19 21:15:00 GMT
Created-Local: 2026-12-20 04:15:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (agy conversation)

# Task: Web research — verify the wgpu facade 29.0.0 → 29.0.4 changelog delta (unblocks the native-seam pin flip)

Role: Web Researcher
Implementers:
- Model: gemini-4-neon-medium (agy CLI, darkstar) | Status: active | Rationale: web-grounded changelog verification; timed to overlap the quota-window reset per owner instruction

## Why this matters (the decision it feeds)
The P3 native seam pins `wgpu = "=29.0.0"` (native/jolt-wgpu/Cargo.toml). Two prior rounds (U0, U2) recommended flipping the facade to `"=29.0.4"` but could not verify the delta on crates.io (HTTP 403 both times). The Architect conditioned the pin flip on this verification. Cargo.lock already resolves wgpu-core/hal/types/naga to 29.0.4; only the facade crate sits at 29.0.0.

## Questions — answer each with citations (crates.io, GitHub gfx-rs/wgpu CHANGELOG.md, release tags, issues)
Q1. What changed in the `wgpu` FACADE crate (not wgpu-core/hal) between 29.0.0 and 29.0.4? Enumerate 29.0.1, 29.0.2, 29.0.3, 29.0.4 facade-level changes. Prior unverified claims to confirm or refute: 29.0.2 = Metal fence crash fix (#9415) + late-bindings fix (#9341); 29.0.3 = release-build compile fix; 29.0.4 = vulkanMemoryModelDeviceScope (#9741); facade delta 29.0.0→29.0.4 = restored Metal `Queue::as_raw` (#9560) + a GLES XCB item.
Q2. Was any wgpu 29.0.x version YANKED from crates.io, and which crate exactly (the U0 round reported "29.0.2 yanked" for wgpu-core only — confirm)?
Q3. Is `Queue::as_raw` present in the 29.0.4 facade's public API (the hook an IOSurface import on Metal would need)?
Q4. VERDICT: is flipping `wgpu = "=29.0.0"` → `"=29.0.4"` SAFE for a production rendering seam on Metal + Vulkan + D3D12, given core/hal/types/naga already resolve to 29.0.4 in Cargo.lock? Any known regression in 29.0.1–29.0.4 that touches: Metal fences, surface presentation, readback, or command encoding?

## Method
- Use web search/fetch if the CLI provides it; cite every URL.
- If web access is unavailable in this CLI, SAY SO EXPLICITLY at the top of the findings, then answer from model knowledge and label every claim confidence: high/medium/low + whether it is verifiable-at-a-URL. An honest knowledge-labeled answer is more useful than an unverified assertion of web verification.
- Check: https://crates.io/crates/wgpu/versions · https://github.com/gfx-rs/wgpu/blob/master/CHANGELOG.md · https://github.com/gfx-rs/wgpu/releases · the individual issue URLs above.

## Output
Findings file: collab/dao-postgraphics/1797721400000-researcher-wgpu-pin.gemini-4-neon-medium.findings.md
Header: Completed-GMT / Completed-Local / Coding-Agent: agy / Model: gemini-4-neon-medium.
Structure: Q1-Q4 each with citations; end with a 3-line verdict for the pin flip. If you cannot write outside your sandbox, state the path you staged the file at and its name.
