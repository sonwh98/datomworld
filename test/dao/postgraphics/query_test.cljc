(ns dao.postgraphics.query-test
  "dao.postgraphics.query against v11 §4.1 (:275-276) and v9 §4.3 (:125-129).

   Gate row (dao.postgraphics.v11.md:529): raycast a posed/morphed/skinned
   occluder against eye-pass panels and compositor layers, honoring masks,
   sidedness, v9 strata ordering, 1e-6 half-even tie rules, pinned
   World+observation+presentation identity and stale-result discard, with
   zero device access."
  (:require [clojure.test :refer [deftest is testing]]
            [dao.postgraphics.geometry :as g]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.query :as q]
            [dao.postgraphics.view :as v]
            [dao.postgraphics.world :as w]))


(defn- close?
  [expected actual]
  (cond
    (sequential? expected)
    (and (sequential? actual)
         (= (count expected) (count actual))
         (every? true? (map close? expected actual)))

    (map? expected)
    (and (map? actual)
         (every? (fn [[k val]] (close? val (get actual k))) expected))

    (number? expected)
    (and (number? actual)
         (<= (m/mabs (- (double expected) (double actual))) 1.0e-6))

    :else (= expected actual)))


(def ^:private forward-ray
  (q/ray [0 0 0] [0 0 -1]))


(defn- quad-at-z
  "A front-facing (normal +Z) 2x2 quad centered on (0, 0, z)."
  [z]
  [[-1.0 -1.0 z] [1.0 -1.0 z] [1.0 1.0 z] [-1.0 1.0 z]])


;; -----------------------------------------------------------------------------
;; Ray validation and half-even quantization
;; -----------------------------------------------------------------------------


