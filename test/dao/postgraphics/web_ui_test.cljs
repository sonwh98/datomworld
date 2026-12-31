(ns dao.postgraphics.web-ui-test
  "Comprehensive CLJS/Node coverage for the OD-5A browser WebGPU UI host
   (`dao.postgraphics.web-ui`): the pure host state machine (vertical pipeline,
   OD-4 on-demand/cadence scheduling, OD-3A bounded terminal-local ephemeral
   state vs committed :dao.star/input, DPI/resize recompilation) and the thin
   `mount-web-ui!`/`unmount-web-ui!` browser adapter driving an injected mock
   WebGPU backend — no real GPU or browser DOM anywhere."
  (:require [cljs.test :refer [deftest is testing]]
            [dao.nao.wgpu.command :as command]
            [dao.postgraphics.web-ui :as ui]
            [dao.postgraphics.geometry :as geometry]
            [dao.star.ui :as star-ui]
            [dao.stream :as stream]))


;; =============================================================================
;; Fixtures: canonical :dao.star/ui snapshots (Stage 1 + Stage 2 hiccup)
;; =============================================================================

(def ^:private lineage :lineage/web-ui)


(defn- snapshot
  ([n] (snapshot n {}))
  ([n overrides]
   (merge {:dao.gui/snapshot-version 1
           :dao.star/lineage lineage
           :dao.star/occurrence (str "occ-" n)
           :dao.gui/tx n
           :dao.gui/clock-policy :on-demand
           :dao.gui/state {}
           :dao.gui/actions
           {:counter/inc {:dao.ui/action {:action/id :counter/inc
                                          :label "Increment" :enabled? true}}
            :counter/blocked {:dao.ui/action {:action/id :counter/blocked
                                              :label "Blocked" :enabled? false}}}
           :dao.gui/tree
           [:gui/border-pane
            {:gui/id :pane/root
             :north [:rect {:width 320 :height 10 :color [0.15 0.15 0.15 1]}]
             :center [:gui/scroll {:gui/id :scroll/body :node-id :scroll/body
                                   :width 320 :height 150}
                      [:gui/column {}
                       [:gui/button {:gui/id :widget/inc :node-id :btn/inc
                                     :on-tap true :action/id :counter/inc
                                     :a11y/role :button :a11y/label "Increment"
                                     :a11y/actions #{:activate}
                                     :width 120 :height 44
                                     :gui/style {:fill [0.1 0.2 0.5 1] :radii 5}}
                        [:text {:value "Increment" :font-family "monospace"
                                :font-size 14 :color [1 1 1 1]}]]
                       [:gui/button {:gui/id :widget/dis :node-id :btn/dis
                                     :on-tap true :action/id :counter/blocked
                                     :a11y/role :button :a11y/label "Blocked"
                                     :a11y/actions #{:activate}
                                     :width 120 :height 44
                                     :gui/style {:fill [0.4 0.4 0.4 1] :radii 5}}
                        [:text {:value "Blocked" :font-family "monospace"
                                :font-size 14 :color [1 1 1 1]}]]]]
             :south [:gui/text-input {:gui/id :widget/name :node-id :input/name
                                      :value "abc" :width 320 :height 28
                                      :gui/style {:fill [0.9 0.9 0.92 1]}}]}]}
          overrides)))


(defn- ingest
  ([snap] (ingest snap {}))
  ([snap init-opts]
   (ui/ingest-ui-snapshot (ui/init-host-state init-opts) snap)))


