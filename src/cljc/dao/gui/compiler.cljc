(ns dao.gui.compiler
  {:clj-kondo/config '{:linters {:unused-namespace {:exclude
                                                    [clojure.string]}}}}
  (:refer-clojure :exclude [compile])
  (:require
    #?(:cljd ["dart:math" :as math])
    [clojure.string :as str]
    [dao.gui.event.decl :as decl]
    [dao.gui.event.policy :as policy]
    [dao.gui.layout :as layout]
    [dao.gui.text :as text]
    [dao.postgraphics.math :as pg]
    [dao.postgraphics.validation :as pgv]))


(def ^:dynamic *evaluation-path* [])
(def ^:dynamic *snapshot* nil)
(def ^:dynamic *capabilities* nil)
(def ^:dynamic *current-context* nil)
(def ^:dynamic *constraints* nil)
(def ^:dynamic ^:private *theme* {})
(def ^:dynamic ^:private *memo-cache* nil)
(def ^:dynamic ^:private *memo-enabled?* false)
(def ^:dynamic ^:private *diagnostics* nil)
(def ^:dynamic ^:private *memo-reads* nil)
(def ^:private local-absolute-coords-key ::local-absolute-coords?)


(defn read-atom
  "Reads an atom's value from the current snapshot.
   Must only be called during compilation, and only on atoms that the
   runtime declared in :atoms (so it has snapshotted and is watching them)."
  [a]
  (cond
    (nil? *snapshot*)
    (throw
      (ex-info
        "read-atom called without an active snapshot (ensure you are inside compile-ui and a snapshot was provided)"
        {:atom a}))
    (not (contains? *snapshot* a))
    (throw
      (ex-info
        "read-atom called on an atom missing from the snapshot; declare it in the runtime's :atoms so it is watched"
        {:atom a, :path *evaluation-path*}))
    :else (do (when *memo-reads* (vswap! *memo-reads* conj a))
              (get *snapshot* a))))


(declare compile-node compile-box)


(declare shift-absolute-coords)


(defn- affine-profile?
  []
  (<= 6 (or (:postgraphics/version *capabilities*) 4)))


(defn- transform-ops
  [push ops]
  (into [push] (conj (vec ops) {:op/kind :transform/pop})))


(defn- require-compatible-transform!
  [ctx message]
  (when (and (not (affine-profile?)) (not (:translate-only? ctx)))
    (throw (ex-info message
                    {:diagnostic/kind :dao.gui/translate-only-violation,
                     :path *evaluation-path*,
                     :enclosing-transform (:non-translate-cause ctx)}))))


(defn overlay
  "Wraps child ops in the overlay layer, anchored at the current absolute translation."
  [child-ops]
  (when-not *current-context*
    (throw (ex-info "overlay must be called during compilation" {})))
  (let [ctx *current-context*
        constraints *constraints*]
    (require-compatible-transform! ctx
                                   "Overlay emitted under non-translation transform")
    (let [ax (if (affine-profile?) 0 (:abs-x ctx))
          ay (if (affine-profile?) 0 (:abs-y ctx))
          ;; Compile local-coordinate subtrees with abs-x/abs-y reset to 0
          ;; so absolute-screen-space ops (e.g. :clip/push-rect) emit at
          ;; the inner origin. We then reapply the outer overlay anchor
          ;; exactly once to both the immediate :flow and any nested
          ;; overlay anchors/absolute ops from those compiled-local
          ;; contributions. Raw op vectors and direct contribution maps
          ;; keep their existing absolute coordinates.
          inner-ctx (assoc ctx
                           :abs-x 0
                           :abs-y 0)
          contribution (cond (and (map? child-ops) (:flow child-ops)) child-ops
                             (and (vector? child-ops)
                                  (not-empty child-ops)
                                  (map? (first child-ops))
                                  (:op/kind (first child-ops)))
                             {:flow child-ops, :overlay []}
                             :else
                             (compile-node child-ops constraints inner-ctx))
          flow (:flow contribution)
          nested-overlay (:overlay contribution)
          ;; Selective shift: only absolute-screen-space ops move with the
          ;; anchor; transform-relative draw ops are placed by the VM's
          ;; transform stack from the :transform/push above.
          shifted-flow (shift-absolute-coords flow ax ay)
          shifted-nested-overlay (if (local-absolute-coords-key contribution)
                                   (shift-absolute-coords nested-overlay ax ay)
                                   nested-overlay)]
      {:width (:width contribution 0),
       :height (:height contribution 0),
       :flow [],
       :overlay (vec (concat [{:op/kind :transform/push,
                               :translate [ax ay],
                               :absolute? true}]
                             shifted-flow
                             [{:op/kind :transform/pop}]
                             shifted-nested-overlay))})))


