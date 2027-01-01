(ns yang.postgraphics.wgpu.portal
  "Slice 0D Option A (architect ruling 1798829103000): every `:view/portal`
   in a top-left UI World lowers to its own isolated offscreen color
   (`:rgba8unorm-srgb`, `#{:render-attachment :sampled}`) and depth
   (`:depth32float`, `#{:render-attachment}`) render step with its own clear,
   delegated to `yang.postgraphics.wgpu.scene-world`, followed by one root
   composite render step that draws each portal's offscreen color as a
   scissor-clipped `fs_image` quad (premultiplied-over) in exact painter order
   between the surrounding 2D UI/HUD draws, which `yang.postgraphics.wgpu.draw2d`
   lowers one inter-portal run at a time so the ops interleave exactly.

   Lowering-time refusals A1-A7 are checked here or propagate from
   scene-world, always `{:status :refused :reason kw :diagnostics [...]}`
   with zero commands emitted. Submission-time refusals B1-B3 belong to the
   existing machinery (`composer/link`, `boundary/render-step`,
   `composer-flow/submit!`) and are not reimplemented."
  (:require [dao.host.bytes :as bytes]
            [dao.jing :as jing]
            [dao.nao.wgpu.command :as command]
            [dao.nao.wgpu.word :as word]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.world :as world]
            [yang.postgraphics.wgpu.draw2d :as draw2d]
            [yang.postgraphics.wgpu.scene :as scene]
            [yang.postgraphics.wgpu.scene-world :as scene-world]
            [yang.postgraphics.wgpu.shaders.draw2d :as shader]))


(def image-program-id
  "The root composite's textured quad program: shaders/draw2d `fs_image`
   behind `vs_main`, same 48-byte stride and group 0/1 bindings as fs_glyph."
  :draw2d/image)


(def default-max-portals
  "Per-frame portal cap. Bounds offscreen VRAM allocated per attempt."
  8)


