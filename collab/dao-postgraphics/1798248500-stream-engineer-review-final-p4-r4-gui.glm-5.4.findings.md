Completed-GMT: 2026-12-26 06:40:45 GMT
Completed-Local: 2026-12-26 13:40:45 +07

# DaoStream & Protocol Review — P4-R4 GUI Semantic Effects (D3)

The pixel math the Architect signed off holds, but the lowering is not wired to Layer 1's grammar or coverage protocol. It silently mis-lowers Worlds that Layer 1 admits (including real `dao.gui.compiler` output), still throws on malformed input, and has one fail-open path. Every finding below marked "probe" was reproduced by evaluating the current tree.

## P1 — Blocking

**1. Admitted Worlds are silently mis-lowered (`ui.cljc`).**
- **Node-local `:transform` is dropped** on `:vector/shape` and `:text/paragraph`. It is parsed only for `:ui/group` (`ui.cljc:2855`; shape branch `ui.cljc:2762`, text `ui.cljc:2596`), yet it is a common key (`world.cljc:1866`). Probe: real `compile-world` output for `[:text {:position [40 30] :rotation 0.25 :opacity 0.5}]` carries `:transform [:compose [:translate 40 30] [:rotate-z 0.25]]` and lowers `:ok` with vertices identical to the node with it removed; first vertex `[0.0 0.0]`.
- **`:opacity` is dropped** on the same kinds (only `ui.cljc:2951` reads it, for groups). Probe: shape and paragraph at `:opacity 0.5` lower `:ok` with vertex alpha `1.0`. The producer emits it on both (`compiler.cljc:2262`, `:1708`).
- **Radial `:focus` is ignored.** The lowering reads `:focal` (`ui.cljc:1940`); Layer 1's key is `:focus` (`world.cljc:1693`) and `:focal` is `:paint-invalid`. Probe: `:focus [25 50]` yields plan focal `[50 50]`.
- **Stroke `:phase` is ignored.** `expand-stroke` reads `:dash-offset` (`ui.cljc:2034`, `:976`); Layer 1 and the producer use `:phase` (`world.cljc:1709`, `compiler.cljc:1699`). Probe: `:phase 2` and `:phase 0` give identical vertices.
- Also ignored without diagnostic: a group's own `:backdrop` (`ui.cljc:2837-2960`), `:mask` on shapes, `:children` on non-groups and portals.

This contradicts the `lower-ui-node` docstring's "never silently skips" (`ui.cljc:3008`) and v11 §2.1 rule 3.

**2. `lower-ui-node` still throws on malformed input.** There is no top-level guard (`ui.cljc:3010`), and all of these escaped as raw exceptions:
- `:backdrop` on a `:path` shape: `shape-bounds` is unguarded (`ui.cljc:2234` → `:1233`). This throws even for Layer 1-valid `[:move …]` segments; `[:circle]` gives a NullPointerException.
- Projective branch destructures unvalidated payloads (`ui.cljc:1574`, `:1621`). `[:rect 5]` throws under a projective model but returns `:refused` under affine (`ui.cljc:1564-1569`).
- Stroke `:width "x"` and `:dash [0 0]` (`ui.cljc:2034`); non-map `:outline 1.5` (`ui.cljc:2679-2682`).
- Group `:opacity "50%"` (`ui.cljc:2951`) and `:children 5` (`ui.cljc:2933`).
- Context `:origin 5` (`ui.cljc:2603`); text path `:offset "x"` (`ui.cljc:2365`) and non-numeric `:points` (`ui.cljc:2347`).
- Coordinates or surface extent ≥ 2^63 (`ui.cljc:1696-1705`).
- Direct `lower-shadow` with `[:rect 5]` (`ui.cljc:2070`).

**3. A nested `:approximate` child is swallowed by an `:ok` group.** The child loop short-circuits only on `:refused` (`ui.cljc:2937-2943`). Probe: a group of `[plain shape, shadow shape]` under a sink with an authorized `:hash/no-shadow` derivation returns `{:status :ok :children [[:s :ok] [:sh :approximate]]}`. The same node at top level is `:approximate` (`ui.cljc:2774-2778`). The nested shadowed shape, fill included, carries no vertices, so an unsupported effect disappears without a root-level refusal.

## P2 — Additional

