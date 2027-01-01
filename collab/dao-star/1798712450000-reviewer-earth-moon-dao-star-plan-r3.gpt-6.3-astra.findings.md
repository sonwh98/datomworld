Completed-GMT: 2026-12-31 11:31:22 GMT  
Completed-Local: 2026-12-31 18:31:22 +07

# R3 Architecture Review — Implementation Specification

**Verdict — `REQUEST_SPEC_REVISIONS`**

Reviewed against `master` at `53246d56961e875308a6df43a10b98c36094c9cc`.

The implementation specification substantially incorporates the R1 findings and the Owner-ratified R2 brief. However, several canonical examples contradict executable contracts, and multiple acceptance commands cannot produce the claimed evidence.

| Severity | Open findings |
|---|---:|
| BLOCKER | 6 |
| MAJOR | 8 |
| MINOR | 4 |
| NIT | 2 |

**Implementation sign-off is withheld.** The architectural direction remains approved.

This was a read-only audit. I inspected source, specifications, command definitions, scripts, and test inventories. No files were modified and no builds or device tests were executed.

Throughout this review, **Spec** refers to `collab/dao-star/1798712334000-architect-earth-moon-dao-star-plan.findings.md`.

---

## 1. BLOCKER findings

### B1. The canonical Stage 2 snapshot fails `dao.star.ui/snapshot`

**Spec:** §1.1, lines 27–84; Gate 1, line 464.

The specification publishes `:dao.gui/actions` as a vector of maps.

The live admission contract requires a **map keyed by action identity**, with each key equal to the corresponding `:action/id`.

**Evidence**

- `src/cljc/dao/star/ui.cljc:93–105` — `action-error` requires `(map? actions)` and checks action identity.
- `src/cljc/dao/star/ui.cljc:87–91` — successful admission returns `:status :ok`.
- `src/cljs/dao/postgraphics/web_ui.cljs:1095–1097` — action lookup uses `[ :dao.gui/actions action-id ]`.

Consequently, the supplied canonical snapshot is refused with `:invalid-action`, and Gate 1 incorrectly expects `:status :admitted`.

The other root fields are substantially correct. Both proposed clock-policy keywords are accepted. The proposed focus map is understood by the browser adapter at `web_ui.cljs:453–459`.

**Required spec patch**

Replace the action vector with an identity-indexed registry:

```clojure
:dao.gui/actions
{:em/toggle-play
 {:action/id :em/toggle-play
  :label "Play / Pause"
  :shortcut "Space"
  :enabled? true}

 :em/orbit-commit
 {:action/id :em/orbit-commit
  :label "Orbit"
  :enabled? true}}
```

Apply the same structure to every declared action.

Change Gate 1 to require:

```clojure
(= :ok (:status (ui/snapshot snapshot)))
```

Require the complete example snapshot to pass admission as a literal executable fixture.

---

### B2. The canonical UI tree cannot provide the promised dual-peer HUD

**Spec:** §1.1, lines 63–84; §1.7, lines 235–241; Slice 2, lines 329–339.

There are four independent incompatibilities.

#### B2.1. Unsupported root primitive

The proposed root is `:gui/box`.

`src/cljc/yang/gui.cljc:2548–2555` enumerates the admitted primitive tags. It includes `:gui/column`, `:gui/row`, and `:gui/stack`, but excludes `:gui/box`.

The HTML compiler also has no corresponding `:gui/box` implementation in the inspected rendering path.

#### B2.2. The HUD is nested inside a GPU-only node

The example makes the HUD row a child of `:gui/viewport-3d`.

`src/cljc/yang/html.cljc:3112–3113` dispatches GPU-only tags to:

```clojure
(render-gpu-only-node tag attrs ctx path)
```

The function at `yang/html.cljc:2577–2598` renders the slot and attribute-provided fallback. It does not render ordinary child nodes.

Therefore the DOM-only peer loses the entire HUD and all its controls.

This directly contradicts the DOM-only gate at Spec line 338.

#### B2.3. The hardcoded canvas mount ID is incorrect

The proposed selector is `#dao-slot-em-viewport`.

`src/cljc/yang/html.cljc:2562–2573` constructs the DOM ID using `wire/encode-dom-key`.

