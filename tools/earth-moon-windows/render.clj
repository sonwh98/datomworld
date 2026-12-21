;; Windows x64 layout-1 ABI. JNA longs carry handles and size_t, ints carry u32.
(require '[clojure.java.io :as io]
         '[dao.postgraphics.binary :as b]
         '[dao.postgraphics.lowering :as lower]
         '[datomworld.demo.earth-moon-mac :as mac]
         '[datomworld.demo.earth-moon-scene :as scene])


(import '[com.sun.jna NativeLibrary Native]
        '[java.awt.image BufferedImage]
        '[javax.imageio ImageIO])


(def dll (NativeLibrary/getInstance (first *command-line-args*)))
(def width 800)
(def height 600)
(def config {:f32-bits #(bit-and 0xffffffff (Float/floatToIntBits (float %)))})
(def out (io/file "build/earth-moon-windows"))


(defn call!
  [op & args]
  (let [f (.getFunction dll (str "jolt_wgpu_" op))
        rc (.invokeLong f (object-array args))]
    (when (neg? rc)
      (let [msg (byte-array 4096)]
        (.invokeLong (.getFunction dll "jolt_wgpu_last_error") (object-array [msg 4096]))
        (throw (ex-info (Native/toString msg) {:op op :code rc}))))
    rc))


(defn send-bytes!
  [op data & args]
  (apply call! op (concat args [data (long (alength ^bytes data))])))


(defn buffer!
  [ctx id usage data]
  (call! "create_buffer" ctx id (int usage) (long (alength ^bytes data)))
  (send-bytes! "write_buffer" data ctx id 0)
  id)


(defn save!
  [tick ^bytes pixels]
  (let [image (BufferedImage. width height BufferedImage/TYPE_4BYTE_ABGR)
        file (io/file out (str "tick" tick ".png"))]
    ;; setDataElements takes logical RGBA bands, independent of backing order.
    (.setDataElements (.getRaster image) 0 0 width height pixels)
    (b/check! (ImageIO/write image "png" file) "Missing PNG writer")))


(defn render!
  [ctx tick]
  (let [caps (byte-array 37)
        _ (call! "query_capabilities" ctx caps 37)
        cache (into {} (for [k [:earth :moon :ring]] [k (mac/texture k 128 64)]))
        ops (scene/frame-from-seconds (/ tick 60.0)
                                      {:earth-tex :earth :moon-tex :moon :ring-tex :ring})
        lowered (lower/lower-frame ops (mac/viewport-config {:pixel-width width :pixel-height height} cache))
        draws (vec (mapcat :draws (:passes lowered)))
        {:keys [uniform-bytes light-bytes slices]} (mac/arenas config draws (b/decode-capabilities caps))
        ids (atom 0)
        mint #(swap! ids inc)
        resources
        (into {}
              (for [draw draws]
                (let [k (get-in draw [:texture :key])
                      tex (mint) view (mint) sampler (mint)
                      mesh (mac/mesh-resource config draw nil)]
                  (send-bytes! "create_texture"
                               (b/encode-descriptor :texture {:width 128 :height 64 :format 1 :usage 4}) ctx tex)
                  (send-bytes! "write_texture" (:data-bytes (cache k)) ctx tex (int 0))
                  (send-bytes! "create_texture_view" (b/encode-descriptor :view {}) ctx view tex)
                  (send-bytes! "create_sampler" (b/encode-descriptor :sampler {:mag-filter 1 :min-filter 1}) ctx sampler)
                  [k {:view-id view :sampler-id sampler :index-count (:index-count mesh)
                      :vertex-id (buffer! ctx (mint) 3 (:vertex-bytes mesh))
                      :index-id (buffer! ctx (mint) 5 (:index-bytes mesh))}])))
        pipelines (into {} (for [draw draws]
                             (let [id (mint)]
                               (send-bytes! "create_pipeline" (mac/pipeline-cfg 1 draw) ctx id)
                               [[(:lighting-enabled draw) (:depth-test draw) (:depth-write draw)] id])))
        commands (mac/commands config 1 lowered resources pipelines
                               (buffer! ctx (mint) 9 uniform-bytes)
                               (buffer! ctx (mint) 17 light-bytes) slices)
        events (byte-array 65536)
        pixels (byte-array (* width height 4))]
    (send-bytes! "submit_frame" commands ctx)
    (let [n (call! "poll" ctx (int 1) events 65536)
          _ (b/check! (<= n 65536) "Poll overflow")
          facts (b/decode-poll (java.util.Arrays/copyOf events (int n)))]
      (b/check! (and (some #(and (= :wgpu/frame-presented (:event %)) (= 1 (:req/id %))) facts)
                     (not-any? #(#{:wgpu/error :wgpu/device-lost} (:event %)) facts))
                (str "Unexpected poll " facts)))
    (b/check! (= (alength pixels)
                 (call! "test_readback" ctx 0 (int 0) (int 0) (int 0) (int width) (int height)
                        pixels (long (alength pixels)))) "Short readback")
    (let [{:keys [lit shadow pass?]} (mac/pixel-oracle lowered pixels width height)]
      (println (str "EARTH_MOON_READBACK tick=" tick " lit=" lit " shadow=" shadow))
      (b/check! pass? "Earth/Moon pixel oracle failed")
      (save! tick pixels)
      (println (str "EARTH_MOON_WINDOWS tick=" tick " presented=PASS hemisphere=PASS texture-tint=PASS pixel=PASS"))
      pixels)))


(.mkdirs out)


(defn capture!
  [tick]
  (let [ctx (send-bytes! "create_context" (b/encode-descriptor :context {} :native-layout-1))]
    (try
      (call! "attach_surface" ctx (int 2) (int width) (int height) nil 0)
      (render! ctx tick)
      (finally (call! "destroy_context" ctx)))))


(b/check! (not (java.util.Arrays/equals ^bytes (capture! 0) ^bytes (capture! 120))) "Identical frames")
(println "EARTH_MOON_WINDOWS motion=PASS frames=2 readback=offscreen textures=procedural")
