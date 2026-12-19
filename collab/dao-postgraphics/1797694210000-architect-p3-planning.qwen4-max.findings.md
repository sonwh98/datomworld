Completed-GMT: 2026-12-19 15:32:47 GMT
Completed-Local: 2026-12-19 22:32:47 +0700
Coding-Agent: qwen
Model: qwen4-max
Session-ID: pending (qwen4-max; brief 1797694210000; Layer-3 ruling thread continuation)

# P3 phase planning — unit breakdown under the owner's shared-core / effect-boundary directive

Role: Lead System Architect. READ-ONLY except this file; no code/doc/harness edits. The owner
directive (2026-12-19) is BINDING design law: web and native share maximal `.cljc`; the only
web/native difference is the host boundary, expressed as algebraic effects. Ratified items
(W §5.1/§6/§8.2/§9, V §§7–9) are not re-litigated.

**Refs.** `W:`=docs/design/dao.nao.wgpu.md · `V:`=docs/design/dao.postgraphics.v11.md ·
`B:`=src/cljc/dao/nao/wgpu/boundary.cljc · `C:`=src/cljc/dao/nao/wgpu/command.cljc ·
`WEB:`=D2 worktree src/cljs/dao/nao/wgpu/web.cljs · `KG:`=docs/agents/known-gaps.md ·
`G29:`/`GWGSL:`=gemini findings 1797691298001/…000 · `DIG:`=scope digest 1797664151000.

**BLUF.** The D1 shared core (`B:` 1126L reducer, `C:` 418L codec, ledger/word/mock) already
implements the effect algebra: the portable reducer emits effect *descriptions*
(`:dispatch`/`:destroy`/`:teardown`/`:return-lease`, B:586,610,800,910,1029) and the host seam
is a thin interpreter (WEB:262–300). P3 adds a second host (jolt) that interprets the SAME
vocabulary; no portable logic forks. wgpu-rs 29 gaps become handler *capabilities* negotiated
in `:ready`, never portable branches. Retirement (U7) stays blocked until parity + owner
ratification; U0–U6 run concurrently with P2 close-out.

**D2 audit incorporation.** `1797692*-reviewer-d2-shared-core-audit…findings.md` is ABSENT at
dispatch (only the 235 KB stdout.log + prompt exist; no findings in master or the D2 worktree).
The web seam itself is unmerged (D2 worktree only; master has the D1 core). P3 native design
MUST ingest the D2 consolidation rules on arrival so both hosts follow one ratified template;
U2 is gated on that ingestion (see §3). Any D2 DIVERGENT finding becomes a P3 host-design rule.

**Ledger citation note.** The brief's "rows 543–545" map to jolt/yang.clojure rows in `KG:`,
not P3. The operative P3 ledger rows are `KG:616` (w0a defect), `KG:617` (web-seam hardening),
`KG:618` (plane-upload video), `KG:619` (depth/SurfaceError/pin); cited as such below.

## 3. P3 UNIT BREAKDOWN (spine — ordered; retirement last and blocked)

