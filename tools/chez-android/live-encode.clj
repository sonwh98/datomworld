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
(def out-dir (or (System/getenv "EARTH_MOON_OUT") "/data/local/tmp/chez-android-live/out/"))
(def config {:f32-bits gpu/f32-bits})


(defn chk
  [bs]
  (reduce (fn [h x] (bit-and (* 16777619 (bit-xor h x)) 0xffffffff)) 2166136261 (bytes/to-vector bs)))


(ffi/defcfn c-open "open" [:string :int32 :int32] :int32)
(ffi/defcfn c-write "write" [:int32 :pointer :size_t] :int64)
(ffi/defcfn c-close "close" [:int32] :int32)
(ffi/defcfn c-chmod "chmod" [:string :int32] :int32)


(defn write-file!
  [path data]
  (let [flags (if (= "Mac OS X" (System/getProperty "os.name")) 1537 577)
        fd (c-open path flags 420)]
    (when (neg? fd) (throw (ex-info "open failed" {:fd fd :path path})))
    (try
      (let [n (bytes/length data) dp (ffi/alloc (max n 1))]
        (try
          (ffi/write-array dp data)
          (let [w (c-write fd dp n)]
            (when (not= w n) (throw (ex-info "short write" {:w w :n n}))))
          (finally (ffi/free dp))))
      (finally (c-close fd)))
    (when (neg? (c-chmod path 420))
      (throw (ex-info "chmod failed" {:path path})))))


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
          n (* w h 4) fd (c-open (str (or (System/getenv "EARTH_MOON_ASSETS") "assets") "/" name) 0 0) p (ffi/alloc n)]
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


(defn now-ns
  []
  (System/nanoTime))


(defn ms
  [n]
  (/ (double n) 1000000.0))


(def g4-caps
  {:min_uniform_buffer_offset_alignment 256
   :min_storage_buffer_offset_alignment 256
   :max_storage_buffer_binding_size 134217728})


