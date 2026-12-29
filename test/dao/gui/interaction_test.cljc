(ns dao.gui.interaction-test
  (:require [clojure.test :refer [deftest is]]
            [dao.gui.a11y :as a11y]
            [yang.gui :as gui-compiler]
            [dao.gui.event :as event]
            [dao.gui.event.util :as u]
            [dao.gui.foreign-surface :as foreign]
            [dao.gui.text :as text]
            [dao.postgraphics.geometry :as geometry]
            [dao.postgraphics.canvas :as plan]))


(def capabilities {:postgraphics/version 6, :viewport-size [400 400]})


(def tree
  [:gui/scroll {:gui/id ::scroller, :node-id ::scroll, :width 300, :height 280}
   [:gui/column
    [:gui/button {:node-id ::button, :width 80, :height 40,
                  :on-tap [:save], :on-hover [:hover], :on-key [:key],
                  :on-text [:text], :gui/focusable true,
                  :gui/touch-action :manipulation}]
    [:rect {:node-id ::canvas, :width 300, :height 350,
            :gui/gestures [{:recognizer/id ::pinch,
                            :gesture/kind :pinch,
                            :machine :dao.gui.event/transform,
                            :config {:contacts 2}}],
            :gui/touch-action :none}]]])


(defn- compile-tree
  [root]
  (gui-compiler/compile-ui root nil nil capabilities))


(defn- compile-world
  [root]
  (gui-compiler/compile-world root nil nil capabilities))


(defn- presented
  [w]
  (geometry/report-nodes (geometry/to-event-space (geometry/project w) (second (get-in w [:space :extent])))))


(defn- region-groups
  "The interactive region groups of a compiled World, keyed by authored node ID:
   `(geometry/project world)` answers `{:space s :regions {node-id group}}`."
  [w]
  (:regions (geometry/project w)))


(defn- metadata-by-node
  "The intact `:op/meta` of each interactive region group of a World."
  [w]
  (into {} (map (fn [[id group]] [id (:op/meta group)])) (region-groups w)))


