;; Host-only encoder. Uses the terminal demo's lowering/packing/command path.
(require '[clojure.java.io :as io] '[dao.host.bytes :as bytes]
         '[dao.postgraphics.binary :as b] '[dao.postgraphics.lowering :as lower]
         '[datomworld.demo.earth-moon-mac :as mac]
         '[datomworld.demo.earth-moon-scene :as scene])


;; Recorded frame uniforms use a fixed portrait aspect. main.c attaches the
;; live pixel extent and letterboxes recorded viewport commands when needed.
(def width 1080)
(def height 2160)


;; Portrait aspect (0.5 vs mac 4:3) narrows horizontal FOV; pull the camera back
;; along the same view ray so Earth, ring, and the full Moon orbit stay in frame
;; upright at native ROTATION_0 without altering scene geometry or lighting.
(def portrait-camera-scale 2.2)
(def config {:f32-bits #(bit-and 0xffffffff (Float/floatToIntBits (float %)))})


(defn texture-ids
  [kinds]
  (into {} (map-indexed (fn [i k] [k [(+ 1 (* 3 i)) (+ 2 (* 3 i)) (+ 3 (* 3 i))]]) kinds)))


(defn draw-ids
  [i]
  [(+ 10 (* 2 i)) (+ 11 (* 2 i))])


(def uniform-id 100)
(def light-id 101)


(defn pipeline-id
  [i]
  (+ 200 i))


(defn real-textures?
  []
  (every? #(.isFile (io/file "build/assets" %)) ["earth_1024.rgba" "moon_512.rgba"]))


(defn texture
  [kind width height]
  (if (and (real-textures?) (#{:earth :moon} kind))
    (let [[file w h] (if (= kind :earth) ["earth_1024.rgba" 1024 512] ["moon_512.rgba" 512 256])
          path (io/file "build/assets" file)]
      (if (.isFile path)
        (let [data (java.nio.file.Files/readAllBytes (.toPath path))]
          (when-not (= (* w h 4) (alength data))
            (throw (ex-info (str "Invalid RGBA asset: " file) {:bytes (alength data) :expected (* w h 4)})))
          {:resource/kind :rgba :key kind :width w :height h :data-bytes data})
        (mac/texture kind width height)))
    (mac/texture kind width height)))


(defn texture-cache
  []
  (into {} (map (fn [k] [k (texture k 128 64)]) [:earth :moon :ring])))


(defn lowered-frame
  [tick]
  (let [ops (mapv (fn [op]
                    (if (= :camera3d/set (:op/kind op))
                      (update op :camera3d/position #(mapv (fn [c] (* c portrait-camera-scale)) %))
                      op))
                  ;; Portrait ROTATION_0 presents identically to the mac window:
                  ;; the same scene timeline, no rotation-convention compensation.
                  (scene/frame-from-seconds (/ tick 60.0) {:earth-tex :earth :moon-tex :moon :ring-tex :ring}))]
    (lower/lower-frame
      ops
      {:viewport-width width :viewport-height height :resource-cache (texture-cache)})))


(defn frame-model
  [caps tick]
  (let [lowered (lowered-frame tick)
        draws (vec (mapcat :draws (:passes lowered)))
        kinds [:earth :moon :ring]
        tids (texture-ids kinds)
        textures (mapv (fn [k]
                         (let [r (texture k 128 64) [tid vwid smp] (tids k)]
                           (assoc r :id tid :view-id vwid :sampler-id smp)))
                       kinds)
        meshes (mapv (fn [i]
                       (let [d (nth draws i) m (mac/mesh-resource config d nil) [vid iid] (draw-ids i)]
                         (assoc m :i i :kind (get-in d [:texture :key]) :vertex-id vid :index-id iid)))
                     (range (count draws)))
        tbyk (into {} (map (fn [t] [(:key t) t]) textures))
        resources (into {} (map (fn [m]
                                  (let [t (get tbyk (:kind m))]
                                    [(:kind m) {:vertex-id (:vertex-id m) :index-id (:index-id m)
                                                :view-id (:view-id t) :sampler-id (:sampler-id t)
                                                :index-count (:index-count m)}]))
                                meshes))
        arenas (mac/arenas config draws caps)
        pkeys (vec (distinct (map (fn [d] [(:lighting-enabled d) (:depth-test d) (:depth-write d)]) draws)))
        pdraws (mapv (fn [k] (first (filter (fn [d] (= k [(:lighting-enabled d) (:depth-test d) (:depth-write d)])) draws))) pkeys)
        pipelines (mapv (fn [i] {:key (vec (nth pkeys i)) :id (pipeline-id i) :cfg (mac/pipeline-cfg 0 (nth pdraws i))})
                        (range (count pkeys)))
        pmap (into {} (map (fn [p] [(:key p) (:id p)]) pipelines))
        commands (mac/commands config 1 lowered resources pmap uniform-id light-id (:slices arenas))]
    {:lowered lowered :draws draws :kinds kinds :textures textures :meshes meshes
     :arenas arenas :pipelines pipelines :commands commands}))


(def caps
  {:min_uniform_buffer_offset_alignment 256 :min_storage_buffer_offset_alignment 256
   :max_storage_buffer_binding_size 134217728})


(defn record!
  [out op id arg data]
  (.write out (byte-array (map unchecked-byte (concat (b/u32 op) (b/i64 id) (b/u32 arg) (b/u32 (bytes/length data))))))
  (.write out data))


(defn write-frame!
  [path frame init?]
  (with-open [out (io/output-stream path)]
    (when init?
      (doseq [t (:textures frame)]
        (record! out 3 (:id t) 0 (b/encode-descriptor :texture {:width (:width t) :height (:height t) :format 1 :usage 4}))
        (record! out 8 (:id t) 0 (:data-bytes t))
        (record! out 4 (:view-id t) (:id t) (b/encode-descriptor :view {}))
        (record! out 5 (:sampler-id t) 0 (b/encode-descriptor :sampler {:mag-filter 1 :min-filter 1})))
      (doseq [m (:meshes frame)]
        (record! out 1 (:vertex-id m) 3 (:vertex-bytes m))
        (record! out 1 (:index-id m) 5 (:index-bytes m)))
      (record! out 1 uniform-id 9 (:uniform-bytes (:arenas frame)))
      (record! out 1 light-id 17 (:light-bytes (:arenas frame)))
      (doseq [p (:pipelines frame)] (record! out 6 (:id p) 0 (:cfg p))))
    (doseq [m (:meshes frame)]
      (record! out 2 (:vertex-id m) 0 (:vertex-bytes m))
      (when init? (record! out 2 (:index-id m) 0 (:index-bytes m))))
    (record! out 2 uniform-id 0 (:uniform-bytes (:arenas frame)))
    (record! out 2 light-id 0 (:light-bytes (:arenas frame)))
    (when-not init? (record! out 7 0 0 (:commands frame)))))


(let [dir (io/file (or (first *command-line-args*) "build/android-app/assets"))]
  (.mkdirs dir)
  (when-not (real-textures?)
    (println "procedural textures (assets not converted; run bb assets:earth-moon-rgba)"))
  (write-frame! (io/file dir "init.bin") (frame-model caps 0) true)
  ;; 120 recorded samples at 15 Hz, selected by the live SDL monotonic tick.
  (dotimes [i 120]
    (write-frame! (io/file dir (format "frame%03d.bin" i)) (frame-model caps (* i 4)) false)
    (when (zero? (mod i 20)) (println "ENCODE" i)))
  (doseq [file ["earth_1024.rgba" "moon_512.rgba"]
          :let [source (io/file "build/assets" file) target (io/file dir file)]]
    (if (real-textures?)
      (java.nio.file.Files/copy (.toPath source) (.toPath target)
                                (into-array java.nio.file.CopyOption [java.nio.file.StandardCopyOption/REPLACE_EXISTING]))
      (java.nio.file.Files/deleteIfExists (.toPath target))))
  (println (str "APP_ENCODE PASS frames=120 viewport=" width "x" height
                " textures=" (if (real-textures?) "real" "procedural"))))
