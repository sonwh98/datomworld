Created-GMT: 2027-01-01 21:37:39 GMT
Created-Local: 2027-01-02 04:37:39 +07 (Asia/Ho_Chi_Minh)
Coding-Agent: agy
Session-ID: pending (provider-generated)
# Task: Earth/Moon Slice 0D fix round 2 — codex r2 remaining findings N1–N6 (round r4)
Role: Frontend & Graphics Engineer
Implementers:
- Model: gemini-4-neon-high (agy) | Assigned: 2027-01-02 04:37:39 +07 | Status: active | Rationale: same implementer family; focused completion of the ruled Q3 preflight semantics.

You are completing **Slice 0D** after review round 2. Your `f7fc5fe4` resolved 13 of 15 r1 findings — those are CLOSED and must not regress. Six precise findings remain, all in the preflight/HUD-transform area. Work ONLY in `/Users/sto/workspace/datomworld-earth-moon-0d`, branch `feat/earth-moon-0d` (tip `f7fc5fe4`). You MAY commit and push the branch. Never touch master.

## Read first

1. codex r2 findings (the fix list, with counterexamples): `/Users/sto/workspace/datomworld/collab/dao-star/1798839195000-reviewer-earth-moon-slice-0d-gate4-r2.gpt-6.3-astra.stdout.log` (final agent message)
2. Q3 ruling (unchanged authority): `/Users/sto/workspace/datomworld/collab/dao-star/1798844000000-architect-slice-0d-review-dispositions-r2.gemini-4-neon-high.findings.md` §Q3
3. Boundary semantics you must mirror exactly: `src/cljc/dao/nao/wgpu/boundary.cljc` — `:generation` check at :318, setup ownership/revision at :383–428, atlas predecessor chain at :391–406, attachment-view validation at :258–274,600–607, compute step-entry snapshot + intra-step access at :314–337,725–730, sampled-usage reference validation at :321. READ-ONLY — `dao/nao/wgpu/**` stays untouched; you mirror its semantics in the preflight fold.

## The fix list

**N1 (BLOCKER) — generation tracking**: `preflight-check-read-rev!`/`preflight-check-write-rev!` must also compare `:generation` against the virtual backing. Seed virtual resources with `:last-generation` from `device`. `:put` must project the boundary's allocation semantics (allocate the NEW backing generation for fresh allocations; restore/keep generation on replacement `:put`s exactly as `boundary.cljc:383–428` does). Every resource reference (binds, targets, reads) validates generation (`:stale` on mismatch). Add tests: the codex counterexample — closed plan with a mutated sampled-texture generation at `[:dao.nao.wgpu/steps 1 :ops 0 :bind [1 0] :generation]` (correct revision, wrong generation) → `:refused`/`:plan-refused`/`:stale` with ZERO dispatch; plus an allocation-between-link-and-submit closed-plan case.

**N2 (BLOCKER) — attachment view validation**: seed virtual texture descriptors with `:view-formats` + dimension. `preflight-target` must validate the attachment view against the backing (view format permitted; mip/layer ranges within the descriptor; attachment type allowed for the usage; sample-count constraints where applicable) BEFORE deriving effective format/extent. Add the two codex counterexamples as tests: (i) `:layer 1` on a single-layer offscreen attachment → refused pre-dispatch; (ii) `:rgba8unorm` backing with no alternate view formats + explicit `:rgba8unorm-srgb` attachment view → refused pre-dispatch. Also refuse sampled reads from resources lacking `:sampled` usage (`:validation`), with a test.

**N3 (MAJOR) — atlas predecessor chain**: project the boundary's permitted `:waiting-atlas` predecessor semantics (`boundary.cljc:391–406`) using the reserved immutable snapshot: when an atlas already has a pending writer, a successor patch chains from the projected pending revision, not the committed one. An ordinary busy still resolves at the boundary as today (never convert live backpressure to `:plan-refused`). Add the codex case as a regression test: committed `[1 0]`, waiting atlas writer `[2 0]`, successor patch `[2 0]`→`[3 0]` → accepted by preflight (dispatches normally / settles as the existing boundary tests do), NOT `:plan-refused`.

