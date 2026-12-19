Completed-GMT: 2026-12-18 23:00 GMT
Completed-Local: 2026-12-19 06:00 +07 (Indochina Time)
Coding-Agent: deepseek/deepseek-v4-pro (state-resumed implementer; lane file name follows the brief's routing path)
Session-ID: not captured (direct harness session; this lane has no CLI run log)
# Wave D2 r2 — exit-demo-minimal, resume-by-state completion

## Implementers trail (as required by the r2 brief)

- 2026-12-19 05:15 +07 | gpt-6.2-sol (codex) | **failed**: codex quota-walled mid-round-1; substantial uncommitted work left in `/Users/sto/workspace/datomworld-p2-wave-d2` (branch `feat/postgraphics-v11-p2-wave-d2`, HEAD `195b9287d`).
- 2026-12-19 05:16 +07 | claude-opus-5-5 | **failed**: owner-routed Claude lane died on CLI authentication before doing any work.
- 2026-12-19 06:00 +07 | deepseek-v4-pro | **completed**: this run — audited the six uncommitted paths, kept and completed the contract-coherent hunks, re-verified all four runtime lanes, re-ran both exit demos with artifact digests reproduced byte-for-byte, wired and measured W2, rebased onto `origin/master` (`b9b85b75c`) and pushed `fa7093470` on `origin/feat/postgraphics-v11-p2-wave-d2`.

## Round-1 delta disposition

| File | Disposition |
|---|---|
| `src/cljc/dao/nao/wgpu/boundary.cljc` (+55) | **KEPT.** `pipeline-key` extraction (public, shared with device adapters); `aligned-upload` staging under opt-in `:aligned-upload-staging?`; `:synchronous-presentation?` busy-refusal (`:busy` is a pre-existing internal reason → `:dao.stream/full` + retry; contract §5 "serialize competing admissions"); `:surface-outdated` host-local evidence translated to the canonical public `:presented` `:result :outdated` fact (host-local proof in the established `:drain-failed`/`:destroyed` family — the §3.1 closed set of 14 public event keywords stays intact); `:dao.nao.wgpu/diagnostic` pass-through when correlated + dispatched. All contract-coherent; **nothing reverted**. |
| `test/dao/nao/wgpu/boundary_test.cljc` (+20) | **KEPT.** New `expired-canvas-before-dispatch-fences-without-queue-acceptance` pins the §4.2 pre-dispatch outdated fence: credit released, surface unconfigured, `:presented`/`:outdated` published, late pass on the old generation refused `:stale`. |
| `bb.edn` (+13) | **KEPT.** `bench:p2-w2`, `demo:p2-chrome`, `demo:p2-headless` — all three invoked in this run. |
| `shadow-cljs.edn` (+5) | **KEPT.** `:p2-chrome` browser build (init-fn `dao.postgraphics.p2-browser/init`). |
| `test/dao/nao/wgpu/dependency_test.clj` (+28) | **KEPT.** Extends the transitive-closure audit to the CLJS browser roots (`dao.nao.wgpu.web*`) for the `:cljs` target; portable root floor unchanged. |
| `bench/postgraphics/p2_w2.{cljc,jolt,sh}` + `p2_w2_reader.rs` | **KEPT + wired.** Pilot reproduced below; independent Rust reader verifies all 1,000 draws. |
| `src/cljc/dao/postgraphics/wgpu/terminal.cljc` + `terminal_test.cljc` | **KEPT + 1-line hygiene.** Removed an unused `:as fact` destructure (kondo warning); token-neutral, re-verified on all four runtimes. |
| `src/cljs/dao/nao/wgpu/web.cljs` + `web/encode.cljs` | **KEPT + 1-line hygiene.** Removed an unused `:as env` destructure in `encode/pipeline` (kondo warning); the rebuilt Chrome artifacts reproduce the round-1 digests byte-for-byte, proving the compiled output is unchanged. |
| `src/dev/dao/postgraphics/p2_*.{clj,cljs,cljc}` + `demo/p2_server.mjs` | **KEPT.** The exit-demo pair surface; both demos re-run green below. |
| `collab/dao-postgraphics/1797364200000-orchestrator-p2-gate-tracker.md` | **IGNORED** — orchestrator-owned; not modified in this worktree. |
| `collab/dao-postgraphics/1797567747000-engineer-p2-wave-d2-exit-minimal.gpt-6.findings.md` | Committed as round-1 thread evidence (no edits). |

Note: the repository's own pre-commit hook reformats staged Clojure files (cljstyle). It reformatted the two boundary files at commit time; the change is token-neutral — the post-commit Chrome run reproduced the pinned `smoke.edn` digest exactly (below).

## Verification counts (focused four-runtime lanes, this run)

| Lane | Namespaces | Tests | Assertions | Result |
|---|---|---:|---:|---|
| JVM (JDK 17) | boundary, command, dependency, word, terminal, composer | 71 | 603 | 0 failures, 0 errors |
| Node / CLJS (JDK 21 for closure-compiler) | boundary, command, word, terminal, composer | 70 | 575 | 0 failures, 0 errors |
| Dart / CLJD | boundary, command, word, terminal, composer | 70 | — | all passed |
| Jolt (pinned Chez) | boundary, command, word, terminal, composer | 70 | 575 | 0 failures, 0 errors |

Post-commit tree re-verification: JVM boundary lane 49/456 green after the hook's reformat; the Chrome demo rebuilt and reproduced the pinned digest. Static: `git diff --check`, clj-kondo on all new/changed files (0 errors after the two hygiene fixes), `check:node-discovery` OK. Node/Dart/Jolt counts agree exactly across runtimes (70/575), matching the D1 precedent's cross-runtime consistency.

Environment note: a full local Node suite attempt ran 156 namespaces green before hanging on `dao.stream.ws-project-cross-node-test` (spawns a JVM child; no child JVM appeared locally — env-dependent and unrelated to the touched files). It was aborted; the focused lane above is the scoped deliverable.

## Chrome leg (real headless Chrome, this run)

`bb demo:p2-chrome --headless` run twice (pre- and post-commit), both from a clean `build/p2-chrome`. Chrome 159.0.8154.110, macOS arm64, Apple Metal 3 adapter. Every artifact digest reproduced the round-1 pins byte-for-byte both times, so the round-1 deltas stand as re-verified:

| Workload | Pixels | Chrome ↔ CPU oracle | Chrome ↔ headless peer |
|---|---:|---:|---:|
| A nested-stencil UI + outlined curved text | 3520 | 0/255 | 0/255 |
| B animated skinned glTF PBR, walk tick 7 | 1411 | 2/255 | 2/255 |
| B animated skinned glTF PBR, walk tick 9 | 1321 | 1/255 | 1/255 |
| C NV12+P010 planes w/ 3D + overlapping UI | 4608 | 1/255 | 1/255 |
| C support NV12 BT.709 SDR full-range, raw-plane | 2304 | 0/255 | 0/255 |
| C support P010 BT.709 SDR padded, raw-plane | 2304 | 0/255 | 0/255 |

Surface probe (in-run): presentation credit `:dao.stream/full`, resized canvas → generation 1 fenced pre-dispatch (`:presented`/`:outdated`, nothing reached the queue), late pass refused `:stale`, generation 2 configured + presented `:ok`, invalid WGSL → `:dispatched` then `:execution-failed` with `:validation-failed` detail. The smoke history is `:segment/blake3-f0de94f3c8c3918e7f43c9901f4aa5569ed4964b42eddddc62bb84fc7e9132c5`.

Artifact pins (identical to round 1): `build/p2-chrome/smoke.edn` `bdc22c5d…`; `smoke.png` `c39d3bfc…`; `nested-stencil.png` `caf5cab4…`; `fox-body-walk-tick-7.png` `75ebccbc…`; `fox-body-walk-tick-9.png` `88b7f94d…`; `nv12-bt709-sdr-full.png` `c18c8e95…`; `p010-bt709-sdr-padded.png` `881f0334…`; `yuv-3d-hud.png` `5b3d7601…`.

## Headless parity leg (this run)

`bb demo:p2-headless` from a clean `build/p2-headless`. Canonical smoke history matches the Chrome leg exactly. All eight artifact digests match the round-1 pins; all six fixture probes report `:max-delta 0` vs the CPU oracle (mock-replay peer). Chrome and the mock peer read the same sealed command stream through independent cursors and their terminal observers agree on the presented geometry (peer-observability, axiom 2). Artifact pins: `build/p2-headless/smoke.edn` `68d15950…`; `media-inputs.edn` `5b7abe38…`; PNGs `1e19719e…`, `ed84c0ee…`, `1f2db1f8…`, `31e0154b…`, `7d490f5c…`, `4898a828…`.

## W2 (§9 row 6, OQ-5a dual bound)

`bb bench:p2-w2` verified end-to-end this run: pinned Chez Jolt → both arms on the same warmed, admitted 1,000-draw plan (400 textured quads, 400 plain triangles, 200 lit triangles) → independent Rust reader decodes the canonical CBOR and matches all 1,000 draws. Pilot (W2_PILOT=1, 2 warm / 5 measured): canonical p95 **1,066.166 ms** vs baseline p95 **194.080 ms** = **5.49×**.

Default steady-state capture (200 warm, 3 × 2,000 frames) completed in the background during this session:

| Run | Canonical p95 (ms) | Baseline p95 (ms) | Ratio | Within bounds |
|---|---:|---:|---:|---|
| 1 | 1105.487 | 233.351 | 4.74× | no |
| 2 | 1048.188 | 225.994 | 4.64× | no |
| 3 | 1057.665 | 224.439 | 4.71× | no |

Both bounds (p95 ≤ 2 ms AND ≤ 1.10× baseline) **FAIL on all three runs** (`:within-bounds? false`). GC is reported separately; FFI/GPU wait is absent from this route; end-to-end remains unmeasured. **W2 gate stays OPEN** — the canonical encode path needs a lower-cost arm before it can qualify (the codex observation stands). A follow-up commit makes the gate-check verdict independent of an ambient `bb` on PATH (the capture itself was unaffected).

## API-gap closure vs the demo list (1797385000000 §"API gaps")

1. **Execute and correlate native readbacks** — CLOSED. The Chrome seam executes the decoded closure, maps the staging buffer and delivers a correlated `:readback-ready` (format/extent/stride). Retirement and delivery conditions stay separate in the boundary.
2. **Sequence allocation, frame submission, readback** — CLOSED. Standalone allocations are admitted as `:resource` commands; the readback is constructed with the committed source revision; frame proof travels with the canonical command bytes.
3. **Real surface and scheduling evidence** — CLOSED. Configure/generation, same-task acquire/encode/submit, credit exhaustion (`full`), pre-dispatch outdated fence + recovery, browser-handoff milestone — all demonstrated in the in-run surface probe.
4. **Bind scoped World lowerers to concrete assets** — PARTIAL by design. The demo binds the repository text stage (curved-path layout + embedded glyph atlas) for workload A and fixture-planes for C; the full World-scope contributor closure stays deferred per the owner-trimmed scope.
5. **Carry content identity through the scoped-to-cadence adapter** — ADDRESSED. Canonical command bytes supply the BLAKE3 history address; both peers reproduce it independently and the portable terminal joins by device/epoch/request/attempt/surface/generation.
6. **Keep the source error on rejected plans** — ADDRESSED. Validation failures surface as `:execution-failed` with `:validation-failed` detail plus a `:diagnostic` pass-through; the invalid-WGSL probe exercises it in-run.

## Gates and open items

- **Green**: focused four-runtime lanes (table above); Chrome 3-workload leg ≤2/255 vs CPU oracle + peer; headless parity leg; peer-observability; both demo tasks runnable one-command; W2 wired + measured (direction-only).
- **OPEN — W2 dual bound**: 5.49× in the pilot; the completed default steady-state capture fails all three runs at 4.64–4.74×. Needs a lower-cost canonical encode path.
- **OPEN — §9 admission rows**: Jolt rows 6 and 8 remain open (no qualified quiet-host r3 anchors — unchanged from the codex round).
- **OPEN — cross-host §9 native parity**: stays open until the P3 `dao.nao.wgpu.jolt` leg.
- **OPEN — process gates**: independent cross-family review, orchestrator demo rerun, owner P2 sign-off (G2 full tri-host qualification was returned exit 2 by the codex round because the demo tasks and browser build widen `bb.edn`/`shadow-cljs.edn`).
- **Tooling notes for re-runs**: shadow/closure-compiler lanes need JDK 21 (`JAVA_CMD=…/java/21`); `build/antlr/{php,python3}/js` must be generated (`gen:antlr --target javascript`); `bb`/flutter resolve via the mise pins (the worktree `mise.toml` was trusted during this run); `JOLT_HOME` is sourced from the main repo's `build/tools/jolt-env.sh` in this worktree.
