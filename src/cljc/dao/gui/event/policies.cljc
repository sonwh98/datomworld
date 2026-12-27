;; Declarative focus, key-claim, InputMap/ActionMap, nested modal trap stack,
;; and capture-phase event-interception policies for dao.gui.event.
;;
;; All policies are pure EDN data on :meta/region :op/meta and explicit
;; reducer state — zero synchronous callbacks, zero hidden mutable state,
;; zero array-map, portable across CLJD, Jolt, CLJS, and CLJ.
;; Specification: docs/design/dao.gui.event.v2.md section 8,
;; docs/design/dao.star.v3.md sections 2.3 and 5 (star3-1).
(ns dao.gui.event.policies
  (:require [clojure.string :as str]
            [dao.gui.event.trace :as trace]))


;; ---------------------------------------------------------------------------
;; Policy metadata keys and extraction
;; ---------------------------------------------------------------------------

(def policy-meta-keys
  "Declarative interaction/focus/interception policy keys recognized on
  :meta/region :op/meta and path entries."
  #{:a11y/states :visible? :managed?
    :focus/order :focus/scope
    :focus/consumes-keys
    :focus/input-map :focus/action-map :focus/keymap-profile
    :focus/cycle-root :focus/trap? :focus/default? :focus/restore-id
    :event/intercept
    :scroll/can-scroll :foreign/id :gui/cursor})


(def ^:private safe-int-min -9007199254740991)
(def ^:private safe-int-max 9007199254740991)


(defn entry-meta
  "Effective policy metadata for one interaction-path entry.
  Node-metas serve as base; top-level policy keys on the entry and its
  explicit :op/meta override in order."
  [state entry]
  (let [node-id (:node-id entry)
        base (get-in state [:geometry :node-metas node-id])
        top-keys (select-keys entry policy-meta-keys)
        explicit (:op/meta entry)]
    (merge base top-keys explicit)))


(defn region-meta
  "Effective policy metadata for one presented region."
  [state region]
  (merge (get-in state [:geometry :node-metas (:node-id region)])
         (:op/meta region)))


(defn node-region
  "First presented region matching node-id, or nil."
  [state node-id]
  (when (some? node-id)
    (first (filter #(= node-id (:node-id %))
                   (get-in state [:geometry :regions])))))


(defn node-path
  "Resolved root-to-node interaction path for node-id in active geometry."
  [state node-id]
  (when (some? node-id)
    (if-let [region (node-region state node-id)]
      (let [p (vec (:interaction/path region))]
        (if (seq p)
          p
          [{:node-id node-id, :op/meta (region-meta state region)}]))
      (when-let [m (get-in state [:geometry :node-metas node-id])]
        [{:node-id node-id, :op/meta m}]))))


;; ---------------------------------------------------------------------------
;; Capture-phase :event/intercept evaluation
;; ---------------------------------------------------------------------------

(defn intercepts-family?
  "True when meta's :event/intercept set blocks the given event family
  (:pointer, :wheel, :keyboard, :text, :gamepad)."
  [meta family]
  (let [intercept (:event/intercept meta)]
    (and (set? intercept)
         (or (contains? intercept :all)
             (contains? intercept family)
             (and (= :text family) (contains? intercept :keyboard))
             (and (= :keyboard family) (contains? intercept :key))))))


(defn path-intercepts?
  "True when any entry along interaction path intercepts family in the
  capture phase."
  [state path family]
  (boolean
    (some (fn [entry]
            (intercepts-family? (entry-meta state entry) family))
          path)))


(defn region-intercepts?
  "True when region or any ancestor on its interaction path intercepts
  family in the capture phase."
  [state region family]
  (and (some? region)
       (or (intercepts-family? (region-meta state region) family)
           (path-intercepts? state (:interaction/path region) family))))


(defn focused-path-intercepts?
  "True when the currently focused node or any ancestor on its interaction
  path intercepts family."
  [state node-id family]
  (when (some? node-id)
    (if-let [path (node-path state node-id)]
      (path-intercepts? state path family)
      (intercepts-family? (get-in state [:geometry :node-metas node-id]) family))))


;; ---------------------------------------------------------------------------
;; Key normalization & :focus/consumes-keys
;; ---------------------------------------------------------------------------

(def ^:private key-code-aliases
  {:ArrowLeft :arrow-left,
   :ArrowRight :arrow-right,
   :ArrowUp :arrow-up,
   :ArrowDown :arrow-down,
   :Tab :tab,
   :Enter :enter,
   :Escape :escape,
   :Space :space,
   :Backspace :backspace,
   :Delete :delete,
   :Insert :insert,
   :Home :home,
   :End :end,
   :PageUp :page-up,
   :PageDown :page-down,
   :Shift :shift,
   :ShiftLeft :shift-left,
   :ShiftRight :shift-right})


