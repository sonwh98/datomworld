Completed-GMT: 2026-12-25 21:15:40 GMT  
Completed-Local: 2026-12-26 04:15:40 Asia/Ho_Chi_Minh

# Lead System Architect Review

**Decision — REJECT**

The linearized VM session loop is genuine, and the shared host boundary is a sound direction. However, migration fidelity, primitive purity, asynchronous rendering, and failure settlement have correctness defects that prevent commit authorization.

Reviewed the working tree on `feat/earth-moon-yin-vm` against `124e66e82`. No files were edited.

## P0 — Blocker

### 1. UCF migration loses active gesture state and violates primitive-profile guarantees

**Evidence**

- `src/cljc/datomworld/demo/earth_moon_vm.cljc:151–175` — Reconstructs a fresh input runtime from initial geometry and drag configuration.
- `src/cljc/datomworld/demo/earth_moon_vm.cljc:353–387` — Declares primitives as `:pure`, with `:host-state :none`, despite capturing mutable runtime and session atoms.
- `docs/design/yin.vm.universal-continuation-format.md:1315–1319` — Explicitly prohibits undeclared host-state dependence in portable primitives.
- `test/datomworld/demo/earth_moon_vm_test.cljc:255–323` — Migration coverage resumes with a keyboard event and does not exercise an active gesture.

**Reproduced on JVM.** I compared uninterrupted execution with CBOR lift/lower between two pointer moves.

| Execution | Result |
|---|---|
| Uninterrupted drag | Camera yaw `-0.3141592653589793` |
| Migrated drag | `:dao.gui.event/orphan-pointer-packet` |

The continuation retains `:contacts`, while the reconstructed gesture recognizer has never received the corresponding pointer-down event.

**Required correction:** Represent sufficient gesture state or replayable input history explicitly in portable data, or move gesture interpretation outside the portable primitive boundary and deliver interpreted facts through streams. Ensure primitive profiles truthfully describe their execution semantics. Add migration equivalence tests for active drag, scrub, and resized coordinate spaces.

## P1 — Major

### 2. Lowered sessions expose an uninitialized host state

**Evidence:** `src/cljc/datomworld/demo/earth_moon_vm.cljc:483–524`, `src/cljc/datomworld/demo/earth_moon_host.cljc:89–95,338–375`.

`lower-session` allocates a fresh `state*` initialized to `nil`. Restoring the continuation does not populate it.

**Reproduced on JVM.** Immediately after lowering a ready session, `host/session-state` returned `nil`. Consequently, `host/input!`, `host/tick!`, and `host/stop!` cannot resume it because their readiness guards reject the call.

The migration test bypasses this problem by calling `em-vm/publish-fact!` directly at `test/datomworld/demo/earth_moon_vm_test.cljc:295–304`.

**Required correction:** Restore the observable session state from the lowered continuation before returning the receiver. Exercise migration through the public host API.

### 3. Sanitization does not enforce the machine-data boundary

**Evidence:** `src/cljc/datomworld/demo/earth_moon_vm.cljc:129–148,401–412,578–582`, `src/cljc/yin/vm/debruijn/register.cljc:505–507`.

The sanitizer removes five top-level keys. Nested host objects in `:facts`, `:result`, other metadata, and unvalidated configuration remain admissible to the bridge.

**Reproduced on JVM.** A failed render reply containing `:facts [{:data (byte-array 8)}]` produced `Resume value must be plain data`.

The register kernel correctly refused the value. The bridge had already appended it to the facts stream, interrupting session progress.

**Required correction:** Define explicit portable projections per fact kind, validate configuration and sanitized facts using `vm/machine-data?` before admission, and retain raw diagnostics exclusively on the host. Add nested binary and exception tests.

### 4. Manual `exchange!` silently discards command arguments

**Evidence:** `src/cljc/datomworld/demo/earth_moon_host.cljc:251–258`, `src/cljc/datomworld/demo/earth_moon_vm.cljc:143,194–196,269–273`.

Manual commands carry their arguments in `:data`. The sanitizer unconditionally removes that key before `consume-fact!` reads it.

**Reproduced on JVM.** A manual open supplied with `:mode :window` and metrics reached the interpreter without either field.

This also affects asset selection, capture render IDs, and explicit render arguments.

**Required correction:** Separate portable command arguments from binary reply payloads. Add manual-driver round-trip tests for every supported operation.

### 5. Surface changes can overwrite an outstanding WebGPU command sequence

**Evidence:** `src/cljc/datomworld/demo/earth_moon_vm.cljc:201–216,334–343`, `src/cljs/datomworld/demo/earth_moon.cljs:191–216,296–318,374–381`.

A surface epoch change clears `:vm/render-pending?` while the previous asynchronous WebGPU submission may still be active. The next tick can issue another render.

The WebGPU interpreter stores one `:commands`, `:pending`, and `:finish!` sequence. Starting another render overwrites that outstanding sequence. The existing GPU-busy guard applies only to the direct session driver.

**Required correction:** Preserve physical submission ownership independently of logical epoch validity. Settle or retire the old submission before admitting another command sequence. Add a resize-during-render test with delayed completion.

### 6. Jolt throws before failed replies reach the VM

**Evidence:** `src/jolt/datomworld/demo/earth_moon_host_vm.jolt:54–77,119–134`, `src/cljc/datomworld/demo/earth_moon_vm.cljc:594–608`.

