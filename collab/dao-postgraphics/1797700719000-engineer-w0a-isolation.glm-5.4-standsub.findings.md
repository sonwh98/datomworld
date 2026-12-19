Completed-GMT: 2026-12-19 17:56:13 GMT
Completed-Local: 2026-12-20 00:56:13 +0700
Coding-Agent: glm-5.4-startplan-subagent
Model: GLM-5.4 (account:zai-start-plan/GLM-5.4)
Session-ID: sess_0c940a75-f6ac-4747-969b-6a42d3975ca0
Brief: `collab/dao-postgraphics/1797700719000-engineer-w0a-isolation-r2.prompt.md` (R2 addendum) over `1797698730000-engineer-w0a-isolation.prompt.md`
Status: COMPLETED — acceptance met on both hosts; branch pushed; no master ops.

# w0a capability-matrix probe isolation fix — findings

## Verdict

`fix/w0a-probe-isolation` @ `b107709dc` (parent = origin/master `b155a059e`), pushed to origin.
One file: `native/jolt-wgpu/probes/w0a_capability_matrix.rs` (+235 / −99). `src/` untouched.

| Gate | Result |
|---|---|
| shiva full suite, run 1 | rc=0 — 15/0, 0/0, 0/0, 15/0, 1/0, **21/0** |
| shiva full suite, run 2 | rc=0 — 15/0, 0/0, 0/0, 15/0, 1/0, **21/0** |
| shiva w0a binary, extended loop | **60 / 60 green** (pre-fix: 14 / 40 red) |
| jupiter full suite (software path) | rc=0 — 15/0, 0/0, 0/0, 15/0, 1/0, **21/0** |
| jupiter w0a binary, loop | 20 / 20 green |
| local macOS Metal, w0a binary | 21/0, 32 / 32 across loops |

## 1. Pre-fix evidence

### 1.1 The mandated `dmesg` command is a false negative on shiva

`kernel.dmesg_restrict = 1`. For user `sto`:

```
$ dmesg -T | grep -iE "nvrm|xid"
dmesg: read kernel buffer failed: Operation not permitted      (exit 1, empty output)
```

An empty result here means nothing. The kernel journal is readable and carries the same
messages, persisted across boots, so `journalctl -k` was used instead.

### 1.2 Xid 32 IS present pre-fix — on the current boot, at the minute of the failing run

```
Dec 19 08:34:39.663962 shiva kernel: NVRM: GPU at PCI:0000:42:00: GPU-bf7fee30-2014-ec81-5d19-c8830bd38119
Dec 19 08:34:39.664103 shiva kernel: NVRM: Xid (PCI:0000:42:00): 32, pid=1847789, name=w0a_depth_textu, channel 0x00000016 intr0 00040000
Dec 19 08:34:39.665936 shiva kernel: NVRM: Xid (PCI:0000:42:00): 32, pid=1847789, name=w0a_depth_textu, channel 0x00000016 intr0 00040000
```

`~/ci/logs/gpu-recheck/run.log` was written Dec 19 08:34 local (EST) and ends:

```
thread 'w0a_hdr_format_matrix' (1847808) panicked at probes/w0a_capability_matrix.rs:204:5:
create_context failed (-5): Parent device is lost
test result: FAILED. 20 passed; 1 failed; 0 ignored; 0 measured; 0 filtered out; finished in 1.59s
```

Xid lines per boot: boots −4…−1 have 0; boot 0 (Dec 17 11:16 EST →) has these. The addendum's
condition is met, so the defect is attributed partly to the driver and the tests tolerate it.

### 1.3 The brief's premise needed correcting

Two things in the ledger row do not hold once measured:

- **Not thread interleaving between the w0a tests.** All six already serialized on a `SERIAL`
  mutex. The 15 `shim::*` tests in the same binary never create a context.
- **Not hdr-specific.** I ran the pre-fix binary 40× on shiva (default threads, same binary as
  the failing run — `native/jolt-wgpu` is byte-identical at `86d85ee0`, `2c69b5385`, `b155a059e`):

  | Outcome | Runs | Kernel Xid during the run |
  |---|---|---|
  | pass 21/0 | 26 | 0 |
  | FAIL | **14 (35%)** | **14** |

  Failing test histogram: `w0a_storage_buffer_lights_gt8` ×10, `hdr_format_matrix` +
  `storage_buffer_lights_gt8` ×2, `non_srgb_unorm_blending` ×1, `hdr_format_matrix` ×1.
  No run failed in the 1st–3rd device lifecycle. First failure landed on lifecycle #4 (hdr's
  default context) in 3 runs, #7 (`non_srgb`) in 1, #8 (`storage`) in 10. Whichever test created
  its device latest lost.

  Xid types across those 40 runs: 32 ×26 lines, plus Xid 13 (`Graphics Exception:
  ILLEGAL_OPCODE`, `Class 0000c997`, a compute class), Xid 31 (`MMU Fault: ENGINE GRAPHICS
  HUBCLIENT_SCC faulted @ 0x0_00001000`), Xid 11. One run took **38.43 s** (median 2.00 s) —
  the vkCreateDevice/vkDestroyDevice stall reported for 580.196.07.

