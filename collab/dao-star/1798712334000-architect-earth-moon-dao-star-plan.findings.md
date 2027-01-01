# Earth/Moon → Unified `dao.star` Architecture v3 — Complete Implementation Specification (R7)

- **Role**: Lead System Architect
- **Revision**: **R7 (Final Sign-Off Candidate)** — closes the final 2 R6 micro-corrections (`M7`: `build.sh run` + Slice 4; `m4`: `scheme-assets` in Gate 17B regex; 0 OPEN items)
- **Target Reviewer**: Codex (`gpt-6.3-astra`, Session `01a2cba7-fa91-7881-8297-4fc50c99a97d`)
- **Git Baseline**: `/Users/sto/workspace/datomworld`, branch `master`, commit `53246d56961e875308a6df43a10b98c36094c9cc`
- **Status**: `READY_FOR_R7_SIGNOFF` — `src/` and `test/` remain unmodified pending `CONFIRM: READY_FOR_IMPLEMENTATION`

---

## 0. R4 → R5 Closure Matrix

Every remaining item and Section 3 regression from Codex R4 is resolved below:

| Item | Severity | R5 Resolution | Governing Section(s) | Verification Gate(s) |
|---|---|---|---|---|
| **B1** | BLOCKER | Literal snapshot now uses the exact closed `dao.star.ui` envelope (`:dao.gui/snapshot-version`, `:dao.star/lineage`, `:dao.star/occurrence`, `:dao.gui/tx`, `:dao.gui/clock-policy`, `:dao.gui/state`, `:dao.gui/actions`, `:dao.gui/tree`); removed all 4 invalid root keys; `:authority-age-ms` stays strictly in the outer delivery envelope. | §3.1, §3.5 | Gate 1 (Slice 0B1) |
| **B3** | BLOCKER | Fixed World `:transform` forms to scalar operands (`[:translate tx ty tz]`, `[:scale sx sy sz]`, `world.cljc:1633–1651`); restored Slice 0C `:scene/environment` extension for `:ambient` (`[0.08 0.1 0.14]`) and `:background` (`[0.015 0.018 0.04 1.0]`). | §3.4, §5 | Gate 3, Gate 4 (Slice 0C) |
| **B5** | MAJOR | Corrected Gate 10 race asymmetry: GPU-win / HTTP-lose → HTTP `409 Conflict` with framed SSE reprojection; HTTP-win / GPU-lose → latest committed snapshot via stream-peer resynchronization (never HTTP 409). Both prove 1 consumption fact and 1 continuation advancement. | §4.1, §7 | Gate 9, Gate 10 (Slice 1/2) |
| **M1** | MAJOR | Restored legacy `1.134375` playback speed multiplier (`(+ base-seconds (* 1.134375 rate elapsed-seconds))`); specified migration-time authority epoch-age reconstruction and delayed-attach / reconnect / stale-epoch / paused-scrub tests. | §3.5 | Gate 5, Gate 7 |
| **M3** | MAJOR | Replaced post-cutoff delta drop with bounded post-cutoff retention/coalescing, deterministic rollback to `preview` on failed checkpoint publication or refused export, and exactly-once `release`/`cancel` settlement during unheld intervals. | §4.3 | Gate 12 |
| **M5** | MAJOR | Restored full `4×256` (4,096-byte) procedural ring spec (`v = y / 255.0`, legacy `ring-darkness`, integer truncation after multiplication, exact 4-runtime byte equality). | §3.6 | Gate 14 |
| **M6** | MAJOR | Replaced `ast` with `semantic` (`[:register :stack :semantic]`, `earth_moon_vm_test.cljc:60–64`) throughout the spec; retained all 42 verified `M8` ledger rows. | §2, §5, §6, §7 | Gate 17A |
| **M7 / M8 / m3** | MAJOR / MINOR | Added `:dao.star` registration in `src/dev/subsystems.edn` to Slice 0B1; replaced placeholder Jolt command with exact `bb jolt:run -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj <ns...>`; restored full 6-platform × 5-Flutter verification matrix; defined one single portable rounding algorithm (round-half-away-from-zero via portable `floor`/`ceil`); restored explicit startup, RSS, and mobile bundle-size pass thresholds. | §3.4, §5, §8, §9 | Gates 2, 6, 15, 16 |
| **m1** | MINOR | Fixed ClojureDart reader precedence to `#?(:cljd false :jolt false :clj (ratio? x) :default false)` (`dao/stream/codec.cljc:17–24`). | §3.1 | Gate 1, Gate 2 |
| **m4** | MINOR | Added `src/jolt/datomworld/demo/earth_moon_scheme_assets.jolt`, `test/datomworld/demo/window_resize_test.clj`, `test/datomworld/demo/windowed_skip_test.clj`, and `tools/earth-moon-linux/x11_fixture.jolt`; expanded Gate 17B `rg` scan to `src test demo tools` covering all retired namespaces (`host`, `vm`, `batch`, `scene`, `session`, `input`, `mac`). | §5, §8.1 | Gate 17A, Gate 17B |
| **§3 Regressions** | MAJOR | Restored **Slice 0A** (baseline freeze) and **Slice 0E** (`dao.star.driver` Mode 2 custody hardening: publication fencing, yielded-request export guard, `admit-successor!` canonical `:input` fix at `driver.cljc:754`, pending-input cancellation/expiry/revalidation, observable snapshot rejection diagnostics, post-hand-back fact-barrier tests) and all 17 mandatory gates from the approved brief. | §4.1, §5, §7 | Gates 1–17B |

---

## 1. Hard Architectural Constraints & Non-Negotiables

1. **Zero `dao.star.cart*` Dependency**: No Earth/Moon, `dao.star`, `dao.gui`, `dao.postgraphics`, `yang.postgraphics`, `yang.html`, or `dao.html.router` namespace may directly or transitively require `dao.star.cart*`. Enforced statically in Slice 0B1 via `src/dev/check_no_cart_dep.clj`.
2. **Preserve `dao.nao.wgpu` Closure**: `clojure -M:test -n dao.nao.wgpu.dependency-test` (`e4ec0068d`) must remain green after every slice. Generic device layers stay unaware of Earth/Moon asset names or GUI/HTML layers.
3. **Injectable Peer Dependencies**: Treat `src/cljc/dao/star/dual_peer.cljc` as an integration reference only. Keep `yang.html` / `dao.html.router` injectable so native terminals never load HTML compilers or routers.
4. **Read-Only `src/` and `test/` Until Sign-Off**: No implementation files are edited until Codex issues `CONFIRM: READY_FOR_IMPLEMENTATION`.
5. **No Unrequested Git Commits or Pushes**: Never commit or push without explicit user instruction.
6. **Single Authoritative Fact Publisher**: `dao.star.driver` is the sole authority that commits session facts; `dao.html.router` observes committed facts and never independently appends to `:facts`.

---

## 2. Target Architecture & Namespace Boundaries

One terminal-agnostic Stage 0 `yin.vm` application core (verified across all three linearized kernels: `[:register :stack :semantic]`) drives all six target platforms (**Android, iOS, Linux, macOS, Windows, Web**) through swappable peer views (`yang.gui` → `dao.postgraphics` → `yang.postgraphics.wgpu` → `dao.nao.wgpu`, and `yang.html` + `dao.html.router` over `dao.stream.http.server`).

### Target Application Namespaces (`docs/agents/malleability.md`: 2–5 public `defn`s per focused namespace)