`src/cljc/yang/html/wire.cljc:194–205` produces a typed, reversible encoding that escapes `:` and `/`.

The literal selector in the specification does not correspond to the generated ID for `:em/viewport`.

#### B2.4. GPU button sizing is not established

The example buttons contain only attributes and no child content.

`src/cljc/yang/gui.cljc:1576–1596` measures button children to derive unconstrained size. The viewport also defaults its dimensions through `surface-box` at lines `2074–2083`.

The specification does not demonstrate that the proposed buttons, viewport, and HUD produce nonempty geometry and hit regions.

**Required spec patch**

Use an admitted root with a viewport and HUD as actual siblings:

```clojure
[:gui/stack {:node-id :em/root}
 [:gui/viewport-3d
  {:node-id :em/viewport
   :ops [{:portal/root :datomworld.earth-moon/scene}
         camera-op]}]
 [:gui/row {:node-id :em/hud}
  [:gui/button {:node-id :em/btn-play
                :action/id :em/toggle-play}
   [:gui/text {:text "Pause"}]]]]
```

Specify the supported layout attributes and positive-size constraints.

Derive the mount identity through `yang.html.wire/encode-dom-key`, or expose the emitted slot identity from the compiler.

Add a Slice 0B fixture asserting that:

- Both peer compilers accept the same snapshot.
- The HTML output contains enabled HUD controls outside the ignored slot.
- The GPU compilation produces nonempty viewport and button hit regions.
- The generated slot selector resolves exactly once.

---

### B3. The proposed Layer 1 appearance schema conflicts with existing validation

**Spec:** §1.4, lines 148–172; Slice 0C, lines 276–288.

The proposed extension treats `:base-color` as a new numeric RGBA material property.

It already exists with a different type.

`src/cljc/dao/postgraphics/world.cljc:1812–1834` defines:

- Existing `:model` and `:base-color` keys.
- A required qualified-keyword material model.
- Qualified-keyword address validation for `:base-color`, `:normal`, and `:occlusion`.

Adding keys to `material-keys` alone will leave every proposed numeric `:base-color` invalid.

Three additional conflicts compound this problem.

| Proposed field | Current contract | Evidence |
|---|---|---|
| Directional `:direction` | Requires `:pose` and `:illuminance`; `:direction` is outside the closed node keys | `src/cljc/dao/postgraphics/world.cljc:1947,1970` |
| Scalar instance scale and Euler rotation | Require conversion to the canonical World transform representation | `src/cljc/yang/gui.cljc:3116–3141` |
| External camera | External portal references a camera ID; the scene producer must supply the corresponding camera | `src/cljc/yang/gui.cljc:3464–3485`; `src/cljc/dao/postgraphics/world.cljc:1948–1949,1971` |

The scene inventory at Spec lines 153–156 never declares the camera that Slice 0D subsequently requires.

The external camera operation also does not automatically materialize a camera in the external World.

**Required spec patch**

1. Preserve existing address-valued `:base-color` semantics.
2. Introduce a separate numeric factor such as `:base-color-factor`, or define a backward-compatible discriminated union.
3. Update `material?`, field validators, address collection, semantic feature declarations, and sink coverage.
4. Specify legal combinations of PBR and Blinn-Phong fields.
5. Emit directional-light orientation through the accepted `:pose` representation, using the existing conversion at `src/cljc/yang/gui.cljc:3369–3381`.
6. Define a concrete external `:scene/camera` node with a matching portal camera identity and updated orbit pose.
7. Specify prototype closure resolution, including immutable geometry revisions.

Add backward-compatibility tests proving existing PBR Worlds retain their admission and address semantics.

---

### B4. Slice 0B requires application namespaces that do not exist until later slices

**Spec:** lines 267–285, 318–324.

Slice 0B requires:

- `earth-moon-model`
- `earth-moon-star`
- `earth-moon-world`
- `earth-moon-assets`

It also requires an application park, snapshot admission, viewport compilation, transition, and UCF round trip.

The file-creation schedule is:

| Namespace | Scheduled creation |
|---|---|
| `earth-moon-model` | Slice 0C, line 280 |
| `earth-moon-world` | Slice 0C, line 281 |
| `earth-moon-assets` | Slice 0C, line 282 |
| `earth-moon-star` | Slice 1, line 321 |

