Completed-GMT: 2026-12-20 13:26:00 GMT
Completed-Local: 2026-12-20 20:26:00 +07
Coding-Agent: glm
Model: GLM-5.4
Session-ID: pending (glm CLI; brief 1797725500000)

# U4 follow-up: D3D12 debug layer on kraken (recipe executed)

**OPEN ITEM CLOSED (native debug-layer evidence obtained).** `ID3D12InfoQueue` activated on the WARP device, and the U4 suite passed 142 / 0 under the native debug layer in three configurations: inbox layers, Agility SDK 1.621.0 layers, and inbox layers with GPU-based validation. A copy of the suite that reads the InfoQueue after every device close and at process exit found 0 CORRUPTION and 0 ERROR messages in each run. The U4 probe that printed `Err(E_NOINTERFACE 0x80004002)` five times in the U4 round prints `Ok(())` five times now.

The closure rests on one precondition the brief did not anticipate. **Graphics Tools is installed on kraken now.** Windows Update installed it with the December cumulative update at 05:24–05:25 GMT on 2026-12-20, after the U4 round and before this one. So the recipe's real question, whether app-local `d3d12SDKLayers.dll` activates without the optional feature on build 26300, **is still unanswered**: this round could not test it, and the decision gate did not fire for that reason. Section 2 has the evidence and section 8 says what follows from it.

Nothing was committed, pushed or changed on master. No capability was installed or removed; every servicing command in this round was a read-only query.

## 1. Result summary

| Question | Answer |
|---|---|
| Did `ID3D12InfoQueue` activate? | Yes. On the inbox runtime, on the Agility SDK 1.621.0 runtime through the device factory, and through the process-global exports. `QueryInterface(IID_ID3D12InfoQueue)` returned `0x00000000 S_OK` in each. |
| Does a deliberate misuse produce a message? | Yes. Three misuses, one ERROR message each. Two valid controls produced none. |
| U4 suite with the debug layer active | 142 passed / 0 failed in every run; no test failed. |
| Native messages captured over the whole suite | 0 CORRUPTION, 0 ERROR. 117 WARNINGs on the inbox layers, 1,089 on the 1.621.0 layers, all performance or advisory. |
| Was the decision gate reached? | No. `GetConfigurationInterface(CLSID_D3D12Debug)` returned `S_OK` with both DLLs staged. |
| Is the FOD gate enforced on 26300? | Not determined here. The feature is present on kraken, so its absence can no longer be observed on this host. |

## 2. The precondition changed between U4 and this round

Kraken's clock is UTC−5; GMT is given for the two boundary events.

| Time (UTC−5) | Event | Source |
|---|---|---|
| 2026-12-19 19:01:47 | U4 session reads the capability: `NotPresent` | `C:\Windows\Logs\DISM\dism.log`, U4 findings |
| 2026-12-19 19:03:24 | U4 session calls `Add-WindowsCapability`; denied | `dism.log`, U4 findings |
| 2026-12-19 19:09–19:13 | U4 runs print `P3U4_DX12_DEBUG_LAYER Err(.. 0x80004002 ..)` five times each | U4 stdout log |
| 2026-12-20 00:24:16 (05:24:16 GMT) | CBS session `31297602_1527295923` starts, client `UpdateAgentLCU` | `C:\Windows\Logs\CBS\CbsPersist_20261220085348.log` |
| 2026-12-20 00:24:17 | `ActionList: Adding FOD retry: Tools.Graphics.DirectX~~1.0` | same |
| 2026-12-20 00:24:19 | `Processing started. Client: UpdateAgentLCU, Package: Microsoft-OneCore-Graphics-Tools-Package~31bf3856ad364e35~amd64~~10.0.26100.1, Identifier: KB777778` | same |
| 2026-12-20 00:24:22 | `Capabilities being installed in same transaction as LCU` | same |
| 2026-12-20 00:25:09 | `C:\Windows\System32\d3d12SDKLayers.dll` and `DXGIDebug.dll` created | file times |
| 2026-12-20 00:25:24 | `Package KB777778 was successfully changed to the Installed state` | Setup event log, id 2 |
| 2026-12-20 00:25:33 (05:25:33 GMT) | `Installation Successful: 2026-12 Security Update (KB5143579) (26300.10251)` | System event log, WindowsUpdateClient id 19 |

