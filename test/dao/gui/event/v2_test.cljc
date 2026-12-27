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
  (is (= 10 (event/source-priority :foreign-surface
                                   {:input/kind :foreign-surface/gesture-yield})))
  (is (= 2 (event/source-priority :subscription {:subscription/op :add})))
  (is (= 3 (event/source-priority :keyboard {:input/kind :keyboard})))
  (is (= 4 (event/source-priority :text {:input/kind :text-commit})))
  (is (= 5 (event/source-priority :pointer {:input/kind :pointer})))
  (is (= 6 (event/source-priority :wheel {:input/kind :wheel})))
  (is (= 7 (event/source-priority :gamepad {:input/kind :gamepad})))
  (is (= 11 (event/source-priority :timer
                                   {:input/kind :dao.gui.event/timer-fired}))))


(deftest foreign-surface-source-validates-and-holds-state
  (let [state (boot-with (scroll-tree-nodes))
        input (u/rt 10 u/t0 :foreign-surface
                    {:input/kind :foreign-surface/attached,
                     :foreign/id ::chromium, :attachment/gen 3})
        result (step* state input)]
    (is (empty? (:outputs result)))
    (is (= u/t0 (get-in result [:state :last-runtime-time-us])))))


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


(defn- editor-input
  [seq source value]
  (u/rt seq (+ u/t0 seq) source value))


(defn- editor-text
  [seq kind focus-id text attrs]
  (editor-input seq :text
                (merge {:input/kind kind,
                        :generation-id u/generation,
                        :input-seq seq,
                        :focus-id focus-id,
                        :time-us (+ u/t0 seq),
                        :text text}
                       attrs)))


(defn- focused-editor
  []
  (:state
    (event/replay
      (boot-with (scroll-tree-nodes))
      [(editor-input 10 :subscription
                     {:subscription/op :add, :subscription/id ::preedit,
                      :event-kind :ime-preedit, :node-id ::editor})
       (editor-input 11 :subscription
                     {:subscription/op :add, :subscription/id ::commit,
                      :event-kind :text-commit, :node-id ::editor})
       (editor-input 12 :subscription
                     {:subscription/op :focus/set, :focus/id ::editing,
                      :node-id ::editor})])))


