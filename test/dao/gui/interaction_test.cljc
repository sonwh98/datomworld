(ns dao.gui.interaction-test
  (:require [clojure.test :refer [deftest is]]
            [dao.gui.compiler :as gui]
            [dao.gui.event :as event]
            [dao.gui.event.util :as u]
            [dao.postgraphics.lowering :as lowering]))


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
  (gui/compile-ui root nil nil capabilities))


(defn- metadata-by-node
  [frame]
  (into {} (keep (fn [{:keys [op/kind op/meta]}]
                   (when (= :meta/region kind)
                     [(:node-id meta) meta])))
        frame))


(deftest lowers-authored-interaction
  (let [frame (compile-tree tree)
        metadata (metadata-by-node frame)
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
    (is (= [::scroll ::button ::canvas]
           (mapv :node-id (:geometry-report
                            (lowering/lower-frame frame capabilities)))))
    (is (not-any? #{:on-tap :on-key :on-text :on-hover :gui/gestures :gui/id}
                  (filter keyword? (tree-seq coll? seq frame))))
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
  (let [nodes (:geometry-report (lowering/lower-frame (compile-tree tree) capabilities))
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
        frame (compile-tree
                [:gui/scroll {:node-id scroll-id, :width 100, :height 80,
                              :offset [0 0], :axis :y}
                 [:rect {:width 100, :height 160}]])
        geometry {:message/kind :dao.terminal/presented-geometry,
                  :generation-id u/generation, :coordinate-space-id u/space-id,
                  :frame-id u/frame-id,
                  :nodes (:geometry-report (lowering/lower-frame frame capabilities))}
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
  (try (gui/compile-ui root nil nil caps)
       nil
       (catch #?(:clj clojure.lang.ExceptionInfo :cljs :default :cljd Object
                 :jolt Exception) e
         (ex-data e))))


(deftest affine-profile-and-invalid-declarations
  (let [button [:gui/button {:node-id ::button, :width 20, :height 10, :on-tap [:save]}]
        transform [:transform {:rotate 0.5} [:clip {:width 40, :height 40} button]]
        portal [:transform {:scale [2 3]}
                [(fn [] (gui/overlay button))]]]
    (doseq [root [transform portal [:transform {:scale [2 3]} button]]]
      (is (= :dao.gui/translate-only-violation
             (:diagnostic/kind (compile-error root {}))))
      (is (contains? (metadata-by-node (compile-tree root)) ::button)))
    (let [scaled (lowering/lower-frame (compile-tree [:transform {:scale [2 3]} button])
                                       capabilities)]
      (is (= 4 (count (get-in scaled [:geometry-report 0 :regions 0 :quad])))))
    (let [rotated [:transform {:rotate 0.5}
                   [:clip {:width 40, :height 30}
                    [:gui/button {:node-id ::rotated, :width 20, :height 10,
                                  :on-tap [:tap]}]]]
          transformed-scroll [:transform {:scale [1.5 2], :rotate 0.25}
                              [:gui/scroll {:node-id ::transformed-scroll,
                                            :width 40, :height 30, :offset [0 0]}
                               [:rect {:width 50, :height 60}]]]
          frame (lowering/lower-frame (compile-tree [:stack rotated transformed-scroll])
                                      capabilities)]
      (is (= [::rotated ::transformed-scroll] (mapv :node-id (:geometry-report frame))))
      (let [quad (get-in frame [:geometry-report 0 :regions 0 :quad])]
        (is (not= (get-in quad [0 1]) (get-in quad [1 1]))))
      (doseq [version [1 2 3 4 5]]
        (is (thrown-with-msg? #?(:clj clojure.lang.ExceptionInfo :cljs js/Error
                                 :cljd Object :jolt Exception)
                              #"clip/push-rect requires translate-only ancestry"
              (lowering/lower-frame (compile-tree rotated)
                                    (assoc capabilities :postgraphics/version version)))))
      (is (every? #(= 4 (count (get-in % [:regions 0 :quad])))
                  (:geometry-report frame))))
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


(defn- draw-translations
  [frame]
  (second
    (reduce (fn [[stack draws] {:keys [op/kind translate rect]}]
              (case kind
                :transform/push [(conj stack (mapv + (peek stack) translate)) draws]
                :transform/pop [(pop stack) draws]
                :draw/fill-rect [stack (conj draws [(peek stack) (subvec rect 2)])]
                [stack draws]))
            [[[0 0]] []] frame)))


(deftest constrained-layouts
  (let [tile [:rect {:width 20 :height 10}]
        result (fn [root] (draw-translations (compile-tree root)))]
    (is (= [[[0 2.0] [20 10]] [[25 2.0] [75.0 10]]]
           (result [:gui/row {:width 100 :height 14 :gap 5 :cross-align :center}
                    tile (assoc-in tile [1 :flex] {:grow 1})])))
    (is (= [[[0 0] [15.0 10]] [[15.0 0] [15.0 10]]]
           (result [:gui/row {:width 30} tile tile])))
    (is (= [[[0 0] [40.0 10]] [[40.0 0] [20.0 10]]]
           (result [:gui/row {:width 60}
                    [:rect {:width 100 :height 10}]
                    [:rect {:width 50 :height 10}]])))
    (is (= [[[0 0] [20 10]] [[22 0] [20 10]] [[0 12] [20 10]]]
           (result [:gui/wrap {:width 42 :gap 2} tile tile tile])))
    (is (= [[[0 0] [10 10]] [[12 0] [20 10]] [[34 0] [35.0 10]] [[71.0 0] [30.0 10]]]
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
          frame (compile-tree [:gui/stack {:width 40 :height 20 :alignment :center}
                               (button ::front 4) (button ::back -1)])
          metadata (metadata-by-node frame)]
      (is (= {:op/kind :transform/push :translate [10.0 5.0]} (first frame)))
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
      (let [result (gui/compile [:gui/column node tile] nil {} capabilities)]
        (is (= #{:frame :diagnostics} (set (keys result))))
        (is (= [] (:diagnostics result)))
        (is (= expected (draw-translations (:frame result))))))))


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
      (is (= [[0 -22] [50 10]] (first (draw-translations frame))))
      (is (= {:op/kind :clip/push-rect :rect [0 0 50 33]} (first frame)))))
  (let [calls (volatile! [])
        frame (compile-tree
                [:gui/list {:width 50 :height 30 :item-count 5 :item-extent (constantly 10)
                            :viewport-offset 23
                            :render-item (fn [i]
                                           (vswap! calls conj i)
                                           [:rect {:width 50 :height (+ 10 i)}])}])]
    (is (= [0 1 2 3 4] @calls))
    (is (= [[0 -3] [50 12]] (nth (draw-translations frame) 2)))))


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
          initial (gui/compile (form ::first-parent 0 20) nil {:unrelated 1} caps {})
          changed (form ::second-parent 7 20)
          hit (gui/compile changed nil {:unrelated 2} caps (:cache-out initial))
          miss (gui/compile changed nil {} caps {})
          updated (gui/compile (form ::second-parent 7 21) nil {} caps (:cache-out hit))]
      (is (= [] (:diagnostics initial) (:diagnostics hit) (:diagnostics miss)
             (:diagnostics updated)))
      (is (= 3 @calls))
      (is (= (:cache-out initial) (:cache-out hit)))
      (is (= (:frame miss) (:frame hit)))
      (is (= [::second-parent ::memo-item]
             (mapv :node-id (:interaction/path (::memo-item (metadata-by-node (:frame hit)))))))
      (is (not= (:frame updated) (:frame hit))))))


(deftest ineligible-subtrees-stay-uncached
  (let [widget (fn [_] [:rect {:width 10 :height 10}])
        db {:x 1}
        overlay (fn [_] (gui/overlay [:rect {:width 4 :height 4}]))]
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
      (let [result (gui/compile form nil db capabilities {})]
        (is (seq (:frame result)))
        (is (= {} (:cache-out result)))
        (is (= :dao.gui/memo-ineligible (get-in result [:diagnostics 0 :diagnostic/kind])))
        (is (= reason (get-in result [:diagnostics 0 :reason])))))))
