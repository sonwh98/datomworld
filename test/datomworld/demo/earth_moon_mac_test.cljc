(ns datomworld.demo.earth-moon-mac-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.binary :as b]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.raster :as raster]
            [dao.postgraphics.lowering :as lower]
            [datomworld.demo.earth-moon-mac :as mac]
            [datomworld.demo.earth-moon-scene :as scene])
  #?(:cljd (:import ["dart:typed_data" ByteData])))


(deftest frozen-mesh-color-path
  (doseq [format [1 2 3 4]]
    (let [wgsl (mac/mesh-shader format)]
      (is (str/includes? wgsl "return textureSample(image, image_sampler, uv);"))
      (is (str/includes? wgsl "let base = linear_rgb(texel.rgb * f.color.rgb);"))
      (is (str/includes? wgsl "pow((c + vec3(0.055)) / 1.055, vec3(2.4))"))
      (is (str/includes? wgsl "pow(v, vec3(1.0 / 2.4))"))
      (is (str/includes? wgsl (if (contains? #{1 2} format)
                                "return srgb_encode(rgb);"
                                "return rgb;"))))))


(def config
  "JVM/Node/Dart stand-in for the Jolt lane's Chez f32-bits seam; same
   IEEE-754 single-precision rounding, so encodes are comparable across seats."
  {:f32-bits #?(:cljd (fn [x]
                        (let [bd (ByteData. 4)]
                          (.setFloat32 bd 0 x)
                          (.getUint32 bd 0)))
                :clj #(Float/floatToIntBits (float %))
                :cljs (fn [x]
                        (let [buf (js/ArrayBuffer. 4)]
                          (aset (js/Float32Array. buf) 0 x)
                          (aget (js/Uint32Array. buf) 0))))})


(def caps
  {:min_uniform_buffer_offset_alignment 256
   :min_storage_buffer_offset_alignment 256
   :max_storage_buffer_binding_size 134217728
   :max_bind_groups 4})


(defn- realized-cache
  []
  (into {} (map (fn [k] [k (mac/texture k 4 4)])) [:earth :moon :ring]))


(defn- lowered-frame
  "The demo's t=0 lowered frame with every texture source realized. opts add
   scene options, e.g. {:camera/orbit {:yaw :pitch}}."
  ([] (lowered-frame nil))
  ([opts]
   (lower/lower-frame (scene/frame-from-seconds 0.0
                                               (merge {:earth-tex :earth
                                                       :moon-tex :moon
                                                       :ring-tex :ring}
                                                      opts))
                      {:viewport-width 800
                       :viewport-height 600
                       :resource-cache (realized-cache)})))


(defn- fake-resources
  "Realized-resource cache shape the driver feeds mac/commands."
  [draws]
  (into {}
        (map (fn [draw]
               (let [kind (get-in draw [:texture :key])
                     mesh (mac/mesh-resource config draw nil)]
                 [kind {:vertex-id 1 :index-id 2 :view-id 3 :sampler-id 4
                        :index-count (:index-count mesh)}])))
        draws))


(defn- encode-frame
  ([req] (encode-frame req nil))
  ([req opts]
   (let [lowered (lowered-frame opts)
        draws (vec (mapcat :draws (:passes lowered)))
        arenas (mac/arenas config draws caps)
        resources (fake-resources draws)
        pipelines (into {}
                        (map (fn [draw]
                               [[(:lighting-enabled draw) (:depth-test draw)
                                 (:depth-write draw)] 5]))
                        draws)
        commands (mac/commands config req lowered resources pipelines 10 11
                               (:slices arenas))]
    {:commands commands :arenas arenas :draws draws :resources resources
     :lowered lowered})))