(defn- admitted
  [result]
  (is (empty? (filter #(= :error (:severity %)) (:diagnostics result)))
      (pr-str (:diagnostics result)))
  (:state result))


(defn- tick
  ([state] (tick state 0))
  ([state now-ms]
   (ui/tick-frame state {:now-ms now-ms})))


(defn- event!
  ([state ev] (ui/handle-dom-event state ev))
  ([state ev canvas] (ui/handle-dom-event state ev canvas)))


(defn- compiled-region
  "The bounds of the first positive-size region of node-id in the compiled
   projected geometry, or nil."
  [state node-id]
  (some (fn [region]
          (let [b (:bounds region)]
            (when (and (pos? (:width b)) (pos? (:height b))) b)))
        (get-in state [:compiled :projected-geometry :regions node-id :regions])))


(defn- region-center
  [state node-id]
  (let [b (compiled-region state node-id)]
    (is (some? b) (str "no compiled region for " node-id))
    (when b
      [(+ (:x b) (/ (:width b) 2.0))
       (+ (:y b) (/ (:height b) 2.0))])))


(defn- inputs-of
  "All semantic :dao.star/input envelopes from a sequence of results."
  [results]
  (vec (mapcat :inputs results)))


;; =============================================================================
;; Vertical pipeline (OD-5A): snapshot -> stage1/expand -> yang.gui/compile
;; (:dpi-scale) -> geometry/project -> lower-ui-fragment -> wgpu commands
;; =============================================================================

(deftest vertical-pipeline-compiles-and-lowers-one-frame-per-dpi
  (testing "dpi-scale 1.25"
    (let [host (admitted (ingest (snapshot 1) {:viewport [800 600] :dpi-scale 1.25}))
          result (tick host 1000)
          frame (:frame result)]
      (is (some? frame) (pr-str (:diagnostics result)))
      (is (:submitted? result))
      ;; Physical extent is the dpi-scaled integer surface size.
      (is (= [1000 750] (:physical-extent frame)))
      (is (= 1.25 (:dpi-scale frame)))
      ;; Layer 1 World stays logical: extent is the viewport, never physical,
      ;; and no GPU metadata was attached to the world itself.
      (is (= [800 600] (get-in frame [:world :space :extent])))
      (is (not (contains? (:world frame) :physical-placements)))
      ;; Derived placements ride alongside the world, tagged with the scale.
      (is (= 1.25 (:dpi-scale (:physical-placements frame))))
      ;; Command batch: surface configure first, two draw2d programs, the
      ;; presenting pass, every command spec-valid.
      (let [commands (:commands frame)
            ops (mapv #(get % :dao.nao.wgpu/op) commands)
            surface-cmd (first (filter #(= :dao.nao.wgpu/surface
                                           (:dao.nao.wgpu/op %)) commands))
            programs (filter #(= :dao.nao.wgpu/program (:dao.nao.wgpu/op %)) commands)
            pass (some #(when (:dao.nao.wgpu/present? %) %) commands)]
        (is (= :dao.nao.wgpu/surface (first ops)))
        (is (= :configure (:dao.nao.wgpu/action surface-cmd)))
        (is (= [1000 750] (:dao.nao.wgpu/extent surface-cmd)))
        (is (= :bgra8unorm (:dao.nao.wgpu/format surface-cmd)))
        (is (= 2 (count programs)))
        (is (= #{:draw2d/solid :draw2d/glyph}
               (set (map :dao.nao.wgpu/id programs))))
        (is (some? pass))
        (is (= :main (get-in pass [:dao.nao.wgpu/surface :slot])))
        (is (every? command/valid? commands))
        ;; Render-pass targets carry the browser surface format, not the
        ;; sRGB-tagged lowering format.
        (is (every? #(= :bgra8unorm (get-in % [:state :targets 0 :format]))
                    (mapcat :ops (filter #(= :render (:kind %))
                                         (:dao.nao.wgpu/steps pass))))))))
  (testing "dpi-scale 2.0 doubles the physical extent, not the world"
    (let [host (admitted (ingest (snapshot 2) {:viewport [800 600] :dpi-scale 2.0}))
          frame (:frame (tick host 0))]
      (is (= [1600 1200] (:physical-extent frame)))
      (is (= [800 600] (get-in frame [:world :space :extent])))
      (is (= 2.0 (:dpi-scale (:physical-placements frame)))))))


(deftest pipeline-hit-tests-through-projected-geometry
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
        state (:state (tick host 0))
        projected (get-in state [:compiled :projected-geometry])]
    ;; Projecting the compiled world again is pure and reproducible.
    (is (= projected (geometry/project (get-in state [:compiled :world]))))
    ;; The plain north rect declares no interaction: only authored regions hit.
    (is (nil? (ui/hit-test-point projected 5.0 5.0 :pointer)))
    (let [[bx by] (region-center state :btn/inc)]
      (is (some? bx))
      (let [hit (ui/hit-test-point projected bx by :pointer)]
        (is (= :btn/inc (:node-id hit)))
        (is (and (some? (:x (:local-position hit)))
                 (some? (:y (:local-position hit))))))
      ;; A point outside every region misses (the stretched south text input
      ;; spans the full width, so the gap right of the scroll is empty space).
      (is (nil? (ui/hit-test-point projected 400.0 300.0 :pointer))))))


(deftest second-frame-reuses-programs-and-releases-prior-resources
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
        t1 (tick host 0)
        frame-1 (:frame t1)
        state-1 (:state t1)
        frame-1-releases (filter #(and (= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %))
                                       (= :release (:dao.nao.wgpu/action %)))
                                 (:commands frame-1))
        ;; A hover move over empty space changes no ephemeral state: the host
        ;; stays clean and the idle tick compiles nothing.
        hovered (event! state-1 {:type :pointermove :x 400 :y 300})
        t2 (tick (:state hovered) 10)]
    (is (= 1 (:frame-seq frame-1)))
    (is (empty? frame-1-releases) "the first frame has no prior resources")
    (is (false? (:submitted? t2)) "no redraw without an ephemeral change")
    ;; Ephemeral-only change (wheel): redraw without any new snapshot.
    (let [wheeled (event! (:state t2) {:type :wheel :x 400 :y 300 :delta-y 1})
          t3 (tick (:state wheeled) 20)
          frame-2 (:frame t3)
          cmds (:commands frame-2)
          ops (mapv #(get % :dao.nao.wgpu/op) cmds)
          pass-idx (first (keep-indexed #(when (:dao.nao.wgpu/present? %2) %1) cmds))
          release-idxs (keep-indexed #(when (and (= :dao.nao.wgpu/resource (:dao.nao.wgpu/op %2))
                                                 (= :release (:dao.nao.wgpu/action %2)))
                                        %1)
                                     cmds)]
      (is (= 2 (:frame-seq frame-2)) "two compiles: snapshot + one ephemeral")
      ;; Programs and the surface configure are deduplicated: not re-emitted.
      (is (empty? (filter #(= :dao.nao.wgpu/program %) ops)))
      (is (empty? (filter #(= :dao.nao.wgpu/surface %) ops)))
      ;; The previous frame's attempt-local resources are released after the pass.
      (is (seq release-idxs))
      (is (every? #(< pass-idx %) release-idxs))
      (is (every? command/valid? cmds)))))


;; =============================================================================
;; OD-4 scheduling: :on-demand idles clean; :cadence keeps ticking
;; =============================================================================

(deftest on-demand-submits-zero-redundant-frames-when-idle
  (testing "a bare host with no snapshot stays fully idle"
    (let [bare (ui/init-host-state)]
      (is (= :idle (:action (ui/next-cadence-action bare 0))))
      (is (= :no-snapshot (:reason (ui/next-cadence-action bare 0))))
      (let [t0 (tick bare 0)]
        (is (false? (:submitted? t0)))
        (is (nil? (:frame t0))))))
  (testing "a clean :on-demand host submits nothing on repeated ticks"
    (let [host (admitted (ingest (snapshot 1)))
          first-tick (tick host 0)]
      (is (:submitted? first-tick) "the dirty snapshot compiled once")
      (let [state (:state first-tick)]
        (dotimes [_ 5]
          (let [t (tick state 100)]
            (is (false? (:submitted? t)))
            (is (nil? (:frame t)))
            (is (= :idle (:action (:action t))))
            (is (= :clean (:reason (:action t))))))
        (is (= 1 (:frame-seq state)) "no extra frame was compiled")))))


(deftest snapshot-resize-and-ephemeral-changes-are-the-on-demand-triggers
  (let [host (admitted (ingest (snapshot 1)))
        state (:state (tick host 0))
        resized (:state (event! state {:type :resize :width 500 :height 400}))]
    (is (contains? (:dirty-reasons resized) :resize))
    (let [resized-tick (tick resized 10)]
      (is (:submitted? resized-tick))
      (is (false? (:dirty? (:state resized-tick)))))
    ;; An ephemeral change (wheel) redraws but emits zero :dao.star/input.
    (let [wheeled (event! (:state (tick resized 10)) {:type :wheel :x 1 :y 1 :delta-y 4})
          state-2 (:state wheeled)]
      (is (empty? (:inputs wheeled)))
      (is (:dirty? state-2))
      (is (:submitted? (tick state-2 20)))
      (is (false? (:submitted? (tick (:state (tick state-2 20)) 30)))))))


(deftest explicit-cadence-keeps-ticking-and-hz-paces-the-ticks
  (testing ":cadence clock-policy drives a vsync rAF cadence"
    (let [host (admitted (ingest (snapshot 1 {:dao.gui/clock-policy :cadence})))
          state (:state (tick host 0))]
      (is (= :render-cadence (:action (ui/next-cadence-action state 5))))
      (is (= :vsync (:mode (ui/next-cadence-action state 5))))
      (is (= :raf (:schedule (ui/next-cadence-action state 5))))
      (dotimes [i 3]
        (is (:submitted? (tick (if (zero? i) host state) (* 100 (inc i))))
            "cadence compiles every tick"))))
  (testing "state-declared hz cadence waits out the interval"
    (let [host (admitted (ingest (snapshot 1 {:dao.gui/state
                                              {:cadence {:mode :hz :hz 10}}})))
          state-1 (:state (tick host 0))]
      ;; The first render happened at t=0; the same instant is inside the
      ;; 100 ms period, so the next action paces on a timer.
      (let [pacing (ui/next-cadence-action state-1 0)]
        (is (= :wait (:action pacing)))
        (is (= :hz (:mode pacing)))
        (is (= 10 (:hz pacing))))
      ;; 30 ms into a 100 ms period: wait with the remaining delay.
      (let [wait (ui/next-cadence-action state-1 30)]
        (is (= :wait (:action wait)))
        (is (= :hz (:mode wait)))
        (is (< 60.0 (:delay-ms wait) 71.0)))
      (let [held (tick state-1 30)]
        (is (false? (:submitted? held)))
        (is (nil? (:frame held))))
      (is (:submitted? (tick state-1 100)) "the period elapsed: render")))
  (testing "animation activity in state also activates the cadence"
    (let [host (admitted (ingest (snapshot 1 {:dao.gui/state {:animation/active? true}})))
          state (:state (tick host 0))]
      (is (= :render-cadence (:action (ui/next-cadence-action state 1)))))))


;; =============================================================================
;; OD-3A bounded terminal-local ephemeral state vs committed :dao.star/input
;; =============================================================================

(deftest hover-and-wheel-stay-terminal-local
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
        state-0 (:state (tick host 0))
        [bx by] (region-center state-0 :btn/inc)]
    (testing "hover is terminal-local: dirty redraw, zero inputs"
      (let [r (event! state-0 {:type :pointermove :x bx :y by :time-ms 5})]
        (is (empty? (:inputs r)))
        (is (contains? (:dirty-reasons (:state r)) :ephemeral))
        (is (= :btn/inc (get-in (:state r) [:ephemeral :hover-node-id])))
        ;; After the hover redraw is flushed, same-node movement neither
        ;; dirties the host nor emits anything.
        (let [flushed (:state (tick (:state r) 1))
              r2 (event! flushed {:type :pointermove :x (+ bx 1) :y by})]
          (is (empty? (:inputs r2)))
          (is (false? (:dirty? (:state r2)))))))
    (testing "120 wheel ticks accumulate terminal-local scroll, zero inputs"
      (let [log (atom [])
            final (reduce (fn [state _]
                            (let [r (event! state {:type :wheel :x bx :y by :delta-y 2})]
                              (swap! log conj r)
                              (:state r)))
                          state-0
                          (range 120))]
        (is (empty? (inputs-of @log)) "zero :dao.star/input from scrolling")
        (is (= 240.0 (get-in final [:ephemeral :scroll-offsets :scroll/body :y])))))
    (testing "wheel positions round to the canonical micro-grid"
      (let [r (event! state-0 {:type :wheel :x 10.5432198765 :y 10.5432198765
                               :delta-y 1.111111111})]
        (is (= {:x 10.54322 :y 10.54322}
               (get-in r [:normalized-event :position])))
        (is (= 1.111111 (:y (get-in r [:normalized-event :delta]))))))))


(deftest wheel-scroll-bounds-evict-oldest-target-fifo
  (let [host (admitted (ingest (snapshot 1)
                               {:viewport [640 480] :max-ephemeral-entries 1}))
        state (:state (tick host 0))
        [bx by] (region-center state :btn/inc)
        ;; Wheel inside the scroll region resolves the scroll target.
        after-1 (:state (event! state {:type :wheel :x bx :y by :delta-y 3}))
        ;; Wheel in the empty space right of the scroll (the south text input
        ;; stretches across the full width) falls back to the viewport target.
        after-2 (:state (event! after-1 {:type :wheel :x 400 :y 300 :delta-y 3}))]
    (is (= #{:scroll/body} (set (keys (get-in after-1 [:ephemeral :scroll-offsets])))))
    ;; The single-entry bound evicted the older target FIFO.
    (is (= [:viewport] (get-in after-2 [:ephemeral :scroll-order])))
    (is (= #{:viewport} (set (keys (get-in after-2 [:ephemeral :scroll-offsets])))))
    (is (= 3.0 (get-in after-2 [:ephemeral :scroll-offsets :viewport :y])))))


(deftest tap-hit-testing-emits-canonical-star-input-and-respects-disabled-actions
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
        state (:state (tick host 0))
        [ix iy] (region-center state :btn/inc)
        [dx dy] (region-center state :btn/dis)
        r-down (event! state {:type :pointerdown :x ix :y iy :time-ms 10})
        r-up (event! (:state r-down) {:type :pointerup :x ix :y iy :time-ms 60})
        inputs (inputs-of [r-down r-up])]
    ;; Pointerdown commits focus; pointerup commits the tap. Both are canonical.
    (is (= 2 (count inputs)))
    (is (every? #(= :ok (:status (star-ui/invocation %))) inputs))
    (let [[focus tap] inputs]
      (is (= :focus-commit (get-in focus [:dao.star/input :event/kind])))
      (is (= :dao.gui/focus (get-in focus [:dao.star/input :action/id])))
      (is (= :btn/inc (get-in focus [:dao.star/input :node-id])))
      (is (= :tap (get-in tap [:dao.star/input :event/kind])))
      (is (= :counter/inc (get-in tap [:dao.star/input :action/id])))
      (is (= :btn/inc (get-in tap [:dao.star/input :node-id])))
      (is (= lineage (:dao.star/lineage tap)))
      (is (= "occ-1" (:dao.star/occurrence tap))))
    ;; A disabled action degrades silently: focus still commits, tap does not.
    (let [blocked (event! (:state r-up)
                          {:type :pointerdown :x dx :y dy :time-ms 70})
          blocked-up (event! (:state blocked)
                             {:type :pointerup :x dx :y dy :time-ms 80})
          b-inputs (inputs-of [blocked blocked-up])]
      (is (= 1 (count b-inputs)))
      (is (= :focus-commit (get-in (first b-inputs) [:dao.star/input :event/kind])))))
  (testing "a pointerup away from the pointerdown node never taps"
    (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
          state (:state (tick host 0))
          [ix iy] (region-center state :btn/inc)
          r-down (event! state {:type :pointerdown :x ix :y iy})
          r-up (event! (:state r-down) {:type :pointerup :x 400 :y 300})
          inputs (inputs-of [r-down r-up])]
      (is (= 1 (count inputs)) "the pointerdown still commits focus")
      (is (every? #(= :focus-commit (get-in % [:dao.star/input :event/kind])) inputs))
      (is (not (some #(= :tap (get-in % [:dao.star/input :event/kind])) inputs)))))
  (testing "a pointercancel never taps"
    (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
          state (:state (tick host 0))
          [ix iy] (region-center state :btn/inc)
          r-down (event! state {:type :pointerdown :x ix :y iy})
          r-cancel (event! (:state r-down) {:type :pointercancel :x ix :y iy})
          r-up (event! (:state r-cancel) {:type :pointerup :x ix :y iy})
          inputs (inputs-of [r-down r-cancel r-up])]
      (is (= 1 (count inputs)) "the pointerdown still commits focus")
      (is (not (some #(= :tap (get-in % [:dao.star/input :event/kind])) inputs))))))


(deftest secondary-pointer-events-do-not-interrupt-the-active-pointer
  (let [state (:state (tick (admitted (ingest (snapshot 1) {:viewport [640 480]})) 0))
        [bx by] (region-center state :btn/inc)
        [tx ty] (region-center state :input/name)
        down (event! state {:type :pointerdown :x bx :y by :pointer-id 1})
        secondary-down (event! (:state down) {:type :pointerdown :x tx :y ty :pointer-id 2})
        secondary-up (event! (:state secondary-down) {:type :pointerup :x bx :y by :pointer-id 2})
        secondary-cancel (event! (:state secondary-up) {:type :pointercancel :x bx :y by :pointer-id 2})
        up (event! (:state secondary-cancel) {:type :pointerup :x bx :y by :pointer-id 1})]
    (is (empty? (inputs-of [secondary-down secondary-up secondary-cancel])))
    (is (= (:state down) (:state secondary-down) (:state secondary-up) (:state secondary-cancel)))
    (is (= 1 (count (:inputs up))))
    (is (= :tap (get-in (first (:inputs up)) [:dao.star/input :event/kind])))
    (is (= :btn/inc (get-in (first (:inputs up)) [:dao.star/input :node-id])))
    (is (nil? (get-in (:state up) [:ephemeral :active-pointer])))))


(deftest pointer-and-snapshot-focus-loss-cancel-ime
  (let [state (:state (tick (admitted (ingest (snapshot 1) {:viewport [640 480]})) 0))
        [tx ty] (region-center state :input/name)
        down (event! state {:type :pointerdown :x tx :y ty})
        up (event! (:state down) {:type :pointerup :x tx :y ty})
        composing (:state (event! (:state up) {:type :compositionupdate :data "preedit"}))]
    (testing "pressing outside the UI commits a canonical blur"
      (let [blur (event! composing {:type :pointerdown :x 1000 :y 1000})
            [input] (:inputs blur)]
        (is (= 1 (count (:inputs blur))))
        (is (= :ok (:status (star-ui/invocation input))))
        (is (= {:action/id :dao.gui/blur
                :node-id :input/name
                :event/kind :focus-commit
                :arguments {:focused? false :reason :pointer}}
               (select-keys (:dao.star/input input) [:action/id :node-id :event/kind :arguments])))
        (is (nil? (get-in blur [:state :ephemeral :focus-node-id])))
        (is (false? (get-in blur [:state :ephemeral :ime :composing?])))
        (is (= "" (get-in blur [:state :ephemeral :ime :preedit])))
        (is (empty? (:inputs (event! (:state blur) {:type :compositionend :data "preedit"}))))))
    (testing "a snapshot cancels only when its focus override moves away"
      (let [publish (fn [overrides] (ui/ingest-ui-snapshot composing (snapshot 2 overrides)))]
        (doseq [overrides [{} {:dao.gui/focus {:node-id :input/name}}]]
          (is (= "preedit" (get-in (publish overrides) [:state :ephemeral :ime :preedit]))))
        (doseq [target [:btn/inc nil]]
          (let [result (publish {:dao.gui/focus target})]
            (is (empty? (:diagnostics result)))
            (is (empty? (:inputs result)))
            (is (= target (get-in result [:state :ephemeral :focus-node-id])))
            (is (false? (get-in result [:state :ephemeral :ime :composing?])))
            (is (nil? (get-in result [:state :ephemeral :ime :node-id])))))))))


(deftest ime-preedit-is-terminal-local-and-commits-once
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
        state (:state (tick host 0))
        [tx ty] (region-center state :input/name)
        focus (event! state {:type :pointerdown :x tx :y ty})
        ;; compositionstart + update: provisional preedit stays terminal-local.
        c1 (event! (:state focus) {:type :compositionstart})
        c2 (event! (:state c1) {:type :compositionupdate :data "hello"})
        preedit-state (:state c2)]
    (is (= 1 (count (:inputs focus))) "pointerdown committed focus only")
    (is (empty? (inputs-of [c1 c2])) "zero :dao.star/input from preedit")
    (is (get-in preedit-state [:ephemeral :ime :composing?]))
    (is (= "hello" (get-in preedit-state [:ephemeral :ime :preedit])))
    (is (= 5 (get-in preedit-state [:ephemeral :ime :selection :length])))
    (is (contains? (:dirty-reasons preedit-state) :ephemeral))
    ;; The preedit redraw still compiles cleanly (composing editor state).
    (let [recompiled (tick preedit-state 10)]
      (is (:submitted? recompiled))
      (is (empty? (filter #(= :error (:severity %)) (:diagnostics recompiled)))))
    ;; compositionend commits exactly one canonical text-commit input.
    (let [end (event! (:state c2) {:type :compositionend :data "hello"})]
      (is (= 1 (count (:inputs end))))
      (let [commit (first (:inputs end))]
        (is (= :ok (:status (star-ui/invocation commit))))
        (is (= :text-commit (get-in commit [:dao.star/input :event/kind])))
        (is (= :dao.gui/text-commit (get-in commit [:dao.star/input :action/id])))
        (is (= :input/name (get-in commit [:dao.star/input :node-id])))
        (is (= "hello" (get-in commit [:dao.star/input :arguments :text])))
        (is (= :ime (get-in commit [:dao.star/input :arguments :origin]))))
      (is (false? (get-in (:state end) [:ephemeral :ime :composing?])))
      (is (= "" (get-in (:state end) [:ephemeral :ime :preedit]))))
    ;; While composing, keyboard events belong to the IME: Enter never
    ;; commits a key action until the composition ends.
    (let [enter-ime (event! preedit-state
                            {:type :keydown :code "Enter" :key "Enter"})]
      (is (empty? (:inputs enter-ime)))))
  (testing "a non-ASCII preedit stays terminal-local and degrades at lowering"
    (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
          state (:state (tick host 0))
          [tx ty] (region-center state :input/name)
          focus (event! state {:type :pointerdown :x tx :y ty})
          c1 (event! (:state focus) {:type :compositionstart})
          ;; The embedded alpha atlas cannot shape é; the redraw refuses the
          ;; paragraph and reports a lowering diagnostic without ever throwing.
          c2 (event! (:state c1) {:type :compositionupdate :data "héllo"})
          recompiled (tick (:state c2) 10)]
      (is (empty? (inputs-of [c1 c2])) "the preedit itself emits nothing")
      (is (false? (:submitted? recompiled)))
      (is (seq (:diagnostics recompiled)))
      (is (false? (:dirty? (:state recompiled))) "the failure does not spin")
      ;; The terminal-local preedit still commits canonically.
      (let [end (event! (:state c2) {:type :compositionend :data "héllo"})]
        (is (= 1 (count (:inputs end))))
        (is (= "héllo"
               (get-in (first (:inputs end)) [:dao.star/input :arguments :text]))))))
  (testing "an empty IME commit emits nothing"
    (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
          state (:state (tick host 0))
          end (event! state {:type :compositionend :data ""})]
      (is (empty? (:inputs end)))))
  (testing "oversized preedit clamps to the bounded buffer"
    (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
          state (:state (tick host 0))
          long (event! state {:type :compositionupdate
                              :data (apply str (repeat 6000 "x"))})]
      (is (= 4096 (count (get-in (:state long) [:ephemeral :ime :preedit])))))))


(deftest keyboard-traversal-and-key-actions-emit-star-inputs
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
        state (:state (tick host 0))]
    (testing "Tab traverses authored focusables in deterministic order"
      ;; The portable order (no :focus/order declared) is the pr-str of the
      ;; node ids: :btn/dis, :btn/inc, then :input/name.
      (let [tab-1 (event! state {:type :keydown :code "Tab" :key "Tab"})
            focus-1 (:inputs tab-1)]
        (is (= 1 (count focus-1)))
        (is (= :btn/dis (get-in (first focus-1) [:dao.star/input :node-id])))
        (is (= :tab (get-in (first focus-1) [:dao.star/input :arguments :reason])))
        (let [tab-2 (event! (:state tab-1) {:type :keydown :code "Tab" :key "Tab"})
              tab-3 (event! (:state tab-2) {:type :keydown :code "Tab" :key "Tab"})]
          (is (= :btn/inc
                 (get-in (first (:inputs tab-2)) [:dao.star/input :node-id])))
          (is (= :input/name
                 (get-in (first (:inputs tab-3)) [:dao.star/input :node-id])))
          (let [back (event! (:state tab-3)
                             {:type :keydown :code "Tab" :key "Tab" :shift? true})]
            (is (= :btn/inc
                   (get-in (first (:inputs back)) [:dao.star/input :node-id])))))))
    (testing "Enter on the focused button commits its key action"
      (let [tab-1 (event! state {:type :keydown :code "Tab" :key "Tab"})
            tab-2 (event! (:state tab-1) {:type :keydown :code "Tab" :key "Tab"})
            enter (event! (:state tab-2) {:type :keydown :code "Enter" :key "Enter"})]
        (is (= 1 (count (:inputs enter))))
        (let [evt (first (:inputs enter))]
          (is (= :key-action (get-in evt [:dao.star/input :event/kind])))
          (is (= :counter/inc (get-in evt [:dao.star/input :action/id])))
          (is (= :btn/inc (get-in evt [:dao.star/input :node-id])))
          (is (= :enter (get-in evt [:dao.star/input :arguments :key]))))
        (is (empty? (:inputs (event! (:state enter) {:type :keyup :code "Enter"}))))))
    (testing "Space also activates the focused button"
      (let [tab-1 (event! state {:type :keydown :code "Tab" :key "Tab"})
            tab-2 (event! (:state tab-1) {:type :keydown :code "Tab" :key "Tab"})
            space (event! (:state tab-2) {:type :keydown :code "Space" :key " "})]
        (is (= 1 (count (:inputs space))))))
    (testing "editing keys on a focused text input commit a key action"
      (let [tab-1 (event! state {:type :keydown :code "Tab" :key "Tab"})
            tab-2 (event! (:state tab-1) {:type :keydown :code "Tab" :key "Tab"})
            tab-3 (event! (:state tab-2) {:type :keydown :code "Tab" :key "Tab"})
            backspace (event! (:state tab-3)
                              {:type :keydown :code "Backspace" :key "Backspace"})]
        (is (= 1 (count (:inputs backspace))))
        (let [evt (first (:inputs backspace))]
          (is (= :key-action (get-in evt [:dao.star/input :event/kind])))
          (is (= :input/name (get-in evt [:dao.star/input :node-id])))
          (is (= :dao.gui/key-action (get-in evt [:dao.star/input :action/id]))))))
    (testing "unbound keys commit nothing but track bounded key state"
      (let [r (event! state {:type :keydown :code "KeyQ" :key "q"})]
        (is (empty? (:inputs r)))
        (is (contains? (get-in (:state r) [:ephemeral :keys-down]) :key/keyq))))))


(deftest keys-down-is-bounded
  (let [host (admitted (ingest (snapshot 1)))
        final (reduce (fn [state i]
                        (:state (event! state {:type :keydown
                                               :code (str "Key" i)
                                               :key (str "q" i)})))
                      host
                      (range 80))]
    (is (<= (count (get-in final [:ephemeral :keys-down])) 64))))


(deftest typed-input-and-dom-focus-blur-commit-star-inputs
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
        state (:state (tick host 0))]
    (testing "typed input commits text"
      (let [typed (event! state {:type :input :data "hello" :node-id :input/name})]
        (is (= 1 (count (:inputs typed))))
        (let [evt (first (:inputs typed))]
          (is (= :text-commit (get-in evt [:dao.star/input :event/kind])))
          (is (= "hello" (get-in evt [:dao.star/input :arguments :text])))
          (is (= :typing (get-in evt [:dao.star/input :arguments :origin]))))))
    (testing "synthetic text input on a focused button is ignored"
      (let [focused (:state (event! state {:type :focus :node-id :btn/inc}))]
        (doseq [ev [{:type :input :data "hello"}
                    {:type :input :data "hello" :node-id :btn/inc :is-composing? true}]]
          (let [result (event! focused ev)]
            (is (empty? (:inputs result)))
            (is (= focused (:state result)))))))
    (testing "DOM focus and blur commit focus events"
      (let [foc (event! state {:type :focus :node-id :btn/inc})
            blur (event! (:state foc) {:type :blur})]
        (is (= 1 (count (:inputs foc))))
        (is (= :focus-commit (get-in (first (:inputs foc)) [:dao.star/input :event/kind])))
        (is (= 1 (count (:inputs blur))) "blur commits a :dao.gui/blur focus event")
        (is (= :dao.gui/blur (get-in (first (:inputs blur)) [:dao.star/input :action/id])))
        (is (nil? (get-in (:state blur) [:ephemeral :focus-node-id])))))
    (testing "blur without prior focus commits nothing"
      (let [blur (event! state {:type :blur})]
        (is (empty? (:inputs blur)))))
    (testing "blur clears active pointer and IME composing state"
      (let [host2 (admitted (ingest (snapshot 1) {:viewport [640 480]}))
            state2 (:state (tick host2 0))
            [tx ty] (region-center state2 :input/name)
            down (event! state2 {:type :pointerdown :x tx :y ty})
            comp (event! (:state down) {:type :compositionupdate :data "x"})
            blur (event! (:state comp) {:type :blur})]
        (is (nil? (get-in (:state blur) [:ephemeral :active-pointer])))
        (is (false? (get-in (:state blur) [:ephemeral :ime :composing?])))))))


;; =============================================================================
;; DPI / resize: recompile with new :dpi-scale, World stays logical
;; =============================================================================

(deftest resize-and-dpi-change-recompile-with-fresh-surface-generation
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480] :dpi-scale 1.0}))
        state (:state (tick host 0))
        resized (event! state {:type :resize :width 1024 :height 768 :dpi-scale 2.0})
        r-state (:state resized)]
    (is (empty? (:inputs resized)))
    (is (= [1024 768] (:viewport r-state)))
    (is (= 2.0 (:dpi-scale r-state)))
    (is (= #{:resize :dpi} (:dirty-reasons r-state)))
    (is (= 2 (:surface-generation r-state)))
    (is (false? (:surface-configured? r-state)))
    (is (= {} (:compile-cache r-state)) "the memo cache does not survive a DPI change")
    (let [frame (:frame (tick r-state 10))
          surface-cmd (some #(when (= :dao.nao.wgpu/surface (:dao.nao.wgpu/op %)) %)
                            (:commands frame))]
      (is (= [2048 1536] (:physical-extent frame)))
      (is (= 2.0 (:dpi-scale frame)))
      (is (= [1024 768] (get-in frame [:world :space :extent])))
      (is (= [2048 1536] (:dao.nao.wgpu/extent surface-cmd)))
      (is (= 2 (get-in surface-cmd [:dao.nao.wgpu/generation])))
      (is (every? command/valid? (:commands frame))))
    ;; A resize that changes nothing is not even dirty.
    (let [noop (event! (:state (tick r-state 10))
                       {:type :resize :width 1024 :height 768 :dpi-scale 2.0})]
      (is (false? (:dirty? (:state noop)))))))


(deftest dpi-change-event-alone-recompiles
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480] :dpi-scale 1.0}))
        state (:state (tick host 0))
        dpi (event! state {:type :dpi-change :dpi-scale 1.5})
        frame (:frame (tick (:state dpi) 5))]
    (is (contains? (:dirty-reasons (:state dpi)) :dpi))
    (is (= 1.5 (:dpi-scale frame)))
    (is (= [960 720] (:physical-extent frame)))
    (is (= [640 480] (get-in frame [:world :space :extent])))))


;; =============================================================================
;; Negative contract: malformed snapshots, invalid events, submission errors
;; =============================================================================

(deftest malformed-snapshots-degrade-with-diagnostics-and-never-throw
  (let [host (ui/init-host-state)]
    (testing "non-map snapshot"
      (let [r (ui/ingest-ui-snapshot host "not a snapshot")]
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r))))
        (is (nil? (:snapshot (:state r))))))
    (testing "missing admission fields"
      (let [r (ui/ingest-ui-snapshot host {:dao.gui/tree [:rect {}]})]
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r))))
        (is (nil? (:snapshot (:state r))))))
    (testing "invalid clock policy"
      (let [r (ui/ingest-ui-snapshot host (snapshot 1 {:dao.gui/clock-policy :whenever}))]
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r))))))
    (testing "non-monotonic tx against the admitted predecessor"
      (let [s1 (admitted (ingest (snapshot 1)))
            r (ui/ingest-ui-snapshot s1 (snapshot 1))]
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r))))
        (is (= 1 (:dao.gui/tx (:snapshot (:state r)))) "previous snapshot retained")))
    (testing "duplicate occurrence against the admitted predecessor"
      (let [s1 (admitted (ingest (snapshot 5)))
            r (ui/ingest-ui-snapshot s1 (snapshot 6 {:dao.star/occurrence "occ-5"
                                                     :dao.gui/tx 9}))]
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r))))))
    (testing "non-portable payload is refused"
      (let [r (ui/ingest-ui-snapshot host (snapshot 1 {:dao.gui/state {:gpu/handle 3}}))]
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r))))
        (is (nil? (:snapshot (:state r))))))))