Slice 0B creates only two test/harness files. Its exit condition cannot be met in the stated sequence.

**Required spec patch**

Split preflight into two independently executable milestones.

- **0B1:** Existing generic stack cold-load, minimal test-local VM program, valid semantic snapshot fixture, external viewport compilation, and UCF round trip.
- **0B2:** Production namespace portability and complete Earth/Moon snapshot tests after the corresponding namespaces have been introduced.

Alternatively, move the minimal application namespace skeletons into 0B and assign their remaining implementation to 0C and Slice 1.

Every slice must compile and pass its own gates without depending on future source files.

---

### B5. The proposed dual-peer fact publication topology cannot satisfy the router contract as written

**Spec:** §1.6, lines 200–230; Slice 0E, lines 303–316.

The topology specifies:

1. The driver commits facts.
2. A shared snapshot is admitted.
3. The HTML observer invokes `stage-ui-snapshot`.
4. It invokes `ack-fact-append` and broadcasts SSE.

The live router's staging and acknowledgement protocol is transaction-specific.

`src/cljc/dao/html/router.cljc:2183–2197` requires staging before the append, with a unique immutable append identity.

`src/cljc/dao/html/router.cljc:2299–2317` requires:

- Exact append-ID matching.
- Frozen staged inputs.
- Current lease validation.
- Current predecessor and fact-fold validation.
- A successful append outcome.

The driver has already committed its own consumption fact at `src/cljc/dao/star/driver.cljc:435–443` before the proposed observer staging step.

The specification supplies no binding between those two transactions.

There is also an HTTP race-response mismatch. The driver's `head` produces HTTP 200 at `driver.cljc:189–192`, while stale direct reprojection through `answer!` at lines `227–237` uses that response path. The router's 409 behavior at `router.cljc:2547–2560,3801–3803` does not automatically cover a request that was valid at routing time and became stale inside the shared ingress queue.

**Required spec patch**

Specify one executable transaction protocol:

- Stage the router projection before the authoritative fact append and correlate the exact commit evidence across both components, **or**
- Introduce an explicit committed-fact observer API in the router that validates the authoritative fact sequence and updates its index without independently appending.

Define how late race losers reach the router's 409 response path after driver-level occurrence revalidation.

Test both orderings of the GPU/HTML race, including blocked publication, delayed router acknowledgement, and reconnect.

The current diagram alone cannot prove exactly-once publication.

---

### B6. Gate 17 contradicts both the required asset identities and its own execution order

**Spec:** lines 366–379, 460, 480.

Gate 17 requires zero matches for:

```sh
rg -n "earth-moon-(session|host|batch-core|input|scene|vm|mac)|:earth-moon/" src test demo tools
```

The same specification requires permanent semantic asset identities:

```clojure
:earth-moon/earth
:earth-moon/moon
:earth-moon/ring
```

See Spec lines 164, 170–172, 178–187.

A correct implementation necessarily fails the proposed zero-match condition.

Additionally, line 460 requires all 17 gates green before Slice 5 retirement. Gate 17 demands that legacy references already be absent, while Slice 5 is responsible for removing them.

**Required spec patch**

Split retirement into:

- **17A — Pre-deletion authorization:** Gates 1–16 pass, replacement tests exist, legacy invariant ledger is closed, and rollback has been validated.
- **17B — Post-deletion verification:** Deleted namespaces are unreachable, legacy protocol operations are absent, and full suites remain green.

Use an explicit obsolete-symbol inventory that preserves permanent semantic asset IDs.

Account for the normal `rg` exit status of 1 when no matches are found, and distinguish it from an execution error.

---

## 2. MAJOR findings

### M1. The proposed clock protocol cannot guarantee convergence for delayed or reconnecting peers

**Spec:** lines 104–115, 472.

Receivers independently start elapsed-time accumulation when they first observe a new epoch.

Consider two terminals receiving identical playback data:

- Peer A observes the epoch at real time 0.
- Peer B connects 10 seconds later.
- Both initialize their local elapsed baseline to zero on first receipt.

