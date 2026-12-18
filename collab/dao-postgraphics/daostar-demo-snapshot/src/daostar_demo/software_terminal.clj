(ns daostar-demo.software-terminal
  "Software execution of the demo's fixed WGSL pipeline, driven by decoded
   positional commands. The oracle renders the unencoded sibling vertices."
  (:require [dao.postgraphics.raster :as oracle]
            [daostar-demo.scene :as scene :refer [require!]])
  (:import [java.awt.image BufferedImage]
           [java.nio ByteBuffer ByteOrder]
           [javax.imageio ImageIO]))


(defn- rgba8
  [channels]
  (mapv #(Math/round (* 255.0 (double %))) channels))


(defn- raster-target
  [clear]
  (object-array (repeat (* scene/width scene/height) (rgba8 clear))))


(defn- put-pixel!
  [target x y [r g b a]]
  (let [index (+ x (* y scene/width))
        dst (aget ^objects target index)
        src [(* r a) (* g a) (* b a) a]]
    (aset ^objects target index
          (rgba8 (mapv (fn [s d] (+ s (* (- 1.0 a) (/ d 255.0)))) src dst)))))


(defn- texel
  [{:keys [width height rgba pitch]} x y]
  (let [x (min (dec width) (max 0 x))
        y (min (dec height) (max 0 y))
        i (+ (* pitch y) (* 4 x))]
    (subvec rgba i (+ i 4))))


(defn- sample
  [{:keys [width height] :as texture} u v]
  (let [x (- (* u width) 0.5) y (- (* v height) 0.5)
        ix (long (Math/floor x)) iy (long (Math/floor y))
        fx (- x ix) fy (- y iy)
        mix (fn [t a b] (+ a (* t (- b a))))]
    (mapv (fn [a b c d] (/ (mix fy (mix fx a b) (mix fx c d)) 255.0))
          (texel texture ix iy) (texel texture (inc ix) iy)
          (texel texture ix (inc iy)) (texel texture (inc ix) (inc iy)))))


(defn- edge
  [[ax ay] [bx by] x y]
  (- (* (- bx ax) (- y ay)) (* (- by ay) (- x ax))))


(defn- inside-edge?
  [d [ax ay] [bx by]]
  (or (> d 1.0e-8)
      (and (<= (Math/abs (double d)) 1.0e-8)
           (or (< by ay) (and (= ay by) (> bx ax))))))


(defn- draw-triangle!
  [target texture [a b c]]
  (let [a (update a 1 #(- scene/height %))
        b (update b 1 #(- scene/height %))
        c (update c 1 #(- scene/height %))
        [b c] (if (neg? (edge a b (c 0) (c 1))) [c b] [b c])
        area (edge a b (c 0) (c 1))]
    (when (pos? area)
      (let [xmin (max 0 (long (Math/floor (min (a 0) (b 0) (c 0)))))
            ymin (max 0 (long (Math/floor (min (a 1) (b 1) (c 1)))))
            xmax (min scene/width (long (Math/ceil (max (a 0) (b 0) (c 0)))))
            ymax (min scene/height (long (Math/ceil (max (a 1) (b 1) (c 1)))))]
        (doseq [y (range ymin ymax) x (range xmin xmax)
                :let [px (+ x 0.5) py (+ y 0.5)
                      wa (edge b c px py) wb (edge c a px py) wc (edge a b px py)]
                :when (and (inside-edge? wa b c) (inside-edge? wb c a) (inside-edge? wc a b))]
          (let [interpolate (fn [i] (/ (+ (* wa (a i)) (* wb (b i)) (* wc (c i))) area))
                tex (sample texture (interpolate 3) (interpolate 4))
                color (mapv (fn [i v] (* v (max 0.0 (min 1.0 (interpolate i))))) [8 9 10 11] tex)]
            (put-pixel! target x y color)))))))


(defn- unpack-vertices
  [data first-vertex count]
  (let [input (doto (ByteBuffer/wrap (byte-array (map unchecked-byte data)))
                (.order ByteOrder/LITTLE_ENDIAN)
                (.position (* 48 first-vertex)))]
    (mapv (fn [_] (mapv (fn [_] (double (.getFloat input))) (range 12))) (range count))))


(defn execute
  [batch shader-digest]
  (let [defs (into {} (map (juxt second identity)) (:definitions batch))
        passes (into {} (map (juxt second identity)) (:passes batch))]
    (reduce
      (fn [{:keys [blobs buffers textures target vertex group pipeline] :as state} [op a b c d :as cmd]]
        (case op
          :write-buffer (-> state (assoc-in [:buffers a] (first blobs)) (update :blobs next))
          :write-texture (let [[_ _ _ _ _ _ _ w h _ pitch] cmd]
                           (-> state
                               (assoc-in [:textures a] {:width w :height h :pitch pitch :rgba (first blobs)})
                               (update :blobs next)))
          :begin-render-pass
          (let [[_ _ [[[_ view] load store clear]]] (passes a)
                source (get-in defs [view 2])]
            (require! (= [:clear :store] [load store]) "Unsupported pass load/store" {:pass a})
            (cond-> (dissoc state :vertex :group :pipeline)
              source (assoc :target (raster-target clear))
              source (assoc :source source)))
          :set-pipeline
          (let [definition (defs a)
                shader (defs (nth definition 4))]
            (require! (= shader-digest (nth shader 2)) "Unexpected decoded shader" {:pipeline a})
            (assoc state :pipeline a))
          :set-bind-group (assoc state :group b)
          :set-vertex-buffer (do (require! (= [0 0] c) "Unexpected vertex offset" {:command cmd})
                                 (assoc state :vertex b))
          :draw (let [view (get-in defs [group 3 0 2])
                      texture (get textures (get-in defs [view 2]))]
                  (require! (and pipeline texture target (= 1 b) (= 0 d) (zero? (mod a 3)))
                            "Unsupported fixture draw" {:command cmd})
                  (doseq [triangle (partition 3 (unpack-vertices (get buffers vertex) c a))]
                    (draw-triangle! target texture triangle))
                  state)
          (:end-pass :submit :present) state
          (throw (ex-info "Unsupported fixture command" {:command cmd}))))
      {:blobs (seq (:blobs batch))}
      (:commands batch))))


(defn readback
  [{:keys [source target]} [_ expected _ mip layer x y w h format stride]]
  (require! (= [source 0 0 0 0 scene/width scene/height :rgba8unorm]
               [expected mip layer x y w h format]) "Unexpected readback request" {:source expected})
  (vec (mapcat (fn [row] (concat (mapcat identity row) (repeat (- stride (* w 4)) 0)))
               (partition w target))))


(def ^:private points
  [[:outside 0 47] [:rounded-corner 2 2] [:card 4 23] [:image 42 33]])


(defn compare-oracle!
  [segments pixels stride]
  (let [target (raster-target scene/clear)]
    (doseq [{:keys [asset vertices]} segments]
      (oracle/render-2d! vertices {:viewport-w scene/width :viewport-h scene/height
                                   :texture (get @scene/textures asset)
                                   :put-pixel! (fn [x y r g b a] (put-pixel! target x y [r g b a]))}))
    (let [[gx gy] (apply max-key (fn [[x y]] (first (aget ^objects target (+ x (* y scene/width)))))
                         (for [y (range 8 29) x (range 8 59)] [x y]))
          _ (require! (> (first (aget ^objects target (+ gx (* gy scene/width)))) 140)
                      "Glyph probe must hit visible ink" {:xy [gx gy]})
          probes (mapv (fn [[label x y]]
                         (let [offset (+ (* y stride) (* 4 x))
                               readback (subvec pixels offset (+ offset 4))
                               expected (aget ^objects target (+ x (* y scene/width)))]
                           {:probe label :xy [x y] :readback readback :oracle expected
                            :max-channel-error (apply max (map #(Math/abs (long (- %1 %2))) readback expected))}))
                       (conj points [:glyph gx gy]))]
      (require! (every? #(<= (:max-channel-error %) 2) probes) "Readback exceeds 2/255" {:probes probes})
      probes)))


(defn write-png!
  [file pixels stride]
  (let [image (BufferedImage. scene/width scene/height BufferedImage/TYPE_INT_ARGB)]
    (doseq [y (range scene/height) x (range scene/width)
            :let [i (+ (* y stride) (* x 4))
                  [r g b a] (subvec pixels i (+ i 4))]]
      (.setRGB image x y (unchecked-int (+ (bit-shift-left a 24) (bit-shift-left r 16) (bit-shift-left g 8) b))))
    (require! (ImageIO/write image "png" file) "No PNG encoder available" {})))