Read now: `Tools.Graphics.DirectX~~~~0.0.1.0 = Installed`, install size 150.72 MB. `C:\Windows\System32\d3d12SDKLayers.dll` is 4,820,992 bytes, file version 10.0.26100.10068.

Two more facts about the host. The loader binaries are the same as during U4: `d3d12.dll` and `D3D12Core.dll` are 10.0.26100.10068, created 2026-12-09 13:05:47. The machine last booted at 2026-12-19 11:53:32, before the update was installed, and a file-rename queue is still pending. I did not determine whether the running kernel is at 26300.10251 or still at the earlier build; nothing below depends on it, because the loader is the same either way. What U4 lacked and this round had is the inbox `d3d12SDKLayers.dll`.

## 3. Steps 1 and 2: locate and stage the SDK

- **Location.** The NuGet is not under `C:\Users\sto\ci`. It is extracted at `C:\Users\sto\AppData\Local\Temp\datomworld-p3-u4-9e2601b81\agility\build\native\bin\x64\` (`C:\Users\sto\ci` holds only `datomworld-v10-wgpu` and `logs`).
- **Both DLLs are present** in that one folder, file version 1.621.0.0.20261130.2. `D3D12Core.dll` is 4,949,312 bytes, SHA-256 `156098a8827828f378fc62d1a148b44cd062429e7dec14f109540f7b5b2048df`. `d3d12SDKLayers.dll` is 5,964,128 bytes, SHA-256 `c88965578df1e99c12beb178c77aee0c0359c85f0f50e506cb08afe12ec10cdd`.
- **Staged** as a `D3D12\` subdirectory holding both DLLs, each copy hash-checked against the source: beside the two probe executables, beside all 18 build-hashed executables of the U4 tree, and beside all 9 of the instrumented copy. No SDK DLL sits loose in any directory that holds an executable.
- **Where the test executables are.** Cargo 1.100.1 does not put them in `target\debug\deps\`. They are in `native\jolt-wgpu\target\debug\build\jolt-wgpu\<hash>\out\`. I first staged under `deps\D3D12\`, saw that was the wrong directory, removed it and staged beside the executables. The runs reported below use the corrected staging.

## 4. Step 3: the standalone probe

A new crate with one dependency, `windows = 0.62.2`, the version already in kraken's registry from the U4 build; built with `cargo build --offline`. Two executables: `d3d12-probe.exe`, which exports nothing, and `d3d12-probe-exports.exe`, which exports `D3D12SDKVersion` and `D3D12SDKPath`. The probe calls the raw entry points so each success is logged with its exact HRESULT, lists the graphics modules loaded after each call, reads the InfoQueue, and clears it. The final run is 2026-12-20 07:48:40–07:48:44 UTC−5. All ten scenarios ran with no `WGPU_*`, `D3D12*` or `DXGI*` variable set.

### 4.1 Step 3b, the device-factory route

`d3d12-probe.exe factory`, run from the executable's directory with `.\D3D12\` staged beside it. Verbatim, with the module loads inserted where they happened:

```text
HR   CreateDXGIFactory1(IID_IDXGIFactory4)                                                0x00000000 S_OK
HR   IDXGIFactory4::EnumWarpAdapter()                                                     0x00000000 S_OK
ADAPTER "Microsoft Basic Render Driver" vendor=0x1414 device=0x008C subsys=0x0000 revision=0
HR   D3D12GetInterface(CLSID_D3D12SDKConfiguration, IID_ID3D12SDKConfiguration1)          0x00000000 S_OK
HR   ID3D12SDKConfiguration1::CreateDeviceFactory(621, ".\\D3D12\\", IID_ID3D12DeviceFactory) 0x00000000 S_OK
       loaded: C:\Users\sto\ci\d3d12-debuglayer\probe\target\debug\D3D12\D3D12Core.dll