(defn- camel->kebab
  [s]
  (let [chars (seq s)]
    (loop [cs chars, prev-lower? false, out []]
      (if (empty? cs)
        (apply str out)
        (let [c (first cs)
              cs-str (str c)
              lower (str/lower-case cs-str)
              upper? (and (not= cs-str lower) (= cs-str (str/upper-case cs-str)))
              digit? (and (>= (compare cs-str "0") 0) (<= (compare cs-str "9") 0))
              out' (cond-> out
                     (and (seq out)
                          (or (and upper? prev-lower?)
                              (and digit? prev-lower?)))
                     (conj "-")
                     true (conj lower))]
          (recur (rest cs) (not (or upper? digit? (= cs-str "-"))) out'))))))


(defn- normalize-key-code
  "Normalize a key code keyword into the portable kebab-case keyword
  vocabulary (e.g., :ArrowLeft -> :arrow-left, :KeyS -> :key-s)."
  [code]
  (cond
    (nil? code) nil
    (contains? key-code-aliases code) (get key-code-aliases code)
    (and (keyword? code) (nil? (namespace code)))
    (let [n (name code)
          lower (str/lower-case n)]
      (if (= n lower)
        code
        (keyword (camel->kebab n))))
    :else code))


(def ^:private key-claim-groups
  "Named key-claim sets usable inside :focus/consumes-keys."
  {:arrows #{:arrow-left :arrow-right :arrow-up :arrow-down},
   :horizontal-arrows #{:arrow-left :arrow-right},
   :vertical-arrows #{:arrow-up :arrow-down},
   :navigation #{:arrow-left :arrow-right :arrow-up :arrow-down
                 :home :end :page-up :page-down},
   :editing #{:arrow-left :arrow-right :arrow-up :arrow-down
              :home :end :backspace :delete :enter}})


(defn- consumes-key?
  "True when meta declares :focus/consumes-keys claiming key-code."
  [meta key-code]
  (let [claims (:focus/consumes-keys meta)]
    (when (and (set? claims) (some? key-code))
      (let [norm (normalize-key-code key-code)]
        (boolean
          (some (fn [claim]
                  (when (keyword? claim)
                    (let [c (normalize-key-code claim)]
                      (or (= :all c)
                          (= c norm)
                          (= claim key-code)
                          (contains? (get key-claim-groups c) norm)))))
                claims))))))


;; ---------------------------------------------------------------------------
;; Focus eligibility, total order, traps, and cycle roots
;; ---------------------------------------------------------------------------

(defn focus-order
  "Canonical §6.2 focus total order key: integer :focus/order ascending,
  nil last, then canonical pr-str of :node-id."
  [{:keys [order node-id]}]
  [(if (nil? order) 1 0) (or order 0) (pr-str node-id)])


(defn- entry-inactive?
  [m]
  (or (= false (:visible? m))
      (= false (:managed? m))
      (and (set? (:a11y/states m))
           (contains? (:a11y/states m) :disabled))))


(defn- path-inactive?
  [state path]
  (boolean (some #(entry-inactive? (entry-meta state %)) path)))


(defn- focusable-record
  "Extract a normalized focusable candidate record from a presented region,
  or nil if ineligible (not focusable, hidden, unmanaged, disabled,
  keyboard-intercepted, or out-of-range :focus/order)."
  [state region]
  (let [node-id (:node-id region)
        meta (region-meta state region)
        path (vec (:interaction/path region))
        order (:focus/order meta)
        states (:a11y/states meta)]
    (when (and (or (keyword? node-id) (string? node-id))
               (set? states)
               (contains? states :focusable)
               (not (entry-inactive? meta))
               (not (path-inactive? state path))
               (not (region-intercepts? state region :keyboard))
               (or (nil? order)
                   (and (integer? order)
                        (<= safe-int-min order safe-int-max))))
      (let [bounds (:bounds region)]
        {:node-id node-id,
         :order order,
         :scope (:focus/scope meta),
         :default? (boolean (:focus/default? meta)),
         :path path,
         :meta meta,
         :region region,
         :center (when (map? bounds)
                   [(+ (:x bounds) (* 0.5 (:width bounds)))
                    (+ (:y bounds) (* 0.5 (:height bounds)))])}))))


(defn eligible-focus-nodes
  "All eligible focusable nodes in active geometry, deduplicated by
  :node-id while preserving deterministic order."
  [state]
  (second
    (reduce (fn [[seen acc] region]
              (if-let [rec (focusable-record state region)]
                (let [id (:node-id rec)]
                  (if (contains? seen id)
                    [seen acc]
                    [(conj seen id) (conj acc rec)]))
                [seen acc]))
            [#{} []]
            (get-in state [:geometry :regions]))))


(defn active-trap
  "The currently active (innermost/topmost) focus trap on the stack, or nil."
  [state]
  (peek (vec (:focus-trap-stack state))))


(defn- path-contains-node?
  [path target-id]
  (and (some? target-id)
       (boolean (some #(= target-id (:node-id %)) path))))


(defn node-in-trap?
  "True when a region/focus-record (or [node-id path meta]) belongs to trap.
  When a structural :root-id is known on trap, structural membership (being
  the root or having root-id on the interaction path) is strictly required.
  Scope-label matching is used only for explicitly rootless scopes."
  ([state region-or-rec trap]
   (if (nil? trap)
     true
     (let [node-id (:node-id region-or-rec)
           path (or (:path region-or-rec) (:interaction/path region-or-rec) [])
           meta (or (:meta region-or-rec) (region-meta state region-or-rec))]
       (node-in-trap? state node-id path meta trap))))
  ([state node-id path meta trap]
   (if (nil? trap)
     true
     (let [root-id (:root-id trap)]
       (if (some? root-id)
         (or (= root-id node-id)
             (path-contains-node? path root-id))
         (let [scope (:scope trap)
               cycle-root (:cycle-root trap)
               trap-id (:id trap)
               path-metas (map #(entry-meta state %) path)]
           (boolean
             (or (and (some? scope)
                      (or (= scope (:focus/scope meta))
                          (some #(= scope (:focus/scope %)) path-metas)))
                 (and (or (keyword? cycle-root) (string? cycle-root))
                      (or (= cycle-root (:focus/scope meta))
                          (= cycle-root (:focus/cycle-root meta))
                          (some #(or (= cycle-root (:focus/scope %))
                                     (= cycle-root (:focus/cycle-root %)))
                                path-metas)))
                 (and (some? trap-id)
                      (or (= trap-id node-id)
                          (= trap-id (:focus/scope meta))
                          (= trap-id (:focus/cycle-root meta))
                          (path-contains-node? path trap-id)))))))))))


(defn focus-in-trap?
  "True when the stored focus node belongs to trap. Nil/false when focus is
  absent or its node no longer resolves in active geometry."
  [state trap]
  (when-let [fid (get-in state [:focus :node-id])]
    (let [path (or (node-path state fid) [])
          meta (or (when-let [r (node-region state fid)]
                     (region-meta state r))
                   (get-in state [:geometry :node-metas fid])
                   {})]
      (node-in-trap? state fid path meta trap))))


(defn innermost-cycle-root
  "Find the innermost non-trapped :focus/cycle-root containing focus-rec,
  or nil if none."
  [state focus-rec]
  (when focus-rec
    (let [path (vec (:path focus-rec))]
      (or (some (fn [entry]
                  (let [m (entry-meta state entry)
                        cr (:focus/cycle-root m)]
                    (when (and cr (not (entry-inactive? m)))
                      {:id (if (or (keyword? cr) (string? cr)) cr (:node-id entry)),
                       :root-id (:node-id entry),
                       :scope (:focus/scope m),
                       :cycle-root cr})))
                (reverse path))
          (let [m (:meta focus-rec)
                cr (:focus/cycle-root m)]
            (when cr
              {:id (if (or (keyword? cr) (string? cr)) cr (:node-id focus-rec)),
               :root-id (:node-id focus-rec),
               :scope (:focus/scope m),
               :cycle-root cr}))))))


(defn select-initial-focus
  "Deterministically pick the initial focus target from candidates:
  prefer :focus/default? true (tie-broken by §6.2 total order), otherwise
  first candidate in §6.2 total order."
  [candidates]
  (when (seq candidates)
    (let [defaults (filter :default? candidates)
          pool (if (seq defaults) defaults candidates)]
      (first (sort-by focus-order trace/edn-compare pool)))))


(defn- trap-descriptor-for-entry
  [entry meta depth paint-order ancestors]
  (when (and (true? (:focus/trap? meta))
             (not (entry-inactive? meta)))
    (let [cr (:focus/cycle-root meta)
          scope (:focus/scope meta)
          node-id (:node-id entry)
          container? (not (and (set? (:a11y/states meta))
                               (contains? (:a11y/states meta) :focusable)))
          trap-id (cond
                    (or (keyword? cr) (string? cr)) cr
                    (true? cr) node-id
                    (some? scope) scope
                    :else node-id)
          ;; Any node declaring :focus/cycle-root or any non-focusable
          ;; container establishes a structural root; focusable leaves
          ;; sharing only :focus/scope without :focus/cycle-root form a
          ;; rootless scope.
          root-id (cond
                    (some? cr) node-id
                    (some? scope) (when container? node-id)
                    :else node-id)]
      {:id trap-id,
       :root-id root-id,
       :scope scope,
       :cycle-root cr,
       :restore-id (:focus/restore-id meta),
       :depth depth,
       :paint-order (or paint-order 0),
       :ancestors (disj (set ancestors) node-id),
       :source :geometry})))


(defn- discover-geometry-traps
  "Scan active presented geometry and return a map {trap-id trap-record}
  for every visible, managed :focus/trap? true scope, including structural
  ancestor node ids for nesting reconciliation."
  [state]
  (let [merge-trap (fn [prev nxt]
                     (if (nil? prev)
                       nxt
                       {:id (:id prev),
                        :root-id (or (:root-id prev) (:root-id nxt)),
                        :scope (or (:scope prev) (:scope nxt)),
                        :cycle-root (or (:cycle-root prev) (:cycle-root nxt)),
                        :restore-id (or (:restore-id prev) (:restore-id nxt)),
                        :depth (max (:depth prev) (:depth nxt)),
                        :paint-order (max (:paint-order prev) (:paint-order nxt)),
                        :ancestors (into (or (:ancestors prev) #{})
                                         (:ancestors nxt)),
                        :source :geometry}))]
    (reduce
      (fn [acc region]
        (let [po (or (:paint-order region) 0)
              path (vec (:interaction/path region))
              acc' (second
                     (reduce-kv
                       (fn [[seen-ancs a] idx entry]
                         (let [m (entry-meta state entry)
                               a' (if-let [td (trap-descriptor-for-entry
                                                entry m idx po seen-ancs)]
                                    (update a (:id td) merge-trap td)
                                    a)]
                           [(conj seen-ancs (:node-id entry)) a']))
                       [#{} acc]
                       path))
              rm (region-meta state region)
              region-ancs (disj (set (map :node-id path)) (:node-id region))]
          (if-let [td (trap-descriptor-for-entry {:node-id (:node-id region)}
                                                 rm
                                                 (count path)
                                                 po
                                                 region-ancs)]
            (update acc' (:id td) merge-trap td)
            acc')))
      {}
      (get-in state [:geometry :regions]))))


(defn- order-geometry-traps
  "Order active traps respecting structural nesting (an ancestor trap always
  precedes its structural descendant trap), while preserving surviving stack
  order for non-nested siblings and ordering newly added traps by depth, paint
  order, and canonical EDN id. Same-root command/geometry twins sharing an id
  keep both lifecycles with the geometry record below its command twin, so
  popping the command leaves the presented geometry trap active; shared-id
  traps on distinct roots order by structural ancestry instead."
  [traps old-index-by-id]
  (let [v (vec traps)
        n (count v)
        sort-key (fn [i]
                   (let [t (nth v i)
                         old-idx (get old-index-by-id (:id t))]
                     [(if (some? old-idx) 0 1)
                      (or old-idx 0)
                      (if (= :command (:source t)) 1 0)
                      (:depth t)
                      (:paint-order t)
                      (:id t)]))
        ;; Map each trap position -> set of positions that are its structural
        ;; ancestors. Only self and same-root twins (one scope, ordered by the
        ;; source rank above) skip the dependency; distinct roots order by
        ;; ancestry even when their ids match.
        deps-map (into {}
                   (map (fn [i]
                          (let [t (nth v i)]
                            [i (into #{}
                                 (keep (fn [j]
                                         (let [other (nth v j)]
                                           (when (and (not= i j)
                                                      (not= (:root-id other) (:root-id t))
                                                      (some? (:root-id other))
                                                      (contains? (:ancestors t) (:root-id other)))
                                             j)))
                                       (range n)))]))
                   (range n)))]
    (loop [remaining (set (range n))
           emitted #{}
           out []]
      (if (empty? remaining)
        out
        (let [ready (filter (fn [i]
                              (every? emitted (get deps-map i)))
                            remaining)
              pool (if (seq ready) ready remaining)
              chosen (first (sort-by sort-key trace/edn-compare pool))]
          (recur (disj remaining chosen)
                 (conj emitted chosen)
                 (conj out (nth v chosen))))))))


(defn- command-trap-structural-context
  "Structural nesting context for a surviving command-pushed trap rooted at a
  node present in active geometry, or nil when the trap is rootless or its
  root is absent. The root may be a presented node or a path-only ancestor;
  the full root-to-owner interaction path is preferred over node-path (whose
  path-only fallback is a singleton that would drop the root's ancestors), so
  ancestors/depth/paint-order reconcile the trap by true structural order."
  [state trap]
  (when-let [root-id (:root-id trap)]
    (let [path (or (some (fn [region]
                           (let [p (vec (:interaction/path region))]
                             (when (path-contains-node? p root-id)
                               p)))
                         (get-in state [:geometry :regions]))
                   (node-path state root-id))]
      (when path
        (let [v (vec path)
              idx (first (keep-indexed (fn [i e]
                                         (when (= root-id (:node-id e)) i))
                                       v))
              prefix (if (some? idx) (subvec v 0 idx) v)]
          (assoc trap
                 :ancestors (disj (set (map :node-id prefix)) root-id)
                 :depth (or idx (count v))
                 :paint-order (or (:paint-order (node-region state root-id)) 0)))))))


(defn reconcile-traps-on-geometry
  "Reconcile :focus-trap-stack against newly installed geometry.
  Reorders rooted command traps and geometry traps together from current
  structural nesting so the innermost trap is always on top. A newly presented
  geometry trap taking top initializes focus for the incoming modal (even when
  the outgoing top is dismissed in the same frame); dismissal restoration is
  reserved for an outgoing top exposing a surviving scope or empty stack.
  Rootless command-pushed scopes sit above geometry traps unless dismissed
  explicitly."
  [state]
  (let [old-stack (vec (:focus-trap-stack state))
        old-top (peek old-stack)
        old-index-by-id (into {} (map-indexed (fn [i t] [(:id t) i]) old-stack))
        command-traps (filterv #(= :command (:source %)) old-stack)
        cmd-with-context (mapv (fn [t] [t (command-trap-structural-context state t)])
                               command-traps)
        rooted-cmds (mapv second (filterv #(some? (second %)) cmd-with-context))
        ;; Rootless scopes (and roots absent from geometry) keep explicit
        ;; stack-order precedence over geometry traps.
        unrooted-cmds (mapv first (filterv #(nil? (second %)) cmd-with-context))
        discovered (discover-geometry-traps state)
        ordered (order-geometry-traps (into (vec (vals discovered)) rooted-cmds)
                                      old-index-by-id)
        new-stack (into (vec ordered) unrooted-cmds)
        new-top (peek new-stack)
        old-stack-keys (set (map (juxt :id :source) old-stack))
        new-stack-keys (set (map (juxt :id :source) new-stack))
        old-top-key ((juxt :id :source) old-top)
        new-top-key ((juxt :id :source) new-top)
        ;; Identity includes :source so a shared-id command/geometry twin is
        ;; not mistaken for its sibling when detecting dismissal or pushes.
        old-top-dismissed? (and (some? old-top)
                                (not (contains? new-stack-keys old-top-key)))
        ;; A newly presented geometry trap taking top initializes focus for the
        ;; incoming modal even when the outgoing top is dismissed in the same
        ;; frame; a surviving geometry trap reclaiming top from a surviving
        ;; command scope also initializes. Dismissal restoration is reserved
        ;; for an outgoing top exposing a surviving scope (or empty stack).
        pushed? (and (some? new-top)
                     (= :geometry (:source new-top))
                     (not= old-top-key new-top-key)
                     (or (not (contains? old-stack-keys new-top-key))
                         (not old-top-dismissed?)))]
    {:state (if (seq new-stack)
              (assoc state :focus-trap-stack new-stack)
              (dissoc state :focus-trap-stack)),
     :event (cond
              pushed? :pushed
              (and old-top-dismissed?
                   (not= old-top-key new-top-key))
              :popped
              :else :unchanged),
     :dismissed (when old-top-dismissed? old-top),
     :active new-top}))


(defn resolve-restored-focus
  "Resolve focus target after dismissing a trapped scope.
  Uses the explicit :focus/restore-id when supplied and eligible in the
  newly active scope; otherwise applies the prescribed deterministic
  in-scope fallback (preferring :focus/default? then §6.2 first focusable)."
  [state dismissed new-active-trap]
  (let [all-nodes (eligible-focus-nodes state)
        candidates (if new-active-trap
                     (filterv #(node-in-trap? state % new-active-trap) all-nodes)
                     all-nodes)
        restore-id (:restore-id dismissed)
        restored (when (some? restore-id)
                   (first (filter #(= restore-id (:node-id %)) candidates)))]
    (or restored (select-initial-focus candidates))))


;; ---------------------------------------------------------------------------
;; Pure-data OS Keymap Profiles & Focus-Scoped InputMap / ActionMap
;; ---------------------------------------------------------------------------

(def ^:private lock-modifiers
  #{:caps-lock :num-lock :scroll-lock})


(def ^:private primary-modifier-aliases
  #{:primary :cmd-or-ctrl :accel :shortcut})


(defn normalize-keymap-profile
  "Normalize a pure-data OS keymap profile specification into
  {:profile k :primary <:meta|:control> :word <:alt|:control>}."
  [spec]
  (cond
    (map? spec)
    (let [primary (if (keyword? (:primary spec)) (:primary spec) :control)]
      (merge {:profile primary,
              :primary primary,
              :word (if (= :meta primary) :alt :control)}
             spec))
    (contains? #{:meta :macos :darwin :mac} spec)
    {:profile :meta, :primary :meta, :word :alt}
    (contains? #{:control :ctrl :windows :linux :default nil} spec)
    {:profile :control, :primary :control, :word :control}
    :else
    {:profile :control, :primary :control, :word :control}))


(defn- active-keymap-profile
  "Resolve the active pure-data keymap profile from node-meta, explicit
  state setting, or active input profile."
  [state node-meta]
  (let [latest-id (:latest-profile-id state)
        prof (get-in state [:profiles latest-id])
        spec (or (:focus/keymap-profile node-meta)
                 (:keymap-profile state)
                 (:keymap/profile prof)
                 (get-in prof [:thresholds :keymap/primary-modifier])
                 :control)]
    (normalize-keymap-profile spec)))


(defn- normalize-scope-key
  "Normalize Swing-style and idiomatic focus scope keywords."
  [k]
  (case k
    (:when-focused :WHEN_FOCUSED) :when-focused
    (:when-ancestor :WHEN_ANCESTOR :WHEN_ANCESTOR_OF_FOCUSED_COMPONENT) :when-ancestor
    (:when-in-window :WHEN_IN_WINDOW :WHEN_IN_FOCUSED_WINDOW) :when-in-window
    nil))


(defn- valid-modifiers-set?
  [mods]
  (and (set? mods) (every? keyword? mods)))


(defn- sanitize-binding
  "Validate one InputMap binding record; returns nil on malformed metadata
  rather than throwing during reduction."
  [b]
  (when (map? b)
    (let [k (or (:key b) (:code b))
          has-mods? (contains? b :modifiers)
          mods (if has-mods? (:modifiers b) #{})
          action (or (:action b) (:action/id b))]
      (when (and (keyword? k)
                 (valid-modifiers-set? mods)
                 (keyword? action))
        (assoc b :key k, :modifiers mods, :action action)))))


(defn- normalize-stroke-entry
  [stroke action]
  (let [binding-map (cond
                      (map? stroke) stroke
                      (and (vector? stroke) (<= 1 (count stroke) 2))
                      {:key (first stroke),
                       :modifiers (if (= 2 (count stroke)) (second stroke) #{})}
                      (keyword? stroke) {:key stroke, :modifiers #{}}
                      :else nil)]
    (when binding-map
      (let [merged (merge {:modifiers #{}}
                          binding-map
                          (cond
                            (map? action)
                            {:action (or (:action/id action) (:action action)),
                             :action-inline action}
                            (keyword? action)
                            {:action action}
                            :else nil))]
        (sanitize-binding merged)))))


(defn- scope-bindings
  "Extract deterministically ordered valid binding entries for target-scope
  from an :focus/input-map value, ignoring malformed entries safely."
  [input-map target-scope]
  (when (map? input-map)
    (let [matching-keys (->> (keys input-map)
                             (filter #(= target-scope (normalize-scope-key %)))
                             (sort trace/edn-compare))]
      (into []
            (mapcat (fn [k]
                      (let [v (get input-map k)]
                        (cond
                          (vector? v) (keep sanitize-binding v)
                          (map? v) (keep (fn [[stroke action]]
                                           (normalize-stroke-entry stroke action))
                                         (sort-by first trace/edn-compare (seq v)))
                          :else nil))))
            matching-keys))))


(defn- expand-binding-modifiers
  [mods profile]
  (into #{}
        (map (fn [m]
               (cond
                 (contains? primary-modifier-aliases m) (:primary profile)
                 (= :word m) (:word profile)
                 :else m)))
        mods))


(defn- modifiers-match?
  [binding-mods event-mods profile]
  (when (valid-modifiers-set? (or binding-mods #{}))
    (let [expected (expand-binding-modifiers (or binding-mods #{}) profile)
          ignored-locks (into #{} (remove expected) lock-modifiers)
          actual (into #{} (remove ignored-locks) (or event-mods #{}))]
      (= expected actual))))


(defn valid-action-id?
  "True for a valid action identity: a keyword or a non-empty string.
  Shared by compiler admission (yang.gui) and reducer lookup so malformed
  action definitions can never claim a keystroke."
  [id]
  (or (keyword? id)
      (and (string? id) (not= "" id))))


(defn- valid-action-def-map?
  "Strict shape check for a map action definition: :enabled? must be a strict
  boolean and :action/id a valid action identity whenever present."
  [m]
  (and (or (not (contains? m :enabled?)) (boolean? (:enabled? m)))
       (or (not (contains? m :action/id)) (valid-action-id? (:action/id m)))))


(defn- resolve-action-def
  "Resolve action-key against owner and ancestor :focus/action-map maps.
  Preserves the distinction between an absent action (defaults to enabled)
  and an explicitly disabled action ({:save false} or {:save {:enabled? false}}).
  Malformed definitions (invalid :action/id or non-boolean :enabled?) resolve
  to nil so the binding never claims the keystroke."
  [binding owner-meta ancestor-metas]
  (let [action-key (:action binding)
        inline (:action-inline binding)
        entry (some (fn [m]
                      (let [am (:focus/action-map m)]
                        (when (map? am)
                          (find am action-key))))
                    (cons owner-meta ancestor-metas))]
    (cond
      (not (keyword? action-key)) nil
      (map? inline) (when (and (valid-action-def-map? inline)
                               (not= false (:enabled? inline)))
                      (merge {:action/id action-key, :enabled? true} inline))
      (false? inline) nil
      (some? entry)
      (let [raw (val entry)]
        (cond
          (false? raw) nil
          (nil? raw) nil
          (true? raw) {:action/id action-key, :enabled? true}
          (map? raw) (when (and (valid-action-def-map? raw)
                                (not= false (:enabled? raw)))
                       (merge {:action/id action-key, :enabled? true} raw))
          :else nil))
      :else {:action/id action-key, :enabled? true})))


(defn- match-scope-in-meta
  [state owner-id owner-meta ancestor-metas scope key-code event-mods]
  (let [norm-code (normalize-key-code key-code)
        profile (active-keymap-profile state owner-meta)
        bindings (scope-bindings (:focus/input-map owner-meta) scope)]
    (some (fn [b]
            (when (and (= norm-code (normalize-key-code (:key b)))
                       (modifiers-match? (:modifiers b) event-mods profile))
              (when-let [action-def (resolve-action-def b owner-meta ancestor-metas)]
                {:claimed? true,
                 :source :input-map,
                 :scope scope,
                 :node-id owner-id,
                 :action-def action-def,
                 :keymap-profile profile})))
          bindings)))


(defn- window-candidate-nodes
  "Eligible nodes for :when-in-window binding lookup. Every owner (both
  regions and ancestor path entries) is evaluated with its full root-to-owner
  prefix path for eligibility, capture-phase interception, and active modal
  membership BEFORE deduplicating candidates."
  [state trap]
  (let [consider (fn [[seen acc] owner-id prefix-path owner-meta]
                   (if (and (some? owner-id)
                            (not (contains? seen owner-id))
                            (some? (:focus/input-map owner-meta))
                            (not (entry-inactive? owner-meta))
                            (not (path-inactive? state prefix-path))
                            (not (intercepts-family? owner-meta :keyboard))
                            (not (path-intercepts? state prefix-path :keyboard))
                            (node-in-trap? state owner-id prefix-path owner-meta trap))
                     [(conj seen owner-id)
                      (conj acc {:node-id owner-id,
                                 :order (:focus/order owner-meta),
                                 :meta owner-meta,
                                 :path prefix-path})]
                     [seen acc]))
        [_ all-nodes]
        (reduce
          (fn [acc-pair region]
            (let [full-path (vec (:interaction/path region))
                  rid (:node-id region)
                  rmeta (region-meta state region)
                  region-path (if (seq full-path)
                                full-path
                                [{:node-id rid, :op/meta rmeta}])
                  ;; Evaluate the region itself with its full root-to-region path
                  after-region (consider acc-pair rid region-path rmeta)]
              ;; Evaluate every ancestor entry with its full root-to-owner prefix
              (reduce-kv
                (fn [pair idx entry]
                  (let [eid (:node-id entry)
                        prefix (subvec full-path 0 (inc idx))
                        emeta (entry-meta state entry)]
                    (consider pair eid prefix emeta)))
                after-region
                full-path)))
          [#{} []]
          (get-in state [:geometry :regions]))]
    (vec (sort-by focus-order trace/edn-compare all-nodes))))


(defn- clip-path-to-trap
  "When a focus trap is active, keep only the suffix of path starting at
  (and including) the trap root so :when-ancestor never escapes the modal."
  [state path trap]
  (if (nil? trap)
    (vec path)
    (let [v (vec path)
          root-id (:root-id trap)
          idx (when (some? root-id)
                (first (keep-indexed (fn [i e]
                                       (when (= root-id (:node-id e)) i))
                                     v)))]
      (if (some? idx)
        (subvec v idx)
        (into []
              (keep-indexed (fn [i entry]
                              (let [prefix (subvec v 0 (inc i))]
                                (when (node-in-trap? state (:node-id entry) prefix
                                                     (entry-meta state entry) trap)
                                  entry))))
              v)))))


(defn resolve-keyboard-policy
  "Step 5 of §8.2: evaluate policy claims in §8.1 priority order against the
  event's validated focus target (nil for unfocused :focus-id nil packets):
    1. Focused node :focus/consumes-keys claim (suppresses bindings & traversal)
    2. Focused node :when-focused InputMap/ActionMap binding
    3. Focused path :when-ancestor InputMap/ActionMap binding (clipped to active trap)
    4. Active scope / window :when-in-window InputMap/ActionMap binding
  Unfocused packets (:focus-id nil) skip steps 1-3 and evaluate only step 4.

  Returns {:claimed? false} or a claim map describing either
  :source :consumes-keys or :source :input-map with :action-def."
  [state event focused-node-id]
  (let [key-code (get-in event [:key :code])
        modifiers (:modifiers event)
        focused-id (when (some? (:focus-id event)) focused-node-id)
        trap (active-trap state)
        f-path (when (some? focused-id) (node-path state focused-id))
        f-meta (when (some? focused-id)
                 (or (when-let [r (node-region state focused-id)]
                       (region-meta state r))
                     (get-in state [:geometry :node-metas focused-id])))
        focused-in-trap? (and (some? focused-id)
                              (node-in-trap? state focused-id (or f-path []) (or f-meta {}) trap))
        clipped-path (when focused-in-trap?
                       (clip-path-to-trap state (or f-path []) trap))
        ancestor-metas (when (seq clipped-path)
                         (mapv #(entry-meta state %) (reverse clipped-path)))]
    (or
      ;; 1. Focused node :focus/consumes-keys claim (highest priority per §8.1)
      (when (and focused-in-trap? (consumes-key? f-meta key-code))
        {:claimed? true,
         :source :consumes-keys,
         :node-id focused-id,
         :key-code (normalize-key-code key-code)})
      ;; 2. Focused node :when-focused InputMap binding
      (when focused-in-trap?
        (match-scope-in-meta state focused-id f-meta (rest (or ancestor-metas []))
                             :when-focused key-code modifiers))
      ;; 3. :when-ancestor along focused path (innermost to outermost, within active trap)
      (when (seq clipped-path)
        (let [rev-path (vec (reverse clipped-path))]
          (loop [i 0]
            (when (< i (count rev-path))
              (let [entry (nth rev-path i)
                    em (entry-meta state entry)
                    outer-metas (mapv #(entry-meta state %) (subvec rev-path (inc i)))]
                (or (match-scope-in-meta state (:node-id entry) em outer-metas
                                         :when-ancestor key-code modifiers)
                    (recur (inc i))))))))
      ;; 4. :when-in-window across active trap scope / window
      (some (fn [{:keys [node-id meta path]}]
              (let [outer (mapv #(entry-meta state %) (rest (reverse path)))]
                (match-scope-in-meta state node-id meta outer
                                     :when-in-window key-code modifiers)))
            (window-candidate-nodes state trap))
      ;; Unclaimed -> proceed to Step 6 default Tab / spatial navigation
      {:claimed? false})))


(defn action-dispatches
  "Build canonical pure-data action dispatch outputs (and subscriber fan-out)
  for a matched InputMap/ActionMap binding."
  [state event {:keys [node-id scope action-def keymap-profile]}]
  (let [action-dispatch {:dispatch/kind :dao.gui.event/action,
                         :action/id (:action/id action-def),
                         :node-id node-id,
                         :focus-id (:focus-id event),
                         :focused-node-id (:node-id event),
                         :scope scope,
                         :key (:key event),
                         :modifiers (:modifiers event),
                         :keymap/profile (:primary keymap-profile),
                         :arguments (or (:arguments action-def) {}),
                         :event event}
        sub-dispatches
        (into []
              (keep (fn [sub-id]
                      (let [sub (get-in state [:subscriptions sub-id])]
                        (when (and (= :action (:event-kind sub))
                                   (or (= (:node-id sub) node-id)
                                       (= (:node-id sub) (:node-id event))))
                          {:dispatch/kind :dao.gui.event/subscriber,
                           :subscription/id (:subscription/id sub),
                           :subscriber/id (:subscriber/id sub),
                           :node-id (:node-id sub),
                           :event-kind :action,
                           :event action-dispatch}))))
              (:subscription-order state))]
    (into [action-dispatch] sub-dispatches)))
