Completed-GMT: 2026-12-15 17:30:23 GMT
Completed-Local: 2026-12-16 00:30:23 +07
Coding-Agent: qwen
Session-ID: sess_9ec341e6-1e62-4fd7-8daa-c5f2b1e77b6c
# Task: dao.postgraphics v11 — Phase P2 Execution Blueprint (r2)
Role: Lead System Architect
Implementers:
- Model: qwen4-max | Assigned: 2026-12-15 23:57:21 +07 | Status: completed | Rationale: r2 re-dispatch via ZCode subagent after r1 headless session was killed by harness teardown with no deliverable

---

# Phase P2 Execution Blueprint — Portable custody, browser first

Mode: read-only architecture review; the only file written is this findings file. No commits, merges, pushes, or test-suite runs were performed. Every ruling below is **subject to Owner override**. Citations are `file:line` against the main checkout `/Users/sto/workspace/datomworld` at `81c9a588` unless another checkout is named.

## 0. Evidence base and custody reachability

**Custody worktree is reachable.** `/Users/sto/workspace/datomworld-pg-v11-p2-custody` exists at `81c9a588` (== master) with untracked in-flight Wave B files: `src/cljc/dao/nao/wgpu/{word,schema,ledger,custody,mock}.cljc` and `test/dao/nao/wgpu/{custody,schema}_test.cljc`. Interface shapes below were read directly from that worktree. **It is actively growing**: `custody.cljc` measured 1016 lines early in this session, 1141 mid-session, and 1210 at close (the r2 GPT-6.2-sol engineer is mid-turn). All Wave B citations are a *snapshot*; the handoff gate (§2.0) must re-verify them against the landed branch.

Mandatory inputs read in full: `docs/design/dao.postgraphics.v11.md` (547 lines), `docs/design/dao.nao.wgpu.md` (476 lines, ratified Track A polish at `81dc1331`), the binding pacing ruling `collab/dao-postgraphics/1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md` (Rulings 1–3), the r1 brief `collab/dao-postgraphics/1797352138-architect-p2-blueprint.prompt.md`, `docs/agents/team.md`, `docs/agents/build-n-test.md` (gate ladder), `docs/agents/roles/architect.md`. Live tree inspected: `src/cljc/yang/{frontend,stage}.cljc`, `src/cljc/dao/gui/compiler.cljc`, `src/cljc/dao/postgraphics/lowering.cljc` (requires + entry points), `src/cljc/dao/postgraphics/terminal.cljc`, `src/cljs/dao/postgraphics/web.cljs`, `src/cljs/dao/postgraphics/web/canvas.cljs`, `src/cljd/dao/postgraphics/flutter.cljd`, `src/cljd/dao/postgraphics/flutter/{canvas,gpu}.cljd`, `native/jolt-wgpu/src/`, `bench/postgraphics/`, `bb.edn`, `shadow-cljs.edn`, `src/dev/subsystems.edn`, `src/cljc/dao/{jing,stream}.cljc`, `src/cljc/dao/host/hash.cljc`, `src/jolt/dao/host/hash.jolt`, and the P1 shader corpus in `/Users/sto/workspace/datomworld-pg-v11-p1-shaders` (branch `feat/postgraphics-v11-p1-shaders` @ `dd193013`, committed, **not yet merged**).

