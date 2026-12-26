Completed-GMT: 2026-12-26 07:24:24 GMT
Completed-Local: 2026-12-26 14:24:24 +07

# DaoStream & Protocol Review, Round 2 — P4-R4 GUI Semantic Effects (D3)

All three P1s and P2 #4, #6 and #7 are fixed. I re-ran my round-1 probes against the current tree, including real `dao.gui.compiler` output, and found no new P1. One new P2 came in with the reuse-key fix, and two round-1 P2s that weren't claimed (#5, #8) are still open.

## Verified fixed

| Round-1 finding | Evidence on the current tree |
|---|---|
| **P1 #1** transform, opacity, `:focus`, `:phase` | Real `compile-world` paragraph (`[:compose [:translate 40 30] [:rotate-z 0.25]]`, `:opacity 0.5`) lowers `:ok` with first vertex `[40.0 30.0]` and alpha `0.5`; it was `[0.0 0.0]` and `1.0`. A shape under a group translated 50 with its own translate 100 lands at `[150.5 100.5]`. Shadow and fill alphas both scale (`0.5`). `:focus [25 50]` gives focal `[25 50]`. `:phase 2` differs from `:phase 0` and equals `:dash-offset 2`. |
| **P1 #1** disallowed fields | `:children`, `:mask`, `:portal` on shapes, paragraphs and portals, and `:backdrop` on a group all return `:unsupported-node-field`. `:opacity 1.5`, `-0.5` and `##NaN` return `:invalid-opacity`. |
| **P1 #2** uncaught throws | Every malformed input I tried (about 40, including all 14 from round 1) returns a structured `:refused`. The projective branch now validates before destructuring. Direct `lower-shadow`, `lower-styled-runs`, `lower-blend`, `lower-backdrop` and `projective-clip-bounds` calls are guarded too. |
| **P1 #3** nested `:approximate` | Two and three levels of nesting, and an isolated parent, all propagate `:approximate` with the aggregated `:downgrade`; painted siblings stay `:ok`. |
| **P2 #4** vocabulary | `[:affine]`, `[:matrix16]`, `[:matrix9]`, `[:compose]`, `[:rotate-x]`, `[:rotate-y]` lower `:ok`, and the three equivalent forms agree on vertex position. Real producer output `[:affine 1 0 0 1 36 24]` lowers `:ok`; it was refused. Layer 1 path names lower `:ok`, including a path with `:backdrop` under a projective model. `parse-transform` now mirrors `geometry/transform-matrix` (`geometry.cljc:54-66`). |
| **P2 #6** bleed | A nil context root refuses `:outside-root-bleed` for a foreign, a matching, or a rootless prefix. Node-established roots (`:backdrop-root?`, a nested isolated group) lower `:ok`. |
| **P2 #7** reuse key | Red versus blue sibling, base revision 99, and a sibling opacity or shape change all give `reused? false`. An identical frame reuses, and strict mode refuses `:stale-prefix-snapshot`. |

## Still open or new

**P2 (new): the reuse key carries a host-specific digest.** `:content-digest` is `clojure.core/hash` (`ui.cljc:3307`, `:3322`, `:3444`, `:3498`, `:3517`, `:3558`).
- It is a 32-bit int whose value depends on the runtime, so identical input will not give equal keys on CLJS, CLJD or Jolt.
- v11 §2.1 "Authoritative identity" names cache keys explicitly: Jing canonical bytes plus BLAKE3-256. No Layer 1 namespace uses `hash` for identity.
- It is computed even when no backdrop consumes it; that is about 2% of lowering time (22 ms of 1,129 ms for 300 rects).

**P2 (carried, not claimed): #5 two coverage vocabularies.** Same results as round 1:
- Layer 1 admits the §3.1 card, but the lowering refuses it with a sink that proves exactly Layer 1's projection (`:mandatory-isolation-cannot-be-disabled`).
- Layer 1 rejects the suite's `full-sink` with `:descriptor-unsupported`.
- A gradient with a dashed stroke lowers `:ok` under a sink with no `:vector/rich-styling` (`ui.cljc:3229-3236`).

