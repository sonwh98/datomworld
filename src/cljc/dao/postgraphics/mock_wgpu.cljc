(ns dao.postgraphics.mock-wgpu
  "GPU-free FIFO effect interpreter. Records decoded wire fields, enforces
   resource prerequisites, and supports explicit delayed/failed outcomes."
  (:require [dao.postgraphics.binary :as b] [dao.host.bytes :as bytes]
            [dao.postgraphics.lowering :as lower]
            [dao.postgraphics.wgpu-renderer :as renderer]
            [dao.stream :as stream]))


(defn initial-state
  ([] (initial-state {}))
  ([options]
   (let [layout (get options :layout 1)
         l2? (= 2 layout)]
     (merge {:layout layout
             :device-epoch 1 :surface-epoch 1 :surface-format 2
             :width 64 :height 64 :surfaces {} :primary-surface-id :primary :resources {} :seen {} :records []
             :delayed [] :outbound-pending [] :fail {} :fail-present {} :delay #{}
             :emit-submitted? l2?
             :gpu-completion-events l2?
             :blocking-drain true
             :irrevocable-submit-acceptance true
             :next-submission-seq 0
             :target-revisions {}
             :xr/capabilities {:modes #{:immersive-vr :immersive-ar}
                               :environment-blends #{:opaque :alpha-blend}
                               :foveation-levels #{:none :fixed-low}
                               :multiview? false :max-quad-layers 4
                               :eye-width 1280 :eye-height 1440}
             :compression/features #{:texture-compression-bc}
             ;; v8-2 §3.1 / v10 §4.3: wire codes admitting 4x MSAA textures.
             ;; Layout-2 includes 6 (Depth24PlusStencil8).
             :msaa-4x-formats (if l2? #{1 2 3 5 6} #{1 2 3 5})}
            options))))


(defn- mock-profile
  [s]
  (if (= 2 (:layout s)) :layout-2 :legacy-mock))


(defn ready
  [s]
  (let [features (:compression/features s)
        bits (b/features->compression-bits features)
        l2? (= 2 (:layout s))
        base-caps {:surface/alpha-modes (:surface/alpha-modes s)
                   :version (if l2? 2 1)
                   :enabled-features [bits 0]
                   :compression/features features :msaa-4x-formats (:msaa-4x-formats s)
                   :formats (into {} (for [i (range 1 (if l2? 20 6))]
                                       [i {:renderable? true :blendable? (not (#{5 6} i)) :filterable? (not (#{5 6} i))}]))
                   :min_uniform_buffer_offset_alignment 256
                   :min_storage_buffer_offset_alignment (get s :min_storage_buffer_offset_alignment 256)
                   :max_texture_dimension_2d 8192
                   :max_storage_buffer_binding_size (get s :max_storage_buffer_binding_size 134217728)
                   :max_bind_groups 4}
        caps (if l2?
               (merge base-caps
                      {:gpu-completion-events (boolean (:gpu-completion-events s))
                       :blocking-drain (boolean (:blocking-drain s))
                       :irrevocable-submit-acceptance (boolean (:irrevocable-submit-acceptance s))
                       :mixed-2d-3d-order true
                       :offscreen-target-transitions true
                       :stencil-clip true
                       :instanced-2d true
                       :mesh-2d true
                       :msdf-glyph true
                       :write-texture-region true
                       :mesh-3d-lit true
                       :mesh-3d-shadowed true
                       :layout-2-post true
                       :lru-eviction (boolean (or (:gpu-completion-events s) (:blocking-drain s)))})
               ;; Layout-1 mock keeps its legacy post-process encoder.
               (assoc base-caps :layout-2-post true))]
    (cond-> {:event :wgpu/ready :req/id 0 :device-epoch (:device-epoch s)
             :capabilities caps}
      (not l2?)
      (assoc :surface-epoch (:surface-epoch s) :surface-format (:surface-format s)))))


(defn retire-submission
  "Explicit GPU retirement helper for Phase 1/2 tests: emits a
   :wgpu/submission-completed watermark event for the active device epoch."
  [s submission-seq]
  [(update s :retired-watermark (fnil max 0) submission-seq)
   {:event :wgpu/submission-completed :req/id 0
    :device-epoch (:device-epoch s)
    :submission-seq submission-seq :status 0}])


(defn xr-frame-begin
  [s id frame]
  (let [surface (get-in s [:surfaces id])]
    (merge frame {:event :xr/frame-begin :surface/id id
                  :device-epoch (:device-epoch s)
                  :surface-epoch (:surface-epoch surface)
                  :xr/session-epoch (:xr/session-epoch surface)})))


(defn handle-event
  "Invalidate mock device resources on loss or reset."
  [s event]
  (let [tag (or (:event event) (:message/kind event))
        id (get event :surface/id (:primary-surface-id s))
        session (get-in s [:surfaces id :xr/session-epoch])
        xr-lost? (and (= :xr/session-state tag) (= :lost (:state event))
                      session (= session (:xr/session-epoch event)))]
    (if (and (or xr-lost? (#{:wgpu/device-lost :dao.terminal/reset} tag))
             (= (:device-epoch s) (get event :device-epoch (:device-epoch s))))
      (-> s
          (update :device-epoch inc)
          (update :surfaces #(reduce-kv (fn [m k surface]
                                          (if (= :xr-stereo (:surface/kind surface)) m (assoc m k surface)))
                                        {} %))
          (assoc :resources {} :seen {} :delayed [] :outbound-pending []
                 :next-submission-seq 0 :retired-watermark 0 :drained-through 0))
      s)))


(defn- require-resource
  [s id kind]
  (let [r (get-in s [:resources id])]
    (when (or (nil? r) (:poisoned? r)) (throw (ex-info "Unknown/poisoned resource" {:code -2})))
    (b/check! (= kind (:kind r)) "Wrong resource kind") r))


(defn- view
  [s id aspect]
  (let [v (require-resource s id :view) t (require-resource s (:texture-id v) :texture)]
    (b/check! (= aspect (get-in v [:desc :aspect])) "Wrong attachment aspect")
    (b/check! (<= (+ (get-in v [:desc :base-mip]) (get-in v [:desc :mip-count])) (get-in t [:desc :mip-count])) "View mip out of range")
    [v t]))


(defn- submit
  [s e]
  (let [cmd (b/decode-commands (:cmd-bytes e) (mock-profile s))]
    (b/check! (= (:req/id e) (:req/id cmd)) "Header request mismatch")
    (loop [rs (:records cmd) pass nil pipe nil vertex nil uniform nil sampled [] pipe-sampled [] pipe-lights nil decoded []]
      (if-let [r (first rs)]
        (case (:op r)
          (:begin-pass :begin-pass-msaa)
          (let [c (:color-id r) d (:depth-id r)
                [_ ct] (when (pos? c) (view s c 0))
                [_ dt] (when (pos? d)
                         (let [v (require-resource s d :view)
                               t (require-resource s (:texture-id v) :texture)]
                           (view s d (if (= 6 (get-in t [:desc :format])) 0 1))))
                [_ rt] (when (and (= :begin-pass-msaa (:op r)) (:resolve-id r))
                         (view s (:resolve-id r) 0))
                extent (if ct [(get-in ct [:desc :width]) (get-in ct [:desc :height])]
                           (if dt [(get-in dt [:desc :width]) (get-in dt [:desc :height])] [(:width s) (:height s)]))
                fmt (if (= c -1) 255 (if ct (get-in ct [:desc :format]) (:surface-format s)))
                depth-fmt (cond (= -1 d) 0 dt (get-in dt [:desc :format]) :else 5)
                sc (if ct (get-in ct [:desc :sample-count] 1)
                       (if dt (get-in dt [:desc :sample-count] 1) 1))]
            (when (and ct dt) (b/check! (= (select-keys (:desc ct) [:width :height :sample-count]) (select-keys (:desc dt) [:width :height :sample-count])) "Attachment extents differ"))
            (when (zero? c) (b/check! (= 1 sc) "Swapchain color cannot pair with multisampled depth"))
            (when (zero? d) (b/check! (= 1 sc) "Default depth cannot pair with multisampled color"))
            ;; v8-2 §3.1: hardware resolve target must be single-sample with
            ;; matching extent and format, else the submit rejects with -7.
            (when (= :begin-pass-msaa (:op r))
              (b/check! (and ct (> (get-in ct [:desc :sample-count] 1) 1))
                        "MSAA resolve requires a multisampled color attachment"))
            (when rt
              (b/check! (= 1 (get-in rt [:desc :sample-count] 1)) "Resolve target must be single-sample")
              (when ct (b/check! (= (select-keys (:desc ct) [:width :height :format])
                                    (select-keys (:desc rt) [:width :height :format]))
                                 "Resolve target extent/format mismatch")))
            (recur (next rs) (assoc r :extent extent :format fmt :depth-format depth-fmt :sample-count sc) nil nil nil [] [] nil (conj decoded r)))
          :pipeline (let [p (:cfg (require-resource s (:pipeline-id r) :pipeline))
                          expected-da (let [df (:depth-format pass)]
                                        (cond (zero? df) 0 (= 6 df) 2 :else 1))]
                      (b/check! (= (if (zero? (:color-format p)) (:surface-format s) (:color-format p)) (:format pass)) "Pipeline format mismatch")
                      (b/check! (= (:depth-attachment p) expected-da) "Pipeline depth mismatch")
                      (b/check! (or (zero? (get p :stencil-mode 0)) (= 2 expected-da)) "Stencil mode requires depth attachment 2")
                      (b/check! (= (get p :sample-count 1) (get pass :sample-count 1)) "Pipeline/attachment sample_count mismatch")
                      (recur (next rs) (dissoc pass :cascade-bound?) p vertex uniform sampled [] nil (conj decoded r)))
          :vertex (let [v (require-resource s (:buffer-id r) :buffer)]
                    (b/check! (odd? (quot (:usage v) 2)) "Not vertex usage")
                    (b/check! (<= (:offset r) (:size v)) "Vertex offset")
                    (recur (next rs) pass pipe [v (:offset r)] uniform sampled pipe-sampled pipe-lights (conj decoded r)))
          :index (let [v (require-resource s (:buffer-id r) :buffer)]
                   (b/check! (and (odd? (quot (:usage v) 4)) (<= (:offset r) (:size v))) "Invalid index binding")
                   (recur (next rs) (assoc pass :index [v r]) pipe vertex uniform sampled pipe-sampled pipe-lights (conj decoded r)))
          :uniforms (let [v (require-resource s (:buffer-id r) :buffer) o (:arena-offset r)]
                      (b/check! (and (odd? (quot (:usage v) 8)) (zero? (mod o 256)) (<= (+ o 192) (:size v))) "Invalid uniform range/alignment")
                      (recur (next rs) pass pipe vertex v sampled pipe-sampled pipe-lights (conj decoded r)))
          :texture (let [id (:view-id r)
                         resource (get-in s [:resources id])
                         ;; v8-3 §4 / v5 §7.2: kinds 7+ bind mixed color and
                         ;; depth maps, so the aspect comes from the bound view
                         ;; itself, not the pipeline-wide texture_sample_kind.
                         mixed? (b/mixed-binding-kind? (get pipe :kind 0))
                         aspect (if mixed?
                                  (if (= :external-texture (:kind resource))
                                    0 (get-in resource [:desc :aspect] 0))
                                  (get pipe :texture-sample-kind 0))
                         external resource
                         [v t] (if (= :external-texture (:kind external))
                                 (do (b/check! (and (zero? aspect)
                                                    (= (:device-epoch s) (:device-epoch external)))
                                               "Invalid external texture binding")
                                     [external nil])
                                 (view s id aspect))
                         _ (when t
                             (b/check! (= 1 (get-in t [:desc :sample-count] 1))
                                       "Cannot bind multisampled texture")
                             (when mixed?
                               (b/check! (= (if (= 5 (get-in t [:desc :format])) 1 0)
                                            (get-in v [:desc :aspect]))
                                         "Texture binding aspect mismatches its format")))
                         _ (require-resource s (:sampler-id r) :sampler)]
                     (doseq [id [(:color-id pass) (:depth-id pass) (:resolve-id pass)] :when (and id (pos? id))]
                       (let [a (require-resource s id :view) x (:desc a) y (:desc v)]
                         (b/check! (not (and (= (:texture-id a) (:texture-id v)) (= (:aspect x) (:aspect y))
                                             (< (:base-mip x) (+ (:base-mip y) (:mip-count y)))
                                             (< (:base-mip y) (+ (:base-mip x) (:mip-count x))))) "Overlapping sampled attachment")))
                     (recur (next rs) pass pipe vertex uniform (conj sampled v) (conj pipe-sampled v) pipe-lights (conj decoded r)))
          :lights (let [v (require-resource s (:buffer-id r) :buffer)
                        align (get s :min_storage_buffer_offset_alignment 256)
                        max-bind (get s :max_storage_buffer_binding_size 134217728)
                        size (+ 48 (* 48 (:count r)))]
                    (when (zero? (:wgsl-len pipe 0))
                      ;; Model the missing bind-group layout error from native wgpu.
                      (b/check! (not (#{3 22} (:kind pipe))) "Pipeline forbids opcode 10"))
                    (b/check! (and (odd? (quot (:usage v) 16))
                                   (zero? (mod (:offset r) align))
                                   (<= size max-bind)
                                   (<= (+ (:offset r) size) (:size v))) "Invalid lights range")
                    (recur (next rs) pass pipe vertex uniform sampled pipe-sampled r (conj decoded r)))
          :viewport (do (b/check! (and (every? #(let [x (% r)] (and (number? x) (<= 0 x 1.0e30))) [:x :y :w :h :min-depth :max-depth])
                                       (<= (:min-depth r) (:max-depth r) 1)) "Invalid viewport")
                        (recur (next rs) pass pipe vertex uniform sampled pipe-sampled pipe-lights (conj decoded r)))
          :scissor (let [[w h] (:extent pass) [x y sw sh] (b/clamp-scissor (mapv r [:x :y :w :h]) w h)]
                     (recur (next rs) pass pipe vertex uniform sampled pipe-sampled pipe-lights (conj decoded (assoc r :x x :y y :w sw :h sh))))
          (:draw :draw-indexed)
          (do (b/check! pipe "Missing pipeline")
              (when (#{1 4 7 8 12} (:kind pipe))
                (b/check! (seq sampled) "Missing texture binding for textured pipeline"))
              (when (and (#{2 3} (:kind pipe)) (zero? (:wgsl-len pipe 0)))
                (b/check! (seq pipe-sampled) "Missing albedo binding for mesh"))
              (when (and (= 2 (:kind pipe)) (zero? (:wgsl-len pipe 0)))
                (b/check! pipe-lights "Missing lighting binding for lit mesh"))
              (when (= 22 (:kind pipe))
                (b/check! (and (:cascade-bound? pass) (empty? pipe-sampled))
                          "Shadowed mesh requires cascade bindings"))
              (when (= 4 (:kind pipe))
                (b/check! pipe-lights "Missing storage binding for instanced 2D pipeline")
                (b/check! (= (:instance-count r) (:count pipe-lights))
                          "Instanced draw instance-count must match bound storage header count"))
              (when (not= 4 (:kind pipe))
                (b/check! (= 1 (:instance-count r))
                          "Non-instanced draws require instance-count 1"))
              (when (= 16 (:kind pipe))
                (b/check! (and (empty? pipe-sampled) (nil? pipe-lights))
                          "kind 16 stencil pipeline forbids op 9 and op 10"))
              (when (= :draw-indexed (:op r))
                (let [[buffer binding] (:index pass)
                      size (if (= 0 (:fmt binding)) 2 4)]
                  (b/check! (and buffer (<= (+ (:offset binding) (* size (+ (:first-index r) (:index-count r)))) (:size buffer))) "Index range/missing binding")))
              (when-not (= 6 (:kind pipe))
                (b/check! (and vertex uniform) "Missing draw bindings")
                (when (= :draw (:op r))
                  (b/check! (<= (+ (second vertex) (* 48 (+ (:first-vertex r) (:vertex-count r)))) (:size (first vertex))) "Vertex range")))
              (recur (next rs) pass pipe vertex uniform sampled pipe-sampled pipe-lights (conj decoded r)))
          :surface-slot (recur (next rs) pass pipe vertex uniform sampled pipe-sampled pipe-lights (conj decoded r))
          :resolve (let [[_ rt] (view s (:view-id r) 0)]
                     (b/check! (= 1 (get-in rt [:desc :sample-count] 1)) "Resolve target must be single-sample")
                     (recur (next rs) (assoc pass :resolve-id (:view-id r)) pipe vertex uniform sampled pipe-sampled pipe-lights (conj decoded r)))
          :revision (recur (next rs) pass pipe vertex uniform sampled pipe-sampled pipe-lights (conj decoded r))
          :check-revision (do (view s (:target-id r) 0)
                              (recur (next rs) pass pipe vertex uniform sampled pipe-sampled pipe-lights (conj decoded r)))
          :cascades
          (do (b/check! (= 22 (:kind pipe)) "Cascade bind requires a shadow pipeline")
              (doseq [{:keys [view-id]} (:entries r)]
                (let [[v t] (view s view-id 1)]
                  (b/check! (and (= 5 (get-in t [:desc :format]))
                                 (= 1 (get-in t [:desc :sample-count] 1))
                                 (odd? (quot (get-in t [:desc :usage]) 4))
                                 (not-any? #(= (:texture-id v) (get-in s [:resources % :texture-id]))
                                           [(:color-id pass) (:depth-id pass) (:resolve-id pass)]))
                            "Invalid or writable cascade depth input")))
              (recur (next rs) (assoc pass :cascade-bound? true) pipe vertex uniform sampled
                     pipe-sampled pipe-lights (conj decoded r)))
          (:copy-texture :stencil-ref :push-viewport :pop-viewport :post-inputs)
          (recur (next rs) pass pipe vertex uniform sampled pipe-sampled pipe-lights (conj decoded r))
          :end-pass (recur (next rs) nil nil nil nil [] [] nil (conj decoded r)))
        (assoc cmd :records decoded)))))


(defn- interpret
  [s e]
  (let [id (:res/id e) kind (:effect e)
        profile (mock-profile s)]
    (case kind
      :wgpu/import-external-texture
      (let [{:keys [foreign/id attachment/gen width height frame/payload]} e
            descriptor (select-keys e [:foreign/id :attachment/gen :device-epoch :width :height])]
        (b/check! (and (b/id? (:res/id e)) (lower/foreign-id? id) (integer? gen) (pos? gen)
                       (integer? width) (pos? width) (integer? height) (pos? height)
                       (renderer/external-payload? payload))
                  "Invalid external texture descriptor")
        [(assoc-in s [:resources (:res/id e)] (assoc descriptor :kind :external-texture))
         descriptor])
      :wgpu/create-pipeline (let [cfg (b/decode-cfg (:cfg-bytes e) profile)]
                              [(assoc-in s [:resources id] {:kind :pipeline :cfg cfg}) cfg])
      (:wgpu/create-texture :wgpu/create-texture-view :wgpu/create-sampler)
      (let [t (case kind :wgpu/create-texture :texture :wgpu/create-texture-view :view :sampler)
            desc (b/decode-descriptor t (:desc-bytes e) profile)
            _ (when (= t :texture)
                (when-let [spec (get b/format-code->compressed (:format desc))]
                  (when-not (contains? (set (:compression/features s)) (:feature spec))
                    (throw (ex-info "Unsupported compressed texture format" {:code -8})))
                  (when-not (and (zero? (mod (:width desc) (:block-w spec)))
                                 (zero? (mod (:height desc) (:block-h spec))))
                    (throw (ex-info "Compressed texture dimensions must be block-aligned" {:code -7}))))
                (when (= 4 (:sample-count desc))
                  (when-not (contains? (:msaa-4x-formats s) (:format desc))
                    (throw (ex-info "Format does not support 4x MSAA" {:code -8}))))
                (when (> (:mip-count desc) (b/expected-mip-count (:width desc) (:height desc)))
                  (throw (ex-info "Texture mip-count exceeds full mip chain" {:code -7}))))
            r (cond-> {:kind t :desc desc} (= t :view) (assoc :texture-id (:texture-id e)))]
        (when (= t :view) (require-resource s (:texture-id e) :texture))
        [(assoc-in s [:resources id] r) desc])
      :wgpu/create-buffer (do (b/check! (and (integer? (:size e)) (<= 0 (:size e) b/max-id) (<= 0 (:usage e) 31)) "Buffer scalar range")
                              [(assoc-in s [:resources id] (assoc (select-keys e [:size :usage]) :kind :buffer)) (select-keys e [:size :usage])])
      :wgpu/write-buffer (let [r (require-resource s id :buffer)]
                           (when (:last-submission r)
                             (throw (ex-info "Submitted buffers are immutable" {:code -7 :no-poison? true})))
                           (b/check! (and (odd? (:usage r)) (<= 0 (:offset e)) (<= (+ (:offset e) (bytes/length (:data-bytes e))) (:size r))) "Invalid write range/usage")
                           [s {:offset (:offset e)}])
      :wgpu/write-texture (let [r (require-resource s id :texture)
                                desc (:desc r)]
                            (if (contains? b/format-code->compressed (:format desc))
                              (do (when-not (and (integer? (:mip e)) (<= 0 (:mip e)) (< (:mip e) (:mip-count desc)))
                                    (throw (ex-info "Compressed mip byte length mismatch" {:code -7})))
                                  (when-not (= (bytes/length (:data-bytes e))
                                               (b/compressed-mip-byte-length (:format desc) (:width desc)
                                                                             (:height desc) (:mip e)))
                                    (throw (ex-info "Compressed mip byte length mismatch" {:code -7})))
                                  [s {:mip (:mip e)}])
                              [s {:mip (:mip e)}]))
      :wgpu/write-texture-region
      (do (when-not (get s :write-texture-region (= 2 (:layout s)))
            (throw (ex-info "write-texture-region extension not enabled" {:code -8 :no-poison? true})))
          (let [r (require-resource s id :texture)
                desc (:desc r)
                {:keys [mip x y w h data-bytes]} e
                fmt (:format desc)
                sc (get desc :sample-count 1)]
            (when (pos? (bit-and (get desc :usage 0) 16))
              (throw (ex-info "Persistent targets require a revisioned render pass" {:code -7})))
            (when-not (and (integer? mip) (<= 0 mip) (< mip (:mip-count desc)))
              (throw (ex-info "Invalid mip" {:code -7})))
            (when (or (#{5 6} fmt) (> sc 1))
              (throw (ex-info "Depth or multisample upload unsupported" {:code -8})))
            (let [mw (max 1 (bit-shift-right (:width desc) mip))
                  mh (max 1 (bit-shift-right (:height desc) mip))]
              (when-not (and (integer? x) (integer? y) (integer? w) (integer? h)
                             (>= x 0) (>= y 0) (pos? w) (pos? h)
                             (<= (+ x w) mw) (<= (+ y h) mh))
                (throw (ex-info "Texture region out of bounds" {:code -7})))
              (let [spec (get b/format-code->compressed fmt)
                    [bw bh block-bytes] (if spec
                                          [(:block-w spec) (:block-h spec)
                                           (or (:bytes-per-block spec) (:block-bytes spec))]
                                          [1 1 (case fmt 1 4 2 4 3 8 4 16 7 1 8 2 4)])]
                (when (or (not (zero? (mod x bw))) (not (zero? (mod y bh)))
                          (and (< (+ x w) mw) (not (zero? (mod w bw))))
                          (and (< (+ y h) mh) (not (zero? (mod h bh)))))
                  (throw (ex-info "Compressed texture region is not block aligned" {:code -7})))
                (let [cols (quot (+ w (dec bw)) bw)
                      rows (quot (+ h (dec bh)) bh)
                      expected (* cols rows block-bytes)]
                  (when-not (= (bytes/length data-bytes) expected)
                    (throw (ex-info "Texture region upload length mismatch" {:code -7})))
                  [s {:mip mip :x x :y y :w w :h h}])))))
      :wgpu/destroy-resource
      (do (when-not (contains? (:resources s) id)
            (throw (ex-info "Unknown/destroyed resource" {:code -2})))
          (let [last-submit (get-in s [:resources id :last-submission] 0)
                retired (if (:gpu-completion-events s) (:retired-watermark s 0) (:drained-through s 0))]
            (when (> last-submit retired)
              (throw (ex-info "Buffer is still in flight" {:code -7}))))
          [(update s :resources dissoc id) {}])
      :wgpu/attach-surface
      (let [id (get e :surface/id (:primary-surface-id s))
            mode (:alpha-mode e :opaque)
            supported (get-in s [:surface/alpha-modes id] #{:opaque})
            epoch (inc (:last-surface-epoch s (:surface-epoch s)))
            surface (merge {:surface-format (:surface-format s)}
                           (select-keys e [:width :height])
                           {:surface-epoch epoch :alpha-mode mode})]
        (when-not (some #{mode} supported)
          (throw (ex-info "Unsupported surface alpha mode" {:code -8})))
        [(-> s (assoc :last-surface-epoch epoch) (assoc-in [:surfaces id] surface)) surface])
      :wgpu/detach-surface
      [(assoc-in s [:surfaces (get e :surface/id (:primary-surface-id s))] nil) {}]
      :xr/attach-session
      (let [id (get e :surface/id (:primary-surface-id s))
            caps (:xr/capabilities s)
            blend (:xr/environment-blend e :opaque)
            epoch (inc (:last-surface-epoch s (:surface-epoch s)))
            surface {:surface/kind :xr-stereo :surface-epoch epoch
                     :surface-format (:surface-format s)
                     :width (:eye-width caps) :height (:eye-height caps)
                     :xr/session-epoch epoch :xr/environment-blend blend
                     :xr/capabilities caps
                     :xr/multiview? (true? (:xr/multiview? e))
                     :xr/foveation (:xr/foveation e :none)
                     :alpha-mode (if (= blend :alpha-blend) :premultiplied :opaque)}]
        (when-not (and (contains? (:modes caps) (:xr/mode e))
                       (contains? (:environment-blends caps) blend)
                       (contains? (:foveation-levels caps) (:xr/foveation e :none))
                       (or (not (:xr/multiview? e)) (:multiview? caps)))
          (throw (ex-info "Unsupported XR session configuration" {:code -8})))
        [(-> s (assoc :last-surface-epoch epoch) (assoc-in [:surfaces id] surface)) surface])
      :xr/detach-session
      (let [id (get e :surface/id (:primary-surface-id s))
            session (get-in s [:surfaces id :xr/session-epoch])]
        [(if (and session (= session (:xr/session-epoch e)))
           (update s :surfaces dissoc id)
           s) {}])
      :wgpu/submit-frame
      (let [id (get e :surface/id (:primary-surface-id s))
            surface (get (:surfaces s) id
                         (when (= id (:primary-surface-id s)) s))]
        (when-not surface
          (throw (ex-info "Surface is not attached" {:code -11})))
        (when (and (= :xr-stereo (:surface/kind surface))
                   (or (not= (:xr/session-epoch e) (:xr/session-epoch surface))
                       (not= (:alpha-mode e) (:alpha-mode surface))))
          (throw (ex-info "Submission does not match XR surface" {:code -7})))
        (when (contains? e :xr/layers)
          (b/check! (= :xr-stereo (:surface/kind surface)) "XR layers require an xr-stereo surface")
          (lower/check-xr-layer-limit! (count (:xr/layers e))
                                       (get-in surface [:xr/capabilities :max-quad-layers] 0))
          (doseq [{:keys [view-id]} (:xr/layers e)]
            (if (= :external-texture (get-in s [:resources view-id :kind]))
              (let [external (require-resource s view-id :external-texture)]
                (b/check! (= (:device-epoch s) (:device-epoch external))
                          "Invalid XR layer external texture"))
              (let [texture-view (require-resource s view-id :view)
                    tex (require-resource s (:texture-id texture-view) :texture)]
                (b/check! (= 1 (get-in tex [:desc :sample-count] 1))
                          "XR layer source must be single-sample")
                (b/check! (= 0 (get-in texture-view [:desc :aspect] 0))
                          "XR layer source must be a color view")))))
        (let [multiview (:xr/multiview-passes e)
              _ (when (some some? multiview) (lower/check-xr-multiview! surface))
              decoded (submit (merge s surface) e)]
          (when multiview
            (let [passes (filter #(#{:begin-pass :begin-pass-msaa} (:op %)) (:records decoded))]
              (b/check! (= (count multiview) (count passes)) "Multiview pass count mismatch")
              (doseq [[pass views] (map vector passes multiview) :when views]
                (b/check! (and (= 3 (:view-mask views))
                               (= 0 (:color-id pass) (:depth-id pass))
                               (= (mapv #(get (:xr/submitted-eyes e) %) [:left :right])
                                  (:eyes views)))
                          "Invalid multiview target or view order"))))
          [s (merge decoded
                    (select-keys e [:xr/session-epoch :xr/frame-seq :xr/submitted-eyes
                                    :xr/pass-eyes :xr/multiview-passes :alpha-mode :xr/layers]))]))
      :wgpu/resize
      (let [id (get e :surface/id (:primary-surface-id s))
            surface (get (:surfaces s) id
                         (when (= id (:primary-surface-id s)) s))
            data (merge (select-keys surface [:surface-format :alpha-mode :surface-epoch])
                        (select-keys e [:width :height]))]
        (when-not surface
          (throw (ex-info "Surface is not attached" {:code -11})))
        [(assoc-in s [:surfaces id] data) data])
      :wgpu/poll [(cond-> s (:wait? e) (assoc :drained-through (:next-submission-seq s)))
                  {:wait? (:wait? e)}]
      (b/malformed! "Unknown effect"))))


(defn handle-effect
  "Pure [mock-state effect] → [mock-state events]. :fail maps req ID or effect
   kind to negative error code; :fail-present injects post-submit present
   failures; :delay is a set of req IDs or effect kinds."
  [s e]
  (let [key [(:device-epoch e) (:req/id e)]]
    (if (contains? (:seen s) key)
      [(update s :records conj {:kind (:effect e) :req/id (:req/id e) :duplicate? true}) (get-in s [:seen key])]
      (let [id (get e :surface/id (:primary-surface-id s))
            base (assoc (select-keys e [:req/id :device-epoch :res/id :surface/id])
                        :surface-epoch (or (get-in s [:surfaces id :surface-epoch])
                                           (:surface-epoch e) (:surface-epoch s)))
            [s decoded events]
            (try
              (when-not (= (:device-epoch s) (:device-epoch e)) (throw (ex-info "Obsolete epoch" {:code -2})))
              (when-let [code (or (get-in s [:fail (:req/id e)]) (get-in s [:fail (:effect e)]))]
                (throw (ex-info "Injected failure" {:code code :disposition :rejected})))
              (when (and (contains? #{:wgpu/import-external-texture :wgpu/create-buffer :wgpu/create-pipeline :wgpu/create-texture :wgpu/create-texture-view :wgpu/create-sampler} (:effect e))
                         (contains? (:resources s) (:res/id e))) (throw (ex-info "Reused resource ID" {:code -2})))
              (let [[s decoded] (interpret s e)
                    base (if-let [epoch (get-in s [:surfaces id :surface-epoch])]
                           (assoc base :surface-epoch epoch)
                           base)
                    ok (assoc base :event :wgpu/ok)
                    l2? (= 2 (:layout s))
                    [s events]
                    (case (:effect e)
                      :xr/attach-session [s [(merge base decoded {:event :xr/ready})]]
                      :wgpu/detach-surface
                      [s [(if l2? (assoc base :event :wgpu/surface-detached) ok)]]
                      :wgpu/submit-frame
                      (let [present-fail (or (get-in s [:fail-present (:req/id e)])
                                             (get-in s [:fail-present :wgpu/submit-frame]))
                            fenced? (boolean (:gpu-completion-events s))
                            next-seq (inc (:next-submission-seq s))
                            buffer-ids (keep :buffer-id (:records decoded))
                            s (reduce (fn [s id] (assoc-in s [:resources id :last-submission] next-seq))
                                      (assoc s :next-submission-seq next-seq) buffer-ids)
                            submitted (cond-> (merge base {:event :wgpu/frame-submitted}
                                                     (select-keys e [:generation-id :submission-id]))
                                        fenced? (assoc :submission-seq next-seq))
                            presented (merge base {:event :wgpu/frame-presented}
                                             (select-keys e [:generation-id :submission-id]))]
                        (cond
                          (and present-fail (not (:irrevocable-submit-acceptance s true)))
                          [s [(assoc base :event :wgpu/error :code present-fail
                                     :disposition :acceptance-unknown
                                     :message "Legacy post-submit presentation failed")]]
                          present-fail
                          [s (cond-> []
                               (:emit-submitted? s) (conj submitted)
                               true (conj (assoc base :event :wgpu/error :code present-fail
                                                 :disposition :rejected
                                                 :message "Post-submit presentation failed")))]
                          (:emit-submitted? s)
                          [s [submitted presented]]
                          :else
                          [s [presented]]))
                      (:wgpu/attach-surface :wgpu/resize)
                      (let [reconf (merge base decoded {:event :wgpu/surface-reconfigured})]
                        [s (if l2? [reconf] [ok reconf])])
                      [s [ok]])]
                [s decoded events])
              (catch #?(:cljd Object :clj Exception :cljs :default) ex
                [(if (and (contains? #{:wgpu/write-buffer :wgpu/write-texture :wgpu/write-texture-region} (:effect e))
                          (not (:no-poison? (ex-data ex)))
                          (= (:device-epoch s) (:device-epoch e))
                          (contains? (:resources s) (:res/id e)))
                   (assoc-in s [:resources (:res/id e) :poisoned?] true) s)
                 nil [(let [code (get (ex-data ex) :code -7)
                            disp (get (ex-data ex) :disposition
                                      (if (and (= :wgpu/submit-frame (:effect e))
                                               (not (:irrevocable-submit-acceptance s true)))
                                        :acceptance-unknown
                                        :rejected))]
                        (cond-> (assoc base :event (if (= -8 code) :wgpu/unsupported :wgpu/error)
                                       :code code :message (str ex))
                          (= :wgpu/error (if (= -8 code) :wgpu/unsupported :wgpu/error))
                          (assoc :disposition disp)))]]))
            delayed? (or (contains? (:delay s) (:req/id e)) (contains? (:delay s) (:effect e)))
            record {:surface/id (:surface/id e) :kind (:effect e) :req/id (:req/id e) :decoded decoded
                    :byte-counts (into {} (for [k [:cfg-bytes :desc-bytes :data-bytes :cmd-bytes] :when (get e k)] [k (bytes/length (get e k))]))}
            s (-> s (update :records conj record) (assoc-in [:seen key] (if delayed? [] events)))]
        (if delayed? [(update s :delayed into events) []] [s events])))))


(defn release-delayed
  [s]
  [(reduce (fn [s e] (update-in s [:seen [(:device-epoch e) (:req/id e)]] (fnil conj []) e))
           (assoc s :delayed []) (:delayed s)) (:delayed s)])


(defn bind
  [effects events options]
  (assoc (initial-state options) :effect-reader effects :event-writer events
         :cursor (:dao.stream/cursor (stream/cursor effects :dao.stream/newest))))


(defn bootstrap
  [s]
  (update s :outbound-pending conj (ready s)))


(defn- flush-events
  [s]
  (loop [s s]
    (if-let [e (first (:outbound-pending s))]
      (let [r (stream/append! (:event-writer s) e)]
        (cond (= :dao.stream/ok (:dao.stream/outcome r)) (recur (update s :outbound-pending #(vec (rest %))))
              (or (= :dao.stream/full (:dao.stream/outcome r)) (:dao.stream/retry? r)) s
              :else (assoc s :disconnected? true))) s)))


(defn step-until-blocked
  [s]
  (loop [s (flush-events s) n 0]
    (if (or (:disconnected? s) (seq (:outbound-pending s)) (>= n 64)) s
        (let [r (stream/next (:effect-reader s) (:cursor s)) o (:dao.stream/outcome r)]
          (cond (= o :dao.stream/ok) (let [[s events] (handle-effect (assoc s :cursor (:dao.stream/cursor r)) (:dao.stream/value r))]
                                       (recur (flush-events (update s :outbound-pending into events)) (inc n)))
                (or (= o :dao.stream/blocked) (:dao.stream/retry? r)) s
                :else (assoc s :disconnected? true))))))
