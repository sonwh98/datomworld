(ns dao.postgraphics.w3-oracle-test
  (:require [clojure.test :refer [deftest is]]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.binary :as b]
            [dao.postgraphics.raster :as raster]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.w3-integration-test :as integration]
            [dao.postgraphics.wgpu-renderer-test :as rt]
            [dao.postgraphics.path-test :as pt]))


(defn render-frame
  "CPU interpretation of the emitted bytecode and frozen Packed12F uploads.
   Returns top-down RGBA8 bytes, matching native readback storage."
  [frame]
  (let [[_ fx] (integration/encode (rt/ready-state) frame)
        uploads (into {} (for [e fx :when (contains? #{:wgpu/write-buffer :wgpu/write-texture} (:effect e))]
                           [(:res/id e) (:data-bytes e)]))
        textures (into {} (for [e fx :when (= :wgpu/create-texture (:effect e))]
                            [(:res/id e) (b/decode-descriptor :texture (:desc-bytes e))]))
        views (into {} (for [e fx :when (= :wgpu/create-texture-view (:effect e))]
                         [(:res/id e) (:texture-id e)]))
        pixels (bytes/alloc (* 64 64 4))
        put! (fn [x row r g blue a]
               (let [offset (* 4 (+ x (* row 64))) color [r g blue a]]
                 (doseq [i (range 4)]
                   (let [src (if (= i 3) a (* a (nth color i)))
                         dst (/ (bytes/get pixels (+ offset i)) 255.0)]
                     (bytes/set! pixels (+ offset i) (int (m/mfloor (+ 0.5 (* 255 (+ src (* dst (- 1 a))))))))))))]
    (reduce (fn [s r]
              (case (:op r)
                :begin-pass (do (when (= 1 (:color-load r))
                                  (let [c (mapv #(int (m/mfloor (+ 0.5 (* 255 (% r))))) [:clear-r :clear-g :clear-b :clear-a])]
                                    (dotimes [i (* 64 64)]
                                      (doseq [j (range 4)] (bytes/set! pixels (+ (* 4 i) j) (nth c j)))))) {})
                :pipeline (assoc s :texture nil)
                :texture (let [id (get views (:view-id r)) desc (get textures id)]
                           (assoc s :texture {:rgba (bytes/to-vector (get uploads id)) :width (:width desc) :height (:height desc)}))
                :scissor (assoc s :clips [(mapv r [:x :y :w :h])])
                :vertex (assoc s :buffer (get uploads (:buffer-id r)) :offset (:offset r))
                :draw (let [data (:buffer s)
                            start (+ (:offset s) (* 48 (:first-vertex r)))
                            vertices (mapv (fn [i] (mapv #(b/read-f32 data (+ start (* 48 i) (* 4 %))) (range 12)))
                                           (range (:vertex-count r)))]
                        (raster/render-2d! vertices (merge s {:viewport-w 64 :viewport-h 64 :put-pixel! put!})) s)
                s)) {} (:records (b/decode-commands (:cmd-bytes (last fx)))))
    pixels))


(def clear {:op/kind :frame/clear :color [0 0 0 0]})


(defn pixel
  [data x y]
  (raster/pixel-at-cartesian data 64 64 x y))


(defn alpha
  [data x y]
  (/ (nth (pixel data x y) 3) 255.0))


(defn near?
  [a b tolerance]
  (<= (m/mabs (- a b)) tolerance))


(defn path-op
  [points attrs]
  (merge {:op/kind :draw/path :segments (into [[:move-to (ffirst points) (second (first points))]]
                                              (concat (map #(into [:line-to] %) (rest points)) [[:close]]))} attrs))


(deftest bytecode-stroke-contract
  (let [butt (render-frame [clear {:op/kind :draw/path :segments [[:move-to 20 32] [:line-to 44 32]] :stroke [1 1 1 1] :stroke-width 8}])
        bevel (render-frame [clear {:op/kind :draw/path :segments [[:move-to 16 16] [:line-to 48 16] [:line-to 48 48]] :stroke [1 1 1 1] :stroke-width 10}])
        order (render-frame [clear (path-op [[16 16] [48 16] [48 48] [16 48]] {:fill [1 0 0 1] :stroke [0 0 1 1] :stroke-width 6})])
        thin (render-frame [clear {:op/kind :draw/path :segments [[:move-to 10 32] [:line-to 54 32]] :stroke [1 1 1 1] :stroke-width 0.5}])]
    (is (= [255 255 255 255] (pixel butt 32 32)))
    (is (= [0.0 0.0] [(alpha butt 17 32) (alpha butt 46 32)]))
    (is (= 0.0 (alpha bevel 52 12)))
    (is (= [255 0 0 255] (pixel order 32 32)))
    (is (= [0 0 255 255] (pixel order 16 32)))
    (doseq [y [31 32]] (is (near? 0.25 (alpha thin 32 y) (/ 2 255))))))


(deftest analytical-fringe-ground-truth
  (doseq [[d expected] [[-0.4 0.9] [-0.2 0.7] [0 0.5] [0.2 0.3] [0.4 0.1]]]
    (let [data (render-frame [clear {:op/kind :draw/fill-rect :rect [10 (+ 32.5 d) 45 20]}])]
      (is (near? expected (alpha data 32 32) (/ 1 255)))))
  (let [data (render-frame [clear (path-op [[10 32.5] [32 32.5] [32.5 32.5]
                                            [33 32.5] [60 32.5] [60 60] [10 60]]
                                           {:fill [1 1 1 1]})])]
    (is (near? 0.5 (alpha data 32 32) (/ 1 255))))
  (let [data (render-frame [clear {:op/kind :draw/fill-rect :rect [31.75 31.75 1.5 1.5]}])]
    (is (near? 1 (alpha data 32 32) (/ 1 255)))
    (doseq [[x y] [[32 31] [32 33] [31 32] [33 32]]]
      (is (near? 0.25 (alpha data x y) (/ 1 255))))
    (doseq [[x y] [[31 31] [31 33] [33 31] [33 33]]]
      (is (near? 0.0625 (alpha data x y) (/ 1 255))))
    (is (near? 2.25 (reduce + (for [x (range 31 34) y (range 31 34)] (alpha data x y))) (/ 3 255))))
  (let [data (render-frame [clear {:op/kind :draw/fill-circle :center [32.5 32.5] :radius 0.4}])]
    (is (near? (* m/PI 0.16) (alpha data 32 32) (/ 1 255))))
  (doseq [h [0.4 0.8] y0 [32.0 32.2 32.5]]
    (let [data (render-frame [clear {:op/kind :draw/fill-rect :rect [10 (- y0 (/ h 2)) 44 h]}])]
      (is (near? h (reduce + (for [y (range 30 35)] (alpha data 32 y))) (/ 2 255)))))
  (let [points [[4 27.5] [14 27.5] [14 32.3] [34 32.3] [34 27.5] [44 27.5]
                [44 37.5] [34 37.5] [34 32.7] [14 32.7] [14 37.5] [4 37.5]]
        data (render-frame [clear (path-op points {:fill [1 1 1 1]})])]
    (is (= [1.0 1.0] [(alpha data 9 32) (alpha data 39 32)]))
    (is (near? 0.4 (alpha data 24 32) (/ 1 255)))))


(deftest t45-subpixel-corner-ground-truth
  (doseq [dx [0.0 0.25 0.5] dy [0.0 0.25 0.5]]
    (let [points (mapv #(mapv + % [dx dy]) [[2.5 2.5] [12.5 2.5] [12.5 12.5]])
          data (render-frame [clear (path-op points {:fill [1 1 1 1]})])
          errors (for [x (range 1 15) y (range 1 15)]
                   (m/mabs (- (alpha data x y) (pt/polygon-area
                                                 (-> [[x y] [(inc x) y] [(inc x) (inc y)] [x (inc y)]]
                                                     (pt/clip-test-polygon [-1 0] (- (+ 2.5 dx)))
                                                     (pt/clip-test-polygon [1 0] (+ 12.5 dx))
                                                     (pt/clip-test-polygon [0 -1] (- (+ 2.5 dy)))
                                                     (pt/clip-test-polygon [-1 1] (- dy dx)))))))]
      (is (<= (apply max errors) (/ 12 255)))
      (is (<= (/ (reduce + errors) (count errors)) (/ 1 255)))
      (when (= 0.0 dx dy)
        (is (near? 0.125 (alpha data 2 2) (/ 1 255)))
        (is (near? 0.25 (alpha data 12 2) (/ 1 255)))
        (is (near? 0.5 (alpha data 3 3) (/ 1 255)))))))


(deftest bilinear-image-and-text-alignment
  (let [texture {:width 2 :height 2 :rgba [255 0 0 255 0 255 0 255 0 0 255 255 255 255 255 255]}]
    (is (= [0.5 0.5 0.5 1.0] (raster/sample-texture-2d texture 0.5 0.5)))
    (is (= [1.0 0.0 0.0 1.0] (raster/sample-texture-2d texture 0.25 0.25)))
    (is (= [1.0 0.0 0.0 1.0] (raster/sample-texture-2d texture -1 -1))))
  (let [data (render-frame [clear {:op/kind :draw/image :rect [20 20 10 10] :opacity 0.5 :image/source :image/placeholder}])]
    (is (= [128 128 128 128] (pixel data 25 25)))
    (is (= [0 0 0 0] (pixel data 10 10))))
  (let [bounds (for [align [:start :center :end]]
                 (let [data (render-frame [clear {:op/kind :draw/text :text "DAO" :position [32 32] :font-size 10 :align align}])
                       xs (for [x (range 64) y (range 64) :when (pos? (alpha data x y))] x)]
                   [(apply min xs) (apply max xs)]))
        [start center end] bounds]
    (is (= (mapv #(- % 9) start) center))
    (is (= (mapv #(- % 18) start) end))))


(deftest anisotropic-circle-keeps-screen-stroke-width
  (let [data (render-frame [clear {:op/kind :transform/push :scale [4 2]}
                            {:op/kind :draw/stroke-circle :center [8 16] :radius 6 :stroke-width 2}
                            {:op/kind :transform/pop}])
        horizontal (reduce + (for [x (range 53 60)] (alpha data x 32)))
        vertical (reduce + (for [y (range 41 48)] (alpha data 32 y)))]
    (is (near? 2.0 horizontal (/ 8 255)))
    (is (near? 2.0 vertical (/ 8 255)))
    (is (zero? (alpha data 32 32)))
    (is (zero? (alpha data 60 32)))))