**P2 (carried, not claimed): #8 gradient `:space` doubles as the untagged-stop source space** (`ui.cljc:2092`). Untagged `[0.5 0.5 0.5 1]` stops under `:space :srgb` still decode to `0.214` instead of `0.5`.

**P2 (carried): admitted Worlds cannot be lowered as-is.** They are scoped, so `lower-ui-node` refuses their reference children with `:invalid-node` (`ui.cljc:3185`); a dereference step is needed before wiring. These Layer 1-admitted forms are also refused explicitly:
- `:clip [:path …]` (`ui.cljc:3168`)
- `[:quaternion]` and `[:pose]` (`ui.cljc:1492`)
- `:arc` path segments

**P3**
- **Fields still silently ignored.** `:shadow` on a group; `:clip` and `:blur` on a shape; `:transform` on a region, whose `:rect` is emitted untransformed (`ui.cljc:3569`); `:transform`, `:opacity` and `:clip` on a portal (`ui.cljc:3520-3558`). A group `:mask` is still passed through raw (`ui.cljc:3506`).
- **`:approximate` aggregation double-counts.** Each nesting level adds the child's `:diagnostic` on top of its `:diagnostics` (`ui.cljc:3483-3486`); one downgrade at depth 2 reports 2 diagnostics.
- **Root isolation needs the caller.** A root group without `:backdrop-root?` or `:root?`, and with no context `:isolation-root`, refuses its backdrop children (`ui.cljc:3430-3432`). This is fail-closed, but the context contract is still undocumented (`ui.cljc:3578-3582`).
- **Leaf opacity is baked and reported.** Shapes and paragraphs bake `:opacity` into pass colors and also return it (`ui.cljc:3298`, `:3084`); group opacity is not baked. A consumer that applies it uniformly double-dims leaves.
- **Paragraph results have no `:id` or `:op/kind`** (`ui.cljc:3070-3089`).
- **Text on a path ignores scale.** Under `[:scale 2 2]` the path is scaled but glyph advances and quads are not (`ui.cljc:3011-3035`).
- **Test gap.** The new regression test does not cover `:matrix9`, `:rotate-x`, `:rotate-y`, or the `:quaternion`/`:pose` refusals (`gui_composition_test.cljc:1906-1935`).
- **`profile.cljc` is unchanged since round 1**, so its P3s stand: NaN taps for tiny sigma (`profile.cljc:1134-1145`), public functions that throw on malformed arguments, and the skipped output-space check (`:1433-1440`).

## Verified clean

- **Tests.** I re-ran them independently: `gui-semantics-test` plus `gui-composition-test` give 18 tests / 1,585 assertions, and `ui-test` gives 24 / 275, all with 0 failures and 0 errors, matching your numbers. I also ran `wgpu-test` and `dependency-test` (6 / 81 / 0 / 0), so the new `dao.postgraphics.profile` require breaks no dependency rule.
- **Layering.** `ui.cljc` gains only `[dao.postgraphics.profile]`, and `native/jolt-wgpu/` has zero changes.
- **Reader conditionals.** All 16 list `:cljd` first and now catch `Throwable`; added lines have no unguarded host calls other than `hash`.
- **Tree identity.** Only `ui.cljc` and `gui_composition_test.cljc` changed since round 1 (13:52), before my dispatch.

## Conditions and what I ran

Treat this as approval of a deliverable that is not yet wired in. Don't connect `lower-ui-node` to a display path until the four P2s above are closed. The Node lane auto-discovers both test namespaces, and CLJS, CLJD and Jolt have still not run on the final tree; the compiled Dart dates from 05:53.

- Probes and the test runner went through `java -cp` on the cached `.cpcache` classpath, so no cache entries were written.
- One benchmark outran the foreground limit; I killed that JVM of my own.
- Five more Clojure error-report files from my own probe syntax errors are in `$TMPDIR`. I left them rather than run `rm`.
- The repo is unchanged apart from the four scope files, and no plan or memory file was written.

VERDICT: APPROVE-WITH-NOTES
