(ns yang.gui.stage1
  "Pure Stage 1 tree passes and application-owned widget state."
  (:require [clojure.string :as str]))


(defn- finite-number?
  [x]
  (and (number? x)
       (<= -1.7976931348623157e308 (double x) 1.7976931348623157e308)))


(defn- positive-finite?
  [x]
  (and (finite-number? x) (pos? (double x))))


(defn- clamp
  [lo hi x]
  (max lo (min hi x)))


(defn- node?
  [form]
  (and (vector? form) (keyword? (first form))))


(defn- parts
  [form]
  (if (map? (second form))
    [(first form) (second form) (subvec form 2)]
    [(first form) {} (subvec form 1)]))


(defn- diagnostic
  [code path]
  {:severity :warning :code code :path path})


(defn- valid-node-id?
  [id]
  (or (keyword? id) (and (string? id) (not (str/blank? id)))))


(defn- logical-id?
  [id]
  (or (valid-node-id? id) (symbol? id) (finite-number? id)))


(defn- child-id
  [owner & slot]
  (str "stage1/" (pr-str (into [owner] slot))))


(defn- with-flex
  [child flex]
  (if (node? child)
    (let [[tag attrs children] (parts child)]
      (into [tag (assoc attrs :flex (merge (when (map? (:flex attrs)) (:flex attrs)) flex))]
            children))
    [:gui/stack {:flex flex} child]))


(defn- border-pane
  [attrs _ path]
  (let [north (or (:north attrs) (:top attrs))
        south (or (:south attrs) (:bottom attrs))
        west (or (:west attrs) (:left attrs))
        east (or (:east attrs) (:right attrs))
        center (:center attrs)
        middle (when (or west center east)
                 (into [:gui/row (cond-> {:cross-align :stretch}
                                   center (assoc :flex {:grow 1}))]
                       (keep identity [west (when center (with-flex center {:grow 1})) east])))
        root (dissoc attrs :north :top :south :bottom :west :left :east :right :center)]
    [(into [:gui/column (merge {:cross-align :stretch} root)]
           (keep identity [north middle south]))
     (cond-> []
       (not (or north south middle)) (conj (diagnostic ::missing-border-slots path)))]))


(defn- axis-keys
  [horizontal?]
  (if horizontal? [:arrow-left :arrow-right] [:arrow-up :arrow-down]))


(defn- step-action
  [owner delta]
  {:action/id :gui.split/step :arguments {:pane-id owner :delta delta}})


