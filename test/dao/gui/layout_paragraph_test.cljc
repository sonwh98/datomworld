(ns dao.gui.layout-paragraph-test
  (:require [dao.gui.layout.paragraph :as paragraph]
            [dao.gui.text :as text]
            #?(:cljd [clojure.test :refer [deftest is testing]]
               :jolt [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]])))


(defn- box
  [i width]
  {:kind :box :start i :end (inc i) :width width :ascent 8 :descent 2 :cap-height 6})


(defn- space
  [i]
  {:kind :glue :start i :end (inc i) :width 1 :stretch 2 :shrink 1})


(defn- penalty
  [i end width cost flagged?]
  {:kind :penalty :start i :end end :width width :cost cost :flagged? flagged?})


(defn- words
  [widths]
  (vec (mapcat (fn [i w]
                 (cond-> [(box (* 2 i) w)]
                   (< i (dec (count widths))) (conj (space (inc (* 2 i))))))
               (range (count widths)) widths)))


(defn- ends
  [plan]
  (mapv :end (:lines plan)))


(defn- diagnostic-types
  [plan]
  (mapv :type (:diagnostics plan)))


(defn- nearest-even
  [x]
  (let [lower (int x)
        frac (- x lower)]
    (if (or (> frac 0.5) (and (= frac 0.5) (odd? lower)))
      (inc lower)
      lower)))


(defn- partitions
  [n]
  (if (zero? n)
    [[]]
    (for [length (range 1 (inc n))
          tail (partitions (- n length))]
      (into [length] tail))))


(defn- oracle
  [widths measure]
  (let [n (count widths)
        scores
        (keep
          (fn [partition]
            (loop [parts (seq partition), start 0, fitness 1, cost 0, breaks [], states [1]]
              (if-let [length (first parts)]
                (let [end (+ start length)
                      spaces (dec length)
                      natural (+ spaces (reduce + (subvec widths start end)))
                      delta (- measure natural)
                      final? (= end n)
                      coefficient (if (neg? delta) spaces (* 2 spaces))]
                  (when (and (>= delta (- spaces))
                             (or (zero? delta) (and final? (pos? delta)) (pos? coefficient)))
                    (let [r (if (and final? (not (neg? delta))) 0
                                (if (zero? delta) 0 (/ (double delta) coefficient)))
                          magnitude (if (neg? r) (- r) r)
                          b (min 10000 (nearest-even (* 100 magnitude magnitude magnitude)))
                          f (cond (< r -0.5) 0 (<= r 0.5) 1 (<= r 1) 2 :else 3)
                          base (+ 10 b)]
                      (recur (next parts) end f
                             (+ cost (* base base) (if (> (max (- f fitness) (- fitness f)) 1) 3000 0))
                             (conj breaks (dec (* 2 end))) (conj states f)))))
                {:cost cost :ends breaks
                 :rank [cost (count breaks)
                        (vec (mapcat (fn [i]
                                       [(nth breaks (dec i) 0)
                                        (nth states (inc i)) (nth states i)])
                                     (reverse (range (count breaks)))))]})))
          (partitions n))]
    (first (sort-by :rank scores))))


(deftest optimal-compared-with-exhaustive-oracle
  (doseq [a [2 3 5], b [2 3 5], c [2 3 5], d [2 3 5], width [6 9 12]]
    (let [widths [a b c d]
          expected (oracle widths width)
          actual (paragraph/break-lines (words widths) width {:max-active-nodes 256})]
      (if expected
        (do (is (= :knuth-plass (:mode actual)) (pr-str [width widths]))
            (is (== (:cost expected) (:demerits actual)) (pr-str [width widths]))
            (is (= (:ends expected) (ends actual)) (pr-str [width widths])))
        (is (= ::paragraph/dp-infeasible-fallback (first (diagnostic-types actual)))
            (pr-str [width widths]))))))


