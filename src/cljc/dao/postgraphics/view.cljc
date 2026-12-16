(ns dao.postgraphics.view
  "Layer 1 Observation (docs/design/dao.postgraphics.v11.md §3.2.2, :212-226,
   and §4, :264): viewer facts, tracking composition and the effective view a
   frozen selection pins.

   An observation is plain data: the viewer, the World and camera it looks
   through, the reference space, extent, clocks, the head pose, the eye views
   and what the viewer requires of a terminal. Like World it imports no
   target compiler, device API, shader language or host window type.

   * Requirements. Passthrough, physical depth occlusion, reprojection and
     foveated clarity are each stated as a requirement (a bare mode) or as a
     preference (`{:mode m :required? false}`). `cover` intersects them with
     terminal facts: a missing requirement refuses, a missing preference is
     recorded as a downgrade (v11:226).
   * Tracking. A tracking fact carries a six-degree-of-freedom pose, sample
     time, reference space, its generation and validity. `select-sample`
     latches the latest valid sample at or before the display time;
     `effective-view` composes stage-to-local calibration, head and eye
     offsets at that one predicted display time and pins the exact pose.
     A recenter changes the space generation and invalidates old mappings.
   * u64 pairs. Times that cross into Layer 3 are unsigned `[lo hi]` u32
     pairs, compared high then low and never flattened through a host
     float (v11:453)."
  (:require [dao.host.float :as float]
            [dao.postgraphics.math :as m]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.world :as world]))


(defn- reject
  [reason value]
  (throw (ex-info (str "dao.postgraphics.view refused: " (name reason))
                  {:dao.postgraphics/refusal reason :value value})))


(defn- finite?
  [x]
  (and (number? x) (float/finite? (double x))))


(defn- vecn?
  [n pred x]
  (and (vector? x) (= n (count x)) (every? pred x)))


(defn- safe-integer?
  [x]
  (and (integer? x) (<= (- world/safe-integer-max) x world/safe-integer-max)))


(defn- distinct-or-empty?
  [xs]
  (or (empty? xs) (apply distinct? xs)))


;; =============================================================================
;; u64 pairs (v11:453)
;; =============================================================================


(def u32
  "One more than the widest u32 half."
  4294967296)


