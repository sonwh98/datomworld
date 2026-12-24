# Post-U7 wgpu 31.0.1 rebase

Rebased feat/wgpu-upgrade-prep from d0aa6ad72 onto local master e67feaf11.
Both commits survived as b01b89a80 and 375c84fb0. The earlier findings
describe the pre-U7 tree. Master was unchanged.

## Seven conflicts under native/jolt-wgpu

| Path | Resolution |
| --- | --- |
| README.md | Kept U7's regression targets and documented the two v1 feature words without restoring retired ABI text. |
| src/batch.rs | Kept the context include and U7 tables. Map WebGPU flags by name, mask retired native bits 44/45 and reject them on input. |
| src/context.rs | Kept U7's context definition, moved the staging rejection test hook here and removed obsolete unknown-acceptance isolation state. |
| src/batch/execute.rs | Kept deleted. Applied the executor migration to its surviving implementation in replay.rs. |
| src/replay.rs | Kept U7 batch replay. Native None refuses before commit, Some preserves acceptance and reports any subsequent error. Ported queue presentation, fallible staging, optional vertex layouts, descriptors and feature-dependent pitch. |
| src/legacy.rs | Kept deleted. Dropped the legacy texture descriptor change. |
| src/surface.rs | Discarded retired presentation code. Kept color space, format capabilities and alpha policy coverage. |

Cargo.toml and lib.rs merged cleanly. Kept U7 build.rs unchanged.
The default dylib showed eight exported text symbols in nm -gU, all batch ABI.

## Gates on Apple M1 Pro, Metal

- `cargo build --locked` finished dev in 2.63s after removing the stale isolated field caught by the initial build.
- `cargo test --locked --all-features --no-fail-fast -- --nocapture` passed 94 executions, 0 failed, 0 ignored, including repeated shim tests. Library 18, capability matrix 36, lifecycle 19, headless readback 19, shared mesh 1, plane media 1. Both binary harnesses had zero tests and were run separately. Feature positions, nonaliasing and rejection without watermark or readback passed. Both batch plane checks reported NV12 and P010 max delta 0.
- `jolt -Srepro -M:jolt:jolt-test test/dao/nao/wgpu_batch_check.jolt` exited 0 with JOLT_WGPU_BATCH_LIBRARY pointing to this worktree's target/debug/libjolt_wgpu.dylib under native/jolt-wgpu. Initial loader failure resolved by copying the sibling datomworld build of libjolt_crypto.dylib into the local build directory. P3U2_JOLT_CHECK emitted 32 events including 9 dispatched, 9 submitted, 9 completed, 2 readback-ready, 1 presented, 1 ready and 1 closed.
- `cargo run --locked --bin android-gpu-probe` on macOS printed `render=PASS size=64x64 rgba=[255,0,0,255] bytes=16384 checksum_fnv1a64=79d66447807a4325`. No Android hardware run.
- `node demo/p1_mac.mjs --frames 6` verified 12/12 WGSL hashes and printed `DEMO_P1_MAC frames=6 presented=6 skipped=0 bright=95294 pixel=PASS`.
