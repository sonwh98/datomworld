(ns dao.postgraphics.geometry
  "Layer 1 presented geometry (docs/design/dao.postgraphics.v11.md §4.1, :269-273,
   and the ledger row :483 that moves neutral geometry projection here).

   Provenance neutral: a World's regions are resolved once, in the World's
   own space, from what the World says alone (transforms, clips, masks,
   opacity, interaction paths). No target compiler, device API or host
   window type is imported, and nothing here decodes GPU commands.

   * `project` composes child coordinates by parent times local on column
     vectors, carries arbitrary intersecting clips and masks, and answers
     each interactive region's bounds, quad, inverse map, local size and
     intact `:op/meta`. A fully clipped region disappears.
   * `to-event-space` applies the one shared layout-to-event mapping after
     viewport conversion: top-left becomes bottom-left Cartesian.
   * `present` is the presentation driver's publication step as a pure
     transition: a candidate and its outcome join by attempt and generation
     in either arrival order, and only a matching success publishes
     `:dao.terminal/presented-geometry`.
   * `joint-matrices`, `skin-points` and `morph-points` are the reference
     evaluation of posed, morphed and skinned geometry (v11:192) for
     consumers that intersect exact triangles on a CPU."
  (:require [dao.postgraphics.math :as m]
            [dao.postgraphics.view :as view]
            [dao.postgraphics.world :as world]))


;; =============================================================================
;; Transforms and bounds (v11:152)
;; =============================================================================


(defn- xyz
  "A two- or three-element vector as three elements; a missing third is
   default."
  [[x y z] default]
  [x y (if (nil? z) default z)])


(defn transform-matrix
  "The column-major 16-vec of a World transform form (v11:56, :152):
   `[:translate x y z?]`, `[:scale x y z?]`, `[:rotate-x a]`, `[:rotate-y a]`,
   `[:rotate-z a]`, `[:quaternion x y z w]`, `[:affine m00 m01 m10 m11 tx
   ty]`, `[:matrix9 ...]` (column-major), `[:matrix16 ...]`, `[:pose p]`
   with p a pose or a name in poses, and `[:compose t ...]`, applied left to
   right on column vectors."
  [t poses]
  (let [pose-matrix (fn [p] (view/pose-matrix (if (keyword? p) (get poses p) p)))]
    (case (first t)
      :translate (m/mat4-translation (xyz (rest t) 0.0))
      :scale (m/mat4-scale (xyz (rest t) 1.0))
      :rotate-x (m/mat4-rotation-x (second t))
      :rotate-y (m/mat4-rotation-y (second t))
      :rotate-z (m/mat4-rotation-z (second t))
      :quaternion (view/quat->mat4 (vec (rest t)))
      :affine (let [[a b c d tx ty] (rest t)]
                (m/mat4 a c 0.0 0.0 b d 0.0 0.0 0.0 0.0 1.0 0.0 tx ty 0.0 1.0))
      :matrix9 (let [[a b c d e f g h i] (rest t)]
                 (m/mat4 a b c 0.0 d e f 0.0 g h i 0.0 0.0 0.0 0.0 1.0))
      :matrix16 (mapv double (rest t))
      :pose (pose-matrix (second t))
      :compose (reduce m/mat4-mul (m/identity-mat4)
                       (map (fn [part] (transform-matrix part poses)) (rest t))))))


(defn corner-points
  "The corners of rect `[x y w h]`, counter-clockwise from its origin."
  [[x y w h]]
  [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]])


(defn points-bounds
  "The smallest `[x y w h]` containing every point."
  [points]
  (let [xs (map first points)
        ys (map second points)
        x0 (apply min xs)
        y0 (apply min ys)]
    [x0 y0 (- (apply max xs) x0) (- (apply max ys) y0)]))


(defn point-through
  "A point through a 16-vec on column vectors, after the homogeneous divide."
  [matrix [x y z]]
  (let [[cx cy cz cw] (m/clip-coords matrix [x y z])]
    [(/ cx cw) (/ cy cw) (/ cz cw)]))


(defn point-transformed
  "A point of the z = 0 plane through a 16-vec, after the homogeneous divide."
  [matrix [_x _y :as point]]
  (vec (take 2 (point-through matrix (conj (vec point) 0.0)))))


