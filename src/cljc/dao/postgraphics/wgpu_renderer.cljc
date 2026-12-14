(ns dao.postgraphics.wgpu-renderer
  "Portable W1 rendering policy. Pure encode-frame plus directional stream driver.
   FIFO resource prerequisites need no round trips (r4 §7.1)."
  (:require [dao.postgraphics.binary :as b]
            [dao.postgraphics.constructed :as constructed]
            [dao.host.bytes :as bytes]
            [dao.host.hash :as hash]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.path :as path]
            [dao.postgraphics.font :as font]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.packing :as pack]
            [dao.postgraphics.terminal :as terminal]
            [dao.postgraphics.validation :as v]
            [dao.stream :as stream]))


(defn initial-state
  [config]
  {:config (merge {:supports-image? true} config) :ready? false :primary-surface-id (:primary-surface-id config :primary) :surfaces {}
   :next-req 1 :next-res 1 :pipeline-ids {}
   :target-pool {} :persistent-targets {} :external-textures {} :detached-generations {} :pending-lifecycle {}
   :static-buffers {} :transient-buffers {} :transient-requests {} :transient-pending {}
   :static-textures {} :geometry-cache {} :outbound-pending []
   :sampler-ids {} :texture-views {} :pending-buffer-writes {} :logical-resources {} :retired-textures #{}
   :residency {:gpu-texture-bytes 0 :cpu-recovery-bytes 0} :texture-bytes {}
   :residency-buckets {:live-bytes 0 :pending-create-bytes 0 :quarantined-destroy-bytes 0 :reserved-bytes 0}
   :texture-ledger {} :evicting-resources {} :frame-seq 0 :alloc-seq 0
   :pending-view-creates {} :pending-target-reqs {} :pending-target-creates {} :failed-frames {}
   :in-flight-fenced {} :in-flight-unfenced {} :completed-watermark 0 :awaiting-drain nil :awaiting-eviction nil
   :atlases {} :atlas-readers {} :awaiting-atlas-write nil :atlas-events []})


(defn- wire-profile
  [s]
  (or (get-in s [:config :wire-profile])
      (when (= 2 (get-in s [:capabilities :version])) :layout-2)
      :legacy-mock))


(def ^:private draw-2d-kinds
  #{:draw/fill-rect :draw/stroke-rect :draw/fill-circle :draw/stroke-circle
    :draw/path :draw/image :draw/text :draw/mesh-2d})


(def ^:private draw-3d-kinds
  #{:draw3d/mesh :draw3d/triangles :draw3d/lines})


(def ^:private layout-2-only-caps
  #{:stencil-clip :instanced-2d :msdf-glyph :mesh-2d
    :write-texture-region :mesh-3d-lit :mesh-3d-shadowed
    :layout-2-post :lru-eviction})


(defn- draw-font-atlas
  [draw]
  (or (:font/atlas draw) (get-in draw [:op :font/atlas])))


(defn- shadow-material-unsupported?
  [draw]
  (and (= :draw3d/mesh (:op/kind draw))
       (get-in draw [:op :shadow/source])
       (or (:texture draw) (:lighting-enabled draw))))


