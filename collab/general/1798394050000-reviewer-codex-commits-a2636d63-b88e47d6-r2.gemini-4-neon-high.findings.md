I'm reading the round-2 review prompt file to see the updated commits and scope.
I couldn't find the prompt file at that path in `datomworld`; checking `datomworld-codex-review-fixes` and listing `collab/general/` in both workspaces.
I found the R2 prompt in `/Users/sto/workspace/datomworld-codex-review-fixes`. I'm inspecting the working-tree `git diff`, the net delta against `6dbf061e8`, and searching the worktree for any leftover 32-byte window descriptor encoders or `legacy` normalization references.
I'm reading the full updated `forward.cljc`, `surface.rs`, `batch.rs` (`attach_surface`), `lib.rs`, `ffi_tests.rs` diff, and searching probes/tests/CLJ/Jolt/C files for any other window descriptor builders that could still emit 32-byte Layout-1 blobs.
I'm checking `batch_abi.cljc`, `p1_mac_demo.rs`, `win32_shell.c`, `host_shim.c`, `earth_moon_android.jolt`, `earth_moon_ios.jolt`, and all callers of `surface-descriptor` to make sure no 32-byte Layout-1 encoders or slot-mismatch edge cases remain anywhere in the repo.
I'm checking `p1_mac_demo.rs`, `sdl3.jolt`, `batch.rs` error constants, and the remaining `flow_test.cljc` / `forward_test.cljc` diffs to verify every byte layout, error code, and test assertion.
I'm checking references to `Inherit` / `CompositeAlphaMode` and checking `batch.rs` error codes (`UNAVAILABLE` vs `INVALID_ARGUMENT`) to verify there are no unintended regressions from retiring Layout-1.
I noticed that `batch::attach_surface` changed its bad-length error code from `INVALID_ARGUMENT` (`-1`) to `UNAVAILABLE` (`-7`) and passes `surface.rs`'s `-7` directly through. I'm checking how `batch_abi.cljc`, `native.jolt`, and `batch_abi_capability_matrix.rs` interpret `-1` vs `-7` on `attach_surface`.
I'm reading `batch_abi.cljc` around status-code translation, `batch_abi_capability_matrix.rs` around `attach_surface`, and the R2 engineer prompt to verify the exact Owner-directed error code contract for `attach_surface` and Layout-1 retirement.
I'm running a final sweep across `demo/`, `tools/`, `src/`, `native/jolt-wgpu/`, and `native/jolt-win32/` to make sure no other 32-byte window descriptor encoders or stale tests were missed.
I've verified every R1 fix and every updated Rust, C, Jolt, and doc file in the Layout-1 retirement. Checking the current UTC and local timestamps to format the final review report.
Completed-GMT: 2026-12-27 17:57:18 GMT
Completed-Local: 2026-12-28 00:57:18 +07
Coding-Agent: agy
Session-ID: 88983aa6-3544-4d08-a8de-7e6147af84b1

# Cross-Family Re-Review (`-r2`) — Commits `a2636d63f` & `b88e47d66` + Layout-1 Window Descriptor Retirement

## Verdict

- **Overall (`fix/codex-stream-and-surface-review` net delta `6dbf061e8` + working tree):** **CONFIRM: CLEAN**
  - `a2636d63f` + R2 fixes (`dao.stream.flow` / `dao.stream.forward`): **CONFIRM: CLEAN**
  - `b88e47d66` + R2 fixes + Layout-1 retirement (`native/jolt-wgpu`, Jolt/C callers, docs): **CONFIRM: CLEAN**

---

## 1. Verification of All 7 R1 Findings

### `a2636d63f` (`dao.stream.forward` / `dao.stream.flow`)