(def ^:private root-formats
  #{:rgba8unorm-srgb :bgra8unorm-srgb})


(def ^:private hud-program-ids
  "The programs `draw2d/lower-ui-fragment` requires, in the order it requires."
  [:draw2d/solid :draw2d/glyph])


(def ^:private scene-kind?
  "Node kinds that belong behind a portal boundary: every `:scene/*` and
   `:light/*` kind."
  #(contains? #{"scene" "light"} (namespace %)))


(def ^:private ui-kind?
  "Node kinds that belong in a UI tree, never inside a scene (the set
   `scene-world` refuses as `:unsupported-ui-node`)."
  #{:ui/group :ui/image :vector/shape :text/paragraph :meta/region :view/surface :media/picture})


(def ^:private leaf?
  #(contains? #{:vector/shape :text/paragraph :meta/region} %))


(def ^:private portal-forbidden-fields
  "Fields a `:view/portal` cannot carry (draw2d refuses the same set)."
  [:mask :backdrop :shadow :portal])


(def ^:private isolated-group-keys
  "Group and portal fields that force an isolated or effect layer."
  [:mask :blur :shadow :backdrop])


;; ---------------------------------------------------------------------------
;; Refusal plumbing
;; ---------------------------------------------------------------------------

(defn- refuse!
  [reason path requirement evidence]
  (throw (ex-info (str "[" (name reason) "] " (name (or requirement :view/portal)))
                  {:reason reason :path path :requirement requirement
                   :evidence evidence})))


(defn- refused
  [ui-world e]
  (let [{:keys [reason path requirement evidence]} (ex-data e)]
    {:status :refused
     :reason (or reason :portal-lowering-error)
     :diagnostics [(profile/diagnostic :lowering (get ui-world world/world-key)
                                       (or path [:space])
                                       (or requirement :view/portal)
                                       (or reason :portal-lowering-error)
                                       (or evidence {:message (ex-message e)}))]}))


;; ---------------------------------------------------------------------------
;; Physical snapping: the rounding of draw2d physical-placements (Risk 4)
;; ---------------------------------------------------------------------------

(def ^:private max-target-extent 1.0e7)


(def ^:private micro-scale 1e6)


(defn- round-even-px
  [x]
  (let [v (double x)
        truncated (if (zero? v) 0 (long v))
        lower (if (< v truncated) (dec truncated) truncated)
        fraction (- v lower)]
    (if (or (> fraction 0.5) (and (== fraction 0.5) (odd? lower)))
      (inc lower)
      (if (zero? lower) 0 lower))))


(defn- exact-micro-ticks
  [x]
  (when (scene/finite-number? x)
    (let [v (double x)
          scaled (* v micro-scale)
          ticks (round-even-px scaled)
          diff (- scaled (double ticks))]
      (when (and (<= (scene/mabs v) 1.0e9) (<= (scene/mabs diff) 1.0e-6))
        ticks))))


(defn- canonical-coord
  [x]
  (if-let [t (exact-micro-ticks x)]
    (if (zero? t) 0.0 (/ (double t) micro-scale))
    (let [v (double x)]
      (if (zero? v) 0.0 v))))


(defn- add-canonical-coord
  [a b]
  (let [ta (exact-micro-ticks a)
        tb (exact-micro-ticks b)]
    (if (and (some? ta) (some? tb))
      (let [sum (+ ta tb)]
        (if (<= (scene/mabs sum) 1000000000000000)
          (if (zero? sum) 0.0 (/ (double sum) micro-scale))
          (+ (double a) (double b))))
      (+ (double a) (double b)))))


(defn- snap-px
  [coord s]
  (round-even-px (* (canonical-coord coord) (double s))))


(defn- snap-rect
  "Logical `[x y w h]` to the snapped `[x0 y0 (- x1 x0) (- y1 y0)]`, each edge
   rounded half to even exactly as draw2d snaps clip rects."
  [[x y w h] s]
  (let [x0 (double (snap-px x s))
        y0 (double (snap-px y s))
        x1 (double (snap-px (add-canonical-coord x w) s))
        y1 (double (snap-px (add-canonical-coord y h) s))]
    [x0 y0 (max 0.0 (- x1 x0)) (max 0.0 (- y1 y0))]))


(defn- physical-target-extent
  "draw2d's `physical-target-extent`: explicit integer `target-extent`, else
   logical extent times dpi-scale rounded half to even, preserved as exact
   integers `[pw ph]` so draw2d's integer? check agrees with portal quads.
   nil when unsafe."
  [width height s target-extent]
  (if (and (vector? target-extent) (= 2 (count target-extent))
           (every? #(and (integer? %) (pos? %) (<= % max-target-extent)) target-extent))
    [(long (nth target-extent 0)) (long (nth target-extent 1))]
    (let [sw (* (double width) (double s))
          sh (* (double height) (double s))]
      (when (and (<= sw max-target-extent) (<= sh max-target-extent))
        [(long (max 1 (round-even-px sw))) (long (max 1 (round-even-px sh)))]))))


(defn- resolve-space
  "The coordinate space every root composite op is authored in, decided by
   the same rule `draw2d/lower-ui-fragment` applies to HUD draws: a valid
   `:physical-placements` snaps at its dpi-scale onto the integer physical
   target extent; otherwise logical coordinates and the logical extent.
   Preserves the exact integer `:physical-target-extent` alongside the double
   `:target-extent` so portal quads and draw2d HUD runs always agree even
   when an explicit target extent differs from `logical * dpi-scale`.
   When `:target-extent` is supplied without `:physical-placements`, it is
   still recorded as `:surface-bounds` so Rule B3 catches portals exceeding a
   smaller configured surface."
  [ui-world {:keys [physical-placements target-extent]}]
  (let [[width height] (get-in ui-world [:space :extent])]
    (when-not (and (scene/finite-number? width) (scene/finite-number? height)
                   (pos? (double width)) (pos? (double height)))
      (refuse! :invalid-portal-extent [:space :extent] :extent {:extent [width height]}))
    (let [pp (when (draw2d/valid-physical-placements? physical-placements) physical-placements)
          s (if pp (double (:dpi-scale pp)) 1.0)
          phys (when pp (physical-target-extent width height s target-extent))
          explicit-surface (when (and (nil? pp)
                                      (vector? target-extent) (= 2 (count target-extent))
                                      (every? #(and (integer? %) (pos? %) (<= % max-target-extent)) target-extent))
                             [0.0 0.0 (double (nth target-extent 0)) (double (nth target-extent 1))])]
      (if phys
        {:dpi-scale s
         :target-extent [(double (nth phys 0)) (double (nth phys 1))]
         :physical-target-extent phys
         :surface-bounds nil}
        {:dpi-scale 1.0
         :target-extent [(double width) (double height)]
         :physical-target-extent nil
         :surface-bounds explicit-surface}))))


;; ---------------------------------------------------------------------------
;; Rectangles
;; ---------------------------------------------------------------------------

(defn- rect-empty?
  [[_x _y w h]]
  (not (and (pos? w) (pos? h))))


(defn- rect-intersect
  [[ax ay aw ah] [bx by bw bh]]
  (let [x0 (max ax bx) y0 (max ay by)
        x1 (min (+ ax aw) (+ bx bw)) y1 (min (+ ay ah) (+ by bh))]
    (when (and (< x0 x1) (< y0 y1))
      [x0 y0 (- x1 x0) (- y1 y0)])))


(defn- rect-within?
  [[ax ay aw ah] [bx by bw bh]]
  (and (>= ax bx) (>= ay by) (<= (+ ax aw) (+ bx bw)) (<= (+ ay ah) (+ by bh))))


(defn- clip-rect-violation
  "Returns `{:clip [...]}` when `:clip` is present and valid `[:rect [x y w h]]`,
   `{:clip nil}` when absent, or `{:violation [...]}` for any other clip shape."
  [node path reason]
  (let [clip (:clip node)]
    (cond
      (nil? clip) {:clip nil}
      (and (vector? clip) (= :rect (first clip)) (= 2 (count clip))
           (vector? (second clip)) (= 4 (count (second clip)))
           (every? scene/finite-number? (second clip)) (not (rect-empty? (second clip))))
      {:clip (mapv double (second clip))}
      :else {:violation [reason (conj path :clip) :clip {:clip clip}]})))


(defn- clip-rect-of
  "The `[x y w h]` a node's `[:rect ...]` clip names in its children's space,
   or nil when absent. Any other clip shape refuses with `reason`."
  [node path reason]
  (let [{:keys [clip violation]} (clip-rect-violation node path reason)]
    (when violation (apply refuse! violation))
    clip))


;; ---------------------------------------------------------------------------
;; Rule A2 (isolation) and Rule A3 (transform)
;; ---------------------------------------------------------------------------

(defn- chain-node-violation
  "Returns `[reason path requirement evidence]` if `node` violates Rule A2's
   opaque pass-through requirement, or nil."
  [node path]
  (let [blend (:blend node)
        canon (when blend (profile/canonical-blend-mode blend))
        opacity (:opacity node)
        culprits (vec (concat
                        (remove nil?
                                [(when (true? (:isolated? node)) :isolated?)
                                 (when (true? (:backdrop-root? node)) :backdrop-root?)
                                 (when (and (contains? node :opacity)
                                            (not (and (scene/finite-number? opacity)
                                                      (== 1.0 (double opacity)))))
                                   :opacity)
                                 (when (and (contains? node :blend) (not= :source-over canon)) :blend)])
                        (filter #(some? (get node %)) isolated-group-keys)))]
    (when (seq culprits)
      [:portal-in-isolated-group-unsupported path :opacity
       {:node-id (:id node) :op/kind (:op/kind node) :fields culprits}])))


(defn- check-chain-node
  "A `:ui/group` on a portal's ancestor chain, or the portal itself, must be
   an opaque pass-through: no isolation, opacity below 1, a blend other than
   source-over, or any mask/blur/shadow/backdrop effect."
  [node path]
  (when-let [v (chain-node-violation node path)]
    (apply refuse! v)))


(defn- translation-part
  "Returns `[tx ty]` if `part` is an identity or pure 2D translation transform
   form, or nil otherwise."
  [part]
  (when (and (vector? part) (keyword? (first part)))
    (let [op (first part)
          args (rest part)]
      (when (every? scene/finite-number? args)
        (case op
          :translate
          (when (and (#{2 3} (count args))
                     (or (= 2 (count args)) (== 0.0 (double (nth args 2)))))
            [(double (nth args 0)) (double (nth args 1))])

          :scale
          (when (and (#{2 3} (count args))
                     (every? #(== 1.0 (double %)) args))
            [0.0 0.0])

          (:rotate-x :rotate-y :rotate-z)
          (when (and (= 1 (count args)) (== 0.0 (double (first args))))
            [0.0 0.0])

          :quaternion
          (when (= 4 (count args))
            (let [[qx qy qz qw] (mapv double args)]
              (when (and (== 0.0 qx) (== 0.0 qy) (== 0.0 qz) (not (zero? qw)))
                [0.0 0.0])))

          :affine
          (when (= 6 (count args))
            (let [[a b c d tx ty] (mapv double args)]
              (when (and (== 1.0 a) (== 0.0 b) (== 0.0 c) (== 1.0 d))
                [tx ty])))

          :matrix9
          (when (= 9 (count args))
            (let [[m00 m01 m02 m10 m11 m12 m20 m21 m22] (mapv double args)]
              (when (and (== 1.0 m00) (== 0.0 m01)
                         (== 0.0 m10) (== 1.0 m11)
                         (== 0.0 m20) (== 0.0 m21) (== 1.0 m22))
                [m02 m12])))

          :matrix16
          (when (= 16 (count args))
            (let [[m0 m1 m2 m3 m4 m5 m6 m7 m8 m9 m10 m11 m12 m13 m14 m15] (mapv double args)]
              (when (and (== 1.0 m0) (== 0.0 m1) (== 0.0 m2) (== 0.0 m3)
                         (== 0.0 m4) (== 1.0 m5) (== 0.0 m6) (== 0.0 m7)
                         (== 0.0 m8) (== 0.0 m9) (== 1.0 m10) (== 0.0 m11)
                         (== 0.0 m14) (== 1.0 m15))
                [m12 m13])))

          nil)))))


(defn- translation-result
  "Returns `{:translation [tx ty]}` for identity/pure 2D translation, or
   `{:violation [...]}` for Rule A3."
  [node path]
  (let [t (:transform node)]
    (cond
      (nil? t) {:translation [0.0 0.0]}
      (and (vector? t) (= :compose (first t)))
      (let [parts (mapv translation-part (rest t))]
        (if (every? some? parts)
          {:translation (reduce (fn [[ax ay] [tx ty]] [(+ ax tx) (+ ay ty)]) [0.0 0.0] parts)}
          {:violation [:unsupported-portal-transform (conj path :transform) :transform
                       {:node-id (:id node) :transform t}]}))
      :else
      (if-let [xy (translation-part t)]
        {:translation xy}
        {:violation [:unsupported-portal-transform (conj path :transform) :transform
                     {:node-id (:id node) :transform t}]}))))


(defn- translation-of
  "The `[tx ty]` a node's transform contributes, or a Rule A3 refusal for
   anything beyond identity or a pure 2D translation."
  [node path]
  (let [{:keys [translation violation]} (translation-result node path)]
    (when violation (apply refuse! violation))
    translation))


;; ---------------------------------------------------------------------------
;; Rule A5: portal roots and cameras. Rule A1: nested portals.
;; ---------------------------------------------------------------------------

(defn- resolve-root
  "The scene World and the `:scene/group` node id a portal's `:root` names.
   An external root is a qualified keyword resolved against the caller's
   `:worlds` closure and must be that World's single root; an in-world root is
   a scoped reference into the UI World itself."
  [ui-world {:keys [worlds]} node path]
  (let [root (:root node)]
    (cond
      (qualified-keyword? root)
      (let [scene-world (get worlds root)]
        (when-not (and (map? scene-world) (map? (:nodes scene-world))
                       (= root (get scene-world world/world-key)))
          (refuse! :portal-root-unresolved (conj path :root) :root {:root root}))
        (let [root-id (first (:roots scene-world))]
          (when-not (and (= 1 (count (:roots scene-world))) (world/node-id? root-id))
            (refuse! :portal-root-unresolved (conj path :root) :root
                     {:root root :roots (:roots scene-world)}))
          (when-not (= :scene/group (get-in scene-world [:nodes root-id :op/kind]))
            (refuse! :portal-root-kind (conj path :root) :root {:root root :root-id root-id}))
          [scene-world root-id]))

      (and (vector? root) (= 2 (count root)) (qualified-keyword? (first root)) (world/node-id? (second root)))
      (let [[address id] root]
        (when-not (= address (get ui-world world/world-key))
          (refuse! :portal-root-unresolved (conj path :root) :root {:root root}))
        (when-not (get-in ui-world [:nodes id])
          (refuse! :portal-root-unresolved (conj path :root) :root {:root root}))
        (when-not (= :scene/group (get-in ui-world [:nodes id :op/kind]))
          (refuse! :portal-root-kind (conj path :root) :root {:root root}))
        [ui-world id])

      :else (refuse! :portal-root-unresolved (conj path :root) :root {:root root}))))


(defn- reachable
  "Every node reachable from `start` through scoped children, depth first."
  [scene-world start]
  (let [address (get scene-world world/world-key)]
    (loop [pending [start] seen #{} out []]
      (if-let [id (first pending)]
        (if (contains? seen id)
          (recur (next pending) seen out)
          (let [node (get-in scene-world [:nodes id])
                kids (->> (:children node)
                          (filter #(and (vector? %) (= 2 (count %)) (= address (first %))))
                          (map second))]
            (recur (into (vec (next pending)) kids) (conj seen id) (conj out id))))
        out))))


(defn- check-camera
  [scene-world root-id node path]
  (let [camera (:camera node)]
    (when-not (and (world/node-id? camera)
                   (= :scene/camera (get-in scene-world [:nodes camera :op/kind]))
                   (some #{camera} (reachable scene-world root-id)))
      (refuse! :portal-camera-unresolved (conj path :camera) :camera {:camera camera}))
    camera))


(defn- check-children
  "Rule A5: an external portal must omit :children; an in-world portal's
   :children must be present and equal to `[(:root node)]`, the gui
   emitter's inline shape."
  [node path external?]
  (let [present? (contains? node :children)
        children (:children node)]
    (if external?
      (when present?
        (refuse! :unsupported-portal-children (conj path :children) :children {:children children}))
      (when-not (and present? (= [(:root node)] children))
        (refuse! :unsupported-portal-children (conj path :children) :children {:children children})))))


(defn- world-contains-portal-or-ui?
  [w roots]
  (when (and (map? w) (map? (:nodes w)))
    (or (= :top-left (get-in w [:space :origin]))
        (boolean
          (some (fn [root-id]
                  (some (fn [id]
                          (let [k (get-in w [:nodes id :op/kind])]
                            (or (= :view/portal k) (ui-kind? k))))
                        (reachable w root-id)))
                roots)))))


(defn- panel-embeds-portal-or-ui?
  "True when a `:scene/panel`'s `:content` resolves to a World or node
   subgraph containing a `:view/portal` or 2D UI (Rule A1), rather than an
   ordinary non-UI/non-portal panel (Rule A6)."
  [panel-node ui-world scene-world worlds]
  (let [content (:content panel-node)
        lookup-world (fn [addr]
                       (cond
                         (= addr (get ui-world world/world-key)) ui-world
                         (= addr (get scene-world world/world-key)) scene-world
                         :else (get worlds addr)))]
    (cond
      (qualified-keyword? content)
      (when-let [w (lookup-world content)]
        (world-contains-portal-or-ui? w (:roots w)))

      (and (vector? content) (= 2 (count content))
           (qualified-keyword? (first content)) (world/node-id? (second content)))
      (when-let [w (lookup-world (first content))]
        (let [nid (second content)]
          (when (contains? (:nodes w) nid)
            (boolean
              (some (fn [id]
                      (let [k (get-in w [:nodes id :op/kind])]
                        (or (= :view/portal k) (ui-kind? k))))
                    (reachable w nid))))))

      (world/node-id? content)
      (when (contains? (:nodes scene-world) content)
        (boolean
          (some (fn [id]
                  (let [k (get-in scene-world [:nodes id :op/kind])]
                    (or (= :view/portal k) (ui-kind? k))))
                (reachable scene-world content))))

      :else false)))


(defn- check-nested
  "Rule A1: the resolved scene must not contain another portal or a
   `:scene/panel` embedding UI/portals. An ordinary `:scene/panel` is Rule
   A6's `:unsupported-scene-node`; a 2D UI node inside the scene is Rule A6's
   `:unsupported-ui-node`."
  [ui-world worlds scene-world root-id path]
  (let [hits (reduce (fn [acc id]
                       (let [node (get-in scene-world [:nodes id])
                             kind (:op/kind node)]
                         (cond
                           (= :view/portal kind) (update acc :portal #(or % id))
                           (= :scene/panel kind)
                           (if (panel-embeds-portal-or-ui? node ui-world scene-world worlds)
                             (update acc :embedded-panel #(or % id))
                             (update acc :panel #(or % id)))
                           (ui-kind? kind) (update acc :ui #(or % id))
                           :else acc)))
                     {}
                     (reachable scene-world root-id))]
    (when-let [inner (:portal hits)]
      (refuse! :nested-portal-unsupported (conj path :root) :root {:nested [:view/portal inner]}))
    (when-let [panel (:embedded-panel hits)]
      (refuse! :nested-portal-unsupported (conj path :root) :root {:nested [:scene/panel panel]}))
    (when-let [panel (:panel hits)]
      (refuse! :unsupported-scene-node (conj path :root) :root {:nested [:scene/panel panel]}))
    (when-let [ui (:ui hits)]
      (refuse! :unsupported-ui-node (conj path :root) :root
               {:reason :ui-inside-scene :node-id ui :op/kind (get-in scene-world [:nodes ui :op/kind])}))))


;; ---------------------------------------------------------------------------
;; Validation walk (Rules A1-A6)
;; ---------------------------------------------------------------------------

(defn- no-draw
  "A `:meta/region` draw2d lowers to nothing, under the occurrence id."
  [occ]
  {:id occ :op/kind :meta/region :op/meta {}})


(defn- walk-ui
  "Painter-order walk of the UI tree. Every visited node receives a synthetic
   occurrence id (a DFS counter), so a node that occurs more than once is
   masked per occurrence and the same HUD group can sit both before and after
   a portal. Accumulates `{:portals [...] :order [...] :occ-nodes {...}
   :path-occ {...} :occ-count n}`; `:order` interleaves HUD leaves and
   portals exactly as the root composite must draw them, leaves by occurrence
   id with their original `:node-id`. Ancestor group constraints (Rules A2, A3,
   A4 clip) are recorded on `:ui/group` and enforced only when a `:view/portal`
   descends from that group, so sibling HUD groups keep full 2D styling."
  [ui-world address {:keys [worlds target-extent surface-bounds dpi-scale depth-compare] :as ctx} nodes
   {:keys [translation clips ancestor-violation ancestors]} path node-ref acc]
  (let [node (get nodes (second node-ref))
        id (second node-ref)
        path (conj path id)
        kind (:op/kind node)
        occ (str "occ-" (:occ-count acc))
        acc (-> acc (update :occ-count inc) (assoc-in [:path-occ path] occ))]
    (when-not (map? node)
      (refuse! :unsupported-ui-node path :op/kind
               {:reason :unresolved-node-reference :reference node-ref}))
    (when (contains? ancestors id)
      (refuse! :unsupported-ui-node path :children {:reason :ui-cycle :node-id id}))
    (cond
      (= :ui/group kind)
      (let [a2-v (chain-node-violation node path)
            {group-t :translation t-v :violation} (translation-result node path)
            [tx ty] (or group-t [0.0 0.0])
            translation' [(+ (nth translation 0) tx) (+ (nth translation 1) ty)]
            {group-clip :clip clip-v :violation} (clip-rect-violation node path :unsupported-portal-clip)
            clips' (if group-clip
                     (conj clips [(+ (nth group-clip 0) (nth translation' 0))
                                  (+ (nth group-clip 1) (nth translation' 1))
                                  (nth group-clip 2) (nth group-clip 3)])
                     clips)
            violation' (or ancestor-violation a2-v t-v clip-v)
            ancestors' (conj ancestors id)
            acc' (reduce (fn [acc child]
                           (walk-ui ui-world address ctx nodes
                                    {:translation translation' :clips clips'
                                     :ancestor-violation violation' :ancestors ancestors'}
                                    path child acc))
                         acc (:children node))
            portal-ancestor? (> (count (:portals acc')) (count (:portals acc)))
            occ-node (cond-> (assoc node :id occ
                                    :children (mapv (fn [child] [address (get-in acc' [:path-occ (conj path (second child))])])
                                                    (:children node)))
                       ;; N4 / Rule A3: canonicalize admitted portal-path group transforms
                       ;; to [:translate tx ty] so draw2d/parse-transform always agrees.
                       (and portal-ancestor? (contains? node :transform) group-t)
                       (assoc :transform [:translate (nth group-t 0) (nth group-t 1)]))]
        (assoc-in acc' [:occ-nodes occ] occ-node))

      (= :view/portal kind)
      (let [index (count (:portals acc))]
        (when ancestor-violation
          (apply refuse! ancestor-violation))
        (when (true? (:cache-layer? node))
          (refuse! :unsupported-portal-interleaving (conj path :cache-layer?) :cache-layer? {:node-id id}))
        (when-let [field (first (filter #(contains? node %) portal-forbidden-fields))]
          (refuse! :unsupported-node-field (conj path field) field {:node-id id :field field}))
        (check-chain-node node path)
        (let [[tx ty] (translation-of node path)
              extent (:extent node)
              _ (when-not (and (vector? extent) (= 2 (count extent))
                               (every? #(and (scene/finite-number? %) (pos? (double %))) extent))
                  (refuse! :invalid-portal-extent (conj path :extent) :extent {:extent extent}))
              origin [(+ (nth translation 0) tx) (+ (nth translation 1) ty)]
              own-clip (clip-rect-of node path :unsupported-portal-clip)
              dest (snap-rect (into origin extent) dpi-scale)
              confining (vec (concat (map #(snap-rect % dpi-scale) clips)
                                     (when own-clip
                                       [(snap-rect (into [(+ (nth own-clip 0) (nth origin 0))
                                                          (+ (nth own-clip 1) (nth origin 1))]
                                                         (drop 2 own-clip))
                                                   dpi-scale)])))
              clipped (reduce (fn [r c] (if r (or (rect-intersect r c) [0.0 0.0 0.0 0.0]) r))
                              dest confining)
              target [0.0 0.0 (nth target-extent 0) (nth target-extent 1)]
              bound (if surface-bounds
                      (or (rect-intersect target surface-bounds) [0.0 0.0 0.0 0.0])
                      target)
              _ (when (and (not (rect-within? dest bound))
                           (or (empty? confining) (not (rect-within? clipped bound))))
                  (refuse! :portal-extent-out-of-bounds (conj path :extent) :extent
                           {:dest dest :target bound :clips confining}))
              effective (or (rect-intersect clipped bound) [0.0 0.0 0.0 0.0])
              _ (when (or (rect-empty? dest) (rect-empty? effective)
                          (< (nth effective 2) 1.0) (< (nth effective 3) 1.0))
                  (refuse! :invalid-portal-extent (conj path :extent) :extent
                           {:dest dest :clipped effective :reason :empty-after-clip}))
              external? (qualified-keyword? (:root node))
              [scene-world root-id] (resolve-root ui-world {:worlds worlds} node path)
              _ (check-children node path external?)
              _ (check-nested ui-world worlds scene-world root-id path)
              camera (check-camera scene-world root-id node path)
              portal {:index index
                      :id id
                      :path path
                      :root (:root node)
                      :scene-world scene-world
                      :root-id root-id
                      :camera camera
                      :extent extent
                      :dest-rect dest
                      :clip-rect effective
                      :depth-compare depth-compare}]
          (-> acc
              (assoc-in [:occ-nodes occ] (no-draw occ))
              (update :portals conj portal)
              (update :order conj {:kind :portal :index index :id id :node-id id}))))

      (leaf? kind)
      (-> acc
          (assoc-in [:occ-nodes occ] (assoc node :id occ))
          (update :order conj {:kind :leaf :id occ :node-id id :op/kind kind}))

      (scene-kind? kind)
      (refuse! :unsupported-portal-interleaving path kind
               {:reason :scene-node-without-portal-boundary :op/kind kind})

      :else (refuse! :unsupported-ui-node path kind {:op/kind kind}))))


(defn validate-portals
  "Validate every `:view/portal` of the top-left UI World `ui-world` against
   lowering-time Rules A1-A6 and the surface bounds (Rule B3's extent half),
   without emitting anything.

   opts: `:worlds` `{qualified-keyword <scene World>}` of external portal
   roots, `:max-portals` (default 8), `:physical-placements` (a yang.gui
   compile derivation; optional), `:target-extent` `[w h]` (optional) and
   `:depth-compare` (recorded on each portal).

   Answers `{:status :ok :portals [...] :order [...] :occurrence-world w
   :target-extent [w h] :dpi-scale s}`: each portal carries `:index` (painter
   order), `:dest-rect` (snapped `[x y w h]`, the offscreen extent) and
   `:clip-rect` (the scissor, after every confining rect clip), its resolved
   `:scene-world`, `:root-id` and `:camera`; `:order` is the painter order of
   HUD leaves (by occurrence id) and portals; `:occurrence-world` is the UI
   World with every node renamed to its occurrence id, portals replaced by
   no-draw regions, ready for draw2d. Or
   `{:status :refused :reason kw :diagnostics [...]}`."
  ([ui-world]
   (validate-portals ui-world {}))
  ([ui-world {:keys [max-portals] :as opts}]
   (try
     (let [space (resolve-space ui-world opts)
           address (get ui-world world/world-key)
           roots (vec (:roots ui-world))]
       (when-not (and (map? ui-world) (qualified-keyword? address) (map? (:nodes ui-world))
                      (seq roots) (every? world/node-id? roots) (= :top-left (get-in ui-world [:space :origin])))
         (refuse! :unsupported-ui-target [:space] :space
                  {:reason :top-left-ui-world-required :roots roots :space (:space ui-world)}))
       (let [{:keys [portals order occ-nodes path-occ]}
             (reduce (fn [acc root]
                       (walk-ui ui-world address (merge opts (select-keys space [:target-extent :surface-bounds :dpi-scale]))
                                (:nodes ui-world) {:translation [0.0 0.0] :clips [] :ancestor-violation nil :ancestors #{}}
                                [] [address root] acc))
                     {:portals [] :order [] :occ-nodes {} :path-occ {} :occ-count 0}
                     roots)
             cap (or max-portals default-max-portals)]
         (when (> (count portals) cap)
           (refuse! :portal-limit-exceeded [:view/portals] :max-portals
                    {:portals (count portals) :max-portals cap}))
         {:status :ok
          :portals portals
          :order order
          :occurrence-world (assoc ui-world
                                   :roots (mapv #(get path-occ [%]) roots)
                                   :nodes occ-nodes)
          :target-extent (:target-extent space)
          :physical-target-extent (:physical-target-extent space)
          :dpi-scale (:dpi-scale space)}))
     (catch #?(:cljd Object :cljs :default :default Exception) e
       (refused ui-world e)))))


;; ---------------------------------------------------------------------------
;; Programs
;; ---------------------------------------------------------------------------

(defn portal-programs
  "Static descriptors of the root composite programs in the shape
   `composer/link` expects in `:setup` (no epoch or request): `draw2d/solid`
   (fs_fill), `draw2d/glyph` (fs_glyph over the atlas) and `draw2d/image`
   (fs_image over a portal's offscreen color), all from the one
   `shaders/draw2d` emission `lower-ui-fragment` uses, so their digests match
   the settled static artifact."
  []
  (let [wgsl (shader/emit {:target :linear})
        base {:dao.nao.wgpu/op :dao.nao.wgpu/program
              :dao.nao.wgpu/wgsl wgsl
              :dao.nao.wgpu/digest (jing/blake3 wgsl)
              :dao.nao.wgpu/vertex [{:stride 48 :step :vertex
                                     :attrs [[0 0 :float32x3] [1 12 :float32x2] [3 32 :float32x4]]}]
              :dao.nao.wgpu/bindings [[[0 0] :uniform #{:vertex :fragment} {:min-size 192}]]}
        sampled (fn [program]
                  (update program :dao.nao.wgpu/bindings into
                          [[[1 0] :texture #{:fragment} {:sample :float :dim :2d}]
                           [[1 1] :sampler #{:fragment} {:kind :filtering}]]))]
    [(assoc base :dao.nao.wgpu/id :draw2d/solid)
     (assoc (sampled base) :dao.nao.wgpu/id :draw2d/glyph)
     (assoc (sampled base) :dao.nao.wgpu/id image-program-id)]))


;; ---------------------------------------------------------------------------
;; HUD runs: draw2d lowering of the leaves between portals
;; ---------------------------------------------------------------------------

(defn- resource?
  [c]
  (= :dao.nao.wgpu/resource (:dao.nao.wgpu/op c)))


(defn- hud-programs
  [programs]
  (vec (keep (fn [id] (first (filter #(= id (:dao.nao.wgpu/id %)) programs))) hud-program-ids)))


(defn- masked-world
  "The occurrence world with every leaf outside `keep` replaced by a no-draw
   `:meta/region`, so draw2d lowers exactly one HUD run under the unchanged
   group transforms and clips."
  [occurrence-world keep]
  (update occurrence-world :nodes
          (fn [nodes]
            (into {}
                  (map (fn [[id node]]
                         (let [kind (:op/kind node)]
                           (if (and (leaf? kind) (not (contains? keep id)))
                             [id (no-draw id)]
                             [id node]))))
                  nodes))))


(defn- hud-runs
  "The HUD leaf runs before the first portal, between consecutive portals and
   after the last one: `N+1` sets of occurrence ids for `N` portals."
  [order]
  (vec (reduce (fn [acc entry]
                 (if (= :portal (:kind entry))
                   (conj acc #{})
                   (update acc (dec (count acc)) conj (:id entry))))
               [#{}]
               order)))


(defn- lower-hud-run
  "One HUD run through draw2d as its own fragment under its run index (so
   resource ids never collide between runs): the resource setup and the
   root-step ops."
  [occurrence-world programs {:keys [attempt-id segment format physical-placements target-extent]}
   run-index leaf-ids]
  (let [res (draw2d/lower-ui-fragment (masked-world occurrence-world leaf-ids)
                                      {:segment [segment run-index]
                                       :attempt-id attempt-id
                                       :format format
                                       :programs (hud-programs programs)
                                       :clear nil
                                       :physical-placements physical-placements
                                       :target-extent target-extent})]
    (if (= :ok (:status res))
      {:status :ok
       :setup (vec (filter resource? (:setup (:fragment res))))
       :ops (vec (get-in res [:fragment :steps 0 :ops]))}
      res)))


;; ---------------------------------------------------------------------------
;; Portal composite quads
;; ---------------------------------------------------------------------------

(def ^:private premultiplied-over
  {:operation :add :src-factor :one :dst-factor :one-minus-src-alpha})


(defn- quad-vertices
  "Two triangles covering the destination rect, UVs mapping the whole
   offscreen color top-left to top-left (no V flip: the 3D attachment and
   the root target are both top-down), white modulator, opaque."
  [[x0 y0 w h]]
  (let [x1 (+ x0 w) y1 (+ y0 h)
        v (fn [px py u tv] [px py 0.0 u tv 0.0 0.0 1.0 1.0 1.0 1.0 1.0])]
    [(v x0 y0 0.0 0.0) (v x1 y0 1.0 0.0) (v x1 y1 1.0 1.0)
     (v x0 y0 0.0 0.0) (v x1 y1 1.0 1.0) (v x0 y1 0.0 1.0)]))


(defn- buffer-put
  [id usage data]
  {:dao.nao.wgpu/op :dao.nao.wgpu/resource
   :dao.nao.wgpu/action :put
   :dao.nao.wgpu/kind :buffer
   :dao.nao.wgpu/id id
   :dao.nao.wgpu/size (bytes/length data)
   :dao.nao.wgpu/usage (conj usage :copy-dst)
   :dao.nao.wgpu/data data
   :dao.nao.wgpu/next-revision [1 0]})


(defn- quad-setup-and-op
  "The Parameters and vertex buffer puts plus the `fs_image` op compositing
   portal `index`'s offscreen color `color-id` (sampled at the revision its
   render step wrote). Because offscreen attachments are allocated to the
   clipped destination extent `clip-rect` (with camera frustum cropped to the
   clipped sub-rect when partially clipped), the quad covers `clip-rect` with
   full [0,0]->[1,1] UVs and an exact integer scissor over `clip-rect`."
  [scope index {:keys [clip-rect]} color-id format [tw th]]
  (let [v-id (into scope [:portal index :quad])
        p-id (into scope [:portal index :parameters])
        transform (scene/mat4 (/ 2.0 tw) 0.0 0.0 0.0
                              0.0 (/ -2.0 th) 0.0 0.0
                              0.0 0.0 1.0 0.0
                              -1.0 1.0 0.0 1.0)
        params (scene/pack-f32-bytes (concat transform (repeat 16 0.0)
                                             [0.0 0.0 0.0 0.0] (repeat 4 0.0)
                                             (repeat 4 0.0) (repeat 4 0.0)))
        [sx sy sw sh] clip-rect
        scissor [(scene/mfloor sx) (scene/mfloor sy)
                 (scene/mfloor sw) (scene/mfloor sh)]]
    {:setup [(buffer-put v-id #{:vertex} (scene/pack-f32-bytes (mapcat identity (quad-vertices clip-rect))))
             (buffer-put p-id #{:uniform} params)]
     :op {:program image-program-id
          :entry {:vertex "vs_main" :fragment "fs_image"}
          :state {:topology :triangle-list :cull :none
                  :targets [{:format format
                             :blend {:color premultiplied-over :alpha premultiplied-over}}]}
          :vertices {0 {:resource v-id}}
          :bind {[0 0] {:resource p-id}
                 [1 0] {:resource color-id :revision [2 0]}
                 [1 1] {:sampler {:min :linear :mag :linear
                                  :address-u :clamp-to-edge :address-v :clamp-to-edge}}}
          :dao.nao.wgpu/stencil-reference 0
          :viewport [0.0 0.0 tw th 0.0 1.0]
          :scissor scissor
          :draw {:count 6}}}))


;; ---------------------------------------------------------------------------
;; Lowering
;; ---------------------------------------------------------------------------

(defn- dedupe-programs
  "First occurrence per program id, in first-occurrence order. An explicit
   vector accumulation: an `assoc`+`vals` fold only preserves insertion order
   on small JVM array-maps, not on CLJD hash maps, so the lowered setup order
   (and the frozen Gate-4 wire) would diverge per host."
  [programs]
  (vec (reduce (fn [acc p]
                 (if (some #(= (:dao.nao.wgpu/id %) (:dao.nao.wgpu/id p)) acc)
                   acc
                   (conj acc p)))
               [] programs)))


(defn lower-portal-fragment
  "Lower the top-left UI World `ui-world` into one composer fragment: one
   isolated offscreen render step per portal in painter order, then one root
   composite step drawing each portal's color as a scissor-clipped textured
   quad between the HUD runs draw2d lowers, all premultiplied-over.

   opts:
     :attempt-id            composer attempt (word/pair); with :segment it
                            scopes every resource id for retirement
     :segment               composer segment
     :format                root target format, :rgba8unorm-srgb or
                            :bgra8unorm-srgb (default :rgba8unorm-srgb)
     :programs              portal-programs plus scene-programs (default both)
     :clear                 root clear RGBA (linear) or nil to load the
                            preceding contents, so a sentinel survives untouched
     :worlds                external scene Worlds (Rule A5)
     :textures :closure     handed to scene-world for every portal (Rule A7)
     :depth-compare         command/enums :compare (default :less-equal)
     :max-portals           per-frame cap (default 8)
     :physical-placements   optional yang.gui compile derivation
     :target-extent         optional integer physical `[w h]`

   Answers `{:status :ok :resources [...] :fragment {:segment :setup :steps}
   :portals [...] :cpu {...} :diagnostics []}` or
   `{:status :refused :reason kw :diagnostics [...]}` with nothing emitted.
   `:cpu` carries the reference compositor's inputs: per portal the snapped
   rects and `scene-world/scene-world-cpu-draws` descriptors, plus the
   painter order."
  [ui-world opts]
  (try
    (let [{:keys [attempt-id segment format programs clear worlds textures closure
                  depth-compare max-portals physical-placements target-extent]
           :or {format :rgba8unorm-srgb
                depth-compare scene-world/default-depth-compare
                worlds {} textures {} closure {}}}
          opts
          programs (vec (or programs (into (portal-programs) (scene-world/scene-programs))))
          _ (when-not (and (some? segment) (word/pair? attempt-id))
              (refuse! :missing-ui-artifact [] :attempt-id {:attempt-id attempt-id :segment segment}))
          _ (when-not (contains? root-formats format)
              (refuse! :unsupported-ui-target [:space] :format {:format format}))
          _ (when-not (contains? (get command/enums :compare) depth-compare)
              (refuse! :unsupported-depth-compare [] :depth-compare {:depth-compare depth-compare}))
          validated (validate-portals ui-world {:worlds worlds
                                                :max-portals max-portals
                                                :physical-placements physical-placements
                                                :target-extent target-extent
                                                :depth-compare depth-compare})]
      (if (= :refused (:status validated))
        validated
        (let [{:keys [portals order occurrence-world target-extent physical-target-extent]} validated
              scope (into (vec attempt-id) [(jing/segment-key segment)])
              ;; One isolated offscreen step per portal, in painter order.
              ;; Offscreen attachments are allocated to the clipped destination
              ;; extent (`:clip-rect`); when partially clipped, a frustum crop
              ;; preserves the exact unclipped camera projection inside the clip.
              scenes (mapv (fn [{:keys [index camera root-id scene-world dest-rect clip-rect] :as portal}]
                             (let [[dx dy dw dh] dest-rect
                                   [cx cy cw ch] clip-rect
                                   clipped? (not= dest-rect clip-rect)
                                   res (scene-world/lower-scene-world
                                         scene-world root-id
                                         (cond-> {:camera-id camera
                                                  :extent [(long cw) (long ch)]
                                                  :scope (into scope [:portal index])
                                                  :textures textures
                                                  :closure closure
                                                  :depth-compare depth-compare
                                                  :programs []}
                                           clipped? (assoc :frustum-rect
                                                           {:dest [dw dh]
                                                            :offset [(- cx dx) (- cy dy)]})))]
                               {:portal portal :scene res}))
                           portals)
              scene-refusal (first (filter #(= :refused (:status (:scene %))) scenes))
              ;; HUD runs through draw2d, each its own fragment scope, receiving
              ;; the exact integer physical target extent so projection agrees
              ;; with portal quads.
              hud (map-indexed (fn [run-index leaf-ids]
                                 (lower-hud-run occurrence-world programs
                                                {:attempt-id attempt-id :segment segment :format format
                                                 :physical-placements physical-placements
                                                 :target-extent physical-target-extent}
                                                run-index leaf-ids))
                               (hud-runs order))
              hud-refusal (first (filter #(= :refused (:status %)) hud))]
          (if scene-refusal
            (select-keys (:scene scene-refusal) [:status :reason :diagnostics])
            (if hud-refusal
              (select-keys hud-refusal [:status :reason :diagnostics])
              (let [quads (mapv (fn [{{:keys [index dest-rect clip-rect]} :portal}]
                                  (quad-setup-and-op scope index {:dest-rect dest-rect :clip-rect clip-rect}
                                                     (into scope [:portal index :color]) format target-extent))
                                scenes)
                    setup (vec (concat (dedupe-programs programs)
                                       (mapcat #(filter resource? (:setup (:scene %))) scenes)
                                       (mapcat :setup quads)
                                       (mapcat :setup hud)))
                    steps (into (mapv #(get-in % [:scene :step]) scenes)
                                [{:kind :render
                                  :colors [(cond-> {:target :surface :load (if clear :clear :load) :store :store}
                                             clear (assoc :clear (mapv double clear)))]
                                  :ops (vec (mapcat (fn [i]
                                                      (into (:ops (nth hud i))
                                                            (when (< i (count quads)) [(:op (nth quads i))])))
                                                    (range (count hud))))}])]
                {:status :ok
                 :resources (vec (keep #(when (resource? %) (:dao.nao.wgpu/id %)) setup))
                 :fragment {:segment segment :setup setup :steps steps}
                 :portals (mapv (fn [{:keys [portal]}]
                                  (select-keys portal [:index :id :path :root :camera :dest-rect :clip-rect :depth-compare]))
                                scenes)
                 :cpu {:extent target-extent
                       :order order
                       :portals (mapv (fn [{:keys [portal scene]}]
                                        (assoc (select-keys portal [:index :id :dest-rect :clip-rect])
                                               :scene (scene-world/scene-world-cpu-draws scene)))
                                      scenes)}
                 :diagnostics []}))))))
    (catch #?(:cljd Object :cljs :default :default Exception) e
      (refused ui-world e))))