HR   ID3D12DeviceFactory::GetConfigurationInterface(CLSID_D3D12Debug, IID_ID3D12Debug)    0x00000000 S_OK
       loaded: ...\probe\target\debug\D3D12\D3D12SDKLayers.dll and C:\WINDOWS\system32\DXGIDebug.dll
HR   ID3D12DeviceFactory::GetConfigurationInterface(CLSID_D3D12Debug, IID_ID3D12Debug1)   0x00000000 S_OK
CALL ID3D12Debug::EnableDebugLayer() -> void
HR   ID3D12DeviceFactory::CreateDevice(warp adapter, FL_11_0, IID_ID3D12Device)           0x00000000 S_OK
       loaded: C:\WINDOWS\SYSTEM32\d3d10warp.dll
HR   ID3D12Device::QueryInterface(IID_ID3D12InfoQueue)                                    0x00000000 S_OK
HR   ID3D12Device::QueryInterface(IID_ID3D12InfoQueue1)                                   0x00000000 S_OK
HR   ID3D12Device::QueryInterface(IID_ID3D12DebugDevice)                                  0x00000000 S_OK
DRAIN stored=0 message_count_limit=1024 discarded_by_limit=0
HR   ID3D12Device::GetDeviceRemovedReason()                                               0x00000000 S_OK   (before and after the last misuse)
```

`EnableDebugLayer` has no HRESULT to log. The pinned header declares it `virtual void STDMETHODCALLTYPE EnableDebugLayer( void) = 0;` (`build\native\include\d3d12sdklayers.h:238`; the Windows SDK 10.0.26100.0 copy says the same at line 231, and the IDL at line 27). The call that carries "SDK component missing" is the one before it.

The InfoQueue is active with the app-local layers DLL of 1.621.0, loaded from `.\D3D12\`. The runtime did not substitute the inbox layers DLL.

### 4.2 The whole matrix

Each scenario creates a device on the WARP adapter. "Layers" is the `d3d12SDKLayers.dll` loaded in the process.

| Scenario | Executable and route | Debug interface | InfoQueue | Layers loaded | Exit |
|---|---|---|---|---|---|
| S01 | no exports, `D3D12GetDebugInterface` | `0x00000000 S_OK` | `0x00000000 S_OK` | `C:\WINDOWS\SYSTEM32\` (10.0.26100.10068) | 0 |
| S02 | same, `--no-debug` | not requested | `0x80004002 E_NOINTERFACE` | none | 2 |
| S03 | no exports, factory, `.\D3D12\` | `0x00000000 S_OK` | `0x00000000 S_OK` | app-local 1.621.0 | 0 |
| S04 | **exports**, `D3D12GetDebugInterface` | `0x00000000 S_OK` | `0x00000000 S_OK` | app-local 1.621.0 | 0 |
| S05 | factory, `.\D3D12\`, working directory elsewhere | `0x00000000 S_OK` | `0x00000000 S_OK` | app-local 1.621.0 | 0 |
| S06 | factory, absolute path, working directory elsewhere | `0x00000000 S_OK` | `0x00000000 S_OK` | app-local 1.621.0 | 0 |
| S07 | factory, `.\D3D12-coreonly\` (no layers DLL beside the core) | `0x887A002D DXGI_ERROR_SDK_COMPONENT_MISSING` | `0x80004002 E_NOINTERFACE` | none | 2 |
| S08 | **exports** and factory | `0x00000000 S_OK` | `0x00000000 S_OK` | app-local 1.621.0 | 0 |
| S09 | **exports**, `--no-debug` | not requested | `0x80004002 E_NOINTERFACE` | none | 2 |
| S10 | factory, absolute path to the NuGet's own `bin\x64` | `0x00000000 S_OK` | `0x00000000 S_OK` | app-local 1.621.0 | 0 |

What the matrix adds beyond S03:

- **Relative SDK paths resolve against the executable's directory, not the working directory.** S05 ran with the working directory set to `C:\Users\sto\ci\d3d12-debuglayer` and still bound `probe\target\debug\D3D12\`.
- **Developer Mode is off** (`AllowDevelopmentWithoutDevLicense` is not set) and both routes loaded the app-local SDK anyway.
- **S02 and S09 reproduce the U4 symptom exactly.** A device created without the debug layer enabled answers `E_NOINTERFACE` for `ID3D12InfoQueue`, `ID3D12InfoQueue1` and `ID3D12DebugDevice`, and no layers DLL is loaded.
- **S07 shows what the runtime does when the bound SDK directory lacks the layers DLL**, even though System32 has one:

```text
HR   ID3D12SDKConfiguration1::CreateDeviceFactory(621, ".\\D3D12-coreonly\\", IID_ID3D12DeviceFactory) 0x00000000 S_OK
HR   ID3D12DeviceFactory::GetConfigurationInterface(CLSID_D3D12Debug, IID_ID3D12Debug)    0x887A002D DXGI_ERROR_SDK_COMPONENT_MISSING
HR   ID3D12DeviceFactory::GetConfigurationInterface(CLSID_D3D12Debug, IID_ID3D12Debug1)   0x887A002D DXGI_ERROR_SDK_COMPONENT_MISSING
HR   ID3D12DeviceFactory::CreateDevice(warp adapter, FL_11_0, IID_ID3D12Device)           0x00000000 S_OK
HR   ID3D12Device::QueryInterface(IID_ID3D12InfoQueue)                                    0x80004002 E_NOINTERFACE
```

### 4.3 Messages on the deliberate misuses

Every scenario with an active InfoQueue gave the same result: both controls produced 0 messages; each misuse produced exactly 1 ERROR; the device was not removed; `discarded_by_limit` stayed 0 against a limit of 1024. After each drain the queue was cleared with `ClearStoredMessages`, so each count below is isolated. Verbatim from S03 (pointers differ per run):

```text
misuse A: CopyTextureRegion from a texture still in RENDER_TARGET, never transitioned to COPY_SOURCE
[ERROR] category=EXECUTION id=538
ID3D12CommandQueue1::ExecuteCommandLists: Using CopyTextureRegion on Command List (0x00000244755E9CF0:'Unnamed ID3D12GraphicsCommandList Object'): Resource state (0x4: D3D12_RESOURCE_STATE_RENDER_TARGET) of resource (0x00000244755E7EC0:'Unnamed ID3D12Resource Object') (subresource: 0) is invalid for use as a source resource.  Expected State Bits (all): 0x800: D3D12_RESOURCE_STATE_COPY_SOURCE, Actual State: 0x4: D3D12_RESOURCE_STATE_RENDER_TARGET, Missing State: 0x800: D3D12_RESOURCE_STATE_COPY_SOURCE.