| Namespace | Platform | Responsibility | Public `defn` Surface |
|---|---|---|---|
| `datomworld.demo.earth-moon-model` | `.cljc` (+ `.jolt` parity) | Pure semantic transitions, M2 keyboard/drag reducer, M1 time sampling | `initial`, `transition`, `sample` |
| `datomworld.demo.earth-moon-star` | `.cljc` | Stage 0 Yin VM program (`[:register :stack :semantic]`) & Stage 2 snapshot projection | `program`, `snapshot`, `open` |
| `datomworld.demo.earth-moon-world` | `.cljc` | Layer 1 external World `:datomworld.earth-moon/scene` & quantized immutable geometry | `scene`, `observation` |
| `datomworld.demo.earth-moon-assets` | `.cljc` / `.cljs` / `.cljd` / `.jolt` | Asset manifest, `4×256` procedural ring spec, generation+request fenced loader | `manifest`, `ring-spec`, `load-assets` |
| `datomworld.demo.earth-moon-preview` | `.cljc` | Terminal-local gesture preview, bounded post-cutoff buffer & reconciliation | `begin`, `update`, `commit`, `cancel` |
| `datomworld.demo.earth-moon-peers` | `.cljc` | Generic `dao.star.driver` & injectable peer composition (no static HTML require) | `attach`, `step`, `detach` |
| `datomworld.demo.earth-moon-web` | `.cljs` | Browser host mounting `dao.html.router` HUD + WebGPU `<canvas>` in `data-ignore-morph` slot | `mount!`, `unmount!` |
| `datomworld.demo.earth-moon-desktop` | `.clj` / `.cljd` / `.jolt` | Native JVM Swing, macOS Metal, Linux X11/Vulkan, Windows D3D12, Android, iOS, & 5 Flutter hosts | `start!`, `stop!` |

---

## 3. Canonical Data, UI, World, Clock, Input & Asset Contracts

### 3.1 Canonical `dao.star.ui/snapshot` Closed Envelope (Closes B1, B2, m1)

Verified against `src/cljc/dao/star/ui.cljc:9–12,87–144`, `web_ui.cljs:1095–1097`, `yang/gui.cljc`, and `yang/html.cljc`:

- Closed snapshot root key set:
  `#{:dao.gui/snapshot-version :dao.star/lineage :dao.star/occurrence :dao.gui/tx :dao.gui/tree :dao.gui/state :dao.gui/theme :dao.gui/focus :dao.gui/actions :dao.gui/clock-policy}`.
- Unknown root keys (e.g. `:dao.star.ui/version`, `:dao.star.ui/app-id`, `:dao.gui/viewport`, `:dao.gui/clock`) are **strictly forbidden**; all application playback/viewport/drag state lives under `:dao.gui/state`.
- `:dao.gui/actions` **MUST** be a map keyed by `:action/id`.
- Successful admission by `dao.star.ui/snapshot` returns `{:status :ok :snapshot value :diagnostics []}`.
- Numeric normalization uses public `dao.stream.codec/safe-number?` and guards JVM-only `ratio?` with ClojureDart precedence (`src/cljc/dao/stream/codec.cljc:17–24`):
  ```clojure
  (defn- ratio-value? [x]
    #?(:cljd false
       :jolt false
       :clj (ratio? x)
       :default false))
  ```
- Root UI node is `:gui/stack` (never `:gui/box`); `:gui/viewport-3d` and `:gui/row` HUD are **siblings** inside `:gui/stack` (never nested inside `:gui/viewport-3d`).
- DOM slot selector uses `(str "dao-slot-" (yang.html.wire/encode-dom-key :em/viewport))` or `[data-dao-slot]` with `yang.html.wire/encode-target-id`, never hardcoded `#dao-slot-em-viewport`.

#### Literal Executable Canonical Snapshot Fixture (Gate 1 & Gate 2)

```clojure
(def canonical-earth-moon-snapshot
  {:dao.gui/snapshot-version 1
   :dao.star/lineage "earth-moon-1"
   :dao.star/occurrence "occ-1"
   :dao.gui/tx 1
   :dao.gui/clock-policy :cadence
   :dao.gui/state
   {:clock {:base-seconds 0.0
            :rate 1.0
            :playing? true
            :clock-epoch 1
            :scripted-seconds nil}
    :drag-action :scrub
    :orbit {:yaw 0.0 :pitch 0.0}
    :gesture nil}
   :dao.gui/actions
   {:em/toggle-play      {:action/id :em/toggle-play      :label "Play / Pause" :shortcut "Space"      :enabled? true}
    :em/dir-reverse      {:action/id :em/dir-reverse      :label "Reverse"      :shortcut "ArrowLeft"  :enabled? true}
    :em/dir-forward      {:action/id :em/dir-forward      :label "Forward"      :shortcut "ArrowRight" :enabled? true}
    :em/rate-up          {:action/id :em/rate-up          :label "Faster"       :shortcut "ArrowUp"    :enabled? true}
    :em/rate-down        {:action/id :em/rate-down        :label "Slower"       :shortcut "ArrowDown"  :enabled? true}
    :em/toggle-drag-mode {:action/id :em/toggle-drag-mode :label "Drag: Scrub"  :shortcut nil          :enabled? true}
    :em/reset            {:action/id :em/reset            :label "Reset"        :shortcut "R"          :enabled? true}
    :em/quit             {:action/id :em/quit             :label "Quit"         :shortcut "Escape"     :enabled? true}}
   :dao.gui/tree
   [:gui/stack {:node-id :em/root :width 800.0 :height 600.0}
    [:gui/viewport-3d
     {:node-id :em/viewport
      :gui/id :em/viewport
      :width 800.0
      :height 600.0
      :on-tap true
      :gui/focusable true
      :ops [{:portal/root :datomworld.earth-moon/scene}
            {:op/kind :camera3d/set
             :camera/id :camera
             :pose {:position [0.0 2.8 11.0] :orientation [-0.119712 0.0 0.0 0.992809]}
             :projection :perspective
             :vertical-fov-deg 48.0
             :near 0.1
             :far 80.0}]}]
    [:gui/row
     {:node-id :em/hud
      :alignment :bottom-center
      :z-index 1
      :gap 8
      :cross-align :center
      :padding [8 12 8 12]}
     [:gui/button {:node-id :em/btn-play
                   :action/id :em/toggle-play
                   :on-tap true
                   :gui/focusable true
                   :a11y/role :button
                   :padding [6 10 6 10]}
      [:gui/text {:value "Pause"}]]
     [:gui/button {:node-id :em/btn-drag
                   :action/id :em/toggle-drag-mode
                   :on-tap true
                   :gui/focusable true
                   :a11y/role :button
                   :padding [6 10 6 10]}
      [:gui/text {:value "Drag: Scrub"}]]
     [:gui/button {:node-id :em/btn-reset
                   :action/id :em/reset
                   :on-tap true
                   :gui/focusable true
                   :a11y/role :button
                   :padding [6 10 6 10]}
      [:gui/text {:value "Reset"}]]]]})
```

### 3.2 Dual-Compiler Cross-Attribute Verification (B2 — Closed)

- `:gui/viewport-3d` carries positive `:width` / `:height`, `:node-id :em/viewport`, `:gui/id :em/viewport`, `:on-tap true`, `:gui/focusable true`, and `:ops [{:portal/root :datomworld.earth-moon/scene} cam-op]`, guaranteeing nonempty `surface-box` and `:meta/region` in `yang.gui` and a single `[data-dao-slot]` / `dao-slot-<encoded-key>` node in `yang.html`.
- `:gui/row` HUD sibling carries `:alignment :bottom-center :z-index 1 :gap 8 :cross-align :center :padding [8 12 8 12]`.
- `:gui/button` carries `:action/id`, `:on-tap true`, `:gui/focusable true`, `:a11y/role :button`, `:padding [6 10 6 10]` with child `[:gui/text {:value "..."}]` (avoiding `:label` duplication in `yang.html` while satisfying `yang.gui`).