- The Xid line's `name=` is **not** the faulting thread. It reads `w0a_depth_textu` when the
  storage test is the one failing, and `w0a_disjoint_mi` in another run. It is stale owner
  metadata for the channel; do not attribute by it.

### 1.4 Root cause

NVIDIA 580.196.07 intermittently faults `vkCreateDevice` itself once a process already holds a
GPU device (NVIDIA forum #391535; gfx-rs/wgpu#8365). The probe paid 8 device lifecycles per run
(six tests, hdr builds three), each destroyed, so the exposure was high and a run went red 35% of
the time. This is a driver defect that the probe's per-test-device shape was triggering.

## 2. Chosen approach and why

The R2 addendum mandates the shared-Instance shape, and that is what shipped — mapped onto how
this probe actually talks to wgpu. The tests go through the C ABI; `jolt_wgpu_create_context`
builds the `wgpu::Instance` inline (`src/context.rs:197`), and `src/` is out of scope, so the
unit that can be shared is an **ABI context**, which is exactly one Instance + Device + Queue.

- **One ABI context per feature set for the whole binary**, in `OnceLock<Mutex<Vec<Shared>>>`,
  created on first use, never destroyed. The default set serves all six tests; hdr's
  `FLOAT32_BLENDABLE` and `FLOAT32_FILTERABLE` phases own one each, because `required_features`
  is fixed per `wgpu::Device` — one literal Device cannot serve all three phases without
  changing what the test verifies. Net: 3 creations and 0 destroys per run (was 8 and 8).
- **Whole-test lease** (`Gpu::lock()`) harness-forces serialization whatever `--test-threads`
  says. No `harness = false`, no Cargo.toml change.
- **Each test ends with an idle drain, release of exactly its own resource IDs (count asserted),
  and a second drain**, so the next holder inherits an event-clean context. A holder that
  panics leaves the context flagged; the next lease absorbs its leftovers rather than cascade.
- **Driver tolerance** (required by "tests must tolerate it"): a lost parent device at creation
  is retried on a fresh Instance, up to 3× with backoff, each logged as `W0A_NOTE`. A context
  whose device died under a failed holder is replaced so later tests still get a device.

Where this differs from the letter of the addendum, and why:

| Addendum says | Shipped | Reason |
|---|---|---|
| single shared Instance+Device+Queue | one per feature set (3) | `required_features` is per-Device; hdr verifies three feature configurations |
| `device.poll(PollType::WaitInDefinitely)` | `jolt_wgpu_poll(ctx, wait=1)`, the ABI's `PollType::Wait` capped at 30 s | the `wgpu::Device` is private to the shim; a bounded wait also cannot hang CI on the reported driver stall |
| join device-holding threads | nothing to join | neither probe nor shim spawns a thread; the Device is owned by the shim's process-scoped registry, so no test thread ever drops one (the #8365 exit race cannot arise) |

## 3. Verification

### 3.1 shiva (RTX 4070 SUPER) — mandated command, twice, in tmux with a login shell

```
$ nvidia-smi --query-gpu=name,driver_version
NVIDIA GeForce RTX 4070 SUPER, 580.196.07
HEAD=b107709dce9bc04e5290d712d2b8067c8cbc35c7  rustc 1.95.0 | cargo 1.95.0

cargo test --manifest-path native/jolt-wgpu/Cargo.toml --locked --features test-readback,test-panic
run=1 rc=0 | 15 passed; 0 failed | 0 passed | 0 passed | 15 passed; 0 failed | 1 passed; 0 failed | 21 passed; 0 failed (0.84s) | kernel NVRM lines during run: 0
run=2 rc=0 | 15 passed; 0 failed | 0 passed | 0 passed | 15 passed; 0 failed | 1 passed; 0 failed | 21 passed; 0 failed (0.66s) | kernel NVRM lines during run: 0
```

Run 1: 17:50:03Z → 17:50:29Z incl. a 23.75 s fresh build. Run 2: 17:50:29Z → 17:50:30Z.

The w0a binary's 21: all 15 `shim::*` plus `w0a_depth_texture_sampling`,
`w0a_disjoint_mip_same_texture_passes`, `w0a_dynamic_uniform_offsets_two_draws`,
`w0a_hdr_format_matrix`, `w0a_non_srgb_unorm_blending`, `w0a_storage_buffer_lights_gt8` — all ok.

### 3.2 shiva — why two green runs are not the evidence

At a 35% base rate, two passes happen by luck 42% of the time. I ran the built w0a binary 60×
with `--nocapture` so retries would be visible:

```
runs=60 nonzero_rc=0 with_failures=0
headless-adapter lines per run: 3 (60 of 60 runs; 180 total, all "NVIDIA GeForce RTX 4070 SUPER (Vulkan)")
W0A_CHECK pass markers for the 6 GPU probes: 6 per run
```

**Run 6 shows the driver fault is still there and the tolerance is what absorbs it:**

```
1797702688.640955 shiva kernel: NVRM: Xid (PCI:0000:42:00): 32, pid=1975997, name=w0a_depth_textu, channel 0x0000001c intr0 00040000
W0A_NOTE {"event":"create_context_device_lost","features":0x2000,"retry":1/3}
test w0a_hdr_format_matrix ... ok
test result: ok. 21 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 1.02s
```

`0x2000` is `FLOAT32_BLENDABLE` — the 2nd device creation of that process. Without the retry
this run is red. So honestly: the shared shape cuts the fault rate roughly 8× per creation
(14 faults in 320 pre-fix lifecycles → 1 in ~180 post-fix creations) and removes the teardown
races, but it does not eliminate the driver bug. The suite is green because a red run now needs
four consecutive device-lost failures at one creation.

### 3.3 jupiter (no GPU) — software path, once

```
HEAD=b107709dc  rustc 1.100.1 | cargo 1.100.1   (nvidia-smi: command not found)
run=1 rc=0 | 15/0 | 0/0 | 0/0 | 15/0 | 1/0 | 21/0 (0.38s)
headless adapter: llvmpipe (LLVM 20.1.2, 256 bits) (Vulkan)   ×3 per run
loop: runs=20 nonzero_rc=0 with_failures=0
```

All six `W0A_CHECK` markers pass; hdr reports `"float32_blendable":"enabled_and_verified",
"float32_filterable":"enabled_and_verified"`. Existing 21/0 software path intact.

### 3.4 Local (macOS, Metal), as a pre-ship sanity check

21/0; 32/32 across loops; `headless adapter: Apple M1 Pro (Metal)` ×3 per run; no retries.
`cargo clippy`: 20 warnings, all pre-existing — 19 in `src/` (lib.rs 12, surface.rs 5, events.rs 2)
and one `useless_vec` on a probe line my commit does not touch; none in the new code.

## 4. Things to know

- **The worktree was deleted mid-session** at ~00:34 +07 by something other than me, while the
  branch tip was still an ancestor of master. The orchestrator's log calls this "worktree loss"
  and, at 00:38, deferred the w0a re-dispatch to the morning — but this session was alive. I
  recreated `/Users/sto/workspace/datomworld-w0a-fix`, fast-forwarded the branch to origin/master
  (it was 1 docs-only commit behind, zero unique commits), and committed early so it stops
  looking stale. Nothing was lost. **No morning re-dispatch is needed.**
- The branch was verified before it was pushed. To honour "no push on failure", the commit went
  to each host by pushing straight into a fresh scratch clone over ssh, not via origin; the
  remote HEAD was checked against the laptop's hash and the probe file's sha1 on both hosts.
- The brief said the worktree was "clean off origin/master"; it was 1 commit behind.
- Four compile errors of mine, across two rounds, were caught by the local build and never
  reached a host.

## 5. Left on the hosts

- `~/ci/datomworld-w0a-fix` on shiva and jupiter: scratch clones at `b107709dc`, kept for the
  confirmation round.
- Logs: `~/ci/logs/w0a-isolation-fix/` on both — `baseline/` (40 pre-fix runs, per-run logs,
  `correlated.txt` maps each Xid to its run), `shiva/full-{1,2}/`, `postloop/` (60 runs),
  `jupiter/full-1/`, `jupiter-loop/`.
- The pre-existing checkouts are untouched: shiva `~/ci/datomworld-gpu` still detached at
  `86d85ee0`, clean; jupiter `~/ci/datomworld-v10-wgpu` still detached at `3932e691`, clean.
  No leftover tmux sessions.

## 6. Not fixed here, and follow-ups

- **The driver bug remains.** A real fix is a driver change (the forum thread reports 580.178.04
  without the stalls). Retries are visible as `W0A_NOTE` only under `--nocapture`; grep for them
  to track how often the driver still faults.
- **`docs/agents/known-gaps.md:616` still describes the defect as "cross-test device-lost
  contamination" with hdr as the failing test.** I did not edit it (scope: `native/jolt-wgpu`
  only). It should say: driver `vkCreateDevice` fault on 580.196.07, any late-creating test
  fails, mitigated by shared devices + bounded retry.
- `p1_shared_mesh` still creates and destroys one device per process. It is the first lifecycle
  and never failed in 40 + 60 runs; left alone as a different probe.
- `dmesg` is unreadable for `sto` on shiva. Future briefs should ask for `journalctl -k`.
- The 15 `shim::*` tests share the process-scoped `jolt_wgpu_last_error` with the GPU tests and
  are not serialized against them. Pre-existing, not observed to matter, not addressed.