misuse C: ClearRenderTargetView on a texture created in COMMON, no transition
[ERROR] category=EXECUTION id=538
ID3D12CommandQueue1::ExecuteCommandLists: Using ClearRenderTargetView on Command List (0x0000024475604C70:'Unnamed ID3D12GraphicsCommandList Object'): Resource state (0x0: D3D12_RESOURCE_STATE_[COMMON|PRESENT]) of resource (0x0000024475603DB0:'Unnamed ID3D12Resource Object') (subresource: 0) is invalid for use as a render target.  Expected State Bits (all): 0x4: D3D12_RESOURCE_STATE_RENDER_TARGET, Actual State: 0x0: D3D12_RESOURCE_STATE_[COMMON|PRESENT], Missing State: 0x4: D3D12_RESOURCE_STATE_RENDER_TARGET.

misuse B: transition barrier whose Before state does not match the resource's state
[ERROR] category=RESOURCE_MANIPULATION id=527
ID3D12CommandQueue1::ExecuteCommandLists: Using ResourceBarrier on Command List (0x0000024475617510:'Unnamed ID3D12GraphicsCommandList Object'): Before state (0x4: D3D12_RESOURCE_STATE_RENDER_TARGET) of resource (0x0000024475616650:'Unnamed ID3D12Resource Object') (subresource: 0) specified by transition barrier does not match with the state (0x0: D3D12_RESOURCE_STATE_[COMMON|PRESENT]) specified in preceding ResourceBarrier or as InitialState
```

The controls were a transition of a buffer out of COMMON, and a clear of a texture created in RENDER_TARGET with a clear value.

### 4.4 Step 3a, the exports route

- **The existing wgpu test executables export nothing.** `dumpbin /exports` on all 18 build-hashed executables in the U4 tree: 0 export-table entries each, 0 naming `D3D12SDK`.
- **They do not need to.** wgpu-hal 29.0.4 does not read exports. It loads the SDK through the device factory from `WGPU_DX12_AGILITY_SDK_PATH` and `WGPU_DX12_AGILITY_SDK_VERSION` (`dx12/device_creation.rs:68-89`), which is recipe step 2b.
- **For the exports route itself, a Rust binary needs the `.def` file.** With `#[no_mangle] pub static D3D12SDKVersion: u32 = 621;` and a pointer static for the path in the source but no `.def`, `dumpbin /exports` shows no exports. The loader then ignores the staged `.\D3D12\` and binds the inbox runtime. With `exports.def` passed by `cargo:rustc-link-arg-bin=...=/DEF:`, `dumpbin` shows `D3D12SDKPath` and `D3D12SDKVersion`, and the loader binds the app-local SDK (S04, S08).