| Unit | Scope | Acceptance evidence | Lane / host | Dep / P2 sign-off |
|---|---|---|---|---|
| **U0 spike** | wgpu-rs 29 capability probe; pin decision; re-target old-seam isolated Rust probe to new ABI shape (W:760–761) | capability matrix green isolated AND full-run (w0a fixed, §4); pin ratified by owner (§5); plane-vs-external + depth-readback paths chosen | shiva Vulkan / darkstar Metal | concurrent w/ P2 close-out; needs §4 shiva prep |
| **U1 codec+decoder** | bounded versioned flat codec spec (scalar layout/widths/enum tables/alignment/blob bounds, W:748–754) + portable decoder + independent Rust decoder | portable↔Rust golden agreement; full-batch rejection before effects; u64 carry/borrow; malformed-batch vectors (W:993–998, V:523) | JVM+Jolt+cargo | dep P2 canonical codec `C:405–410` (merged D1, available); concurrent |
| **U2 seam FFI** | NEW src/jolt/dao/nao/wgpu.jolt + native/jolt-wgpu minimal batch ABI (8 symbols, W:737–747); rewrite lib/context/replay internals, keep surface/events shell (V:483–484) | 22-export coverage audit (W:937–965); copy-in/no-unwind/short-buffer; rc→fact; dispatch/loss/prefix/present-after-acceptance tests (V:523) | Jolt + cargo | dep U0+U1 **+ D2 consolidation rules ingested**; concurrent |
| **U3 plane media** | NV12/P010 as R8/RG8+R16Uint plane resources (no zero-copy external on Vulkan, KG:618); WGSL color conversion in shared Yang corpus; offline-fixture reference | plane CPU-oracle ≤2/255; matched external-import vs plane fixture results (V:530); lease pin-through-consumer (W:694–699) | JVM oracle + shiva | dep U2; concurrent |
| **U4 probes** | explicit layouts/compute/depth-readback/headless readback on 4070/shiva + Metal/darkstar; depth via Depth32Float or R32Uint blit (KG:619) | per-backend probe matrix; depth-aspect workaround proven; readback stride/padding ≤2/255 (W:443–449) | shiva Vulkan / darkstar Metal | dep U2+U3 + §4; concurrent |
| **U5 replay+parity** | replay Yang output headless/native/Chrome, unchanged executors; 3 workloads A/B/C (V:525) | cross-host §9.5 gate CLOSES (jolt leg, W:1004–1009); peer honesty; SDR ≤2/255 vs peer+CPU | shiva + darkstar + headless | dep U4 + P2 composer/fixtures; **needs P2 browser leg** |
| **U6 W2 native** | native codec qualification: 2 ms absolute re-owned from P2 (W:1023–1026), native encoder fed prepared admitted command objects | steady p95 ≤2 ms + independent Rust reader + per-frame byte parity (V:526) | Jolt quiet-host | dep U1+U2; concurrent |
| **U7 retirement** | GUI contract update + flat-op producer removal; verify standalone Canvas/Flutter peers; atomic cutover, rebuild, LOC audit; delete baseline wire/shaders/21 tests (V:486–489,528) | umbrella gate (V:498): 3-workload parity + W2 + dispatch + Mac demo + GUI/Canvas migration + standalone builds + **owner ratification**; falsifier V:528 | all | **BLOCKED** until U5+U6+Mac demo+owner gates (§5); hold baseline on any failure |

Concurrency rule: U0–U6 may run alongside P2 close-out; only U7 waits on parity + owner
ratification (W:931–933). U2 must not start before the D2 audit's consolidation rules land,
or the native seam risks re-creating a divergence the audit just removed.

## 1. SHARED-CORE COHERENCE MAP

