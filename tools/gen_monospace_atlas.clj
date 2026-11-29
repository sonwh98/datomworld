(ns gen-monospace-atlas
  "Build-time only: geometric 5×7 stroke contours, sampled on the exact
   16×16 pixel lattice, quantized floor(255*f+0.5), then packed (256*count + value) RLE.
   No host font installation, rasterizer, locale, or network dependency.
   Run: clojure -M:jolt tools/gen_monospace_atlas.clj [--check]."
  (:require [clojure.string :as str]))


;; Rows are five-bit geometric stroke masks, in ASCII order U+0020..007E.
;; These are deliberately small, hand-authored reference glyphs, not data
;; extracted from a platform font. Rectangular contours have fractional edges
;; so the supersampled atlas contains genuine quantized partial coverage.
(def rows
  ["00 00 00 00 00 00 00" ; space
   "04 04 04 04 04 00 04" "0a 0a 0a 00 00 00 00"
   "0a 1f 0a 0a 1f 0a 00" "04 0f 14 0e 05 1e 04"
   "19 1a 02 04 08 0b 13" "0c 12 14 08 15 12 0d"
   "04 04 08 00 00 00 00" "02 04 08 08 08 04 02"
   "08 04 02 02 02 04 08" "00 04 15 0e 15 04 00"
   "00 04 04 1f 04 04 00" "00 00 00 00 04 04 08"
   "00 00 00 1f 00 00 00" "00 00 00 00 00 04 04"
   "01 02 02 04 08 08 10" "0e 11 13 15 19 11 0e"
   "04 0c 04 04 04 04 0e" "0e 11 01 02 04 08 1f"
   "1e 01 01 0e 01 01 1e" "02 06 0a 12 1f 02 02"
   "1f 10 10 1e 01 01 1e" "06 08 10 1e 11 11 0e"
   "1f 01 02 04 08 08 08" "0e 11 11 0e 11 11 0e"
   "0e 11 11 0f 01 02 0c" "00 04 04 00 04 04 00"
   "00 04 04 00 04 04 08" "02 04 08 10 08 04 02"
   "00 00 1f 00 1f 00 00" "08 04 02 01 02 04 08"
   "0e 11 01 02 04 00 04" "0e 11 17 15 17 10 0e"
   "0e 11 11 1f 11 11 11" "1e 11 11 1e 11 11 1e"
   "0e 11 10 10 10 11 0e" "1e 11 11 11 11 11 1e"
   "1f 10 10 1e 10 10 1f" "1f 10 10 1e 10 10 10"
   "0e 11 10 17 11 11 0f" "11 11 11 1f 11 11 11"
   "0e 04 04 04 04 04 0e" "07 02 02 02 02 12 0c"
   "11 12 14 18 14 12 11" "10 10 10 10 10 10 1f"
   "11 1b 15 15 11 11 11" "11 19 15 13 11 11 11"
   "0e 11 11 11 11 11 0e" "1e 11 11 1e 10 10 10"
   "0e 11 11 11 15 12 0d" "1e 11 11 1e 14 12 11"
   "0f 10 10 0e 01 01 1e" "1f 04 04 04 04 04 04"
   "11 11 11 11 11 11 0e" "11 11 11 11 11 0a 04"
   "11 11 11 15 15 15 0a" "11 11 0a 04 0a 11 11"
   "11 11 0a 04 04 04 04" "1f 01 02 04 08 10 1f"
   "0e 08 08 08 08 08 0e" "10 08 08 04 02 02 01"
   "0e 02 02 02 02 02 0e" "04 0a 11 00 00 00 00"
   "00 00 00 00 00 00 1f" "08 04 02 00 00 00 00"
   "00 00 0e 01 0f 11 0f" "10 10 1e 11 11 11 1e"
   "00 00 0e 10 10 11 0e" "01 01 0f 11 11 11 0f"
   "00 00 0e 11 1f 10 0e" "06 09 08 1c 08 08 08"
   "00 00 0f 11 0f 01 0e" "10 10 1e 11 11 11 11"
   "04 00 0c 04 04 04 0e" "02 00 06 02 02 12 0c"
   "10 10 12 14 18 14 12" "0c 04 04 04 04 04 0e"
   "00 00 1a 15 15 11 11" "00 00 1e 11 11 11 11"
   "00 00 0e 11 11 11 0e" "00 00 1e 11 1e 10 10"
   "00 00 0f 11 0f 01 01" "00 00 16 19 10 10 10"
   "00 00 0f 10 0e 01 1e" "08 08 1c 08 08 09 06"
   "00 00 11 11 11 13 0d" "00 00 11 11 11 0a 04"
   "00 00 11 11 15 15 0a" "00 00 11 0a 04 0a 11"
   "00 00 11 11 0f 01 0e" "00 00 1f 02 04 08 1f"
   "02 04 04 08 04 04 02" "04 04 04 04 04 04 04"
   "08 04 04 02 04 04 08" "00 00 08 15 02 00 00"])