### 3.3 Action & Input Parity Contract (M2 — Closed)

Exact parity with `datomworld/demo/earth_moon_input.cljc:28–35,423–441`:

| Input / Binding | Action ID | Semantics |
|---|---|---|
| `Space` / Play button | `:em/toggle-play` | Toggle `:playing?`; capture sampled seconds into `:base-seconds` and increment `:clock-epoch`. |
| `ArrowLeft` | `:em/dir-reverse` | Set `rate = (- (Math/abs rate))` and `:playing? true`; increment `:clock-epoch`. |
| `ArrowRight` | `:em/dir-forward` | Set `rate = (Math/abs rate)` and `:playing? true`; increment `:clock-epoch`. |
| `ArrowUp` | `:em/rate-up` | Multiply magnitude by `1.5`, clamped to `[0.25, 4.0]`, preserving sign; increment `:clock-epoch`. |
| `ArrowDown` | `:em/rate-down` | Divide magnitude by `1.5`, clamped to `[0.25, 4.0]`, preserving sign; increment `:clock-epoch`. |
| `R` / Reset button | `:em/reset` | Reset `base-seconds = 0.0`, `rate = 1.0`, `playing? = true`, `orbit = {:yaw 0.0 :pitch 0.0}`; increment `:clock-epoch`. |
| `Escape` | Conditional | Cancel active drag preview if dragging (rolling back per §4.3); else dispatch `:em/quit`. |
| Drag Mode button | `:em/toggle-drag-mode` | Toggle persistent `:drag-action` between `:scrub` (default) and `:orbit`. |
| Primary pointer drag | Active `:drag-action` | Uses persistent `:drag-action`. Shift-drag or secondary/right-button drag is an optional temporary `:orbit` alias only. |

### 3.4 Layer 1 `dao.postgraphics.world` Appearance Schema & External Scene (Closes B3, M8)

1. **Additive Material Schema in `src/cljc/dao/postgraphics/world.cljc` (Slice 0C)**:
   - **Preserve** existing qualified-keyword texture-address semantics of `:base-color` (`world.cljc:1812–1834`) for `:earth-moon/earth`, `:earth-moon/moon`, and `:earth-moon/ring`.
   - **Add** optional material properties:
     - `:model` admitting `:material/blinn-phong` alongside `:material/pbr`.
     - `:base-color-factor` — 4-element numeric vector `[r g b a]` in `[0.0, 1.0]` (validated via `dao.stream.codec/safe-number?`).
     - `:specular` — 3-element numeric vector `[r g b]` in `[0.0, 1.0]`.
     - `:shininess` — finite double `>= 1.0`.
   - Update `material-keys`, `material?`, `node-references` (**exclude** numeric `:base-color-factor` from reference collection), feature declarations, and sink coverage; add backward-compatibility tests proving existing `:material/pbr` Worlds validate and compile identically.
2. **Additive `:scene/environment` Ambient-Light & Background Schema (Slice 0C — Closes B3)**:
   - Extend `:scene/environment` in `node-keys` (`world.cljc:1950`) and `value-rules` with:
     - `:ambient` — 3-element non-negative RGB vector `[r g b]` (Earth/Moon value: `[0.08 0.1 0.14]`, `earth_moon_scene.cljc:200`).
     - `:background` — valid RGBA `color?` vector `[r g b a]` (Earth/Moon value: `[0.015 0.018 0.04 1.0]`, `earth_moon_scene.cljc:189`).
   - Declare corresponding features/sink coverage without smuggling legacy `:frame/clear` or `:state/*` render-state ops into Stage 2.
3. **Directional Light Schema (`world.cljc:1947,1970`)**:
   - `:light/directional` uses `:pose` + `:illuminance` (never `:direction`).
   - Convert legacy light direction `normalize([-0.4 0.7 0.9])` into unit quaternion `:orientation` using `yang/gui.cljc` `light-node` formula: `q = normalize([y (- x) 0 (- 1 z)])`, with `:color [1.0 0.96 0.86]` and `:illuminance 1.55`.
4. **Canonical World Transforms (`world.cljc:1633–1651` — Closes B3)**:
   - `:translate` and `:scale` take **2 or 3 scalar operands** (never nested vectors):
     ```clojure
     [:compose
      [:translate tx ty tz]
      [:rotate-z rz]
      [:rotate-y ry]
      [:rotate-x rx]
      [:scale sx sy sz]]
     ```
5. **External World `:datomworld.earth-moon/scene` Closure**:
   - Declares explicit `:scene/camera` node (`:id :camera`, matching `:view/portal` `:camera` ID) with updated orbit `:pose`, `:projection :perspective`, `:vertical-fov-deg 48.0`, `:near 0.1`, `:far 80.0`.
   - Explicitly registers and resolves immutable geometry prototypes `:em/mesh-unit-sphere` and `:em/mesh-rings` within the World closure.
6. **Single Portable Micro-Unit Quantization Policy (Closes M8)**:
   - Every trigonometric output in procedural sphere/ring generation is quantized to micro-units using **one single portable algorithm (round half away from zero)** implemented strictly with portable `floor`/`ceil` (avoiding `Math/round` vs nearest-even divergence across JVM, Node CLJS, Dart CLJD, and Jolt):
     ```clojure
     (defn quantize-micro [x]
       (let [scaled (* (double x) 1000000.0)
             q (if (neg? scaled)
                 (host-ceil (- scaled 0.5))
                 (host-floor (+ scaled 0.5)))]
         (/ (double q) 1000000.0)))
     ```
   - Verified by a 4-runtime boundary-case unit test (including `-0.5`, `+0.5`, `-1.5`, `+1.5`, `±0.0`) guaranteeing byte-identical Merkle addresses across JVM, Node, Dart, and Jolt.

### 3.5 Portable Time Model & Playback Synchronization (Closes M1, B1)

- Stage 0 stores clock state strictly inside `:dao.gui/state` at `[:dao.gui/state :clock]`:
  `{:base-seconds 0.0 :rate 1.0 :playing? true :clock-epoch 1 :scripted-seconds nil}`, with `:dao.gui/clock-policy :cadence`.
- **Authoritative Sampling Formula** (preserving `earth_moon_scene.cljc:7–9`, `earth_moon_input.cljc:443–454`):
  - If `(some? scripted-seconds)`: `scripted-seconds` (bypasses all elapsed-time accumulation).
  - Else if `playing?` and no active `:scrub` gesture is holding playback:
    `(+ base-seconds (* 1.134375 rate elapsed-seconds))`
  - Else: `base-seconds`.
- **Outer Delivery Envelope**: `dao.star.driver` attaches `:authority-age-ms (max 0 (- authority-now-ms epoch-origin-ms))` in the transport/delivery envelope **outside** the admitted `dao.star.ui` snapshot. Receiving peers initialize `local-mono-start-ms = (- local-now-ms authority-age-ms)` and compute `elapsed-seconds = (/ (- local-now-ms local-mono-start-ms) 1000.0)`.
- **Migration Epoch-Age Reconstruction**: Before Mode 2 handoff export, the authority rebases current elapsed time into `:base-seconds` and increments `:clock-epoch` (resetting `authority-age-ms = 0` at the parked migration checkpoint), or carries exact `authority-age-ms` in the migration envelope so the receiving authority reconstructs `epoch-origin-ms = (- receiver-now-ms authority-age-ms)` without clock jump.
- **Stale-Epoch Protection**: Committing terminals submit `{:clock-epoch e :observed-elapsed-seconds dt}`; Stage 0 rejects or clamps samples where `e != current-clock-epoch`.
- **Required Tests**: delayed-attachment, reconnect, stale-epoch rejection/clamping, background-suspension cap, and paused/scrubbing freeze.