(deftest compile-failures-degrade-cleanly-without-throwing
  (testing "compiling without a snapshot warns"
    (let [r (ui/compile-frame (ui/init-host-state))]
      (is (nil? (:frame r)))
      (is (seq (filter #(= :warning (:severity %)) (:diagnostics r))))))
  (testing "a tree the compiler rejects yields diagnostics, never a throw"
    (let [bad (snapshot 1 {:dao.gui/tree
                           [:gui/text-input {:node-id :input/x :value "x"}]})
          ;; Stage 1 expansion succeeds; yang.gui requires :gui/id on editors.
          host (:state (ui/ingest-ui-snapshot (ui/init-host-state {:viewport [640 480]})
                                              bad))
          t (tick host 0)]
      (is (false? (:submitted? t)))
      (is (nil? (:frame t)))
      (is (seq (filter #(= :error (:severity %)) (:diagnostics t))))
      (is (false? (:dirty? (:state t))) "the failure does not spin the scheduler")))
  (testing "invalid host state resets safely"
    (let [r (ui/tick-frame "bogus" {})]
      (is (false? (:submitted? r)))
      (is (map? (:state r))))
    (let [r (ui/compile-frame 42)]
      (is (nil? (:frame r)))
      (is (map? (:state r))))))


(deftest invalid-dom-events-degrade-with-warnings-and-never-throw
  (let [host (admitted (ingest (snapshot 1)))
        warn? (fn [r] (seq (filter #(= :warning (:severity %)) (:diagnostics r))))]
    (testing "nil, unknown, and malformed events"
      (is (warn? (event! host nil)))
      (is (warn? (event! host {:type :bogus :x 1 :y 1})))
      (is (warn? (event! host "pointerdown")))
      (is (warn? (event! host {:type :resize :width -5 :height 100})))
      (is (warn? (event! host {:type :resize :width 100 :height 100 :dpi-scale 0})))
      (is (warn? (event! host {:type :pointermove :x "NaN" :y 1})))
      (is (warn? (event! host {:type :keydown})))
      (is (warn? (event! host {:type :wheel :x 1 :y 1 :delta-y "fast"}))))
    (testing "state survives every invalid event unchanged"
      (let [after (reduce (fn [state ev] (:state (event! state ev)))
                          host
                          [nil {:type :bogus} {:type :resize :width -1 :height 1}
                           {:type :pointermove :x "x" :y "y"}])]
        (is (= (:snapshot host) (:snapshot after)))))
    (testing "events still resolve after invalid ones"
      (let [moved (event! host {:type :pointermove :x 1 :y 1})]
        (is (empty? (filter #(= :error (:severity %)) (:diagnostics moved))))))))


;; =============================================================================
;; Thin browser adapter: mount/unmount with injected mocks
;; =============================================================================

(deftest mount-drives-od-4-through-injected-mocks
  (let [canvas-listeners (atom [])
        window-listeners (atom [])
        canvas #js {:listeners canvas-listeners
                    :addEventListener (fn [name handler]
                                        (swap! canvas-listeners conj [name handler]))
                    :removeEventListener (fn [name handler]
                                           (swap! canvas-listeners
                                                  #(vec (remove
                                                          (fn [[n h]]
                                                            (and (= n name) (identical? h handler)))
                                                          %))))
                    :getBoundingClientRect (fn []
                                             #js {:left 5 :top 7 :width 640 :height 480})
                    :clientWidth 640
                    :clientHeight 480}
        win #js {:listeners window-listeners
                 :devicePixelRatio 1.25
                 :addEventListener (fn [name handler]
                                     (swap! window-listeners conj [name handler]))
                 :removeEventListener (fn [name handler]
                                        (swap! window-listeners
                                               #(vec (remove
                                                       (fn [[n h]]
                                                         (and (= n name) (identical? h handler)))
                                                       %))))
                 :innerWidth 1280
                 :innerHeight 800}
        backend-cmds (atom [])
        backend-batches (atom [])
        backend {:submit! (fn [cmds frame]
                            (swap! backend-batches conj
                                   {:count (count cmds)
                                    :generation (:surface-generation frame)})
                            (swap! backend-cmds into cmds)
                            {:status :ok})}
        rafs (atom [])
        timers (atom [])
        cancelled (atom [])
        now (atom 0.0)
        handle (ui/mount-web-ui! {:canvas canvas
                                  :window win
                                  :backend backend
                                  :request-animation-frame (fn [cb]
                                                             (swap! rafs conj cb)
                                                             (str "raf-" (count @rafs)))
                                  :cancel-animation-frame (fn [id]
                                                            (swap! cancelled conj [:raf id]))
                                  :set-timeout (fn [cb delay]
                                                 (swap! timers conj [cb delay])
                                                 (str "timer-" (count @timers)))
                                  :clear-timeout (fn [id]
                                                   (swap! cancelled conj [:timer id]))
                                  :now-ms (fn [] @now)
                                  :surface-format :bgra8unorm})
        listener-names (fn [atom*] (mapv first @atom*))
        drain-rafs! (fn []
                      (let [queued @rafs]
                        (reset! rafs [])
                        (doseq [cb queued] (cb 16.0))))]
    (testing "the thin shell attaches exactly the declared listeners"
      (is (= ["pointerdown" "pointermove" "pointerup" "pointercancel" "wheel"
              "keydown" "keyup" "compositionstart" "compositionupdate"
              "compositionend" "input" "focus" "blur"]
             (listener-names canvas-listeners)))
      (is (= ["resize" "blur"] (listener-names window-listeners)))
      (is (= [640 480] (:viewport (ui/host-state handle))))
      (is (= 1.25 (:dpi-scale (ui/host-state handle))) "devicePixelRatio was read"))
    (testing "idle mount schedules nothing until a snapshot arrives"
      (is (empty? @rafs))
      (is (empty? @timers)))
    (testing "push-snapshot! schedules one rAF, which renders one batch"
      (ui/push-snapshot! handle (snapshot 1))
      (is (= 1 (count @rafs)) "exactly one rAF was requested")
      (drain-rafs!)
      (is (= 1 (count @backend-batches)))
      (is (every? command/valid? @backend-cmds)))
    (testing "OD-4: after the clean frame the host schedules nothing"
      (is (empty? @rafs))
      (is (empty? @timers))
      (is (false? (:submitted? (ui/flush-frame! handle)))))
    (testing "DOM events reach the pure machine through the real listener"
      (let [handler (second (first (filter #(= "pointermove" (first %))
                                           @canvas-listeners)))
            state-before (ui/host-state handle)]
        (handler #js {:type "pointermove" :clientX 105 :clientY 77 :timeStamp 42})
        (let [state-after (ui/host-state handle)]
          ;; clientX/Y were translated through getBoundingClientRect: (105-5, 77-7).
          (is (nil? (get-in state-before [:ephemeral :hover-node-id])))
          (is (= {:x 100.0 :y 70.0} (get-in state-after [:ephemeral :hover-position])))))
      (is (empty? (:inputs (ui/dispatch-dom-event! handle {:type :blur})))
          "blur on the unfocused state commits no focus event"))
    (testing "unmount detaches every listener and cancels pending work"
      (ui/push-snapshot! handle (snapshot 2))
      (is (= 1 (count @rafs)) "the fresh snapshot scheduled a redraw")
      (ui/unmount-web-ui! handle)
      (is (seq @cancelled) "the pending rAF was cancelled")
      (is (empty? @canvas-listeners))
      (is (empty? @window-listeners))
      (is (false? (:submitted? (ui/flush-frame! handle {:now-ms 99})))
          "flush after unmount degrades")
      (let [after-unmount (ui/dispatch-dom-event! handle {:type :pointermove :x 1 :y 1})]
        (is (empty? (:inputs after-unmount)))
        (is (= 1 (count (:diagnostics after-unmount))) "one not-mounted warning"))
      ;; Idempotent: a second unmount is a no-op.
      (ui/unmount-web-ui! handle)
      (is (empty? @canvas-listeners)))))


(defn- mock-dom-element
  [document]
  (let [attributes (atom {})
        listeners (atom {})
        element #js {:ownerDocument document
                     :listeners listeners
                     :getAttribute (fn [name] (get @attributes name))
                     :setAttribute (fn [name value] (swap! attributes assoc name value))
                     :removeAttribute (fn [name] (swap! attributes dissoc name))
                     :addEventListener (fn [name handler & [options]]
                                         (swap! listeners assoc name [handler options]))
                     :removeEventListener (fn [name handler & [options]]
                                            (let [[added-handler added-options] (get @listeners name)]
                                              (when (and (identical? handler added-handler)
                                                         (identical? options added-options))
                                                (swap! listeners dissoc name))))}]
    (aset element "focus"
          (fn [_options]
            (let [previous (.-activeElement document)]
              (aset document "activeElement" element)
              (when-let [blur (when previous (first (get @(.-listeners previous) "blur")))]
                (blur #js {:type "blur" :relatedTarget element}))
              (when-let [focus (first (get @listeners "focus"))]
                (focus #js {:type "focus" :relatedTarget previous})))))
    element))


(deftest browser-dom-focus-ime-default-actions-and-unmount
  (let [children (atom #{})
        created (atom [])
        body #js {}
        document #js {:body body}
        canvas (mock-dom-element document)
        prevented (atom [])
        inputs (atom [])
        emit! (fn [element type fields]
                (when-let [listener (first (get @(.-listeners element) type))]
                  (let [event (js/Object.assign
                                #js {:type type
                                     :preventDefault (fn [] (swap! prevented conj type))}
                                fields)]
                    (listener event))))
        options {:canvas canvas :viewport [640 480]
                 :request-animation-frame (constantly 1)
                 :backend {:submit! (fn [_ _] {:status :ok})}
                 :on-input #(swap! inputs conj (:dao.star/input %))}]
    (aset body "appendChild" (fn [child]
                               (aset child "parentNode" body)
                               (swap! children conj child)))
    (aset body "removeChild" (fn [child]
                               (aset child "parentNode" nil)
                               (when (identical? child (.-activeElement document))
                                 (aset document "activeElement" nil))
                               (swap! children disj child)))
    (aset document "createElement" (fn [tag]
                                     (swap! created conj tag)
                                     (mock-dom-element document)))
    (let [handle (ui/mount-web-ui! options)
          input (first @children)
          [_ wheel-options] (get @(.-listeners canvas) "wheel")]
      (is (= "0" (.getAttribute canvas "tabindex")))
      (is (= ["input"] @created))
      (is (= "text" (.getAttribute input "type")))
      (is (= "-1" (.getAttribute input "tabindex")))
      (is (re-find #"left:-10000px" (.getAttribute input "style")))
      (is (false? (.-passive wheel-options)))
      (ui/push-snapshot! handle (snapshot 1))
      (is (:submitted? (ui/flush-frame! handle {:now-ms 0})))
      (.focus canvas #js {})
      (emit! canvas "keydown" #js {:key "ArrowLeft"})
      (is (empty? @prevented) "unhandled arrows keep their browser behavior")
      (emit! canvas "wheel" #js {:clientX 10 :clientY 10 :deltaY 12})
      (emit! canvas "keydown" #js {:key "Tab" :shiftKey true})
      (is (identical? input (.-activeElement document)))
      (is (= [:dao.gui/focus] (mapv :action/id @inputs))
          "moving DOM focus to the shim preserves logical focus")
      (emit! input "keydown" #js {:key "ArrowLeft"})
      (emit! input "compositionstart" #js {:data ""})
      (emit! input "compositionupdate" #js {:data "x"})
      (emit! input "input" #js {:data "xy" :isComposing true})
      (is (= "xy" (get-in (ui/host-state handle) [:ephemeral :ime :preedit])))
      (emit! input "keydown" #js {:key "ArrowDown" :isComposing true})
      (emit! input "compositionend" #js {:data "xy"})
      (emit! input "input" #js {:data "xy" :inputType "insertFromComposition"})
      (emit! input "input" #js {:data "z" :inputType "insertText"})
      (is (= [["xy" :ime] ["z" :typing]]
             (mapv (juxt :text :origin)
                   (map :arguments (filter #(= :text-commit (:event/kind %)) @inputs)))))
      (is (= "" (.-value input)))
      (is (= ["wheel" "keydown" "keydown"] @prevented))
      (emit! input "keydown" #js {:key "Tab"})
      (is (identical? canvas (.-activeElement document)))
      (is (not-any? #(= :dao.gui/blur (:action/id %)) @inputs))
      (let [[x y] (region-center (ui/host-state handle) :input/name)]
        (emit! canvas "pointerdown" #js {:clientX x :clientY y :pointerId 1}))
      (is (identical? input (.-activeElement document)))
      (is (= "pointerdown" (peek @prevented)))
      (ui/unmount-web-ui! handle)
      (is (empty? @(.-listeners canvas)) "the wheel removal matches its registered options")
      (is (empty? @(.-listeners input)))
      (is (empty? @children))
      (is (nil? (.getAttribute canvas "tabindex")))
      (ui/unmount-web-ui! handle))
    (testing "an explicit tabindex survives and the shim can be disabled"
      (.setAttribute canvas "tabindex" "3")
      (let [handle (ui/mount-web-ui! (assoc options :ime-input false))]
        (is (= "3" (.getAttribute canvas "tabindex")))
        (is (= ["input"] @created))
        (is (empty? @children))
        (ui/unmount-web-ui! handle)
        (is (= "3" (.getAttribute canvas "tabindex")))))))


(defn- mounted-host
  "Shared mount fixture: injectable mock canvas/window/backend/clocks."
  [{:keys [canvas-width canvas-height dpr backend input-stream]}]
  (let [canvas-listeners (atom [])
        window-listeners (atom [])
        canvas #js {:listeners canvas-listeners
                    :addEventListener (fn [name handler]
                                        (swap! canvas-listeners conj [name handler]))
                    :removeEventListener (fn [name handler]
                                           (swap! canvas-listeners
                                                  #(vec (remove
                                                          (fn [[n h]]
                                                            (and (= n name) (identical? h handler)))
                                                          %))))
                    :getBoundingClientRect (fn []
                                             #js {:left 0 :top 0
                                                  :width (or canvas-width 640)
                                                  :height (or canvas-height 480)})
                    :clientWidth (or canvas-width 640)
                    :clientHeight (or canvas-height 480)}
        win #js {:listeners window-listeners
                 :devicePixelRatio (or dpr 1.0)
                 :addEventListener (fn [name handler]
                                     (swap! window-listeners conj [name handler]))
                 :removeEventListener (fn [name handler]
                                        (swap! window-listeners
                                               #(vec (remove
                                                       (fn [[n h]]
                                                         (and (= n name) (identical? h handler)))
                                                       %))))
                 :innerWidth 1280
                 :innerHeight 800}
        rafs (atom [])
        timers (atom [])
        cancelled (atom [])
        now (atom 0.0)]
    {:canvas canvas
     :canvas-listeners canvas-listeners
     :window win
     :window-listeners window-listeners
     :rafs rafs :timers timers :cancelled cancelled :now now
     :handle (ui/mount-web-ui!
               {:canvas canvas
                :window win
                :backend backend
                :input-stream input-stream
                :request-animation-frame (fn [cb]
                                           (swap! rafs conj cb)
                                           (str "raf-" (count @rafs)))
                :cancel-animation-frame (fn [id] (swap! cancelled conj [:raf id]))
                :set-timeout (fn [cb delay]
                               (swap! timers conj [cb delay])
                               (str "timer-" (count @timers)))
                :clear-timeout (fn [id] (swap! cancelled conj [:timer id]))
                :now-ms (fn [] @now)
                :viewport [640 480]
                :dpi-scale 1.0})
     :drain-rafs! (fn []
                    (let [queued @rafs]
                      (reset! rafs [])
                      (doseq [cb queued] (cb 16.0))))}))


(defn- recording-backend
  [& {:as opts}]
  (let [batches (atom [])
        cmds (atom [])]
    (cond-> {:submit! (fn [commands frame]
                        (swap! batches conj {:count (count commands)
                                             :generation (:surface-generation frame)
                                             :extents (mapv #(get % :dao.nao.wgpu/extent)
                                                            (filter #(= :dao.nao.wgpu/surface
                                                                        (:dao.nao.wgpu/op %))
                                                                    commands))})
                        (swap! cmds into commands)
                        {:status :ok})
             :batches batches
             :commands cmds}
      (:fail? opts)
      (assoc :submit! (fn [_commands _frame]
                        {:status :error :reason (:reason opts :boom)}))
      (:throw? opts)
      (assoc :submit! (fn [_commands _frame]
                        (throw (js/Error. "gpu gone")))))))


(deftest cadence-mode-schedules-raf-after-each-frame
  (let [backend (recording-backend)
        fixture (mounted-host {:backend backend})
        handle (:handle fixture)]
    (ui/push-snapshot! handle (snapshot 1 {:dao.gui/clock-policy :cadence}))
    ((:drain-rafs! fixture))
    (is (= 1 (count @(:batches backend))))
    ;; The cadence is active: another rAF was requested for the next frame.
    (is (= 1 (count @(:rafs fixture))))
    ((:drain-rafs! fixture))
    (is (= 2 (count @(:batches backend))))
    (is (= 1 (count @(:rafs fixture))) "the cadence keeps scheduling")
    (ui/unmount-web-ui! handle)
    (is (seq @(:cancelled fixture)))))


(deftest hz-cadence-paces-timers-through-the-mounted-shell
  (let [backend (recording-backend)
        fixture (mounted-host {:backend backend})
        handle (:handle fixture)]
    (ui/push-snapshot! handle (snapshot 1 {:dao.gui/state {:cadence {:mode :hz :hz 10}}}))
    ((:drain-rafs! fixture))
    (is (= 1 (count @(:batches backend))))
    ;; 0 ms into a 100 ms period after the first frame: the next frame waits
    ;; on a timer.
    (is (= 1 (count @(:timers fixture))))
    (let [[cb delay] (first @(:timers fixture))]
      (is (= 100 delay))
      (reset! (:timers fixture) [])
      (swap! (:now fixture) + 100)
      (cb)
      (is (= 2 (count @(:batches backend))))
      (is (= 1 (count @(:timers fixture))) "the next period is already scheduled"))
    (ui/unmount-web-ui! handle)))


(deftest mounted-resize-handler-recompiles-at-the-new-viewport
  (let [backend (recording-backend)
        fixture (mounted-host {:backend backend})
        handle (:handle fixture)]
    (ui/push-snapshot! handle (snapshot 1))
    ((:drain-rafs! fixture))
    (is (= 1 (count @(:batches backend))))
    ;; The window resize listener recomputes canvas size and devicePixelRatio.
    (let [resize-handler (second (first (filter #(= "resize" (first %))
                                                @(:window-listeners fixture))))]
      (set! (.-clientWidth (:canvas fixture)) 800)
      (set! (.-clientHeight (:canvas fixture)) 600)
      (set! (.-devicePixelRatio (:window fixture)) 2.0)
      (resize-handler #js {:type "resize"})
      (let [state (ui/host-state handle)]
        (is (= [800 600] (:viewport state)))
        (is (= 2.0 (:dpi-scale state)))
        (is (contains? (:dirty-reasons state) :resize))
        (is (contains? (:dirty-reasons state) :dpi))))
    ((:drain-rafs! fixture))
    (let [last-batch (last @(:batches backend))]
      (is (= 2 (:generation last-batch)) "surface generation advanced")
      (is (contains? (set (:extents last-batch)) [1600 1200])
          "the configure command targeted the new physical extent"))
    (ui/unmount-web-ui! handle)))


(deftest backend-failures-degrade-with-diagnostics-and-never-throw
  (testing "a failing submit reports diagnostics without throwing"
    (let [fixture (mounted-host {:backend (recording-backend :fail? true)})
          handle (:handle fixture)]
      (ui/push-snapshot! handle (snapshot 1))
      ((:drain-rafs! fixture))
      (let [r (ui/flush-frame! handle {:force? true :now-ms 5})]
        (is (false? (:submitted? r)))
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r)))
            (pr-str (:diagnostics r))))
      (ui/unmount-web-ui! handle)))
  (testing "a throwing submit is caught as a diagnostic"
    (let [fixture (mounted-host {:backend (recording-backend :throw? true)})
          handle (:handle fixture)]
      (ui/push-snapshot! handle (snapshot 1))
      ((:drain-rafs! fixture))
      (let [r (ui/flush-frame! handle {:force? true :now-ms 9})]
        (is (false? (:submitted? r)))
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r)))
            (pr-str (:diagnostics r))))
      (ui/unmount-web-ui! handle)))
  (testing "a missing backend reports a diagnostic instead of throwing"
    (let [fixture (mounted-host {:backend nil})
          handle (:handle fixture)]
      (ui/push-snapshot! handle (snapshot 1))
      ((:drain-rafs! fixture))
      (let [r (ui/flush-frame! handle {:force? true :now-ms 3})]
        (is (false? (:submitted? r)))
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r)))))
      (ui/unmount-web-ui! handle)))
  (testing "an invalid backend shape reports a diagnostic"
    (let [fixture (mounted-host {:backend {:submit "not a fn"}})
          handle (:handle fixture)]
      (ui/push-snapshot! handle (snapshot 1))
      ((:drain-rafs! fixture))
      (let [r (ui/flush-frame! handle {:force? true :now-ms 5})]
        (is (false? (:submitted? r)))
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r)))))
      (ui/unmount-web-ui! handle))))


(deftest failed-submit-restores-backend-state-and-reconfigures-on-recovery
  (let [fail? (atom false)
        handle (:handle (mounted-host
                          {:backend {:submit! (fn [_ _] {:status (if @fail? :error :ok)})}}))
        _ (ui/push-snapshot! handle (snapshot 1))
        first-frame (:frame (ui/flush-frame! handle {:now-ms 0}))
        _ (reset! fail? true)
        _ (ui/push-snapshot! handle (snapshot 2))
        failed (ui/flush-frame! handle {:now-ms 16})
        rolled-back (ui/host-state handle)
        _ (reset! fail? false)
        _ (ui/push-snapshot! handle (snapshot 3))
        recovered (ui/flush-frame! handle {:now-ms 32})
        commands (get-in recovered [:frame :commands])
        releases (filter #(= :release (:dao.nao.wgpu/action %)) commands)]
    (is (= :error (:status failed)))
    (is (false? (:surface-configured? rolled-back)))
    (is (false? (:dirty? rolled-back)))
    (is (seq (:resources first-frame)))
    (is (not= (:resources first-frame) (get-in failed [:frame :resources])))
    (is (= (:resources first-frame) (:active-resources rolled-back)))
    (is (:submitted? recovered))
    (is (= :configure (:dao.nao.wgpu/action (first commands))))
    (is (< (get-in failed [:frame :surface-generation])
           (get-in recovered [:frame :surface-generation])))
    (is (= (:resources first-frame) (mapv :dao.nao.wgpu/id releases)))
    (is (= (get-in recovered [:frame :resources]) (:active-resources (ui/host-state handle))))
    (is (:surface-configured? (ui/host-state handle)))
    (ui/unmount-web-ui! handle))
  (testing "a failed first submit must register programs on the next frame"
    (let [fail? (atom true)
          handle (:handle (mounted-host
                            {:backend {:submit! (fn [_ _] {:status (if @fail? :error :ok)})}}))]
      (ui/push-snapshot! handle (snapshot 1))
      (is (false? (:submitted? (ui/flush-frame! handle {:now-ms 0}))))
      (is (empty? (:registered-programs (ui/host-state handle))))
      (reset! fail? false)
      (let [result (ui/flush-frame! handle {:force? true :now-ms 16})
            commands (get-in result [:frame :commands])]
        (is (:submitted? result))
        (is (= :configure (:dao.nao.wgpu/action (first commands))))
        (is (some #(= :dao.nao.wgpu/program (:dao.nao.wgpu/op %)) commands))
        (is (not-any? #(= :release (:dao.nao.wgpu/action %)) commands)))
      (ui/unmount-web-ui! handle))))


(deftest two-mounts-hold-independent-lifecycle-state
  (let [backend-1 (recording-backend)
        backend-2 (recording-backend)
        fixture-1 (mounted-host {:backend backend-1})
        fixture-2 (mounted-host {:backend backend-2})
        h1 (:handle fixture-1)
        h2 (:handle fixture-2)]
    (ui/push-snapshot! h1 (snapshot 1))
    (ui/push-snapshot! h2 (snapshot 2))
    ((:drain-rafs! fixture-1))
    ((:drain-rafs! fixture-2))
    (is (= 1 (count @(:batches backend-1))))
    (is (= 1 (count @(:batches backend-2))))
    ;; The two hosts compiled distinct snapshots and never shared frames.
    (is (not= (:dao.gui/tx (:snapshot (ui/host-state h1)))
              (:dao.gui/tx (:snapshot (ui/host-state h2)))))
    (ui/unmount-web-ui! h1)
    (is (seq @(:canvas-listeners fixture-2)) "h2's listeners are untouched")
    (is (empty? @(:canvas-listeners fixture-1)))
    (ui/unmount-web-ui! h2)))


(deftest event-space-geometry-is-reflected-not-mutated
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
        state (:state (tick host 0))
        projected (get-in state [:compiled :projected-geometry])
        event-space (get-in state [:compiled :event-geometry])
        button-b (:bounds (first (:regions (get-in projected [:regions :btn/inc]))))
        event-b (:bounds (first (:regions (get-in event-space [:regions :btn/inc]))))]
    (is (some? button-b))
    (is (some? event-b))
    ;; Bottom-left reflection: x unchanged, y = H - y - h.
    (is (<= (js/Math.abs (- (:x event-b) (:x button-b))) 0.01))
    (is (<= (js/Math.abs (- (:y event-b) (- 480 (:y button-b) (:height button-b)))) 0.01))
    ;; The projected geometry itself was not reflected in place.
    (is (= (:y button-b)
           (:y (:bounds (first (:regions (get-in projected [:regions :btn/inc])))))))))


(deftest stream-writer-backend-submits-batches-and-emits-inputs
  ;; The thin adapter also drives a real `dao.stream` writer backend (the shape
  ;; `dao.nao.wgpu.web/open-stream` returns) and an output input-stream.
  (let [submitted (atom [])
        inputs-out (atom [])
        backend (reify stream/IDaoStreamWriter
                  (append!
                    [_this command]
                    (swap! submitted conj command)
                    {:dao.stream/outcome :dao.stream/ok}))
        input-stream (reify stream/IDaoStreamWriter
                       (append!
                         [_this input]
                         (swap! inputs-out conj input)
                         {:dao.stream/outcome :dao.stream/ok}))
        fixture (mounted-host {:backend backend :input-stream input-stream})
        handle (:handle fixture)]
    (ui/push-snapshot! handle (snapshot 1))
    ((:drain-rafs! fixture))
    (is (seq @submitted) "every lowered command was appended")
    (is (every? command/valid? @submitted))
    (is (= 1 (count (filter #(= :dao.nao.wgpu/surface (:dao.nao.wgpu/op %))
                            @submitted))))
    ;; Canonical :dao.star/input envelopes flow onto the output stream.
    (let [state (ui/host-state handle)
          [bx by] (region-center state :btn/inc)]
      (ui/dispatch-dom-event! handle {:type :pointerdown :x bx :y by :time-ms 5})
      (ui/dispatch-dom-event! handle {:type :pointerup :x bx :y by :time-ms 9})
      (is (= 2 (count @inputs-out)))
      (is (= [:focus-commit :tap]
             (mapv #(get-in % [:dao.star/input :event/kind]) @inputs-out))))
    ;; A refused append reports a diagnostic instead of throwing.
    (let [refusing (reify stream/IDaoStreamWriter
                     (append!
                       [_this _command]
                       {:dao.stream/outcome :dao.stream/refused}))
          fixture-2 (mounted-host {:backend refusing})
          handle-2 (:handle fixture-2)]
      (ui/push-snapshot! handle-2 (snapshot 2))
      ((:drain-rafs! fixture-2))
      (let [r (ui/flush-frame! handle-2 {:force? true :now-ms 4})]
        (is (false? (:submitted? r)))
        (is (seq (filter #(= :error (:severity %)) (:diagnostics r)))))
      (ui/unmount-web-ui! handle-2))
    (ui/unmount-web-ui! handle)))


(deftest committed-inputs-round-trip-through-star-ui-admission
  (let [host (admitted (ingest (snapshot 1) {:viewport [640 480]}))
        state (:state (tick host 0))
        [bx by] (region-center state :btn/inc)
        r-down (event! state {:type :pointerdown :x bx :y by :time-ms 10})
        r-wheel (event! (:state r-down) {:type :wheel :x bx :y by :delta-y 5})
        r-move (event! (:state r-wheel) {:type :pointermove :x bx :y (+ by 2)})
        r-up (event! (:state r-move) {:type :pointerup :x bx :y by :time-ms 30})
        r-enter (event! (:state r-up) {:type :keydown :code "Enter" :key "Enter"})
        inputs (inputs-of [r-down r-wheel r-move r-up r-enter])]
    ;; Only the discrete semantic actions committed: focus, then tap, then the
    ;; Enter activation. Wheel and hover movement stayed terminal-local.
    (is (= 3 (count inputs)))
    (is (every? #(= :ok (:status (star-ui/invocation %))) inputs))
    (is (= [:focus-commit :tap :key-action]
           (mapv #(get-in % [:dao.star/input :event/kind]) inputs)))
    (is (every? #(= lineage (:dao.star/lineage %)) inputs))
    (is (every? #(= "occ-1" (:dao.star/occurrence %)) inputs))))