(defn- geometry-report
  "The region groups of a World in precedence (authoring) order."
  [w]
  (vec (sort-by #(get-in % [:op/meta :op/precedence]) (vals (region-groups w)))))


(defn- world-nodes
  "A World's nodes in paint order: depth first, children in order."
  [w]
  (letfn [(visit [id]
            (let [node (get-in w [:nodes id])]
              (cons node (mapcat #(visit (second %)) (:children node)))))]
    (vec (mapcat visit (:roots w)))))


(defn- world-shapes
  [w]
  (filterv #(= :vector/shape (:op/kind %)) (world-nodes w)))


(defn- world-kinds
  "The op kinds of a World's non-group nodes in paint order."
  [w]
  (into [] (comp (map :op/kind) (remove #{:ui/group})) (world-nodes w)))


(deftest lowers-authored-interaction
  (let [world (compile-tree tree)
        metadata (metadata-by-node world)
        scroll (::scroll metadata)
        button (::button metadata)
        canvas (::canvas metadata)]
    (is (= #{::scroll ::button ::canvas} (set (keys metadata))))
    (is (= #{:pan :fling :wheel} (:interactive-events scroll)))
    (is (= #{:down} (:scroll/can-scroll scroll)))
    (is (= [:pan :fling] (mapv :gesture/kind (:recognizers scroll))))
    (is (every? #(= {:priority 0, :mode :cooperative,
                     :coexistence/group [::scroll :scroll]} (:arena %))
                (:recognizers scroll)))
    (is (= [(u/tap-decl ::button)] (:recognizers button)))
    (is (= #{:tap :pointer :keyboard :text :focus :touch-policy}
           (:interactive-events button)))
    (is (= #{:focusable} (:a11y/states button)))
    (is (= [::scroll ::button] (mapv :node-id (:interaction/path button))))
    (is (= [:none :manipulation] (mapv :touch-action (:interaction/path button))))
    (is (= {:min 2, :max 2} (get-in canvas [:recognizers 0 :config :contacts])))
    (is (< (:op/precedence scroll) (:op/precedence button) (:op/precedence canvas)))
    (is (= [::scroll ::button ::canvas] (mapv :node-id (geometry-report world))))
    (is (= #{::scroll ::button ::canvas} (set (keys (region-groups world)))))
    (is (not-any? #{:on-tap :on-key :on-text :on-hover :gui/gestures :gui/id}
                  (filter keyword? (tree-seq coll? seq world))))
    (is (not-any? #{:on-tap :on-key :on-text :on-hover :gui/gestures :gui/id}
                  (filter keyword? (tree-seq coll? seq (geometry/project world)))))
    (is (= #{:up} (get-in (metadata-by-node
                            (compile-tree (assoc-in tree [1 :offset] [0 110])))
                          [::scroll :scroll/can-scroll])))
    (is (= #{:wheel} (get-in (metadata-by-node
                               (compile-tree [:rect {:width 5, :height 5,
                                                     :node-id ::wheel, :on-wheel [:wheel]}]))
                             [::wheel :interactive-events])))))


(defn- pointer
  [seq phase id x y]
  (let [t (+ u/t0 (* seq 10000))]
    (u/rt seq t :pointer (u/pointer-packet {:input-seq seq, :phase phase,
                                            :time-us t, :id id, :x x, :y y}))))


(deftest compiler-frame-replays-through-event
  (let [nodes (presented (compile-world tree))
        geometry {:message/kind :dao.terminal/presented-geometry,
                  :generation-id u/generation, :coordinate-space-id u/space-id,
                  :frame-id u/frame-id, :nodes nodes}
        inputs [(u/rt 0 u/t0 :terminal (u/coordinate-space-change {:coordinate-space-id u/space-id}))
                (u/rt 1 u/t0 :geometry geometry)
                (u/rt 2 u/t0 :profile (u/input-profile {}))
                (u/rt 3 u/t0 :subscription (u/sub-add "tap" ::button :tap))
                (u/rt 4 u/t0 :subscription (u/sub-add "wheel" ::scroll :wheel))
                (u/rt 5 u/t0 :subscription (u/sub-add "pinch" ::canvas :pinch))
                (u/rt 6 u/t0 :subscription
                      (assoc (u/sub-add "hover" ::button :pointer) :raw? true))
                (u/rt 7 u/t0 :subscription (u/sub-add "key" ::button :keyboard))
                (pointer 8 :down 1 20 380)
                (pointer 9 :up 1 20 380)
                (pointer 10 :down 2 100 150)
                (pointer 11 :down 3 160 150)
                (pointer 12 :move 3 220 200)
                (pointer 13 :up 2 100 150)
                (pointer 14 :up 3 220 200)
                (u/rt 15 (+ u/t0 155000) :pointer
                      {:input/kind :pointer, :phase :hover,
                       :generation-id u/generation,
                       :frame-id u/frame-id, :coordinate-space-id u/space-id,
                       :profile-id u/profile-id, :input-seq 15,
                       :pointer {:id 99, :type :mouse, :primary? true,
                                 :buttons 0, :modifiers #{}},
                       :samples [{:time-us (+ u/t0 155000),
                                  :position {:x 20, :y 380},
                                  :sample/kind :actual}]})
                (u/rt 16 (+ u/t0 156000) :subscription
                      {:subscription/op :focus/set, :focus/id ::button,
                       :node-id ::button})
                (u/rt 17 (+ u/t0 157000) :keyboard
                      {:input/kind :keyboard, :generation-id u/generation,
                       :input-seq 0, :time-us (+ u/t0 157000),
                       :focus-id ::button,
                       :key {:code :enter, :logical nil, :location :standard},
                       :phase :down, :repeat? false, :modifiers #{}})
                (u/rt 18 (+ u/t0 160000) :wheel
                      {:input/kind :wheel, :generation-id u/generation,
                       :coordinate-space-id u/space-id, :frame-id u/frame-id,
                       :input-seq 1, :time-us (+ u/t0 160000), :position {:x 20, :y 380},
                       :delta {:x 0, :y 42}, :phase :changed, :modifiers #{}})]
        run #(event/replay (event/initial-state) inputs)
        {:keys [outputs], :as result} (run)
        dispatches (filter :dispatch/kind outputs)]
    (is (not-any? :diagnostic/kind outputs))
    (is (= #{"tap" "wheel" "key" "pinch" "hover"}
           (set (map :subscription/id dispatches))))
    (is (some #(and (= :pointer (:event/kind %)) (= :hover (:phase %))) outputs))
    (is (= [::scroll ::button]
           (get-in (first (filter #(= "wheel" (:subscription/id %)) dispatches))
                   [:event :target-path])))
    (is (= result (run)))))


(deftest authored-scroll-pan-and-fling-replay
  (let [scroll-id ::replay-scroll
        frame (compile-world
                [:gui/scroll {:node-id scroll-id, :width 100, :height 80,
                              :offset [0 0], :axis :y}
                 [:rect {:width 100, :height 160}]])
        geometry {:message/kind :dao.terminal/presented-geometry,
                  :generation-id u/generation, :coordinate-space-id u/space-id,
                  :frame-id u/frame-id,
                  :nodes (presented frame)}
        inputs [(u/rt 0 u/t0 :terminal (u/coordinate-space-change {:coordinate-space-id u/space-id}))
                (u/rt 1 u/t0 :geometry geometry)
                (u/rt 2 u/t0 :profile (u/input-profile {}))
                (u/rt 3 u/t0 :subscription (u/sub-add "pan" scroll-id :pan))
                (u/rt 4 u/t0 :subscription (u/sub-add "fling" scroll-id :fling))
                (pointer 6 :down 31 10 350)
                (pointer 7 :move 31 10 340)
                (pointer 8 :move 31 10 320)
                (pointer 9 :up 31 10 310)]
        outputs (:outputs (event/replay (event/initial-state) inputs))
        gestures (filter #(= :gesture (:event/kind %)) outputs)]
    (is (not-any? :diagnostic/kind outputs))
    (is (= [:pan :pan :fling] (mapv :gesture/kind gestures)))
    (is (= #{"pan" "fling"} (set (map :subscription/id
                                      (filter :dispatch/kind outputs)))))))


(defn- compile-error
  [root caps]
  (try (gui-compiler/compile-ui root nil nil caps)
       nil
       (catch #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs :default
                 :jolt Exception) e
         (ex-data e))))


(deftest affine-profile-and-invalid-declarations
  (let [button [:gui/button {:node-id ::button, :width 20, :height 10, :on-tap [:save]}]
        transform [:transform {:rotate 0.5} [:clip {:width 40, :height 40} button]]
        portal [:transform {:scale [2 3]}
                [(fn [] (gui-compiler/overlay button))]]]
    ;; The scoped World is affine and profile-neutral: the compiler no longer
    ;; raises the v1 translate-only violation, even for the default (v4)
    ;; capabilities, and the region survives under rotate and scale.
    (doseq [root [transform portal [:transform {:scale [2 3]} button]]]
      (is (nil? (compile-error root {})))
      (is (contains? (metadata-by-node (compile-tree root)) ::button)))
    (let [scaled (geometry-report (compile-tree [:transform {:scale [2 3]} button]))]
      (is (= 4 (count (get-in scaled [0 :regions 0 :quad])))))
    (let [rotated [:transform {:rotate 0.5}
                   [:clip {:width 40, :height 30}
                    [:gui/button {:node-id ::rotated, :width 20, :height 10,
                                  :on-tap [:tap]}]]]
          transformed-scroll [:transform {:scale [1.5 2], :rotate 0.25}
                              [:gui/scroll {:node-id ::transformed-scroll,
                                            :width 40, :height 30, :offset [0 0]}
                               [:rect {:width 50, :height 60}]]]
          frame (geometry-report (compile-tree [:stack rotated transformed-scroll]))]
      (is (= [::rotated ::transformed-scroll] (mapv :node-id frame)))
      (let [quad (get-in frame [0 :regions 0 :quad])]
        (is (not= (get-in quad [0 1]) (get-in quad [1 1]))))
      ;; The World is profile-neutral (affine); rotated clips are refused by the
      ;; pre-affine canvas profiles when the World's flat clip frame is lowered.
      (doseq [version [1 2 3 4 5]]
        (is (thrown-with-msg? #?(:cljd Object :clj clojure.lang.ExceptionInfo :cljs js/Error
                                 :jolt Exception)
                              #"clip/push-rect requires translate-only ancestry"
              (plan/project [{:op/kind :transform/push :rotate 0.5}
                             {:op/kind :clip/push-rect :rect [0 0 40 30]}
                             {:op/kind :clip/pop}
                             {:op/kind :transform/pop}]
                            (assoc capabilities :postgraphics/version version)))))
      (is (every? #(= 4 (count (get-in % [:regions 0 :quad])))
                  frame)))
    (is (= :duplicate-recognizer
           (:reason (compile-error [:stack button button] capabilities))))
    (is (= :unknown-machine
           (:reason (compile-error
                      (assoc-in button [1 :gui/gestures]
                                [{:recognizer/id ::unknown, :gesture/kind :tap,
                                  :machine ::unknown}])
                      capabilities))))
    (is (= :cooperative-without-group
           (:reason (compile-error
                      (assoc-in tree [2 2 1 :gui/gestures 0 :arena] {:mode :cooperative})
                      capabilities))))
    (doseq [attrs [{:on-hover [:a]} {:on-wheel [:a]} {:on-key [:a]}
                   {:on-text [:a]} {:gui/focusable true}
                   {:gui/touch-action :none}]]
      (let [attrs (assoc attrs :node-id ::duplicate :width 8 :height 8)]
        (is (= :duplicate-interactive-target
               (:reason (compile-error [:stack [:rect attrs] [:rect attrs]] capabilities))))))
    (is (= :degrade
           (get-in (metadata-by-node
                     (compile-tree [:rect {:node-id ::transform, :width 8, :height 8,
                                           :gui/gestures [{:recognizer/id ::transform
                                                           :gesture/kind :pinch
                                                           :machine :dao.gui.event/transform}]}]))
                   [::transform :recognizers 0 :config :contact-loss])))
    (doseq [[dimension value] [[:width -1] [:height -1]]]
      (is (some? (compile-error [:gui/button {:node-id ::bad, dimension value}] capabilities))))))


(defn- num=
  "Structural equality comparing numbers by numeric value (`==`) so canonical
   double coordinates/extents compare identically across CLJ, CLJS, CLJD, and Jolt."
  [a b]
  (cond
    (and (number? a) (number? b)) (== a b)
    (and (sequential? a) (sequential? b))
    (and (= (count a) (count b))
         (every? true? (map num= a b)))
    (and (map? a) (map? b))
    (and (= (count a) (count b))
         (every? (fn [[k v]] (and (contains? b k) (num= v (get b k)))) a))
    :else (= a b)))


(defn- world-draws
  [w]
  (letfn [(visit
            [offset id]
            (let [{:keys [transform children shape]} (get-in w [:nodes id])
                  offset (if (= :translate (first transform)) (mapv + offset (rest transform)) offset)]
              (if shape [[offset (subvec (second shape) 2)]]
                  (mapcat #(visit offset (second %)) children))))]
    (mapcat #(visit [0 0] %) (:roots w))))


(deftest constrained-layouts
  (let [tile [:rect {:width 20 :height 10}]
        result (fn [root] (world-draws (compile-tree root)))]
    (is (num= [[[0 2.0] [20 10]] [[25 2.0] [75.0 10]]]
              (result [:gui/row {:width 100 :height 14 :gap 5 :cross-align :center}
                       tile (assoc-in tile [1 :flex] {:grow 1})])))
    (is (num= [[[0 0] [15.0 10]] [[15.0 0] [15.0 10]]]
              (result [:gui/row {:width 30} tile tile])))
    (is (num= [[[0 0] [40.0 10]] [[40.0 0] [20.0 10]]]
              (result [:gui/row {:width 60}
                       [:rect {:width 100 :height 10}]
                       [:rect {:width 50 :height 10}]])))
    (is (num= [[[0 0] [20 10]] [[22 0] [20 10]] [[0 12] [20 10]]]
              (result [:gui/wrap {:width 42 :gap 2} tile tile tile])))
    ;; Per dao.gui.v2.md §3.1 (CSS-Grid-class track sizing): after fixed 10px,
    ;; :auto 20px, and three 2px gaps (6px), 65px remains for [:minmax [:px 7] [:fr 1]]
    ;; and [:fr 2]. Because 65 * 1/3 = 21.666667 >= 7px, the 7px min is not binding
    ;; and flexible space splits 1:2 (21.666667 and 43.333333, rounded to 1e-6).
    (is (num= [[[0 0] [10 10]] [[12 0] [20 10]] [[34 0] [21.666667 10]] [[57.666667 0] [43.333333 10]]]
              (result [:gui/grid {:width 101 :gap 2
                                  :columns [[:px 10] :auto [:minmax [:px 7] [:fr 1]] [:fr 2]]}
                       tile tile tile tile])))
    (is (= [[[4 1] [14 7]]]
           (result [:rect {:width 20 :height 10 :padding [1 2 2 4]}])))
    (is (= [[[0 0] [40 20.0]]]
           (result [:rect {:max-width 40 :max-height 40 :aspect-ratio 2}])))
    (is (= [[[0 0] [12 7]]]
           (result [:rect {:min-width 12 :min-height 7}])))
    (let [button (fn [id z]
                   [:gui/button {:node-id id :on-tap [:tap] :z-index z
                                 :width 20 :height 10}])
          world (compile-tree [:gui/stack {:width 40 :height 20 :alignment :center}
                               (button ::front 4) (button ::back -1)])
          metadata (metadata-by-node world)]
      (is (= [:translate 10.0 5.0] (:transform (some #(when (:transform %) %) (world-nodes world)))))
      (is (< (:op/precedence (::back metadata)) (:op/precedence (::front metadata)))))))


(deftest aspect-ratio-controls-layout-size
  (let [tile [:rect {:width 8 :height 6}]
        component (fn [_] tile)
        cases [{:node [:rect {:width 40 :height 40 :aspect-ratio 2}]
                :expected [[[0 0] [40 20.0]] [[0 20.0] [8 6]]]}
               {:node [:rect {:width 40 :height 10 :aspect-ratio 2}]
                :expected [[[0 0] [20 10.0]] [[0 10] [8 6]]]}
               {:node [component {:aspect-ratio 2 :min-width 16}]
                :expected [[[0 0] [16 6]] [[0 8.0] [8 6]]]}
               {:node [component {:aspect-ratio 1}]
                :expected [[[0 0] [8 6]] [[0 8.0] [8 6]]]}]]
    (doseq [{:keys [node expected]} cases]
      (let [result (gui-compiler/compile [:gui/column node tile] nil {} capabilities)]
        (is (= #{:world :diagnostics} (set (keys result))))
        (is (= [] (:diagnostics result)))
        (is (num= expected (world-draws (:world result))))))))


(deftest virtualizes-large-list-and-table
  (doseq [tag [:gui/list :gui/table]
          extent [10 (constantly 10)]]
    (let [calls (volatile! [])
          frame (compile-tree
                  [tag {:width 50 :height 33 :item-count 100000 :item-extent extent
                        :viewport-offset 500002
                        :render-item (fn [i]
                                       (vswap! calls conj i)
                                       [:rect {:width 50 :height 10}])}])]
      (is (= (vec (range 49998 50006)) @calls))
      (is (= [[0 -22] [50 10]] (first (world-draws frame))))
      (is (= [:rect [0 0 50 33]] (some :clip (world-nodes frame))))))
  (let [calls (volatile! [])
        frame (compile-tree
                [:gui/list {:width 50 :height 30 :item-count 5 :item-extent (constantly 10)
                            :viewport-offset 23
                            :render-item (fn [i]
                                           (vswap! calls conj i)
                                           [:rect {:width 50 :height (+ 10 i)}])}])]
    (is (= [0 1 2 3 4] @calls))
    (is (= [[0 -3] [50 12]] (nth (world-draws frame) 2)))))


(deftest memo-replays-at-current-placement
  (doseq [profile [4 6]]
    (let [caps (assoc capabilities :postgraphics/version profile)
          calls (volatile! 0)
          widget (fn [{:keys [width]}]
                   (vswap! calls inc)
                   [:clip {:width 30 :height 25}
                    [:rect {:width width :height 25 :node-id ::memo-item :on-tap [:tap]}]])
          form (fn [id offset width]
                 [:gui/scroll {:node-id id :width 90 :height 90 :offset [0 offset]}
                  [widget {:width width :gui/memo-key [::widget {:width width} nil nil caps]}]])
          initial (gui-compiler/compile (form ::first-parent 0 20) nil {:unrelated 1} caps {})
          changed (form ::second-parent 7 20)
          hit (gui-compiler/compile changed nil {:unrelated 2} caps (:cache-out initial))
          miss (gui-compiler/compile changed nil {} caps {})
          updated (gui-compiler/compile (form ::second-parent 7 21) nil {} caps (:cache-out hit))]
      (is (= [] (:diagnostics initial) (:diagnostics hit) (:diagnostics miss)
             (:diagnostics updated)))
      (is (= 3 @calls))
      (is (= (:cache-out initial) (:cache-out hit)))
      (is (= (:world miss) (:world hit)))
      (is (= [::second-parent ::memo-item]
             (mapv :node-id (:interaction/path (::memo-item (metadata-by-node (:world hit)))))))
      (is (not= (:world updated) (:world hit))))))


(deftest ineligible-subtrees-stay-uncached
  (let [widget (fn [_] [:rect {:width 10 :height 10}])
        db {:x 1}
        overlay (fn [_] (gui-compiler/overlay [:rect {:width 4 :height 4}]))]
    (doseq [[form reason]
            [[[widget {:gui/memo-key [::fn-dep {:f identity} nil nil capabilities]}]
              :function-dependency]
             [[widget {:x 1 :gui/memo-key [::undeclared {} nil nil capabilities]}]
              :undeclared-props]
             [[widget {:gui/memo-key [::db {} nil db capabilities]}] :whole-db]
             [[:rect {:width 10 :height 10
                      :gui/memo-key [::primitive {} nil nil capabilities]}]
              :undeclared-props]
             [[:gui/list {:width 10 :height 10 :item-count 1 :item-extent 10
                          :render-item widget
                          :gui/memo-key [::virtual {} nil nil capabilities]}]
              :function-dependency]
             [[:rect {:width 10 :height 10 :data {:snapshot db}
                      :gui/memo-key [::nested-db {:width 10 :height 10 :data {:snapshot db}}
                                     nil nil capabilities]}]
              :whole-db]
             [[overlay {:gui/memo-key [::overlay {} nil nil capabilities]}] :overlay]]]
      (let [result (gui-compiler/compile form nil db capabilities {})]
        (is (seq (:world result)))
        (is (= {} (:cache-out result)))
        (is (= :dao.gui/memo-ineligible (get-in result [:diagnostics 0 :diagnostic/kind])))
        (is (= reason (get-in result [:diagnostics 0 :reason])))))))


(defn- fixture-shaper
  [{:keys [spans]}]
  (let [width (* 10 (reduce + (map #(count (text/scalars (:text %))) spans)))
        count-chars (quot width 10)]
    {:width width :height 20
     :lines [{:range [0 count-chars] :y 0 :width width :height 20}]
     :carets (into {} (map (fn [i] [i [(* i 10) 0 1 20]]))
                   (range (inc count-chars)))
     :glyph-runs [{:glyph/atlas ::atlas :glyph/mode :coverage
                   :glyph/quads [{:dst [0 0 10 20] :uv [0 0 1 1]}]}]}))


(deftest text-editor-replays-focused-input
  (let [base (assoc (text/editor-state "前\n後") :selection [0 1])
        ime {:event/kind :ime-preedit :event/phase :update :text "にほん"
             :selection {:start 1 :length 2}}
        key (fn [code modifiers]
              {:event/kind :keyboard :event/phase :down
               :focus-id ::editor :key {:code code}
               :modifiers modifiers})
        commit (fn [s] {:event/kind :text-commit :event/phase :commit :text s})
        trace [ime (commit "日本") (key :a #{:control}) (key :c #{:control})
               (key :v #{:control}) (commit "別\n語") (key :z #{:control})
               (key :z #{:control :shift})]
        replay #(rest (reductions (fn [{:keys [state]} event] (text/step state event {}))
                                  {:state base} trace))
        [preedit committed _ copied pasted replaced undone redone] (replay)]
    (is (= (replay) (replay)))
    (is (= "前\n後" (get-in preedit [:state :value])))
    (is (= {:value "にほん\n後" :selection [1 3] :composition [0 3]}
           (text/display (:state preedit))))
    (is (nil? (get-in (text/step (:state preedit) (assoc ime :event/phase :cancel) {})
                      [:state :preedit])))
    (is (= "日本\n後" (get-in committed [:state :value])))
    (is (= [{:effect/kind :dao.gui/clipboard-write :focus-id ::editor :text "日本\n後"}]
           (:effects copied)))
    (is (= [{:effect/kind :dao.gui/clipboard-read :focus-id ::editor}] (:effects pasted)))
    (is (= [0 4] (get-in undone [:state :selection])))
    (is (= (:state replaced) (:state redone)))
    (is (= "日本\n後" (get-in (text/step base (commit "日本\n") {:single-line? true}) [:state :value])))
    (let [shape (fixture-shaper {:spans [{:text "前\n後"}]})
          packet (fn [phase x]
                   {:event/kind :pointer :phase phase :pointer {:id 1}
                    :local-position {:x x :y 0}})]
      (is (= [1 3] (:selection
                     (reduce #(-> (text/step %1 %2 {:shape shape}) :state)
                             base [(packet :down 10) (packet :move 20) (packet :up 30)])))))))


(deftest lowers-shaped-and-themed-widgets
  (let [requests (atom [])
        caps (assoc capabilities :shape-text
                    (fn [spec] (swap! requests conj spec) (fixture-shaper spec)))
        gradient {:paint/kind :linear-gradient :start [0 0] :end [100 0]
                  :stops [[0 [0 0 0 1]] [1 [1 1 1 1]]]}
        db {:gui/theme {:palette {:surface gradient :accent [1 0 0 1]} :radii {:medium 8}
                        :spacing {:inset 4} :typography {:body {:font-size 18}}
                        :elevation {:raised {:blur-radius 4 :color [0 0 0 0.5]}}}
            :gui/state {::editor {:value "日本\n語" :selection [0 2] :scroll-offset [0 3]}}}
        style {:fill :surface :radius :medium :elevation :raised :padding :inset
               :typography :body :blur 5 :blend :multiply}
        widget (fn [tag]
                 [tag {:gui/id ::editor :node-id ::field :width 100 :height 32
                       :focused? true :multiline? true :gui/style style}])]
    (doseq [tag [:gui/text-input :gui/text-area]]
      (let [world (gui-compiler/compile-ui (widget tag) nil db caps)
            metadata (::field (metadata-by-node world))
            shapes (world-shapes world)
            rounded (first (filter #(= :rounded-rect (first (:shape %))) shapes))
            fills (mapv :fill (filter #(= :rect (first (:shape %))) shapes))]
        (is (= ::editor (:text/editor-id metadata)))
        (is (= #{:focus :pointer :tap :pan :keyboard :text} (:interactive-events metadata)))
        (is (= {:spans [{:text "日本\n語" :font-size 18}] :wrap? true :max-width 92}
               (peek @requests)))
        (is (= [8 8 8 8] (nth (:shape rounded) 2)))
        (is (= {:space :linear-srgb :kind :linear :from [0 0] :to [100 0]
                :stops [[0 [0 0 0 1]] [1 [1 1 1 1]]]}
               (:fill rounded)))
        (is (= [[0.25 0.5 1.0 0.35] [0.0 0.0 0.0 1.0]] fills))
        ;; shadow, backdrop blur and blend are one rounded-rect shape; the
        ;; selection, paragraph and caret paint inside the clip and inset.
        (is (= {:kind :drop :offset [0.0 0.0] :blur 4.0 :color [0.0 0.0 0.0 0.5]}
               (:shadow rounded)))
        (is (= {:blur 5.0} (:backdrop rounded)))
        (is (= :multiply (:blend rounded)))
        (is (= [:meta/region :vector/shape :vector/shape :text/paragraph :vector/shape]
               (world-kinds world)))
        (is (num= [[:rect [0 0 100 32]] [:translate 4 1]]
                  (into [] (comp (keep #(or (:clip %) (:transform %)))) (world-nodes world))))
        (is (num= {:subscription/op :ime/set-rect :focus/id ::field :rect [24 1 1 20]}
                  (text/ime-rect-request ::field (get-in metadata [:text/geometry :caret]))))))
    (let [rich [:gui/rich-text {:width 30
                                :spans [{:text "A" :font-family :sans :italic? true :weight 700}
                                        {:text "漢" :underline? true :color :accent}]}]
          world (gui-compiler/compile-ui rich nil db caps)]
      (is (= 30 (:max-width (peek @requests))))
      (is (= [{:text "A" :font-size 14 :font-family :sans :italic? true :weight 700}
              {:text "漢" :font-size 14 :underline? true :color [1 0 0 1]}]
             (:spans (peek @requests))))
      (is (= [:text/paragraph :vector/shape] (world-kinds world))))
    ;; The World is profile-neutral: decoration is carried at every profile and
    ;; refused (or not) by the lowering for that profile, not dropped by Layer 1.
    (is (some :shadow (world-shapes
                        (gui-compiler/compile-ui [:gui/button {:width 10 :height 10 :gui/style style}]
                                                 nil db {:postgraphics/version 4}))))))


(deftest routed-ime-commit-and-candidate-rect
  (let [t u/t0
        packet (fn [seq kind fields]
                 (u/rt (+ seq 3) (+ t seq) :text
                       (merge {:input/kind kind :input-seq seq :generation-id u/generation
                               :time-us (+ t seq) :focus-id ::editor} fields)))
        inputs [(u/rt 0 t :terminal (u/coordinate-space-change {:coordinate-space-id u/space-id}))
                (u/rt 1 t :subscription {:subscription/op :focus/set :focus/id ::editor
                                         :node-id ::field})
                (u/rt 2 t :subscription (text/ime-rect-request ::editor [4 8 1 20]))
                (packet 0 :ime-preedit {:text "にほん" :selection {:start 0 :length 3}})
                (packet 1 :text-commit {:text "日本"})]
        outputs (:outputs (event/replay (event/initial-state) inputs))
        edits (filter #(#{:ime-preedit :text-commit} (:event/kind %)) outputs)]
    (is (= [:ime-preedit :text-commit] (mapv :event/kind edits)))
    (is (= [::field ::field] (mapv :node-id edits)))
    (is (= [[4 8 1 20]] (mapv :rect (filter #(= :dao.gui.event/ime-rect-request
                                                (:effect/kind %)) outputs))))
    (is (= "日本" (:value (reduce #(-> (text/step %1 %2 {}) :state)
                                (text/editor-state "") edits))))))


(deftest wrapped-shape-offset-geometry
  (let [shape {:carets {0 [0 20 1 20] 1 [10 20 1 20] 2 [0 0 1 20]
                        3 [10 0 1 20] 4 [20 0 1 20]}}
        down {:event/kind :keyboard :event/phase :down :key {:code :arrow-down}
              :modifiers #{:shift}}
        ;; The shaper's line coordinates and editor navigation share the
        ;; same local coordinate frame.
        state (assoc (text/editor-state "日本語文") :selection [1 1])]
    (is (= 1 (text/hit-test shape [11 30])))
    (is (= 3 (text/hit-test shape [11 10])))
    (is (= [10 20 1 20] (text/caret-rect shape 1)))
    (is (= [1 3] (get-in (text/step state down {:shape shape}) [:state :selection])))
    (is (= ["A" "😀" "日"] (vec (text/scalars "A😀日"))))))


(deftest preedit-is-shaped-without-changing-committed-value
  (let [shape {:width 20 :height 40
               :lines [{:range [0 2] :y 20 :width 20 :height 20}
                       {:range [2 4] :y 0 :width 20 :height 20}]
               :carets {0 [0 20 1 20] 1 [10 20 1 20] 2 [0 0 1 20]
                        3 [10 0 1 20] 4 [20 0 1 20]}}
        caps (assoc capabilities :shape-text
                    (fn [{:keys [spans max-width]}]
                      (is (= 20 max-width))
                      (is (= ["あ日本い"] (mapv :text spans)))
                      shape))
        state (assoc (text/editor-state "あい")
                     :selection [1 1]
                     :preedit {:text "日本" :range [1 1] :selection {:start 2 :length 0}})
        world (gui-compiler/compile-ui [:gui/text-area {:gui/id ::editor :width 20 :focused? true}]
                              nil {:gui/state {::editor state}} caps)
        rectangles (into [] (comp (filter #(= :rect (first (:shape %)))) (map (comp second :shape)))
                         (world-shapes world))]
    (is (= "あい" (:value state)))
    (is (= [[10 20 10 1] [0 0 10 1] [10 0 1 20]] rectangles))))


(deftest axis-aligned-editor-drag-replays
  (let [caps (assoc capabilities :postgraphics/version 4 :shape-text fixture-shaper)
        world (gui-compiler/compile-ui [:column
                               [:rect {:width 60 :height 40}]
                               [:gui/text-area {:gui/id ::editor :value "abcd"
                                                :width 60 :height 30
                                                :gui/style {:padding [3 2 1 5]}}]]
                              nil nil caps)
        {:keys [op/meta regions]} (first (geometry-report world))
        {:keys [x y] :as bounds} (:bounds (first regions))
        geometry {:message/kind :dao.terminal/presented-geometry
                  :generation-id u/generation :coordinate-space-id u/space-id
                  :frame-id u/frame-id
                  :nodes [(assoc meta :regions [{:bounds bounds
                                                 :paint-order (:paint-order (first regions))}])]}
        {:keys [shape origin]} (get-in (metadata-by-node world) [::editor :text/geometry])
        [ox oy] origin
        inputs [(u/rt 0 u/t0 :terminal (u/coordinate-space-change {:coordinate-space-id u/space-id}))
                (u/rt 1 u/t0 :geometry geometry)
                (u/rt 2 u/t0 :profile (u/input-profile {}))
                (u/rt 3 u/t0 :subscription (assoc (u/sub-add "select" ::editor :pointer) :raw? true))
                (pointer 4 :down 1 (+ x ox 10) (+ y oy 5))
                (pointer 5 :move 1 (+ x ox 20) (+ y oy 5))
                (pointer 6 :up 1 (+ x ox 40) (+ y oy 5))]
        events (into [] (comp (filter #(= "select" (:subscription/id %))) (map :event))
                     (:outputs (event/replay (event/initial-state) inputs)))
        states (rest (reductions (fn [state packet]
                                   (:state (text/step state packet {:shape shape :origin origin :bounds bounds})))
                                 (text/editor-state "abcd") events))]
    (is (= [:down :move :up] (mapv :phase events)))
    (is (not-any? :local-position events))
    (is (= [[1 1] [1 2] [1 4]] (mapv :selection states)))
    (is (nil? (:selection-pointer (last states))))))


(deftest editor-enter-follows-line-mode
  (doseq [code [:enter :Enter]]
    (let [state (assoc (text/editor-state "abc") :selection [1 2])
          event {:event/kind :keyboard :phase :down :key {:code code}}]
      (is (= "a\nc" (get-in (text/step state event {}) [:state :value])))
      (is (= state (:state (text/step state event {:single-line? true})))))))


(deftest editor-memo-invalidates-only-for-read-state
  (let [calls (volatile! [])
        caps (assoc capabilities :shape-text
                    (fn [{:keys [spans] :as request}]
                      (vswap! calls conj (:text (first spans)))
                      (fixture-shaper request)))
        editor (fn [_] [:gui/text-input {:gui/id ::editor}])
        form [editor {:gui/memo-key [::editor-widget {} nil nil caps]}]
        run (fn [states cache] (gui-compiler/compile form nil {:gui/state states} caps cache))
        initial (run {} {})
        hit (run {::other {:value "other"}} (:cache-out initial))
        miss (run {::editor {:value "changed"}} (:cache-out hit))]
    (is (= ["" "changed"] @calls))
    (is (= (:world initial) (:world hit)))
    (is (not= (:world hit) (:world miss)))))


(deftest styled-rect-emits-only-resolved-decoration
  (let [theme {:palette {:black [0 0 0 1]}
               :elevation {:raised {:color :black}}}
        world (gui-compiler/compile-ui [:rect {:width 30 :height 20 :gui/theme theme
                                      :gui/style {:fill :black :stroke :unknown :radius 4
                                                  :elevation :raised :blur 0}}]
                              nil {:gui/theme theme} capabilities)
        shape (first (world-shapes world))]
    (is (= [:vector/shape] (world-kinds world)))
    (is (= [:rounded-rect [0 0 30 20] [4 4 4 4]] (:shape shape)))
    (is (some? (:shadow shape)))
    (is (= [0.0 0.0 0.0 1.0] (get-in shape [:shadow :color]) (:fill shape)))
    (is (not (contains? shape :stroke)))
    (is (not-any? #(or (contains? % :gui/style) (contains? % :gui/theme)) (world-nodes world)))))


(def viewport-camera
  {:op/kind :camera3d/set :camera3d/projection :perspective,
   :camera3d/fov 90 :camera3d/near 1 :camera3d/far 10})


(deftest viewport-reserves-layout-and-scopes-3d-ops
  (let [lines {:op/kind :draw3d/lines :vertices [[0 0 -2] [1 0 -2]]}
        world (compile-tree
                [:row [:rect {:width 30 :height 20}]
                 [:gui/viewport-3d {:width 100 :height 50 :ops [viewport-camera lines]
                                    :node-id ::orbit :on-tap true}]
                 [:rect {:width 10 :height 20}]])
        nodes (world-nodes world)
        portal (first (filter #(= :view/portal (:op/kind %)) nodes))
        scoped (mapv #(get-in world [:nodes (second %)])
                     (:children (get-in world [:nodes (second (:root portal))])))]
    ;; The viewport reserves its 100x50 extent in the row: the leading rect
    ;; offsets it by 30 and the trailing rect starts at 30 + 100.
    (is (= [:rect [0 0 100 50]] (:clip portal)))
    (is (every? true? (map == [100 50] (:extent portal))))
    (is (= [[:translate 30 0] [:translate 130 0]] (vec (keep :transform nodes))))
    ;; 3D ops are scoped under the portal's scene, never in the 2D flow.
    (is (= [:scene/camera :scene/geometry] (mapv :op/kind scoped)))
    (is (= (:camera portal) (:id (first scoped))))
    (is (= {:projection :perspective :near 1 :far 10 :vertical-fov-deg 90}
           (select-keys (first scoped) [:projection :near :far :vertical-fov-deg])))
    (is (= [[0 0 -2] [1 0 -2]] (:vertices (second scoped))))
    (is (= :lines (:topology (second scoped))))
    (is (= [:meta/region :view/portal :scene/group :scene/camera :scene/geometry]
           (into [] (comp (map :op/kind) (remove #{:ui/group :vector/shape}))
                 (rest nodes))))
    (is (= #{:tap} (get-in (metadata-by-node world) [::orbit :interactive-events])))
    (is (empty? (world-kinds (compile-tree [:gui/viewport-3d {:width 0 :height 50}]))))))


(deftest world-anchor-projects-through-scoped-camera
  (let [root (fn [point]
               [:row [:rect {:width 10 :height 10}]
                [:gui/viewport-3d {:width 100 :height 50 :ops [viewport-camera]}
                 [:gui/world-anchor {:point point}
                  [:rect {:width 5 :height 5 :node-id ::anchor :on-tap true}]]]
                [:rect {:width 20 :height 20}]])
        world (compile-tree (root [0 0 -2]))
        bounds (get-in (region-groups world) [::anchor :regions 0 :bounds])]
    ;; The viewport sits at x=10; the anchor projects to the viewport centre
    ;; [50 25] and is placed absolutely, in the overlay layer.
    (is (every? true? (map == [60 25 5 5] ((juxt :x :y :width :height) bounds))))
    (is (some #(= [:translate 10 0] (:transform %)) (world-nodes world)))
    (is (some #(and (= :translate (first (:transform %)))
                    (every? true? (map == [50 25] (rest (:transform %)))))
              (world-nodes world)))
    (is (some? (get-in world [:nodes :overlay])))
    (doseq [point [[0 0 2] [0 0 -0.5] [50 0 -2] [0 0 -11]]]
      (is (nil? (::anchor (metadata-by-node (compile-tree (root point)))))))))


(deftest diegetic-target-remaps-child-regions-into-world-space
  (let [quad [[0 0 -2] [2 0 -2] [2 1 -2] [0 1 -2]]
        world (compile-tree
                [:gui/viewport-3d {:width 100 :height 50 :ops [viewport-camera]}
                 [:gui/diegetic-3d {:width 100 :height 50 :target/id ::screen :quad3d quad}
                  [:row [:rect {:width 50 :height 25}]
                   [:gui/button {:width 50 :height 25 :node-id ::surface-button :on-tap true}
                    [:rect {:width 50 :height 25}]]]]])
        nodes (world-nodes world)
        panel (first (filter #(= :scene/panel (:op/kind %)) nodes))
        group (get (region-groups world) ::surface-button)
        region (get-in group [:regions 0])]
    (is (= ::screen (:content panel)))
    (is (= {:width 100 :height 50} (:local-size panel)))
    (is (= quad (:quad3d panel)))
    ;; The panel is scoped inside the viewport's clipped group.
    (is (some #(and (= [:rect [0 0 100 50]] (:clip %))
                    (some (fn [[_ id]] (= (:id panel) id)) (:children %)))
              nodes))
    (is (= :world-3d (:space region)))
    (is (= {:width 50 :height 25} (:local-size region)))
    (is (= [[1.0 0.0 -2.0] [2.0 0.0 -2.0] [2.0 0.5 -2.0] [1.0 0.5 -2.0]]
           (:quad3d region)))
    (is (= [::surface-button] (mapv :node-id (get-in group [:op/meta :interaction/path]))))))


(defn- foreign-tree
  [attrs]
  [:gui/foreign-surface (merge {:foreign/id ::app :width 100 :height 100
                                :target/kind :cef-osr} attrs)
   [(fn []
      (gui-compiler/overlay [:gui/button {:width 40 :height 30 :node-id ::dropdown
                                 :on-tap true}]))]])


(deftest spatial-surface-children-use-loose-constraints
  (doseq [[tag attrs surface-kind] [[:gui/viewport-3d {:ops [viewport-camera]} :view/portal]
                                    [:gui/foreign-surface {:foreign/id ::app} :view/surface]]]
    (let [world (compile-tree
                  [:gui/row {:width 120 :height 50 :padding [3 5 7 11]}
                   [:rect {:width 10 :height 10}]
                   [tag (assoc attrs :width 20 :height 30 :flex {:grow 1})
                    [:rect {:width 6 :height 8 :node-id ::child :on-tap true}]]])
          nodes (world-nodes world)
          surface (first (filter #(= surface-kind (:op/kind %)) nodes))
          child (first (filter #(= ::child (get-in % [:op/meta :node-id])) nodes))]
      (is (every? true? (map == [94 30] (:extent surface))))
      (is (= [0 0 6 8] (:rect child)))
      (is (num= [[21 3] [6 8]] (last (world-draws world)))))))


(deftest foreign-surface-in-diegetic-target
  (let [frame (compile-world
                [:row [:rect {:width 30 :height 20}]
                 [:gui/viewport-3d {:width 100 :height 50 :ops [viewport-camera]}
                  [:gui/diegetic-3d {:width 100 :height 50 :target/id ::screen
                                     :quad3d [[0 0 -2] [2 0 -2] [2 1 -2] [0 1 -2]]}
                   [:gui/stack
                    [:gui/foreign-surface {:foreign/id ::app :width 40 :height 25
                                           :scale nil :mode nil :target/kind nil :config nil}]]]]])
        region (get-in (geometry/project frame) [:regions ::app :regions 0])
        result (foreign/step nil frame)]
    (is (= :world-3d (:space region)))
    (is (nil? (:rect region)))
    (is (= {:width 40 :height 25} (:local-size region)))
    (is (= [{:effect/kind :foreign-surface/attach :foreign/id ::app :attachment/gen 1
             :width 40 :height 25 :scale 1 :mode :external-texture :target/kind :remote :config {}}]
           (:effects result)))))


(declare xr-hover)


(deftest diegetic-regions-follow-texture-clips
  (let [frame (compile-world
                [:gui/diegetic-3d {:width 100 :height 50 :target/id ::screen
                                   :quad3d [[0 0 -2] [2 0 -2] [2 1 -2] [0 1 -2]]}
                 [:clip {:width 50 :height 25}
                  [:row
                   [:rect {:width 25 :height 25}]
                   [:rect {:width 30 :height 25 :node-id ::partial :on-tap true}]
                   [:rect {:width 20 :height 10 :node-id ::hidden :on-tap true}]]]
                 [:rect {:width 10 :height 10 :node-id ::outside-clip :on-tap true}]])
        nodes (presented frame)
        regions (into {} (map (fn [n] [(:node-id n) (get-in n [:regions 0 :quad3d])]) nodes))]
    (is (= ::outside-clip (:node-id (xr-hover nodes {:ray {:origin [0.1 0.1 0] :direction [0 0 -1]}}))))
    (is (= [[0.5 0.0 -2.0] [1.0 0.0 -2.0] [1.0 0.5 -2.0] [0.5 0.5 -2.0]]
           (::partial regions)))
    (is (not (contains? regions ::hidden)))
    (is (contains? regions ::outside-clip))))


(deftest foreign-surface-lifecycle
  (let [frame (compile-world (foreign-tree {}))
        attached (foreign/step nil frame)
        unchanged (foreign/step (:state attached) frame)
        resized (foreign/step (:state attached) (compile-world (foreign-tree {:width 120 :scale 2})))
        detached (foreign/step (:state resized) [])
        reattached (foreign/step (:state detached) frame)
        replaced (foreign/step (:state attached) (compile-world (foreign-tree {:config {:url "about:blank"}})))
        native (compile-world (foreign-tree {:mode :platform-view}))]
    (is (= [100 100] (:extent (first (filter #(= :view/surface (:op/kind %)) (vals (:nodes frame)))))))
    (is (= :host-view (get-in (metadata-by-node native) [::app :foreign/surface :mode])))
    (is (not-any? #{:attachment/gen} (tree-seq coll? seq frame)))
    (is (= [:foreign-surface/attach] (mapv :effect/kind (:effects attached))))
    (is (= [{:input/kind :foreign-surface/attached :foreign/id ::app :attachment/gen 1}]
           (:runtime-input attached)))
    (is (= {:state (:state attached) :effects [] :runtime-input []} unchanged))
    (is (= [{:effect/kind :foreign-surface/resize :foreign/id ::app :attachment/gen 1
             :width 120 :height 100 :scale 2}]
           (:effects resized)))
    (is (empty? (:runtime-input resized)))
    (is (= [{:effect/kind :foreign-surface/detach :foreign/id ::app :attachment/gen 1}]
           (:effects detached)))
    (is (= [{:input/kind :foreign-surface/detached :foreign/id ::app :attachment/gen 1}]
           (:runtime-input detached)))
    (is (empty? (get-in detached [:state :attachments])))
    (is (= 2 (get-in reattached [:state :attachments ::app :attachment/gen])))
    (is (= [:foreign-surface/detach :foreign-surface/attach] (mapv :effect/kind (:effects replaced))))))


(deftest dropdown-intercepts-foreign-surface-pointer-replay
  (let [frame (compile-world (foreign-tree {}))
        nodes (presented frame)
        geometry {:message/kind :dao.terminal/presented-geometry
                  :generation-id u/generation :coordinate-space-id u/space-id
                  :frame-id u/frame-id :nodes nodes}
        attached (first (:runtime-input (foreign/step nil frame)))
        inputs [(u/rt 0 u/t0 :terminal (u/coordinate-space-change {:coordinate-space-id u/space-id}))
                (u/rt 1 u/t0 :geometry geometry)
                (u/rt 2 u/t0 :profile (u/input-profile {}))
                (u/rt 3 u/t0 :foreign-surface attached)
                (u/rt 4 u/t0 :subscription (u/sub-add "dropdown" ::dropdown :tap))
                (pointer 5 :down 1 20 380) (pointer 6 :up 1 20 380)
                (pointer 7 :down 2 80 350) (pointer 8 :up 2 80 350)]
        outputs (:outputs (event/replay (event/initial-state) inputs))
        forwarded (filter #(= :foreign-surface/input (:effect/kind %)) outputs)]
    (is (not-any? :diagnostic/kind outputs))
    (is (= ["dropdown"] (keep :subscription/id (filter :dispatch/kind outputs))))
    (is (= [:down :up] (mapv #(get-in % [:packet :phase]) forwarded)))
    (is (= [[::app 1] [::app 1]] (mapv (juxt :foreign/id :attachment/gen) forwarded)))
    (is (= [2 2] (mapv #(get-in % [:packet :pointer :id]) forwarded)))))


(deftest derived-accessibility-and-focus
  (let [attrs {:a11y/role :button :a11y/label "Save" :a11y/value false
               :a11y/states #{:enabled} :a11y/actions #{:activate :focus}
               :focus/order -9007199254740991 :focus/scope ::toolbar}
        frame (compile-world
                [:transform {:node-id ::group :translate [10 20] :a11y/role :region}
                 [:row
                  [:rect (merge attrs {:node-id ::save :gui/focusable true :width 20 :height 10})]
                  [:rect {:node-id ::outside :width 10 :height 10
                          :focus/order 0 :focus/scope ::other :a11y/states #{:focusable}}]
                  [:rect {:node-id ::next :width 10 :height 10
                          :focus/order 9007199254740991 :focus/scope ::toolbar
                          :a11y/states #{:focusable}}]]])
        nodes (presented frame)
        geometry {:message/kind :dao.terminal/presented-geometry
                  :generation-id u/generation :coordinate-space-id u/space-id
                  :frame-id u/frame-id :nodes nodes}
        [group] (a11y/accessibility-tree {:nodes (geometry/report-nodes (geometry/project frame))})
        [save] (:children group)
        start (:state (event/replay
                        (event/initial-state)
                        [(u/rt 0 u/t0 :terminal (u/coordinate-space-change {:coordinate-space-id u/space-id}))
                         (u/rt 1 u/t0 :geometry geometry)]))
        tab (fn [state runtime-seq input-seq modifiers]
              (event/step state
                          (u/rt runtime-seq (+ u/t0 runtime-seq) :keyboard
                                {:input/kind :keyboard :generation-id u/generation
                                 :input-seq input-seq :time-us (+ u/t0 runtime-seq)
                                 :focus-id (get-in state [:focus :id])
                                 :key {:code :tab :location :standard} :phase :down
                                 :modifiers modifiers :repeat? false})))
        focus-request (fn [result]
                        (first (keep #(when (= :dao.gui.event/focus-request (:effect/kind %))
                                        (:node-id %))
                                     (:outputs result))))
        first-tab (tab start 2 0 #{})
        released (:state
                   (event/step (:state first-tab)
                               (u/rt 3 (+ u/t0 3) :keyboard
                                     {:input/kind :keyboard :generation-id u/generation
                                      :input-seq 1 :time-us (+ u/t0 3) :focus-id ::save
                                      :key {:code :tab :location :standard} :phase :up
                                      :modifiers #{} :repeat? false})))
        right (event/step (:state first-tab)
                          (u/rt 3 (+ u/t0 3) :gamepad
                                {:input/kind :gamepad :generation-id u/generation
                                 :input-seq 0 :time-us (+ u/t0 3) :gamepad/id 0
                                 :event/type :button :control :dpad-right
                                 :value 1 :pressed? true}))]
    (is (= (update attrs :a11y/states conj :focusable)
           (select-keys (::save (metadata-by-node frame)) (keys attrs))))
    (is (every? #(empty? (select-keys % (keys attrs))) (vals (:nodes frame))))
    (is (every? #(or (= :meta/region (:op/kind %))
                     (empty? (select-keys (:op/meta %) (keys attrs))))
                (vals (:nodes frame))))
    (is (= [::group :region [::save ::outside ::next]]
           [(:node-id group) (:role group) (mapv :node-id (:children group))]))
    (is (= {:node-id ::save :role :button :label "Save" :value false
            :states #{:enabled :focusable} :actions #{:activate :focus}
            :bounds {:x 10.0 :y 20.0 :width 20.0 :height 10.0} :children []}
           save))
    (is (= ::save (focus-request first-tab)))
    ;; star3-1: Tab and Shift-Tab are confined to the focused node's active
    ;; :focus/scope, so ::outside (scope ::other) is never reached from ::save.
    (is (= ::next (focus-request (tab released 4 2 #{}))))
    (is (= ::next (focus-request (tab released 4 2 #{:shift}))))
    (is (= ::next (focus-request right)))
    (is (= ::next (get-in right [:state :focus :node-id])))))


(deftest validates-authored-focus-order
  (doseq [order [nil "1" 1.5 -9007199254740992 9007199254740992]]
    (is (= :invalid-focus-order
           (:reason (compile-error [:rect {:node-id ::save :width 10 :height 10
                                           :focus/order order}]
                                   capabilities))))))


(deftest accessibility-uses-presented-quad
  (let [geometry {:nodes [{:node-id ::quad :op/meta {:a11y/role :heading :a11y/label "Details"}
                           :regions [{:quad [[3 1] [8 4] [6 7] [1 4]]}]}
                          {:node-id ::interaction-only :bounds {:x 1 :y 1 :width 2 :height 2}}
                          {:node-id ::invisible :op/meta {:a11y/label "Hidden"}}]}]
    (is (= [{:node-id ::quad :role :heading :label "Details"
             :value nil :states nil :actions nil
             :bounds {:x 1 :y 1 :width 7 :height 6} :children []}]
           (a11y/accessibility-tree geometry)))))


(deftest validates-authored-accessibility-and-focus-id
  (doseq [[attrs reason] [[{:a11y/states [:focusable]} :invalid-a11y-states]
                          [{:a11y/actions :activate} :invalid-a11y-actions]
                          [{:node-id 1 :gui/focusable true} :invalid-node-id]
                          [{:node-id [] :a11y/states #{:focusable}} :invalid-node-id]]]
    (is (= reason
           (:reason (compile-error [:rect (merge {:node-id ::save :width 10 :height 10}
                                                 attrs)]
                                   capabilities))))))


(deftest accessibility-overlays-leave-pointer-target-reachable
  (let [geometry (u/presented-geometry {:node-id ::save})
        overlay (fn [id events order]
                  (-> (u/presented-geometry {:node-id id :recognizers [] :paint-order order})
                      (get-in [:nodes 0])
                      (assoc :op/meta {:a11y/label (name id) :interactive-events events
                                       :recognizers []})))
        geometry (update geometry :nodes conj
                         (overlay ::label #{} 101)
                         (overlay ::focus-only #{:focus} 102))
        inputs [(u/rt 0 u/t0 :terminal (u/coordinate-space-change {:coordinate-space-id u/space-id}))
                (u/rt 1 u/t0 :geometry geometry)
                (u/rt 2 u/t0 :profile (u/input-profile {}))
                (u/rt 3 u/t0 :subscription (u/sub-add "tap" ::save :tap))
                (pointer 4 :down 1 30 20)
                (pointer 5 :up 1 30 20)]
        {:keys [state outputs]} (event/replay (event/initial-state) inputs)]
    (is (= [::label ::focus-only] (mapv :node-id (a11y/accessibility-tree geometry))))
    (is (= [::save ::label ::focus-only] (mapv :node-id (get-in state [:geometry :regions]))))
    (is (not-any? :diagnostic/kind outputs))
    (is (= ["tap"] (keep :subscription/id (filter :dispatch/kind outputs))))))


(deftest accessibility-prefers-visible-multipart-regions
  (let [quad [[2 3] [6 3] [6 7] [2 7]]
        clipped {:bounds {:x 0 :y 0 :width 0 :height 7} :quad quad}
        geometry {:nodes [{:node-id ::multipart :op/meta {:a11y/label "Parts"}
                           :screen-rect [0 0 100 100]
                           :regions [{:quad quad}
                                     {:bounds {:x 10 :y 5 :width 2 :height 4}}
                                     clipped]}
                          {:node-id ::clipped :op/meta {:a11y/label "Clipped"}
                           :screen-rect [0 0 100 100] :regions [clipped]}
                          {:node-id ::flat :op/meta {:a11y/label "Flat"}
                           :quad [[0 0] [1 0] [2 0]]}
                          {:node-id ::invalid-rect :op/meta {:a11y/label "Invalid"}
                           :screen-rect [0 0 nil 10]}]}]
    (is (= [[::multipart {:x 2 :y 3 :width 10 :height 6}]]
           (mapv (juxt :node-id :bounds) (a11y/accessibility-tree geometry))))))


(defn- platform-view-tree
  [translate attrs]
  [:transform {:translate translate}
   [:gui/foreign-surface (merge {:foreign/id ::app :width 40 :height 25
                                 :target/kind :cef-osr :mode :platform-view}
                                attrs)]])


(deftest platform-view-tracks-axis-aligned-bounds
  (let [attached (foreign/step nil (compile-world (platform-view-tree [30 10] {})))]
    (is (= [{:effect/kind :foreign-surface/attach :foreign/id ::app :attachment/gen 1
             :width 40.0 :height 25.0 :scale 1 :mode :platform-view
             :target/kind :cef-osr :config {}
             :rect [30.0 10.0 40.0 25.0]}]
           (:effects attached)))
    (is (= [30.0 10.0 40.0 25.0] (:rect (get-in attached [:state :attachments ::app]))))
    (let [moved (foreign/step (:state attached)
                              (compile-world (platform-view-tree [60 10] {})))]
      (is (= [{:effect/kind :foreign-surface/resize :foreign/id ::app :attachment/gen 1
               :width 40.0 :height 25.0 :scale 1 :rect [60.0 10.0 40.0 25.0]}]
             (:effects moved)))
      (is (= [60.0 10.0 40.0 25.0]
             (:rect (get-in moved [:state :attachments ::app])))))
    (let [resized (foreign/step (:state attached)
                                (compile-world (platform-view-tree [30 10] {:width 50})))]
      (is (= [{:effect/kind :foreign-surface/resize :foreign/id ::app :attachment/gen 1
               :width 50.0 :height 25.0 :scale 1 :rect [30.0 10.0 50.0 25.0]}]
             (:effects resized))))
    (let [unchanged (foreign/step (:state attached)
                                  (compile-world (platform-view-tree [30 10] {})))]
      (is (= {:state (:state attached) :effects [] :runtime-input []} unchanged)))
    ;; External-texture mode keeps the v7-4 effect shape: no layout rect.
    (is (not-any? #(contains? % :rect)
                  (:effects (foreign/step
                              nil (compile-world
                                    [:transform {:translate [30 10]}
                                     [:gui/foreign-surface {:foreign/id ::app :width 40 :height 25
                                                            :target/kind :cef-osr}]])))))))


(deftest platform-view-overlay-splits-lowered-frame
  (let [world (compile-tree
                [:stack
                 [:rect {:width 20 :height 20}]
                 [:transform {:translate [30 10]}
                  [:gui/foreign-surface {:foreign/id ::app :width 40 :height 25
                                         :mode :platform-view :scale nil
                                         :target/kind nil :config nil}
                   [(fn []
                      (gui-compiler/overlay [:gui/button {:width 40 :height 30 :node-id ::dropdown
                                                 :on-tap true}
                                    [:rect {:width 40 :height 30}]]))]]]])
        groups (region-groups world)
        translations (vec (keep :transform (world-nodes world)))
        ;; The World carries the host-composited surface and the dropdown as an
        ;; overlay region of higher precedence; the pre-World lowering consumed
        ;; exactly this as the flat frame below (World canvas lowering has no
        ;; :view/surface coverage, so the split is lowered from the flat form).
        frame [{:op/kind :draw/fill-rect :rect [0 0 20 20] :color [0 0 0 1]}
               {:op/kind :transform/push :translate [30 10]}
               {:op/kind :meta/region :rect [0 0 40 25]
                :op/meta {:node-id ::app :foreign/id ::app
                          :foreign/surface {:mode :platform-view :target/kind :remote
                                            :config {} :scale 1}
                          :op/precedence 0}}
               {:op/kind :transform/pop}
               {:op/kind :transform/push :translate [30 10]}
               {:op/kind :meta/region :rect [0 0 40 30]
                :op/meta {:node-id ::dropdown :interactive-events #{:tap}
                          :recognizers [(u/tap-decl ::dropdown)] :op/precedence 1}}
               {:op/kind :draw/fill-rect :rect [0 0 40 30] :color [0 0 0 1]}
               {:op/kind :transform/pop}]
        lowered (plan/project frame capabilities)]
    (is (= :host-view (get-in groups [::app :op/meta :foreign/surface :mode])))
    (is (< (get-in groups [::app :op/meta :op/precedence])
           (get-in groups [::dropdown :op/meta :op/precedence])))
    (is (= [[:translate 30 10] [:translate 30 10]] translations))
    (is (some? (get-in world [:nodes :overlay])))
    (is (= [:under-layer :over-layer] (mapv :layer (:passes lowered))))
    (is (= [[[0 0 20 20]] [[0 0 40 30]]]
           (mapv (fn [pass] (mapv (comp :rect :op) (:draws pass))) (:passes lowered))))
    (is (= [nil [0 0 0 0]]
           (mapv #(get-in % [:color :clear-value]) (:passes lowered))))
    (is (= [{:foreign/id ::app :rect [30.0 365.0 40.0 25.0]}]
           (:platform-view/splits lowered)))))


(deftest platform-view-unsupported-placements-emit-explicitly
  (let [diegetic (compile-world
                   [:gui/viewport-3d {:width 100 :height 50 :ops [viewport-camera]}
                    [:gui/diegetic-3d {:width 100 :height 50 :target/id ::screen
                                       :quad3d [[0 0 -2] [2 0 -2] [2 1 -2] [0 1 -2]]}
                     [:gui/foreign-surface {:foreign/id ::app :width 40 :height 25
                                            :mode :platform-view :scale nil
                                            :target/kind nil :config nil}]]])
        rotated (compile-world
                  [:transform {:rotate 0.5}
                   [:gui/foreign-surface {:foreign/id ::app :width 40 :height 25
                                          :mode :platform-view :scale nil
                                          :target/kind nil :config nil}]])
        rotated-clip [{:op/kind :transform/push :rotate 0.5}
                      {:op/kind :clip/push-rect :rect [0 0 40 25]}
                      {:op/kind :transform/pop}
                      {:op/kind :meta/region :rect [0 0 40 25]
                       :op/meta {:foreign/id ::app
                                 :foreign/surface {:mode :platform-view}}}
                      {:op/kind :clip/pop}]
        attached (foreign/step nil (compile-world (platform-view-tree [30 10] {})))
        refused (foreign/step (:state attached) rotated)]
    (is (= [{:effect/kind :foreign-surface/unsupported :foreign/id ::app
             :reason :world-3d-space}]
           (:effects (foreign/step nil diegetic))))
    (is (empty? (get-in (foreign/step nil diegetic) [:state :attachments])))
    (is (= [{:effect/kind :foreign-surface/unsupported :foreign/id ::app
             :reason :non-axis-aligned-transform}]
           (:effects (foreign/step nil rotated))))
    (is (= [{:effect/kind :foreign-surface/unsupported :foreign/id ::app
             :reason :non-axis-aligned-clip}]
           (:effects (foreign/step nil rotated-clip))))
    ;; An attached platform view is refused explicitly — detach plus the
    ;; unsupported notice — never silently kept or degraded.
    (is (= [:foreign-surface/detach :foreign-surface/unsupported]
           (mapv :effect/kind (:effects refused))))
    (is (= {:effect/kind :foreign-surface/unsupported :foreign/id ::app
            :reason :non-axis-aligned-transform :attachment/gen 1}
           (last (:effects refused))))
    (is (empty? (get-in refused [:state :attachments])))
    (is (= [{:effect/kind :foreign-surface/unsupported :foreign/id ::app
             :reason :non-axis-aligned-transform}]
           (:effects (foreign/step nil (compile-world
                                         [:transform {:rotate 3.141592653589793}
                                          [:gui/foreign-surface {:foreign/id ::app :width 40 :height 25
                                                                 :mode :platform-view :scale nil
                                                                 :target/kind nil :config nil}]])))))
    (is (= [{:effect/kind :foreign-surface/unsupported :foreign/id ::app
             :reason :non-axis-aligned-transform}]
           (:effects (foreign/step nil (compile-world
                                         [:transform {:scale [-1 1]}
                                          [:gui/foreign-surface {:foreign/id ::app :width 40 :height 25
                                                                 :mode :platform-view :scale nil
                                                                 :target/kind nil :config nil}]])))))))


(defn- xr-quad
  [z]
  {:quad3d [[-1 -1 z] [1 -1 z] [1 1 z] [-1 1 z]]
   :local-size {:width 200 :height 100}})


(defn- xr-node
  [id region & recognizers]
  (-> (u/presented-geometry {:node-id id :recognizers (if (seq recognizers) (vec recognizers) [(u/tap-decl id)])})
      (get-in [:nodes 0])
      (assoc :regions [region])))


(defn- xr-boot
  [nodes & subscriptions]
  (:state (event/replay
            (event/initial-state)
            (into [(u/rt 0 u/t0 :terminal (u/coordinate-space-change {:coordinate-space-id u/space-id}))
                   (u/rt 1 u/t0 :geometry (assoc (u/presented-geometry {}) :nodes nodes))
                   (u/rt 2 u/t0 :profile (u/input-profile {}))]
                  (map-indexed #(u/rt (+ 3 %1) u/t0 :subscription %2) subscriptions)))))


(defn- xr-input
  [seq phase hand x & [overrides]]
  (let [t (+ u/t0 (* 10000 seq))]
    (u/rt seq t :xr
          (merge {:input/kind :xr-hand-pinch :generation-id u/generation
                  :xr/session-epoch 1 :xr/frame-seq seq :input-seq seq
                  :time-us t :xr/source-id hand :xr/tracking-state :tracked
                  :phase phase :ray {:origin [x 0 0] :direction [0 0 -1]}}
                 overrides))))


(deftest xr-priority-and-malformed-envelopes
  (is (= 9 (event/source-priority :xr {})))
  (is (apply < (map #(event/source-priority % {}) [:gamepad :xr :foreign-surface :timer])))
  (let [state (xr-boot [(xr-node ::panel (xr-quad -2))])
        packet (xr-input 10 :down :left-hand 0)
        nan #?(:cljd (/ 0.0 0.0) :clj Double/NaN :cljs js/NaN :jolt (/ 0.0 0.0))]
    (doseq [overrides [{:ray {:origin [0 0 0] :direction [0 0 -2]}}
                       {:grip-pose {:position [0 nan 0] :orientation [0 0 0 1]}}
                       {:xr/frame-seq nil} {:phase :start} {:xr/source-id nil}]]
      (let [result (event/step state (update packet :runtime/value merge overrides))]
        (is (= state (:state result)))
        (is (= [:dao.gui.event/malformed-xr-event] (mapv :diagnostic/kind (:outputs result))))))))


(deftest xr-tracked-pointer-and-pinch-require-ray
  (let [state (xr-boot [(xr-node ::panel (xr-quad -2))])]
    (doseq [kind [:xr-pointer :xr-hand-pinch]]
      (let [packet (update (xr-input 10 :down :left-hand 0 {:input/kind kind})
                           :runtime/value dissoc :ray)
            result (event/step state packet)]
        (is (= state (:state result)))
        (is (= [:dao.gui.event/malformed-xr-event]
               (mapv :diagnostic/kind (:outputs result))))))))


(deftest xr-input-sequence-gap
  (let [state (xr-boot [(xr-node ::panel (xr-quad -2))])
        first-packet (event/step state (xr-input 10 :hover :gaze 0))
        gap (event/step (:state first-packet) (xr-input 12 :hover :gaze 0))
        resumed (event/step (:state gap) (xr-input 13 :hover :gaze 0))]
    (is (= [12] (mapv :input-seq (filter #(= :dao.gui.event/input-sequence-gap
                                             (:diagnostic/kind %))
                                         (:outputs gap)))))
    (is (not-any? :diagnostic/kind (:outputs resumed)))))


(deftest xr-foreign-surface-tracking-loss-cancel
  (let [panel (xr-node ::panel (assoc (xr-quad -2) :op/meta {:foreign/id ::app}))
        {outputs :outputs}
        (event/replay (xr-boot [panel])
                      [(u/rt 3 u/t0 :foreign-surface
                             {:input/kind :foreign-surface/attached
                              :foreign/id ::app :attachment/gen 1})
                       (xr-input 10 :down :left-hand 0)
                       (update (xr-input 11 :move :left-hand 0 {:xr/tracking-state :lost})
                               :runtime/value dissoc :ray)])
        forwarded (filter #(= :foreign-surface/input (:effect/kind %)) outputs)]
    (is (= [[:down ::app] [:cancel ::app]]
           (mapv (fn [{:keys [packet foreign/id]}] [(:phase packet) id]) forwarded)))))


(deftest xr-focus-without-screen-bounds
  (let [panel (assoc (xr-node ::panel (xr-quad -2))
                     :op/meta {:a11y/states #{:focusable} :focus/order 0})
        state (xr-boot [panel])
        press (fn [state runtime-seq input-seq code]
                (event/step state
                            (u/rt runtime-seq (+ u/t0 runtime-seq) :keyboard
                                  {:input/kind :keyboard :generation-id u/generation
                                   :input-seq input-seq :time-us (+ u/t0 runtime-seq)
                                   :focus-id (get-in state [:focus :id])
                                   :key {:code code :location :standard}
                                   :phase :down :modifiers #{} :repeat? false})))
        focused (:state (press state 3 0 :tab))]
    (is (nil? (get-in state [:geometry :regions 0 :bounds])))
    (is (= ::panel (get-in focused [:focus :node-id])))
    (is (= ::panel (get-in (press focused 4 1 :arrow-right)
                           [:state :focus :node-id])))))


(deftest xr-input-order-and-orphan-packets
  (let [state (xr-boot [(xr-node ::panel (xr-quad -2))])
        packet (xr-input 10 :move :left-hand 0)
        diagnostic (fn [packet]
                     (get-in (event/step state packet) [:outputs 0 :diagnostic/kind]))]
    (is (= :dao.gui.event/unrecognized-event-kind
           (diagnostic (assoc-in packet [:runtime/value :input/kind] :pointer))))
    (is (= :dao.gui.event/late-runtime-input
           (diagnostic (-> packet
                           (assoc :runtime/time-us (dec u/t0))
                           (assoc-in [:runtime/value :input-seq] 0.5)))))
    (doseq [phase [:move :up :cancel]]
      (is (= :dao.gui.event/orphan-pointer-packet
             (diagnostic (assoc-in packet [:runtime/value :phase] phase)))))
    (is (empty? (:outputs (event/step state
                                      (update packet :runtime/value
                                              #(-> % (dissoc :ray)
                                                   (assoc :xr/tracking-state :lost)))))))))


(defn- xr-hover
  [nodes & [overrides]]
  (->> (event/step (xr-boot nodes) (xr-input 10 :hover :gaze 0 overrides))
       :outputs
       (some #(when (and (= :pointer (:event/kind %)) (= :hover (:phase %))) %))))


(deftest xr-raycast-composition-and-distance
  (let [eye (xr-node ::eye (xr-quad -1))
        layer (fn [id z order index]
                (xr-node id (assoc (xr-quad z) :xr/layer? true
                                   :layer/order order :layer/submission-index index)))
        quad (layer ::quad -3 2 0)
        later (layer ::later -4 2 1)
        cylinder {:xr/layer? true :layer/id ::cylinder :layer/order 3
                  :layer/submission-index 2 :layer/space :head-locked
                  :local-size {:width 200 :height 100}
                  :xr/cylinder {:pose {:position [0 0 -1] :orientation [0 0 0 1]}
                                :radius-m 2 :width-m 2 :height-m 2}}
        reversed (update (xr-quad -2) :quad3d #(mapv % [1 0 3 2]))]
    (is (= ::eye (:node-id (xr-hover [eye]))))
    (is (= ::quad (:node-id (xr-hover [eye quad]))))
    (is (= ::later (:node-id (xr-hover [later eye quad]))))
    (is (= ::quad (:node-id (xr-hover [quad (layer ::lower -0.5 1 9)]))))
    (let [hit (xr-hover [eye cylinder])]
      (is (= ::cylinder (:node-id hit)))
      (is (== 3 (:hit/distance-m hit)))
      (is (== 100 (get-in hit [:local-position :x])))
      (is (== 50 (get-in hit [:local-position :y]))))
    (is (nil? (xr-hover [cylinder] {:ray {:origin [0 0 -4] :direction [0 0 1]}})))
    (is (nil? (xr-hover [(xr-node ::back reversed)])))
    (is (= ::back (:node-id (xr-hover [(xr-node ::back (assoc reversed :region/double-sided? true))]))))
    (let [angled (assoc (xr-quad -2) :quad3d [[-1 -1 -1] [1 -1 -3] [1 1 -3] [-1 1 -1]])]
      (is (== 2 (:hit/distance-m (xr-hover [(xr-node ::angled angled)])))))
    (let [a (xr-node ::a (assoc (xr-quad -1.0000004) :op/precedence 2))
          b (xr-node ::b (assoc (xr-quad -1) :op/precedence 1))
          hit (xr-hover [b a])]
      (is (= ::a (:node-id hit)))
      (is (== 1 (:hit/distance-m hit))))
    (is (= ::a (:node-id (xr-hover [(xr-node ::b (xr-quad -2))
                                    (xr-node ::a (xr-quad -2))]))))))


(deftest xr-pinch-and-two-hand-tracking-loss
  (let [panel (xr-node ::panel (xr-quad -2))
        state (xr-boot [panel] (u/sub-add "tap" ::panel :tap))
        outputs (:outputs (event/replay state [(xr-input 10 :down :right-hand 0)
                                               (xr-input 11 :up :right-hand 0)]))
        tap (some #(when (= :tap (:gesture/kind %)) %) outputs)]
    (is (= :recognized (:phase tap)))
    (is (== 100 (get-in tap [:local-position :x])))
    (is (== 50 (get-in tap [:local-position :y])))
    (is (== 2 (:hit/distance-m tap)))
    (is (some #(= "tap" (:subscription/id %)) outputs)))
  (let [transform (assoc (u/transform-decl ::panel) :config {:contacts {:min 2 :max 2}})
        panel (xr-node ::panel (xr-quad -2) transform)
        state (xr-boot [panel] (u/sub-add "transform" ::panel :transform))
        {active :state outputs :outputs}
        (event/replay state [(xr-input 10 :hover :left-hand -0.25)
                             (xr-input 11 :down :left-hand -0.25)
                             (xr-input 12 :down :right-hand 0.25)
                             (xr-input 13 :move :right-hand 0.75)])
        {cancelled :state cancels :outputs}
        (event/step active (xr-input 14 :up :left-hand 0 {:xr/tracking-state :lost}))]
    (is (= 1 (count (:arenas active))))
    (is (= 2 (count (:contacts (first (vals (:arenas active)))))))
    (is (some #(and (= :transform (:gesture/kind %)) (= :start (:phase %))) outputs))
    (is (empty? (:arenas cancelled)))
    (is (empty? (:pointers cancelled)))
    (is (empty? (:hovers cancelled)))
    (is (not-any? #(= :up (:phase %)) cancels))
    (is (some #(and (= :transform (:gesture/kind %)) (= :cancel (:phase %))
                    (= :xr-tracking-lost (:reason %))) cancels))
    (is (= 2 (count (filter #(and (= :pointer (:event/kind %)) (= :cancel (:phase %))
                                  (= :xr-tracking-lost (:reason %))) cancels))))))


(deftest xr-tracking-loss-cancels-pan
  (let [panel (xr-node ::panel (xr-quad -2) (u/pan-decl ::panel))
        {active :state outputs :outputs}
        (event/replay (xr-boot [panel] (u/sub-add "pan" ::panel :pan))
                      [(xr-input 10 :down :left-hand 0)
                       (xr-input 11 :move :left-hand 0.5)])
        {state :state cancelled :outputs}
        (event/step active (update (xr-input 12 :move :left-hand 0.5 {:xr/tracking-state :lost})
                                   :runtime/value dissoc :ray))]
    (is (some #(and (= :pan (:gesture/kind %)) (= :start (:phase %))) outputs))
    (is (some #(and (= :pan (:gesture/kind %)) (= :cancel (:phase %))
                    (= :xr-tracking-lost (:reason %))) cancelled))
    (is (= [:dao.gui.event/arena-decision :gesture :dao.gui.event/subscriber]
           (into []
                 (keep (fn [output]
                         (cond (= :dao.gui.event/arena-decision (:event/kind output))
                               (:event/kind output)
                               (= :pan (:gesture/kind output)) :gesture
                               (= "pan" (:subscription/id output)) (:dispatch/kind output))))
                 cancelled)))
    (is (empty? (:arenas state)))
    (is (empty? (:pointers state)))
    (is (not-any? #(contains? #{:up :end} (:phase %)) cancelled))))


(deftest xr-lowered-head-locked-cylinder-wins-over-eye-pass
  (let [world-region (merge (update (xr-quad 2.5) :quad3d #(mapv % [1 0 3 2]))
                            {:op/kind :meta/region :region/space :world-3d
                             :op/meta {:node-id ::eye}})
        layer {:op/kind :xr/layer-cylinder :layer/id ::cylinder
               :layer/source [:external :foreign/id]
               :layer/space :head-locked
               :layer/pose {:position [0 0 -1] :orientation [0 0 0 1]}
               :layer/size [2 2] :layer/radius-m 2 :layer/order 0
               :layer/alpha-mode :opaque :local-size {:width 200 :height 100}}
        nodes (:geometry-report
                (plan/project
                  [{:op/kind :xr/eye-begin :xr/eye :left} world-region
                   {:op/kind :xr/eye-end} layer]
                  {:surface/kind :xr-stereo
                   :xr/head-pose {:position [0 0 0] :orientation [0 1 0 0]}}))
        ray {:ray {:origin [0 0 2] :direction [0 0 1]}}
        hit (xr-hover nodes ray)]
    (is (= ::cylinder (:node-id hit)))
    (is (== 1 (:hit/distance-m hit)))
    (is (== 100 (get-in hit [:local-position :x])))
    (is (== 50 (get-in hit [:local-position :y])))))
