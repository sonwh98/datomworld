Completed-GMT: 2026-12-19 17:15:30 GMT
Completed-Local: 2026-12-20 00:15:30 +0700
Coding-Agent: gemini-desktop
Model: gemini-4-neon

# gfx-rs/wgpu Device-Loss Patterns on NVIDIA Linux (Driver 580.196.07 / Vulkan)

Prompt: `collab/dao-postgraphics/1797700294000-gemini-nvidia-deviceloss.prompt.md`

### Error-Code Sanity Check (`create_context failed (-5): Parent device is lost`)
- Per the Vulkan specification ([VkResult(3) - LunarG](https://vulkan.lunarg.com/doc/view/1.4.341.0/linux/antora/refpages/latest/refpages/source/VkResult.html), [VkResult(3) - Khronos](https://docs.vulkan.org/refpages/latest/refpages/source/VkResult.html)):
  - `VK_ERROR_DEVICE_LOST = -4`
  - `VK_ERROR_MEMORY_MAP_FAILED = -5`
- The literal string `"create_context failed (-5)"` does **not** appear in `gfx-rs/wgpu` upstream — check your caller crate/FFI wrapper for `-5` (either a custom status code or a forwarded `VK_ERROR_MEMORY_MAP_FAILED`).
- `"Parent device is lost"` is `wgpu-core`'s standard `DeviceError::Lost` formatting when an operation (or `request_device` internal initialization) fails on a lost/uninitialized device ([gfx-rs/wgpu#2519](https://github.com/gfx-rs/wgpu/issues/2519), [#4877](https://github.com/gfx-rs/wgpu/issues/4877), [#8616](https://github.com/gfx-rs/wgpu/issues/8616), [#8799](https://github.com/gfx-rs/wgpu/issues/8799)).

---

## Q1. Known `gfx-rs/wgpu` Patterns Producing Cascading Device Loss / Teardown Failures in One Process

| Issue / PR | Title | Status / Versions | Verified Root Cause & Relevance | URL |
| :--- | :--- | :--- | :--- | :--- |
| **#8365** | `Segfaults and deadlocks on process termination on Vulkan + Nvidia + Linux` | Open (Oct 16, 2025); `backend: vulkan`, `external: driver-bug`, `platform: linux`. Driver `580.95.05`, wgpu 25 / 27.0.1. | Main thread exits/panics while a worker thread holds the last `Arc` to `wgpu::Device` and runs `vkDestroyDevice` (`wgpu_hal::vulkan::DeviceShared::drop`). NVIDIA driver (`libnvidia-glcore.so.580.95.05` / `libGLX_nvidia.so.0`) `atexit()` destructors race with `vkDestroyDevice` → segfault in debug (validation-layer statics torn down before `atexit`) or deadlock in `__pthread_clockjoin_ex` in release. | [gfx-rs/wgpu#8365](https://github.com/gfx-rs/wgpu/issues/8365) |
| **#9277** (fixed in **#10230**) | `Surface::drop panics after device loss` | Closed in `#10230` (Sep 12, 2026; shipped in `v31.0.0`). Repro'd on `wgpu 29.0.0` Vulkan. | After device loss, `Surface::present()` / `discard()` return early on `device.check_is_valid()?` without clearing `acquired_texture`. Dropping `Surface` calls `surface.unconfigure()` before dropping `present`, panicking in `Arc::into_inner()` (`SwapchainAcquireSemaphore` still in use). | [gfx-rs/wgpu#9277](https://github.com/gfx-rs/wgpu/issues/9277) |
| **#6177** | `mem leak` | Opened Aug 28, 2024; Linux / NVIDIA. | Repeatedly creating/dropping `wgpu::Instance`, `Adapter`, `Device`, and `Queue` in a loop leaked RSS (150 MB → 500+ MB); triage attributed part of it to NVIDIA's `loadEGLExternalPlatform` / EGL init having no instance destruction function. | [gfx-rs/wgpu#6177](https://github.com/gfx-rs/wgpu/issues/6177) |
| **#8616** (dups `#7068`, `#6841`) & **#8799** | `Indirect validation fails to init on some GL platforms.` / `VALIDATION_INDIRECT_CALL causes device creation failure on GPUs lacking DYNAMIC_ARRAY_SIZE` | `#8616` closed in `v28.0.0` (`#8674`); `#8799` open (Dec 30, 2025; Oct 2026 comment on `wgpu 30.0.1` + NVIDIA `615.78.08`). | Shows a key `wgpu-core` diagnostic trap: internal pipeline compilation failure during `request_device` (`indirect_validation`) surfaces as `RequestDeviceError { inner: Core(Device(Lost)) }` / `"Parent device is lost"` even when no hardware GPU hang occurred. | [gfx-rs/wgpu#8616](https://github.com/gfx-rs/wgpu/issues/8616), [gfx-rs/wgpu#8799](https://github.com/gfx-rs/wgpu/issues/8799) |
| **#9958**, **#10160**, **#10301**, **#10307** | Trunk PRs for polling races, `Device::new` failure cleanup, pending mappings on device loss, and `BufferView` deadlock rules | Merged into trunk (`CHANGELOG.md`; `#10307` in `v31.0.0`, post-`29.0`). | `#9958` fixed a spurious assertion in `Device::maintain` when multiple threads race polling the same device; `#10160` fixed leaks/panics when `Device::new` fails; `#10301` fixed pending buffer mappings erroneously succeeding after device loss; `#10307` documents that holding `BufferView`/`BufferViewMut` across `Device::poll`, `Queue::submit`, or `Surface::configure` can deadlock on device loss. | [gfx-rs/wgpu CHANGELOG.md](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md) |
| **#11376** | `vulkan: add_signal_semaphore() / add_wait_semaphore() race ...` | Opened Dec 11, 2026 (`wgpu-hal` 30.0). | Documents a race/cleanup issue in `wgpu_hal::vulkan::Queue::add_signal_semaphore` / `add_wait_semaphore` when `DEVICE_LOST` or OOM occurs. | [gfx-rs/wgpu#11376](https://github.com/gfx-rs/wgpu/issues/11376) |
| **#2473** & **#4877** | `GPU hung on one of our command buffers (VK_ERROR_DEVICE_LOST)...` / `Compute pass submitted from a separate thread causes GPU hang or device lost` | `#2473` (2022); `#4877` open (Dec 14, 2023). | Multi-threaded `cargo test` execution on Linux triggers `vkResetCommandPool` / `vkDestroyBuffer` races and `VK_ERROR_DEVICE_LOST` (`#2473`); cross-thread compute pass submission can trigger GPU hang / `"Parent device is lost"` (`#4877`). | [gfx-rs/wgpu#2473](https://github.com/gfx-rs/wgpu/issues/2473), [gfx-rs/wgpu#4877](https://github.com/gfx-rs/wgpu/issues/4877) |

---

## Q2. NVIDIA Linux Driver 580-Series (`580.196.07`) Known Vulkan Issues

- **Direct hit on exact driver `580.196.07` for repeated `vkCreateDevice`/`vkDestroyDevice` cycles:**
  - [NVIDIA Developer Forums #391535](https://forums.developer.nvidia.com/t/vkcreatedevice-intermittently-hangs-indefinitely-or-returns-vk-error-device-lost-xid-32-580-196-07-gtx-1650/391535) (Dec 8, 2026): *"vkCreateDevice intermittently hangs indefinitely or returns VK_ERROR_DEVICE_LOST (Xid 32) - 580.196.07, GTX 1650"*.
  - A minimal C reproducer looping `VkInstance` + `VkDevice` create/destroy across 11,694 iterations on Ubuntu 24.04.3 / Linux 7.0 / **`580.196.07`** observed:
    - **48** `vkCreateDevice` failures returning **`VK_ERROR_DEVICE_LOST`** (with `NVRM: Xid 32` — PBDMA Error per [NVIDIA Xid Errors Docs](https://docs.nvidia.com/deploy/xid-errors/archive/contents.html)),
    - **29** `vkDestroyDevice` / `vkDestroyInstance` calls stalling >10 s,
    - **5** `vkCreateDevice` calls stalling 19–20 s,
    - **1** indefinite hang in `poll()` on `/dev/nvidia0` inside `libnvidia-glcore.so.580.196.07` (with **no Xid**).
  - Independent confirmation in the same thread (`olivier67`, Dec 11, 2026, GTX 1080 Ti, `580.196.07`) saw recurring ~0.6 s `/dev/nvidia0` `poll()` stalls; **rolling back to `580.178.04` dropped stalls from ~18 to 0 in 15 minutes**.
- **Userspace `VK_ERROR_DEVICE_LOST` on 580.x with NO kernel/dmesg Xid:**
  - [vkd3d-proton#2756](https://github.com/HansKristian-Work/vkd3d-proton/issues/2756) (Dec 16, 2025, Arch Linux, driver `580.105.08`) documents `VK_ERROR_DEVICE_LOST` with **zero kernel/dmesg Xid entries** under sustained Vulkan descriptor/view pressure — matching the observation that no explicit crash appears in the driver log.
- **`580.196.07` release context (Oct 21, 2026):**
  - [NVIDIA Driver 580.196.07](https://www.nvidia.com/en-us/drivers/details/281487/) / [R580 580.196.07 Release Notes](https://docs.nvidia.com/datacenter/tesla/tesla-release-notes-580-196-07/index.html) (and [R580 PDF](https://docs.nvidia.com/datacenter/tesla/pdf/NVIDIA_Data_Center_GPU_Driver_Release_Notes_580_v13.0.pdf)) mention fixing a Linux race between GPU event notification and subdevice teardown following a GSP RPC timeout and refactoring global-state lock walks (Data Center branch notes).
- **Format-specific (`rgba16float` storage / `depth24plus-stencil8`) on NVIDIA 580 Vulkan:**
  - No verified 580.x driver bug specifically tying `rgba16float` storage textures or `VK_FORMAT_D24_UNORM_S8_UINT` to `VK_ERROR_DEVICE_LOST` was found in public reports. General Vulkan guidance still favors `D32_SFLOAT_S8_UINT` over `D24_*` where portable and requires `VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT` barriers on packed depth-stencil images ([r/vulkan](https://www.reddit.com/r/vulkan/comments/1l6n502/gtx_1080_vulkan_tutorial_and_poor_depth_stencil/), [LunarG issue](https://vulkan.lunarg.com/issue/view/590d668266315145b77249e8)). (`gfx-rs/wgpu#4842` for `Rgba16Float` is a color-space issue, unrelated to device loss: [gfx-rs/wgpu#4842](https://github.com/gfx-rs/wgpu/issues/4842).)

---

## Q3. Recommended Application-Side Hygiene in `wgpu-rs` (wgpu 29+)

1. **One `wgpu::Instance` per process (and preferably one shared `Device` for sequential tests):**
   - Repeatedly creating and destroying `Instance`/`Device` inside one process triggers both the NVIDIA `580.196.07` `vkCreateDevice` hang/Xid-32 bug ([NVIDIA Forum #391535](https://forums.developer.nvidia.com/t/vkcreatedevice-intermittently-hangs-indefinitely-or-returns-vk-error-device-lost-xid-32-580-196-07-gtx-1650/391535)) and the NVIDIA EGL/driver RSS leak ([gfx-rs/wgpu#6177](https://github.com/gfx-rs/wgpu/issues/6177)).
2. **Thread ownership & exit-time join discipline (critical on NVIDIA Linux):**
   - Although `wgpu-core` types (`Instance`, `Adapter`, `Device`, `Queue`) implement `Send + Sync` on native (with concurrent `Device::maintain` polling races fixed in `#9958` on trunk, post-29), **never** let a background/worker thread drop the last `Arc` to `Device` or `Instance` while `main()` is exiting or panicking — join all worker threads explicitly before returning so `vkDestroyDevice` cannot race NVIDIA's `atexit()` destructors ([gfx-rs/wgpu#8365](https://github.com/gfx-rs/wgpu/issues/8365), [tangency-labs/solidcraft#26345](https://github.com/tangency-labs/solidcraft/issues/26345)).
3. **Explicit `device.poll(...)` drain before drop — with a lost-device guard:**
   - In `wgpu 28/29+`, drain queued work explicitly via `device.poll(wgpu::PollType::wait_indefinitely())` (or `PollType::Wait { submission_index, timeout }`) before dropping buffers/textures/devices ([gfx-rs/wgpu#9414](https://github.com/gfx-rs/wgpu/issues/9414), [wgpu Releases](https://github.com/gfx-rs/wgpu/releases)).
   - **Caveat:** Calling `device.poll(PollType::wait_indefinitely())` on an already-lost Vulkan device can hit `ContextWgpuCore::handle_error_fatal::<WaitIdleError>` and panic ([tangency-labs/solidcraft#27752](https://github.com/tangency-labs/solidcraft/issues/27752)); guard recovery/teardown paths against polling a known-lost device, and never hold `BufferView`/`BufferViewMut` across `Device::poll`, `Queue::submit`, or `Surface::configure` ([wgpu CHANGELOG.md `#10307`](https://github.com/gfx-rs/wgpu/blob/trunk/CHANGELOG.md)).

---

## Q4. Canonical Isolation Patterns for Rust GPU Test Suites

- **What `gfx-rs/wgpu`'s OWN CI does:**
  - `wgpu` mandates **`cargo-nextest`** (process-per-test) via `cargo xtask test` ([wgpu/docs/testing.md](https://github.com/gfx-rs/wgpu/blob/trunk/docs/testing.md), [wgpu/CLAUDE.md](https://github.com/gfx-rs/wgpu/blob/trunk/CLAUDE.md), [wgpu_test docs](https://wgpu.rs/doc/wgpu_test/index.html)).
  - `wgpu_test::isolation::OTHER_TEST_IN_PROGRESS_ERROR` **actively aborts the process** if two GPU tests run concurrently inside one binary ([wgpu_test::isolation](https://wgpu.rs/doc/wgpu_test/isolation/constant.OTHER_TEST_IN_PROGRESS_ERROR.html)):
    > *"TEST ISOLATION ERROR: wgpu's test harness requires that no more than one test is running per process. The best way to facilitate this is by using cargo-nextest which runs each test in its own process... Alternatively, you can run tests in single threaded mode (much slower). `cargo test -- --test-threads=1` Calling std::process::abort()..."*
- **Trade-offs across the three patterns:**
  1. **`cargo-nextest` (process-per-test):** Best general isolation against poisoned devices, validation-layer globals, and cross-test cascades ([nextest design](https://nexte.st/docs/design/why-process-per-test/)). **Two NVIDIA 580 caveats:** (a) every test still triggers a `vkCreateDevice`/`vkDestroyDevice` cycle, so high test counts on `580.196.07` can still hit [NVIDIA Forum #391535](https://forums.developer.nvidia.com/t/vkcreatedevice-intermittently-hangs-indefinitely-or-returns-vk-error-device-lost-xid-32-580-196-07-gtx-1650/391535); (b) as reported in [tangency-labs/solidcraft#26345](https://github.com/tangency-labs/solidcraft/issues/26345), switching to `cargo-nextest` exposes `#8365` exit-time `SIGSEGV`s unless every test joins worker threads holding `Device`/`Instance` before returning.
  2. **Single shared `Instance` + `Device` (`OnceLock` + `Mutex`) with `--test-threads=1`:** Eliminates repeated `vkCreateDevice`/`vkDestroyDevice` cycles (sidestepping `#391535` and `#6177`), **provided** every test calls `device.poll(PollType::wait_indefinitely())` and cleans up its resources; downside is that a genuine GPU hang in test *k* poisons tests *k+1..N*.
  3. **Per-test `Instance` + `Device` inside one `cargo test` binary (current setup):** Worst of both worlds — pays N `vkCreateDevice`/`vkDestroyDevice` cycles on `580.196.07`, leaks EGL state (`#6177`), and risks cross-test races unless serialized.

---

## Q5. Failure Classification & Minimal Repro Discriminator

| Root-Cause Class | Distinguishing Signal | Minimal Repro / Diagnostic Command |
| :--- | :--- | :--- |
| **NVIDIA `580.196.07` driver bug** | Fails only after *N* create/drop cycles (regardless of which WGSL test is last); passes alone; disappears after rolling back to `580.178.04`. | Run `dmesg -T \| grep -iE 'nvrm\|xid'`; run an *N*-iteration loop creating/dropping `wgpu::Instance` + `Device` with zero shaders; compare `580.196.07` vs `580.178.04`. |
| **Test-design / concurrency / teardown race** | Fails under default parallel `cargo test`, passes under `cargo test -- --test-threads=1` or `cargo nextest run`; reversing test order flips *which* test fails. | `cargo test -- --test-threads=1`, `cargo nextest run`, and reorder tests; verify no worker thread outlives test return (`#8365`). |
| **Async GPU hang from an earlier WGSL/format test** | Always fails in the test immediately following one specific earlier test, even when reordered. | Append `device.poll(wgpu::PollType::wait_indefinitely())` at the end of **every** test so the offending shader/format test fails directly, then bisect. |
| **`wgpu-core` / `wgpu-hal` / Vulkan validation defect** | Validation errors precede `"Parent device is lost"`, or `request_device` fails internal pipeline compilation (`#8616`/`#8799`). | Run with `RUST_LOG=wgpu_hal=trace,wgpu_core=debug` and `VK_INSTANCE_LAYERS=VK_LAYER_KHRONOS_validation` (and also test `WGPU_VALIDATION=0` to rule out validation-layer teardown races per `#8365`). |

---

## Unverified / Gaps
- Exact origin of the literal string `"create_context failed (-5)"`: not present in `gfx-rs/wgpu` upstream; verify in your local crate whether `-5` is a custom error enum or a forwarded `VK_ERROR_MEMORY_MAP_FAILED`.
- Direct RTX 4070 SUPER reproduction of [NVIDIA Forum #391535](https://forums.developer.nvidia.com/t/vkcreatedevice-intermittently-hangs-indefinitely-or-returns-vk-error-device-lost-xid-32-580-196-07-gtx-1650/391535) (confirmed on `580.196.07` on GTX 1650 and GTX 1080 Ti; RTX 4070 SUPER was not explicitly tested in that thread).
- No public `bevy`, `burn`, `cubecl`, or `candle` GitHub issue specifically matching `"Parent device is lost"` inside a single `cargo test` binary on NVIDIA Linux 580 was indexed.

---

## Summary
- **Most likely cause of OUR symptom:** Repeated `wgpu::Instance`/`Device` create-and-drop cycles inside one `cargo test` process hitting the **NVIDIA Linux `580.196.07` Vulkan `vkCreateDevice`/teardown bug** ([NVIDIA Forum #391535](https://forums.developer.nvidia.com/t/vkcreatedevice-intermittently-hangs-indefinitely-or-returns-vk-error-device-lost-xid-32-580-196-07-gtx-1650/391535), which can surface without an Xid—also seen in [vkd3d-proton#2756](https://github.com/HansKristian-Work/vkd3d-proton/issues/2756)) or an unpolled cross-test teardown race; separately audit the `-5` code in your wrapper since `VkResult -5` is `VK_ERROR_MEMORY_MAP_FAILED`, not `VK_ERROR_DEVICE_LOST` (`-4`).
- **Safest fix:** Stop creating a fresh `Instance`+`Device` per test in one process — run with **`cargo nextest run`** (joining all worker threads before test return to avoid `#8365`) or serialize on a **single shared `Instance`+`Device`** (`--test-threads=1` + explicit `device.poll(PollType::wait_indefinitely())` per test), and if `580.196.07` still flakes under `nextest`, roll back to **`580.178.04`**.
- **Upstream issue to subscribe to:** [gfx-rs/wgpu#8365](https://github.com/gfx-rs/wgpu/issues/8365) (NVIDIA + Linux + Vulkan teardown/exit segfaults & deadlocks) and [NVIDIA Developer Forums #391535](https://forums.developer.nvidia.com/t/vkcreatedevice-intermittently-hangs-indefinitely-or-returns-vk-error-device-lost-xid-32-580-196-07-gtx-1650/391535) (`580.196.07` `vkCreateDevice` hangs / `VK_ERROR_DEVICE_LOST`).
