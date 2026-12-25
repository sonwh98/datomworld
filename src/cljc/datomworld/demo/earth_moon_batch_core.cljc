(ns datomworld.demo.earth-moon-batch-core
  "Shared GPU command stream for the Earth/Moon hosts."
  (:require [dao.nao.wgpu :as gpu]
            [dao.jing :as jing]
            [dao.stream :as stream]
            #?(:cljd ["dart:convert" :as convert]
               :default [dao.stream.base64 :as base64])
            [dao.host.bytes :as bytes]
            [dao.postgraphics.canvas :as plan]
            [datomworld.demo.earth-moon-mac :as mac]
            [datomworld.demo.windowed-refusals :as refusals]
            #?(:jolt [jolt.scheme :as scheme]))
  #?(:cljd (:import ["dart:typed_data" ByteData])))


(def f32-bits
  #?(:cljd (fn [x] (let [bd (ByteData. 4)] (.setFloat32 bd 0 x) (.getUint32 bd 0)))
     :jolt (scheme/eval-string "(lambda (x) (let ([v (inexact x)]) (if (flnan? v) #x7fc00000 (let ([b (make-bytevector 4)]) (bytevector-ieee-single-set! b 0 v (endianness little)) (bytevector-u32-ref b 0 (endianness little))))))")
     :clj #(Float/floatToIntBits (float %))
     :cljs (fn [x]
             (let [buf (js/ArrayBuffer. 4)]
               (aset (js/Float32Array. buf) 0 x)
               (aget (js/Uint32Array. buf) 0)))))


(def config {:f32-bits f32-bits})


(def limits
  {:min_uniform_buffer_offset_alignment 256
   :min_storage_buffer_offset_alignment 256
   :max_storage_buffer_binding_size 134217728})


(def max-consecutive-occlusion-skips 10000)