**4. Transform and path vocabulary does not match Layer 1.**

| Form | Layer 1 `world/admission` | D3 lowering |
|---|---|---|
| `[:affine …]`, `[:matrix16 …]`, `[:compose …]` | admitted | `:refused :invalid-transform` |
| `[:matrix v]`, bare 16-vector | `:transform-invalid` | `:ok` |
| `:path` with `[:move …]` | admitted | `:refused :validation-failure` |
| `:path` with `[:move-to …]` | `:shape-invalid` | `:ok` |
| clip `[:rounded-rect …]` | `:clip-invalid` | `:ok` |
| clip `[:path …]` | admitted | `:refused :unsupported-clip` |

- `parse-transform` (`ui.cljc:1312-1343`) handles only `[:translate]`, `[:scale]` and `[:rotate-z]` from the grammar at `world.cljc:1639-1649`. Probe: real producer output `[:affine 1 0 0 1 36 24]` is refused.
- Shape paths call `flatten-path` on the legacy grammar (`ui.cljc:1246`, `:1233`, `:1639`). Only text path placement normalizes (`ui.cljc:2351`).
- `lower-ui-node` cannot consume an admitted World at all. Admission scopes inline roots, so `:children` are references like `[:root/menu :panel]`, and the admitted card is refused `:unsupported-ui-node`.
- The tests never hit this: zero uses of `:matrix16`, `:matrix9`, `:affine` or `:compose`, and every shape path uses `:move-to`.

**5. Two coverage vocabularies cover one fact set.**
- `gui-effect-coverage` (`profile.cljc:1381`, used at `ui.cljc:1267`) re-implements what `world/projection` and `sink-coverage` already do (`world.cljc:2538-2645`).
- Probe: Layer 1 admits the §3.1 card (`:combinations #{:shadow :backdrop}`, `:descriptors #{:text/outlined :vector/rich-styling}`). The same card is refused by `lower-ui-node` when the sink proves exactly that, with the misleading reason `:mandatory-isolation-cannot-be-disabled` (`profile.cljc:1446`).
- Probe: Layer 1 rejects the suite's `full-sink` (`:descriptor-unsupported`).
- Gradient plus dashed stroke lowers `:ok` under a sink with no `:vector/rich-styling`, because the lowering never requests it (`ui.cljc:2764-2770`).
- `:ui/shadow`, `:ui/backdrop`, `:ui/blend`, `:ui/blur` and `:ui/rounded-rect` are declared nowhere in Layer 1, not even in `gui-semantic-definitions` (`profile.cljc:1477`).

**6. The outside-root bleed check is vacuous without a context root** (`ui.cljc:2240-2241`, `:2914-2916`). A root group with neither `:backdrop-root?` nor `:root?` leaves no active root. Probe: with `:isolation-root` absent and a prefix from `:root/OTHER`, the result is `:ok` with `:outside-root-bleed? false`.

**7. The prefix reuse key is not content-stable across passes.** Isolated roots reset `:revision` to 0 (`ui.cljc:2917-2919`), so it is a per-pass paint ordinal. Probe: a frame with a red sibling and one with a blue sibling produce the identical key. With the red frame's plan cached, the blue frame returns `:reused? true`, even with the caller's base revision raised to 99. Stale-prefix rejection (`ui.cljc:2263-2269`) therefore only works within a single lowering.

**8. A gradient's `:space` doubles as the source space for untagged stops** (`ui.cljc:1894-1895`). Per v11:152 and `world.cljc:1580-1586`, untagged RGBA is in the profile default and `:space` is the interpolation space. Probe: untagged `[0.5 0.5 0.5 1]` stops under `:space :srgb` decode to `0.214` instead of `0.5`.

## P3 — Notes