Peer B begins approximately `11.34375` animation seconds behind Peer A.

The same problem occurs when an existing epoch is reprojected after disconnect.

There is no authority-provided epoch age, synchronization handshake, or committed-time sample capable of reconstructing the current phase.

The specification also accepts elapsed time from the committing terminal without defining how Stage 0 verifies its epoch or freshness.

**Required amendment**

Define:

- Authoritative logical playback time and its observation protocol.
- Receiver synchronization and reconnect behavior.
- Epoch-qualified elapsed-time submissions.
- Stale clock-sample rejection.
- Explicit drift correction and timing units.

Add deterministic tests with delayed attachment, stale snapshots, asymmetric delivery, pause/resume, and migration.

The `1.134375` multiplier and scripted-time override are correct.

---

### M2. Input parity is violated by newly invented keyboard and drag bindings

**Spec:** lines 40–48, 123–146, 471.

The specification claims existing keyboard parity but changes several bindings.

| Input | Existing behavior | Proposed behavior |
|---|---|---|
| `R` | Reset playback | Reverse |
| Left arrow | Set negative rate and animate | Missing |
| Right arrow | Set positive rate and animate | Missing |
| Up arrow | Multiply rate by 1.5 | Missing |
| Down arrow | Divide rate by 1.5 | Missing |
| `0` | No corresponding legacy reset binding | Reset |

**Evidence:** `src/cljc/datomworld/demo/earth_moon_input.cljc:423–441`.

The existing drag contract uses a configured `:drag-action` of `:orbit` or `:scrub`, defaulting to scrub in the shared reducer (`earth_moon_input.cljc:32–35,269–281,385–416`).

The new Shift/right-button/bottom-zone classifier introduces different semantics and supplies no persistent drag-mode action.

The existing minimum playback-rate magnitude is `0.25`, defined at `earth_moon_input.cljc:28–29,105–108`.

**Required amendment**

Restore all legacy bindings and drag-mode selection. Treat additional shortcuts as explicitly approved aliases.

Document cancellation semantics, including whether Escape during a drag cancels only the preview or stops the application.

Extend Gate 8 to exercise the complete original keyboard and drag matrix.

---

### M3. Gesture checkpoint continuation remains underspecified

**Spec:** lines 128–144, 475.

The bounded checkpoint contains useful portable semantic data, but the specified transfer does not fully define its execution.

Outstanding issues:

1. The checkpoint invocation must commit and reach a published park before export.
2. Pointer movement arriving between checkpoint creation and custody fencing needs explicit disposition.
3. A receiving terminal cannot generally recreate an active physical pointer capture solely from a semantic gesture ID.
4. Gesture sequence numbers must distinguish source-generated semantic sequences from a new terminal's local pointer sequence.
5. Cancel behavior needs an explicit rollback or settlement rule for already-applied scrub deltas.
6. The checkpoint does not identify the playback clock epoch being continued.

The migration tests at `test/datomworld/demo/earth_moon_vm_test.cljc:379–457` exercise continuation of the logical gesture. They do not establish that a pointer stream can be recreated on an unrelated physical device.

**Required amendment**

Specify a fenced gesture state machine:

```text
preview → checkpoint-pending → committed-park
        → exporting → granted → reattached → settled
```

Define the packet cutoff, ownership, semantic sequence namespace, authorized continuation source, and cancellation outcome at every transition.

Gate 12 must inject release, cancellation, duplicate delivery, resize, and export failure at each boundary.

---

### M4. Slice 0D has incorrect depth and attachment-clear semantics

**Spec:** lines 165, 293–300.

The legacy batch uses:

```clojure
:compare :less-equal
```

when depth testing is enabled (`src/cljc/datomworld/demo/earth_moon_batch_core.cljc:149–150`).

The proposed renderer specifies `:less`.

That is a behavioral difference for equal-depth fragments.

The proposed scene pass also describes `:clear` as clipped by the portal scissor. The WebGPU adapter encodes these separately:

- `src/cljs/dao/nao/wgpu/web/encode.cljs:265` — draw scissor.
- `src/cljs/dao/nao/wgpu/web/encode.cljs:289` — attachment load operation and clear value.

An attachment load clear affects the attachment, irrespective of the subsequent draw scissor.

