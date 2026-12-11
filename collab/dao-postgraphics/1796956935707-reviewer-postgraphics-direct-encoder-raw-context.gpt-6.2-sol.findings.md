Completed-GMT: 2026-12-11 02:43:09 GMT  
Completed-Local: 2026-12-11 09:43:09 Asia/Ho_Chi_Minh

1. **Verdict** `APPROVED`
2. **Findings** None.
3. **Choice of fix.** Use `{:raw? true}` at these six context constructors. Each site is a layout-1 direct encoder that uses one surface at a time, and every host wrapper it calls accepts an integer handle. That makes the handle contract explicit at creation and covers all raw FFI calls, including cleanup. Wrapping each raw argument in `(gpu/ctx-id ctx)` would also fix the type error and would be appropriate for a caller that needs map-backed state. A layout-2 port would also need to update its descriptors and surface operations.

| Call site | Context behavior checked |
|---|---|
| `demo/earth_moon_mac.jolt:383` | Attach, pipeline and resource creation, submit, poll, capabilities, and readback all work with the integer. Resize and detach act on the single active surface. |
| `demo/postgraphics_input.jolt:257` | Both windowed and headless paths use direct attach, submit, poll, and readback. The pixel check switches surfaces with raw detach and attach. |
| `demo/postgraphics_mac.jolt:99` | `bootstrap-events!` derives layout-1 readiness from the polled configuration and capabilities. `run-effects!` calls `execute-effect!`, whose layout-1 path uses slot zero and needs no extension bookkeeping. |
| `tools/chez-android/live-encode.clj:253` | Only `wire-render` creates a context. Replay uses one headless surface and a mix of integer-taking FFI calls and handle-compatible wrappers. |
| `tools/earth-moon-android/render.clj:179` | Encode queries capabilities and destroys the context. Frame packing uses native alignment and size limits. |
| `tools/earth-moon-android/render.clj:197` | Replay attaches one headless surface, uploads resources, submits, polls for request 1, reads back pixels, and destroys the context. All accept the integer. |

Across all six sites, layout-1 poll decoding supplies the device epoch directly from native facts. None of the paths relies on the context map’s surface registry, slot injection, or extension bookkeeping.

The macOS Earth/Moon and Postgraphics tasks pin the demo build. The input task, Windows launchers, and Android tooling can select or provision a different binary, but all five scripts assert layout 1 before reaching the changed constructors. The `--layout-mismatch` branches also create no context. With layout 2, a raw context would lose surface-ID lookup and capability reporting for negotiated extensions, so the approval applies to the guarded layout-1 paths.

The caller search found no additional map-to-raw FFI calls. The layout-2 dispatcher test keeps its map and uses the host wrappers. Both Android fixes are sufficient for the reported handle mismatch by inspection. I did not run either Android tool.