(deftest procedural-textures-are-deterministic-and-opaque
  (testing "every kind re-realizes byte-identically; opaque RGBA, blue-led earth"
    (is (= #{:earth :moon :ring}
           (set (keys (realized-cache)))))
    (doseq [kind [:earth :moon :ring]
            :let [a (mac/texture kind 128 64) b* (mac/texture kind 128 64)]]
      (is (bytes/equal? (:data-bytes a) (:data-bytes b*)) (str kind " deterministic"))
      (is (= (* 128 64 4) (bytes/length (:data-bytes a))) (str kind " size"))
      (is (every? #(= 255 (bytes/get (:data-bytes a) (+ (* 4 %) 3))) (range (* 128 64)))
          (str kind " opaque alpha")))
    (is (not (bytes/equal? (:data-bytes (mac/texture :earth 16 16))
                           (:data-bytes (mac/texture :moon 16 16))))
        "kinds differ")))


(deftest mesh-resource-packs-packed12f-and-u32-indices
  (testing "vertex bytes are Packed12F (48/vertex); indices are 3 u32 per triangle"
    (let [draw (first (filter #(= :earth (get-in % [:texture :key]))
                              (mapcat :draws (:passes (lowered-frame)))))
          mesh (mac/mesh-resource config draw nil)
          op (:op draw)
          n (count (:vertices op))]
      (is (= (* 48 n) (bytes/length (:vertex-bytes mesh))))
      (is (= (* 4 3 (count (:indices op))) (bytes/length (:index-bytes mesh))))
      (is (= (* 3 (count (:indices op))) (:index-count mesh)))
      (is (bytes/equal? (:vertex-bytes mesh) (:vertex-bytes (mac/mesh-resource config draw nil)))
          "vertex packing deterministic")
      (let [attrs (raster/vertex-attrs op 0)
            v (first (:vertices op))
            f (fn [i] (b/read-f32 (:vertex-bytes mesh) (* i 4)))]
        (is (< (m/mabs (- (nth v 0) (f 0))) 1e-6) "x")
        (is (< (m/mabs (- (nth v 1) (f 1))) 1e-6) "y")
        (is (< (m/mabs (- (nth v 2) (f 2))) 1e-6) "z")
        (is (< (m/mabs (- (nth (first attrs) 0) (f 3))) 1e-6) "u")
        (is (< (m/mabs (- (nth (second attrs) 2) (f 7))) 1e-6) "normal z")
        (is (< (m/mabs (- (nth (nth attrs 3) 0) (f 8))) 1e-6) "fill r"))
      (is (= (mapv #(b/read-uint (:index-bytes mesh) (* 4 %) 4) [0 1 2])
             (mapv int (first (:indices op)))) "first triangle u32 LE"))))


(defn- previous-light-floats
  "r4 variable-length storage payload; no legacy eight-light truncation."
  [draw]
  (let [op (:op draw) lights (:lights draw)]
    (vec (concat (:camera-pos draw) [(count lights)]
                 (get op :material/specular [0 0 0]) [(get op :material/shininess 32)]
                 (get op :material/emissive [0 0 0]) [(if (:lighting-enabled draw) 1 0)]
                 (mapcat (fn [light]
                           (concat (:color light) [(get light :intensity 1)]
                                   (case (:kind light)
                                     :directional (concat (:direction light) [0])
                                     :point (concat (:position light) [(get light :range 100)])
                                     [0 0 0 0])
                                   [(case (:kind light) :directional 1 :point 2 0) 0 0 0])) lights)))))


(deftest demo-scene-light-payloads-match-the-previous-packer
  (let [draws (mapcat :draws (:passes (lowered-frame)))]
    (is (= (mapv #(b/f32s config (previous-light-floats %)) draws)
           (mapv #(b/f32s config (mac/light-floats %)) draws)))))


(deftest light-payload-is-variable-length-without-truncation
  (testing "r4 §5.3 storage payload: 12-float header plus 12 floats per light"
    (let [draw (first (filter #(= :earth (get-in % [:texture :key]))
                              (mapcat :draws (:passes (lowered-frame)))))
          floats (mac/light-floats draw)
          n (count (:lights draw))]
      (is (= (+ 12 (* 12 n)) (count floats)))
      (is (== n (nth floats 3)) "light count field")
      (is (== 1 (nth floats 11)) "lighting enabled")
      (let [eleven (assoc draw :lights (vec (repeat 11 {:kind :point :color [1 1 1]
                                                        :position [1 2 3] :intensity 0.5 :range 9})))
            floats' (mac/light-floats eleven)]
        (is (== 11 (nth floats' 3)) "no eight-light truncation")
        (is (= (+ 12 (* 12 11)) (count floats')))))))


(deftest zero-light-mesh-binds-one-dummy-slot
  (let [{:keys [draws lowered resources]} (encode-frame 7)
        draw (assoc (first draws) :lights [] :lighting-enabled true)
        payload (mac/light-floats draw)
        lowered (assoc-in lowered [:passes 1 :draws] [draw])
        arenas (mac/arenas config [draw] caps)
        pipeline-key [true (:depth-test draw) (:depth-write draw)]
        encoded (mac/commands config 7 lowered resources {pipeline-key 5} 10 11 (:slices arenas))
        bindings (filter #(= :lights (:op %)) (:records (b/decode-commands encoded)))]
    (is (= 24 (count payload)))
    (is (zero? (nth payload 3)))
    (is (every? zero? (subvec payload 12)))
    (is (= [1] (mapv :count bindings)))))


(deftest arenas-respect-device-alignment-and-limits
  (testing "uniform and light arena offsets are aligned; sizes stay inside limits"
    (let [draws (vec (mapcat :draws (:passes (lowered-frame))))
          arenas (mac/arenas config draws caps)
          {:keys [uniform-bytes light-bytes slices]} arenas]
      (is (= (count draws) (count slices)))
      (is (zero? (mod (bytes/length uniform-bytes) 256)) "uniform arena padded to alignment")
      (is (zero? (mod (bytes/length light-bytes) 256)) "light arena padded to alignment")
      (doseq [[i {:keys [uniform-offset light-offset]}] (map-indexed vector slices)]
        (is (zero? (mod uniform-offset (:min_uniform_buffer_offset_alignment caps)))
            (str "uniform slice " i))
        (is (zero? (mod light-offset (:min_storage_buffer_offset_alignment caps)))
            (str "light slice " i)))
      (let [stride (mac/align-up 192 (:min_uniform_buffer_offset_alignment caps))]
        (is (= (* stride (count draws)) (bytes/length uniform-bytes))))
      (is (bytes/equal? uniform-bytes (:uniform-bytes (mac/arenas config draws caps)))
          "arena build deterministic")
      (is (thrown? #?(:clj clojure.lang.ExceptionInfo :cljs js/Error :cljd Object)
            (mac/arenas config draws (assoc caps :max_storage_buffer_binding_size 100)))
          "a light segment over the device storage limit refuses"))))


(deftest frame-encode-is-deterministic-and-decodable
  (testing "identical scene state encodes byte-identically and decodes back"
    (let [{:keys [commands]} (encode-frame 7)
          {commands' :commands} (encode-frame 7)]
      (is (bytes/equal? commands commands') "byte-identical encode")
      (is (not (bytes/equal? commands (:commands (encode-frame 8)))) "request id changes bytes"))
    (let [{:keys [commands draws resources]} (encode-frame 7)
          decoded (b/decode-commands commands)
          ops (mapv :op (:records decoded))
          draw-ops (filter #(contains? #{:pipeline :viewport :scissor :vertex :index
                                         :uniforms :lights :texture :draw-indexed} %)
                           ops)]
      (is (= 1 (:version decoded)))
      (is (= 7 (:req/id decoded)))
      (is (= :begin-pass (first ops)))
      (is (= :end-pass (last ops)))
      (is (= (count (filter #{:begin-pass} ops)) (count (filter #{:end-pass} ops))) "passes close")
      (is (= 2 (count (filter #{:begin-pass} ops))) "clear pass plus camera load pass")
      (is (= (* 9 (count draws)) (count draw-ops)) "one full binding sequence per draw")
      (is (every? #(= [0 0 800 600] (mapv % [:x :y :w :h]))
                  (filter #(= :scissor (:op %)) (:records decoded)))
          "scissors cover the pixel viewport")
      (is (every? #(= [:pipeline :viewport :scissor :vertex :index :uniforms
                       :lights :texture :draw-indexed] %)
                  (partition 9 draw-ops))
          "every draw is a full indexed binding sequence")
      (is (= (mapv #(get-in resources [(get-in % [:texture :key]) :index-count]) draws)
             (mapv :index-count (filter #(= :draw-indexed (:op %)) (:records decoded))))
          "indexed counts come from the realized resources"))))


(deftest pipeline-cfg-selects-mesh-kind-and-depth-bits
  (testing "MESH_LIT kind 2 / MESH_UNLIT kind 3, depth bits 1|2, decode round-trip"
    (let [draw {:lighting-enabled true :depth-test true :depth-write true}
          cfg (mac/pipeline-cfg 1 draw)]
      (is (= {:version 1 :kind 2 :color-format 1 :depth-attachment 1
              :depth-state 3 :texture-sample-kind 0 :sample-count 1}
             (b/decode-cfg cfg))))
    (is (= 3 (:kind (b/decode-cfg (mac/pipeline-cfg 1 {:lighting-enabled false
                                                       :depth-test false
                                                       :depth-write false})))))
    (is (= 0 (:depth-state (b/decode-cfg (mac/pipeline-cfg 0 {:lighting-enabled false
                                                              :depth-test false
                                                              :depth-write false}))))
        "surface format 0 resolves natively; cfg stays explicit")))


(deftest hemisphere-windows-admit-both-sides
  (testing "the oracle's visible sampling windows keep lit and shadow non-empty"
    (let [lowered (lowered-frame)
          samples (mac/hemisphere-samples lowered 800 600)
          lit (filter #(= :lit (:side %)) samples)
          shadow (filter #(= :shadow (:side %)) samples)]
      (is (pos? (count lit)) "lit hemisphere sampled")
      (is (pos? (count shadow)) "shadow hemisphere sampled")
      (is (> (count samples) 100) "broad sampling base")
      (is (> (apply min (map :shade lit)) (apply max (map :shade shadow)))
          "the two windows never share the terminator band"))))


(deftest pixel-oracle-uses-top-first-rows
  (testing "projected y already maps to top-first readback rows"
    (let [draw {:texture {:key :earth} :camera-pos [0 0 10]
                :mvp (m/identity-mat4)
                :lights [{:kind :directional :direction [0 1 0]}]
                :op {:vertices [[0 0.5 0] [0 -0.5 0]]
                     :normals [[0 1 1] [0 -1 1]]}}
          lowered {:passes [{:draws [draw]}]}
          ;; Positive light direction illuminates the top normal; projection is top-first.
          data (b/frozen [20 80 140 255 1 2 14 255])]
      (is (= {:lit [20.0 80.0 140.0] :shadow [1.0 2.0 14.0]
              :hemisphere true :texture-tint true :pass? true}
             (mac/pixel-oracle lowered data 1 2))))))


(deftest demo-rejects-scissor-before-narrowing
  (let [{:keys [lowered resources arenas draws]} (encode-frame 7)
        broken {:passes [(assoc (first (:passes lowered)) :draws
                                [(assoc (first draws) :scissor [0 0 2147483648 1])])]}
        pipelines (into {} (map (fn [draw] [[(:lighting-enabled draw) (:depth-test draw) (:depth-write draw)] 5])) draws)
        error (try (mac/commands config 7 broken resources pipelines 10 11 (:slices arenas))
                   nil
                   (catch #?(:cljd Object :cljs :default :clj Exception) e e))]
    (is (= :validation-failure (:dao.postgraphics/reason (ex-data error))))
    (is (re-find #"earth-moon/commands.*scissor.*:w" (ex-message error)))))


(defn- camera-op
  [frame]
  (some #(when (= :camera3d/set (:op/kind %)) %) frame))


(deftest orbit-camera-turns-the-whole-rig-about-the-origin
  (let [origin-in-camera (fn [op] (subvec (m/camera-view-matrix op) 12 15))
        base-origin (origin-in-camera (camera-op (scene/frame-from-seconds 0.0)))
        near? (fn [a b] (< (* (- a b) (- a b)) 1e-18))]
    (is (neg? (nth base-origin 2)) "the scene sits in front of the base camera")
    (doseq [[yaw pitch] [[0.0 0.3]
                         [0.0 (- scene/orbit-pitch-limit)]
                         [(/ m/PI 2) 0.0]
                         [(- (/ m/PI 2)) 0.7]
                         [m/PI 0.0]
                         [-2.5 scene/orbit-pitch-limit]]]
      (let [op (camera-op (scene/frame-from-seconds
                           0.0 {:camera/orbit {:yaw yaw :pitch pitch}}))]
        ;; A rigid turn about the origin maps the origin to itself, so the view
        ;; matrix must place it exactly where the base camera's view does.
        (is (every? true? (map near? base-origin (origin-in-camera op)))
            (str "orbit " [yaw pitch] " keeps the scene where the base camera frames it"))))))


(deftest orbit-frame-encodes-through-the-demo-pipeline
  (let [base (encode-frame 7)
        zero (encode-frame 7 {:camera/orbit {:yaw 0.0 :pitch 0.0}})
        turned (encode-frame 7 {:camera/orbit {:yaw 1.0 :pitch 0.3}})
        uniforms-of (fn [{:keys [arenas]}] (:uniform-bytes arenas))
        ops-of (fn [{:keys [commands]}] (mapv :op (:records (b/decode-commands commands))))]
    (is (bytes/equal? (:commands base) (:commands zero))
        "a zero orbit encodes byte-identically to the frame without one")
    (is (bytes/equal? (uniforms-of base) (uniforms-of zero))
        "a zero orbit leaves the per-draw transforms untouched")
    (is (not (bytes/equal? (uniforms-of base) (uniforms-of turned)))
        "a real orbit changes the per-draw transforms")
    (is (= (ops-of base) (ops-of turned))
        "a real orbit issues the same passes, draws and bindings in the same order")))
