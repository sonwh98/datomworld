Created-GMT: 2026-12-19 22:00:00 GMT
Created-Local: 2026-12-20 05:00:00 +07 (Indochina Time)
Coding-Agent: qwen
Session-ID: pending (glm CLI)

# Task: U4 follow-up — execute the D3D12 debug-layer enablement recipe on kraken (closes the OPEN ledger item)

Role: Windows Graphics Verification Engineer
Implementers:
- Model: GLM-5.4 | Status: active | Rationale: fresh quota; kraken access via ssh PowerShell; mechanical execution of a provided recipe

## Context
U4's native D3D12 debug-layer evidence is OPEN: Graphics Tools FOD NotPresent, Add-WindowsCapability access-denied, and an Agility SDK 1.621.0 attempt returned E_NOINTERFACE (0x80004002) on ID3D12InfoQueue. Web research (collab/dao-postgraphics/1797724100000-gemini-desktop-d3d12-debug-layer.gemini-4-neon.findings.md — READ IT FIRST) diagnosed the likely cause: the first attempt loaded D3D12Core.dll WITHOUT the matching d3d12SDKLayers.dll in a proper subdirectory, and used global debug interface state instead of the ID3D12SDKConfiguration1::CreateDeviceFactory binding. The research provides an exact recipe (its "STEP-BY-STEP ENABLEMENT RECIPE" box) plus an honest fallback ledger statement if the FOD gate is enforced.

## Target
kraken.datom.world — ssh via PowerShell (PowerShell syntax only). Windows 11 26300, cargo/rustc 1.100.1, WARP (Microsoft Basic Render Driver). Prior U4 scratch tree exists (C:\Users\sto\ci\... — locate it; it has the built suite + the extracted NuGet).

## Steps (from the research recipe, PowerShell-adapted)
1. Locate the extracted Microsoft.Direct3D.D3D12 1.621.0 NuGet on kraken (or re-extract via nuget/dotnet from C:\Users\sto\ci). Confirm BOTH build/native/bin/x64/D3D12Core.dll AND build/native/bin/x64/d3d12SDKLayers.dll exist.
2. Stage a .\D3D12\ subdirectory NEXT TO the test executable (NEVER beside the .exe) containing BOTH DLLs from the SAME NuGet folder.
3. Binding test — the empirical question is whether the inbox D3D12.dll loader on 26300 allows app-local d3d12SDKLayers.dll activation without the Graphics Tools FOD:
   a. QUICK TEST FIRST: the existing wgpu probe exe — does exporting D3D12SDKVersion/D3D12SDKPath work? Rust exports: #[no_mangle] pub static D3D12SDKVersion: u32 = 621; is NOT a valid data export form for the loader (it needs an exported symbol — use a tiny .def file or #[no_mangle] pub extern "system" fn returning nothing won't work for data). If data exports are awkward in Rust, prefer (b).
   b. PREFERRED: write a MINIMAL standalone Rust probe (cargo new, no dependencies beyond windows crate if needed — or pure raw COM via windows-sys) that: exports D3D12SDKVersion=621 + D3D12SDKPath=".\D3D12\" (via a .def linker file for the data exports), calls D3D12GetInterface(CLSID_D3D12SDKConfiguration, IID_ID3D12SDKConfiguration1) → CreateDeviceFactory(621, ".\\D3D12\\") → GetConfigurationInterface(CLSID_D3D12Debug) → EnableDebugLayer() (log every HRESULT) → CreateDevice on the WARP adapter (EnumWarpAdapter) → QueryInterface IID_ID3D12InfoQueue (log exact HRESULT) → if present: GetMessageCountLimit/GetNumStoredMessages and one ClearState + push a deliberate API misuse to prove a message fires.
4. Decision gate (from the research): if GetConfigurationInterface(CLSID_D3D12Debug) or EnableDebugLayer() returns DXGI_ERROR_SDK_COMPONENT_MISSING despite .\D3D12\d3d12SDKLayers.dll present, the FOD gate is enforced — STOP retrying in-VM; record the fallback ledger statement.
5. If InfoQueue ACTIVATES: re-run the existing U4 wgpu suite (cargo test --features test-readback,test-panic) with WGPU_VALIDATION=1 and the debug layer active; capture any native validation messages.

## Verify
- Every HRESULT logged with its exact value; the InfoQueue activation state is the headline result.
- Do NOT touch master or push anything (kraken-only scratch work + a findings file).

## Deliver
Findings file: collab/dao-postgraphics/1797725500000-engineer-d3d12-debuglayer-recipe.glm-5.4.findings.md
(header Completed-GMT / Completed-Local / Coding-Agent: glm / Model: GLM-5.4)
— include: the exact HRESULTs from step 3b, whether InfoQueue activated, any validation messages captured on the deliberate misuse, the suite result if step 5 ran, and either "OPEN ITEM CLOSED (native debug-layer evidence obtained)" or the fallback ledger statement verbatim from the research. Stage the findings in the worktree root if collab/ is outside your working directories and say so.
NO master ops. Nothing gets committed — this is evidence-gathering on the scratch tree.
