Completed-GMT: 2026-12-27 17:53:16 GMT  
Completed-Local: 2026-12-28 00:53:16 Asia/Ho_Chi_Minh  
Coding-Agent: codex  
Session-ID: 01a2b89a-a26b-7f71-8376-3e49eee1958f

Retired the 32-byte window descriptor and removed the normalization buffer. All platform parsers now read the canonical 40-byte version-2 descriptor directly. Batch attach accepts 8 bytes for headless surfaces or 48 bytes for windows, rejects the retired payload with `-7`, and checks that the inner slot matches the batch header.

Migrated SDL3, the iOS and Android demos, and the Android relay. The caller sweep found no remaining producers of the retired format. The mobile demos were not run on devices.

Removed `native/jolt-wgpu/target/codex-review-cargo-test.log`. The five pre-existing `collab/general` task records are listed in the status output below.

### Foreground verification

`cargo test --manifest-path native/jolt-wgpu/Cargo.toml` exited 0 with Metal access.

```text
   Compiling jolt-wgpu v0.1.0 (/Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu)
    Finished `test` profile [unoptimized + debuginfo] target(s) in 0.91s
     Running unittests src/lib.rs (native/jolt-wgpu/target/debug/build/jolt-wgpu/e1b0eba64a340d89/out/jolt_wgpu-e1b0eba64a340d89)

running 21 tests
test batch::ffi_tests::full_feature_words_and_nonaliasing ... ok
test batch::ffi_tests::v1_feature_positions_survive_wgpu_31 ... ok
test batch::ffi_tests::loss_fences_submit_and_is_delivered ... ok
test events::category_tests::async_error_categories ... ok
test surface::tests::acquisition_refusals_without_display ... ok
test surface::tests::android_and_uikit_handle_validation_without_display ... ok
test surface::tests::appkit_handle_validation_without_display ... ok
test surface::tests::layout2_inherit_only_alpha_returns_minus_8 ... ok
test surface::tests::linux_xlib_and_wayland_handles ... ok
test surface::tests::metal_transparency_requires_premultiplied_support ... ok
test surface::tests::opaque_unorm_configuration_without_display ... ok
test surface::tests::win32_handle_validation_without_display ... ok
test surface::tests::win32_handle_width ... ok
test surface::tests::window_descriptor_validates_version_size_alpha_slot_and_reserved_bytes ... ok
test batch::ffi_tests::upload_only_and_failed_tail_are_transactional ... ok
test batch::ffi_tests::present_failure_follows_acceptance ... ok
test batch::ffi_tests::rejected_submission_leaves_no_watermark_or_readback ... ok
test batch::ffi_tests::panic_and_busy_are_bounded_statuses ... ok
test batch::ffi_tests::capacity_stalls_until_facts_are_drained ... ok
test batch::ffi_tests::window_attachment_rejects_retired_descriptors_and_mismatched_slots ... ok
test batch::ffi_tests::dispatch_prefix_short_output_and_reopen ... ok

test result: ok. 21 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.20s

     Running unittests probes/android/main.rs (native/jolt-wgpu/target/debug/build/jolt-wgpu/cb76898ba6115fdf/out/android_gpu_probe-cb76898ba6115fdf)

running 0 tests

test result: ok. 0 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.00s

     Running unittests probes/p1_mac_demo.rs (native/jolt-wgpu/target/debug/build/jolt-wgpu/b321918e42bb629a/out/p1_shaders_mac_demo-b321918e42bb629a)

running 0 tests

test result: ok. 0 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.00s
```

`cargo check --manifest-path native/jolt-wgpu/Cargo.toml --all-targets` exited 0.

```text
    Checking jolt-wgpu v0.1.0 (/Users/sto/workspace/datomworld-codex-review-fixes/native/jolt-wgpu)
    Finished `dev` profile [unoptimized + debuginfo] target(s) in 0.32s
```

The additional `--all-targets --features test-readback` check also exited 0, covering the feature-gated probes.

`clojure -M:test -n dao.stream.flow-test -n dao.stream.forward-test -n dao.stream.pipe-test` exited 0.

```text
Loading initial Timbre config from: :default

Running tests in #{"test"}

Testing dao.stream.flow-test

Testing dao.stream.forward-test

Testing dao.stream.pipe-test

Ran 75 tests containing 779 assertions.
0 failures, 0 errors.
```

`git diff --check` exited 0 with no output. `git status --short` exited 0.

```text
 M demo/earth_moon_android.jolt
 M demo/earth_moon_ios.jolt
 M docs/design/dao.postgraphics.wgpu.md
 M native/jolt-wgpu/src/batch.rs
 M native/jolt-wgpu/src/batch/ffi_tests.rs
 M native/jolt-wgpu/src/lib.rs
 M native/jolt-wgpu/src/surface.rs
 M src/cljc/dao/stream/flow.cljc
 M src/cljc/dao/stream/forward.cljc
 M src/jolt/dao/sdl3/sdl3.jolt
 M test/dao/stream/flow_test.cljc
 M test/dao/stream/forward_test.cljc
 M tools/earth-moon-launcher-app/native/host_shim.c
?? collab/general/1798393451000-engineer-codex-review-fixes.gpt-6.2-sol.findings.md
?? collab/general/1798393451000-engineer-codex-review-fixes.gpt-6.2-sol.stdout.log
?? collab/general/1798393451000-engineer-codex-review-fixes.prompt.md
?? collab/general/1798393734000-engineer-codex-review-fixes-r2.gpt-6.2-sol.stdout.log
?? collab/general/1798393734000-engineer-codex-review-fixes-r2.prompt.md
```
