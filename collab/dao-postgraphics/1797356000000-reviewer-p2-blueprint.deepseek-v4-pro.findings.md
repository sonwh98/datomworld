Completed-GMT: 2026-12-15 18:25:00 GMT
Completed-Local: 2026-12-16 01:25:00 +07
Coding-Agent: deepseek
Session-ID: pending (provider-generated; ZCode reviewer-deep subagent)
# Task: Adversarial review — Phase P2 execution blueprint (r2)
Role: Adversarial Code Reviewer and Security Auditor
Implementers:
- Model: deepseek-v4-pro | Assigned: 2026-12-16 00:58:00 +07 | Status: completed | Rationale: blueprint is Qwen-authored (qwen4-max, sess_9ec341e6-1e62-4fd7-8daa-c5f2b1e77b6c); team.md:254-256 requires non-Qwen reviewer

---

# VERDICT: APPROVED-as-wave-contract (with conditions)

The blueprint `collab/dao-postgraphics/1797353841000-architect-p2-blueprint-r2.qwen4-max.findings.md` is a faithful, executable wave-dispatch contract. All 20 rulings are §-grounded; the ownership matrix is file-disjoint; every §9 P2-binding row maps to exactly one exit-checklist row and the §8:508 exit clause is fully covered; Rulings 1–3 are correctly propagated into §4. I found **one P1** (a now-stale critical-path status claim that will cause a duplicate P2-Pre dispatch if acted on), **one P2** (R10 defers the "native" half of the v11:278 "JVM/native" shaping obligation to P3 without Owner ratification and §6.3 risk #4 misquotes the source), and a P3 cluster of citation drift (all within the blueprint's own "cite by function name at handoff" hedge). None of these falsify the wave contracts for A/C/D; they are dispatch-sequencing and ratification conditions, not rework conditions.

Conditions to attach on approval:
1. (P1) Orchestrator MUST NOT re-dispatch P2-Pre without first reading `git -C /Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling status` and the live r2 session (PID/session `1136223C-A295-4BE0-B803-597B534E73DB`); the Ruling-3 re-anchor + boundary-successor tagging now EXISTS in that worktree (uncommitted `M` on p0_common/p0_sparse/p0_game).
2. (P2) R10's Jolt/native-HarfBuzz deferral to P3 needs an explicit Owner-rating item, not the boilerplate "subject to Owner override"; correct §6.3 risk #4's "JVM/browser/Dart" paraphrase to "JVM/native".
3. (P3) At handoff, re-pin the drifted line citations (list in §5) by function name.

---

## 1. Citation integrity — 36 samples spot-verified

All `file:line` claims that a ruling or gate depends on were re-checked against the live tree at `81c9a588` (main), the custody worktree at `81c9a588`+untracked, the p1-shaders worktree at `dd193013`, and the p2-bench-ruling worktree at `81c9a588`+uncommitted. Result: **34 accurate, 2 drifted** (both drift items are non-gating; see §5).

| # | Blueprint claim (file:line) | Verified | Disposition |
|---|---|---|---|
| 1 | v11:508 §8 P2 exit clause verbatim (compiler boundary, cadence, cross-runtime traces, both admission benchmarks, custom materials, Chrome parity, browser tests, isolated peer builds, LOC report, stop-on-domain-dispatch) | read | ACCURATE |
| 2 | v11:514-547 verification matrix; v11:520-539 row anchors | read | ACCURATE |
| 3 | dao.nao.wgpu.md:206 `dao.nao.wgpu.custodian/step` total/pure | read | ACCURATE |
| 4 | dao.nao.wgpu.md:341-349 frozen selection shape | read | ACCURATE |
| 5 | dao.nao.wgpu.md:192-200 limits table (512 MiB residency at :229, 128/128/64/64 sublimits) | read | ACCURATE |
| 6 | dao.nao.wgpu.md:9 `:requirements` ordered tuples; :211 "Plan admitted — Validate all requirements" | read | ACCURATE (R6 grounded) |
| 7 | dao.nao.wgpu.md:7 zero deps on `dao.postgraphics.*`/`yang.*`/`yin.vm`; v11:52 same | read | ACCURATE |
| 8 | dao.nao.wgpu.md:474 acceptance ≤2/255 per channel (SDR); R20 anchor | read | ACCURATE |
| 9 | v11:244, :486-487, :521 → four siblings wgpu/interaction/a11y/software (R1) | read | ACCURATE |
| 10 | v11:376 "small integer shorthand" (R3) | read | ACCURATE |
| 11 | v11:350 "compiler-private barrier data"; :353-357 barrier map (R5) | read | ACCURATE |
| 12 | v11:497-498, :461, :535 peer dual-entry + explicit-`:gpu`-fails-visibly (R7) | read | ACCURATE |
| 13 | v11:278 "P2 supplies pinned HarfBuzz and font data for JVM/native … WASM … Flutter Paragraph" (R10) | read | ACCURATE as anchor — but see P2 finding: R10 splits "JVM/native" and defers "native" |
| 14 | v11:449 "Size alone never blocks release"; :547 budgets-not-gates (R20/§3.3-7) | read | ACCURATE |
| 15 | v11:537 W2 falsifier + "Require both bounds before deleting baseline" (R13) | read | ACCURATE |
| 16 | `src/cljc/yang/frontend.cljc`: validate :127, install :166, select :193, SPI :23-25, refusals :28-33 | grep | ACCURATE |
| 17 | `src/cljc/yang/stage.cljc`: open :34, step :63, `:dao.stream/end` bypass :82, throw :83 | grep | ACCURATE |
| 18 | `src/cljc/dao/gui/compiler.cljc`: compile-ui :1584, compile :1655, flattening call :1634 | grep | ACCURATE |
| 19 | `src/cljc/dao/postgraphics/terminal.cljc`: begin-submission! :140, submission-accepted! :160, ack-presentation! :175 | grep | ACCURATE |
| 20 | `src/cljs/dao/postgraphics/web.cljs`: requires lowering :4, wgpu-renderer :6, web.gpu :14 | sed | ACCURATE |
| 21 | `src/cljs/dao/postgraphics/web/canvas.cljs`: wgpu-renderer require :15, submit-software! :406, frame-supported? :451 | grep | ACCURATE |
| 22 | `src/cljd/dao/postgraphics/flutter.cljd`: flutter.gpu :9, lowering :13, resolve-backend-mode :346 | grep | ACCURATE |
| 23 | `src/cljd/dao/postgraphics/flutter/canvas.cljd`: paint-3d! :81, requires :2-6 (dart+texture+packing+raster) | sed | ACCURATE |
| 24 | `src/dev/subsystems.edn`: dao.postgraphics entry present (~:38-40); NO `dao.nao` and NO `yang.postgraphics` prefix exist | grep (rc=1) | ACCURATE (R11 grounded) |
| 25 | `native/jolt-wgpu/src/replay.rs`: decode :23, Layout-2 opcode map :64-72 (0x15..0x1e), op dispatch :113-186 | grep | ACCURATE |
| 26 | `src/cljc/dao/jing.cljc`: canonical-bytes :177, blake3 :141-149, default `:blake3` :94 | grep | ACCURATE |
| 27 | `src/cljc/dao/jing.cljc` "registry :100" | grep → registry at :97 | DRIFTED (P3, non-gating) |
| 28 | `src/cljc/dao/host/hash.cljc`: blake3-bytes :32; `src/jolt/dao/host/hash.jolt` exists | grep/ls | ACCURATE |
| 29 | custody worktree: custody.cljc 1210 lines; `:requirements` grep = 0 hits in `dao/nao/wgpu/*` | wc/grep | ACCURATE (R6 verified) |
| 30 | custody.cljc:3-8 requires = clojure.set + dao.host.{bytes,hash} + ledger/schema/word | sed | ACCURATE |
| 31 | schema.cljc:3-7 requires = dao.host.{bytes,text} + word + jolt.scheme + cljd typed_data | sed | ACCURATE |
| 32 | schema.cljc "valid-semantic-profile? :733-754" | grep → def at :760 | DRIFTED (P3, non-gating) |
| 33 | custody.cljc step-event :1121 (1210-line file), step :1197 | grep | ACCURATE |
| 34 | p1 worktree: source.cljc content-hash = SHA-256 of WGSL UTF-8 :8-14; @ dd193013; main lacks `src/cljc/yang/postgraphics/` | grep/ls | ACCURATE |
| 35 | bench: p0_common deadline-misses :73-75; p0_sparse :89/:92/:93-94/:96; p0_game :185/:188-190/:194-195/:196 | sed | ACCURATE (Ruling 3 anchors exact) |
| 36 | bench: SPEC.md :20-37 launch, :59-66 results, :132-138 W2; capture-env.sh + results/env.edn + env-jolt.edn exist; env.edn hardware pin matches §4 | sed/ls | ACCURATE |

The Ruling 3 anchor lines (samples 35) are the ones the whole §4 regime turns on, and they match the live main tree exactly: the successor deadline is computed from `start` before the untimed `verify!`/`audit!`/`force-live!` runs, exactly as the pacing ruling describes. The r5 source SHA-256 mismatch (R14 provenance drift) was independently re-confirmed: recorded r5 hashes (`3ba207e4…p0_common`, `25335283…p0_sparse`, `79a5c6d3…p0_game`, `992464d9…p0_w2`) differ from the landed files at master (`5c7dea44…`, `b987b1a8…`, `8251eed1…`, `956e8729…`). R14 is correctly ruled.

## 2. Ruling soundness — R1–R20 vs design text

All 20 rulings were checked against v11 and dao.nao.wgpu.md. No ruling contradicts the ratified text outright; every option the blueprint forecloses has a §-anchor. The one ruling that splits a source phrase without Owner ratification is flagged below (P2).

- R1 (siblings) — grounded at v11:244/:486-487/:521. ✓
- R2 (custodian > custody) — dao.nao.wgpu.md:206 + v11:368/:490 vs custody.cljc:1 `(ns dao.nao.wgpu.custody`. Correct rename ruling. ✓
- R3 (positional `[lo hi]` wire) — dao.nao.wgpu.md:20/:24/:28-36 vs v11:376 shorthand. ✓
- R4 (symbolic vs resolved surface; attach-surface op 102) — dao.nao.wgpu.md:20/:159/:345. ✓
- R5 (frozen selection :341-349 vs composer-private barrier :353-357) — v11:350. ✓
- R6 (`:requirements` normative, absent in snapshot) — dao.nao.wgpu.md:9/:211; zero hits verified. ✓
- R7 (peer dual-entry) — v11:497-498/:461/:535. ✓
- R8 (web.cljs frozen) — v11:496/:508/:512. ✓
- R9 (wire bytes via schema/decode, no EDN shortcut) — v11:455 + dao.nao.wgpu.md:186-188/:449. ✓
- R10 (shaping split) — anchored v11:278 but **defers native HarfBuzz to P3 while v11:278 places "JVM/native" in P2** → P2 finding below. Browser-WASM and Flutter-Paragraph halves are correctly assigned to D; the Jolt/native deferral is defensible as a staffing ruling but is a text divergence that must be Owner-ratified, not silently folded into the generic override header.
- R11 (subsystems.edn serialized seam) — confirmed no `dao.nao`/`yang.postgraphics` prefix exists. ✓
- R12 (bench ownership split) — handoff:104-110. ✓
- R13 (W2 record at P2, deletion both-bounds at P3) — v11:537/:509. ✓
- R14 (provenance repair) — SHA mismatch re-confirmed. ✓
- R15 (model fixture ownership) — v11:108-110/:527. ✓
- R16 (demo) — v11:508 + brief :24/:31. ✓
- R17 (present.cljc greenfield, terminal.cljc frozen) — v11:483/:269/:508. ✓
- R18 (gate ladder) — build-n-test.md:47-64/:306-317. ✓
- R19 (xr/media/compute stubs) — v11:487/:509-510; decomposition is within v11:512 "domain representation broader than initial coverage". ✓
- R20 (Chrome parity P2 ≤2/255) — dao.nao.wgpu.md:474. ✓

## 3. Ownership-matrix disjointness and dependency arrows

File sets are disjoint at the file level (verified against the actual listed paths):

- A = `src/cljc/dao/postgraphics/{world,view,query,profile,derive,geometry,uast}.cljc` + EDIT `gui/compiler.cljc` + A tests/fixtures.
- C = `src/cljc/yang/postgraphics/**` + C tests. **No overlap with A** (A is `dao.postgraphics.*`, C is `yang.postgraphics.*`).
- D = `src/cljs/dao/nao/wgpu/web.cljs` (new, `.cljs`) + `src/cljc/dao/postgraphics/present.cljc` + kept peers (`web.cljs`, `web/canvas.cljs`, `flutter.cljd`, `flutter/canvas.cljd`) + demo + bb.edn/shadow-cljs.edn + `bench/postgraphics/p2_*` + D tests. `present.cljc` shares the `dao/postgraphics/` directory with A's greenfield set but is a distinct file, so no edit conflict.
- B = `src/cljc/dao/nao/wgpu/*` + B tests.
- P2-Pre = `bench/postgraphics/p0_*` + `p0_common.cljc` + SPEC + capture-env.sh + results.

Seams (all serialized single-editor, no parallel edit): `subsystems.edn` (orchestrator), `bb.edn`/`shadow-cljs.edn` (D sole), `bench/postgraphics/shadow-cljs.edn` (D, after P2-Pre lands), P1 shader corpus (P1 until merge, then C). No wave requires another wave's tests.

Dependency arrows match v11 §2 (v11:50/:52): C→A, C→B, D→A, D→C, D→B, D→P2-Pre(common); B→∅; A→∅ of C/D. Layer 3 (`dao.nao.wgpu.*`) has no upward dep — confirmed by the custody worktree's own `dependency_test.clj` (which reads the source import closure and rejects `dao.postgraphics|yang|dao.gui|yin.vm|dao.nao.(inference|vllm)`), and by the hand-verified requires in samples 30-31. **Note:** `schema.cljc` does reference the *data keys* `:dao.postgraphics/profile` (line 765) and `:yang.frontend/*` (lines 786-796) inside `valid-semantic-profile?`/`valid-target-manifest?` — these are keyword literals in a validator, not namespace `:require`s, so they do not violate the dao.nao.wgpu.md:7 import-closure boundary. No finding.

## 4. Gate-mapping completeness (§9 ↔ exit checklist ↔ §8:508)

Every §9 row binding P2 maps to exactly one exit-checklist row, and the §8:508 exit clause is fully covered (blueprint §5 note at :320 states the mapping honestly):

- §9 → checklist: :520→row1, :521→row2, :522→row3, :523→row4, :525→rows5/6, :526→rows7/8, :527→row9, :532→row10, :533→row11, :530→row12, :531→row13, :529→row14, :535→row15, :537→row16.
- §8:508 clause → checklist: compiler-boundary+cadence→rows2/4, cross-runtime→row19, both-admission-benchmarks→rows5-8, custom-materials→row9, Chrome-parity→row17, browser-tests+isolated-peer-builds→row18, LOC+net-CLJS-reduction→row21, stop-on-domain-dispatch→row22.
- Rulings 1–3 → §4: spin-normative regime (R1), discarded pre-r5 sparse-jolt anchor (R2.3), boundary-successor dual reporting (R3) — all propagated faithfully; the P0 anchor numbers (1.249208 / 1.717708 / 3.566000 / 4.227000) match the `4c4bba2c` baselines gate table byte-for-byte.

No §9 P2-binding row is missing or double-mapped. Terminal-portability (:524), Native-boundary (:534), Three-workloads (:536), Physics (:528), Flow (:538), Retirement-audit (:539) are correctly deferred to P3/P4 per their §-labels.

## 5. Internal consistency — custody + P2-Pre snapshot re-verification

**Custody claims (mandate #5) re-verify clean against the live worktree:**
- `custody.cljc` is 1210 lines — matches the blueprint's "1210 at close" exactly.
- `:requirements` = 0 hits inside `dao/nao/wgpu/*` (scoped grep). R6's "absent from the custody snapshot" is correct. (The 69 `:requirements` hits a naive whole-tree grep finds are in pre-existing main-tree `dao.postgraphics.*` code, not the custody snapshot.)
- requires-clean audit holds: custody.cljc:3-8 and schema.cljc:3-7 match the blueprint's transcription verbatim.
- step-event :1121 / step :1197 in the 1210-line file match the blueprint's "close of session" figures exactly.

**P2-Pre claims are STALE (P1).** The blueprint (§0 :25, §6.3 risk #1 :337, §4 :260/:272) states P2-Pre "died twice with no file output", "no Ruling-3 re-anchor or boundary tagging exists in any checkout", "`bench/postgraphics/` is byte-identical across main, p1-shaders, p2-bench-ruling, p2-custody", and "Rulings 1–3 are binding but unimplemented". The live `datomworld-pg-v11-p2-bench-ruling` worktree contradicts this now: `git status` shows `M bench/postgraphics/p0_common.cljc`, `M p0_sparse.cljc`, `M p0_game.cljc`, and untracked `bench/postgraphics/results/pacing-ruling/*.log` (env.log, release-sparse.log, release-game.log, bootstrap*.log). The diff is precisely the Ruling-3 re-anchor (`boundary-successor?`, `deadline-account`, `boundary?`/`boundaries` loop state, `(if boundary?' (common/now) start)` post-boundary re-anchor) plus `P0_RESULTS_DIR` per-round result separation. File mtimes 00:40–01:16 +07 post-date the blueprint's 00:30 completion — the glm-5.4 r2 session (prompt `1797353841000-engineer-p2-bench-ruling-r2.prompt.md`, mtime 00:00:55) is mid-flight and has produced the re-anchor, uncommitted. `sparse-jolt-spin` is still absent (find returned nothing), so the capture itself is not yet produced; only the driver re-anchor is.

## 6. Findings

### P0 — none

No ruling contradicts v11/dao.nao.wgpu.md as an invariant-breaking falsehood; no gate-gating citation is wrong.

### P1 | blueprint §0:25 + §6.3 risk #1:337 + §4:260/:272 | P2-Pre "produced nothing twice / no re-anchor exists / byte-identical" is stale; re-dispatch will collide

Evidence: `git -C /Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling status` shows `M bench/postgraphics/p0_common.cljc`, `M p0_sparse.cljc`, `M p0_game.cljc` implementing exactly the Ruling-3 re-anchor + boundary-successor tagging (diff inspected: `boundary-successor?`, `deadline-account`, `boundary?`, `(if boundary?' (common/now) start)`). Untracked `results/pacing-ruling/{env,release-sparse,release-game,bootstrap*}.log` present; p0 file mtimes 00:40–01:16 +07, after the blueprint's 00:30 completion. The blueprint's "byte-identical across … p2-bench-ruling" was true for *tracked* files at authoring time (`git diff 81c9a588 dd193013 -- bench/postgraphics/` is empty) but is false now for the p2-bench-ruling working tree.

Concrete fix: before any P2-Pre re-dispatch, the orchestrator must (a) run `git -C /Users/sto/workspace/datomworld-pg-v11-p2-bench-ruling status --short` and (b) check the live session `1136223C-A295-4BE0-B803-597B534E73DB` (handoff:109 `ps -p 97766` recipe). If the M files + logs are present, P2-Pre is resumable, not to be re-dispatched; a third glm dispatch would race the same three files. Update §6.3 risk #1 and §0:25 to reflect "re-anchor authored uncommitted; capture still pending on jolt bootstrap" (note `results/pacing-ruling/bootstrap-untrusted-mise.log` records `bootstrap:jolt FAILED: mise has no chezscheme@10.4.1` — the Chez toolchain is still a live blocker).

### P2 | blueprint R10 + §6.3 risk #4:340 | R10 defers native HarfBuzz to P3, splitting v11:278's "JVM/native"; risk #4 misquotes the source as "JVM/browser/Dart"

Evidence: v11:278 reads "P2 supplies pinned HarfBuzz and font data for **JVM/native**, a matching WASM shaper on browser … Flutter Paragraph … on Dart." R10 keeps a "new pinned JVM HarfBuzz seam" in P2 (D-owned) but rules "Jolt/native HarfBuzz rides P3". §6.3 risk #4 paraphrases the obligation as "across JVM/browser/Dart", silently dropping "native". The deferral is defensible as a staffing ruling and is not a *silent* scope cut (R10 invokes :516 and keeps gate rows 12/14 open), but it is a divergence from the letter of v11:278 that is currently only covered by the generic "subject to Owner override" header.

Concrete fix: promote "native HarfBuzz deferred to P3" to an explicit Owner-ratification item in §6.1 (like the existing "Owner ratifications" bucket at :327), and correct §6.3 risk #4's "JVM/browser/Dart" to "JVM/native, browser, Dart". Do not leave the native-half deferral implicit under the blanket override.

### P3 | multiple | citation drift within the blueprint's own "cite by function name at handoff" hedge

All four are non-gating (function names correct, line numbers drifted while B is mid-turn; the blueprint already instructs handoff to re-pin by function name):
1. `schema.cljc` valid-semantic-profile? is at :760, not :733-754 (blueprint §3.1).
2. `mock.cljc` — blueprint cites open :8 / accounting :14 / execute :67 / replay :89; actual 9 / 15 / 70 / 95 (blueprint §3.3).
3. `custody_test.cljc` — blueprint cites 16-image pan :251 / two-surface budget :265 / atlas close-before-publish :191 / transient credits :214 / child-order :234 / standalone compute :284; actual 259 / 299 / 193 / 216 / 236 / 318 (blueprint §2.0 gate #4).
4. `jing.cljc` registry at :97, blueprint says :100 (blueprint §2.1).

Additional informational note (not a defect): the custody worktree now contains a **third** test file, `test/dao/nao/wgpu/dependency_test.clj` (68 lines), not in the blueprint's "five source files + two test files" inventory. It is a positive — B has already automated the dependency-closure audit that §2.0 gate #5 describes as a handoff check. The handoff gate should run this test rather than rely on the manual "snapshot requires are clean" transcription.

## 7. Conclusion

APPROVED-as-wave-contract with the three conditions in the header. Wave A/C/D contracts, the rulings register, the ownership matrix, and the §9/§8:508 gate mapping are sound and directly executable. The blocking items are sequencing/ratification conditions (stale P2-Pre status; native-HarfBuzz Owner ratification; handoff citation re-pin), none of which requires architectural rework of any wave.

*End of review. No files other than this findings file were modified; no commits, merges, pushes, or test-suite runs were performed. Every cited claim above was re-verified against the live sources named; treat the blueprint and this report as snapshots that the handoff gates must re-pin by function name.*
