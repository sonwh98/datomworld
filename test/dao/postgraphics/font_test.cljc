(ns dao.postgraphics.font-test
  (:require [clojure.test :refer [deftest is testing]]
            [dao.host.text :as text] [dao.host.bytes :as bytes]
            [dao.postgraphics.font :as font]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.validation :as validation]))


(deftest scalar-advances-and-fallback
  (let [s (str "A" (text/units->string [0xD83D 0xDE80]) "B")]
    (doseq [family [nil "monospace" "serif" "unknown"]]
      (is (= 36.0 (font/measure-text-advance s 20.0 family)))
      (is (= 12.0 (font/glyph-advance-texels 0x1f680 family)))))
  (is (= 0.0 (font/measure-text-advance "" 20 nil)))
  (is (= 24.0 (font/line-height 20)))
  (is (= [0 94 95 95] (mapv font/codepoint->slot [32 126 0 0x1f680]))))


(deftest baseline-alignment-and-space-elision
  (doseq [[align x] [[:start 64] [:center 46] [:end 28]]]
    (let [vs (font/text-quad-vertices {:text "DAO" :position [64 64] :align align
                                       :font-size 20 :color [1 0 0 0.5]})]
      (is (= 18 (count vs)))
      (is (= (double x) (ffirst vs)))
      (is (= 60.0 (second (first vs))))
      (is (= 80.0 (apply max (map second vs))))
      (is (every? #(= [1 0 0 0.5] (subvec % 8 12)) vs))))
  (is (empty? (font/text-quad-vertices {:text "   " :position [0 0] :font-size 20})))
  (is (= 6 (count (font/text-quad-vertices {:text (text/units->string [0xD83D 0xDE80])
                                            :position [0 0] :font-size 20})))))


(deftest embedded-atlas-contract
  (let [atlas (font/atlas-rgba-bytes)
        alpha (fn [x y] (bytes/get atlas (+ 3 (* 4 (+ x (* y 256))))))]
    (is (= 262144 (bytes/length atlas)))
    (is (identical? atlas (font/atlas-rgba-bytes)))
    (is (every? zero? (for [x (range 16) y (range 32)] (alpha x y))))
    (is (every? zero? (for [x (range 256) y (range 192 256)] (alpha x y))))
    (doseq [slot (range 1 96)]
      (let [x (* 16 (mod slot 16)) y (* 32 (quot slot 16))]
        (is (some pos? (for [i (range 2 14) j (range 2 22)] (alpha (+ x i) (+ y j)))))
        (is (every? zero? (for [i [0 1 14 15] j (range 32)] (alpha (+ x i) (+ y j)))))))
    (is (some #(< 0 % 255) (for [x (range 256) y (range 192)] (alpha x y))))))


(deftest transform-only-the-anchor
  (let [vs (font/text-quad-vertices {:text "A" :position [2 3] :font-size 20
                                     :model-m [0 2.5 0 0 -2.5 0 0 0 0 0 1 0 10 20 0 1]})]
    (is (= 12.0 (- (apply max (map first vs)) (apply min (map first vs)))))
    (is (= 20.0 (- (apply max (map second vs)) (apply min (map second vs)))))
    (is (= 2.5 (ffirst vs)))
    (is (= 21.0 (second (first vs))))))


(defn- approx-num=
  [a b tol]
  (<= (m/mabs (- (double a) (double b))) tol))


(defn- make-test-msdf-atlas
  [{:keys [atlas-id generation pad-px px-range em-size width height]
    :or {atlas-id :test/msdf generation 1 pad-px 4.0 px-range 8.0 em-size 20.0 width 256 height 256}}]
  {:atlas/id atlas-id
   :atlas/generation generation
   :atlas/kind :msdf
   :atlas/width width
   :atlas/height height
   :atlas/px-range px-range
   :atlas/em-size em-size
   :atlas/line-height (* 1.2 em-size)
   :atlas/pad-px pad-px
   :atlas/texture {:width width :height height
                   :rgba (bytes/from-vector (vec (repeat (* 4 width height) 255)))}
   :atlas/fallback 0xFFFD
   :atlas/glyphs {0x41 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                        :u0 (/ 16.0 width) :v0 (/ 16.0 height)
                        :u1 (/ 40.0 width) :v1 (/ 56.0 height)}
                  0x42 {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                        :u0 (/ 64.0 width) :v0 (/ 16.0 height)
                        :u1 (/ 88.0 width) :v1 (/ 56.0 height)}
                  0x20 {:advance 12.0 :bearing-x 0.0 :bearing-y 0.0 :qw 0.0 :qh 0.0
                        :u0 0.0 :v0 0.0 :u1 0.0 :v1 0.0}
                  0x00E9 {:advance 14.0 :bearing-x 1.0 :bearing-y 16.0 :qw 14.0 :qh 20.0
                          :u0 (/ 112.0 width) :v0 (/ 16.0 height)
                          :u1 (/ 140.0 width) :v1 (/ 56.0 height)}
                  0xFFFD {:advance 10.0 :bearing-x 0.0 :bearing-y 16.0 :qw 10.0 :qh 20.0
                          :u0 (/ 160.0 width) :v0 (/ 16.0 height)
                          :u1 (/ 180.0 width) :v1 (/ 56.0 height)}}})


(deftest atlas-ascent-must-be-finite
  (let [atlas (make-test-msdf-atlas {})]
    (doseq [ascent ["bad" ##NaN]]
      (is (thrown-with-msg? #?(:cljd Object :cljs js/Error :jolt Exception :clj clojure.lang.ExceptionInfo)
                            #":atlas/ascent"
            (validation/check-font-atlas! (assoc atlas :atlas/ascent ascent)))))))


(deftest unified-atlas-snapshot-and-unicode-measurement
  (testing "Embedded default-atlas matches pre-Phase-4 alpha pipeline & measures identically"
    (let [def-a (font/default-atlas)]
      (is (= :default/ascii-alpha (:atlas/id def-a)))
      (is (= :alpha (:atlas/kind def-a)))
      (is (= {:width 36.0 :height 24.0 :baseline 16.0}
             (font/measure-text {:text "DAO" :font-size 20.0})))
      (is (= (font/text-quad-vertices {:text "DAO" :position [10 20] :font-size 20.0})
             (font/text-quad-vertices {:text "DAO" :position [10 20] :font-size 20.0 :font/atlas def-a})))))
  (testing "Custom MSDF snapshot supports non-ASCII Unicode scalars and fallback"
    (let [msdf (make-test-msdf-atlas {})
          m (font/measure-text (str "A" (text/units->string [0x00E9 0x4E2D])) 20.0 msdf)]
      (is (approx-num= (+ 12.0 14.0 10.0) (:width m) 1.0e-6))
      (is (approx-num= 24.0 (:height m) 1.0e-6)))))


(deftest msdf-halo-quantization-zero-area-shear-and-curved-runs
  (testing "Zero-area glyph advances cursor with 0 emitted vertices and no division by zero"
    (let [msdf (make-test-msdf-atlas {})
          layout (font/layout-text-runs {:text "A B" :position [0 0] :font-size 20.0
                                         :font/atlas msdf :halo-width 1.5})
          vs (:vertices layout)]
      (is (= 12 (count vs)) "Space glyph skipped while 'A' and 'B' emit 6 vertices each")
      (is (= 2 (count (:per-glyph-halo-expansions layout))))
      (is (> (ffirst (drop 6 vs)) 20.0) "'B' starts after both 'A' and 12-unit space")))
  (testing "Unresolved glyphs do not stop the run or advance the pen"
    (let [opts {:text "AB" :position [0 0] :font-size 20.0
                :font/atlas (update (dissoc (make-test-msdf-atlas {}) :atlas/fallback) :atlas/glyphs dissoc 0xFFFD 0x3F)}]
      (is (= (:vertices (font/layout-text-runs opts))
             (:vertices (font/layout-text-runs (assoc opts :text "A!B")))))))
  (testing "Decimal cent boundaries survive binary rounding without rounding up"
    (let [opts {:text "A" :position [0 0] :font-size 20.0
                :font/atlas (make-test-msdf-atlas {})}]
      (doseq [[requested expected] [[0.29 0.29] [0.2899999999999999 0.28]]]
        (let [layout (font/layout-text-runs (assoc opts :halo-width requested))]
          (is (= [expected] (mapv :effective-halo-px (:runs layout))))))))
  (testing "0.006 px halo-width floors to q_g = 0.00 px with zero quad or UV expansion"
    (let [msdf (make-test-msdf-atlas {})
          baseline (font/layout-text-runs {:text "A" :position [10 20] :font-size 20.0
                                           :font/atlas msdf :halo-width 0.0})
          below-q (font/layout-text-runs {:text "A" :position [10 20] :font-size 20.0
                                          :font/atlas msdf :halo-width 0.006})
          above-q (font/layout-text-runs {:text "A" :position [10 20] :font-size 20.0
                                          :font/atlas msdf :halo-width 0.015})]
      (is (= [0.0 0.0 0.0] (first (:per-glyph-halo-expansions below-q))))
      (is (= (:vertices baseline) (:vertices below-q)))
      (is (= [0.0] (mapv :effective-halo-px (:runs below-q))))
      (is (approx-num= 0.01 (nth (first (:per-glyph-halo-expansions above-q)) 2) 1.0e-9))
      (is (> (nth (first (:per-glyph-halo-expansions above-q)) 0) 0.0))))
  (testing "Sheared glyph under :glyphs-transform? clamps perpendicular sx_g = det / hypot(a01, a11)"
    (let [msdf (make-test-msdf-atlas {:pad-px 1.0 :px-range 2.0})
          ;; Horizontal shear m01=3.0 keeps sy_g=1.0 while reducing perpendicular sx_g = 1/sqrt(10).
          shear-m [1.0 0.0 0.0 0.0  3.0 1.0 0.0 0.0  0.0 0.0 1.0 0.0  0.0 0.0 0.0 1.0]
          ;; Glyph A: local_qw=12, du*256=24 -> tx_per_local=2, px_per_tx_x = sx_g / 2 = 1/(2*sqrt(10)) ~ 0.1581.
          ;; With max_halo_texels = min(1.0, 1.0) = 1.0, max_halo_px_g ~ 0.1581 -> q_g = 0.15 px.
          layout (font/layout-text-runs {:text "A" :position [0 0] :font-size 20.0
                                         :font/atlas msdf :halo-width 5.0
                                         :glyphs-transform? true :model-m shear-m})
          [htx hty qg] (first (:per-glyph-halo-expansions layout))]
      (is (approx-num= 0.15 qg 1.0e-9))
      (is (<= htx 1.000001) "Never exceeds max_halo_texels")
      (is (approx-num= (* qg 2.0 (m/msqrt 10.0)) htx 1.0e-4))
      (is (approx-num= (* qg 2.0) hty 1.0e-4))))
  (testing "Curved multi-glyph :path under nonuniform scale partitions runs by equal q_g and clips ends"
    (let [msdf (make-test-msdf-atlas {:pad-px 2.0 :px-range 4.0})
          ;; Nonuniform scale (1.0 in X, 4.0 in Y):
          ;; Segment 1 horizontal (theta=0): sx_g=1, sy_g=4 -> px_per_tx_x=0.5, min=0.5 -> max_halo_px=1.0 -> q_g=1.0.
          ;; Segment 2 vertical (theta=pi/2): rotated glyph local X points along world Y (scale 4) while
          ;; local Y points along world -X (scale 1) -> sx_g=4, sy_g=1 -> px_per_tx_y=0.5, min=0.5 -> same!
          ;; Choose aspect ratio where glyph has tx_per_local != ty_per_local (width 24 tex / 12, height 80 tex / 20 -> 2 vs 4).
          aniso-msdf (assoc-in msdf [:atlas/glyphs 0x41]
                               {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                                :u0 (/ 16.0 256.0) :v0 (/ 16.0 256.0)
                                :u1 (/ 40.0 256.0) :v1 (/ 96.0 256.0)})
          aniso-msdf (assoc-in aniso-msdf [:atlas/glyphs 0x42]
                               {:advance 12.0 :bearing-x 0.0 :bearing-y 16.0 :qw 12.0 :qh 20.0
                                :u0 (/ 64.0 256.0) :v0 (/ 16.0 256.0)
                                :u1 (/ 88.0 256.0) :v1 (/ 96.0 256.0)})
          scale-m [1.0 0.0 0.0 0.0  0.0 4.0 0.0 0.0  0.0 0.0 1.0 0.0  0.0 0.0 0.0 1.0]
          ;; Path: [0 0] -> [0 0] (zero-length skipped) -> [24 0] (2 glyphs horizontal) -> [24 30] (3rd glyph vertical)
          ;; Notice total-len = 54, so 5 glyphs (60 units) clips the 5th glyph!
          layout (font/layout-text-runs {:text "AABAA"
                                         :position [0 0]
                                         :font-size 20.0
                                         :font/atlas aniso-msdf
                                         :halo-width 0.8
                                         :path [[0 0] [0 0] [24 0] [24 30]]
                                         :glyphs-transform? true
                                         :model-m scale-m})
          runs (:runs layout)]
      ;; Glyphs 0,1 on horiz segment: px_per_tx_x = 1/2 = 0.5, px_per_tx_y = 4/4 = 1.0 -> min = 0.5 -> max_halo_px = 2 * 0.5 = 1.0 >= 0.8 -> q_g = 0.8!
      ;; Glyphs 2,3 on vert segment: sx_g = 4, sy_g = 1 -> px_per_tx_x = 4/2 = 2.0, px_per_tx_y = 1/4 = 0.25 -> max_halo_px = 2 * 0.25 = 0.5 < 0.8 -> q_g = 0.5!
      ;; Glyph 4 anchor_s = 54.0? Wait: 4th glyph ends at 48, 5th glyph anchor_s = 54.0 (<= 54), so add 6th or check len 42 -> clips!
      (is (= 2 (count runs)))
      (is (= [0.8 0.5] (mapv :effective-halo-px runs)))
      (is (= [0 12] (mapv :first-vertex runs)))
      (is (= [12 18] (mapv :vertex-count runs))))
    (let [clipped (font/layout-text-runs {:text "AAA" :position [0 0] :font-size 20.0
                                          :font/atlas (make-test-msdf-atlas {})
                                          :path [[0 0] [20 0]]})]
      (is (= 12 (count (:vertices clipped))) "3rd glyph centered at s=30 > total-len 20 is clipped"))
    (let [deg-zero (font/layout-text-runs {:text "A" :position [10 20] :font-size 20.0
                                           :path [[50 50] [50 50] [50 50]]})
          horiz (font/layout-text-runs {:text "A" :position [10 20] :font-size 20.0})]
      (is (= (:vertices horiz) (:vertices deg-zero))
          "Zero-length :path falls back cleanly to horizontal layout at anchor"))))