The two-pass strategy also assumes every 3D portal is painted before every UI sibling. It cannot generally preserve arbitrary interleaved UI and multiple portal ordering.

**Required amendment**

- Preserve `:less-equal` for the legacy equivalence path.
- Use an isolated portal render target followed by ordered composition, or a scoped background draw that respects the portal rectangle.
- Restrict the initial direct two-pass optimization to a proven supported scene shape.
- Refuse unsupported interleavings before submission.
- Add outside-portal sentinel pixels, equal-depth, overlapping HUD, and multiple-portal tests.

The proposed location of the generic lowering code is appropriate. No new dependency from `dao.nao.wgpu` into the semantic stack is necessary.

---

### M5. Asset manifest paths and ring colors do not match the existing implementations

**Spec:** lines 176–198, 287, 468.

The manifest references:

```text
assets/earth.png
assets/moon.png
```

Existing browser assets are:

- `/assets/images/earth_land_ocean_ice_1024.jpg`
- `/assets/images/moon_texture_512.jpg`

See `src/cljs/datomworld/demo/earth_moon.cljs:43–44`.

The native conversion pipeline produces `build/assets/earth_1024.rgba` and `build/assets/moon_512.rgba` at `tools/convert-earth-moon-assets.sh:47–50`.

The proposed Earth/Moon manifest entries also omit their mandatory dimensions, currently enforced at `src/cljc/datomworld/demo/earth_moon_session.cljc:10–26`.

The ring generation discrepancy is more serious. The spec selects `[217 199 158]`, whereas the existing JVM, JS, and CLJD generators use:

```clojure
[(int (* 255.0 0.92 d))
 (int (* 255.0 0.84 d))
 (int (* 255.0 0.66 d))
 255]
```

**Evidence**

- `src/clj/datomworld/demo/earth_moon_jvm.clj:84–102`.
- `src/cljs/datomworld/demo/earth_moon.cljs:144–150`.
- `src/cljd/datomworld/demo/earth_moon.cljd:50–64`.

The ring-darkness formula and selected `4×256` dimensions are correct.

**Required amendment**

Pin the existing generator's channel coefficients and integer truncation semantics, or explicitly ratify the visual change with new baselines.

Define platform-resolved asset locations, expected `1024×512` and `512×256` dimensions, channel count, byte length, and immutable content identity.

Fence callbacks against the exact active registry generation and request/revision identity. A comparison of `device-gen < current-device-gen` alone does not handle a disposed current generation or superseded same-generation request.

---

### M6. The legacy ledger contains all 42 tests, but several replacement gates do not preserve their invariants

**Spec:** §3, lines 383–437.

I mechanically compared each ledger test name and source line against both test files.

| Inventory | Existing | Ledger | Missing names | Incorrect lines |
|---|---:|---:|---:|---:|
| `earth_moon_host_test.cljc` | 31 | 31 | 0 | 0 |
| `earth_moon_vm_test.cljc` | 11 | 11 | 0 | 0 |
| **Total** | **42** | **42** | **0** | **0** |

The inventory is complete. The replacement evidence remains insufficient.

| Spec line | Existing invariant | Problem with replacement |
|---|---|---|
| 392 | Delayed submission and rollback | Gate 4 checks command construction, with no delayed-failure rollback requirement |
| 393 | Originating-frame readback attribution | Gates 4 and 14 do not assert readback attribution after subsequent submissions |
| 398 | Unknown GPU acceptance and pending-age expiry | Assigned to lineage custody and leases instead of device submission settlement |
| 406–407 | Busy and nested dispatch fencing | Gate 11 lacks explicit nested reentry and outer-settlement tests |
| 414 | Original exception preservation during close | Gate 15 merely requires clean shutdown |
| 416–421 | Out-port routing, fault propagation, retryable close, eviction, nil-fact rejection | Broad negative-contract/backpressure gates do not establish these individual invariants |
| 427 | All three linearized kernels park correctly | Gate 1 only checks UI snapshot portability |
| 437 | Wait-set scanning and semantic-template validation | Assigned to UI/World validation despite being a VM continuation invariant |

