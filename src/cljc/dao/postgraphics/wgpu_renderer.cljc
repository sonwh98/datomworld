(ns dao.postgraphics.wgpu-renderer
  "Portable W1 rendering policy. Pure encode-frame plus directional stream driver.
   FIFO resource prerequisites need no round trips (r4 §7.1)."
  (:require [dao.postgraphics.binary :as b]
            [dao.host.bytes :as bytes]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.path :as path]
            [dao.postgraphics.font :as font]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.terminal :as terminal]
            [dao.postgraphics.validation :as v]
            [dao.stream :as stream]))


(defn initial-state
  [config]
  {:config (merge {:supports-image? true} config) :ready? false :next-req 1 :next-res 1 :pipeline-ids {}
   :target-pool {} :static-buffers {} :static-textures {} :geometry-cache {} :outbound-pending []})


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


(defn- buffer
  [s usage data]
  ;; Content + usage, never object identity; cache survives loss with IDs removed.
  (let [key [usage (bytes/to-vector data)]]
    (if-let [id (get-in s [:static-buffers key :id])]
      [s id []]
      (let [data (or (get-in s [:static-buffers key :bytes]) data)
            [s id effects] (resource s :wgpu/create-buffer {:usage usage :size (bytes/length data)})
            [s write] (effect s :wgpu/write-buffer {:res/id id :offset 0 :data-bytes data})]
        [(assoc-in s [:static-buffers key] {:id id :bytes data}) id (conj effects write)]))))


(defn- pipeline
  [s kind color-format]
  (let [key [kind color-format (:surface-format s) 1 0 0]]
    (if-let [id (get-in s [:pipeline-ids key])] [s id []]
            (let [[s id fx] (resource s :wgpu/create-pipeline
                                      {:cfg-bytes (b/encode-cfg {:kind kind :color-format color-format})})]
              [(assoc-in s [:pipeline-ids key] id) id fx]))))


(defn- target
  [s id registry]
  (if (= id :default) [s {:color-id 0 :depth-id 0 :format 0} []]
      (let [{:keys [width height format mipmap]} (get registry id)
            _ (when mipmap (v/reject! :unsupported-op "W1 target mip generation requires W4"))
            fmt (case format :rgba8 1 :rgba16f 3 :rgba32f 4 :depth 5
                      (v/reject! :unsupported-op "Unsupported target format"))
            key [id width height fmt]]
        (if-let [t (get-in s [:target-pool key])] [s t []]
                (let [[s tex fx] (resource s :wgpu/create-texture {:desc-bytes (b/encode-descriptor :texture {:width width :height height :format fmt :usage 6})})
                      [s view fx2] (resource s :wgpu/create-texture-view {:texture-id tex :desc-bytes (b/encode-descriptor :view {:aspect (if (= fmt 5) 1 0)})})
                      [s depth fx3] (if (= fmt 5) [s view []]
                                        (resource s :wgpu/create-texture {:desc-bytes (b/encode-descriptor :texture {:width width :height height :format 5 :usage 2})}))
                      [s depth-view fx4] (if (= fmt 5) [s depth []]
                                             (resource s :wgpu/create-texture-view {:texture-id depth :desc-bytes (b/encode-descriptor :view {:aspect 1})}))
                      t {:color-id (if (= fmt 5) -1 view) :depth-id depth-view :format (if (= fmt 5) 255 fmt)}]
                  [(assoc-in s [:target-pool key] t) t (vec (concat fx fx2 fx3 fx4))])))))


(defn- sampler
  [s]
  (if-let [id (:sampler-id s)] [s id []]
          (let [[s id fx] (resource s :wgpu/create-sampler
                                    {:desc-bytes (b/encode-descriptor :sampler
                                                                      {:mag-filter 1 :min-filter 1 :mip-filter 0 :address 0})})]
            [(assoc s :sampler-id id) id fx])))


