(require (quote [dao.host.bytes :as bytes])
         (quote [dao.postgraphics.binary :as b])
         (quote [dao.postgraphics.lowering :as lower])
         (quote [dao.postgraphics.math :as math])
         (quote [dao.postgraphics.packing :as packing])
         (quote [dao.postgraphics.wgpu :as gpu])
         (quote [datomworld.demo.earth-moon-mac :as mac])
         (quote [datomworld.demo.earth-moon-scene :as scene])
         (quote [jolt.ffi :as ffi]))


(def tick (parse-long (or (second *command-line-args*) "0")))
(def real? (= "real" (nth *command-line-args* 2 "procedural")))
(def width 800)
(def height 600)
(def out-dir "/data/local/tmp/w5e-e3/out/")
(def config {:f32-bits gpu/f32-bits})


(defn hex
  [bs]
  (let [d "0123456789abcdef" v (bytes/to-vector bs)]
    (apply str (mapcat (fn [x] [(nth d (quot x 16)) (nth d (rem x 16))]) v))))


(def hexval (into {} (map-indexed (fn [i c] [c i]) "0123456789abcdef")))


(defn unhex
  [s]
  (let [n (quot (count s) 2)]
    (bytes/from-vector
      (mapv (fn [i] (+ (* 16 (hexval (nth s (* 2 i)))) (hexval (nth s (inc (* 2 i))))))
            (range n)))))


(defn chk
  [bs]
  (reduce (fn [h x] (bit-and (* 16777619 (bit-xor h x)) 0xffffffff)) 2166136261 (bytes/to-vector bs)))


(ffi/defcfn c-open "open" [:string :int32 :int32] :int32)
(ffi/defcfn c-write "write" [:int32 :pointer :size_t] :int64)
(ffi/defcfn c-close "close" [:int32] :int32)


(defn write-file!
  [path data]
  (let [fd (c-open path 577 420)]
    (when (neg? fd) (throw (ex-info "open failed" {:fd fd :path path})))
    (try
      (let [n (bytes/length data) dp (ffi/alloc (max n 1))]
        (try
          (ffi/write-array dp data)
          (let [w (c-write fd dp n)]
            (when (not= w n) (throw (ex-info "short write" {:w w :n n}))))
          (finally (ffi/free dp))))
      (finally (c-close fd)))))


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


(ffi/defcfn c-read "read" [:int32 :pointer :size_t] :int64)


