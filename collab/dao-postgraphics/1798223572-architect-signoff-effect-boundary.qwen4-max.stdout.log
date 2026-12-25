⚠ SAFE MODE — all customizations disabled (hooks, extensions, skills, MCP servers, QWEN.md). Restart without --safe-mode to resume normal operation.
I have read all 17 listed branch files directly, the three design documents, both findings files, and the supporting seams (`device.cljc`, `dao.nao.wgpu.web`, the Jolt `native.jolt`, `batch_abi.cljc` inventory, and `open_gpu_test.cljc`). No shell tool is available in this session, so this is a static architecture review; I cite the engineer's reported verification runs as evidence rather than re-running them. No files were modified.

Completed-GMT: 2026-12-25 18:45:00 GMT
Completed-Local: 2026-12-26 01:45:00 +07 (ICT)

# Lead System Architect Review & Commit Sign-Off — Earth/Moon Boundary 1 + 2 Symmetry

Branch `feat/earth-moon-web-flutter-effect-boundary`, base `19a9a1367`. Scope: final post-P3 diff (4 added, 12 modified, 1 deleted). Method: full read of every listed file plus the governing contracts (`datom.world.md`, `dao.nao.wgpu.md`, `dao.postgraphics.v11.md`) and the prior reviewer/engineer findings.

## 1. The six non-negotiable invariants — PASS

| Invariant | Evidence | Verdict |
|---|---|---|
| No hidden global state | `dao.nao.wgpu/open-gpu!` (`wgpu.cljc:104-118`) dispatches on an explicit constructor map; no registry/registration side effect. Demo `defonce connection*` atoms are named, single-owner host composition state, not ambient globals. Boundary state is a value threaded through pure reducers. | PASS |
| No implicit control flow | Waits/deadlines/fallbacks are explicit data: `send!` `deadline` (`earth_moon.cljd:147`), epoch gates (`earth_moon_session.cljc:111,116,117-123,124`), `:allow-occluded`/`:allow-stale` flags, fallback gated by `pg/gpu-available?` / `native/available?`. | PASS |
| No raw callbacks | Host callbacks (WebGPU completion, `Image.onload`, `ui/decodeImageFromPixels`, Dart futures) are converted to facts/events at the seam before reaching portable code; `gpu-fact!` defers via `queueMicrotask` into a fact-processing turn (`earth_moon.cljs:227-249`). The decode callback lives entirely in the host seam. Portable session consumes only stream facts. | PASS |
| No shared mutable state | One owner per mutable table; `adapter-handle` serializes ingress with a CAS phase (`boundary.cljc:130-176`); native seams use single-threaded `volatile!` turn state; boundary reducer is pure `[state out]`. | PASS |
| No layer collapsing | Interpretation (boundary reducer, session protocol, scene) is separate from execution (`.web`/`.native` host seams). Canvas2D / `dart:ui` remain independent fallback interpreters, never folded into the GPU path. | PASS |
| No assumed graphs | Scene/refs graphs built explicitly from data (`put!`/`write-ref!`, `scene/frame-from-seconds`); no ambient graph. | PASS |

## 2. Ownership boundaries & two-stage algebraic effect symmetry — PASS

- **Boundary 1** (`earth_moon_session` + `dao.stream`): portable request/reply protocol, epoch-gated, host-independent. `platform-independent-source` test (`earth_moon_session_test.cljc`) forbids OS probes in the session namespace. `frame` 1-arity + default `:orbit` preserved.
- **Boundary 2** (`dao.nao.wgpu` → `.native` [Jolt + Flutter `dart:ffi`] & `.web`): both native seams wrap the **same** portable `boundary` reducer. The 8 C-ABI signatures in `lib/jolt_wgpu/ffi.dart:6-26` match `src/jolt/dao/nao/wgpu/native.jolt:14-21` symbol-for-symbol (`abi_version`, `last_error`, `open`, `close`, `attach_surface`, `detach_surface`, `submit_batch`, `poll_facts`). `open-context`/`sample-facts`/`result` structure is mirrored. CLJD `native.cljd` and Jolt `native.jolt` both compose `boundary/open`, `boundary/append-command!`, `boundary/event`, and the same effect vocabulary (`:dispatch`/`:destroy`/`:teardown`).
- **No circular requires**: sub-namespaces require only each other + `dao.stream`; the facade is required one-way by `earth_moon_batch_core.cljc:3`.
- **Load-safe CLJD without dylib**: `ffi.dart:101` lazy `static final _bindings`, `_tryLoad` (`:116-127`) catches all and returns `null`; `available?` performs no native call on import.
- **Fallbacks strictly no-WGPU**: Web Canvas2D gated by `pg/gpu-available?` (`web.cljs:16-19`, `earth_moon.cljs` `canvas-view`); Flutter `dart:ui`/software path via `interpret!`/`view` when `@gpu*` nil.
- **Runner deletion**: `earth_moon_runner.cljc` absent; zero live references in `src/`. `ring-darkness` single-sourced at `earth_moon_scene.cljc:44`, consumed identically by `earth_moon.cljs:118`, `earth_moon.cljd:106`, `earth_moon_mac.cljc:60`.

## 3. The four P3 fixes — ALL PRESENT & CORRECT