## 5. Step 4: the decision gate

The gate did not fire. With both DLLs staged, `GetConfigurationInterface(CLSID_D3D12Debug)` returned `S_OK` in S03, S05, S06, S08 and S10.

That is not evidence that the gate is absent. It did not fire because the optional feature is installed, which is the gate's own precondition. The fallback ledger statement does not apply either: it asserts that `Tools.Graphics.DirectX` is `NotPresent` and that `ID3D12InfoQueue` returned `E_NOINTERFACE`, and neither is true of kraken now.

On what happened in U4, the evidence is as follows. It is an inference; that round recorded the HRESULT of no debug-interface call.

- **U4 had both DLLs.** Its command guarded on `d3d12SDKLayers.dll` being in the SDK path and would have exited otherwise, and its stdout log lists both files in `bin\x64`. So the research's cause 2, a missing layers DLL, and cause 3, global state instead of the factory, do not fit. wgpu-hal already uses the factory-scoped interface, and `WGPU_VALIDATION=1` is what requests the layer.
- **wgpu-hal gives up silently when the debug interface is refused.** `device_creation.rs:111-114` logs a warning and returns; `dx12/mod.rs:259-262` maps `DXGI_ERROR_SDK_COMPONENT_MISSING` to `Ok(None)`. The U4 suite had no logger, so nothing was printed, and devices created afterwards answer `E_NOINTERFACE`.
- **S07 is the same mechanism with the feature present.** A missing layers DLL for the bound SDK yields `DXGI_ERROR_SDK_COMPONENT_MISSING`, then a device without an InfoQueue.
- **The loader is unchanged since before U4**, and the only D3D12-path change on the host is the inbox layers DLL the cumulative update added.

This is consistent with the documented requirement that the feature be installed for the debug layer even with the redist. It does not prove that a 26300 loader refuses app-local layers without it. Proving that needs a host without Graphics Tools. Removing the capability from kraken is not an acceptable way to find out.