(defn- split-pane
  [{:keys [orientation ratio min-ratio max-ratio divider-size node-id]
    :or {orientation :horizontal ratio 0.5 min-ratio 0.01 max-ratio 0.99 divider-size 6}
    :as attrs}
   children path]
  (let [valid-orientation? (#{:horizontal :vertical} orientation)
        horizontal? (not= :vertical orientation)
        valid-bounds? (and (finite-number? min-ratio) (finite-number? max-ratio)
                           (< 0 (double min-ratio)) (<= (double min-ratio) (double max-ratio))
                           (< (double max-ratio) 1))
        lo (if valid-bounds? (double min-ratio) 0.01)
        hi (if valid-bounds? (double max-ratio) 0.99)
        valid-ratio? (finite-number? ratio)
        ratio (clamp lo hi (if valid-ratio? (double ratio) 0.5))
        valid-size? (positive-finite? divider-size)
        size (if valid-size? divider-size 6)
        a (get attrs :first (first children))
        b (get attrs :second (second children))
        [backward forward] (axis-keys horizontal?)
        divider-id (child-id node-id :divider)
        divider
        [:rect (merge
                 {:node-id divider-id
                  :gui/focusable true
                  :a11y/role :separator
                  :a11y/label "Split pane divider"
                  :a11y/value {:min lo :max hi :now ratio}
                  :gui/cursor (if horizontal? :col-resize :row-resize)
                  :gui/style {:fill [0.5 0.5 0.5 1.0]}
                  :gui/touch-action :none
                  :gui/gestures [{:recognizer/id [divider-id :drag]
                                  :gesture/kind :drag
                                  :machine :dao.gui.event/pan
                                  :config {:axis (if horizontal? :x :y) :contacts 1}}]
                  :focus/input-map {:when-focused {backward (step-action node-id -0.05)
                                                   forward (step-action node-id 0.05)}}}
                 (if horizontal? {:width size :min-height 16} {:height size :min-width 16}))]
        root (dissoc attrs :orientation :ratio :min-ratio :max-ratio
                     :divider-size :first :second)]
    [[(if horizontal? :gui/row :gui/column)
      (merge {:cross-align :stretch} root)
      (with-flex a {:basis 0 :grow ratio})
      divider
      (with-flex b {:basis 0 :grow (- 1.0 ratio)})]
     (cond-> []
       (not valid-orientation?) (conj (diagnostic ::invalid-orientation path))
       (not valid-bounds?) (conj (diagnostic ::invalid-ratio-bounds path))
       (not valid-ratio?) (conj (diagnostic ::invalid-ratio path))
       (not valid-size?) (conj (diagnostic ::invalid-divider-size path))
       (nil? a) (conj (diagnostic ::missing-split-child (conj path :first)))
       (nil? b) (conj (diagnostic ::missing-split-child (conj path :second)))
       (> (count children) 2) (conj (diagnostic ::extra-split-children path)))]))


(defn- tab-id
  [owner id]
  (child-id owner :tab id))


(defn- tab-action
  [owner target]
  {:action/id :gui.tab/select
   :arguments {:pane-id owner :tab-id target :focus-id (tab-id owner target)}})


(defn- tab-button
  [owner scope active-id neighbors index {:keys [id label disabled?]}]
  (let [active? (= active-id id)
        label (if (string? label) label (str id))]
    [:gui/button (cond-> {:node-id (tab-id owner id)
                          :a11y/role :tab
                          :a11y/label label
                          :a11y/selected? active?
                          :a11y/states (cond-> #{(if active? :selected :unselected)}
                                         disabled? (conj :disabled))
                          :selected? active?
                          :disabled? (true? disabled?)
                          :focus/scope scope
                          :focus/order index}
                   (not disabled?)
                   (assoc :gui/focusable true
                          :focus/default? active?
                          :focus/input-map {:when-focused neighbors}
                          :action/id :gui.tab/select
                          :on-tap true))
     [:gui/text {:value label}]]))


(defn- collect-tabs
  [tabs path]
  (if (sequential? tabs)
    (reduce
      (fn [[accepted seen diagnostics] [i tab]]
        (let [id (:id tab)
              tab-path (conj path :tabs i)]
          (cond
            (not (and (map? tab) (logical-id? id)))
            [accepted seen (conj diagnostics (diagnostic ::invalid-tab tab-path))]

            (contains? seen id)
            [accepted seen (conj diagnostics (diagnostic ::duplicate-tab-id tab-path))]

            :else
            [(conj accepted (update tab :disabled? true?)) (conj seen id)
             (cond-> diagnostics
               (and (contains? tab :label) (not (string? (:label tab))))
               (conj (diagnostic ::invalid-tab-label tab-path))

               (and (contains? tab :disabled?) (not (boolean? (:disabled? tab))))
               (conj (diagnostic ::invalid-tab-disabled tab-path)))])))
      [[] #{} []] (map-indexed vector tabs))
    [[] #{} [(diagnostic ::invalid-tabs path)]]))


(defn- tab-neighbors
  [owner horizontal? enabled]
  (let [[backward forward] (axis-keys horizontal?)]
    (into {}
          (map (fn [previous id next-id]
                 [id {backward (tab-action owner previous)
                      forward (tab-action owner next-id)}])
               (cons (peek enabled) enabled)
               enabled
               (concat (rest enabled) [(first enabled)])))))


(defn- tab-pane
  [{:keys [node-id tabs active-tab placement keep-mounted?]
    :or {placement :top} :as attrs}
   _ path]
  (let [[tabs _ diagnostics] (collect-tabs tabs path)
        enabled (into [] (comp (remove :disabled?) (map :id)) tabs)
        requested? (some? active-tab)
        found? (boolean (some #(= active-tab %) enabled))
        active-id (if found? active-tab (first enabled))
        valid-placement? (#{:top :bottom :left :right} placement)
        horizontal? (not (#{:left :right} placement))
        scope (child-id node-id :tablist)
        neighbors (tab-neighbors node-id horizontal? enabled)
        bar (into [(if horizontal? :gui/row :gui/column)
                   {:node-id scope :a11y/role :tablist :focus/scope scope}]
                  (map-indexed
                    (fn [i tab]
                      (tab-button node-id scope active-id (get neighbors (:id tab)) i tab))
                    tabs))
        panels (into []
                     (keep (fn [{:keys [id content] :as tab}]
                             (let [active? (= active-id id)]
                               (when (or active? (true? (:keep-mounted? tab)) (true? keep-mounted?))
                                 [:gui/stack
                                  (cond-> {:node-id (child-id node-id :tabpanel id)
                                           :a11y/role :tabpanel
                                           :a11y/label (if (string? (:label tab)) (:label tab) (str id))}
                                    active? (assoc :flex {:grow 1})
                                    (not active?) (assoc :visible? false :managed? false
                                                         :max-width 0 :max-height 0))
                                  content]))))
                     tabs)
        root (dissoc attrs :tabs :active-tab :placement :keep-mounted?)]
    [(into [(if horizontal? :gui/column :gui/row) (merge {:cross-align :stretch} root)]
           (if (#{:bottom :right} placement) (conj panels bar) (into [bar] panels)))
     (cond-> diagnostics
       (not valid-placement?) (conj (diagnostic ::invalid-tab-placement path))
       (and requested? (not found?)) (conj (diagnostic ::unknown-active-tab path)))]))


(def ^:private expanders
  {:gui/border-pane border-pane
   :gui/split-pane split-pane
   :gui/tab-pane tab-pane})


(defn- depth-limit
  [ctx]
  (let [n (:max-depth ctx)]
    (if (and (integer? n) (<= 0 n 128)) n 128)))


(defn- expand-node
  [form aliases limit path depth seen]
  (cond
    (or (nil? form) (= [] form)) {:tree nil :diagnostics []}
    (> depth limit) {:tree nil :diagnostics [(diagnostic ::depth-limit path)]}
    (or (string? form) (finite-number? form) (boolean? form))
    {:tree [:gui/text {:value (str form)}] :diagnostics []}

    (not (node? form))
    {:tree nil :diagnostics [(diagnostic ::invalid-form path)]}

    :else
    (let [[tag attrs children] (parts form)
          alias (get aliases tag)
          expander (get expanders tag)]
      (cond
        (contains? seen tag)
        {:tree nil :diagnostics [(diagnostic ::expansion-cycle path)]}

        (keyword? alias)
        (expand-node (assoc form 0 alias) aliases limit path (inc depth) (conj seen tag))

        expander
        (let [id (:node-id attrs)
              attrs (assoc attrs :node-id
                           (cond
                             (valid-node-id? id) id
                             (valid-node-id? (:gui/id attrs)) (:gui/id attrs)
                             :else (child-id nil :path path)))
              [lowered diagnostics] (expander attrs children path)
              result (expand-node lowered aliases limit path (inc depth) (conj seen tag))]
          (update result :diagnostics
                  #(into (cond-> diagnostics
                           (and (some? id) (not (valid-node-id? id)))
                           (conj (diagnostic ::invalid-node-id path)))
                         %)))

        :else
        (reduce (fn [acc [i child]]
                  (let [{:keys [tree diagnostics]}
                        (expand-node child aliases limit (conj path i) (inc depth) #{})]
                    (cond-> (update acc :diagnostics into diagnostics)
                      (some? tree) (update :tree conj tree))))
                {:tree [tag attrs] :diagnostics []}
                (map-indexed vector children))))))


(defn expand
  "Lower Stage 1 forms into Stage 2 Hiccup plus path-qualified diagnostics.
   Context supports :max-depth (0–128) and pure-data :macro-aliases (tag → tag).
   Supply a stable :node-id on panes that can move within the tree."
  ([form] (expand form {}))
  ([form ctx]
   (expand-node form (:macro-aliases ctx) (depth-limit ctx) [] 0 #{})))


;; Resolve semantic style before peer-specific drawing and CSS lowering.

(def ^:private pseudo-classes
  ;; Selected is persistent state. The remaining order matches yang.html.
  [[:selected :selected] [:hover :hover] [:focus-visible :focused]
   [:active :pressed] [:invalid :invalid] [:disabled :disabled]])


(def ^:private token-categories
  {:fill :palette :background-color :palette :stroke :palette :color :palette
   :padding :spacing :gap :spacing :row-gap :spacing :column-gap :spacing
   :radius :radii :border-radius :radii :typography :typography :elevation :elevation})


(defn- theme-token
  [theme category value]
  (if (keyword? value) (get-in theme [category value] value) value))


(defn- resolve-tokens
  [theme categories props]
  (reduce-kv
    (fn [acc prop category]
      (if (contains? acc prop)
        (let [value (theme-token theme category (get acc prop))]
          (assoc acc prop
                 (if (and (#{:typography :elevation} category) (map? value)
                          (contains? value :color))
                   (update value :color #(theme-token theme :palette %))
                   value)))
        acc))
    props categories))


(defn- merge-theme
  [theme local]
  (if (map? local)
    (reduce-kv (fn [acc category tokens]
                 (if (map? tokens) (update acc category merge tokens) acc))
               theme local)
    theme))


(defn- into-states
  [states added]
  (if (or (set? added) (sequential? added)) (into states added) states))


(defn- interaction-states
  [attrs ctx]
  (let [id (:node-id attrs)
        a11y (:a11y/states attrs)
        states (-> #{}
                   (into-states (when (some? id) (get (:interaction-states ctx) id)))
                   (into-states (:interaction-states attrs))
                   (into-states (when (set? a11y) (filter #{:selected :disabled :invalid} a11y))))]
    (cond-> states
      (true? (:selected? attrs)) (conj :selected)
      (true? (:disabled? attrs)) (conj :disabled)
      (and (some? id) (= id (:focus-id ctx))) (conj :focused))))


(defn- resolve-style
  [attrs theme ctx]
  (if-not (map? (:gui/style attrs))
    (dissoc attrs :gui/style)
    (let [style (:gui/style attrs)
          states (interaction-states attrs ctx)
          base (apply dissoc style (mapcat identity pseudo-classes))
          [resolved native selected]
          (reduce (fn [[resolved native selected] [pseudo peer-key]]
                    (let [legacy (get style peer-key)
                          authored (get style pseudo)
                          overlay (merge (when (map? legacy) legacy)
                                         (when (map? authored) authored))]
                      (if (seq overlay)
                        (let [overlay (resolve-tokens theme token-categories overlay)]
                          [(if (or (contains? states pseudo) (contains? states peer-key))
                             (merge resolved overlay)
                             resolved)
                           (if (= pseudo :selected) native (assoc native peer-key overlay))
                           (if (= pseudo :selected) overlay selected)])
                        [resolved native selected])))
                  [(resolve-tokens theme token-categories base) {} nil] pseudo-classes)]
      (cond-> (assoc attrs :gui/style (merge resolved native))
        selected (assoc-in [:gui/pseudo-classes :selected] selected)))))


(defn- resolve-theme-node
  [form theme ctx depth]
  (cond
    (not (node? form)) form
    (> depth 128) nil
    :else
    (let [[tag attrs children] (parts form)
          local-theme (merge-theme theme (:gui/theme attrs))
          tokens (select-keys token-categories [:color :padding :gap :row-gap :column-gap])
          attrs (resolve-tokens local-theme tokens attrs)
          resolved (resolve-style attrs local-theme ctx)]
      (into [tag resolved]
            (map #(resolve-theme-node % local-theme ctx (inc depth)))
            children))))


(defn resolve-theme
  "Return a themed Stage 2 tree. Start each derivation from the authored tree.
   Context supplies :gui/theme, :interaction-states keyed by :node-id, and
   optional :focus-id. Node themes override inherited token definitions.
   Style precedence is base, selected, hover, focus-visible, active, invalid,
   disabled. Native overlays use the peer's :focused and :pressed keys.
   The selected declaration stays in :gui/pseudo-classes and is applied from
   semantic state because selection has no native CSS pseudo-class."
  ([form] (resolve-theme form {}))
  ([form ctx]
   (resolve-theme-node form (merge-theme {} (:gui/theme ctx)) ctx 0)))


;; Selection is keyed by logical row ID. Order is used only for navigation and
;; for computing ranges at the time a selection event is admitted.

(defn- ordered-ids
  [ids]
  (if (sequential? ids) (into [] (comp (filter logical-id?) (distinct)) ids) []))


(defn list-selection-model
  "Create empty selection state for an ordered sequence of logical row IDs.
   The default mode is :single. :multiple-interval is an alias for :multi."
  ([row-ids] (list-selection-model row-ids :single))
  ([row-ids mode]
   {:row-ids (ordered-ids row-ids)
    :mode (case mode
            (:none :single :single-interval :multi) mode
            :multiple-interval :multi
            :none)
    :anchor nil :lead nil :selected #{}}))


(defn reconcile-rows
  "Replace row order and retain selection, anchor and lead by surviving ID."
  [model row-ids]
  (let [ids (ordered-ids row-ids)
        present (set ids)]
    (assoc model :row-ids ids
           :selected (into #{} (filter present) (:selected model))
           :anchor (get present (:anchor model))
           :lead (get present (:lead model)))))


(defn- index-of
  [items item]
  (first (keep-indexed (fn [i candidate] (when (= item candidate) i)) items)))


(defn- row-range
  [ids a b]
  (let [i (index-of ids a)
        j (index-of ids b)]
    (if (and (some? i) (some? j))
      (into #{} (subvec ids (min i j) (inc (max i j))))
      #{})))


(defn- interval-hull
  [ids selection]
  (let [selected-in-order (filter selection ids)]
    (row-range ids (first selected-in-order) (last selected-in-order))))


(defn- toggle-row
  [{:keys [mode selected row-ids] :as model} id]
  (let [selected (cond
                   (contains? selected id)
                   (if (= :single-interval mode)
                     ;; Removing from the middle retains the preceding interval.
                     (let [i (index-of row-ids id)
                           before (into #{} (filter selected) (subvec row-ids 0 i))]
                       (interval-hull row-ids (if (seq before) before (disj selected id))))
                     (disj selected id))

                   (= :single mode) #{id}
                   (= :single-interval mode) (interval-hull row-ids (conj selected id))
                   :else (conj selected id))]
    (assoc model :selected selected :anchor id :lead id)))


(defn- select-row
  [{:keys [row-ids mode selected anchor lead] :as model} id shift? additive?]
  (cond
    (= :none mode) model
    (and shift? (#{:single-interval :multi} mode))
    (let [anchor (or anchor lead id)
          interval (row-range row-ids anchor id)
          selection (if additive? (into interval selected) interval)]
      (assoc model :selected (if (= :single-interval mode)
                               (interval-hull row-ids selection)
                               selection)
             :anchor anchor :lead id))
    additive? (toggle-row model id)
    :else (assoc model :anchor id :lead id :selected #{id})))


(defn- moved-row
  [{:keys [row-ids lead]} row-id offset]
  (if (some? row-id)
    row-id
    (when (and (seq row-ids) (integer? offset))
      (let [n (count row-ids)
            current (or (index-of row-ids lead) (if (neg? offset) n -1))
            next-index (clamp 0 (dec n) (+ current (clamp (- n) n offset)))]
        (nth row-ids (int next-index))))))


(defn reduce-selection
  "Apply a selection event with :op and, for row operations, :row-id.
   Shift extends from the anchor. Ctrl/Meta toggles membership, or adds a
   Shift range. Single-interval mode joins disjoint additions into one range.
   Move-lead accepts a :row-id or signed :offset and extends only with Shift.
   Select-all selects the lead (or first row) in single mode."
  [{:keys [row-ids mode lead] :as model}
   {:keys [op row-id shift? ctrl-or-meta? offset]}]
  (case op
    :clear (assoc model :anchor nil :lead nil :selected #{})
    :select (if (some? (index-of row-ids row-id))
              (select-row model row-id shift? ctrl-or-meta?)
              model)
    :toggle (if (and (not= :none mode) (some? (index-of row-ids row-id)))
              (toggle-row model row-id)
              model)
    :select-all (if-let [head (first row-ids)]
                  (case mode
                    :none model
                    :single (select-row model (or lead head) false false)
                    (assoc model :anchor head :lead (peek row-ids) :selected (set row-ids)))
                  model)
    :move-lead (let [id (moved-row model row-id offset)]
                 (if (some? (index-of row-ids id))
                   (if (and shift? (not= :none mode))
                     (select-row model id true ctrl-or-meta?)
                     (assoc model :lead id))
                   model))
    model))


;; Column layout and sort precedence are independent of row data.

(defn- width?
  [value]
  (and (finite-number? value) (<= 0 (double value))))


(defn- column-width
  [{:keys [min-width max-width]} value]
  (if (= :unbounded max-width)
    (max min-width value)
    (clamp min-width max-width value)))


(defn- normalize-column
  [{:keys [id label min-width max-width width resizable? visible? sortable?]
    :or {min-width 0 max-width :unbounded width 120
         resizable? true visible? true sortable? false}} path]
  (let [valid-min? (width? min-width)
        lo (if valid-min? min-width 0)
        valid-max? (or (= max-width :unbounded) (and (width? max-width) (<= lo max-width)))
        valid-width? (width? width)
        column {:id id :label (if (string? label) label (str id))
                :min-width lo :max-width (if valid-max? max-width :unbounded)
                :visible? (not (false? visible?)) :resizable? (not (false? resizable?))
                :sortable? (true? sortable?)}]
    [(assoc column :width (column-width column (if valid-width? width 120)))
     (cond-> []
       (not valid-min?) (conj (diagnostic ::invalid-column-min-width path))
       (not valid-max?) (conj (diagnostic ::invalid-column-max-width path))
       (not valid-width?) (conj (diagnostic ::invalid-column-width path)))]))


(defn table-column-model
  "Create an ordered column model with :sort-keys and input diagnostics.
   Width defaults to 120, with bounds 0 and :unbounded. An optional
   {:multi-sort? true} enables additive sort cycling by default."
  ([columns] (table-column-model columns {}))
  ([columns opts]
   (let [[accepted _ diagnostics]
         (if (sequential? columns)
           (reduce (fn [[accepted seen diagnostics] [i column]]
                     (let [id (:id column)
                           path [:columns i]]
                       (cond
                         (not (and (map? column) (logical-id? id)))
                         [accepted seen (conj diagnostics (diagnostic ::invalid-column path))]

                         (contains? seen id)
                         [accepted seen (conj diagnostics (diagnostic ::duplicate-column-id path))]

                         :else
                         (let [[column added] (normalize-column column path)]
                           [(conj accepted column) (conj seen id) (into diagnostics added)]))))
                   [[] #{} []] (map-indexed vector columns))
           [[] #{} [(diagnostic ::invalid-columns [:columns])]])]
     {:columns accepted :sort-keys [] :multi-sort? (true? (:multi-sort? opts))
      :diagnostics diagnostics})))


(defn- move-column
  [columns i destination]
  (let [column (nth columns i)
        remaining (into (subvec columns 0 i) (subvec columns (inc i)))
        j (int (clamp 0 (count remaining) destination))]
    (into (conj (subvec remaining 0 j) column) (subvec remaining j))))


(defn- cycle-sort
  [sort-keys id multi?]
  (let [i (index-of (map :id sort-keys) id)
        current (when (some? i) (nth sort-keys i))
        direction (case (:direction current) :asc :desc :desc nil :asc)
        key (when direction {:id id :direction direction})]
    (cond
      (not multi?) (if key [key] [])
      (nil? i) (conj sort-keys key)
      key (assoc sort-keys i key)
      :else (into (subvec sort-keys 0 i) (subvec sort-keys (inc i))))))


(defn reduce-columns
  "Apply {:op … :column-id …}. Resize takes :width, reorder takes :to-index
   in the full column order, and sort accepts a per-event :multi? override."
  [{:keys [columns multi-sort?] :as model}
   {:keys [op column-id width to-index] :as event}]
  (if-let [i (index-of (map :id columns) column-id)]
    (let [column (nth columns i)]
      (case op
        :resize-column (cond
                         (not (:resizable? column)) model
                         (not (width? width)) (update model :diagnostics conj
                                                      (diagnostic ::invalid-column-width [:columns i]))
                         :else (assoc-in model [:columns i :width] (column-width column width)))
        :reorder-column (if (integer? to-index)
                          (assoc model :columns (move-column columns i to-index))
                          model)
        :toggle-visibility (update-in model [:columns i :visible?] not)
        :cycle-sort (if (:sortable? column)
                      (update model :sort-keys cycle-sort column-id
                              (true? (get event :multi? multi-sort?)))
                      model)
        model))
    model))


(defn columns->grid-tracks
  "Project visible columns in display order into canonical fixed grid tracks."
  [model]
  (into [] (comp (filter :visible?) (map (fn [column] [:px (:width column)])))
        (:columns model)))