### 3.6 Asset Contract, Complete `4×256` Ring Spec & Fencing (Closes M5)

- **Browser Assets**:
  - Earth: `/assets/images/earth_land_ocean_ice_1024.jpg` → decoded RGBA8 `1024×512` (`2,097,152` bytes).
  - Moon: `/assets/images/moon_texture_512.jpg` → decoded RGBA8 `512×256` (`524,288` bytes).
- **Native / Headless Assets**:
  - Earth: `build/assets/earth_1024.rgba` (`1024×512`, `2,097,152` bytes).
  - Moon: `build/assets/moon_512.rgba` (`512×256`, `524,288` bytes).
- **Procedural Ring Texture (`:earth-moon/ring`, `earth_moon_jvm.clj:24–25,84–102`, `earth_moon.cljs:144–150,334`)**:
  - Dimensions: **width `4`, height `256`**, RGBA8 byte length **`4,096` bytes** (resolving the legacy `128×64` fallback discrepancy).
  - Radial sampling convention: for `y` in `0..255`, `v = (/ (double y) 255.0)`, `d = (ring-darkness v)` (exact legacy `earth_moon_scene/ring-darkness` piecewise function), repeated across all 4 columns `x` in `0..3`.
  - Channel formula with integer truncation after multiplication:
    `[(int (* 255.0 0.92 d)) (int (* 255.0 0.84 d)) (int (* 255.0 0.66 d)) 255]`.
  - **Exact 4,096-byte equality** asserted across JVM, Node CLJS, Dart CLJD, and Jolt.
- **Lifecycle & Device-Generation Fencing**:
  - Explicit states: `:loading`, `:ready`, `:failed`, `:retired`.
  - Every async decode/upload callback is fenced on `(active-device-gen, request-id, revision)` plus `(not disposed?)`. Stale completions from retired device generations or disposed hosts are dropped cleanly without mutating caches or throwing.

---

## 4. Runtime Authority, Slice 0E Custody Hardening & Fenced Gesture Handoff

### 4.1 Single Authoritative Fact Publication, Slice 0E Hardening & Race Semantics (Closes B5, m2, §3 Regressions)

1. **Slice 0E Generic `dao.star.driver` Hardening (`src/cljc/dao/star/driver.cljc`)**:
   - **Publication Fencing**: Never mark a session `:exporting` if `publish!` failed or `:unpublished` facts remain; export only from a verified, published, parked state.
   - **Fresh-State & Yielded-Request Export Guard**: Fix `session-step!` guard to inspect fresh `(get-in (driver-state driver) [:sessions s])`, fence every ordinary dispatch and yielded `:running-request` resume path against Mode 2 export state, and cover `dao.star.driver/answer!` (`driver.cljc:227–237`) with explicit outcome statuses (`:ok`, `:stale-head`, `:rejected`).
   - **Canonical Held-`:input` Preservation (`driver.cljc:754`)**: Fix the live defect in `admit-successor!` where the machine branch appends `(:event matching)` instead of preserving the canonical `:input` payload across normal and held delivery.
   - **Pending-Input Lifecycle & Replay Revalidation**: Explicitly define cancellation, expiry, restart, and stale-request disposal; revalidate public occurrence, custody grant, and exchange lifetime before replay; add additive `begin-export-checked!` (preserving `begin-export!` return compatibility for existing callers).
   - **Observable Snapshot Rejection Diagnostics & Hand-Back Barrier**: Surface `dao.star.ui/snapshot` admission rejections as observable diagnostics instead of silently dropping `:snapshot`, and prove post-hand-back publication obeys the identical fact barrier.
2. **Committed-Fact Observer API (`dao.html.router/observe-committed-snapshot`)**:
   - Signature: `(observe-committed-snapshot router {:keys [session-id fact snapshot occurrence predecessor lineage lease-id]})`.
   - Validates predecessor continuity, fact-fold integrity, and active `lease-id` **without** independently appending to `:facts`, then updates `:facts-index`, renders `yang.html`, and broadcasts SSE frames.
3. **Dual-Peer Race Semantics (Closes B5)**:

| Winner | Loser | Required Outcome |
|---|---|---|
| **GPU** | **HTTP** | HTTP `409 Conflict` with framed SSE reprojection (`router.cljc:2547–2560`), never HTTP `200`. |
| **HTTP** | **GPU** | Latest committed snapshot delivered via stream-peer resynchronization (never HTTP `409`). |

Both orderings must prove **exactly one consumption fact** and **one continuation advancement**, plus tests for blocked publication, `append!` overflow/resync, delayed ack, and SSE reconnect.

### 4.2 Dual-Peer Web Mounting (`dao.html.router` + WebGPU `<canvas>` Slot)

- `yang.html` renders `:gui/stack` with the `data-ignore-morph` viewport slot (`dao-slot-<encoded-key>` / `[data-dao-slot]`) and sibling `:gui/row` HUD controls outside the slot.
- `datomworld.demo.earth-moon-web` resolves the slot via `yang.html.wire/encode-dom-key`, manages `<canvas>` sizing/DPR, preserves the canvas across SSE morphs, routes HUD actions via `dao.html.router`, routes viewport drags via `dao.star.driver`, and handles WebGPU device loss, reconnect, and teardown.

### 4.3 Fenced Gesture Checkpoint State Machine (Closes M3)

Active drags (`:scrub` or `:orbit`) during UCF continuation migration follow an explicit 7-state fenced machine:

```
preview ──► checkpoint-pending ──► committed-park ──► exporting ──► granted ──► reattached ──► settled
   │                 │                    │               │                                      ▲
   │                 └── (publish fail / export refused) ─┴──► preview (replay buffered input)   │
   └─────────────────┴────────────────────┴───────────────┴── (Escape / cancel) ──► cancelled ───┘
```

- **Bounded Post-Cutoff Retention (No Silent Drops)**: Upon entering `checkpoint-pending`, `source-seq` is frozen at `cutoff-source-seq`, and any subsequent pointer deltas or terminal `release`/`cancel` events arriving before `granted` are retained in a bounded coalescing buffer (coalescing move deltas, preserving exact terminal `release`/`cancel` flag).
- **Failed-Export Recovery**: If checkpoint publication fails or `begin-export-checked!` refuses export, the peer transitions deterministically back to `preview`, replays the retained delta, and delivers any buffered `release`/`cancel` **exactly once**—zero lost updates.
- **Unheld-Interval Release/Cancel Settlement**: If `release` or `cancel` arrives during `committed-park` / `exporting`, it is attached to the handoff or settled immediately upon `reattached` (deduplicated by `gesture-id` + terminal flag).
- **Sequence Spaces & Checkpoint Payload**: Separate `source-seq` vs `receiver-local-seq`; checkpoint carries `{:gesture-id :drag-action :base-seconds :was-playing? :base-orbit :preview-delta :clock-epoch :cutoff-source-seq}`.
- **Cancel Rollback**: Scrub cancel restores exact `base-seconds` + `was-playing?` (incrementing `:clock-epoch`); orbit cancel restores exact `base-orbit`.

---

## 5. Phased Implementation Plan & Slice Dependencies

