# Gemini Desktop Findings — Enabling D3D12 Debug-Layer Validation on a Locked-Down Windows VM

Date: 2026-12-20
Prompt: `collab/dao-postgraphics/1797724100000-gemini-desktop-d3d12-debug-layer.prompt.md`

---

## Q1. Does the D3D12 debug layer work on WARP, or is `ID3D12InfoQueue` hardware-driver-only?

**Yes — the D3D12 debug layer and `ID3D12InfoQueue` work on WARP, including on Windows 11 build 26300.** They are **not** hardware-driver-only:
- `D3D12Core.dll` implements the core D3D12 runtime above both hardware adapters and the WARP software adapter (`EnumWarpAdapter` / `d3d10warp.dll`).
- `d3d12SDKLayers.dll` implements `ID3D12Debug`, `ID3D12InfoQueue` ([Microsoft Learn — `ID3D12InfoQueue`](https://learn.microsoft.com/en-us/windows/win32/api/d3d12sdklayers/nn-d3d12sdklayers-id3d12infoqueue)), and `ID3D12InfoQueue1` ([DirectX-Specs — MessageCallback](https://microsoft.github.io/DirectX-Specs/d3d/MessageCallback.html)) at the runtime/layer boundary, independent of whether the underlying adapter is hardware or WARP.
- **Direct empirical proof on Windows 11 Pro 10.0.26300 + WARP:** In [gfx-rs/wgpu#11159](https://github.com/gfx-rs/wgpu/issues/11159) (2026-11-28), both `wgpu` (`InstanceFlags::VALIDATION`) and a standalone raw D3D12 repro ran on `EnumWarpAdapter` (`d3d10warp.dll` / `D3D12Core.dll` `10.0.26100.9818`) on **Windows 11 Pro 10.0.26300** with *"D3D12 debug layer on, with break-on-severity ERROR and CORRUPTION: 0/6, and no messages."*
- **Scope caveat on WARP:** Even when active on WARP, the CPU-side debug layer checks API-usage validity rather than every GPU synchronization hazard. For example, [gfx-rs/wgpu#10632](https://github.com/gfx-rs/wgpu/issues/10632) (2026-10-15) documented a missing UAV barrier between two compute dispatches writing a `STORAGE_WRITE_ONLY` texture that produced wrong output on WARP while `WGPU_VALIDATION=1` reported no error.

---

## Q2. Documented paths to D3D12 debug validation without admin rights / blocked `Add-WindowsCapability`

| Path | Ships / Requires `d3d12SDKLayers.dll`? | Requires OS `Tools.Graphics.DirectX` FOD (`NotPresent`)? | Works on WARP? | Works without Admin / Policy Block? | Primary Sources |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **(a) Windows Graphics Tools FOD** (`Tools.Graphics.DirectX~~~~0.0.1.0`) | Installs inbox `d3d12SDKLayers.dll` | Yes (this *is* the FOD) | Yes | **No** — requires elevated PowerShell (`Add-WindowsCapability -Online -Name "Tools.Graphics.DirectX~~~~0.0.1.0"`) or Settings → Optional Features | [Microsoft Learn — DirectML debug layer](https://learn.microsoft.com/en-us/windows/ai/directml/dml-debug-layer) |
| **(b) Agility SDK app-local** (`Microsoft.Direct3D.D3D12` `1.621.0` NuGet) | **Yes** — NuGet `build/native/bin/x64/` ships **both** `D3D12Core.dll` and `d3d12SDKLayers.dll` | **Spec says YES:** *"To avoid developer confusion, we will require that the application developer always install the OS feature on Demand for the Debug layer (Graphics Tools) as well as the redist version before Debug Layers will work."* | Yes | NuGet extraction needs no admin, and `ID3D12SDKConfiguration1::CreateDeviceFactory` does **not** require Developer Mode ([IndependentDevices](https://microsoft.github.io/DirectX-Specs/d3d/IndependentDevices.html)), **but** if the inbox `D3D12.dll` loader enforces the FOD check, app-local `d3d12SDKLayers.dll` alone still fails to activate without FOD | [NuGet `Microsoft.Direct3D.D3D12` 1.621.0](https://www.nuget.org/packages/Microsoft.Direct3D.D3D12/1.621.0); [DirectX-Specs `D3D12Redistributable.md`](https://github.com/microsoft/DirectX-Specs/blob/master/d3d/D3D12Redistributable.md); [Getting Started with the Agility SDK](https://devblogs.microsoft.com/directx/gettingstarted-dx12agility/); [llvm/offload-test-suite `Direct3D.md`](https://github.com/llvm/offload-test-suite/blob/main/docs/Direct3D.md) |
| **(c) PIX on Windows** (`WinPixEventRuntime`, `WinPixGpuCapturer.dll`, `pixtool.exe`, GPU captures, DRED) | Relies on `d3d12SDKLayers.dll` for debug-layer validation; GPU capture, timing, and shader debugging run via `WinPixGpuCapturer.dll` | Yes for debug-layer validation messages; **No** for basic GPU captures, shader debugging, and DRED | **Yes** — PIX supports WARP shader debugging, timing data, and work-graph debugging | Portable/user-local launch may work depending on VM policy; `WinPixGpuCapturer.dll` must be loaded before device creation | [PIX 2408.05](https://devblogs.microsoft.com/pix/pix-2408-05/); [PIX 2507.11](https://devblogs.microsoft.com/pix/pix-2507-11/); [PIX 2610.28](https://devblogs.microsoft.com/pix/pix-2610-28/); [PIX 2210.10-preview](https://devblogs.microsoft.com/pix/pix-2210-10-preview/) |
| **(d) RenderDoc** | **Does not implement a standalone D3D12 validator** — relies on D3D12's own debug layer when "Enable API validation" is checked | Yes for formal D3D12 API validation | **Unverified** on WARP / build 26300 | Portable zip works without admin for frame inspection, but cannot replace missing `d3d12SDKLayers.dll` | [baldurk/renderdoc#1085](https://github.com/baldurk/renderdoc/issues/1085); [baldurk/renderdoc#1984](https://github.com/baldurk/renderdoc/issues/1984); [baldurk/renderdoc#3042](https://github.com/baldurk/renderdoc/issues/3042) |

### Exact Agility SDK app-local loading requirements
1. **Subdirectory isolation (mandatory):** Both `D3D12Core.dll` and `d3d12SDKLayers.dll` from the **exact same** `Microsoft.Direct3D.D3D12` `1.621.0` NuGet folder (`build/native/bin/x64/`) must be placed in a subdirectory (e.g. `.\D3D12\`), **never** directly alongside the `.exe`. Placing `d3d12SDKLayers.dll` next to the `.exe` risks mismatched pairing against System32 `D3D12Core.dll`, which returns `D3D12_ERROR_INVALID_REDIST (0x887e0003)` ([Getting Started with the Agility SDK](https://devblogs.microsoft.com/directx/gettingstarted-dx12agility/)).
2. **Two binding mechanisms:**
   - **Process-global exports:** The main `.exe` exports `D3D12SDKVersion` (`UINT`, `621` for `1.621.0`) and `D3D12SDKPath` (`".\\D3D12\\"`).
   - **Dynamic device factory (no Developer Mode required):** `D3D12GetInterface(CLSID_D3D12SDKConfiguration, IID_ID3D12SDKConfiguration1, ...)` → `CreateDeviceFactory(621, ".\\D3D12\\", IID_ID3D12DeviceFactory, ...)` → `factory->GetConfigurationInterface(CLSID_D3D12Debug, IID_ID3D12Debug, ...)` → `EnableDebugLayer()` → `factory->CreateDevice(...)` ([DirectX-Specs — IndependentDevices](https://microsoft.github.io/DirectX-Specs/d3d/IndependentDevices.html)).
3. **Note on `Direct3D-DirectXGuidance-E.xml`:** Unverified — zero matches across Microsoft Learn, DirectX-Specs, and GitHub searches. It is not the D3D12 debug layer binary (`d3d12SDKLayers.dll`) and cannot provide `ID3D12InfoQueue`.

---

## Q3. Known causes of `E_NOINTERFACE (0x80004002)` on `ID3D12InfoQueue` / `ID3D12InfoQueue1`

1. **Debug layer was not enabled before `CreateDevice`:** `ID3D12InfoQueue` is only attached to the `ID3D12Device` COM object by `d3d12SDKLayers.dll` when `EnableDebugLayer()` succeeded **prior** to device creation. If `EnableDebugLayer()` failed (e.g. `DXGI_ERROR_SDK_COMPONENT_MISSING`) or was skipped, `D3D12CreateDevice` still succeeds without the debug layer, and `QueryInterface(IID_ID3D12InfoQueue)` returns `E_NOINTERFACE (0x80004002)`.
2. **Missing `d3d12SDKLayers.dll` in `D3D12SDKPath`:** Loading only `D3D12Core.dll` (plus an XML file) without the matching `1.621.0` `d3d12SDKLayers.dll` in the same `.\D3D12\` directory leaves no debug-layer binary to supply `ID3D12InfoQueue`.
3. **Global vs. Device-Factory state split:** When loading Agility SDK via `ID3D12SDKConfiguration1::CreateDeviceFactory`, calling global `D3D12GetDebugInterface()` configures global state rather than that factory unless `InitializeFromGlobalState()` / `ApplyToGlobalState()` is used. The debug interface must be obtained from `factory->GetConfigurationInterface(CLSID_D3D12Debug, ...)` before `factory->CreateDevice(...)` ([IndependentDevices](https://microsoft.github.io/DirectX-Specs/d3d/IndependentDevices.html)).
4. **Missing `D3D12SDKVersion` / `D3D12SDKPath` exports on Rust test executables:** `wgpu-rs` / `cargo test` binaries do not export `D3D12SDKVersion` or `D3D12SDKPath` by default, so standard `D3D12CreateDevice` / `D3D12GetDebugInterface` ignores `.\D3D12\` and falls back to System32 (where `Tools.Graphics.DirectX` is `NotPresent`).
5. **`ID3D12InfoQueue1` vs. `ID3D12InfoQueue`:** `ID3D12InfoQueue1` inherits from `ID3D12InfoQueue` and adds `RegisterMessageCallback` / `UnregisterMessageCallback` ([MessageCallback spec](https://microsoft.github.io/DirectX-Specs/d3d/MessageCallback.html), [DirectX Dev Blog](https://devblogs.microsoft.com/directx/d3d12-debug-layer-message-callback/)). Both are supported on Windows 11 build 26300 and Agility SDK `1.621.0` *when* `d3d12SDKLayers.dll` is loaded; if base `ID3D12InfoQueue` itself returns `E_NOINTERFACE`, the cause is debug-layer non-activation rather than interface-generation skew.

---

## Q4. Ranked alternatives if native debug-layer evidence is unobtainable on this VM

1. **PIX on Windows (GPU capture + shader debugging + `pixtool.exe`) — Highest practical value without Graphics Tools.**
   - Confirmed to work on WARP ([PIX 2408.05](https://devblogs.microsoft.com/pix/pix-2408-05/), [PIX 2507.11](https://devblogs.microsoft.com/pix/pix-2507-11/), [PIX 2610.28](https://devblogs.microsoft.com/pix/pix-2610-28/)). Gives replayable command-list captures, resource state inspection, and WARP shader debugging. Cannot replace `ID3D12InfoQueue` API-spec violation reporting.
2. **DRED (Device Removed Extended Data) — Second.**
   - Works **without** `d3d12SDKLayers.dll` / Graphics Tools (confirmed on Windows 11 build 26300 in [Marvisak/VIctory#1754](https://github.com/Marvisak/VIctory/issues/1754), 2026-11-25). Captures auto-breadcrumbs and page-fault diagnostics on device removal/TDR, but stays silent on non-fatal API misuse.
3. **RenderDoc frame capture — Third.**
   - Useful for visual/state/shader inspection on captured frames, but does **not** supply an independent D3D12 spec validator ([baldurk/renderdoc#1085](https://github.com/baldurk/renderdoc/issues/1085), [#3042](https://github.com/baldurk/renderdoc/issues/3042)) and WARP support on build 26300 is unverified.
4. **GPU-Based Validation (GBV) — Not an alternative.**
   - GBV is implemented *inside* `d3d12SDKLayers.dll` ([Microsoft Learn — Understanding the D3D12 Debug Layer](https://learn.microsoft.com/en-us/windows/win32/direct3d12/understanding-the-d3d12-debug-layer)); if `d3d12SDKLayers.dll` cannot activate, GBV is equally unavailable.

---

## Q5. Structured Recommendation & Alternative Ledger Statement

```text
+------------------------------------------------------------------------------+
| STEP-BY-STEP ENABLEMENT RECIPE (TRY NEXT ON BUILD 26300 + WARP)              |
+------------------------------------------------------------------------------+
| 1. Stage matching Agility SDK 1.621.0 binaries in a subdirectory `.\D3D12\`  |
|    next to the test `.exe` (NEVER in the `.exe` folder itself):              |
|      - `build/native/bin/x64/D3D12Core.dll`                                  |
|      - `build/native/bin/x64/d3d12SDKLayers.dll`                             |
|    (Both from `Microsoft.Direct3D.D3D12` 1.621.0 NuGet.)                     |
|                                                                              |
| 2. Bind the Agility SDK explicitly via ONE of two paths:                     |
|    (a) Export `D3D12SDKVersion = 621` and `D3D12SDKPath = ".\\D3D12\\"` from |
|        the test `.exe`, OR                                                   |
|    (b) Call `D3D12GetInterface(CLSID_D3D12SDKConfiguration,                  |
|        IID_ID3D12SDKConfiguration1)` ->                                      |
|        `CreateDeviceFactory(621, ".\\D3D12\\", IID_ID3D12DeviceFactory)` ->  |
|        `factory->GetConfigurationInterface(CLSID_D3D12Debug,                 |
|        IID_ID3D12Debug)` -> log exact HRESULT -> `EnableDebugLayer()` ->     |
|        `factory->CreateDevice(warpAdapter, ...)` ->                          |
|        `QueryInterface(IID_ID3D12InfoQueue)` (test base `InfoQueue` first).  |
|                                                                              |
| 3. In `wgpu-rs`, run with `WGPU_DEBUG=1` and `WGPU_VALIDATION=1`             |
|    (enable `WGPU_GPU_BASED_VALIDATION=1` only after `ID3D12InfoQueue` loads).|
|                                                                              |
| 4. Decision gate: if `GetConfigurationInterface(CLSID_D3D12Debug)` or        |
|    `EnableDebugLayer()` still returns `DXGI_ERROR_SDK_COMPONENT_MISSING`     |
|    despite `.\D3D12\d3d12SDKLayers.dll` being present, the inbox loader is   |
|    enforcing the Graphics Tools FOD gate (`D3D12Redistributable.md`). Stop   |
|    retrying in-VM; obtain FOD (`Tools.Graphics.DirectX~~~~0.0.1.0`) via IT   |
|    or run the native debug-layer leg on a CI runner/host with Graphics Tools.|
+------------------------------------------------------------------------------+
| STRONGEST HONEST LEDGER STATEMENT IF FOD REMAINS BLOCKED                     |
+------------------------------------------------------------------------------+
| - CAN CERTIFY: Functional D3D12 execution, shader compilation, deterministic |
|   render/compute pixel readback parity, `wgpu` API-level validation clean,   |
|   and zero device-removal/TDR events (with DRED enabled and/or PIX capture)  |
|   on Windows 11 build 26300 / Agility SDK 1.621.0 / Microsoft WARP.          |
| - CANNOT CERTIFY: Native D3D12 debug-layer (`ID3D12InfoQueue`) zero-error    |
|   compliance, resource-state/descriptor-heap spec validation, or GBV         |
|   cleanliness (`Tools.Graphics.DirectX~~~~0.0.1.0` is `NotPresent` and       |
|   `ID3D12InfoQueue` returned `E_NOINTERFACE (0x80004002)`).                  |
+------------------------------------------------------------------------------+
```

### Unverified / Gaps
- `Direct3D-DirectXGuidance-E.xml`: zero matches in Microsoft Learn, DirectX-Specs, or GitHub searches; purpose unverified.
- Whether Windows 11 build 26300's inbox `D3D12.dll` loader allows `ID3D12SDKConfiguration1::CreateDeviceFactory` to activate app-local `d3d12SDKLayers.dll` when `Tools.Graphics.DirectX~~~~0.0.1.0` is `NotPresent` (the spec in `D3D12Redistributable.md` states FOD is required, so Step 2b above must be tested empirically on the VM).
- RenderDoc D3D12 capture/replay compatibility on WARP under Windows 11 build 26300 was not documented in searchable `renderdoc.org` docs.

---

WARP native debug layer: likely not-obtainable on a restricted VM without Graphics Tools FOD because Microsoft's `D3D12Redistributable.md` spec requires `Tools.Graphics.DirectX~~~~0.0.1.0` alongside app-local `d3d12SDKLayers.dll` (though `.\D3D12\d3d12SDKLayers.dll` + `CreateDeviceFactory` is worth one final check since `Direct3D-DirectXGuidance-E.xml` is not `d3d12SDKLayers.dll`)
best alternative evidence: PIX on Windows GPU capture/shader debugging on WARP paired with DRED (Device Removed Extended Data) and `wgpu` validation
ledger can certify: functional D3D12/WARP execution, shader compilation, pixel readback parity, `wgpu` validation cleanliness, and zero device-removal events — but NOT native `ID3D12InfoQueue` or GBV spec compliance