- **Invisible content refuses the frame.** Off-surface clips, nested disjoint clips and fully clipped backdrops all refuse (`ui.cljc:1707-1710`, `:2909-2913`, `:2251-2261`), and the test pins this (`gui_composition_test.cljc:1395-1411`). Content scrolled out of view needs a cull path or a ruling.
- **D3 keys are outside the World schema.** `:blur`, `:root?`, `:focal`, `:dash-offset`, `:interpolation-space`, `:overflow`, `:shaped` and `:content-revision` are refused by Layer 1, so layer blur (`profile.cljc:1099`) is unreachable from an admitted World.
- **Misleading refusal reasons.** Affine-singular transforms report `:singular-projective-transform`; a backdrop with no bounds or an empty clip reports `:backdrop-prefix-invalid`.
- **Closed sets and ranges not enforced.**
  - An unknown `:fill-rule` silently means nonzero (`ui.cljc:574-578`).
  - Group `:opacity 1.5` is accepted.
  - Nodes without an `:id` all share the `:group` root label (`ui.cljc:2915`, `:2126`), which aliases plan keys.
- **`gaussian-weights` returns NaN taps** for sigma below about 1.6e-154 (`profile.cljc:1134-1145`); probe `1e-300` gives `:weights [##NaN ##NaN ##NaN]`.
- **Public profile functions throw on malformed arguments** instead of answering nil: `convert-color 5 …` (`profile.cljc:894`), `blend-pixel` with a 3-vector (`:1062`), `normalize-corner-radii 5 1` (`:1306`), `gui-effect-coverage … 5` (`:1395`). `gui-effect-coverage` also skips the output-space check when the view has no target space (`:1433-1440`); that is unreachable through the lowering.
- **Text.**
  - Context-level `:shaped` is not bound to the node (`ui.cljc:2465-2470`).
  - Glyph `:run-index` is not cross-checked against the cluster range (`ui.cljc:2533-2540`).
  - `:ellipsis` and `:visible` overflow pile glyphs at the path end (`ui.cljc:2382-2394`).
- **Catch sites.** They use `Exception` where the repo idiom is `Throwable`, and discard the exception in 7 of 8 places, so refusals carry no evidence.
- **Undocumented context.** Per-node fields `:bounds`, `:shaped` and `:cached-prefix-plan` are inherited by every descendant (`ui.cljc:2920-2925`).
- **Lanes.**
  - `dao.postgraphics.gui-semantics-test` is unlisted in the Jolt manifest (`src/dev/jolt_j2_lane.clj:142-163`). The manifest already refuses nine v11 namespaces at base, so the Jolt lane covers none of v11.
  - The compiled Dart for both test namespaces dates from 05:53, before the eight fix rounds. The CLJS Node lane auto-discovers both, so the next `bb test:cljs` will compile them unverified.
- **Test hygiene.** `gui_semantics_test.cljc:244-279` parks an unrelated legacy R0-E5 `canvas/validate-frame!` test in the D3 namespace.
- **Docstring.** `profile.cljc:7` still says "requires only dao.jing".

## Verified clean

- **Dependency direction.** Layer 1 `profile` gains only `dao.host.float` and `dart:math`, the same precedent as `world` and `math`. Layer 2 `ui` gains only `[dao.postgraphics.profile]`. `native/jolt-wgpu/` has zero tracked or untracked changes.
- **Reader conditionals.** All 13 in the diff list `:cljd` first. Jolt takes `:default` at the 8 `catch` sites and the `Math/*` arms, as in `dao.postgraphics.math`. Added lines contain no unguarded host calls, atoms or callbacks; a function-valued shaper is refused.
- **Fail-closed core.** Missing sink evidence, unauthorized derivation, `:ui/isolation` downgrade, `:isolated? false` on mandatory nodes, singular transforms, oversized sigma, and unsupported blend, paint, clip or node kind all return structured refusals with `:refuse` as the default.
- **Tree identity.** The scope files were last written 12:02–12:52, before the 12:54 r8 sign-off, and no other session is in the worktree.

## What I ran, and side effects

- My first attempt used `clojure -M:test -e`, which picks up the alias's test-runner `:main-opts`. It aborted on `ClassNotFoundException` (`PhpLexer`) while loading, before any test ran.
- The probes then ran through `java -cp <cached .cpcache/3644903311.cp> clojure.main -e`. That reused the warm cache and wrote nothing in the repo.
- The repo is unchanged apart from the four scope files; no memory or plan file was written.
- Four Clojure error-report files from my probe crashes are in `$TMPDIR` (`clojure-12895970702858585050.edn`, `clojure-1437478888132004193.edn`, `clojure-16539726143751679311.edn`, `clojure-6118132878150080100.edn`). I left them in place rather than run `rm`.

VERDICT: REJECT