(deftest cjk-composition-and-commit
  (let [state (focused-editor)
        inputs [(editor-text 13 :ime-preedit ::editing "に"
                             {:selection {:start 1, :length 0}})
                (editor-text 14 :ime-preedit ::editing "にほん"
                             {:selection {:start 0, :length 3}})
                (editor-text 15 :ime-preedit ::editing "𠮷本"
                             {:selection {:start 1, :length 1}})
                (editor-text 16 :text-commit ::editing "𠮷本" {})
                (editor-input 17 :subscription
                              {:subscription/op :focus/clear,
                               :focus/id ::editing})]
        result (event/replay state inputs)
        outputs (:outputs result)
        events (filter :event/kind outputs)]
    (is (= result (event/replay state inputs)))
    (is (= [[:ime-preedit :update "に"] [:ime-preedit :update "にほん"]
            [:ime-preedit :update "𠮷本"] [:text-commit :commit "𠮷本"]]
           (mapv (juxt :event/kind :event/phase :text) events)))
    (is (= [{:start 1, :length 0} {:start 0, :length 3} {:start 1, :length 1}]
           (keep :selection events)))
    (is (every? #(= [::editing ::editor] ((juxt :focus-id :node-id) %)) events))
    (is (= [::preedit ::preedit ::preedit ::commit]
           (keep :subscription/id outputs)))
    (is (nil? (:ime-preedit (:state result))))))


(deftest composition-cancels-on-focus-and-terminal-loss
  (doseq [[source value reason]
          [[:subscription {:subscription/op :focus/clear, :focus/id ::editing}
            :focus-lost]
           [:subscription {:subscription/op :focus/set, :focus/id ::next,
                           :node-id ::next-editor} :focus-lost]
           [:terminal {:message/kind :dao.terminal/focus-lost,
                       :generation-id u/generation, :focus-id ::editing}
            :focus-lost]
           [:terminal {:message/kind :dao.terminal/reset,
                       :generation-id "next"} :reset]
           [:terminal {:message/kind :dao.terminal/input-loss} :input-loss]]]
    (let [state (:state (event/step (focused-editor)
                                    (editor-text 13 :ime-preedit ::editing "日本"
                                                 {:selection {:start 0, :length 2}})))
          result (event/step state (editor-input 14 source value))
          [cancel :as events] (filter :event/kind (:outputs result))]
      (is (= 1 (count events)))
      (is (= [:ime-preedit :cancel ::editing ::editor "日本" reason 14]
             ((juxt :event/kind :event/phase :focus-id :node-id :text :reason
                    :runtime/seq) cancel)))
      (is (= [::preedit] (keep :subscription/id (:outputs result))))
      (is (nil? (:ime-preedit (:state result)))))))


(deftest text-and-ime-rect-check-focus
  (let [state (focused-editor)
        rect [10 20 2 18]
        request (fn [id]
                  (editor-input 13 :subscription
                                {:subscription/op :ime/set-rect,
                                 :focus/id id, :rect rect}))
        [effect] (:outputs (event/step state (request ::editing)))]
    (is (= {:effect/kind :dao.gui.event/ime-rect-request,
            :focus-id ::editing, :node-id ::editor,
            :generation-id u/generation, :rect rect,
            :runtime/seq 13, :output/seq 0}
           effect))
    (doseq [input [(request ::stale)
                   (editor-text 13 :text-commit ::stale "日本" {})
                   (editor-text 13 :ime-preedit ::stale "に"
                                {:selection {:start 1, :length 0}})]]
      (let [{:keys [outputs state]} (event/step state input)]
        (is (= [:dao.gui.event/focus-mismatch] (mapv :diagnostic/kind outputs)))
        (is (nil? (:ime-preedit state)))))
    (is (empty? (:outputs (event/step state
                                      (editor-text 13 :text-commit nil "日本" {})))))
    (is (= [:dao.gui.event/stale-generation-input]
           (mapv :diagnostic/kind
                 (:outputs (event/step state
                                       (editor-text 13 :text-commit ::editing "日本"
                                                    {:generation-id "stale"}))))))))


(deftest teardown-cancels-active-preedit
  (let [state (:state (event/step (focused-editor)
                                  (editor-text 13 :ime-preedit ::editing "かな"
                                               {:selection {:start 2, :length 0}})))
        result (event/step state (editor-input 14 :control
                                               {:input/kind :dao.gui.event/teardown}))
        cancel (first (filter :event/kind (:outputs result)))]
    (is (= [:ime-preedit :cancel :teardown "かな"]
           ((juxt :event/kind :event/phase :reason :text) cancel)))
    (is (= [::preedit] (keep :subscription/id (:outputs result))))
    (is (nil? (:ime-preedit (:state result))))))


(deftest malformed-text-and-ime-rect-inputs
  (let [state (focused-editor)
        malformed-text [(editor-text 13 :text-commit ::editing nil {})
                        (editor-text 13 :ime-preedit ::editing "かな"
                                     {:selection {:start -1, :length 1}})
                        (editor-text 13 :ime-preedit ::editing "かな"
                                     {:selection {:start 0, :length 3}})]
        malformed-rect (fn [rect]
                         (editor-input 13 :subscription
                                       {:subscription/op :ime/set-rect,
                                        :focus/id ::editing, :rect rect}))]
    (doseq [input malformed-text]
      (is (= [:malformed-text-event]
             (mapv :reason (:outputs (event/step state input))))))
    (doseq [rect [[1 2 -1 10] [1 2 10 -1] [1 2 3] [1 2 ##NaN 10]]]
      (is (= [:malformed-subscription-command]
             (mapv :reason
                   (:outputs (event/step state (malformed-rect rect)))))))))


(deftest empty-preedit-clears-active-composition
  (let [state (:state (event/step (focused-editor)
                                  (editor-text 13 :ime-preedit ::editing "かな"
                                               {:selection {:start 0, :length 2}})))
        result (event/step state
                           (editor-text 14 :ime-preedit ::editing ""
                                        {:selection {:start 0, :length 0}}))]
    (is (nil? (:ime-preedit (:state result))))
    (is (= "" (:text (first (filter #(= :ime-preedit (:event/kind %))
                                    (:outputs result))))))))


(deftest text-sequence-gap-reanchors
  (let [state (focused-editor)
        first-result (event/step state
                                 (editor-text 13 :text-commit ::editing "a" {}))
        second-result (event/step (:state first-result)
                                  (editor-text 15 :text-commit ::editing "b" {}))]
    (is (= [:dao.gui.event/input-sequence-gap]
           (mapv :diagnostic/kind (filter :diagnostic/kind
                                          (:outputs second-result)))))
    (is (= 15 (get-in second-result [:state :last-text-seq])))
    (is (= 16 (get-in (:state (event/step (:state second-result)
                                          (editor-text 16 :text-commit ::editing "c" {})))
                      [:last-text-seq])))))


(deftest text-binding-advance-routes-keyboard-output
  (let [input-stream (-> (rb/create! {:dao.stream/type rb/transport-type, rb/capacity-key 16}) :dao.stream/handle)
        keyboard-stream (-> (rb/create! {:dao.stream/type rb/transport-type, rb/capacity-key 16}) :dao.stream/handle)
        outputs {:effects (-> (rb/create! {:dao.stream/type rb/transport-type, rb/capacity-key 16}) :dao.stream/handle), :trace (-> (rb/create! {:dao.stream/type rb/transport-type, rb/capacity-key 16}) :dao.stream/handle),
                 :pointer (-> (rb/create! {:dao.stream/type rb/transport-type, rb/capacity-key 16}) :dao.stream/handle), :keyboard keyboard-stream,
                 :gesture (-> (rb/create! {:dao.stream/type rb/transport-type, rb/capacity-key 16}) :dao.stream/handle), :dispatch (-> (rb/create! {:dao.stream/type rb/transport-type, rb/capacity-key 16}) :dao.stream/handle),
                 :diagnostic (-> (rb/create! {:dao.stream/type rb/transport-type, rb/capacity-key 16}) :dao.stream/handle)}
        cursor (:dao.stream/cursor (ds/cursor input-stream ds/anchor-oldest))
        binding (event/bind {:inputs {:runtime-input input-stream},
                             :outputs outputs, :cursor cursor})]
    (doseq [input [(u/rt 0 u/t0 :terminal space-input)
                   (u/rt 1 u/t0 :geometry (geom 42 (scroll-tree-nodes)))
                   (u/rt 2 u/t0 :profile (u/input-profile {}))
                   (editor-input 3 :subscription
                                 {:subscription/op :focus/set,
                                  :focus/id ::editing, :node-id ::editor})
                   (editor-text 4 :text-commit ::editing "日本" {})]]
      (ds/append! input-stream input))
    (let [final-binding
          (loop [binding binding, remaining 32]
            (if (zero? remaining)
              binding
              (let [{next-binding :binding, status :status}
                    (event/advance binding)]
                (if (= :blocked status)
                  binding
                  (recur next-binding (dec remaining))))))
          result (ds/next keyboard-stream
                          (:dao.stream/cursor
                            (ds/cursor keyboard-stream ds/anchor-oldest)))]
      (is (= :dao.stream/ok (:dao.stream/outcome result)))
      (is (= [:text-commit :commit "日本"]
             ((juxt :event/kind :event/phase :text)
              (:dao.stream/value result))))
      (is (= 4 (get-in final-binding [:state :last-text-seq]))))))


(deftest pointer-lock-routes-delta-and-host-loss-to-the-owner
  (let [initial (boot-with-subs []
                                {:subscription/op :add, :subscription/id :delta,
                                 :event-kind :pointer-delta, :node-id :viewport}
                                {:subscription/op :add, :subscription/id :loss,
                                 :event-kind :pointer-lock-lost, :node-id :viewport}
                                {:subscription/op :add, :subscription/id :other,
                                 :event-kind :pointer-delta, :node-id :other})
        delta {:input/kind :pointer-delta, :dx -4.5, :dy 3, :buttons 1,
               :modifiers #{:shift}, :time-us (+ u/t0 12)}
        locked (event/step initial
                           (editor-input 11 :subscription
                                         {:subscription/op :pointer-lock/request,
                                          :node-id :viewport}))
        moved (event/step (:state locked) (editor-input 12 :pointer delta))
        loss (event/step (:state moved)
                         (editor-input 13 :terminal
                                       {:message/kind :dao.terminal/pointer-lock-lost,
                                        :reason :escape}))]
    (is (= [{:effect/kind :dao.gui.event/pointer-lock-request,
             :node-id :viewport, :locked? true, :runtime/seq 11, :output/seq 0}]
           (:outputs locked)))
    (is (= [:pointer-delta :viewport -4.5 3 1 #{:shift} (+ u/t0 12)]
           ((juxt :event/kind :node-id :dx :dy :buttons :modifiers :time-us)
            (first (:outputs moved)))))
    (is (= [:delta] (keep :subscription/id (:outputs moved))))
    (is (= [:pointer-lock-lost :viewport :escape]
           ((juxt :event/kind :node-id :reason) (first (:outputs loss)))))
    (is (= [:loss] (keep :subscription/id (:outputs loss))))
    (is (= 12 (get-in moved [:outputs 1 :event :runtime/seq])))
    (is (= 13 (get-in loss [:outputs 1 :event :runtime/seq])))
    (let [teardown (event/step (:state moved)
                               (editor-input 13 :control {:input/kind :dao.gui.event/teardown}))]
      (is (= :teardown (get-in teardown [:outputs 1 :event :reason])))
      (is (= 13 (get-in teardown [:outputs 1 :event :runtime/seq])))
      (is (nil? (:pointer-lock (:state teardown)))))
    (is (nil? (:pointer-lock (:state loss))))
    (is (empty? (:outputs (event/step (:state loss) (editor-input 14 :pointer delta)))))))


(defn- focus-node
  [id x y order scope]
  (node id [{:node-id id}]
        [(assoc (rect-region x y 2 2)
                :op/meta {:a11y/states #{:focusable},
                          :focus/order order, :focus/scope scope})]))


(defn- nav-key
  [seq input-seq code modifiers focus-id]
  (editor-input seq :keyboard
                {:input/kind :keyboard, :generation-id u/generation,
                 :input-seq input-seq, :time-us (+ u/t0 seq), :focus-id focus-id,
                 :key {:code code, :location :standard}, :phase :down,
                 :modifiers modifiers, :repeat? false}))


(defn- pad
  [runtime-seq input-seq type control value pressed?]
  (editor-input runtime-seq :gamepad
                {:input/kind :gamepad, :generation-id u/generation,
                 :input-seq input-seq, :time-us (+ u/t0 runtime-seq), :gamepad/id 0,
                 :event/type type, :control control, :value value, :pressed? pressed?}))


(defn- focus-at
  [state id]
  (:state (event/step state (editor-input 10 :subscription
                                          {:subscription/op :focus/set,
                                           :focus/id id, :node-id id}))))


(defn- requested-focus
  [result]
  (let [effect (first (filter #(= :dao.gui.event/focus-request (:effect/kind %))
                              (:outputs result)))]
    (is (= (:node-id effect) (get-in result [:state :focus :node-id])))
    (:node-id effect)))


(deftest grid-focus-agrees-across-keyboard-dpad-and-stick
  (let [state (boot-with [(focus-node :a 0 0 -9007199254740991 :grid)
                          (focus-node :b 20 0 1 :grid)
                          (focus-node :c 0 -20 2 :grid)
                          (focus-node :d 20 -20 nil :grid)
                          (focus-node :outside 4 0 9007199254740991 :other)
                          (focus-node :invalid 2 0 9007199254740992 :grid)])
        start (focus-at state :a)]
    (is (= :a (requested-focus (event/step state (nav-key 11 0 :tab #{} nil)))))
    (is (= :d (requested-focus (event/step start (nav-key 11 0 :tab #{:shift} :a)))))
    (doseq [[first-input second-input]
            [[(nav-key 11 0 :ArrowRight #{} :a) (nav-key 12 1 :ArrowDown #{} :b)]
             [(pad 11 0 :button :dpad-right 1 true) (pad 12 1 :button :dpad-down 1 true)]
             [(pad 11 0 :axis :left-x 0.6 false) (pad 12 1 :axis :left-y 0.6 false)]]]
      (let [right (event/step start first-input)]
        (is (= :b (requested-focus right)))
        (is (= :d (requested-focus (event/step (:state right) second-input))))))
    ;; Tab stays inside the active :focus/scope (:grid): :c -> :d (not :outside in :other)
    (is (= :d (requested-focus
                (event/step (focus-at state :c) (nav-key 11 0 :tab #{} :c)))))))


(deftest directional-focus-ties-use-quantized-score-order-and-printed-id
  (doseq [[orders expected] [[[nil 5 5] "a"] [[4 5 5] :z]]]
    (let [state (focus-at
                  (boot-with [(focus-node :start 0 0 0 :grid)
                              (focus-node :z 10 2 (nth orders 0) :grid)
                              (focus-node :a 10 -2 (nth orders 1) :grid)
                              (focus-node "a" 10 2.00001 (nth orders 2) :grid)
                              (focus-node :outside-cone 1 2 -1 :grid)])
                  :start)]
      (is (= expected (requested-focus
                        (event/step state (pad 11 0 :button :dpad-right 1 true))))))))


(deftest gamepad-profile-deadzone-repeat-and-rumble
  (let [grid (boot-with [(focus-node :a 0 0 0 :grid)
                         (focus-node :b 20 0 1 :grid)
                         (focus-node :c 40 0 2 :grid)
                         (focus-node :d 60 0 3 :grid)])
        profile (u/input-profile {:profile-id 99,
                                  :thresholds {:gamepad/deadzone 0.5,
                                               :gamepad/repeat-us 5}})
        profiled (:state (event/step grid (editor-input 9 :profile profile)))
        start (focus-at profiled :a)
        quiet (event/step start (pad 11 0 :axis :left-x 0.49 false))
        crossing (event/step (:state quiet) (pad 12 1 :axis :left-x 0.5 false))
        held (event/step (:state crossing) (pad 16 2 :axis :left-x 0.8 false))
        repeat-event (event/step (:state held) (pad 17 3 :axis :left-x 0.8 false))
        neutral (event/step (:state repeat-event) (pad 18 4 :axis :left-x 0 false))
        recross (event/step (:state neutral) (pad 19 5 :axis :left-x 1 false))
        rumble (event/step (:state recross)
                           (editor-input 20 :subscription
                                         {:subscription/op :gamepad/rumble,
                                          :gamepad/id 0, :low 0.5, :high 0.2,
                                          :duration-ms 80}))]
    (is (= [:gamepad] (mapv :event/kind (:outputs quiet))))
    (is (= :a (get-in quiet [:state :focus :node-id])))
    (is (= :b (requested-focus crossing)))
    (is (= [:gamepad] (mapv :event/kind (:outputs held))))
    (is (= :c (requested-focus repeat-event)))
    (is (= :d (requested-focus recross)))
    (is (= [{:effect/kind :dao.gui.event/gamepad-rumble,
             :gamepad/id 0, :low 0.5, :high 0.2, :duration-ms 80,
             :runtime/seq 20, :output/seq 0}]
           (:outputs rumble)))))


(deftest directional-focus-rounds-half-to-even
  (doseq [[half near expected] [[1.0625 1.0624 :preferred]
                                [1.0635 1.0634 :near]]]
    (let [state (focus-at (boot-with [(focus-node :start 0 0 nil :grid)
                                      (focus-node :preferred half 0 0 :grid)
                                      (focus-node :near near 0 1 :grid)])
                          :start)]
      (is (= expected (requested-focus
                        (event/step state (pad 11 0 :button :dpad-right 1 true))))))))


(deftest keyboard-navigation-respects-chords-and-preserves-shift-tab-releases
  (let [start (focus-at (boot-with [(focus-node :a 0 0 0 :grid)
                                    (focus-node :b 20 0 1 :grid)]) :a)]
    (doseq [[code modifiers] [[:tab #{:control}] [:tab #{:alt}]
                              [:arrow-right #{:meta}] [:arrow-right #{:shift}]]]
      (is (= :a (get-in (event/step start (nav-key 11 0 code modifiers :a))
                        [:state :focus :node-id]))))
    (let [shift (event/step start (nav-key 11 0 :shift-left #{:shift} :a))
          tab (event/step (:state shift) (nav-key 12 1 :tab #{:shift} :a))
          tab-up (event/step (:state tab)
                             (assoc-in (nav-key 13 2 :tab #{:shift} :b)
                                       [:runtime/value :phase] :up))
          shift-up (event/step (:state tab-up)
                               (assoc-in (nav-key 14 3 :shift-left #{} :b)
                                         [:runtime/value :phase] :up))]
      (is (= :b (requested-focus tab)))
      (is (= [:down] (keep :event/phase (:outputs tab))))
      (is (= #{:shift-left :tab} (set (get-in tab [:state :keys-down]))))
      (is (= [:up] (keep :event/phase (:outputs tab-up))))
      (is (= [:up] (keep :event/phase (:outputs shift-up))))
      (is (empty? (get-in shift-up [:state :keys-down]))))))


(deftest gamepad-validates-local-sequence-time-and-profile
  (let [start (boot-with [])
        input (pad 11 0 :button :south 1 true)
        diagnostic #(get-in % [:outputs 0 :diagnostic/kind])]
    (doseq [field [:input-seq :time-us]]
      (is (= :dao.gui.event/malformed-gamepad-event
             (diagnostic (event/step start (update input :runtime/value dissoc field))))))
    (let [unknown (event/step start (assoc-in input [:runtime/value :profile-id] 99))
          gap (event/step (:state unknown) (pad 12 2 :button :south 1 true))]
      (is (= :dao.gui.event/profile-mismatch (diagnostic unknown)))
      (is (= :dao.gui.event/input-sequence-gap (diagnostic gap)))
      (is (= [1 2] ((juxt :expected-seq :actual-seq) (first (:outputs gap)))))
      (is (= 2 (get-in gap [:state :last-gamepad-seq]))))))


(deftest pointer-lock-validates-input-without-an-owner
  (let [start (boot-with [])
        diagnostic (fn [source value]
                     (get-in (event/step start (editor-input 11 source value))
                             [:outputs 0 :diagnostic/kind]))
        delta {:input/kind :pointer-delta, :dx 2, :dy 3, :buttons 0,
               :modifiers #{}, :time-us (+ u/t0 11), :generation-id :stale}]
    (is (= :dao.gui.event/malformed-pointer-delta
           (diagnostic :pointer (dissoc delta :dx))))
    (is (= :dao.gui.event/stale-generation-input (diagnostic :pointer delta)))
    (is (= :dao.gui.event/stale-generation-input
           (diagnostic :terminal {:message/kind :dao.terminal/pointer-lock-lost,
                                  :generation-id :stale})))
    (doseq [op [:pointer-lock/request :gamepad/rumble]]
      (is (= :dao.gui.event/malformed-subscription-command
             (diagnostic :subscription {:subscription/op op}))))))


(defn- chromium-nodes
  []
  [(node ::chromium-node
         [(entry ::outer {:scroll/can-scroll #{:up :down}})
          (entry ::chromium-node {:foreign/id ::chromium})]
         [(rect-region 24 16 96 32)])])


(defn- surface-input
  [seq kind gen attrs]
  (editor-input seq :foreign-surface
                (merge {:input/kind kind, :foreign/id ::chromium,
                        :attachment/gen gen}
                       attrs)))


(defn- chromium-effects
  [outputs]
  (filterv #(= ::chromium (:foreign/id %)) (filter :effect/kind outputs)))


(deftest chromium-local-input-focus-and-ime
  (let [boot (boot-with (chromium-nodes))
        down (down-input 11 (+ u/t0 11) 1 40.0 20.0)
        wheel (wheel-input 12 (+ u/t0 12) {})
        state (:state (step* boot (surface-input 10 :foreign-surface/attached 3 {})))
        {:keys [outputs]}
        (event/replay state
                      [down wheel
                       (editor-input 13 :subscription
                                     {:subscription/op :focus/set,
                                      :focus/id ::editing, :node-id ::chromium-node})
                       (editor-text 14 :ime-preedit ::editing "に"
                                    {:selection {:start 1, :length 0}})
                       (editor-text 15 :text-commit ::editing "日" {})
                       (editor-input 16 :subscription
                                     {:subscription/op :focus/clear,
                                      :focus/id ::editing})])
        [click scroll focus preedit commit blur :as effects] (chromium-effects outputs)]
    (is (empty? (chromium-effects (:outputs (event/replay boot [down wheel])))))
    (is (= [:foreign-surface/input :foreign-surface/input :foreign-surface/focus
            :foreign-surface/ime :foreign-surface/ime :foreign-surface/focus]
           (mapv :effect/kind effects)))
    (is (= [11 12 13 14 15 16] (mapv :origin/seq effects)))
    (is (= [3 3 3 3 3 3] (mapv :attachment/gen effects)))
    (is (= {:x 16.0 :y 4.0} (get-in click [:packet :samples 0 :position])
           (get-in scroll [:packet :position])))
    (is (= {:x 0.0 :y -48.0} (get-in scroll [:packet :delta])))
    (is (true? (:focused? focus)))
    (is (= [:preedit "に" {:start 1 :length 0}]
           ((juxt :phase :text :selection) preedit)))
    (is (= [:commit "日"] ((juxt :phase :text) commit)))
    (is (false? (:focused? blur)))))


(deftest chromium-overlay-intercepts-input
  (let [overlay (node ::overlay [(entry ::overlay)]
                      [(rect-region 24 16 96 32 101)])
        {:keys [outputs]}
        (event/replay (boot-with (conj (chromium-nodes) overlay))
                      [(surface-input 10 :foreign-surface/attached 3 {})
                       (down-input 11 (+ u/t0 11) 1 40.0 20.0)
                       (wheel-input 12 (+ u/t0 12) {})])]
    (is (= ::overlay (:node-id (first (pointer-events outputs)))))
    (is (empty? (chromium-effects outputs)))
    (is (empty? (wheel-events outputs)))))


(deftest chromium-overscroll-yield-is-correlated-once
  (let [state (:state (event/replay (boot-with-subs (chromium-nodes)
                                                    (u/sub-add "outer" ::outer :wheel))
                                    [(surface-input 10 :foreign-surface/attached 3 {})
                                     (surface-input 11 :foreign-surface/detached 2 {})
                                     (wheel-input 12 (+ u/t0 12) {})]))
        yield (fn [seq origin gen]
                (surface-input seq :foreign-surface/gesture-yield gen
                               {:origin/seq origin, :axis :y, :delta -18, :velocity -2}))
        after-layout (:state (step* state (editor-input 13 :geometry (geom 43 []))))
        handed-off (step* after-layout (yield 14 12 3))
        duplicate (step* (:state handed-off) (yield 15 12 3))
        detached (:state (step* (:state duplicate)
                                (surface-input 16 :foreign-surface/detached 3 {})))
        stale (step* detached (yield 17 12 3))
        filled (:state (event/replay state (mapv #(wheel-input % (+ u/t0 %) {})
                                                 (range 13 45))))
        late (step* filled (yield 45 12 3))
        reset-state (:state (step* state (editor-input 13 :terminal
                                                       {:message/kind :dao.terminal/reset,
                                                        :generation-id "fresh-generation"})))
        after-reset (step* reset-state (yield 14 12 3))]
    (is (= [::outer {:y -18} -2 12 {:x 16.0 :y 4.0}]
           ((juxt :node-id :delta :velocity :origin/seq :local-position)
            (first (wheel-events (:outputs handed-off))))))
    (is (= ["outer"] (into [] (keep :subscription/id) (:outputs handed-off))))
    (is (= 32 (count (:foreign-yields filled))))
    (doseq [[result kind] [[duplicate :dao.gui.event/duplicate-gesture-yield]
                           [stale :dao.gui.event/stale-attachment-gesture-yield]
                           [late :dao.gui.event/late-gesture-yield]
                           [after-reset :dao.gui.event/late-gesture-yield]]]
      (is (= [kind] (mapv :diagnostic/kind (:outputs result))))
      (is (empty? (wheel-events (:outputs result)))))))


(deftest chromium-move-yield-preserves-sample-metadata
  (let [time-us (+ u/t0 12)
        move (assoc-in (move-input 12 time-us 1 44.0 22.0)
                       [:runtime/value :pointer :modifiers] #{:shift})
        {:keys [outputs]}
        (event/replay (boot-with (chromium-nodes))
                      [(surface-input 10 :foreign-surface/attached 3 {})
                       (down-input 11 (+ u/t0 11) 1 40.0 20.0)
                       move
                       (surface-input 13 :foreign-surface/gesture-yield 3
                                      {:origin/seq 12, :axis :y, :delta -18})])]
    (is (= [[::outer :changed 12 time-us #{:shift} {:x 20.0 :y 6.0}]]
           (mapv (juxt :node-id :phase :origin/seq :time-us :modifiers :local-position)
                 (wheel-events outputs))))))


(deftest chromium-pointer-capture-is-bound-to-attachment
  (let [captured (:state (event/replay (boot-with (chromium-nodes))
                                       [(surface-input 10 :foreign-surface/attached 3 {})
                                        (down-input 11 (+ u/t0 11) 1 40.0 20.0)]))
        up (assoc-in (up-input 14 (+ u/t0 14) 1 50.0 20.0)
                     [:runtime/value :input-seq] 12)
        release (step* captured up)
        replaced (event/replay captured
                               [(surface-input 12 :foreign-surface/detached 3 {})
                                (surface-input 13 :foreign-surface/attached 4 {})
                                up])
        [effect] (chromium-effects (:outputs release))]
    (is (= :up (get-in effect [:packet :phase])))
    (is (= {:x 26.0 :y 4.0} (get-in effect [:packet :samples 0 :position])))
    (is (= 3 (:attachment/gen effect)))
    (is (empty? (chromium-effects (:outputs replaced))))))