(defn path-bounds
  "The smallest rect containing a path's segments and control points: a
   conservative bound, since a curve lies in the hull of its controls."
  [segments]
  (when (seq segments)
    (points-bounds (mapcat (fn [segment]
                             (let [[kind x y a b c d] segment]
                               (case kind
                                 (:move :line) [[x y]]
                                 :arc [[(- x a) (- y a)] [(+ x a) (+ y a)]]
                                 :quad [[x y] [a b]]
                                 :cubic [[x y] [a b] [c d]]
                                 [])))
                           segments))))


(defn shape-bounds
  "The bounding rect of a shape, clip or mask form, or of a bare rect
   `[x y w h]`; nil for none. A path's is conservative."
  [form]
  (cond
    (nil? form) nil
    (map? form) (shape-bounds (:shape form))
    (and (vector? form) (number? (first form))) form
    (vector? form) (case (first form)
                     (:rect :rounded-rect) (second form)
                     :circle (let [[center r] (rest form)
                                   [cx cy] center]
                               [(- cx r) (- cy r) (* 2 r) (* 2 r)])
                     :ellipse (let [[center [rx ry]] (rest form)
                                    [cx cy] center]
                                [(- cx rx) (- cy ry) (* 2 rx) (* 2 ry)])
                     :path (path-bounds (second form))
                     nil)
    :else nil))


;; =============================================================================
;; Inverse maps (v11:152, :269)
;; =============================================================================


(defn affine-inverse
  "The inverse of a model that is 2D-affine, or nil when it is not or is
   singular: a singular transform has no inverse hit mapping."
  [model]
  (when (and (m/matrix4-affine? model) (not (m/singular-2d-transform? model)))
    (m/mat4-invert model)))


(defn projective?
  "Whether a 16-vec maps the z = 0 plane projectively."
  [model]
  (or (> (m/mabs (nth model 3)) 1.0e-12) (> (m/mabs (nth model 7)) 1.0e-12)))


(defn- inverse-3x3
  "The inverse of a row-major 3x3, or nil when singular."
  [[a b c d e f g h i]]
  (let [det (- (+ (* a e i) (* b f g) (* c d h))
               (+ (* c e g) (* b d i) (* a f h)))]
    (when (> (m/mabs det) 1.0e-12)
      (mapv (fn [x] (/ x det))
            [(- (* e i) (* f h)) (- (* c h) (* b i)) (- (* b f) (* c e))
             (- (* f g) (* d i)) (- (* a i) (* c g)) (- (* c d) (* a f))
             (- (* d h) (* e g)) (- (* b g) (* a h)) (- (* a e) (* b d))]))))


(defn inverse-homography
  "The inverse homography of a projective model: the row-major 3x3 map of
   the z = 0 plane back to the model's local plane, or nil when the model
   is affine or singular."
  [model]
  (when (projective? model)
    (inverse-3x3 [(nth model 0) (nth model 4) (nth model 12)
                  (nth model 1) (nth model 5) (nth model 13)
                  (nth model 3) (nth model 7) (nth model 15)])))


(defn homography-point
  "The point a row-major 3x3 homography maps to, after the divide."
  [[a b c d e f g h i] [x y]]
  (let [w (+ (* g x) (* h y) i)]
    [(/ (+ (* a x) (* b y) c) w) (/ (+ (* d x) (* e y) f) w)]))


(defn local-point
  "The region's local point that a point of its parent's space lies on,
   through an inverse map (a 16-vec or a homography); nil without one."
  [inverse [x y]]
  (cond
    (nil? inverse) nil
    (= 9 (count inverse)) (homography-point inverse [x y])
    :else (point-transformed inverse [x y])))


;; =============================================================================
;; Resolving a World's regions (v11:269)
;; =============================================================================


(defn- clip-in-world
  "A clip or mask declared in the space of cmodel, as a rect in the World's
   space, with whether that rect is the clip itself or only contains it."
  [form cmodel]
  (when-let [rect (shape-bounds form)]
    (if (m/axis-aligned-2d? cmodel)
      [(m/transformed-rect (m/matrix4->affine cmodel) rect) true]
      [(points-bounds (map (fn [p] (point-transformed cmodel p)) (corner-points rect)))
       false])))


(defn- intersect
  "Two rects as one, or nil once they no longer meet."
  [[x y w h] [cx cy cw ch]]
  (let [x0 (max x cx)
        y0 (max y cy)
        x1 (min (+ x w) (+ cx cw))
        y1 (min (+ y h) (+ cy ch))]
    (when (and (> x1 x0) (> y1 y0))
      [x0 y0 (- x1 x0) (- y1 y0)])))