(deftest malformed-rays-are-rejected-without-guessing
  (is (= :ok (:status forward-ray)))
  (is (= {:origin [0.0 0.0 0.0] :direction [0.0 0.0 -1.0]} (:ray forward-ray)))
  (is (= {:status :malformed :reason :origin-required}
         (q/ray [0 0] [0 0 -1])))
  (is (= {:status :malformed :reason :non-finite-origin}
         (q/ray [0 ##NaN 0] [0 0 -1])))
  (is (= {:status :malformed :reason :non-finite-origin}
         (q/ray [##Inf 0 0] [0 0 -1])))
  (is (= {:status :malformed :reason :direction-required}
         (q/ray [0 0 0] [0 -1])))
  (is (= {:status :malformed :reason :non-unit-direction}
         (q/ray [0 0 0] [0 0 -2]))
      "non-unit direction is never silently normalized")
  (is (= {:status :malformed :reason :non-unit-direction}
         (q/ray [0 0 0] [0 0 0])))
  (is (= {:status :malformed :reason :non-unit-direction}
         (q/ray [0 0 0] [0 ##-Inf -1])))
  (is (= {:status :malformed :reason :non-unit-direction}
         (q/raycast (q/ray [0 0 0] [0 0 -3]) []))
      "raycast returns malformed rays unchanged"))


(deftest quantize-uses-half-even-rounding-to-one-micrometre
  (is (= 0.000002 (q/quantize 0.0000015))
      "1.5 um rounds half-to-even -> 2 um")
  (is (= 0.000002 (q/quantize 0.0000025))
      "2.5 um rounds half-to-even -> 2 um")
  (is (= 0.000004 (q/quantize 0.0000035))
      "3.5 um rounds half-to-even -> 4 um")
  (is (= 0.000004 (q/quantize 0.0000045))
      "4.5 um rounds half-to-even -> 4 um")
  (is (= 1.000002 (q/quantize 1.0000024)))
  (is (= 1.000003 (q/quantize 1.0000026)))
  (is (= 2.0 (q/quantize 2.5 1.0)))
  (is (= 4.0 (q/quantize 3.5 1.0))))


;; -----------------------------------------------------------------------------
;; Broad-phase bounds and exact primitives
;; -----------------------------------------------------------------------------


(deftest bounds-hit-tests-slabs-and-rejects-boxes-behind-the-ray
  (let [r (:ray forward-ray)]
    (is (true? (q/bounds-hit r [[-1 -1 -3] [1 1 -1]])))
    (is (true? (q/bounds-hit r [[1 1 -1] [-1 -1 -3]]))
        "unordered box corners still normalize min/max")
    (is (true? (q/bounds-hit r [[-1 -1 -1] [1 1 1]]))
        "origin inside box hits forward")
    (is (false? (q/bounds-hit r [[2 2 -3] [3 3 -1]])))
    (is (false? (q/bounds-hit r [[-1 -1 1] [1 1 3]]))
        "box strictly behind the ray must not hit")))


(deftest bounds-are-tested-before-exact-intersection
  (let [probed (volatile! 0)
        target {:kind :quad
                :node-id :far-side
                :stratum q/eye-pass
                :corners (quad-at-z -2.0)
                ;; Disjoint bounds so broad-phase rejects before exact shape/mask
                :bounds [[10.0 10.0 -3.0] [12.0 12.0 -1.0]]
                :mask-fn (fn [_] (vswap! probed inc) true)}]
    (is (= {:status :miss} (q/raycast forward-ray [target])))
    (is (zero? @probed)
        "exact shape and mask must not run when broad-phase bounds miss")))


(deftest quad-hit-honors-sidedness-and-panel-coordinates
  (let [front (quad-at-z -2.0)
        ;; Reversed winding faces -Z (away from viewer at origin)
        back [[-1.0 -1.0 -2.0] [-1.0 1.0 -2.0] [1.0 1.0 -2.0] [1.0 -1.0 -2.0]]]
    (testing "front-facing hit yields exact distance and [u v]"
      (let [hit (q/quad-hit (:ray forward-ray) front false)]
        (is (some? hit))
        (is (close? 2.0 (:distance hit)))
        (is (close? [0.5 0.5] (:panel hit)))
        (is (close? [0.0 0.0 1.0] (:normal hit)))
        (is (true? (:front? hit)))))

    (testing "off-center hit maps panel coordinates along c0->c1 and c0->c3"
      (let [r (:ray (q/ray [0.5 -0.5 0] [0 0 -1]))
            hit (q/quad-hit r front false)]
        (is (close? [0.75 0.25] (:panel hit)))))

    (testing "back-facing quad is rejected unless double-sided?"
      (is (nil? (q/quad-hit (:ray forward-ray) back false)))
      (let [hit (q/quad-hit (:ray forward-ray) back true)]
        (is (some? hit))
        (is (close? 2.0 (:distance hit)))
        (is (false? (:front? hit)))))

    (testing "parallel ray and behind-origin quad miss"
      (is (nil? (q/quad-hit (:ray (q/ray [0 0 -2] [1 0 0])) front true)))
      (is (nil? (q/quad-hit (:ray forward-ray) (quad-at-z 2.0) true))))))


(deftest cylinder-hit-intersects-concave-inner-face-including-rotated-poses
  (let [panel {:pose {:position [0.0 0.0 0.0] :orientation v/identity-orientation}
               :radius-m 1.5
               :arc-rad 0.8
               :height-m 0.4}]
    (testing "center ray from inside cylinder hits concave face at radius"
      (let [hit (q/cylinder-hit (:ray forward-ray) panel)]
        (is (some? hit))
        (is (close? 1.5 (:distance hit)))
        (is (close? [0.5 0.5] (:panel hit)))
        (is (close? [0.0 0.0 1.0] (:normal hit)))
        (is (true? (:front? hit)))))

    (testing "off-axis ray maps theta and y to [u v] within arc and height"
      (let [angle 0.2
            dir [(m/msin angle) 0.0 (- (m/mcos angle))]
            hit (q/cylinder-hit (:ray (q/ray [0.0 0.1 0.0] dir)) panel)]
        (is (some? hit))
        (is (close? 1.5 (:distance hit)))
        (is (close? [0.75 0.75] (:panel hit)))))

    (testing "rays outside arc or height miss"
      (let [wide-angle 0.6
            dir [(m/msin wide-angle) 0.0 (- (m/mcos wide-angle))]]
        (is (nil? (q/cylinder-hit (:ray (q/ray [0 0 0] dir)) panel))))
      (is (nil? (q/cylinder-hit (:ray (q/ray [0 0.25 0] [0 0 -1])) panel))))

    (testing "convex outer face rejected unless double-sided?"
      (let [outside-ray (:ray (q/ray [0.0 0.0 -3.0] [0.0 0.0 1.0]))]
        (is (nil? (q/cylinder-hit outside-ray panel)))
        (let [hit (q/cylinder-hit outside-ray (assoc panel :double-sided? true))]
          (is (some? hit))
          (is (close? 1.5 (:distance hit)))
          (is (false? (:front? hit))))))

    (testing "rotated cylinder panel uses conjugate inverse quaternion"
      (let [q90 (v/quat-axis-angle [0 1 0] (/ m/PI 2.0))
            rotated (assoc-in panel [:pose :orientation] q90)
            ;; Local -Z rotated +90 deg around +Y points along -X.
            hit (q/cylinder-hit (:ray (q/ray [0 0 0] [-1 0 0])) rotated)]
        (is (some? hit))
        (is (close? 1.5 (:distance hit)))
        (is (close? [0.5 0.5] (:panel hit)))
        (is (close? [1.0 0.0 0.0] (:normal hit)))
        (is (true? (:front? hit)))))))


(deftest triangle-hit-computes-barycentrics-and-honors-sidedness
  (let [ccw [[-1.0 -1.0 -2.0] [1.0 -1.0 -2.0] [0.0 1.0 -2.0]]
        cw [[-1.0 -1.0 -2.0] [0.0 1.0 -2.0] [1.0 -1.0 -2.0]]
        hit (q/triangle-hit (:ray forward-ray) ccw false)]
    (is (some? hit))
    (is (close? 2.0 (:distance hit)))
    (is (close? [0.25 0.25 0.5] (:barycentrics hit)))
    (is (close? 1.0 (reduce + (:barycentrics hit))))
    (is (close? [0.0 0.0 1.0] (:normal hit)))
    (is (true? (:front? hit)))
    (is (nil? (q/triangle-hit (:ray forward-ray) cw false))
        "back-facing triangle rejected when single-sided")
    (let [back-hit (q/triangle-hit (:ray forward-ray) cw true)]
      (is (some? back-hit))
      (is (false? (:front? back-hit))))))


;; -----------------------------------------------------------------------------
;; Masks, alpha cutoff, visibility and occlusion
;; -----------------------------------------------------------------------------


(deftest masks-and-alpha-cutoffs-let-rays-pass-through-transparent-holes
  (let [front-tri [[-1.0 -1.0 -1.0] [1.0 -1.0 -1.0] [0.0 1.0 -1.0]]
        back-tri [[-1.0 -1.0 -3.0] [1.0 -1.0 -3.0] [0.0 1.0 -3.0]]
        mesh {:kind :triangles
              :node-id :masked-leaf
              :occurrence (w/occurrence :root/hangar [[:pilot 0]] :leaf)
              :instance 0
              :stratum q/eye-pass
              :double-sided? false
              :alpha-mode :mask
              :alpha-cutoff 0.5
              :triangles [front-tri back-tri]
              :triangle-alphas [[0.1 0.1 0.1] [0.9 0.9 0.9]]
              :bounds (q/triangles-bounds [front-tri back-tri])}
        res (q/raycast forward-ray [mesh])]
    (is (= :hit (:status res)))
    (is (close? 3.0 (get-in res [:hit :distance]))
        "masked-out front triangle (alpha 0.1 < 0.5) lets ray hit back triangle")
    (is (= 1 (get-in res [:hit :triangle-index])))
    (is (= :masked-leaf (get-in res [:hit :node-id])))
    (is (= (w/occurrence :root/hangar [[:pilot 0]] :leaf)
           (get-in res [:hit :occurrence]))))

  (testing "invisible targets (:opacity 0 or :visible? false) are skipped"
    (let [hidden-op {:kind :quad :node-id :invisible :stratum q/eye-pass
                     :opacity 0 :corners (quad-at-z -1.0)}
          hidden-vis {:kind :quad :node-id :hidden :stratum q/eye-pass
                      :visible? false :corners (quad-at-z -1.0)}
          visible {:kind :quad :node-id :behind :stratum q/eye-pass
                   :opacity 1 :corners (quad-at-z -3.0)}
          res (q/raycast forward-ray [hidden-op hidden-vis visible])]
      (is (= :behind (get-in res [:hit :node-id])))))

  (testing "custom :mask-fn rejects holes on quads"
    (let [masked {:kind :quad :node-id :cutout :stratum q/eye-pass
                  :corners (quad-at-z -1.0)
                  :mask-fn (fn [{[u _v] :panel}] (> u 0.75))}
          behind {:kind :quad :node-id :backdrop :stratum q/eye-pass
                  :corners (quad-at-z -2.0)}]
      (is (= :backdrop (get-in (q/raycast forward-ray [masked behind]) [:hit :node-id]))
          "center hit at u=0.5 is masked out, exposing backdrop")
      (is (= :cutout (get-in (q/raycast (q/ray [0.7 0 0] [0 0 -1]) [masked behind])
                             [:hit :node-id]))
          "hit at u=0.85 passes mask"))))


;; -----------------------------------------------------------------------------
;; Posed, morphed and skinned triangles + scene occlusion of eye-pass panels
;; -----------------------------------------------------------------------------


(deftest posed-morphed-and-skinned-mesh-occludes-eye-pass-panel
  (let [;; Rest triangle sits off to the right (+X) and misses the center ray.
        points [[2.0 -1.0 0.0] [4.0 -1.0 0.0] [3.0 1.0 0.0]]
        indices [0 1 2]
        ;; Morph shifts -1 along X -> [1..3]
        deltas {:delta/shift [[-1.0 0.0 0.0] [-1.0 0.0 0.0] [-1.0 0.0 0.0]]}
        ;; Skin shifts another -2 along X -> [-1..1] centered on origin!
        rig {:joints [{:id :root :parent nil}]
             :inverse-bind [(m/identity-mat4)]}
        pose {:root {:translation [-2.0 0.0 0.0] :rotation v/identity-orientation}}
        skin {:indices [[:root] [:root] [:root]]
              :weights [[1.0] [1.0] [1.0]]}
        ;; Placement moves it to z = -2.0 (in front of an eye-pass panel at z = -3.0)
        occ (w/occurrence :root/hangar [[:pilot 0]] :pilot)
        occluder (q/posed-mesh-target
                   {:node-id :pilot
                    :occurrence occ
                    :instance 0
                    :points points
                    :indices indices
                    :morphs [{:delta :delta/shift :weight 1.0}]
                    :deltas deltas
                    :rig rig
                    :pose pose
                    :skin skin
                    :placement [:translate 0 0 -2]
                    :double-sided? false})
        eye-panel (q/panel-target :console
                                  {:shape :quad
                                   :pose {:position [0 0 -3]
                                          :orientation v/identity-orientation}
                                   :extent [4.0 4.0]})
        res (q/raycast forward-ray [eye-panel occluder])]
    (is (= :hit (:status res)))
    (is (= :pilot (get-in res [:hit :node-id]))
        "nearer posed/morphed/skinned 3D mesh occludes eye-pass panel behind it")
    (is (= occ (get-in res [:hit :occurrence])))
    (is (= 0 (get-in res [:hit :instance])))
    (is (close? 2.0 (get-in res [:hit :distance])))
    (is (close? [0.25 0.25 0.5] (get-in res [:hit :barycentrics])))

    (testing "when the panel is promoted to a compositor layer, it wins over the nearer 3D mesh"
      (let [comp-panel (q/panel-target :console
                                       {:shape :quad
                                        :pose {:position [0 0 -3]
                                               :orientation v/identity-orientation}
                                        :extent [4.0 4.0]}
                                       {:order 1 :submission-index 0})
            res' (q/raycast forward-ray [comp-panel occluder])]
        (is (= :console (get-in res' [:hit :node-id]))
            "a nearer eye-pass mesh never steals a hit from a compositor layer")
        (is (close? 3.0 (get-in res' [:hit :distance])))
        (is (close? [0.5 0.5] (get-in res' [:hit :panel])))))))


;; -----------------------------------------------------------------------------
;; v9 strata order and within-stratum tie-break rules (v9:129, v11:275)
;; -----------------------------------------------------------------------------


(deftest v9-strata-order-compositor-descending-then-submission-then-eye-pass
  (let [eye-near {:kind :quad :node-id :eye-near :stratum q/eye-pass
                  :corners (quad-at-z -1.0)}
        comp-low {:kind :quad :node-id :comp-o1-s0 :stratum :compositor
                  :layer/order 1 :submission-index 0
                  :corners (quad-at-z -5.0)}
        comp-same-order-later {:kind :quad :node-id :comp-o1-s2 :stratum :compositor
                               :layer/order 1 :submission-index 2
                               :corners (quad-at-z -6.0)}
        comp-high {:kind :quad :node-id :comp-o2-s0 :stratum :compositor
                   :layer/order 2 :submission-index 0
                   :corners (quad-at-z -10.0)}]
    (is (= :comp-o2-s0
           (get-in (q/raycast forward-ray [eye-near comp-low comp-same-order-later comp-high])
                   [:hit :node-id]))
        "highest :layer/order wins regardless of depth")
    (is (= :comp-o1-s2
           (get-in (q/raycast forward-ray [eye-near comp-low comp-same-order-later])
                   [:hit :node-id]))
        "equal :layer/order broken by descending :submission-index")
    (is (= :comp-o1-s0
           (get-in (q/raycast forward-ray [eye-near comp-low])
                   [:hit :node-id]))
        "any compositor layer beats any nearer eye-pass target"))

  (testing "strata preserves total order beyond 8 distinct strata"
    (let [many-hits (vec (for [order (range 12)]
                           {:node-id (keyword (str "l" order))
                            :stratum :compositor
                            :layer/order order
                            :submission-index 0
                            :distance (+ 1.0 order)}))
          grouped (q/strata (conj many-hits {:node-id :eye :stratum q/eye-pass :distance 0.5}))]
      (is (= 13 (count grouped)))
      (is (= (conj (mapv #(keyword (str "l" %)) (range 11 -1 -1)) :eye)
             (mapv (comp :node-id first) grouped))))))


(deftest within-stratum-tie-rules-follow-quantized-distance-effective-z-and-node-id
  (testing "distance quantized half-even to 1e-6 m wins first"
    (let [a {:kind :quad :node-id :z-node :stratum q/eye-pass
             :effective-z 0 :corners (quad-at-z -2.0000014)}
          b {:kind :quad :node-id :a-node :stratum q/eye-pass
             :effective-z 99 :corners (quad-at-z -2.0000026)}]
      (is (= :z-node (get-in (q/raycast forward-ray [b a]) [:hit :node-id])))))

  (testing "equal quantized distance broken by highest effective-z / precedence"
    ;; 2.0000015 and 2.0000025 BOTH quantize half-even to 2.000002!
    (let [a {:kind :quad :node-id :a-node :stratum q/eye-pass
             :effective-z 5 :corners (quad-at-z -2.0000015)}
          b {:kind :quad :node-id :z-node :stratum q/eye-pass
             :effective-z 10 :corners (quad-at-z -2.0000025)}]
      (is (= :z-node (get-in (q/raycast forward-ray [a b]) [:hit :node-id]))
          "higher effective-z wins when quantized distances tie")))

  (testing "equal quantized distance and effective-z broken by canonical node-id print order"
    (let [a {:kind :quad :node-id :ui/alpha :stratum q/eye-pass
             :effective-z 7 :corners (quad-at-z -2.0000021)}
          b {:kind :quad :node-id :ui/beta :stratum q/eye-pass
             :effective-z 7 :corners (quad-at-z -2.0000022)}]
      (is (= :ui/alpha (get-in (q/raycast forward-ray [b a]) [:hit :node-id]))))))


;; -----------------------------------------------------------------------------
;; Eye ray, presented geometry targets and 2D pick
;; -----------------------------------------------------------------------------


(deftest eye-ray-and-presented-geometry-pick-honor-clips-rotations-and-homography
  (let [eye {:pose {:position [0.0 0.0 0.0] :orientation v/identity-orientation}
             :frustum {:near 0.1 :far 100.0 :left -0.1 :right 0.1 :bottom -0.1 :top 0.1}}
        r (q/eye-ray eye 0.0 0.0)]
    (is (= :ok (:status r)))
    (is (close? [0.0 0.0 -1.0] (get-in r [:ray :direction]))))

  (let [root :root/ui
        world {w/world-key root
               :space {:id :space/main :units :dp :origin :top-left :extent [800 600]}
               :roots [:card]
               :nodes {:card {:id :card :op/kind :ui/group
                              :transform [:translate 10 20]
                              :clip [:rect [0 0 100 100]]
                              :children [[root :back] [root :front]]}
                       :back {:id :back :op/kind :meta/region
                              :rect [0 0 200 200]
                              :op/meta {:node-id :btn/back}}
                       :front {:id :front :op/kind :meta/region
                               :rect [20 20 40 40]
                               :op/meta {:node-id :btn/front}}}}
        geom (g/project world)
        targets (q/geometry-targets geom)]
    (is (= :btn/front (:node-id (q/pick geom [40 50])))
        "topmost paint-order region wins in overlap")
    (is (= :btn/back (:node-id (q/pick geom [15 25]))))
    (is (nil? (q/pick geom [150 150]))
        "clipped-away area of :btn/back is not picked")
    (is (= :btn/front (get-in (q/raycast (q/ray [40 50 5] [0 0 -1]) targets)
                              [:hit :node-id]))
        "raycast over geometry-targets agrees with pick")
    (is (= :miss (:status (q/raycast (q/ray [150 150 5] [0 0 -1]) targets)))
        "raycast honors clipped region bounds"))

  (testing "pick handles projective regions (inverse homography) and non-zero local origin"
    (let [root :root/proj
          world {w/world-key root
                 :space {:id :space/main :units :dp :origin :top-left :extent [800 600]}
                 :roots [:p]
                 :nodes {:p {:id :p :op/kind :ui/group
                             :transform [:matrix16 1 0 0 0.001 0 1 0 0 0 0 1 0 0 0 0 1]
                             :children [[root :r]]}
                         :r {:id :r :op/kind :meta/region
                             :rect [10 20 80 40]
                             :op/meta {:node-id :proj/btn}}}}
          geom (g/project world)
          model (g/transform-matrix [:matrix16 1 0 0 0.001 0 1 0 0 0 0 1 0 0 0 0 1] nil)
          inside (g/point-transformed model [50 40])
          outside (g/point-transformed model [5 5])]
      (is (= :proj/btn (:node-id (q/pick geom inside))))
      (is (nil? (q/pick geom outside))))))


;; -----------------------------------------------------------------------------
;; Pinned World + Observation + Presentation Identity & Stale-Result Discard
;; -----------------------------------------------------------------------------


(deftest query-pins-world-observation-and-presentation-and-discards-stale-results
  (let [world-a {w/world-key :root/hangar-v1}
        world-b {w/world-key :root/hangar-v2}
        obs-a {:viewer :headset/a :space :stage :space-generation 3 :sample-us [1000 0]}
        obs-recentered (assoc obs-a :space-generation 4)
        pres-a {:generation-id :gen/a :frame-id 12 :coordinate-space-id :space/main}
        pres-next (assoc pres-a :frame-id 13)
        pres-gen2 (assoc pres-a :generation-id :gen/b)
        target {:kind :quad :node-id :panel/a :stratum q/eye-pass
                :corners (quad-at-z -2.0)}
        res-3 (q/query pres-a forward-ray [target])
        res-5 (q/query world-a obs-a pres-a forward-ray [target])]

    (testing "3-arity pins presentation identity and detects stale presentation"
      (is (= :hit (:status res-3)))
      (is (= :gen/a (:generation-id res-3)))
      (is (= 12 (:frame-id res-3)))
      (is (= :space/main (:coordinate-space-id res-3)))
      (is (true? (q/result-valid? pres-a res-3)))
      (is (= res-3 (q/discard-stale pres-a res-3)))
      (is (false? (q/result-valid? pres-next res-3)))
      (is (nil? (q/discard-stale pres-next res-3)))
      (is (false? (q/result-valid? pres-gen2 res-3))))

    (testing "5-arity pins World + observation + presentation and detects any staleness"
      (is (= :hit (:status res-5)))
      (is (= :root/hangar-v1 (get res-5 w/world-key)))
      (is (= :headset/a (:viewer res-5)))
      (is (= 3 (:space-generation res-5)))
      (is (= 12 (:frame-id res-5)))
      (is (true? (q/result-valid? world-a obs-a pres-a res-5)))
      (is (= res-5 (q/discard-stale world-a obs-a pres-a res-5)))
      (is (false? (q/result-valid? world-b obs-a pres-a res-5))
          "superseded World invalidates query result")
      (is (false? (q/result-valid? world-a obs-recentered pres-a res-5))
          "recentered observation invalidates query result")
      (is (false? (q/result-valid? world-a obs-a pres-next res-5))
          "superseded presentation frame invalidates query result")
      (is (nil? (q/discard-stale world-a obs-recentered pres-a res-5))))))
