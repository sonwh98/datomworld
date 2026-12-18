(ns dao.postgraphics.geometry-test
  "dao.postgraphics.geometry against v11 §4.1 (:269-273), the event
   mapping (:271) and the reference skinning of §3.2 (:192).

   Gate rows (dao.postgraphics.v11.md:523-524, :529): geometry joins the
   frozen attempt by identity and generation in either arrival order, a late
   older acknowledgement never regresses the active scene, reset invalidates
   stale spaces, and a raycast skinned occluder has posed triangles."
  (:require [clojure.test :refer [deftest is]]
            [dao.postgraphics.geometry :as g]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.profile-test :as ft]
            [dao.postgraphics.view :as view]
            [dao.postgraphics.world :as w]))


(defn close?
  "Whether every number of actual is within 1e-9 of expected's."
  [expected actual]
  (cond
    (sequential? expected) (and (sequential? actual) (= (count expected) (count actual))
                                (every? true? (map close? expected actual)))
    (map? expected) (and (map? actual)
                         (every? (fn [[k x]] (close? x (get actual k))) expected))
    (number? expected) (and (number? actual)
                            (<= (m/mabs (- (double expected) (double actual))) 1.0e-9))
    :else (= expected actual)))


(def root
  :root/menu)


(defn world-of
  "A scoped World of one root node with the children and nodes given."
  [root-node nodes]
  {w/world-key root
   :space {:id :space/main :units :dp :origin :top-left :extent [800 600]}
   :roots [(:id root-node)]
   :nodes (assoc nodes (:id root-node) root-node)})


(defn region
  "A region node of rect under a logical target."
  [id rect & {:as more}]
  (merge {:id id :op/kind :meta/region :rect rect
          :op/meta (merge {:node-id id :touch-action :none} (:op/meta more))}
         (dissoc more :op/meta)))


