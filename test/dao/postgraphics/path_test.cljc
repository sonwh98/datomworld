(ns dao.postgraphics.path-test
  (:require [clojure.test :refer [deftest is]]
            [dao.postgraphics.path :as p]
            [dao.postgraphics.constructed :as constructed]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.validation :as v]))


(def white [1 1 1 1])


(defn contour
  [ps]
  {:points ps :closed? true})


(defn rect
  [x y w h]
  (contour [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]]))


(defn near?
  [a b]
  (< (m/mabs (- a b)) 2.0e-5))


(defn cross
  [[ax ay] [bx by]]
  (- (* ax by) (* ay bx)))


(defn sub
  [a b]
  (mapv - a b))


(defn coverage
  [verts pt]
  ;; Rasterize every triangle with half-open edge ownership, then source-over
  ;; its interpolated alpha. This detects overlapping AA pieces rather than
  ;; hiding double blends behind a first-containing-triangle lookup.
  (reduce (fn [dst [a b c]]
            (if-not (and (<= (min (first a) (first b) (first c)) (first pt) (max (first a) (first b) (first c)))
                         (<= (min (second a) (second b) (second c)) (second pt) (max (second a) (second b) (second c))))
              dst
              (let [ps (mapv #(subvec % 0 2) [a b c])
                    distances (mapv (fn [[p q]] (cross (sub q p) (sub pt p)))
                                    (partition 2 1 (conj ps (first ps))))
                    owned? (every? true?
                                   (map (fn [distance [p q]]
                                          (let [[dx dy] (sub q p)]
                                            (or (> distance 1.0e-9)
                                                (and (>= distance -1.0e-9)
                                                     (or (pos? dy) (and (zero? dy) (neg? dx)))))))
                                        distances (partition 2 1 (conj ps (first ps)))))
                    den (cross (sub (second ps) (first ps)) (sub (peek ps) (first ps)))]
                (if (and owned? (pos? den))
                  (let [u (/ (cross (sub (second ps) pt) (sub (peek ps) pt)) den)
                        v (/ (cross (sub (peek ps) pt) (sub (first ps) pt)) den)
                        w (- 1 u v)
                        alpha (+ (* u (nth a 11)) (* v (nth b 11)) (* w (nth c 11)))]
                    (+ alpha (* dst (- 1 alpha)))) dst))))
          0.0 (partition 3 verts)))


(defn fill
  [cs]
  (p/triangulate-nonzero cs {:color white}))


(deftest snap-before-coalescing
  (let [cs (p/flatten-path [[:move-to 0 0] [:line-to 0.000002 0]
                            [:line-to 10 0] [:close]])]
    (is (= [[0.0 0.0] [10.0 0.0]] (:points (first cs))))
    (is (:closed? (first cs)))))


(defn point-segment-distance
  [p a b]
  (let [d (sub b a) q (sub p a) den (reduce + (map * d d))
        t (if (zero? den) 0 (max 0 (min 1 (/ (reduce + (map * q d)) den))))]
    (m/msqrt (reduce + (map #(* % %) (sub p (mapv + a (mapv #(* t %) d))))))))


(deftest screen-space-flattening-tolerance
  (doseq [scale [[1 1] [8 8] [5 1.2]]
          controls [[[0 0] [20 50] [40 0]]
                    [[0 0] [60 90] [-30 -60] [40 0]]
                    [[0 0] [70 0] [-70 0] [0 0]]
                    [[0 0] [60 90] [-60 90] [0 0]]]]
    (let [ps (mapv #(mapv * % scale) controls)
          seg (if (= 3 (count ps)) (into [:quad-to] (mapcat identity (rest ps)))
                  (into [:cubic-to] (mapcat identity (rest ps))))
          lines (partition 2 1 (:points (first (p/flatten-path
                                                 [(into [:move-to] (first ps)) seg]))))]
      (is (seq lines))
      (is (<= (count lines) 65536))
      (is (every? (fn [i]
                    (let [t (/ i 1000.0) s (- 1 t)
                          weights (if (= 3 (count ps)) [(* s s) (* 2 s t) (* t t)]
                                      [(* s s s) (* 3 s s t) (* 3 s t t) (* t t t)])
                          pt (reduce #(mapv + %1 %2) [0 0]
                                     (map (fn [p w] (mapv #(* w %) p)) ps weights))]
                      (<= (apply min (map #(point-segment-distance pt (first %) (second %)) lines))
                          0.250001))) (range 1001))))))


(deftest nonzero-winding-and-holes
  (let [outer (rect 0 0 40 40) inner (rect 10 10 20 20)
        hole (update inner :points #(vec (reverse %)))
        star (contour (mapv (fn [i]
                              (let [a (+ (/ m/PI 2) (* i (/ (* 4 m/PI) 5)))]
                                [(+ 20 (* 18 (m/mcos a))) (+ 20 (* 18 (m/msin a)))])) (range 5)))]
    (is (near? 1 (coverage (fill [outer inner]) [20 20])))
    (is (near? 0 (coverage (fill [outer hole]) [20 20])))
    (is (near? 0.5 (coverage (fill [outer hole]) [10 20])))
    (is (near? 1 (coverage (fill [star]) [20 20])))
    (is (= (fill [outer inner]) (fill [outer inner])))))


(deftest absolute-fill-aa-fixtures
  (doseq [[d expected] [[-0.4 0.9] [-0.2 0.7] [0 0.5] [0.2 0.3] [0.4 0.1]]]
    (is (< (m/mabs (- expected (coverage (fill [(rect 10 (+ 32.5 d) 50 20)]) [32.5 32.5])))
           (/ 1 255))))
  (let [vs (fill [(rect 31.75 31.75 1.5 1.5)])]
    (is (near? 1 (coverage vs [32.5 32.5])))
    (doseq [[x y] [[31.5 32.5] [33.5 32.5] [32.5 31.5] [32.5 33.5]]]
      (is (near? 0.25 (coverage vs [x y]))))
    (doseq [x [31.5 33.5] y [31.5 33.5]] (is (near? 0.0625 (coverage vs [x y])))))
  (let [vs (fill [(contour [[2.5 2.5] [12.5 2.5] [12.5 12.5]])])]
    (is (near? 0.125 (coverage vs [2.5 2.5])))
    (is (near? 0.25 (coverage vs [12.5 2.5])))
    (is (near? 0.5 (coverage vs [3.5 3.5])))))


(deftest thin-regions-and-subpixel-islands
  (doseq [h [0.4 0.8] y0 [32.0 32.2 32.5]]
    (let [vs (fill [(rect 10 (- y0 (/ h 2)) 44 h)])]
      (is (< (m/mabs (- h (reduce + (map #(coverage vs [32.5 (+ % 0.5)]) (range 30 35)))))
             (/ 2 255)))))
  (let [vs (fill [(p/circle-subpath [32.5 32.5] 0.4 (m/identity-mat4))])]
    (is (< (m/mabs (- (* m/PI 0.16) (coverage vs [32.5 32.5]))) (/ 1 255))))
  (let [vs (fill [(contour [[4 27.5] [14 27.5] [14 32.3] [34 32.3] [34 27.5]
                            [44 27.5] [44 37.5] [34 37.5] [34 32.7] [14 32.7]
                            [14 37.5] [4 37.5]])])]
    (is (near? 1 (coverage vs [9.5 32.5])))
    (is (near? 1 (coverage vs [39.5 32.5])))
    (is (< (m/mabs (- 0.4 (coverage vs [24.5 32.5]))) (/ 1 255)))))


(deftest stroke-profile-caps-and-joins
  (doseq [w [0.4 0.5 0.8 1 8]]
    (let [vs (p/expand-stroke [{:points [[10 32] [54 32]] :closed? false}]
                              {:width w :join :bevel :cap :butt :color white})]
      (is (near? (min 1 (/ w 2)) (coverage vs [32.5 32.5])))
      (is (near? 0 (coverage vs [8.5 32.5])))))
  (let [cs [{:points [[20 32] [44 32]] :closed? false}]
        butt (p/expand-stroke cs {:width 8 :color white :cap :butt})
        square (p/expand-stroke cs {:width 8 :color white :cap :square})]
    (is (near? 0 (coverage butt [17.5 32.5])))
    (is (near? 1 (coverage square [17.5 32.5])))
    (is (near? 0.5 (coverage butt [20 32]))))
  (let [cs [{:points [[16 16] [48 16] [48 48]] :closed? false}]
        bevel (p/expand-stroke cs {:width 10 :color white :join :bevel})
        miter (p/expand-stroke cs {:width 10 :color white :join :miter})]
    (is (near? 0 (coverage bevel [52.5 12.5])))
    (is (near? 1 (coverage miter [52.5 12.5])))))


(defn clip-test-polygon
  [polygon normal limit]
  (vec (mapcat (fn [[a b]]
                 (let [distance #(apply + (map * % normal))
                       da (- (distance a) limit) db (- (distance b) limit)
                       cut #(mapv + a (mapv (fn [d] (* (/ da (- da db)) d)) (sub b a)))]
                   (cond (and (<= da 0) (<= db 0)) [b]
                         (<= da 0) [(cut)] (<= db 0) [(cut) b] :else [])))
               (partition 2 1 (conj polygon (first polygon))))))


(defn polygon-area
  [ps]
  (if (empty? ps) 0
      (/ (m/mabs (reduce + (map (fn [[a b]] (cross a b))
                                (partition 2 1 (conj ps (first ps)))))) 2)))


(deftest t45-subpixel-ground-truth
  (doseq [dx [0 0.25 0.5] dy [0 0.25 0.5]]
    (let [vs (fill [(contour [[(+ 2.5 dx) (+ 2.5 dy)] [(+ 12.5 dx) (+ 2.5 dy)]
                              [(+ 12.5 dx) (+ 12.5 dy)]])])
          errors (for [x (range 1 15) y (range 1 15)]
                   (let [poly [[x y] [(inc x) y] [(inc x) (inc y)] [x (inc y)]]
                         exact (polygon-area (-> poly (clip-test-polygon [-1 0] (- (+ 2.5 dx)))
                                                 (clip-test-polygon [1 0] (+ 12.5 dx))
                                                 (clip-test-polygon [0 -1] (- (+ 2.5 dy)))
                                                 (clip-test-polygon [-1 1] (- dy dx))))]
                     (m/mabs (- exact (coverage vs [(+ x 0.5) (+ y 0.5)])))))]
      (is (<= (apply max errors) (/ 12 255)) (str "phase " [dx dy]))
      (is (<= (/ (reduce + errors) (count errors)) (/ 1 255)) (str "phase " [dx dy])))))


(deftest short-edges-and-positive-triangles
  (let [cs (p/flatten-path [[:move-to 10 32.5] [:line-to 32 32.5] [:line-to 32.5 32.5]
                            [:line-to 33 32.5] [:line-to 60 32.5] [:line-to 60 60]
                            [:line-to 10 60] [:close]])
        vs (fill cs)]
    (is (near? 0.5 (coverage vs [32.5 32.5])))
    (is (every? (fn [[a b c]]
                  (pos? (cross (sub (subvec b 0 2) (subvec a 0 2))
                               (sub (subvec c 0 2) (subvec a 0 2))))) (partition 3 vs))))
  (let [vs (fill [(contour [[10 10] [10.5 10] [10.5 20] [0 20] [0 10]])])]
    (is (seq vs))
    (is (every? #(every? v/finite-number? %) vs))))


(deftest strict-segment-validation
  (doseq [commands [nil '() [nil] [false] [[]] [[:move-to 0]] [[:line-to 0 0]]
                    [[:move-to 0 0] [:close] [:close]]
                    [[:move-to 0 0] [:close] [:line-to 1 1]]
                    [[:move-to 0 0] [:quad-to 1 1 2]]
                    [[:move-to "x" 0]] [[:move-to 0 0] [:unknown 1 2]]]]
    (is (= :validation-failure
           (try (p/flatten-path commands) nil
                (catch #?(:cljd Object :clj Exception :cljs :default) e
                  (:dao.postgraphics/reason (ex-data e)))))))
  (is (empty? (p/flatten-path [])))
  (is (= 2 (count (p/flatten-path [[:move-to 0 0] [:line-to 1 1] [:close]
                                   [:move-to 2 2] [:line-to 3 3]])))))


(deftest local-island-and-thin-endcaps
  (let [disk (p/circle-subpath [32.5 32.5] 0.4 (m/identity-mat4))
        vs (fill [(rect 0 0 10 10) disk])]
    (is (< (m/mabs (- (* m/PI 0.16) (coverage vs [32.5 32.5]))) (/ 1 255)))
    (is (near? 1 (coverage vs [5.5 5.5]))))
  (doseq [width [0.4 0.5 0.8 1.0]]
    (let [vs (p/expand-stroke [{:points [[10 32] [54 32]] :closed? false}]
                              {:width width :join :bevel :cap :butt :color white})]
      (is (< (m/mabs (- (* 0.5 width) (coverage vs [10 32]))) (/ 1 255)))
      (is (< (m/mabs (- width (coverage vs [10.5 32]))) (/ 1 255))))))


(deftest transform-before-subdivision-and-texture-free-packing
  (let [model (m/mat4-mul (m/mat4-translation [5 7 0]) (m/mat4-scale [8 2 1]))
        cs (p/flatten-path [[:move-to 0 0] [:quad-to 10 20 20 0]] model)
        vs (p/expand-stroke cs {:width 2 :join :round :cap :round :color [0.8 0.2 0.1 0.5]})]
    (is (= [5.0 7.0] (first (:points (first cs)))))
    (is (= [165.0 7.0] (peek (:points (first cs)))))
    (is (seq vs))
    (is (every? #(and (= 12 (count %)) (= [0.0 0.0 0.0 0.0 1.0] (subvec % 3 8))
                      (<= 0 (nth % 11) 0.5)) vs))))


(deftest parameterized-join-and-cap-engine
  (let [angle (* m/PI (/ 160.0 180.0))
        cs [{:points [[10 20] [30 20] [(+ 30 (* 20 (m/mcos angle))) (+ 20 (* 20 (m/msin angle)))]]
             :closed? false}]
        opts {:width 10 :color white :miter-limit 4}]
    (is (= (p/expand-stroke cs (assoc opts :join :bevel))
           (p/expand-stroke cs (assoc opts :join :miter)))))
  (let [cs [{:points [[20 32] [44 32]] :closed? false}]
        vs (p/expand-stroke cs {:width 8 :cap :round :color white})]
    (is (near? 1 (coverage vs [17.5 32.5])))
    (is (near? 0 (coverage vs [15 32])))
    (is (every? (fn [[a b c]]
                  (pos? (cross (sub (subvec b 0 2) (subvec a 0 2))
                               (sub (subvec c 0 2) (subvec a 0 2))))) (partition 3 vs)))))


(defn strict-coverage-sum
  [vs pt]
  (reduce + (keep (fn [[a b c]]
                    (let [a2 (subvec a 0 2) b2 (subvec b 0 2) c2 (subvec c 0 2)
                          den (cross (sub b2 a2) (sub c2 a2))
                          u (/ (cross (sub b2 pt) (sub c2 pt)) den)
                          v (/ (cross (sub c2 pt) (sub a2 pt)) den)
                          w (- 1 u v)]
                      (when (every? #(> % 1.0e-8) [u v w])
                        (+ (* u (nth a 11)) (* v (nth b 11)) (* w (nth c 11))))))
                  (partition 3 vs))))


(deftest translucent-stroke-union-and-closed-seam
  (let [cs [{:points [[10 20] [50 20] [30 0] [30 40]] :closed? false}]
        vs (p/expand-stroke cs {:width 6 :color [1 0 0 0.5]})]
    (is (near? 0.5 (coverage vs [30.123 20.234])))
    (is (near? 0.5 (strict-coverage-sum vs [30.123 20.234]))))
  (let [vs (p/expand-stroke [(rect 10 10 30 30)] {:width 4 :color white})]
    (is (near? 1 (coverage vs [10.123 10.234])))
    (is (near? 0 (coverage vs [25 25])))))


(deftest compact-islands-with-concavity-and-holes
  (let [outer (rect 32.1 32.1 0.8 0.8)
        hole (update (rect 32.4 32.4 0.2 0.2) :points #(vec (reverse %)))
        concave (contour [[32.1 32.1] [32.9 32.1] [32.9 32.5]
                          [32.5 32.5] [32.5 32.9] [32.1 32.9]])]
    (is (< (m/mabs (- 0.60 (coverage (fill [outer hole]) [32.5 32.5]))) (/ 1 255)))
    (is (< (m/mabs (- 0.48 (coverage (fill [concave]) [32.5 32.5]))) (/ 1 255)))))


(deftest image-fit-packing
  (doseq [[fit bounds uv] [[:fill [9.5 19.5 30.5 40.5] [0 0 1 1]]
                           [:contain [14.5 19.5 25.5 40.5] [0 0 1 1]]
                           [:cover [9.5 19.5 30.5 40.5] [0 0.25 1 0.75]]
                           [:none [14.5 19.5 25.5 40.5] [0 0 1 1]]]]
    (let [vertices (p/image-vertices {:op {:rect [10 20 20 20] :image/fit fit :opacity 0.5}
                                      :model-m (m/identity-mat4)} {:width 10 :height 20})
          extent (fn [i] [(apply min (map #(nth % i) vertices)) (apply max (map #(nth % i) vertices))])
          [x0 x1] (extent 0) [y0 y1] (extent 1)
          [u0 u1] (extent 3) [v0 v1] (extent 4)]
      (is (= bounds [x0 y0 x1 y1]))
      (is (every? true? (map near? uv [u0 v0 u1 v1])))
      (is (= 0.5 (apply max (map #(nth % 11) vertices))))
      (is (every? #(= [1 1 1] (subvec % 8 11)) vertices)))))


(deftest phase3-stroke-joins-caps-and-miter-limit
  (let [cs [{:points [[10 32] [40 32]] :closed? false}]
        butt (p/expand-stroke cs {:width 8 :cap :butt :color white})
        square (p/expand-stroke cs {:width 8 :cap :square :color white})
        round (p/expand-stroke cs {:width 8 :cap :round :color white})]
    (is (near? 0 (coverage butt [8.5 32.5])))
    (is (near? 1 (coverage square [7.5 32.5])))
    (is (near? 0 (coverage square [5.0 32.5])))
    (is (near? 1 (coverage round [7.5 32.5])))
    (is (near? 0 (coverage round [6.2 28.2]))))
  ;; Right-angle miter ratio = sqrt(2) ~= 1.414: miter at limit 2.0 extends past bevel;
  ;; miter at limit 1.0 falls back to bevel.
  (let [corner [{:points [[10 20] [30 20] [30 40]] :closed? false}]
        bevel (p/expand-stroke corner {:width 10 :join :bevel :color white})
        miter-ok (p/expand-stroke corner {:width 10 :join :miter :miter-limit 2.0 :color white})
        miter-clipped (p/expand-stroke corner {:width 10 :join :miter :miter-limit 1.0 :color white})
        round-j (p/expand-stroke corner {:width 10 :join :round :color white})]
    (is (= bevel miter-clipped))
    (is (near? 0 (coverage bevel [34.2 15.8])))
    (is (near? 1 (coverage miter-ok [34.2 15.8])))
    (is (near? 1 (coverage round-j [32.5 17.5])))))


(deftest large-dash-offset-preserves-first-visible-interval
  (let [line [{:points [[10 20] [20 20]] :closed? false}]]
    (doseq [[offset start] [[1.0e20 12.0] [-1.0e20 11.0]]]
      (let [stroke (p/expand-stroke line {:width 4 :stroke-dash [1 2]
                                          :stroke-dash-offset offset :color white})]
        (is (= (- start 0.5) (apply min (map first stroke))))
        (is (near? 0 (coverage stroke [(- start 0.75) 20])))
        (is (near? 1 (coverage stroke [(+ start 0.5) 20])))
        (is (near? 0 (coverage stroke [(+ start 1.75) 20])))))))


(deftest dash-phase-validates-period-and-uses-floating-point
  (doseq [total [0 -3 ##Inf ##-Inf ##NaN]]
    (let [error (try
                  (p/dash-phase 1 total)
                  nil
                  (catch #?(:cljd Object :cljs js/Error :default Exception) e e))]
      (is (= :validation-failure (:dao.postgraphics/reason (ex-data error))))
      (is (re-find #"Dash pattern length" (or (ex-message error) "")))))
  ;; 2^63 - 1 rounds to 2^63 as a double on every host.
  (is (= 2.0 (p/dash-phase 9223372036854775807 3)))
  (is (= 2.0 (p/dash-phase -1 3))))


(deftest direct-stroke-expansion-refuses-infinite-dash-offsets
  (let [line [{:points [[10 20] [20 20]] :closed? false}]]
    (doseq [offset [##Inf ##-Inf]]
      (let [error (try
                    (p/expand-stroke line {:width 4 :stroke-dash [1 2]
                                           :stroke-dash-offset offset :color white})
                    nil
                    (catch #?(:cljd Object :cljs js/Error :default Exception) e e))]
        (is (= :validation-failure (:dao.postgraphics/reason (ex-data error))))
        (is (re-find #":stroke-dash-offset" (or (ex-message error) "")))))))


(deftest phase3-stroke-dashing-and-offsets
  ;; Odd-length pattern [8] doubles cleanly to [8 8].
  (let [line [{:points [[10 20] [50 20]] :closed? false}]
        odd-dash (p/expand-stroke line {:width 4 :stroke-dash [8] :color white})
        even-dash (p/expand-stroke line {:width 4 :stroke-dash [8 8] :color white})]
    (is (= odd-dash even-dash))
    (is (near? 1 (coverage odd-dash [14 20])))
    (is (near? 0 (coverage odd-dash [22 20])))
    (is (near? 1 (coverage odd-dash [30 20])))
    ;; Negative dash-offset normalizes modulo total pattern length.
    (let [neg-off (p/expand-stroke line {:width 4 :stroke-dash [6 4] :stroke-dash-offset -3 :color white})
          pos-off (p/expand-stroke line {:width 4 :stroke-dash [6 4] :stroke-dash-offset 7 :color white})]
      (is (= neg-off pos-off)))
    ;; Zero-length ON/OFF dash entries skip deterministically without infinite loops or degenerate caps.
    (is (= [] (p/expand-stroke line {:width 6 :cap :round :stroke-dash [0 10] :color white})))
    (let [merged-dash (p/expand-stroke line {:width 4 :cap :round :stroke-dash [4 0 4 12] :color white})
          solid-dash (p/expand-stroke line {:width 4 :cap :round :stroke-dash [8 12] :color white})]
      (is (= merged-dash solid-dash)))
    ;; Closed-seam join with > 1 piece: dash straddling corner [10 10] produces a miter corner
    ;; while separate dash pieces leave clear OFF gaps around the rest of the perimeter.
    (let [closed-box [(rect 10 10 30 30)]
          seamed (p/expand-stroke closed-box {:width 8 :join :miter :cap :butt
                                              :stroke-dash [20 20] :stroke-dash-offset 10
                                              :color white})]
      (is (near? 1 (coverage seamed [6.8 6.8])))
      (is (near? 1 (coverage seamed [40 20])))
      (is (near? 1 (coverage seamed [20 40])))
      (is (near? 0 (coverage seamed [30 10])))
      (is (near? 0 (coverage seamed [40 35])))
      (is (near? 0 (coverage seamed [10 30]))))
    ;; Sub-minimum dash periods/intervals and excessive dash piece counts reject explicitly.
    (let [err-reason (fn [f]
                       (try (f) nil
                            (catch #?(:cljd Object :clj Exception :cljs :default) e
                              (:dao.postgraphics/reason (ex-data e)))))]
      (doseq [bad-dash [[1.0e-13 1.0e-13]
                        [1.0e-15 1.0]
                        [1.0e-6 1.0e-6]
                        [0.002 0.002]
                        [0.02 0.02]
                        [0.01]]]
        (is (= :validation-failure
               (err-reason #(p/expand-stroke line {:width 4 :stroke-dash bad-dash :color white})))
            (pr-str bad-dash)))
      (doseq [long-len [25000.0 1.0e6]]
        (is (= :dash-piece-limit-exceeded
               (err-reason #(p/expand-stroke [{:points [[0 10] [long-len 10]] :closed? false}]
                                             {:width 2 :stroke-dash [1.0 1.0] :color white})))
            (pr-str long-len))))
    ;; Long dashed strokes and dense multi-edge polylines emit full dashes without silent truncation.
    (let [one-8 (p/expand-stroke [{:points [[0 20] [8 20]] :closed? false}]
                                 {:width 4 :color white})
          one-1 (p/expand-stroke [{:points [[0 20] [1 20]] :closed? false}]
                                 {:width 4 :color white})
          one-100 (p/expand-stroke [{:points [[0 20] [100 20]] :closed? false}]
                                   {:width 4 :color white})
          dash-8-2096 (p/expand-stroke [{:points [[0 20] [2096 20]] :closed? false}]
                                       {:width 4 :stroke-dash [8 8] :color white})
          dash-8-2100 (p/expand-stroke [{:points [[0 20] [2100 20]] :closed? false}]
                                       {:width 4 :stroke-dash [8 8] :color white})
          dash-4-2100 (p/expand-stroke [{:points [[0 20] [2100 20]] :closed? false}]
                                       {:width 4 :stroke-dash [4 4] :color white})
          dash-1-600 (p/expand-stroke [{:points [[0 20] [600 20]] :closed? false}]
                                      {:width 4 :stroke-dash [1 1] :color white})
          poly-5k [{:points (mapv (fn [i] [(* i 0.19996) 20.0]) (range 5001)) :closed? false}]
          dash-poly-5k (p/expand-stroke poly-5k {:width 4 :stroke-dash [100 100] :color white})]
      (is (= (* 131 (count one-8)) (count dash-8-2096)))
      (is (= 2088.5 (reduce max (map first dash-8-2096))))
      (is (near? 1 (coverage dash-8-2096 [2084 20])))
      (is (near? 0 (coverage dash-8-2096 [2092 20])))
      (is (= 2100.5 (reduce max (map first dash-8-2100))))
      (is (near? 1 (coverage dash-8-2100 [2084 20])))
      (is (near? 0 (coverage dash-8-2100 [2092 20])))
      (is (near? 1 (coverage dash-8-2100 [2098 20])))
      (is (= 2100.5 (reduce max (map first dash-4-2100))))
      (is (near? 1 (coverage dash-4-2100 [2098 20])))
      (is (near? 0 (coverage dash-4-2100 [2094 20])))
      (is (= (* 300 (count one-1)) (count dash-1-600)))
      (is (= 599.5 (reduce max (map first dash-1-600))))
      (is (near? 1 (coverage dash-1-600 [598.5 20])))
      (is (near? 0 (coverage dash-1-600 [599.5 20])))
      (is (= (* 5 (count one-100)) (count dash-poly-5k)))
      (is (near? 900.5 (reduce max (map first dash-poly-5k))))
      (is (near? 1 (coverage dash-poly-5k [850 20])))
      (is (near? 1 (coverage dash-poly-5k [899.5 20])))
      (is (near? 0 (coverage dash-poly-5k [950 20]))))
    ;; Multi-subpath reset: both horizontal lines align identically in X.
    (let [two-lines [{:points [[10 15] [40 15]] :closed? false}
                     {:points [[10 35] [40 35]] :closed? false}]
          split-vs (p/expand-stroke two-lines {:width 4 :stroke-dash [6 6] :color white})]
      (is (near? 1 (coverage split-vs [13 15])))
      (is (near? 1 (coverage split-vs [13 35])))
      (is (near? 0 (coverage split-vs [19 15])))
      (is (near? 0 (coverage split-vs [19 35]))))))


(deftest phase3-evenodd-fill-rule-and-stroke-union
  ;; Nested same-direction (CCW) squares: nonzero fills center, evenodd cuts holes and fills 3rd island.
  (let [outer (rect 0 0 60 60)
        mid (rect 10 10 40 40)
        inner (rect 20 20 20 20)
        nz (p/triangulate-fill [outer mid] {:color white :fill-rule :nonzero})
        eo2 (p/triangulate-fill [outer mid] {:color white :fill-rule :evenodd})
        eo3 (p/triangulate-fill [outer mid inner] {:color white :fill-rule :evenodd})]
    (is (near? 1 (coverage nz [30.5 30.5])))
    (is (near? 1 (coverage eo2 [5.5 5.5])))
    (is (near? 0 (coverage eo2 [30.5 30.5])))
    (is (near? 1 (coverage eo3 [5.5 5.5])))
    (is (near? 0 (coverage eo3 [15.5 15.5])))
    (is (near? 1 (coverage eo3 [30.5 30.5]))))
  ;; Self-intersecting bowtie under evenodd fills top & bottom triangles cleanly.
  (let [cross-poly [{:points [[10 10] [50 10] [10 50] [50 50]] :closed? true}]
        eo (p/triangulate-fill cross-poly {:color white :fill-rule :evenodd})]
    (is (near? 1 (coverage eo [30.0 15.5])))
    (is (near? 1 (coverage eo [30.0 44.5])))
    (is (near? 0 (coverage eo [15.5 30.0]))))
  ;; Compact island (< 1x1) concentric CCW annulus under evenodd.
  (let [island-outer (rect 32.1 32.1 0.8 0.8)
        island-inner (rect 32.3 32.3 0.4 0.4)
        vs (p/triangulate-fill [island-outer island-inner] {:color white :fill-rule :evenodd})]
    (is (< (m/mabs (- 0.48 (coverage vs [32.5 32.5]))) (/ 1 255))))
  ;; Thin-feature evenodd recovery across subpixel horizontal phases against analytical area:
  ;; the overlapping left half cancels to 0 while the single thin strip [30..54] recovers h.
  (doseq [h [0.4 0.8] y0 [32.0 32.2 32.5]]
    (let [full-strip (rect 10 (- y0 (/ h 2)) 44 h)
          cancel-left (rect 10 (- y0 (/ h 2)) 20 h)
          vs (p/triangulate-fill [full-strip cancel-left] {:color white :fill-rule :evenodd})]
      (is (near? 0.0 (reduce + (map #(coverage vs [20.5 (+ % 0.5)]) (range 30 35)))))
      (is (< (m/mabs (- h (reduce + (map #(coverage vs [40.5 (+ % 0.5)]) (range 30 35)))))
             (/ 2 255)))))
  ;; Translucent dashed stroke crossing itself preserves nonzero union (no double-blend / hole).
  (let [cross-stroke [{:points [[10 30] [50 30] [30 10] [30 50]] :closed? false}]
        vs (p/expand-stroke cross-stroke {:width 6 :color [1 0 0 0.5] :stroke-dash [100 10]})]
    (is (near? 0.5 (strict-coverage-sum vs [30.123 30.234])))))


(deftest phase3-stencil-interior-triangulation
  (let [rect-vs (p/oriented-rect-vertices [10 10 20 20] (m/mat4-rotation-z 0.3))
        path-vs (p/clip-path-vertices [[:move-to 0 0] [:line-to 40 0] [:line-to 40 40] [:line-to 0 40] [:close]
                                       [:move-to 10 10] [:line-to 30 10] [:line-to 30 30] [:line-to 10 30] [:close]]
                                      (m/identity-mat4) :evenodd)]
    (is (seq rect-vs))
    (is (seq path-vs))
    (is (every? #(= 1.0 (nth % 11)) rect-vs))
    (is (every? #(= 1.0 (nth % 11)) path-vs))
    (is (near? 1.0 (strict-coverage-sum path-vs [5.5 5.5])))
    (is (near? 0.0 (strict-coverage-sum path-vs [20.5 20.5])))))


(defn construction-error [f]
  (try (f) nil
       (catch #?(:clj Exception :cljs :default :cljd :default) e e)))

(deftest checked-construction-contract
  (doseq [value [-2147483648 2147483647 -1]]
    (let [record {:op :draw-indexed :vertex-offset value}]
      (is (= record (constructed/checked-record :test record)))))
  (doseq [value [-2147483649 2147483648 1.5 nil]]
    (let [error (construction-error #(constructed/checked-record :test {:op :scissor :x 0 :y 0 :w value :h 1}))]
      (is (= :validation-failure (:dao.postgraphics/reason (ex-data error))))
      (is (re-find #"test.*scissor.*:w" (ex-message error)))))
  #?(:cljs (is (= {:op :draw-indexed :vertex-offset 1.0}
                  (constructed/checked-record :test {:op :draw-indexed :vertex-offset 1.0})))
     :default (is (some? (construction-error #(constructed/checked-record :test {:op :draw-indexed :vertex-offset 1.0})))))
  (let [row [0 0 0 0.25 0.75 0 0 1 1 1 1 1]]
    (is (= row (constructed/checked-row :test :image 3 row)))
    (doseq [[bad location] [[(conj row {}) "row 3"] [(assoc row 4 {}) "component 4"]]]
      (let [error (construction-error #(constructed/checked-row :test :image 3 bad))]
        (is (= :validation-failure (:dao.postgraphics/reason (ex-data error))))
        (is (re-find (re-pattern location) (ex-message error)))))))
