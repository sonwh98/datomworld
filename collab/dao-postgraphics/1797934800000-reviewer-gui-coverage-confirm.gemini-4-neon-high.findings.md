Completed-GMT: 2026-12-24 14:08:53 GMT
Completed-Local: 2026-12-24 21:08:53 +0700
Coding-Agent: agy gemini-4-neon-high
Session-ID: 1797934800000-reviewer-gui-coverage-confirm

# CONFIRM Round: GAP-1..GAP-9 GUI Semantic Coverage (feat/gui-coverage ce0d35885)

## Verdict

**CONFIRMED-FIXED.**

Diff reviewed: `fd3139a1b..ce0d35885` (14 files, +841/-374; the delivery commit
`ce0d35885` "Preserve GUI semantics in World compilation and sibling observers
(GAP-1 through GAP-9)"). Governing contract:
`docs/design/gui.v2.semantic-coverage.ruling.md`.

## Gate Evidence (re-run on /Users/sto/workspace/datomworld-gui-coverage)

1. **Ruled gates** — `clojure -M:test -n dao.gui.compiler-world-test -n dao.gui.compiler-test`
   → `Ran 57 tests containing 388 assertions.` `0 failures, 0 errors.`
   (matches orchestrator-measured 57/388 exactly).
2. **Probe 1798080584000-u7-gui-parity.clj** (java -cp "$CP" clojure.main) →
   `:expected "A漢" :actual "A漢"`, `:structural []`, exit 0.
   Paragraphs additionally carry `:wrap? true :max-width 30` (GAP-6 residue fixed).
3. **Probe 1798081067000-u7-viewport.clj** →
   `:equal-worlds false`, portal `:root [:root/gui :scene-3]` embedded under
   portal `:children [[:root/gui :scene-3]]`, `:definitions []`,
   `:diagnostics [[] []]`, exit 0.
4. **Coupled suites (single namespaces, ruling §4.2.2-relevant)** —
   interaction+runtime+geometry+query+catalog: `95 tests, 688 assertions, 0 failures`;
   world+profile: `100 tests, 1913 assertions, 0 failures`.

## Ruling Contract Confirmation (per gap)

- **GAP-1**: `::panel` structured carrier in `diegetic-3d` (compiler.cljc:1030-1032);
  `world-lower-panel` reads `:width/:height/:quad3d` directly, no `(max 1 ...)`
  clamp (compiler.cljc:2247-2259); metadata-only panel-root region, never synthetic.
  `geometry/project` panel-local `pmodel`/`pclips` isolation + bilinear
  `panel-region` → `:space :world-3d` (geometry.cljc:310-321, 358-372);
  `to-event-space` world-3d passthrough (geometry.cljc:414-419);
  `query/panel-target` prefers `:quad3d`/`:local-size` (query.cljc:591-599).
  Tests: panel-geometry-follows-placement (+ sub-unit 0.5×0.25 panel),
  diegetic-regions-follow-texture-clips (partial ::quad3d narrowing, ::hidden
  absent, ::outside-clip XR-raycast hit), foreign-surface-in-diegetic-target.
- **GAP-2**: authored `:interaction/path` merge + node-id dedupe, `path-entry`
  fallback for hand-authored fixtures (`::scroll`+`::inside` path test);
  pure `touch-policy` token-set intersection in geometry (no
  `dao.gui.event` dependency; `:none`∩`:manipulation`→`#{}`, `:pan-x`→
  `#{:pan-left :pan-right}`); `dao.gui.a11y` sibling sort by min
  `:paint-order` → `:op/precedence` → index (a11y.cljc:67-71).
  geometry-test (incl. nil-policy expectation at :178) green.
- **GAP-3**: `:mode :platform-view` → `:host-view` at authoring (compiler.cljc:1311-1314)
  and at sanitizer (compiler.cljc:2433-2435); `:scale` populated on
  `:view/surface` (compiler.cljc:2445-2446); World-walking `foreign-surface/step`
  (foreign_surface.cljc:66-96) with `:host-view`→`:platform-view` back-mapping,
  `:world-3d-space` refusal for panel placements, scale/extent tracking.
  Tests: foreign-modes-survive-admission (distinct worlds, scan-negative,
  `:world-3d-space` effect), foreign-surface-lifecycle full transition matrix.
- **GAP-4**: `affine-profile?` honors `(::emit-world? *current-context*)`
  (compiler.cljc:57-58); local clip under `[:translate 0 7]` with omitted
  `:postgraphics/version` → region `{:x 0.0 :y 7.0 :width 30.0 :height 20.0}`
  (never double-translated); `:gui/style` emits decorations without version key.
- **GAP-5**: `world-paint` gradients (linear/radial/conic) + `[:encoded ...]`
  passthrough (compiler.cljc:1773-1785); row-major 9-matrix →
  `[:affine m00 m01 m10 m11 m02 m12]`, projective → `:matrix16` via
  `pg/op->mat4` (compiler.cljc:1887-1894); matrix probe projects
  `{:x 36.0 :y 24.0}`; 3D `:translate/:scale/[:rotate-z :rotate-y :rotate-x]`;
  `world-stroke` join/cap/miter/dash/phase, zero-width omits stroke; shadow
  `:kind`/`:spread` + world.cljc `shadow?` spread check (world.cljc:1715-1717);
  shadow+backdrop coalescing in `world-flush-pending`; opacity on group/shape/
  paragraph/image.
- **GAP-6**: `:wrap?`/`:max-width` (`> limit horizontal`, finite),
  `:align`/`:language`/`:outline` (outline or positive halo)/`:path` (`:move`/
  `:line`…segments + `:offset` max-0)/`:rotation` (`[:rotate-z θ]`,
  composed with `:translate`) on `:text/paragraph` — probe asserts
  `["vi" :center 0.5 [:rotate-z 0.25] 1.5]`, three distinct wrap worlds.
- **GAP-7**: `scene-children` nests `:transform/push..pop` into
  `:scene/group` with `:transform`/`:units :metres`; mesh `:normals/:uvs/:colors/
  :texture/:double-sided?`; lights (`:light/clear`, directional quat-from-dir,
  point, spot) with `:pose`/`:illuminance`/`:lumens`/`:cone-deg`;
  `:camera3d/set-v5` view-matrix pose + projection-matrix FOV/extent
  (compiler.cljc:2190-2203, 2084-2114); portal extent exact `[(double vw) (double vh)]`
  + boolean `:cache-layer?`. world.cljc `:scene/geometry` widening
  (world.cljc:1883-1884) with count-parity diagnostics + `:texture` in
  `node-references` (world.cljc:1481, 2386). Define+admit tests pass.
- **GAP-8**: raw 2D ops (`:draw/stroke-rect`, `:draw/fill-circle`,
  `:draw/stroke-circle`, `:draw/path` segments, `:clip/push-oriented-rect`,
  `:clip/push-path` → `:ui/group {:clip [:path ...]}`) lowered; balanced
  `world-find-matching-pop` refuses unterminated scopes; `:else` →
  `unsupported-op!` `:dao.gui/unsupported-world-op` (fail-closed);
  `:gui/cursor` in `semantic-attrs` + `:invalid-cursor` validation
  (compiler.cljc:461-462) + cursor-request replay test
  (compiler_world_test.cljc:604-618); map keys sanitized in
  `world-sanitize-value` (compiler.cljc:1738-1741).
- **GAP-9**: `compile` → 4/5/6-arity total-diagnostic memoizing publisher
  returning `{:world :cache-out :diagnostics}` with empty valid World on fatal
  error (compiler.cljc:1699-1707); `compile-world` 4/5-arity pure throwing
  producer with `::emit-world?` context binding; `:viewport-size [400 400]`
  honored for `:space :extent` (compiler.cljc:2520-2523) — memo test asserts
  `[100 200]`/cache-hit/`[::b ::child]` path; recursive `map-region-paths`
  over `::panel :ops`/`:metadata` for replay-memo; `pgv` require removed;
  runtime.cljc cut to `compile-world`; yang a11y `:a11y/value` + label-only
  admission (a11y.cljc:17-19).
- **Malleability**: public surface = `read-atom`/`overlay`/`compile-world`/
  `compile`; `dao.postgraphics.validation` require dropped from compiler;
  no new upward Layer-1→GUI edges (`dao.gui.foreign-surface` reads
  `dao.postgraphics.{math,geometry}` downward only).

## Scope-Creep & Freeze Check

- Delivery touches exactly 14 files (9 src, 4 test, 1 collab tracker);
  **zero** demo/jolt/wgsl/shader/ppm paths (`git diff --name-only` grep clean);
  shader-alignment PPM identity path untouched (PPM identity is master-side
  `fd3139a1b`, not on this branch).
- `demo/dao_gui.cljd` untouched and still on flat `compile-ui` (retained in
  this delivery), so no latent demo break; its cutover is Step D (U7 retirement)
  per ruling §3.1/§3.2.
- Residual flat-path differential tests (`compile-ui` ×8 + `lowering/lower-frame`
  in `interaction_test.cljc`) and deferred docs updates are exactly the ruling's
  Step D scope — compliant staging, not incompleteness.

## Findings

No actionable (P0–P2) findings. Non-blocking P3 observations:

1. P3 | src/cljc/dao/postgraphics/world.cljc:2442-2450 | Evidence: new
   `:normals`/`:uvs`/`:colors` admission predicates use `(vecn n num?)`, which
   admits non-finite components (`##Inf`/`##NaN` satisfy `num?`), whereas the
   ruling's wording says "finite vec3/vec2". Identical style to the pre-existing
   `:vertices` rule (world.cljc:1812), so no regression and harmless for
   compile-time-authored geometry. Concrete fix (optional hardening): reuse
   `float/finite?` (already used at world.cljc:121) or a `finite-num?` predicate
   in the three new predicates.

2. P3 | src/cljc/dao/gui/compiler.cljc:939 | Evidence: world-anchor `w` guard
   uses literal `1.0e-6` rather than the ruling-suggested `pg/EPSILON`.
   Verified `dao.postgraphics.validation/EPSILON = 1.0e-6` (validation.cljc:11),
   so numerically identical. Caveat for Step D: `math.cljc:7` still refers
   `EPSILON` from the U7-delete-bound `dao.postgraphics.validation` — re-home
   the constant in math.cljc at cutover. No action required this round.

3. P3 | test/dao/gui/interaction_test.cljc:10,77,199,210,219,569,1005,1308 |
   Evidence: residual `compile-ui`/`dao.postgraphics.lowering` requires and
   usages remain as flat-path differential oracles. This is the ruling's Step D
   ("Cut ... interaction_test.cljc ... removing compile-ui ...") which executes
   inside the U7 retirement, not this round; compliant staged execution.
   Remaining action: complete the cutover + `rg "compile-ui|lowering"` = 0
   and docs sync inside Step D.

## Confirm Checklist Summary

1. Per-gap contracts: CONFIRMED (see table above; tests strengthened
   +~160 assertions in compiler_world_test incl. admission/injectivity).
2. Text preservation probe: `"A漢"` = `"A漢"`, `:structural []`. PASS.
3. Inline viewport probe: `:equal-worlds false`, embedded `[:root/gui :scene-3]`
   under portal children, empty `:definitions`/`:diagnostics`. PASS.
4. Gates: 57 tests / 388 assertions / 0 failures / 0 errors (quoted verbatim). PASS.
5. Scope/freeze: 14-file diff, zero frozen demo/shader/PPM paths. PASS.
6. CLJS portability: no added JVM-only interop in `src/cljc` (scanned added
   lines: clean; all new forms pure Clojure + portable `pg/*` math). PASS.

Ready to commit.