(defn open-device!
  ([window] (open-device! window {}))
  ([window {:keys [facts] :as options}]
   (let [events (atom [])
         writer (reify stream/IDaoStreamWriter
                  (append!
                    [_ fact]
                    (swap! events conj fact)
                    (stream/outcome-result :dao.stream/ok)))
         device (gpu/open-stream
                  (merge options {:identity :earth-moon :surfaces {:main window}}
                         (if facts
                           {:facts (assoc facts :writer writer) :admission (:admission facts)}
                           {:facts writer})))]
     (when-not (some #(= :dao.nao.wgpu/ready (:dao.nao.wgpu/event %)) @events)
       (stream/close! device)
       (throw (ex-info "Device unavailable" {:facts @events})))
     {:device device :facts events :refs (atom {}) :generation (atom 0)})))


(defn put!
  [send {:keys [refs generation] :as ctx} id descriptor]
  (let [old (get @refs id)
        revision [(inc (get (:revision old) 0 0)) 0]]
    (send ctx (cond-> (assoc descriptor :dao.nao.wgpu/op :dao.nao.wgpu/resource :dao.nao.wgpu/action :put
                             :dao.nao.wgpu/id id :dao.nao.wgpu/next-revision revision)
                old (assoc :dao.nao.wgpu/generation (:generation old) :dao.nao.wgpu/expected-revision (:revision old))))
    (swap! refs assoc id {:resource id :generation (swap! generation inc) :revision revision})
    id))


(defn buffer!
  [send ctx _state key usage data]
  (put! send ctx key {:dao.nao.wgpu/kind :buffer :dao.nao.wgpu/usage #{:copy-dst usage}
                      :dao.nao.wgpu/size (bytes/length data) :dao.nao.wgpu/data data}))


(defn put-depth!
  [send ctx extent]
  (put! send ctx :depth {:dao.nao.wgpu/kind :texture :dao.nao.wgpu/format :depth32float
                         :dao.nao.wgpu/usage #{:render-attachment} :dao.nao.wgpu/extent extent}))


(defn configure!
  [send ctx state metrics]
  (let [generation (inc (:surface-generation @state 0))
        extent [(:pixel-width metrics) (:pixel-height metrics)]]
    (send ctx {:dao.nao.wgpu/op :dao.nao.wgpu/surface :dao.nao.wgpu/action :configure
               :dao.nao.wgpu/slot :main :dao.nao.wgpu/generation generation
               :dao.nao.wgpu/extent extent :dao.nao.wgpu/format :bgra8unorm
               :dao.nao.wgpu/alpha :opaque :dao.nao.wgpu/transfer :srgb})
    ;; Surface configuration leaves depth live. Replace it using its committed ref.
    (put-depth! send ctx (conj extent 1))
    (swap! state assoc :metrics metrics :surface-generation generation)))


(defn install-program!
  [send ctx]
  (let [code (mac/mesh-shader 1)]
    (send ctx {:dao.nao.wgpu/op :dao.nao.wgpu/program :dao.nao.wgpu/id :mesh
               :dao.nao.wgpu/wgsl code :dao.nao.wgpu/digest (jing/blake3 code)
               :dao.nao.wgpu/bindings [[[0 0] :uniform #{:vertex} {:min-size 192}]
                                       [[1 0] :texture #{:fragment} {:sample :float :dim :2d}]
                                       [[1 1] :sampler #{:fragment} {:kind :filtering}]
                                       [[2 0] :read-only-storage #{:fragment} {:min-size 96}]]
               :dao.nao.wgpu/vertex [{:stride 48 :step :vertex
                                      :attrs [[0 0 :float32x3] [1 12 :float32x2]
                                              [2 20 :float32x3] [3 32 :float32x4]]}]})))


(defn textures!
  [send ctx state assets]
  (swap! state assoc :texture-mode (if (seq assets) "real" "procedural"))
  (reduce (fn [cache kind]
            (let [resource (or (get assets kind) (mac/texture kind 128 64))
                  {:keys [width height data-bytes]} resource]
              (put! send ctx kind {:dao.nao.wgpu/kind :texture :dao.nao.wgpu/format :rgba8unorm
                                   :dao.nao.wgpu/extent [width height 1] :dao.nao.wgpu/usage #{:sampled :copy-dst}
                                   :dao.nao.wgpu/layout {:bytes-per-row (* width 4) :rows-per-image height}
                                   :dao.nao.wgpu/data data-bytes})
              (assoc cache kind resource))) {} [:earth :moon :ring]))


(defn write-ref!
  [refs id]
  (let [{:keys [revision] :as r} (get @refs id)
        next [(inc (first revision)) 0]]
    (swap! refs assoc-in [id :revision] next)
    (assoc (dissoc r :revision) :dao.nao.wgpu/expected-revision revision :dao.nao.wgpu/next-revision next)))


(defn- presentation
  [{:keys [refs]} state lowered slices req]
  (let [i (atom -1)
        ;; Pass steps see earlier writes, but a refused reservation publishes none.
        planned (atom @refs)
        offscreen (:offscreen @state)
        draw-op (fn [draw]
                  (let [kind (get-in draw [:texture :key])
                        {:keys [uniform-offset light-offset]} (nth slices (swap! i inc))]
                    {:program :mesh :entry {:vertex "vs_main" :fragment "fs_main"}
                     :dao.nao.wgpu/stencil-reference 0
                     :vertices {0 (get @refs [kind :vertex])}
                     :index (assoc (get @refs [kind :index]) :format :uint32)
                     :bind {[0 0] (assoc (:uniform @refs) :offset [uniform-offset 0] :size 192)
                            [1 0] (get @refs kind)
                            [1 1] {:sampler {:min :linear :mag :linear}}
                            [2 0] (assoc (:lights @refs) :offset [light-offset 0] :size (* 4 (count (mac/light-floats draw))))}
                     :state {:targets [{:format (if offscreen :rgba8unorm :bgra8unorm)
                                        :blend {:color {:operation :add :src-factor :src-alpha :dst-factor :one-minus-src-alpha}
                                                :alpha {:operation :add :src-factor :one :dst-factor :one-minus-src-alpha}}}]
                             :depth-stencil {:format :depth32float :write? (boolean (:depth-write draw))
                                             :compare (if (:depth-test draw) :less-equal :always)}}
                     :draw {:indexed? true :count (get-in @state [:resources kind :index-count])}}))
        steps (mapv (fn [{:keys [color depth draws]}]
                      {:kind :render
                       :colors [{:target (if offscreen (write-ref! planned :output) :surface)
                                 :load (:load color) :store (:store color) :clear (or (:clear-value color) [0 0 0 1])}]
                       :depth-stencil {:target (write-ref! planned :depth) :depth-load (:load depth)
                                       :depth-store (:store depth) :depth-clear (or (:clear-value depth) 1)}
                       :ops (mapv draw-op draws)}) (:passes lowered))
        command (cond-> {:dao.nao.wgpu/op :dao.nao.wgpu/pass :dao.nao.wgpu/steps steps}
                  (not offscreen) (assoc :dao.nao.wgpu/present? true :dao.nao.wgpu/attempt [:frame req]
                                         :dao.nao.wgpu/surface {:slot :main :generation (:surface-generation @state)}))]
    {:command command :refs @planned}))


(defn- settle-present!
  [configure {:keys [refs] :as ctx} state planned facts]
  (let [offscreen (:offscreen @state)
        outdated (some #(when (= :outdated (:dao.nao.wgpu/result %)) %) facts)]
    ;; An outdated presentation can also follow submission. Only submission
    ;; commits the writes, independently of whether the window displayed them.
    (when (some #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts)
      (reset! refs planned))
    (cond
      (refusals/occlusion-refusal? facts)
      (do (swap! state update :skipped-frames (fnil inc 0))
          (swap! state update :occluded (fnil inc 0))
          (swap! state update :occluded-skips (fnil inc 0))
          (if (> (get @state :occluded-skips 0) max-consecutive-occlusion-skips)
            (throw (ex-info "Persistent occlusion refusals"
                            {:facts facts
                             :occluded (get @state :occluded 0)
                             :occluded-skips (get @state :occluded-skips 0)
                             :cap max-consecutive-occlusion-skips}))
            :skipped))
      (or outdated (refusals/stale-refusal? facts))
      (do (swap! state update :skipped-frames (fnil inc 0))
          (swap! state update :stale-skips (fnil inc 0))
          (println (str "EARTH_MOON_STALE_SKIP seq=" (:dao.nao.wgpu/request
                                                       (or outdated (first (filter #(= :dao.nao.wgpu/refused (:dao.nao.wgpu/event %)) facts))))))
          (when-not offscreen
            (configure ctx state (:metrics @state)))
          (if (> (get @state :stale-skips 0) 50)
            (throw (ex-info "Persistent stale refusals (surface generation mismatch?)"
                            {:facts facts}))
            :skipped))
      (and offscreen (not-any? #(= :dao.nao.wgpu/submitted (:dao.nao.wgpu/event %)) facts))
      :skipped
      :else
      (do (when-not (or offscreen (some #(= :ok (:dao.nao.wgpu/result %)) facts))
            (throw (ex-info "Presentation failed" {:facts facts})))
          (swap! state assoc :stale-skips 0 :occluded-skips 0)
          :presented))))


(defn submit-present!
  [send configure ctx state lowered slices req]
  (let [{:keys [command refs]} (presentation ctx state lowered slices req)]
    (settle-present! configure ctx state refs
                     (send ctx command {:allow-occluded true :allow-stale true}))))


(defn readback!
  [send ctx width height]
  (let [events (send ctx {:dao.nao.wgpu/op :dao.nao.wgpu/readback :dao.nao.wgpu/format :rgba8unorm
                          :dao.nao.wgpu/source (assoc (:output @(:refs ctx)) :rect [0 0 width height])})
        fact (first (filter :dao.nao.wgpu/data events))]
    (when fact
      (let [data (:dao.nao.wgpu/data fact)
            padded #?(:cljd (convert/base64Decode data)
                      :default (base64/decode data))
            pitch (* width 4)
            out (bytes/alloc (* height pitch))]
        (dotimes [y height]
          (bytes/copy! padded (* y (:dao.nao.wgpu/stride fact)) out (* y pitch) pitch))
        out))))


(defn- prepare-frame!
  [send ctx state cache caps frame]
  (let [lowered (plan/project frame (mac/viewport-config (:metrics @state) cache))
        draws (vec (mapcat :draws (:passes lowered)))
        _ (doseq [draw draws]
            (let [kind (get-in draw [:texture :key])
                  op (:op draw)
                  previous (get-in @state [:mesh-cache kind])
                  same-mesh? (and previous
                                  (identical? (:vertices op) (:vertices previous))
                                  (identical? (:normals op) (:normals previous))
                                  (= (:fill op) (:fill previous)))]
              (when-not same-mesh?
                (let [mesh (mac/mesh-resource config draw (:index-bytes previous))
                      vertex (buffer! send ctx state [kind :vertex] :vertex (:vertex-bytes mesh))
                      index (or (get-in @state [:resources kind :index-id])
                                (buffer! send ctx state [kind :index] :index (:index-bytes mesh)))]
                  (swap! state assoc-in [:mesh-cache kind]
                         (assoc mesh :vertices (:vertices op) :normals (:normals op) :fill (:fill op)))
                  (swap! state update-in [:resources kind] merge
                         {:vertex-id vertex :index-id index :index-count (:index-count mesh)})))))
        arenas (mac/arenas config draws caps)
        _ (buffer! send ctx state :uniform :uniform (:uniform-bytes arenas))
        _ (buffer! send ctx state :lights :storage (:light-bytes arenas))
        req (:next-req @state)]
    (swap! state update :next-req inc)
    (assoc (presentation ctx state lowered (:slices arenas) req) :lowered lowered :req req)))


(defn finish-frame!
  [configure ctx state {:keys [refs lowered req]} facts]
  (let [outcome (settle-present! configure ctx state refs facts)]
    (when (= :presented outcome)
      (swap! state assoc :last-lowered lowered))
    (cond-> {:req-id req :device-epoch 0 :outcome outcome}
      (= :presented outcome) (assoc :geometry-report (:geometry-report lowered)))))


(defn present-frame!
  "The deferred arity sends resource commands and returns the presentation
   command for a host that will call finish-frame! with its eventual facts."
  ([send ctx state cache caps frame]
   (prepare-frame! send ctx state cache caps frame))
  ([send configure ctx state cache caps frame]
   (try
     (let [{:keys [command] :as prepared} (prepare-frame! send ctx state cache caps frame)]
       (finish-frame! configure ctx state prepared (send ctx command {:allow-occluded true :allow-stale true})))
     (catch #?(:cljd Object :cljs :default :default Exception) e
       (if (nil? (:dao.postgraphics/reason (ex-data e)))
         {:req-id 0 :device-epoch 0 :outcome :fatal-error :error e}
         (throw e))))))