(defn texture
  [kind width height]
  (if (and real? (contains? #{:earth :moon} kind))
    (let [[name w h] (if (= kind :earth) ["earth_1024.rgba" 1024 512] ["moon_512.rgba" 512 256])
          n (* w h 4) fd (c-open (str "assets/" name) 0 0) p (ffi/alloc n)]
      (b/check! (>= fd 0) (str "Missing texture " name))
      (try
        (b/check! (= n (c-read fd p n)) (str "Short texture read " name))
        {:resource/kind :rgba :key kind :width w :height h :data-bytes (ffi/read-array p n)}
        (finally (c-close fd) (ffi/free p))))
    (mac/texture kind width height)))


(defn texture-cache
  []
  (into {} (map (fn [k] [k (texture k 128 64)]) [:earth :moon :ring])))


(defn lowered-frame
  []
  (lower/lower-frame
    (scene/frame-from-seconds (/ tick 60.0) {:earth-tex :earth :moon-tex :moon :ring-tex :ring})
    {:viewport-width width :viewport-height height :resource-cache (texture-cache)}))


(defn frame-model
  [caps]
  (let [lowered (lowered-frame)
        draws (vec (mapcat :draws (:passes lowered)))
        kinds (vec (distinct (map (fn [d] (get-in d [:texture :key])) draws)))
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
        pipelines (mapv (fn [i] {:key (vec (nth pkeys i)) :id (pipeline-id i) :cfg (mac/pipeline-cfg 1 (nth pdraws i))})
                        (range (count pkeys)))
        pmap (into {} (map (fn [p] [(:key p) (:id p)]) pipelines))
        commands (mac/commands config 1 lowered resources pmap uniform-id light-id (:slices arenas))]
    {:lowered lowered :draws draws :kinds kinds :textures textures :meshes meshes
     :arenas arenas :pipelines pipelines :commands commands}))


(defn manifest-of
  [frame]
  (let [a (:arenas frame)]
    {:width width :height height :req 1
     :commands-hex (hex (:commands frame))
     :textures (mapv (fn [t]
                       {:key (:key t) :id (:id t) :view-id (:view-id t) :sampler-id (:sampler-id t)
                        :width (:width t) :height (:height t)
                        :rgba-len (bytes/length (:data-bytes t)) :rgba-chk (chk (:data-bytes t))})
                     (:textures frame))
     :draws (mapv (fn [m]
                    {:i (:i m) :kind (:kind m) :vertex-id (:vertex-id m) :index-id (:index-id m)
                     :index-count (:index-count m)
                     :vertex-len (bytes/length (:vertex-bytes m)) :vertex-chk (chk (:vertex-bytes m))
                     :index-len (bytes/length (:index-bytes m)) :index-chk (chk (:index-bytes m))})
                  (:meshes frame))
     :uniform {:id uniform-id :len (bytes/length (:uniform-bytes a)) :chk (chk (:uniform-bytes a))}
     :light {:id light-id :len (bytes/length (:light-bytes a)) :chk (chk (:light-bytes a))}
     :slices (:slices a)
     :pipelines (mapv (fn [p] {:key (:key p) :id (:id p) :cfg-hex (hex (:cfg p))}) (:pipelines frame))}))


(defn upload-buffer!
  [ctx id usage data]
  (gpu/checked (gpu/c-buffer ctx id usage (bytes/length data)))
  (gpu/copy-in data (fn [p n] (gpu/checked (gpu/c-write-buffer ctx id 0 p n)))))


(defn upload-texture!
  [ctx t]
  (gpu/texture! ctx (:id t) (b/encode-descriptor :texture {:width (:width t) :height (:height t) :format 1 :usage 4}))
  (gpu/copy-in (:data-bytes t) (fn [p n] (gpu/checked (gpu/c-write-texture ctx (:id t) 0 p n))))
  (gpu/view! ctx (:view-id t) (:id t) (b/encode-descriptor :view {}))
  (gpu/copy-in (b/encode-descriptor :sampler {:mag-filter 1 :min-filter 1})
               (fn [p n] (gpu/checked (gpu/c-sampler ctx (:sampler-id t) p n)))))


(defn encode!
  []
  (let [ctx (gpu/create-context! {:raw? true})
        caps (try (gpu/capabilities ctx) (finally (gpu/checked (gpu/c-destroy-context ctx))))
        frame (frame-model caps)
        manifest (manifest-of frame)]
    (spit (str out-dir "frame-manifest.edn") (pr-str manifest))
    (spit (str out-dir "frame-commands.hex") (hex (:commands frame)))
    (println "W5E_E3_ENCODE commands-bytes=" (bytes/length (:commands frame))
             " commands-chk=" (chk (:commands frame))
             " draws=" (count (:draws frame))
             " kinds=" (pr-str (:kinds frame)))
    (println "W5E_E3_ENCODE manifest-chars=" (count (pr-str manifest)))
    (println "W5E_E3_ENCODE wrote frame-manifest.edn frame-commands.hex")))


(defn render!
  []
  (let [manifest (read-string (slurp (str out-dir "frame-manifest.edn")))
        commands (unhex (slurp (str out-dir "frame-commands.hex")))
        ctx (gpu/create-context! {:raw? true})]
    (try
      (gpu/attach! ctx 2 width height (b/frozen []))
      (let [facts (gpu/poll! ctx false)
            _ (println "W5E_E3_ATTACH facts=" (pr-str facts))
            caps (gpu/capabilities ctx)
            frame (frame-model caps)
            fresh (manifest-of frame)]
        (b/check! (bytes/equal? commands (:commands frame)) "frame file differs from the re-derived encode")
        (b/check! (= (dissoc fresh :commands-hex) (dissoc manifest :commands-hex)) "manifest resource checksums mismatch")
        (println "W5E_E3_FILE_MATCH commands-bytes=" (bytes/length commands) " commands-chk=" (chk commands))
        (doseq [t (:textures frame)] (upload-texture! ctx t))
        (doseq [m (:meshes frame)]
          (upload-buffer! ctx (:vertex-id m) 3 (:vertex-bytes m))
          (upload-buffer! ctx (:index-id m) 5 (:index-bytes m)))
        (upload-buffer! ctx uniform-id 9 (:uniform-bytes (:arenas frame)))
        (upload-buffer! ctx light-id 17 (:light-bytes (:arenas frame)))
        (doseq [p (:pipelines frame)] (gpu/pipeline! ctx (:id p) (:cfg p) ""))
        (gpu/submit! ctx commands)
        (let [facts (gpu/poll! ctx true)
              _ (println "W5E_E3_SUBMIT facts=" (pr-str facts))
              presented (some (fn [f] (and (= :wgpu/frame-presented (:event f)) (= 1 (:req/id f)))) facts)
              pixels (gpu/readback! ctx 0 width height)
              oracle (mac/pixel-oracle (:lowered frame) pixels width height)]
          (b/check! presented "missing frame-presented fact")
          (println "EARTH_MOON_READBACK tick=" tick " lit=" (:lit oracle) " shadow=" (:shadow oracle)
                   " hemisphere=" (if (:hemisphere oracle) "PASS" "FAIL")
                   " texture-tint=" (if (:texture-tint oracle) "PASS" "FAIL"))
          (b/check! (:pass? oracle) "earth/moon pixel oracle failed")
          (write-file! (str out-dir "earth-moon-gpu-tick" tick ".rgba") pixels)
          (println "W5E_E3_READBACK bytes=" (bytes/length pixels) " chk=" (chk pixels))))
      (finally (gpu/checked (gpu/c-destroy-context ctx))))))


(println "LAYOUT PASS actual=" (gpu/assert-layout! 1))


(let [mode (first *command-line-args*)]
  (case mode
    "encode" (encode!)
    "render" (render!)
    (println "usage: jolt w5e-e3.clj encode|render")))