(defn- texture
  [s {:keys [width height rgba cache-key]}]
  (let [key (or cache-key [width height (bytes/to-vector rgba)])]
    (if-let [entry (get-in s [:static-textures key])]
      (if (:view-id entry) [s (:view-id entry) []]
          (texture (update s :static-textures dissoc key) (assoc entry :rgba (:bytes entry) :cache-key key)))
      (let [[s id fx] (resource s :wgpu/create-texture
                                {:desc-bytes (b/encode-descriptor :texture
                                                                  {:width width :height height :format 1 :usage 4})})
            [s write] (effect s :wgpu/write-texture {:res/id id :mip 0 :data-bytes rgba})
            [s view fx2] (resource s :wgpu/create-texture-view
                                   {:texture-id id :desc-bytes (b/encode-descriptor :view {})})]
        [(assoc-in s [:static-textures key] {:texture-id id :view-id view :bytes rgba :width width :height height})
         view (into (conj fx write) fx2)]))))


(defn- image-resource
  [draw]
  (let [r (get-in draw [:op :resource])]
    (cond
      (or (nil? r) (= :placeholder (:resource/kind r)))
      {:width 1 :height 1 :rgba (b/frozen [255 255 255 255]) :cache-key :placeholder}
      (= :target-texture (:resource/kind r)) r
      :else
      (let [{:keys [width height rgba]} r]
        (when-not (and (integer? width) (pos? width) (integer? height) (pos? height)
                       (bytes/bytes? rgba) (= (* width height 4) (bytes/length rgba)))
          (v/reject! :unloadable-image "Image requires realized RGBA8 bytes and positive integer dimensions"))
        r))))


(defn- geometry
  [s draw image]
  (let [kind (:op/kind draw)
        key (if (= kind :draw/text)
              [kind (select-keys draw [:text :baseline-x :baseline-y :font-size :font-family :color])]
              [kind (:op draw) (:model-m draw)])]
    (if-let [entry (get-in s [:geometry-cache key])] [s entry]
            (let [vertices (case kind
                             :draw/text (font/text-quad-vertices draw)
                             :draw/image (path/image-vertices draw image)
                             (path/draw-vertices draw))
                  entry {:key key :bytes (b/floats (:config s) (mapcat identity vertices)) :count (count vertices)}]
              [(assoc-in s [:geometry-cache key] entry) entry]))))


(defn- uniforms
  [draw]
  (let [{:keys [width height]} (:viewport draw)
        projection [(/ 2.0 width) 0 0 0 0 (/ 2.0 height) 0 0 0 0 1 0 -1 -1 0 1]]
    (concat projection (m/identity-mat4) (m/identity-mat4))))


