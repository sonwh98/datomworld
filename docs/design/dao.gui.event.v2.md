# Design: `dao.gui.event` v2 — Desktop, IME, Gamepad, Spatial Focus & Foreign-Surface Input

Status: **design/plan** (2026-12-02). Additive extension to [dao.gui.event.md](./dao.gui.event.md) closing the input-modality gaps required for unified desktop apps, web apps, games, and embedded foreign surfaces (Chromium OSR, Wayland clients, native views).

Authorities, in precedence order:
- [dao.gui.event.md](./dao.gui.event.md): canonical runtime-input multiplexer, lossless reducer, gesture arena, keyboard focus, deterministic replay, `1e-6` numeric rounding, and DaoStream backpressure.
- [dao.postgraphics.wgpu.md](./dao.postgraphics.wgpu.md) (`r4` §3.3): raw shell observations (`:input/wheel`, `:input/text`, `:input/composition`, `:input/pointer`, `:input/key`).
- [dao.postgraphics.v6.md](./dao.postgraphics.v6.md) (G4 affine/3D `:meta/region`) & [v7](./dao.postgraphics.v7.md) (G9 `:foreign-surface`).

---

## 1. Summary & Scope

`dao.gui.event.md` provides a deterministic stream-to-stream interpreter for **direct touch gestures** and **raw physical keyboard transitions**, explicitly deferring non-touch desktop/game modalities to separate protocols. V2 adds six portable input/routing protocols inside the same pure reducer and replay trace contract:

1. **Affine & 3D-Projected Hit-Testing:** Consumes `v6` `:quad` / `:inv-affine` / `:world-3d` presented geometry so rotated HUDs and diegetic 3D UI hit-test with exact local-space coordinates.
2. **Mouse Wheel, Trackpad & Hover / Cursor-Shape Feedback:** Canonical `:wheel` and hover enter/leave transitions plus cursor-shape effect output.
3. **Committed Text & IME Composition:** Explicit `:text-input` and `:ime-composition` envelopes (wiring `wgpu.md` §3.3's `:input/text` and `:input/composition`) plus host IME-rect effects.
4. **Pointer Lock & Raw Mouse Delta:** Required for 3D cameras, FPS/action games, and infinite-drag CAD/DCC scrubbers.
5. **Gamepad / Controller & Spatial Directional Focus:** Normalized gamepad axes/buttons + deterministic directional focus navigation over `dao.gui.v2`'s `:meta/region` presented bounds (unifying game controllers, TV remotes, and keyboard navigation).
6. **Foreign-Surface Routing & Gesture Yield:** Local-space input forwarding and overscroll/gesture handoff for `v7` `:foreign-surface` nodes (e.g., embedded Chromium OSR).

---

## 2. Affine & 3D-Projected Hit-Testing (`v6` Geometry)

Presented geometry regions in `v2` accept either v1's axis-aligned `:bounds` or `v6`'s transformed shape:

```clojure
{:bounds {:x 100.0 :y 80.0 :width 140.0 :height 140.0}      ; fast AABB broad-phase
 :quad [[100.0 150.0] [170.0 80.0] [240.0 150.0] [170.0 220.0]]
 :inv-affine [0.707107 -0.707107 0.707107 0.707107 35.355339 -176.776695] ; [a b c d tx ty]: x'=ax+by+tx, y'=cx+dy+ty
 :local-size {:width 98.994949 :height 98.994949}}
```

- **Hit test:** Broad-phase test against `:bounds`, then exact containment inside `:quad` (or `[0, local-w) × [0, local-h)` after applying `:inv-affine` / homography for `:world-3d`).
- **Local-space coordinates:** Dispatched pointer/wheel events include `:local-position {:x lx :y ly}` alongside root `:position`, so embedded widgets and foreign surfaces receive exact local coordinates even when rotated, scaled, or mounted on a 3D mesh.

---

## 3. Wheel, Trackpad, Hover & Cursor Feedback

V2 extends `dao.gui.event.md`'s closed `:runtime/source` set with `:wheel`, `:text`, `:gamepad`, and `:foreign-surface`, and replaces v1's equal-timestamp priority list (`dao.gui.event.md` § Canonical Runtime Input Order) with this complete list, which binds the runtime-input multiplexer:

1. control values
2. terminal reset, coordinate-space, input-loss, profile, geometry, and foreign-surface lifecycle values (`:foreign-surface/attached` / `:foreign-surface/detached`)
3. subscription and focus commands
4. keyboard events
5. text commit / IME preedit (`:text`)
6. pointer packets
7. wheel events (`:wheel`)
8. gamepad events (`:gamepad`)
9. reserved for `:xr` (`dao.postgraphics.v9.md` §4.1)
10. inbound foreign-surface events (`:foreign-surface`, e.g. `:foreign-surface/gesture-yield`, `:foreign-surface/cursor`)
11. timer results

`:runtime/seq` remains the final tie-break inside one priority.

### 3.1 Normalized Wheel / Trackpad Events (`:runtime/source :wheel`)
```clojure
{:input/kind :wheel
 :generation-id "..."
 :frame-id 42
 :coordinate-space-id 7
 :input-seq 120
 :time-us 812340000
 :position {:x 320.0 :y 240.0}
 :delta {:x 0.0 :y -48.0}              ; logical pixels (or :line / :page via :delta/unit)
 :delta/unit :pixel                    ; :pixel | :line | :page
 :phase :changed                       ; :began | :changed | :ended | :momentum | :discrete
 :modifiers #{}}
```
- Hit-tested at `:position` against active presented geometry. Because `dao.gui.event` never invokes subscribers synchronously (`abi.md` §6–§7), wheel routing uses **no synchronous `:consumed?` callback**:
  - Scrollable nodes publish declarative scroll-capacity metadata in `:meta/region` `:op/meta` (e.g., `:scroll/can-scroll #{:up :down :left :right}`), allowing the reducer to select the innermost scroll target along `:interaction/path` capable of consuming the wheel delta in one deterministic step.
  - Embedded foreign surfaces (whose internal scroll position isn't known upfront) receive the wheel event and may emit an explicit asynchronous `:foreign-surface/gesture-yield` inbound event correlated by `:origin/seq` and `:attachment/gen`, which the reducer hands off at most once to the next enclosing `:wheel` target on the snapshotted `:interaction/path`.

### 3.2 Hover Enter/Leave & Cursor-Shape Effects
- Extends v2's raw `:hover` packet by tracking `:hover-path` in reducer state and emitting synthetic `:pointer/enter` and `:pointer/leave` transitions when the topmost hit node changes (including on frame presentation changes without pointer movement).
- Nodes may declare `:gui/cursor` (e.g., `:pointer`, `:text`, `:ew-resize`) in `:meta/region`; when the topmost hovered node's cursor changes (or a `:foreign-surface/cursor` event arrives for the hovered foreign node), the reducer emits `{:effect/kind :dao.gui.event/cursor-request :cursor/kind k}` on `:effects`.

---

## 4. Committed Text & IME Composition (`:runtime/source :text`)

Wired directly from `wgpu.md` §3.3's `:input/text` and `:input/composition`, routed strictly through the active `:focus` record (identical focus causality to v2 keyboard events):

```clojure
;; Committed UTF-8 text (typing, dead-key result, IME commit, paste)
{:input/kind :text-commit
 :generation-id "..." :input-seq 55 :focus-id ::editor :time-us 812350000
 :text "日本語"}

;; Live IME preedit update
{:input/kind :ime-preedit
 :generation-id "..." :input-seq 56 :focus-id ::editor :time-us 812355000
 :text "にほん"
 :selection {:start 0 :length 3}}      ; Unicode scalar indices
```

- Clearing focus, terminal reset, or input loss cancels active IME preedit cleanly (`:event/phase :cancel`) without synthesizing commits.
- Applications emit `{:subscription/op :ime/set-rect :focus/id ::editor :rect [x y w h]}` to position the OS IME candidate window via `{:effect/kind :dao.gui.event/ime-rect-request ...}`.

---

## 5. Pointer Lock & Raw Mouse Delta

For 3D viewports, FPS/action games, and infinite-drag sliders/gizmos:
- Application requests lock via `{:subscription/op :pointer-lock/request :node-id ::viewport-3d}` → reducer emits `{:effect/kind :dao.gui.event/pointer-lock-request :locked? true}`.
- While locked, the terminal emits `{:input/kind :pointer-delta :dx <num> :dy <num> :buttons <mask> :modifiers #{} :time-us <int>}` routed directly to the lock-owning `:node-id` without hit-testing.
- Host Escape / focus loss / window switch emits `:dao.terminal/pointer-lock-lost`, clearing lock state cleanly and notifying subscribers.
- Send deltas on `:runtime/source :pointer` and host loss on `:runtime/source :terminal` using `:message/kind`. The pointer output carries the targeted `:event/kind :pointer-delta` or `:pointer-lock-lost` value. Subscriptions use those same event kinds.

---

## 6. Gamepad / Controller & Spatial Directional Focus

### 6.1 Normalized Gamepad Stream (`:runtime/source :gamepad`)
```clojure
{:input/kind :gamepad
 :generation-id "..." :input-seq 88 :time-us 812360000
 :gamepad/id 0
 :event/type :button                   ; :connected | :disconnected | :button | :axis
 :control :south                       ; standard W3C/SDL3 layout (:south/:east/:west/:north,
                                       ; :dpad-up/down/left/right, :l1/:r1/:l2/:r2, :left-x/:left-y, etc.)
 :value 1.0                            ; [0.0, 1.0] for buttons/triggers; [-1.0, 1.0] for axes
 :pressed? true}
```
- `:gamepad/deadzone` in the selected input profile's `:thresholds` is an inclusive per-axis magnitude threshold. The default is `0.25`. A directional press or threshold crossing navigates immediately. A positive `:gamepad/repeat-us` enables repeats on subsequent held samples at or beyond that interval, measured using runtime timestamps. The latest profile applies when the event omits `:profile-id`. Raw gamepad values appear on `:trace` as `:event/kind :gamepad`.
- A `{:subscription/op :gamepad/rumble :gamepad/id 0 :low 0.5 :high 0.2 :duration-ms 80}` command requests optional host haptic feedback via `{:effect/kind :dao.gui.event/gamepad-rumble :gamepad/id 0 :low 0.5 :high 0.2 :duration-ms 80}`.

### 6.2 Spatial Directional Focus Navigation
- Derives focusable node bounds, `:focus/scope`, and `:focus/order` directly from `:meta/region` `:op/meta` in the authoritative presented-geometry stream (single source of truth per `datom.world.md` Axiom 2).
- Focusable `:node-id` values are restricted to keywords or strings, and `:focus/order` (when present) is restricted to the portable safe-integer range (`-(2^53 - 1)` to `2^53 - 1`; `nil` sorts after any integer, with no host-specific sentinel constant). `Tab` walks the total order (`:focus/order` ascending, `nil` last, then canonical `pr-str` lexicographic order of `:node-id`); `Shift-Tab` walks its exact reverse. Once a node holds focus, both walk that total order only within the focused node's active `:focus/scope` (or the innermost active cycle root / modal trap, §8.1): the candidate set is filtered to the active scope before sorting, so Tab never crosses into another scope. The scope filter does not apply while nothing is focused; the first `Tab` then selects the first node of the whole total order. On directional input (`:dpad-*` or left-stick threshold crossing), the reducer filters focusable candidates in the active `:focus/scope` satisfying `dot > 0 ∧ |cross| ≤ dot` (±45° cone in the input direction), scores each by `distance + 0.5 * |perp_offset|` quantized to `1e-3` logical px (round-half-to-even), and breaks exact ties by `:focus/order` ascending (`nil` last) then canonical `pr-str` lexicographic order of `:node-id` (portable across CLJ, CLJS, and CLJD), updating `:focus` and emitting `:dao.gui.event/focus-request`.

---

## 7. Foreign-Surface Input Forwarding & Gesture Yield

When a hit-tested or focused target carries `:foreign/id` (from `dao.postgraphics.v7.md` G9):
- The foreign-surface lifecycle interpreter (`dao.gui.v2.md` §6) appends `{:input/kind :foreign-surface/attached :foreign/id … :attachment/gen …}` and `{:input/kind :foreign-surface/detached :foreign/id … :attachment/gen …}` to runtime-input under `:runtime/source :foreign-surface` (ordered at priority 2 alongside geometry/terminal lifecycle updates so they precede equal-timestamp input). The reducer holds `{foreign-id → attachment-gen}` in its explicit state, clearing an entry on `:foreign-surface/detached` only when its `:attachment/gen` matches the currently stored gen; this map is the only source the reducer uses to stamp outgoing effects and to classify stale yields. A target whose `:foreign/id` has no current gen receives no forwarded input.
- `dao.gui.event` remains the single authoritative router: overlapping `dao.gui` overlays with higher `:op/precedence` intercept events before the foreign surface ever sees them.
- Events targeting the foreign node are translated into local-space `:foreign-surface/input` (and `:foreign-surface/focus` / `:foreign-surface/ime`) effects on `:effects`.
- When the foreign runtime cannot consume a scroll/pan gesture (e.g., a Chromium page at its scroll limit), it emits `:foreign-surface/gesture-yield` (`:runtime/source :foreign-surface`) on `:runtime-input` carrying the originating `:origin/seq` and `:attachment/gen`. Pending snapshotted `:interaction/path` entries are retained in a bounded ring keyed by `:origin/seq` (evicting oldest beyond capacity, never wall-clock). The reducer correlates the yield and hands off the remaining delta/velocity to the next enclosing `dao.gui` scroll target at most once; duplicate, evicted/late, or `:attachment/gen`-mismatched (post-detach) yields emit `:dao.gui.event/duplicate-gesture-yield`, `:dao.gui.event/late-gesture-yield`, or `:dao.gui.event/stale-attachment-gesture-yield` diagnostics rather than being silently dropped.

---

## 8. Declarative Focus & Interception Policies (`dao.star.v3` alignment)

`dao.star.v3.md` §2.3 extends the `:meta/region` `:op/meta` policy vocabulary with declarative focus and interception keys. They are pure data evaluated by the reducer — never `EventFilter`/`EventHandler` `consume()` callbacks (`datom.world.abi.md` §6–7). This section fixes their semantics and one deterministic evaluation order shared with `yang.html.md`.

### 8.1 Policy keys

| Key | Extends | Semantics |
|---|---|---|
| `:focus/consumes-keys` | focused keyboard dispatch | A set of normalized key claims (e.g. `#{:arrows :enter}`) held by the focused node. Keys are normalized to the portable keyword vocabulary before matching; a claimed key produces the node's editing/action transition and suppresses default traversal and spatial navigation for that key. Claim priority is the focused node first, then focus-scoped `InputMap` bindings, then default traversal. |
| `:focus/cycle-root` | `:focus/scope` | Marks a node as the root of a focus cycle. Cycle membership is the root's structural descendants that are focusable, visible, and managed; nested cycle roots define nested membership (innermost active cycle wins). |
| `:focus/trap?` | traversal restriction | When `true` on the active cycle root, `Tab` / `Shift-Tab` and spatial candidates are restricted to the cycle. The trap is applied **before** allocating Tab and spatial candidates, so traversal never escapes to obscured background controls. |
| `:focus/default?` | initial focus policy | Marks a node as the initial focus target when its scope becomes active. If several nodes in one scope declare `:focus/default?`, resolution is deterministic: the first in the §6.2 total order (`:focus/order` ascending, `nil` last, then canonical `pr-str` of `:node-id`). |
| `:focus/restore-id` | focus restoration | A `:node-id` (keyword or string) to restore when a trapped scope is dismissed. If the restore target is absent, hidden, unmanaged, or no longer focusable, the reducer selects a deterministic fallback within the newly active scope (the §6.2 first focusable node, preferring that scope's `:focus/default?`). |
| `:event/intercept` | path routing | A set of event families (e.g. `#{:pointer :wheel :keyboard}`) that a node blocks in the capture phase for its descendants and for any `:gui/foreign-surface` below it. Used for disabled subtrees, modal backdrops, and overlays. Interception is evaluated on the resolved interaction path before target dispatch and takes precedence over descendant claims. |
| `:scroll/can-scroll` | (already specified, §3.1) | Unchanged; preserves the existing innermost scroll-capable wheel selection. |

### 8.2 Deterministic evaluation order

For each input event the reducer applies, in order:

1. Validate the event against its modality-specific schema and lifecycle requirements. Apply generation, coordinate-space, profile, and frame checks where the modality requires them. Preserve existing captured-pointer frame rules (a captured pointer's later packets may refer to an older frame under the established sequence/capture rules) and keyboard/text focus validation.
2. Resolve the appropriate eligible target, active focus path, or existing capture according to the event modality.
3. Apply applicable `:event/intercept` policies along the path (capture-phase blocking).
4. Restrict candidates to the active modal / focus scope (`:focus/trap?`, `:focus/cycle-root`).
5. Evaluate focused `:focus/consumes-keys` claims and focus-scoped action bindings.
6. Perform default `Tab` traversal or spatial directional navigation if the event is unclaimed.
7. Emit semantic dispatches and explicit effects.
8. Forward to foreign targets only under a current attachment generation (§7).

The portable focus total order of §6.2 is retained unchanged for steps 4–6; `yang.html.md` mirrors it and still forbids mapping negative `:focus/order` to negative HTML `tabindex`. HTML parity means equivalent *applicable* policy semantics; it does not require synthesizing graphical frame or coordinate-space evidence for DOM keyboard or text events.

### 8.3 Nested modals, dismissal, and active capture

- **Push:** activating a modal pushes a new focus scope onto an explicit stack; the modal's `:focus/cycle-root` / `:focus/trap?` become the active cycle, and initial focus resolves via `:focus/default?` (§8.1). Nesting pushes further scopes; the innermost trapped scope is active.
- **Dismissal:** dismissing a modal pops its scope and restores focus to the enclosing scope's `:focus/restore-id`, or the deterministic fallback when that target is unavailable. Dismissal never restores focus into a still-obscured scope.
- **Active capture when a modal appears:** if a pointer/gesture capture is active when a modal appears, the capture is retained only while its origin remains valid under the new active scope; a captured gesture whose target is now intercepted or outside the active trap is cancelled deterministically (emitting the appropriate cancel/teardown observation) rather than being delivered into the obscured background. New captures are allocated only within the active scope.
- **Interception of a point:** an `:event/intercept` on a backdrop/overlay blocks pointer, wheel, and keyboard families for everything below it in the path, including a `:gui/foreign-surface`; a blocked event emits no descendant dispatch and no foreign forward.

---

## 9. Slice Plan & Falsifiable Acceptance Gates

| Slice | Deliverable | Falsifiable Acceptance Gate |
|---|---|---|
| **ev2-1** | Affine/`world-3d` hit-testing + `:wheel` + hover enter/leave + cursor effects | Rotated quad and 3D-projected quad fixtures produce exact `:local-position` within `1e-6` across CLJ/CLJS/Jolt; hover enter/leave fires on layout shift without mouse move. |
| **ev2-2** | `:text-commit` + `:ime-preedit` + `:ime-rect-request` | Multi-step CJK IME composition, commit, and focus-loss cancel replay identically across runtimes; stale `:focus-id` emits `:focus-mismatch`. |
| **ev2-3** | Pointer lock (`:pointer-delta`) + `:gamepad` + spatial directional focus | 2D grid of focusable nodes navigates identically via D-pad, analog stick (with deadzone), and keyboard; Escape releases pointer lock cleanly. |
| **ev2-4** | `:foreign-surface` forwarding + `:gesture-yield` handoff | Embedded Chromium OSR fixture routes local-space clicks/wheel/IME, blocks clicks under higher-precedence `dao.gui` overlay, and hands off overscroll to outer `dao.gui` scroll container. |