(defn- clipped
  "The World-space rect visible through a region's ancestors' clips and
   masks, with whether it is exact; nil once fully clipped."
  [bounds clips]
  (reduce (fn [acc [form cmodel]]
            (if-let [[crect _cexact?] (clip-in-world form cmodel)]
              (if-let [rect (intersect acc crect)]
                rect
                (reduced nil))
              acc))
          bounds
          clips))


(defn- exact?
  "Whether a region's visible bounds are the region itself: a rect, not a
   path, under axis-aligned models and clips only."
  [form model clips]
  (and (not= :path (first form))
       (not (map? form))
       (or (m/axis-aligned-2d? model) (m/matrix4-translation-only? model))
       (every? (fn [[clip-form cmodel]]
                 (and (not (map? clip-form))
                      (not= :path (first clip-form))
                      (m/axis-aligned-2d? cmodel)))
               clips)))


(defn region-of
  "One region of a `:meta/region` node under model with its ancestors'
   clips, or nil when it is fully clipped or hidden.

     {:bounds {:x x :y y :width w :height h}   visible, in the World's space
      :quad [[x y] [x y] [x y] [x y]]          the local rect's corners
      :local [x y w h] :local-size {:width w :height h}
      :inverse 16-vec | :homography [9 n]     nil when the model is singular
      :space :cartesian | :projective :exact? bool
      :opacity o :paint-order n}"
  [node model clips opacity order]
  (let [form (:rect node)
        local (shape-bounds form)
        quad (mapv (fn [p] (point-transformed model p)) (corner-points local))
        visible (some-> (points-bounds quad) (clipped clips))
        inverse (affine-inverse model)
        homography (inverse-homography model)
        mappable? (boolean (or (and inverse (not (projective? model))) homography))]
    (when (and visible (pos? opacity) mappable? local)
      {:bounds (zipmap [:x :y :width :height] visible)
       :quad quad
       :local local
       :local-size {:width (nth local 2) :height (nth local 3)}
       :inverse (when (and inverse (not (projective? model))) inverse)
       :homography homography
       :space (if (projective? model) :projective :cartesian)
       :exact? (exact? form model clips)
       :hit-mappable? mappable?
       :opacity opacity
       :paint-order order})))


(def ^:private ancestor-policy-keys
  [:focus/scope :focus/order :a11y/states :visible? :managed?
   :event/intercept :scroll/can-scroll
   :focus/cycle-root :focus/trap? :focus/default? :focus/restore-id
   :focus/consumes-keys :focus/input-map :focus/action-map :focus/keymap-profile])


(defn- path-entry
  "One entry of a node's interaction path, from its intact `:op/meta`."
  [node]
  (select-keys (:op/meta node) [:node-id :recognizers :touch-action
                                :interactive-events
                                :event/intercept
                                :focus/cycle-root :focus/trap?
                                :focus/default? :focus/restore-id
                                :focus/consumes-keys :focus/input-map
                                :focus/action-map :focus/keymap-profile]))


(defn- ancestor-path-entry
  "One ancestor entry propagated to descendants' interaction paths, carrying
   eligibility and declarative policy metadata in `:op/meta`."
  [node]
  (let [base (path-entry node)
        policy (select-keys (:op/meta node) ancestor-policy-keys)]
    (cond-> base
      (seq policy) (assoc :op/meta policy))))


(def ^:private empty-group
  "A logical target before any of its regions is added."
  {:regions []})