(defn contours
  [slot]
  (if (= slot 95)
    ;; Tofu: rectangular missing-glyph frame with an interior question mark.
    (into [[0.5 0.5 11.5 1.5] [0.5 18.5 11.5 19.5]
           [0.5 1.5 1.5 18.5] [10.5 1.5 11.5 18.5]]
          [[4 4 8 5.5] [7 5.5 8.5 8] [5.5 8 8 9.5]
           [5 9.5 6.5 12] [5 14 6.5 15.5]])
    (let [mask (mapv #(Long/parseLong % 16) (str/split (nth rows slot) #" "))]
      (vec (mapcat (fn [y]
                     (let [runs (partition-by #(bit-test (nth mask y) (- 4 %)) (range 5))]
                       (for [run runs :when (bit-test (nth mask y) (- 4 (first run)))
                             :let [left (+ 1.0 (* (first run) 2.0)) top (+ 2.0 (* y 2.0))]]
                         [left top (+ left (* 2.0 (count run)) -0.25) (+ top 2.0)])))
                   (range 7))))))


(defn sample-count
  [pixel lo hi]
  (count (filter #(<= lo (+ pixel (/ (+ % 0.5) 16.0)) (Math/nextDown (double hi))) (range 16))))


(defn coverage
  [contours x y]
  ;; Contours are disjoint rectangles: multiplying exact per-axis sample
  ;; counts equals testing every one of the 256 sample points in their union.
  (let [n (reduce + (map (fn [[x0 y0 x1 y1]] (* (sample-count x x0 x1) (sample-count y y0 y1))) contours))]
    (long (Math/floor (+ 0.5 (* 255.0 (/ n 256.0)))))))


(let [path "src/cljc/dao/postgraphics/font.cljc"
      _ (assert (= 95 (count rows)))
      values (vec (mapcat (fn [slot]
                            (let [cs (contours slot)]
                              (for [y (range 20) x (range 12)] (coverage cs x y)))) (range 96)))
      rle (mapv (fn [run] [(count run) (first run)]) (partition-by identity values))
      literal (str "(def ^:private atlas-rle\n  [" (str/join "\n   " (map #(str/join " " (map pr-str %)) (partition-all 16 (map (fn [[n c]] (+ (* n 256) c)) rle)))) "])")
      source (slurp path)
      generated (str/replace source #"(?s)\(def \^:private atlas-rle.*?\n;; END GENERATED RLE" (str literal "\n\n\n;; END GENERATED RLE"))]
  (if (= ["--check"] *command-line-args*)
    (do (assert (= source generated) "Atlas RLE differs: regenerate") (println "atlas reproducible: 96 glyphs," (count values) "coverage bytes," (count rle) "runs"))
    (do (spit path generated) (println "atlas generated: 96 glyphs," (count values) "coverage bytes," (count rle) "runs"))))
