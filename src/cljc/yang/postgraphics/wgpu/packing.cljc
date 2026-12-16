(ns yang.postgraphics.wgpu.packing
  "The GPU data contract: turns a canonical lowered draw into the uniform and
   buffer layouts both GPU backends upload (web/gpu WGSL + flutter/gpu GLSL).
   The byte layout lives here once; each platform owns the destination typed
   array and injects a put! writer, mirroring the rasterizer's pixel sinks.
   Lighting uniforms reproduce raster/blinn-phong, so the shaders match the CPU."
  (:require [yang.postgraphics.wgpu.scene :as math]))


(defn- observed
  [value]
  (str (pr-str value) " (type " #?(:cljd (.-runtimeType value) :default (type value)) ")"))


(defn checked-row
  "Validate a completed Packed12F row before it is consumed."
  [producer op row-index row]
  (when-not (and (vector? row) (= 12 (count row)))
    (math/reject!
      (str "producer " producer " op " op " row " row-index
           " expected vector of 12 finite numbers, observed " (observed row))))
  (doseq [i (range 12)]
    (let [value (nth row i)]
      (when-not (math/finite-number? value)
        (math/reject!
          (str "producer " producer " op " op " row " row-index " component " i
               " expected finite number, observed " (observed value))))))
  row)


;; ---------------------------------------------------------------------------
;; Uniform packing (shared by web/gpu WGSL + flutter/gpu GLSL)
;; ---------------------------------------------------------------------------
;;
;; Both GPU backends light their shaders identically to raster/blinn-phong, so
;; the uniform byte layout lives here once.  Two blocks:
;;   packed-vertex-uniforms  → mvp, model, modelInv (the vertex stage)
;;   packed-lighting-block   → camera, material, lights (the fragment stage)
;; WGSL packs both into one struct; Impeller binds them as two stage buffers.

(def max-packed-lights
  "Fixed shader light-array capacity for WebGPU and Flutter. Host submission
   refuses lit meshes above this limit. Native layout 2 uses a device limit."
  8)


(defn- light-kind-code
  "Float discriminator the shaders branch on: 0 ambient, 1 directional, 2 point."
  [kind]
  (case kind
    :directional 1.0
    :point 2.0
    0.0))


(defn packed-vertex-uniforms
  "48 doubles for the vertex stage: mvp(16) ++ model(16) ++ modelInv(16).
   modelInv = mat4-invert(model) so the shader builds the inverse-transpose
   normal matrix, matching raster/prepare-vertex exactly."
  [draw]
  (let [model (:model-m draw)]
    (-> (mapv double (:mvp draw))
        (into (map double model))
        (into (map double (math/mat4-invert model))))))


(defn packed-lighting-block
  "Encode fragment lighting for the fixed uniform array or a storage slice.
   The storage caller supplies the logical limit and physical slot count.
   Layout:
     [cx cy cz lightCount   KsR KsG KsB shininess   KeR KeG KeB lightingEnabled
      <physical-count × 12>]
   each light slot: [cR cG cB intensity  vX vY vZ range  kind 0 0 0]
   (v = direction for directional, position for point).  Emissive (Ke) and the
   per-vertex colour stay sRGB-encoded; the shader linearises them, just as
   raster/shade-mesh-fragment does on the CPU."
  ([draw]
   (packed-lighting-block draw max-packed-lights max-packed-lights))
  ([draw logical-limit physical-count]
   (let [op (:op draw)
         [cx cy cz] (or (:camera-pos draw) [0.0 0.0 0.0])
         lights (vec (:lights draw))
         n (min (count lights) logical-limit)
         [ksr ksg ksb] (get op :material/specular [0.0 0.0 0.0])
         shininess (double (get op :material/shininess 32.0))
         [ker keg keb] (get op :material/emissive [0.0 0.0 0.0])
         lit (if (:lighting-enabled draw) 1.0 0.0)
         head [(double cx) (double cy) (double cz) (double n) (double ksr)
               (double ksg) (double ksb) shininess (double ker) (double keg)
               (double keb) lit]]
     (reduce (fn [acc i]
               (if (< i n)
                 (let [l (nth lights i)
                       [lr lg lb] (:color l)
                       intensity (double (get l :intensity 1.0))
                       kind (:kind l)
                       [vx vy vz range]
                       (case kind
                         :directional (let [[dx dy dz] (:direction l)]
                                        [dx dy dz 0.0])
                         :point (let [[px py pz] (:position l)]
                                  [px py pz (double (get l :range 100.0))])
                         [0.0 0.0 0.0 0.0])]
                   (conj acc
                         (double lr)
                         (double lg)
                         (double lb)
                         intensity
                         (double vx)
                         (double vy)
                         (double vz)
                         (double range)
                         (light-kind-code kind)
                         0.0
                         0.0
                         0.0))
                 (conj acc 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0 0.0)))
             head
             (range physical-count)))))


;; ---------------------------------------------------------------------------
;; Buffer packing (shared layout, platform-owned typed arrays)
;; ---------------------------------------------------------------------------
;;
;; The interleaved vertex layout, index flattening, line-draw collapse, and
;; clear-colour scan are identical across both GPU backends.  They differ only
;; in the destination typed array (js/Float32Array vs Dart Float32List), so the
;; layout logic lives here and the platform injects a put! writer, mirroring
;; the
;; rasterizer's put-pixel!/depth-set! sinks.

(defn pack-vertex-floats!
  "Writes op's interleaved (pos.xyz uv.xy normal.xyz color.rgba) vertex floats —
   12 per vertex, attributes resolved through math/vertex-attrs — into a
   platform typed array via (put! flat-index value).  Returns the float count."
  [op put!]
  (let [verts (:vertices op)
        n (count verts)]
    (dotimes [i n]
      (let [v (nth verts i)
            attrs (math/vertex-attrs op i)
            uv (nth attrs 0)
            nrm (nth attrs 1)
            col (nth attrs 3)
            row (checked-row :packing/pack-vertex-floats! (:op/kind op) i
                             (into [] cat [v uv nrm col]))
            o (* i 12)]
        (dotimes [j 12]
          (put! (+ o j) (double (nth row j))))))
    (* n 12)))


(defn pack-indices!
  "Writes a sequence of index tuples (triangles [a b c] or edges [a b]) into a
   platform typed array via (put! flat-index value), flattened in order.  Any
   tuple arity is handled.  Returns the index count written."
  [tuples put!]
  (loop [i 0
         ts (seq tuples)]
    (if ts
      (let [t (first ts)
            c (count t)]
        (dotimes [j c] (put! (+ i j) (int (nth t j))))
        (recur (+ i c) (next ts)))
      i)))


(defn unlit-line-draw
  "Collapse a lowered line draw into the unlit, single-colour form both GPU
   backends submit: lighting forced off, and the op flattened so every vertex
   takes the op's :color via :fill (no per-vertex normals/uvs/colours)."
  [draw]
  (let [op (:op draw)]
    (assoc draw
           :lighting-enabled false
           :op (assoc op
                      :fill (get op :color [1.0 1.0 1.0 1.0])
                      :colors nil
                      :normals nil
                      :uvs nil))))


(defn clear-color
  "First default-target segment clear, or opaque black."
  [lowered]
  (or (some (fn [pass]
              (when (and (= :default (:target pass))
                         (= :clear (get-in pass [:color :load])))
                (get-in pass [:color :clear-value] [0.0 0.0 0.0 1.0])))
            (:passes lowered))
      [0.0 0.0 0.0 1.0]))


(defn index-upload
  "Flat little-endian indices. Padding belongs to the transfer only."
  [indices]
  (when (seq indices)
    (when-not (every? #(and (integer? %) (<= 0 % 4294967295)) indices)
      (math/reject! "Invalid vertex index"))
    (let [short? (< (reduce max indices) 65536)
          divisors (if short? [1 256] [1 256 65536 16777216])
          data (into [] (mapcat (fn [i] (map #(mod (quot i %) 256) divisors))) indices)]
      {:format (if short? :uint16 :uint32) :count (count indices)
       :bytes (into data (repeat (mod (- (count data)) 4) 0))})))