| Slice | Scope | Depends On | Key Deliverables & Exit Criteria |
|---|---|---|---|
| **Slice 0A** | Freeze baseline artifacts | `master` (`53246d569`) | Record existing oracle, gesture-migration, lifecycle, and host suite results against pinned `master`. |
| **Slice 0B1** | Generic stack cold-load, subsystem registration & baseline contracts | Slice 0A | Register `:dao.star` in `src/dev/subsystems.edn`; create `src/dev/check_no_cart_dep.clj`; minimal test-local Yin VM program; Gate 1 literal `ui/snapshot` fixture (`:status :ok`); Gate 2 dual-compiler (`yang.gui` + `yang.html`) fixture; external `:view/portal` compile; UCF round-trip; mobile Jolt baseline footprint. |
| **Slice 0C** | Layer 1 `world.cljc` appearance & environment extensions | Slice 0B1 | `:model :material/blinn-phong`, `:base-color-factor`, `:specular`, `:shininess` (preserving `:base-color` keyword refs); `:scene/environment` `:ambient` & `:background`; PBR backward-compatibility tests. |
| **Slice 0D** | Executable Layer 2 GPU scene + HUD composition | Slice 0C | `yang.postgraphics.wgpu` lowers 3 indexed textured meshes, perspective camera, lighting, `:compare :less-equal` depth, isolated offscreen color+depth portal clear composited in painter order (or full-viewport root portal restriction refusing unsupported interleavings pre-submission). Tests: outside-portal sentinel, equal-depth, overlapping HUD, multi-portal. |
| **Slice 0E** | Generic `dao.star.driver` Mode 2 custody hardening | Slice 0B1 | Publication fencing; `session-step!` fresh-state + yielded-request export guard; `answer!` outcomes; `admit-successor!` canonical `:input` fix (`driver.cljc:754`); cancellation/expiry/replay revalidation; `begin-export-checked!`; observable snapshot rejection diagnostics; post-hand-back barrier tests. |
| **Slice 1** | Production Earth/Moon core, World, Stage 0 VM, Assets & Dual-Peer Authority | Slices 0C, 0D, 0E | `earth_moon_{model,world,star,assets,preview,peers}.cljc`; `dao.html.router/observe-committed-snapshot`; HTTP 409 / stream-peer resync race tests; M3 bounded gesture checkpoint; all 3 kernels `[:register :stack :semantic]`. |
| **Slice 0B2** | 4-runtime portability of production Earth/Moon namespaces | Slice 1 | Cold-load & byte-identical Merkle mesh/World/snapshot + 4,096-byte ring parity across JVM, Node CLJS, Dart CLJD, and Jolt. |
| **Slice 2** | Browser realization (Peer View A + Peer View B) | Slice 0B2 | `earth_moon_web.cljs`: live WebGPU scene+HUD, DOM-only fallback, simultaneous DOM + WebGPU `<canvas>` `data-ignore-morph` slot, HTTP/SSE 409 recovery, DPR resize, device loss, teardown. |
| **Slice 3A** | Desktop Jolt & JVM (macOS, Linux, Windows) | Slice 0B2 | macOS Metal (AppKit activation + bounded occlusion recovery), Linux X11/Vulkan + headless, Windows Win32/D3D12 batch ABI v1 (`bb demo:earth-moon-win`), JVM Swing async UI-thread separation + headless oracle. |
| **Slice 3B** | Shared CLJD/Flutter presentation (all 5 Flutter targets) | Slice 3A | Native WGPU offscreen/readback edge + admitted `dao.postgraphics.flutter` software fallback exercised across macOS, Linux, Windows, Android, and iOS Flutter targets. |
| **Slice 4** | Mobile Jolt (Android & iOS) + Full 42-Test `M8` Suite + Perf Telemetry | Slices 2, 3A, 3B | Android headless oracle (`bb demo:earth-moon-android --tick 0 --frames 1 --auto-close`) + interactive `jolt_relay_*` launcher app (`bash tools/earth-moon-launcher-app/build.sh run`), iOS `dao_ios_*` (`bb demo:earth-moon-ios --gate`), all 42 `M8` replacement `deftest` vars green across `[:register :stack :semantic]`, real-presentation perf budgets met. |
| **Slice 5** | Gate 17A authorization → Legacy deletion → Gate 17B verification | Slice 4 | Remove superseded legacy files & obsolete tests; verify Gate 17B `rg` scan exits `1` across `src test demo tools`. |

### Complete Legacy Consumer Inventory (Closes m4)

All legacy consumers migrated in Slices 3A–4 or retired in Slice 5:
- `src/cljc/datomworld/demo/earth_moon_{scene,input,session,vm,host,batch_core,mac}.cljc`
- `src/jolt/datomworld/demo/earth_moon_{batch,host,host_vm,desktop,scheme_assets}.jolt`
- `demo/earth_moon_headless.jolt`, `demo/postgraphics_input.jolt`, `tools/earth-moon-linux/x11_fixture.jolt`
- `test/datomworld/demo/earth_moon_{vm,host,scene,session,input,mac}_test.cljc`
- `test/datomworld/demo/earth_moon_{batch,host}_test.jolt`
- `test/datomworld/demo/earth_moon_jvm_test.clj`, `test/datomworld/demo/window_resize_test.clj`, `test/datomworld/demo/windowed_skip_test.clj`

---

## 6. Complete 42-Row `M8` Legacy Test Migration Ledger (Verified 1-to-1)

Every `deftest` in `test/datomworld/demo/earth_moon_host_test.cljc` (31) and `test/datomworld/demo/earth_moon_vm_test.cljc` (11) maps 1-to-1 to a replacement `deftest` var that must pass across `[:register :stack :semantic]` before Gate 17A authorizes deletion.

### 6.1 `test/datomworld/demo/earth_moon_host_test.cljc` (31 Tests)