(defn- fn-display-name
  "Best-effort display string for an anonymous or let-bound component fn.
   On the JVM, parses the host class repr to recover the lexical name (e.g.
   dao.foo$bar$my_comp__1234@deadbeef becomes dao.foo/my-comp). On CLJS and
   CLJD the host repr is not parseable, so falls back to the runtime-provided
   name when available, otherwise a generic placeholder.
   Prefer attaching {:name \"...\"} via metadata for stable, portable names."
  [f]
  #?(:clj (let [s (str f)
                s (str/replace s #"@[0-9a-fA-F]+$" "")
                parts (str/split s #"\$")]
            (if (>= (count parts) 2)
              (let [ns-part (first parts)
                    name-part (str/replace (last parts) #"__\d+$" "")]
                (str (str/replace ns-part "_" "-")
                     "/"
                     (str/replace name-part "_" "-")))
              s))
     :cljs (let [n (.-name f)] (if (and n (not= "" n)) n "anonymous-fn"))
     :cljd "anonymous-fn"))


(defn- resolve-child-placements
  [children-results layout-type _constraints]
  ;; A simple layout solver for :column, :row, :stack
  ;; For v1, we just do a basic translate.
  (case layout-type
    :stack
    ;; All children at 0,0. Container size is max of children.
    (let [w (reduce max 0 (map :width children-results))
          h (reduce max 0 (map :height children-results))
          placed (mapv (fn [res]
                         (assoc res
                                :x 0
                                :y 0))
                       children-results)]
      {:width w, :height h, :children placed})
    :column
    ;; Vertical stack
    (let [w (reduce max 0 (map :width children-results))
          h (reduce + 0 (map :height children-results))
          placed (second (reduce (fn [[y acc] res]
                                   [(+ y (:height res))
                                    (conj acc
                                          (assoc res
                                                 :x 0
                                                 :y y))])
                                 [0 []]
                                 children-results))]
      {:width w, :height h, :children placed})
    :row
    ;; Horizontal stack
    (let [w (reduce + 0 (map :width children-results))
          h (reduce max 0 (map :height children-results))
          placed (second (reduce (fn [[x acc] res]
                                   [(+ x (:width res))
                                    (conj acc
                                          (assoc res
                                                 :x x
                                                 :y 0))])
                                 [0 []]
                                 children-results))]
      {:width w, :height h, :children placed})
    (throw (ex-info "Unknown layout type" {:layout-type layout-type}))))


(defn- absolute-screen-space-op?
  "True for ops whose coordinates are in absolute screen space, so they
   must be shifted to track an enclosing overlay's anchor rather than
   ridden by the VM's transform stack. Currently:
   - :clip/push-rect — its :rect is screen-space by design.
   - :transform/push marked :absolute? — overlay anchors.
   Extend this predicate, not the call sites, when new screen-space ops
   appear."
  [op]
  (or (and (not (affine-profile?)) (= :clip/push-rect (:op/kind op)))
      (and (= :transform/push (:op/kind op)) (:absolute? op))))


(defn- shift-absolute-coords
  "Adds [dx dy] to every absolute-screen-space op. Transform-relative ops
   pass through unchanged so the surrounding :transform/push still places
   them."
  [ops dx dy]
  (mapv (fn [op]
          (cond (not (absolute-screen-space-op? op)) op
                (= :clip/push-rect (:op/kind op))
                (update op :rect (fn [[x y w h]] [(+ x dx) (+ y dy) w h]))
                (= :transform/push (:op/kind op))
                (update op :translate (fn [[x y]] [(+ x dx) (+ y dy)]))))
        ops))


(defn- emit-placed-children
  [placed-children]
  (let [flow (volatile! [])
        overlay (volatile! [])]
    (doseq [child placed-children]
      (let [x (:x child)
            y (:y child)
            needs-translate? (or (not= x 0) (not= y 0))
            child-flow (:flow child)
            child-overlay (:overlay child)
            [shifted-flow shifted-overlay]
            (if needs-translate?
              [(shift-absolute-coords child-flow x y)
               (if (affine-profile?)
                 (when (seq child-overlay)
                   (transform-ops {:op/kind :transform/push, :translate [x y]}
                                  child-overlay))
                 (shift-absolute-coords child-overlay x y))]
              [child-flow child-overlay])]
        (when needs-translate?
          (vswap! flow conj {:op/kind :transform/push, :translate [x y]}))
        (vswap! flow into shifted-flow)
        (when needs-translate? (vswap! flow conj {:op/kind :transform/pop}))
        (vswap! overlay into shifted-overlay)))
    {:flow @flow, :overlay @overlay}))


(defn- reject-raw-ops-in-sized-layout
  [res]
  (when (:raw-ops? res)
    (throw
      (ex-info
        "Raw op vector not allowed in size-dependent layout (row/column). Wrap in a container with explicit :width/:height."
        {:path *evaluation-path*})))
  (dissoc res :raw-ops?))


(defn- compile-children
  [children constraints ctx layout-type]
  (case layout-type
    :column (let [max-h (:max-height constraints)]
              (second
                (reduce
                  (fn [[remaining-h acc idx] child]
                    (let [child-constraints (if (= remaining-h :unbounded)
                                              constraints
                                              (assoc constraints
                                                     :max-height remaining-h))
                          res (-> (binding [*evaluation-path*
                                            (conj *evaluation-path* idx)]
                                    (compile-node child child-constraints ctx))
                                  reject-raw-ops-in-sized-layout)
                          new-remaining-h
                          (if (= remaining-h :unbounded)
                            :unbounded
                            (max 0 (- remaining-h (:height res))))]
                      [new-remaining-h (conj acc res) (inc idx)]))
                  [max-h [] 0]
                  children)))
    :row (let [max-w (:max-width constraints)]
           (second
             (reduce (fn [[remaining-w acc idx] child]
                       (let [child-constraints (if (= remaining-w :unbounded)
                                                 constraints
                                                 (assoc constraints
                                                        :max-width remaining-w))
                             res (->
                                   (binding [*evaluation-path*
                                             (conj *evaluation-path* idx)]
                                     (compile-node child child-constraints ctx))
                                   reject-raw-ops-in-sized-layout)
                             new-remaining-w
                             (if (= remaining-w :unbounded)
                               :unbounded
                               (max 0 (- remaining-w (:width res))))]
                         [new-remaining-w (conj acc res) (inc idx)]))
                     [max-w [] 0]
                     children)))
    ;; :stack or others — raw op vectors are allowed here, but strip the
    ;; internal flag so it does not leak into downstream contribution maps.
    (map-indexed (fn [idx child]
                   (-> (binding [*evaluation-path* (conj *evaluation-path* idx)]
                         (compile-node child constraints ctx))
                       (dissoc :raw-ops?)))
                 children)))


(defn- vec-of-2-numbers?
  [v]
  (and (vector? v) (= 2 (count v)) (every? number? v)))


(defn- validate-transform-attrs
  [attrs]
  (let [{:keys [translate scale rotate matrix]} attrs]
    (when (and translate (not (vec-of-2-numbers? translate)))
      (throw
        (ex-info
          "transform :translate must be a 2-element vector of numbers [x y]; dao.gui is 2D"
          {:path *evaluation-path*, :translate translate})))
    (when (and scale (not (vec-of-2-numbers? scale)))
      (throw
        (ex-info
          "transform :scale must be a 2-element vector of numbers [sx sy]; dao.gui is 2D"
          {:path *evaluation-path*, :scale scale})))
    (when (and rotate (not (number? rotate)))
      (throw (ex-info
               "transform :rotate must be a scalar (radians); dao.gui is 2D"
               {:path *evaluation-path*, :rotate rotate})))
    (when matrix
      (when (or translate scale rotate)
        (throw
          (ex-info
            "transform :matrix cannot be combined with :translate, :scale, or :rotate; pre-multiply into the matrix instead"
            {:path *evaluation-path*,
             :conflicts (cond-> []
                          translate (conj :translate)
                          scale (conj :scale)
                          rotate (conj :rotate))})))
      (when-not (= 9 (count matrix))
        (throw
          (ex-info
            "transform :matrix must be a 9-element 3x3 affine matrix; dao.gui is 2D"
            {:path *evaluation-path*, :matrix-count (count matrix)})))
      (when-not (every? number? matrix)
        (throw (ex-info "transform :matrix entries must all be numbers"
                        {:path *evaluation-path*, :matrix matrix})))
      (let [[_ _ _ _ _ _ m20 m21 m22] matrix]
        (when (or (not= 0.0 (double m20))
                  (not= 0.0 (double m21))
                  (not= 1.0 (double m22)))
          (throw
            (ex-info
              "transform :matrix must be an affine 2D matrix (m20=0, m21=0, m22=1); dao.gui is 2D"
              {:path *evaluation-path*, :matrix matrix})))))))


(defn- transform-bounds
  [w h attrs]
  (let [{:keys [translate scale rotate matrix]} attrs
        points [[0 0] [w 0] [0 h] [w h]]
        ;; 1. Compute transformed points
        t-points (cond matrix
                       (let [[m00 m01 m02 m10 m11 m12 m20 m21 m22] matrix]
                         (map (fn [[x y]]
                                (let [w' (+ (* x (or m20 0))
                                            (* y (or m21 0))
                                            (or m22 1))
                                      x' (/ (+ (* x m00) (* y m01) m02) w')
                                      y' (/ (+ (* x m10) (* y m11) m12) w')]
                                  [x' y']))
                              points))
                       :else (let [sx (if scale (first scale) 1)
                                   sy (if scale (second scale) 1)
                                   r (or rotate 0)
                                   c #?(:clj (java.lang.Math/cos r)
                                        :cljs (.cos js/Math r)
                                        :cljd (math/cos r))
                                   s #?(:clj (java.lang.Math/sin r)
                                        :cljs (.sin js/Math r)
                                        :cljd (math/sin r))
                                   [tx ty] (or translate [0 0])]
                               (map (fn [[x y]]
                                      (let [x (* x sx)
                                            y (* y sy)
                                            x' (- (* x c) (* y s))
                                            y' (+ (* x s) (* y c))]
                                        [(+ x' tx) (+ y' ty)]))
                                    points)))
        ;; 2. The layout size must represent the "occupied slot" from the
        ;; origin. If content moves left (min-x < 0), we must account for
        ;; that span. If content moves right (max-x > w), we must account
        ;; for that expansion.
        max-x (reduce max (map first t-points))
        min-x (reduce min (map first t-points))
        max-y (reduce max (map second t-points))
        min-y (reduce min (map second t-points))]
    {:width (max 0 (- (max max-x 0) (min min-x 0))),
     :height (max 0 (- (max max-y 0) (min min-y 0)))}))


(def ^:private event-attrs
  {:on-tap :tap, :on-wheel :wheel, :on-hover :pointer, :on-key :keyboard,
   :on-text :text})


(defn- interaction-error!
  [reason data]
  (throw (ex-info "Invalid GUI interaction"
                  (assoc data :reason reason :path *evaluation-path*))))


(defn- canonical-recognizer
  [recognizer]
  (let [{:keys [config arena]} recognizer]
    (when-not (and (map? recognizer)
                   (every? #{:recognizer/id :gesture/kind :machine :config :arena}
                           (keys recognizer))
                   (or (not (contains? recognizer :config)) (map? config))
                   (or (not (contains? recognizer :arena))
                       (and (map? arena)
                            (every? #{:priority :mode :coexistence/group}
                                    (keys arena)))))
      (interaction-error! :malformed-declaration {:recognizer recognizer}))
    (let [contacts (:contacts config)
          default-contact-loss (if (= :dao.gui.event/transform (:machine recognizer))
                                 :degrade
                                 :end)
          canonical (assoc recognizer
                           :config (cond-> (merge {:join-after-accept false,
                                                   :contact-loss default-contact-loss} config)
                                     (integer? contacts)
                                     (assoc :contacts {:min contacts, :max contacts}))
                           :arena (merge {:priority 0, :mode :exclusive,
                                          :coexistence/group nil} arena))]
      (when-let [reason (decl/validate-declaration canonical)]
        (interaction-error! reason {:recognizer recognizer}))
      canonical)))


(def ^:private semantic-attrs
  #{:a11y/role :a11y/label :a11y/value :a11y/states :a11y/actions
    :focus/order :focus/scope})