| Fix | Location | Verification |
|---|---|---|
| **P3-1** 250 μs poll backoff | `earth_moon.cljd:175-178` | Sleeps 250 μs only when `polled?` and `now+250 < deadline`; re-checks the original 8000 μs deadline (`:177`) before `gpu/poll!`. First poll is immediate. Mitigates the prior busy-spin nit. |
| **P3-2** failed-render teardown parity | `earth_moon.cljd:315-319` | `exchange!` calls `stop!` on `:failed` render reply, guarded by `(identical? host @connection*)` so a stale host cannot tear down a newer connection — matches Web (`earth_moon.cljs`). |
| **P3-3** decode token + try/catch + 2 s expiry + late dispose | `earth_moon.cljd:213-229, 251-254` | Monotonic `:token` + `:started-us` (`:214`); sync `catch` clears the matching latch then rethrows (`:226-229`); 2 s expiry retires a stuck latch (`:251-253`); callback disposes late image when holder `:disposed` or token superseded (`:218-221`). |
| **P3-4** `web.cljs` cljstyle | `web.cljs:16-19, 49-51` | Both zero-arg defns (`gpu-available?`, `choose-backend`) use the repository argument-vector layout; findings report `cljstyle check` exit 0. |

## 4. Findings

`severity | file:line | invariant/evidence | recommended correction`

No **P0 / P1 / P2** architectural defects. The four prior P3 nits are resolved. Remaining items are informational notes, not blockers:

- `NOTE | src/cljc/dao/nao/wgpu.cljc:107-113 | open-gpu! ergonomic facade wires :wgpu-rs/:headless on Jolt/CLJD and :mock everywhere, but the CLJS default constructor map is {} — so open-gpu! {:backend :webgpu} returns :not-found on browser, while open-stream dispatches :webgpu (wgpu.cljc:67-69). Codified by open_gpu_test.cljc:116-117 (portable lane asserts not-found). | Intentional narrowing / pre-existing facade ergonomics, not a regression: the Web demo correctly uses gpu/open-stream with its own facts-writer. Two-adapter symmetry holds at the adapter level. Optionally wire a :webgpu constructor into the CLJS open-gpu! map in a later pass to fully honor dao.nao.wgpu.md §1.2; do not block this commit.`
- `NOTE | src/cljd/dao/nao/wgpu/native.cljd:240-243 | create! rejects explicit :power/:limits with :not-found; limits are adapter-negotiated and reported in :ready. | Deliberate capability narrowing (comment documents it); demo passes neither. Implementation gap vs §1.2 requested-limits honoring — deferred, not a defect.`
- `NOTE | src/cljd/datomworld/demo/earth_moon.cljd:176 | io/sleep blocks the Dart UI isolate up to the 8 ms command deadline. | Accepted host-cadence tradeoff (OD-5: cadence is driver policy), mirrors Jolt Thread/sleep 1; bounded and now backoff-paced. Portable append! remains nonblocking, so no invariant violation. Consider isolate-friendly pacing only if profiling shows jank.`

## 5. Confirmed passing properties

- Explicit state & control flow; concurrency/linearization via single-writer CAS ingress and pure boundary reduction; host isolation (real WGPU only in seams); CLJ/CLJS/CLJD/Jolt portability of the boundary and session.
- Dart FFI memory safety: `_withBuffer` zero-fill + `try/finally free` (`ffi.dart:134-146`), no pointer escapes, `pollFacts` copies out before free (`:214`), u64 round-trip bit-exact via `ffi.Uint64` (`:183-185`).
- CLJD base64 validator equivalence (`boundary.cljc:1393-1396`) scoped `:cljd`-only; JVM/JS keep `base64/text?`; avoids Dart regex-stack overflow on multi-MiB readbacks.
- Session epoch gating, resize/retired-epoch, offscreen capture, close-rejects-in-flight, async assets, mobile suspend/resume covered by tests; `.gitignore:5-6` re-includes `lib/jolt_wgpu/` while keeping `lib/cljd-out/`, `build/` ignored.
- Zero Jolt regression: `earth_moon_batch.jolt` wrappers evaluate `send!`/`configure!` at call time so `with-redefs` rebinds correctly.

## 6. Migration risk & design contradictions

No design contradictions. The refactor preserves the Layer-3 contract (declarative commands/facts, `#{:writer :closable}`, cursor-before-create, fact-driven async lifecycle) and keeps Canvas2D/`dart:ui` as independent fallback interpreters per v11 §4.1. Migration risk is low: runner removal is clean (no live callers), shared batch core is one-way dependent on the facade, and native seams are additive. The deferred items above are ergonomic/capability narrowings, not architectural regressions.

## Verification context

Static read-only review; no suites re-run (no shell tool in this session). I rely on the engineer's reported green runs (`1798223110-engineer-p3-nits.findings.md`): cljstyle exit 0; kondo 0 errors/2 pre-existing warnings; Shadow Node 94 tests/899 assertions; CLJD offline compile + Dart analysis (1 pre-existing info); CLJD aggregate with/without dylib (+41 / native smoke +1); `git diff --check` clean. Prior cross-family review (`1798222213-…qwen4-max.findings.md`) reached READY-WITH-NITS with the same four P3 nits now fixed.

The diff satisfies all six invariants, both ownership boundaries with two-adapter symmetry, and all four P3 fixes. Remaining observations are non-blocking, pre-existing or intentionally deferred.

COMMIT SIGN-OFF: APPROVE-WITH-NOTES