| # | Legacy `deftest` Var | Line | Replacement Namespace | Replacement `deftest` Var |
|---|---|---|---|---|
| 1 | `boundary1-ringbuffer-driver-round-trip` | :70 | `dao.star.driver-test` | `star-driver-ringbuffer-round-trip` |
| 2 | `p1-1-delayed-pass-submission-and-rollback` | :121 | `dao.star.driver-test` | `star-driver-delayed-pass-submission-and-rollback` |
| 3 | `p1-2-originating-frame-readback-attribution` | :232 | `datomworld.demo.earth-moon-star-test` | `originating-frame-readback-attribution` |
| 4 | `p2-2-close-error-propagation` | :401 | `dao.star.driver-test` | `star-driver-close-error-propagation` |
| 5 | `r2-p1-1-cljd-reader-conditional-precedence` | :459 | `datomworld.demo.earth-moon-portability-test` | `cljd-reader-conditional-precedence` |
| 6 | `r2-p1-2-bounded-boundary2-fact-retention` | :495 | `dao.star.driver-test` | `bounded-fact-retention-policy` |
| 7 | `r2-p2-2-deferred-render-failure-settlement` | :546 | `datomworld.demo.earth-moon-star-test` | `deferred-render-failure-settlement` |
| 8 | `r3-p2-terminal-failures-and-max-pending-age` | :638 | `dao.star.driver-test` | `terminal-failures-and-max-pending-age` |
| 9 | `r4-p2-throwing-on-render-failure-settles-once` | :887 | `datomworld.demo.earth-moon-star-test` | `throwing-on-render-failure-settles-once` |
| 10 | `unified-driver-session-and-yin-vm-round-trip` | :970 | `datomworld.demo.earth-moon-star-test` | `unified-driver-session-and-yin-vm-round-trip` |
| 11 | `r1-p1-manual-exchange-arguments-and-driver-validation` | :1059 | `dao.star.driver-test` | `manual-exchange-arguments-and-driver-validation` |
| 12 | `r1-p1-resize-during-async-render-and-failure-settlement` | :1100 | `datomworld.demo.earth-moon-star-test` | `resize-during-async-render-and-failure-settlement` |
| 13 | `r1-p2-close-connection-guarantees-stream-closure-and-public-host-migration` | :1187 | `dao.star.driver-test` | `close-connection-guarantees-stream-closure-and-migration` |
| 14 | `r2-p1-1-migrated-attachment-does-not-replay-settled-requests` | :1256 | `dao.star.driver-test` | `migrated-attachment-does-not-replay-settled-requests` |
| 15 | `r3-ownership-transfer-linearization-and-cursor-validation` | :1366 | `dao.star.driver-test` | `ownership-transfer-linearization-and-cursor-validation` |
| 16 | `r4-handoff-busy-guard-and-cursor-holder-validation` | :1497 | `dao.star.driver-test` | `handoff-busy-guard-and-cursor-holder-validation` |
| 17 | `r5-nested-dispatch-keeps-ownership-fenced-until-outer-settlement` | :1584 | `dao.star.driver-test` | `nested-dispatch-keeps-ownership-fenced-until-settlement` |
| 18 | `r7-surface-handoff-with-outstanding-reads` | :1668 | `dao.star.driver-test` | `surface-handoff-with-outstanding-reads` |
| 19 | `r7-retirement-between-read-and-dispatch` | :1714 | `dao.star.driver-test` | `retirement-between-read-and-dispatch` |
| 20 | `r7-ended-owner-refused-before-retirement` | :1766 | `dao.star.driver-test` | `ended-owner-refused-before-retirement` |
| 21 | `r6-handoff-custody-and-atomic-retirement` | :1802 | `dao.star.driver-test` | `handoff-custody-and-atomic-retirement` |
| 22 | `r2-p1-2-asset-reply-settles-before-texture-validation-throws` | :2049 | `datomworld.demo.earth-moon-assets-test` | `asset-reply-settles-before-texture-validation-throws` |
| 23 | `r2-p2-1-bounded-input-batch-overflow-ordering-and-drain` | :2112 | `dao.star.driver-test` | `bounded-input-batch-overflow-ordering-and-drain` |
| 24 | `r2-p3-1-close-connection-preserves-original-exception` | :2149 | `dao.star.driver-test` | `close-connection-preserves-original-exception` |
| 25 | `boundary1-flow-dsl-surface-and-runtime-lifecycle` | :2190 | `dao.star.driver-test` | `flow-dsl-surface-and-runtime-lifecycle` |
| 26 | `boundary1-flow-vm-requests-flow-through-out-port` | :2268 | `dao.star.driver-test` | `flow-vm-requests-flow-through-out-port` |
| 27 | `boundary1-flow-stage-fault-propagation` | :2299 | `dao.star.driver-test` | `flow-stage-fault-propagation` |
| 28 | `boundary1-flow-retryable-close-and-drained-final-state` | :2369 | `dao.star.driver-test` | `flow-retryable-close-and-drained-final-state` |
| 29 | `boundary1-flow-eviction-surfaces-error` | :2413 | `dao.star.driver-test` | `flow-eviction-surfaces-error` |
| 30 | `boundary1-flow-vm-admission-validation-and-safe-sender-close` | :2440 | `dao.star.driver-test` | `flow-vm-admission-validation-and-safe-sender-close` |
| 31 | `boundary1-flow-vm-rejects-nil-fact` | :2585 | `dao.star.driver-test` | `flow-vm-rejects-nil-fact` |

### 6.2 `test/datomworld/demo/earth_moon_vm_test.cljc` (11 Tests)

| # | Legacy `deftest` Var | Line | Replacement Namespace | Replacement `deftest` Var |
|---|---|---|---|---|
| 32 | `compiles-and-parks-on-all-three-linearized-kernels` | :60 | `datomworld.demo.earth-moon-star-test` | `compiles-and-parks-on-all-three-linearized-kernels` |
| 33 | `boundary1-epoch-gating-and-asset-reissue` | :102 | `datomworld.demo.earth-moon-assets-test` | `epoch-gating-and-asset-reissue-with-device-gen` |
| 34 | `orbit-and-scrub-input-and-escape-stop` | :144 | `datomworld.demo.earth-moon-model-test` | `orbit-and-scrub-input-and-escape-stop` |
| 35 | `offscreen-oracle-lifecycle-and-sanitize-fact` | :204 | `datomworld.demo.earth-moon-star-test` | `offscreen-oracle-lifecycle-and-sanitize-fact` |
| 36 | `ucf-continuation-migration-mid-session` | :255 | `datomworld.demo.earth-moon-star-test` | `ucf-continuation-migration-mid-session` |
| 37 | `window-oracle-and-pointer-coalescing` | :326 | `datomworld.demo.earth-moon-star-test` | `window-oracle-and-pointer-coalescing` |
| 38 | `pure-primitives-and-ucf-active-gesture-migration-equivalence` | :379 | `datomworld.demo.earth-moon-star-test` | `fenced-gesture-checkpoint-migration-equivalence` |
| 39 | `machine-data-boundary-strict-enforcement` | :464 | `datomworld.demo.earth-moon-star-test` | `machine-data-boundary-strict-enforcement` |
| 40 | `incremental-contact-coalescing-and-non-autoclose-frames` | :515 | `datomworld.demo.earth-moon-star-test` | `incremental-contact-coalescing-and-non-autoclose-frames` |
| 41 | `r2-p2-2-vm-gesture-dispatch-telemetry` | :556 | `datomworld.demo.earth-moon-star-test` | `vm-gesture-dispatch-telemetry` |
| 42 | `glm-p2-wait-set-scan-and-semantic-template-validation` | :661 | `datomworld.demo.earth-moon-star-test` | `wait-set-scan-and-semantic-template-validation` |

---

## 7. Complete 17-Gate Acceptance Matrix (Restoring All Approved Brief Guarantees)