(defn- touch-policy
  [path]
  (let [policies (keep :touch-action path)
        expand (fn [token]
                 (case token
                   :pan-x [:pan-left :pan-right]
                   :pan-y [:pan-up :pan-down]
                   :manipulation [:pan-left :pan-right :pan-up :pan-down :pinch-zoom]
                   :none []
                   [token]))
        tokens (fn [p] (into #{} (mapcat expand) (if (set? p) p [p])))]
    (if (next policies)
      (reduce (fn [a b]
                (cond (= :auto b) a
                      (= :auto a) (tokens b)
                      :else (into #{} (filter a) (tokens b))))
              :auto policies)
      (first policies))))


(defn- panel-region
  [{[a b c d] :quad3d {:keys [width height]} :local-size} {:keys [bounds quad] :as region}]
  (let [visible (mapv bounds [:x :y :width :height])
        corners (if (= visible (points-bounds quad)) quad (corner-points visible))
        point (fn [[x y]]
                (let [u (/ x (double width)) v (/ y (double height))]
                  (mapv (fn [a b c d]
                          (+ (* (- 1 u) (- 1 v) a) (* u (- 1 v) b)
                             (* u v c) (* (- 1 u) v d)))
                        a b c d)))]
    (-> (select-keys region [:local :local-size :opacity :paint-order :hit-mappable?])
        (assoc :space :world-3d :quad3d (mapv point corners)))))


(defn project
  "The provenance-neutral geometry of a scoped World (v11:269): its
   interactive regions resolved once, in the World's own space.

   Children compose by parent times local on column vectors. A clip or mask
   bounds everything below it; a group's opacity multiplies its
   descendants'. Regions are grouped by logical target: the `:node-id` of
   `:op/meta`, or the node's own ID. Each group carries the full
   interaction path from the root to the region, the effective touch
   action, the region's intact `:op/meta` and its regions in paint order.

   Answers `{:space s :regions {node-id group}}`. A singular model has no
   inverse hit mapping, and a region under one is not interactive: it is
   left out."
  [w]
  (let [nodes (:nodes w)
        root (get w world/world-key)
        order (volatile! -1)
        found (volatile! [])]
    (letfn [(visit
              [model clips path opacity panel id]
              (when-let [node (get nodes id)]
                (let [model' (if-let [t (:transform node)]
                               (m/mat4-mul model (transform-matrix t nil))
                               model)
                      opacity' (* opacity (get node :opacity 1))
                      clips' (cond-> clips
                               (:clip node) (conj [(:clip node) model'])
                               (:mask node) (conj [(:mask node) model']))
                      authored (get-in node [:op/meta :interaction/path])
                      path' (cond
                              (seq authored) (into path (remove (comp (set (map :node-id path)) :node-id)) authored)
                              (:op/meta node) (conj path (path-entry node))
                              :else path)
                      child-path (cond
                                   (seq authored) path'
                                   (:op/meta node) (conj path (ancestor-path-entry node))
                                   :else path)
                      panel? (and (= :scene/panel (:op/kind node)) (= :quad (:shape node))
                                  (:quad3d node) (:local-size node))]
                  (when (= :meta/region (:op/kind node))
                    (vswap! order inc)
                    (when-let [region (region-of node model' clips' opacity' @order)]
                      (vswap! found conj {:node-id (or (get-in node [:op/meta :node-id]) id)
                                          :path path'
                                          :meta (:op/meta node)
                                          :region (if panel (panel-region panel region) region)})))
                  (doseq [[address child] (:children node [])]
                    (when (= address root)
                      (if panel?
                        (let [{:keys [width height]} (:local-size node)
                              local (m/identity-mat4)]
                          (visit local [[[:rect [0 0 width height]] local]] child-path opacity' node child))
                        (visit model' clips' child-path opacity' panel child)))))))]
      (doseq [id (:roots w [])]
        (visit (m/identity-mat4) [] [] 1 nil id))
      {:space (:space w)
       :regions (reduce (fn [groups {:keys [node-id path meta region]}]
                          (let [group (get groups node-id empty-group)]
                            (assoc groups node-id
                                   (-> (if (seq (:regions group))
                                         group
                                         (assoc group
                                                :node-id node-id
                                                :interaction/path path
                                                :touch-action (touch-policy path)
                                                :op/meta meta))
                                       (update :regions conj region)))))
                        {}
                        @found)})))


(defn report-nodes
  "The presented-geometry nodes of resolved geometry, ordered by node ID's
   print name: a host report carries nodes, not a map."
  [geometry]
  (vec (sort-by (comp str :node-id)
                (vals (:regions geometry)))))


;; =============================================================================
;; The event mapping (v11:271)
;; =============================================================================


(defn- flip-y
  "The reflection that turns top-left heights into bottom-left ones for a
   viewport of height H: point (x, y) becomes (x, H - y)."
  [height]
  (m/mat4 1.0 0.0 0.0 0.0 0.0 -1.0 0.0 0.0 0.0 0.0 1.0 0.0 0.0 height 0.0 1.0))


(defn- event-region
  [height region]
  (if (= :world-3d (:space region))
    region
    (let [{:keys [x y width]} (:bounds region)
          h (:height (:bounds region))]
      (-> region
          (update :quad (fn [quad] (mapv (fn [[px py]] [px (- height py)]) quad)))
          (assoc :bounds {:x x :y (- height y h) :width width :height h})
          (cond-> (:inverse region)
            (assoc :inverse (m/mat4-mul (:inverse region) (flip-y height))))))))


(defn to-event-space
  "Geometry in the event contract's space (v11:271; dao.gui.event.md:541-555):
   bottom-left Cartesian logical pixels, for top-left inputs. Point (x, y)
   becomes (x, H - y) and rect (x, y, w, h) becomes (x, H - y - h, w, h).
   The reflection is composed into quads and inverse maps once, so an event
   point maps straight back to the region's local plane. H is the height of
   the viewport in logical pixels."
  [geometry height]
  (update geometry :regions
          (fn [groups]
            (into {}
                  (map (fn [[id group]]
                         [id (update group :regions
                                     (fn [regions]
                                       (mapv (fn [region] (event-region height region))
                                             regions)))]))
                  groups))))


;; =============================================================================
;; Presenting geometry (v11:269; dao.nao.wgpu.md:355)
;; =============================================================================


(def presented-kind
  "The message kind of a presented-geometry report."
  :dao.terminal/presented-geometry)


(def milestone-ranks
  "What a host can prove of a presentation, weakest first."
  {:none 0 :browser-handoff 1 :native-present-return 1 :compositor-confirmed 2 :displayed 2})


(defn milestone-sufficient?
  "Whether the milestone a host proves covers the one its observer needs."
  [proved required]
  (>= (get milestone-ranks proved 0) (get milestone-ranks required 0)))


(defn terminal
  "A presentation driver's state before any attempt. required-milestone is
   the weakest proof its observer accepts for a presentation."
  ([]
   (terminal {}))
  ([{:keys [required-milestone observer]
     :or {required-milestone :native-present-return}}]
   {:frame-id 0
    :active nil
    :pending {}
    :outcomes {}
    :required-milestone required-milestone
    :observer observer}))


(defn- binding-of
  "What a candidate and its outcome must agree on."
  [event]
  (select-keys event [:epoch :generation :coordinate-space-id]))


(defn- stale?
  "Whether an event is of another epoch, generation or space than those the
   driver was reset to."
  [state event]
  (boolean (some (fn [key]
                   (and (contains? state key)
                        (not= (get state key) (get event key))))
                 (keys (binding-of event)))))


(defn- dropped
  [state attempt-id reason]
  [(-> state
       (update :pending dissoc attempt-id)
       (update :outcomes dissoc attempt-id))
   [[:dropped {:attempt-id attempt-id :reason reason}]]])


(defn- publish
  [state candidate _outcome]
  (let [frame-id (:frame-id state)]
    [(-> state
         (assoc :frame-id (inc frame-id)
                :active {:attempt-id (:attempt-id candidate)
                         :frame-id frame-id
                         :coordinate-space-id (:coordinate-space-id candidate)})
         (update :pending dissoc (:attempt-id candidate))
         (update :outcomes dissoc (:attempt-id candidate)))
     [[:presented
       {:message/kind presented-kind
        :generation-id (:generation candidate)
        :frame-id frame-id
        :coordinate-space-id (:coordinate-space-id candidate)
        :observer (:observer state)
        :sample-us (:sample-us candidate)
        :nodes (report-nodes (:geometry candidate))}]]]))


(defn- join
  "Attempt joined with its outcome, once both are held: published, or
   dropped with the reason."
  [state attempt-id]
  (let [candidate (get-in state [:pending attempt-id])
        outcome (get-in state [:outcomes attempt-id])]
    (cond
      (or (nil? candidate) (nil? outcome))
      [state []]

      (not= (binding-of candidate) (binding-of outcome))
      (dropped state attempt-id :binding-mismatch)

      (and (:active state)
           (neg? (view/u64-compare attempt-id (get-in state [:active :attempt-id]))))
      (dropped state attempt-id :superseded)

      (not= :presented (:result outcome))
      (dropped state attempt-id :failed)

      (not (milestone-sufficient? (:milestone outcome) (:required-milestone state)))
      (dropped state attempt-id :milestone-unsufficient)

      :else
      (publish state candidate outcome))))


(defn present
  "The presentation driver's publication step (v11:269), a pure transition
   answering `[state' outputs]`, outputs a vector of `[tag value]` pairs.

     {:event :reset :epoch e :generation g :coordinate-space-id s
             :required-milestone k :observer o}
     {:event :candidate :attempt-id [lo hi] :epoch e :generation g
              :coordinate-space-id s :sample-us [lo hi] :geometry geometry}
     {:event :outcome :attempt-id a :epoch e :generation g
              :coordinate-space-id s :result :presented | :failed
              :milestone k}
     {:event :cancel :attempt-id a}

   A candidate stays pending by attempt. An outcome that arrives first is
   held until its candidate does. Only a matching successful outcome at the
   required milestone publishes `:dao.terminal/presented-geometry` with the
   frame, space, observer and sample time; the frame ID starts at zero and
   advances once per successful presentation, independent of the scene
   frame. A failed attempt is dropped, a mismatched one is rejected, and a
   late older acknowledgement never regresses the active scene. Reset
   invalidates stale spaces: an event of another epoch, generation or space
   is rejected."
  [state event]
  (case (:event event)
    :reset
    [(-> (terminal event)
         (assoc :epoch (:epoch event)
                :generation (:generation event)
                :coordinate-space-id (:coordinate-space-id event)))
     [[:reset (binding-of event)]]]

    :candidate
    (if (or (nil? (:attempt-id event)) (stale? state event))
      [state [[:rejected {:reason :stale-candidate}]]]
      (join (assoc-in state [:pending (:attempt-id event)] event) (:attempt-id event)))

    :outcome
    (if (or (nil? (:attempt-id event)) (stale? state event))
      [state [[:rejected {:reason :stale-outcome}]]]
      (join (assoc-in state [:outcomes (:attempt-id event)] event) (:attempt-id event)))

    :cancel
    (dropped state (:attempt-id event) :cancelled)

    [state [[:rejected {:reason :event-unknown}]]]))


;; =============================================================================
;; Reference skinning (v11:192)
;; =============================================================================


(defn joint-matrices
  "The mesh-local matrix of each posed joint: the joint's pose accumulated
   in parent order, times its inverse bind (v11:192).

   rig is `{:joints [{:id j :parent p | nil} ...] :inverse-bind [16-vec ...]}`
   with joints in parent order and an inverse bind per joint. pose is
   `{joint-id {:translation [x y z] :rotation [x y z w]}}`, each joint's own
   transform in its parent's frame. Answers `{joint-id 16-vec}`."
  [rig pose]
  (let [binds (vec (:inverse-bind rig))
        globals (reduce (fn [acc {:keys [id parent]}]
                          (let [{:keys [translation rotation]} (get pose id)
                                local (m/mat4-mul (m/mat4-translation (xyz translation 0.0))
                                                  (view/quat->mat4 (or rotation
                                                                       view/identity-orientation)))]
                            (assoc acc id (m/mat4-mul (get acc parent (m/identity-mat4))
                                                      local))))
                        {}
                        (:joints rig))]
    (into {}
          (map-indexed (fn [i {:keys [id]}]
                         [id (m/mat4-mul (get globals id)
                                         (nth binds i (m/identity-mat4)))])
                       (:joints rig)))))


(defn- axis
  [index point]
  (nth point index))


(defn- blend
  "The weighted sum of points, weights normalized; the first when no
   weight is given."
  [points weights]
  (if (zero? (reduce + 0 weights))
    (first points)
    (mapv (fn [index]
            (/ (reduce + 0 (map (fn [point weight] (* weight (axis index point)))
                                points weights))
               (reduce + 0 weights)))
          [0 1 2])))


(defn skin-points
  "Points through a skin (v11:192): each the normalized weighted sum of
   its joints' matrices applied to it, four at most. A point without any
   weight takes its first joint's matrix."
  [points skin matrices]
  (mapv (fn [point indices weights]
          (blend (map (fn [joint] (point-through (get matrices joint) point)) indices)
                 weights))
        points
        (:indices skin)
        (:weights skin)))


(defn morph-points
  "Points with each morph's weighted delta applied, before skinning."
  [points morphs deltas]
  (reduce (fn [pts {:keys [delta weight]}]
            (let [offsets (get deltas delta)]
              (mapv (fn [point offset]
                      (mapv (fn [a b] (+ a (* (double weight) b)))
                            point offset))
                    pts offsets)))
          points
          morphs))


(defn place-points
  "Points through an instance placement."
  [points matrix]
  (mapv (fn [point] (point-through matrix point)) points))
