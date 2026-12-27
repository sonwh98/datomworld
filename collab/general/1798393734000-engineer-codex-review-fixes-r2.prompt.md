Created-GMT: 2026-12-27 17:48:54 GMT
Created-Local: 2026-12-28 00:48:54 +07
Coding-Agent: codex
Session-ID: 01a2b89a-a26b-7f71-8376-3e49eee1958f

# Task: Retire 32-Byte Layout-1 Window Descriptor (`legacy` buffer) — Single Canonical 40-Byte Layout-2 Descriptor Only

Role: Stream & Graphics Engineer (Follow-Up)

Implementers:
- Model: gpt-6.2-sol | Assigned: 2026-12-28 00:48:54 +07 | Status: active | Rationale: Owner explicit directive ("we have no legacy. don't keep legacy code around") to retire 32-byte Layout-1 window descriptors completely and delete `normalize_window_descriptor` / `legacy: [u8; 32]` buffer.

## Owner Instruction (Exact Quote)

> "we have no legacy. don't keep legacy code around"
> (Confirmed "yes" to retiring Layout 1 completely across `sdl3.jolt`, `batch.rs`, `surface.rs`, and probes/tests.)

## Requirements

Working strictly inside `/Users/sto/workspace/datomworld-codex-review-fixes` (do NOT commit, push, or merge):

1. **Retire 32-byte Layout-1 completely in `native/jolt-wgpu/src/surface.rs` & `native/jolt-wgpu/src/batch.rs`:**
   - Remove `normalize_window_descriptor` and the `legacy: [u8; 32]` down-conversion buffer completely.
   - Accept **only** the single canonical 40-byte Layout-2 window descriptor (`version = 2`, bytes `0..4 = 2`, `4..8 = platform`, `8..16 = object`, `16..24 = display`, `24..28 = alpha_mode` (`0=Opaque`, `1=PreMultiplied`, `2=PostMultiplied`), `28..32 = surface_slot` validated consistent with `batch::attach_surface`, `32..40 = 0` reserved).
   - Update `batch::attach_surface` (`native/jolt-wgpu/src/batch.rs`) to accept only 8 bytes (headless) or 48 bytes (8-byte header + 40-byte Layout-2 descriptor), rejecting 40-byte (8+32) blobs cleanly with `-7`.
   - Update all platform parsers (`appkit_pointer`, `android_pointer`, `uikit_pointer`, `win32_handles`, `xlib_handles` / `xlib_handles_for_xid`, `wayland_handles`) to parse the 40-byte Layout-2 descriptor directly (checking `b.len() == 40`, `u32at(b, 0) == 2`, `alpha_mode`, `surface_slot`, and `u64at(b, 32) == 0`).
   - Update module doc comment at top of `surface.rs` to describe only the single 40-byte Layout-2 descriptor (zero legacy wording).
2. **Update all callers, probes, and tests across the repository (`git grep` to confirm zero 32-byte callers remain):**
   - `src/jolt/dao/sdl3/sdl3.jolt` (`window-descriptor` at line 106): emit the 40-byte Layout-2 descriptor (`version = 2`, `platform`, `view`, `instance`, `alpha_mode = 0`, `surface_slot` matching caller or `1` — check `earth_moon_desktop.jolt` and any other caller of `handle-blob` / `window-descriptor`!).
   - Any Rust probes or tests in `native/jolt-wgpu/` (`surface::tests`, `probes/`, `batch/ffi_tests.rs`, etc.) that still construct 32-byte Layout-1 descriptors: update them to 40-byte Layout-2 and add an explicit test asserting 32-byte Layout-1 descriptors are rejected with `-7`.
3. **Also remove** any leftover temporary log file inside `native/jolt-wgpu/target/codex-review-cargo-test.log` if untracked, and leave `git status --short` clean of scratch files.

## Verification (Foreground Only)

Run and report exact outputs:
- `cargo test --manifest-path native/jolt-wgpu/Cargo.toml`
- `cargo check --manifest-path native/jolt-wgpu/Cargo.toml --all-targets` (ensures all probes compile cleanly too!)
- `clojure -M:test -n dao.stream.flow-test -n dao.stream.forward-test -n dao.stream.pipe-test`
- `git diff --check` and `git status --short`

Begin your final response with:
```text
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
Coding-Agent: codex
Session-ID: 01a2b89a-a26b-7f71-8376-3e49eee1958f
```
