;; ev2-1: v6 affine and 3D-projected hit testing with exact local
;; positions, normalized :wheel routing over declarative :scroll/can-scroll
;; metadata, hover-path tracking with synthetic :pointer/enter and
;; :pointer/leave transitions (including on frame presentation changes
;; without pointer movement), cursor-request effects, and the v2
;; equal-timestamp source priority order. Specification:
;; docs/design/dao.gui.event.v2.md sections 1-3 and 8 (ev2-1),
;; docs/design/dao.postgraphics.v6.md section 5 (G4).
(ns dao.gui.event.v2-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.gui.event :as event]
            [dao.gui.event.util :as u]
            [dao.stream :as ds]
            [dao.stream.ringbuffer :as rb]))


;; ---------------------------------------------------------------------------
;; Helpers
;; ---------------------------------------------------------------------------

(def space-input
  (u/coordinate-space-change {:old-coordinate-space-id nil,
                              :coordinate-space-id u/space-id,
                              :width 800.0,
                              :height 600.0}))


(defn- step*
  [state input]
  (event/step state input))


(defn- geom
  [frame-id nodes]
  {:message/kind :dao.terminal/presented-geometry,
   :generation-id u/generation,
   :frame-id frame-id,
   :coordinate-space-id u/space-id,
   :nodes nodes})


(defn- node
  [node-id path-entries regions]
  {:node-id node-id,
   :interaction/path path-entries,
   :touch-action :manipulation,
   :regions regions})


(defn- entry
  ([node-id] (entry node-id nil))
  ([node-id meta]
   (cond-> {:node-id node-id,
            :recognizers [(u/tap-decl node-id)],
            :touch-action :manipulation}
     (some? meta) (assoc :op/meta meta))))


(defn- rect-region
  ([x y w h] (rect-region x y w h 100))
  ([x y w h paint-order]
   {:bounds {:x x, :y y, :width w, :height h}, :paint-order paint-order}))


(defn- boot-with
  "Space, one presented geometry frame, profile. All boot inputs share one
  timestamp in canonical source order (terminal, geometry, profile)."
  [nodes]
  (let [s1 (:state (step* (event/initial-state)
                          (u/rt 0 u/t0 :terminal space-input)))
        s2 (:state (step* s1 (u/rt 1 u/t0 :geometry (geom 42 nodes))))
        s3 (:state (step* s2 (u/rt 2 u/t0 :profile (u/input-profile {}))))]
    s3))


(defn- boot-with-subs
  [nodes & subscription-commands]
  (reduce (fn [state [i command]]
            (:state (step* state (u/rt i u/t0 :subscription command))))
          (boot-with nodes)
          (map-indexed vector subscription-commands)))


(defn- hover-input
  [seq time-us id x y]
  (u/rt seq
        time-us
        :pointer
        (u/pointer-packet {:phase :hover,
                           :id id,
                           :x x,
                           :y y,
                           :time-us time-us,
                           :input-seq seq,
                           :type :mouse})))


(defn- down-input
  [seq time-us id x y]
  (u/rt seq
        time-us
        :pointer
        (u/pointer-packet {:phase :down,
                           :id id,
                           :x x,
                           :y y,
                           :time-us time-us,
                           :input-seq seq})))


(defn- move-input
  [seq time-us id x y]
  (u/rt seq
        time-us
        :pointer
        (u/pointer-packet {:phase :move,
                           :id id,
                           :x x,
                           :y y,
                           :time-us time-us,
                           :input-seq seq})))


(defn- up-input
  [seq time-us id x y]
  (u/rt seq
        time-us
        :pointer
        (u/pointer-packet {:phase :up,
                           :id id,
                           :x x,
                           :y y,
                           :time-us time-us,
                           :input-seq seq,
                           :buttons 0})))