(defn frame-supported?
  "Whole-frame capability predicate (v10 §2.5). Evaluated before minting any
   resource effects or executing any pass so unsupported frames fail atomically
   with :wgpu/unsupported and zero side effects."
  [caps lowered]
  (cond
    (and (not (true? (:stencil-clip-post caps)))
         (some #(and (= :draw/post (:op/kind %))
                     (or (:stencil-clip %) (seq (:stencil-clips %))))
               (mapcat :draws (:passes lowered))))
    {:supported? false :capability :stencil-clip-post
     :reason "Backend does not support stencil-clipped post-processing"}

    (nil? caps)
    {:supported? true}

    :else
    (let [l2-caps? (>= (or (:version caps) 0) 2)
          cap? (fn [k]
                 (if (contains? caps k)
                   (boolean (get caps k))
                   (or (not (contains? layout-2-only-caps k)) l2-caps?)))
          passes (:passes lowered)
          draws (into [] (mapcat :draws) passes)
          has-offscreen? (boolean (some #(not= :default (:target % :default)) passes))
          has-2d-before-3d? (loop [seen-2d? false ds draws]
                              (if-let [d (first ds)]
                                (let [k (:op/kind d)]
                                  (cond
                                    (and seen-2d? (contains? draw-3d-kinds k)) true
                                    (contains? draw-2d-kinds k) (recur true (next ds))
                                    :else (recur seen-2d? (next ds))))
                                false))
          has-stencil? (boolean (some #(or (:stencil-clip %) (seq (:stencil-clips %))) draws))
          has-instanced? (boolean (some #(seq (get-in % [:op :instances])) draws))
          has-mesh-2d? (boolean (some #(= :draw/mesh-2d (:op/kind %)) draws))
          has-msdf? (boolean (some #(and (= :draw/text (:op/kind %))
                                         (or (= :msdf (or (get-in % [:font/atlas :atlas/kind])
                                                          (get-in % [:op :font/atlas :atlas/kind])))
                                             (pos? (or (:halo-width %)
                                                       (get-in % [:op :halo-width])
                                                       0))))
                                   draws))
          has-lit-3d? (boolean (some #(and (= :draw3d/mesh (:op/kind %)) (:lighting-enabled %)) draws))
          has-shadowed-3d? (boolean (some #(and (= :draw3d/mesh (:op/kind %))
                                                (some? (get-in % [:op :shadow/source])))
                                          draws))
          has-post? (boolean (some #(= :draw/post (:op/kind %)) draws))
          has-region-write? (boolean (or (:write-texture-region? lowered) (seq (:atlas-updates lowered))))
          has-lru? (boolean (:lru-eviction? lowered))]
      (cond
        (some shadow-material-unsupported? draws)
        {:supported? false :capability :mesh-3d-shadowed
         :reason :shadowed-mesh-requires-untextured-unlit}
        (and (:mesh-3d-light-limit caps)
             (some #(and (= :draw3d/mesh (:op/kind %)) (:lighting-enabled %)
                         (> (count (:lights %)) (:mesh-3d-light-limit caps))) draws))
        {:supported? false :capability :mesh-3d-lit :reason :mesh-light-limit-exceeded}
        (and has-offscreen? (not (cap? :offscreen-target-transitions)))
        {:supported? false :capability :offscreen-target-transitions
         :reason "Backend does not support offscreen target transitions"}
        (and has-2d-before-3d? (not (cap? :mixed-2d-3d-order)))
        {:supported? false :capability :mixed-2d-3d-order
         :reason "Backend does not support mixed 2D/3D draw ordering"}
        (and has-stencil? (not (cap? :stencil-clip)))
        {:supported? false :capability :stencil-clip
         :reason "Backend does not support stencil clipping"}
        (and has-instanced? (not (cap? :instanced-2d)))
        {:supported? false :capability :instanced-2d
         :reason "Backend does not support instanced 2D rendering"}
        (and has-mesh-2d? (not (cap? :mesh-2d)))
        {:supported? false :capability :mesh-2d
         :reason "Backend does not support 2D mesh rendering"}
        (and has-msdf? (not (cap? :msdf-glyph)))
        {:supported? false :capability :msdf-glyph
         :reason "Backend does not support MSDF glyph rendering"}
        (and (false? (:custom-font-atlas caps (not= 1 (:version caps))))
             (some #(and (= :draw/text (:op/kind %))
                         (not (font/embedded-atlas? (draw-font-atlas %))))
                   draws))
        {:supported? false :capability :custom-font-atlas
         :reason "Backend supports only default font text"}

        (and (false? (:gpu-font-atlas caps))
             (some #(and (= :draw/text (:op/kind %))
                         (vector? (:atlas/texture (draw-font-atlas %))))
                   draws))
        {:supported? false :capability :gpu-font-atlas
         :reason "Browser WebGPU requires a static map for :font/atlas :atlas/texture"}

        (and has-lit-3d? (not (cap? :mesh-3d-lit)))
        {:supported? false :capability :mesh-3d-lit
         :reason "Backend does not support lit 3D meshes"}
        (and has-shadowed-3d? (not (cap? :mesh-3d-shadowed)))
        {:supported? false :capability :mesh-3d-shadowed
         :reason "Backend does not support shadowed 3D meshes"}
        (and has-post? (not (cap? :layout-2-post)))
        {:supported? false :capability :layout-2-post
         :reason "Backend does not support layout-2 post-processing"}
        (and has-region-write? (not (cap? :write-texture-region)))
        {:supported? false :capability :write-texture-region
         :reason "Backend does not support partial texture region writes"}
        (and has-lru? (not (cap? :lru-eviction)))
        {:supported? false :capability :lru-eviction
         :reason "Backend does not support LRU texture eviction"}
        :else {:supported? true}))))


(defn- mint
  [s k]
  (let [id (get s k)] (when-not (b/id? id) (v/reject! :resource-exhausted "Logical ID exhausted"))
       [(update s k inc) id]))


(defn- effect
  [s kind data]
  (let [[s id] (mint s :next-req)]
    [s (merge {:effect kind :req/id id :device-epoch (:device-epoch s)} data)]))


(defn- resource
  [s kind data]
  (let [[s id] (mint s :next-res) [s e] (effect s kind (assoc data :res/id id))]
    [s id [e]]))


(defn- retain-cpu?
  [s resource]
  (let [r-opt (:resource/retain-cpu? resource)
        c-opt (get-in s [:config :resource/retain-cpu?])]
    (cond
      (some? r-opt) (boolean r-opt)
      (some? c-opt) (boolean c-opt)
      :else true)))


(defn- buffer
  ;; v10 §3.2.1: typed physical buffer key [role usage repr logical-key].
  ;; In zero-CPU-retention mode (:resource/retain-cpu? false), packed :bytes
  ;; are dropped on :wgpu/ok ack of the :wgpu/write-buffer request.
  ([s usage data] (buffer s :generic usage :raw (bytes/to-vector data) data nil))
  ([s role usage repr logical-key data geom-key]
   (let [retain? (retain-cpu? s nil)
         key [role usage repr logical-key]]
     (if-let [id (get-in s [:static-buffers key :id])]
       [s id []]
       (let [data (or (get-in s [:static-buffers key :bytes]) data)
             [s id effects] (resource s :wgpu/create-buffer {:usage usage :size (bytes/length data)})
             [s write] (effect s :wgpu/write-buffer {:res/id id :offset 0 :data-bytes data})
             s (cond-> (assoc-in s [:static-buffers key] {:id id :bytes data :retain-cpu? retain?})
                 (not retain?) (assoc-in [:pending-buffer-writes (:req/id write)]
                                         {:buffer-key key :geom-key geom-key}))]
         [s id (conj effects write)])))))


(def ^:private default-transient-inflight-frames 16)
(def ^:private default-transient-grace-frames 4)


(defn- transient-ids
  [s]
  (into #{} (keep (fn [entry] (when (= :live (:state entry)) (:res/id entry))))
        (vals (:transient-buffers s))))


(defn- transient-inflight-count
  [s]
  (let [ids (transient-ids s)]
    (count (filter #(some ids (:res-ids %)) (vals (:in-flight-unfenced s))))))


(defn- transient-buffer
  [s role usage data]
  (let [key [role usage (bytes/to-vector (hash/sha256-bytes data))]
        frame (:frame-seq s)]
    (if-let [id (get-in s [:transient-buffers key :res/id])]
      [(assoc-in s [:transient-buffers key :last-used-frame] frame) id []]
      (do
        (when (and (not (get-in s [:capabilities :gpu-completion-events]))
                   (false? (get-in s [:capabilities :blocking-drain]))
                   (>= (+ (transient-inflight-count s) (count (:transient-pending s)))
                       (get-in s [:config :transient-inflight-frames] default-transient-inflight-frames)))
          (throw (ex-info "Transient upload buffer budget exceeded"
                          {:dao.postgraphics/reason :wgpu/resource-budget-exceeded
                           :code -7 :budget :transient-buffers})))
        (let [size (bytes/length data)
              [s id [create]] (resource s :wgpu/create-buffer {:usage usage :size size})
              [s write] (effect s :wgpu/write-buffer {:res/id id :offset 0 :data-bytes data})]
          [(-> s
               (assoc-in [:transient-buffers key] {:res/id id :bytes size :last-used-frame frame :state :live})
               (assoc-in [:transient-requests (:req/id create)] {:key key :id id})
               (assoc-in [:transient-requests (:req/id write)] {:key key :id id}))
           id [create write]])))))


(defn- reap-transient-buffers
  [s current-ids]
  (let [pinned (into current-ids (mapcat :res-ids)
                     (concat (vals (:transient-pending s))
                             (vals (:in-flight-unfenced s))
                             (keep (fn [[seq-no entry]]
                                     (when (> seq-no (:completed-watermark s)) entry))
                                   (:in-flight-fenced s))))
        cutoff (- (:frame-seq s) (get-in s [:config :transient-grace-frames] default-transient-grace-frames))]
    (reduce (fn [[s effects] [key {:keys [state last-used-frame] id :res/id :as entry}]]
              (if (and (= :live state) (<= last-used-frame cutoff) (not (contains? pinned id)))
                (let [[s destroy] (effect s :wgpu/destroy-resource {:res/id id})]
                  ;; Keep the old allocation charged while freeing its digest for future uploads.
                  [(-> s
                       (update :transient-buffers dissoc key)
                       (assoc-in [:transient-buffers id] (assoc entry :state :destroying))
                       (assoc-in [:transient-requests (:req/id destroy)] {:key id :id id :destroy? true}))
                   (conj effects destroy)])
                [s effects]))
            [s []] (sort-by (comp :res/id val) (:transient-buffers s)))))


(defn- queue-transient-reap
  [s]
  (let [[s effects] (reap-transient-buffers s #{})]
    (update s :outbound-pending into effects)))


(defn- handle-transient-request
  [s req-id tag]
  (let [{:keys [key id destroy?]} (get-in s [:transient-requests req-id])
        s (update s :transient-requests dissoc req-id)]
    (cond
      (not= id (get-in s [:transient-buffers key :res/id])) s
      (and destroy? (not= tag :wgpu/ok))
      (assoc-in s [:transient-buffers key :state] :destroy-failed)
      (or destroy? (not= tag :wgpu/ok))
      (update s :transient-buffers dissoc key)
      :else s)))


(defn- pipeline
  ([s kind color-format depth-attachment depth-state sample-count]
   (pipeline s kind color-format depth-attachment depth-state sample-count 0 0))
  ([s kind color-format depth-attachment depth-state sample-count blend-mode stencil-mode]
   (let [profile (wire-profile s)
         key [kind color-format (get-in s [:surfaces (:encoding-surface s) :surface-format])
              depth-attachment depth-state 0 sample-count blend-mode stencil-mode]]
     (if-let [id (get-in s [:pipeline-ids key])]
       [s id []]
       (let [[s id fx] (resource s :wgpu/create-pipeline
                                 {:cfg-bytes (b/encode-cfg {:kind kind :color-format color-format
                                                            :depth-attachment depth-attachment :depth-state depth-state
                                                            :sample-count sample-count
                                                            :blend-mode blend-mode
                                                            :stencil-mode stencil-mode}
                                                           profile)})]
         [(assoc-in s [:pipeline-ids key] id) id fx])))))


(defn- bucket-key
  [bucket]
  (case bucket
    :live :live-bytes
    :pending-create :pending-create-bytes
    :quarantined :quarantined-destroy-bytes))


(defn- texture-format-bytes-per-pixel
  [format]
  (case format
    (:rgba8 1 :bgra8 2 :depth 5 :depth-stencil 6) 4
    (:rgba16f 3) 8
    (:rgba32f 4) 16
    (:r8 7) 1
    (:rg8 8) 2
    4))


(defn- texture-gpu-bytes
  [width height format mip-count sample-count]
  (let [sc (or sample-count 1)
        mc (or mip-count 1)]
    (if (or (contains? b/compressed-texture-formats format)
            (contains? b/format-code->compressed format))
      (* sc (reduce + 0 (map #(b/compressed-mip-byte-length format width height %) (range mc))))
      (let [bpp (texture-format-bytes-per-pixel format)]
        (* sc (reduce + 0 (map (fn [mip]
                                 (* (max 1 (bit-shift-right width mip))
                                    (max 1 (bit-shift-right height mip))
                                    bpp))
                               (range mc))))))))


(defn- ledger-add
  [s tex-id {:keys [bytes bucket evictable? cache-key child-views logical-id revision]}]
  (let [seq-no (inc (:alloc-seq s 0))
        b (or bucket :live)
        entry {:bytes bytes :bucket b :evictable? (boolean evictable?)
               :cache-key cache-key :child-views (set child-views)
               :last-used-frame (:frame-seq s 0) :alloc-seq seq-no
               :logical-id logical-id :revision revision}]
    (-> s
        (assoc :alloc-seq seq-no)
        (assoc-in [:texture-ledger tex-id] entry)
        (update-in [:residency-buckets (bucket-key b)] (fnil + 0) bytes))))


(defn- ledger-move
  [s tex-id new-bucket]
  (if-let [{:keys [bytes bucket]} (get-in s [:texture-ledger tex-id])]
    (if (= bucket new-bucket)
      s
      (-> s
          (assoc-in [:texture-ledger tex-id :bucket] new-bucket)
          (update-in [:residency-buckets (bucket-key bucket)] (fnil - 0) bytes)
          (update-in [:residency-buckets (bucket-key new-bucket)] (fnil + 0) bytes)))
    s))


(defn- ledger-remove
  [s tex-id]
  (if-let [{:keys [bytes bucket]} (get-in s [:texture-ledger tex-id])]
    (-> s
        (update :texture-ledger dissoc tex-id)
        (update-in [:residency-buckets (bucket-key bucket)] (fnil - 0) bytes))
    s))


(defn- ledger-add-child-view
  [s tex-id view-id]
  (if (contains? (:texture-ledger s) tex-id)
    (update-in s [:texture-ledger tex-id :child-views] (fnil conj #{}) view-id)
    s))


(defn- ledger-touch
  [s tex-id]
  (if (contains? (:texture-ledger s) tex-id)
    (assoc-in s [:texture-ledger tex-id :last-used-frame] (:frame-seq s 0))
    s))


(defn- total-accounted-gpu-bytes
  [s]
  (let [{:keys [live-bytes pending-create-bytes quarantined-destroy-bytes reserved-bytes]} (:residency-buckets s)]
    (+ (or live-bytes 0) (or pending-create-bytes 0)
       (or quarantined-destroy-bytes 0) (or reserved-bytes 0))))


(defn- register-pending-target-tex
  [s tex-id req-id view-req view-id bytes]
  (-> s
      (ledger-add tex-id {:bytes bytes :bucket :live :evictable? false :child-views #{view-id}})
      (assoc-in [:pending-target-creates tex-id]
                {:parent-req req-id :view-req view-req :view-id view-id
                 :pending-reqs #{req-id view-req}})
      (assoc-in [:pending-target-reqs req-id] tex-id)
      (assoc-in [:pending-target-reqs view-req] tex-id)))


(defn- allocate-surface-depth-stencil
  [s width height]
  (let [profile (wire-profile s)
        [s depth fx] (resource s :wgpu/create-texture
                               {:desc-bytes (b/encode-descriptor :texture
                                                                 {:width width :height height :format 6 :usage 2 :sample-count 1}
                                                                 profile)})
        [s depth-view fx2] (resource s :wgpu/create-texture-view
                                     {:texture-id depth :desc-bytes (b/encode-descriptor :view {:aspect 0} profile)})
        d-bytes (texture-gpu-bytes width height 6 1 1)
        s (register-pending-target-tex s depth (:req/id (first fx)) (:req/id (first fx2)) depth-view d-bytes)]
    [s {:color-id 0 :depth-id depth-view :format 0 :sample-count 1 :depth-format 6
        :texture-ids [depth] :resource-ids [depth-view depth]}
     (into fx fx2)]))


(defn- allocate-target
  [s {:keys [width height format mipmap sample-count persistent? depth-format]}]
  (when mipmap (v/reject! :unsupported-op "W1 target mip generation requires W4"))
  (let [profile (wire-profile s)
        sc (or sample-count 1)
        fmt (case format :rgba8 1 :rgba16f 3 :rgba32f 4 :depth 5
                  (v/reject! :unsupported-op "Unsupported target format"))
        d-fmt (if (= fmt 5) 5 (or depth-format 5))
        _ (when (and (= 4 sc)
                     (or (not (contains? (get-in s [:capabilities :msaa-4x-formats]) fmt))
                         (and (not= fmt 5)
                              (not (contains? (get-in s [:capabilities :msaa-4x-formats]) d-fmt)))))
            (throw (ex-info "[wgpu/unsupported] Format does not support 4x MSAA"
                            {:dao.postgraphics/reason :wgpu/unsupported :event :wgpu/unsupported :code -8
                             :format format :sample-count sc})))
        usage (if (and persistent? (= :layout-2 profile)) 22 6)
        [s tex fx] (resource s :wgpu/create-texture {:desc-bytes (b/encode-descriptor :texture {:width width :height height :format fmt :usage usage :sample-count sc} profile)})
        [s view fx2] (resource s :wgpu/create-texture-view {:texture-id tex :desc-bytes (b/encode-descriptor :view {:aspect (if (= fmt 5) 1 0)} profile)})
        [s depth fx3] (if (= fmt 5) [s tex []]
                          (resource s :wgpu/create-texture {:desc-bytes (b/encode-descriptor :texture {:width width :height height :format d-fmt :usage 2 :sample-count sc} profile)}))
        [s depth-view fx4] (if (= fmt 5) [s view []]
                               (resource s :wgpu/create-texture-view {:texture-id depth :desc-bytes (b/encode-descriptor :view {:aspect (if (= d-fmt 6) 0 1)} profile)}))
        tex-bytes (texture-gpu-bytes width height fmt 1 sc)
        depth-bytes (when (not= fmt 5) (texture-gpu-bytes width height d-fmt 1 sc))
        s (register-pending-target-tex s tex (:req/id (first fx)) (:req/id (first fx2)) view tex-bytes)
        s (if depth-bytes
            (register-pending-target-tex s depth (:req/id (first fx3)) (:req/id (first fx4)) depth-view depth-bytes)
            s)]
    [s {:color-id (if (= fmt 5) -1 view) :depth-id depth-view :format (if (= fmt 5) 255 fmt)
        :sample-count sc :depth-format d-fmt
        :texture-ids (vec (distinct [tex depth]))
        :resource-ids (vec (distinct [view depth-view tex depth]))}
     (vec (concat fx fx2 fx3 fx4))]))


(defn- target
  ([s id registry] (target s id registry false))
  ([s id registry stencil?]
   (if (= id :default)
     (if-not stencil?
       [s {:color-id 0 :depth-id 0 :format 0 :sample-count 1 :depth-format 5} []]
       (let [sid (:encoding-surface s)
             {:keys [width height]} (get-in s [:surfaces sid])
             key [::surface-ds sid width height]]
         (if-let [allocation (get-in s [:target-pool key])]
           [s allocation []]
           (let [[s allocation effects] (allocate-surface-depth-stencil s width height)]
             [(assoc-in s [:target-pool key] allocation) allocation effects]))))
     (if-let [allocation (get-in s [:persistent-targets id :allocation])]
       [s allocation []]
       (let [{:keys [width height format mipmap sample-count] :as descriptor} (get registry id)
             surface (:encoding-surface s)
             xr? (= :xr-stereo (get-in s [:surfaces surface :surface/kind]))
             key (cond-> [id width height format mipmap sample-count]
                   xr? (conj surface)
                   stencil? (into (if xr? [:stencil] [nil :stencil])))
             descriptor (cond-> descriptor stencil? (assoc :depth-format 6))]
         (if-let [allocation (get-in s [:target-pool key])]
           [s allocation []]
           (let [[s allocation effects] (allocate-target s descriptor)]
             [(assoc-in s [:target-pool key] allocation) allocation effects])))))))


(def ^:private alpha-modes #{:opaque :premultiplied :postmultiplied})


(defn- surface-id
  [s message]
  (get message :surface/id (:primary-surface-id s)))


(defn- surface-error
  [id code event message]
  (ex-info message {:event event :code code :surface/id id}))


(defn- require-surface
  [s id]
  (or (get-in s [:surfaces id])
      (throw (surface-error id -11 :wgpu/error "Surface is not attached"))))


(def ^:private surface-terminal-keys
  [:pending-submission :lifecycle :ack-start-ms :ack-deadline-ms :append-accepted? :timestamp-ms])


(defn- on-surface
  "Use the surface's acknowledgement state with the shared ingress and signal lanes."
  [s id f]
  (if (= id (:primary-surface-id s))
    (f s)
    (let [primary (select-keys (:terminal s) surface-terminal-keys)
          local (get-in s [:surfaces id :terminal])
          s (f (update s :terminal #(merge (apply dissoc % surface-terminal-keys) local)))]
      (cond-> (update s :terminal #(merge (apply dissoc % surface-terminal-keys) primary))
        (get-in s [:surfaces id])
        (assoc-in [:surfaces id :terminal] (select-keys (:terminal s) surface-terminal-keys))))))


(defn- drop-surface-submission
  [s id]
  (on-surface s id #(update % :terminal terminal/drop-submission!)))


(declare release-eviction-reservation quarantine-destroy-batch-tex)


(defn- retire-target-tex
  [s tid]
  (if (contains? (:pending-target-creates s) tid)
    (assoc-in s [:pending-target-creates tid :drop-on-settle?] true)
    (quarantine-destroy-batch-tex s tid)))


(defn- retire-target-pool-keys
  [s keys-to-drop]
  (if (empty? keys-to-drop)
    s
    (let [s (reduce (fn [s k]
                      (reduce retire-target-tex s (get-in s [:target-pool k :texture-ids])))
                    s keys-to-drop)]
      (update s :target-pool #(apply dissoc % keys-to-drop)))))


(defn- detach-surface
  [s id]
  (let [s (if (and (:terminal s)
                   (or (= id (:primary-surface-id s)) (get-in s [:surfaces id])))
            (drop-surface-submission s id)
            s)
        ds-keys (filterv (fn [k] (and (vector? k) (= ::surface-ds (first k)) (= id (second k))))
                         (keys (:target-pool s)))]
    (cond-> (-> s
                (retire-target-pool-keys ds-keys)
                (update :surfaces dissoc id)
                (update :transient-pending
                        #(into {} (remove (fn [[_ entry]] (= id (:surface/id entry)))) %))
                (update :attaching-surfaces dissoc id))
      (= id (get-in s [:awaiting-eviction :surface/id])) release-eviction-reservation)))


(defn- surface-effect
  [s request]
  (when-not (and (:ready? s) (= (:device-epoch request) (:device-epoch s)))
    (v/reject! :not-ready "Surface request requires the active device epoch"))
  (let [id (surface-id s request)
        kind (:effect request)
        mode (:alpha-mode request :opaque)
        supported (get-in s [:capabilities :surface/alpha-modes id])]
    (when (and (= kind :wgpu/attach-surface)
               (or (not (contains? alpha-modes mode))
                   (and supported (not (some #{mode} supported)))))
      (throw (surface-error id -8 :wgpu/unsupported "Unsupported surface alpha mode")))
    (when (and (= kind :wgpu/attach-surface) (get-in s [:attaching-surfaces id]))
      (v/reject! :not-ready "Surface attachment is already pending"))
    (when (and (= kind :wgpu/detach-surface) (not (get-in s [:attaching-surfaces id])))
      (require-surface s id))
    (let [[s e] (effect s kind (cond-> (assoc (dissoc request :req/id) :surface/id id)
                                 (= kind :wgpu/attach-surface) (assoc :alpha-mode mode)))]
      (cond-> (update s :outbound-pending conj e)
        (= kind :wgpu/attach-surface) (assoc-in [:attaching-surfaces id] e)
        (= kind :wgpu/detach-surface) (detach-surface id)))))


(defn- target-effect
  "Translate a producer lifecycle request into device-queue resource effects.
   Call on the same serialized renderer state as step-until-blocked."
  [s {:keys [device-epoch target/id width height format mipmap? sample-count]
      :or {format :rgba8 mipmap? false sample-count 1} :as request}]
  (when-not (and (:ready? s) (= device-epoch (:device-epoch s)))
    (v/reject! "Persistent target request requires the active device epoch"))
  (when (or (get-in s [:terminal :pending-submission])
            (some #(get-in % [:terminal :pending-submission]) (vals (:surfaces s))))
    (v/reject! :not-ready "Persistent target request requires the current submission to settle"))
  (when-not (and (keyword? id) (not (#{:default :image/placeholder} id)))
    (v/reject! "Invalid persistent target id"))
  (let [entry (get-in s [:persistent-targets id])]
    (case (:effect request)
      :wgpu/create-persistent-target
      (do
        (when (or entry (not (and (integer? width) (pos? width)
                                  (integer? height) (pos? height) (boolean? mipmap?)
                                  (contains? #{1 4} sample-count)
                                  (not (and (= 4 sample-count) (= :depth format))))))
          (v/reject! "Duplicate persistent target or invalid descriptor"))
        (let [limit (get-in s [:capabilities :max_texture_dimension_2d])
              _ (when (and (integer? limit) (or (> width limit) (> height limit)))
                  (v/reject! :unsupported-op "Persistent target exceeds device texture limits"))
              d-fmt (if (and (= :layout-2 (wire-profile s))
                             (not= :depth format)
                             (or (= 1 sample-count)
                                 (contains? (get-in s [:capabilities :msaa-4x-formats]) 6)))
                      6 5)
              descriptor {:id id :width width :height height :format format :mipmap mipmap?
                          :sample-count sample-count :persistent? true :depth-format d-fmt}
              [s allocation effects] (allocate-target s descriptor)
              pending {:target/id id :allocation allocation}]
          (-> s
              (assoc-in [:persistent-targets id] (assoc descriptor :allocation allocation))
              (update :pending-lifecycle into (map (fn [effect] [(:req/id effect) pending]) effects))
              (update :outbound-pending into effects))))
      :wgpu/destroy-persistent-target
      (do
        (when-not entry (v/reject! "Unknown persistent target"))
        (reduce retire-target-tex
                (update s :persistent-targets dissoc id)
                (get-in entry [:allocation :texture-ids])))
      (v/reject! :unsupported-op "Unsupported renderer lifecycle effect"))))


(defn external-payload?
  [payload]
  (and (map? payload)
       (condp = (set (keys payload))
         #{:local/token} (lower/foreign-id? (:local/token payload))
         #{:cbor/bytes} (bytes/bytes? (:cbor/bytes payload))
         #{:hash/algorithm :hash/hex}
         (and (= :blake3 (:hash/algorithm payload))
              (string? (:hash/hex payload))
              (re-matches #"^[0-9a-fA-F]{64}$" (:hash/hex payload)))
         false)))


(declare destroy-resource)


(defn- external-effect
  [s {:keys [device-epoch foreign/id attachment/gen width height frame/payload] kind :effect}]
  (when-not (and (:ready? s) (= device-epoch (:device-epoch s))
                 (lower/foreign-id? id) (integer? gen) (pos? gen))
    (v/reject! "External texture request requires a logical ID, generation and active epoch"))
  (let [current (get-in s [:external-textures id])]
    (case kind
      :foreign-surface/detach
      (if (or (nil? current) (= gen (:attachment/gen current)))
        (let [s (if current (destroy-resource s (:res/id current)) s)]
          (-> s
              (update-in [:detached-generations id] (fnil max 0) gen)
              (update :external-textures dissoc id)))
        s)
      :wgpu/import-external-texture
      (do
        (when-not (and (integer? width) (pos? width) (integer? height) (pos? height)
                       (external-payload? payload)
                       (> gen (get-in s [:detached-generations id] 0))
                       (<= (:attachment/gen current gen) gen))
          (v/reject! "Invalid external texture descriptor or obsolete attachment generation"))
        (when-let [writer (and (:local/token payload) (:effect-writer s))]
          (when-not (and (satisfies? stream/IDaoStreamDescriptor writer)
                         (#{:dao.stream/ringbuffer :dao.stream/memory-log}
                          (get-in (stream/descriptor writer)
                                  [:dao.stream/descriptor :dao.stream/type])))
            (v/reject! "Local texture token requires a process-local transport")))
        (let [s (if current (destroy-resource s (:res/id current)) s)
              descriptor {:foreign/id id :attachment/gen gen :width width :height height}
              [s res-id [e]] (resource s kind (assoc descriptor :frame/payload payload))]
          (-> s
              (assoc-in [:external-textures id]
                        (assoc descriptor :res/id res-id :device-epoch device-epoch :req/id (:req/id e)))
              (update :outbound-pending conj e)))))))


(defn- detach-xr-surface
  [s id]
  (let [owned-keys (filterv (fn [k]
                              (and (vector? k)
                                   (or (and (= ::surface-ds (first k)) (= id (second k)))
                                       (and (not= ::surface-ds (first k)) (>= (count k) 7) (= id (nth k 6))))))
                            (keys (:target-pool s)))]
    (-> s
        (detach-surface id)
        (retire-target-pool-keys owned-keys))))


(defn- xr-session-effect
  [s request kind]
  (when-not (and (:ready? s) (= (:device-epoch s) (get request :device-epoch (:device-epoch s))))
    (v/reject! :not-ready "XR session request requires the active device epoch"))
  (let [id (surface-id s request)
        session (get-in s [:surfaces id :xr/session-epoch])
        attach? (= :xr/attach-session kind)]
    (if attach?
      (when (or (get-in s [:attaching-surfaces id]) session)
        (v/reject! :not-ready "XR session already attached or pending"))
      (when-not (and session (= session (:xr/session-epoch request)))
        (v/reject! :not-ready "XR detach requires the active session epoch")))
    (let [[s e] (effect s kind (assoc (dissoc request :req/id :effect) :surface/id id))]
      (if attach?
        (-> s (update :outbound-pending conj e) (assoc-in [:attaching-surfaces id] e))
        (detach-xr-surface (update s :outbound-pending conj e) id)))))


(declare request-drain)


(defn- texture-budget!
  "v10 §3.2.2 full-budget disjoint byte bucket check: reject an allocation
   whose prospective GPU-resident total (live + pending-create + quarantined +
   reserved + gpu-add) or CPU-recovery total exceeds the configured budget,
   before any texture effect is minted."
  [s gpu-add cpu-add]
  (let [{:keys [cpu-recovery-bytes]} (:residency s)
        gpu-total (total-accounted-gpu-bytes s)
        config (:config s)
        gpu-cap (:gpu-texture-budget-bytes config)
        cpu-cap (:cpu-recovery-budget-bytes config)]
    (when (or (and gpu-cap (> (+ gpu-total gpu-add) gpu-cap))
              (and cpu-cap (> (+ cpu-recovery-bytes cpu-add) cpu-cap)))
      (throw (ex-info "[wgpu/resource-budget-exceeded] Texture residency budget exceeded"
                      {:dao.postgraphics/reason :wgpu/resource-budget-exceeded :code -7
                       :gpu-texture-bytes (+ gpu-total gpu-add)
                       :cpu-recovery-bytes (+ cpu-recovery-bytes cpu-add)
                       :gpu-texture-budget-bytes gpu-cap
                       :cpu-recovery-budget-bytes cpu-cap})))))


(defn- atlas-has-readers?
  [s atlas-key]
  (boolean (some (fn [[[aid agen _] readers]]
                   (and (= [aid agen] atlas-key) (seq readers)))
                 (:atlas-readers s))))


(defn- atlas-readers-unfenced?
  [s atlas-key]
  (and (seq (get-in s [:atlas-readers (conj atlas-key :unfenced)]))
       (not-any? #(seq (get-in s [:atlas-readers (conj atlas-key %)]))
                 [:admission :pending :fenced])))


(defn- dispatch-atlas-write-if-ready
  [s atlas-key]
  (let [atlas (get-in s [:atlases atlas-key])]
    (cond
      (and atlas
           (= :ready (:status atlas))
           (= :waiting-for-readers (:write-state atlas))
           (:active-patch atlas)
           (not (atlas-has-readers? s atlas-key)))
      (let [{:keys [mip x y w h data-bytes] :as patch} (:active-patch atlas)
            [s e] (effect s :wgpu/write-texture-region
                          {:res/id (:texture-id atlas)
                           :mip mip :x x :y y :w w :h h
                           :data-bytes data-bytes})]
        (-> s
            (assoc-in [:atlases atlas-key :write-state] :write-in-flight)
            (assoc-in [:atlases atlas-key :active-patch] (assoc patch :req/id (:req/id e)))
            (update :outbound-pending conj e)))
      (and (= :waiting-for-readers (:write-state atlas))
           (atlas-readers-unfenced? s atlas-key)
           (not (:awaiting-drain s))
           (not (false? (get-in s [:capabilities :blocking-drain] true))))
      (request-drain s)

      :else s)))


(defn- atlas-effect
  [s request]
  (when-not (and (:ready? s) (= (:device-epoch s) (:device-epoch request)))
    (v/reject! :not-ready "Atlas request requires the active device epoch"))
  (let [kind (:effect request)
        id (:atlas/id request)
        gen (:atlas/generation request)
        atlas-key [id gen]]
    (when-not (and (lower/foreign-id? id) (b/id? gen))
      (v/reject! "Atlas request requires logical :atlas/id and positive safe-integer :atlas/generation"))
    (case kind
      :wgpu/create-atlas
      (let [{:keys [width height format mip-count] :or {format :rgba8 mip-count 1}} request
            fmt-code (cond
                       (contains? b/compressed-texture-formats format)
                       (:code (get b/compressed-texture-formats format))
                       (= :rgba8 format) 1
                       (= :rgba16f format) 3
                       (= :rgba32f format) 4
                       (= :r8 format) 7
                       (= :rg8 format) 8
                       :else (v/reject! :validation-failure (str "Unsupported atlas format: " format)))]
        (when (get-in s [:atlases atlas-key])
          (v/reject! "Atlas [id generation] already exists"))
        (when-not (and (integer? width) (pos? width) (integer? height) (pos? height)
                       (integer? mip-count) (pos? mip-count)
                       (<= mip-count (b/expected-mip-count width height)))
          (v/reject! "Invalid atlas dimensions or mip-count"))
        (let [total (texture-gpu-bytes width height format mip-count 1)
              _ (texture-budget! s total 0)
              profile (wire-profile s)
              [s tex fx1] (resource s :wgpu/create-texture
                                    {:desc-bytes (b/encode-descriptor :texture
                                                                      {:width width :height height :format fmt-code
                                                                       :usage 4 :mip-count mip-count}
                                                                      profile)})
              [s view fx2] (resource s :wgpu/create-texture-view
                                     {:texture-id tex
                                      :desc-bytes (b/encode-descriptor :view {:mip-count mip-count} profile)})
              all-fx (into fx1 fx2)
              create-reqs (set (map :req/id all-fx))
              entry {:atlas/id id :atlas/generation gen :texture-id tex :view-id view
                     :width width :height height :format format :mip-count mip-count
                     :bytes total :committed-rev 0 :write-state :idle
                     :active-patch nil :queued-patches [] :status :creating
                     :create-reqs create-reqs
                     :parent-create-req (:req/id (first fx1))}]
          (-> s
              (ledger-add tex {:bytes total :bucket :pending-create :evictable? false
                               :child-views #{view}})
              (assoc-in [:atlases atlas-key] entry)
              (update :outbound-pending into all-fx))))
      :wgpu/update-atlas-region
      (do
        (when (false? (get-in s [:capabilities :write-texture-region] true))
          (throw (ex-info "[wgpu/unsupported] Backend does not support partial texture region writes"
                          {:dao.postgraphics/reason :wgpu/unsupported
                           :event :wgpu/unsupported :code -8
                           :capability :write-texture-region})))
        (let [atlas (get-in s [:atlases atlas-key])]
          (when-not atlas
            (v/reject! "Unknown atlas [id generation]"))
          (when (= :lost (:status atlas))
            (throw (ex-info "Atlas is lost; recreate with a new generation"
                            {:dao.postgraphics/reason :wgpu/atlas-lost
                             :atlas/id id :atlas/generation gen})))
          (let [{:keys [mip x y w h data-bytes] :or {mip 0}} request
                _ (when-not (and (integer? mip) (<= 0 mip) (< mip (:mip-count atlas)))
                    (v/reject! :validation-failure "Invalid atlas patch mip level"))
                mw (max 1 (bit-shift-right (:width atlas) mip))
                mh (max 1 (bit-shift-right (:height atlas) mip))
                spec (b/compressed-format (:format atlas))
                [bw bh block-bytes] (if spec
                                      [(:block-w spec) (:block-h spec) (:bytes-per-block spec)]
                                      [1 1 (texture-format-bytes-per-pixel (:format atlas))])
                _ (when-not (and (integer? x) (integer? y) (integer? w) (integer? h)
                                 (>= x 0) (>= y 0) (pos? w) (pos? h)
                                 (<= (+ x w) mw) (<= (+ y h) mh))
                    (v/reject! :validation-failure "Atlas patch region out of bounds"))
                _ (when (or (not (zero? (mod x bw))) (not (zero? (mod y bh)))
                            (and (< (+ x w) mw) (not (zero? (mod w bw))))
                            (and (< (+ y h) mh) (not (zero? (mod h bh)))))
                    (v/reject! :validation-failure "Atlas patch region is not block aligned"))
                cols (quot (+ w (dec bw)) bw)
                rows (quot (+ h (dec bh)) bh)
                expected-len (* cols rows block-bytes)
                _ (when-not (and (bytes/bytes? data-bytes) (= expected-len (bytes/length data-bytes)))
                    (v/reject! :validation-failure "Atlas patch byte length mismatch"))
                expected (:atlas/expected-revision request)
                _ (when-not (and (or (= 0 expected) (b/id? expected))
                                 (< expected b/max-id))
                    (v/reject! "Invalid atlas expected revision"))
                next-rev (inc expected)
                committed (:committed-rev atlas)
                idle? (= :idle (:write-state atlas))
                tail (+ committed (if idle? 0 (inc (count (:queued-patches atlas)))))
                patch {:mip mip :x x :y y :w w :h h :data-bytes data-bytes :next-revision next-rev}]
            (cond
              (<= next-rev committed) s
              (not= expected tail)
              (throw (ex-info "Atlas revision claim does not match the pending revision"
                              {:dao.postgraphics/reason :target-revision-mismatch
                               :expected-revision expected :actual-revision tail}))
              idle?
              (-> s
                  (assoc-in [:atlases atlas-key :write-state] :waiting-for-readers)
                  (assoc-in [:atlases atlas-key :active-patch] patch)
                  (dispatch-atlas-write-if-ready atlas-key))
              :else (update-in s [:atlases atlas-key :queued-patches] conj patch))))))))


(defn handle-effect
  "Queue a lifecycle request on the active device."
  [s request]
  (case (or (:effect request) (:effect/kind request))
    :xr/attach-session (xr-session-effect s request :xr/attach-session)
    :xr/detach-session (xr-session-effect s request :xr/detach-session)
    (:wgpu/attach-surface :wgpu/detach-surface) (surface-effect s request)
    (:wgpu/create-atlas :wgpu/update-atlas-region) (atlas-effect s request)
    :wgpu/import-external-texture (external-effect s request)
    :foreign-surface/detach
    (external-effect s (merge {:device-epoch (:device-epoch s)} request
                              {:effect :foreign-surface/detach}))
    :wgpu/destroy-resource (do
                             (when-not (and (:ready? s) (= (:device-epoch s) (:device-epoch request)))
                               (v/reject! "Resource destruction requires the active epoch"))
                             (when-not (b/id? (:res/id request))
                               (v/reject! "Resource destruction requires a valid resource ID"))
                             (destroy-resource s (:res/id request)))
    (target-effect s request)))


(defn- sampler-key
  [draw]
  (let [op (:op draw)
        f (if (= :nearest (:texture/filter op)) 0 1)
        addr (case (:texture/wrap op) :repeat 1 :mirror 2 0)
        mip (if (true? (:texture/mipmap op)) 1 0)]
    [f f mip addr]))


(defn- sampler
  ([s] (sampler s [1 1 0 0]))
  ([s [mag min mip addr :as key]]
   (if-let [id (or (get-in s [:sampler-ids key])
                   (when (= key [1 1 0 0]) (:sampler-id s)))]
     [s id []]
     (let [[s id fx] (resource s :wgpu/create-sampler
                               {:desc-bytes (b/encode-descriptor :sampler
                                                                 {:mag-filter mag :min-filter min
                                                                  :mip-filter mip :address addr})})]
       [(cond-> (assoc-in s [:sampler-ids key] id)
          (= key [1 1 0 0]) (assoc :sampler-id id))
        id fx]))))


(defn- charge-texture-residency
  "Account one uploaded static texture in both legacy :residency and Phase 2
   :residency-buckets / :texture-ledger."
  [s texture-id view-id total new-entry? cache-key logical-id revision]
  (-> s
      (update-in [:residency :gpu-texture-bytes] + total)
      (cond-> new-entry? (update-in [:residency :cpu-recovery-bytes] + total))
      (assoc-in [:texture-bytes texture-id] total)
      (ledger-add texture-id {:bytes total :bucket :pending-create :evictable? true
                              :cache-key cache-key :child-views #{view-id}
                              :logical-id logical-id :revision revision})))


(defn- upload-static-texture
  "Shared static-texture upload: create-texture, one write-texture per mip
   level, then a view. mips is a vector of [mip-index data-bytes] pairs."
  [s width height fmt-code mips]
  (let [profile (wire-profile s)
        [s id fx] (resource s :wgpu/create-texture
                            {:desc-bytes (b/encode-descriptor :texture
                                                              {:width width :height height :format fmt-code
                                                               :usage 4 :mip-count (count mips)}
                                                              profile)})
        [s writes] (reduce (fn [[s out] [mip data]]
                             (let [[s e] (effect s :wgpu/write-texture {:res/id id :mip mip :data-bytes data})]
                               [s (conj out e)]))
                           [s []] mips)
        [s view view-fx] (resource s :wgpu/create-texture-view
                                   {:texture-id id :desc-bytes (b/encode-descriptor :view {:mip-count (count mips)} profile)})
        all-fx (into (into fx writes) view-fx)
        s (reduce (fn [s e] (assoc-in s [:pending-texture-reqs (:req/id e)] id)) s all-fx)
        s (-> s
              (assoc-in [:pending-texture-creates id] {:parent-req (:req/id (first fx))
                                                       :view-req (:req/id (first view-fx))
                                                       :view-id view})
              (assoc-in [:texture-views [id 0 (count mips)]] view))]
    [s id view all-fx]))


(defn- resolve-logical-identity
  "Validate [:id resource-id revision] descriptor immutability and track
   superseded revisions for retirement (v10 §3.2.1)."
  [s image fmt mip-count fallback-key]
  (let [rid (or (:resource/id image)
                (when (and (vector? (:cache-key image)) (= :id (first (:cache-key image))))
                  (nth (:cache-key image) 1)))
        rev (or (:resource/revision image)
                (when (and (vector? (:cache-key image)) (= :id (first (:cache-key image))))
                  (nth (:cache-key image) 2))
                0)]
    (if (nil? rid)
      [s fallback-key nil nil]
      (let [desc [(:width image) (:height image) fmt mip-count]
            existing (get-in s [:logical-resources rid])
            key [:id rid rev]]
        (cond
          (and existing (= rev (:revision existing)) (not= desc (:descriptor existing)))
          (v/reject! :validation-failure
                     "Logical resource [:id resource-id revision] descriptor mismatch")
          (and existing (not= rev (:revision existing)))
          (let [old-key (:cache-key existing)
                old-tex (get-in s [:static-textures old-key :texture-id])
                s (cond-> (assoc-in s [:logical-resources rid] {:revision rev :descriptor desc :cache-key key})
                    old-tex (update :retired-textures (fnil conj #{}) old-tex))]
            [s key rid rev])
          :else
          [(assoc-in s [:logical-resources rid] {:revision rev :descriptor desc :cache-key key})
           key rid rev])))))


(defn- rgba-texture
  [s {:keys [width height rgba cache-key] :as image}]
  (let [[s key rid rev] (resolve-logical-identity s image :rgba8 1
                                                  (or cache-key [width height (bytes/to-vector (hash/sha256-bytes rgba))]))
        total (bytes/length rgba)
        retain? (retain-cpu? s image)]
    (if-let [entry (get-in s [:static-textures key])]
      (if (:view-id entry)
        [(ledger-touch s (:texture-id entry)) (:texture-id entry) (:view-id entry) 1 []]
        ;; Re-upload after device loss: frozen bytes stayed cached, so only
        ;; GPU residency is charged again.
        (do (texture-budget! s total 0)
            (let [[s id view fx] (upload-static-texture s width height 1 [[0 (or (:bytes entry) rgba)]])]
              [(-> s (charge-texture-residency id view total false key rid rev)
                   (assoc-in [:static-textures key] (assoc entry :texture-id id :view-id view :mip-count 1)))
               id view 1 fx])))
      (let [cpu-add (if retain? total 0)]
        (texture-budget! s total cpu-add)
        (let [[s id view fx] (upload-static-texture s width height 1 [[0 rgba]])
              entry (cond-> {:texture-id id :view-id view :width width :height height
                             :mip-count 1 :residency-bytes total :retain-cpu? retain?}
                      retain? (assoc :bytes rgba))]
          [(-> s (charge-texture-residency id view total retain? key rid rev)
               (assoc-in [:static-textures key] entry))
           id view 1 fx])))))


(defn- compressed-texture
  "Upload a v8-1 pre-encoded block-compressed texture. The required device
   feature is gated explicitly against the active capabilities — never a
   silent RGBA8 decode — and one :wgpu/write-texture is emitted per supplied
   mip level."
  [s {:keys [format width height mips cache-key] :as image}]
  (let [spec (get b/compressed-texture-formats format)
        mips (if (vector? mips) mips [(:bytes image)])
        mc (count mips)
        features (b/capabilities-compression-features (:capabilities s))
        retain? (retain-cpu? s image)]
    (when-not (contains? features (:feature spec))
      (throw (ex-info "[wgpu/unsupported] Compressed texture format requires an enabled device feature"
                      {:dao.postgraphics/reason :wgpu/unsupported :event :wgpu/unsupported :code -8
                       :format format :feature (:feature spec)})))
    (let [[s key rid rev] (resolve-logical-identity s image format mc
                                                    (or cache-key [:compressed format width height (mapv (comp bytes/to-vector hash/sha256-bytes) mips)]))]
      (if-let [entry (get-in s [:static-textures key])]
        (if (:view-id entry)
          [(ledger-touch s (:texture-id entry)) (:texture-id entry) (:view-id entry) (:mip-count entry mc) []]
          (let [mips (or (:mips entry) mips)
                entry-spec (or (get b/compressed-texture-formats (:format entry)) spec)
                ew (or (:width entry) width)
                eh (or (:height entry) height)
                total (reduce + 0 (map bytes/length mips))]
            (texture-budget! s total 0)
            (let [[s id view fx] (upload-static-texture s ew eh (:code entry-spec)
                                                        (map-indexed vector mips))]
              [(-> s (charge-texture-residency id view total false key rid rev)
                   (assoc-in [:static-textures key] (assoc entry :texture-id id :view-id view :mip-count (count mips))))
               id view (count mips) fx])))
        (let [total (reduce + 0 (map bytes/length mips))
              cpu-add (if retain? total 0)]
          (texture-budget! s total cpu-add)
          (let [[s id view fx] (upload-static-texture s width height (:code spec)
                                                      (map-indexed vector mips))
                entry (cond-> {:texture-id id :view-id view :format format
                               :width width :height height :mip-count mc
                               :residency-bytes total :retain-cpu? retain?}
                        retain? (assoc :mips mips))]
            [(-> s (charge-texture-residency id view total retain? key rid rev)
                 (assoc-in [:static-textures key] entry))
             id view mc fx]))))))


(defn- pending-view-id
  [s view-key]
  (some (fn [[_ entry]]
          (when (= view-key (:view-key entry))
            (:view-id entry)))
        (:pending-view-creates s)))


(defn- texture-view-for
  "Return the bindable view ID for a texture, creating and caching a 1-mip
   clamped view [tex-id 0 1] when :texture/mipmap is explicitly false on a
   multi-mip texture (v10 §3.3.1)."
  [s tex-id default-view-id mip-count clamp-one-mip?]
  (if (and clamp-one-mip? (> (or mip-count 1) 1))
    (let [vk [tex-id 0 1]]
      (if-let [vid (or (get-in s [:texture-views vk])
                       (pending-view-id s vk))]
        [s vid []]
        (let [profile (wire-profile s)
              [s vid fx] (resource s :wgpu/create-texture-view
                                   {:texture-id tex-id
                                    :desc-bytes (b/encode-descriptor :view {:base-mip 0 :mip-count 1} profile)})
              req-id (:req/id (first fx))
              s (assoc-in s [:pending-view-creates req-id]
                          {:tex-id tex-id :view-key vk :view-id vid})]
          [s vid fx])))
    [s default-view-id []]))


(defn- texture
  ([s image] (texture s image false))
  ([s image clamp-one-mip?]
   (let [[s tid vid mc fx] (if (contains? b/compressed-texture-formats (:format image))
                             (compressed-texture s image)
                             (rgba-texture s image))
         [s final-vid vfx] (texture-view-for s tid vid mc clamp-one-mip?)]
     [s final-vid (into fx vfx)])))


(defn- compressed-image-resource
  "Validate a v8-1 pre-encoded block-compressed image resource: positive
   block-aligned base dimensions, realized mip bytevectors with exact
   per-level byte lengths, and a complete chain under :texture/mipmap.
   Returns the resource with :mips normalized to a vector."
  [{:keys [format width height] mipmap? :texture/mipmap :as resource}]
  (let [{:keys [block-w block-h]} (get b/compressed-texture-formats format)
        mips (cond
               (contains? resource :mips) (when (vector? (:mips resource)) (:mips resource))
               (bytes/bytes? (:bytes resource)) [(:bytes resource)]
               :else nil)]
    (when-not (and (integer? width) (pos? width) (integer? height) (pos? height)
                   (zero? (mod width block-w)) (zero? (mod height block-h)))
      (v/reject! :validation-failure
                 (str "Compressed texture " format " requires positive block-aligned dimensions "
                      "(multiples of " block-w "x" block-h ")")))
    (when-not (and mips (pos? (count mips))
                   (<= (count mips) (b/expected-mip-count width height))
                   (every? bytes/bytes? mips))
      (v/reject! :validation-failure
                 "Compressed texture requires realized pre-encoded mip bytevectors (at most the full chain)"))
    (doseq [i (range (count mips))]
      (when-not (= (bytes/length (nth mips i)) (b/compressed-mip-byte-length format width height i))
        (v/reject! :validation-failure
                   (str "Compressed texture " format " mip " i " byte length mismatch"))))
    (when (and mipmap? (not= (count mips) (b/expected-mip-count width height)))
      (v/reject! :validation-failure
                 ":texture/mipmap requires the complete pre-encoded mip chain"))
    (assoc resource :mips mips)))


(defn- image-resource
  [draw]
  (let [r (or (:texture draw) (get-in draw [:op :resource]))]
    (cond
      (or (nil? r) (= :placeholder (:resource/kind r)))
      {:width 1 :height 1 :rgba (b/frozen [255 255 255 255]) :cache-key :placeholder}
      (#{:target-texture :external-texture :atlas} (:resource/kind r)) r
      (contains? b/compressed-texture-formats (:format r)) (compressed-image-resource r)
      (and (some? (:format r)) (not= :rgba8 (:format r)))
      (v/reject! :validation-failure (str "Unsupported image format: " (:format r)))
      :else
      (let [{:keys [width height rgba]} r]
        (when-not (and (integer? width) (pos? width) (integer? height) (pos? height)
                       (bytes/bytes? rgba) (= (* width height 4) (bytes/length rgba)))
          (v/reject! :unloadable-image "Image requires realized RGBA8 bytes and positive integer dimensions"))
        r))))


(def ^:private post-pipeline-kind 8)


(defn- post-triangle-vertices
  "One oversized Packed12F triangle covering the whole active target: a post
   draw ignores model/camera state and the resolved scissor clips it (v5 §5.4)."
  [draw]
  (let [{:keys [width height]} (:viewport draw)]
    (mapv (fn [[x y]] [x y 0.0 0.0 0.0 0.0 0.0 1.0 1.0 1.0 1.0 1.0])
          [[0.0 0.0] [(* 2.0 (double width)) 0.0] [0.0 (* 2.0 (double height))]])))


(defn- target-view-id
  "Bindable view of a sampled target: the depth-aspect view of a :depth
   target, otherwise its color view."
  [s id allocation registry]
  (let [format (or (get-in registry [id :format])
                   (get-in s [:persistent-targets id :format]))
        view-id (if (= :depth format) (:depth-id allocation) (:color-id allocation))]
    (when-not (and (integer? view-id) (pos? view-id))
      (v/reject! :unsupported-op "Target texture sampling requires W4"))
    view-id))


(defn- imported-external
  [s foreign-id]
  (let [entry (get-in s [:external-textures foreign-id])]
    (when-not (and (:imported? entry) (= (:device-epoch s) (:device-epoch entry)))
      (v/reject! "External texture is not imported in this device epoch"))
    entry))


(defn- encode-xr-layers
  [s effects lowered]
  (let [registry (:target-registry lowered)]
    (reduce (fn [[s effects layers] layer]
              (let [source (:layer/source layer)
                    [s view-id layer-effects]
                    (if (keyword? source)
                      (let [persistent (get (or (:persistent-targets lowered)
                                                (:persistent-targets s)) source)
                            _ (when (and (nil? (:persistent-targets-before lowered))
                                         (contains? layer :target/expected-revision))
                                (if-not (and (:initialized? persistent)
                                             (some? (:revision persistent)))
                                  (v/reject! "XR layer expected revision requires an initialized persistent target")
                                  (when (not= (:target/expected-revision layer)
                                              (:revision persistent))
                                    (throw (ex-info "XR layer target revision mismatch"
                                                    {:dao.postgraphics/reason :target-revision-mismatch
                                                     :target/id source
                                                     :expected-revision (:target/expected-revision layer)
                                                     :actual-revision (:revision persistent)})))))
                            [s allocation effects] (target s source registry)]
                        [s (target-view-id s source allocation registry) effects])
                      [s (:res/id (imported-external s (second source))) []])]
                [s (into effects layer-effects) (conj layers (assoc layer :view-id view-id))]))
            [s effects []] (:xr/layers lowered))))


(defn- bind-target-views
  "Ensure every named target is allocated and return its bindable view ids in
   the given order, so a draw can sample inactive target views."
  [s ids registry]
  (reduce (fn [[s views fx] id]
            (let [[s allocation afx] (target s id registry)]
              [(reduce ledger-touch s (:texture-ids allocation))
               (conj views (target-view-id s id allocation registry)) (into fx afx)]))
          [s [] []] ids))


(defn- local-2d-draw?
  "True when a 2D draw caches local-space vertices and applies :model-m via
   the draw's GPU uniform slice (v10 §3.1)."
  [draw]
  (let [k (:op/kind draw)
        tm (get-in draw [:op :transform-mode])]
    (case k
      :draw/image (not= :screen-aa tm)
      :draw/mesh-2d true
      :draw/text (or (true? (:glyphs-transformed? draw)) (= :local tm))
      (:draw/path :draw/fill-rect :draw/stroke-rect :draw/fill-circle :draw/stroke-circle)
      (= :local tm)
      false)))


(defn- mesh-2d-geometry-data
  [cfg {:keys [vertices indices uvs color colors]}]
  (let [vcount (count vertices)
        fallback-color (or color [1.0 1.0 1.0 1.0])
        packed-verts (mapv (fn [i]
                             (let [[px py] (nth vertices i)
                                   [u v] (if uvs (nth uvs i) [0.0 0.0])
                                   [r g b a] (if colors (nth colors i) fallback-color)]
                               [(double px) (double py) 0.0
                                (double u) (double v)
                                0.0 0.0 1.0
                                (double r) (double g) (double b) (double a)]))
                           (range vcount))
        idx-fmt (if (<= vcount 65535) 0 1)
        flat-idx (into [] (mapcat identity) indices)
        icount (count flat-idx)
        idx-bytes (if (zero? idx-fmt)
                    (let [raw (vec (mapcat b/u16 flat-idx))]
                      (b/frozen (if (odd? icount) (into raw [0 0]) raw)))
                    (b/frozen (mapcat b/u32 flat-idx)))]
    {:bytes (b/floats cfg (constructed/packed-components :wgpu-renderer :draw/mesh-2d packed-verts))
     :count vcount
     :index-bytes idx-bytes
     :index-count icount
     :index-format idx-fmt}))


(defn- text-geometry-cache-key
  [draw op atlas-snap per-glyph-halo-expansions]
  [(:atlas/id atlas-snap)
   (:atlas/generation atlas-snap 0)
   (or (:text draw) (:text op) "")
   (double (or (:font-size draw) (:font-size op) 14.0))
   (or (:align draw) (:align op) :start)
   (or (:color draw) (:color op) [1.0 1.0 1.0 1.0])
   (:baseline-x draw)
   (:baseline-y draw)
   (double (or (:rotation draw) (:rotation op) 0.0))
   (if (contains? draw :path) (:path draw) (:path op))
   (or (:path-align draw) (:path-align op) :start)
   (double (or (:path-offset draw) (:path-offset op) 0.0))
   (boolean (or (:glyphs-transformed? draw) (:glyphs-transform? op)))
   per-glyph-halo-expansions])


(defn- geometry
  [s draw image]
  (let [kind (:op/kind draw)
        op (:op draw)
        local? (local-2d-draw? draw)]
    (if (= :draw/text kind)
      (let [layout (font/layout-text-runs draw)
            key (text-geometry-cache-key draw op (:atlas layout) (:per-glyph-halo-expansions layout))]
        (if-let [entry (get-in s [:geometry-cache key])]
          [s entry]
          (let [verts (:vertices layout)
                entry (if (empty? verts)
                        {:key key :count 0 :runs [] :per-glyph-halo-expansions []}
                        {:key key
                         :bytes (b/floats (:config s) (constructed/packed-components :wgpu-renderer :draw/text verts))
                         :count (count verts)
                         :runs (:runs layout)
                         :per-glyph-halo-expansions (:per-glyph-halo-expansions layout)})]
            [(assoc-in s [:geometry-cache key] entry) entry])))
      (let [key (case kind
                  :draw/post [kind op (:viewport draw)]
                  :draw3d/mesh [kind op]
                  :draw/image (if local?
                                [:draw/image :local (:rect op) (:image/src-rect op) (:image/fit op)
                                 (:opacity op) (:width image) (:height image)]
                                [kind op (:model-m draw) (select-keys image [:width :height])])
                  :draw/mesh-2d (if-let [rid (:resource/id op)]
                                  [:draw/mesh-2d :id rid (:resource/revision op 0)
                                   (:color op) (boolean (:colors op))
                                   (count (:vertices op)) (count (:indices op))]
                                  [:draw/mesh-2d (select-keys op [:vertices :indices :uvs :colors :color]) :local])
                  (if local?
                    [kind op :local]
                    [kind op (:model-m draw) (select-keys image [:width :height])]))]
        (if-let [entry (get-in s [:geometry-cache key])]
          [s entry]
          (if (= :draw/mesh-2d kind)
            (let [entry (if (or (empty? (:vertices op)) (empty? (:indices op)))
                          {:key key :count 0 :index-count 0}
                          (assoc (mesh-2d-geometry-data (:config s) op) :key key))]
              [(assoc-in s [:geometry-cache key] entry) entry])
            (let [vertices (case kind
                             :draw/image (if local?
                                           (path/image-quad-local draw image)
                                           (path/image-vertices draw image))
                             :draw/post (post-triangle-vertices draw)
                             :draw3d/mesh
                             (let [{:keys [vertices indices uvs normals colors fill]} op]
                               (mapv (fn [i]
                                       (into [] cat [(nth vertices i) (if uvs (nth uvs i) [0 0])
                                                     (if normals (nth normals i) [0 0 1])
                                                     (if colors (nth colors i) (or fill [1 1 1 1]))]))
                                     (mapcat identity indices)))
                             (path/draw-vertices draw))
                  entry {:key key :bytes (b/floats (:config s) (constructed/packed-components :wgpu-renderer kind vertices)) :count (count vertices)}]
              [(assoc-in s [:geometry-cache key] entry) entry])))))))


(defn- uniforms
  ([draw] (uniforms draw (and (local-2d-draw? draw) (some? (:model-m draw)))))
  ([draw use-model?]
   (let [{:keys [width height]} (:viewport draw)
         projection [(/ 2.0 width) 0 0 0 0 (/ 2.0 height) 0 0 0 0 1 0 -1 -1 0 1]
         model (if use-model? (:model-m draw) (m/identity-mat4))
         mvp (if use-model? (m/mat4-mul projection model) projection)]
     (concat mvp model (m/identity-mat4)))))


(defn- glyph-parameters-uniforms
  "Pack the 48-float (192B) Parameters uniform for builtin ui.wgsl fs_glyph (kind 12)."
  [draw atlas effective-halo-px]
  (let [{:keys [width height]} (:viewport draw)
        projection [(/ 2.0 width) 0 0 0 0 (/ 2.0 height) 0 0 0 0 1 0 -1 -1 0 1]
        use-model? (and (local-2d-draw? draw) (some? (:model-m draw)))
        mvp (if use-model? (m/mat4-mul projection (:model-m draw)) projection)
        op (:op draw)
        [fr fg fb fa] (mapv double (or (:color draw) (:color op) [1.0 1.0 1.0 1.0]))
        [hr hg hb ha] (mapv double (or (:halo-color draw) (:halo-color op) [0.0 0.0 0.0 0.0]))
        mode (if (= :msdf (:atlas/kind atlas)) 1.0 0.0)
        px-range (double (or (:atlas/px-range atlas) 0.0))]
    (concat mvp
            [0.0 0.0 0.0 0.0]
            [0.0 0.0 0.0 0.0]
            [fr fg fb fa]
            [hr hg hb ha]
            [mode px-range 0.0 (double effective-halo-px)]
            [0.0 0.0 0.0 0.0]
            [0.0 0.0 0.0 0.0]
            [0.0 0.0 0.0 0.0])))


(defn- quantize-unorm8
  [c]
  (let [q (int (m/mfloor (+ (* (double c) 255.0) 0.5)))]
    (min 255 (max 0 q))))


(defn- pack-instance-chunks
  [cfg instances min-align max-bind]
  (let [max-per-chunk (quot (- (long max-bind) 48) 48)
        _ (when (< max-per-chunk 1)
            (throw (ex-info "[wgpu/unsupported] max_storage_buffer_binding_size < 96"
                            {:dao.postgraphics/reason :wgpu/unsupported
                             :event :wgpu/unsupported :code -8
                             :capability :instanced-2d})))
        chunks (vec (partition-all max-per-chunk instances))
        last-idx (dec (count chunks))
        align (max 4 (long min-align))]
    (loop [i 0
           cur-off 0
           byte-parts []
           chunk-descs []]
      (if (= i (count chunks))
        {:bytes (b/frozen (into [] cat byte-parts))
         :chunks chunk-descs}
        (let [chunk (nth chunks i)
              k (count chunk)
              header (concat (b/u32 k) (b/u32 0) (b/u32 0) (b/u32 0) (repeat 32 0))
              items (mapcat (fn [{:keys [pos-scale uv-rect rotation color]}]
                              (let [[r g b a] color]
                                (concat (b/f32s cfg pos-scale)
                                        (b/f32s cfg uv-rect)
                                        (b/f32 cfg rotation)
                                        [(quantize-unorm8 r)
                                         (quantize-unorm8 g)
                                         (quantize-unorm8 b)
                                         (quantize-unorm8 a)]
                                        (repeat 8 0))))
                            chunk)
              raw-len (+ 48 (* 48 k))
              padded-len (if (= i last-idx)
                           raw-len
                           (* align (quot (+ raw-len (dec align)) align)))
              pad-bytes (repeat (- padded-len raw-len) 0)]
          (recur (inc i)
                 (+ cur-off padded-len)
                 (conj byte-parts header items pad-bytes)
                 (conj chunk-descs {:offset cur-off :count k})))))))


(defn- ensure-geometry-buffers
  [s geo]
  (let [[s vbuf fx-v] (if-let [id (:buffer-id geo)]
                        [s id []]
                        (buffer s :vertex 3 :packed12f (:key geo) (:bytes geo) (:key geo)))
        s (assoc-in s [:geometry-cache (:key geo) :buffer-id] vbuf)]
    (if (:index-count geo)
      (let [repr (if (zero? (:index-format geo)) :u16 :u32)
            [s ibuf fx-i] (if-let [id (:index-buffer-id geo)]
                            [s id []]
                            (buffer s :index 5 repr (:key geo) (:index-bytes geo) (:key geo)))
            s (assoc-in s [:geometry-cache (:key geo) :index-buffer-id] ibuf)]
        [s vbuf ibuf (into fx-v fx-i)])
      [s vbuf nil fx-v])))


(defn- clip-geometry
  [s clip]
  (let [ckind (:clip/kind clip)
        op (:op clip)
        model-m (:model-m clip)
        aff (m/matrix4->affine model-m)
        translate-only? (:translate-only? aff)
        fill-rule (get op :fill-rule :nonzero)
        [geom-key use-model? verts-fn]
        (case ckind
          :oriented-rect
          [[:stencil/oriented-rect (:rect op)]
           true
           #(path/oriented-rect-vertices (:rect op) (m/identity-mat4))]
          :path
          (if translate-only?
            [[:stencil/path (:segments op) fill-rule]
             true
             #(path/clip-path-vertices (:segments op) (m/identity-mat4) fill-rule)]
            [[:stencil/path (:segments op) fill-rule model-m]
             false
             #(path/clip-path-vertices (:segments op) model-m fill-rule)]))
        tx (if use-model? model-m (m/identity-mat4))]
    (if (m/singular-2d-transform? model-m)
      [s {:key geom-key :count 0 :tx tx}]
      (if-let [entry (get-in s [:geometry-cache geom-key])]
        [s (assoc entry :tx tx)]
        (let [verts (verts-fn)
              entry (if (empty? verts)
                      {:key geom-key :count 0}
                      {:key geom-key
                       :bytes (b/floats (:config s) (constructed/packed-components :wgpu-renderer :stencil-clip verts))
                       :count (count verts)})]
          [(assoc-in s [:geometry-cache geom-key] entry)
           (assoc entry :tx tx)])))))


(defn- stencil-pass-commands
  [s format sample-count stencil-mode stencil-ref vbuf vcount tx viewport scissor]
  (let [[s pipe fx] (pipeline s 16 format 2 0 sample-count 0 stencil-mode)
        {:keys [width height]} viewport
        [sx sy sw sh] (b/clamp-scissor (mapv #(constructed/pixel-int :wgpu-renderer/stencil %1 (m/mfloor %2))
                                             [:x :y :w :h] scissor)
                                       (constructed/pixel-int :wgpu-renderer/stencil :viewport-width width)
                                       (constructed/pixel-int :wgpu-renderer/stencil :viewport-height height))
        uniform-floats (vec (uniforms {:viewport viewport :model-m tx} true))]
    [s fx
     [{:op :stencil-ref :ref stencil-ref}
      {:op :pipeline :pipeline-id pipe}
      {:op :viewport :x 0 :y 0 :w width :h height :min-depth 0 :max-depth 1}
      (constructed/checked-record :wgpu-renderer/stencil {:op :scissor :x sx :y sy :w sw :h sh})
      {:op :vertex :buffer-id vbuf :offset 0}
      {:op :uniforms :floats uniform-floats}
      {:op :draw :vertex-count vcount :first-vertex 0 :instance-count 1}]]))


(defn- push-stencil-clip
  [s active-stack clip format sample-count viewport]
  (let [d (count active-stack)
        [s geo] (clip-geometry s clip)
        scissor (or (:scissor clip) [0 0 (:width viewport) (:height viewport)])]
    (if (zero? (:count geo))
      [s (conj active-stack {:clip/id (:clip/id clip)
                             :geom-key (:key geo)
                             :vertex-count 0
                             :model-m (:tx geo)
                             :scissor scissor
                             :viewport viewport})
       [] []]
      (let [[s vbuf _ bfx] (ensure-geometry-buffers s geo)
            [s pfx cmds] (stencil-pass-commands s format sample-count 2 d vbuf (:count geo) (:tx geo) viewport scissor)
            entry {:clip/id (:clip/id clip)
                   :geom-key (:key geo)
                   :vertex-count (:count geo)
                   :buffer-id vbuf
                   :model-m (:tx geo)
                   :scissor scissor
                   :viewport viewport}]
        [s (conj active-stack entry) (into bfx pfx) cmds]))))


(defn- pop-stencil-clip
  [s active-stack format sample-count]
  (let [d (count active-stack)
        top (peek active-stack)
        rest-stack (pop active-stack)]
    (if (zero? (:vertex-count top))
      [s rest-stack [] []]
      (let [[s pfx cmds] (stencil-pass-commands s format sample-count 3 d
                                                (:buffer-id top) (:vertex-count top)
                                                (:model-m top) (:viewport top) (:scissor top))]
        [s rest-stack pfx cmds]))))


(defn- sync-stencil-stack
  [s active-stack target-clips format sample-count viewport]
  (if (and (empty? active-stack) (empty? target-clips))
    [s active-stack [] []]
    (let [prefix-len (loop [i 0]
                       (if (and (< i (count active-stack))
                                (< i (count target-clips))
                                (= (:clip/id (nth active-stack i))
                                   (:clip/id (nth target-clips i))))
                         (recur (inc i))
                         i))
          [s stack-after-pops pop-fx pop-cmds]
          (loop [st s cur active-stack fx [] cmds []]
            (if (<= (count cur) prefix-len)
              [st cur fx cmds]
              (let [[st nxt pfx pcmds] (pop-stencil-clip st cur format sample-count)]
                (recur st nxt (into fx pfx) (into cmds pcmds)))))]
      (reduce (fn [[st cur fx cmds] clip]
                (let [[st nxt pfx pcmds] (push-stencil-clip st cur clip format sample-count viewport)]
                  [st nxt (into fx pfx) (into cmds pcmds)]))
              [s stack-after-pops pop-fx pop-cmds]
              (subvec (vec target-clips) prefix-len)))))


(defn- ready-atlas
  [s {:keys [atlas/id atlas/generation]}]
  (let [atlas (get-in s [:atlases [id generation]])]
    (when-not atlas
      (v/reject! :validation-failure "Atlas [id generation] is not allocated"))
    (when (= :lost (:status atlas))
      (throw (ex-info "Atlas is lost; recreate with a new generation"
                      {:dao.postgraphics/reason :wgpu/atlas-lost
                       :atlas/id id :atlas/generation generation})))
    (when (or (not= :ready (:status atlas))
              (and (not= :idle (:write-state atlas))
                   (not (contains? (get-in s [:atlas-readers [id generation :admission]]) :eviction))))
      (v/reject! :not-ready "Atlas has a pending create or write"))
    atlas))


(defn- text-static-texture-resource
  [atlas-snap]
  (let [tex (:atlas/texture atlas-snap)]
    (when (map? tex)
      (cond
        (= :font-atlas (:cache-key tex)) (if (font/embedded-atlas-texture? tex)
                                           tex
                                           (dissoc tex :cache-key))
        (or (contains? tex :cache-key) (contains? tex :resource/id)) tex
        (font/embedded-atlas-texture? tex) (assoc tex :cache-key :font-atlas)
        :else tex))))


(defn- draw-records
  [s draw format depth-attachment sample-count registry]
  (let [op-kind (:op/kind draw)
        mesh? (= :draw3d/mesh op-kind)
        mesh2d? (= :draw/mesh-2d op-kind)
        post? (= :draw/post op-kind)
        text? (= :draw/text op-kind)
        layout-2? (= :layout-2 (wire-profile s))
        glyph-builtin? (and text? layout-2?)
        instances (get-in draw [:op :instances])
        has-instances-key? (contains? (:op draw) :instances)
        instanced? (boolean (seq instances))
        stencil-depth (count (:stencil-clips draw))]
    (if (or (and has-instances-key? (not instanced?))
            (and (not mesh?) (not post?) (:model-m draw) (m/singular-2d-transform? (:model-m draw)))
            (and mesh2d? (or (empty? (get-in draw [:op :vertices]))
                             (empty? (get-in draw [:op :indices])))))
      [s [] []]
      (let [shadow (when mesh? (get-in draw [:op :shadow/source]))
            lit? (and mesh? (:lighting-enabled draw))
            text-atlas (when text?
                         (font/normalize-atlas (draw-font-atlas draw)))
            text-static-tex (when text-atlas (text-static-texture-resource text-atlas))
            image (when (or (and mesh? (not shadow))
                            (= :draw/image op-kind)
                            instanced?
                            (and mesh2d? (some? (get-in draw [:op :resource])))
                            text-static-tex)
                    (or text-static-tex (image-resource draw)))
            source (or image (:texture draw) (get-in draw [:op :resource]))
            external (when (= :external-texture (:resource/kind source))
                       (imported-external s (:foreign/id source)))
            atlas (when (= :atlas (:resource/kind source))
                    (ready-atlas s source))
            [s shadow-views sfx] (if shadow
                                   (bind-target-views s (mapv :target/id (:cascades shadow)) registry)
                                   [s [] []])
            [s post-views pfx] (if post?
                                 (bind-target-views s (mapv (comp :target/id second) (:inputs draw)) registry)
                                 [s [] []])
            [s allocation afx] (if (and mesh? (= :target-texture (:resource/kind image)))
                                 (if-let [allocation (get-in s [:encoding-targets (:target/id image)])]
                                   [s allocation []]
                                   (target s (:target/id image) registry))
                                 [s (when (:target/persistent? image)
                                      (get-in s [:persistent-targets (:target/id image) :allocation])) []])
            s (reduce ledger-touch s (:texture-ids allocation))
            target-fx (into (into sfx pfx) afx)
            depth-state (if (and mesh? (contains? #{1 2} depth-attachment))
                          (+ (if (:depth-test draw) 1 0) (if (:depth-write draw) 2 0))
                          0)
            stencil-mode (if (pos? stencil-depth) 1 0)
            kind (cond post? post-pipeline-kind
                       shadow 22
                       lit? 2
                       mesh? 3
                       instanced? 4
                       glyph-builtin? 12
                       (#{:draw/text :draw/image} op-kind) 1
                       (and mesh2d? (some? (get-in draw [:op :resource]))) 1
                       :else 0)
            textured? (or post? (#{1 2 3 4 12} kind))
            image (cond
                    (and image external) external
                    (and image atlas) atlas
                    :else image)
            _ (when (and (= :target-texture (:resource/kind image))
                         (not (pos? (:color-id allocation -1))))
                (if mesh?
                  (throw (ex-info "[wgpu/unsupported] Mesh albedo requires a color texture"
                                  {:dao.postgraphics/reason :wgpu/unsupported
                                   :event :wgpu/unsupported :code -8
                                   :reason :mesh-albedo-requires-color-texture}))
                  (v/reject! :unsupported-op "Target texture sampling requires W4")))
            clamp-one-mip? (false? (get-in draw [:op :texture/mipmap]))
            [s geo] (geometry s draw image)]
        (if (zero? (:count geo))
          [s [] []]
          (let [[s pipe fx] (pipeline s kind format depth-attachment depth-state sample-count 0 stencil-mode)
                [s vertex ibuf fx2] (ensure-geometry-buffers s geo)
                [s view fx3] (cond
                               post? [s nil []]
                               external [s (:res/id external) []]
                               atlas (texture-view-for s (:texture-id atlas) (:view-id atlas)
                                                       (:mip-count atlas) clamp-one-mip?)
                               allocation [s (:color-id allocation) []]
                               textured? (texture s image clamp-one-mip?)
                               :else [s nil []])
                [s samp fx4] (if textured? (sampler s (sampler-key draw)) [s nil []])
                [s ibuf-inst inst-chunks fx5]
                (if instanced?
                  (let [min-align (get-in s [:capabilities :min_storage_buffer_offset_alignment] 256)
                        max-bind (get-in s [:capabilities :max_storage_buffer_binding_size] 134217728)
                        packed (pack-instance-chunks (:config s) instances min-align max-bind)
                        [s sbuf sfx] (transient-buffer s :instances 17 (:bytes packed))]
                    [s sbuf (:chunks packed) sfx])
                  [s nil nil []])
                {:keys [width height]} (:viewport draw)
                [x y w h] (b/clamp-scissor (mapv #(constructed/pixel-int :wgpu-renderer/draw %1 (m/mfloor %2))
                                                 [:x :y :w :h] (:scissor draw))
                                           (constructed/pixel-int :wgpu-renderer/draw :viewport-width width)
                                           (constructed/pixel-int :wgpu-renderer/draw :viewport-height height))
                bindings (cond
                           post? (mapv (fn [slot view-id]
                                         {:op :texture :slot slot :view-id view-id :sampler-id samp})
                                       (range) post-views)
                           shadow [{:op :cascades
                                    :entries (mapv (fn [view-id cascade]
                                                     {:view-id view-id
                                                      :split (or (:split-depth cascade) 3.4028234663852886e38)
                                                      :bias (:bias cascade)
                                                      :matrix (:world-to-shadow cascade)})
                                                   shadow-views (:cascades shadow))}]
                           textured? [{:op :texture :slot 0 :view-id view :sampler-id samp}]
                           :else [])
                base-cmds (cond-> []
                            (pos? stencil-depth)
                            (conj {:op :stencil-ref :ref stencil-depth})
                            true
                            (into [{:op :pipeline :pipeline-id pipe}
                                   {:op :viewport :x 0 :y 0 :w width :h height :min-depth 0 :max-depth 1}
                                   (constructed/checked-record :wgpu-renderer/draw {:op :scissor :x x :y y :w w :h h})
                                   {:op :vertex :buffer-id vertex :offset 0}])
                            ibuf
                            (conj {:op :index :buffer-id ibuf :fmt (:index-format geo) :offset 0})
                            (not glyph-builtin?)
                            (into [{:op :uniforms :floats (vec (if mesh?
                                                                 (if shadow
                                                                   (concat (:mvp draw) (:model-m draw)
                                                                           (m/camera-view-matrix (:camera draw)))
                                                                   (pack/packed-vertex-uniforms draw))
                                                                 (uniforms draw)))}])
                            true
                            (into bindings))
                draw-emit (fn [icount]
                            (if ibuf
                              (constructed/checked-record :wgpu-renderer/draw
                                {:op :draw-indexed :index-count (:index-count geo)
                                 :first-index 0 :vertex-offset 0 :instance-count icount})
                              {:op :draw :vertex-count (:count geo) :first-vertex 0 :instance-count icount}))
                cmds (cond
                       glyph-builtin?
                       (let [runs (or (seq (:runs geo))
                                      [{:first-vertex 0 :vertex-count (:count geo) :effective-halo-px 0.0}])]
                         (reduce (fn [out {:keys [first-vertex vertex-count effective-halo-px]}]
                                   (-> out
                                       (conj {:op :uniforms
                                              :floats (vec (glyph-parameters-uniforms draw text-atlas effective-halo-px))})
                                       (conj {:op :draw :vertex-count vertex-count :first-vertex first-vertex :instance-count 1})))
                                 base-cmds runs))
                       instanced?
                       (reduce (fn [out {:keys [offset count]}]
                                 (-> out
                                     (conj {:op :lights :buffer-id ibuf-inst :offset offset :count count})
                                     (conj (draw-emit count))))
                               base-cmds inst-chunks)
                       lit?
                       (conj base-cmds {:op :lights :lighting-draw draw} (draw-emit 1))
                       :else
                       (conj base-cmds (draw-emit 1)))]
            [s (vec (concat target-fx fx fx2 fx3 fx4 fx5)) cmds]))))))


(defn- check-frame-supported!
  [s lowered]
  (let [caps (:capabilities s)
        caps (if (= :layout-2 (wire-profile s))
               caps
               (assoc (or caps {:version 1}) :custom-font-atlas false :mesh-3d-shadowed false))
        res (frame-supported? caps lowered)]
    (when-not (:supported? res)
      (throw (ex-info (str "[wgpu/unsupported] " (:reason res))
                      {:dao.postgraphics/reason :wgpu/unsupported
                       :event :wgpu/unsupported :code -8
                       :capability (:capability res) :reason (:reason res)})))))


(defn- unknown-revision-targets
  [s]
  (into #{} (keep (fn [[k v]] (when (:revision-unknown? v) k))) (:persistent-targets s)))


(defn- check-revision-known!
  [s lowered]
  (let [unknown (unknown-revision-targets s)]
    (when (seq unknown)
      (let [draws (mapcat :draws (:passes lowered))
            hit (or (some unknown (map :target (:passes lowered)))
                    (some unknown (keys (:target-registry lowered)))
                    (some (comp unknown :layer/source) (:xr/layers lowered))
                    (some (comp unknown :target/id :resource :op) draws)
                    (some (comp unknown :target/id :texture) draws)
                    (some (comp unknown :target/id second) (mapcat :inputs draws))
                    (some unknown (map :target/id (mapcat (comp :cascades :shadow/source :op) draws))))]
        (when hit
          (throw (ex-info "Persistent target revision is unknown; recreate target or reset context"
                          {:dao.postgraphics/reason :target-revision-unknown
                           :target/id hit})))))))


(defn- encode-lighting-arena
  [s records]
  (let [alignment (get-in s [:capabilities :min_storage_buffer_offset_alignment] 256)
        max-size (get-in s [:capabilities :max_storage_buffer_binding_size] 134217728)
        max-lights (quot (- max-size 48) 48)
        [records data] (reduce (fn [[out data] record]
                                 (if-let [draw (:lighting-draw record)]
                                   (let [logical-count (count (:lights draw))
                                         physical-count (max 1 logical-count)
                                         _ (when (> physical-count max-lights)
                                             (throw (ex-info "[wgpu/unsupported] Mesh lighting exceeds storage binding limit"
                                                             {:dao.postgraphics/reason :wgpu/unsupported
                                                              :event :wgpu/unsupported :code -8
                                                              :reason :mesh-light-limit-exceeded})))
                                         padding (mod (- (count data)) alignment)
                                         offset (+ (count data) padding)
                                         floats (pack/packed-lighting-block draw logical-count physical-count)]
                                     [(conj out {:op :lights :offset offset :count physical-count})
                                      (into (into data (repeat padding 0)) (b/f32s (:config s) floats))])
                                   [(conj out record) data]))
                               [[] []] records)]
    (if (seq data)
      (let [data (b/frozen data)
            [s id effects] (transient-buffer s :lighting 17 data)]
        [s (mapv #(if (and (= :lights (:op %)) (nil? (:buffer-id %)))
                    (assoc % :buffer-id id)
                    %) records) effects])
      [s records []])))


(defn encode-frame
  "Pure lowered-frame → [state effects]. Submission metadata comes from terminal.
   No byte array returned by this function is subsequently mutated."
  [s lowered metadata]
  (when-not (:ready? s) (v/reject! :not-ready "Awaiting wgpu ready"))
  (check-frame-supported! s lowered)
  (check-revision-known! s lowered)
  (when (or (and (:persistent-targets-before lowered)
                 (not= (:persistent-targets-before lowered) (:persistent-targets s)))
            (and (nil? (:persistent-targets-before lowered))
                 (some #(contains? (:persistent-targets s) %) (keys (:target-registry lowered)))))
    (v/reject! "Persistent target state changed since frame lowering"))
  (let [id (surface-id s metadata)
        surface (require-surface s id)
        profile (wire-profile s)
        layout-2? (= :layout-2 profile)
        _ (lower/check-xr-layer-limit! (count (:xr/layers lowered))
                                       (get-in surface [:xr/capabilities :max-quad-layers] 0))
        multiview (mapv :xr/multiview-eyes (:passes lowered))
        eyes (some identity multiview)
        _ (when eyes
            (lower/check-xr-multiview! surface)
            (when-let [active (:xr/eyes surface)]
              (let [camera-fields [:view-matrix :projection-matrix :position]
                    cameras (fn [views]
                              (mapv #(select-keys (get views %) camera-fields)
                                    [:left :right]))]
                (when-not (= (cameras eyes) (cameras active))
                  (v/reject! "Multiview cameras must match the active XR frame")))))
        s (-> s
              (assoc :encoding-surface id)
              (update :frame-seq (fnil inc 0)))
        passes (:passes lowered)
        pass-chains (loop [i 0 chain-by-target {} out []]
                      (if (= i (count passes))
                        out
                        (let [p (nth passes i)
                              tkey [(:target p) (:xr/eye p)]
                              cid (if (or (= :clear (get-in p [:depth :load]))
                                          (not (contains? chain-by-target tkey)))
                                    i
                                    (get chain-by-target tkey))]
                          (recur (inc i) (assoc chain-by-target tkey cid) (conj out cid)))))
        chain-stencil? (reduce-kv (fn [m i cid]
                                    (if (some #(seq (:stencil-clips %)) (:draws (nth passes i)))
                                      (assoc m cid true)
                                      m))
                                  {} pass-chains)
        [s effects records]
        (reduce (fn [[s effects records] pass-idx]
                  (let [pass (nth passes pass-idx)
                        stencil? (boolean (get chain-stencil? (nth pass-chains pass-idx)))
                        [s t fx] (target s (:target pass) (:target-registry lowered) stencil?)
                        _ (when (and stencil? (not= 6 (:depth-format t)))
                            (throw (ex-info "[wgpu/unsupported] Target depth attachment lacks stencil aspect"
                                            {:dao.postgraphics/reason :wgpu/unsupported
                                             :event :wgpu/unsupported :code -8
                                             :capability :stencil-clip})))
                        pass-depth-att (cond
                                         (= -1 (:depth-id t)) 0
                                         (= 6 (:depth-format t)) 2
                                         :else 1)
                        ;; v8-2 §3.1: a multisampled pass carries the hardware
                        ;; resolve target recorded at :target/pop; the resolve
                        ;; allocation is ensured before the pass references it.
                        [s rt rfx] (if-let [rid (:resolve-to pass)]
                                     (target s rid (:target-registry lowered))
                                     [s nil []])
                        s (cond-> (assoc-in s [:encoding-targets (:target pass)] t)
                            rt (assoc-in [:encoding-targets (:resolve-to pass)] rt))
                        [r g blue a] (get-in pass [:color :clear-value] [0 0 0 1])
                        begin (cond-> {:op :begin-pass :color-id (:color-id t) :depth-id (:depth-id t)
                                       :color-load (if (= :clear (get-in pass [:color :load])) 1 0)
                                       :depth-load (if (= :clear (get-in pass [:depth :load])) 1 0)
                                       :color-store (if (= :discard (get-in pass [:color :store])) 1 0)
                                       :depth-store (if (= :discard (get-in pass [:depth :store])) 1 0)
                                       :clear-r r :clear-g g :clear-b blue :clear-a a :clear-depth 1}
                                (and (:resolve-to pass) (not layout-2?))
                                (assoc :op :begin-pass-msaa :resolve-id (:color-id rt)))
                        ;; Layout-2 pass prefix: 0x16 :resolve, 0x17 :revision on persistent write
                        prev-rev (when (and layout-2? (contains? (:persistent-targets lowered) (:target pass)))
                                   (get-in s [:persistent-targets (:target pass) :revision]))
                        next-rev (when (and layout-2? (contains? (:persistent-targets lowered) (:target pass)))
                                   (get-in lowered [:persistent-targets (:target pass) :revision]))
                        prefix (cond-> [begin]
                                 (and layout-2? (:resolve-to pass) (pos? (:color-id rt -1)))
                                 (conj {:op :resolve :view-id (:color-id rt)})
                                 (and layout-2? (integer? next-rev) (pos? next-rev) (pos? (:color-id t -1)))
                                 (conj {:op :revision :expected (if (and (integer? prev-rev) (pos? prev-rev)) prev-rev 0) :next next-rev}))
                        pass-format (:format t)
                        pass-sc (get t :sample-count 1)
                        [s active-clips fx commands]
                        (reduce (fn [[s active-clips fx records] draw]
                                  (let [[s more draw-cmds] (draw-records s draw pass-format
                                                                         pass-depth-att
                                                                         pass-sc
                                                                         (:target-registry lowered))]
                                    (if (empty? draw-cmds)
                                      [s active-clips (into fx more) records]
                                      (let [[s next-clips sfx scmds]
                                            (sync-stencil-stack s active-clips (or (:stencil-clips draw) [])
                                                                pass-format pass-sc (:viewport draw))
                                            raw-expected-rev (or (:target/expected-revision draw)
                                                                 (get-in draw [:texture :target/expected-revision])
                                                                 (get-in draw [:op :target/expected-revision]))
                                            expected-rev (when (and layout-2? (integer? raw-expected-rev))
                                                           raw-expected-rev)
                                            sampled-tid (when expected-rev
                                                          (or (get-in draw [:op :resource :target/id])
                                                              (get-in draw [:texture :target/id])
                                                              (some (fn [[_ v]] (when (:target/persistent? v) (:target/id v)))
                                                                    (:inputs draw))))
                                            sampled-vid (when sampled-tid
                                                          (get-in s [:persistent-targets sampled-tid :allocation :color-id]))
                                            draw-cmds (if (and expected-rev (pos? (or sampled-vid -1)))
                                                        (into [{:op :check-revision :target-id sampled-vid :expected expected-rev}]
                                                              draw-cmds)
                                                        draw-cmds)]
                                        [s next-clips (-> fx (into sfx) (into more))
                                         (-> records (into scmds) (into draw-cmds))]))))
                                [s [] (into fx rfx) prefix] (:draws pass))
                        [s _ exit-fx exit-cmds]
                        (if (seq active-clips)
                          (sync-stencil-stack s active-clips [] pass-format pass-sc nil)
                          [s [] [] []])]
                    [s (-> effects (into fx) (into exit-fx))
                     (-> records (into commands) (into exit-cmds) (conj {:op :end-pass}))]))
                [s [] []] (range (count passes)))
        [s effects layers] (encode-xr-layers s effects lowered)
        alignment (get-in s [:capabilities :min_uniform_buffer_offset_alignment] 256)
        stride (* alignment (quot (+ 191 alignment) alignment))
        slices (filterv #(= :uniforms (:op %)) records)
        data (when (seq slices)
               (b/frozen (mapcat #(concat (b/f32s (:config s) (:floats %))
                                          (repeat (- stride 192) 0)) slices)))
        [s uniform uniform-effects] (if data (transient-buffer s :arena 9 data) [s nil []])
        records (first (reduce (fn [[out offset] r]
                                 (if (= :uniforms (:op r))
                                   [(conj out (-> r (dissoc :floats) (assoc :buffer-id uniform :arena-offset offset))) (+ offset stride)]
                                   [(conj out r) offset])) [[] 0] records))
        [s records lighting-effects] (encode-lighting-arena s records)
        effects (into (into effects uniform-effects) lighting-effects)
        bound-transient-ids (into #{} (filter (transient-ids s)) (keep :buffer-id records))
        [s reap-effects] (reap-transient-buffers s bound-transient-ids)
        effects (into effects reap-effects)
        req (:next-req s)
        [s submit] (effect s :wgpu/submit-frame
                           (cond-> (merge metadata {:surface/id id :surface-epoch (:surface-epoch surface)
                                                    :cmd-bytes (b/encode-commands (:config s) req records profile)})
                             (= :xr-stereo (:surface/kind surface))
                             (merge (cond-> {:xr/pass-eyes (mapv :xr/eye (:passes lowered))
                                             :alpha-mode (:alpha-mode surface :opaque)}
                                      (some? (:xr/session-epoch surface))
                                      (assoc :xr/session-epoch (:xr/session-epoch surface))
                                      (some? (:xr/frame-seq surface))
                                      (assoc :xr/frame-seq (:xr/frame-seq surface))
                                      (some? (:xr/eyes surface))
                                      (assoc :xr/submitted-eyes (:xr/eyes surface)))
                                    (select-keys metadata [:xr/session-epoch :xr/frame-seq :alpha-mode :xr/submitted-eyes]))
                             ;; One descriptor per wire pass. A mask of 3 selects the
                             ;; two swapchain array layers in left/right view-index order.
                             eyes (assoc :xr/multiview-passes
                                         (mapv (fn [views]
                                                 (when views
                                                   {:view-mask 3
                                                    :eyes (mapv #(merge (get-in surface [:xr/eyes %])
                                                                        (get views %))
                                                                [:left :right])}))
                                               multiview)
                                         :xr/submitted-eyes (merge-with merge (:xr/eyes surface) eyes))
                             (seq layers) (assoc :xr/layers layers)
                             (seq (:platform-view/splits lowered))
                             (assoc :platform-view/splits (:platform-view/splits lowered))))]
    [(cond-> (dissoc s :encoding-surface :encoding-targets)
       (:persistent-targets lowered) (assoc :persistent-targets (:persistent-targets lowered))
       (seq bound-transient-ids) (assoc-in [:transient-pending req] {:surface/id id :res-ids bound-transient-ids}))
     (conj effects submit)]))


(defn- emit-atlas-lost
  [s atlas-key reason]
  (-> s
      (assoc-in [:atlases atlas-key :status] :lost)
      (assoc-in [:atlases atlas-key :write-state] :idle)
      (assoc-in [:atlases atlas-key :active-patch] nil)
      (assoc-in [:atlases atlas-key :queued-patches] [])
      (update :atlas-events (fnil conj [])
              {:event :wgpu/atlas-lost
               :atlas/id (first atlas-key)
               :atlas/generation (second atlas-key)
               :reason reason
               :device-epoch (:device-epoch s)})))


(defn- add-atlas-readers
  [s atlas-keys kind token]
  (reduce (fn [s [aid agen]]
            (update-in s [:atlas-readers [aid agen kind]] (fnil conj #{}) token))
          s atlas-keys))


(defn- remove-atlas-readers
  [s kind pred]
  (let [affected (volatile! #{})
        next-readers (reduce-kv
                       (fn [acc [aid agen k :as rk] readers]
                         (if (= k kind)
                           (let [kept (into #{} (remove pred) readers)]
                             (when (not= (count kept) (count readers))
                               (vswap! affected conj [aid agen]))
                             (if (seq kept) (assoc acc rk kept) acc))
                           (assoc acc rk readers)))
                       {} (:atlas-readers s))
        s (assoc s :atlas-readers next-readers)]
    (reduce dispatch-atlas-write-if-ready s @affected)))


(defn- promote-atlas-readers
  [s from-kind from-token to-kind to-token]
  (let [affected (volatile! #{})
        next-readers (reduce-kv
                       (fn [acc [aid agen k :as rk] readers]
                         (if (and (= k from-kind) (contains? readers from-token))
                           (let [kept (disj readers from-token)]
                             (vswap! affected conj [aid agen])
                             (if (seq kept) (assoc acc rk kept) acc))
                           (assoc acc rk readers)))
                       {} (:atlas-readers s))
        s (assoc s :atlas-readers next-readers)]
    (if (and (= to-kind :fenced) (<= to-token (:completed-watermark s 0)))
      (reduce dispatch-atlas-write-if-ready s @affected)
      (reduce dispatch-atlas-write-if-ready
              (add-atlas-readers s @affected to-kind to-token) @affected))))


(defn- begin-quarantine-destroy
  "v10 §3.2.2 child-view-first quarantine destroy: move texture to :quarantined
   bucket, evict from :static-textures, destroy child views first, and only
   emit parent :wgpu/destroy-resource after all child-view destroys ack :wgpu/ok."
  [s tex-id]
  (let [entry (get-in s [:texture-ledger tex-id])]
    (if (or (nil? entry) (= :quarantined (:bucket entry)))
      s
      (let [cache-key (:cache-key entry)
            st-entry (when cache-key (get-in s [:static-textures cache-key]))
            cpu-drop (if (and st-entry (not (false? (:retain-cpu? st-entry))))
                       (:residency-bytes st-entry 0)
                       0)
            s (-> s
                  (ledger-move tex-id :quarantined)
                  (cond-> cache-key (update :static-textures dissoc cache-key))
                  (update-in [:residency :cpu-recovery-bytes] - cpu-drop)
                  (update :texture-views #(into {} (remove (fn [[[tid _ _] _]] (= tid tex-id))) %)))
            child-views (vec (:child-views entry))]
        (if (seq child-views)
          (let [[s view-fx] (reduce (fn [[s fx] vid]
                                      (let [[s e] (effect s :wgpu/destroy-resource {:res/id vid})]
                                        [s (conj fx e)]))
                                    [s []] child-views)]
            (-> s
                (assoc-in [:evicting-resources tex-id]
                          {:tex-id tex-id :phase :destroying-views
                           :pending-view-reqs (set (map :req/id view-fx))
                           :parent-req nil :bytes (:bytes entry)})
                (update :outbound-pending into view-fx)))
          (let [[s parent-e] (effect s :wgpu/destroy-resource {:res/id tex-id})]
            (-> s
                (assoc-in [:evicting-resources tex-id]
                          {:tex-id tex-id :phase :destroying-parent
                           :pending-view-reqs #{}
                           :parent-req (:req/id parent-e) :bytes (:bytes entry)})
                (update :outbound-pending conj parent-e))))))))


(defn- quarantine-destroy-batch-tex
  "Move target texture `tex-id` to :quarantined and emit child-view-first
   :wgpu/destroy-resource effects in a single FIFO batch, debiting
   :quarantined-destroy-bytes only after all child views and parent ack :wgpu/ok."
  [s tex-id]
  (let [entry (get-in s [:texture-ledger tex-id])]
    (if (or (nil? entry) (= :quarantined (:bucket entry)))
      s
      (let [s (-> s
                  (ledger-move tex-id :quarantined)
                  (update :pending-target-creates dissoc tex-id)
                  (update :pending-target-reqs #(into {} (remove (fn [[_ t]] (= t tex-id))) %)))
            child-views (vec (:child-views entry))
            [s view-fx] (reduce (fn [[s fx] vid]
                                  (let [[s e] (effect s :wgpu/destroy-resource {:res/id vid})]
                                    [s (conj fx e)]))
                                [s []] child-views)
            [s parent-e] (effect s :wgpu/destroy-resource {:res/id tex-id})
            all-fx (conj view-fx parent-e)]
        (-> s
            (assoc-in [:evicting-resources tex-id]
                      {:tex-id tex-id :phase :destroying-batch
                       :pending-view-reqs (set (map :req/id view-fx))
                       :parent-req (:req/id parent-e)
                       :parent-destroyed? false
                       :bytes (:bytes entry)})
            (update :outbound-pending into all-fx))))))


(defn- handle-quarantine-event
  [s req-id tag]
  (when-let [[tex-id ev] (some (fn [[_ ev :as pair]]
                                 (when (or (contains? (:pending-view-reqs ev) req-id)
                                           (= (:parent-req ev) req-id))
                                   pair))
                               (:evicting-resources s))]
    (case (:phase ev)
      :destroying-views
      (if (= tag :wgpu/ok)
        (let [remaining (disj (:pending-view-reqs ev) req-id)]
          (if (empty? remaining)
            (let [[s parent-e] (effect s :wgpu/destroy-resource {:res/id tex-id})]
              (-> s
                  (assoc-in [:evicting-resources tex-id]
                            (assoc ev :phase :destroying-parent :pending-view-reqs #{}
                                   :parent-req (:req/id parent-e)))
                  (update :outbound-pending conj parent-e)))
            (assoc-in s [:evicting-resources tex-id :pending-view-reqs] remaining)))
        ;; Child view destroy failed: keep texture in :quarantined bucket (conservative).
        (cond-> (update s :evicting-resources dissoc tex-id)
          (:awaiting-eviction s) (assoc-in [:awaiting-eviction :failed?] true)))
      :destroying-parent
      (if (= tag :wgpu/ok)
        (let [gpu-drop (get-in s [:texture-bytes tex-id] 0)]
          (-> s
              (ledger-remove tex-id)
              (update :texture-bytes dissoc tex-id)
              (update-in [:residency :gpu-texture-bytes] - gpu-drop)
              (update :evicting-resources dissoc tex-id)
              (update :retired-textures (fnil disj #{}) tex-id)))
        ;; Parent destroy failed: keep :quarantined-destroy-bytes accounted!
        (cond-> (update s :evicting-resources dissoc tex-id)
          (:awaiting-eviction s) (assoc-in [:awaiting-eviction :failed?] true)))
      :destroying-batch
      (let [view-req? (contains? (:pending-view-reqs ev) req-id)
            parent-req? (= (:parent-req ev) req-id)]
        (if (= tag :wgpu/ok)
          (let [remaining (if view-req?
                            (disj (:pending-view-reqs ev) req-id)
                            (:pending-view-reqs ev))
                parent-done? (or (:parent-destroyed? ev) parent-req?)]
            (if (and (empty? remaining) parent-done?)
              (let [gpu-drop (get-in s [:texture-bytes tex-id] 0)]
                (-> s
                    (ledger-remove tex-id)
                    (update :texture-bytes dissoc tex-id)
                    (update-in [:residency :gpu-texture-bytes] - gpu-drop)
                    (update :evicting-resources dissoc tex-id)
                    (update :retired-textures (fnil disj #{}) tex-id)))
              (assoc-in s [:evicting-resources tex-id]
                        (assoc ev :pending-view-reqs remaining :parent-destroyed? parent-done?))))
          (cond-> (update s :evicting-resources dissoc tex-id)
            (:awaiting-eviction s) (assoc-in [:awaiting-eviction :failed?] true))))
      s)))


(defn- handle-atlas-event
  [s req-id tag]
  (when-let [[atlas-key atlas] (some (fn [[_ a :as pair]]
                                       (when (or (and (= :creating (:status a))
                                                      (contains? (:create-reqs a) req-id))
                                                 (and (= :write-in-flight (:write-state a))
                                                      (= req-id (get-in a [:active-patch :req/id]))))
                                         pair))
                                     (:atlases s))]
    (if (= :creating (:status atlas))
      (let [tex-id (:texture-id atlas)
            parent? (= req-id (:parent-create-req atlas))
            outcome-key (if parent? :parent-created? :view-created?)
            atlas (-> atlas
                      (assoc outcome-key (= tag :wgpu/ok))
                      (update :create-reqs disj req-id))
            s (assoc-in s [:atlases atlas-key] atlas)]
        (cond
          (seq (:create-reqs atlas)) s
          (and (:parent-created? atlas) (:view-created? atlas))
          (-> s
              (assoc-in [:atlases atlas-key :status] :ready)
              (ledger-move tex-id :live)
              (dispatch-atlas-write-if-ready atlas-key))
          :else
          (-> (if (:parent-created? atlas)
                (-> s
                    (assoc-in [:texture-ledger tex-id :child-views] #{})
                    (begin-quarantine-destroy tex-id))
                (ledger-remove s tex-id))
              (emit-atlas-lost atlas-key :create-failed))))
      ;; :write-in-flight completion
      (if (= tag :wgpu/ok)
        (let [next-rev (get-in atlas [:active-patch :next-revision])
              queued (:queued-patches atlas)
              s (assoc-in s [:atlases atlas-key :committed-rev] next-rev)]
          (if (seq queued)
            (-> s
                (assoc-in [:atlases atlas-key :active-patch] (first queued))
                (assoc-in [:atlases atlas-key :queued-patches] (vec (rest queued)))
                (assoc-in [:atlases atlas-key :write-state] :waiting-for-readers)
                (dispatch-atlas-write-if-ready atlas-key))
            (-> s
                (assoc-in [:atlases atlas-key :write-state] :idle)
                (assoc-in [:atlases atlas-key :active-patch] nil))))
        (emit-atlas-lost s atlas-key :write-failed)))))


(defn- handle-static-texture-event
  [s req-id tag]
  (let [id (get-in s [:pending-texture-reqs req-id])
        {:keys [parent-req view-req view-id] :as pending} (get-in s [:pending-texture-creates id])
        ok? (= tag :wgpu/ok)
        pending (cond-> pending
                  (= req-id parent-req) (assoc :parent-created? ok?)
                  (= req-id view-req) (assoc :view-created? ok?)
                  (not ok?) (assoc :failed? true))
        s (update s :pending-texture-reqs dissoc req-id)]
    (if (some #{id} (vals (:pending-texture-reqs s)))
      (assoc-in s [:pending-texture-creates id] pending)
      (let [s (update s :pending-texture-creates dissoc id)]
        (cond
          (not (:failed? pending)) (ledger-move s id :live)
          (:parent-created? pending)
          (-> s
              (assoc-in [:texture-ledger id :child-views] (if (:view-created? pending) #{view-id} #{}))
              (begin-quarantine-destroy id))
          :else
          (let [key (get-in s [:texture-ledger id :cache-key])
                entry (get-in s [:static-textures key])]
            (-> s
                (ledger-remove id)
                (update :static-textures dissoc key)
                (update :texture-views #(into {} (remove (fn [[[tid _ _] _]] (= tid id))) %))
                (update-in [:residency :gpu-texture-bytes] - (get-in s [:texture-bytes id] 0))
                (update-in [:residency :cpu-recovery-bytes] -
                           (if (:retain-cpu? entry) (:residency-bytes entry) 0))
                (update :texture-bytes dissoc id))))))))


(defn- handle-view-create-event
  [s req-id tag]
  (let [{:keys [tex-id view-key view-id]} (get-in s [:pending-view-creates req-id])
        s (update s :pending-view-creates dissoc req-id)]
    (if (= tag :wgpu/ok)
      (let [entry (get-in s [:texture-ledger tex-id])]
        (if (and entry
                 (not= :quarantined (:bucket entry))
                 (not (contains? (:evicting-resources s) tex-id)))
          (-> s
              (assoc-in [:texture-views view-key] view-id)
              (ledger-add-child-view tex-id view-id))
          (let [[s destroy-e] (effect s :wgpu/destroy-resource {:res/id view-id})]
            (cond-> (update s :outbound-pending conj destroy-e)
              (= :destroying-views (get-in s [:evicting-resources tex-id :phase]))
              (update-in [:evicting-resources tex-id :pending-view-reqs]
                         (fnil conj #{}) (:req/id destroy-e))))))
      s)))


(defn- handle-target-create-event
  [s req-id tag]
  (let [tid (get-in s [:pending-target-reqs req-id])
        {:keys [parent-req view-req view-id] :as pending} (get-in s [:pending-target-creates tid])
        ok? (= tag :wgpu/ok)
        pending (cond-> pending
                  (= req-id parent-req) (assoc :parent-created? ok?)
                  (= req-id view-req) (assoc :view-created? ok?)
                  (not ok?) (assoc :failed? true)
                  true (update :pending-reqs disj req-id))
        s (update s :pending-target-reqs dissoc req-id)]
    (if (seq (:pending-reqs pending))
      (assoc-in s [:pending-target-creates tid] pending)
      (let [s (update s :pending-target-creates dissoc tid)]
        (if (or (:failed? pending) (:drop-on-settle? pending))
          (let [entry (get-in s [:texture-ledger tid])]
            (cond
              (or (nil? entry) (= :quarantined (:bucket entry))) s
              (or (not (:failed? pending)) (:parent-created? pending))
              (let [views (cond
                            (not (:failed? pending)) (:child-views entry)
                            (:view-created? pending) #{view-id}
                            :else #{})]
                (-> s
                    (assoc-in [:texture-ledger tid :child-views] views)
                    (begin-quarantine-destroy tid)))
              :else (ledger-remove s tid)))
          s)))))


(defn- discard-resources
  [s]
  (let [s (reduce (fn [s [atlas-key atlas]]
                    (if (= :lost (:status atlas))
                      s
                      (emit-atlas-lost s atlas-key :device-lost)))
                  s (:atlases s))]
    (-> (if (:terminal s)
          (reduce drop-surface-submission s
                  (cons (:primary-surface-id s) (remove #{(:primary-surface-id s)} (keys (:surfaces s)))))
          s)
        (assoc :ready? false :surfaces {} :attaching-surfaces {} :pipeline-ids {} :target-pool {} :persistent-targets {} :external-textures {} :detached-generations {} :pending-lifecycle {} :outbound-pending []
               :sampler-ids {} :texture-views {} :pending-buffer-writes {} :logical-resources {} :retired-textures #{}
               :texture-bytes {} :pending-texture-reqs {} :pending-texture-creates {}
               :pending-view-creates {} :pending-target-reqs {} :pending-target-creates {} :failed-frames {}
               :residency-buckets {:live-bytes 0 :pending-create-bytes 0 :quarantined-destroy-bytes 0 :reserved-bytes 0}
               :texture-ledger {} :evicting-resources {} :awaiting-eviction nil
               :transient-buffers {} :transient-requests {} :transient-pending {}
               :atlases {} :atlas-readers {} :awaiting-atlas-write nil
               :in-flight-fenced {} :in-flight-unfenced {} :completed-watermark 0 :awaiting-drain nil)
        ;; GPU residency dies with the device; retained CPU recovery bytes
        ;; survive for re-upload (v8 §2.2), while zero-CPU-retention entries are dropped.
        (assoc-in [:residency :gpu-texture-bytes] 0)
        (update :static-buffers #(into {} (keep (fn [[k entry]]
                                                  (when (not (false? (:retain-cpu? entry)))
                                                    [k (dissoc entry :id)]))) %))
        (dissoc :sampler-id)
        (update :geometry-cache #(into {} (keep (fn [[k entry]]
                                                  (when (some? (:bytes entry))
                                                    [k (dissoc entry :buffer-id)]))) %))
        (update :static-textures #(into {} (keep (fn [[k entry]]
                                                   (when (not (false? (:retain-cpu? entry)))
                                                     [k (dissoc entry :texture-id :view-id)]))) %)))))


(defn- configure-surface
  [s event id]
  (let [current (get-in s [:surfaces id])
        attaching (get-in s [:attaching-surfaces id])
        epoch (:surface-epoch event)]
    (if (and epoch (:surface-epoch current) (< epoch (:surface-epoch current)))
      s
      (let [next-surface (merge {:alpha-mode :opaque :max-in-flight 1}
                                current
                                (select-keys attaching [:alpha-mode :width :height])
                                (select-keys event [:alpha-mode :width :height :surface-epoch :surface-format]))
            nw (:width next-surface)
            nh (:height next-surface)
            stale-ds (filterv (fn [k]
                                (and (vector? k)
                                     (= ::surface-ds (first k))
                                     (= id (second k))
                                     (or (not= nw (nth k 2)) (not= nh (nth k 3)))))
                              (keys (:target-pool s)))]
        (-> s
            (retire-target-pool-keys stale-ds)
            (assoc-in [:surfaces id] next-surface)
            (update :attaching-surfaces dissoc id))))))


(defn- xr-session-event?
  [s id event]
  (let [surface (get-in s [:surfaces id])
        session (:xr/session-epoch surface)]
    (and session (= session (:xr/session-epoch event))
         (= (:device-epoch s) (get event :device-epoch (:device-epoch s)))
         (= (:surface-epoch surface) (get event :surface-epoch (:surface-epoch surface))))))


(declare pin-submission)


(defn handle-event
  "Apply a host event. The caller must flush the returned state's
   :outbound-pending effects after the call."
  [s event]
  (let [tag (or (:event event) (:message/kind event))
        epoch (:device-epoch event)
        id (surface-id s event)
        stale? (and epoch (:device-epoch s) (< epoch (:device-epoch s)))]
    (cond
      stale? s
      (= tag :wgpu/ready)
      (if (or (nil? (:device-epoch s)) (> epoch (:device-epoch s)))
        (let [s (-> (discard-resources s)
                    (assoc :ready? true :device-epoch epoch :primary-surface-id id
                           :capabilities (:capabilities event)))
              layout-2? (= :layout-2 (wire-profile s))
              legacy-surface? (and (not layout-2?)
                                   (or (some? (:surface-epoch event))
                                       (and (:width event) (:height event))))]
          (if legacy-surface?
            (configure-surface s event id)
            s))
        s)
      (= tag :wgpu/submission-completed)
      (let [seq-no (:submission-seq event)
            status (get event :status 0)]
        (if (and (= epoch (:device-epoch s))
                 (zero? status)
                 (integer? seq-no) (pos? seq-no))
          (let [w (max (:completed-watermark s 0) seq-no)]
            (-> s
                (assoc :completed-watermark w)
                (update :in-flight-fenced
                        #(into {} (remove (fn [[k _]] (<= k w))) %))
                (remove-atlas-readers :fenced #(<= % w))
                queue-transient-reap))
          s))
      (= tag :wgpu/surface-detached)
      (if (or (nil? epoch) (= epoch (:device-epoch s)))
        (let [current (get-in s [:surfaces id])
              ev-se (:surface-epoch event)]
          (cond-> s
            (or (nil? ev-se) (nil? current) (= ev-se (:surface-epoch current)))
            (detach-surface id)
            (= (:req/id event) (get-in s [:attaching-surfaces id :req/id]))
            (update :attaching-surfaces dissoc id)))
        s)
      (and (:awaiting-drain s)
           (contains? #{:wgpu/ok :wgpu/error} tag)
           (= (:req/id event) (get-in s [:awaiting-drain :req/id]))
           (or (nil? epoch) (= epoch (:device-epoch s))))
      (let [barrier-reqs (get-in s [:awaiting-drain :barrier-reqs])]
        (if (= tag :wgpu/ok)
          (-> s
              (update :in-flight-unfenced #(apply dissoc % barrier-reqs))
              (assoc :awaiting-drain nil)
              (remove-atlas-readers :unfenced barrier-reqs)
              queue-transient-reap)
          (-> s
              (assoc :awaiting-drain nil :last-drain-error event))))
      (= tag :xr/ready)
      (let [request (get-in s [:attaching-surfaces id])
            blend (get event :xr/environment-blend (:xr/environment-blend request :opaque))
            foveation (get event :xr/foveation (:xr/foveation request :none))
            caps (:xr/capabilities event)]
        (if (and (= epoch (:device-epoch s))
                 (= :xr/attach-session (:effect request))
                 (or (nil? caps) (contains? (:foveation-levels caps) foveation))
                 (or (nil? (:req/id event)) (= (:req/id event) (:req/id request))))
          (-> s
              (detach-surface id)
              (configure-surface (merge {:width (:eye-width caps) :height (:eye-height caps)} event) id)
              (update-in [:surfaces id] merge
                         {:surface/kind :xr-stereo
                          :xr/session-epoch (:xr/session-epoch event)
                          :xr/capabilities caps
                          :xr/multiview? (and (true? (:xr/multiview? request))
                                              (true? (:multiview? caps)))
                          :xr/foveation foveation
                          :xr/environment-blend blend
                          :alpha-mode (if (= blend :alpha-blend) :premultiplied :opaque)}))
          s))
      (= tag :xr/frame-begin)
      (let [seq-no (:xr/frame-seq event)
            previous (get-in s [:surfaces id :xr/frame-seq])]
        (if (and (xr-session-event? s id event)
                 (not (get-in s [:surfaces id :xr/paused?])) (integer? seq-no)
                 (or (nil? previous) (> seq-no previous)))
          (-> s
              (update-in [:surfaces id] dissoc :xr/head-pose :xr/eyes :xr/needs-frame?)
              (update-in [:surfaces id] merge
                         (select-keys event [:xr/frame-seq :xr/predicted-display-time-us
                                             :xr/should-render? :xr/head-pose :xr/eyes])))
          s))
      (and (= tag :xr/session-state) (#{:paused :resumed} (:state event))
           (xr-session-event? s id event))
      (let [paused? (= :paused (:state event))]
        (if (= paused? (get-in s [:surfaces id :xr/paused?] false))
          s
          (-> s
              (drop-surface-submission id)
              (update-in [:surfaces id] dissoc :xr/eyes :xr/head-pose
                         :xr/predicted-display-time-us :xr/should-render?)
              (update-in [:surfaces id] assoc :xr/paused? paused? :xr/needs-frame? true))))
      (= tag :xr/session-state)
      (if (and (= :lost (:state event)) (xr-session-event? s id event))
        (let [s (discard-resources s)]
          (if-let [t (:terminal s)]
            (let [g ((:generation-id-fn t))]
              (update s :terminal
                      #(-> %
                           (assoc :generation-id g
                                  :presented-frame-id nil
                                  :submission-id (if (:async? %) 1 0)
                                  :next-submission-id 1)
                           (terminal/emit-signal! (terminal/reset-signal g)))))
            s))
        s)
      (#{:wgpu/device-lost :dao.terminal/reset} tag) (discard-resources s)
      (and (#{:wgpu/error :wgpu/unsupported} tag)
           (= (:req/id event) (get-in s [:attaching-surfaces id :req/id]))
           (get-in s [:attaching-surfaces id]))
      (update s :attaching-surfaces dissoc id)
      (and (= epoch (:device-epoch s))
           (get-in s [:transient-pending (:req/id event)])
           (#{:wgpu/frame-submitted :wgpu/frame-presented :wgpu/error :wgpu/unsupported} tag))
      (let [req-id (:req/id event)
            {:keys [res-ids] sid :surface/id} (get-in s [:transient-pending req-id])
            s (update s :transient-pending dissoc req-id)
            accepted? (or (#{:wgpu/frame-submitted :wgpu/frame-presented} tag)
                          (= :acceptance-unknown (:disposition event)))
            s (if accepted? (pin-submission s sid req-id (:submission-seq event) res-ids) s)]
        (cond-> (queue-transient-reap s)
          (and (#{:wgpu/frame-submitted :wgpu/frame-presented} tag)
               (not (get-in s [:capabilities :gpu-completion-events]))
               (not (false? (get-in s [:capabilities :blocking-drain])))
               (> (transient-inflight-count s) (get-in s [:config :transient-inflight-frames] default-transient-inflight-frames)))
          request-drain))
      (and (or (nil? epoch) (= epoch (:device-epoch s)))
           (#{:wgpu/ok :wgpu/error :wgpu/unsupported} tag))
      (let [req-id (:req/id event)]
        (cond
          (contains? (:transient-requests s) req-id)
          (handle-transient-request s req-id tag)

          (some? (handle-quarantine-event s req-id tag))
          (handle-quarantine-event s req-id tag)

          (some? (handle-atlas-event s req-id tag))
          (handle-atlas-event s req-id tag)

          (contains? (:pending-buffer-writes s) req-id)
          (let [{:keys [buffer-key geom-key]} (get-in s [:pending-buffer-writes req-id])
                s (update s :pending-buffer-writes dissoc req-id)]
            (if (= tag :wgpu/ok)
              (let [role (first buffer-key)]
                (cond-> (update-in s [:static-buffers buffer-key] dissoc :bytes)
                  (and geom-key (= :vertex role)) (update-in [:geometry-cache geom-key] dissoc :bytes)
                  (and geom-key (= :index role)) (update-in [:geometry-cache geom-key] dissoc :index-bytes)))
              s))

          (contains? (:pending-texture-reqs s) req-id)
          (handle-static-texture-event s req-id tag)

          (contains? (:pending-view-creates s) req-id)
          (handle-view-create-event s req-id tag)

          (contains? (:pending-target-reqs s) req-id)
          (handle-target-create-event s req-id tag)

          :else
          (if-let [[foreign-id _] (some (fn [[_ entry :as pair]]
                                          (when (= req-id (:req/id entry)) pair))
                                        (:external-textures s))]
            (if (= tag :wgpu/ok)
              (assoc-in s [:external-textures foreign-id :imported?] true)
              (update s :external-textures dissoc foreign-id))
            s)))
      (= tag :wgpu/surface-reconfigured)
      (if (or (get-in s [:surfaces id]) (get-in s [:attaching-surfaces id]))
        (configure-surface s event id) s)
      (= tag :surface/surface-destroyed)
      (if (= :xr-stereo (get-in s [:surfaces id :surface/kind]))
        (detach-xr-surface s id)
        (detach-surface s id))
      (and (#{:surface/suspended :surface/resumed} tag) (get-in s [:surfaces id]))
      (assoc-in s [:surfaces id :suspended?] (= tag :surface/suspended))
      :else s)))


(defn bind
  "Inject separate frame/event readers and effect/signal writers. No effects before ready."
  [frames events effects config]
  (let [s (initial-state config) config (:config s)]
    (assoc s :event-reader events :effect-writer effects
           :event-cursor (:dao.stream/cursor (stream/cursor events :dao.stream/newest))
           :terminal (terminal/bind frames (assoc config :async? true)))))


(defn- lose
  [s]
  (discard-resources (update s :terminal terminal/transport-lost!)))


(defn- pending-for
  [s id]
  (if (= id (:primary-surface-id s))
    (get-in s [:terminal :pending-submission])
    (get-in s [:surfaces id :terminal :pending-submission])))


(defn- pin-submission
  [s surface-id req-id sub-seq res-ids]
  (let [res-ids (or res-ids #{})]
    (if (and (integer? sub-seq) (pos? sub-seq))
      (if (> sub-seq (:completed-watermark s 0))
        (assoc-in s [:in-flight-fenced sub-seq] {:req/id req-id :surface/id surface-id :res-ids res-ids})
        s)
      (assoc-in s [:in-flight-unfenced req-id] {:surface/id surface-id :res-ids res-ids}))))


(defn- mark-targets-revision-unknown
  [s written-targets]
  (reduce (fn [s tid]
            (if (contains? (:persistent-targets s) tid)
              (update-in s [:persistent-targets tid]
                         #(-> % (dissoc :revision :initialized?) (assoc :revision-unknown? true)))
              s))
          s (keys written-targets)))


(defn- drop-target-pool
  [s]
  (retire-target-pool-keys s (vec (keys (:target-pool s)))))


(defn- wipe-non-texture-caches
  [s request-ids]
  (-> s
      drop-target-pool
      (assoc :pipeline-ids {} :static-buffers {}
             :geometry-cache {} :sampler-id nil :sampler-ids {}
             :texture-views {}
             :pending-buffer-writes (apply dissoc (:pending-buffer-writes s) request-ids))))


(defn- non-texture-request?
  [previous-state req-id]
  (and (not (contains? (:pending-texture-reqs previous-state) req-id))
       (not (contains? (:pending-view-creates previous-state) req-id))))


(defn- active-event-step
  [s event]
  (let [previous-state s
        t (terminal/handle-event! (:terminal s) event)
        s (handle-event (assoc s :terminal t) event)
        s (if (and (= :wgpu/ready (:event event)) (:ready? s))
            (assoc-in s [:terminal :device-epoch] (:device-epoch s)) s)
        p (:pending-submission t)
        previous (get-in previous-state [:terminal :pending-submission])
        s (if (and (= :wgpu/frame-presented (:event event)) previous (nil? p)
                   (not (:submitted? previous)))
            (let [sid (surface-id s event)]
              (-> s
                  (update :persistent-targets merge (:persistent-targets previous))
                  (remove-atlas-readers :pending #{[sid (:req-id previous)]})))
            s)
        req-id (:req/id event)
        s (if (and (contains? #{:wgpu/frame-submitted :wgpu/frame-presented} (:event event))
                   (contains? (:failed-frames s) req-id))
            (update s :failed-frames dissoc req-id)
            s)
        failed (when (and (contains? #{:wgpu/error :wgpu/unsupported} (:event event))
                          (= (:device-epoch s) (:device-epoch event))
                          (not (and p (contains? (:request-ids p) req-id))))
                 (some (fn [[_ entry]]
                         (when (contains? (:request-ids entry) req-id) entry))
                       (:failed-frames s)))]
    (cond
      ;; v10 §2.2–§2.3: :wgpu/frame-submitted is the sole linearization event
      ;; that commits persistent-target revisions and pins GPU resources.
      (and (= :wgpu/frame-submitted (:event event))
           (= (:device-epoch s) (:device-epoch event))
           p (= (:req-id p) req-id))
      (let [sid (surface-id s event)
            sub-seq (:submission-seq event)
            fenced? (and (integer? sub-seq) (pos? sub-seq))]
        (-> s
            (assoc-in [:terminal :pending-submission :submitted?] true)
            (update :persistent-targets merge (:persistent-targets p))
            (pin-submission sid (:req-id p) sub-seq (:res-ids p))
            (promote-atlas-readers :pending [sid (:req-id p)]
                                   (if fenced? :fenced :unfenced)
                                   (if fenced? sub-seq (:req-id p)))))
      (and (contains? #{:wgpu/ok :wgpu/error :wgpu/unsupported} (:event event))
           (= (:device-epoch s) (:device-epoch event))
           (get-in s [:pending-lifecycle req-id]))
      (let [{:keys [target/id] expected-allocation :allocation}
            (get-in s [:pending-lifecycle req-id])
            s (update s :pending-lifecycle dissoc req-id)]
        (if (and (not= :wgpu/ok (:event event))
                 (= (:allocation (get-in s [:persistent-targets id])) expected-allocation))
          (let [s (update s :persistent-targets dissoc id)]
            (reduce retire-target-tex s (:texture-ids expected-allocation)))
          s))
      (and (contains? #{:wgpu/error :wgpu/unsupported} (:event event))
           (= (:device-epoch s) (:device-epoch event)) p
           (contains? (:request-ids p) req-id))
      (let [sid (surface-id s event)
            disp (:disposition event)
            submit-id (:req-id p)
            reqs (:request-ids p)]
        (cond
          ;; Legacy library negative submit return: acceptance is unknown.
          ;; Keep pins in :in-flight-unfenced until drain/loss and mark written
          ;; persistent targets :revision-unknown? (never roll back).
          (and (= :wgpu/error (:event event))
               (= :acceptance-unknown disp)
               (= submit-id req-id))
          (-> s
              (assoc :terminal (terminal/drop-submission! t))
              (pin-submission sid submit-id nil (:res-ids p))
              (promote-atlas-readers :pending [sid submit-id] :unfenced submit-id)
              (mark-targets-revision-unknown (:persistent-targets p)))
          ;; Post-submit presentation error on revised library: acceptance was
          ;; irrevocable; keep committed revisions and pins intact.
          (:submitted? p)
          (assoc s :terminal (terminal/drop-submission! t))
          ;; Definite pre-submit rejection (:wgpu/unsupported or :disposition :rejected
          ;; or pre-submit prerequisite failure): roll back.
          :else
          (let [wipe? (and (not= submit-id req-id)
                           (non-texture-request? previous-state req-id))
                s (-> s
                      (assoc :terminal (terminal/drop-submission! t))
                      (remove-atlas-readers :pending #{[sid submit-id]}))
                s (if wipe? (wipe-non-texture-caches s reqs) s)]
            (if (not= submit-id req-id)
              (assoc-in s [:failed-frames submit-id]
                        {:req-id submit-id :surface/id sid :request-ids reqs :wiped? wipe?})
              s))))
      failed
      (let [submit-id (:req-id failed)]
        (if (= submit-id req-id)
          (update s :failed-frames dissoc submit-id)
          (if (and (not (:wiped? failed))
                   (non-texture-request? previous-state req-id))
            (-> s
                (wipe-non-texture-caches (:request-ids failed))
                (assoc-in [:failed-frames submit-id :wiped?] true))
            s)))
      (contains? #{:surface/resize :surface/scale-changed} (:event event))
      (let [id (surface-id s event)
            size (select-keys event [:width :height])]
        (if (and (:ready? s) (get-in s [:surfaces id]))
          (let [[s e] (effect s :wgpu/resize (assoc size :surface/id id))]
            (-> s (update-in [:surfaces id] merge size)
                (update :outbound-pending conj e))) s))
      :else s)))


(defn- tick-surface
  [s id event]
  (if (= id (:primary-surface-id s))
    (active-event-step s event)
    (if (get-in s [:surfaces id])
      (let [timestamp (:timestamp-ms event)
            s (on-surface s id
                          #(update % :terminal
                                   (fn [t]
                                     (cond-> (assoc t :timestamp-ms timestamp)
                                       (:append-accepted? t) terminal/submission-accepted!))))
            deadline (get-in s [:surfaces id :terminal :ack-deadline-ms])]
        (if (and deadline (>= timestamp deadline))
          (if (= :xr-stereo (get-in s [:surfaces id :surface/kind]))
            (xr-session-effect s {:surface/id id
                                  :xr/session-epoch (get-in s [:surfaces id :xr/session-epoch])
                                  :device-epoch (:device-epoch s)}
                               :xr/detach-session)
            (surface-effect s {:effect :wgpu/detach-surface :surface/id id
                               :device-epoch (:device-epoch s)}))
          s))
      s)))


(defn- event-step
  [s event]
  (let [tag (or (:event event) (:message/kind event))
        primary (:primary-surface-id s)
        id (surface-id s event)
        ;; Resource failures can arrive without a surface ID.
        owner (when-let [req (:req/id event)]
                (or (some (fn [id]
                            (when (contains? (:request-ids (pending-for s id)) req) id))
                          (keys (:surfaces s)))
                    (some (fn [[_ failed]]
                            (when (contains? (:request-ids failed) req) (:surface/id failed)))
                          (:failed-frames s))))
        id (if (contains? event :surface/id) id (or owner id))
        surface (get-in s [:surfaces id])]
    (cond
      (and (:device-epoch event) (:device-epoch s)
           (< (:device-epoch event) (:device-epoch s))) s
      (and (= :wgpu/frame-presented (:event event))
           (or (nil? surface)
               (and (:surface-epoch event)
                    (not= (:surface-epoch event)
                          (:surface-epoch (pending-for s id)))))) (handle-event s event)
      (#{:wgpu/device-lost :dao.terminal/reset} tag)
      (if (or (nil? (:device-epoch event)) (= (:device-epoch s) (:device-epoch event)))
        (lose s)
        s)
      (= :surface/tick tag)
      (if (contains? event :surface/id)
        (tick-surface s id event)
        (reduce #(tick-surface %1 %2 event) s
                (concat (remove #{primary} (keys (:surfaces s))) [primary])))
      (#{:surface/surface-destroyed :wgpu/surface-detached :wgpu/submission-completed
         :xr/ready :xr/frame-begin :xr/session-state} tag)
      (handle-event s event)
      (and (:awaiting-drain s)
           (contains? #{:wgpu/ok :wgpu/error} tag)
           (= (:req/id event) (get-in s [:awaiting-drain :req/id])))
      (handle-event s event)
      (= :wgpu/ready tag) (active-event-step s event)
      :else (on-surface s id #(active-event-step % event)))))


(defn- drain-events
  [s]
  (loop [s s n 0]
    (if (>= n 64) s
        (let [r (stream/next (:event-reader s) (:event-cursor s)) o (:dao.stream/outcome r)]
          (cond (= o :dao.stream/ok)
                (let [s (event-step (assoc s :event-cursor (:dao.stream/cursor r)) (:dao.stream/value r))]
                  (recur (cond-> s (and (:ready? s) (get-in s [:terminal :transport-disconnected?]))
                                 discard-resources)
                         (inc n)))
                (= o :dao.stream/blocked) s
                (:dao.stream/retry? r) s
                :else (cond-> (lose s) (:dao.stream/cursor r) (assoc :event-cursor (:dao.stream/cursor r))))))))


(defn flush-effects
  [s]
  (loop [s s]
    (if-let [e (first (:outbound-pending s))]
      (let [r (stream/append! (:effect-writer s) e) o (:dao.stream/outcome r)]
        (cond (= o :dao.stream/ok)
              (recur (cond-> (update s :outbound-pending #(vec (rest %)))
                       (= :wgpu/submit-frame (:effect e)) (on-surface (:surface/id e) #(update % :terminal terminal/submission-accepted!))))
              (or (= o :dao.stream/full) (:dao.stream/retry? r)) s
              :else (lose s))) s)))


(defn- frame-surface
  [s frame]
  (surface-id s (if (map? frame) frame (meta frame))))


(defn- pending-target-writes
  [s]
  (into #{} (mapcat #(keys (:persistent-targets (pending-for s %)))) (keys (:surfaces s))))


(defn- frame-ops
  [raw-frame]
  (let [f (if (map? raw-frame) (:frame raw-frame) raw-frame)]
    (when (sequential? f) f)))


(defn- frame-atlas-keys
  [ops]
  (into #{}
        (keep (fn [op]
                (when (map? op)
                  (let [src (or (:image/source op)
                                (:texture/source op)
                                (get-in op [:font/atlas :atlas/texture]))]
                    (when (and (vector? src) (= :atlas (first src)) (= 3 (count src)))
                      [(nth src 1) (nth src 2)])))))
        ops))


(defn- lowered-atlas-keys
  [lowered]
  (into #{}
        (keep (fn [draw]
                (let [r (or (get-in draw [:op :resource]) (:texture draw))]
                  (when (= :atlas (:resource/kind r))
                    [(:atlas/id r) (:atlas/generation r)]))))
        (mapcat :draws (:passes lowered))))


(defn- pinned-resource-ids
  [s]
  (let [fenced (mapcat :res-ids (vals (:in-flight-fenced s)))
        unfenced (mapcat :res-ids (vals (:in-flight-unfenced s)))
        pending (mapcat #(get-in (pending-for s %) [:res-ids]) (keys (:surfaces s)))]
    (into #{} (concat fenced unfenced pending))))


(defn- image-cache-key-and-bytes
  "Compute the prospective static-texture cache key and GPU byte size for a
   raw frame op's image or custom font-atlas resource (nil if not a static texture)."
  [op]
  (let [src (or (:image/source op)
                (:texture/source op)
                (when (= :draw/text (:op/kind op))
                  (get-in op [:font/atlas :atlas/texture])))
        r (when (map? src) src)]
    (when (and r (not (#{:target-texture :external-texture :atlas :placeholder} (:resource/kind r))))
      (let [rid (or (:resource/id r)
                    (when (and (vector? (:cache-key r)) (= :id (first (:cache-key r))))
                      (nth (:cache-key r) 1)))
            rev (or (:resource/revision r)
                    (when (and (vector? (:cache-key r)) (= :id (first (:cache-key r))))
                      (nth (:cache-key r) 2))
                    0)]
        (cond
          (contains? b/compressed-texture-formats (:format r))
          (let [mips (cond
                       (vector? (:mips r)) (:mips r)
                       (bytes/bytes? (:bytes r)) [(:bytes r)]
                       :else nil)]
            (when (and (seq mips) (every? bytes/bytes? mips))
              (let [k (if rid [:id rid rev]
                          (or (:cache-key r) [:compressed (:format r) (:width r) (:height r) (mapv (comp bytes/to-vector hash/sha256-bytes) mips)]))]
                [k (reduce + 0 (map bytes/length mips))])))

          (and (integer? (:width r)) (pos? (:width r))
               (integer? (:height r)) (pos? (:height r))
               (bytes/bytes? (:rgba r)))
          (let [k (if rid [:id rid rev]
                      (or (:cache-key r) [(:width r) (:height r) (bytes/to-vector (hash/sha256-bytes (:rgba r)))]))]
            [k (bytes/length (:rgba r))])

          :else nil)))))


(defn- frame-texture-demand
  [s ops]
  (let [pairs (keep image-cache-key-and-bytes ops)
        needed-keys (into #{} (map first) pairs)
        missing (reduce (fn [acc [k nbytes]]
                          (if (or (get-in s [:static-textures k :view-id]) (contains? acc k))
                            acc
                            (assoc acc k nbytes)))
                        {} pairs)]
    {:needed-keys needed-keys
     :needed-bytes (reduce + 0 (vals missing))}))


(defn- start-lru-evictions
  "Start child-view-first quarantine destroy on unpinned evictable LRU textures
   (retired revisions first, then ascending [:last-used-frame :alloc-seq]) until
   deficit bytes are covered. Returns [state started-bytes pinned-bytes]."
  [s deficit needed-keys]
  (let [pinned (pinned-resource-ids s)
        retired (:retired-textures s #{})
        candidates (->> (:texture-ledger s)
                        (filter (fn [[_ entry]]
                                  (and (:evictable? entry)
                                       (= :live (:bucket entry))
                                       (not (contains? needed-keys (:cache-key entry))))))
                        (sort-by (fn [[tid entry]]
                                   [(if (contains? retired tid) 0 1)
                                    (:last-used-frame entry 0)
                                    (:alloc-seq entry 0)])))
        [unpinned pinned-cands] ((juxt filter remove) #(not (contains? pinned (first %))) candidates)
        [s started] (reduce (fn [[s acc] [tid entry]]
                              (if (>= acc deficit)
                                (reduced [s acc])
                                [(begin-quarantine-destroy s tid) (+ acc (:bytes entry))]))
                            [s 0] unpinned)
        pinned-bytes (reduce + 0 (map (comp :bytes second) pinned-cands))]
    [s started pinned-bytes]))


(defn- release-eviction-reservation
  [s]
  (if-let [{:keys [reserved-bytes]} (:awaiting-eviction s)]
    (-> s
        (update-in [:residency-buckets :reserved-bytes] - reserved-bytes)
        (assoc :awaiting-eviction nil)
        (remove-atlas-readers :admission #{:eviction}))
    s))


(defn- check-frame-suspensions
  "Check whether the next frame must suspend in :awaiting-atlas-write or
   :awaiting-eviction without advancing the frame stream cursor.
   Returns [state suspended?]."
  [s id read]
  (if (not= :dao.stream/ok (:dao.stream/outcome read))
    [s false]
    (let [ops (frame-ops (:dao.stream/value read))]
      (if (empty? ops)
        [s false]
        (let [akeys (frame-atlas-keys ops)
              busy-atlases (into #{}
                                 (filter (fn [ak]
                                           (when-let [a (get-in s [:atlases ak])]
                                             (and (not= :lost (:status a))
                                                  (or (= :creating (:status a))
                                                      (not= :idle (:write-state a)))))))
                                 akeys)]
          (if (seq busy-atlases)
            [(assoc s :awaiting-atlas-write {:atlas-keys busy-atlases}) true]
            (let [gpu-cap (get-in s [:config :gpu-texture-budget-bytes])
                  lru-enabled? (not (false? (get-in s [:capabilities :lru-eviction] true)))]
              (if (and gpu-cap lru-enabled?)
                (let [{:keys [needed-keys needed-bytes]} (frame-texture-demand s ops)
                      deficit (- (+ (total-accounted-gpu-bytes s) needed-bytes) gpu-cap)]
                  (if (pos? deficit)
                    (let [evictable-total (reduce + 0
                                                  (keep (fn [[_ e]]
                                                          (when (and (:evictable? e)
                                                                     (= :live (:bucket e))
                                                                     (not (contains? needed-keys (:cache-key e))))
                                                            (:bytes e)))
                                                        (:texture-ledger s)))]
                      (if (< evictable-total deficit)
                        ;; Cannot possibly satisfy budget even after full eviction;
                        ;; let advance-frame fail cleanly with :wgpu/resource-budget-exceeded.
                        [s false]
                        (let [[s started _] (start-lru-evictions s deficit needed-keys)
                              s (if (and (< started deficit)
                                         (seq (:in-flight-unfenced s))
                                         (not (:awaiting-drain s))
                                         (not (false? (get-in s [:capabilities :blocking-drain] true))))
                                  (request-drain s)
                                  s)
                              s (-> s
                                    (add-atlas-readers akeys :admission :eviction)
                                    (update-in [:residency-buckets :reserved-bytes] (fnil + 0) needed-bytes)
                                    (assoc :awaiting-eviction {:needed-bytes needed-bytes
                                                               :reserved-bytes needed-bytes
                                                               :surface/id id
                                                               :needed-keys needed-keys}))]
                          [s true])))
                    [s false]))
                [s false]))))))))


(defn- advance-frame
  [s id busy? read admission-failed?]
  (let [surface (get-in s [:surfaces id])
        xr? (= :xr-stereo (:surface/kind surface))
        size (when (and (:width surface) (:height surface)) [(:width surface) (:height surface)])
        opts (cond-> (assoc (:config s) :persistent-targets (:persistent-targets s))
               size (assoc :viewport-size size)
               xr? (merge (select-keys surface [:surface/kind :xr/environment-blend
                                                :xr/capabilities :xr/multiview? :xr/head-pose])))
        validate (get-in s [:terminal :validate-frame!])
        present (fn [frame]
                  (when admission-failed?
                    (v/reject! :wgpu/error "Texture eviction failed"))
                  (require-surface s id)
                  (when (and xr?
                             (or (:xr/needs-frame? surface)
                                 (false? (:xr/should-render? surface))
                                 (nil? (:xr/frame-seq surface))
                                 (not= (:xr/session-epoch surface) (:xr/session-epoch frame))
                                 (not= (:xr/frame-seq surface) (:xr/frame-seq frame))))
                    (throw (ex-info "Submission does not match the active XR frame"
                                    {:dao.postgraphics/reason :stale-xr-frame
                                     :xr/session-epoch (:xr/session-epoch frame)
                                     :xr/frame-seq (:xr/frame-seq frame)})))
                  (when (or busy? (:suspended? surface))
                    (v/reject! :not-ready "Surface cannot accept another frame"))
                  (let [frame (if (map? frame) (:frame frame) frame)
                        _ (validate frame)
                        unknown (unknown-revision-targets s)
                        _ (when (and (seq unknown) (sequential? frame))
                            (when-let [hit (some (fn [op]
                                                   (when (map? op)
                                                     (or (unknown (:target/id op))
                                                         (unknown (:image/source op))
                                                         (unknown (:texture/source op))
                                                         (unknown (:layer/source op))
                                                         (unknown (:target/resolve-to op))
                                                         (some unknown (vals (:post/inputs op)))
                                                         (some (comp unknown :target/id) (get-in op [:shadow/source :cascades])))))
                                                 frame)]
                              (throw (ex-info "Persistent target revision is unknown; recreate target or reset context"
                                              {:dao.postgraphics/reason :target-revision-unknown
                                               :target/id hit}))))
                        lowered (lower/lower-frame frame opts)
                        pending-writes (pending-target-writes s)
                        _ (when (or (some pending-writes (keys (:target-registry lowered)))
                                    (some (comp pending-writes :layer/source) (:xr/layers lowered))
                                    (some (comp pending-writes :target/id image-resource)
                                          (mapcat :draws (:passes lowered)))
                                    (some (comp pending-writes :target/id second)
                                          (mapcat :inputs (mapcat :draws (:passes lowered))))
                                    (some pending-writes
                                          (map :target/id
                                               (mapcat (comp :cascades :shadow/source :op)
                                                       (mapcat :draws (:passes lowered))))))
                            (v/reject! :not-ready "Persistent target has an outstanding write"))
                        metadata (cond-> {:surface/id id
                                          :generation-id (get-in s [:terminal :generation-id])
                                          :submission-id (get-in s [:terminal :submission-id])}
                                   xr? (merge (select-keys surface [:xr/session-epoch :xr/frame-seq :alpha-mode])
                                              {:xr/submitted-eyes (:xr/eyes surface)}))
                        [next-state effects] (encode-frame s lowered metadata)
                        submit (last effects)
                        atlas-reads (lowered-atlas-keys lowered)
                        next-state (if (seq atlas-reads)
                                     (add-atlas-readers next-state atlas-reads :pending [id (:req/id submit)])
                                     next-state)
                        written-targets (merge (select-keys (:persistent-targets s)
                                                            (keep (fn [[k v]] (when (:resolved-from v) k))
                                                                  (:target-registry lowered)))
                                               (into {} (remove (fn [[k v]] (= v (get-in s [:persistent-targets k]))))
                                                     (:persistent-targets next-state)))
                        used-tex-ids (into #{}
                                           (keep (fn [[tid entry]]
                                                   (when (= (:frame-seq next-state) (:last-used-frame entry))
                                                     tid)))
                                           (:texture-ledger next-state))
                        bound-transient-ids (get-in next-state [:transient-pending (:req/id submit) :res-ids])
                        frame-effects (remove #(get-in next-state [:transient-requests (:req/id %) :destroy?]) effects)
                        res-ids (-> used-tex-ids
                                    (into bound-transient-ids)
                                    (into (keep :res/id frame-effects))
                                    (into (mapcat #(get-in % [:allocation :resource-ids]))
                                          (vals written-targets)))]
                    {:renderer-state (assoc next-state :persistent-targets (:persistent-targets s))
                     :persistent-targets written-targets
                     :res-ids res-ids
                     :atlas-reads atlas-reads
                     :effects effects :req-id (:req/id submit)
                     :surface-epoch (:surface-epoch submit)
                     :device-epoch (:device-epoch s) :geometry-report (:geometry-report lowered)
                     :request-ids (set (map :req/id frame-effects))}))
        t (:terminal s)
        result (terminal/step (cond-> (assoc t :validate-frame! identity :present-frame! present)
                                busy? (dissoc :pending-submission)) read)
        next-terminal (assoc (dissoc (:binding result) :present-frame!) :validate-frame! validate)
        attempt (:pending-submission next-terminal)]
    (if-let [next-state (:renderer-state attempt)]
      (assoc next-state :terminal (update next-terminal :pending-submission dissoc :renderer-state :effects)
             :outbound-pending (:effects attempt))
      (assoc s :terminal (cond-> next-terminal
                           busy? (merge (select-keys t surface-terminal-keys)))))))


(defn step-until-blocked
  "Advance the shared frame lane. A vector targets the primary by default.
   Use {:surface/id id :frame ops} to route a frame to a specific surface."
  [s]
  (let [s (-> s drain-events flush-effects (update :terminal terminal/flush-outbound!))
        {:keys [frame-handle cursor]} (:terminal s)]
    (cond
      (get-in s [:terminal :closed?])
      (release-eviction-reservation s)

      (or (not (:ready? s)) (seq (:outbound-pending s)) (seq (get-in s [:terminal :outbound-pending])))
      s

      ;; Resume check for :awaiting-atlas-write
      (:awaiting-atlas-write s)
      (let [akeys (get-in s [:awaiting-atlas-write :atlas-keys])
            still-busy? (some (fn [ak]
                                (when-let [a (get-in s [:atlases ak])]
                                  (and (not= :lost (:status a))
                                       (or (= :creating (:status a))
                                           (not= :idle (:write-state a))))))
                              akeys)]
        (if still-busy?
          s
          (step-until-blocked (assoc s :awaiting-atlas-write nil))))

      ;; Resume check for :awaiting-eviction
      (:awaiting-eviction s)
      (let [{:keys [needed-keys failed?]} (:awaiting-eviction s)
            gpu-cap (get-in s [:config :gpu-texture-budget-bytes])
            over (- (total-accounted-gpu-bytes s) gpu-cap)
            evicting-bytes (reduce + 0 (map :bytes (vals (:evicting-resources s))))
            still-needed (- over evicting-bytes)]
        (cond
          (or failed? (and (<= over 0) (empty? (:evicting-resources s))))
          (let [read (stream/next frame-handle cursor)
                id (frame-surface s (:dao.stream/value read))
                reserved (get-in s [:awaiting-eviction :reserved-bytes])]
            (-> s
                (update-in [:residency-buckets :reserved-bytes] - reserved)
                (assoc :awaiting-eviction nil)
                (on-surface id #(advance-frame % id (some? (pending-for s id)) read failed?))
                (remove-atlas-readers :admission #{:eviction})
                flush-effects))

          (pos? still-needed)
          (let [[s started pinned-bytes] (start-lru-evictions s still-needed needed-keys)
                s (if (and (< started still-needed) (pos? pinned-bytes)
                           (seq (:in-flight-unfenced s))
                           (not (:awaiting-drain s))
                           (not (false? (get-in s [:capabilities :blocking-drain] true))))
                    (request-drain s)
                    s)]
            (if (and (zero? started) (zero? pinned-bytes) (empty? (:evicting-resources s)))
              ;; Eviction cannot free enough (e.g. a destroy failed and stayed quarantined);
              ;; release reservation and let advance-frame fail with budget exceeded.
              (step-until-blocked (release-eviction-reservation s))
              (flush-effects s)))

          :else
          s))

      :else
      (let [read (when cursor (stream/next frame-handle cursor))
            id (frame-surface s (:dao.stream/value read))
            busy? (some? (pending-for s id))]
        (if (and (= 1 (count (:surfaces s)))
                 (or busy? (get-in s [:surfaces id :suspended?])))
          s
          (let [[s suspended?] (if busy? [s false] (check-frame-suspensions s id read))]
            (if suspended?
              (flush-effects s)
              (flush-effects (on-surface s id #(advance-frame % id busy? read false))))))))))


(defn poll
  [s wait?]
  (if (:ready? s) (let [[s e] (effect s :wgpu/poll {:wait? wait?})] (update s :outbound-pending conj e)) s))


(defn request-drain
  "Unfenced blocking-drain fallback (v10 §2.2): snapshots current
   :in-flight-unfenced request IDs into :awaiting-drain and emits
   {:effect :wgpu/poll :wait? true}. On correlated :wgpu/ok, those
   barrier requests retire; on :wgpu/error or :wgpu/device-lost, live
   work stays pinned."
  [s]
  (when-not (and (:ready? s) (not (false? (get-in s [:capabilities :blocking-drain] true))))
    (throw (ex-info "[wgpu/unsupported] Blocking drain is not supported"
                    {:dao.postgraphics/reason :wgpu/unsupported
                     :event :wgpu/unsupported :code -8
                     :capability :blocking-drain})))
  (if (or (:awaiting-drain s) (empty? (:in-flight-unfenced s)))
    s
    (let [barrier-reqs (set (keys (:in-flight-unfenced s)))
          [s e] (effect s :wgpu/poll {:wait? true})]
      (-> s
          (assoc :awaiting-drain {:req/id (:req/id e) :barrier-reqs barrier-reqs})
          (update :outbound-pending conj e)))))


(defn destroy-resource
  [s id]
  (when (some #(= id (:res/id %)) (vals (:transient-buffers s)))
    (v/reject! "Transient buffers are destroyed by frame retirement"))
  (let [[s e] (effect s :wgpu/destroy-resource {:res/id id})
        gpu-drop (get-in s [:texture-bytes id] 0)
        cpu-drop (reduce + 0 (keep (fn [[_ v]]
                                     (when (and (contains? #{(:texture-id v) (:view-id v)} id)
                                                (not (false? (:retain-cpu? v))))
                                       (:residency-bytes v)))
                                   (:static-textures s)))]
    (-> s (update :external-textures #(into {} (remove (fn [[_ entry]] (= id (:res/id entry))) %)))
        (update :static-buffers #(into {} (remove (fn [[_ v]] (= id (:id v))) %)))
        (update :geometry-cache #(into {} (map (fn [[k entry]] [k (cond-> entry (= id (:buffer-id entry)) (dissoc :buffer-id))]) %)))
        (update :pipeline-ids #(into {} (remove (fn [[_ v]] (= id v)) %)))
        (update :static-textures #(into {} (remove (fn [[_ v]] (contains? #{(:texture-id v) (:view-id v)} id)) %)))
        (update :texture-views #(into {} (remove (fn [[[tid _ _] vid]] (or (= id tid) (= id vid)))) %))
        (update :sampler-ids #(into {} (remove (fn [[_ v]] (= id v))) %))
        (ledger-remove id)
        (update :texture-bytes dissoc id)
        (update-in [:residency :gpu-texture-bytes] - gpu-drop)
        (update-in [:residency :cpu-recovery-bytes] - cpu-drop)
        (cond-> (= id (:sampler-id s)) (dissoc :sampler-id))
        (update :outbound-pending conj e))))