1. **R1 P1 — `emit-step` progress / `:accepted` validation & list traversal ([forward.cljc:277-308](file:///Users/sto/workspace/datomworld-codex-review-fixes/src/cljc/dao/stream/forward.cljc#L277-L308)):** Resolved.
   - Coerces sequential `:items` once via `(vec items)` and caches `n = (count items)` outside `loop`, eliminating $O(n^2)$ traversal on seqs/lists.
   - Defaults absent or `nil` `:accepted` to `0`, and throws structured `ex-info` (`:code :dao.stream.forward/invalid-progress`) on non-sequential `:items` or `:accepted` outside `0..n` / non-integer.
   - Covered in [forward_test.cljc:214-239](file:///Users/sto/workspace/datomworld-codex-review-fixes/test/dao/stream/forward_test.cljc#L214-L239) (`:accepted nil`, omitted `:accepted`, `options` `nil`/`{}`/`-1`, list input, negative/overflow/float/boolean `:accepted`, set/`nil`/missing `:items`).
2. **R1 P2 — Thrown host exceptions on `:clean-failure? true` ([forward.cljc:165-171](file:///Users/sto/workspace/datomworld-codex-review-fixes/src/cljc/dao/stream/forward.cljc#L165-L171), [forward.cljc:195-204](file:///Users/sto/workspace/datomworld-codex-review-fixes/src/cljc/dao/stream/forward.cljc#L195-L204)):** Resolved.
   - `attempt` tags caught exceptions with `::thrown? true`, and `append-class` classifies `(and (map? r) (true? (::thrown? r)))` unconditionally as `:uncertain` before checking `:clean-failure?`.
   - Covered in [forward_test.cljc:329](file:///Users/sto/workspace/datomworld-codex-review-fixes/test/dao/stream/forward_test.cljc#L329).
3. **R1 P2 — `(map? r)` guard and strict `(true? clean?)` ([forward.cljc:195-204](file:///Users/sto/workspace/datomworld-codex-review-fixes/src/cljc/dao/stream/forward.cljc#L195-L204), [forward.cljc:307](file:///Users/sto/workspace/datomworld-codex-review-fixes/src/cljc/dao/stream/forward.cljc#L307)):** Resolved.
   - Both `append-class` and `emit-step` guard `(when (map? r) (:dao.stream/outcome r))`, and `append-class` requires `(true? clean?)`.
   - Covered in [forward_test.cljc:328](file:///Users/sto/workspace/datomworld-codex-review-fixes/test/dao/stream/forward_test.cljc#L328) (`:yes` non-boolean truthy `clean?`) and [forward_test.cljc:332](file:///Users/sto/workspace/datomworld-codex-review-fixes/test/dao/stream/forward_test.cljc#L332) (`#{:dao.stream/outcome}` non-map set).
4. **R1 P2 — Stale `:retrying? true` on `forwarded = 0` fault ([flow.cljc:908-913](file:///Users/sto/workspace/datomworld-codex-review-fixes/src/cljc/dao/stream/flow.cljc#L908-L913)):** Resolved.
   - `cond->` now dissocs `:retrying?` whenever `(and (not= status :retry) (not= status :complete))`, regardless of whether `forwarded > 0`.
   - Directly regression-tested in [flow_test.cljc:1009-1040](file:///Users/sto/workspace/datomworld-codex-review-fixes/test/dao/stream/flow_test.cljc#L1009-L1040) (asserting `:retrying? true` after tick 1, then `nil` after faulting with `forwarded = 0` on tick 2).
5. **R1 P3 — Docstring clarity & `:writer-handle` handling ([forward.cljc:4-10](file:///Users/sto/workspace/datomworld-codex-review-fixes/src/cljc/dao/stream/forward.cljc#L4-L10), [forward.cljc:218-224](file:///Users/sto/workspace/datomworld-codex-review-fixes/src/cljc/dao/stream/forward.cljc#L218-L224)):** Resolved.
   - Namespace docstring clearly distinguishes `forward-step` (`observe/step`) from `emit-step`/`dao.stream.flow` (`append-class`).
   - `destination-writer` uses `(contains? destination :writer-handle)`, rejecting explicit invalid `:writer-handle false` ([forward_test.cljc:199](file:///Users/sto/workspace/datomworld-codex-review-fixes/test/dao/stream/forward_test.cljc#L199)).

### `b88e47d66` (`native/jolt-wgpu/src/surface.rs` & `batch.rs`)

6. **R1 P1 — Layout-2 bytes `28..32` (`surface_slot`) validation ([surface.rs:129-144](file:///Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu/src/surface.rs#L129-L144), [batch.rs:1036-1045](file:///Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu/src/batch.rs#L1036-L1045)):** Resolved.
   - `window_descriptor_alpha` enforces `b.len() == 40`, `u32at(b, 0) == 2`, `(1..=255).contains(&u32at(b, 28))`, `u64at(b, 32) == 0`, and `u32at(b, 24) in 0..=2` (returning `-7` on any violation).
   - `batch::attach_surface` validates `window_descriptor_alpha(window_descriptor)?` and checks `u32at(window_descriptor, 28) == u32::from(slot)` *before* `surface::main_thread()` and `WindowSurface::new`, returning `-7` on mismatch.
   - Covered in [surface.rs:561-583](file:///Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu/src/surface.rs#L561-L583) (bytes `24, 28, 29, 30, 31, 32, 39`) and [ffi_tests.rs:294-317](file:///Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu/src/batch/ffi_tests.rs#L294-L317) (40B retired blob, 48B v1 blob, and slot-2 vs batch-slot-1 mismatch).
7. **R1 P2 — Width/overflow/high-bit boundary tests ([surface.rs:522-558](file:///Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu/src/surface.rs#L522-L558), [surface.rs:656-711](file:///Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu/src/surface.rs#L656-L711)):** Resolved.
   - `win32_handles_for_pointer`, `xlib_handles_for_xid<Xid, Pointer>`, and `wayland_handles_for_pointer` exercise `u32::MAX` (valid), `u32::MAX + 1` (overflow `-7`) across Win32 `hwnd`/`hinstance`, Xlib `window`/`display`, and Wayland `surface`/`display`, plus high-bit `0x8000_0000_0000_0001u64` on Win32.

---

## 2. Verification of Complete Layout-1 Window Descriptor Retirement

- **Rust (`native/jolt-wgpu`):** `normalize_window_descriptor`, the `legacy: [u8; 32]` buffer, the unused `lib.rs` `fn descriptor`, and the legacy `Option<CompositeAlphaMode>` / Android `Inherit` fallback are completely removed ([surface.rs](file:///Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu/src/surface.rs#L1-L184), [lib.rs](file:///Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu/src/lib.rs#L1-L39)). `batch::attach_surface` accepts strictly 8B (headless) or 48B (8B batch header + 40B Layout-2 descriptor), rejecting 40B (8+32) blobs with `-7` ([batch.rs:993-1055](file:///Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu/src/batch.rs#L993-L1055)).
- **Byte-for-byte parity across all host encoders (zero leftover 32B encoders found via repo-wide sweep):**
  - [sdl3.jolt:106-118](file:///Users/sto/workspace/datomworld-codex-review-fixes/src/jolt/dao/sdl3/sdl3.jolt#L106-L118): 40B (`version=2`, `platform`, `object`, `display`, `alpha=0`, `slot=1`, `reserved=0`).
  - [earth_moon_android.jolt:36-40](file:///Users/sto/workspace/datomworld-codex-review-fixes/demo/earth_moon_android.jolt#L36-L40): 40B (`version=2`, `platform=3`, 16 zero bytes, `alpha=0`, `slot=1`, 8 zero bytes).
  - [host_shim.c:188-201](file:///Users/sto/workspace/datomworld-codex-review-fixes/tools/earth-moon-launcher-app/native/host_shim.c#L188-L201) & [host_shim.c:433-440](file:///Users/sto/workspace/datomworld-codex-review-fixes/tools/earth-moon-launcher-app/native/host_shim.c#L433-L440): 48B `window_attachment` (`[0]=1, [4]=1, [5]=2, [8]=2, [12]=3, [36]=1`), bit-for-bit identical to `abi/surface-descriptor(1, android-surface-descriptor())`, with live `ANativeWindow*` written at `desc + 16` (`8..16` of the 40B payload) and exact 48B `memcmp` in `serve_client`.
  - [earth_moon_ios.jolt:70-75](file:///Users/sto/workspace/datomworld-codex-review-fixes/demo/earth_moon_ios.jolt#L70-L75): 40B (`version=2`, `platform=2`, `u64 view`, 8 zero bytes, `alpha=0`, `slot=1`, 8 zero bytes).
  - [dao.postgraphics.wgpu.md:395](file:///Users/sto/workspace/datomworld-codex-review-fixes/docs/design/dao.postgraphics.wgpu.md#L395): updated to specify the 40-byte `version (=2)` `SURF_WINDOW` blob (including `alpha_mode`, `surface_slot 1..255`, `reserved = 0`, and Win32 platform `6`).

*(Non-blocking note: `docs/design/dao.postgraphics.v10.md` §2.4 still mentions the retired 32B Android `Inherit`-only fallback in historical Phase 1 design notes; not a code defect and does not block merge.)*

*(Read-only review: no workspace files were modified.)*