Hard rule: host files (`web.cljs`, `wgpu.jolt`) hold ONLY effect handlers + marshaling;
portable programs emit effect DESCRIPTIONS (mirroring B:'s `:effects`). Duplicated logic is
rejected with the consolidation alternative below.

| P3 capability | cljc-portable (shared, reuse via require) | host-only (handler / marshal) |
|---|---|---|
| native FFI seam | ingress reducer + evidence interpreter B:`append!`/`event`; admission/residency/pin/retirement; effect emission B:586–1035 | jolt FFI: `submit_batch`/`poll_facts` C calls, context-ptr ownership, rc→fact classification, flat-codec (de)serialize call |
| flat codec + Rust decoder | codec SPEC + golden vectors + portable decoder; canonical identity codec C:405–410; full-batch validation logic | independent Rust decoder in native/jolt-wgpu — a verification PEER (Axiom 2, W:102–112), not a feature fork; must AGREE on goldens (W:997–998) |
| external/plane import fallback | lease pinning B:`acquire-lease`/`release-lease-backing` (589–610); plane validation B:226–260; color-convert WGSL in Yang corpus; capability data | import resolver: Metal IOSurface bridge / Vulkan ash hal-dmabuf / plane-upload staging; report `:external-texture` absent (G29 #4386/#9801) |
| headless readback | `readback-plan` B:490–506; staging charge + stride/padding math; readback correlation B:990–1006; timeout policy | `map_async`/`poll`, `copy_texture_to_buffer`, sealed-byte copy-out; depth-aspect workaround (KG:619) |
| surface handling | `surface-plan` B:508–528; generation discipline; presentation credit; same-task present policy W:598–612; milestone join | `create_surface`/`configure`/`get_current_texture`; `CurrentSurfaceTexture`→fact classification; drop-before-configure; attach/detach FFI |
| replay | mock oracle (command-map) wrapping B:; canonical bytes; fact arrival-order capture W:236–237 | replay.rs generic object tables + native execution; headless/native/Chrome replay drivers |

Consolidation alternative for any proposed duplication: move the decision into `B:`/`C:`/
ledger and emit an effect or capability datum; the host only interprets. The independent Rust
decoder is the ONE sanctioned second implementation — it is an independence gate (like the
CPU oracle / mock peer), bounded by golden agreement, not a divergent feature path.

## 2. EFFECT-BOUNDARY SPEC

Shared effect-operation vocabulary (emitted by B:, interpreted identically by both hosts):

| effect (B: site) | shape | handler obligation (both hosts) |
|---|---|---|
| `:dispatch` (586,624) | `{:effect :dispatch :command c}` | same-task acquire→encode→submit-once→present/handoff (W:598–605); emit `:dispatched` (provisional seq) then `:submitted` (irrevocable). Native: acceptance from sync submit index; browser: after request-scoped validation (W:579–585) |
| `:destroy` (800) | `{:effect :destroy :backing b :request r :child ch}` | child-before-parent teardown (W:683–684); return `:destroyed`/`:destroy-failed` evidence; debit only on parent success |
| `:teardown` (981,1029,1032,1035) | `{:effect :teardown :epoch e}` | fence epoch, drop all SurfaceTextures before Surface/device drop (G29 #9277), join worker threads before exit (#8365); return `:teardown-proven` |
| `:return-lease` (610,910) | `{:effect :return-lease :lease l [:epoch e]}` | release once after every consumer + external fence settles (W:694–699); isolated-epoch leases wait for `:provider-fence` |

Evidence fed back via `boundary/event` (B:912–1102): `:destroyed`/`:destroy-failed`,
`:teardown-proven`, `:provider-fence`, `:readback-unmapped`/`:readback-delivery-settled`/
`:readback-cancel`, `:drain-failed`, plus the 14 public facts (W:480–495). No callback reaches
portable code (W:122–125); presentation/map/poll/loss arrive ONLY as fact deposits.

Handler obligations both hosts must satisfy: same-task acquire/submit/present-as-implicit
(presentation is a `:presented` fact, never a portable call); non-blocking `map` (callback only
enqueues a fact); bounded `poll` (one host poll/turn, W:799); teardown fences (child-before-
parent, lease fences, thread-join). `WEB:262–300` is the reference interpreter; the jolt host
mirrors this `effect!`/`apply-output!`/`event!` shape over FFI. (WEB currently lacks a
`:return-lease` arm — falls to nil; the D2 audit must disposition this before U2 copies it.)

**wgpu-rs 29 differences = handler capabilities + negotiation, NOT portable branches.**
Reported in `:ready` `:features`/`:limits` (W:482) and consumed as data (B: already gates on
`[:options :features]` for `:float16-filterable`/`:storage-read-write`, B:310,318):

| wgpu-rs 29 gap (G29) | capability datum | portable expression (no host branch) |
|---|---|---|
| no ExternalTexture / multi-planar dmabuf on Vulkan (#4386/#9801) | `:external-texture` absent → plane-upload only | emit ordinary R8/RG8+R16Uint plane resources (W:311–314); handler resolves lease→planes |
| depth24plus depth aspect not CPU-readable (#3205) | `:depth-aspect-readback` absent | readback targets Depth32Float or shader-blit R32Uint; portable `readback-plan` unchanged |
| SurfaceError removed → CurrentSurfaceTexture (#9141/#9257) | handler classifies Success/Suboptimal/Outdated/Lost | portable sees `:presented` `:ok`/`:outdated`/`:failed` + `:lost` facts only |
| storage-texture R/RW/Atomic native-only feature | `:storage-read-write` feature flag | bind validation already feature-gated (B:318); refuse `:unsupported` if absent |
| ErrorScopeGuard !Send/!Sync; MapMode::Write→WriteOnly (#9042) | handler keeps scopes single-thread; installs on_uncaptured_error pre-FFI | portable never sees error scopes; map staging is host marshaling |

WGSL divergence (GWGSL) is a **shared Yang corpus authoring rule**, not a host fork: one
`wgpu/shaders/*.cljc` corpus (V:481) avoids subgroups (`enable subgroups` Naga/Tint inversion
#8202), `f32(f16(x))` rounding reliance, `asinh/acosh` large/negative on HLSL (#11470),
Inf/NaN literals, `uniform_buffer_standard_layout`, `unrestricted_pointer_parameters`,
unpadded vec3 struct arrays, unclamped MSAA `sample_index`; Metal `discard` NaN (#10446) and
depth-stencil read-only ops (#8030) get conservative authoring. Backend residual differences
are capability-negotiated, never per-host shader copies (V:528 falsifier: any native `.wgsl`
or per-host fork fails retirement).

## 4. SHIVA PREP LIST

- **w0a isolation defect (KG:616, BLOCKER for U0/U4).** `w0a_capability_matrix` cross-test
  device-lost contamination on shiva RTX 4070 SUPER / driver 580.196.07: `w0a_hdr_format_matrix`
  fails full-run (`create_context failed (-5): Parent device is lost`), passes isolated. Fix:
  per-test instance isolation OR device-lost recovery + serialization. Re-target this probe to
  the new ABI (W:760–761). shiva is the mandatory Vulkan-leg gate host.
- **Driver/toolchain checks.** NVIDIA 580.196.07 known exit segfault/deadlock (#8365) → join
  Device-owning threads before exit; Vulkan device-loss Surface drop panic (#9277) → drain
  SurfaceTextures first. wgpu-rs MSRV 1.87.0; pin decision §5. ash available for hal-dmabuf
  fallback if U3 chooses it. Confirm `cargo` 21-bin lane green isolated before full-run.
- **Reboot-idempotent lane scripts.** shiva overnight reboot killed chain1 mid-CLJS (tracker
  1797364200000:60); lanes must checkpoint per-stage and resume idempotently (bank rc=0 stages,
  re-fire only incomplete). GPU-less jupiter = software path only (21/21); browser/WebGPU
  qualification runs only on darkstar (KG:615) — provision a browser node or honor the constraint.
- **Quiet-host capture rule.** U6 W2 + admission anchors need idle-window 3-run median ≤5%
  spread (V:505); contended p95 citable for falsification only, never as regression baseline.

## 5. OWNER-DECISION QUEUE (pre-framed for P3 sign-off)

| # | Decision | Recommendation | Authority |
|---|---|---|---|
| 1 | **Flutter Android GPU retirement + workload disposition** | RATIFY retirement after U5 parity; Canvas stays supported; explicit unavailable-GPU requests fail visibly; keep peer texture helpers independently | V:487,498; W:931–933 (BINDING gate) |
| 2 | **wgpu-rs pin: 29.0.0 vs 29.0.4 vs 30.x** | PIN **29.0.4** (restores Metal `Queue::as_raw` #9560 + macOS sandbox fix #9415 + Vulkan memory-model fix #9741); defer 30.x (mapped-buffer UAF #10593, plane copies #9551) to a later ruled upgrade | KG:619; G29 #5 |
| 3 | **D3D12 provisioning** | No Windows gate host named (shiva=Vulkan, darkstar=Metal/browser). Either provision a D3D12 host or DECLARE the D3D12 leg gate OPEN (skipped platform leaves gate open, V:505); do not silently claim coverage | V:498,505; DIG probe row |
| 4 | **HDR tolerances pin** | Pin separate linear HDR tolerances BEFORE runs (SDR ≤2/255 already ratified); needs authority sign-off pre-run | V:525 |
| 5 | **Scope-contraction investment revisit** | If product contracts to baseline rendering, revisit P3 investment with owner after P1; bounds U3–U6 spend | V:501 |

Sign-off boundary: Flutter consumer-release evidence stays OUTSIDE this roadmap (V:536).
Retirement (U7) executes only after items 1–4 resolved + U5/U6/Mac-demo/GUI-Canvas gates green;
hold baseline on any failure (V:498).