The last mismatch is directly verifiable at `test/datomworld/demo/earth_moon_vm_test.cljc:661–685`. It checks highest revision selection across wait-set environments and rejection of missing semantic templates for register and stack kernels.

Likewise, `test/datomworld/demo/earth_moon_host_test.cljc:638–656` injects GPU acceptance uncertainty. A lineage lease test cannot establish equivalent submission behavior.

**Required amendment**

Add a replacement namespace and exact test-var column for all 42 rows. Map multiple independent assertions separately where necessary.

Gate 17A must verify execution of every replacement test, including failure injection and all three kernel variants.

---

### M7. The verification matrix contains nonexistent commands, unsupported flags, and missing harnesses

**Spec:** lines 445–454, 464–480.

The command audit identified the following failures.

| Proposed command | Audit result | Required correction |
|---|---|---|
| `npx shadow-cljs compile earth-moon` | No such build in `shadow-cljs.edn:9–16` | Add a named build explicitly or use the appropriate existing browser build |
| `bb test:cljs earth-moon` | `bb.edn:430–433` does not forward this selector | Use a documented selector or dedicated runner |
| `bb test:cljd earth-moon` | `bb.edn:434–436` invokes the aggregate runner without forwarding that selector | Use a supported subsystem lane or add a focused runner |
| `clj -M -m datomworld.demo.earth-moon-jvm --scripted-oracle` | Unknown option, rejected at `earth_moon_jvm.clj:45–62` | Implement the flag with explicit fixture arguments or add a dedicated oracle harness |
| `jolt demo/earth_moon_mac.jolt --oracle` | Shared desktop parser does not recognize this as oracle selection, `earth_moon_desktop.jolt:94–101` | Use the documented finite `--frames` and `--auto-close` path |
| `tools/earth-moon-linux/run.sh --oracle` | Explicitly rejected, `run.sh:26–27` | Use the existing `--headless --tick N` path or add the option |
| `tools/earth-moon-windows/run.ps1 -Oracle` | No corresponding declared option; script currently produces fixed tick 0/120 captures, lines 45–53 | Invoke the existing script correctly or implement parameterized fixtures |
| `tools/earth-moon-android/test.sh` | File absent | Use the existing Android launcher or create the harness |
| `tools/earth-moon-ios/test.sh` | File absent | Use `bb demo:earth-moon-ios --gate` for existing launcher tests, plus a real device harness |
| `bb scripts/check-no-cart-dep.clj` | File absent and unscheduled | Assign creation and tests to a named slice |

Existing supported launcher/task references include `bb.edn:43–88,537–578`.

The following are valid existing command foundations:

```sh
bb test:sub:clj demo
bb test:sub:cljs demo
bb test:sub:cljd demo

bb demo:earth-moon-jvm --headless --frames 1 --auto-close
bb demo:earth-moon-mac --frames 600 --auto-close
bb demo:earth-moon-linux --headless --tick 0
bb test:earth-moon-linux-x11
bb demo:earth-moon-ios --gate

clojure -M:test -n dao.nao.wgpu.dependency-test
```

These existing commands do not establish all new acceptance criteria. New named harnesses remain necessary.

**Required amendment**

Label every command as either existing or introduced by a specified slice. Include all new harness files, build targets, script options, dependencies, and exact invocations in the file-ownership schedule.

---

### M8. Performance and multi-runtime gates are not executable as specified

**Spec:** lines 445, 465, 468–469, 475, 478.

Gate 6 requires actual presented frames and sets:

- Desktop/Web 60 Hz `p50 <= 8 ms`.
- Desktop/Web 60 Hz `p95 <= 16.67 ms`.
- ProMotion 120 Hz `p95 <= 8.33 ms`.

If these measure intervals between presented frames, a correctly paced 60 Hz terminal normally presents every approximately 16.67 ms. Its median cannot satisfy `<= 8 ms`.

The browser evidence at line 445 additionally uses `requestAnimationFrame` and `getCurrentTexture`, neither of which demonstrates that a frame reached the display.

Gate 2 requires four-runtime identical Merkle addresses, but supplies only a JVM `clojure -M:test` command. Gate 12 has the same issue for migration.

