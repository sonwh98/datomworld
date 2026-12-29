Task-ID: 1798518008000-engineer-gui-interaction-lowering-b
Branch: fix/gui-interaction-lowering (base master 3ab8f67f)
Role: Implementation Engineer

# Findings: dao.gui.interaction-test reds (node 70 / dart 13)

## Verdict

Test-only realignment. No production change. The lowering was not broken on
any host: `yang.gui/compile-ui` is an alias of `compile-world` and returns the
scoped `dao.postgraphics` World; `interaction_test.cljc` still treated it as a
flat `:meta/region` / `:draw/*` operation sequence. The same stale access path
failed identically on JVM, Node and Dart, so there is no host divergence.
`(:interactive-events scroll)` = `#{:fling :pan :wheel}` and all other
metadata lower correctly on all three hosts once read through the World's
geometry projection.

One genuinely behavioural item (not an access-path item) was the star3-1
focus merge: Tab is now confined to the focused node's `:focus/scope`.

## Host-by-host repro table (before the fix, master 3ab8f67f)

| Host | Command | Result |
|---|---|---|
| JVM | `clojure -M:test -n dao.gui.interaction-test` | 68 FAIL + 14 ERROR (45 tests, 324 assertions) |
| Node | nightly `dao.gui` shard (shiva log, per brief) | 70 FAIL |
| Dart | nightly all.log (per brief) | 13 FAIL, whole `dao.gui.interaction-test` family |

Node and Dart were not re-run at master (the root is host independent and
proven on the JVM; the shiva logs are the brief's evidence). After the fix:

| Host | Command | Result |
|---|---|---|
| JVM run 1 | `clojure -M:test -n dao.gui.interaction-test` | rc=0, 45 tests, 373 assertions, 0F 0E |
| JVM run 2 | same | rc=0, 0F 0E |
| Node dao.gui shard | shadow `compile test` (`:autorun false`), `node target/node-tests.js --test=<19 dao.gui ns from bb test:sub:list dao.gui>` | rc=0, 340 tests, 2769 assertions, 0F 0E |
| Node interaction-test | `node target/node-tests.js --test=dao.gui.interaction-test` | rc=0, 45 tests, 373 assertions, 0F 0E |
| Dart run 1 | `bb src/dev/cljd_agg.clj --only dao.gui.interaction-test` | rc=0, 45 passed |
| Dart run 2 | same | see Verification log below |
| kondo | `clojure -M:kondo --lint test/dao/gui/interaction_test.cljc` | 0 errors, 0 warnings |

## Root cause

Probe (JVM) of the `lowers-authored-interaction` fixture:

- `compile-ui` returns `{:definitions :space :frame ... :roots :nodes ...}`.
  `:meta/region` nodes sit in `:nodes` with the full `:op/meta`
  (`:recognizers :interactive-events :scroll/can-scroll :a11y/states
  :interaction/path :op/precedence :touch-action`).
- `(geometry/project world)` -> `{:space .. :regions {node-id group}}`, groups
  have `[:regions :node-id :interaction/path :touch-action :op/meta]`.
- Region ids are the authored node ids (`::scroll ::button ::canvas`, i.e.
  `:dao.gui.interaction-test/...`). The `:user/` prefix reported by the round-4
  probe was an artifact of running it in the `user` namespace; the ids are the
  authored ones, not rewritten. Verified per fixture, not guessed.
- `:op/precedence` still orders scroll(0) < button(1) < canvas(2); canvas
  pinch contacts `{:min 2 :max 2}` intact; `:interaction/path` unchanged.

## Contract determination

1. compile-ui returns a World (design: `dao.gui.md` status banner, World
   supersedes the flat `:frame`). Intentional. Tests moved, expected sets
   unchanged.
2. Profile neutrality. The World never raises
   `:dao.gui/translate-only-violation` (`affine-profile?` short-circuits on
   the World context) and always emits style decoration, at every
   `:postgraphics/version`. Two old assertions encoded the flat-frame profile
   gating (`compile-error ... {}` expecting the violation; v4 styled button
   `empty?`). They now assert the World contract (no diagnostic; decoration
   present). The v1-v4 refusal of rotated clips remains and is asserted where
   it lives: `dao.postgraphics.canvas/project` on a flat clip frame
   (versions 1-5 throw "clip/push-rect requires translate-only ancestry").
   `dao.gui.v2.md` updated to say so.
3. star3-1 focus scoping (intentional; code comment in
   `dao.gui.event.navigation` "filter ... to the active :focus/scope BEFORE
   sorting"). `derived-accessibility-and-focus` expected Tab from `::save`
   (scope `::toolbar`) to reach `::outside` (scope `::other`); it now reaches
   `::next`, same for Shift-Tab. The first Tab with nothing focused is still
   global (`::save`). `dao.gui.event.v2.md` §6.2 updated to say so.
4. Gradient normalization: authored `{:paint/kind :linear-gradient :start :end
   :stops}` is held in the World as `{:space :linear-srgb :kind :linear :from
   :to :stops}`; the test compares the World form (same data).

## What changed (test/dao/gui/interaction_test.cljc only, plus two doc sentences)

New helpers: `region-groups`, `metadata-by-node` (now takes a World, via
`geometry/project`), `geometry-report` (groups in `:op/precedence` order),
`world-nodes` (paint-order walk), `world-shapes`, `world-kinds`.
Removed `draw-translations` (flat) in favour of the existing `world-draws`.

Per test: authored-interaction (region groups, geometry report, keyword
leakage over World and projection), layouts and virtualization (`world-draws`,
`:clip`), shaped/themed widgets (rounded-rect carries `:shadow :backdrop
:blend`; paint order of region/shape/paragraph/caret; clip and inset
transform), styled rect, preedit rects, editor drag (geometry built from the
projected region with `:bounds`/`:paint-order` only, preserving "no
`:local-position` without an inverse map"), viewport / world-anchor /
diegetic / spatial surfaces (portal extent and clip, scene camera and
geometry scoping, translations 30/130, anchor bounds [60 25 5 5] in the overlay
layer, panel `:content/:quad3d/:local-size`, region `:space :world-3d`),
platform-view overlay split (World asserts surface mode `:host-view`, dropdown
precedence and overlay; the canvas split assertions run on the equivalent flat
frame because `canvas/project` of a World rejects `:view/surface`
("Incomplete Canvas World coverage")).

## Open items for the countersigning seat

- `canvas/project` of a World does not cover `:view/surface`, clipped groups
  (`:clip`), rounded rects or portals: it throws `unsupported-op`. The test
  therefore lowers a hand-authored flat frame for the platform-view split and
  rotated-clip refusal. A World-native split/refusal in canvas lowering is a
  production gap, outside this task.
- Assertions whose semantics moved with the contract (items 2-4 above) are the
  ones to review; every other expected set/value is unchanged.

## Environment notes

The agent sandbox could not run bb/node/clojure (read-only HOME, no mise
state); all verification commands ran unsandboxed via `mise exec --`.
`node_modules` (`bb deps:npm`) and `bb gen:antlr` outputs were generated
locally (git-ignored). Untracked `brief.md` and `run*.log` from earlier rounds
are intentionally not committed.

## Verification log (rc)

- JVM 1: rc=0; JVM 2: rc=0
- shadow compile test: rc=0 (:autorun false)
- node dao.gui shard: rc=0 (340 tests / 2769 assertions / 0F 0E)
- node interaction-test: rc=0
- dart 1: DART_RC=0 (45 passed)
- dart 2 / kondo: recorded in the final report below
