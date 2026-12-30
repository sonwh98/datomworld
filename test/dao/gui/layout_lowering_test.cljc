(ns dao.gui.layout-lowering-test
  (:require #?(:cljd [clojure.test :refer [deftest is testing]]
               :jolt [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]])
            [clojure.string :as str]
            [dao.gui.layout :as layout]
            [dao.gui.layout.pixel-grid :as pixel-grid]
            [dao.postgraphics.geometry :as geometry]
            [dao.postgraphics.profile :as profile]
            [dao.postgraphics.world :as world]
            [dao.star.ui :as star-ui]
            [yang.gui :as gui]))


(defn- approx=
  ([a b] (approx= a b 1e-6))
  ([a b eps]
   (let [d (- (double a) (double b))]
     (<= (if (neg? d) (- d) d) (double eps)))))


(defn- draw-positions
  "Walk emitted flow ops and collect {:kind :x :y :width :height :text} in composed coordinates."
  [ops]
  (second
    (reduce (fn [[stack acc] {:keys [op/kind translate rect text] :as op}]
              (case kind
                :transform/push
                (let [[ox oy] (peek stack)
                      [tx ty] (or translate [0.0 0.0])]
                  [(conj stack [(+ (double ox) (double tx))
                                (+ (double oy) (double ty))])
                   acc])
                :transform/pop
                [(pop stack) acc]
                (:draw/fill-rect :draw/rrect :draw/image)
                (let [[ox oy] (peek stack)
                      [rx ry rw rh] (or rect [0 0 0 0])]
                  [stack (conj acc {:kind kind
                                    :x (+ ox (double rx))
                                    :y (+ oy (double ry))
                                    :width (double rw)
                                    :height (double rh)})])
                :draw/text
                (let [[ox oy] (peek stack)
                      [px py] (or (:position op) [0 0])]
                  [stack (conj acc {:kind kind
                                    :x (+ ox (double px))
                                    :y (+ oy (double py))
                                    :text (or text (apply str (map :text (:yang.gui/spans op))))})])
                [stack acc]))
            [[[0.0 0.0]] []]
            ops)))


(defn- wrapped-shaper
  "Deterministic monospace paragraph shaper that breaks by word width and
  records every invocation in calls-atom (when provided)."
  [{:keys [char-width ascent descent leading cap-height calls]
    :or {char-width 8.0 ascent 12.0 descent 3.0 leading 3.0}}]
  (fn [{:keys [spans max-width wrap?] :as req}]
    (when calls (swap! calls conj req))
    (let [full (apply str (map :text spans))
          line-h (+ (double ascent) (double descent))
          step (+ line-h (double leading))
          limit (if (and wrap? (number? max-width)) (double max-width) 1e9)
          max-chars (max 1 (long (/ limit (double char-width))))
          words (if (empty? full) [""] (str/split full #" "))
          line-strs
          (if (or (not wrap?) (= :unbounded max-width))
            [full]
            (reduce (fn [ls word]
                      (let [cur (peek ls)
                            cand (if (empty? cur) word (str cur " " word))]
                        (if (<= (count cand) max-chars)
                          (conj (pop ls) cand)
                          (if (empty? cur)
                            (conj (pop ls) word)
                            (conj ls word)))))
                    [""]
                    words))
          n-lines (count line-strs)
          lines (vec (map-indexed
                       (fn [idx s]
                         (cond-> {:range [idx (inc idx)]
                                  :y (* idx step)
                                  :width (* (count s) (double char-width))
                                  :ascent (double ascent)
                                  :descent (double descent)
                                  :height line-h}
                           (and (= 1 n-lines) cap-height)
                           (assoc :cap-height (double cap-height))))
                       line-strs))
          w (reduce max 0.0 (map :width lines))
          h (if (pos? n-lines) (+ (* (dec n-lines) step) line-h) 0.0)]
      (cond-> {:width w
               :height h
               :lines lines
               :carets {0 [0 0 1 line-h]}
               :glyph-runs []}
        (and (= 1 n-lines) cap-height) (assoc :cap-height (double cap-height))))))


;; =============================================================================
;; 1. Baseline-First Propagation (All 7 Rules, 1e-6 Precision)
;; =============================================================================


(deftest baseline-mixed-boxes-and-leading-rule-1-2
  (testing "mixed (12, 3) text and (16, 0) atomic icon produce (16, 3) with coincident baselines"
    (let [caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 10.0)
                                 :ascent 12.0 :descent 3.0})}
          res (gui/measure-layout
                [:gui/row {:cross-align :baseline :gap 4}
                 [:text {:value "Label"}]
                 [:rect {:width 16 :height 16}]]
                nil {} caps)
          draws (draw-positions (:flow res))
          text-draw (first draws)
          icon-draw (second draws)]
      (is (approx= 16.0 (:ascent res)))
      (is (approx= 3.0 (:depth res)))
      (is (approx= 19.0 (:height res)))
      (is (approx= 70.0 (:width res)))
      (is (approx= 0.0 (:x text-draw)))
      (is (approx= 4.0 (:y text-draw)))
      (is (approx= 54.0 (:x icon-draw)))
      (is (approx= 0.0 (:y icon-draw)))
      (is (approx= (+ (:y text-draw) 12.0) (+ (:y icon-draw) 16.0)))))

  (testing "fractional baseline equations hold to 1e-6 precision"
    (let [caps {:measure-text (fn [_] {:width 40.0 :ascent 12.333333 :descent 3.166667})}
          res (gui/measure-layout
                [:gui/row {:cross-align :baseline}
                 [:text {:value "frac"}]
                 [:rect {:width 16 :height 16}]]
                nil {} caps)
          [text-draw icon-draw] (draw-positions (:flow res))]
      (is (approx= 16.0 (:ascent res)))
      (is (approx= 3.166667 (:depth res)))
      (is (approx= 19.166667 (:height res)))
      (is (approx= 3.666667 (:y text-draw)))
      (is (approx= 0.0 (:y icon-draw)))
      (is (approx= 16.0 (+ (:y text-draw) 12.333333)))))

  (testing "Rule 1 declared leading distribution adds above and below baseline"
    (let [m-even (layout/text-box-metrics {:width 50 :ascent 12 :descent 3 :leading 4})
          m-split (layout/text-box-metrics {:width 50 :ascent 12 :descent 3
                                            :leading-top 1 :leading-bottom 3})]
      (is (= {:width 50.0 :ascent 14.0 :depth 5.0 :height 19.0} m-even))
      (is (= {:width 50.0 :ascent 13.0 :depth 6.0 :height 19.0} m-split))))

  (testing "plain :text honors pinned :ascent and :descent even when raw :height differs"
    (let [caps-pair {:measure-text (fn [_] {:width 40 :height 30 :ascent 12 :descent 3})}
          caps-lead {:measure-text (fn [_] {:width 40 :height 30 :ascent 12 :descent 3 :leading 4})}
          res-pair (gui/measure-layout [:text {:value "Pinned"}] nil {} caps-pair)
          res-lead (gui/measure-layout [:text {:value "Pinned"}] nil {} caps-lead)]
      (is (approx= 12.0 (:ascent res-pair)))
      (is (approx= 3.0 (:depth res-pair)))
      (is (approx= 15.0 (:height res-pair)))
      (is (approx= 14.0 (:ascent res-lead)))
      (is (approx= 5.0 (:depth res-lead)))
      (is (approx= 19.0 (:height res-lead))))))