(defn u64
  "The `[lo hi]` u32 pair of a nonnegative safe integer, or of a pair
   already. Refuses a negative, unsafe or malformed value."
  [x]
  (if (vector? x)
    (do (when-not (and (= 2 (count x))
                       (every? #(and (integer? %) (<= 0 % 4294967295)) x))
          (reject :u64-pair-required x))
        (vec x))
    (let [n (world/normalize x)]
      (when-not (and (integer? n) (<= 0 n world/safe-integer-max))
        (reject :unsafe-integer x))
      [(rem n u32) (quot n u32)])))


(defn u64-value
  "The exact native number of pair, or nil when it is beyond the safe
   integer magnitude (it is then never flattened through a host float)."
  [[lo hi :as _pair]]
  (let [v (+ lo (* hi u32))]
    (if (<= v world/safe-integer-max) v nil)))


(defn u64-compare
  "-1, 0 or 1: high half first, then low."
  [[alo ahi] [blo bhi]]
  (cond
    (< ahi bhi) -1
    (> ahi bhi) 1
    (< alo blo) -1
    (> alo blo) 1
    :else 0))


(defn u64-add
  "a + b with carry; refuses `:u64-overflow` past 2^64 - 1."
  [[alo ahi] [blo bhi]]
  (let [lo (+ alo blo)
        carry (if (>= lo u32) 1 0)
        hi (+ ahi bhi carry)]
    (when (> hi 4294967295) (reject :u64-overflow [[alo ahi] [blo bhi]]))
    [(rem lo u32) hi]))


(defn u64-sub
  "a - b with borrow; refuses `:u64-underflow` below zero."
  [[alo ahi] [blo bhi]]
  (let [lo (- alo blo)
        borrow (if (neg? lo) 1 0)
        hi (- ahi bhi borrow)]
    (when (neg? hi) (reject :u64-underflow [[alo ahi] [blo bhi]]))
    [(rem (+ lo u32) u32) hi]))


;; =============================================================================
;; Poses (v11:226)
;; =============================================================================


(def identity-orientation
  "The unit quaternion of no rotation."
  [0.0 0.0 0.0 1.0])


(defn quat-normalize
  [q]
  (let [n (m/msqrt (reduce + (map (fn [x] (* (double x) (double x))) q)))]
    (when (<= n 0.0) (reject :quaternion-degenerate q))
    (mapv (fn [x] (/ (double x) n)) q)))


(defn quat-mul
  "a times b, both `[x y z w]`."
  [[x y z w] [a b c d]]
  [(+ (* w a) (* x d) (* y c) (- (* z b)))
   (+ (* w b) (* y d) (* z a) (- (* x c)))
   (+ (* w c) (* z d) (* x b) (- (* y a)))
   (- (* w d) (* x a) (* y b) (* z c))])


(defn quat-axis-angle
  "The unit quaternion of a rotation of angle radians about axis."
  [[x y z] angle]
  (let [n (m/msqrt (+ (* (double x) (double x)) (* (double y) (double y))
                      (* (double z) (double z))))]
    (when (<= n 0.0) (reject :quaternion-degenerate [x y z]))
    (let [half (* 0.5 (double angle))
          s (m/msin half)]
      [(* (/ (double x) n) s) (* (/ (double y) n) s) (* (/ (double z) n) s)
       (m/mcos half)])))


(defn quat-rotate
  "Vector v rotated by the unit quaternion q."
  [q v]
  (m/pose-point {:position [0.0 0.0 0.0] :orientation q} v))


(defn pose?
  "True for a pose: a finite position and an orientation within 1e-4 of a
   unit quaternion."
  [p]
  (boolean (m/valid-pose? p)))


(defn quat->mat4
  "The column-major 16-vec of a rotation quaternion."
  [q]
  (let [[x y z w] (quat-normalize q)]
    (m/mat4 (- 1.0 (* 2.0 (+ (* y y) (* z z)))) (* 2.0 (+ (* x y) (* z w)))
            (* 2.0 (- (* x z) (* y w))) 0.0
            (* 2.0 (- (* x y) (* z w))) (- 1.0 (* 2.0 (+ (* x x) (* z z))))
            (* 2.0 (+ (* y z) (* x w))) 0.0
            (* 2.0 (+ (* x z) (* y w))) (* 2.0 (- (* y z) (* x w)))
            (- 1.0 (* 2.0 (+ (* x x) (* y y)))) 0.0
            0.0 0.0 0.0 1.0)))


(defn mat4->quat
  "The rotation quaternion of a column-major 16-vec with an orthonormal
   rotation part."
  [mat]
  (let [t (+ 1.0 (nth mat 0) (nth mat 5) (nth mat 10))]
    (if (> t 1.0e-8)
      (let [s (* 2.0 (m/msqrt t))]
        (mapv (fn [x] (/ x s))
              [(- (nth mat 6) (nth mat 9)) (- (nth mat 8) (nth mat 2))
               (- (nth mat 1) (nth mat 4)) (* 0.25 s s)]))
      (if (and (> (nth mat 0) (nth mat 5)) (> (nth mat 0) (nth mat 10)))
        (let [s (* 2.0 (m/msqrt (+ 1.0 (nth mat 0) (- (nth mat 5)) (- (nth mat 10)))))]
          [(* 0.25 s) (/ (+ (nth mat 4) (nth mat 1)) s) (/ (+ (nth mat 8) (nth mat 2)) s)
           (/ (- (nth mat 6) (nth mat 9)) s)])
        (if (> (nth mat 5) (nth mat 10))
          (let [s (* 2.0 (m/msqrt (+ 1.0 (nth mat 5) (- (nth mat 0)) (- (nth mat 10)))))]
            [(/ (+ (nth mat 4) (nth mat 1)) s) (* 0.25 s) (/ (+ (nth mat 9) (nth mat 6)) s)
             (/ (- (nth mat 8) (nth mat 2)) s)])
          (let [s (* 2.0 (m/msqrt (+ 1.0 (nth mat 10) (- (nth mat 0)) (- (nth mat 5)))))]
            [(/ (+ (nth mat 8) (nth mat 2)) s) (/ (+ (nth mat 9) (nth mat 6)) s)
             (* 0.25 s) (/ (- (nth mat 1) (nth mat 4)) s)]))))))


(defn pose-matrix
  "The column-major 16-vec of pose, for column vectors."
  [{:keys [position orientation]}]
  (let [r (quat->mat4 orientation)]
    (m/mat4 (nth r 0) (nth r 1) (nth r 2) (nth r 3)
            (nth r 4) (nth r 5) (nth r 6) (nth r 7)
            (nth r 8) (nth r 9) (nth r 10) (nth r 11)
            (double (nth position 0)) (double (nth position 1))
            (double (nth position 2)) 1.0)))


(defn matrix->pose
  "The pose of a column-major 16-vec with a rigid rotation part."
  [mat]
  {:position [(nth mat 12) (nth mat 13) (nth mat 14)]
   :orientation (quat-normalize (mat4->quat mat))})


(defn compose
  "parent times local on column vectors: local placed in parent's frame."
  [parent local]
  (matrix->pose (m/mat4-mul (pose-matrix parent) (pose-matrix local))))


;; =============================================================================
;; The observation (v11:214-226)
;; =============================================================================


(def viewer-key
  "The key an observation names its viewer under."
  :dao.postgraphics.view/viewer)


(def view-keys
  "Every key an observation carries; the schema is closed."
  [viewer-key world/world-key :camera :space :extent :dpi :gamut :calibration
   :clocks :head :views :permissions :passthrough :occlusion :reprojection
   :clarity :aa :layers])


(def required-view-keys
  "The keys every observation carries."
  [viewer-key world/world-key :camera :space :extent :clocks :head :views])


(def spaces
  "The reference spaces an observation may be stated in (v11:226)."
  #{:local :stage :view})


(def requirement-modes
  "The mode each terminal requirement may take."
  {:passthrough #{:none :requested}
   :occlusion #{:none :real-depth}
   :reprojection #{:none :motion-stable}
   :aa #{:none :stable-edges}})


(def clarity-priorities
  "Where foveated clarity is spent first."
  #{:gaze :center :fixed})


(def layer-preferences
  "The compositor shape a layer prefers."
  #{:quad :cylinder :flat})


(def frustum-keys
  "The closed key set of an inline frustum."
  #{:near :far :left :right :bottom :top})


(defn requirement-of
  "A requirement stated as a bare mode keyword is required; one stated as
   `{:mode m :required? false}` is a preference."
  [x]
  (if (map? x)
    {:mode (:mode x) :required? (get x :required? true)}
    {:mode x :required? true}))


(defn frustum?
  "An inline frustum: ordered near and far, left below right, bottom below
   top, and a positive near."
  [f]
  (and (map? f)
       (every? frustum-keys (keys f))
       (every? #(contains? f %) frustum-keys)
       (every? finite? (vals f))
       (pos? (:near f))
       (> (:far f) (:near f))
       (< (:left f) (:right f))
       (< (:bottom f) (:top f))))


(defn- frustum-ref?
  [f]
  (or (qualified-keyword? f) (frustum? f)))


(defn- pose-ref?
  [p]
  (or (qualified-keyword? p) (pose? p)))


(defn validate
  "Diagnostics (stage :structural, source the viewer) of an observation's
   shape. An empty vector admits the shape."
  [view]
  (let [source (if (map? view) (get view viewer-key ::viewer) ::viewer)
        found (volatile! [])
        rule (fn [path requirement reason ok? value]
               (when-not ok?
                 (vswap! found conj (profile/diagnostic :structural source (vec path)
                                                        requirement reason {:value value}))))
        clock-entry (fn [[k entry]]
                      (cond
                        (= :predicted-display-us k)
                        (rule [:clocks k] k :display-time-required
                              (and (safe-integer? entry) (not (neg? entry))) entry)

                        (contains? #{:anchor-us :max-age-us :max-prediction-us} k)
                        (rule [:clocks k] k :nonnegative-integer-required
                              (and (safe-integer? entry) (not (neg? entry))) entry)

                        :else
                        (do (rule [:clocks k] k :map-required (map? entry) entry)
                            (when (map? entry)
                              (doseq [key (keys entry)]
                                (rule [:clocks k key] key :unknown-field
                                      (contains? world/clock-entry-keys key) key))
                              (rule [:clocks k :tick] :tick :tick-required
                                    (safe-integer? (:tick entry)) (:tick entry))
                              (rule [:clocks k :hz] :hz :hz-required
                                    (and (safe-integer? (:hz entry)) (pos? (:hz entry)))
                                    (:hz entry))))))
        requirement-rule (fn [key]
                           (let [stated (get view key)
                                 requirement (requirement-of stated)]
                             (rule [key] key :requirement-invalid
                                   (or (not (contains? view key))
                                       (and (or (keyword? stated)
                                                (and (map? stated)
                                                     (every? #{:mode :required?} (keys stated))
                                                     (contains? stated :mode)
                                                     (or (not (contains? stated :required?))
                                                         (boolean? (:required? stated)))))
                                            (contains? (requirement-modes key) (:mode requirement))
                                            (not= :none (:mode requirement))))
                                   stated)))]
    (when-not (map? view)
      (rule [] viewer-key :map-required false view))
    (when (map? view)
      (doseq [key (keys view)]
        (rule [key] key :unknown-field (some #(= key %) view-keys) key))
      (doseq [key required-view-keys]
        (rule [key] key :field-required (contains? view key) key))
      (rule [viewer-key] viewer-key :address-required (keyword? (get view viewer-key))
            (get view viewer-key))
      (rule [world/world-key] world/world-key :address-required
            (qualified-keyword? (get view world/world-key)) (get view world/world-key))
      (rule [:camera] :camera :camera-required (keyword? (:camera view)) (:camera view))
      (rule [:space] :space :space-invalid (contains? spaces (:space view)) (:space view))
      (rule [:extent] :extent :extent-invalid (vecn? 2 #(and (finite? %) (pos? %)) (:extent view))
            (:extent view))
      (rule [:dpi] :dpi :dpi-invalid (or (not (contains? view :dpi))
                                         (and (finite? (:dpi view)) (pos? (:dpi view))))
            (:dpi view))
      (rule [:gamut] :gamut :gamut-invalid (or (not (contains? view :gamut))
                                               (keyword? (:gamut view)))
            (:gamut view))
      (let [calibration (:calibration view)]
        (when (contains? view :calibration)
          (rule [:calibration] :calibration :map-required (map? calibration) calibration)
          (when (map? calibration)
            (doseq [key (keys calibration)]
              (rule [:calibration key] key :unknown-field
                    (contains? #{:from :to :pose :space-generation} key) key))
            (doseq [key [:from :to :pose :space-generation]]
              (rule [:calibration key] key :field-required (contains? calibration key) key))
            (rule [:calibration :from] :from :space-invalid (contains? spaces (:from calibration))
                  (:from calibration))
            (rule [:calibration :to] :to :space-invalid (contains? spaces (:to calibration))
                  (:to calibration))
            (rule [:calibration :pose] :pose :pose-invalid (pose? (:pose calibration))
                  (:pose calibration))
            (rule [:calibration :space-generation] :space-generation :generation-required
                  (safe-integer? (:space-generation calibration)) (:space-generation calibration)))))
      (rule [:clocks] :clocks :map-required (map? (:clocks view)) (:clocks view))
      (doseq [entry (:clocks view [])] (clock-entry entry))
      (rule [:head] :head :pose-invalid (pose-ref? (:head view)) (:head view))
      (rule [:views] :views :views-required (and (vector? (:views view)) (seq (:views view)))
            (:views view))
      (doseq [[i eye] (map-indexed vector (:views view []))]
        (rule [:views i] :views :map-required (map? eye) eye)
        (when (map? eye)
          (doseq [key (keys eye)]
            (rule [:views i key] key :unknown-field
                  (contains? #{:id :offset-m :frustum :pose} key) key))
          (rule [:views i :id] :id :id-required (keyword? (:id eye)) (:id eye))
          (rule [:views i :offset-m] :offset-m :offset-invalid
                (or (contains? eye :pose) (vecn? 3 finite? (:offset-m eye)))
                (:offset-m eye))
          (rule [:views i :frustum] :frustum :frustum-invalid
                (or (not (contains? eye :frustum)) (frustum-ref? (:frustum eye)))
                (:frustum eye))
          (rule [:views i :pose] :pose :pose-invalid
                (or (not (contains? eye :pose)) (pose? (:pose eye))) (:pose eye))))
      (when (vector? (:views view))
        (let [ids (mapv :id (filter map? (:views view)))]
          (rule [:views] :views :duplicate-view (distinct-or-empty? ids) ids)))
      (rule [:permissions] :permissions :permissions-invalid
            (or (not (contains? view :permissions))
                (and (set? (:permissions view)) (every? keyword? (:permissions view))))
            (:permissions view))
      (doseq [key (keys requirement-modes)] (requirement-rule key))
      (let [clarity (:clarity view)]
        (when (contains? view :clarity)
          (rule [:clarity] :clarity :map-required (map? clarity) clarity)
          (when (map? clarity)
            (doseq [key (keys clarity)]
              (rule [:clarity key] key :unknown-field
                    (contains? #{:priority :required?} key) key))
            (rule [:clarity :priority] :priority :priority-invalid
                  (contains? clarity-priorities (:priority clarity)) (:priority clarity)))))
      (rule [:layers] :layers :vector-required (or (not (contains? view :layers))
                                                   (vector? (:layers view)))
            (:layers view))
      (doseq [[i layer] (map-indexed vector (:layers view []))]
        (rule [:layers i] :layers :map-required (map? layer) layer)
        (when (map? layer)
          (doseq [key (keys layer)]
            (rule [:layers i key] key :unknown-field (contains? #{:panel :prefer :order} key)
                  key))
          (doseq [key [:panel :prefer :order]]
            (rule [:layers i key] key :field-required (contains? layer key) key))
          (rule [:layers i :panel] :panel :panel-required (keyword? (:panel layer))
                (:panel layer))
          (rule [:layers i :prefer] :prefer :prefer-invalid
                (contains? layer-preferences (:prefer layer)) (:prefer layer))
          (rule [:layers i :order] :order :order-invalid (safe-integer? (:order layer))
                (:order layer))))
      (when (vector? (:layers view))
        (let [orders (mapv :order (filter map? (:layers view)))]
          (rule [:layers] :layers :layer-order-not-total (distinct-or-empty? orders) orders))))
    (vec @found)))


(defn check
  "The normalized observation, or the first diagnostic that refused its
   shape (distinguishable with `profile/diagnostic?`)."
  [view]
  (let [source (if (map? view) (get view viewer-key ::viewer) ::viewer)
        normalized (try (world/normalize view)
                        (catch #?(:cljd Object :clj Throwable :cljs :default) e
                          (profile/diagnostic :structural source [] :observation
                                              (world/refusal-reason e) {})))]
    (if (profile/diagnostic? normalized)
      normalized
      (let [diagnostics (validate normalized)]
        (if (seq diagnostics) (first diagnostics) normalized)))))


(defn address
  "The content address of an observation or of an effective view."
  [view]
  (world/address view))


;; =============================================================================
;; Requirements against terminal facts (v11:226)
;; =============================================================================


(def ^:private requirement-facts
  "The terminal fact each terminal requirement needs, in canonical order."
  [[:passthrough :passthrough?]
   [:occlusion :depth-occlusion?]
   [:reprojection :reprojection?]
   [:aa :stable-aa?]])


(defn cover
  "What a terminal can honor of the observation's requirements.

   facts describe the terminal: `{:terminal id :tracking #{:head :hands :eyes}
   :permissions #{kw} :spaces #{:local :stage :view} :passthrough? bool
   :depth-occlusion? bool :reprojection? bool :stable-aa? bool :foveation? bool
   :max-layers n}`.

   Answers `{:status :covered :downgrade [...]}` when every required
   tracking mode, permission and requirement is available, listing the
   preferences that fell back; or
   `{:status :refused :diagnostic d :diagnostics [...]}`. Required tracking
   or permissions that are unavailable refuse the observation."
  [view facts]
  (let [source (if (map? view) (get view viewer-key ::viewer) ::viewer)
        refused (volatile! [])
        downgraded (volatile! [])
        refuse! (fn [path requirement reason evidence]
                  (vswap! refused conj (profile/diagnostic :sink-coverage source path
                                                           requirement reason evidence)))
        need (fn [key required? available? evidence]
               (when-not available?
                 (if required?
                   (refuse! [key] key (keyword (str (name key) "-unavailable"))
                            (assoc evidence :terminal (:terminal facts)))
                   (vswap! downgraded conj key))))]
    (doseq [[key fact] requirement-facts]
      (let [{:keys [mode required?]} (requirement-of (get view key))]
        (when (and (contains? view key) (not= :none mode))
          (need key required? (boolean (get facts fact)) {:mode mode}))))
    (let [clarity (:clarity view)]
      (when (and clarity (not= :fixed (:priority clarity)))
        (let [eyes? (contains? (:tracking facts #{}) :eyes)
              available? (and (boolean (get facts :foveation?))
                              (or (not= :gaze (:priority clarity)) eyes?))]
          (need :clarity (get clarity :required? true) available?
                {:priority (:priority clarity)}))))
    (when (keyword? (:head view))
      (need :tracking true (contains? (:tracking facts #{}) :head) {:source (:head view)}))
    (doseq [permission (:permissions view #{})]
      (when-not (contains? (:permissions facts #{}) permission)
        (refuse! [:permissions permission] permission :permission-denied
                 {:permission permission :terminal (:terminal facts)})))
    (when-not (contains? (get facts :spaces spaces) (:space view))
      (refuse! [:space] :space :space-unsupported
               {:requested (:space view) :available (vec (sort (map str (get facts :spaces spaces))))}))
    (when (and (:layers view) (get facts :max-layers)
               (> (count (:layers view)) (:max-layers facts)))
      (refuse! [:layers] :layers :layer-budget-exceeded
               {:requested (count (:layers view)) :capacity (:max-layers facts)}))
    (if (seq @refused)
      {:status :refused :stage :sink-coverage
       :diagnostic (first @refused) :diagnostics (vec @refused)
       :effect :refuse-observation}
      (cond-> {:status :covered :terminal (:terminal facts)}
        (seq @downgraded) (assoc :downgrade (vec @downgraded))))))


;; =============================================================================
;; Tracking facts (v11:226)
;; =============================================================================


(def tracking-keys
  "The closed key set of a tracking fact."
  #{:viewer :sample-us :space :space-generation :valid? :pose :velocity
    :angular-velocity})


(def default-max-age-us
  "How old a tracking sample may be at the display time before the pose is
   stale, in microseconds: 100 ms."
  100000)


(defn- sample-time
  [sample]
  (or (u64-value (u64 (:sample-us sample))) 0))


(defn select-sample
  "The tracking sample latched for display-us (v11:226, :339).

   Among samples of this viewer, in the observation's space and of the
   calibration's space generation, the latest whose sample time is at or
   before the latch (the display time unless `:latch-us` is earlier) is the
   one latched. An invalid pose there is tracking loss; an older valid
   sample is never held in its place.

   Answers `{:status :tracked :sample s :age-us n}`, `{:status :lost}`
   (the latched sample is invalid), `{:status :stale}` (older than the
   observation's `:max-age-us`, default `default-max-age-us`) or
   `{:status :missing}` (no eligible sample). A sample after the latch is
   a late pose: it needs a new attempt and is ignored here."
  ([samples view display-us]
   (select-sample samples view display-us {}))
  ([samples view display-us {:keys [latch-us] :as _opts}]
   (let [latch (or latch-us display-us)
         generation (get-in view [:calibration :space-generation])
         eligible (filter (fn [sample]
                            (and (= (get view viewer-key) (:viewer sample))
                                 (= (:space view) (:space sample))
                                 (or (nil? generation)
                                     (= generation (:space-generation sample)))
                                 (<= (sample-time sample) latch)))
                          samples)
         latest (when (seq eligible)
                  (reduce (fn [a b] (if (>= (sample-time b) (sample-time a)) b a))
                          (first eligible) (rest eligible)))]
     (if (nil? latest)
       {:status :missing}
       (if (false? (:valid? latest))
         {:status :lost}
         (let [age (- display-us (sample-time latest))
               max-age (get-in view [:clocks :max-age-us] default-max-age-us)]
           (if (> age max-age)
             {:status :stale :sample latest :age-us age}
             {:status :tracked :sample latest :age-us age})))))))


(defn predict
  "The pose of sample at display-us: its pose advanced by its own linear
   and angular velocity over the prediction span. A sample without
   velocities holds its pose."
  [sample display-us]
  (let [{:keys [position orientation]} (:pose sample)
        seconds (/ (double (- display-us (sample-time sample))) 1000000.0)
        position' (if-let [velocity (:velocity sample)]
                    (mapv + position (map (fn [v] (* (double v) seconds)) velocity))
                    position)
        held? (not (or (:velocity sample) (:angular-velocity sample)))
        omega (:angular-velocity sample)
        angle (when omega
                (* (m/msqrt (reduce + (map (fn [w] (* (double w) (double w))) omega)))
                   seconds))
        orientation' (if (pos? (or angle 0.0))
                       (quat-mul (quat-axis-angle omega angle) orientation)
                       orientation)]
    (if held?
      (:pose sample)
      {:position (mapv (fn [x] (double x)) position')
       :orientation (quat-normalize orientation')})))


;; =============================================================================
;; The effective view
;; =============================================================================


(defn camera-frustum
  "The frustum the World's camera node gives a view that declares none: a
   perspective camera's vertical field of view split symmetrically over the
   observation's extent, or an orthographic camera's extent. nil when the
   node is not a camera."
  [node extent]
  (when (map? node)
    (let [[width height] extent
          near (:near node)
          far (:far node)]
      (case (:projection node)
        :perspective (let [half (/ (* (:vertical-fov-deg node) m/PI) 360.0)
                           top (* near (/ (m/msin half) (m/mcos half)))
                           aspect (/ (double width) (double height))]
                       {:near near :far far :top top :bottom (- top)
                        :left (- (* top aspect)) :right (* top aspect)})
        :orthographic (let [[w h] (:extent node)]
                        {:near near :far far :left (/ (- w) 2.0) :right (/ w 2.0)
                         :bottom (/ (- h) 2.0) :top (/ h 2.0)})
        nil))))


(defn projection
  "The column-major projection of a frustum, right-handed with forward -Z
   and depth in [0 1]: the clip space `dao.postgraphics.math` builds."
  [{:keys [near far left right bottom top]} kind]
  (case kind
    :perspective (let [a (/ (+ right left) (- right left))
                       b (/ (+ top bottom) (- top bottom))
                       z-range (- near far)]
                   (m/mat4 (/ (* 2.0 near) (- right left)) 0.0 0.0 0.0
                           0.0 (/ (* 2.0 near) (- top bottom)) 0.0 0.0
                           a b (/ far z-range) -1.0
                           0.0 0.0 (/ (* near far) z-range) 0.0))
    :orthographic (m/mat4 (/ 2.0 (- right left)) 0.0 0.0 0.0
                          0.0 (/ 2.0 (- top bottom)) 0.0 0.0
                          0.0 0.0 (/ 1.0 (- near far)) 0.0
                          (/ (- (+ right left)) (- right left))
                          (/ (- (+ top bottom)) (- top bottom))
                          (/ near (- near far)) 1.0)))


(defn layer-submission
  "The observation's layers in submission order: ascending `:order`, each
   carrying its submission index."
  [view]
  (vec (map-indexed (fn [i layer] (assoc layer :submission-index i))
                    (sort-by :order (:layers view [])))))


(defn layer-strata
  "The layers as hit-testing strata order them (v11:129): descending layer
   order, ties by descending submission index, so a later-submitted layer
   of equal order sits on top."
  [view]
  (vec (reverse (layer-submission view))))


(defn- refuse-view
  [view path requirement reason evidence]
  (let [source (if (map? view) (get view viewer-key ::viewer) ::viewer)
        diagnostic (profile/diagnostic :tracking source path requirement reason evidence)]
    {:status :refused :stage :tracking :diagnostic diagnostic :diagnostics [diagnostic]
     :effect :refuse-display-tick}))


(defn effective-view
  "The effective view of observation over world at display-us (v11:226,
   dao.nao.wgpu.md:339-349): what a frozen selection pins.

   tracking is the tracking ring for the observation's head reference.
   opts name the `:latch-us` (samples after it are late and need a new
   attempt). The head pose is the observation's own when `:head` is a
   pose; otherwise the latched sample's pose, advanced to the display
   time and carried through the stage-to-local calibration. Each eye is
   that pose moved by its offset, or its own pose (an additional
   observer). The pose is pinned exactly, with its sample time and the
   prediction span.

   Answers

     {:viewer v :world w :camera c :space s :space-generation g
      :pose p :sample-us [lo hi] :predicted-us [lo hi] :prediction-us [lo hi]
      :tracking :fixed | :tracked :extent [w h] :layers [layer ...]
      :views [{:id :offset-m :pose :matrix :frustum :projection}]}

   or `{:status :refused ...}` when the shape fails, the camera node is
   not in the World, or the tracked head's sample is missing, lost or
   stale."
  ([observation world tracking display-us]
   (effective-view observation world tracking display-us {}))
  ([observation world tracking display-us opts]
   (let [observation (if (profile/diagnostic? observation) observation (check observation))]
     (if (profile/diagnostic? observation)
       {:status :refused :stage (:stage observation) :diagnostic observation
        :diagnostics [observation] :effect :refuse-display-tick}
       (let [camera (get-in world [:nodes (:camera observation)])
             head (:head observation)
             tracked? (keyword? head)
             latched (when tracked? (select-sample tracking observation display-us opts))
             calibration (:calibration observation)
             head-pose (cond
                         (not tracked?) head
                         (= :tracked (:status latched)) (predict (:sample latched) display-us)
                         :else nil)
             sample-us (if (and tracked? (:sample latched))
                         (sample-time (:sample latched)) display-us)]
         (cond
           (nil? head-pose)
           (refuse-view observation [:head] :tracking
                        (keyword (str "tracking-" (name (:status latched))))
                        {:display-us display-us :age-us (:age-us latched)})

           (not (map? camera))
           (let [source (get observation world/world-key)
                 diagnostic (profile/diagnostic :semantic source [:camera] :camera
                                                :camera-unresolved
                                                {:camera (:camera observation)})]
             {:status :refused :stage :semantic :diagnostic diagnostic
              :diagnostics [diagnostic] :effect :refuse-display-tick})

           :else
           (let [head-pose (if calibration (compose (:pose calibration) head-pose) head-pose)
                 kind (:projection camera)
                 views (mapv (fn [eye]
                               (let [pose (or (:pose eye)
                                              (compose head-pose
                                                       {:position (:offset-m eye [0.0 0.0 0.0])
                                                        :orientation identity-orientation}))
                                     frustum (cond
                                               (map? (:frustum eye)) (:frustum eye)
                                               (:frustum eye) (:frustum eye)
                                               :else (camera-frustum camera (:extent observation)))]
                                 {:id (:id eye) :offset-m (:offset-m eye [0.0 0.0 0.0])
                                  :pose pose :matrix (m/mat4-invert (pose-matrix pose))
                                  :frustum frustum
                                  :projection (when (frustum? frustum)
                                                (projection frustum kind))}))
                             (:views observation))]
             {:viewer (get observation viewer-key)
              :world (get observation world/world-key)
              :camera (:camera observation)
              :space (:space observation)
              :space-generation (get-in calibration [:space-generation]
                                        (:space-generation (:sample latched)))
              :pose head-pose
              :sample-us (u64 sample-us)
              :predicted-us (u64 display-us)
              :prediction-us (u64 (- display-us sample-us))
              :tracking (if tracked? :tracked :fixed)
              :extent (:extent observation)
              :layers (layer-submission observation)
              :views views})))))))


(defn mapping-valid?
  "Whether a mapping (a ray hit, a focused node, a drag capture) made under
   view a still holds under view b: one viewer, one reference space and one
   space generation. A recenter changes the generation and invalidates old
   mappings (v11:226)."
  [a b]
  (and (= (:viewer a) (:viewer b))
       (= (:space a) (:space b))
       (= (:space-generation a) (:space-generation b))))


(defn late-sample?
  "Whether sample is a late pose for a selection latched at `latch-us`:
   its sample time is after the latch. A late pose never amends a frozen
   selection; it needs a new attempt (v11:226, :350)."
  [sample latch-us]
  (> (sample-time sample) latch-us))


(defn view-ray
  "The world-space ray through a point of view's near plane stated in
   normalized device coordinates: origin at the eye, unit direction."
  [{:keys [pose frustum]} ndc-x ndc-y]
  (let [{:keys [near left right bottom top]} frustum
        local [(+ (/ (+ left right) 2.0) (* (/ (- right left) 2.0) (double ndc-x)))
               (+ (/ (+ bottom top) 2.0) (* (/ (- top bottom) 2.0) (double ndc-y)))
               (- near)]
        direction (quat-rotate (:orientation pose) local)
        length (m/msqrt (reduce + (map (fn [c] (* (double c) (double c))) direction)))]
    {:origin (:position pose)
     :direction (mapv (fn [v] (/ (double v) length)) direction)}))