**State of the in-flight tracks** (from `orchestrator-logs/1797351782-agy-gemini-4-neon-postgraphics-v11-p1-landing-p2.md:19-38`, `orchestrator-logs/1797353595-qwen-qwen3.8-flash-postgraphics-v11-p1-landing-p2.md:8-17`, and `collab/dao-postgraphics/1797352448000-orchestrator-postgraphics-v11-p1-landing-p2-handoff.prompt.md:85-120`):
- **P1 shaders**: committed `dd193013`, remote `p1-gates` on shiva in flight; lands only when all lanes return 0. Wave C consumes the corpus; it does not exist on master yet (`src/cljc/yang/postgraphics/` is absent in main).
- **P2-B custody** (gpt-6.2-sol): five source files + two test files authored, uncommitted; resumable.
- **P2-Pre bench ruling** (glm-5.4, worktree `datomworld-pg-v11-p2-bench-ruling`): died twice with **no file output**. Verified: no Ruling-3 re-anchor or boundary tagging exists in any checkout (`bench/postgraphics/` is byte-identical across main, p1-shaders, p2-bench-ruling, p2-custody), and **no `sparse-jolt-spin` capture exists anywhere**. Rulings 1–3 are binding but unimplemented. This is the critical-path prerequisite for Wave D's admission gates (§4).
- The P0 baselines document survives only on the unmerged branch `feat/postgraphics-v11-p0-bench`, blob `4c4bba2c:collab/dao-postgraphics/1797249683562-p0-baselines.md` (the p0-bench worktree was removed after landing, handoff :24). Its recorded r5 source SHA-256s do not match the landed bench files (line-level content does match the ruling's verified citations). Provenance repair is ruled in R14.

## 1. Rulings register

Each ruling is issued, not offered as an option. All are **subject to Owner override**.

| # | Ruling | Anchor |
|---|---|---|
| R1 | The four Yang siblings are `wgpu`, `interaction`, `a11y`, `software`. The r1 brief's "UI, scene, post, composite/blit" are **domain lowerers under `wgpu/`**, not catalog siblings. | v11:244, :486-487, :521 |
| R2 | The ratified namespace `dao.nao.wgpu.custodian` wins over the in-flight `dao.nao.wgpu.custody`. Wave B renames `custody.cljc → custodian.cljc` (and `mock.cljc`'s require) before handoff; C/D code against `custodian`. | dao.nao.wgpu.md:206; v11:368, :490; custody.cljc:1 |
| R3 | The ratified flat positional wire form with `[lo hi]` u64 pairs is normative for all P2 emission. The v11 §6.1 EDN example is readable shorthand, not a wire shape. | dao.nao.wgpu.md:20, :24, :28-36; v11:376 ("small integer shorthand") |
| R4 | Symbolic surfaces (`[:window 3]`) live in the composer selection and plan layer; the codec header carries the **resolved slot**; `attach-surface` (op 102) binds token→slot. | dao.nao.wgpu.md:20, :159, :345; v11:379, :393 |
| R5 | The frozen selection record is the cross-branch contract with the exact shape at dao.nao.wgpu.md:341-349. The v11:353-357 barrier map is composer-private and never crosses to geometry or custody. | v11:350; dao.nao.wgpu.md:351 |
| R6 | `:requirements` ordered tuples are normative and must be validated at plan admission. They are **absent from the custody snapshot** (grep: zero hits). Their presence + validation is a Wave B handoff gate; C emits them. | dao.nao.wgpu.md:9, :211 |
| R7 | Peer dual-entry in P2: kept peers retain frozen v10 consumption **without** `wgpu-renderer`/`lowering` requires (frozen private support predicate for Canvas; visible typed refusal for Flutter `:gpu`), and add v11 entries consuming `yang.postgraphics.software`. Frozen Flutter GPU namespaces stay standalone-buildable and directly testable until P3 Owner ratification. | v11:497-498, :461, :508, :535 |
| R8 | `web.cljs`'s frozen v10 wiring is untouched in P2 (it is the frozen baseline target). The candidate Chrome path is a **new entry** (new demo namespace + thin executor), not a rewrite of the v10 shell. | v11:496, :508, :512 |
| R9 | The Chrome thin executor consumes **wire bytes** through the shared portable `dao.nao.wgpu.schema/decode`, then realizes objects. No EDN shortcut, no second decoder. | v11:455; dao.nao.wgpu.md:186-188, :449 |
| R10 | Shaping: A owns the shaped-run schema + `:shape-text` capability protocol; D owns host adapters (browser WASM, Flutter Paragraph, a new pinned JVM HarfBuzz seam — none exists in `src/` today). Jolt/native HarfBuzz rides P3; affected gate rows stay open until bound. | v11:278, :516, :529-530 |
| R11 | `src/dev/subsystems.edn` is a serialized seam: the orchestrator lands one amendment adding `yang.postgraphics` and `dao.nao` prefixes before wave G1 gates. Waves never edit it in parallel. | subsystems.edn:36-74; build-n-test.md:125-129 |
| R12 | Bench ownership split: P2-Pre owns `p0_*` drivers, `p0_common.cljc`, `SPEC.md`, `capture-env.sh`, existing results; D owns new `p2_*` drivers, `bench/postgraphics/shadow-cljs.edn` p2 build entries, and `results/p2-*`. D consumes corrected `p0_common` read-only. P2-Pre lands first. | handoff:104-110; p2-bench-ruling prompt:6-8 |
| R13 | W2 runs at P2 as a matched comparison **record** (Jolt, `p0_w2` driver, same pin); baseline deletion authorization stays P3 and requires both bounds. | v11:537, :509; SPEC.md:132 |
| R14 | Provenance repair: orchestrator archives the `4c4bba2c` baselines doc into master `collab/dao-postgraphics/` and re-pins r5 source hashes when P2-Pre lands. P2 gate records cite the archived doc + fresh `capture-env.sh` output. | baselines blob :18-25; §4 below |
| R15 | Model-binding fixture ownership: A owns semantic definitions + CPU evaluator fixtures; C owns WGSL specialization goldens; D owns browser validation + parity harness. | v11:108-110, :527 |
| R16 | P2 demo = `bb demo:p2-chrome` (interactive) + `bb demo:p2-headless` (assertion gate), designed in §2.3.4. | v11:508; brief :24, :31 |
| R17 | The v11 presentation driver is greenfield `src/cljc/dao/postgraphics/present.cljc` (D-owned); `terminal.cljc` stays frozen in P2. This extends the :483 "Keep and refactor" row without touching the frozen baseline. | v11:483, :269, :508 |
| R18 | Gate ladder per wave: G0 targeted iteration locally; G1 `bb test:sub <own>` and G2 `bb test:changed` on shiva/jupiter (three lanes + Jolt lane); G4 slow tier at P2 phase boundary. Never full `bb test` locally. | build-n-test.md:47-64, :306-317 |
| R19 | P2 creates `wgpu/{xr,media,compute}.cljc` with admission/refusal paths and cadence hooks only; full XR multiview lowering, media conversion pipelines and the physics compute compiler are P3/P4. The Cadence gate's late-XR-pose fixture runs on synthetic tracking facts. | v11:487, :512, :523, :509-510 |
| R20 | "Chrome parity" at P2 means candidate-Chrome readback parity against the CPU oracle on the P2 demo workloads (≤2/255 per channel, SDR) plus custom-material parity. It is distinct from the P3 three-workload gate. | v11:508, :536; dao.nao.wgpu.md:474 |

## 2. Wave contracts

### 2.0 Wave map and in-flight tracks

| Track | Scope | Owner model (in flight) | Status |
|---|---|---|---|
| P1 shaders | `src/cljc/yang/postgraphics/wgpu/shaders/*.cljc` corpus + frozen hashes | landed via `dd193013` merge | remote gates in flight |
| P2-B custody | `src/cljc/dao/nao/wgpu/*`, `test/dao/nao/wgpu/*` | gpt-6.2-sol (GPT family) | uncommitted, active |
| P2-Pre bench | `bench/postgraphics/p0_*`, `p0_common`, SPEC, Jolt Sparse spin re-baseline | glm-5.4 (GLM family) | resume-pending, no output |
| **Wave A** | Layer 1 profiles + World emission (§2.1) | this blueprint | to dispatch |
| **Wave C** | Layer 2 Yang catalog/stages/siblings/composer (§2.2) | this blueprint | to dispatch |
| **Wave D** | Chrome executor, peers, materials, benchmarks, demo (§2.3) | this blueprint | to dispatch |

**Wave B handoff gate** (orchestrator checks before C/D integration; B's own brief governs its implementation):
1. Namespace rename per R2 (`dao.nao.wgpu.custodian`).
2. `:requirements` tuple validation per R6 (dao.nao.wgpu.md:9, :211) — absent in snapshot.
3. Golden packets A–F byte-exact through `schema/encode`/`decode` (dao.nao.wgpu.md:359-470), including every rejection patch with zero effects.
4. §9 Cache-and-custody (:532) and Atlas-and-transients (:533) mock traces on CLJ/CLJS/CLJD/Jolt. The snapshot tests already name these scenarios (`custody_test.cljc:88-284`: golden replay, 16-image pan :251, two-surface budget :265, atlas close-before-publish :191, transient credits :214, child-order failure :234, standalone compute :284).
5. Dependency audit: zero direct/transitive requires of `dao.postgraphics.*`, `yang.*`, `yin.vm`, inference modules (dao.nao.wgpu.md:7; v11:52). Snapshot requires are clean: `custody.cljc:3-8` = clojure.set + dao.host.{bytes,hash} + ledger/schema/word; `schema.cljc:3-7` = dao.host.{bytes,text} + word + jolt.scheme + cljd typed_data.
6. Independent cross-family review (B is GPT-authored → reviewer must be non-GPT; team.md:248-257).

**P2-Pre handoff gate**: Ruling-3 re-anchor at `p0_sparse.cljc:96` / `p0_game.cljc:196` on post-boundary `(common/now)`, boundary-successor tagging, raw+adjusted dual reporting, predicate `p0_common.cljc:73-75` unchanged; fresh `sparse-jolt-spin.edn/.log` with full `:command`/`:measured-at`/`:pacing` metadata and the direct-launcher identity gate (baselines blob :40-48); `capture-env.sh` provenance. Binding source: pacing ruling findings :57, :64-67.

### 2.1 Wave A — Layer 1 profiles + World emission

**Mission**: greenfield semantic visual IR (v11:485) and parallel direct World emission from `dao.gui.compiler` measured layout (v11:489). No transcoder from flat ops (v11:7).

**Bounded file ownership (exclusive)**:
- NEW `src/cljc/dao/postgraphics/world.cljc` — root admission, Merkle interning, clocks, single-owner assembly.
- NEW `src/cljc/dao/postgraphics/view.cljc` — Observation/viewer facts, tracking composition (§3.2.2).
- NEW `src/cljc/dao/postgraphics/query.cljc` — spatial query/raycast semantics (§4.1 :275).
- NEW `src/cljc/dao/postgraphics/profile.cljc` — portable profile validation/resolution (§2.1.1).
- NEW `src/cljc/dao/postgraphics/derive.cljc` — derivation records, attach/detach control data (§4 :246-264).
- NEW `src/cljc/dao/postgraphics/geometry.cljc` — provenance-neutral presented-geometry projection (v11:483, :485).
- NEW `src/cljc/dao/postgraphics/uast.cljc` — restricted typed first-order UAST schema + static admission (§2.1.2 :108-110).
- EDIT `src/cljc/dao/gui/compiler.cljc` — add new public `compile-world` beside `compile-ui` (:1584) and `compile` (:1655); existing flat-op path untouched. Tap point: the `compile-node` result **before** `isolate-world-ops`/`emit-offscreen-passes` flattening (:1634); emit scoped World nodes (`[root-addr node-id]` children, v11:56) from measured boxes, paint order, region metadata, portals and panels (v11:489, :131-156).
- NEW `test/dao/postgraphics/{world,view,query,profile,derive,geometry,uast}_test.cljc`, `test/dao/gui/compiler_world_test.cljc`.
- NEW `test/fixtures/postgraphics/v11/{world,profile,models}/` — semantic fixtures incl. heat-ramp/velvet definitions + CPU evaluator data (R15).

**Read-only dependencies (no edits)**: `lowering.cljc`, `validation.cljc` (frozen, v11:484); `math.cljc` (geometry may require it; the keep-and-split refactor is C's, v11:481); `dao.jing` (`canonical-bytes` jing.cljc:177, `blake3` :141-149, default algorithm `:blake3` :94, registry :100); `dao.host.hash/blake3-bytes` (hash.cljc:32; Jolt seam `src/jolt/dao/host/hash.jolt` exists); `dao.stream`.

**Acceptance gates** (commands per R18; assertion sources cited):
| Gate | Command (G0 iterate → G1 checkpoint) | Assertion source |
|---|---|---|
| Semantic purity, 4 runtimes | `clojure -M:test -n dao.postgraphics.world-test` (+ profile/uast/derive); Node `clj -M:cljs -m shadow.cljs.devtools.cli compile test`; Dart `bb src/dev/cljd_agg.clj --only dao.postgraphics.world-test`; Jolt `bb test:jolt-postgraphics` after corpus registration | v11:520 — same EDN + canonical Jing vectors (1=1.0, −0.0=0, 0.28, 2^53−1 limit + rejection above); install new profile without core edits; cycles/missing exports/singular shapes/§2.2 leaks rejected |
| Hashing normalization | same world-test | v11:73 — −0.0→+0.0, integral floats→exact ints, nonfinite/safe-integer/duplicate-key rejection; binary64 nonintegral; Jing signed-zero unchanged |
| Merkle + incremental revalidation | world-test | v11:75-77 — digest-hit canonical equality verify, fail-closed unequal bytes; dirty-subtree revalidation; reused child digests == full rebuild; lazy digest == independent full recomputation (feeds :526) |
| Ephemeral publication + single-owner assembly | world-test + game fixtures | v11:79-81 — revision ref never a content hash; pins bounded/released; no transient/writable alias crosses publication (feeds :526 falsifiers) |
| Admission pipeline 4 stages | world-test/profile-test | v11:83-88 — structural → semantic → sink coverage → physical feasibility on local facts; diagnostic carries stage/source/path/requirement/reason/evidence |
| Negative contract | profile-test/uast-test | v11:114-123 — every excluded key rejected at schema boundary incl. nested extension payloads |
| GUI parallel emission | `clojure -M:test -n dao.gui.compiler-world-test`; frozen `dao.gui.compiler-test` stays green | v11:489, :129 — World from measured layout; region metadata/portals/panels; flat-op producer unchanged |
| v10 frozen buildable | `bb test:sub dao.postgraphics` (remote, three lanes) | v11:484, :508 — `lowering.cljc`/`validation.cljc` byte-identical to master (orchestrator diff check) |

**Handoffs**: A→C: admitted World/View/profile values, sealed revision refs, shaped-run schema + `:shape-text` capability protocol (R10), derivation control data. A→D: admission pipeline for `p2_*` benchmark drivers; World fixtures for the demo; neutral geometry for `present.cljc`. A consumes nothing from C/D at build time (Layer 1 imports no target compiler, v11:50).

**Model-role fit**: Compiler & AST role (team.md:27). Implementer: `k3.1-pro` (multi-file Clojure + invariant work, team.md:176-177) or `gpt-6.2-sol` (:153-158). Reviewer: different family — `gemini-4-neon` or `glm-5.4` (team.md:248-257). This blueprint is Qwen-authored; its own review must be non-Qwen (team.md:254-256).

### 2.2 Wave C — Layer 2 Yang catalog, stages, siblings, cadence

**Mission**: catalog selection + lossless static stages + four sibling compilers + cadence composer emitting closed `dao.nao.wgpu.stream` plans (v11:486-487, §5).

**Bounded file ownership (exclusive)**:
- NEW `src/cljc/yang/postgraphics/wgpu.cljc` — target compiler entry, manifest + local bindings.
- NEW `src/cljc/yang/postgraphics/interaction.cljc` — geometry candidates from the **exact frozen selection** (v11:244, :269); never resamples World/tracking independently.
- NEW `src/cljc/yang/postgraphics/a11y.cljc` — semantic roles × confirmed geometry → accessibility projections.
- NEW `src/cljc/yang/postgraphics/software.cljc` — software paint ops + whole-frame coverage report for CPU oracle and Canvas peers (v11:244, :268; §6.4 :461 coverage rule).
- NEW `src/cljc/yang/postgraphics/catalog.cljc` — pure manifest fixtures + install/select helpers over `yang.frontend` (R1 extension of :486 "immutable manifests and bindings"; four entries: wgpu/interaction/a11y/software, each with its own lowering/runtime/support profile pins).
- NEW `src/cljc/yang/postgraphics/wgpu/{ui,text,packing,scene,composer}.cljc` — domain fragments + cadence composer (v11:487).
- NEW `src/cljc/yang/postgraphics/wgpu/{xr,media,compute}.cljc` — admission/refusal paths + cadence hooks only in P2 (R19).
- NEW `test/yang/postgraphics/**` — stage, catalog, composer, sibling, specialization tests.
- CONSUME (read-only until P1 merge, then C-owned evolution): `src/cljc/yang/postgraphics/wgpu/shaders/{source,ui,mesh,mesh_unlit,depth,cascades,post}.cljc` from `dd193013`. `source/content-hash` is SHA-256 of exact WGSL UTF-8 (p1 worktree `source.cljc:8-14`); **note**: the stream contract's module digest is BLAKE3-256 (dao.nao.wgpu.md:106 `digest:H`, :123). C must compute the BLAKE3 module digest over the emitted bytes for `shader-module` records; the P1 SHA-256 corpus hashes remain the *specialization freeze* identity, not the wire digest. Two distinct hashes, two distinct jobs — do not conflate.

**Read-only dependencies (no edits)**: `yang/frontend.cljc`, `yang/stage.cljc`, `dao/stream.cljc`; transplant sources `path.cljc`, `font.cljc`, `math.cljc`, `packing.cljc`, `raster.cljc` (v11:479-482 — transplant algorithms into C namespaces; the source files themselves are retired/refactored at P3, not edited in P2); `dao.nao.wgpu.{schema,custodian,ledger,mock}` after B lands.

**Acceptance gates**:
| Gate | Command | Assertion source |
|---|---|---|
| Compiler boundaries | `clojure -M:test -n yang.postgraphics.catalog-test` (+ wgpu/interaction/a11y/software tests); dependency audit script over requires closure | v11:521 — load Layer 1 alone; select all four siblings from pinned immutable catalog snapshots; replay same root; duplicate-revision conflict / unknown / ambiguous / incompatible pins return typed refusals (`yang.frontend.cljc:28-33` reasons); zero forbidden Layer 3 deps; generic compute runs without Yang/visual IR |
| Static stages | `clojure -M:test -n yang.postgraphics.stage-test` | v11:522, :315-331 — one lossless input per stage; stall second output → identical pending value, exact order on unblock; single-item + in-band `{:kind :seal :generation n :count k}` commits; duplicate seal/trailing members/premature end/gap/failed specialization fault the generation; `:dao.stream/end` bypasses transform (matches live `stage.cljc:82`) |
| Cadence | `clojure -M:test -n yang.postgraphics.wgpu.composer-test` | v11:523; dao.nao.wgpu.md:339-351 — 120 Hz rational periods; cutoff/latch(−2 ms)/admit(−1 ms) deadlines; stalled static stage never blocks display; idle World reuse; overwritten tracking ring adopt; late XR pose → new attempt; delayed candidate/late fragment/surface rollover; ≤4 events/port/turn, ≤64 events, ≤16 appends, 4 events + 1 append reserved for lifecycle; one submission per attempt; telemetry never grants ownership |
| Selection contract | composer-test + interaction-test | R5; dao.nao.wgpu.md:341-349, :351 — display and geometry consume the *identical* frozen selection; logical attempt bound to physical [epoch request slot generation] |
| Plan emission | composer-test against B's mock | dao.nao.wgpu.md:9-20, :159 — closed positional plan, `:requirements` tuples (R6), one submit + optional present, symbolic surface resolved (R4), `[lo hi]` everywhere (R3); derivation stream keyed by plan address (v11:364) |
| Geometry algorithms | `clojure -M:test -n yang.postgraphics.wgpu.{ui,text,packing}-test` + ported path/font/packing suites | v11:530, :337-342 — Cartesian projection once; winding through triangulation; dash phase/chunking; six-byte indices padded to eight; halo q ∈ {0.29, 0.07, 0.00} per `font.cljc:678-684` math; MSDF median formula |
| WGSL specialization | `clojure -M:test -n yang.postgraphics.wgpu-test` | v11:110, :405-407; dao.nao.wgpu.md:123 — restricted UAST → typed WGSL; specialization key = graph+manifest hashes, entry/stage, attribute signature, precision, uniformity, features, typed constants; BLAKE3 over exact UTF-8; no `layout: "auto"` |
| Sibling isolation | catalog-test | v11:244, :521 — independent cursors; no sibling routes through the WGPU compiler; detach fences last admitted frame |

**Handoffs**: C consumes A's World/View/profile/derivation values and shaped runs; B's `schema/encode`, `custodian/step`, `mock` for trace tests, `ledger` budgets for support-profile intersection. C→D: software projection (peer consumption), frozen selection + presented-geometry join inputs, WGSL corpus + specialization digests for custom materials, closed plans for the Chrome driver. C→B: nothing at build time (Layer 3 must not require Yang — the dependency arrow is Yang→contracts only, v11:50, dao.nao.wgpu.md:7).

**Model-role fit**: Compiler & AST role. Implementer: `gpt-6.3-astra` (behavior-preserving migration + compiler lowering, team.md:159-163; sequence codex dispatches — one shared pool, :66-68) or `k3.1-pro`. Reviewer: non-GPT/non-Kimi accordingly — `qwen4-max` cross-family review is authorized for GPT-authored work (team.md:200-201) or `glm-5.4`. Cadence/composer slice is the highest-risk piece; brief the reviewer adversarially on §9 Cadence falsifiers.

### 2.3 Wave D — Chrome executor, peers, materials, benchmarks, demo

**Mission**: browser-first candidate terminal, peer migration, custom material contract, `:spin` admission gates, phase-exit visual demo (v11:508; brief :24).

#### 2.3.1 Bounded file ownership (exclusive)
- NEW `src/cljs/dao/nao/wgpu/web.cljs` — thin `navigator.gpu` executor, target ~350–450 LOC (v11:449, :491). Maps IDs→objects, realizes explicit descriptors, encoder calls, submit, validation scopes, queue completion/device loss → correlated facts. DOM/media/XR/surface bindings live in separate host adapters. **No LRU, no shader selector, no scene walker, no domain dispatch** (v11:449, :508 stop condition). Consumes wire bytes via `schema/decode` (R9). Presentation evidence declares `browser-handoff` milestone only (dao.nao.wgpu.md:355); handoff ≠ scanout (v11:546).
- NEW `src/cljc/dao/postgraphics/present.cljc` — v11 presentation driver (R17): keeps `begin-submission!`/`submission-accepted!`/`ack-presentation!` separation (v11:483; live analogues terminal.cljc:140/:160/:175), joins candidate+outcome by attempt ID + generation in either arrival order, publishes `:dao.terminal/presented-geometry` only on matching success (v11:269), monotone frame-id from zero per terminal generation, event mapping (x,H−y) composed once (v11:271).
- EDIT `src/cljs/dao/postgraphics/web/canvas.cljs` — remove `wgpu-renderer` require (:15); replace `renderer/frame-supported?` call (:451) with a frozen private pure support predicate (byte-equivalent logic, Wave-D-owned, deleted at P3) for the v10 entry; ADD v11 entry consuming `yang.postgraphics.software` projection + coverage (R7). `submit-software!` (:406) v10 behavior preserved.
- EDIT `src/cljd/dao/postgraphics/flutter.cljd` — remove `lowering` (:13) and `flutter.gpu` (:9) requires; `resolve-backend-mode` (:346) keeps `:auto`/`:software`; explicit `:gpu` → visible typed refusal (v11:461 "Explicit :gpu fails visibly", :498); `:auto` selects software only if it covers the whole frame, else refuse with reason+backend (v11:461). v11 path consumes the software projection. Frozen `flutter/gpu.cljd` + `flutter/texture.cljd` remain in-tree, standalone-buildable, directly testable (R7).
- EDIT `src/cljd/dao/postgraphics/flutter/canvas.cljd` — `paint-3d!` (:81) gains software-projection consumption beside the frozen lowered-frame arity (v11:497). No lowering/renderer imports exist today (requires :2-6 = dart + texture + packing + raster) — keep it that way.
- EDIT `src/cljs/dao/postgraphics/web.cljs` — **frozen v10 wiring untouched** (R8); only additive: expose the candidate entry point if the demo shell needs it. Its `lowering`/`wgpu-renderer`/`web.gpu` requires (:4,:6,:14) remain until P3 retirement of `web/gpu*` (v11:496).
- NEW `src/cljs/datomworld/demo/p2.cljs` + `demo/p2_server.mjs`, `demo/p2_headless.mjs`, `demo/p2_scene.cljs` — candidate demo (R16), following the P1 demo pattern (p1 worktree `demo/p1_server.mjs`, `demo/p1_shaders_demo.clj:18-22`).
- EDIT `bb.edn` — add `demo:p2-chrome`, `demo:p2-headless` tasks (D is the sole bb.edn editor in P2; A/C need no task changes).
- EDIT `shadow-cljs.edn` — add `:p2` browser build (+ `:p2-test` if needed). Wide-change exit-2 applies: G2 routes to the full quick lane remotely (build-n-test.md:96-99).
- NEW `bench/postgraphics/p2_sparse.cljc`, `p2_game.cljc`, `p2_sparse_jolt.jolt`, `p2_game_jolt.jolt`; EDIT `bench/postgraphics/shadow-cljs.edn` (p2 build entries) — per R12, after P2-Pre lands.
- NEW `test/dao/postgraphics/web/p2_executor_test.cljs`, `test/dao/postgraphics/present_test.cljc`; EDIT peer tests `flutter_test.cljd`, `flutter_cljd_test.cljd`, `web/canvas_test.cljs` to migrate shell coverage while preserving frozen-GPU coverage via direct `flutter.gpu` requires (v11:535, :539 mapping).
- NEW `test/fixtures/postgraphics/v11/chrome/` — readback parity goldens (D-owned; A owns semantic/model fixtures, C owns WGSL goldens, R15).

**Read-only**: everything owned by A, C, B, P2-Pre; `terminal.cljc`, `wgpu_renderer.cljc`, `mock_wgpu.cljc`, `web/gpu*`, `web/pipeline.cljs`, `web/wgsl.cljs`, `binary.cljc`, `src/jolt/dao/postgraphics/wgpu.jolt`, `native/jolt-wgpu/src/replay.rs` — all frozen until P3 (v11:490-496, :509). The old Layout-1/2 opcode decode still lives in `replay.rs:22-24, :64-72, :113-186`; D does not touch it.

#### 2.3.2 Acceptance gates
| Gate | Command | Assertion source |
|---|---|---|
| Executor portability/honesty | `clj -M:cljs -m shadow.cljs.devtools.cli compile test` (Node, fake contexts per existing `web_test.cljs` pattern); Chrome manual + `demo:p2-headless` | v11:449, :508 — no domain dispatch (static require audit + reviewer); LOC reported, size never blocks release; handoff milestone declared, input disabled until accepted milestone (dao.nao.wgpu.md:355) |
| Cache/custody Chrome replay | `demo:p2-headless` + mock trace replay | v11:532 — 16-image pan 1,000 frames, two surfaces full budget, shared/distinct modules+binaries, child/parent failure, digest hits, drain failures |
| Peer honesty | `bb test:cljd` (emulator + real device per :535); `bb test:cljs` | v11:535 — forced init failure, unsupported mixed frame; no blank success/partial fallback/silent explicit-GPU downgrade; Flutter `:gpu` visible refusal (R7) |
| Isolated peer builds | `bb test:cljd` + standalone Canvas/Flutter build verification | v11:497, :508 — peers build without v10 renderer/lowering closure (post-P3 deletion rehearsal) |
| Sparse UI admission | P2-Pre-corrected drivers: `P0_PACING=spin node --expose-gc target/p2-sparse.js`; Jolt direct launcher with identity preflight | v11:525 + Rulings 1–3 (§4) — warm spin p95 < 1.5 ms CLJS+Jolt; no unchanged-subtree rehash; lazy vs full digest agreement outside timing |
| Game admission | `P0_PACING=spin node --expose-gc target/p2-game.js`; Jolt shim | v11:526 + §4 — warm spin p95 < 2.0 ms; no escaping transient/writable alias; retained snapshots stable across buffer reuse; O(1) topology on motion alone |
| Model binding | A fixtures + C WGSL + `demo:p2-headless` material pass | v11:527 — heat-ramp CPU+WGSL emission, custom velvet scattering; divergent-derivative + recursive negatives rejected; no stale specialization hit; CPU parity within declared tolerance (v11:210 visual mode: ≤2 f32 ULP or ≤1e−6 near zero) |
| Chrome parity (P2 scope, R20) | `demo:p2-headless` readback vs CPU oracle | dao.nao.wgpu.md:474 — SDR ≤2/255 per channel after matching transfer+alpha; no averaging away failed samples |
| W2 record (R13) | `bb test:jolt-postgraphics`-style direct launcher, `p0_w2` driver | v11:537 — 1,000 draws, warm 200, 3×2,000, monotonic admitted-plan→final-bytes excluding FFI/GPU wait; report GC + separate end-to-end; both bounds enforced at P3 deletion |
| v10 still buildable | `bb test:sub dao.postgraphics` (remote); `bb demo:postgraphics-mac` | v11:508 — frozen baseline green; Mac demo works |

#### 2.3.3 Custom material contract (P1 WGSL × Layer 2 × Chrome)
1. **Definition (A-owned fixture)**: `:hash/heat-ramp` — typed acyclic pure-function graph, scalar→clamped ramp→linear radiance (v11:176, :194); velvet scattering model bound by address in the profile `:models` map (v11:97, :527). Admitted through `uast.cljc` restricted grammar: constants, bounded typed reads, pure arithmetic, selection, bounded folds; recursion/dynamic allocation/captured functions/indirect calls/effects rejected; uniformity tracked; derivatives legal-stage-only (v11:108-110).
2. **Binding (C-owned)**: Layer 2 manifest binds model address → vocabulary revision, CPU evaluator, generator revision, specialization policy (v11:104, :108; dao.nao.wgpu.md:306). Specialization key includes graph+manifest hashes and enters pipeline identity (v11:110, :405). WGSL emitted in dependency order with explicit precision and bounded loops; parity verified against the CPU definition (v11:110).
3. **Execution (D-owned)**: Chrome WebGPU compilation/validation of admitted modules (v11:407); Naga on native is P3. D's parity harness compares CPU evaluator vs GPU readback at fixture ticks within the declared visual tolerance; negative fixtures (divergent derivative, recursion) must be refused at admission, never reach the device (v11:527).
4. **Custody**: module bytes hashed BLAKE3-256, sent once per epoch on cache miss, residency reserved before realization (dao.nao.wgpu.md:123, :238; v11:407).

#### 2.3.4 P2 phase-exit visual demo (R16)
**`bb demo:p2-chrome`** — interactive Chrome spot-check. Underlying: `clj -M:cljs -m shadow.cljs.devtools.cli release p2 && node demo/p2_server.mjs` serving [http://127.0.0.1:9000/p2.html](http://127.0.0.1:9000/p2.html) (dev-http root `public`, shadow-cljs.edn:7). Scene requirements (each maps to a P2 gate):
- **Custody/eviction**: 16-image atlas pan over 1,000 frames + two surfaces (main + offscreen readback) at full budget; live ledger overlay (`mock/accounting`-shaped summary from the real custodian state) shows live/reserved/quarantined bytes and eviction victims (v11:532).
- **Multi-pass/cadence**: UI panel (outlined curved text, stencil clip) over a 3D scene (skinned instance + spot light) + post pass, composed at 120 Hz with idle-World reuse; attempt-ID/frame-id telemetry visible; a stall toggle demonstrates skip-not-block (v11:523).
- **Profiles**: contrast-derive toggle attaches `yang.postgraphics.a11y`/derive branch, producing a distinct derived root + diagnostic without mutating World (v11:258-264).
- **Custom material**: heat-ramp emissive driven by a pinned scalar field; velvet toggle swaps the model binding, changing derivation provenance only (v11:104, :527).
**`bb demo:p2-headless`** — assertion gate. Underlying: same release build + `node demo/p2_headless.mjs --frames 600` driving headless Chrome (`--headless=new`) or the headless readback terminal. Asserts: readback pixels vs CPU oracle ≤2/255/channel (R20); presented-geometry frame-id monotone from zero; no domain dispatch in executor (static audit); ledger `prospective(0)` fits at exit, zero outstanding claims after teardown; deadline-miss accounting raw+adjusted per Ruling 3. Exit nonzero on any failure; this is the orchestrator's phase-exit demo gate (brief :24, :31).

**Handoffs**: D consumes A (World/admission/fixtures/geometry), C (software projection, selection, WGSL+specialization, closed plans), B (schema/custodian/mock/ledger), P2-Pre (corrected `p0_common`, Jolt Sparse anchor). D→orchestrator: executor LOC report + projected net CLJS reduction excluding frozen baseline (v11:508, :449).

**Model-role fit**: Frontend & Graphics role (team.md:29). Implementer: `gemini-4-neon` (complex multi-file coding + vision-based frontend/graphics QA, team.md:139-145) or `gpt-6.2-sol`. Reviewer: different family — `qwen4-max` (cross-family, team.md:200-201) or `kimi`. The peer-migration slice (R7) is behavior-sensitive; brief the reviewer on §9 Peer honesty falsifiers and the frozen-path coverage mapping.

### 2.4 Ownership matrix and cross-wave seams

Disjoint by construction: A = `dao/postgraphics/{7 greenfield}.cljc` + `gui/compiler.cljc` + A tests/fixtures; C = `yang/postgraphics/**` + C tests; D = `cljs/dao/nao/wgpu/web.cljs`, `present.cljc`, kept peers, demo, bb.edn, shadow-cljs.edn, p2 bench drivers, D tests/fixtures; B = `dao/nao/wgpu/**` (cljc) + B tests; P2-Pre = `bench/postgraphics/p0_*` + common/SPEC/results.

**Serialized seams** (single editor, orchestrator sequences):
1. `src/dev/subsystems.edn` — one amendment adding `yang.postgraphics` + `dao.nao` prefixes (R11). Until then, C/B tests fall in the `unmapped` residual shard (build-n-test.md:125-129) — coverage is preserved, naming is not.
2. `bb.edn` / `shadow-cljs.edn` — D sole editor (A/C use existing test tasks).
3. `bench/postgraphics/shadow-cljs.edn` — D edits after P2-Pre lands (R12).
4. P1 shader corpus — P1 track owns until merge; C owns evolution after (orchestrator sequences P1 merge before C's shader-dependent gates).

**Dependency arrows** (build-time): C→A, C→B, D→A, D→C, D→B, D→P2-Pre(common). B→∅ (zero upward deps, dao.nao.wgpu.md:7). A→∅ of C/D (v11:50). No wave requires another wave's *tests*.

### 2.5 Review independence and parallel-lane scheduling

Per team.md:248-257: every wave reviewed by a different family from its author; Qwen-authored blueprint reviewed by non-Qwen. Per team.md:263-282: slice N+1 implements while slice N reviews, but **review N completes before slice N+1 merges**; tightly-coupled slices serialize. Concretely: B and P2-Pre land first (C/D integration gates depend on them); A and C implement in parallel (C's unit tests use fixture Worlds, not A's live emitter, until A lands); D's executor/peer slices parallelize with C's composer slice, but D's *integration* gates (demo, admission, parity) wait on A+C+B+P2-Pre. Shared append-only ledgers get the pre-push row-count check (team.md:276-280).

## 3. Interface contracts

### 3.1 Layer 1 value shapes (Wave A pins these)

**World root** (v11:58-67): `{:dao.postgraphics/world :root/menu :frame 71 :dao.postgraphics/profile :profile/menu :clocks {...} :space {...} :roots [...] :definitions [...] :source :src/menu}`. Nodes: `:id` + qualified `:op/kind`; children = one ordered vector of scoped refs `[root-addr node-id]` (v11:56, :71). Occurrence identity = root + ordered instance path + node ID (v11:71). Cycles rejected in composition/skin ancestry/same-tick evaluation.

**Clocks** (v11:60-69): master anchor `:anchor-us`; each clock `{:tick N :hz H}` (+ `:alpha` for physics, `:rate [n d]` + `:generation` for media). Advance = elapsed master seconds × Hz × rational rate; re-anchor on seek/pause/rate change; physics alpha ∈ [0,1) blends pinned adjacent samples with one tick display lag. All u64 tick/anchor values that cross into Layer 3 use `[lo hi]` pairs (R3; dao.nao.wgpu.md:24).

**Admission pipeline** (v11:83-88), returns value or diagnostic `{:stage :source :node-path :requirement :reason :evidence}`:
1. Structural: finite typed values, ranges, graph closure, references, clocks, complexity budget; unknown definitions round-trip opaquely, evaluation requires resolution.
2. Semantic: profile contract (colors, lengths, path grammar, channel cardinality, poses, temporal deps) — independent of device availability.
3. Sink coverage: whole requested projection incl. ordering/combinations/output space/limits; semantic descriptors `:vector/rich-styling`, `:text/outlined`, `:scene/multilayer-pbr`, `:spatial/stereo-views`, `:media/live-frames`; approximation only via authorized derivation → distinct root + diagnostic; otherwise refuse frame, preserve last presented geometry.
4. Physical feasibility: lowerers check against current terminal facts; host failures stay local; adapter change never changes semantic validity.

**Profile** (v11:92-104; dao.nao.wgpu.md:289-306): required fields `:version 1`, `:requires` (ordered distinct closed DAG), `:default-color-space`, `:capabilities` (qualified set), `:limits` (keyword→positive safe int), `:features` (required/optional), `:models` (qualified→address), `:contributors` (ordered vector `{domain schema module exports}`), `:fallback` (default `:refuse`; per-feature refuse or `[:derive addr]`). Empty collections allowed. B's `schema/valid-semantic-profile?` (custody worktree schema.cljc:733-754) already validates this exact shape — A's `profile.cljc` must agree with it field-for-field (it is the portable contract; A adds resolution/coverage semantics on top). Contributor exports: validate→diagnostics, observe→facts, lower→ordered segments+deps+pass-complete fragments; inputs `[occurrence resolved-profile context]`; no device IDs/ambient effects/shared writer (v11:104; dao.nao.wgpu.md:306).

**Hashing/identity** (v11:73-81): `dao.jing/canonical-bytes` + BLAKE3-256 exclusively; `:segment/blake3-<64hex>` addresses (hash-registry.md:22, :35); normalize −0.0/integral floats before encoding on every host; reject >2^53−1/nonfinite/duplicate normalized keys; Merkle interning with canonical-equality verification on digest hits; authoritative uses require complete digest; ephemeral `[producer generation revision]` refs defer digest with bounded pins, never persistent identity; single-owner transient assembly, `persistent!` + exclusive seal before publication.

**Observation** (v11:214-226): viewer/world/camera/space/extent/dpi/gamut + tracking clocks + predicted-display-us + head pose + views + passthrough/occlusion/reprojection/clarity/layers. Required vs preferred distinguished; required tracking/permissions refused when unavailable.

**Derivation** (v11:252-256, :264): `{:source :interpreter :profile :capabilities :output :input-position :parameters :closure}` + all varying pins; viewer-local projections never mutate shared World.

### 3.2 Layer 2 against live `yang.frontend` / `yang.stage`

**Catalog** (live `frontend.cljc`): `validate` (:127) checks portability + manifest keys (:87-98) + grammar (:101-107) + SPI ∈ #{1} (:23-25). `install` (:166) returns new catalog keyed `[id revision]`, identity on identical re-install, `:yang.frontend/revision-conflict` otherwise. `select` (:193) answers `{:status :ok :manifest m :binding b}` or typed refusals `:unknown`/`:incompatible`/`:ambiguous` (:223-229); pins match by exact `select-keys` equality; `:yang.frontend/preferred` breaks id-only ambiguity. C's four entries use the manifest shape at v11:300-311 / dao.nao.wgpu.md:310-322 verbatim (all shown fields required; `validate` enforces them). Local function bindings stay beside manifests, never in portable data (frontend.cljc:10-13; v11:313). **Gap to implement in C**: support-profile verification against *current terminal facts* is separate from catalog selection (v11:313; dao.nao.wgpu.md:324) — `select` does not do it; C adds the closure-export + capability intersection step.

**Stage** (live `stage.cljc`): value `{:in :cursor :outs :outbox :state :status}` (:7-14); `open` (:34) anchors oldest via `stream/anchor-oldest`; `step` (:63) flushes outbox first, reads until blocked/full/end, `:full` keeps identical pending value, `:blocked` keeps cursor+state, `:end` bypasses transform (:82), unexpected outcome throws (:83). Exactly matches v11:329-331 and dao.nao.wgpu.md:335. C's transforms are pure `(transform state value) → [state' [[port value] ...]]`; all dependencies resolved in the work item or pinned initial state; no port reads inside transform. Seal protocol (`{:kind :seal :generation n :count k}`), duplicate-seal/trailing-member precheck, unsealed-pending-at-end = driver fault (v11:331; dao.nao.wgpu.md:335). Generation defaults: 4096 elements or 64 MiB, two generations/port with credits; snapshot rings 4 slots/64 MiB; one open barrier per surface, two unsettled attempts (dao.nao.wgpu.md:337).

**Composer** (C-owned, pure transition + driver): consumes `[port position value]` events; driver budgets and deadline arithmetic per dao.nao.wgpu.md:339 (R5 selection shape at :341-349); barrier join by full plan identity + producer, explicit empty seals, hazard validation in authored order, painter order preserved, depth-scope sorting rules (v11:362); attachment lifetime intersection, backdrop prefix snapshot at composed device resolution, MSAA resolve before blur, outward-rounded clip bounds (v11:364); emits one closed plan + parallel derivation stream keyed by plan address.

### 3.3 Layer 3 stream vocabulary (pinned) and divergence rulings

**Normative vocabulary** = dao.nao.wgpu.md §1–§3: envelope keys all required (:20); definitions ops 1–11, pass ops 32/33, queue ops 64–84, controls 96–103 (:100-157); facts 128–142 (:163-180); enums zero-based, masks bit-zero-based, spare values rejected (:40-78); framing 40-byte NWGP header, 8-byte record alignment, section-relative blob refs (:28-36); limits table (:192-200); whole-packet two-walk validation (:186-188). Reducer `(step state event) → [state' batch-or-nil]` total/pure (:206); evidence table (:208-219); residency 512 MiB + 128/128/64/64 sublimits (:229), prospective predicate (:232-234), eviction/child-order/transient/atlas/import rules (:240-245).

**In-flight event vocabulary** (custody snapshot, for C/D driver wiring): `step` tags `:batch`, `:track-revision`, `:reclaim-result`, `:facts`, `:append` (`:full`/`:confirmed`/`:unknown`/`:rejected`), `:timeout`, `:gap`/`:loss`, `:ready`, `:atlas-result`, `:transient-acquire`, `:transient-cancel`, `:transient-destroyed` (`custody.cljc` `step-event`, read at :1045 in the 1141-line snapshot; :1121 in the 1210-line file at close of session); outputs: wire batch held verbatim until append disposition, reply envelopes with wire facts, local `:kind` actions (`:destroy-for-reclaim`, `:rejected`, `:lost`) staying within the owning terminal (`custody.cljc` `step`, read at :1064 snapshot, :1197 at close; mock.cljc:67-86 consumes exactly these). Line numbers drift while B is mid-turn — cite by function name at handoff. `mock/open` (:8), `mock/execute` (:67) with `{:submit :accept/:reject/:unknown :complete? :destroy-success? :presentation-reason}` policy, `mock/replay` (:89), `mock/accounting` (:14). **These tag names are B's driver seam, not the ratified doc's prose** ("tagged plan, control, host fact, provider fence, clock, append disposition, gap or next-turn events", dao.nao.wgpu.md:206); C/D code against the landed tags, and B's handoff documents them.

**Divergences flagged (with rulings)**:
1. **custodian vs custody** — R2. Ratified doc and v11 say `custodian` (dao.nao.wgpu.md:206; v11:368, :490); code says `custody` (custody.cljc:1). Rename at B handoff.
2. **Map-shaped example vs positional wire** — R3. v11:381-398 shows map descriptors/named operands and scalar `:request 901`; ratified form is flat positional with `[lo hi]` (dao.nao.wgpu.md:14, :20, :24). v11:376 itself disclaims the example as shorthand. No design change needed; implementers must not emit the example shape.
3. **Symbolic vs resolved surface** — R4. v11:379/:393 `[:window 3]` is plan-layer symbolism; header surface is the resolved slot (dao.nao.wgpu.md:20); present inherits the sole binding (:20, :159).
4. **Selection vs barrier records** — R5. v11:353-357 is compiler-private barrier data (:350 says so); the cross-branch frozen selection is dao.nao.wgpu.md:341-349. C emits the latter to geometry; the former never leaves the composer.
5. **`:requirements` missing in code** — R6. Ratified at dao.nao.wgpu.md:9 and required at admission (:211); zero hits in custody snapshot. B handoff gate.
6. **Module digest algorithm** — §2.2 above. P1 `source/content-hash` is SHA-256 (p1 source.cljc:8-14); wire `shader-module` digest is BLAKE3-256 (dao.nao.wgpu.md:106, :123). C computes both for their distinct roles; no conflict once separated.
7. **Browser LOC / native symbols are budgets, not gates** — v11:449 ("Size alone never blocks release"), :547. Report actuals; W2 + workloads + retirement are the cutover gates.

## 4. Benchmark binding under Rulings 1–3

Binding source: `1797321046236-architect-p0-pacing-ruling.qwen4-max.findings.md` (effective immediately for all P2 gate comparisons). Implementation status verified this session: **none of it has landed**; P2-Pre owns it (R12).

**Normative regime (Ruling 1, findings :33-50)**: §9 falsifiers "Warm p95 ≥ 1.5 ms" (v11:525) and "≥ 2.0 ms" (:526) evaluate **`:spin` work-time p95 only**, CLJS and Jolt. `:sleep` is mandatory dual-reporting for CLJS, informational only — never a gate input. The r5 CLJS sleep "Falsified" labels (baselines :70, :102) are reclassified informational; spin rows (:69, :101) stand as P0 verdicts.

**P0 anchors (baselines blob `4c4bba2c`, gate table :5-8)**:
| Workload | Runtime | P0 spin p95 (ms) | P0 verdict | P2 falsifier |
|---|---|---:|---|---|
| Sparse UI | CLJS | 1.249208 | Pass | < 1.5 ms |
| Sparse UI | Jolt | 4.227000 (pre-r5, sleep-regime) | **DISCARDED as gate input** (Ruling 2.3) | fresh spin anchor required first |
| Game | CLJS | 1.717708 | Pass | < 2.0 ms |
| Game | Jolt | 3.566000 | Falsified (valid normative baseline) | < 2.0 ms |

**Hard prerequisite (Ruling 2.3, findings :57)**: before any P2 Sparse comparison, P2-Pre re-captures Jolt Sparse under the r5 driver with `P0_PACING=spin`, full `:command`/`:measured-at`/`:pacing` metadata, direct- launcher identity gate (baselines :40-48; `bb.edn:100-104` → `src/dev/jolt_target_run.clj:65-77`), artifact `sparse-jolt-spin.edn/.log` matching `game-jolt-spin.*`. Verified absent today. **Wave D's Sparse gate is blocked until this lands** — D does not re-capture it (R12).

**Deadline accounting (Ruling 3, findings :59-67)**: P2-Pre re-anchors successor deadlines after untimed audit/GC (`p0_sparse.cljc:96`, `p0_game.cljc:196` → post-boundary `(common/now)`), tags boundary-successor frames, reports raw + adjusted misses + split; predicate `p0_common.cljc:73-75` (work + jitter > 8.3333 ms) unchanged for non-boundary frames. Game boundary set enumerated from code: audit successors 502…9502, forced-GC successors 1001/5001 (findings :67) — not assumed equal to Sparse's 19. D's `p2_*` drivers use corrected accounting from the start and enumerate their own boundary sets.

**Mandatory telemetry per gate record (Ruling 1, findings :42-46)**: work p50/p95/p99 + per-phase (assembly/validation/hash-or-seal/publish) totals and percentiles; start-jitter p50/p95/p99/max; deadline misses raw + adjusted + boundary split; GC collections/pause, allocation metric, post-GC live bytes at frames 1,000/5,000/10,000; `:pacing`, `:measured-at`, `:command`; warmup 200, frames 10,000, hz 120, nearest-rank percentiles, pacing-qualified result stems (`p0_common.cljc:149-152`; SPEC.md:59-61). Sleep-regime jitter drift P0→P2 on the same pin is a cadence observation feeding §9 Cadence and the :545 deadline-policy pin — never an admission falsifier.

**Hardware pin (like-for-like, findings :48)**: MacBookPro18,3, Apple M1 Pro (6P+2E), 16 GB, macOS 26.7.3 (25G342), Darwin 25.6.0; Node v26.1.0, CLI 1.12.4.1602, bb 1.13.225, Java 21.0.2, Chez 10.4.1, shadow-cljs release build mode; Jolt bootstrap `45fe5194…` (`dev-g45fe5194`), sibling bootstrap at `datomworld-yinvm-transient/build/tools/jolt`. On-disk evidence: `bench/postgraphics/results/env.edn:1-5`, `results/env-jolt.edn:1`. Fresh `sh bench/postgraphics/capture-env.sh` per gate round (SPEC.md:64-66). Same fixture + source hashes as P0 for the comparison arm; absolute bounds at :525-526 remain the falsifiers.

**Launch commands** (SPEC.md:20-37; baselines :27-55): CLJS from `bench/postgraphics/`: `clj -M:cljs -m shadow.cljs.devtools.cli release sparse` (D adds `p2-sparse`/`p2-game` builds), then `P0_PACING=spin P0_COMMAND='…' node --expose-gc ../../target/p2-sparse.js` (`--expose-gc` required for `force-live!`, SPEC.md:28-29). Jolt from repo root: `. build/tools/jolt-env.sh; export JOLT_TARGET=chez; "$JOLT_HOME/bin/jolt" -Srepro -M:jolt -e '(println "jolt-target: chez")'` identity preflight, then `P0_PACING=spin P0_COMMAND='…' "$JOLT_HOME/bin/jolt" -Srepro -M:jolt bench/postgraphics/p2_game_jolt.jolt`. Note: the P2-Pre brief references a launcher script `bench/postgraphics/bench` that **does not exist** (only an empty nested dir); use SPEC/direct-launcher commands above.

**W2 (R13)**: `p0_w2.cljc` + `p0_w2_jolt.jolt` exist; P0 results `w2-jolt.edn`, `w2-packing-jolt.edn` are the matched frozen-baseline traces. P2 runs the generic-flat-packing arm on the same machine/build mode (SPEC.md:132-138), warm 200, 3×2,000, monotonic admitted-plan→final-contiguous-bytes excluding FFI/GPU wait, GC + separate end-to-end reported (v11:537). Record both bounds; deletion requires both at P3 (v11:537, :509).

**Provenance (R14)**: archive the baselines doc to master; re-pin r5 source hashes at P2-Pre land (recorded SHA-256s mismatch landed files; line content matches the ruling's citations). Every P2 gate record cites: archived baselines doc, fresh env capture, fixture addresses, profile, seed, source hashes, raw timing distribution, peak ledger values, refused cases (v11:516).

## 5. P2 exit checklist

Orchestrator fills Status per wave (☐ open / ◐ in flight / ☑ passed / ✗ falsified / ⏸ deferred-with-open-gate). A skipped platform leaves its gate open (v11:516). Gate ladder per R18; suite-scale runs on shiva/jupiter.

| # | Gate | §9 / §8 source | Wave | Status | Evidence required |
|---|---|---|---|---|---|
| 1 | Semantic purity (CLJ/CLJS/CLJD/Jolt vectors; profile install w/o core edits; cycles/leaks) | :520 | A | ☐ | 4-runtime hash equality + refusal fixtures |
| 2 | Compiler boundaries (Layer 1 alone; four siblings; typed refusals; dep audit; standalone compute) | :521 | C (+B audit) | ☐ | catalog replay + requires-closure audit |
| 3 | Static stages (stall/unblock order; seals; premature end; gap; failed specialization) | :522 | C | ☐ | exact-order trace comparison |
| 4 | Cadence (120 Hz; stalled static; idle World; tracking overwrite; late XR pose; late candidate/fragment; surface rollover) | :523 | C | ☐ | replay fixtures, one submission/attempt |
| 5 | Sparse UI admission — CLJS spin p95 < 1.5 ms | :525 + Rulings 1–3 | D | ☐ | gate record vs 1.249208 anchor, full telemetry |
| 6 | Sparse UI admission — Jolt spin p95 < 1.5 ms | :525 + Ruling 2.3 | D (blocked on P2-Pre) | ☐ | fresh `sparse-jolt-spin` anchor first |
| 7 | Game admission — CLJS spin p95 < 2.0 ms | :526 | D | ☐ | vs 1.717708; transient/alias/digest checks |
| 8 | Game admission — Jolt spin p95 < 2.0 ms | :526 | D | ☐ | vs 3.566000; retained-snapshot stability |
| 9 | Model binding (heat-ramp CPU+WGSL; velvet; divergent/recursive negatives) | :527 | A+C+D | ☐ | parity within tolerance; browser validation |
| 10 | Cache and custody (mock traces ported; 16-image pan; two surfaces; child/parent failure; digest hits; drain failures) | :532 | B (D Chrome replay) | ☐ | 4-runtime traces + Chrome demo |
| 11 | Atlas and transients (256 uploads; suspended reader; B/C contention; cap crossing ±drain) | :533 | B | ☐ | reducer traces |
| 12 | Geometry (path/math/font/packing/raster; halos 0.29/0.07/0.00; dashes; six-byte indices) | :530 | A+C (+D shaping) | ☐ | ported suites green |
| 13 | Composition (masked opacity; projective clip; MSAA; transmission; two portals; HUD) | :531 | C+D | ☐ | fixture renders + oracle |
| 14 | Streams & observation — P2 subset (attach/detach/contrast; bidi/caret/preedit; focus/drag; raycast skinned occluder) | :529 | C+D | ☐ | provider-shaped fixtures (R10) |
| 15 | Peer honesty (Chrome canvas/gpu/web tests; CLJD emulator+device; forced init failure; mixed frame) | :535 | D | ☐ | no blank success/silent downgrade |
| 16 | W2 encode — matched record (both bounds reported) | :537 | D+B | ☐ | 3×2,000 Jolt runs, same pin |
| 17 | Chrome parity (P2 scope, R20) | :508 | D | ☐ | readback ≤2/255 vs CPU oracle |
| 18 | Browser tests + isolated peer builds | :508 | D | ☐ | `bb test:cljs`/`bb test:cljd` green; standalone builds |
| 19 | Cross-runtime traces (same plan: CLJ/CLJS/CLJD/Jolt mock + Chrome) | :508 | B+C+D | ☐ | identical decoded operations |
| 20 | v10 fully buildable; `lowering.cljc` untouched | :508, :484 | all | ☐ | byte-diff + frozen suite green + Mac demo |
| 21 | Executor LOC report + projected net CLJS reduction (excl. frozen baseline) | :508, :449 | D | ☐ | report (not a pass/fail gate) |
| 22 | Stop on domain dispatch in executor | :508 | D | ☐ | static audit + reviewer sign-off |
| 23 | Visual demo gate: `bb demo:p2-chrome` interactive + `bb demo:p2-headless` assertions | brief :24,:31; R16 | D | ☐ | exact launch commands §2.3.4 |
| 24 | P2-Pre prerequisites landed (re-anchor + tagging + Jolt Sparse anchor) | Rulings 2.3/3 | P2-Pre | ☐ | corrected drivers + `sparse-jolt-spin.*` |
| 25 | Wave B handoff gate (R2 rename, R6 requirements, goldens A–F, dep audit) | §2.0 | B | ☐ | handoff checklist |
| 26 | G4 slow tier at phase boundary (remote) | build-n-test.md:314-316 | orchestrator | ☐ | `bb test:slow` / `test:all` on shiva/jupiter |
| 27 | Independent cross-family reviews complete for every landed slice | team.md:248-257, :270-275 | orchestrator | ☐ | review findings archived |

**§8 P2 exit clause verbatim** (v11:508): "Compiler boundary and cadence checks, cross-runtime traces, both admission benchmarks, custom materials, Chrome parity, browser tests and isolated peer builds pass. Report actual executor LOC and projected net CLJS reduction excluding frozen baseline. Stop on domain dispatch in executor." Rows 2–4, 5–8, 9, 17, 18, 19, 21, 22 map it directly; rows 1, 10–16, 20, 23–27 are the binding §9/demo/ladder additions.

## 6. Risks and deferred work

### 6.1 Deferred to P3 (with §-reference)
- **Retirement/deletion**: `lowering.cljc`/`validation.cljc` replace (:484); `wgpu_renderer`/`mock_wgpu` delete after transplant (:490); `wgsl.cljc` trio + browser/native duplicate shaders (:492); `binary.cljc` + `src/jolt/dao/postgraphics/wgpu.jolt` (:493); `web/gpu*`, `web/pipeline`, `web/wgsl` (:496); frozen Flutter GPU entry points + GPU-only assets (:498); old wire branches Layout-1/2, opcodes 0x15..0x1e (:500; still live in `replay.rs:64-72, :113-186`). All require replacement gates + three-workload parity + W2 both bounds + Mac demo + GUI contract migration + standalone Canvas builds (:509).
- **Native proof**: explicit layout probes, compute, NV12/P010 vs R8/RG8/R16Uint planes on Metal/Vulkan/D3D12, Chrome conversion check, codec+replay implementation, unchanged-executor workload replay (:509); Terminal portability gate (:524); Native boundary gate (:534) — Rust tests + `wgpu_dispatch_check.jolt` golden suite.
- **Owner ratifications**: Flutter Android GPU retirement + workload disposition at P3 sign-off (:498, :509). Explicit, never implied.
- **Three workloads** (nested stencil UI + outlined curved text; skinned glTF PBR; YUV planes + 3D + overlapping UI) with offline fixtures (:536, :541); Retirement audit of all 21 baseline test files (:539).
- **Jolt/native HarfBuzz shaping** (R10) — gate rows stay open until bound (:516).

### 6.2 Deferred to P4 (with §-reference)
- Flow normalization + `:single-writer?` + boot writer leases (:291, :510); Flow & endurance gate (:538); remote session fencing (:510, :524 P4 clause).
- `dao.gltf`/`dao.video` namespaces (neither exists in src, :488); production loaders/decoders (:510); `dao.engine` simulation field integration (:510) and the Physics gate (:528) — physics advances independently and P2 World merely references pinned field revisions (:50, :206).
- Full GUI rounded shapes/shadows/styled runs/backdrop/blends through semantic definitions (:510) — P2 emits the schema; P4 completes effect coverage.

### 6.3 Active risks (orchestrator action)
1. **P2-Pre is the critical path and has produced nothing twice.** Ruling 2.3's Jolt Sparse anchor blocks gate rows 6 and (by like-for-like provenance) the credibility of row 5. Resume or re-dispatch P2-Pre before Wave D's bench slice; do not let D duplicate it (R12).
2. **P1 not merged.** C's shader-dependent gates need `dd193013` on master; shiva `p1-gates` had `test_changed_rc=2` escalated to full lanes (orchestrator-logs/1797353595:13). Sequence P1 merge before C integration gates.
3. **Custody contract gaps at handoff**: R2 naming, R6 `:requirements` absent in snapshot. The worktree is actively growing — re-verify at handoff, not against this snapshot.
4. **No HarfBuzz seam exists anywhere in `src/`** (grep verified). v11:278 makes pinned shaping a P2 supply obligation across JVM/browser/Dart. This is a staffing item, not a design ambiguity: D's host-adapter slice must include shaper procurement (pinned HarfBuzz + font data, WASM build, Flutter Paragraph + UTF-16 range conversion). If it cannot land in P2, rows 12/14 stay open and P2 exit blocks — no silent scope cut (R10, :516).
5. **Peer-migration behavior sensitivity (R7)**: removing Flutter shell GPU routing changes `:gpu` semantics to visible refusal. Baseline `flutter_test.cljd` GPU coverage must be re-pointed to the frozen namespace directly, not deleted (:535, :539). Owner override of R7 (e.g., keeping a frozen shim delegation) is the only alternative that preserves shell GPU routing; it adds a compatibility seam and is not recommended.
6. **Provenance drift (R14)**: baselines doc off-master + r5 hash mismatch. Repair before P2 comparisons so gate records are auditable.
7. **Wide-change routing**: D's `shadow-cljs.edn`/`bb.edn` edits trigger exit-2 (build-n-test.md:96-99) → G2 becomes the full quick lane remotely. Budget shiva/jupiter time accordingly; one lane set per machine (build-n-test.md:62-64).
8. **CLJD standing rules**: proxy unset for Dart runs (handoff :37-44); one Dart lane per machine (build-n-test.md:32-34).
9. **u64 pair discipline across hosts**: every reducer u64 is `[lo hi]` on CLJ/CLJS/CLJD/Jolt incl. traces and hash inputs (dao.nao.wgpu.md:24; v11:453). Never flatten through JS Number; `word.cljc:32-78` is the checked arithmetic seam. CLJS bundle safety: the executor must not pull `dao.postgraphics.*` into its closure (v11:52; audit per dao.nao.wgpu.md:7).
10. **Atlas R→R+1 and two-surface/16-image accounting** are already exercised in B's snapshot tests (`custody_test.cljc:191, :251, :265`); D's Chrome replay must reproduce them on real WebGPU, not just mock — the §9 :532 falsifiers (premature debit, stolen reservation, lost pins, duplicate resume) are device-evidence gates.

### 6.4 Review decisions still requiring evidence (v11:543-547)
- Per-device memory limits/frame/blob sizes/deadline policy/color tolerances: P0 pinned the 512 MiB profile + limits table (dao.nao.wgpu.md:192-200, :229) and the pacing ruling pinned deadline accounting; **measured-workload sizing of channels remains open** (:545) — P2 gate records must report peak ledger values and occupancy so P3 can size production channels.
- Browser handoff vs display vs GPU completion vs external release milestones: each surface adapter must state its provable milestone before enabling input/reuse (:546; dao.nao.wgpu.md:355). D's executor declares `browser-handoff` only.
- Size targets are budgets; W2 + three unchanged-host workloads + correct retirement are the cutover gates (:547). Flutter consumer-release evidence stays outside this roadmap (:463-471, :547).

---

*End of blueprint. All rulings R1–R20 are subject to Owner override. No files other than this findings file were modified; no commits, merges, pushes, or full `bb test` runs were performed.*