(defn frame-model-from-lowered
  [lowered]
  (let [caps g4-caps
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


(defn timed-lower
  []
  (let [t (now-ns) frame (lowered-frame)] [frame (- (now-ns) t)]))


(defn timed-model
  [lowered]
  (let [t (now-ns) frame (frame-model-from-lowered lowered)] [frame (- (now-ns) t)]))


(defn frame-model
  [caps]
  (frame-model-from-lowered (lowered-frame)))


(defn wire-record
  [op id arg data]
  (concat (b/u32 op) (b/i64 id) (b/u32 arg) (b/u32 (bytes/length data))
          (bytes/to-vector data)))


(defn frame-wire
  [frame]
  (let [texture-records
        (mapcat (fn [t]
                  (let [td (b/encode-descriptor :texture
                                                {:width (:width t) :height (:height t) :format 1 :usage 4})]
                    [(wire-record 3 (:id t) 0 td)
                     (wire-record 8 (:id t) 0 (:data-bytes t))
                     (wire-record 4 (:view-id t) (:id t) (b/encode-descriptor :view {}))
                     (wire-record 5 (:sampler-id t) 0
                                  (b/encode-descriptor :sampler {:mag-filter 1 :min-filter 1}))]))
                (:textures frame))
        mesh-records
        (mapcat (fn [m]
                  [(wire-record 1 (:vertex-id m) 3 (:vertex-bytes m))
                   (wire-record 1 (:index-id m) 5 (:index-bytes m))
                   (wire-record 2 (:vertex-id m) 0 (:vertex-bytes m))
                   (wire-record 2 (:index-id m) 0 (:index-bytes m))])
                (:meshes frame))
        arenas (:arenas frame)
        arena-records
        [(wire-record 1 uniform-id 9 (:uniform-bytes arenas))
         (wire-record 1 light-id 17 (:light-bytes arenas))
         (wire-record 2 uniform-id 0 (:uniform-bytes arenas))
         (wire-record 2 light-id 0 (:light-bytes arenas))]
        pipeline-records (map (fn [p] (wire-record 6 (:id p) 0 (:cfg p))) (:pipelines frame))
        submit-record (wire-record 7 0 0 (:commands frame))]
    (b/frozen (vec (mapcat identity (concat texture-records mesh-records arena-records
                                            pipeline-records [submit-record]))))))


(defn read-u32
  [data offset]
  (b/read-uint data offset 4))


(defn replay-wire!
  [ctx data]
  (loop [offset 0 records 0]
    (if (= offset (bytes/length data))
      records
      (do
        (b/check! (<= (+ offset 20) (bytes/length data)) "Truncated layout-1 record header")
        (let [op (read-u32 data offset)
              id (b/read-uint data (+ offset 4) 8)
              arg (read-u32 data (+ offset 12))
              n (read-u32 data (+ offset 16))
              start (+ offset 20)
              end (+ start n)]
          (b/check! (<= end (bytes/length data)) "Truncated layout-1 record payload")
          (let [payload (bytes/slice data start end)]
            (case op
              1 (gpu/checked (gpu/c-buffer ctx id arg n))
              2 (gpu/copy-in payload #(gpu/checked (gpu/c-write-buffer ctx id 0 %1 %2)))
              3 (gpu/texture! ctx id payload)
              4 (gpu/view! ctx id arg payload)
              5 (gpu/copy-in payload #(gpu/checked (gpu/c-sampler ctx id %1 %2)))
              6 (gpu/pipeline! ctx id payload "")
              7 (gpu/submit! ctx payload)
              8 (gpu/copy-in payload #(gpu/checked (gpu/c-write-texture ctx id 0 %1 %2)))
              (throw (ex-info "Unknown layout-1 record operation" {:op op :offset offset}))))
          (recur end (inc records)))))))


(defn read-wire-file
  [path n]
  (let [fd (c-open path 0 0)
        p (ffi/alloc (max n 1))]
    (b/check! (>= fd 0) (str "Cannot reopen wire file " path))
    (try
      (b/check! (= n (c-read fd p n)) "Short read of wire file")
      (ffi/read-array p n)
      (finally (ffi/free p) (c-close fd)))))


(defn encode-wire!
  [render?]
  (let [encode-start (now-ns)
        frame (frame-model g4-caps)
        wire (frame-wire frame)
        encode-wall-ms (ms (- (now-ns) encode-start))
        path (str out-dir "earth-moon-tick0.records")]
    (write-file! path wire)
    (let [wire (read-wire-file path (bytes/length wire))]
      (println "EARTH_MOON_ENCODE_WALL tick=0 wall_ms=" encode-wall-ms)
      (println "EARTH_MOON_ENCODE tick=0 records-bytes=" (bytes/length wire)
               " records-chk=" (chk wire) " draws=" (count (:draws frame))
               " kinds=" (pr-str (:kinds frame)))
      (when render?
        (let [ctx (gpu/create-context! {:raw? true})]
          (try
            (gpu/attach! ctx 2 width height (b/frozen []))
            (gpu/poll! ctx false)
            (let [readback-facts (gpu/poll! ctx true)
                  record-count (replay-wire! ctx wire)
                  facts (gpu/poll! ctx true)
                  presented (some #(= :wgpu/frame-presented (:event %)) facts)
                  pixels (gpu/readback! ctx 0 width height)
                  oracle (mac/pixel-oracle (:lowered frame) pixels width height)]
              (b/check! (or presented (some #(= :wgpu/frame-presented (:event %)) readback-facts))
                        "missing frame-presented fact")
              (println "EARTH_MOON_READBACK tick=" tick " lit=" (:lit oracle) " shadow=" (:shadow oracle)
                       " hemisphere=" (if (:hemisphere oracle) "PASS" "FAIL")
                       " texture-tint=" (if (:texture-tint oracle) "PASS" "FAIL"))
              (b/check! (:pass? oracle) "earth/moon pixel oracle failed")
              (write-file! (str out-dir "earth-moon-gpu-tick0.rgba") pixels)
              (println "EARTH_MOON_RECORD_REPLAY records=" record-count
                       " readback-bytes=" (bytes/length pixels) " chk=" (chk pixels)))
            (finally (gpu/checked (gpu/c-destroy-context ctx)))))))))


(println "LAYOUT PASS actual=" (gpu/assert-layout! 1))


(defn report-pack
  []
  (let [[lowered lower-ns] (timed-lower)
        [frame pack-ns] (timed-model lowered)
        t (now-ns) wire (frame-wire frame) encode-ns (- (now-ns) t)]
    (println "PACK_COMPONENT lower_ms=" (ms lower-ns) " pack_ms=" (ms pack-ns)
             " encode_ms=" (ms encode-ns) " total_ms=" (ms (+ lower-ns pack-ns encode-ns))
             " records_bytes=" (bytes/length wire) " real_textures=" (if real? "true" "false"))))


(let [mode (first *command-line-args*)]
  (case mode
    "report-pack" (report-pack)
    "wire" (encode-wire! false)
    "wire-render" (encode-wire! true)
    (println "usage: live-encode.clj wire|wire-render [tick] [real|procedural]")))