(deftest baseline-nested-padding-and-buttons-rule-3
  (testing "padding splits top above baseline and bottom below it; nested button aligns with sibling text"
    (let [caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 8.0)
                                 :ascent 12.0 :descent 3.0})}
          padded (gui/measure-layout
                   [:text {:value "Pad" :padding [4 8 6 8]}]
                   nil {} caps)
          row (gui/measure-layout
                [:gui/row {:cross-align :baseline :gap 8}
                 [:gui/button {:padding [6 10 8 10]}
                  [:text {:value "Save"}]]
                 [:text {:value "Draft"}]
                 [:rect {:width 14 :height 14}]]
                nil {} caps)
          draws (draw-positions (:flow row))
          btn-text (nth draws 0)
          plain-text (nth draws 1)
          icon (nth draws 2)]
      ;; Padded text: ascent = 4 + 12 = 16, depth = 6 + 3 = 9, height = 25
      (is (approx= 16.0 (:ascent padded)))
      (is (approx= 9.0 (:depth padded)))
      (is (approx= 25.0 (:height padded)))
      ;; Button: ascent = 6 + 12 = 18, depth = 8 + 3 = 11, total = 29
      ;; Plain text: ascent = 12, depth = 3
      ;; Icon: ascent = 14, depth = 0
      ;; Row: H = 18, D = 11, height = 29
      (is (approx= 18.0 (:ascent row)))
      (is (approx= 11.0 (:depth row)))
      (is (approx= 29.0 (:height row)))
      ;; All three baselines coincide at y = 18.0
      (is (approx= 18.0 (+ (:y btn-text) 12.0)))
      (is (approx= 18.0 (+ (:y plain-text) 12.0)))
      (is (approx= 18.0 (+ (:y icon) 14.0))))))


(deftest baseline-multiline-paragraph-rule-4
  (testing "multiline rich-text exposes first line baseline while remaining lines contribute to depth"
    (let [caps {:shape-text (wrapped-shaper {:char-width 10.0 :ascent 12.0
                                             :descent 3.0 :leading 3.0})}
          ;; "alpha beta gamma" at width 60 -> 3 lines:
          ;; line 0 y=0 (h=15), line 1 y=18 (h=15), line 2 y=36 (h=15) -> total h = 51
          para (gui/measure-layout
                 [:gui/rich-text {:width 60 :spans [{:text "alpha beta gamma"}]}]
                 nil {} caps)
          row (gui/measure-layout
                [:gui/row {:cross-align :baseline :gap 6}
                 [:rect {:width 16 :height 16}]
                 [:gui/rich-text {:width 60 :spans [{:text "alpha beta gamma"}]}]]
                nil {} caps)
          [icon para-draw] (draw-positions (:flow row))]
      (is (approx= 12.0 (:ascent para)))
      (is (approx= 39.0 (:depth para)))
      (is (approx= 51.0 (:height para)))
      ;; Row with (16, 0) icon and (12, 39) multiline paragraph -> H = 16, D = 39, height = 55
      (is (approx= 16.0 (:ascent row)))
      (is (approx= 39.0 (:depth row)))
      (is (approx= 55.0 (:height row)))
      (is (approx= 0.0 (:y icon)))
      (is (approx= 4.0 (:y para-draw)))
      (is (approx= (+ (:y icon) 16.0) (+ (:y para-draw) 12.0))))))


(deftest baseline-column-and-stack-rules-5-6
  (let [caps {:measure-text (fn [{:keys [text/value]}]
                              {:width (* (count value) 8.0)
                               :ascent 12.0 :descent 3.0})}]
    (testing "Rule 5: column exposes first eligible child's translated baseline; empty uses bottom edge"
      (let [col (gui/measure-layout
                  [:gui/column {:height 60 :main-align :center :gap 4}
                   [:text {:value "First"}]
                   [:rect {:width 30 :height 10}]]
                  nil {} caps)
            empty-col (gui/measure-layout [:gui/column {:width 40 :height 24}] nil {} caps)
            ;; Children total height = 15 + 4 + 10 = 29; centered in 60 -> y0 = (60 - 29)/2 = 15.5
            ;; First child baseline = 15.5 + 12 = 27.5, depth = 60 - 27.5 = 32.5
            first-text (first (draw-positions (:flow col)))]
        (is (approx= 15.5 (:y first-text)))
        (is (approx= 27.5 (:ascent col)))
        (is (approx= 32.5 (:depth col)))
        (is (approx= 24.0 (:ascent empty-col)))
        (is (approx= 0.0 (:depth empty-col)))))

    (testing "Rule 6: stack exposes first eligible baseline in semantic order, independent of z-index paint order"
      (let [stk (gui/measure-layout
                  [:gui/stack {:width 100 :height 40}
                   ;; Semantic child 0 has higher z-index (paints second), baseline = 0 + 12 = 12
                   [:text {:value "TopSemantic" :z-index 10 :alignment :top-left}]
                   ;; Semantic child 1 has lower z-index (paints first), baseline = 25 + 12 = 37
                   [:text {:value "BackPaint" :z-index -5 :alignment :bottom-left}]]
                  nil {} caps)
            empty-stk (gui/measure-layout [:gui/stack {:width 30 :height 18}] nil {} caps)
            draws (draw-positions (:flow stk))]
        ;; Paint order has BackPaint first, TopSemantic second
        (is (= ["BackPaint" "TopSemantic"] (mapv :text draws)))
        ;; Semantic baseline comes from child 0 (TopSemantic), NOT child 1
        (is (approx= 12.0 (:ascent stk)))
        (is (approx= 28.0 (:depth stk)))
        (is (approx= 18.0 (:ascent empty-stk)))
        (is (approx= 0.0 (:depth empty-stk)))))))


(deftest baseline-aligned-grid-rows-rule-7
  (testing "grid rows compute max ascent and max depth across baseline-participating cells"
    (let [caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 8.0)
                                 :ascent 12.0 :descent 3.0})
                :shape-text (wrapped-shaper {:char-width 10.0 :ascent 12.0
                                             :descent 3.0 :leading 3.0})}
          grid (gui/measure-layout
                 [:gui/grid {:width 220 :gap 10 :columns [[:px 60] [:px 80] [:px 60]]
                             :cross-align :baseline}
                  ;; Row 0: (12, 3) text, (16, 0) icon, (12, 39) 3-line paragraph -> H=16, D=39, row-h=55
                  [:text {:value "Key"}]
                  [:rect {:width 20 :height 16}]
                  [:gui/rich-text {:spans [{:text "alpha beta gamma"}]}]
                  ;; Row 1: padded button (ascent 18, depth 11), plain text (12, 3), non-participating :end rect (h=10)
                  [:gui/button {:padding [6 4 8 4]} [:text {:value "Go"}]]
                  [:text {:value "Val"}]
                  [:rect {:width 20 :height 10 :cross-align :end}]]
                 nil {} caps)
          draws (draw-positions (:flow grid))
          [r0-text r0-icon r0-para r1-btn-text r1-text r1-end-rect] draws]
      ;; Row 0: y=0, H=16, D=39 -> height 55
      (is (approx= 16.0 (:ascent grid)))
      (is (approx= 4.0 (:y r0-text)))
      (is (approx= 0.0 (:y r0-icon)))
      (is (approx= 4.0 (:y r0-para)))
      ;; Coincident baseline across all 3 cells in row 0 at y = 16.0
      (is (approx= 16.0 (+ (:y r0-text) 12.0)))
      (is (approx= 16.0 (+ (:y r0-icon) 16.0)))
      (is (approx= 16.0 (+ (:y r0-para) 12.0)))
      ;; Row 1 starts at y = 55 + 10 = 65; H=18, D=11 -> height 29
      ;; Button text at y = 65 + 6 = 71 -> baseline 83; plain text at y = 65 + 6 = 71 -> baseline 83
      (is (approx= 83.0 (+ (:y r1-btn-text) 12.0)))
      (is (approx= 83.0 (+ (:y r1-text) 12.0)))
      ;; Non-participating :end rect aligns to row 1 bottom: 65 + (29 - 10) = 84
      (is (approx= 84.0 (:y r1-end-rect)))
      (is (approx= 94.0 (:height grid))))))