| Gate | Slice | Guarantee | Pass Criterion |
|---|---|---|---|
| **Gate 1** | 0B1 | Negative contract & closed `dao.star.ui/snapshot` admission | `(= :ok (:status (ui/snapshot canonical-earth-moon-snapshot)))`; unknown root keys and target/render-state leaks (`:frame/clear`, `:state/*`, `:wgsl`, `:html`) refused with observable diagnostics. |
| **Gate 2** | 0B1 / 0B2 | Portable mesh (incl. JVM fractional UV normalization) & dual-compiler fixture | Zero JVM `Ratio` values; round-half-away-from-zero quantized meshes + 4,096-byte ring + canonical World produce byte-identical Merkle addresses across JVM, Node CLJS, Dart CLJD, and Jolt; both `yang.gui` and `yang.html` accept `canonical-earth-moon-snapshot`. |
| **Gate 3** | 0C | World coverage & Layer 1 appearance schema | Blinn-Phong material props, `:scene/environment` `:ambient` + `:background`, `:light/directional` `:pose`+`:illuminance`, scalar `:translate`/`:scale`, explicit `:scene/camera` `:camera` pass admission; existing PBR Worlds unaffected. |
| **Gate 4** | 0D | GPU submission (3 indexed meshes + textures + camera + lighting + `:less-equal` depth + isolated portal clear + HUD) | Outside-portal sentinel untouched, equal-depth matches `:less-equal`, overlapping HUD composites above portal, multi-portal ordering verified, unsupported interleavings refused pre-submission. |
| **Gate 5** | 1 / 3A | Scripted oracle parity | Exact scripted semantic state (`:scripted-seconds`), hemisphere & texture-tint threshold oracle (`earth_moon_mac.cljc:151–169`), Moon-front/Moon-behind, ring visibility, non-default orbit, and resized viewport fixtures pass. |
| **Gate 6** | 4 | Presentation cadence & platform budgets | Meets §8.2 CPU/GPU/60–120 Hz live presentation, startup, RSS, and mobile bundle-size budgets with separated evidence (N2). |
| **Gate 7** | 1 | Occurrence isolation & M1/M2 parity | **0 new occurrences** emitted during idle cadence animation; `1.134375` multiplier, delayed-attach, reconnect, stale-epoch clamp/reject, paused/scrub freeze, and all M2 keyboard/drag bindings pass. |
| **Gate 8** | 1 | Drag boundedness | Terminal-local preview produces 0 occurrence storms during pointer-move and emits exactly 1 semantic commit on release (or 1 rollback on Escape). |
| **Gate 9** | 1 / 2 | Single-authority publication & Slice 0E custody | `dao.star.driver` is sole `:facts` publisher; `observe-committed-snapshot` never appends to `:facts`; publication fencing, fresh-state `session-step!`, yielded-request export guard, `begin-export-checked!`, observable snapshot rejection diagnostics, and post-hand-back barrier pass. |
| **Gate 10** | 1 / 2 | Dual-peer race (asymmetric transport outcomes) | GPU-win / HTTP-lose → HTTP `409 Conflict` + framed SSE reprojection; HTTP-win / GPU-lose → latest committed snapshot via stream-peer resync. Both assert 1 consumption fact and 1 continuation advancement. |
| **Gate 11** | 0E / 1 | Publication backpressure & held canonical `:input` | Stream-peer `append!` overflow/resync policy, pending-input cancellation/expiry/replay revalidation, and canonical `:input` preservation across normal and held delivery (`driver.cljc:754` fix) pass. |
| **Gate 12** | 1 / 4 | Active gesture migration (`[:register :stack :semantic]`) | 7-state fenced checkpoint machine, bounded post-cutoff retention, failed-export rollback, exactly-once `release`/`cancel`, and cross-kernel parity across `[:register :stack :semantic]` pass. |
| **Gate 13** | 2 | SSE recovery & browser `<canvas>` slot lifecycle | `data-ignore-morph` slot preserved across SSE morphs, DPR resize, WebGPU device loss, reconnect, DOM-only fallback, and teardown pass. |
| **Gate 14** | 1 / 4 | Asset lifecycle & generation fencing | Verified Earth (`2,097,152` B), Moon (`524,288` B), and `4×256` Ring (`4,096` B) bytes; `:loading`/`:ready`/`:failed`/`:retired` states; stale `(device-gen, req-id, rev)` and disposed callbacks dropped cleanly. |
| **Gate 15** | 3A / 3B / 4 | Native lifecycle across all 6 OSes & 5 Flutter targets | macOS AppKit activation & bounded occlusion recovery; Linux X11 resize; Windows DX12 batch ABI v1; JVM Swing async UI thread; Android `jolt_relay_*` & iOS `dao_ios_*` surface loss/recreation; all 5 Flutter targets exercised. |
| **Gate 16** | All Slices | Dependency isolation & `dao.nao.wgpu` closure | `bb -f src/dev/check_no_cart_dep.clj` exits `0`; `clojure -M:test -n dao.nao.wgpu.dependency-test` passes; native terminals load zero `yang.html`/`dao.html.router` namespaces. |
| **Gate 17A** | 5 (Pre-delete) | Pre-deletion authorization | Gates 1–16 green; all 42 `M8` replacement `deftest` vars pass across `[:register :stack :semantic]` + failure injections; rollback verified. |
| **Gate 17B** | 5 (Post-delete) | Post-deletion retirement completeness | Qualified retired-namespace `rg` scan across `src test demo tools` exits **`1`** (0 matches; `0`/`2` = FAIL), preserving `demo.earth-moon-mac`, `bb demo:earth-moon-mac`, and `:earth-moon/{earth,moon,ring}`; separate file-absence check confirms all retired source files deleted; full regression suites stay green. |

---

## 8. Verified Command Inventory & Performance Budgets (Closes M7, M8, m3, m4, N1, N2)

### 8.1 Executable Command Inventory (`[EXISTING]` vs `[NEW in Slice X]`)

| Tag | Command | Purpose / Profile |
|---|---|---|
| `[EXISTING]` | `clojure -M:test -n dao.nao.wgpu.dependency-test` | `dao.nao.wgpu` closure invariant (after every slice) |
| `[NEW in Slice 0B1]` | `bb -f src/dev/check_no_cart_dep.clj` | Static zero-`dao.star.cart*` dependency gate |
| `[NEW in Slice 0B1]` | `bb test:sub:list dao.star` | List `dao.star` tests (enabled by registering `:dao.star` in `src/dev/subsystems.edn`) |
| `[NEW in Slice 0B1]` | `bb test:sub:clj dao.star` / `bb test:sub:clj dao.star --slow` | JVM `dao.star` suite (fast vs `--slow`) |
| `[NEW in Slice 0B1]` | `bb test:sub:cljs dao.star` / `bb test:sub:cljs dao.star --slow` | Node/CLJS `dao.star` suite (fast vs `--slow`) |
| `[NEW in Slice 0B1]` | `bb test:sub:cljd dao.star` / `bb test:sub:cljd dao.star --slow` | Dart/CLJD `dao.star` suite (fast vs `--slow`) |
| `[EXISTING]` | `bb jolt:run -Srepro -M:jolt:jolt-test src/dev/jolt_test_runner.clj <ns...>` | Jolt test runner (`bb.edn:294,361–362`) |
| `[EXISTING]` | `bb demo:earth-moon-jvm --headless --frames 1 --auto-close` | JVM headless offscreen capture oracle (bypasses Swing; `earth_moon_jvm.clj:330–331,410–412`) |
| `[EXISTING]` | `bb demo:earth-moon-jvm --frames 600 --auto-close` | Interactive JVM Swing live window presentation & async UI-thread lifecycle (macOS, Linux, Windows) |
| `[EXISTING]` | `bb demo:earth-moon-mac --frames 600 --auto-close` | macOS Jolt/Metal live presentation |
| `[EXISTING]` | `bb demo:earth-moon-linux --headless --tick 0` | Linux headless deterministic tick oracle |
| `[EXISTING]` | `bb test:earth-moon-linux-x11` | Linux X11 window presentation & input under Xvfb |
| `[EXISTING]` | `bb demo:earth-moon-win --frames 600 --auto-close` | Windows Jolt Win32/D3D12 batch ABI v1 |
| `[EXISTING]` | `bb demo:earth-moon-android --tick 0 --frames 1 --auto-close` | Android emulator headless offscreen readback oracle (`tools/earth-moon-android/run.sh:83,102–109`) |
| `[EXISTING]` | `bash tools/earth-moon-launcher-app/build.sh run` | Interactive Android launcher-app build, install, and launch staging `demo/earth_moon_android.jolt` & `host_shim.c` (`jolt_relay_*`, touch, surface lifecycle) |
| `[EXISTING]` | `bb demo:earth-moon-ios --gate` | iOS simulator UIKit `dao_ios_*` gate |
| `[EXISTING]` | `bb build:demo` / `bb build:demo-cljd datomworld.demo.earth-moon` | Browser CLJS release & Flutter CLJD build |
| `[NEW in Slice 0B1]` | `clojure -M:test -n datomworld.demo.earth-moon-contract-test` | Gate 1 & Gate 2 canonical snapshot + dual-compiler fixture |
| `[NEW in Slice 0B2]` | `bb test:earth-moon-4rt` | 4-runtime (JVM + Node CLJS + Dart CLJD + Jolt) quantized mesh, `4×256` ring & World Merkle parity |
| `[NEW in Slice 4]` | `bb test:earth-moon-m8` / `bb test:earth-moon-m8 --slow` | All 42 `M8` replacement `deftest` vars across `[:register :stack :semantic]` |
| `[NEW in Slice 5]` | `rg -n --glob '!collab/**' --glob '!docs/**' 'datomworld\.demo\.earth-moon-(host(-vm)?|vm|batch(-core)?|scene|session|input|mac|scheme-assets)\b' src test demo tools` | Gate 17B qualified retired-namespace scan (**PASS = exit `1`**, FAIL = `0` or `2`; preserves `demo.earth-moon-mac`, `bb demo:earth-moon-mac`, and `:earth-moon/{earth,moon,ring}`) |
| `[NEW in Slice 5]` | `for f in src/cljc/datomworld/demo/earth_moon_{scene,input,session,vm,host,batch_core,mac}.cljc src/jolt/datomworld/demo/earth_moon_{batch,host,host_vm,scheme_assets}.jolt; do test ! -e "$f" || exit 1; done` | Gate 17B retired source-file deletion check (**PASS = exit `0`**) |