(deftest optimal-improves-on-greedy
  (let [items (words [3 3 2 5 7])
        optimal (paragraph/break-lines items 10)
        greedy (paragraph/break-lines items 10 {:mode :greedy})]
    (is (= :knuth-plass (:mode optimal)))
    (is (= [3 7 9] (ends optimal)))
    (is (= [5 7 9] (ends greedy)))
    (is (< (:demerits optimal) (:demerits greedy)))
    (is (= [10.0 10.0 7.0] (mapv :width (:lines optimal))))
    (is (= [::paragraph/dp-infeasible-fallback]
           (diagnostic-types (paragraph/break-lines items 10 {:tolerance 0})))))
  (let [items (words [3 3 3 3])]
    (is (= 2 (count (:lines (paragraph/break-lines items 7 {:align :left})))))
    (is (= 3 (count (:lines (paragraph/break-lines items 7 {:align :left :looseness 1})))))))


(deftest discretionary-and-mandatory-breaks
  (let [items [(box 0 4) (penalty 1 1 1 5 true)
               (box 1 4) (penalty 2 2 1 5 true) (box 2 4)]
        plan (paragraph/break-lines items 5)
        no-adjacency (paragraph/break-lines items 5 {:flagged-demerit 0})]
    (is (= :knuth-plass (:mode plan)))
    (is (= [1 2 3] (ends plan)))
    (is (= [1 3 nil] (mapv :selected-penalty (:lines plan))))
    (is (= [true true false] (mapv :flagged? (:lines plan))))
    (is (= [5.0 5.0 4.0] (mapv :width (:lines plan))))
    (is (== 100 (- (:demerits plan) (:demerits no-adjacency))))
    (is (== 450 (:demerits plan))))
  (let [items [(box 0 4) (penalty 1 1 0 -7 false) (box 1 4)]]
    (is (== 151 (:demerits (paragraph/break-lines items 4))))
    (is (= [2] (ends (paragraph/break-lines
                       (assoc-in items [1 :cost] 10000) 4)))))
  (doseq [mode [:greedy :knuth-plass]]
    (let [plan (paragraph/break-lines [(space 0) (box 1 2) (space 2)
                                       (penalty 3 4 0 :forced false)
                                       (penalty 4 5 0 -10000 false)]
                                      20 {:mode mode})]
      (is (= mode (:mode plan)))
      (is (= [2 4 5] (ends plan)))
      (is (= [true true false] (mapv :forced? (:lines plan))))
      (is (= [2.0 0.0 0.0] (mapv :width (:lines plan))))
      (is (== 300 (:demerits plan))))
    (let [plan (paragraph/break-lines [(box 0 3) (penalty 1 1 0 :forced false)]
                                      #(when (zero? %) 5) {:mode mode})]
      (is (= [1] (ends plan)))
      (is (empty? (:diagnostics plan)))))
  (let [items [(box 0 4) (penalty 1 1 0 10000 false) (space 1) (box 2 4)]
        plan (paragraph/break-lines items 5)]
    (is (= [3] (ends plan)))
    (is (= [::paragraph/overfull ::paragraph/dp-infeasible-fallback]
           (diagnostic-types plan)))))


(deftest alignment-and-width-measures
  (doseq [[align x] [[:left 0.0] [:ragged-right 0.0] [:right 7.0]
                     [:ragged-left 7.0] [:center 3.5] [:justify 0.0]]]
    (let [line (first (:lines (paragraph/break-lines [(box 0 3)] 10 {:align align})))]
      (is (= x (:x line)))
      (is (= [3.0 8.0 2.0 6.0] (mapv line [:width :ascent :descent :cap-height])))))
  (let [items (words [3 3 2 5 7])
        measure [9 8 7]
        opts {:align :left}]
    (is (= [9.0 8.0 7.0] (mapv :measure (:lines (paragraph/break-lines items measure opts)))))
    (is (= (:lines (paragraph/break-lines items measure opts))
           (:lines (paragraph/break-lines items #(nth measure (min % 2)) opts)))))
  (let [items [(box 0 0.0000005) (box 1 0.0000015)]
        line (first (:lines (paragraph/break-lines items 0.0000025)))]
    (is (= 0.000002 (:measure line) (:width line)))
    (is (= 0.0 (:x line) (:ratio line))))
  (let [fill (assoc (space 1) :stretch-order :fil)
        items [(box 0 2) fill (box 2 2) (space 3) (box 4 5)]
        plan (paragraph/break-lines items 7)]
    (is (= [3 5] (ends plan)))
    (is (= [2.0 3.0 2.0] (mapv :extent (:placements (first (:lines plan))))))))


(deftest bounded-and-overfull
  (let [items (words (vec (repeat 1000 2)))
        greedy (paragraph/break-lines items 20 {:mode :greedy})]
    (doseq [[limits expected-steps] [[{:max-active-nodes 1} nil]
                                     [{:max-steps 3} 3]
                                     [{:max-items 10} 0]]]
      (let [plan (paragraph/break-lines items 20 limits)]
        (is (= :greedy (:mode plan)))
        (is (= [::paragraph/dp-budget-exceeded] (diagnostic-types plan)))
        (is (= (:lines greedy) (:lines plan)))
        (is (= plan (paragraph/break-lines items 20 limits)))
        (when (some? expected-steps)
          (is (= expected-steps (get-in plan [:work :dp-steps])))))))
  (let [plan (paragraph/break-lines (words [30 2 2]) 6)]
    (is (= [1 5] (ends plan)))
    (is (= [::paragraph/overfull ::paragraph/dp-infeasible-fallback] (diagnostic-types plan)))
    (is (= 24.0 (get-in plan [:diagnostics 0 :overflow])))))


(defn- incremental
  [items width opts]
  (paragraph/break-lines items width (merge {:mode :incremental-greedy :align :left} opts)))


(deftest incremental-does-suffix-work-only
  (let [items (words (vec (repeat 1024 3)))
        before (incremental items 7 {})
        edited (assoc-in items [2046 :width] 5)
        after (incremental edited 7 {:previous-plan before :invalidated-from 2046})
        prefix (:frozen-prefix-lines after)]
    (is (= 511 prefix))
    (is (= 2 (get-in after [:work :reflowed-lines])))
    (is (<= (get-in after [:work :greedy-item-visits]) 5))
    (is (= (subvec (:lines before) 0 prefix) (subvec (:lines after) 0 prefix)))
    (is (every? true? (map identical? (take prefix (:lines before)) (:lines after))))
    (is (= [2045 2047] (subvec (ends after) prefix))))
  (let [items (words [3 3 3 3 3 3])
        before (incremental items 7 {})]
    (doseq [[dirty frozen] [[0 0] [4 1] [11 2]]]
      (let [after (incremental items 7 {:previous-plan before :dirty-offset dirty})]
        (is (= frozen (:frozen-prefix-lines after)))
        (is (= (ends before) (ends after)))))
    (let [after (incremental items 5 {:previous-plan before :invalidated-from 8})]
      (is (zero? (:frozen-prefix-lines after)))
      (is (= [1 3 5 7 9 11] (ends after))))
    (let [after (incremental items 7 {:previous-plan before :invalidated-from 8 :shaping-key :new-font})]
      (is (zero? (:frozen-prefix-lines after))))
    (let [appended (into items [(space 11) (box 12 3)])
          after (incremental appended 7 {:previous-plan before :invalidated-from 11})]
      (is (= 2 (:frozen-prefix-lines after)))
      (is (= [3 7 11 13] (ends after))))
    (let [measure (fn [i] (if (zero? i) 7 8))
          before (incremental items measure {:width-key :grid})
          after (incremental items measure {:width-key :grid :previous-plan before :dirty-offset 8})]
      (is (= 2 (:frozen-prefix-lines after))))))


(deftest scalar-invalidation-and-resynchronization
  (let [value "😀 😀 😀 😀 😀 😀 😀 😀"
        shape (fn [value]
                (mapv (fn [i scalar] (if (= scalar " ") (space i) (assoc (box i 3) :cluster scalar)))
                      (range 15) (text/scalars value)))
        before (incremental (shape value) 7 {})
        txn (text/step (assoc (text/editor-state value) :selection [4 5])
                       {:event/kind :text-commit :text "🪁"} {})
        edited (shape (get-in txn [:state :value]))
        after (incremental edited 7 {:previous-plan before :invalidated-from (:invalidated-from txn)
                                     :resync? true})
        edited-again (assoc-in edited [12 :cluster] "🦊")
        later (incremental edited-again 7 {:previous-plan after :invalidated-from 12})]
    (is (= 4 (:invalidated-from txn)))
    (is (= 15 (count edited)))
    (is (= [3 7 11 15] (ends after)))
    (is (= 1 (:frozen-prefix-lines after)))
    (is (= 1 (get-in after [:work :reflowed-lines])))
    (is (= 2 (:resynced-suffix-lines after)))
    (is (identical? (first (:lines before)) (first (:lines after))))
    (is (identical? (nth (:lines before) 2) (nth (:lines after) 2)))
    (is (= 3 (:frozen-prefix-lines later)))
    (is (= 1 (get-in later [:work :reflowed-lines])))
    (is (= "🦊" (get-in later [:shape :items 12 :cluster])))))


(deftest reusable-shaping-and-selected-line-realization
  (let [shape (paragraph/shape-text (fn [spans]
                                      {:shaping-key :fixture
                                       :items (words (mapv :advance spans))
                                       :clusters [[:rtl "ש"] [:ltr "😀"]]})
                                    [{:advance 4} {:advance 5}])
        narrow (paragraph/break-lines shape 5 {:align :left})
        wide (paragraph/break-lines shape 10 {:align :left})
        realize (fn [plan]
                  {:clusters (get-in plan [:shape :clusters])
                   :ranges (mapv (juxt :start :end) (:lines plan))})]
    (is (identical? shape (:shape narrow)))
    (is (identical? shape (:shape wide)))
    (is (= [1 3] (ends narrow)))
    (is (= [3] (ends wide)))
    (is (= {:clusters [[:rtl "ש"] [:ltr "😀"]] :ranges [[0 1] [2 3]]}
           (paragraph/realize-lines realize narrow)))
    (is (= [::paragraph/unsupported-realization]
           (diagnostic-types (paragraph/realize-lines nil wide))))))


(deftest malformed-input-and-empty-stream
  (is (= [] (:lines (paragraph/break-lines [] 5))))
  (is (= [] (diagnostic-types (paragraph/break-lines [] 5))))
  (doseq [mode [:knuth-plass :greedy]]
    (is (= [1] (ends (paragraph/break-lines [(space 0)] 5 {:mode mode})))))
  (doseq [width [0 -1 -0.0 0.0000001 ##NaN ##Inf ##-Inf [0] (constantly ##NaN)]]
    (is (= [::paragraph/invalid-line-width]
           (diagnostic-types (paragraph/break-lines [(box 0 1)] width)))))
  (doseq [width [##NaN ##Inf ##-Inf -1], mode [:knuth-plass :incremental-greedy]]
    (is (= [::paragraph/invalid-item]
           (diagnostic-types (paragraph/break-lines [(box 0 width)] 5 {:mode mode})))))
  (is (= [::paragraph/invalid-items] (diagnostic-types (paragraph/break-lines {} 5)))))


(deftest incremental-revalidates-the-frozen-boundary
  (let [items [(assoc (box 0 4) :end 4)
               (penalty 4 4 0 0 false)
               (assoc (box 4 4) :end 8)]
        before (incremental items 4 {})]
    (is (= [4 8] (ends before)))
    (doseq [edited [[(first items)]
                    [(assoc (box 0 6) :end 5) (assoc (box 5 4) :end 9)]]]
      (let [after (incremental edited 4 {:previous-plan before :invalidated-from 4})]
        (is (= 0 (:frozen-prefix-lines after)))
        (is (= (:lines (incremental edited 4 {})) (:lines after))))))
  (let [items (words [4 4 4])
        before (incremental items 4 {})]
    (doseq [[edited dirty] [[(subvec items 0 1) 4]
                            [(assoc items 1 (box 1 3)) 2]]]
      (let [after (incremental edited 4 {:previous-plan before :invalidated-from dirty})]
        (is (= 0 (:frozen-prefix-lines after)))
        (is (= (:lines (incremental edited 4 {})) (:lines after))))))
  (let [items [(box 0 2) (penalty 1 2 0 :forced false)
               (box 2 2) (penalty 3 4 0 :forced false) :malformed]
        before (incremental items 4 {})
        after (incremental (assoc items 4 (box 4 2)) 4
                           {:previous-plan before :invalidated-from 4 :resync? true})]
    (is (= [::paragraph/invalid-item] (diagnostic-types before)))
    (is (= 0 (:frozen-prefix-lines after)))
    (is (= [1 3 5] (ends after)))))


(deftest ragged-lines-balance-slack-without-adjusting-glue
  (doseq [align [:left :ragged-right :right :ragged-left :center]]
    (let [items (words [3 2 4 1])
          optimal (paragraph/break-lines items 10 {:align align})]
      (is (= :knuth-plass (:mode optimal)))
      (is (= [6.0 6.0] (mapv :width (:lines optimal))))
      (is (= [51 0] (mapv :badness (:lines optimal)))))
    (doseq [mode [:knuth-plass :greedy]]
      (let [items (words [3 4 4])
            plan (paragraph/break-lines items 12 {:mode mode :align align})
            spaces (filter #(= :glue (:kind %)) (mapcat :placements (:lines plan)))]
        (is (= 2 (count (:lines plan))))
        (is (= [1.0] (mapv :extent spaces)))
        (is (= [0.0 0.0] (mapv :ratio (:lines plan))))))
    (let [items [(box 0 3) (penalty 1 1 0 :forbidden false) (space 1) (box 2 3)]
          plan (paragraph/break-lines items 6 {:align align})
          line (first (:lines plan))]
      (is (= 7.0 (:width line)))
      (is (= 1.0 (get-in plan [:diagnostics 0 :overflow]))))))


(deftest consecutive-newlines-have-distinct-empty-caret-ranges
  (doseq [mode [:knuth-plass :greedy :incremental-greedy]]
    (let [items [(penalty 0 1 0 :forced false) (penalty 1 2 0 :forced false)]
          lines (:lines (paragraph/break-lines items 10 {:mode mode}))]
      (is (= [[0 0] [1 1] [2 2]] (mapv (juxt :start :end) lines)))
      (is (= [1 2 2] (mapv :next-offset lines))))))


(deftest resync-checks-the-trailing-newline
  (doseq [tail [[] [(space 4)]]]
    (let [items (into [(assoc (box 0 3) :end 3) (penalty 3 4 0 :forced false)] tail)
          edited (assoc-in items [1 :start] 4)
          before (incremental items 10 {})
          after (incremental edited 10 {:previous-plan before :invalidated-from 3 :resync? true})]
      (is (= 2 (count (:lines before))))
      (is (= [3] (ends after)))
      (is (= 0 (:resynced-suffix-lines after)))
      (is (= (:lines (incremental edited 10 {})) (:lines after))))))


(deftest malformed-options-items-and-unavailable-shaping
  (doseq [[options field] [[nil :options] [[:greedy] :options] [42 :options]
                           [{:mode :unknown} :mode] [{:align nil} :align]
                           [{:max-active-nodes nil} :max-active-nodes]
                           [{:max-steps 3.5} :max-steps] [{:max-items -1} :max-items]
                           [{:max-items nil} :max-items]
                           [{:max-active ##NaN :max-active-nodes 64} :max-active]
                           [{:max-transitions ##Inf :max-steps 5} :max-transitions]
                           [{:tolerance nil} :tolerance] [{:looseness nil} :looseness]
                           [{:looseness 1.5} :looseness] [{:line-penalty ##NaN} :line-penalty]
                           [{:flagged-demerit ##Inf} :flagged-demerit]
                           [{:fitness-demerit -1} :fitness-demerit]]]
    (let [plan (paragraph/break-lines [(box 0 4)] 4 options)]
      (is (= [{:type ::paragraph/invalid-options :option field}] (:diagnostics plan)))
      (is (== 0 (:demerits plan)))))
  (doseq [item [nil 42 :box [:box 1] "box"], mode [:knuth-plass :greedy :incremental-greedy]]
    (is (= [{:type ::paragraph/invalid-item :item-index 1}]
           (:diagnostics (paragraph/break-lines [(box 0 3) item] 6 {:mode mode})))))
  (doseq [binding [nil :shape-text]]
    (let [shape (paragraph/shape-text binding [])]
      (is (= [::paragraph/unsupported-shaping] (diagnostic-types shape)))
      (is (= [::paragraph/unsupported-shaping]
             (diagnostic-types (paragraph/break-lines shape 10))))))
  ;; -0.0 must canonicalize to +0.0, not merely to some zero: `==` accepts
  ;; either sign of zero, and only +0.0 divides 1.0 to +Inf (IEEE-754 on
  ;; JVM, CLJS, CLJD and Jolt alike). pr-str is not portable here — CLJS
  ;; prints 0.0 as "0".
  (let [line (first (:lines (paragraph/break-lines [(box 0 -0.0)] 5)))
        width (:width line)]
    (is (== 0.0 width))
    (is (= ##Inf (/ 1.0 width)))))