## 6. Step 5: the U4 suite with the debug layer active

Command, unchanged from U4: `cargo test --locked --no-fail-fast --manifest-path native/jolt-wgpu/Cargo.toml --features test-readback,test-panic -- --nocapture --test-threads=1`, with the Windows SDK `dxcompiler.dll` and `dxil.dll` on `PATH` and `WGPU_BACKEND=dx12`, `WGPU_DX12_COMPILER=dxc`, `JOLT_WGPU_EXPECT_WARP=1`. Adapter string unchanged: `Microsoft Basic Render Driver / Dx12 / 10.0.26100.10248`. Nothing was rebuilt; the executables still carry their 2026-12-19 19:11 timestamps.

### 6.1 The unmodified suite

| Run | Runtime | Additional environment | Passed / failed | U4 probe's InfoQueue cast |
|---|---|---|---|---|
| U1 | inbox | `WGPU_VALIDATION=1` | 142 / 0 | `Ok(())` ×5 |
| U2 | inbox | `WGPU_VALIDATION=1 WGPU_DEBUG=1` | 142 / 0 | `Ok(())` ×5 |
| U3b | Agility SDK 1.621.0, staged beside the executables | as U2 plus `WGPU_DX12_AGILITY_SDK_PATH=...\build\jolt-wgpu\8a6d82265ae9d6db\out\D3D12\`, `WGPU_DX12_AGILITY_SDK_VERSION=621`, `WGPU_DX12_AGILITY_SDK_REQUIRE=1` | 142 / 0 | `Ok(())` ×5 |

Per target in every run, identical to the U4 table: library 23 / 0, Android probe 0 / 0, macOS demo 0 / 0, Win32 demo 23 / 0, batch capability matrix 41 / 0, lifecycle 24 / 0, P1 shared mesh 1 / 0, P3 plane media 1 / 0, legacy matrix 29 / 0. The only `panicked` lines are the suite's own panic-injection tests.

U3b's binding is known two ways. `REQUIRE=1` fails instance creation if the factory cannot load the SDK, so a green suite means it loaded. I3b below runs the instrumented copy under the same variables and prints the loaded module paths from inside the test processes.

The unmodified suite cannot show messages. wgpu-hal 29.0.4 never reads the InfoQueue and sets no break-on-severity, so native messages accumulate unseen. Reading them needed a drain inside the process.

### 6.2 The instrumented copy and the captured messages

A separate tree, `C:\Users\sto\ci\d3d12-debuglayer\u4-instrumented\`, copied from the U4 sources. The U4 sources themselves are untouched apart from the staged `D3D12\` directories. The instrumentation is one new file, `native/jolt-wgpu/probes/native_debug.rs` (6,347 bytes), and nineteen inserted lines in five files:

- `src/lib.rs`: declare the module, test builds on Windows only.
- `src/batch.rs`: drain a shared device when it is created; drain every tracked device at the end of `close`.
- `src/context.rs`: track the legacy context's device.
- `probes/p1_shared_mesh.rs`, `probes/p3_plane_media.rs`: declare the module and drain at the end of the test.

The module reads `GetNumStoredMessages`, prints each message with severity, id and description, then calls `ClearStoredMessages`. It installs no filter and sets no break-on-severity. It also registers an exit drain through `atexit`, which ran in all 7 GPU test processes in every run. The instrumented build's warnings are the suite's existing dead-code warnings and one "`GetModuleHandleW` redeclared with a different signature" notice from the module's own `extern` block.

| Run | Runtime, from module paths inside the test processes | Drains | CORRUPTION / ERROR / WARNING / INFO / MESSAGE |
|---|---|---|---|
| I1 | inbox: `C:\WINDOWS\SYSTEM32\D3D12Core.dll`, `d3d12SDKLayers.dll` | 63, all active, 0 absent | 0 / 0 / 117 / 0 / 0 |
| I2 | inbox, as I1 | 63, all active | 0 / 0 / 117 / 0 / 0 |
| I3b | app-local 1.621.0 in 85 drains; inbox in 2 (the P1 probe builds its instance without the environment) | 87, all active | 0 / 0 / 1089 / 0 / 0 |
| I4 | inbox, GBV on | 63, all active | 0 / 0 / 117 / 0 / 6 |

All four runs passed 142 / 0 with `Ok(())` ×5. `message_count_limit` was 1024 throughout and `GetNumMessagesDiscardedByMessageCountLimit` never left 0, so no message was lost to the limit.

Every message, by id. Counts are for the inbox layers and the 1.621.0 layers.

| Id | Inbox | 1.621.0 | Severity | Message |
|---|---|---|---|---|
| 820 | 76 | 76 | WARNING | `ID3D12CommandList::ClearRenderTargetView: The application did not pass any clear value to resource creation. The clear operation is typically slower as a result; but will still clear to the desired value.` |
| 821 | 17 | 17 | WARNING | the same text for `ClearDepthStencilView` |
| 1318 | 11 | 11 | WARNING | `ID3D12Device::CreateHeap: Specifying D3D12_CPU_PAGE_PROPERTY_WRITE_COMBINE on pDesc can have a large performance impact.` |
| 1361 | 13 | 13 | WARNING | `ID3D12Device::CreateSampler2: ComparisonFunc is D3D12_COMPARISON_FUNC_ALWAYS, but D3D12_FILTER_... is not a comparison filter. This is OK, as the ComparisonFunc will simply be ignored, but is was likely not the intent.` |
| 989 | 0 | 970 | WARNING | `ID3D12Device::CheckFeatureSupport is superseded by ID3D12Device16::CheckFeatureSupport1. Move to CheckFeatureSupport1 and pass your Agility SDK version ...` |
| 1477 | 0 | 2 | WARNING | `ID3D12Device::CreateGraphicsPipelineState: The DSV format is (D24_UNORM_S8_UINT) but the graphics pipeline state does not use depth or stencil ... DSVFormat should be DXGI_FORMAT_UNKNOWN when depth-stencil is not used.` |
| 1016 | 0 | 0 (6 in I4) | MESSAGE | `Device Debug Layer Startup Options: GPU-Based Validation is enabled (disabled by default). ...` |

None is a correctness finding. The seam issues no D3D12 calls of its own apart from its read-only capability probe, so these originate in wgpu-hal. The source agrees: about twenty `CheckFeatureSupport` call sites in `adapter.rs`, `D3D12_CPU_PAGE_PROPERTY_WRITE_COMBINE` at `suballocation.rs:419`, `D3D12_COMPARISON_FUNC_ALWAYS` at `conv.rs:105`, `DSVFormat` at `pipeline_desc.rs:283`. The two warnings that exist only on 1.621.0 are new checks in the newer layers, not new behaviour in the suite.

### 6.3 GPU-based validation, informational

I4 added `WGPU_GPU_BASED_VALIDATION=1` on the inbox layers: 142 / 0, and the startup notice above once per device created. This is beyond the brief's step 5. The run shows the layer accepted the flag and the suite still passed; it does not establish that shaders were instrumented. GBV was not run on the 1.621.0 runtime.

## 7. Corrections to the brief and the research

1. `EnableDebugLayer()` returns nothing. It is declared `void`, so it cannot return `DXGI_ERROR_SDK_COMPONENT_MISSING`. The HRESULT to log is from `D3D12GetDebugInterface` or `GetConfigurationInterface(CLSID_D3D12Debug)`.
2. `DXGI_ERROR_SDK_COMPONENT_MISSING` is `0x887A002D`.
3. The U4 failure was not a missing layers DLL or a global-versus-factory mix-up (section 5).
4. `WGPU_VALIDATION=1` is what enables the debug layer in wgpu-hal 29.0.4 (`device_creation.rs:97-101`, gated on `VALIDATION | GPU_BASED_VALIDATION`). `WGPU_DEBUG=1` only changes shader compile flags. I1 and I2 captured identical messages.
5. For wgpu the recipe is: stage both DLLs, set the three `WGPU_DX12_AGILITY_SDK_*` variables, set `WGPU_VALIDATION=1`. No exports are needed.
6. Rust `#[no_mangle] pub static` is a valid definition of an export, but a Rust binary does not export it without a `.def` file or `/EXPORT`.
7. A relative `D3D12SDKPath` or `CreateDeviceFactory` path is resolved from the executable's directory.