(defn- interaction
  [tag attrs]
  (let [scroll? (= :gui/scroll tag)
        node-id (get attrs :node-id (when scroll? (:gui/id attrs)))
        gestures (:gui/gestures attrs [])
        events (into #{} (keep (fn [[attr kind]]
                                 (when (some? (get attrs attr)) kind)))
                     event-attrs)
        touch-action (:gui/touch-action attrs :auto)
        semantics (select-keys attrs semantic-attrs)
        states (:a11y/states semantics)
        actions (:a11y/actions semantics)
        _ (when-not (or (nil? states) (set? states))
            (interaction-error! :invalid-a11y-states {:node-id node-id :a11y/states states}))
        _ (when-not (or (nil? actions) (set? actions))
            (interaction-error! :invalid-a11y-actions {:node-id node-id :a11y/actions actions}))
        order (:focus/order semantics)
        focusable? (or (:gui/focusable attrs) (contains? states :focusable))
        axis (:axis attrs :y)]
    (when-not (vector? gestures)
      (interaction-error! :invalid-gestures {:node-id node-id}))
    (when-not (policy/valid-authored-policy? touch-action)
      (interaction-error! :invalid-touch-action {:node-id node-id}))
    (when (and (contains? semantics :focus/order)
               (not (and (integer? order)
                         (<= -9007199254740991 order 9007199254740991))))
      (interaction-error! :invalid-focus-order {:node-id node-id :focus/order order}))
    (when (or scroll? (seq gestures) (seq events) focusable? (seq semantics)
              (contains? attrs :gui/touch-action))
      (when (nil? node-id)
        (interaction-error! :missing-node-id {}))
      (when (and focusable? (not (or (keyword? node-id) (string? node-id))))
        (interaction-error! :invalid-node-id {:node-id node-id}))
      (let [arena {:mode :cooperative, :coexistence/group [node-id :scroll]}
            recognizers (mapv canonical-recognizer
                              (cond-> gestures
                                (contains? events :tap)
                                (conj {:recognizer/id [node-id :tap],
                                       :gesture/kind :tap, :machine :dao.gui.event/tap,
                                       :config {:count 1, :contacts 1}})
                                scroll?
                                (conj {:recognizer/id [node-id :pan],
                                       :gesture/kind :pan, :machine :dao.gui.event/pan,
                                       :config {:axis axis, :contacts 1}, :arena arena}
                                      {:recognizer/id [node-id :fling],
                                       :gesture/kind :fling, :machine :dao.gui.event/fling,
                                       :config {:contacts 1}, :arena arena})))
            ids (map :recognizer/id recognizers)]
        (when-not (= (count ids) (count (set ids)))
          (interaction-error! :duplicate-recognizer {:node-id node-id}))
        (cond-> (assoc semantics :node-id node-id,
                       :recognizers recognizers,
                       :touch-action (if (and scroll? (not (contains? attrs :gui/touch-action)))
                                       :none touch-action),
                       :interactive-events (cond-> (into (cond-> events scroll? (conj :wheel))
                                                         (map :gesture/kind) recognizers)
                                             focusable? (conj :focus)
                                             (contains? attrs :gui/touch-action)
                                             (conj :touch-policy)))
          focusable? (update :a11y/states (fnil conj #{}) :focusable)
          (and (not scroll?) (contains? events :wheel))
          (assoc :scroll/can-scroll #{:up :down :left :right}))))))


(defn- add-region
  [{:keys [width height], :as contribution} ctx metadata]
  (if (and metadata (pos? width) (pos? height))
    (update contribution :flow
            #(into [{:op/kind :meta/region,
                     ::authored-region? true,
                     :rect [0 0 width height],
                     :op/meta (assoc metadata :interaction/path (:interaction/path ctx))}]
                   %))
    contribution))


(def ^:private layout-only-attrs
  "Keys consumed by the compiler for layout/constraint reasons; never emitted
   into the frame program, regardless of which primitive carries them."
  (into semantic-attrs
        #{:min-width :min-height :max-width :max-height :padding :aspect-ratio
          :flex :alignment :z-index :gui/memo-key :gui/cache-layer? :node-id :gui/id :gui/gestures :gui/touch-action
          :gui/style :gui/theme :gui/focusable :on-tap :on-wheel :on-hover :on-key :on-text}))


(defn- op-attrs
  "Strips compiler-private keys (layout-only + per-op consumed keys) from
   attrs so the residue can be merged onto an emitted op without leaking."
  [attrs & consumed]
  (apply dissoc attrs (concat layout-only-attrs consumed)))


(defn- check-non-negative-dim!
  [tag k v]
  (when-not (and (number? v) (>= v 0))
    (throw (ex-info (str tag " " k " must be a non-negative number")
                    {:path *evaluation-path*, k v}))))


(defn- node-attrs
  [node]
  (if (and (vector? node) (map? (second node))) (second node) {}))


(defn- layout-child
  [child index constraints ctx]
  (binding [*evaluation-path* (conj *evaluation-path* index)]
    (compile-node child constraints ctx)))


(defn- tight
  [box axis value]
  (if (= axis :width)
    (assoc box :min-width value :max-width value)
    (assoc box :min-height value :max-height value)))


(defn- place
  [child x y]
  (assoc child :x x :y y))


(defn- flex-layout
  [tag attrs children box ctx]
  (let [row? (not= tag :gui/column)
        wrap? (= tag :gui/wrap)
        [main cross limit] (if row? [:width :height :max-width]
                               [:height :width :max-height])
        child-box (assoc (layout/loose box) ::box-layout? true)
        gap (:gap attrs 0)
        available (get box limit)
        measurement-box (assoc child-box limit :unbounded)
        measured (mapv #(reject-raw-ops-in-sized-layout
                          (layout-child %1 %2 measurement-box ctx))
                       children (range))
        flexes (mapv #(get (node-attrs %) :flex {}) children)
        bases (mapv #(get %2 :basis (main %1)) measured flexes)
        lines (if (and wrap? (number? available))
                (first (reduce (fn [[lines used] i]
                                 (let [basis (bases i)
                                       next (+ used gap basis)]
                                   (if (and (seq lines) (<= next available))
                                     [(update lines (dec (count lines)) conj i) next]
                                     [(conj lines [i]) basis])))
                               [[] 0] (range (count measured))))
                [(vec (range (count measured)))])
        used (fn [sizes] (+ (reduce + 0 sizes) (* gap (max 0 (dec (count sizes))))))
        main-size (layout/size box attrs main
                               (if (and (number? available)
                                        (or (some #(pos? (:grow % 0)) flexes)
                                            (not= :start (:main-align attrs :start))))
                                 available
                                 (reduce max 0 (map #(used (map bases %)) lines))))
        children (vec children)
        cross-align (:cross-align attrs :start)
        [cross-size placed]
        (reduce (fn [[cross-origin placed] line]
                  (let [sizes (layout/flex-sizes (mapv bases line) (mapv flexes line)
                                                 (max 0 (- main-size (* gap (max 0 (dec (count line)))))))
                        results (mapv (fn [i extent]
                                        (let [child (measured i)]
                                          (if (= extent (main child)) child
                                              (layout-child (children i) i (tight child-box main extent) ctx))))
                                      line sizes)
                        baseline #(get % :baseline (cross %))
                        ascent (reduce max 0 (map baseline results))
                        natural-cross (if (= cross-align :baseline)
                                        (+ ascent (reduce max 0 (map #(- (cross %) (baseline %)) results)))
                                        (reduce max 0 (map cross results)))
                        line-cross (if wrap? natural-cross
                                       (layout/size box attrs cross natural-cross))
                        [start extra-gap] (layout/alignment (:main-align attrs)
                                                            (max 0 (- main-size (used sizes)))
                                                            (count line))
                        [_ placed]
                        (reduce (fn [[origin placed] [i extent child]]
                                  (let [child (if (and (= cross-align :stretch)
                                                       (not= line-cross (cross child)))
                                                (layout-child (children i) i
                                                              (tight (tight child-box main extent)
                                                                     cross line-cross) ctx)
                                                child)
                                        offset (if (= cross-align :baseline)
                                                 (- ascent (baseline child))
                                                 (first (layout/alignment cross-align
                                                                          (- line-cross (cross child)) 1)))
                                        cross-pos (+ cross-origin offset)]
                                    [(+ origin extent gap extra-gap)
                                     (conj placed (if row? (place child origin cross-pos)
                                                      (place child cross-pos origin)))]))
                                [start placed] (map vector line sizes results))]
                    [(+ cross-origin line-cross gap) placed]))
                [0 []] lines)]
    (assoc (emit-placed-children placed)
           main main-size cross (layout/size box attrs cross (max 0 (- cross-size gap))))))


(defn- stack-layout
  [attrs children box ctx]
  (let [results (mapv #(layout-child %1 %2 (assoc (layout/loose box) ::box-layout? true) ctx) children (range))
        w (layout/size box attrs :width (reduce max 0 (map :width results)))
        h (layout/size box attrs :height (reduce max 0 (map :height results)))
        alignments {:top-left [0 0], :top-center [0.5 0], :top-right [1 0],
                    :center-left [0 0.5], :center [0.5 0.5], :center-right [1 0.5],
                    :bottom-left [0 1], :bottom-center [0.5 1], :bottom-right [1 1]}
        placed (map (fn [node child]
                      (let [a (get (node-attrs node) :alignment (:alignment attrs :top-left))
                            [x y] (get alignments a a)]
                        (place child (* x (- w (:width child))) (* y (- h (:height child))))))
                    children results)]
    (assoc (emit-placed-children
             (map second
                  (sort-by first
                           (map-indexed (fn [i [node child]]
                                          [[(get (node-attrs node) :z-index 0) i] child])
                                        (map vector children placed)))))
           :width w :height h)))


(defn- grid-layout
  [attrs children box ctx]
  (let [columns (:columns attrs [:auto])
        n (count columns)
        _ (when (zero? n) (throw (ex-info "Grid requires a column" {})))
        children (vec children)
        rows (vec (take (max (count (:rows attrs)) (quot (+ (count children) (dec n)) n))
                        (concat (:rows attrs) (repeat :auto))))
        gap (:gap attrs 0)
        child-box (assoc (layout/loose box) ::box-layout? true)
        intrinsic (fn [results axis count index]
                    (reduce-kv (fn [sizes i child] (update sizes (index i) max (axis child)))
                               (vec (repeat count 0)) results))
        col #(mod % n)
        row #(quot % n)
        measured (mapv #(layout-child %1 %2 child-box ctx) children (range))
        widths (layout/tracks columns (intrinsic measured :width n col) (:max-width box) gap)
        measured (mapv (fn [i child]
                         (let [width (widths (col i))]
                           (if (= width (:width child)) child
                               (layout-child (children i) i (tight child-box :width width) ctx))))
                       (range (count children)) measured)
        heights (layout/tracks rows (intrinsic measured :height (count rows) row)
                               (:max-height box) gap)
        xs (vec (reductions + 0 (map #(+ % gap) widths)))
        ys (vec (reductions + 0 (map #(+ % gap) heights)))
        placed (map-indexed
                 (fn [i child]
                   (let [height (heights (row i))
                         child (if (= height (:height child)) child
                                   (layout-child (children i) i
                                                 (tight (tight child-box :width (widths (col i)))
                                                        :height height) ctx))]
                     (place child (xs (col i)) (ys (row i)))))
                 measured)]
    (assoc (emit-placed-children placed)
           :width (layout/size box attrs :width (max 0 (- (peek xs) gap)))
           :height (layout/size box attrs :height (max 0 (- (peek ys) gap))))))


(defn- virtual-layout
  [attrs box ctx]
  (let [{:keys [item-count item-extent render-item viewport-offset overscan]
         :or {item-count 0 viewport-offset 0 overscan 2}} attrs
        _ (when-not (and (nat-int? item-count) (nat-int? overscan)
                         (number? viewport-offset) (fn? render-item))
            (throw (ex-info "Invalid virtual list attributes" {})))
        [vw vh] (:viewport-size *capabilities* [0 0])
        w (layout/size box attrs :width (if (number? (:max-width box)) (:max-width box) vw))
        h (layout/size box attrs :height (if (number? (:max-height box)) (:max-height box) vh))
        _ (require-compatible-transform! ctx "Virtual viewport under non-translation transform")
        offset (max 0 viewport-offset)
        {:keys [position start indices]} (layout/window item-count item-extent offset h overscan)
        children (mapv (fn [i]
                         (let [row-box (assoc (layout/loose box) ::box-layout? true
                                              :max-width w :max-height :unbounded)]
                           (layout-child (render-item i) i
                                         (if (fn? item-extent) row-box
                                             (tight row-box :height item-extent))
                                         ctx)))
                       indices)
        extents (mapv (fn [i child]
                        (if (fn? item-extent) (:height child)
                            (- (position (inc i)) (position i))))
                      indices children)
        prefix (vec (reductions + 0 extents))
        anchor (if (seq indices) (prefix (- start (first indices))) 0)
        origin (- (position start) offset anchor)
        emitted (emit-placed-children (map-indexed #(place %2 0 (+ origin (prefix %1))) children))
        [x y] (if (affine-profile?) [0 0] [(:abs-x ctx) (:abs-y ctx)])]
    (assoc emitted :width w :height h
           :content-height (+ (position item-count) (peek prefix)
                              (- (reduce + 0 (map #(- (position (inc %)) (position %)) indices))))
           :flow (if (and (pos? w) (pos? h))
                   (into [{:op/kind :clip/push-rect, :rect [x y w h]}]
                         (conj (:flow emitted) {:op/kind :clip/pop}))
                   (:flow emitted)))))


(defn- editor?
  [tag]
  (contains? #{:gui/text-area :gui/text-input} tag))


(defn- token
  [category value]
  (if (keyword? value) (get-in *theme* [category value]) value))


(defn- styled
  [tag {:keys [width height] :as result} {:keys [gui/style]}]
  (if (and (affine-profile?) style (pos? width) (pos? height))
    (let [{:keys [fill stroke stroke-width radius elevation blur blend]} style
          fill (token :palette fill)
          stroke (token :palette stroke)
          radius (or (token :radii radius) 0)
          radii (if (number? radius) (vec (repeat 4 radius)) radius)
          bounds {:rect [0 0 width height] :radii radii}
          shadow (when-let [shadow (token :elevation elevation)]
                   (update shadow :color (partial token :palette)))
          blur (if (number? blur) {:radius blur} blur)
          decoration
          (cond-> []
            (:color shadow) (conj (merge {:op/kind :draw/box-shadow :offset [0 0]
                                          :spread 0 :blur-radius 0}
                                         shadow bounds))
            (pos? (or (:radius blur) 0)) (conj (merge blur bounds {:op/kind :backdrop/blur}))
            (or fill stroke)
            (into (cond-> []
                    blend (conj {:op/kind :state/blend-2d :mode blend})
                    true (conj (merge bounds
                                      (cond-> {:op/kind :draw/rrect}
                                        fill (assoc :fill fill)
                                        stroke (assoc :stroke stroke)
                                        stroke-width (assoc :stroke-width stroke-width))))
                    blend (conj {:op/kind :state/blend-2d :mode :source-over}))))]
      (assoc result :flow (if (and (= :rect tag) (or fill stroke))
                            decoration
                            (into decoration (:flow result)))))
    result))


(defn- range-rects
  [shape [a b]]
  (keep (fn [{[start end] :range :keys [width height y carets]}]
          (let [lo (max (min a b) start)
                hi (min (max a b) end)
                x-at (fn [offset]
                       (or (get carets offset)
                           (when (= offset end) width)
                           (first (text/caret-rect shape offset))))]
            (when (< lo hi)
              (let [x1 (x-at lo) x2 (x-at hi)]
                (when (and (some? x1) (some? x2) (pos? height))
                  (let [width (abs (- x2 x1))]
                    (when (pos? width)
                      [(min x1 x2) y width height])))))))
        (:lines shape)))


(defn- shaped-text
  [tag attrs constraints]
  (let [editor? (editor? tag)
        id (:gui/id attrs)
        _ (when (and editor? (nil? id))
            (throw (ex-info "Text editor requires :gui/id" {:tag tag})))
        shaper (:shape-text *capabilities*)
        _ (when-not shaper
            (throw (ex-info "shape-text capability missing" {:tag tag})))
        state (when editor?
                (when *memo-reads* (vswap! *memo-reads* conj [:gui/state id]))
                (merge (text/editor-state (:value attrs ""))
                       (get-in *snapshot* [:gui/state id]) (:gui/state attrs)))
        {:keys [value selection composition]} (when editor? (text/display state))
        typography (merge {:font-size 14}
                          (token :typography (get-in attrs [:gui/style :typography]))
                          (select-keys attrs [:font-family :font-size :weight :italic? :color :underline?]))
        resolve-color (fn [style]
                        (if-let [color (token :palette (:color style))]
                          (assoc style :color color)
                          (dissoc style :color)))
        spans (mapv #(resolve-color (merge typography %))
                    (if editor? [{:text value}] (:spans attrs [])))
        offsets (reductions + 0 (map #(count (text/scalars (:text %))) spans))
        span-ranges (map #(assoc %1 :range [%2 %3]) spans offsets (rest offsets))
        padding (or (token :spacing (get-in attrs [:gui/style :padding])) 0)
        [top right bottom left] (if (number? padding) (repeat 4 padding) padding)
        horizontal (+ left right)
        vertical (+ top bottom)
        limit (:max-width (layout/box constraints attrs))
        wrap? (if editor? (get attrs :wrap? (or (= :gui/text-area tag) (:multiline? attrs))) (get attrs :wrap? true))
        shape (shaper {:spans spans
                       :max-width (if (and wrap? (number? limit))
                                    (max 0 (- limit horizontal)) :unbounded)
                       :wrap? wrap?})
        w (layout/size constraints attrs :width (+ (:width shape) horizontal))
        h (layout/size constraints attrs :height (+ (:height shape) vertical))
        [sx sy] (:scroll-offset state [0 0])
        origin [(- left sx) (- top sy)]
        focused? (and editor? (or (:focused? attrs) (:focused? state)))
        caret (when focused? (text/caret-rect shape (second selection)))
        color (:color (resolve-color typography) [0 0 0 1])
        draw (fn [rect fill] {:op/kind :draw/fill-rect :rect rect :color fill})
        ops (vec (concat
                   (when (and focused? selection)
                     (map #(draw % (or (token :palette :selection) [0.25 0.5 1 0.35]))
                          (range-rects shape selection)))
                   (if (affine-profile?)
                     (map #(assoc % :op/kind :draw/glyph-run) (:glyph-runs shape))
                     [{:op/kind :draw/text :text (apply str (map :text spans))
                       :position [0 0] :font-size (:font-size typography) :color color}])
                   (for [{:keys [underline? range color]} span-ranges
                         :when underline?
                         [x y width _] (range-rects shape range)]
                     (draw [x y width 1] (or color [0 0 0 1])))
                   (when composition
                     (for [[x y width _] (range-rects shape composition)]
                       (draw [x y width 1] color)))
                   (when caret [(draw caret color)])))
        ops (if (= [0 0] origin) ops
                (transform-ops {:op/kind :transform/push :translate origin} ops))]
    {:width w :height h :overlay []
     :text-geometry {:shape (dissoc shape :glyph-runs) :origin origin
                     :caret (when caret
                              (let [[x y cw ch] caret]
                                [(+ x (first origin)) (+ y (second origin)) cw ch]))}
     :flow (if (and editor? (pos? w) (pos? h))
             (into [{:op/kind :clip/push-rect :rect [0 0 w h]}]
                   (conj ops {:op/kind :clip/pop}))
             ops)}))


(defn- surface-box
  [tag attrs constraints]
  (doseq [axis [:width :height]
          :when (contains? attrs axis)]
    (check-non-negative-dim! tag axis (get attrs axis)))
  (let [size (fn [axis]
               (layout/size constraints attrs axis 0))]
    {:width (size :width), :height (size :height), :flow [], :overlay []}))


(defn- viewport-3d
  [attrs children constraints ctx]
  (let [{:keys [width height] :as box} (surface-box :gui/viewport-3d attrs constraints)
        ops (:ops attrs [])
        camera (last (filter #(= :camera3d/set (:op/kind %)) ops))]
    (when-not (:translate-only? ctx)
      (throw (ex-info "A 3D viewport requires translation-only ancestry" {:path *evaluation-path*})))
    (if (and (pos? width) (pos? height))
      (let [content (compile-node (into [:stack] children)
                                  (dissoc (layout/loose constraints) ::box-layout?)
                                  (assoc ctx :world-camera camera :world-size [width height]))]
        (assoc box
               :flow (into [{:op/kind :viewport/push, :rect [0 0 width height]}
                            {::viewport-ops (or ops [])}]
                           (conj (:flow content) {:op/kind :viewport/pop}))
               :overlay (:overlay content)))
      box)))


(defn- world-anchor
  [attrs children constraints ctx]
  (let [point (:point attrs)
        camera (or (:world-camera ctx) (:camera3d *capabilities*))
        [width height] (or (:world-size ctx) (:viewport-size *capabilities*))
        empty-box {:width 0 :height 0 :flow [] :overlay []}]
    (when-not (and camera (number? width) (pos? width) (number? height) (pos? height))
      (throw (ex-info "A world anchor requires an active camera and viewport" {:path *evaluation-path*})))
    (when-not (and (vector? point) (= 3 (count point)) (every? number? point))
      (throw (ex-info "A world anchor requires a 3D point" {:path *evaluation-path*})))
    (let [[x y z w :as clip] (pg/clip-coords (pg/build-camera camera width height) point)]
      (if (and (> w pgv/EPSILON) (<= (- w) x w) (<= (- w) y w) (<= 0 z w))
        (let [{:keys [screen-x screen-y]} (pg/clip->screen clip width height)
              ax (+ screen-x (if (affine-profile?) 0 (:abs-x ctx)))
              ay (+ (- height screen-y) (if (affine-profile?) 0 (:abs-y ctx)))
              content (compile-node (into [:stack] children)
                                    (dissoc (layout/loose constraints) ::box-layout?)
                                    (assoc ctx :abs-x 0 :abs-y 0))]
          (assoc empty-box :overlay
                 (transform-ops {:op/kind :transform/push :translate [ax ay] :absolute? true}
                                (shift-absolute-coords (into (:flow content) (:overlay content))
                                                       ax ay))))
        empty-box))))


(defn- intersect-rect
  [[x y w h] [cx cy cw ch]]
  (let [left (max x cx)
        bottom (max y cy)]
    [left bottom (- (min (+ x w) (+ cx cw)) left)
     (- (min (+ y h) (+ cy ch)) bottom)]))


(defn- texture-regions
  [ops quad width height]
  (let [[a b c d] quad
        world-point (fn [[x y]]
                      (let [u (/ x (double width))
                            v (/ y (double height))]
                        (mapv (fn [a b c d]
                                (+ (* (- 1 u) (- 1 v) a) (* u (- 1 v) b)
                                   (* u v c) (* (- 1 u) v d)))
                              a b c d)))]
    (:regions
      (reduce (fn [{:keys [models clips] :as acc} op]
                (case (:op/kind op)
                  :transform/push (update acc :models conj
                                          (pg/mat4-mul (peek models) (pg/op->mat4 op)))
                  :transform/pop (update acc :models pop)
                  :clip/push-rect
                  (let [rect (cond->> (:rect op)
                               (affine-profile?)
                               (pg/transformed-rect (pg/matrix4->affine (peek models)))
                               (peek clips) (intersect-rect (peek clips)))]
                    (update acc :clips conj rect))
                  :clip/pop (update acc :clips pop)
                  :meta/region
                  (if-let [[x y w h :as rect] (:rect op)]
                    (let [matrix (pg/matrix4->affine (peek models))
                          bounds (when (peek clips) (pg/transformed-rect matrix rect))
                          [l b cw ch :as visible] (when bounds (intersect-rect bounds (peek clips)))
                          corners (if (and visible (not= bounds visible))
                                    [[l b] [(+ l cw) b] [(+ l cw) (+ b ch)] [l (+ b ch)]]
                                    (mapv #(pg/transform-point matrix %)
                                          [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]]))]
                      (if (or (nil? visible) (and (pos? cw) (pos? ch)))
                        (update acc :regions conj
                                (assoc (dissoc op :rect)
                                       :region/space :world-3d
                                       :local-size {:width w :height h}
                                       :quad3d (mapv world-point corners)))
                        acc))
                    acc)
                  acc))
              {:models [(pg/identity-mat4)] :clips [] :regions []}
              ops))))


(defn- diegetic-3d
  [attrs children constraints ctx metadata]
  (let [{:keys [width height] :as box} (surface-box :gui/diegetic-3d attrs constraints)
        {:keys [target/id quad3d]} attrs]
    (when-not (and (keyword? id) (vector? quad3d) (= 4 (count quad3d))
                   (every? #(and (vector? %) (= 3 (count %)) (every? number? %)) quad3d))
      (throw (ex-info "A diegetic surface requires a keyword target ID and four 3D corners"
                      {:path *evaluation-path*})))
    (if (and (pos? width) (pos? height))
      (let [content (compile-node (into [:stack] children)
                                  (-> {} (tight :width width) (tight :height height))
                                  (assoc ctx :abs-x 0 :abs-y 0 :translate-only? true))
            ops (into (:flow content) (:overlay content))
            pixel-size (fn [size]
                         (let [floor (pg/mfloor size)]
                           (if (< floor size) (inc floor) floor)))
            target {:op/kind :target/push :target/id id
                    :target/width (pixel-size width) :target/height (pixel-size height)}
            regions (texture-regions ops quad3d width height)
            surface-region {:op/kind :meta/region, ::authored-region? true,
                            :region/space :world-3d, :quad3d quad3d,
                            :local-size {:width width :height height},
                            :op/meta (assoc (or metadata {:node-id id}) :target/id id
                                            :interaction/path (:interaction/path ctx))}
            pass (into [target] (remove #(= :meta/region (:op/kind %)) ops))]
        ;; Targets inherit the active model and clip stacks. Render the
        ;; texture before flow so the layout around the mesh cannot move or
        ;; clip its texture contents.
        (assoc box :flow
               (into [{::offscreen-pass (conj pass {:op/kind :target/pop})}]
                     (cond->> regions
                       (or metadata (empty? regions)) (cons surface-region)))))
      box)))


(defn- foreign-surface
  [attrs children constraints ctx]
  (let [{:keys [width height] :as box} (surface-box :gui/foreign-surface attrs constraints)
        id (:foreign/id attrs)
        mode (or (:mode attrs) :external-texture)
        rect [0 0 width height]
        _ (when-not (and (some? id) (#{:external-texture :platform-view} mode))
            (throw (ex-info "Invalid foreign surface ID or composition mode"
                            {:foreign/id id :mode mode :path *evaluation-path*})))
        content (compile-node (into [:stack] children)
                              (dissoc (layout/loose constraints) ::box-layout?) ctx)]
    (assoc box :flow
           (cond->> (:flow content)
             (and (= mode :external-texture) (pos? width) (pos? height))
             (into [{:op/kind :draw/image :rect rect :image/source [:external id]}]))
           :overlay (:overlay content))))


(defn- handle-primitive
  [tag attrs children constraints ctx metadata]
  (let [abs-x (:abs-x ctx)
        abs-y (:abs-y ctx)]
    (case tag
      :gui/viewport-3d (viewport-3d attrs children constraints ctx)
      :gui/world-anchor (world-anchor attrs children constraints ctx)
      :gui/diegetic-3d (diegetic-3d attrs children constraints ctx metadata)
      :gui/foreign-surface (foreign-surface attrs children constraints ctx)
      (:gui/row :gui/column :gui/wrap)
      (flex-layout tag attrs children (layout/box constraints attrs) ctx)
      :gui/grid (grid-layout attrs children (layout/box constraints attrs) ctx)
      :gui/stack (stack-layout attrs children (layout/box constraints attrs) ctx)
      (:gui/list :gui/table) (virtual-layout attrs (layout/box constraints attrs) ctx)
      (:gui/rich-text :gui/text-area :gui/text-input) (shaped-text tag attrs constraints)
      (:column :row :stack :gui/button)
      (let [layout-tag (if (= :gui/button tag) :stack tag)
            _ (when (= :gui/button tag)
                (doseq [dimension [:width :height]
                        :when (some? (get attrs dimension))]
                  (check-non-negative-dim! tag dimension (get attrs dimension))))
            child-results (compile-children children constraints ctx layout-tag)
            layout (resolve-child-placements child-results layout-tag constraints)
            emitted (emit-placed-children (:children layout))]
        (assoc emitted
               :width (layout/size (if (::box-layout? constraints) constraints {})
                                   attrs :width (:width layout))
               :height (layout/size (if (::box-layout? constraints) constraints {})
                                    attrs :height (:height layout))))
      :text (let [measure-text (:measure-text *capabilities*)
                  _ (when-not measure-text
                      (throw (ex-info "measure-text capability missing"
                                      {:path *evaluation-path*})))
                  value (:value attrs "")
                  font-size (:font-size attrs 14)
                  font-family (:font-family attrs)
                  max-w (if (= (:max-width constraints) :unbounded)
                          10000
                          (:max-width constraints))
                  max-h (if (= (:max-height constraints) :unbounded)
                          10000
                          (:max-height constraints))
                  measured (measure-text {:text/value value,
                                          :text/font-size font-size,
                                          :text/font-family (or font-family
                                                                "sans-serif"),
                                          :max-width max-w,
                                          :max-height max-h})]
              {:width (if (::box-layout? constraints)
                        (layout/size constraints {} :width (:width measured)) (:width measured)),
               :height (if (::box-layout? constraints)
                         (layout/size constraints {} :height (:height measured)) (:height measured)),
               :baseline (:baseline measured 0),
               :flow [(merge {:op/kind :draw/text,
                              :text value,
                              :position [0 0],
                              :font-size font-size}
                             (op-attrs attrs :value :font-size))],
               :overlay []})
      :rect (let [w (:width attrs 0)
                  h (:height attrs 0)
                  _ (check-non-negative-dim! :rect :width w)
                  _ (check-non-negative-dim! :rect :height h)
                  w (if (::box-layout? constraints) (layout/size constraints {} :width w) w)
                  h (if (::box-layout? constraints) (layout/size constraints {} :height h) h)]
              {:width w,
               :height h,
               :flow [(merge {:op/kind :draw/fill-rect, :rect [0 0 w h]}
                             (op-attrs attrs :width :height))],
               :overlay []})
      :image (let [w (:width attrs)
                   h (:height attrs)]
               (when (or (nil? w) (nil? h))
                 (throw (ex-info
                          "Images in v1 must carry explicit width and height"
                          {:path *evaluation-path*, :attrs attrs})))
               (when-not (contains? attrs :image/source)
                 (throw (ex-info ":image must carry an :image/source key"
                                 {:path *evaluation-path*, :attrs attrs})))
               (check-non-negative-dim! :image :width w)
               (check-non-negative-dim! :image :height h)
               (let [w (if (::box-layout? constraints) (layout/size constraints {} :width w) w)
                     h (if (::box-layout? constraints) (layout/size constraints {} :height h) h)]
                 {:width w,
                  :height h,
                  :flow [(merge {:op/kind :draw/image, :rect [0 0 w h]}
                                (op-attrs attrs :width :height))],
                  :overlay []}))
      (:clip :gui/scroll)
      (let [w (:width attrs 0)
            h (:height attrs 0)]
        (check-non-negative-dim! :clip :width w)
        (check-non-negative-dim! :clip :height h)
        (require-compatible-transform! ctx "Clip emitted under non-translation transform")
        (let [scroll? (= :gui/scroll tag)
              offset (get attrs :offset [0 0])
              _ (when (and scroll? (not (vec-of-2-numbers? offset)))
                  (interaction-error! :invalid-scroll-offset {:offset offset}))
              [ox oy] (if scroll? offset [0 0])
              axis (:axis attrs :y)
              child-ctx (assoc ctx :abs-x (- abs-x ox) :abs-y (- abs-y oy))
              clip-constraints (assoc (layout/loose constraints)
                                      :max-width (if (and scroll? (#{:x :free} axis))
                                                   :unbounded w)
                                      :max-height (if (and scroll? (#{:y :free} axis))
                                                    :unbounded h))
              layout (resolve-child-placements
                       (compile-children children clip-constraints child-ctx :stack)
                       :stack clip-constraints)
              emitted (emit-placed-children (:children layout))
              push {:op/kind :transform/push, :translate [(- ox) (- oy)]}
              [x y] (if (affine-profile?) [0 0] [abs-x abs-y])
              capacity (cond-> #{}
                         (and (#{:x :free} axis) (pos? ox)) (conj :left)
                         (and (#{:x :free} axis) (< (+ ox w) (:width layout))) (conj :right)
                         (and (#{:y :free} axis) (pos? oy)) (conj :up)
                         (and (#{:y :free} axis) (< (+ oy h) (:height layout))) (conj :down))
              metadata (cond-> metadata scroll? (assoc :scroll/can-scroll capacity))
              content (if scroll? (transform-ops push (:flow emitted)) (:flow emitted))
              overlays (:overlay emitted)]
          (update (add-region {:width w, :height h, :flow content,
                               :overlay (if (and scroll? (affine-profile?) (seq overlays))
                                          (transform-ops push overlays) overlays)}
                              ctx metadata)
                  :flow #(into [{:op/kind :clip/push-rect, :rect [x y w h]}]
                               (conj % {:op/kind :clip/pop})))))
      :transform
      (let [_ (validate-transform-attrs attrs)
            translate (:translate attrs [0 0])
            scale (:scale attrs)
            rotate (:rotate attrs)
            matrix (:matrix attrs)
            is-translate-only? (and (nil? scale) (nil? rotate) (nil? matrix))
            new-ctx (if is-translate-only?
                      (assoc ctx
                             :abs-x (+ abs-x (first translate))
                             :abs-y (+ abs-y (second translate)))
                      (assoc ctx :translate-only? false
                             :non-translate-cause *evaluation-path*))
            child-results
            (compile-children children constraints new-ctx :stack)
            layout (resolve-child-placements child-results :stack constraints)
            emitted (emit-placed-children (:children layout))
            push-op (merge {:op/kind :transform/push} (op-attrs attrs))
            bounds (transform-bounds (:width layout) (:height layout) attrs)]
        {:width (:width bounds),
         :height (:height bounds),
         :flow (transform-ops push-op (:flow (add-region (merge emitted
                                                                (select-keys layout [:width :height]))
                                                         ctx metadata))),
         :overlay (let [ops (:overlay emitted)]
                    (if (and (affine-profile?) (seq ops))
                      (transform-ops push-op ops)
                      ops))}))))


(defn- normalize-hiccup
  [node]
  (if (and (vector? node) (keyword? (first node)))
    (let [tag (first node)
          has-attrs? (and (> (count node) 1) (map? (second node)))
          attrs (if has-attrs? (second node) {})
          children (if has-attrs? (drop 2 node) (drop 1 node))]
      [tag attrs children])
    node))


(defn- compile-node-raw
  [node constraints ctx]
  (binding [*current-context* ctx
            *constraints* constraints]
    (cond
      (nil? node) {:width 0, :height 0, :flow [], :overlay []}
      ;; Vector form: Hiccup or raw ops
      (vector? node)
      (cond
        (empty? node)
        ;; Empty vector — no-op contribution
        {:width 0, :height 0, :flow [], :overlay []}
        (and (map? (first node)) (:op/kind (first node)))
        ;; Raw op vector
        {:width 0, :height 0, :flow node, :overlay [], :raw-ops? true}
        (keyword? (first node))
        ;; Primitive
        (let [[tag attrs children] (normalize-hiccup node)]
          (let [tag (get {:gui/text :text, :gui/image :image} tag tag)]
            (if (#{:column :row :stack :text :image :rect :clip :transform :gui/scroll
                   :gui/button :gui/text-input :gui/text-area :gui/rich-text :gui/row :gui/column :gui/wrap
                   :gui/grid :gui/stack :gui/list :gui/table
                   :gui/viewport-3d :gui/world-anchor :gui/diegetic-3d :gui/foreign-surface} tag)
              (binding [*evaluation-path* (conj *evaluation-path* tag)]
                (let [editor-attrs (if (editor? tag)
                                     (merge {:node-id (:gui/id attrs)
                                             :on-tap true :on-hover true :on-text true :on-key true
                                             :gui/focusable true
                                             :gui/gestures [{:recognizer/id [(:gui/id attrs) :select]
                                                             :gesture/kind :pan
                                                             :machine :dao.gui.event/pan
                                                             :config {:axis :free :contacts 1}}]}
                                            attrs)
                                     attrs)
                      metadata (if (= tag :gui/foreign-surface)
                                 (let [id (:foreign/id attrs)]
                                   (merge (interaction tag (assoc editor-attrs :node-id (:node-id attrs id)))
                                          {:node-id (:node-id attrs id), :foreign/id id,
                                           :foreign/surface {:mode (or (:mode attrs) :external-texture),
                                                             :target/kind (or (:target/kind attrs) :remote),
                                                             :config (or (:config attrs) {}),
                                                             :scale (or (:scale attrs) 1)}}))
                                 (interaction tag editor-attrs))
                      _ (when metadata
                          (require-compatible-transform!
                            (if (and (= :transform tag)
                                     (some attrs [:scale :rotate :matrix]))
                              (assoc ctx :translate-only? false
                                     :non-translate-cause *evaluation-path*)
                              ctx)
                            "Interactive region emitted under non-translation transform"))
                      ctx (cond-> ctx metadata
                                  (update :interaction/path conj metadata))
                      result (styled tag (handle-primitive tag attrs children constraints ctx metadata) attrs)
                      metadata (cond-> metadata
                                 (and metadata (:text-geometry result))
                                 (assoc :text/geometry (:text-geometry result))
                                 (editor? tag)
                                 (assoc :text/editor-id (:gui/id attrs)
                                        :text/single-line? (and (= tag :gui/text-input)
                                                                (not (:multiline? attrs)))))]
                  (assoc (if (#{:clip :transform :gui/scroll :gui/diegetic-3d} tag)
                           result
                           (add-region result ctx metadata))
                         local-absolute-coords-key true)))
              (throw (ex-info "Unknown primitive tag"
                              {:tag tag, :path *evaluation-path*})))))
        (fn? (first node))
        ;; User component as function: [my-comp props? child*]
        (let [comp-fn (first node)
              has-props? (and (> (count node) 1) (map? (second node)))
              children (if has-props? (drop 2 node) (drop 1 node))
              args (if has-props? (cons (second node) children) children)
              comp-name (or (:name (meta comp-fn))
                            (fn-display-name comp-fn))]
          (binding [*evaluation-path* (conj *evaluation-path* comp-name)]
            (let [result (apply comp-fn args)]
              ;; Result could be a map {:flow [] :overlay []}, an op
              ;; vector, or hiccup
              (cond (and (map? result) (:flow result))
                    (merge {:width 0, :height 0} result)
                    (vector? result)
                    (if (and (not-empty result)
                             (map? (first result))
                             (:op/kind (first result)))
                      ;; Plain op-vector
                      {:width 0,
                       :height 0,
                       :flow result,
                       :overlay [],
                       :raw-ops? true}
                      ;; Returned Hiccup
                      (compile-node result constraints ctx))
                    :else (compile-node result constraints ctx)))))
        :else (throw (ex-info "Invalid hiccup vector"
                              {:node node, :path *evaluation-path*})))
      ;; Map contribution
      (and (map? node) (:flow node)) (merge {:width 0, :height 0} node)
      :else (throw (ex-info "Invalid node type"
                            {:node node, :path *evaluation-path*})))))


(defn- memo-warning!
  [reason]
  (when *diagnostics*
    (vswap! *diagnostics* conj {:diagnostic/kind :dao.gui/memo-ineligible
                                :severity :warning :path *evaluation-path* :reason reason})))


(defn- relative-regions
  [flow prefix-size]
  (reduce-kv (fn [entry i op]
               (if (= (:op/kind op) :meta/region)
                 (update entry :regions conj
                         [i (cond-> op
                              (::authored-region? op)
                              (update-in [:op/meta :interaction/path] #(subvec % prefix-size)))])
                 (update entry :flow conj op)))
             {:flow [] :regions []} flow))


(defn- replay-memo
  [{:keys [flow regions contribution]} ctx]
  (let [path (:interaction/path ctx)
        ops (loop [ops [], visual (seq flow), regions (seq regions)]
              (cond
                (= (count ops) (ffirst regions))
                (let [op (second (first regions))]
                  (recur (conj ops (cond-> op
                                     (::authored-region? op)
                                     (update-in [:op/meta :interaction/path] #(into path %))))
                         visual (next regions)))
                visual (recur (conj ops (first visual)) (next visual) regions)
                :else ops))]
    (assoc contribution :flow (shift-absolute-coords ops (:abs-x ctx) (:abs-y ctx)))))


(defn- contains-function?
  [value]
  (boolean (some fn? (tree-seq coll? seq value))))


(defn- memo-reason
  [attrs dependencies]
  (let [[id props _ db-slice] dependencies
        actual-props (dissoc attrs :gui/memo-key :gui/cache-layer?)]
    (cond
      (not (and (vector? dependencies) (= 5 (count dependencies)) (some? id)))
      :invalid-dependencies
      (or (contains-function? props) (contains-function? actual-props)
          (contains-function? db-slice))
      :function-dependency
      (not= (or props {}) actual-props)
      :undeclared-props
      (or (and (some? *snapshot*) (identical? db-slice *snapshot*))
          (and (some #(contains? *capabilities* %) [:db-pull :db-q]) (nil? db-slice))
          (and (some? *snapshot*)
               (or (not (map? *snapshot*)) (seq *snapshot*))
               (some #(identical? % *snapshot*) (tree-seq coll? seq actual-props))))
      :whole-db)))


(defn- compile-memo
  [node attrs constraints ctx]
  (let [dependencies (:gui/memo-key attrs)
        reason (memo-reason attrs dependencies)
        _ (when (and (:gui/cache-layer? attrs) (not (:translate-only? ctx)))
            (memo-warning! :non-translate-cache-layer))]
    (if reason
      (do (memo-warning! reason) (compile-box node attrs constraints ctx))
      (let [key [dependencies constraints *capabilities* *theme*
                 (:translate-only? ctx) (:world-camera ctx) (:world-size ctx)
                 (if (fn? (first node)) (drop 2 node) node)]
            entry (when *memo-enabled?* (get @*memo-cache* key))
            editor-reads (fn [reads]
                           (into {} (keep (fn [read]
                                            (when (vector? read)
                                              [read (get-in *snapshot* read)])))
                                 reads))]
        (if (and entry (= (:editor-reads entry) (editor-reads (:reads entry)))
                 (every? #(and (contains? *snapshot* %)
                               (= (get (nth dependencies 3) %) (get *snapshot* %)))
                         (remove vector? (:reads entry))))
          (do (when *memo-reads* (vswap! *memo-reads* into (:reads entry)))
              (replay-memo entry ctx))
          (let [diagnostic-count (count @*diagnostics*)
                reads (volatile! #{})
                result (binding [*memo-reads* reads] (compile-box node attrs constraints ctx))
                db-slice (nth dependencies 3)
                undeclared? (some #(or (not (map? db-slice)) (not (contains? db-slice %))
                                       (not= (get db-slice %) (get *snapshot* %)))
                                  (remove vector? @reads))
                _ (when *memo-reads* (vswap! *memo-reads* into @reads))]
            (when undeclared? (memo-warning! :undeclared-db-read))
            (when (seq (:overlay result)) (memo-warning! :overlay))
            (when (and *memo-enabled?* (= diagnostic-count (count @*diagnostics*)))
              (let [local-flow (shift-absolute-coords (:flow result) (- (:abs-x ctx))
                                                      (- (:abs-y ctx)))
                    entry (assoc (relative-regions local-flow (count (:interaction/path ctx)))
                                 :contribution (dissoc result :flow)
                                 :reads @reads
                                 :editor-reads (editor-reads @reads))]
                (vswap! *memo-cache* assoc key entry)))
            result))))))


(defn- inset-box
  [box horizontal vertical]
  (reduce (fn [box [key inset]]
            (update box key #(if (= :unbounded %) % (max 0 (- % inset)))))
          box [[:min-width horizontal] [:max-width horizontal]
               [:min-height vertical] [:max-height vertical]]))


(defn- compile-box
  [node attrs constraints ctx]
  (let [padding (:padding attrs)
        _ (when (and (contains? attrs :padding)
                     (not (and (vector? padding) (= 4 (count padding))
                               (every? #(and (number? %) (<= 0 %)) padding))))
            (throw (ex-info "Padding must be a vector of four non-negative numbers"
                            {:padding padding})))
        ratio (:aspect-ratio attrs)
        explicit? (some #(contains? attrs %) [:min-width :max-width :min-height :max-height])]
    (if (or padding ratio explicit?)
      (let [[t r b l] (or padding [0 0 0 0])
            horizontal (+ l r)
            vertical (+ t b)
            box (layout/box constraints attrs)
            inner (inset-box box horizontal vertical)
            unbounded-ratio? (and ratio (= :unbounded (:max-width inner) (:max-height inner)))
            inner (if ratio
                    (let [_ (when-not (and (number? ratio) (pos? ratio))
                              (throw (ex-info "Aspect ratio must be positive" {:aspect-ratio ratio})))
                          {w :max-width h :max-height} inner
                          candidates (filter number? [w (when (number? h) (* h ratio))])
                          width (when (seq candidates) (reduce min candidates))]
                      (if (some? width)
                        (-> inner (tight :width width)
                            (tight :height (double (/ width ratio))))
                        inner))
                    inner)
            node (if (keyword? (first node))
                   (into [(first node) (cond-> attrs
                                         (or padding ratio)
                                         (dissoc :min-width :max-width :min-height :max-height)
                                         (and (or padding ratio) (some? (:width attrs)))
                                         (assoc :width (:max-width inner))
                                         (and (or padding ratio) (some? (:height attrs)))
                                         (assoc :height (:max-height inner)))]
                         (drop 2 node))
                   node)
            inner (cond-> (assoc inner ::box-layout? true)
                    (and padding (number? (:width attrs))) (tight :width (:max-width inner))
                    (and padding (number? (:height attrs))) (tight :height (:max-height inner)))
            child (compile-node-raw node inner ctx)
            width (if unbounded-ratio?
                    (max (:width child) (* ratio (:height child))
                         (:min-width inner) (* ratio (:min-height inner)))
                    (:width child))
            height (if unbounded-ratio? (double (/ width ratio)) (:height child))
            outer-size (fn [axis measured]
                         (layout/size box (if ratio {} attrs) axis measured))]
        (cond-> (merge child (emit-placed-children [(place child l t)])
                       {:width (outer-size :width (+ horizontal width))
                        :height (outer-size :height (+ vertical height))})
          (some? (:baseline child)) (update :baseline + t)))
      (compile-node-raw node constraints ctx))))


(defn- compile-node
  [node constraints ctx]
  (let [attrs (node-attrs node)]
    (binding [*theme* (merge-with merge *theme* (:gui/theme attrs))]
      (if (and *memo-cache* (contains? attrs :gui/memo-key))
        (compile-memo node attrs constraints ctx)
        (compile-box node attrs constraints ctx)))))


(defn- fn-accepts-arity?
  "JVM-only: true if f exposes an `invoke` method with exactly n params."
  [f n]
  #?(:clj (boolean (some (fn [^java.lang.reflect.Method m]
                           (and (= "invoke" (.getName m))
                                (= n (alength (.getParameterTypes m)))))
                         (.getDeclaredMethods (class f))))
     :default (and f n false)))


(defn- fn-accepts-zero-arity?
  [f]
  (fn-accepts-arity? f 0))


(defn- fn-accepts-one-arity?
  [f]
  (fn-accepts-arity? f 1))


(defn- fn-is-variadic-zero-required?
  "JVM-only: true if f is a variadic fn whose variadic arm requires no
   fixed args (e.g. (fn [& xs])). The compiled class extends RestFn and
   declares doInvoke rather than invoke, so the reflection-based arity
   probes miss it — without this check the fallback would invoke such a
   root with [nil] and stuff nil into & xs."
  [#?(:clj f
      :default _f)]
  #?(:clj (and (instance? clojure.lang.RestFn f)
               (zero? (.getRequiredArity ^clojure.lang.RestFn f)))
     :default false))


(defn- arity-mismatch?
  "True if e is the host's signal for invoking a fn with the wrong number
   of args. We catch narrowly so a real exception from the root's body
   (not the call shape) propagates through the fallback path."
  [e]
  #?(:clj (instance? clojure.lang.ArityException e)
     :cljs (and (instance? js/Error e)
                (some? (.-message e))
                (boolean (re-find #"Invalid arity" (.-message e))))
     :cljd (instance? NoSuchMethodError e)))


(defn- resolve-root-mode
  "Classifies how compile-ui should invoke root-form. Replaces an implicit
   conflation of nil-as-omitted with nil-as-real-value: the mode names
   the intent.
   :root-non-fn       root-form is data, compile it as-is
   :root-with-props   call (root-form props); props may be nil when the
                       root has a unary arm and we want it to see nil
   :root-without-props call (root-form) with zero args
   :root-fallback     introspection unavailable (e.g. non-JVM target);
                       try unary first, recover only on a narrow arity
                       mismatch signal"
  [root-form props]
  (cond (not (fn? root-form)) :root-non-fn
        (some? props) :root-with-props
        ;; Bare-fn root, props omitted. A variadic root with zero required
        ;; args wants zero args so `& xs` binds to (), not (nil).
        (fn-is-variadic-zero-required? root-form) :root-without-props
        ;; An explicit unary arm receives nil so the component can
        ;; distinguish "absent" from any sentinel it might pick.
        (fn-accepts-one-arity? root-form) :root-with-props
        ;; Only a zero-arity arm — never force nil through it.
        (fn-accepts-zero-arity? root-form) :root-without-props
        :else :root-fallback))


(defn- emit-offscreen-passes
  [ops]
  (let [passes (keep ::offscreen-pass ops)]
    (into (into [] (mapcat emit-offscreen-passes) passes)
          (remove ::offscreen-pass ops))))


(defn- isolate-world-ops
  "Keeps viewport rectangles in layout space and their 3D contents in world space."
  [ops]
  (first
    (reduce (fn [[frame translations] op]
              (let [[tx ty :as translation] (peek translations)
                    world-ops (cond
                                (contains? op ::viewport-ops) (::viewport-ops op)
                                (= :world-3d (:region/space op)) [op])]
                (cond
                  (some? world-ops)
                  [(into frame (if (and (seq world-ops) (not (and (zero? tx) (zero? ty))))
                                 (transform-ops {:op/kind :transform/push :translate [(- tx) (- ty)]}
                                                world-ops)
                                 world-ops))
                   translations]

                  (= :transform/push (:op/kind op))
                  [(conj frame op)
                   (conj translations (mapv + translation (or (:translate op) [0 0])))]

                  (= :transform/pop (:op/kind op))
                  [(conj frame op) (if (next translations) (pop translations) translations)]

                  :else [(conj frame op) translations])))
            [[] [[0 0]]]
            ops)))


(defn compile-ui
  "Pure compiler entry point.
   Inputs:
   - root-form: The hiccup/component to evaluate.
   - props: Props for the root component (if any).
   - snapshot: Atom snapshot map.
   - capabilities: Map containing :measure-text and :postgraphics/version
     (defaults to 4 for legacy terminals).
   :shape-text accepts {:spans [...] :max-width number-or-:unbounded :wrap? bool}.
   It returns :width, :height, :glyph-runs (v6 glyph payloads), :lines
   (maps with :range [start end], :y, :width, :height and optional
   :carets {offset x}), and :carets {offset [x y width height]}.
   Text offsets count Unicode scalars. Editors read [:gui/state id] from
   the snapshot and accept :gui/state overrides. Editor regions expose
   :text/geometry for dao.gui.text/step and IME placement.
   Inherited :gui/theme maps can be provided in the snapshot or props.
   :gui/style uses :fill/:stroke, :radius, :elevation, :typography and
   :padding for literal values or theme token keys, plus :blur and :blend.
   A :gui/scroll takes :width, :height, :offset [x y], and :axis
   (:y by default, :x or :free). The application supplies the current offset.
   A :gui/viewport-3d takes :width, :height, :ops and optional GUI children.
   Its final :camera3d/set supplies child :gui/world-anchor nodes with
   projection. A root anchor takes :point and uses capability :camera3d
   and :viewport-size. A :gui/diegetic-3d takes :target/id, :width, :height,
   and :quad3d ordered from the texture's lower-left around its perimeter.
   A :gui/foreign-surface takes :foreign/id, :width, :height, optional
   :mode, :target/kind, :config and :scale, and GUI children.
   Returns a complete dao.postgraphics frame program (a vector of ops):
   the root contribution's :flow followed by its :overlay."
  [root-form props snapshot capabilities]
  (binding [*snapshot* snapshot
            *capabilities* capabilities
            *theme* (merge-with merge (:gui/theme snapshot) (:gui/theme props))
            *evaluation-path* []]
    (let [ctx {:translate-only? true, :abs-x 0, :abs-y 0, :interaction/path []}
          constraints {:min-width 0, :max-width :unbounded,
                       :min-height 0, :max-height :unbounded}
          result
          (case (resolve-root-mode root-form props)
            :root-non-fn (compile-node root-form constraints ctx)
            :root-with-props (compile-node [root-form props] constraints ctx)
            :root-without-props (compile-node [root-form] constraints ctx)
            :root-fallback (try (compile-node [root-form nil] constraints ctx)
                                (catch #?(:clj clojure.lang.ArityException
                                          :cljs :default
                                          :cljd Object)
                                       e
                                  (if (arity-mismatch? e)
                                    (compile-node [root-form] constraints ctx)
                                    (throw e)))))]
      (let [ops (isolate-world-ops (emit-offscreen-passes (concat (:flow result) (:overlay result))))]
        (second
          (reduce-kv
            (fn [[seen frame] i op]
              (if (::authored-region? op)
                (let [{:keys [node-id recognizers interactive-events]} (:op/meta op)
                      ids (concat (map #(vector node-id (:recognizer/id %)) recognizers)
                                  (map #(vector node-id %) interactive-events))
                      duplicated? (some #(contains? seen %) ids)]
                  (when duplicated?
                    (interaction-error! (if (seq recognizers)
                                          :duplicate-recognizer
                                          :duplicate-interactive-target)
                                        {:node-id node-id}))
                  [(into seen ids)
                   (conj frame (assoc-in (dissoc op ::authored-region?)
                                         [:op/meta :op/precedence] i))])
                [seen (conj frame op)]))
            [#{} []] ops))))))


(defn compile
  "Compile a frame with diagnostics. The optional cache is an immutable
   map owned by the caller. Memo keys declare all render dependencies."
  ([form props db capabilities]
   (dissoc (compile form props db capabilities nil) :cache-out))
  ([form props db capabilities cache-in]
   (let [cache (volatile! (or cache-in {}))
         diagnostics (volatile! [])]
     (binding [*memo-cache* cache
               *memo-enabled?* (some? cache-in)
               *diagnostics* diagnostics
               *memo-reads* nil]
       (try
         (let [frame (compile-ui form props db capabilities)]
           {:frame frame :cache-out @cache :diagnostics @diagnostics})
         (catch #?(:clj Exception :cljs :default :cljd Object :jolt Exception) e
           {:frame [] :cache-out (or cache-in {})
            :diagnostics (conj @diagnostics
                               (merge {:diagnostic/kind :dao.gui/component-exception
                                       :severity :error :exception e}
                                      (ex-data e)))}))))))