### 8.2 Performance Budgets & Separated Evidence (Closes M8, N2)

Acceptance reports for Gate 6 and Gate 15 must record **three separate evidence categories**:
1. **GPU Submission Timing**:
   - Render CPU duration: `p50 <= 8.0 ms`, `p95 <= 12.0 ms`.
   - GPU encode + submit latency: `<= 4.0 ms`.
2. **Offscreen Readback Oracle**:
   - Deterministic headless `--tick 0` / `:scripted-seconds` pixel & depth verification (never conflated with live display cadence).
3. **Live Display Presentation & Footprint Budgets (Real Presentation Evidence)**:
   - Presentation interval: `60 Hz` target `16.67 ms +/- 1.5 ms`; `120 Hz` target `8.33 ms +/- 1.0 ms`; missed-vsync rate `< 1.0%` over 600 frames.
   - Cold startup ceiling: Jolt desktop `<= 800 ms`, Mobile Jolt `<= 1000 ms`, JVM desktop `<= 2500 ms`, Browser first-frame `<= 3000 ms`, Flutter targets `<= 2500 ms`.
   - Peak RSS ceiling: Jolt desktop `<= 120 MiB`, Mobile Jolt `<= 96 MiB` (bundle size delta `<= 4 MiB` over Slice 0B1 baseline), JVM desktop `<= 250 MiB`, Flutter targets `<= 220 MiB`.

---

## 9. Six-Platform × Four-Runtime Verification Matrix (Closes M7, M8)

| Host OS | Runtime | GPU Backend | Presentation Mode | Command | Falsifiable Exit Evidence |
|---|---|---|---|---|---|
| **Web** | JS (CLJS) | WebGPU + DOM | Live `<canvas>` in `data-ignore-morph` slot + DOM-only fallback | `bb build:demo` + Slice 2 Playwright/Chrome harness | Live WebGPU frames, DOM HUD actions, HTTP 409/SSE recovery, device-loss recovery, `<= 3000 ms` first-frame |
| **macOS** | Jolt | Metal | Live SDL3/AppKit window | `bb demo:earth-moon-mac --frames 600 --auto-close` | 60/120 Hz cadence, AppKit occlusion recovery, `<= 800 ms` startup, `<= 120 MiB` RSS |
| **macOS** | JVM | Native WGPU (FFM/JNA) | Headless offscreen oracle | `bb demo:earth-moon-jvm --headless --frames 1 --auto-close` | Offscreen RGBA8 oracle pixel/tint pass (bypasses Swing) |
| **macOS** | JVM | Native WGPU (FFM/JNA) | Interactive Swing window (async blit) | `bb demo:earth-moon-jvm --frames 600 --auto-close` | Live Swing presentation, UI-thread non-blocking, keyboard/drag + resize/close, `<= 2500 ms` startup, `<= 250 MiB` RSS |
| **macOS** | CLJD (Flutter) | Native WGPU edge + Software fallback | Desktop Flutter window | `bb build:demo-cljd` + macOS Flutter run | Live rendered frames + software fallback admission, `<= 220 MiB` RSS |
| **Linux** | Jolt | Vulkan | X11 window (Xvfb) + headless oracle | `bb test:earth-moon-linux-x11` & `bb demo:earth-moon-linux --headless --tick 0` | X11 resize + input parity, headless tick-0 oracle pass, `<= 120 MiB` RSS |
| **Linux** | JVM | Native WGPU (FFM/JNA) | Headless oracle + interactive Swing window | `bb demo:earth-moon-jvm --headless --frames 1 --auto-close` & `bb demo:earth-moon-jvm --frames 600 --auto-close` | Offscreen oracle pass + live Swing presentation & resize/close lifecycle, `<= 2500 ms` startup, `<= 250 MiB` RSS |
| **Linux** | CLJD (Flutter) | Native WGPU edge + Software fallback | Desktop Flutter window | `bb build:demo-cljd` + Linux Flutter run | Live rendered frames + software fallback admission, `<= 220 MiB` RSS |
| **Windows** | Jolt | D3D12 (Batch ABI v1) | Win32 live window | `bb demo:earth-moon-win --frames 600 --auto-close` | DX12 batch ABI v1 60 Hz cadence, `<= 800 ms` startup, `<= 120 MiB` RSS |
| **Windows** | JVM | Native WGPU (FFM/JNA) | Headless oracle + interactive Swing window | `bb demo:earth-moon-jvm --headless --frames 1 --auto-close` & `bb demo:earth-moon-jvm --frames 600 --auto-close` | Offscreen oracle pass + live Swing presentation & resize/close lifecycle, `<= 2500 ms` startup, `<= 250 MiB` RSS |
| **Windows** | CLJD (Flutter) | Native WGPU edge + Software fallback | Desktop Flutter window | `bb build:demo-cljd` + Windows Flutter run | Live rendered frames + software fallback admission, `<= 220 MiB` RSS |
| **Android** | Jolt | Vulkan (offscreen batch) | Headless emulator readback oracle | `bb demo:earth-moon-android --tick 0 --frames 1 --auto-close` | Offscreen tick-0 RGBA8 readback oracle pass (`tools/earth-moon-android/run.sh:83,102–109`) |
| **Android** | Jolt | Vulkan (`jolt_relay_*`) | Interactive Android launcher app (`demo/earth_moon_android.jolt` + `host_shim.c`) | `bash tools/earth-moon-launcher-app/build.sh run` | Live `jolt_relay_host_facts` / `jolt_relay_input_poll`, touch drag/tap, surface loss/recreation, `<= 1000 ms` startup, `<= 96 MiB` RSS, `<= 4 MiB` bundle delta |
| **Android** | CLJD (Flutter) | Native WGPU edge + Software fallback | Mobile Flutter APK | `bb build:demo-cljd` + Android Flutter run | Touch drag/tap, lifecycle resume, `<= 220 MiB` RSS |
| **iOS** | Jolt | Metal (`dao_ios_*` UIKit) | Simulator / device native surface | `bb demo:earth-moon-ios --gate` | `dao_ios_surface_get` / `dao_ios_pointer_pop` / `dao_ios_activity`, `<= 1000 ms` startup, `<= 96 MiB` RSS, `<= 4 MiB` bundle delta |
| **iOS** | CLJD (Flutter) | Native WGPU edge + Software fallback | Mobile Flutter app | `bb build:demo-cljd` + iOS Flutter run | Touch drag/tap, lifecycle resume, `<= 220 MiB` RSS |
