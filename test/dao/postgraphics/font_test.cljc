(ns dao.postgraphics.font-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.text :as text] [dao.host.bytes :as bytes]
            [dao.postgraphics.font :as font]))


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