## 8. What this does not establish

- **Whether app-local `d3d12SDKLayers.dll` works without Graphics Tools on build 26300.** Untested, and untestable on kraken while the feature is installed. The spec says it is required; U4's result is consistent with that.
- **That the evidence survives on kraken without the feature.** Kraken's debug-layer evidence now depends on `Tools.Graphics.DirectX` staying installed.
- **Hardware D3D12.** WARP only.
- **Shader-level validation.** Not GBV beyond I4, not PIX, not DRED.
- **Messages on wgpu-hal's internal adapter-query devices.** Those temporary devices are not reached by the hooks I wrote, so anything they produced was not read.
- **Messages the debug layer's default storage filter drops.** The filter was left as found; its denied counter was non-zero in every drain.
- **Timing.** None is claimed; kraken is a software rasterizer.

## 9. Artifacts

On kraken, all under `C:\Users\sto\ci\d3d12-debuglayer\` (3.1 GB, left in place):

- `probe\`: the crate. `src\common.rs` is SHA-256 `4eef1b34673de4b386d4c66b778d51546307237ec9f9d3aced477692d82308e9`. The executables are in `probe\target\debug\`.
- `probe-nodef\`: the same source without the `.def`.
- `u4-instrumented\`: the instrumented tree.
- `logs\`: one log per run. `S01`–`S10` (07:48 UTC−5) are the final probe scenarios; `U1`, `U2`, `U3b`, `I1`, `I2`, `I3b`, `I4` the suite runs; `S11` the no-`.def` run.
- `*.ps1`: the scripts that produced them.

Also left in place: a hash-verified `D3D12\` beside each test executable in the U4 scratch tree. It is inert unless `WGPU_DX12_AGILITY_SDK_PATH` points at it.

Local copies of the console output of every step are in this worktree under `target/kraken-d3d12/`, which is git-ignored.

## 10. Deviations and notes for a reviewer

1. **Findings location.** The write to `collab/dao-postgraphics/` was not permitted, so this file is staged at this worktree's root and is not committed.
2. **The probe took three builds.** The first misuse I wrote, a transition barrier on a buffer with a mismatched Before state, produced no message: buffers are created in COMMON and the layer tolerated the barrier. It was replaced by the copy-source misuse. An intermediate build then executed a list whose `Close()` had failed after a bad barrier, and the layer removed the device (`ID3D12Device::RemoveDevice`, id 232). The final probe runs that misuse last and skips execution when `Close()` fails. Logs named `S1`–`S9` at 07:41 are from those builds and are not evidence.
3. **U3 is superseded by U3b, and I3 by I3b.** Each pair used the same environment; the earlier run staged the SDK under `deps\`, the later one beside the executables. The results agree.
4. **The instrumented tree is not the U4 tree.** Its numbers are attributable to the nineteen inserted lines and the one new file; a diff against the U4 sources was printed and matches that list.
5. **What this asks of the Architect.** Accept closure of the U4 item on the evidence in section 6. Record that the capability is a dependency of that evidence. Treat "Agility SDK debug layer without Graphics Tools" as an open question for a host that lacks the feature, to be answered there if it matters.
