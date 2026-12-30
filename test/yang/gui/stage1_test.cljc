(ns yang.gui.stage1-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [dao.postgraphics.geometry :as geometry]
            [yang.gui :as gui]
            [yang.gui.stage1 :as stage1]
            [yang.html :as html]))


(def ^:private caps
  {:postgraphics/version 6
   :viewport-size [640 480]
   :measure-text (fn [{:text/keys [value font-size]}]
                   {:width (* (count value) font-size 0.6)
                    :height (* font-size 1.2)
                    :ascent font-size :descent (* font-size 0.2)})})


(defn- check-peers
  [tree]
  (let [{:keys [world diagnostics]} (gui/compile tree nil {} caps)
        web (html/render tree {:occurrence "stage1-test"})]
    (is (empty? diagnostics) (pr-str diagnostics))
    (is (empty? (:diagnostics web)) (pr-str (:diagnostics web)))
    (is (map? world))
    {:world world :web web}))


(defn- checked-expansion
  [form]
  (let [{:keys [tree diagnostics]} (stage1/expand form)]
    (is (empty? diagnostics) (pr-str diagnostics))
    tree))


(def ^:private block [:rect {:width 30 :height 25}])


(deftest border-pane-expansion
  (let [tree (checked-expansion [:gui/border-pane
                                 {:node-id :shell :width 200 :height 100
                                  :top "North" :bottom "South" :left "West" :right "East"
                                  :center [:rect {:flex {:shrink 0} :width 30 :height 25}]}])
        [_ attrs north middle south] tree
        [_ middle-attrs west center east] middle
        {:keys [web]} (check-peers tree)]
    (is (= :gui/column (first tree)))
    (is (= :shell (:node-id attrs)))
    (is (= [:gui/row {:cross-align :stretch :flex {:grow 1}}] [(first middle) middle-attrs]))
    (is (= ["North" "West" "East" "South"] (mapv #(get-in % [1 :value]) [north west east south])))
    (is (= {:grow 1 :shrink 0} (get-in center [1 :flex])))
    (is (str/includes? (:html web) "South")))
  (let [tree (checked-expansion [:gui/border-pane {:north "Top only"}])]
    (is (= [:gui/text] (mapv first (drop 2 tree))))
    (check-peers tree))
  (let [tree (checked-expansion [:gui/border-pane {:west block :east block}])]
    (is (= 4 (count (nth tree 2))))
    (is (nil? (get-in tree [2 1 :flex])))
    (check-peers tree)))


(deftest split-pane-expansion
  (doseq [[orientation tag dimension axis key]
          [[:horizontal :gui/row :width :x :arrow-left]
           [:vertical :gui/column :height :y :arrow-up]]]
    (testing (name orientation)
      (let [tree (checked-expansion [:gui/split-pane
                                     {:node-id :split :orientation orientation :width 200 :height 100
                                      :ratio 3 :min-ratio 0.25 :max-ratio 0.75 :divider-size 8}
                                     block block])
            [_ _ a [_ divider] b] tree
            {:keys [world web]} (check-peers tree)
            bounds (get-in (geometry/project world)
                           [:regions (:node-id divider) :regions 0 :bounds])]
        (is (= tag (first tree)))
        (is (= {:basis 0 :grow 0.75} (get-in a [1 :flex])))
        (is (= {:basis 0 :grow 0.25} (get-in b [1 :flex])))
        (is (= 8 (get divider dimension)))
        (is (= {:min 0.25 :max 0.75 :now 0.75} (:a11y/value divider)))
        (is (= {:action/id :gui.split/step :arguments {:pane-id :split :delta -0.05}}
               (get-in divider [:focus/input-map :when-focused key])))
        (is (= :drag (get-in divider [:gui/gestures 0 :gesture/kind])))
        (is (= axis (get-in divider [:gui/gestures 0 :config :axis])))
        (is (= 8.0 (get bounds dimension)))
        (is (= [(:node-id divider)] (mapv :node-id (:focus-order web))))
        (is (str/includes? (:html web) "role=\"separator\""))
        (is (str/includes? (:html web) "aria-valuenow=\"0.75\""))))))


(def ^:private tabs
  [{:id :one :label "One" :content [:gui/text {:value "One panel"}]}
   {:id :disabled :label "Disabled" :disabled? true :content "Disabled panel"}
   {:id :two :label "Two" :content "Two panel"}])


(deftest tab-pane-expansion
  (doseq [[placement root-tag bar-tag bar-index key]
          [[:top :gui/column :gui/row 2 :arrow-right]
           [:bottom :gui/column :gui/row 3 :arrow-right]
           [:left :gui/row :gui/column 2 :arrow-down]
           [:right :gui/row :gui/column 3 :arrow-down]]]
    (let [tree (checked-expansion [:gui/tab-pane {:node-id :tabs :tabs tabs :placement placement
                                                  :active-tab :one}])
          [bar bar-attrs [_ one] [_ disabled] [_ two]] (nth tree bar-index)
          [_ panel] (nth tree (if (= bar-index 2) 3 2))
          {:keys [web]} (check-peers tree)]
      (is (= root-tag (first tree)))
      (is (= bar-tag bar))
      (is (= :tablist (:a11y/role bar-attrs)))
      (is (= :tabpanel (:a11y/role panel)))
      (is (= :tab (:a11y/role one)))
      (is (true? (:a11y/selected? one)))
      (is (false? (:a11y/selected? two)))
      (is (true? (:on-tap one)))
      (is (nil? (:on-tap disabled)))
      (is (= (:focus/scope bar-attrs) (:focus/scope one) (:focus/scope two)))
      (is (= {:action/id :gui.tab/select
              :arguments {:pane-id :tabs :tab-id :two :focus-id (:node-id two)}}
             (get-in one [:focus/input-map :when-focused key])))
      (is (= :one (get-in two [:focus/input-map :when-focused key :arguments :tab-id])))
      (is (= [(:node-id one) (:node-id two)] (mapv :node-id (:focus-order web))))
      (is (str/includes? (:html web) "aria-selected=\"true\""))
      (is (str/includes? (:html web) "aria-selected=\"false\""))
      (is (str/includes? (:html web) "One panel"))
      (is (not (str/includes? (:html web) "Two panel"))))))


(deftest nested-expansion-and-kept-panels
  (let [hidden [:gui/button {:node-id :inside-inactive :gui/focusable true
                             :on-tap true :width 25 :height 16}]
        form [:gui/border-pane
              {:top "Toolbar"
               :center [:gui/split-pane
                        {:first block
                         :second [:gui/tab-pane
                                  {:node-id :document-tabs
                                   :tabs [(first tabs) {:id :hidden :content hidden :keep-mounted? true}]
                                   :active-tab :one}]}]}]
        tree (checked-expansion form)
        tab-pane (get-in tree [3 2 4])
        hidden-panel (nth tab-pane 4)
        {:keys [world web]} (check-peers tree)]
    (is (= :gui/column (first tab-pane)))
    (is (= {:basis 0 :grow 0.5} (get-in tab-pane [1 :flex])))
    (is (= {:visible? false :managed? false} (select-keys (second hidden-panel) [:visible? :managed?])))
    (is (= hidden (nth hidden-panel 2)))
    (is (not-any? #(= :inside-inactive (:node-id %)) (:focus-order web)))
    (is (nil? (get-in (geometry/project world) [:regions :inside-inactive])))
    (is (str/includes? (:html web) "display: none"))
    (is (= tree (:tree (stage1/expand tree))))
    (let [reordered (checked-expansion [:gui/tab-pane {:node-id :document-tabs :tabs (reverse tabs)}])]
      (is (= (get-in tab-pane [2 2 1 :node-id])
             (get-in reordered [2 4 1 :node-id]))))))


(deftest malformed-expansions-have-safe-fallbacks
  (doseq [[form expected]
          [[[:gui/border-pane] #{::stage1/missing-border-slots}]
           [[:gui/border-pane {:center {:unexpected :map}}] #{::stage1/invalid-form}]
           [[:gui/split-pane {:orientation :diagonal :ratio ##NaN :divider-size ##Inf
                              :min-ratio 0.9 :max-ratio 0.1 :node-id []}]
            #{::stage1/invalid-orientation ::stage1/invalid-ratio ::stage1/invalid-ratio-bounds
              ::stage1/invalid-divider-size ::stage1/missing-split-child ::stage1/invalid-node-id}]
           [[:gui/tab-pane {:tabs [{:id :a :content block} :bad {:id :a} {:id :b :label 3}]
                            :active-tab :missing :placement :diagonal}]
            #{::stage1/invalid-tab ::stage1/duplicate-tab-id ::stage1/invalid-tab-label
              ::stage1/unknown-active-tab ::stage1/invalid-tab-placement}]
           [[:gui/tab-pane {:tabs {:wrong :shape}}] #{::stage1/invalid-tabs}]
           [{:completely :malformed} #{::stage1/invalid-form}]]]
    (let [{:keys [tree diagnostics]} (stage1/expand form)]
      (is (= expected (into #{} (map :code) diagnostics)))
      (is (every? (comp vector? :path) diagnostics))
      (check-peers tree)))
  (let [deep (nth (iterate #(vector :gui/stack %)
                           [:gui/tab-pane {:tabs tabs}]) 150)
        result (stage1/expand deep {:max-depth 8})
        cyclic (stage1/expand [:app/a] {:macro-aliases {:app/a :app/b :app/b :app/a}})]
    (is (= [::stage1/depth-limit] (mapv :code (:diagnostics result))))
    (is (= [::stage1/expansion-cycle] (mapv :code (:diagnostics cyclic))))
    (is (nil? (:tree cyclic)))
    (check-peers (:tree result))))


(deftest theme-cascade-and-css
  (let [theme {:palette {:canvas [1 1 1 1] :accent [0 0 1 1] :ink [0 0 0 1]}
               :spacing {:md 8 :lg 16}
               :radii {:sm 4}
               :typography {:body {:font-family "sans-serif" :font-size 14 :color :ink}}
               :elevation {:raised {:offset [0 2] :blur-radius 4 :color :ink}}}
        form [:gui/column {:gui/theme {:palette {:canvas [0.5 0.5 0.5 1]}} :gap :md}
              [:gui/button {:node-id :styled :disabled? true :selected? true
                            :a11y/states #{:disabled :selected}
                            :interaction-states [:focus-visible :active]
                            :on-tap true
                            :gui/style {:fill :canvas :padding :md :radius :sm
                                        :typography :body :elevation :raised :opacity 0.2
                                        :selected {:opacity 0.25}
                                        :hover {:fill :accent :opacity 0.3}
                                        :focus-visible {:padding :lg :opacity 0.4}
                                        :active {:opacity 0.5}
                                        :disabled {:opacity 0.6}}}
               [:gui/text {:value "Styled"}]]]
        ctx {:gui/theme theme}
        tree (stage1/resolve-theme form (assoc ctx :interaction-states {:styled #{:hover}}))
        style (get-in tree [2 1 :gui/style])
        base-node (-> (nth form 2) (update 1 dissoc :disabled? :selected? :a11y/states
                                          :interaction-states))
        opacity (fn [states]
                  (get-in (stage1/resolve-theme base-node
                                                (assoc ctx :interaction-states {:styled states}))
                          [1 :gui/style :opacity]))
        {:keys [web]} (check-peers tree)]
    (is (= 8 (get-in tree [1 :gap])))
    (is (= [0.5 0.5 0.5 1] (get-in (stage1/resolve-theme form ctx) [2 1 :gui/style :fill])))
    (is (= [0 0 1 1] (:fill style)))
    (is (= 16 (:padding style)))
    (is (= 4 (:radius style)))
    (is (= {:font-family "sans-serif" :font-size 14 :color [0 0 0 1]} (:typography style)))
    (is (= {:offset [0 2] :blur-radius 4 :color [0 0 0 1]} (:elevation style)))
    (is (= 0.6 (:opacity style)))
    (is (= {:opacity 0.25} (get-in tree [2 1 :gui/pseudo-classes :selected])))
    (is (= {:padding 16 :opacity 0.4} (:focused style)))
    (is (= {:opacity 0.5} (:pressed style)))
    (is (= [0.2 0.25 0.3 0.4 0.5 0.6]
           (mapv opacity (reductions conj #{} [:selected :hover :focus-visible :active :disabled]))))
    (is (str/includes? (:css web) ":hover"))
    (is (str/includes? (:css web) ":focus-visible"))
    (is (str/includes? (:css web) ":active"))
    (is (str/includes? (:css web) ":disabled"))
    (is (empty? (:diagnostics (html/render tree {:interaction-states {:styled #{:hover}}}))))))


(defn- selection
  [mode & events]
  (reduce stage1/reduce-selection (stage1/list-selection-model [:a :b :c :d :e] mode) events))


(deftest list-selection-modes-and-gestures
  (let [choose {:op :select :row-id :b}
        extend {:op :select :row-id :d :shift? true}
        add {:op :select :row-id :e :ctrl-or-meta? true}
        all {:op :select-all}]
    (is (= #{} (:selected (selection :none choose extend add all))))
    (is (= #{:d} (:selected (selection :single choose extend))))
    (is (= #{} (:selected (selection :single choose (assoc choose :ctrl-or-meta? true)))))
    (is (= #{:e} (:selected (selection :single choose extend add all))))
    (is (= {:anchor :b :lead :d :selected #{:b :c :d}}
           (select-keys (selection :single-interval choose extend) [:anchor :lead :selected])))
    (is (= #{:b :c :d :e} (:selected (selection :single-interval choose add))))
    (is (= #{:b :c} (:selected (selection :single-interval choose add {:op :toggle :row-id :d}))))
    (is (= #{:b :e} (:selected (selection :multi choose add))))
    (is (= #{:a :b :d :e}
           (:selected (selection :multi choose add
                                 {:op :select :row-id :d :shift? true :ctrl-or-meta? true}
                                 {:op :select :row-id :a :ctrl-or-meta? true}))))
    (is (= #{:a :b :c :d :e} (:selected (selection :multi all))))
    (is (= #{:a :b :c :d :e} (:selected (selection :single-interval all))))
    (is (= {:anchor nil :lead nil :selected #{}}
           (select-keys (selection :multi choose all {:op :clear}) [:anchor :lead :selected])))))


(deftest list-selection-lead-and-reconciliation
  (let [original (selection :multi {:op :select :row-id :b} {:op :move-lead :offset 2})
        extended (stage1/reduce-selection original {:op :move-lead :row-id :d :shift? true})
        reordered (stage1/reconcile-rows extended [:e :d :new :a :b :b :c])
        removed (stage1/reconcile-rows reordered [:a :b :e])]
    (is (= {:anchor :b :lead :d :selected #{:b}}
           (select-keys original [:anchor :lead :selected])))
    (is (= #{:b :c :d} (:selected extended) (:selected reordered)))
    (is (= [:e :d :new :a :b :c] (:row-ids reordered)))
    (is (= {:anchor :b :lead nil :selected #{:b}}
           (select-keys removed [:anchor :lead :selected])))
    (is (= removed (stage1/reduce-selection removed {:op :toggle :row-id :gone})))
    (is (= :e (:lead (stage1/reduce-selection removed {:op :move-lead :offset -1}))))
    (is (= #{} (:selected (stage1/reconcile-rows removed nil))))))


(deftest table-column-layout-and-sorting
  (let [model (stage1/table-column-model
                [{:id :a :label "A" :width 90 :min-width 50 :max-width 160 :sortable? true}
                 {:id :b :label "B" :width 70 :resizable? false :sortable? true}
                 {:id :c :width 30 :visible? false}])
        resize (fn [m id width]
                 (stage1/reduce-columns m {:op :resize-column :column-id id :width width}))
        sort-by-column (fn [m id]
                         (stage1/reduce-columns m {:op :cycle-sort :column-id id}))
        at-min (resize model :a 10)
        at-max (resize at-min :a 300)
        moved (stage1/reduce-columns at-max {:op :reorder-column :column-id :b :to-index 2})
        shown (stage1/reduce-columns moved {:op :toggle-visibility :column-id :c})
        a-sort (sort-by-column model :a)
        b-sort (sort-by-column a-sort :b)
        desc (sort-by-column b-sort :b)
        multi (sort-by-column (sort-by-column (assoc model :multi-sort? true) :b) :a)]
    (is (= [[:px 50] [:px 70]] (stage1/columns->grid-tracks at-min)))
    (is (= [[:px 160] [:px 70]] (stage1/columns->grid-tracks at-max)))
    (is (= at-max (resize at-max :b 40)))
    (is (= [:a :c :b] (mapv :id (:columns moved))))
    (is (= [[:px 160] [:px 70]] (stage1/columns->grid-tracks moved)))
    (is (= [[:px 160] [:px 30] [:px 70]] (stage1/columns->grid-tracks shown)))
    (check-peers [:gui/grid {:columns (stage1/columns->grid-tracks shown)} block block block])
    (is (= [{:id :a :direction :asc}] (:sort-keys a-sort)))
    (is (= [{:id :b :direction :asc}] (:sort-keys b-sort)))
    (is (= [{:id :b :direction :desc}] (:sort-keys desc)))
    (is (= [] (:sort-keys (sort-by-column desc :b))))
    (is (= desc (sort-by-column desc :c)))
    (is (= [{:id :b :direction :asc} {:id :a :direction :asc}] (:sort-keys multi)))
    (is (= [{:id :b :direction :desc} {:id :a :direction :asc}]
           (:sort-keys (sort-by-column multi :b))))
    (is (= [{:id :a :direction :asc}]
           (:sort-keys (sort-by-column (sort-by-column multi :b) :b))))))


(deftest malformed-columns-and-events
  (let [model (stage1/table-column-model
                [{:id :bad :width ##NaN :min-width ##-Inf :max-width ##Inf}
                 {:id :bad} false])
        resized (stage1/reduce-columns model {:op :resize-column :column-id :bad :width ##Inf})]
    (is (= [[:px 120]] (stage1/columns->grid-tracks model) (stage1/columns->grid-tracks resized)))
    (is (= [::stage1/invalid-column-min-width ::stage1/invalid-column-max-width
            ::stage1/invalid-column-width ::stage1/duplicate-column-id ::stage1/invalid-column]
           (mapv :code (:diagnostics model))))
    (is (= ::stage1/invalid-column-width (:code (peek (:diagnostics resized)))))
    (is (= model (stage1/reduce-columns model {:op :reorder-column :column-id :bad :to-index :wrong})))
    (is (= [] (stage1/columns->grid-tracks (stage1/table-column-model true))))
    (is (= #{} (:selected (stage1/reduce-selection (stage1/list-selection-model nil) :bad))))))
