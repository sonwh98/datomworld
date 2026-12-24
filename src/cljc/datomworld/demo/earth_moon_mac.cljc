(ns datomworld.demo.earth-moon-mac
  "Native demo's portable resource realization and batch upload packing.
   The Jolt driver loads offline-converted RGBA Earth/Moon assets. Deterministic
   procedural textures remain the fallback; runner rings are always generated."
  (:require [dao.postgraphics.terminal :as terminal]
            [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [datomworld.demo.payload :as b]
            [dao.postgraphics.packing :as packing]
            [dao.postgraphics.math :as m]
            [datomworld.demo.earth-moon-runner :as runner]
            [yang.postgraphics.wgpu.shaders.mesh :as mesh]
            [yang.postgraphics.wgpu.shaders.source :as source]))


(def ^:private frozen-transfer
  ;; The r4 demo oracle depends on these powers, including for light and
  ;; emissive RGB. Keep the §9 polynomial transfer in all shared shaders.
  "fn srgb_decode(c: vec3<f32>) -> vec3<f32> {
    return select(pow((c + vec3(0.055)) / 1.055, vec3(2.4)), c / 12.92, c <= vec3(0.04045));
}
fn srgb_encode(c: vec3<f32>) -> vec3<f32> {
    let v = clamp(c, vec3(0.0), vec3(1.0));
    return select(1.055 * pow(v, vec3(1.0 / 2.4)) - vec3(0.055), 12.92 * v, v <= vec3(0.0031308));
}
")


(defn- substitute
  [wgsl original replacement]
  (when-not (str/includes? wgsl original)
    (throw (ex-info "Yang mesh changed, check the frozen demo shader" {})))
  (str/replace wgsl original replacement))


(defn mesh-shader
  "Use :linear to sample raw UNORM bytes. The frozen demo multiplies
   encoded texel and vertex RGB before decoding the product. Only plain
   UNORM targets need explicit encoding. Lighting is enabled per draw."
  [color-format]
  (-> (mesh/emit {:image :linear
                  :target (if (contains? #{1 2} color-format) :srgb-unorm :linear)})
      (substitute "texel.rgb * linear_rgb(f.color.rgb)" "linear_rgb(texel.rgb * f.color.rgb)")
      (substitute source/srgb-functions frozen-transfer)))


(defn texture
  [kind width height]
  (let [pixels (for [y (range height) x (range width)
                     :let [u (/ x width) v (/ y height)
                           noise (mod (+ (* x 37) (* y 73) (* x y 11)) 31)]]
                 (case kind
                   :earth (if (> (+ (* 0.4 (m/msin (* v 37)))
                                    (* 0.3 (m/mcos (+ (* u 31) (* v 13))))
                                    (/ noise 100.0)) 0.25)
                            [30 (+ 105 noise) 55 255]
                            [18 (+ 65 noise) (+ 185 noise) 255])
                   :moon (let [c (+ 105 noise (if (< (mod (+ (* x 13) (* y 7)) 43) 7) -45 15))]
                           [c c c 255])
                   :ring (let [d (runner/ring-darkness v)]
                           [(int (* 224 d)) (int (* 195 d)) (int (* 144 d)) 255])))]
    {:resource/kind :rgba :key kind :width width :height height
     :data-bytes (b/frozen (mapcat identity pixels))}))


(defn align-up
  [n alignment]
  (* alignment (quot (+ n (dec alignment)) alignment)))


(defn light-floats
  "r4 variable-length storage payload with a dummy slot for zero lights."
  [draw]
  (let [n (count (:lights draw))]
    (packing/packed-lighting-block draw n (max 1 n))))


(defn mesh-resource
  "Realize the scene's current CPU-transformed mesh as admitted frozen bytes.
   Index bytes are cached by the host because topology does not change."
  [config draw index-bytes]
  (let [op (:op draw) out (bytes/alloc (* 48 (count (:vertices op))))]
    (packing/pack-vertex-floats!
      op (fn [i value]
           (let [bits (b/f32 config value)]
             (dotimes [j 4] (bytes/set! out (+ (* i 4) j) (nth bits j))))))
    {:resource/kind :mesh :vertex-bytes out
     :index-bytes (or index-bytes (b/frozen (mapcat b/u32 (mapcat identity (:indices op)))))
     :index-count (* 3 (count (:indices op)))}))


(defn arenas
  [config draws caps]
  (let [uniform-stride (align-up 192 (:min_uniform_buffer_offset_alignment caps))
        light-alignment (:min_storage_buffer_offset_alignment caps)
        [uniforms lights slices]
        (reduce (fn [[u l slices] draw]
                  (let [payload (b/f32s config (light-floats draw))
                        size (count payload) stride (align-up size light-alignment)]
                    (b/check! (<= size (:max_storage_buffer_binding_size caps)) "Light segment exceeds device limit")
                    [(into u (concat (b/f32s config (packing/packed-vertex-uniforms draw))
                                     (repeat (- uniform-stride 192) 0)))
                     (into l (concat payload (repeat (- stride size) 0)))
                     (conj slices {:uniform-offset (count u) :light-offset (count l)})]))
                [[] [] []] draws)]
    {:uniform-bytes (b/frozen uniforms) :light-bytes (b/frozen lights) :slices slices}))


(def visible-facing 0.05)


;; Tick zero: broad bright side versus a narrow dark crescent on the right.
;; These windows stay clear of the terminator; the Moon is disjoint.
(def lit-shade 0.45)
(def shadow-shade -0.15)


(defn- transform-pos3
  [mat [x y z]]
  [(+ (* (nth mat 0) x) (* (nth mat 4) y) (* (nth mat 8) z) (nth mat 12))
   (+ (* (nth mat 1) x) (* (nth mat 5) y) (* (nth mat 9) z) (nth mat 13))
   (+ (* (nth mat 2) x) (* (nth mat 6) y) (* (nth mat 10) z) (nth mat 14))])


(defn hemisphere-samples
  "Visible earth vertex samples classified by the scene's positive direction-to-light
   convention (packing and the shader each negate it): {:side :lit/:shadow, :x, :y, :shade} with integer screen
   coordinates inside [0,width) x [0,height). Only normals clearly turned to
   the camera and clearly on one side of the terminator are kept, so the two
   means the oracle compares never share the terminator band."
  [lowered width height]
  (let [earth (first (filter #(= :earth (get-in % [:texture :key])) (mapcat :draws (:passes lowered))))
        op (:op earth) camera (:camera-pos earth)
        model-m (or (:model-m earth) (m/identity-mat4))
        inv-model (m/normal-matrix model-m)
        light (first (filter #(= :directional (:kind %)) (:lights earth)))
        direction (m/vec3-normalize (:direction light))]
    (keep (fn [[position normal]]
            (let [world-pos (transform-pos3 model-m position)
                  world-normal (m/vec3-normalize (m/apply-normal-matrix inv-model normal))
                  view (m/vec3-normalize (m/vec3-sub camera world-pos))
                  facing (m/dot3 world-normal view) shade (m/dot3 world-normal direction)
                  projected (m/project (:mvp earth) position width height)
                  x (int (:screen-x projected)) y (int (:screen-y projected))]
              (when (and (> facing visible-facing) (<= 0 x (dec width)) (<= 0 y (dec height))
                         (or (> shade lit-shade) (< shade shadow-shade)))
                {:side (if (pos? shade) :lit :shadow) :x x :y y :shade shade})))
          (map vector (:vertices op) (:normals op)))))


(defn pixel-oracle
  "Classify visible earth samples using world normals and the scene direction-to-light
   convention. Compare means across the two hemispheres."
  [lowered data width height]
  (let [samples (map (fn [{:keys [side x y]}]
                       ;; math/project already maps NDC y-up to top-first rows.
                       (let [row y
                             rgb (mapv #(bytes/get data (+ (* 4 (+ x (* row width))) %)) (range 3))]
                         {:side side :rgb rgb}))
                     (hemisphere-samples lowered width height))
        side-mean (fn [side]
                    (let [pixels (map :rgb (filter #(= side (:side %)) samples)) n (count pixels)]
                      (b/check! (pos? n) "Oracle hemisphere has no samples")
                      (mapv #(/ (reduce + (map (fn [rgb] (nth rgb %)) pixels)) (double n)) (range 3))))
        lit (side-mean :lit) shadow (side-mean :shadow)
        hemisphere? (> (reduce + lit) (+ 30 (reduce + shadow)))
        tint? (and (> (nth lit 2) (+ 10 (nth lit 0))) (> (nth shadow 2) (nth shadow 0)))]
    {:lit lit :shadow shadow :hemisphere hemisphere? :texture-tint tint?
     :pass? (and hemisphere? tint?)}))


(defn viewport-config
  "Physical framebuffer extent controls both camera aspect and viewport.
   The optional fallback is for callers that have not attached a surface."
  [metrics cache]
  (let [{:keys [pixel-width pixel-height]} (or metrics {:pixel-width 800 :pixel-height 600})]
    {:viewport-width pixel-width :viewport-height pixel-height :resource-cache cache}))


(defn step! [binding]
  (let [result (terminal/step binding)]
    (when-not (= :outbound-pending (:status result))
      (throw (ex-info "Terminal did not submit" (dissoc result :binding))))
    ;; The synchronous terminal path acknowledges every return value. Use its
    ;; explicit ack/drop path so a skipped frame never publishes geometry or
    ;; advances the last presented frame id.
    (let [binding (:binding result)
          pending (:pending-submission binding)
          outcome (:outcome pending)]
      (assoc (case outcome
               :presented (terminal/ack-presentation!
                            (terminal/submission-accepted! binding 0) pending)
               :skipped (terminal/drop-submission! binding)
               :exit (terminal/drop-submission! binding)
               :fatal-error (do
                              (terminal/drop-submission! binding)
                              (throw (:error pending))))
             :last-outcome outcome))))