Cross-runtime identical geometry addresses also require explicit treatment of trigonometric output differences. World Merkle construction at `src/cljc/dao/postgraphics/world.cljc:966–982` hashes the supplied canonical values. Independently computed floating-point mesh coordinates may differ across runtimes despite equivalent visual geometry.

**Required amendment**

Separate measurements into:

- Render CPU duration.
- Submission latency.
- Presentation interval.
- Missed-vsync rate.
- Startup and memory.
- Browser/device-specific presentation evidence.

Apply the 8 ms median target to a defined processing-duration metric if that is the intended budget.

Specify reference hardware, viewport resolution, refresh configuration, warmup interval, measurement window, and instrumentation.

For mesh identity, use a pinned canonical geometry artifact or explicitly defined deterministic quantization before hashing.

Provide JVM, Node, Dart, and Jolt commands for every gate claiming four-runtime equality.

---

## 3. MINOR findings

### m1. Private helper functions are specified as public acceptance APIs

**Spec:** lines 88, 286, 434, 464–465.

`dao.stream.codec/finite-number?` is private at `src/cljc/dao/stream/codec.cljc:15`.

The public predicate is `safe-number?` at line 38.

`dao.star.ui/portable-error` is also private at `src/cljc/dao/star/ui.cljc:47`.

Use public admission functions and diagnostics for executable gates. Keep JVM-specific `ratio?` assertions behind the appropriate reader conditional.

---

### m2. Slice 0E identifies the correct functions but needs precise state references

**Spec:** lines 307–313.

All six targeted driver functions exist and correspond to real deficiencies.

| Target | Live location | Assessment |
|---|---|---|
| `semantic-snapshot` | `driver.cljc:205–214` | Correct target |
| `publish!` | `driver.cljc:413–464` | Correct target, also cover `answer!` at 227–237 |
| `session-step!` | `driver.cljc:668–684` | Correct target, incorrect proposed variable |
| `begin-export!` | `driver.cljc:701–713` | Correct target |
| `cancel-export!` | `driver.cljc:724–729` | Correct target |
| `admit-successor!` | `driver.cljc:731–756` | Correct target |

At Spec line 309, `(nil? (:mode2-state s))` uses the lineage identifier `s`, while the live session map is `sess`.

Specify a fresh session-state lookup at the dispatch decision and guard the actual session map. A keyword lookup on the lineage identifier can silently return nil and leave the intended fence ineffective.

The export refusal result also changes the current driver's return convention. Enumerate affected callers and compatibility requirements.

---

### m3. The proposed subsystem registration is prospective

**Spec:** lines 313–316.

`src/dev/subsystems.edn` currently has no dedicated `dao.star` entry. The proposed registration is reasonable.

However, `bb test:sub` is a three-lane subsystem command, not a JVM-only command (`bb.edn:537–568`).

Add:

```sh
bb test:sub:list dao.star
bb test:sub:clj dao.star
bb test:sub:cljs dao.star
bb test:sub:cljd dao.star
```

Verify expected test discovery and separately establish Jolt coverage.

---

### m4. Slice 5 deletion scope omits remaining consumers

**Spec:** lines 368–379.

The proposed deletion list leaves direct consumers of deleted namespaces, including:

- `src/jolt/datomworld/demo/earth_moon_desktop.jolt:6–8`.
- `demo/earth_moon_headless.jolt:2–7`.
- `test/datomworld/demo/earth_moon_scene_test.cljc:4`.
- `test/datomworld/demo/earth_moon_session_test.cljc:6`.
- `test/datomworld/demo/earth_moon_input_test.cljc:3–4`.
- `test/datomworld/demo/earth_moon_mac_test.cljc:9–10`.

Explicitly migrate or retire every affected consumer before removing its dependencies.

---

## 4. NIT findings

### N1. `bb test:sub demo` omits the explicit slow-test policy

Spec lines 264 and 379 should identify quick and full regression profiles separately.

`bb.edn:537–568` documents `--slow` and runtime-specific subsystem lanes.

Record skipped tests in the baseline and require full relevant coverage before retirement.

### N2. Clarify terminology around native presentation

Spec lines 348 and 453 describe offscreen readback and live presentation together.

Report successful GPU completion, successful readback, and actual display presentation independently. A headless offscreen capture cannot demonstrate display presentation.