The Jolt raw-reply handler throws immediately on `:failed`. The shared VM pump invokes this handler before publishing the corresponding reply.

A failed close therefore leaves the VM in `:closing`, without recording `:close-failed`. Failed renders similarly bypass the intended VM failure transition. The outer cleanup attempts resource release, but the causal session history remains incomplete.

**Required correction:** Publish and settle the failed reply before propagating the exception, following the deferred failure pattern in `earth_moon_host.cljc:181–208`. Cover failed open, render, and close on the Jolt bridge.

## P2 — Moderate

### 7. Bounded input processing is incomplete across platforms

**Evidence**

- `src/clj/datomworld/demo/earth_moon_jvm_swing.clj:77–133,210` — Correctly bounds each drain to 256 events and suppresses hover.
- `src/cljs/datomworld/demo/earth_moon.cljs:489–517` — Suppresses inactive hover, but forwards every active pointer move synchronously.
- `src/jolt/datomworld/demo/earth_moon_host_vm.jolt:97–108` — Coalesces consecutive moves without a processing budget.
- `src/jolt/dao/sdl3/sdl3.jolt:170–194` — Drains SDL until empty.

High-rate active input can still monopolize Web or Jolt execution. The coalescer also evaluates contact activity once per batch at `earth_moon_vm.cljc:537–544`, which can discard a zero-button release-equivalent move following a down event in the same batch.

**Required correction:** Apply bounded processing with ordered carry-over, preserve discrete transitions, and update contact activity as the batch is interpreted.

### 8. VM frame limiting can freeze an interactive Swing session

**Evidence:** `src/cljc/datomworld/demo/earth_moon_vm.cljc:284–298,334–343`, `src/clj/datomworld/demo/earth_moon_jvm_swing.clj:290–300`.

The VM stops issuing normal renders once `:frames` is reached, independently of `:auto-close?`. Swing's direct driver applies the frame limit only when auto-close is enabled.

Running `--yin-vm --frames 10` without `--auto-close` can therefore leave the window open with a permanently frozen scene.

**Required correction:** Establish consistent frame-limit semantics across the two Swing drivers while preserving the Jolt oracle workflow.

### 9. Exceptional input teardown can prevent stream closure

**Evidence:** `src/cljc/datomworld/demo/earth_moon_host.cljc:134–153`, `src/cljc/datomworld/demo/earth_moon_vm.cljc:179–187`.

`close-connection!` invokes `close-input!` before closing the Boundary 1 streams, without an enclosing `finally`. If input teardown throws, the request and fact streams remain open.

**Required correction:** Guarantee independent cleanup of the input runtime and both streams with nested `try/finally`, preserving the original failure.

## P3 — Minor

### 10. Driver selection accepts unsupported values silently

**Evidence:** `src/cljc/datomworld/demo/earth_moon_host.cljc:115–131`, `src/cljd/datomworld/demo/earth_moon.cljd:202–211`.

Any driver other than `:yin-vm` falls through to session construction while retaining the supplied driver value. A typo can silently select the wrong execution model.

**Recommended correction:** Validate the closed set `#{:session :yin-vm}` during connection construction.

## Properties that passed review

| Property | Assessment |
|---|---|
| Genuine VM stream operations | **Pass.** `earth_moon_vm.cljc:36–75` lowers cursor, next, and put into canonical stream AST nodes. |
| Register, stack, semantic execution | **Pass.** Construction and parking are covered at `earth_moon_vm.cljc:394–454` and `earth_moon_vm_test.cljc:60–101`. |
| Ordinary texture and binary isolation | **Pass for tested top-level payloads.** `earth_moon_vm.cljc:129–148`. |
| Asset reissue and stale asset rejection | **Pass.** `earth_moon_host.cljc:225–233,303–335`, exercised by `earth_moon_host_test.cljc:994–1013`. |
| JVM lazy loading | **Pass.** Independently verified that requiring the JVM entry point loads neither `yin.vm` nor the Swing namespace. |
| AWT-free headless entry | **Pass.** `earth_moon_jvm.clj:398–405` resolves Swing only on the windowed branch. |
| CLJD reader precedence | **Pass by inspection and JVM reader test.** `earth_moon_host.cljc:4–8,26–38,65–73`. |
| Swing hover suppression and bounded drain | **Pass.** `earth_moon_jvm_swing.clj:77–133,210`. |
| Web query selection and live toggle | **Pass by inspection.** `earth_moon.cljs:19–39,569–596`. |
| Jolt lazy bridge selection | **Pass by inspection.** `earth_moon_host.jolt:155–192`. |

## Verification

Executed the JVM-compatible VM, host, and JVM test namespaces using the existing cached classpath.

| Tests | Assertions | Failures | Errors |
|---:|---:|---:|---:|
| 23 | 4,397 | 0 | 0 |

The additional in-memory probes exposed defects outside that coverage. CLJS browser execution, CLJD compilation, Jolt native execution, and physical GPU rendering were not independently exercised.

The P0 and P1 findings require reconciliation and regression coverage before commit authorization. The existing green suites establish the ordinary lifecycle, but they do not establish full continuation portability or failure-safe cross-platform execution.

COMMIT SIGN-OFF: REJECT