;; =============================================================================
;; 2. Cap-Height Optical Centering
;; =============================================================================


(deftest cap-height-optical-centering-buttons-and-badges
  (let [;; Asymmetric font metrics where em-square center != cap-height optical center:
        ;; ascent = 16, descent = 4 (total em height = 20), cap-height = 10.
        ;; Inside a 32px control:
        ;;   em-square center: y = (32 - 20)/2 = 6.0 -> cap-top = 12, baseline = 22 (mid 17 != 16)
        ;;   cap-height center: y = (32 + 10)/2 - 16 = 5.0 -> cap-top = 11, baseline = 21 (mid 16 == 16!)
        caps {:measure-text (fn [{:keys [text/value]}]
                              {:width (* (count value) 8.0)
                               :ascent 16.0 :descent 4.0 :cap-height 10.0})
              :shape-text (wrapped-shaper {:char-width 8.0 :ascent 16.0
                                           :descent 4.0 :leading 2.0 :cap-height 10.0})}]
    (testing "cap-height optical centering through cross-align-offset places cap-top and baseline equidistant from edges"
      (let [y (layout/cross-align-offset :optical-center 32.0
                                         {:height 20.0 :ascent 16.0 :cap-height 10.0} {})
            cap-top (+ y (- 16.0 10.0))
            baseline (+ y 16.0)]
        (is (approx= 5.0 y))
        (is (approx= cap-top (- 32.0 baseline)))
        (is (approx= 16.0 (/ (+ cap-top baseline) 2.0)))))

    (testing ":gui/button centers single-line text optically on :cap-height rather than em-square"
      (let [btn (gui/measure-layout
                  [:gui/button {:width 100 :height 32 :alignment :center}
                   [:text {:value "SAVE"}]]
                  nil {} caps)
            btn-default (gui/measure-layout
                          [:gui/button {:width 100 :height 32}
                           [:text {:value "SAVE"}]]
                          nil {} caps)
            em-opt-out (gui/measure-layout
                         [:gui/button {:width 100 :height 32 :alignment :center :optical-center? false}
                          [:text {:value "SAVE"}]]
                         nil {} caps)
            td (first (draw-positions (:flow btn)))
            td-default (first (draw-positions (:flow btn-default)))
            td-em (first (draw-positions (:flow em-opt-out)))]
        (is (approx= 5.0 (:y td)))
        (is (approx= 5.0 (:y td-default)))
        (is (approx= 6.0 (:y td-em)))
        (is (not (approx= (:y td) (:y td-em))))
        ;; Button propagates the optically centered text's baseline (5 + 16 = 21)
        (is (approx= 21.0 (:ascent btn)))
        (is (approx= 11.0 (:depth btn)))))

    (testing "badge (:gui/stack and :gui/row) centers single-line text on :cap-height"
      (let [badge-stack (gui/measure-layout
                          [:gui/stack {:width 64 :height 24 :alignment :center}
                           [:text {:value "NEW"}]]
                          nil {} caps)
            badge-row (gui/measure-layout
                        [:gui/row {:width 64 :height 24 :cross-align :center}
                         [:gui/rich-text {:spans [{:text "BETA"}]}]]
                        nil {} caps)
            ;; In 24px badge: y = (24 + 10)/2 - 16 = 1.0 (vs em-square (24 - 20)/2 = 2.0)
            y-stack (:y (first (draw-positions (:flow badge-stack))))
            y-row (:y (first (draw-positions (:flow badge-row))))]
        (is (approx= 1.0 y-stack))
        (is (approx= 1.0 y-row))))

    (testing "baseline-aligned composition is unchanged by :cap-height"
      (let [row (gui/measure-layout
                  [:gui/row {:cross-align :baseline}
                   [:text {:value "Label"}]
                   [:rect {:width 20 :height 20}]]
                  nil {} caps)
            [t-draw r-draw] (draw-positions (:flow row))]
        (is (approx= 20.0 (:ascent row)))
        (is (approx= 4.0 (:depth row)))
        (is (approx= 4.0 (:y t-draw)))
        (is (approx= 0.0 (:y r-draw)))))

    (testing "multiline rich-text does NOT apply single-line cap-height centering"
      (let [row (gui/measure-layout
                  [:gui/row {:width 60 :height 60 :cross-align :center}
                   [:gui/rich-text {:width 40 :spans [{:text "lineone linetwo"}]}]]
                  nil {} caps)
            ;; 2 lines: line0 y=0 (20), line1 y=22 (20) -> total height 42
            ;; Geometric center: (60 - 42)/2 = 9.0
            p-draw (first (draw-positions (:flow row)))]
        (is (approx= 9.0 (:y p-draw)))))

    (testing "non-finite, non-positive, or out-of-range :cap-height falls back safely without throwing"
      (doseq [bad-cap [##Inf ##-Inf ##NaN 0.0 -2.0 25.0]]
        (let [bad-caps {:measure-text (fn [_] {:width 40 :ascent 16.0 :descent 4.0 :cap-height bad-cap})}
              btn (gui/measure-layout
                    [:gui/button {:width 100 :height 32 :alignment :center}
                     [:text {:value "SAFE"}]]
                    nil {} bad-caps)
              td (first (draw-positions (:flow btn)))]
          ;; Typographic fallback center: (32 - 20)/2 = 6.0
          (is (approx= 6.0 (:y td)) (str "bad-cap=" bad-cap))
          (is (approx= 6.0 (layout/cross-align-offset :optical-center 32.0
                                                      {:height 20.0 :ascent 16.0 :cap-height bad-cap}
                                                      {}))
              (str "bad-cap=" bad-cap)))))

    (testing "button with both :alignment :center and :cross-align :baseline prioritizes baseline"
      (let [btn (gui/measure-layout
                  [:gui/button {:width 100 :height 32 :alignment :center :cross-align :baseline}
                   [:text {:value "BASE"}]]
                  nil {} caps)
            td (first (draw-positions (:flow btn)))]
        ;; Horizontally centered: (100 - 32)/2 = 34.0; vertically baseline-aligned (y = 0.0, NOT 5.0!)
        (is (approx= 34.0 (:x td)))
        (is (approx= 0.0 (:y td)))
        (is (approx= 16.0 (:ascent btn)))))

    (testing "single-line :gui/text-input with :cross-align :center centers optically on :cap-height"
      (let [ed-cap (gui/measure-layout
                     [:gui/text-input {:gui/id :ed/cap :width 120 :height 32
                                       :cross-align :center :value "Hi"}]
                     nil {} caps)
            plain-caps {:shape-text (wrapped-shaper {:char-width 8.0 :ascent 16.0
                                                     :descent 4.0 :leading 2.0})}
            ed-geom (gui/measure-layout
                      [:gui/text-input {:gui/id :ed/geom :width 120 :height 32
                                        :cross-align :center :value "Hi"}]
                      nil {} plain-caps)
            ed-base (gui/measure-layout
                      [:gui/text-input {:gui/id :ed/base :width 120 :height 32
                                        :cross-align :baseline :value "Hi"}]
                      nil {} caps)]
        ;; With cap-height=10, ascent=16 in 32px input -> y = (32 + 10)/2 - 16 = 5.0
        (is (approx= 5.0 (second (get-in ed-cap [:text-geometry :origin]))))
        (is (approx= 21.0 (:ascent ed-cap)))
        ;; Without cap-height -> typographic center (32 - 20)/2 = 6.0
        (is (approx= 6.0 (second (get-in ed-geom [:text-geometry :origin]))))
        ;; Baseline alignment keeps top-aligned origin y = 0.0
        (is (approx= 0.0 (second (get-in ed-base [:text-geometry :origin]))))))))


;; =============================================================================
;; 3. Fractional DPI Ties-to-Even Physical Pixel-Grid Snapping
;; =============================================================================


(deftest fractional-dpi-ties-to-even-snapping
  (let [scales [1.0 1.25 1.5 1.75 2.0 2.25 2.5]]
    (testing "exact half-pixel ties resolve ties-to-even across all 7 fractional DPI scales"
      (doseq [s scales
              [k expected-px] [[1 0] [3 2] [5 2] [7 4] [9 4]
                               [-1 0] [-3 -2] [-5 -2] [-7 -4] [-9 -4]]]
        (let [coord (/ (* (double k) 0.5) (double s))
              ;; A zero-extent single-point entry exposes snap-pixels
              ;; (:px-bounds) and snap-coord (:x :y) semantics through
              ;; snap-device-geometry.
              [snapped] (pixel-grid/snap-device-geometry
                          [{:id k :x coord :y 0.0 :width 0.0 :height 0.0}] s)
              [px py px-end _] (:px-bounds snapped)]
          (is (= expected-px px)
              (str "scale=" s " k=" k " coord=" coord))
          (is (= expected-px px-end))
          (is (= 0 py))
          (is (approx= (/ (double expected-px) (double s)) (:x snapped) 1e-12)))))

    (testing "adjacent spans [0.1, 0.1 + 4.3] and [4.4, ...] share exact physical edge at 1.25x (zero 1px seam)"
      (let [[a b] (pixel-grid/snap-device-geometry
                    [{:id 0 :x 0.1 :y 0.0 :width 4.3 :height 2.0}
                     {:id 1 :x 4.4 :y 0.0 :width 2.0 :height 2.0}]
                    1.25)]
        (is (= 6 (nth (:px-bounds a) 2)))
        (is (= 6 (nth (:px-bounds b) 0)))
        (is (= (nth (:px-bounds a) 2) (nth (:px-bounds b) 0)))
        (is (approx= (+ (:x a) (:width a)) (:x b) 1e-12))))

    (testing "adjacent elements share exact snapped boundaries with zero 1px gaps or overlaps"
      (doseq [s scales]
        (let [;; Compose a row of 7 adjacent fractional-width panels (thirds, decimals & sevenths)
              logical-widths [0.1 4.3 33.333333 33.333334 14.285714 1.0 10.5]
              xs (vec (reductions pixel-grid/add-coord 0.0 logical-widths))
              logical-entries (mapv (fn [i w]
                                      {:id i :x (nth xs i) :y 10.333333
                                       :width w :height 21.666667 :ascent 15.333333})
                                    (range (count logical-widths)) logical-widths)
              snapped (pixel-grid/snap-device-geometry logical-entries s)]
          ;; Every panel's right physical pixel equals the next panel's left physical pixel
          (doseq [i (range (dec (count snapped)))]
            (let [a (nth snapped i)
                  b (nth snapped (inc i))
                  [_ _ ax1 _] (:px-bounds a)
                  [bx0 _ _ _] (:px-bounds b)]
              (is (= ax1 bx0) (str "adjacent seam mismatch at scale " s " index " i))
              (is (approx= (+ (:x a) (:width a)) (:x b) 1e-12))))
          ;; Every snapped edge and baseline sits on an exact integer physical pixel
          (doseq [{:keys [x y width height baseline-y px-bounds px-baseline]} snapped]
            (let [[px0 py0 px1 py1] px-bounds]
              (is (approx= (* x s) px0 1e-12))
              (is (approx= (* y s) py0 1e-12))
              (is (approx= (* (+ x width) s) px1 1e-12))
              (is (approx= (* (+ y height) s) py1 1e-12))
              (is (approx= (* baseline-y s) px-baseline 1e-12)))))))

    (testing "snap-rect preserves shared 2D edges in a grid across all 7 scales"
      (doseq [s scales]
        (let [[r00 r10 r01] (pixel-grid/snap-device-geometry
                              [{:id :r00 :x 0.1 :y 0.1 :width 4.3 :height 7.5}
                               {:id :r10 :x 4.4 :y 0.1 :width 10.333334 :height 7.5}
                               {:id :r01 :x 0.1 :y 7.6 :width 4.3 :height 7.5}]
                              s)
              [_ _ r00-right r00-bottom] (:px-bounds r00)]
          (is (= r00-right (nth (:px-bounds r10) 0)) (str "x seam at scale " s))
          (is (= r00-bottom (nth (:px-bounds r01) 1)) (str "y seam at scale " s))
          (is (approx= (+ (:x r00) (:width r00)) (:x r10) 1e-12))
          (is (approx= (+ (:y r00) (:height r00)) (:y r01) 1e-12)))))

    (testing "production physical placement caller composes nested translations, text baselines, and excludes rotated/path-positioned text across all 7 scales"
      (let [caps {:measure-text (fn [{:keys [text/value]}]
                                  {:width (* (count value) 8.0)
                                   :ascent 12.3 :descent 3.1})}
            tree [:gui/column {}
                  [:transform {:translate [0.1 0.2]}
                   [:gui/row {:cross-align :baseline}
                    [:rect {:width 4.3 :height 16.0}]
                    [:rect {:width 2.0 :height 16.0}]
                    [:text {:value "Hi"}]]]
                  [:text {:value "Rot" :rotation 0.25}]
                  [:text {:value "Path" :path [[0 0] [40 0]]}]
                  [:transform {:rotate 0.5}
                   [:rect {:width 10.5 :height 5.5}]]]
            logical-compiled (gui/compile tree nil {} caps nil {})]
        (doseq [s scales]
          (let [compiled (gui/compile tree nil {} caps nil {:dpi-scale s})
                caps-compiled (gui/compile tree nil {} (assoc caps :dpi-scale s) nil {})
                phys (:physical-placements compiled)
                entries (:flow phys)
                r0 (nth entries 0)
                r1 (nth entries 1)
                txt (nth entries 2)
                rot-txt (nth entries 3)
                path-txt (nth entries 4)
                rot-rect (nth entries 5)]
            ;; Physical snapping attaches via either opts or capabilities and never mutates logical World
            (is (= (:world logical-compiled) (:world compiled) (:world caps-compiled)))
            (is (= phys (:physical-placements caps-compiled)))
            ;; Adjacent rects [0.1, 4.4] and [4.4, 6.4] share exact physical edge
            (is (= (nth (:px-bounds r0) 2) (nth (:px-bounds r1) 0))
                (str "nested translate seam at scale " s))
            ;; Axis-aligned text baseline snaps to an exact integer physical pixel
            (is (true? (:axis-aligned? txt)))
            (is (integer? (:px-baseline txt)))
            (is (approx= (* (:baseline-y txt) s) (:px-baseline txt) 1e-12))
            ;; Rotated text and path-positioned text are excluded from axis-aligned snapping
            (is (false? (:axis-aligned? rot-txt)))
            (is (nil? (:px-bounds rot-txt)))
            (is (nil? (:px-baseline rot-txt)))
            (is (false? (:axis-aligned? path-txt)))
            (is (nil? (:px-bounds path-txt)))
            (is (nil? (:px-baseline path-txt)))
            ;; Non-axis-aligned rotated rect is left unsnapped
            (is (false? (:axis-aligned? rot-rect)))
            (is (nil? (:px-bounds rot-rect)))))))

    (testing "non-axis-aligned entries are left unsnapped and logical inputs are untouched"
      (let [entry {:x 1.333333 :y 2.666667 :width 10.5 :height 5.5 :axis-aligned? false}
            res (first (pixel-grid/snap-device-geometry [entry] 1.5))]
        (is (= entry res))))))


;; =============================================================================
;; 4. Bounded O(n log n) Flex & Grid Track Allocator
;; =============================================================================


(defn- naive-grow-oracle
  "Reference iterative freeze-and-redistribute oracle for validating the O(n log n) solver."
  [items target]
  (let [n (count items)]
    (loop [frozen (into {} (keep-indexed
                             (fn [i {:keys [basis min max grow]}]
                               (let [h (layout/clamp-size basis min max)]
                                 (when (or (zero? grow)
                                           (and (not= :unbounded max) (>= basis max)))
                                   [i h])))
                             items))]
      (let [active (remove #(contains? frozen %) (range n))
            frozen-sum (reduce + 0.0 (vals frozen))
            active-basis (reduce + 0.0 (map #(:basis (nth items %)) active))
            active-w (reduce + 0.0 (map #(:grow (nth items %)) active))]
        (if (or (empty? active) (zero? active-w))
          (mapv #(get frozen % (:basis (nth items %))) (range n))
          (let [free (- target frozen-sum active-basis)
                lam (/ free active-w)
                violations (keep (fn [i]
                                   (let [{:keys [basis min max grow]} (nth items i)
                                         v (+ basis (* lam grow))]
                                     (cond
                                       (< v min) [i min]
                                       (and (not= :unbounded max) (> v max)) [i max])))
                                 active)]
            (if (seq violations)
              (recur (into frozen violations))
              (mapv (fn [i]
                      (if-let [f (get frozen i)]
                        f
                        (let [{:keys [basis grow]} (nth items i)]
                          (+ basis (* lam grow)))))
                    (range n)))))))))


(deftest bounded-flex-freezing-and-redistribution
  (testing "grow with cascading max freezes redistributes remaining space cleanly"
    (let [items [{:basis 20 :grow 1 :max 30}
                 {:basis 20 :grow 1 :max 45}
                 {:basis 20 :grow 2 :max :unbounded}]
          res (layout/allocate-flex items 160 {:measure-work? true})]
      (is (= [30.0 45.0 85.0] (:sizes res)))
      (is (= [true true false] (:frozen res)))
      (is (= 160.0 (:extent res)))
      (is (true? (get-in res [:work :sorted?])))))

  (testing "grow with item starting below min unfreezes at threshold or stays frozen at min"
    (let [items [{:basis 10 :min 30 :grow 1}
                 {:basis 10 :min 0 :grow 1}]
          small (layout/allocate-flex items 50)
          large (layout/allocate-flex items 100)]
      (is (= [30.0 20.0] (:sizes small)))
      (is (= [50.0 50.0] (:sizes large)))))

  (testing "shrink weighted by basis * :shrink with cascading min freezes & overfull residual"
    (let [items [{:basis 50 :shrink 1 :min 40}
                 {:basis 50 :shrink 1 :min 15}
                 {:basis 50 :shrink 2 :min 0}]
          res (layout/allocate-flex items 60)
          overfull (layout/allocate-flex items 40)]
      (is (= [40.0 20.0 0.0] (:sizes res)))
      (is (= [true false true] (:frozen res)))
      (is (= [40.0 15.0 0.0] (:sizes overfull)))
      (is (= [:dao.gui.layout/overfull] (mapv :type (:diagnostics overfull))))
      (is (approx= -15.0 (get-in overfull [:pack :residual])))))

  (testing "O(n log n) solver agrees with iterative freeze oracle on cascading 100-item fixture"
    (let [items (mapv (fn [i]
                        {:basis 10.0
                         :min 0.0
                         :max (+ 12.0 (* 1.5 i))
                         :grow (double (inc (mod i 5)))
                         :shrink 1.0})
                      (range 100))
          target 6000.0
          expected (naive-grow-oracle items target)
          actual (layout/allocate-flex items target {:measure-work? true})]
      (is (= 100 (count (:sizes actual))))
      (is (approx= target (reduce + 0.0 (:sizes actual)) 1e-4))
      (doseq [i (range 100)]
        (is (approx= (nth expected i) (nth (:sizes actual) i) 1e-4)))
      (is (<= (get-in actual [:work :events]) 200))))

  (testing "O(n) unconstrained fast path skips sorting completely; bounded scales at O(n log n)"
    (doseq [n [100 1000 4000]]
      (let [unconstrained (vec (repeat n {:basis 10.0 :grow 1.0 :min 0.0 :max :unbounded}))
            u-res (layout/allocate-flex unconstrained (* n 20.0) {:measure-work? true})
            bounded (mapv (fn [i]
                            {:basis 5.0
                             :min 0.0
                             :max (if (< i (quot n 2)) (+ 6.0 (double (mod i 17))) :unbounded)
                             :grow 1.0})
                          (range n))
            b-res (layout/allocate-flex bounded (* n 25.0) {:measure-work? true})]
        (is (false? (get-in u-res [:work :sorted?])))
        (is (= 0 (get-in u-res [:work :events])))
        (is (= {:measured n :placed n} (get-in u-res [:work :packing])))
        (is (approx= (* n 20.0) (:extent u-res)))
        (is (true? (get-in b-res [:work :sorted?])))
        (is (<= (get-in b-res [:work :events]) n))
        (is (= {:measured n :placed n} (get-in b-res [:work :packing])))
        (is (approx= (* n 25.0) (:extent b-res))))))

  (testing "extreme weight ratios avoid floating-point cancellation across saturation thresholds"
    (let [items [{:basis 0 :grow 1e8 :max 10}
                 {:basis 0 :grow 1e-9 :max 20}
                 {:basis 0 :grow 1e-9 :max :unbounded}]
          res (layout/allocate-flex items 15)]
      (is (= [10.0 2.5 2.5] (:sizes res)))
      (is (= 15.0 (:extent res)))
      (is (= [] (:diagnostics res)))))

  (testing "numeric-range packing diagnostic propagates safely without IndexOutOfBoundsException"
    (let [res (layout/allocate-flex [{:basis 1e9} {:basis 1}] 1e9)]
      (is (= [:dao.gui.layout/numeric-range] (mapv :type (:diagnostics res))))
      (is (= [] (:sizes res)))))

  (testing "non-finite grow weights and overflowing basis*shrink terminate cleanly with numeric-range diagnostic"
    (let [inf-grow (layout/allocate-flex [{:basis 0 :grow ##Inf :max 10}
                                          {:basis 0 :grow 1 :max 10}] 15)
          nan-grow (layout/allocate-flex [{:basis 10 :grow ##NaN}] 20)
          overflow-shrink (layout/allocate-flex [{:basis 1e308 :shrink 10}
                                                 {:basis 10 :shrink 1}] 50)]
      (is (= [:dao.gui.layout/numeric-range] (mapv :type (:diagnostics inf-grow))))
      (is (= [] (:sizes inf-grow)))
      (is (= [:dao.gui.layout/numeric-range] (mapv :type (:diagnostics nan-grow))))
      (is (= [] (:sizes nan-grow)))
      (is (= [:dao.gui.layout/numeric-range] (mapv :type (:diagnostics overflow-shrink))))
      (is (= [] (:sizes overflow-shrink)))))

  (testing "extreme finite weights (1e308 and positive subnormal 1e-320) normalize cleanly without overflow or silent underfull drop"
    (let [huge (layout/allocate-flex [{:basis 0 :grow 1e308}
                                      {:basis 0 :grow 1e308}] 20)
          subnormal (layout/allocate-flex [{:basis 0 :grow 1e-320}
                                           {:basis 0 :grow 1e-320}] 20)
          unrepresentable (layout/allocate-flex [{:basis 0 :grow 1e308 :max 10}
                                                 {:basis 0 :grow 1e-320}] 20)
          gui-huge (gui/measure-layout
                     [:gui/row {:width 20}
                      [:rect {:width 0 :height 10 :flex {:grow 1e308 :basis 0}}]
                      [:rect {:width 0 :height 10 :flex {:grow 1e308 :basis 0}}]]
                     nil {} {})
          gui-subnormal (gui/measure-layout
                          [:gui/row {:width 20}
                           [:rect {:width 0 :height 10 :flex {:grow 1e-320 :basis 0}}]
                           [:rect {:width 0 :height 10 :flex {:grow 1e-320 :basis 0}}]]
                          nil {} {})
          gui-unrep (gui/compile
                      [:gui/row {:width 20}
                       [:rect {:width 0 :height 10 :flex {:grow 1e308 :basis 0 :max 10}}]
                       [:rect {:width 0 :height 10 :flex {:grow 1e-320 :basis 0}}]]
                      nil {} {})]
      (is (= [10.0 10.0] (:sizes huge)))
      (is (= 20.0 (:extent huge)))
      (is (= [] (:diagnostics huge)))
      (is (= [10.0 10.0] (:sizes subnormal)))
      (is (= 20.0 (:extent subnormal)))
      (is (= [] (:diagnostics subnormal)))
      (is (= [:dao.gui.layout/numeric-range] (mapv :type (:diagnostics unrepresentable))))
      (is (= [[0.0 10.0] [10.0 10.0]] (mapv (juxt :x :width) (draw-positions (:flow gui-huge)))))
      (is (= [[0.0 10.0] [10.0 10.0]] (mapv (juxt :x :width) (draw-positions (:flow gui-subnormal)))))
      (is (some #(= :dao.gui.layout/numeric-range (:diagnostic/kind %)) (:diagnostics gui-unrep)))))

  (testing "GUI grid [[:px 1e9] [:px 1]] and equivalent row propagate layout diagnostics without throwing or dropping children"
    (let [grid-tree [:gui/grid {:columns [[:px 1e9] [:px 1]]}
                     [:rect {:width 10 :height 10}]
                     [:rect {:width 10 :height 10}]]
          row-tree [:gui/row {}
                    [:rect {:width 1e9 :height 10}]
                    [:rect {:width 1 :height 10}]]
          grid-m (gui/measure-layout grid-tree nil {} {})
          grid-c (gui/compile grid-tree nil {} {})
          row-m (gui/measure-layout row-tree nil {} {})
          row-c (gui/compile row-tree nil {} {})]
      (is (some #(= :dao.gui.layout/numeric-range (:diagnostic/kind %)) (:diagnostics grid-m)))
      (is (some #(= :dao.gui.layout/numeric-range (:diagnostic/kind %)) (:diagnostics grid-c)))
      (is (= 2 (count (draw-positions (:flow grid-m)))))
      (is (some #(= :dao.gui.layout/numeric-range (:diagnostic/kind %)) (:diagnostics row-m)))
      (is (some #(= :dao.gui.layout/numeric-range (:diagnostic/kind %)) (:diagnostics row-c)))
      (is (= 2 (count (draw-positions (:flow row-m))))))))


(deftest bounded-grid-track-resolution
  (testing ":px, :auto, :fr, and [:minmax a b] resolve with min/max freezing and redistribution"
    ;; Available 101, gap 2 (3 gaps = 6), track budget = 95.
    ;; [:px 10] -> 10, :auto (intrinsic 20) -> 20, remaining for fr tracks = 65.
    ;; Case A: [:minmax [:px 30] [:fr 1]] and [:fr 2]:
    ;;   unfrozen 1fr = 65/3 = 21.667 < 30 -> track 2 freezes at 30, track 3 gets 35!
    (let [a (layout/allocate-tracks [[:px 10] :auto [:minmax [:px 30] [:fr 1]] [:fr 2]]
                                    [0 20 0 0] 101 2)]
      (is (= [10.0 20.0 30.0 35.0] (:sizes a)))
      (is (= [0.0 12.0 34.0 66.0] (:offsets a)))
      (is (= 101.0 (:extent a))))
    ;; Case B: [:minmax [:px 7] [:fr 1]] and [:fr 2]:
    ;;   1fr = 65/3 = 21.666667 >= 7 -> both active! 21.666667 + 43.333333 = 65.0 exact!
    (let [b (layout/allocate-tracks [[:px 10] :auto [:minmax [:px 7] [:fr 1]] [:fr 2]]
                                    [0 20 0 0] 101 2)]
      (is (= [10.0 20.0 21.666667 43.333333] (:sizes b)))
      (is (= 101.0 (:extent b))))
    ;; Case C: [:minmax [:px 10] [:px 25]] clamps intrinsic to [10, 25]
    (let [c (layout/allocate-tracks [[:minmax [:px 10] [:px 25]]
                                     [:minmax [:px 10] [:px 25]]]
                                    [4 40] :unbounded 5)]
      (is (= [10.0 25.0] (:sizes c)))
      (is (= [0.0 15.0] (:offsets c)))
      (is (= 40.0 (:extent c)))))

  (testing "root grid preserves intrinsic widths for unbounded :fr and [:minmax a b] tracks"
    (let [fr-unbounded (gui/measure-layout
                         [:gui/grid {:columns [[:fr 1]]}
                          [:rect {:width 20 :height 10}]]
                         nil {} {})
          mm-mid (gui/measure-layout
                   [:gui/grid {:columns [[:minmax 10 25]]}
                    [:rect {:width 20 :height 10}]]
                   nil {} {})
          mm-clamped (gui/measure-layout
                       [:gui/grid {:columns [[:minmax 10 25] [:minmax 10 25]]}
                        [:rect {:width 4 :height 10}]
                        [:rect {:width 40 :height 10}]]
                       nil {} {})]
      (is (approx= 20.0 (:width fr-unbounded)))
      (is (approx= 20.0 (:width mm-mid)))
      (is (= [20.0] (mapv :width (draw-positions (:flow mm-mid)))))
      (is (= [10.0 25.0] (mapv :width (draw-positions (:flow mm-clamped))))))))


;; =============================================================================
;; 5. Primitive Lowering, Main-Align Glue, & Width-Dependent Directed Sizing
;; =============================================================================


(deftest primitive-lowering-main-align-and-wrap
  (testing ":main-align lowers through TeX :fil glue after flex allocation resolves"
    (let [tile [:rect {:width 20 :height 10}]
          xs (fn [align]
               (mapv :x (draw-positions
                          (:flow (gui/measure-layout
                                   [:gui/row {:width 100 :main-align align} tile tile]
                                   nil {} {})))))]
      (is (= [0.0 20.0] (xs :start)))
      (is (= [30.0 50.0] (xs :center)))
      (is (= [60.0 80.0] (xs :end)))
      (is (= [0.0 80.0] (xs :space-between)))
      (is (= [15.0 65.0] (xs :space-around)))
      (is (= [20.0 60.0] (xs :space-evenly))))

    (testing "main-axis alignment edge cases: empty (0 items), singleton (1 item), and overflow (negative slack)"
      (let [aligns [:start :center :end :space-between :space-around :space-evenly]
            tile [:rect {:width 20 :height 10}]
            rigid [:rect {:width 40 :height 10 :flex {:shrink 0}}]]
        (doseq [a aligns]
          ;; Empty (0 items)
          (let [empty-res (gui/measure-layout [:gui/row {:width 100 :main-align a}] nil {} {})]
            (is (= [] (draw-positions (:flow empty-res))))
            (is (approx= 100.0 (:width empty-res))))
          ;; Overflow (negative slack: 40 + gap 10 + 40 = 90 > 60) preserves rigid gap!
          (let [over-res (gui/measure-layout
                           [:gui/row {:width 60 :gap 10 :main-align a} rigid rigid]
                           nil {} {})
                over-xs (mapv :x (draw-positions (:flow over-res)))
                packed (layout/hpack (layout/align-items [[:box 0 40 10 0] [:box 1 40 10 0]] a 10) 60)]
            (is (= [0.0 50.0] over-xs) (str "overflow align=" a))
            (is (= [:dao.gui.layout/overfull] (mapv :type (:diagnostics packed))))
            (is (approx= -30.0 (:residual packed)))))
        ;; Singleton (1 item of width 20 in 100px row)
        (let [single-x (fn [a]
                         (:x (first (draw-positions
                                      (:flow (gui/measure-layout
                                               [:gui/row {:width 100 :main-align a} tile]
                                               nil {} {}))))))]
          (is (approx= 0.0 (single-x :start)))
          (is (approx= 0.0 (single-x :space-between)))
          (is (approx= 40.0 (single-x :center)))
          (is (approx= 40.0 (single-x :space-around)))
          (is (approx= 40.0 (single-x :space-evenly)))
          (is (approx= 80.0 (single-x :end))))))

    (testing "flex max-bound freezing resolves BEFORE :main-align consumes remaining slack"
      (let [res (gui/measure-layout
                  [:gui/row {:width 200 :main-align :center}
                   [:rect {:width 20 :height 10 :flex {:grow 1} :max-width 40}]
                   [:rect {:width 20 :height 10 :flex {:grow 1} :max-width 40}]]
                  nil {} {})
            draws (draw-positions (:flow res))]
        ;; Both freeze at 40 -> total 80 -> 120 slack centered -> x = 60, 100
        (is (= [[60.0 40.0] [100.0 40.0]] (mapv (juxt :x :width) draws)))))

    (testing ":gui/wrap partitions lines and packs vertically via vpack preserving line 0 baseline"
      (let [caps {:measure-text (fn [{:keys [text/value]}]
                                  {:width (* (count value) 10.0)
                                   :ascent 12.0 :descent 3.0})}
            res (gui/measure-layout
                  [:gui/wrap {:width 65 :gap 5 :cross-align :baseline}
                   [:text {:value "aaa"}]
                   [:text {:value "bbb"}]
                   [:text {:value "ccc"}]]
                  nil {} caps)
            draws (draw-positions (:flow res))]
        ;; Line 0: aaa (30) + gap (5) + bbb (30) = 65 <= 65; Line 1: ccc (30) at y = 15 + 5 = 20
        (is (= [[0.0 0.0] [35.0 0.0] [0.0 20.0]] (mapv (juxt :x :y) draws)))
        (is (approx= 12.0 (:ascent res)))
        (is (approx= 23.0 (:depth res)))
        (is (approx= 35.0 (:height res)))))))


(deftest instrumented-width-dependent-directed-sizing
  (testing "row with flex-grow paragraph and :cross-align :stretch shapes paragraph EXACTLY ONCE"
    (let [calls (atom [])
          caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 8.0) :ascent 12.0 :descent 3.0})
                :shape-text (wrapped-shaper {:char-width 8.0 :calls calls})}
          res (gui/measure-layout
                [:gui/row {:width 200 :height 80 :gap 10 :cross-align :stretch}
                 [:rect {:width 50 :height 20}]
                 [:gui/rich-text {:flex {:grow 1 :basis 0}
                                  :spans [{:text "The quick brown fox jumps over the lazy dog"}]}]]
                nil {} caps)]
      (is (= 1 (count @calls))
          (str "expected exactly 1 paragraph layout call, got " (count @calls) ": " @calls))
      (is (approx= 140.0 (:max-width (first @calls))))
      (is (approx= 200.0 (:width res)))
      (is (approx= 80.0 (:height res)))))

  (testing "row with :cross-align :baseline shapes paragraph EXACTLY ONCE"
    (let [calls (atom [])
          caps {:shape-text (wrapped-shaper {:char-width 8.0 :calls calls})}
          _ (gui/measure-layout
              [:gui/row {:width 180 :gap 10 :cross-align :baseline}
               [:rect {:width 40 :height 16}]
               [:gui/rich-text {:flex {:grow 1 :basis 0}
                                :spans [{:text "Baseline aligned wrapped paragraph content"}]}]]
              nil {} caps)]
      (is (= 1 (count @calls)))
      (is (approx= 130.0 (:max-width (first @calls))))))

  (testing "grid with :px/:fr columns and :cross-align :stretch shapes each paragraph cell EXACTLY ONCE"
    (let [calls (atom [])
          caps {:shape-text (wrapped-shaper {:char-width 8.0 :calls calls})}
          _ (gui/measure-layout
              [:gui/grid {:width 310 :gap 10 :columns [[:px 80] [:fr 1] [:fr 1]]
                          :cross-align :stretch}
               [:rect {:width 80 :height 90}]
               [:gui/rich-text {:spans [{:text "Column one wrapped paragraph text here"}]}]
               [:gui/rich-text {:spans [{:text "Column two wrapped paragraph text here"}]}]]
              nil {} caps)]
      ;; 2 distinct paragraph cells -> exactly 1 call each = 2 total (NOT 4 or 6!)
      (is (= 2 (count @calls)))
      (is (= [105.0 105.0] (mapv :max-width @calls)))))

  (testing "grid with :auto and :fr columns shapes each paragraph cell EXACTLY ONCE"
    (let [calls (atom [])
          caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 8.0) :ascent 12.0 :descent 3.0})
                :shape-text (wrapped-shaper {:char-width 8.0 :calls calls})}
          _ (gui/measure-layout
              [:gui/grid {:width 260 :gap 10 :columns [:auto [:fr 1]] :cross-align :baseline}
               [:gui/rich-text {:spans [{:text "Label"}]}]
               [:gui/rich-text {:spans [{:text "Long description that wraps inside the fr track"}]}]]
              nil {} caps)]
      (is (= 2 (count @calls)))
      (is (= [40.0 210.0] (mapv :max-width @calls)))))

  (testing "nested row-inside-grid-cell with :stretch shapes nested paragraph EXACTLY ONCE"
    (let [calls (atom [])
          caps {:shape-text (wrapped-shaper {:char-width 8.0 :calls calls})}
          _ (gui/measure-layout
              [:gui/grid {:width 210 :gap 10 :columns [[:px 50] [:fr 1]] :cross-align :stretch}
               [:rect {:width 50 :height 100}]
               [:gui/row {:gap 10 :cross-align :stretch}
                [:rect {:width 30 :height 16}]
                [:gui/rich-text {:flex {:grow 1 :basis 0}
                                 :spans [{:text "Nested paragraph inside stretched grid row"}]}]]]
              nil {} caps)]
      (is (= 1 (count @calls)))
      (is (approx= 110.0 (:max-width (first @calls))))))

  (testing "stretched grid cell containing a :transform wrapper shapes rich-text EXACTLY ONCE"
    (let [calls (atom [])
          caps {:shape-text (wrapped-shaper {:char-width 8.0 :calls calls})}
          _ (gui/measure-layout
              [:gui/grid {:width 100 :gap 10 :columns [[:px 50] [:px 40]] :cross-align :stretch}
               [:rect {:width 50 :height 100}]
               [:transform {:translate [4 2]}
                [:gui/rich-text {:spans [{:text "Translated paragraph inside stretched grid cell"}]}]]]
              nil {} caps)]
      (is (= 1 (count @calls))
          (str "expected 1 shaper call through :transform, got " (count @calls)))
      (is (approx= 40.0 (:max-width (first @calls))))))

  (testing "function components returning rich-text directly in a row and inside a button in a row defer shaping without crashing"
    (let [calls (atom [])
          comp-invocations (atom 0)
          rich-comp (fn [{:keys [text]}]
                      (swap! comp-invocations inc)
                      [:gui/rich-text {:spans [{:text text}]}])
          caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 8.0) :ascent 12.0 :descent 3.0})
                :shape-text (wrapped-shaper {:char-width 8.0 :calls calls})}
          _ (gui/measure-layout
              [:gui/row {:width 200 :gap 10}
               [:rect {:width 40 :height 20 :flex {:shrink 0}}]
               [rich-comp {:text "Component paragraph text" :flex {:grow 1}}]]
              nil {} caps)]
      (is (= 1 @comp-invocations))
      (is (= 1 (count @calls)))
      (is (approx= 150.0 (:max-width (first @calls)))))

    (let [calls (atom [])
          comp-invocations (atom 0)
          rich-comp (fn []
                      (swap! comp-invocations inc)
                      [:gui/rich-text {:spans [{:text "Button Label"}]}])
          caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 8.0) :ascent 12.0 :descent 3.0})
                :shape-text (wrapped-shaper {:char-width 8.0 :calls calls})}
          res (gui/measure-layout
                [:gui/row {:width 200 :gap 10}
                 [:gui/button {:padding [4 8 4 8]} [rich-comp]]
                 [:rect {:width 40 :height 20}]]
                nil {} caps)]
      (is (= 1 @comp-invocations))
      (is (= 1 (count @calls)))
      (is (approx= 200.0 (:width res)))))

  (testing "memoized rich-text component in a 50-unit row shapes ONCE at 50.0 (never :unbounded) and hits cache on replay"
    (let [calls (atom [])
          comp-invocations (atom 0)
          memo-rich (fn [{:keys [text]}]
                      (swap! comp-invocations inc)
                      [:gui/rich-text {:spans [{:text text}]}])
          caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 8.0) :ascent 12.0 :descent 3.0})
                :shape-text (wrapped-shaper {:char-width 8.0 :calls calls})}
          props {:text "Memoized wrapped paragraph"}
          tree [:gui/row {:width 50}
                [memo-rich (assoc props :flex {:grow 1}
                                  :gui/memo-key [::memo-rich (assoc props :flex {:grow 1}) nil nil caps])]]
          cold (gui/compile tree nil {} caps {})
          warm (gui/compile tree nil {} caps (:cache-out cold))]
      (is (= [] (:diagnostics cold) (:diagnostics warm)))
      (is (= 1 @comp-invocations))
      (is (= 1 (count @calls))
          (str "expected 1 shaper call at 50.0, got " (mapv :max-width @calls)))
      (is (approx= 50.0 (:max-width (first @calls))))
      (is (= (:world cold) (:world warm)))))

  (testing "component returning a 25-unit contribution map sizes an :auto grid column to 25.0"
    (let [contrib-comp (fn []
                         {:width 25 :height 10
                          :flow [{:op/kind :draw/fill-rect :rect [0 0 25 10]}]
                          :overlay []})
          res (gui/measure-layout
                [:gui/grid {:columns [:auto [:px 10]] :gap 4}
                 [contrib-comp]
                 [:rect {:width 10 :height 10}]]
                nil {} {})
          draws (draw-positions (:flow res))]
      (is (approx= 39.0 (:width res)))
      (is (= [[0.0 25.0] [29.0 10.0]] (mapv (juxt :x :width) draws)))))

  (testing "warming memo cache in a 10-unit fixed column does NOT corrupt intrinsic width in an :auto column"
    (let [memo-rich (fn [{:keys [text]}]
                      [:gui/rich-text {:spans [{:text text}]}])
          caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 5.0) :ascent 12.0 :descent 3.0})
                :shape-text (wrapped-shaper {:char-width 5.0})}
          props {:text "Hello"} ; 5 chars * 5.0 = 25.0 intrinsic width
          node [memo-rich (assoc props :gui/memo-key [::fixed-to-auto props nil nil caps])]
          fixed-tree [:gui/grid {:columns [[:px 10] [:px 10]] :gap 4}
                      node [:rect {:width 10 :height 10}]]
          auto-tree [:gui/grid {:columns [:auto [:px 10]] :gap 4}
                     node [:rect {:width 10 :height 10}]]
          warmed (gui/compile fixed-tree nil {} caps {})
          cold-auto (gui/compile auto-tree nil {} caps {})
          warm-auto (gui/compile auto-tree nil {} caps (:cache-out warmed))]
      ;; Cold and warm :auto compiles must agree identically (25 + 4 + 10 = 39)
      (is (= [] (:diagnostics warmed) (:diagnostics cold-auto) (:diagnostics warm-auto)))
      (is (= (:world cold-auto) (:world warm-auto)))
      (is (= [39.0 15.0] (get-in warm-auto [:world :space :extent]))))))


(deftest cyclic-sizing-and-stage-boundary-negative-contract
  (testing "cyclic sizing diagnostic is returned purely by BOTH measure-layout and compile"
    (let [tree [:gui/row {:width 100 :content-bias :width-to-height}
                [:rect {:width 40 :height 20 :content-bias :height-to-width}]]
          measured (gui/measure-layout tree nil {} {})
          compiled (gui/compile tree nil {} {})]
      (is (= [:dao.gui.layout/cyclic-sizing]
             (mapv :diagnostic/kind (:diagnostics measured))))
      (is (= [:dao.gui.layout/cyclic-sizing]
             (mapv :diagnostic/kind (:diagnostics compiled))))
      (is (= [] (world/structural-diagnostics (:world compiled))))))

  (testing "zero TeX tuples, cap-height, or snapped physical coords leak into Stage 2 or Layer 1 World (including :gui/text-input)"
    (let [tree [:gui/row {:width 340 :gap 8 :main-align :space-between :cross-align :baseline}
                [:gui/button {:width 80 :height 32 :alignment :center
                              :node-id :btn/ok :on-tap true}
                 [:text {:value "OK"}]]
                [:gui/text-input {:gui/id :input/name :width 100 :height 32
                                  :cross-align :center :value "Alice" :focused? true}]
                [:gui/grid {:width 120 :gap 4 :columns [[:px 40] [:fr 1]] :cross-align :baseline}
                 [:rect {:width 40 :height 16 :color [0.2 0.4 0.8 1]}]
                 [:gui/rich-text {:spans [{:text "Hello world"}]}]]]
          snap {:dao.gui/snapshot-version 1
                :dao.star/lineage :lineage/g2
                :dao.star/occurrence "occ-1"
                :dao.gui/tx 1
                :dao.gui/tree tree}
          admitted (star-ui/snapshot snap)
          caps {:measure-text (fn [{:keys [text/value]}]
                                {:width (* (count value) 8.0)
                                 :ascent 16.0 :descent 4.0 :cap-height 10.0})
                :shape-text (wrapped-shaper {:char-width 8.0 :ascent 16.0
                                             :descent 4.0 :cap-height 10.0})}
          w (gui/compile-world tree nil {} caps)
          forbidden-keys #{:box :glue :penalty :cap-height :baseline-offset
                           :glyph-runs :measured-glyphs
                           :snapped-rect :physical-rect :px-bounds :px-baseline}
          forbidden-vals #{:fil :filll :box :glue :penalty}
          all-atoms (tree-seq coll? seq w)
          editor-region (some #(when (= :input/name (get-in % [:op/meta :node-id])) %)
                              (vals (:nodes w)))
          editor-shape (get-in editor-region [:op/meta :text/geometry :shape])]
      (is (= :ok (:status admitted)))
      (is (= [] (:diagnostics admitted)))
      (is (= [] (world/structural-diagnostics w)))
      (is (= [] (profile/scan-negative w)))
      (is (world/publication-safe? w))
      (is (some? editor-region))
      (is (some? editor-shape))
      (is (= #{:width :height :carets :lines} (set (keys editor-shape))))
      (is (every? #(every? #{:range :y :width :height :carets} (keys %)) (:lines editor-shape)))
      (is (not-any? #(and (map? %) (some forbidden-keys (keys %))) all-atoms))
      (is (not-any? #(and (keyword? %) (contains? forbidden-vals %)) all-atoms))
      (is (not-any? #(and (vector? %) (contains? #{:box :glue :penalty} (first %))) all-atoms))
      (let [proj (geometry/project w)]
        (is (contains? (:regions proj) :btn/ok))
        (is (contains? (:regions proj) :input/name))))))