---

## 5. Audit of the 17 mandatory gates

| Gate | Status | Required amendment |
|---|---|---|
| 1. Negative contract | **Invalid** | Correct action registry and `:status :ok` |
| 2. Portable mesh | **Incomplete** | Public predicates, four runners, deterministic geometry |
| 3. World coverage | **Blocked** | Resolve material types, camera and light schema |
| 4. GPU submission | **Incomplete** | Correct clear, depth, ordering and rollback evidence |
| 5. Scripted oracle | **Invalid command** | Implement fixture harness and preserve legacy color behavior |
| 6. Presentation cadence | **Invalid metric** | Separate processing duration and presentation intervals |
| 7. Occurrence isolation | **Sound intent** | Include independently paced real terminal integration |
| 8. Drag boundedness | **Regression** | Restore original keyboard and drag behavior |
| 9. Dual-peer race | **Blocked** | Define authoritative router transaction and late-loser response |
| 10. Publication backpressure | **Incomplete** | Include every egress path and failed admission recovery |
| 11. Held input | **Incomplete** | Correct session guard and inject custody failure cases |
| 12. Active gesture migration | **Incomplete** | Define packet cutoff, capture reattachment and four-runtime runners |
| 13. SSE recovery | **Blocked** | Correct slot identity and DOM HUD placement |
| 14. Asset lifecycle | **Incomplete** | Pin real asset paths, dimensions, revisions and disposal behavior |
| 15. Native lifecycle | **Missing commands** | Add executable platform-specific lifecycle harnesses |
| 16. Dependency isolation | **Missing command** | Introduce the transitive dependency checker |
| 17. Retirement completeness | **Contradictory** | Split pre/post-deletion verification and narrow obsolete-symbol matching |

## 6. Verified positive findings

The following parts of the specification should be retained.

### Namespace decomposition

All six proposed application namespaces satisfy the stated public API target.

| Namespace suffix | Public functions |
|---|---:|
| `earth-moon-model` | 4 |
| `earth-moon-star` | 3 |
| `earth-moon-world` | 3 |
| `earth-moon-assets` | 4 |
| `earth-moon-preview` | 5 |
| `earth-moon-peers` | 3 |

This aligns with `docs/agents/malleability.md:72–84,107`.

The proposed allowed-require lists at Spec lines 251–256 contain no direct shopping-cart or HTML dependency in the native composition. Transitive isolation remains a future executable requirement because those namespaces have not yet been created.

### Device dependency boundary

The proposed GPU composition changes stay in `yang.postgraphics.wgpu.*`, consistent with the existing closure test at `test/dao/nao/wgpu/dependency_test.clj:71–101`.

No relaxation of that test is warranted.

### Host separation

The specification correctly distinguishes:

- Android `jolt_relay_*` from iOS static `dao_ios_*` bindings.
- Native Flutter WGPU readback from the explicitly software-only `dao.postgraphics.flutter` adapter.
- Desktop Flutter from mobile Flutter execution.
- Metal, Vulkan, and DX12 platform-specific evidence.

### Legacy inventory

All 42 specified legacy test identities and line references are accurate. Preserve that inventory while strengthening replacement evidence.

---

## 7. Required R4 revision boundary

A focused revision can resolve the outstanding issues without reopening the overall architecture.

The next specification should include:

1. **Executable canonical fixtures** for the Stage 2 snapshot, external World, and both peer projections.
2. **A backward-compatible appearance schema** with explicit camera, lighting, material, and prototype resolution.
3. **A dependency-correct slice sequence** in which no milestone imports future files.
4. **A single authoritative publication transaction** integrating the driver and HTML router.
5. **Explicit playback and gesture reconciliation protocols** preserving legacy behavior.
6. **A corrected rendering contract** for depth, attachment clear, ordering, and procedural color parity.
7. **A replacement test-var ledger** for all 42 legacy tests.
8. **A verified command inventory** distinguishing existing commands from newly scheduled harnesses.
9. **A non-circular retirement gate** preserving permanent semantic asset identities.

The revised implementation specification should be reviewed again before application or generic runtime source changes begin.

**Final verdict — `REQUEST_SPEC_REVISIONS`**
