(ns dao.postgraphics.lowering
  "Shared validate-frame! and lower-frame for all dao.postgraphics
   backends.  validate-frame! is parameterized so platform divergences
   (render-target support, image ops, texture-source type) are injected
   rather than forked.  lower-frame emits the canonical lowered frame
   with passes + target-registry."
  (:require
    [dao.postgraphics.math :refer
     [approx-zero? axis-aligned-2d? build-camera camera-pos-from-view-matrix identity-mat4
      mat4-invert mat4-mul matrix-valid-numbers? matrix4-affine? matrix4->affine
      matrix4-translation-only? mfloor op->mat4 resolve-clip-rect
      transform-point transformed-rect cart-rect->screen
      valid-pose? compose-poses pose-point]]
    [dao.gui.event.policy :as policy]
    [dao.gui.event.trace :as trace]
    [dao.postgraphics.validation :as v]
    [dao.postgraphics.font :as font]))


;; ---------------------------------------------------------------------------
;; Validation helpers
;; ---------------------------------------------------------------------------

(defn validate-camera!
  [op]
  (if (or (= :camera3d/set-v5 (:op/kind op))
          (contains? op :camera3d/projection-matrix))
    (do
      (let [pmatrix (:camera3d/projection-matrix op)]
        (when-not (matrix-valid-numbers? pmatrix 16)
          (v/reject! ":camera3d/projection-matrix must be a 16-element finite numeric vector"))
        (when (every? #(zero? (double %)) pmatrix)
          (v/reject! ":camera3d/projection-matrix must not be all zeros")))
      (let [vmat (:camera3d/view-matrix op)]
        (when-not (matrix-valid-numbers? vmat 16)
          (v/reject! ":camera3d/view-matrix must be a 16-element finite numeric vector"))
        (when-not (every? v/finite-number? (mat4-invert (mapv double vmat)))
          (v/reject! ":camera3d/view-matrix must have a finite inverse"))))
    (case (:camera3d/projection op)
      :perspective
      (let [fov (:camera3d/fov op)
            near (:camera3d/near op)
            far (:camera3d/far op)
            aspect (:camera3d/aspect op)]
        (when-not (and (v/finite-number? fov)
                       (v/finite-number? near)
                       (v/finite-number? far))
          (v/reject! "Perspective camera missing numeric fov, near, or far"))
        (when-not (and (> fov 0.0) (< fov 180.0))
          (v/reject! "FOV must be in (0, 180)"))
        (when-not (> near 0.0) (v/reject! "Near must be > 0"))
        (when-not (> (- far near) v/EPSILON) (v/reject! "Far must exceed near"))
        (when (and aspect (not (and (v/finite-number? aspect) (> aspect 0.0))))
          (v/reject! "Aspect must be positive")))
      :orthographic (let [l (:camera3d/left op)
                          r (:camera3d/right op)
                          b (:camera3d/bottom op)
                          t (:camera3d/top op)
                          near (:camera3d/near op)
                          far (:camera3d/far op)]
                      (when-not (every? v/finite-number? [l r b t near far])
                        (v/reject! "Orthographic camera missing numeric bounds"))
                      (when-not (> r l) (v/reject! "Right must be > left"))
                      (when-not (> t b) (v/reject! "Top must be > bottom")))
      (v/reject! "Unknown camera projection")))
  (when-let [pos (:camera3d/position op)]
    (when-not (v/vec3? pos) (v/reject! "camera3d/position must be vec3")))
  (when-let [rot (:camera3d/rotation op)]
    (when-not (v/vec3? rot) (v/reject! "camera3d/rotation must be vec3")))
  ;; v8-4 §4.3: the per-frame TAA sub-pixel jitter is an NDC offset
  ;; pre-multiplied onto the projection matrix, so any finite 2-vector is
  ;; admissible and an omitted key leaves the projection byte-identical to pre-v8-4.
  (when (contains? op :camera3d/jitter)
    (when-not (v/vec2? (:camera3d/jitter op))
      (v/reject! "camera3d/jitter must be a 2-element vector of finite numbers")))
  (when-let [vmat (:camera3d/view-matrix op)]
    (when-not (matrix-valid-numbers? vmat 16)
      (v/reject! "camera3d/view-matrix must be a 16-element numeric vector"))))


(defn foreign-id?
  [id]
  (or (keyword? id) (and (string? id) (seq id))))


(defn platform-view?
  "True when a :meta/region op carries a :foreign/surface realizing in the
   host-composited :platform-view mode (v7 §4.3.2)."
  [op]
  (= :platform-view (get-in op [:op/meta :foreign/surface :mode])))


(defn- affine-diagonal?
  "True when a resolved 2D affine map's linear part is positive diagonal, so the
   clip rect it places stays axis-aligned (rotated or reflected clip quads are not)."
  [{:keys [m00 m01 m10 m11]}]
  (and (approx-zero? m01)
       (approx-zero? m10)
       (> (double m00) v/EPSILON)
       (> (double m11) v/EPSILON)))


(defn- reject-platform-view!
  [op cause]
  (throw (ex-info (str "[foreign-surface/unsupported] :platform-view foreign surface "
                       (get-in op [:op/meta :foreign/id]) " " cause)
                  {:dao.postgraphics/reason :foreign-surface/unsupported
                   :foreign/id (get-in op [:op/meta :foreign/id])})))


(defn- external-source?
  [source]
  (and (vector? source) (= :external (first source))))


(defn- atlas-source?
  [source]
  (and (vector? source) (= :atlas (first source))))


(defn- validate-external-source!
  [source]
  (when (external-source? source)
    (when-not (and (= 2 (count source)) (foreign-id? (second source)))
      (v/reject! "External source requires a logical foreign ID")))
  (when (atlas-source? source)
    (when-not (and (= 3 (count source))
                   (foreign-id? (nth source 1))
                   (integer? (nth source 2)) (pos? (nth source 2)))
      (v/reject! "Atlas source requires [:atlas id generation]"))))


(defn- check-revision!
  [id expected {:keys [revision initialized?]}]
  (when-not (and initialized? (some? expected) (= expected revision))
    (throw (ex-info "Persistent target revision mismatch"
                    {:dao.postgraphics/reason :target-revision-mismatch
                     :target/id id :expected-revision expected :actual-revision revision}))))


(defn- check-target-source!
  [source target-stack produced-targets opts]
  (when (and (keyword? source) (not= source :image/placeholder)
             (or (contains? (:persistent-targets opts) source)
                 (contains? produced-targets source)
                 (not (contains? (:resource-cache opts) source))))
    (when (or (= source (:id (first target-stack)))
              (= source (:resolve-to (first target-stack)))
              (and (contains? (:persistent-targets opts) source)
                   (some #(= source (:id %)) target-stack)))
      (v/reject! "Cannot sample an active render target"))
    (when-not (or (contains? produced-targets source)
                  (contains? (:persistent-targets opts) source))
      (v/reject! "Texture source refers to a missing render target"))
    ;; v8-2 §3.1/§5: multisampled targets are never directly sampleable; only
    ;; their hardware-resolved single-sample target is.
    (let [sample-count (or (get-in produced-targets [source :sample-count])
                           (get-in (:persistent-targets opts) [source :sample-count]))]
      (when (> (or sample-count 1) 1)
        (v/reject! "Cannot sample an unresolved multisampled target")))
    (when-let [target (get (:persistent-targets opts) source)]
      (when-not (:initialized? target)
        (throw (ex-info "Cannot sample an uninitialized persistent target"
                        {:dao.postgraphics/reason :validation-failure
                         :target/id source :target/uninitialized? true})))
      (when (contains? opts :target/expected-revision)
        (check-revision! source (:target/expected-revision opts) target)))))


(defn- persistent-write
  [op target]
  (let [id (:target/id op)
        load-op (get op :target/load :clear)
        revision (:target/next-revision op)]
    (when-not target
      (v/reject! "Persistent target is not allocated in this device epoch"))
    (when-not (#{:clear :load} load-op)
      (v/reject! "Invalid persistent target load operation"))
    (when (= :load load-op)
      (check-revision! id (:target/expected-revision op) target))
    (when-not (or (integer? revision) (string? revision))
      (v/reject! "Persistent target requires an integer or string next revision"))
    (assoc target :revision revision :initialized? true)))


;; ---------------------------------------------------------------------------
;; v8-3 §4.1 cascaded directional shadows (CSM)
;; ---------------------------------------------------------------------------

(def max-shadow-cascades
  "Upper bound on explicit :shadow/source cascades (v8 §4.1: 1..4, computed
   purely upstream from the camera frustum; the terminal never fits them)."
  4)


(def ^:private shadow-filters #{:pcf-2x2-r1})


(defn shadow-cascades
  "Cascade vector of a :shadow/source: the v8 §4.1 cascaded form supplies
   :cascades directly, the v5 §5.2 single-map form is one cascade."
  [shadow]
  (if (contains? shadow :cascades) (:cascades shadow) [shadow]))


(defn normalize-shadow-source
  "Canonical lowered :shadow/source: always an explicit :cascades vector plus
   an explicit :bias per cascade and an explicit :filter, so encoders and the
   reference evaluators never branch on the authored shape."
  [shadow]
  {:cascades (mapv (fn [cascade]
                     (-> (select-keys cascade
                                      [:target/id :world-to-shadow :bias :split-depth])
                         (update :bias #(or % 0.0))))
                   (shadow-cascades shadow))
   :filter (get shadow :filter :pcf-2x2-r1)})


(defn- validate-shadow-target!
  "A cascade's :target/id must name an existing, inactive, single-sample
   :depth render target (v5 §5.2 renders the map with ordinary depth
   target push/draw/pop)."
  [id target-stack produced-targets opts]
  (when-not (keyword? id)
    (v/reject! "Shadow :target/id must be a keyword render target id"))
  (check-target-source! id target-stack produced-targets opts)
  (let [entry (or (get produced-targets id) (get (:persistent-targets opts) id))]
    (when-not entry
      (v/reject! "Shadow target refers to a missing render target"))
    (when-not (= :depth (:format entry))
      (v/reject! "Shadow target must be a :depth render target"))))


(defn- validate-shadow-source!
  [op target-stack produced-targets opts]
  (let [shadow (:shadow/source op)]
    (when-not (map? shadow)
      (v/reject! ":shadow/source must be a map"))
    (when (contains? shadow :filter)
      (let [f (:filter shadow)]
        (when-not (contains? shadow-filters f)
          (v/reject! (str "Unsupported :shadow/source :filter: " f)))))
    (when (contains? shadow :cascades)
      (when-not (vector? (:cascades shadow))
        (v/reject! ":shadow/source :cascades must be a vector")))
    (let [cascaded? (contains? shadow :cascades)
          cascades (shadow-cascades shadow)]
      (when (empty? cascades)
        (v/reject! ":shadow/source requires at least one cascade"))
      (when (> (count cascades) max-shadow-cascades)
        (v/reject! (str ":shadow/source admits at most " max-shadow-cascades
                        " cascades")))
      (doseq [cascade cascades]
        (when-not (map? cascade)
          (v/reject! "Shadow cascade must be a map"))
        (validate-shadow-target! (:target/id cascade) target-stack
                                 produced-targets opts)
        (when-not (matrix-valid-numbers? (:world-to-shadow cascade) 16)
          (v/reject! "Shadow :world-to-shadow must be a 16-element vector of finite numbers"))
        (let [bias (get cascade :bias 0.0)]
          (when-not (and (v/finite-number? bias) (<= 0.0 (double bias)))
            (v/reject! "Shadow :bias must be a non-negative finite number")))
        (when (or cascaded? (contains? cascade :split-depth))
          (when-not (v/finite-number? (:split-depth cascade))
            (v/reject! "Shadow :split-depth must be a finite number"))))
      ;; v8 §5: non-monotonic :split-depth rejects.
      (when cascaded?
        (doseq [[near far] (partition 2 1 (mapv :split-depth cascades))]
          (when-not (< (double near) (double far))
            (v/reject! "Shadow :split-depth values must strictly increase")))))))


;; ---------------------------------------------------------------------------
;; v5 §5.4 / v8 §4.2–4.3 :draw/post
;; ---------------------------------------------------------------------------

(def ^:private post-kernels
  #{:ssao-r1 :ssao-bilateral-blur-r1 :bloom-extract-r1 :blur5-x-r1 :blur5-y-r1
    :tonemap-reinhard-r1 :tonemap-reinhard-bloom-r1 :taa-resolve-r1})


(defn- post-input-entry
  [source produced-targets opts]
  (or (get produced-targets source) (get (:persistent-targets opts) source)))


(defn- validate-post-inputs!
  [op target-stack produced-targets opts]
  (let [inputs (:post/inputs op)]
    (when-not (and (map? inputs) (seq inputs))
      (v/reject! ":draw/post requires a non-empty :post/inputs map"))
    (doseq [[slot source] (sort-by first trace/edn-compare inputs)]
      (when-not (keyword? slot)
        (v/reject! ":draw/post :post/inputs slots must be keywords"))
      (when-not (keyword? source)
        (v/reject! ":draw/post :post/inputs values must be render target ids"))
      (check-target-source! source target-stack produced-targets
                            (cond-> opts
                              (contains? op :target/expected-revision)
                              (assoc :target/expected-revision
                                     (:target/expected-revision op))))
      (when-not (post-input-entry source produced-targets opts)
        (v/reject! "Post input must name a render target")))))


(defn- check-positive-param!
  [kernel params k]
  (when (contains? params k)
    (when-not (and (v/finite-number? (get params k))
                   (> (double (get params k)) 0.0))
      (v/reject! (str kernel " " k " must be a positive finite number")))))


(defn- check-nonneg-param!
  [kernel params k]
  (when (contains? params k)
    (when-not (and (v/finite-number? (get params k))
                   (<= 0.0 (double (get params k))))
      (v/reject! (str kernel " " k " must be a non-negative finite number")))))


(defn- check-unit-positive-param!
  [kernel params k]
  (when (contains? params k)
    (when-not (and (v/finite-number? (get params k))
                   (< 0.0 (double (get params k)))
                   (<= (double (get params k)) 1.0))
      (v/reject! (str kernel " " k " must be a finite number in (0, 1]")))))


(defn- validate-taa-history!
  "v8 §4.3: init versus temporal accumulation is producer-selected op data, so
   :taa/history :none (or an absent :history input) writes the destination
   without reading history, while a history read pins a persistent target and
   makes :target/expected-revision mandatory. A stale revision is refused by
   check-target-source!, which validate-post-inputs! already ran over this
   op's inputs with the same :target/expected-revision."
  [op inputs opts]
  (let [params (get op :post/params {})
        history-input (get inputs :history)
        declared? (contains? params :taa/history)
        history (if declared? (get params :taa/history) (or history-input :none))]
    (when (and declared? (not (keyword? history)))
      (v/reject! ":taa-resolve-r1 :taa/history must be :none or a render target id"))
    (if (= :none history)
      (when history-input
        (v/reject! ":taa-resolve-r1 :taa/history :none must not read a :history input"))
      (do
        (when-not history-input
          (v/reject! (str ":taa-resolve-r1 :taa/history " history
                          " requires a :history :post/inputs entry")))
        (when-not (= history history-input)
          (v/reject! ":taa-resolve-r1 :taa/history must name its :history :post/inputs target"))
        (when-not (contains? (:persistent-targets opts) history-input)
          (v/reject! ":taa-resolve-r1 :history must name a persistent render target"))
        (when-not (contains? op :target/expected-revision)
          (v/reject! ":taa-resolve-r1 reading :history requires :target/expected-revision"))))))


(defn- validate-post-kernel!
  [op produced-targets opts]
  (let [kernel (:post/kernel op)
        inputs (:post/inputs op)
        params (get op :post/params {})
        require-format! (fn [slot pred msg]
                          (let [entry (post-input-entry (get inputs slot) produced-targets opts)]
                            (when-not (pred (:format entry))
                              (v/reject! msg))))]
    (when-not (map? params)
      (v/reject! ":draw/post :post/params must be a map"))
    (case kernel
      :ssao-r1
      (do (when-not (contains? inputs :depth)
            (v/reject! ":ssao-r1 requires a :depth :post/inputs entry"))
          (require-format! :depth #(= :depth %) ":ssao-r1 :depth input must be a :depth target")
          (when-not (matrix-valid-numbers? (:inv-projection params) 16)
            (v/reject! ":ssao-r1 :inv-projection must be a 16-element vector of finite numbers"))
          (check-positive-param! :ssao-r1 params :radius)
          (check-nonneg-param! :ssao-r1 params :bias))
      :ssao-bilateral-blur-r1
      (do (when-not (contains? inputs :depth)
            (v/reject! ":ssao-bilateral-blur-r1 requires a :depth :post/inputs entry"))
          (require-format! :depth #(= :depth %) ":ssao-bilateral-blur-r1 :depth input must be a :depth target")
          (let [color-slot (cond (contains? inputs :color) :color
                                 (contains? inputs :ssao) :ssao
                                 :else nil)]
            (when-not color-slot
              (v/reject! ":ssao-bilateral-blur-r1 requires a :color or :ssao :post/inputs entry"))
            (require-format! color-slot #(not= :depth %)
                             ":ssao-bilateral-blur-r1 color/ssao input must be a color target"))
          (check-positive-param! :ssao-bilateral-blur-r1 params :depth-sigma)
          (check-positive-param! :ssao-bilateral-blur-r1 params :spatial-sigma))
      :bloom-extract-r1
      (do (when-not (contains? inputs :color)
            (v/reject! ":bloom-extract-r1 requires a :color :post/inputs entry"))
          (check-nonneg-param! :bloom-extract-r1 params :threshold))
      (:blur5-x-r1 :blur5-y-r1)
      (when-not (contains? inputs :color)
        (v/reject! (str kernel " requires a :color :post/inputs entry")))
      :tonemap-reinhard-r1
      (do (when-not (contains? inputs :color)
            (v/reject! ":tonemap-reinhard-r1 requires a :color :post/inputs entry"))
          (check-positive-param! :tonemap-reinhard-r1 params :exposure))
      :tonemap-reinhard-bloom-r1
      (do (when-not (and (contains? inputs :color) (contains? inputs :bloom))
            (v/reject! ":tonemap-reinhard-bloom-r1 requires :color and :bloom :post/inputs entries"))
          (check-positive-param! :tonemap-reinhard-bloom-r1 params :exposure)
          (check-nonneg-param! :tonemap-reinhard-bloom-r1 params :bloom-strength))
      :taa-resolve-r1
      (do (when-not (contains? inputs :color)
            (v/reject! ":taa-resolve-r1 requires a :color :post/inputs entry"))
          (require-format! :color #(not= :depth %)
                           ":taa-resolve-r1 :color input must be a color target")
          (when-not (contains? inputs :velocity)
            (v/reject! ":taa-resolve-r1 requires a :velocity :post/inputs entry"))
          (require-format! :velocity #(not= :depth %)
                           ":taa-resolve-r1 :velocity input must be a color target")
          (when (contains? inputs :history)
            (require-format! :history #(not= :depth %)
                             ":taa-resolve-r1 :history input must be a color target"))
          (validate-taa-history! op inputs opts)
          (check-unit-positive-param! :taa-resolve-r1 params :blend-factor))
      nil)))


(defn- validate-post!
  [op target-stack produced-targets opts]
  (when-not (contains? post-kernels (:post/kernel op))
    (v/reject! (str "Unknown :post/kernel: " (:post/kernel op))))
  (let [top (:id (first target-stack))
        top-entry (when (not= :default top) (post-input-entry top produced-targets opts))]
    (when (= :depth (:format top-entry))
      (v/reject! ":draw/post cannot render into a :depth target")))
  (validate-post-inputs! op target-stack produced-targets opts)
  (validate-post-kernel! op produced-targets opts))


(defn- check-fill-rule!
  [op]
  (when (contains? op :fill-rule)
    (when-not (contains? #{:nonzero :evenodd} (:fill-rule op))
      (v/reject! (str ":fill-rule must be :nonzero or :evenodd (op " (:op/kind op) ")")))))


(defn- check-stroke-style!
  [op]
  (when (contains? op :stroke-width)
    (when-not (and (v/finite-number? (:stroke-width op)) (>= (double (:stroke-width op)) 0.0))
      (v/reject! ":stroke-width must be a non-negative finite number")))
  (when (contains? op :stroke-join)
    (when-not (contains? #{:bevel :miter :round} (:stroke-join op))
      (v/reject! ":stroke-join must be :bevel, :miter, or :round")))
  (when (contains? op :stroke-cap)
    (when-not (contains? #{:butt :square :round} (:stroke-cap op))
      (v/reject! ":stroke-cap must be :butt, :square, or :round")))
  (when (contains? op :miter-limit)
    (when-not (and (v/finite-number? (:miter-limit op)) (>= (double (:miter-limit op)) 1.0))
      (v/reject! ":miter-limit must be a finite number >= 1.0")))
  (when (contains? op :stroke-dash)
    (v/check-dash-pattern! (:stroke-dash op)))
  (when (contains? op :stroke-dash-offset)
    (when-not (v/finite-number? (:stroke-dash-offset op))
      (v/reject! ":stroke-dash-offset must be a finite number"))))


(defn- check-sampler-attrs!
  [op label]
  (when (contains? op :texture/wrap)
    (when-not (#{:clamp :repeat :mirror} (:texture/wrap op))
      (v/reject! (str label " :texture/wrap invalid"))))
  (when (contains? op :texture/filter)
    (when-not (#{:linear :nearest} (:texture/filter op))
      (v/reject! (str label " :texture/filter invalid"))))
  (when (contains? op :texture/mipmap)
    (when-not (boolean? (:texture/mipmap op))
      (v/reject! (str label " :texture/mipmap must be boolean")))))


(defn- check-instances!
  [op]
  (when (contains? op :instances)
    (let [instances (:instances op)]
      (when-not (vector? instances)
        (v/reject! (str (:op/kind op) " :instances must be a vector")))
      (doseq [inst instances]
        (when-not (map? inst)
          (v/reject! (str (:op/kind op) " each instance must be a map")))
        (when (contains? inst :pos-scale)
          (when-not (v/vec4? (:pos-scale inst))
            (v/reject! "instance :pos-scale must be finite [dx dy sx sy]")))
        (when (contains? inst :pos)
          (when-not (v/vec2? (:pos inst))
            (v/reject! "instance :pos must be finite [dx dy]")))
        (when (contains? inst :position)
          (when-not (v/vec2? (:position inst))
            (v/reject! "instance :position must be finite [dx dy]")))
        (when (contains? inst :scale)
          (when-not (or (v/vec2? (:scale inst)) (v/finite-number? (:scale inst)))
            (v/reject! "instance :scale must be finite [sx sy] or number")))
        (when (contains? inst :uv-rect)
          (when-not (v/vec4? (:uv-rect inst))
            (v/reject! "instance :uv-rect must be finite [u v w h]")))
        (when (contains? inst :rotation)
          (when-not (v/finite-number? (:rotation inst))
            (v/reject! "instance :rotation must be finite")))
        (when (contains? inst :color)
          (when-not (v/valid-color? (:color inst))
            (v/reject! "instance :color must be [r g b a] with each component in [0, 1]")))))))


(defn- validate-2d-texture-source!
  [source op target-stack produced-targets opts label]
  (validate-external-source! source)
  (check-target-source! source target-stack produced-targets
                        (cond-> opts
                          (contains? op :target/expected-revision)
                          (assoc :target/expected-revision (:target/expected-revision op))))
  (when (= :depth (or (get-in produced-targets [source :format])
                      (get-in (:persistent-targets opts) [source :format])))
    (v/reject! (str label " cannot sample a :depth render target"))))


(defn- validate-2d!
  [op model-stack target-stack produced-targets {:keys [supports-image?] :as opts} validated-atlases]
  (when-not (matrix4-affine? (first model-stack))
    (v/reject! (str "Invalid 2D affine matrix for " (:op/kind op))))
  (case (:op/kind op)
    (:draw/fill-rect :draw/stroke-rect)
    (do (when-not (v/positive-rect? (:rect op))
          (v/reject! (str (:op/kind op)
                          " :rect must be [x y w h] with w>0, h>0")))
        (v/check-color! op :color)
        (check-fill-rule! op)
        (check-stroke-style! op))
    (:draw/fill-circle :draw/stroke-circle)
    (do (when-not (v/vec2? (:center op))
          (v/reject! (str (:op/kind op) " :center must be [x y]")))
        (when-not (and (v/finite-number? (:radius op)) (> (:radius op) 0.0))
          (v/reject! (str (:op/kind op) " :radius must be > 0")))
        (v/check-color! op :color)
        (check-fill-rule! op)
        (check-stroke-style! op))
    :draw/path (do (v/check-path-segments! (:segments op))
                   (check-fill-rule! op)
                   (check-stroke-style! op)
                   (v/check-color! op :fill)
                   (v/check-color! op :stroke))
    :draw/text (do (when-not (string? (:text op))
                     (v/reject! "draw/text missing or invalid :text"))
                   (when-not (v/vec2? (:position op))
                     (v/reject! "draw/text :position must be [x y]"))
                   (v/check-color! op :color)
                   (v/check-color! op :halo-color)
                   (when-let [fs (:font-size op)]
                     (when-not (and (v/finite-number? fs) (> fs 0.0))
                       (v/reject! "draw/text :font-size must be > 0")))
                   (when-let [ff (:font-family op)]
                     (when-not (string? ff)
                       (v/reject! "draw/text :font-family must be a string")))
                   (when (contains? op :align)
                     (when-not (#{:start :center :end} (:align op))
                       (v/reject!
                         "draw/text :align must be :start, :center, or :end")))
                   (when-some [atlas (:font/atlas op)]
                     ;; Atlas identity names an immutable snapshot within this pass.
                     (let [key [(:atlas/id atlas) (:atlas/generation atlas 0)]]
                       (when-not (contains? @validated-atlases key)
                         (v/check-font-atlas! atlas)
                         (vswap! validated-atlases conj key))))
                   (when (contains? op :halo-width)
                     (let [hw (:halo-width op)
                           atlas-kind (or (get-in op [:font/atlas :atlas/kind]) :alpha)]
                       (when-not (and (v/finite-number? hw) (>= (double hw) 0.0))
                         (v/reject! "draw/text :halo-width must be >= 0"))
                       (when (and (> (double hw) 0.0) (not= :msdf atlas-kind))
                         (v/reject! "draw/text :halo-width > 0 requires :font/atlas with :atlas/kind :msdf"))))
                   (when (contains? op :rotation)
                     (when-not (v/finite-number? (:rotation op))
                       (v/reject! "draw/text :rotation must be a finite number")))
                   (when (contains? op :glyphs-transform?)
                     (when-not (boolean? (:glyphs-transform? op))
                       (v/reject! "draw/text :glyphs-transform? must be a boolean")))
                   (when (contains? op :path)
                     (let [p (:path op)]
                       (when-not (and (sequential? p) (>= (count p) 2) (every? v/vec2? p))
                         (v/reject! "draw/text :path must have >= 2 [x y] points"))))
                   (when (contains? op :path-align)
                     (when-not (#{:start :center :end} (:path-align op))
                       (v/reject! "draw/text :path-align must be :start, :center, or :end")))
                   (when (contains? op :path-offset)
                     (when-not (v/finite-number? (:path-offset op))
                       (v/reject! "draw/text :path-offset must be a finite number"))))
    :draw/mesh-2d
    (let [verts (:vertices op)
          indices (:indices op)
          vcount (count verts)]
      (when-not (and (vector? verts) (every? v/vec2? verts))
        (v/reject! "draw/mesh-2d :vertices must be a vector of vec2"))
      (when-not (and (vector? indices)
                     (every? (fn [tri]
                               (and (vector? tri)
                                    (= 3 (count tri))
                                    (every? #(and (integer? %) (<= 0 %) (< % vcount)) tri)))
                             indices))
        (v/reject! "draw/mesh-2d :indices invalid"))
      (v/check-color! op :color)
      (when (contains? op :colors)
        (let [colors (:colors op)]
          (when-not (and (vector? colors) (= vcount (count colors)) (every? v/valid-color? colors))
            (v/reject! "draw/mesh-2d :colors must be a vector matching vertices of RGBA colors"))))
      (when (contains? op :uvs)
        (let [uvs (:uvs op)]
          (when-not (and (vector? uvs) (= vcount (count uvs)) (every? v/vec2? uvs))
            (v/reject! "draw/mesh-2d :uvs must be a vector matching vertices of vec2"))))
      (when (contains? op :resource/id)
        (when (nil? (:resource/id op))
          (v/reject! "draw/mesh-2d :resource/id cannot be nil")))
      (when (and (contains? op :image/source) (contains? op :texture/source)
                 (not= (:image/source op) (:texture/source op)))
        (v/reject! "draw/mesh-2d :image/source and :texture/source conflict"))
      (let [has-src? (or (contains? op :image/source) (contains? op :texture/source))
            source (if (contains? op :image/source) (:image/source op) (:texture/source op))]
        (when has-src?
          (when-not source
            (v/reject! "draw/mesh-2d texture source cannot be nil"))
          (validate-2d-texture-source! source op target-stack produced-targets opts "draw/mesh-2d")))
      (check-sampler-attrs! op "draw/mesh-2d")
      (check-instances! op))
    :draw/image
    (if-not supports-image?
      (v/reject! :unsupported-op "draw/image is not supported")
      (do
        (when-not (v/positive-rect? (:rect op))
          (v/reject! "draw/image :rect must be [x y w h] with w>0, h>0"))
        (when-not (contains? op :image/source)
          (v/reject! "draw/image missing :image/source"))
        (when-let [source (:image/source op)]
          (validate-2d-texture-source! source op target-stack produced-targets opts "draw/image"))
        (when-let [opacity (:opacity op)]
          (when-not (v/in-unit-interval? opacity)
            (v/reject! "draw/image :opacity must be in [0, 1]")))
        (when (contains? op :image/src-rect)
          (when-not (v/positive-rect? (:image/src-rect op))
            (v/reject! ":image/src-rect must have finite coordinates and positive dimensions")))
        (when-let [fit (:image/fit op)]
          (when-not (#{:contain :cover :fill :none} fit)
            (v/reject!
              "draw/image :image/fit must be :contain, :cover, :fill, or :none")))
        (check-sampler-attrs! op "draw/image")
        (check-instances! op)))))


(defn- validate-3d!
  [op has-camera? lighting-enabled? target-stack produced-targets
   {:keys [texture-source-valid?],
    :or {texture-source-valid? (constantly true)} :as opts}]
  (when-not has-camera? (v/reject! "3D draw without prior camera3d/set"))
  (let [kind (:op/kind op)
        verts (:vertices op)
        vertex-count (count verts)]
    (when-not (and (vector? verts) (every? v/vec3? verts))
      (v/reject! "3D draw :vertices must be a vector of vec3"))
    (case kind
      :draw3d/lines (do (v/check-color! op :color)
                        (when-let [edges (:edges op)]
                          (when-not (every? (fn [edge]
                                              (and (vector? edge)
                                                   (= 2 (count edge))
                                                   (every?
                                                     #(and (integer? %)
                                                           (<= 0 %)
                                                           (< % vertex-count))
                                                     edge)))
                                            edges)
                            (v/reject! "draw3d/lines :edges invalid"))))
      :draw3d/triangles
      (do (when-not (and (vector? (:indices op))
                         (every? (fn [tri]
                                   (and (vector? tri)
                                        (= 3 (count tri))
                                        (every? #(and (integer? %)
                                                      (<= 0 %)
                                                      (< % vertex-count))
                                                tri)))
                                 (:indices op)))
            (v/reject! "draw3d/triangles :indices invalid"))
          (v/check-color! op :fill))
      :draw3d/mesh
      (do
        (when-not (and (vector? (:indices op))
                       (every? (fn [tri]
                                 (and (vector? tri)
                                      (= 3 (count tri))
                                      (every? #(and (integer? %)
                                                    (<= 0 %)
                                                    (< % vertex-count))
                                              tri)))
                               (:indices op)))
          (v/reject! "draw3d/mesh :indices invalid"))
        (v/check-color! op :fill)
        (when (and lighting-enabled? (not (:normals op)))
          (v/reject! "draw3d/mesh under lighting-enabled requires :normals"))
        (doseq [[k pred label] [[:normals v/vec3? "vec3"]
                                [:uvs v/vec2? "vec2"]
                                [:colors v/valid-color? "color"]]]
          (when-let [values (get op k)]
            (when-not (= vertex-count (count values))
              (v/reject!
                (str "draw3d/mesh " k " length must equal vertices length")))
            (when-not (every? pred values)
              (v/reject! (str "draw3d/mesh " k " entries must be " label)))))
        (when-let [source (:texture/source op)]
          (validate-external-source! source)
          (check-target-source! source target-stack produced-targets (cond-> opts
                                                                       (contains? op :target/expected-revision)
                                                                       (assoc :target/expected-revision (:target/expected-revision op))))
          (when-not (or (external-source? source) (atlas-source? source) (texture-source-valid? source))
            (v/reject! :unloadable-image
                       "Texture source is not valid for this backend"))
          (when-not (:uvs op)
            (v/reject! "draw3d/mesh with :texture/source must provide :uvs")))
        (when-let [wrap (:texture/wrap op)]
          (when-not (#{:clamp :repeat :mirror} wrap)
            (v/reject! "draw3d/mesh :texture/wrap invalid")))
        (when-let [filter (:texture/filter op)]
          (when-not (#{:linear :nearest} filter)
            (v/reject! "draw3d/mesh :texture/filter invalid")))
        (when-let [spec (:material/specular op)]
          (when-not (v/valid-light-color? spec)
            (v/reject! "draw3d/mesh :material/specular must be [r g b]")))
        (when-let [shininess (:material/shininess op)]
          (when-not (and (v/finite-number? shininess) (> shininess 0.0))
            (v/reject!
              "draw3d/mesh :material/shininess must be positive")))
        (when (contains? op :shadow/source)
          (validate-shadow-source! op target-stack produced-targets opts))))))


;; ---------------------------------------------------------------------------
;; Parameterized validate-frame!
;;
;; Options:
;;   :supports-render-targets?  (default false)
;;   :supports-image?           (default false)
;;   :texture-source-valid?     (default (constantly true))
;;                              fn taking [source], returns truthy if valid.
;; ---------------------------------------------------------------------------

(defn check-xr-multiview!
  [surface]
  (when-not (and (= :xr-stereo (:surface/kind surface))
                 (true? (:xr/multiview? surface))
                 (true? (get-in surface [:xr/capabilities :multiview?])))
    (throw (ex-info "XR multiview requires an opted-in capable surface"
                    {:dao.postgraphics/reason :wgpu/unsupported
                     :event :wgpu/unsupported :code -8}))))


(defn- validate-multiview-eyes!
  [op]
  (let [eyes (:xr/eyes op)]
    (when-not (and (map? eyes) (= #{:left :right} (set (keys eyes)))
                   (not-any? #(contains? op %) [:xr/eye :xr/view-index :target/id]))
      (v/reject! "Multiview requires left and right views on the stereo target"))
    (doseq [[index eye] (map-indexed vector [:left :right])]
      (let [{:keys [view-matrix projection-matrix position] :as view} (get eyes eye)]
        (when-not (and (map? view) (v/vec3? position)
                       (= index (get view :view-index index)))
          (v/reject! "Invalid multiview eye position or view index"))
        (validate-camera! {:op/kind :camera3d/set-v5
                           :camera3d/view-matrix view-matrix
                           :camera3d/projection-matrix projection-matrix})))))


(defn check-xr-layer-limit!
  [layer-count limit]
  (when (and (some? limit) (> layer-count limit))
    (throw (ex-info "XR compositor layer limit exceeded"
                    {:dao.postgraphics/reason :wgpu/unsupported
                     :event :wgpu/unsupported :code -8}))))


(defn- validate-layer-source!
  [op target-stack produced-targets opts]
  (let [source (:layer/source op)]
    (cond
      (external-source? source) (validate-external-source! source)
      (and (keyword? source) (not (#{:default :image/placeholder} source)))
      (let [entry (or (get produced-targets source) (get (:persistent-targets opts) source))]
        (check-target-source! source target-stack produced-targets
                              (cond-> (dissoc opts :resource-cache)
                                (contains? op :target/expected-revision)
                                (assoc :target/expected-revision (:target/expected-revision op))))
        (when (= :depth (:format entry))
          (v/reject! "XR layer source must be a color render target"))
        (when (and (contains? op :target/expected-revision)
                   (not (contains? (:persistent-targets opts) source)))
          (v/reject! "XR layer expected revision requires a revisioned target")))
      :else (v/reject! "Invalid XR layer source"))))


(defn- validate-layer!
  [op opts]
  (let [size (:layer/size op)
        positive-finite? #(and (v/finite-number? %) (pos? %))]
    (when-not (and (keyword? (:layer/id op))
                   (#{:world :head-locked} (:layer/space op))
                   (valid-pose? (:layer/pose op))
                   (vector? size) (= 2 (count size)) (every? positive-finite? size)
                   (v/finite-number? (:layer/order op))
                   (#{:opaque :premultiplied} (:layer/alpha-mode op))
                   (or (not= :xr/layer-cylinder (:op/kind op))
                       (positive-finite? (:layer/radius-m op))))
      (v/reject! "Invalid XR compositor layer"))
    (when (and (= :head-locked (:layer/space op))
               (not (valid-pose? (:xr/head-pose opts))))
      (v/reject! "Head-locked XR layers require a valid head pose"))))


(defn- validate-eye-scopes!
  [frame opts]
  (loop [ops (seq frame) eye nil seen #{} target-depth 0 transform-depth 0 clip-depth 0 saved-depths nil layers #{}]
    (if-let [ops (seq ops)]
      (let [op (first ops)
            _ (when-not (map? op) (v/reject! "Op must be a map"))
            kind (:op/kind op)]
        (when (and (#{:xr/eye-begin :xr/eye-end :xr/multiview-begin :xr/multiview-end} kind)
                   (not= :xr-stereo (:surface/kind opts)))
          (v/reject! "Eye scopes require an xr-stereo surface"))
        (case kind
          (:xr/layer-quad :xr/layer-cylinder)
          (let [id (:layer/id op)]
            (when (or (not= :xr-stereo (:surface/kind opts)) eye (pos? target-depth))
              (v/reject! "XR layers require an xr-stereo surface outside eye and target scopes"))
            (validate-layer! op opts)
            (when (contains? layers id)
              (v/reject! "Duplicate XR layer ID"))
            (recur (next ops) eye seen target-depth transform-depth clip-depth saved-depths
                   (conj layers id)))
          (:xr/eye-begin :xr/multiview-begin)
          (let [multi? (= :xr/multiview-begin kind)
                next-eye (if multi? :multiview (:xr/eye op))]
            (when-not (or multi? (#{:left :right} next-eye))
              (v/reject! "Invalid XR eye"))
            (when eye (v/reject! "Nested XR eye scope"))
            (when (pos? target-depth)
              (v/reject! "XR eye scope cannot open inside an offscreen target"))
            (when (or (contains? seen next-eye) (contains? seen :multiview)
                      (and multi? (seq seen)))
              (v/reject! "Duplicate or mixed XR view scopes"))
            (when multi? (validate-multiview-eyes! op))
            (recur (next ops) next-eye (conj seen next-eye) target-depth transform-depth clip-depth
                   [transform-depth clip-depth] layers))
          (:xr/eye-end :xr/multiview-end)
          (do (when-not (and eye (= (= :multiview eye) (= :xr/multiview-end kind)))
                (v/reject! "XR scope end does not match begin"))
              (when (pos? target-depth)
                (v/reject! "XR eye scope cannot close inside an offscreen target"))
              (when (not= saved-depths [transform-depth clip-depth])
                (v/reject! "XR eye scope has unbalanced transform or clip stack"))
              (recur (next ops) nil seen target-depth transform-depth clip-depth nil layers))
          (:target/push :camera3d/set :camera3d/set-v5)
          (do (when (= :multiview eye)
                (v/reject! "Multiview uses the stereo target and bracket cameras"))
              (recur (next ops) eye seen (if (= :target/push kind) (inc target-depth) target-depth)
                     transform-depth clip-depth saved-depths layers))
          :target/pop (recur (next ops) eye seen (max 0 (dec target-depth)) transform-depth clip-depth saved-depths layers)
          :transform/push (recur (next ops) eye seen target-depth (inc transform-depth) clip-depth saved-depths layers)
          :transform/pop (recur (next ops) eye seen target-depth (max 0 (dec transform-depth)) clip-depth saved-depths layers)
          (:clip/push-rect :clip/push-oriented-rect :clip/push-path)
          (recur (next ops) eye seen target-depth transform-depth (inc clip-depth) saved-depths layers)
          :clip/pop (recur (next ops) eye seen target-depth transform-depth (max 0 (dec clip-depth)) saved-depths layers)
          (recur (next ops) eye seen target-depth transform-depth clip-depth saved-depths layers)))
      (do (when eye (v/reject! "Unclosed XR eye scope"))
          (when (contains? seen :multiview) (check-xr-multiview! opts))
          (count layers)))))


(defn validate-frame!
  ([frame] (validate-frame! frame {}))
  ([frame opts]
   (when-not (vector? frame) (v/reject! "Frame must be a vector"))
   (let [validated-atlases (volatile! #{})
         layer-count (validate-eye-scopes! frame opts)
         version (or (:postgraphics/version opts)
                     (if (= :xr-stereo (:surface/kind opts)) 9 4))]
     (loop [ops (seq frame)
            model-stack (list (identity-mat4))
            clip-stack ()
            target-stack (list {:id :default})
            produced-targets {}
            has-camera? false
            lighting-enabled? false
            persistent-targets (or (:persistent-targets opts) {})]
       (let [opts (assoc opts :persistent-targets persistent-targets)
             stencil-depth (count (filter #{:stencil} clip-stack))]
         (if-not ops
           (do (when (> (count model-stack) 1)
                 (v/reject! "Frame ended with non-empty transform stack"))
               (when (seq clip-stack)
                 (v/reject! "Frame ended with non-empty clip stack"))
               (when (> (count target-stack) 1)
                 (v/reject! "Frame ended with non-empty render-target stack"))
               (check-xr-layer-limit! layer-count (get-in opts [:xr/capabilities :max-quad-layers]))
               frame)
           (let [op (first ops)
                 kind (:op/kind op)]
             (when-not (map? op) (v/reject! "Op must be a map"))
             (when-not kind (v/reject! "Op missing :op/kind"))
             (case kind
               :frame/clear (do (v/check-color! op :color)
                                (recur (next ops)
                                       model-stack
                                       clip-stack
                                       target-stack
                                       produced-targets
                                       has-camera?
                                       lighting-enabled?
                                       persistent-targets))
               :transform/push (let [next-m (mat4-mul (first model-stack)
                                                      (op->mat4 op))]
                                 (recur (next ops)
                                        (conj model-stack next-m)
                                        clip-stack
                                        target-stack
                                        produced-targets
                                        has-camera?
                                        lighting-enabled?
                                        persistent-targets))
               :transform/pop (if (<= (count model-stack) 1)
                                (v/reject! "Transform pop without push")
                                (recur (next ops)
                                       (rest model-stack)
                                       clip-stack
                                       target-stack
                                       produced-targets
                                       has-camera?
                                       lighting-enabled?
                                       persistent-targets))
               :clip/push-rect
               (do (when-not (v/positive-rect? (:rect op))
                     (v/reject!
                       "clip/push-rect :rect must be [x y w h] with w>0, h>0"))
                   (when-not (if (<= 6 (or (:postgraphics/version opts) 4))
                               (matrix4-affine? (first model-stack))
                               (matrix4-translation-only? (first model-stack)))
                     (v/reject!
                       "clip/push-rect requires translate-only ancestry"))
                   (recur (next ops)
                          model-stack
                          (conj clip-stack :rect)
                          target-stack
                          produced-targets
                          has-camera?
                          lighting-enabled?
                          persistent-targets))
               :clip/push-oriented-rect
               (do (when-not (v/positive-rect? (:rect op))
                     (v/reject! "clip/push-oriented-rect :rect must be [x y w h] with w>0, h>0"))
                   (when-not (matrix4-affine? (first model-stack))
                     (v/reject! "clip/push-oriented-rect requires valid 2D affine matrix"))
                   (when (>= stencil-depth 255)
                     (v/reject! "Stencil clip nesting depth exceeds 255"))
                   (recur (next ops)
                          model-stack
                          (conj clip-stack :stencil)
                          target-stack
                          produced-targets
                          has-camera?
                          lighting-enabled?
                          persistent-targets))
               :clip/push-path
               (do (v/check-path-segments! (:segments op))
                   (check-fill-rule! op)
                   (when-not (matrix4-affine? (first model-stack))
                     (v/reject! "clip/push-path requires valid 2D affine matrix"))
                   (when (>= stencil-depth 255)
                     (v/reject! "Stencil clip nesting depth exceeds 255"))
                   (recur (next ops)
                          model-stack
                          (conj clip-stack :stencil)
                          target-stack
                          produced-targets
                          has-camera?
                          lighting-enabled?
                          persistent-targets))
               :clip/pop (if (empty? clip-stack)
                           (v/reject! "Clip pop without push")
                           (recur (next ops)
                                  model-stack
                                  (rest clip-stack)
                                  target-stack
                                  produced-targets
                                  has-camera?
                                  lighting-enabled?
                                  persistent-targets))
               :meta/region
               (do (when (platform-view? op)
                     (cond
                       (> (count target-stack) 1)
                       (reject-platform-view! op
                                              "cannot be placed inside an offscreen target")
                       (= :world-3d (:region/space op))
                       (reject-platform-view! op
                                              "cannot be placed in :region/space :world-3d")
                       (not (axis-aligned-2d? (first model-stack)))
                       (reject-platform-view! op
                                              "requires an axis-aligned 2D transform ancestry")))
                   (if (= :world-3d (:region/space op))
                     (do (when-not (<= 6 version)
                           (v/reject! "world-3d meta/region requires Postgraphics v6"))
                         (when-not (or has-camera? (= :xr-stereo (:surface/kind opts)))
                           (v/reject! "world-3d meta/region requires a camera"))
                         (when-not (and (vector? (:quad3d op))
                                        (= 4 (count (:quad3d op)))
                                        (every? (fn [p]
                                                  (and (vector? p) (= 3 (count p))
                                                       (every? v/finite-number? p)))
                                                (:quad3d op)))
                           (v/reject! "world-3d meta/region requires four finite 3D corners")))
                     (when-not (v/positive-rect? (:rect op))
                       (v/reject!
                         "meta/region :rect must be [x y w h] with w>0, h>0")))
                   (when-not (contains? op :op/meta)
                     (v/reject! "meta/region missing :op/meta"))
                   (when-not (if (<= 6 version)
                               (matrix4-affine? (first model-stack))
                               (matrix4-translation-only? (first model-stack)))
                     (v/reject! "meta/region requires translate-only ancestry"))
                   (recur (next ops)
                          model-stack
                          clip-stack
                          target-stack
                          produced-targets
                          has-camera?
                          lighting-enabled?
                          persistent-targets))
               (:xr/layer-quad :xr/layer-cylinder)
               (do (validate-layer-source! op target-stack produced-targets opts)
                   (recur (next ops) model-stack clip-stack target-stack produced-targets
                          has-camera? lighting-enabled? persistent-targets))
               (:xr/eye-begin :xr/eye-end :xr/multiview-begin :xr/multiview-end)
               (recur (next ops) model-stack clip-stack target-stack produced-targets
                      (case kind
                        :xr/multiview-begin (or has-camera? :multiview)
                        :xr/multiview-end (= true has-camera?)
                        has-camera?)
                      lighting-enabled? persistent-targets)
               (:camera3d/set :camera3d/set-v5) (do (validate-camera! op)
                                                    (recur (next ops)
                                                           model-stack
                                                           clip-stack
                                                           target-stack
                                                           produced-targets
                                                           true
                                                           lighting-enabled?
                                                           persistent-targets))
               :state/depth-test
               (do (when-not (boolean? (:enabled op))
                     (v/reject! "state/depth-test :enabled must be boolean"))
                   (recur (next ops)
                          model-stack
                          clip-stack
                          target-stack
                          produced-targets
                          has-camera?
                          lighting-enabled?
                          persistent-targets))
               :state/depth-write
               (do (when-not (boolean? (:enabled op))
                     (v/reject! "state/depth-write :enabled must be boolean"))
                   (recur (next ops)
                          model-stack
                          clip-stack
                          target-stack
                          produced-targets
                          has-camera?
                          lighting-enabled?
                          persistent-targets))
               :state/lighting-enable
               (do (when-not (boolean? (:enabled op))
                     (v/reject! "state/lighting-enable :enabled must be boolean"))
                   (recur (next ops)
                          model-stack
                          clip-stack
                          target-stack
                          produced-targets
                          has-camera?
                          (:enabled op)
                          persistent-targets))
               :light/ambient (do (when-not (v/valid-light-color? (:color op))
                                    (v/reject!
                                      "light/ambient :color must be [r g b]"))
                                  (recur (next ops)
                                         model-stack
                                         clip-stack
                                         target-stack
                                         produced-targets
                                         has-camera?
                                         lighting-enabled?
                                         persistent-targets))
               :light/directional
               (do (when-not (v/valid-light-color? (:color op))
                     (v/reject! "light/directional :color must be [r g b]"))
                   (when-not (v/vec3? (:direction op))
                     (v/reject! "light/directional :direction must be [x y z]"))
                   (recur (next ops)
                          model-stack
                          clip-stack
                          target-stack
                          produced-targets
                          has-camera?
                          lighting-enabled?
                          persistent-targets))
               :light/point (do (when-not (v/valid-light-color? (:color op))
                                  (v/reject! "light/point :color must be [r g b]"))
                                (when-not (v/vec3? (:position op))
                                  (v/reject!
                                    "light/point :position must be [x y z]"))
                                (recur (next ops)
                                       model-stack
                                       clip-stack
                                       target-stack
                                       produced-targets
                                       has-camera?
                                       lighting-enabled?
                                       persistent-targets))
               :light/clear (recur (next ops)
                                   model-stack
                                   clip-stack
                                   target-stack
                                   produced-targets
                                   has-camera?
                                   lighting-enabled?
                                   persistent-targets)
               :target/push
               (if-not (:supports-render-targets? opts)
                 (v/reject! :unsupported-op
                            "target/push not supported by this backend")
                 (do
                   (when (and (contains? op :target/persistent?)
                              (not (boolean? (:target/persistent? op))))
                     (v/reject! "target/persistent? must be boolean"))
                   (let [{:keys [target/id target/width target/height]} op]
                     (when-not (keyword? id) (v/reject! "target/push requires keyword :target/id"))
                     (when (contains? produced-targets id)
                       (v/reject!
                         "target/push reused a target id in the same frame"))
                     (when (and (not (:target/persistent? op))
                                (contains? (:persistent-targets opts) id))
                       (v/reject! "Frame-local target collides with a persistent target"))
                     (when-not (true? (:target/persistent? op))
                       (when-not (and (integer? width) (pos? width)
                                      (integer? height) (pos? height))
                         (v/reject! "target/push requires positive :target/width and :target/height"))))
                   (when-let [format (:target/format op)]
                     (when-not (#{:rgba8 :rgba16f :rgba32f :depth} format)
                       (v/reject! "Invalid target format")))
                   (when (and (contains? op :target/mipmap) (not (boolean? (:target/mipmap op))))
                     (v/reject! "target/mipmap must be boolean"))
                   (when (and (true? (:target/persistent? op))
                              (some #(contains? op %) [:target/width :target/height
                                                       :target/format :target/mipmap
                                                       :target/sample-count]))
                     (v/reject! "Persistent target descriptors belong to the lifecycle effect"))
                   (when (true? (:target/persistent? op))
                     (let [target (get persistent-targets (:target/id op))
                           load-op (get op :target/load :clear)]
                       (when-not target (v/reject! "Persistent target is not allocated in this device epoch"))
                       (when-not (#{:clear :load} load-op) (v/reject! "Invalid persistent target load operation"))
                       (when-not (or (integer? (:target/next-revision op))
                                     (string? (:target/next-revision op)))
                         (v/reject! "Persistent target requires integer or string next revision"))
                       (when (and (= :load load-op)
                                  (not (and (:initialized? target)
                                            (some? (:target/expected-revision op))
                                            (= (:target/expected-revision op) (:revision target)))))
                         (throw (ex-info "Persistent target revision mismatch"
                                         {:dao.postgraphics/reason :target-revision-mismatch
                                          :target/id (:target/id op)
                                          :expected-revision (:target/expected-revision op)
                                          :actual-revision (:revision target)})))))
                   ;; v8-2 §3.1 explicit MSAA grammar: :target/sample-count (1 or 4)
                   ;; plus a single-sample :target/resolve-to receiver of the
                   ;; hardware resolve performed at :target/pop.
                   (let [id (:target/id op)
                         persistent? (true? (:target/persistent? op))
                         entry (when persistent? (get persistent-targets id))
                         sample-count (if persistent?
                                        (get entry :sample-count 1)
                                        (get op :target/sample-count 1))
                         resolve-id (:target/resolve-to op)
                         [width height format] (if persistent?
                                                 [(get entry :width) (get entry :height)
                                                  (get entry :format :rgba8)]
                                                 [(:target/width op) (:target/height op)
                                                  (get op :target/format :rgba8)])]
                     (when-not (contains? #{1 4} sample-count)
                       (v/reject! ":target/sample-count must be 1 or 4"))
                     (when (contains? op :target/resolve-to)
                       (when-not (and (keyword? resolve-id)
                                      (not (#{:default :image/placeholder} resolve-id)))
                         (v/reject! ":target/resolve-to must name a render target id")))
                     (when (= 4 sample-count)
                       (when (= :depth format)
                         (v/reject! "Multisampled targets require a color format"))
                       (when-not resolve-id
                         (v/reject! ":target/sample-count 4 requires :target/resolve-to")))
                     (when (and (contains? op :target/resolve-to) resolve-id)
                       (when-not (= 4 sample-count)
                         (v/reject! ":target/resolve-to requires :target/sample-count 4"))
                       (when (= resolve-id id)
                         (v/reject! "Multisampled target cannot resolve into itself"))
                       (when (some #(= resolve-id (:id %)) target-stack)
                         (v/reject! "Cannot resolve into an active render target"))
                       (let [resolve-entry (or (when (contains? produced-targets resolve-id)
                                                 (get produced-targets resolve-id))
                                               (get persistent-targets resolve-id))]
                         (if-not resolve-entry
                           (v/reject! ":target/resolve-to names an unknown target")
                           (do
                             (when (> (get resolve-entry :sample-count 1) 1)
                               (v/reject! ":target/resolve-to must be a single-sample target"))
                             (when-not (and (= width (:width resolve-entry))
                                            (= height (:height resolve-entry))
                                            (= format (get resolve-entry :format :rgba8)))
                               (v/reject! ":target/resolve-to width, height and format must match the multisampled target"))))))
                     (when (contains? op :target/clear) (v/check-color! op :target/clear))
                     (recur (next ops)
                            model-stack
                            clip-stack
                            (conj target-stack {:id id
                                                :format format
                                                :sample-count sample-count
                                                :resolve-to resolve-id})
                            (assoc produced-targets id {:width width :height height
                                                        :format format
                                                        :sample-count sample-count})
                            has-camera?
                            lighting-enabled?
                            (if persistent?
                              (assoc-in persistent-targets [id]
                                        (assoc (get persistent-targets id)
                                               :initialized? true :revision (:target/next-revision op)))
                              persistent-targets)))))
               :target/pop (if-not (:supports-render-targets? opts)
                             (v/reject! :unsupported-op
                                        "target/pop not supported by this backend")
                             (if (<= (count target-stack) 1)
                               (v/reject! "target/pop without target/push")
                               (let [resolve-id (:resolve-to (first target-stack))]
                                 ;; v8-2: popping a 4x target performs the hardware
                                 ;; resolve, so the resolve target becomes produced.
                                 (recur (next ops)
                                        model-stack
                                        clip-stack
                                        (rest target-stack)
                                        (if resolve-id
                                          (update produced-targets resolve-id
                                                  (fn [entry]
                                                    (-> (or entry
                                                            (select-keys (get persistent-targets resolve-id)
                                                                         [:width :height :format]))
                                                        (assoc :sample-count 1))))
                                          produced-targets)
                                        has-camera?
                                        lighting-enabled?
                                        persistent-targets))))
               :draw/post
               (if-not (:supports-render-targets? opts)
                 (v/reject! :unsupported-op
                            "draw/post not supported by this backend")
                 (do (when (pos? stencil-depth)
                       (v/reject! "draw/post does not support stencil clipping"))
                     (validate-post! op target-stack produced-targets opts)
                     (recur (next ops)
                            model-stack
                            clip-stack
                            target-stack
                            produced-targets
                            has-camera?
                            lighting-enabled?
                            persistent-targets)))
               (:draw/fill-rect :draw/stroke-rect :draw/fill-circle
                                :draw/stroke-circle :draw/path
                                :draw/text :draw/image :draw/mesh-2d)
               (do
                 (when (and (pos? stencil-depth) (= :depth (:format (first target-stack))))
                   (v/reject! "Stencil clipping cannot draw into a :depth render target"))
                 (validate-2d! op model-stack target-stack produced-targets opts validated-atlases)
                 (recur (next ops)
                        model-stack
                        clip-stack
                        target-stack
                        produced-targets
                        has-camera?
                        lighting-enabled?
                        persistent-targets))
               (:draw3d/lines :draw3d/triangles :draw3d/mesh)
               (do (when (and (pos? stencil-depth) (= :depth (:format (first target-stack))))
                     (v/reject! "Stencil clipping cannot draw into a :depth render target"))
                   (validate-3d! op
                                 has-camera?
                                 lighting-enabled?
                                 target-stack
                                 produced-targets
                                 opts)
                   (recur (next ops)
                          model-stack
                          clip-stack
                          target-stack
                          produced-targets
                          has-camera?
                          lighting-enabled?
                          persistent-targets))
               (v/reject! :unsupported-op (str "Unknown op kind: " kind))))))))))


;; ---------------------------------------------------------------------------
;; Shared lower-frame
;; ---------------------------------------------------------------------------

(defn- viewport
  [{:keys [viewport-width viewport-height viewport-size]}]
  (let [[w h] (cond (and viewport-width viewport-height) [viewport-width
                                                          viewport-height]
                    (fn? viewport-size) (viewport-size)
                    (vector? viewport-size) viewport-size
                    :else [0 0])]
    {:width (double w), :height (double h)}))


(defn- resolve-source!
  [source op state {:keys [resource-cache texture-source-valid?]}]
  (cond
    (external-source? source)
    {:resource/kind :external-texture :foreign/id (second source)}
    (atlas-source? source)
    {:resource/kind :atlas :atlas/id (nth source 1) :atlas/generation (nth source 2)}
    (= source :image/placeholder) {:resource/kind :placeholder}
    (contains? (:persistent-targets state) source)
    (let [{:keys [initialized? width height] :as target} (get-in state [:persistent-targets source])]
      (when-not initialized?
        (throw (ex-info "Cannot sample an uninitialized persistent target"
                        {:dao.postgraphics/reason :validation-failure
                         :target/id source :target/uninitialized? true})))
      (when (contains? op :target/expected-revision)
        (check-revision! source (:target/expected-revision op) target))
      {:resource/kind :target-texture :target/id source :target/persistent? true
       :width width :height height})
    (and (keyword? source) (contains? (:target-registry state) source))
    (do (when (> (get-in state [:target-registry source :sample-count] 1) 1)
          (v/reject! "Cannot sample an unresolved multisampled target"))
        {:resource/kind :target-texture :target/id source})
    (contains? resource-cache source)
    (or (get resource-cache source)
        (v/reject! :unloadable-image "Resource cache entry is not realized"))
    (map? source) source
    (and texture-source-valid? (not (or (keyword? source) (string? source) (vector? source)))
         (texture-source-valid? source)) source
    :else (v/reject! :unloadable-image "Image source is absent from realized resource cache")))


(defn- post-inputs
  "Resolve a :draw/post op's :post/inputs into [[slot resource] …] in the
   total EDN slot order, so every host binds the same texture slots for the
   same authored frame (v5 §5.4)."
  [op state opts]
  (mapv (fn [[slot source]]
          [slot (resolve-source! source op state opts)])
        (sort-by first trace/edn-compare (:post/inputs op))))


(defn- intersect-rect
  [[x y w h] [a b c d]]
  (let [l (max x a) t (max y b)]
    [l t (max 0 (- (min (+ x w) (+ a c)) l))
     (max 0 (- (min (+ y h) (+ b d)) t))]))


(defn- clip-screen-rect
  [clip]
  (if (map? clip) (:clip/bounds clip) clip))


(defn- presented-region
  [state op width height]
  (let [metadata (:op/meta op)
        path (:interaction/path metadata)
        [x y w h :as rect] (:rect op)
        affine (matrix4->affine (first (:model-stack state)))
        transformed (transformed-rect affine rect)
        [bx by bw bh :as screen-rect]
        (reduce intersect-rect
                (cart-rect->screen transformed height)
                (cons [0 0 width height]
                      (map clip-screen-rect (:clip-stack state))))
        op-index (:op-index state)
        paint-order (+ (* 4294967296 (get metadata :op/precedence 0)) op-index)
        region (cond-> {:bounds {:x bx, :y by, :width bw, :height bh},
                        :paint-order paint-order}
                 (not (:translate-only? affine))
                 (assoc :quad (mapv (fn [point]
                                      (let [[sx sy] (transform-point affine point)]
                                        [sx (- height sy)]))
                                    [[x y] [(+ x w) y] [(+ x w) (+ y h)]
                                     [x (+ y h)]]),
                        :local-size {:width w, :height h}))]
    (cond-> {:screen-rect screen-rect,
             :op/meta metadata,
             :op-index op-index,
             :paint-order op-index,
             :interaction/path path}
      (some? (:node-id metadata))
      (assoc :node-id (:node-id metadata)
             :touch-action (policy/intersect (map :touch-action path))
             :regions [region]))))


(defn- segment
  [target color depth op-index]
  {:target target :color {:load color :store :store}
   :depth {:load depth :store :store :clear-value 1.0}
   :op-index op-index :draws []})


(def ^:private draw-kinds
  #{:draw/fill-rect :draw/stroke-rect :draw/fill-circle :draw/stroke-circle
    :draw/path :draw/text :draw/image :draw/mesh-2d :draw/post
    :draw3d/lines :draw3d/triangles :draw3d/mesh})


(defn- start-segment
  [state color depth]
  (let [active (first (:target-stack state))
        pass (cond-> (segment (:id active) color depth (:op-index state))
               true (assoc :sample-count (get active :sample-count 1))
               (:xr/eye state) (assoc :xr/eye (:xr/eye state))
               (:xr/multiview-eyes state) (assoc :xr/multiview-eyes (:xr/multiview-eyes state))
               (:resolve-to active) (assoc :resolve-to (:resolve-to active))
               (and (= :default (:id active)) (:platform-view/over? state))
               (assoc :layer :over-layer))
        i (dec (count (:passes state)))]
    (if (and (>= i 0) (empty? (get-in state [:passes i :draws]))
             (or (not (:explicit? (get-in state [:passes i])))
                 (and (= (select-keys pass [:xr/eye :xr/multiview-eyes])
                         (select-keys (get-in state [:passes i]) [:xr/eye :xr/multiview-eyes]))
                      (= (:target pass) (get-in state [:passes i :target]))
                      (= :clear color))))
      (assoc-in state [:passes i] pass)
      (update state :passes conj pass))))


(defn- retain-segment
  [state]
  (assoc-in state [:passes (dec (count (:passes state))) :explicit?] true))


(defn- split-platform-view
  "Close the active segment as the under-layer and open an over-layer
   segment cleared to transparent above a host-composited platform view
   (v7 §4.3.2). Later draws — dao.gui overlays with higher :op/precedence —
   land in the over-layer and composite above the native child view.
   If the active pass is already an :over-layer, only record the split so
   earlier over-layer draws and :layer are preserved."
  [state op width height overlay?]
  (let [affine (matrix4->affine (first (:model-stack state)))
        split {:foreign/id (get-in op [:op/meta :foreign/id])
               :rect (reduce intersect-rect
                             (cart-rect->screen (transformed-rect affine (:rect op))
                                                height)
                             (cons [0 0 width height]
                                   (map clip-screen-rect (:clip-stack state))))}
        i (dec (count (:passes state)))
        state (update state :platform-view/bounds (fnil conj []) split)
        state (cond-> state overlay? (update :platform-view/splits conj split))]
    (if (or (not overlay?) (:platform-view/over? state))
      state
      (let [active (first (:target-stack state))
            over-pass (-> (segment (:id active) :clear :clear (:op-index state))
                          (assoc :sample-count (get active :sample-count 1))
                          (cond-> (:resolve-to active) (assoc :resolve-to (:resolve-to active))
                                  (:xr/eye state) (assoc :xr/eye (:xr/eye state))
                                  (:xr/multiview-eyes state) (assoc :xr/multiview-eyes (:xr/multiview-eyes state)))
                          (assoc-in [:color :clear-value] [0 0 0 0])
                          (assoc :layer :over-layer
                                 :platform-view/split split
                                 :explicit? true))]
        (-> state
            (assoc :platform-view/over? true)
            (assoc-in [:passes i :layer] :under-layer)
            (assoc-in [:passes i :explicit?] true)
            (update :passes conj over-pass))))))


(defn- path-control-bounds
  [affine segments]
  (let [pts (mapcat (fn [[kind & args]]
                      (case kind
                        (:move-to :line-to) [(transform-point affine args)]
                        :quad-to (map #(transform-point affine %) (partition 2 args))
                        :cubic-to (map #(transform-point affine %) (partition 2 args))
                        []))
                    segments)]
    (if (seq pts)
      (let [xs (map first pts)
            ys (map second pts)
            x0 (apply min xs)
            y0 (apply min ys)
            x1 (apply max xs)
            y1 (apply max ys)]
        [x0 y0 (max 0.0 (- x1 x0)) (max 0.0 (- y1 y0))])
      [0.0 0.0 0.0 0.0])))


(defn- enclose-screen-rect
  [[x y w h]]
  (let [fx (mfloor x)
        fy (mfloor y)
        cx (- (mfloor (- (+ x w))))
        cy (- (mfloor (- (+ y h))))]
    [fx fy (max 0.0 (- cx fx)) (max 0.0 (- cy fy))]))


(defn- resolve-clip-desc
  [{:keys [clip/kind affine rect op]} height]
  (case kind
    :rect (resolve-clip-rect affine rect height)
    :oriented-rect
    (let [r (cart-rect->screen (transformed-rect affine (:rect op)) height)]
      {:clip/quad (mapv (fn [pt]
                          (let [[sx sy] (transform-point affine pt)]
                            [sx (- height sy)]))
                        (let [[rx ry rw rh] (:rect op)]
                          [[rx ry] [(+ rx rw) ry] [(+ rx rw) (+ ry rh)] [rx (+ ry rh)]]))
       :clip/bounds r
       :clip/scissor (enclose-screen-rect r)})
    :path
    (let [r (cart-rect->screen (path-control-bounds affine (:segments op)) height)]
      {:clip/bounds r
       :clip/scissor (enclose-screen-rect r)})))


(defn- clip-scissor-rect
  [clip]
  (if (map? clip) (or (:clip/scissor clip) (:clip/bounds clip)) clip))


(defn- active-stencil-clips
  [state width height]
  (let [descs (reverse (:clip-descriptions state))]
    (second
      (reduce (fn [[cur-scissor out] c]
                (let [resolved (resolve-clip-desc c height)
                      nxt (intersect-rect cur-scissor (clip-scissor-rect resolved))
                      clipped-box [(min width (max 0 (first cur-scissor)))
                                   (min height (max 0 (second cur-scissor)))
                                   (nth cur-scissor 2)
                                   (nth cur-scissor 3)]
                      out (if (#{:oriented-rect :path} (:clip/kind c))
                            (conj out {:clip/id (:clip/id c)
                                       :clip/kind (:clip/kind c)
                                       :op (:op c)
                                       :model-m (:model-m c)
                                       :scissor clipped-box})
                            out)]
                  [nxt out]))
              [[0 0 width height] []]
              descs))))


(defn- normalize-instance
  [{:keys [pos-scale pos position scale uv-rect rotation color]}]
  (let [ps (cond
             pos-scale (mapv double pos-scale)
             (or pos position scale)
             (let [[px py] (mapv double (or pos position [0.0 0.0]))
                   [sx sy] (cond
                             (vector? scale) (mapv double scale)
                             (number? scale) [(double scale) (double scale)]
                             :else [1.0 1.0])]
               [px py sx sy])
             :else [0.0 0.0 1.0 1.0])]
    {:pos-scale ps
     :uv-rect (if uv-rect (mapv double uv-rect) [0.0 0.0 1.0 1.0])
     :rotation (double (or rotation 0.0))
     :color (if color (mapv double color) [1.0 1.0 1.0 1.0])}))


(defn- append-draw
  [state draw]
  (let [i (dec (count (:passes state)))
        vp (select-keys (first (:target-stack state)) [:width :height])
        [x y w h] (reduce intersect-rect [0 0 (:width vp) (:height vp)]
                          (map clip-scissor-rect (:clip-stack state)))
        stencil-clips (active-stencil-clips state (:width vp) (:height vp))
        draw (cond-> (assoc draw :op-index (:op-index state) :viewport vp
                            :scissor [(min (:width vp) (max 0 x))
                                      (min (:height vp) (max 0 y)) w h])
               (seq stencil-clips) (assoc :stencil-clips stencil-clips))]
    (cond-> (update-in state [:passes i :draws] conj draw)
      (empty? (get-in state [:passes i :draws]))
      (assoc-in [:passes i :rebind]
                (merge (select-keys (:op draw) [:vertex-buffers :index-buffer :bind-groups])
                       (select-keys draw [:pipeline :viewport :scissor]))))))


(defn- lower-xr-layer
  [state op opts]
  (let [layer (assoc op :layer/submission-index (count (:xr/layers state)))
        [width height] (:layer/size op)
        pose (:layer/pose op)
        stage-pose (if (= :head-locked (:layer/space op))
                     (compose-poses (:xr/head-pose opts) pose)
                     pose)
        metadata (:op/meta op)
        region (merge (select-keys layer [:layer/id :layer/order :layer/submission-index :layer/space
                                          :effective-z :op/precedence])
                      (select-keys metadata [:effective-z :op/precedence])
                      {:xr/layer? true :region/space :world-3d :op/meta metadata})
        region (if-let [size (or (:local-size op) (get-in op [:op/meta :local-size]))]
                 (assoc region :local-size size)
                 region)
        region (if (= :xr/layer-cylinder (:op/kind op))
                 (assoc region :xr/cylinder {:pose stage-pose :radius-m (:layer/radius-m op)
                                             :width-m width :height-m height})
                 (let [x (* 0.5 width) y (* 0.5 height)]
                   (assoc region :quad3d
                          (mapv #(pose-point stage-pose %)
                                [[(- x) (- y) 0] [x (- y) 0] [x y 0] [(- x) y 0]]))))]
    (-> state
        (update :xr/layers conj layer)
        (update :geometry-report conj region))))


(defn lower-frame
  "Lower v4 bytecode into ordered :passes segments and a :target-registry.
   :resource-cache maps resource keys to already-realized resources; no
   acquisition is performed here. Camera and clip descriptions survive target
   transitions and are resolved against each active target."
  ([frame] (lower-frame frame {}))
  ([frame opts]
   (validate-frame! frame opts)
   (let [{:keys [width height]} (viewport opts)
         last-draw (:last-draw
                     (reduce (fn [{:keys [depth last-draw]} [i op]]
                               (case (:op/kind op)
                                 :target/push {:depth (inc depth) :last-draw last-draw}
                                 :target/pop {:depth (max 0 (dec depth)) :last-draw last-draw}
                                 {:depth depth
                                  :last-draw (if (and (zero? depth)
                                                      (contains? draw-kinds (:op/kind op)))
                                               i
                                               last-draw)}))
                             {:depth 0 :last-draw -1}
                             (map-indexed vector frame)))]
     (loop [ops (seq (map-indexed vector frame))
            state {:model-stack (list (identity-mat4)),
                   :clip-stack (), :clip-descriptions (), :next-clip-id 1,
                   :target-stack (list {:id :default :width width :height height}),
                   :target-registry {},
                   :persistent-targets (:persistent-targets opts),
                   :passes [(assoc (segment :default :clear :clear 0) :sample-count 1)],
                   :camera-matrix nil,
                   :camera-pos nil,
                   :depth-test false,
                   :depth-write false,
                   :lighting-enabled false,
                   :lights [],
                   :geometry-report [],
                   :xr/layers [],
                   :platform-view/splits []}]
       (if-not ops
         {:viewport {:width width, :height height},
          :passes (let [passes (filterv #(or (seq (:draws %)) (:explicit? %)) (:passes state))]
                    (if (seq passes) passes (:passes state))),
          :target-registry (:target-registry state),
          :persistent-targets (:persistent-targets state),
          :persistent-targets-before (:persistent-targets opts),
          :geometry-report (vec (:geometry-report state)),
          :xr/layers (:xr/layers state),
          :platform-view/bounds (vec (:platform-view/bounds state))
          :platform-view/splits (vec (:platform-view/splits state))}
         (let [[op-index op] (first ops)
               state (assoc state :op-index op-index)
               {:keys [width height]} (first (:target-stack state))
               state (assoc state :clip-stack
                            (mapv #(resolve-clip-desc % height)
                                  (:clip-descriptions state)))
               state (if-let [camera (:camera-state state)]
                       (assoc state :camera-matrix (build-camera camera width height)) state)
               kind (:op/kind op)]
           (recur
             (next ops)
             (case kind
               (:xr/layer-quad :xr/layer-cylinder) (lower-xr-layer state op opts)
               (:xr/eye-begin :xr/multiview-begin)
               (let [state (-> (if (= :xr/multiview-begin kind)
                                 (-> state
                                     (dissoc :camera-state :camera-pos :camera-matrix)
                                     (assoc :xr/multiview-eyes (:xr/eyes op)
                                            :xr/previous-camera
                                            (select-keys state [:camera-state :camera-pos :camera-matrix])))
                                 (assoc state :xr/eye (:xr/eye op)))
                               (start-segment :clear :clear) retain-segment)]
                 (if (= :alpha-blend (:xr/environment-blend opts))
                   (assoc-in state [:passes (dec (count (:passes state))) :color :clear-value]
                             [0 0 0 0])
                   state))
               (:xr/eye-end :xr/multiview-end)
               (-> state
                   (merge (:xr/previous-camera state))
                   (dissoc :xr/eye :xr/multiview-eyes :xr/previous-camera)
                   (start-segment :load :load))
               :frame/clear (let [state (start-segment state :clear :clear)
                                  i (dec (count (:passes state)))]
                              (-> state
                                  (assoc-in [:passes i :explicit?] true)
                                  (assoc-in [:passes i :color :clear-value]
                                            (get op :color [0 0 0 1]))))
               :transform/push (update state
                                       :model-stack
                                       conj
                                       (mat4-mul (first (:model-stack state))
                                                 (op->mat4 op)))
               :transform/pop (update state :model-stack rest)
               :clip/push-rect (update state :clip-descriptions conj
                                       {:clip/kind :rect
                                        :affine (matrix4->affine (first (:model-stack state)))
                                        :rect (:rect op)})
               :clip/push-oriented-rect
               (let [model-m (first (:model-stack state))
                     cid (:next-clip-id state)]
                 (-> state
                     (update :next-clip-id inc)
                     (update :clip-descriptions conj
                             {:clip/kind :oriented-rect
                              :clip/id cid
                              :affine (matrix4->affine model-m)
                              :model-m model-m
                              :op (select-keys op [:rect])})))
               :clip/push-path
               (let [model-m (first (:model-stack state))
                     cid (:next-clip-id state)]
                 (-> state
                     (update :next-clip-id inc)
                     (update :clip-descriptions conj
                             {:clip/kind :path
                              :clip/id cid
                              :affine (matrix4->affine model-m)
                              :model-m model-m
                              :op (cond-> {:segments (:segments op)}
                                    (contains? op :fill-rule) (assoc :fill-rule (:fill-rule op)))})))
               :clip/pop (update state :clip-descriptions rest)
               :meta/region (if (and (platform-view? op)
                                     (some (fn [c]
                                             (not (and (= :rect (:clip/kind c))
                                                       (affine-diagonal? (:affine c)))))
                                           (:clip-descriptions state)))
                              (reject-platform-view! op "requires axis-aligned clip ancestry")
                              (let [state (update state :geometry-report (fnil conj [])
                                                  (if (= :world-3d (:region/space op))
                                                    (let [metadata (:op/meta op)
                                                          id (:node-id metadata)
                                                          path (or (seq (:interaction/path metadata))
                                                                   [(assoc (select-keys metadata [:recognizers :touch-action])
                                                                           :node-id id)])]
                                                      {:node-id id
                                                       :op/meta metadata
                                                       :interaction/path (vec path)
                                                       :touch-action (policy/intersect (map :touch-action path))
                                                       :regions [(assoc (select-keys op [:quad3d :local-size
                                                                                         :region/double-sided?])
                                                                        :effective-z (or (:effective-z metadata) (:effective-z op))
                                                                        :op/precedence (or (:op/precedence metadata) (:op/precedence op)))]})
                                                    (presented-region state op width height)))]
                                (if (platform-view? op)
                                  (split-platform-view state op width height (< op-index last-draw))
                                  state)))
               (:camera3d/set :camera3d/set-v5)
               (let [pass (peek (:passes state))]
                 (cond-> (assoc state
                                :camera-matrix (build-camera op width height)
                                :camera-state op
                                :camera-pos (if-let [vmat (:camera3d/view-matrix op)]
                                              (camera-pos-from-view-matrix vmat)
                                              (mapv double (get op :camera3d/position [0.0 0.0 0.0]))))
                   (not (and (:xr/eye pass) (empty? (:draws pass))
                             (= :clear (get-in pass [:depth :load]))))
                   (-> (start-segment :load :clear) retain-segment)))
               :state/depth-test (assoc state :depth-test (:enabled op))
               :state/depth-write (assoc state :depth-write (:enabled op))
               :state/lighting-enable (assoc state
                                             :lighting-enabled (:enabled op))
               :light/ambient (update state
                                      :lights
                                      conj
                                      {:kind :ambient, :color (:color op)})
               :light/directional (update state
                                          :lights
                                          conj
                                          {:kind :directional,
                                           :color (:color op),
                                           :direction (:direction op),
                                           :intensity (get op :intensity 1.0)})
               :light/point (update state
                                    :lights
                                    conj
                                    {:kind :point,
                                     :color (:color op),
                                     :position (:position op),
                                     :intensity (get op :intensity 1.0),
                                     :range (:range op)})
               :light/clear (assoc state :lights [])
               :target/push
               (let [persistent? (true? (:target/persistent? op))
                     id (:target/id op)
                     resolve-id (:target/resolve-to op)
                     load-op (if persistent? (get op :target/load :clear) :clear)
                     base (if persistent?
                            (persistent-write op (get-in state [:persistent-targets id]))
                            {:id id
                             :width (:target/width op) :height (:target/height op)
                             :format (get op :target/format :rgba8)
                             :clear (get op :target/clear [0 0 0 0]) :mipmap (get op :target/mipmap false)
                             :sample-count (get op :target/sample-count 1)})
                     ;; The persistent state entry stays free of per-frame
                     ;; resolve bindings; stack and registry entries carry them
                     ;; for pass wiring.
                     entry (if (and persistent? (not (contains? base :sample-count)))
                             (assoc base :sample-count
                                    (get-in state [:persistent-targets id :sample-count] 1))
                             base)
                     target (cond-> entry resolve-id (assoc :resolve-to resolve-id))
                     state (-> state
                               (update :target-stack conj target)
                               (assoc-in [:target-registry id] target)
                               (cond-> persistent? (assoc-in [:persistent-targets id] entry))
                               (start-segment load-op load-op))]
                 (-> state
                     (assoc-in [:passes (dec (count (:passes state))) :explicit?] true)
                     (assoc-in [:passes (dec (count (:passes state))) :color :clear-value]
                               (get op :target/clear [0 0 0 0]))))
               :target/pop
               (let [popped (first (:target-stack state))
                     state (-> state (update :target-stack rest) (start-segment :load :load))]
                 (if-let [rid (:resolve-to popped)]
                   ;; v8-2: record the hardware MSAA resolve into the registry
                   ;; so downstream draws sample the single-sample resolve
                   ;; target, and in-flight readers of a persistent resolve
                   ;; target serialize behind this write.
                   (let [entry (or (get-in state [:target-registry rid])
                                   (-> (get-in state [:persistent-targets rid])
                                       (select-keys [:width :height :format])
                                       (assoc :id rid
                                              :sample-count (get-in state [:persistent-targets rid :sample-count] 1))))]
                     (assoc-in state [:target-registry rid]
                               (assoc entry :resolved-from (:id popped))))
                   state))
               :draw/fill-rect (append-draw state
                                            {:pipeline :draw-2d,
                                             :op/kind kind,
                                             :op op,
                                             :model-m (first (:model-stack
                                                               state)),
                                             :clips (mapv clip-screen-rect (:clip-stack state)),
                                             :op/meta (:op/meta op)})
               :draw/stroke-rect (append-draw state
                                              {:pipeline :draw-2d,
                                               :op/kind kind,
                                               :op op,
                                               :model-m (first (:model-stack
                                                                 state)),
                                               :clips (mapv clip-screen-rect (:clip-stack state)),
                                               :op/meta (:op/meta op)})
               :draw/fill-circle (append-draw state
                                              {:pipeline :draw-2d,
                                               :op/kind kind,
                                               :op op,
                                               :model-m (first (:model-stack
                                                                 state)),
                                               :clips (mapv clip-screen-rect (:clip-stack state)),
                                               :op/meta (:op/meta op)})
               :draw/stroke-circle (append-draw
                                     state
                                     {:pipeline :draw-2d,
                                      :op/kind kind,
                                      :op op,
                                      :model-m (first (:model-stack state)),
                                      :clips (mapv clip-screen-rect (:clip-stack state)),
                                      :op/meta (:op/meta op)})
               :draw/path (append-draw state
                                       {:pipeline :draw-2d,
                                        :op/kind :draw/path,
                                        :op op,
                                        :model-m (first (:model-stack state)),
                                        :clips (mapv clip-screen-rect (:clip-stack state)),
                                        :op/meta (:op/meta op)})
               :draw/text (let [model-m (first (:model-stack state))
                                top (matrix4->affine model-m)
                                gt? (boolean (:glyphs-transform? op))
                                atlas-snap (font/normalize-atlas (:font/atlas op))
                                raw-tex (:atlas/texture atlas-snap)
                                tex-res (when (atlas-source? raw-tex)
                                          (resolve-source! raw-tex op state opts))
                                op' (cond-> (assoc op :font/atlas atlas-snap)
                                      tex-res (assoc :resource tex-res))
                                pos (:position op)
                                [sx sy] (transform-point top pos)
                                [ax ay] (if gt?
                                          [(double (first pos)) (double (second pos))]
                                          [sx sy])
                                font-size (double (get op :font-size 14.0))
                                tw (font/measure-text-advance (:text op) font-size (:font-family op) atlas-snap)
                                align (get op :align :start)
                                x-off (case align
                                        :center (- (/ tw 2.0))
                                        :end (- tw)
                                        :start 0.0)
                                raw-path (:path op)
                                path' (when (seq raw-path)
                                        (if gt?
                                          (mapv (fn [[px py]] [(double px) (double py)]) raw-path)
                                          (mapv #(transform-point top %) raw-path)))]
                            (append-draw state
                                         (cond-> {:pipeline :text,
                                                  :op/kind :draw/text,
                                                  :op op',
                                                  :text (:text op),
                                                  :baseline-x (+ ax x-off),
                                                  :baseline-y ay,
                                                  :anchor-x ax,
                                                  :anchor-y ay,
                                                  :align align,
                                                  :screen-x (+ sx x-off),
                                                  :screen-y (- height sy),
                                                  :font-size font-size,
                                                  :font-family (:font-family op),
                                                  :color (:color op [1.0 1.0 1.0 1.0]),
                                                  :font/atlas atlas-snap,
                                                  :halo-color (:halo-color op [0.0 0.0 0.0 0.0]),
                                                  :halo-width (double (or (:halo-width op) 0.0)),
                                                  :rotation (double (or (:rotation op) 0.0)),
                                                  :path path',
                                                  :path-align (get op :path-align :start),
                                                  :path-offset (double (or (:path-offset op) 0.0)),
                                                  :clips (mapv clip-screen-rect (:clip-stack state)),
                                                  :glyphs-transformed? gt?,
                                                  :model-m (when gt? model-m),
                                                  :op/meta (:op/meta op)}
                                           tex-res (assoc :texture tex-res))))
               :draw/image
               (let [source (:image/source op)
                     resource (when source
                                (resolve-source! source op state opts))
                     op' (cond-> op
                           resource (assoc :resource resource)
                           (contains? op :instances)
                           (assoc :instances (mapv normalize-instance (:instances op))))]
                 (when (and resource (not (map? resource)))
                   (v/reject! :unloadable-image
                              "Image source is not synchronously realizable"))
                 (append-draw state
                              {:pipeline :draw-2d,
                               :op/kind :draw/image,
                               :op op',
                               :model-m (first (:model-stack state)),
                               :clips (mapv clip-screen-rect (:clip-stack state)),
                               :op/meta (:op/meta op)}))
               :draw/mesh-2d
               (let [source (or (:image/source op) (:texture/source op))
                     resource (when source
                                (resolve-source! source op state opts))
                     op' (cond-> (dissoc op :op/meta)
                           resource (assoc :resource resource)
                           (contains? op :instances)
                           (assoc :instances (mapv normalize-instance (:instances op))))]
                 (when (and resource (not (map? resource)))
                   (v/reject! :unloadable-image
                              "Image source is not synchronously realizable"))
                 (append-draw state
                              {:pipeline :draw-2d,
                               :op/kind :draw/mesh-2d,
                               :op op',
                               :model-m (first (:model-stack state)),
                               :clips (mapv clip-screen-rect (:clip-stack state)),
                               :op/meta (:op/meta op)}))
               :draw/post
               ;; v5 §5.4: a post draw ignores model/camera/depth state, takes
               ;; the full active-target viewport with the resolved scissor,
               ;; and disables depth test/write for itself only — the authored
               ;; :depth-test/:depth-write state below is left untouched.
               (append-draw state
                            {:pipeline :draw-post,
                             :op/kind :draw/post,
                             :op op,
                             :kernel (:post/kernel op),
                             :inputs (post-inputs op state opts),
                             :params (get op :post/params {}),
                             :depth-test false,
                             :depth-write false,
                             :clips (mapv clip-screen-rect (:clip-stack state)),
                             :op/meta (:op/meta op)})
               (:draw3d/lines :draw3d/triangles :draw3d/mesh)
               (let [resource (when-let [source (:texture/source op)]
                                (resolve-source! source op state opts))
                     model-m (first (:model-stack state))
                     mvp (if (:xr/multiview-eyes state)
                           model-m
                           (mat4-mul (:camera-matrix state) model-m))
                     op' (cond-> (dissoc op :op/meta)
                           resource (assoc :texture/source resource)
                           (and (= :draw3d/mesh (:op/kind op))
                                (:shadow/source op))
                           (assoc :shadow/source
                                  (normalize-shadow-source (:shadow/source op))))]
                 (append-draw state
                              {:pipeline (case (:op/kind op)
                                           :draw3d/lines :line-3d
                                           :draw3d/triangles :draw-3d
                                           :draw3d/mesh :mesh-3d),
                               :op/kind (:op/kind op),
                               :op op',
                               :mvp mvp,
                               :model-m model-m,
                               :camera (:camera-state state),
                               :depth-test (:depth-test state),
                               :depth-write (:depth-write state),
                               :lighting-enabled (:lighting-enabled state),
                               :lighting-state
                               {:enabled (:lighting-enabled state),
                                :lights (:lights state),
                                :camera-pos (:camera-pos state)},
                               :lights (:lights state),
                               :camera-pos (:camera-pos state),
                               :texture resource,
                               :clips (mapv clip-screen-rect (:clip-stack state)),
                               :payload op',
                               :op/meta (:op/meta op)}))
               state))))))))