(def save
  "The §3.1 action region."
  (region :action [0 0 240 96]
          :op/meta {:node-id :menu/save :touch-action :manipulation
                    :interactive-events #{:tap :key}}))


(def card
  "The §3.1 card: a group translated onto the screen, holding one region."
  {:id :card :op/kind :ui/group :transform [:translate 36 24]
   :children [[root :action]]})


(defn project-card
  "The card with extra keys on its root and its region replaced or changed."
  [root-more region-node]
  (g/project (world-of (merge card root-more) {:action region-node})))


(defn group-of
  [geometry node-id]
  (get-in geometry [:regions node-id]))


(defn first-value
  "The value of a presentation step's first output."
  [outputs]
  (second (first outputs)))


(defn only-region
  [geometry]
  (first (:regions (group-of geometry :menu/save))))


;; -----------------------------------------------------------------------------
;; Transforms and bounds (v11:152)
;; -----------------------------------------------------------------------------


(deftest a-transform-form-becomes-a-column-vector-matrix
  (is (= (m/mat4-translation [36 24 0]) (g/transform-matrix [:translate 36 24] nil)))
  (is (= (m/mat4-scale [2 3 4]) (g/transform-matrix [:scale 2 3 4] nil)))
  (is (close? [20 10] (g/point-transformed (g/transform-matrix
                                             [:compose [:translate 10 0] [:scale 2 2]] nil)
                                           [5 5]))
      "compose applies left to right: the scale first, then the translation")
  (is (close? [7 7] (g/point-transformed (g/transform-matrix [:affine 2 0 0 2 1 1] nil)
                                         [3 3])))
  (is (close? [0 1] (g/point-transformed (g/transform-matrix [:rotate-z (/ m/PI 2)] nil)
                                         [1 0])))
  (is (close? [0 1] (g/point-transformed (g/transform-matrix
                                           [:quaternion 0 0 0.7071067811865476 0.7071067811865476]
                                           nil)
                                         [1 0])))
  (is (close? [3 4] (g/point-transformed (g/transform-matrix
                                           [:matrix9 1 0 0 0 1 0 0 0 1] nil)
                                         [3 4])))
  (is (close? [5 8] (g/point-transformed (g/transform-matrix
                                           [:pose {:position [1 2 0] :orientation view/identity-orientation}]
                                           nil)
                                         [4 6]))
      "a pose translates and rotates")
  (is (close? [5 8] (g/point-transformed (g/transform-matrix
                                           [:pose :pose/hand]
                                           {:pose/hand {:position [1 2 0]
                                                        :orientation view/identity-orientation}})
                                         [4 6]))
      "a pose named by address resolves through the poses given"))


(deftest bounds-come-from-points-paths-and-shapes
  (is (= [1 2 3 4] (g/points-bounds [[1 2] [4 6] [1 6] [4 2]])))
  (is (= [0 0 240 96] (g/shape-bounds [:rect [0 0 240 96]])))
  (is (= [0 0 240 96] (g/shape-bounds [:rounded-rect [0 0 240 96] 16])))
  (is (= [4 5 6 6] (g/shape-bounds [:circle [7 8] 3])))
  (is (= [3 4 8 6] (g/shape-bounds [:ellipse [7 7] [4 3]])))
  (is (= [10 20 30 40] (g/shape-bounds {:shape [:rect [10 20 30 40]] :mode :alpha}))
      "a mask form carries its shape")
  (is (= [10 20 50 50] (g/shape-bounds
                         [:path [[:move 10 20] [:line 60 70] [:close]]])))
  (is (= [0 0 20 20] (g/shape-bounds [:path [[:arc 10 10 10 0 1]]]))
      "an arc is bounded by its full circle")
  (is (= [0 0 50 50] (g/shape-bounds
                       [:path [[:move 0 0] [:quad 50 50 10 10] [:cubic 1 1 2 2 3 3]]]))
      "control points bound their curve")
  (is (nil? (g/shape-bounds nil)))
  (is (nil? (g/shape-bounds [:path []]))))


;; -----------------------------------------------------------------------------
;; Resolving a World's regions (v11:269)
;; -----------------------------------------------------------------------------


(deftest a-region-resolves-once-in-the-worlds-space
  (let [geometry (g/project (world-of card {:action save}))
        group (group-of geometry :menu/save)
        region (only-region geometry)]
    (is (= :space/main (:id (:space geometry))))
    (is (= #{:menu/save} (set (keys (:regions geometry)))))
    (is (= :menu/save (:node-id group)))
    (is (= :manipulation (:touch-action group)))
    (is (= [{:node-id :menu/save :touch-action :manipulation
             :interactive-events #{:tap :key}}]
           (:interaction/path group))
        "the full interaction path, with the op/meta intact")
    (is (= {:node-id :menu/save :touch-action :manipulation :interactive-events #{:tap :key}}
           (:op/meta group)))
    (is (close? {:x 36 :y 24 :width 240 :height 96} (:bounds region)))
    (is (close? [[36 24] [276 24] [276 120] [36 120]] (:quad region)))
    (is (= [0 0 240 96] (:local region)))
    (is (= {:width 240 :height 96} (:local-size region)))
    (is (= 0 (:paint-order region)))
    (is (= 1 (:opacity region)))
    (is (true? (:exact? region)))
    (is (= :cartesian (:space region)))
    (is (nil? (:homography region)))
    (is (close? [12 34] (g/local-point (:inverse region) [48 58])))
    (is (true? (:hit-mappable? region)))))


(deftest the-menu-fixture-resolves-its-three-occurrences-into-one-target
  (let [geometry (g/project (w/scoped (ft/read-fixture "world/menu.edn")))
        group (group-of geometry :menu/save)]
    (is (= #{:menu/save} (set (keys (:regions geometry)))))
    (is (= 1 (count (:regions group))))
    (is (close? {:x 36 :y 24 :width 240 :height 96}
                (:bounds (first (:regions group)))))
    (is (= :button (get-in group [:op/meta :a11y/role])))
    (is (= 3 (get-in group [:op/meta :focus/order])))
    (is (= [{:node-id :menu/save :interactive-events #{:tap :key}}]
           (:interaction/path group))
        "only the keys the op/meta states enter the path")
    (is (nil? (:touch-action group))
        "the region states none; the terminal resolves the effective policy")))


(deftest clips-and-masks-narrow-a-region-to-what-is-visible
  (is (close? {:x 36 :y 24 :width 100 :height 50}
              (:bounds (only-region (project-card {:clip [:rect [0 0 100 50]]} save)))))
  (is (close? {:x 36 :y 24 :width 50 :height 50}
              (:bounds (only-region (project-card {:mask [:rect [0 0 50 50]]} save)))))
  (is (= {} (:regions (project-card {:clip [:rect [500 500 10 10]]} save)))
      "a fully clipped region disappears")
  (let [inner (region :inner [0 0 100 100])
        scaled {:id :action :op/kind :ui/group :transform [:scale 2 2]
                :clip [:rect [10 10 20 20]]
                :children [[root :inner]]}
        region' (first (:regions (group-of
                                   (g/project (world-of card {:action scaled :inner inner}))
                                   :inner)))]
    (is (close? {:x 56 :y 44 :width 40 :height 40} (:bounds region'))
        "the clip is taken in the space of the node that declares it")
    (is (true? (:exact? region'))))
  (is (false? (:exact? (only-region (project-card {:clip [:path [[:move 0 0] [:line 100 0]
                                                                 [:line 100 50] [:close]]]}
                                                  save))))
      "a path clip is bounded, not traced")
  (is (close? {:x 36 :y 24 :width 50 :height 50}
              (:bounds (only-region (project-card {:mask {:shape [:rect [0 0 50 50]] :mode :luminance}}
                                                  save))))))


(deftest a-rotated-region-keeps-its-quad-and-an-inverse-map
  (let [rotated (merge card {:transform [:rotate-z (/ m/PI 2)]})
        region (only-region (g/project (world-of rotated {:action save})))]
    (is (close? [[0 0] [0 240] [-96 240] [-96 0]] (:quad region)))
    (is (close? {:x -96 :y 0 :width 96 :height 240} (:bounds region)))
    (is (false? (:exact? region)))
    (is (close? [10 20] (g/local-point (:inverse region) [-20 10])))))


(deftest a-singular-transform-has-no-inverse-hit-mapping
  (let [squashed (merge card {:transform [:scale 0 1]})]
    (is (= {} (:regions (g/project (world-of squashed {:action save}))))
        "a region under a singular model is not interactive"))
  (is (nil? (g/affine-inverse (g/transform-matrix [:scale 0 1] nil))))
  (is (= 16 (count (g/affine-inverse (g/transform-matrix [:affine 2 1 1 2 3 4] nil))))))


(deftest an-invisible-group-contributes-no-region
  (is (= {} (:regions (project-card {:opacity 0} save))))
  (is (= 0.5 (:opacity (only-region (project-card {:opacity 0.5} save)))))
  (is (= 0.25 (:opacity (only-region
                          (project-card {:opacity 0.5}
                                        (assoc save :opacity 0.5)))))))


(deftest several-regions-may-form-one-logical-target-in-paint-order
  (let [geometry (g/project (world-of (assoc card :children [[root :a] [root :b]])
                                      {:a (region :a [0 0 10 10]
                                                  :op/meta {:node-id :t :touch-action :auto})
                                       :b (region :b [20 0 10 10]
                                                  :op/meta {:node-id :t})}))
        group (group-of geometry :t)]
    (is (= [0 1] (mapv :paint-order (:regions group))))
    (is (= :auto (:touch-action group)))
    (is (every? (fn [group] (= :t (:node-id group))) (g/report-nodes geometry)))))


(deftest a-projective-region-carries-an-inverse-homography
  (let [tilted (merge card {:transform [:matrix16 1 0 0 0.001 0 1 0 0 0 0 1 0
                                        0 0 0 1]})
        region (only-region (g/project (world-of tilted {:action save})))]
    (is (= :projective (:space region)))
    (is (nil? (:inverse region)))
    (is (= 9 (count (:homography region))))
    (is (true? (:hit-mappable? region)))
    (let [model (g/transform-matrix (:transform tilted) nil)]
      (is (close? [10 20] (g/local-point (:homography region)
                                         (g/point-transformed model [10 20])))))
    (is (nil? (g/inverse-homography (g/transform-matrix [:translate 1 2] nil))))))


;; -----------------------------------------------------------------------------
;; The event mapping (v11:271)
;; -----------------------------------------------------------------------------


(deftest the-event-mapping-reflects-heights-once
  (let [geometry (g/project (world-of card {:action save}))
        event (g/to-event-space geometry 600)
        region (first (:regions (group-of event :menu/save)))]
    (is (close? {:x 36 :y 480 :width 240 :height 96} (:bounds region)))
    (is (close? [[36 576] [276 576] [276 480] [36 480]] (:quad region)))
    (is (close? [12 34] (g/local-point (:inverse region) [48 542]))
        "an event point maps straight back to the region's local plane")
    (is (close? {:x 36 :y 24 :width 240 :height 96}
                (:bounds (first (:regions (group-of geometry :menu/save)))))
        "the mapping answers a new value; the World-space geometry stays")))


;; -----------------------------------------------------------------------------
;; Presenting geometry (v11:269)
;; -----------------------------------------------------------------------------


(def geometry
  (g/project (world-of card {:action save})))


(defn candidate
  [attempt-id & options]
  (merge {:event :candidate :attempt-id attempt-id :epoch 4 :generation 7
          :coordinate-space-id :space/main :sample-us [1000 0] :geometry geometry}
         (apply hash-map options)))


(defn outcome
  [attempt-id & options]
  (merge {:event :outcome :attempt-id attempt-id :epoch 4 :generation 7
          :coordinate-space-id :space/main :result :presented
          :milestone :native-present-return}
         (apply hash-map options)))


(def reset-event
  {:event :reset :epoch 4 :generation 7 :coordinate-space-id :space/main
   :required-milestone :native-present-return :observer :headset/a})


(defn tags
  [step]
  (mapv first (second step)))


(def first-report
  {:message/kind :dao.terminal/presented-geometry
   :generation-id 7
   :frame-id 0
   :coordinate-space-id :space/main
   :observer :headset/a
   :sample-us [1000 0]})


(deftest only-a-matching-success-publishes-presented-geometry
  (let [driver (first (g/present (g/terminal) reset-event))
        pending (g/present driver (candidate [901 0]))
        published (g/present (first pending) (outcome [901 0]))
        report (first-value (second published))]
    (is (= [:reset] (tags (g/present (g/terminal) reset-event))))
    (is (= [] (tags pending)))
    (is (= [901 0] (get-in (first pending) [:pending [901 0] :attempt-id])))
    (is (= [:presented] (tags published)))
    (is (= (select-keys report (keys first-report)) first-report))
    (is (= 1 (count (:nodes report))))
    (is (close? {:x 36 :y 24 :width 240 :height 96}
                (:bounds (first (:regions (first (:nodes report)))))))
    (is (= [901 0] (get-in (first published) [:active :attempt-id])))
    (is (= 0 (get-in (first published) [:active :frame-id])))
    (is (empty? (:pending (first published))))
    (is (empty? (:outcomes (first published))))))


(deftest the-candidate-and-its-outcome-join-in-either-arrival-order
  (let [driver (first (g/present (g/terminal) reset-event))
        outcome-first (g/present (first (g/present driver (outcome [901 0])))
                                 (candidate [901 0]))]
    (is (= [] (tags (g/present driver (outcome [901 0])))) "an outcome alone publishes nothing")
    (is (= [901 0] (get-in (first (g/present driver (outcome [901 0])))
                           [:outcomes [901 0] :attempt-id])))
    (is (= [:presented] (tags outcome-first)))
    (is (= 0 (get-in (first-value (second outcome-first)) [:frame-id]))))
  (let [driver (first (g/present (g/terminal) reset-event))
        both (g/present (first (g/present driver (candidate [901 0]))) (outcome [901 0]))]
    (is (= [:presented] (tags both)))
    (is (empty? (:pending (first both))))
    (is (empty? (:outcomes (first both))))))


(deftest a-failed-mismatched-or-unproven-attempt-is-dropped
  (let [driver (first (g/present (g/terminal) reset-event))
        failed (g/present (first (g/present driver (candidate [901 0])))
                          (outcome [901 0] :result :failed))
        strict (g/terminal {:required-milestone :compositor-confirmed
                            :observer :headset/a})
        driver' (first (g/present strict reset-event))
        weak (g/present (first (g/present driver' (candidate [901 0])))
                        (outcome [901 0] :milestone :none))
        proven (g/present (first (g/present driver' (candidate [901 0])))
                          (outcome [901 0] :milestone :compositor-confirmed))]
    (is (= [:dropped] (tags failed)))
    (is (= :failed (:reason (first-value (second failed)))))
    (is (nil? (:active (first failed))))
    (is (= :milestone-unsufficient (:reason (first-value (second weak)))))
    (is (= [:presented] (tags proven)))
    (is (true? (g/milestone-sufficient? :displayed :native-present-return)))
    (is (false? (g/milestone-sufficient? :browser-handoff :compositor-confirmed)))
    (is (true? (g/milestone-sufficient? :none :none)))))


(deftest a-mismatched-binding-is-rejected
  (let [driver (g/terminal)
        mismatch (g/present (first (g/present driver (candidate [901 0])))
                            (outcome [901 0] :generation 8))]
    (is (= [:dropped] (tags mismatch)))
    (is (= :binding-mismatch (:reason (first-value (second mismatch)))))
    (is (empty? (:pending (first mismatch))))
    (is (empty? (:outcomes (first mismatch))))))


(deftest a-late-older-acknowledgement-never-regresses-the-active-scene
  (let [driver (first (g/present (g/terminal) reset-event))
        newer (g/present (first (g/present driver (candidate [901 1]))) (outcome [901 1]))
        older (g/present (first newer) (candidate [900 1]))
        late (g/present (first older) (outcome [900 1]))]
    (is (= 0 (get-in (first-value (second newer)) [:frame-id])))
    (is (= [:dropped] (tags late)))
    (is (= :superseded (:reason (first-value (second late)))))
    (is (= [901 1] (get-in (first late) [:active :attempt-id])))
    (is (= 0 (get-in (first late) [:active :frame-id])))))


(deftest the-frame-id-advances-once-per-successful-presentation
  (let [driver (first (g/present (g/terminal) reset-event))
        one (g/present (first (g/present driver (candidate [901 0]))) (outcome [901 0]))
        two (g/present (first one) (candidate [901 1]))
        two (g/present (first two) (outcome [901 1]))]
    (is (= [0 1] [(get-in (first-value (second one)) [:frame-id])
                  (get-in (first-value (second two)) [:frame-id])]))
    (is (= 2 (:frame-id (first two))) "the state holds the next frame ID")))


(deftest reset-invalidates-stale-spaces
  (let [driver (first (g/present (g/terminal) reset-event))
        stale (g/present driver (candidate [901 0] :epoch 9))
        other-space (g/present driver (outcome [901 0] :coordinate-space-id :space/old))]
    (is (= [:rejected] (tags stale)))
    (is (= :stale-candidate (:reason (first-value (second stale)))))
    (is (= driver (first stale)))
    (is (= [:rejected] (tags other-space)))
    (let [again (g/present (first (g/present driver (candidate [901 0])))
                           {:event :reset :epoch 5 :generation 8
                            :coordinate-space-id :space/main})
          old-outcome (g/present (first again) (outcome [901 0]))
          old-candidate (g/present (first again) (candidate [901 0]))]
      (is (= [:rejected] (tags old-outcome)) "the old epoch's outcome is stale")
      (is (= :stale-outcome (:reason (first-value (second old-outcome)))))
      (is (= [:rejected] (tags old-candidate)) "and so is its candidate")
      (is (nil? (:active (first again))))
      (is (= {} (:pending (first again))) "reset forgets what was pending"))))


(deftest a-cancelled-attempt-publishes-nothing
  (let [driver (first (g/present (g/terminal) reset-event))
        cancelled (g/present (first (g/present driver (candidate [901 0])))
                             {:event :cancel :attempt-id [901 0]})
        late (g/present (first cancelled) (outcome [901 0]))]
    (is (= [:dropped] (tags cancelled)))
    (is (= :cancelled (:reason (first-value (second cancelled)))))
    (is (= [] (tags late)) "the outcome is held for a candidate that will not come")
    (is (nil? (:active (first late))))))


(deftest an-empty-world-presents-an-empty-index-and-unknown-events-are-refused
  (let [empty-geometry (g/project (world-of (assoc card :children []) {}))
        driver (first (g/present (g/terminal) reset-event))
        published (g/present (first (g/present driver (candidate [901 0]
                                                                 :geometry empty-geometry)))
                             (outcome [901 0]))]
    (is (= [] (:nodes (first-value (second published)))))
    (is (= [:rejected] (tags (g/present driver {:event :teleport}))))
    (is (= :event-unknown (:reason (first-value (second (g/present driver {:event :teleport}))))))
    (is (= [:rejected] (tags (g/present driver {:event :candidate :epoch 4})))
        "a candidate without an attempt ID is refused")
    (is (= [:rejected] (tags (g/present driver {:event :outcome :epoch 4}))))))


;; -----------------------------------------------------------------------------
;; Reference skinning (v11:192)
;; -----------------------------------------------------------------------------


(def rig
  "A hip and a knee below it, each bound at the origin."
  {:joints [{:id :hip :parent nil} {:id :knee :parent :hip}]
   :inverse-bind [(m/identity-mat4) (m/identity-mat4)]})


(def bind-pose
  {:hip {:translation [0 0 0] :rotation view/identity-orientation}
   :knee {:translation [0 1 0] :rotation view/identity-orientation}})


(def quarter-turn
  "A quarter turn about z at the hip, the knee carried along."
  {:hip {:translation [0 0 0] :rotation (view/quat-axis-angle [0 0 1] (/ m/PI 2))}
   :knee {:translation [0 1 0] :rotation view/identity-orientation}})


(deftest joint-poses-accumulate-in-parent-order
  (let [matrices (g/joint-matrices rig quarter-turn)]
    (is (close? [-1 0 0] (g/point-through (:hip matrices) [0 1 0])))
    (is (close? [-2 0 0] (g/point-through (:knee matrices) [0 1 0]))
        "the knee's frame is the hip's turn, then its own offset")
    (is (close? [0 2 0] (g/point-through (:knee (g/joint-matrices rig bind-pose)) [0 1 0]))
        "in the bind pose the knee sits a unit above the hip")))


(deftest a-skinned-point-is-the-weighted-sum-of-its-joints
  (let [matrices (g/joint-matrices rig quarter-turn)
        skin {:indices [[:hip] [:hip :knee] [:knee :hip :knee :hip]]
              :weights [[1] [1 1] [0.25 0.25 0.25 0.25]]}
        points (g/skin-points [[0 1 0] [0 1 0] [0 1 0]] skin matrices)]
    (is (close? [-1 0 0] (first points)))
    (is (close? [-1.5 0 0] (second points)) "weights are normalized")
    (is (close? [-1.5 0 0] (nth points 2)))
    (is (close? [-1 0 0] (first (g/skin-points [[0 1 0]]
                                               {:indices [[:hip]] :weights [[0 0]]}
                                               matrices)))
        "a point without weight takes its first joint")))


(deftest morphs-apply-before-skinning-and-placement-last
  (let [matrices (g/joint-matrices rig quarter-turn)
        morphs [{:delta :field/smile :weight 0.5} {:delta :field/frown :weight -0.25}]
        deltas {:field/smile [[1 0 0]] :field/frown [[0 4 0]]}
        morphed (g/morph-points [[0 1 0]] morphs deltas)]
    (is (close? [0.5 0 0] (first morphed)))
    (is (close? [0 0.5 0]
                (first (g/skin-points morphed {:indices [[:hip]] :weights [[1]]} matrices))))
    (is (close? [10 20 0]
                (first (g/place-points [[10 20 0]] (m/identity-mat4)))))))