**N5 (MAJOR) — compute per-step snapshot**: compute preflight must evaluate ALL ops of a `:compute` step against the step-ENTRY version snapshot, track intra-step accesses, and commit projected writes once at step completion (mirror `boundary.cljc:314–337,725–730`). Test: intra-step read-after-write within one compute step → refused (`:stale`/`:validation` per the boundary's rule); inter-step chaining still accepted.

**N4 (MINOR) — A3 canonicalization**: canonicalize admitted portal-path group/portal transforms to `[:translate tx ty]` in the occurrence tree so the draw2d parser (`draw2d/parse-transform`, which lacks the quaternion case and requires nonempty `:compose`) never sees a form it rejects; exercise the identity-transform table on BOTH portal nodes and ANCESTOR groups (the current test attaches identity forms only to the portal node, which gets no-draw-masked — extend it).

**N6 (MINOR) — sampler test isolation**: the sampler-mismatch negative must bind an EXISTING, NON-OVERLAPPING texture resource to `[1 1]` so only the sampler-kind guard can reject it (currently the written color attachment is bound, tripping the write/sample loop first).

## Non-negotiable

- Keep everything codex r2 marked MET exactly as is (fonts, lights, oracle, A4 crop, A5/A7, fail-closed geometry, fixture IDs, golden corpus — `goldens.edn`/`wire.json` must NOT change this round; no rendering-path changes are authorized). If you believe a fix forces a golden change, STOP that item and report it — do not regenerate goldens.
- Public surfaces stay: `composer_flow`/`portal`/`scene_world` zero NEW public defns; `dao/nao/wgpu/**`, `composer.cljc`, shaders untouched; `.flutter-plugins-dependencies` never staged.
- Portability law unchanged (cljd reader honors `:clj` — `:cljd nil` gates; verify via `clj -M:clojuredart:cljd compile`, NOT the `:dbg` alias).
- The preflight must remain a PURE projection fold: no `boundary/append!`, no `device` mutation, no host calls; live `:pending` occupancy never becomes `:plan-refused`.

## Verification battery (verbatim outputs in your report)

1. `clojure -M:test -n yang.postgraphics.wgpu.scene-world-test -n yang.postgraphics.wgpu.portal-test -n dao.postgraphics.gate4-portal-shaders-test`
2. Regression: `clojure -M:test -n yang.postgraphics.wgpu.scene-lowering-test -n yang.postgraphics.wgpu.raster-test -n yang.postgraphics.wgpu.composer-test -n yang.postgraphics.wgpu.gui-composition-test -n yang.postgraphics.composer-flow-test -n dao.postgraphics.p4-soak-test -n dao.star.wgpu-ui-stream-test -n dao.postgraphics.p1-shaders-test`
3. `zsh -ic 'bb -f src/dev/check_no_cart_dep.clj'` (rc 0) ; dep tests ; `clj -M:kondo --lint` on touched files (0/0)
4. `zsh -ic 'clj -M:clojuredart:cljd compile dao.postgraphics.gate4-portal-shaders-test dao.postgraphics.gate4-fixture yang.postgraphics.wgpu.portal-test yang.postgraphics.wgpu.scene-world-test'`
5. `POSTGRAPHICS_GATE4_LIVE=1 clojure -M:test -n dao.postgraphics.gate4-portal-shaders-test -v dao.postgraphics.gate4-portal-shaders-test/live-browser-readback`
6. G0 discipline on failures (`-v ns/var` only).

## Commit + report

- Commit: `fix(yang.postgraphics): Slice 0D fix round 2 — codex r2 N1–N6 (preflight generation/view validation, atlas predecessor chain, per-step compute snapshot, A3 canonicalization)`
- Stage ONLY slice files; push the branch.
- Findings: `/Users/sto/workspace/datomworld-earth-moon-0d/collab/dao-star/1798839459000-engineer-earth-moon-slice-0d-wgpu-r4-fixround2.gemini-4-neon-high.findings.md` — standard header, N1–N6 disposition table with proving tests, verbatim command outputs, explicit statement that goldens/wire are UNCHANGED (or, if not achievable, the stopped item reported honestly).