(defn- wheel-input
  [seq time-us packet]
  (u/rt seq
        time-us
        :wheel
        (merge {:input/kind :wheel,
                :generation-id u/generation,
                :frame-id 42,
                :coordinate-space-id u/space-id,
                :input-seq seq,
                :time-us time-us,
                :position {:x 40.0, :y 20.0},
                :delta {:x 0.0, :y -48.0},
                :phase :changed,
                :modifiers #{}}
               packet)))


(defn- geometry-input
  [seq frame-id nodes]
  (u/rt seq (+ u/t0 1000) :geometry (geom frame-id nodes)))


(defn- pointer-events
  [outputs]
  (vec (filter (fn [o] (= :pointer (:event/kind o))) outputs)))


(defn- wheel-events
  [outputs]
  (vec (filter (fn [o] (= :wheel (:event/kind o))) outputs)))


(defn- cursor-effects
  [outputs]
  (vec (filter (fn [o] (= :dao.gui.event/cursor-request (:effect/kind o)))
               outputs)))


(defn- diagnostics-of
  [outputs]
  (vec (filter :diagnostic/kind outputs)))


(defn- transition-phases
  "[:phase ...] of the pointer events of one output vector."
  [outputs]
  (vec (keep :phase (pointer-events outputs))))


(defn- transition-nodes
  [outputs]
  (vec (keep :node-id (pointer-events outputs))))


(defn- close-enough?
  [actual expected epsilon]
  (and (map? actual)
       (let [dx (- (:x actual) (:x expected))
             dy (- (:y actual) (:y expected))]
         (and (< (- epsilon) dx epsilon)
              (< (- epsilon) dy epsilon)))))


;; ---------------------------------------------------------------------------
;; Rotated quad: exact local positions through :inv-affine
;; ---------------------------------------------------------------------------

;; The dao.gui.event.v2.md section 2 example: a 140x140 square rotated 45
;; degrees about its center, presented with full double precision.
(def rotate-s 0.7071067811865476)
(def rotate-tx 35.35533905932738)
(def rotate-ty -176.7766952966369)
(def rotate-local 98.99494936611666)


(defn- rotated-quad-node
  []
  (node ::rotated
        [(entry ::rotated)]
        [{:bounds {:x 100.0, :y 80.0, :width 140.0, :height 140.0},
          :quad [[100.0 150.0] [170.0 80.0] [240.0 150.0] [170.0 220.0]],
          :inv-affine [rotate-s (- rotate-s) rotate-s rotate-s
                       rotate-tx rotate-ty],
          :local-size {:width rotate-local, :height rotate-local},
          :paint-order 100}]))


(deftest rotated-quad-hovers-report-exact-local-positions
  (let [state (boot-with [(rotated-quad-node)])
        {:keys [outputs]} (step* state (hover-input 10 (+ u/t0 10) 4 170.0 150.0))
        events (pointer-events outputs)]
    ;; enter for the node, then the raw hover event, both carrying local
    (is (= [:enter :hover] (transition-phases outputs)))
    (is (every? (fn [e]
                  (close-enough? (:local-position e)
                                 {:x 49.49747468305833,
                                  :y 49.49747468305833}
                                 1e-6))
                events))))


(deftest rotated-quad-off-center-point-maps-exactly
  (let [state (boot-with [(rotated-quad-node)])
        {:keys [outputs]} (step* state (hover-input 10 (+ u/t0 10) 4 200.0 150.0))]
    (is (= [:enter :hover] (transition-phases outputs)))
    (is (every? (fn [e]
                  (close-enough? (:local-position e)
                                 {:x 70.71067811865476,
                                  :y 70.71067811865473}
                                 1e-6))
                (pointer-events outputs)))))


(deftest rotated-quad-rejects-aabb-points-outside-the-diamond
  (let [state (boot-with [(rotated-quad-node)])
        ;; (105, 85) is inside the AABB but below the rotated local y=0
        after (step* state (hover-input 10 (+ u/t0 10) 4 105.0 85.0))]
    (is (= [] (:outputs after)))
    ;; a miss still records the pointer position (for later presentation
    ;; refreshes) with an empty hover path
    (is (= [] (get-in (:state after) [:hovers 4 :path])))))


(deftest centered-homography-solves-when-vanishing-line-crosses-origin
  (let [quad [[-10.0 0.0] [10.0 0.0] [5.0 10.0] [-5.0 10.0]]
        panel (node ::crossing [(entry ::crossing)]
                    [{:bounds {:x -10.0 :y 0.0 :width 20.0 :height 10.0}
                      :quad quad :local-size {:width 100.0 :height 100.0}
                      :paint-order 10}])
        state (boot-with [panel])
        {:keys [outputs]} (step* state (hover-input 10 (+ u/t0 10) 4 0.0 5.0))]
    (is (= [:enter :hover] (transition-phases outputs)))
    (is (every? #(close-enough? (:local-position %) {:x 50.0 :y 33.33333333333333} 1e-6)
                (pointer-events outputs)))))


(deftest malformed-v6-pointer-coordinates-do-not-throw
  (let [state (boot-with [(rotated-quad-node)])
        packet {:input/kind :pointer :generation-id u/generation :frame-id 42
                :coordinate-space-id u/space-id :profile-id u/profile-id
                :input-seq 10 :pointer {:id 4 :type :mouse :primary? true
                                        :buttons 0 :modifiers #{}}
                :phase :hover :samples [{:time-us (+ u/t0 10)
                                         :sample/kind :actual}]}
        result (step* state (u/rt 10 (+ u/t0 10) :pointer packet))]
    (is (vector? (:outputs result)))))


(deftest rotated-quad-down-and-move-carry-captured-local-positions
  (let [state (boot-with [(rotated-quad-node)])
        down-result (step* state (down-input 10 (+ u/t0 10) 11 170.0 150.0))
        after-down (:state down-result)
        down-outputs (:outputs down-result)
        {:keys [outputs]} (step* after-down
                                 (move-input 11 (+ u/t0 20) 11 200.0 150.0))
        down-event (first (pointer-events down-outputs))
        move-event (first (pointer-events outputs))]
    (is (= :down (:phase down-event)))
    (is (= {:x 170.0, :y 150.0} (:position down-event)))
    (is (close-enough? (:local-position down-event)
                       {:x 49.49747468305833, :y 49.49747468305833}
                       1e-6))
    ;; the local mapping is snapshotted at capture: the move reports the
    ;; new root position through the same captured region mapping
    (is (= {:x 200.0, :y 150.0} (:position move-event)))
    (is (close-enough? (:local-position move-event)
                       {:x 70.71067811865476, :y 70.71067811865473}
                       1e-6))))


(deftest axis-aligned-v1-regions-keep-the-v1-envelope
  (let [state (boot-with [(node ::plain [(entry ::plain)] [(rect-region 24 16 96 32)])])
        {:keys [outputs]} (step* state (down-input 10 (+ u/t0 10) 11 40.0 20.0))
        down-event (first (pointer-events outputs))]
    (is (some? down-event))
    (is (not (contains? down-event :position)))
    (is (not (contains? down-event :local-position)))))


;; ---------------------------------------------------------------------------
;; 3D-projected quad: exact local positions through the computed
;; homography (a plane's perspective projection is exactly a homography)
;; ---------------------------------------------------------------------------

(defn- project-forward
  "Forward local->screen projection of a diegetic panel: an explicit
  homography standing in for the terminal's camera x model matrix
  perspective divide and viewport mapping."
  [lu lv]
  (let [d (+ 1.0 (* 0.0005 lu) (* 0.0008 lv))]
    [(/ (+ (* 1.9 lu) (* 0.05 lv) 300.0) d)
     (/ (+ (* -0.04 lu) (* 0.95 lv) 400.0) d)]))


(defn- projected-panel-quad
  []
  [(project-forward 0.0 0.0)
   (project-forward 200.0 0.0)
   (project-forward 200.0 100.0)
   (project-forward 0.0 100.0)])


(defn- projected-panel-node
  []
  (let [quad (projected-panel-quad)
        xs (map first quad)
        ys (map second quad)
        min-x (apply min xs)
        min-y (apply min ys)
        max-x (apply max xs)
        max-y (apply max ys)]
    (node ::diegetic
          [(entry ::diegetic)]
          [{:bounds {:x min-x, :y min-y,
                     :width (- max-x min-x), :height (- max-y min-y)},
            :quad (vec (map vec quad)),
            :local-size {:width 200.0, :height 100.0},
            :paint-order 100}])))


(deftest projected-quad-maps-screen-points-to-exact-local-uv
  (let [state (boot-with [(projected-panel-node)])]
    (doseq [[lu lv] [[10.0 10.0] [150.0 40.0] [199.0 99.0] [1.0 97.0]]]
      (let [[sx sy] (project-forward lu lv)
            {:keys [outputs]} (step* state (hover-input 10 (+ u/t0 10) 4 sx sy))
            events (pointer-events outputs)]
        (is (= [:enter :hover] (transition-phases outputs)))
        (is (every? (fn [e]
                      (close-enough? (:local-position e)
                                     {:x lu, :y lv}
                                     1e-6))
                    events)
            (str "local mismatch at [" lu " " lv "]"))))))


(deftest projected-quad-diagonal-intersection-maps-to-local-center
  ;; homographies preserve incidence: the screen diagonals' intersection
  ;; must map to the local rectangle's diagonal intersection (100, 50)
  (let [quad (projected-panel-quad)
        [x1 y1] (nth quad 0)
        [x2 y2] (nth quad 2)
        [x3 y3] (nth quad 1)
        [x4 y4] (nth quad 3)
        denom (- (* (- x2 x1) (- y4 y3)) (* (- y2 y1) (- x4 x3)))
        t (/ (- (* (- x3 x1) (- y4 y3)) (* (- y3 y1) (- x4 x3))) denom)
        ix (+ x1 (* t (- x2 x1)))
        iy (+ y1 (* t (- y2 y1)))
        state (boot-with [(projected-panel-node)])
        {:keys [outputs]} (step* state (hover-input 10 (+ u/t0 10) 4 ix iy))]
    (is (= [:enter :hover] (transition-phases outputs)))
    (is (every? (fn [e]
                  (close-enough? (:local-position e)
                                 {:x 100.0, :y 50.0}
                                 1e-6))
                (pointer-events outputs)))))


(deftest projected-quad-rejects-aabb-corners-outside-the-quad
  (let [quad (projected-panel-quad)
        min-x (apply min (map first quad))
        min-y (apply min (map second quad))
        state (boot-with [(projected-panel-node)])
        {:keys [outputs]} (step* state (hover-input 10 (+ u/t0 10) 4
                                                    (+ min-x 0.5)
                                                    (+ min-y 0.5)))]
    (is (= [] outputs))))


(deftest explicit-inv-homography-region-maps-exactly
  (let [node-v6 (node ::panel
                      [(entry ::panel)]
                      [{:bounds {:x 300.0, :y 200.0, :width 200.0,
                                 :height 100.0},
                        :quad [[300.0 200.0] [500.0 200.0] [500.0 300.0]
                               [300.0 300.0]],
                        :inv-homography [1.0 0.0 -300.0
                                         0.0 1.0 -200.0
                                         0.0 0.0 1.0],
                        :local-size {:width 200.0, :height 100.0},
                        :paint-order 100}])
        state (boot-with [node-v6])
        {:keys [outputs]} (step* state (hover-input 10 (+ u/t0 10) 4 350.0
                                                    250.0))]
    (is (= [:enter :hover] (transition-phases outputs)))
    (is (every? (fn [e] (= {:x 50.0, :y 50.0} (:local-position e)))
                (pointer-events outputs)))))


(deftest quad-without-local-size-hit-tests-by-quad-containment
  (let [node-q (node ::skewed
                     [(entry ::skewed)]
                     [{:bounds {:x 0.0, :y 0.0, :width 120.0, :height 40.0},
                       :quad [[0.0 0.0] [120.0 0.0] [100.0 40.0] [20.0 40.0]],
                       :paint-order 100}])
        state (boot-with [node-q])
        inside (:outputs (step* state (hover-input 10 (+ u/t0 10) 4 60.0 20.0)))
        outside (:outputs (step* state (hover-input 10 (+ u/t0 10) 4 110.0
                                                    35.0)))]
    ;; at y=35 the skewed right edge is at x=102.5: (110, 35) is inside
    ;; the AABB but outside the quad
    (is (= [:enter :hover] (transition-phases inside)))
    (is (every? (fn [e] (not (contains? e :local-position)))
                (pointer-events inside)))
    (is (= [] outside))))


(deftest degenerate-quad-is-omitted-with-diagnostic
  (let [node-bad (node ::degenerate
                       [(entry ::degenerate)]
                       [{:bounds {:x 0.0, :y 0.0, :width 30.0, :height 30.0},
                         :quad [[0.0 0.0] [10.0 10.0] [20.0 20.0] [30.0 30.0]],
                         :local-size {:width 30.0, :height 30.0},
                         :paint-order 100}])
        s1 (:state (step* (event/initial-state)
                          (u/rt 0 u/t0 :terminal space-input)))
        {:keys [outputs state]} (step* s1 (u/rt 1 u/t0 :geometry
                                                (geom 42 [node-bad])))]
    (is (= [:dao.gui.event/unsupported-region]
           (mapv :diagnostic/kind (diagnostics-of outputs))))
    (is (= :unresolvable-geometry (:reason (first (diagnostics-of outputs)))))
    ;; the region is omitted: nothing is hittable
    (is (= [] (:outputs (step* state (hover-input 10 (+ u/t0 10) 4 5.0 5.0)))))))


;; ---------------------------------------------------------------------------
;; Wheel routing
;; ---------------------------------------------------------------------------

(defn- scroll-tree-nodes
  []
  [(node ::button
         [(entry ::scroll {:scroll/can-scroll #{:up :down}})
          (entry ::button)]
         [(rect-region 24 16 96 32)])])


(deftest wheel-routes-to-innermost-scroll-capable-ancestor
  (let [state (boot-with-subs (scroll-tree-nodes)
                              (u/sub-add "w1" ::scroll :wheel))
        {:keys [outputs]} (step* state (wheel-input 10 (+ u/t0 10)
                                                    {:input-seq 120}))]
    (is (= 2 (count outputs)))
    (let [wevent (first (wheel-events outputs))
          dispatch (first (filter :dispatch/kind outputs))]
      (is (= ::scroll (:node-id wevent)))
      (is (= [::scroll ::button] (:target-path wevent)))
      (is (= {:x 0.0, :y -48.0} (:delta wevent)))
      (is (= :pixel (:delta/unit wevent)))
      (is (= #{} (:modifiers wevent)))
      ;; local position in the hit region's (button's) coordinate space
      (is (= {:x 16.0, :y 4.0} (:local-position wevent)))
      (is (= "w1" (:subscription/id dispatch)))
      (is (= :wheel (:event-kind dispatch)))
      (is (= ::scroll (:node-id dispatch))))))


(deftest wheel-uses-presented-ancestor-metadata-and-local-coordinates
  (let [scroll (assoc (node ::scroll [(entry ::scroll)]
                            [(rect-region 10 5 180 100 90)])
                      :op/meta {:scroll/can-scroll #{:up}})
        button (node ::button [(entry ::scroll) (entry ::button)]
                     [(rect-region 24 16 96 32)])
        state (boot-with [scroll button])
        {:keys [outputs]} (step* state (wheel-input 10 (+ u/t0 10) {}))
        event (first (wheel-events outputs))]
    (is (= ::scroll (:node-id event)))
    (is (= {:x 30.0, :y 15.0} (:local-position event)))))


(deftest wheel-without-capable-target-is-silent
  (let [state (boot-with (scroll-tree-nodes))]
    (testing "delta demands a direction the target cannot scroll"
      (is (= [] (:outputs (step* state (wheel-input 10 (+ u/t0 10)
                                                    {:delta {:x 5.0,
                                                             :y 0.0}}))))))
    (testing "a zero delta demands nothing"
      (is (= [] (:outputs (step* state (wheel-input 10 (+ u/t0 10)
                                                    {:delta {:x 0.0,
                                                             :y 0.0}}))))))
    (testing "no hit at the position"
      (is (= [] (:outputs (step* state (wheel-input 10 (+ u/t0 10)
                                                    {:position {:x 700.0,
                                                                :y 500.0}}))))))
    (testing "a node without any scroll metadata cannot consume"
      (let [plain (boot-with [(node ::plain [(entry ::plain)]
                                    [(rect-region 24 16 96 32)])])]
        (is (= [] (:outputs (step* plain (wheel-input 10 (+ u/t0 10)
                                                      {:input-seq 120})))))))))


(deftest wheel-prefers-the-innermost-of-two-capable-targets
  (let [nodes [(node ::leaf
                     [(entry ::outer {:scroll/can-scroll #{:up :down :left
                                                           :right}})
                      (entry ::inner {:scroll/can-scroll #{:up}})
                      (entry ::leaf)]
                     [(rect-region 24 16 96 32)])]
        state (boot-with nodes)
        {:keys [outputs]} (step* state (wheel-input 10 (+ u/t0 10)
                                                    {:input-seq 120}))]
    (is (= ::inner (:node-id (first (wheel-events outputs)))))))


(deftest wheel-diagonal-delta-requires-both-directions
  (let [state (boot-with (scroll-tree-nodes))
        {:keys [outputs]} (step* state
                                 (wheel-input 10 (+ u/t0 10)
                                              {:delta {:x -3.0, :y -48.0}}))]
    ;; :left is not in #{:up :down}: nothing can consume the full delta
    (is (= [] outputs))))


(deftest wheel-input-sequence-gaps-re-anchor-with-a-diagnostic
  (let [state (boot-with (scroll-tree-nodes))
        first-wheel (:state (step* state (wheel-input 10 (+ u/t0 10)
                                                      {:input-seq 120})))
        {:keys [outputs state]} (step* first-wheel
                                       (wheel-input 11 (+ u/t0 20)
                                                    {:input-seq 130}))]
    (is (= [:dao.gui.event/input-sequence-gap]
           (mapv :diagnostic/kind (diagnostics-of outputs))))
    ;; routing is stateless: the value still routes after the gap
    (is (= ::scroll (:node-id (first (wheel-events outputs)))))
    (is (= 130 (:last-wheel-seq state)))))


(deftest malformed-wheel-values-are-diagnosed
  (doseq [bad [{:phase :spinning}
               {:position {:x nil, :y 0.0}}
               {:delta "down"}
               {:input-seq :next}
               {:delta/unit :lines}
               {:modifiers #{:hyper}}]]
    (let [state (boot-with (scroll-tree-nodes))
          {:keys [outputs]} (step* state (wheel-input 10 (+ u/t0 10) bad))]
      (is (= [:dao.gui.event/malformed-wheel-event]
             (mapv :diagnostic/kind (diagnostics-of outputs)))
          (str "expected malformed for " (pr-str bad))))))


(deftest wheel-subscriptions-cannot-be-raw
  (let [state (boot-with (scroll-tree-nodes))
        {:keys [outputs state]}
        (step* state (u/rt 5 u/t0 :subscription
                           (assoc (u/sub-add "w" ::scroll :wheel) :raw? true)))]
    (is (= [:dao.gui.event/unrecognized-event-kind]
           (mapv :diagnostic/kind (diagnostics-of outputs))))
    (is (= [] (:subscription-order state)))))


;; ---------------------------------------------------------------------------
;; Hover-path transitions
;; ---------------------------------------------------------------------------

(defn- two-button-nodes
  []
  [(node ::a [(entry ::app) (entry ::a)] [(rect-region 24 16 96 32)])
   (node ::b [(entry ::app) (entry ::b)] [(rect-region 24 100 96 32)])])


(deftest hover-enter-fires-for-the-whole-path-outermost-first
  (let [state (boot-with (two-button-nodes))
        {:keys [outputs]} (step* state (hover-input 10 (+ u/t0 10) 4 40.0 20.0))]
    (is (= [:enter :enter :hover] (transition-phases outputs)))
    (is (= [::app ::a ::a] (transition-nodes outputs)))))


(deftest hover-between-siblings-under-a-shared-root-leaves-then-enters
  (let [state (boot-with (two-button-nodes))
        after-a (:state (step* state (hover-input 10 (+ u/t0 10) 4 40.0 20.0)))
        {:keys [outputs state]} (step* after-a
                                       (hover-input 11 (+ u/t0 20) 4 40.0 120.0))]
    (is (= [:leave :enter :hover] (transition-phases outputs)))
    (is (= [::a ::b ::b] (transition-nodes outputs)))
    (is (= [::app ::b] (get-in state [:hovers 4 :path])))))


(deftest hover-off-everything-leaves-without-entering
  (let [state (boot-with (two-button-nodes))
        after-a (:state (step* state (hover-input 10 (+ u/t0 10) 4 40.0 20.0)))
        {:keys [outputs state]} (step* after-a
                                       (hover-input 11 (+ u/t0 20) 4 400.0
                                                    400.0))]
    (is (= [:leave :leave] (transition-phases outputs)))
    (is (= [::a ::app] (transition-nodes outputs)))
    (is (= [] (get-in state [:hovers 4 :path])))))


(deftest hover-transitions-fan-out-to-raw-pointer-subscriptions
  (let [state (boot-with-subs (two-button-nodes)
                              (assoc (u/sub-add "raw-a" ::a :pointer)
                                     :raw? true))
        {:keys [outputs]} (step* state (hover-input 10 (+ u/t0 10) 4 40.0 20.0))
        dispatches (vec (filter :dispatch/kind outputs))]
    ;; the raw ::a subscription matches the ::a enter and the hover event;
    ;; the ::app enter belongs to a different node
    (is (= 2 (count dispatches)))
    (is (every? #(= "raw-a" (:subscription/id %)) dispatches))
    (is (= [:enter :hover]
           (mapv (fn [d] (:phase (:event d))) dispatches)))))


;; ---------------------------------------------------------------------------
;; Hover transitions on frame presentation changes (layout shift)
;; ---------------------------------------------------------------------------

(deftest layout-shift-leaves-and-re-enters-without-pointer-movement
  (let [frame-42 (two-button-nodes)
        ;; frame 43: ::a moved away; the pointer stayed at (40, 20)
        frame-43 [(node ::a [(entry ::app) (entry ::a)]
                        [(rect-region 200 16 96 32)])
                  (node ::b [(entry ::app) (entry ::b)]
                        [(rect-region 24 100 96 32)])]
        state (boot-with frame-42)
        after-hover (:state (step* state (hover-input 10 (+ u/t0 10) 4 40.0
                                                      20.0)))
        {shift-outputs :outputs, shift-state :state}
        (step* after-hover (geometry-input 20 43 frame-43))
        ;; frame 44: ::a moves back under the stationary pointer
        {back-outputs :outputs}
        (step* shift-state (geometry-input 21 44 frame-42))]
    ;; the presentation change alone fired the leaves, innermost first
    (is (= [:leave :leave] (transition-phases shift-outputs)))
    (is (= [::a ::app] (transition-nodes shift-outputs)))
    (is (= [] (get-in shift-state [:hovers 4 :path])))
    ;; and the re-presentation re-entered, outermost first, without any
    ;; pointer packet
    (is (= [:enter :enter] (transition-phases back-outputs)))
    (is (= [::app ::a] (transition-nodes back-outputs)))))


(deftest hover-state-survives-frames-that-keep-the-node-under-the-pointer
  (let [nodes (two-button-nodes)
        state (boot-with nodes)
        after-hover (:state (step* state (hover-input 10 (+ u/t0 10) 4 40.0
                                                      20.0)))
        {:keys [outputs state]} (step* after-hover (geometry-input 20 43 nodes))]
    (is (= [] outputs))
    (is (= [::app ::a] (get-in state [:hovers 4 :path])))))


(deftest terminal-reset-clears-hover-with-observable-leaves
  (let [nodes [(node ::link [(entry ::link)] [(rect-region 24 16 96 32)])]
        state (boot-with nodes)
        after-hover (:state (step* state (hover-input 10 (+ u/t0 10) 4 40.0
                                                      20.0)))
        {:keys [outputs state]} (step* after-hover
                                       (u/rt 20 (+ u/t0 50) :terminal
                                             {:message/kind :dao.terminal/reset,
                                              :generation-id "fresh-generation"}))]
    (is (= [:leave] (transition-phases outputs)))
    (is (= [::link] (transition-nodes outputs)))
    (is (= {} (:hovers state)))
    (is (= :default (:hover-cursor state)))))


;; ---------------------------------------------------------------------------
;; Cursor-request effects
;; ---------------------------------------------------------------------------

(deftest cursor-declared-on-the-hovered-node-requests-its-shape
  (let [nodes [(node ::link [(entry ::link {:gui/cursor :pointer})]
                     [(rect-region 24 16 96 32)])
               (node ::plain [(entry ::plain)] [(rect-region 24 100 96 32)])]
        state (boot-with nodes)
        {on-outputs :outputs, on-state :state}
        (step* state (hover-input 10 (+ u/t0 10) 4 40.0 20.0))
        {off-outputs :outputs}
        (step* on-state (hover-input 11 (+ u/t0 20) 4 40.0 120.0))]
    (is (= [:dao.gui.event/cursor-request]
           (mapv :effect/kind (cursor-effects on-outputs))))
    (is (= :pointer (:cursor/kind (first (cursor-effects on-outputs)))))
    (is (= :pointer (:hover-cursor on-state)))
    ;; moving onto a node without a cursor declaration returns the default
    (is (= :default (:cursor/kind (first (cursor-effects off-outputs)))))))


(deftest cursor-is-inherited-from-the-innermost-declaring-ancestor
  (let [nodes [(node ::child
                     [(entry ::root {:gui/cursor :text})
                      (entry ::child)]
                     [(rect-region 24 16 96 32)])]
        state (boot-with nodes)
        {:keys [outputs state]} (step* state (hover-input 10 (+ u/t0 10) 4
                                                          40.0 20.0))]
    (is (= :text (:cursor/kind (first (cursor-effects outputs)))))
    (is (= :text (:hover-cursor state)))))


(deftest cursor-change-on-representation-fires-without-path-change
  (let [frame-42 [(node ::btn [(entry ::btn)] [(rect-region 24 16 96 32)])]
        frame-43 [(node ::btn [(entry ::btn {:gui/cursor :grab})]
                        [(rect-region 24 16 96 32)])]
        state (boot-with frame-42)
        after-hover (:state (step* state (hover-input 10 (+ u/t0 10) 4 40.0
                                                      20.0)))
        {outputs :outputs} (step* after-hover (geometry-input 20 43 frame-43))]
    ;; same node under the pointer: no enter/leave, only the cursor effect
    (is (= [] (pointer-events outputs)))
    (is (= [:grab] (mapv :cursor/kind (cursor-effects outputs))))))


;; ---------------------------------------------------------------------------
;; V2 source set, kind tables, and the equal-timestamp priority order
;; ---------------------------------------------------------------------------

(deftest v2-sources-are-legal-and-priority-ordered
  (let [state (boot-with (scroll-tree-nodes))
        wheel-first (:state (step* state
                                   (wheel-input 10 (+ u/t0 10)
                                                {:input-seq 120})))
        ;; pointer after wheel at one equal timestamp violates the order
        {:keys [outputs]} (step* wheel-first
                                 (hover-input 11 (+ u/t0 10) 4 40.0 20.0))]
    (is (= [:dao.gui.event/late-runtime-input]
           (mapv :diagnostic/kind (diagnostics-of outputs))))
    (is (= :source-priority-order (:reason (first (diagnostics-of outputs)))))
    ;; advancing time resets the comparison
    (let [later (step* wheel-first (hover-input 11 (+ u/t0 11) 4 40.0 20.0))]
      (is (= [] (diagnostics-of (:outputs later)))))))


(deftest source-priority-exposes-the-v2-order
  (is (= 0 (event/source-priority :control {:input/kind :dao.gui.event/teardown})))
  (is (= 1 (event/source-priority :geometry
                                  {:message/kind :dao.terminal/presented-geometry})))
  (is (= 1 (event/source-priority :foreign-surface
                                  {:input/kind :foreign-surface/attached})))
  (is (= 9 (event/source-priority :foreign-surface
                                  {:input/kind :foreign-surface/gesture-yield})))
  (is (= 2 (event/source-priority :subscription {:subscription/op :add})))
  (is (= 3 (event/source-priority :keyboard {:input/kind :keyboard})))
  (is (= 4 (event/source-priority :text {:input/kind :text-commit})))
  (is (= 5 (event/source-priority :pointer {:input/kind :pointer})))
  (is (= 6 (event/source-priority :wheel {:input/kind :wheel})))
  (is (= 7 (event/source-priority :gamepad {:input/kind :gamepad})))
  (is (= 10 (event/source-priority :timer
                                   {:input/kind :dao.gui.event/timer-fired}))))


(deftest deferred-modality-sources-validate-and-hold-state
  (let [state (boot-with (scroll-tree-nodes))
        cases [[:text {:input/kind :text-commit,
                       :generation-id u/generation,
                       :input-seq 55,
                       :focus-id nil,
                       :time-us u/t0,
                       :text "hi"}]
               [:text {:input/kind :ime-preedit,
                       :generation-id u/generation,
                       :input-seq 56,
                       :focus-id nil,
                       :time-us u/t0,
                       :text "pre",
                       :selection {:start 0, :length 3}}]
               [:gamepad {:input/kind :gamepad,
                          :generation-id u/generation,
                          :input-seq 88,
                          :time-us u/t0,
                          :gamepad/id 0,
                          :event/type :button,
                          :control :south,
                          :value 1.0,
                          :pressed? true}]
               [:foreign-surface {:input/kind :foreign-surface/attached,
                                  :foreign/id ::chromium,
                                  :attachment/gen 3}]]]
    (doseq [[i [source value]] (map-indexed vector cases)]
      (let [{:keys [outputs state]} (step* state
                                           (u/rt (+ 10 i) u/t0 source value))]
        (is (= [] outputs) (str "no outputs for " source))
        (is (= u/t0 (:last-runtime-time-us state)))))))


(deftest deferred-modality-kind-mismatches-are-unrecognized
  (let [state (boot-with (scroll-tree-nodes))
        {:keys [outputs]} (step* state
                                 (u/rt 10 u/t0 :gamepad {:input/kind :wheel}))]
    (is (= [:dao.gui.event/unrecognized-event-kind]
           (mapv :diagnostic/kind (diagnostics-of outputs))))))


(deftest wheel-events-ride-the-pointer-output-stream
  ;; through a real binding: the routed wheel event and its dispatch land
  ;; on :pointer and :dispatch, and nothing appears on any other stream
  (let [ring (fn [capacity]
               (:dao.stream/handle
                 (rb/create! {:dao.stream/type rb/transport-type,
                              rb/capacity-key capacity})))
        output-keys [:effects :trace :pointer :keyboard :gesture :dispatch
                     :diagnostic]
        streams (zipmap output-keys (map (fn [_k] (ring 64)) output-keys))
        input-stream (ring 64)
        _ (doseq [input [(u/rt 0 u/t0 :terminal space-input)
                         (u/rt 1 u/t0 :geometry (geom 42 (scroll-tree-nodes)))
                         (u/rt 2 u/t0 :profile (u/input-profile {}))
                         (u/rt 3 u/t0 :subscription
                               (u/sub-add "w1" ::scroll :wheel))
                         (wheel-input 4 (+ u/t0 10) {:input-seq 120})]]
            (ds/append! input-stream input))
        binding (event/bind {:inputs {:runtime-input input-stream},
                             :outputs streams})
        drain (fn [stream]
                (loop [cursor (:dao.stream/cursor
                                (ds/cursor stream ds/anchor-oldest))
                       acc []]
                  (let [result (ds/next stream cursor)]
                    (if (= :dao.stream/ok (:dao.stream/outcome result))
                      (recur (:dao.stream/cursor result)
                             (conj acc (:dao.stream/value result)))
                      acc))))
        _ (loop [binding binding, n 0]
            (let [{next-binding :binding, status :status}
                  (event/advance binding)]
              (when (and (< n 100) (not (contains? #{:blocked :end} status)))
                (recur next-binding (inc n)))))
        per-stream (into {} (map (fn [k] [k (count (drain (get streams k)))])
                                 output-keys))]
    (is (= 1 (:pointer per-stream)))
    (is (= 1 (:dispatch per-stream)))
    (is (= 0 (:effects per-stream)))
    (is (= 0 (:gesture per-stream)))
    (is (= 0 (:trace per-stream)))
    (is (= 0 (:diagnostic per-stream)))
    (is (= :wheel (:event/kind (first (drain (:pointer streams))))))))


;; ---------------------------------------------------------------------------
;; Replay determinism over the new modalities
;; ---------------------------------------------------------------------------

(deftest v2-inputs-replay-identically
  (let [nodes (scroll-tree-nodes)
        inputs (concat
                 [(u/rt 0 u/t0 :terminal space-input)
                  (u/rt 1 u/t0 :geometry (geom 42 nodes))
                  (u/rt 2 u/t0 :profile (u/input-profile {}))
                  (u/rt 3 u/t0 :subscription (u/sub-add "w1" ::scroll :wheel))
                  (hover-input 4 (+ u/t0 1) 4 40.0 20.0)
                  (wheel-input 5 (+ u/t0 2) {:input-seq 120})
                  (geometry-input 6 43 [(node ::button
                                              [(entry ::scroll
                                                      {:scroll/can-scroll
                                                       #{:up :down}})
                                               (entry ::button)]
                                              [(rect-region 200 16 96 32)])])
                  (wheel-input 7 (+ u/t0 1002) {:input-seq 121
                                                :position {:x 240.0 :y 30.0}})])
        run (fn [] (event/replay (event/initial-state) (vec inputs)))
        first-run (run)
        second-run (run)]
    (is (= first-run second-run))
    ;; the stationary pointer over the shifted region yields a leave from
    ;; the geometry input, and the later wheel still routes to the scroll
    (is (some (fn [o]
                (and (= :pointer (:event/kind o))
                     (= :leave (:phase o))))
              (:outputs first-run)))
    (is (= 2 (count (wheel-events (:outputs first-run)))))))
