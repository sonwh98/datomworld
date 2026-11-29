Created-GMT: 2026-11-28 18:40:00 GMT
Created-Local: 2026-11-29 01:40:00 +07
Coding-Agent: codex
Session-ID: pending (capture thread.started)
# Task: W0a scaffold — native/jolt-wgpu crate, 18-symbol ABI, headless readback probe

Role: Rust systems engineer (native/jolt-wgpu crate, W0a pre-freeze capability spike)

Implementers:
- Model: gpt-6.1-sol | Assigned: 2026-11-29 01:40 +07 | Status: active | Rationale: authored the r4 ABI spec; W0a scaffold runs parallel to the CLJC P0 slice (disjoint files)

## Working directory

Work EXCLUSIVELY in the git worktree `/Users/sto/workspace/datomworld-pt-w0a` (detached at
f01ca034). Rust toolchain is installed: `cargo 1.100.1` (at ~/.cargo/bin, PATH via
`source ~/.cargo/env`). SDL3 3.4.20 is installed via Homebrew (not needed for this slice —
headless only).

## Scope (r4 §4 + §9-W0a, SCAFFOLD SUBSET — files you may create/edit)

- `native/jolt-wgpu/**` (NEW: Cargo.toml, src/, exports.darwin, Cargo.lock committed)
- `bb.edn`: add ONLY `build:jolt-wgpu` and `probe:jolt-wgpu` tasks (do not touch other tasks)
- `native/jolt-wgpu/probes/` cargo tests (headless, no Scheme)
- If `bb build:jolt-wgpu` needs a helper script, `tools/jolt-wgpu-build.sh` (NEW) is allowed.

Do NOT touch: src/cljc, src/jolt, src/dev, deps.edn (the Chez `wgpu.jolt` binding and layout
gate are the NEXT slice, not this one).

## Required now (the scaffold subset of the W0a gate)

1. **Crate**: name `jolt-wgpu`, crate-type `["staticlib", "cdylib"]`, `wgpu = "=29.0.0"`,
   `raw-window-handle = "0.6"`, `pollster = "0.4"`, edition 2024, committed Cargo.lock.
2. **The 18 symbols** per r4 §4.2 (exact names/signatures — read the design table): all
   `extern "C"`, all wrapped in `std::panic::catch_unwind` (panic -> `-99` + message in the
   process-scoped `last_error` buffer per the design's `jolt_wgpu_last_error(buf, cap)` —
   process-scoped, NOT ctx-scoped), `jolt_wgpu_layout_version` returns 1.
   For THIS slice the creation/submit paths may be implemented MINIMALLY (device/queue/surface
   creation, pipeline creation from WGSL+cfg bytes, buffer/texture creation + write-buffer/
   write-texture, bind groups, submit-frame with the cmd decoder executing ordered pass
   segments -> wgpu render passes, poll draining to the packed record buffer, destroy paths,
   attach_surface incl. SURF_HEADLESS, query_capabilities with the 37-byte v1 blob).
   Realistically you may stub the two-phase validator to structure-only checks for now
   (Phase-2 semantic checks are a follow-up slice) — but `-7` on malformed EOF/nesting and
   unknown opcodes must work.
3. **Headless readback probe (cargo test)** `probes/headless_readback.rs`: SURF_HEADLESS
   attach -> create pipeline (solid-2d minimal WGSL embedded) -> clear to color A -> draw one
   triangle of color B -> readback (feature-gated `jolt_wgpu_test_readback`) -> assert center
   pixel == B ±1/255 and corner == A ±1/255. Must pass on macOS Metal headless via
   `cargo test -p jolt-wgpu`.
4. **exports.darwin** listing exactly the 18 symbols; `bb build:jolt-wgpu` builds the cdylib
   into `build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib` and `bb probe:jolt-wgpu` runs
   the cargo probe + verifies exported symbol count (e.g. via `nm -gU` on the dylib).

## Acceptance gates (report exact commands + outcomes)

- `cargo build --release` (and `cargo test -p jolt-wgpu`) pass; the headless readback test
  asserts within ±1/255.
- `bb build:jolt-wgpu` produces the dylib; `bb probe:jolt-wgpu` green.
- `nm -gU` on the dylib shows exactly the 18 `jolt_wgpu_*` symbols (plus Rust runtime symbols
  if statically unavoidable — report the exact count and list).
- cargo test also covers: layout_version==1, last_error readable WITHOUT a context after a
  failed create_context, `-99` on an injected panic (feature-gated test), unknown opcode -> `-7`
  with zero submission.

FOREGROUND only, explicit timeouts on every cargo/bb invocation. If wgpu 29 needs a newer
Xcode/SDK than this machine has, capture the exact error and STOP that sub-task (report it) —
do not upgrade system toolchains.

Begin the final response exactly with:
Completed-GMT: <YYYY-MM-DD HH:MM:SS GMT>
Completed-Local: <YYYY-MM-DD HH:MM:SS local-timezone-name>
