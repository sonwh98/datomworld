Completed-GMT: 2026-12-20 04:14:23 GMT
Completed-Local: 2026-12-20 11:14:23 +07 (Indochina Time)
Coding-Agent: qwen
Model: qwen4-max

# Findings: wgpu facade pin flip 29.0.0 → 29.0.4 — STAGED, GPU gate BLOCKED by session sandbox; NO commit, NO push

## Verdict

The approved pin flip is applied to `Cargo.toml`, `Cargo.lock` (facade-only, checksum
web-verified) and the v11 design note. The full suite **compiles** under the flipped
facade and **all 80 non-GPU executions pass**; **all 57 GPU-dependent executions fail
with the identical environmental "metal found no adapters" error** — the only shell
lane available to this session (codex adapter) runs under macOS Seatbelt
`workspace-write` (no network, no IOKit/GPU). The required **137/0 Metal gate DID NOT
RUN green**. Per the dispatch's condition, nothing was committed or pushed. The three
modified files sit uncommitted in the worktree, ready for a full-access lane to
verify and land (copy-pasteable commands below).

## Research basis (citation)

- `collab/dao-postgraphics/1797721400000-researcher-wgpu-pin.gemini-4-neon-medium.findings.md`
  — found in the **main tree** `/Users/sto/workspace/datomworld` (not present in this
  worktree). Verdict: **SAFE — APPROVE**. Facade delta 29.0.0→29.0.4 strictly additive
  (`wgpu::TextureChannel` re-export, #9349); core/hal/types/naga already 29.0.4 in the
  lock; only `wgpu-core 29.0.2` was yanked, no facade version yanked; no Metal-fence /
  presentation / readback / command-encoding regressions in 29.0.1–29.0.4.
- Independent crates.io API cross-check this session (`/api/v1/crates/wgpu/29.0.4`):
  checksum `76e8840e1ba2881d4cbb18d2147627a56af426ff064c0401eb0c8410c6325d07`,
  `yanked: false`, MSRV 1.87.0. Matches the lock entry cargo wrote.

## Changes staged (UNCOMMITTED) — worktree `datomworld-p3-pin294`, branch `feat/p3-wgpu-pin-294`, base `30add1aac`

1. `native/jolt-wgpu/Cargo.toml`: `wgpu = "=29.0.0"` → `wgpu = "=29.0.4"`.
2. `native/jolt-wgpu/Cargo.lock` — facade-only diff (verbatim from `git diff`):

```diff
@@ -916,9 +916,9 @@ dependencies = [
 
 [[package]]
 name = "wgpu"
-version = "29.0.0"
+version = "29.0.4"
 source = "registry+https://github.com/rust-lang/crates.io-index"
-checksum = "78f9f386699b1fb8b8a05bfe82169b24d151f05702d2905a0bf93bc454fcc825"
+checksum = "76e8840e1ba2881d4cbb18d2147627a56af426ff064c0401eb0c8410c6325d07"
 dependencies = [
 "arrayvec",
 "bitflags",
```

   Dependency list unchanged; all nine 29.0.x entries (naga family, wgpu, wgpu-core,
   wgpu-hal, wgpu-types) now aligned at 29.0.4. Independently re-read and confirmed.
3. `docs/design/dao.postgraphics.v11.md:427` — the pin was stated there; updated to
   `wgpu = "=29.0.4"` (one-string change, nothing else touched).

Other design docs (`dao.postgraphics.wgpu.md`, `dao.nao.wgpu.md`,
`dao.postgraphics.v5.md`) carry historical `29.0.0` references — **untouched**, outside
the dispatch's named scope.

## Execution evidence (codex lane; cargo 1.100.1 / rustc 1.100.1; clojure `/opt/homebrew/bin/clojure`)

- **Fixture exporter**: `clojure -M test/dao/postgraphics/p3_plane_probe.clj` → rc 0,
  `Exported 13 SDR frames to target/p3-plane-media`.
- **cargo update**: online `cargo update --manifest-path native/jolt-wgpu/Cargo.toml -p wgpu --precise 29.0.4`
  → rc 101, `Could not resolve host: index.crates.io` (sandbox network restriction).
  Approved `--offline` retry → rc 0, `Updating wgpu v29.0.0 -> v29.0.4`
  (`wgpu-29.0.4.crate` was already in `~/.cargo/registry/cache/index.crates.io-1949cf8c6b5b557f/`).
- **Gate command** `cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback`:
  rc 101; compilation of ALL targets succeeded; lib failed 15/7 and cargo fail-fast stopped.
- **Diagnostic sweep** (same command + `--no-fail-fast`, read-only, no file changes):
  rc 101, **80 passed / 57 failed / 0 ignored — 137 total**, per target in cargo order:

| Target | Passed | Failed | Baseline total |
|---|---:|---:|---:|
| lib (jolt-wgpu) | 15 | 7 | 22 |
| android-gpu-probe | 0 | 0 | 0 |
| p1-shaders-mac-demo | 0 | 0 | 0 |
| win32-wgpu-demo | 15 | 7 | 22 |
| batch_abi_capability_matrix | 20 | 20 | 40 |
| batch_abi_lifecycle | 15 | 8 | 23 |
| p1_shared_mesh | 0 | 1 | 1 |
| p3_plane_media | 0 | 1 | 1 |
| w0a_capability_matrix | 15 | 13 | 28 |

  **Suite shape matches the U2/chain11 green baseline exactly (22,0,0,22,40,23,1,1,28).**
- **Failure classification: 57/57 environmental, 0 other-cause.** Five message variants,
  all Metal adapter discovery: open assertion `-7` "metal found no adapters" (35), ABI
  open `-7` (14), direct `NotFound { active_backends: METAL … no_adapter_backends: METAL }`
  (2: `shared_mesh_matches_cpu_samples`, `sdr_planes_against_cpu_oracle`), `create_context -3`
  no-adapter (6). `p3_plane_media` failed on adapter NotFound, **not** missing fixtures.
- All 20 distinct pure-logic tests pass (80 executions incl. shim re-runs in the four
  probe binaries): context/vertex-input, events categories + watermark + loss-saturation,
  replay structural corpus, state tests, surface handle-validation suite, and the five
  GPU-free ABI tests (malformed-batch refusal, thread-local diagnostics, fact-queue
  saturation, short-output, version-before-context).

## Blocker diagnosis (why the gate could not run here)

- This qwen session has **no shell**: `run_shell_command` and `monitor` are turned off
  session-wide (subagents included); `claude-code` adapter not installed
  (`spawn claude-agent-acp ENOENT`); `general-purpose` subagent reported NO SHELL AVAILABLE.
- The qwen-code codex adapter derives the codex sandbox from the **session approval mode**
  (`chunks/codex-subagent-executor-*.js`: `auto-edit → workspace-write`, `yolo → danger-full-access`).
  This session is `auto-edit`. Codex quoted its policy verbatim: "`sandbox_mode` is
  `workspace-write` … Network access is restricted. Approval policy is currently never."
- macOS Seatbelt `workspace-write` denies the IOKit access Metal device enumeration needs →
  zero adapters on an M1 Pro that ran 137/0 in the U0/U2/U4 full-access lanes. The DNS
  failure is the same sandbox's network denial.
- **Not a pin regression**: adapter enumeration lives in `wgpu-hal`, already 29.0.4 before
  the flip; the facade delta adds only a re-export. Nevertheless GPU behavior under the
  flipped facade is **UNVERIFIED** — the 80/57 split is environmental evidence, not a green
  gate, and the gate is not waived.
- Timing note: first codex attempt (~03:17 GMT) failed on the usage limit recorded in the
  gate tracker (reset 11:06 +07); a scheduled wakeup retried at 04:08 GMT and executed.

## Handback — copy-pasteable for a FULL-ACCESS lane on darkstar (orchestrator terminal, or a yolo/full-access session)

```bash
cd /Users/sto/workspace/datomworld-p3-pin294
export PATH="$HOME/.cargo/bin:/opt/homebrew/bin:$PATH"
clojure -M test/dao/postgraphics/p3_plane_probe.clj   # fixtures; already present in target/p3-plane-media
cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback
# expect rc 0 and cargo-order counts 22,0,0,22,40,23,1,1,28 (137 passed / 0 failed)
# Cargo.lock is ALREADY updated (offline); no cargo update needed. If re-run online,
# expect the same facade-only diff, checksum 76e8840e1ba2881d4cbb18d2147627a56af426ff064c0401eb0c8410c6325d07.
git add native/jolt-wgpu/Cargo.toml native/jolt-wgpu/Cargo.lock docs/design/dao.postgraphics.v11.md
git commit -m "feat(p3): flip wgpu facade pin to 29.0.4 (web-verified)"
git push origin feat/p3-wgpu-pin-294
```

Alternatively re-dispatch this brief in a full-access session: the codex adapter then maps
to `danger-full-access` and the same delegation runs the gate directly.

## Honest limits

- The 137/0 Metal gate was **not** achieved in this session; **no commit, no push, no master ops**.
- shiva Vulkan / kraken WARP legs were not in this brief's scope (Metal was the named gate) and were not run.
- No test or source file was modified; the only worktree changes are the three staged files above.
- This findings file is deliberately left uncommitted (orchestrator's collab custody).
