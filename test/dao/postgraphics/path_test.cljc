(ns dao.postgraphics.path-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.postgraphics.path :as p]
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