(defn- draw-records
  [s draw format]
  (let [kind (if (contains? #{:draw/text :draw/image} (:op/kind draw)) 1 0)
        image (when (= :draw/image (:op/kind draw)) (image-resource draw))
        _ (when (= :target-texture (:resource/kind image))
            (v/reject! :unsupported-op "Target texture sampling requires W4"))
        [s geo] (geometry s draw image)]
    (if (zero? (:count geo)) [s [] []]
        (let [[s pipe fx] (pipeline s kind format)
              [s vertex fx2] (if-let [id (:buffer-id geo)] [s id []] (buffer s 3 (:bytes geo)))
              s (assoc-in s [:geometry-cache (:key geo) :buffer-id] vertex)
              [s view fx3] (if (= 1 kind)
                             (texture s (if (= :draw/text (:op/kind draw))
                                          {:width 256 :height 256 :rgba (font/atlas-rgba-bytes) :cache-key :font-atlas} image))
                             [s nil []])
              [s samp fx4] (if (= 1 kind) (sampler s) [s nil []])
              {:keys [width height]} (:viewport draw)
              [x y w h] (b/clamp-scissor (mapv #(int (m/mfloor %)) (:scissor draw))
                                           (int width) (int height))]
          [s (vec (concat fx fx2 fx3 fx4))
           (cond-> [{:op :pipeline :pipeline-id pipe}
                    {:op :viewport :x 0 :y 0 :w width :h height :min-depth 0 :max-depth 1}
                    {:op :scissor :x x :y y :w w :h h}
                    {:op :vertex :buffer-id vertex :offset 0}
                    {:op :uniforms :floats (vec (uniforms draw))}]
             (= 1 kind) (conj {:op :texture :slot 0 :view-id view :sampler-id samp})
             true (conj {:op :draw :vertex-count (:count geo) :first-vertex 0 :instance-count 1}))]))))


(defn encode-frame
  "Pure lowered-frame → [state effects]. Submission metadata comes from terminal.
   No byte array returned by this function is subsequently mutated."
  [s lowered metadata]
  (when-not (:ready? s) (v/reject! :not-ready "Awaiting wgpu ready"))
  (let [[s effects records]
        (reduce (fn [[s effects records] pass]
                  (let [[s t fx] (target s (:target pass) (:target-registry lowered))
                        [r g blue a] (get-in pass [:color :clear-value] [0 0 0 1])
                        begin {:op :begin-pass :color-id (:color-id t) :depth-id (:depth-id t)
                               :color-load (if (= :clear (get-in pass [:color :load])) 1 0)
                               :depth-load (if (= :clear (get-in pass [:depth :load])) 1 0)
                               :color-store (if (= :discard (get-in pass [:color :store])) 1 0)
                               :depth-store (if (= :discard (get-in pass [:depth :store])) 1 0)
                               :clear-r r :clear-g g :clear-b blue :clear-a a :clear-depth 1}
                        [s fx commands] (reduce (fn [[s fx records] draw]
                                                  (let [[s more commands] (draw-records s draw (:format t))]
                                                    [s (into fx more) (into records commands)]))
                                                [s fx [begin]] (:draws pass))]
                    [s (into effects fx) (into records (conj commands {:op :end-pass}))]))
                [s [] []] (:passes lowered))
        alignment (get-in s [:capabilities :min_uniform_buffer_offset_alignment] 256)
        stride (* alignment (quot (+ 191 alignment) alignment))
        slices (filterv #(= :uniforms (:op %)) records)
        data (when (seq slices)
               (b/frozen (mapcat #(concat (b/f32s (:config s) (:floats %))
                                          (repeat (- stride 192) 0)) slices)))
        [s uniform uniform-effects] (if data (buffer s 9 data) [s nil []])
        records (first (reduce (fn [[out offset] r]
                                 (if (= :uniforms (:op r))
                                   [(conj out (-> r (dissoc :floats) (assoc :buffer-id uniform :arena-offset offset))) (+ offset stride)]
                                   [(conj out r) offset])) [[] 0] records))
        effects (into effects uniform-effects)
        req (:next-req s)
        [s submit] (effect s :wgpu/submit-frame
                           (merge metadata {:cmd-bytes (b/encode-commands (:config s) req records)}))]
    [s (conj effects submit)]))


(defn- discard-resources
  [s]
  (-> s (assoc :ready? false :pipeline-ids {} :target-pool {} :outbound-pending [])
      (update :static-buffers #(into {} (map (fn [[k entry]] [k (dissoc entry :id)]) %)))
      (dissoc :sampler-id)
      (update :geometry-cache #(into {} (map (fn [[k entry]] [k (dissoc entry :buffer-id)]) %)))
      (update :static-textures #(into {} (map (fn [[k entry]] [k (dissoc entry :texture-id :view-id)]) %)))))


(defn handle-event
  [s event]
  (let [tag (:event event) epoch (:device-epoch event)
        stale? (and epoch (:device-epoch s) (< epoch (:device-epoch s)))]
    (if stale? s
        (cond
          (= tag :wgpu/ready)
          (if (or (nil? (:device-epoch s)) (> epoch (:device-epoch s)))
            (-> (discard-resources s) (assoc :ready? true :device-epoch epoch
                                             :surface-format (:surface-format event) :capabilities (:capabilities event))) s)
          (= tag :wgpu/device-lost) (discard-resources s)
          (= tag :wgpu/surface-reconfigured) (assoc s :surface-format (:surface-format event) :pipeline-ids {} :target-pool {})
          (contains? #{:surface/suspended :surface/surface-destroyed} tag) (assoc s :suspended? true)
          (= tag :surface/resumed) (assoc s :suspended? false)
          :else s))))


(defn bind
  "Inject separate frame/event readers and effect/signal writers. No effects before ready."
  [frames events effects config]
  (let [s (initial-state config) config (:config s)]
    (assoc s :event-reader events :effect-writer effects
           :event-cursor (:dao.stream/cursor (stream/cursor events :dao.stream/newest))
           :terminal (terminal/bind frames (assoc config :async? true
                                                  :validate-frame! #(lower/validate-frame! % config))))))


(defn- lose
  [s]
  (assoc (discard-resources s) :terminal (terminal/transport-lost! (:terminal s))))


(defn- event-step
  [s event]
  (let [t (terminal/handle-event! (:terminal s) event)
        s (assoc (handle-event s event) :terminal t)
        s (if (:transport-disconnected? t) (discard-resources s) s)
        s (if (and (= :wgpu/ready (:event event)) (:ready? s))
            (assoc-in s [:terminal :device-epoch] (:device-epoch s)) s)
        p (:pending-submission t)]
    (cond
      (and (contains? #{:wgpu/error :wgpu/unsupported} (:event event))
           (= (:device-epoch s) (:device-epoch event)) p
           (contains? (:request-ids p) (:req/id event)))
      (-> (assoc (discard-resources s) :ready? true) (assoc :terminal (terminal/drop-submission! t))
          (update :static-buffers #(into {} (map (fn [[k entry]] [k (dissoc entry :id)]) %)))
          (assoc :pipeline-ids {} :target-pool {} :outbound-pending []))
      (contains? #{:surface/resize :surface/scale-changed} (:event event))
      (if (:ready? s)
        (let [[s e] (effect s :wgpu/resize (select-keys event [:width :height]))]
          (-> s (assoc :target-pool {}) (assoc-in [:config :viewport-size] [(:width event) (:height event)])
              (update :outbound-pending conj e))) s)
      :else s)))


(defn- drain-events
  [s]
  (loop [s s n 0]
    (if (>= n 64) s
        (let [r (stream/next (:event-reader s) (:event-cursor s)) o (:dao.stream/outcome r)]
          (cond (= o :dao.stream/ok) (recur (event-step (assoc s :event-cursor (:dao.stream/cursor r)) (:dao.stream/value r)) (inc n))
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
                       (= :wgpu/submit-frame (:effect e)) (update :terminal terminal/submission-accepted!)))
              (or (= o :dao.stream/full) (:dao.stream/retry? r)) s
              :else (lose s))) s)))


(defn step-until-blocked
  [s]
  (let [s (-> s drain-events flush-effects)
        s (update s :terminal terminal/flush-outbound!)]
    (if (or (not (:ready? s)) (:suspended? s) (seq (:outbound-pending s))) s
        (let [present (fn [frame]
                        (let [lowered (lower/lower-frame frame (:config s))
                              [next-state effects] (encode-frame s lowered
                                                                 {:generation-id (get-in s [:terminal :generation-id])
                                                                  :submission-id (get-in s [:terminal :submission-id])})]
                          {:renderer-state next-state :effects effects :req-id (:req/id (last effects))
                           :device-epoch (:device-epoch s) :geometry-report (:geometry-report lowered)
                           :request-ids (set (map :req/id effects))}))
              result (terminal/step-until-blocked (assoc (:terminal s) :present-frame! present) 1)
              t (dissoc (:binding result) :present-frame!)
              attempt (:pending-submission t)]
          (if-let [next-state (:renderer-state attempt)]
            (flush-effects (assoc next-state :terminal (update t :pending-submission dissoc :renderer-state :effects)
                                  :outbound-pending (:effects attempt)))
            (assoc s :terminal t))))))


(defn poll
  [s wait?]
  (if (:ready? s) (let [[s e] (effect s :wgpu/poll {:wait? wait?})] (update s :outbound-pending conj e)) s))


(defn destroy-resource
  [s id]
  (let [[s e] (effect s :wgpu/destroy-resource {:res/id id})]
    (-> s (update :static-buffers #(into {} (remove (fn [[_ v]] (= id (:id v))) %)))
        (update :geometry-cache #(into {} (map (fn [[k entry]] [k (cond-> entry (= id (:buffer-id entry)) (dissoc :buffer-id))]) %)))
        (update :pipeline-ids #(into {} (remove (fn [[_ v]] (= id v)) %)))
        (update :static-textures #(into {} (remove (fn [[_ v]] (contains? #{(:texture-id v) (:view-id v)} id)) %)))
        (cond-> (= id (:sampler-id s)) (dissoc :sampler-id))
        (update :outbound-pending conj e))))
