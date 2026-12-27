(ns dao.gui.layout-tex-test
  (:require [dao.gui.layout :as layout]
            #?(:cljd [clojure.test :refer [deftest is testing]]
               :jolt [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest is testing]]
               :clj [clojure.test :refer [deftest is testing]])))


(defn- diagnostic-types [result]
  (mapv :type (:diagnostics result)))


(deftest ordinary-glue
  (let [result (layout/hpack [[:box :content 100 10 2]
                              [:glue 0 1 0 0 0]
                              [:glue 0 3 0 0 0]] 140)]
    (is (= 100.0 (:natural result)))
    (is (= 140.0 (:extent result) (:width result)))
    (is (= [100.0 10.0 30.0] (mapv :extent (:placements result))))
    (is (= [0.0 100.0 110.0] (mapv :offset (:placements result))))
    (is (= {:direction :stretch :order 0 :ratio 10.0
            :badness 10000 :residual 0.0 :diagnostics []}
           (:glue-set result))))
  (let [totals {:natural 100 :stretch [8 0 0 0] :shrink [4 0 0 0]}]
    (is (= 12 (:badness (layout/set-glue totals 104))))
    (is (= 338 (:badness (layout/set-glue totals 112))))
    (is (= 0.5 (:ratio (layout/set-glue totals 98))))
    (is (= :natural (:direction (layout/set-glue totals nil))))
    (is (= 0.5 (:ratio (layout/set-glue totals :unbounded {:min-extent 104}))))
    (is (= 0.5 (:ratio (layout/set-glue totals 104 {:min-extent 120}))))))


(deftest independent-glue-orders
  (doseq [[order lower] [[:fil 0] [:fill :fil] [:filll :fill]]]
    (let [items [[:glue 20 100 lower 1 order]
                 [:glue 20 2 order 100 lower]]
          stretched (layout/hpack items 50)
          shrunk (layout/hpack items 30)]
      (is (= [20.0 30.0] (mapv :extent (:placements stretched))))
      (is (= [10.0 20.0] (mapv :extent (:placements shrunk))))
      (is (= order (get-in stretched [:glue-set :order]) (get-in shrunk [:glue-set :order])))
      (is (= 0 (:badness stretched) (:badness shrunk)))
      (is (= 0.0 (:residual stretched) (:residual shrunk))))))


(deftest overfull-and-underfull
  (let [result (layout/hpack [[:box :rigid 80 1 0]
                              [:glue 20 0 0 6 0]] 90)]
    (is (= 1.0 (get-in result [:glue-set :ratio])))
    (is (= 94.0 (:extent result)))
    (is (= -4.0 (:residual result)))
    (is (= [{:type :dao.gui.layout/overfull :residual -4.0}] (:diagnostics result))))
  (let [items [[:box :rigid 100 1 0]]
        underfull (layout/hpack items 109)
        overfull (layout/hpack items 91)]
    (is (= [{:type :dao.gui.layout/underfull :residual 9.0}] (:diagnostics underfull)))
    (is (= [{:type :dao.gui.layout/overfull :residual -9.0}] (:diagnostics overfull)))
    (is (= 100.0 (:extent underfull) (:extent overfull)))
    (is (= 9.0 (:residual underfull)))
    (is (= -9.0 (:residual overfull))))
  (let [result (layout/hpack [[:glue 100 8 0 0 0]] 104 {:tolerance 11})]
    (is (= 12 (:badness result)))
    (is (= 104.0 (:extent result)))
    (is (= 0.0 (:residual result)))
    (is (= [{:type :dao.gui.layout/underfull :residual 0.0}] (:diagnostics result)))))


(deftest baseline-first
  (let [a [:box :a 50 12 3]
        b [:box :b 16 16 0]
        horizontal (layout/hpack [a b] :unbounded)
        vertical (layout/vpack [[:glue 2 1 0 1 0] a b] 37)]
    (is (= {:height 16.0 :depth 3.0 :width 66.0}
           (select-keys horizontal [:height :depth :width])))
    (is (= 19.0 (+ (:height horizontal) (:depth horizontal))))
    (is (= [{:id :a :x 0.0 :y 4.0} {:id :b :x 50.0 :y 0.0}]
           (mapv #(select-keys % [:id :x :y]) (:placements horizontal))))
    (is (= {:height 18.0 :depth 19.0 :width 50.0 :extent 37.0 :natural 33.0}
           (select-keys vertical [:height :depth :width :extent :natural])))
    (is (= [6.0 21.0] (mapv :y (rest (:placements vertical)))))))


(deftest empty-and-unselected-penalties
  (doseq [pack [layout/hpack layout/vpack]]
    (let [empty-result (pack [] nil)
          raised-minimum (pack [] :unbounded {:min-extent 5})
          result (pack [[:penalty 8 :forced true] [:box :child 5 5 0]
                        [:penalty 3 :forbidden false] [:penalty 1 -100 true]] nil)]
      (is (= 0.0 (:extent empty-result)))
      (is (= [] (:placements empty-result) (:diagnostics empty-result)))
      (is (= 5.0 (:residual raised-minimum)))
      (is (= [:dao.gui.layout/underfull] (diagnostic-types raised-minimum)))
      (is (= 5.0 (:extent result)))
      (is (= [0.0 5.0 0.0 0.0] (mapv :extent (:placements result))))
      (is (= [] (:diagnostics result))))))


(deftest malformed-tuples
  (let [items [false
               [:other]
               [:box :bad 2 1]
               [:box :negative -1 0 0]
               [:box :nan 1 ##NaN 0]
               [:box :infinite 1 0 ##Inf]
               [:glue 0 0 :invalid 1 0]
               [:glue 0 0 0 1 :invalid]
               [:glue 0 -1 0 1 0]
               [:penalty ##-Inf 0 false]
               [:penalty 0 ##Inf false]
               [:penalty 0 ##-Inf false]
               [:penalty 0 1.25 false]
               [:penalty 0 5 nil]
               [:box :out-of-range 1000000001 0 0]
               [:box :valid 1 0 0]]
        result (layout/hpack items nil)]
    (is (= [:dao.gui.layout/invalid-tuple
            :dao.gui.layout/invalid-tag
            :dao.gui.layout/invalid-arity
            :dao.gui.layout/invalid-dimension
            :dao.gui.layout/invalid-dimension
            :dao.gui.layout/invalid-dimension
            :dao.gui.layout/invalid-glue-order
            :dao.gui.layout/invalid-glue-order
            :dao.gui.layout/invalid-dimension
            :dao.gui.layout/invalid-dimension
            :dao.gui.layout/invalid-penalty-cost
            :dao.gui.layout/invalid-penalty-cost
            :dao.gui.layout/invalid-penalty-cost
            :dao.gui.layout/invalid-penalty-flag
            :dao.gui.layout/invalid-dimension]
           (diagnostic-types result)))
    (is (= (vec (range 15)) (mapv :index (:diagnostics result))))
    (is (= [15] (mapv :index (:placements result))))
    (is (= 1.0 (:extent result)))
    (is (= result (layout/hpack items nil))))
  (is (= [:dao.gui.layout/numeric-range]
         (diagnostic-types (layout/hpack [[:box :a 1e9 0 0] [:box :b 1 0 0]] nil))))
  (is (= [:dao.gui.layout/invalid-target] (diagnostic-types (layout/hpack [] ##Inf))))
  (is (= [:dao.gui.layout/invalid-totals] (diagnostic-types (layout/set-glue '(:bad) 0)))))


(deftest canonical-boundaries
  (testing "half-micro-unit input ties round the cumulative boundaries"
    (doseq [pack [layout/hpack layout/vpack]]
      (let [result (pack (vec (repeat 6 [:box :a 0.0000005 0.0000005 0])) nil)]
        (is (= [0.0 0.0 0.000001 0.000002 0.000002 0.000002]
               (mapv :offset (:placements result))))
        (is (= [0.0 0.000001 0.000001 0.0 0.0 0.000001]
               (mapv :extent (:placements result))))
        (is (= 0.000003 (:natural result) (:extent result))))))
  (testing "elastic thirds share boundaries and end at the target"
    (let [result (layout/hpack (vec (repeat 3 [:glue 0 1 0 0 0])) 1)]
      (is (= [0.0 0.333333 0.666667] (mapv :offset (:placements result))))
      (is (= [0.333333 0.333334 0.333333] (mapv :extent (:placements result))))
      (is (= 1.0 (:extent result)))
      (is (= 0.0 (:residual result)))))
  (testing "large adjustments preserve the exact target boundary"
    (let [result (layout/hpack [[:glue 1e9 0 0 1 :fil]] 0.000001499999)]
      (is (= 0.000001 (:extent result)))
      (is (= 0.0 (:residual result))))))


(deftest canonical-glue-decisions
  (let [a [:box :a 1.000001 1 0]
        b [:box :b 2.000002 1 0]]
    (doseq [[items target] [[[a b] 3.000003]
                            [[[:box :a 1.000007 1 0] [:box :b 2.000014 1 0]] 3.000021]
                            [[a b [:glue 0 1e-16 0 0 0]] 3.000003]]]
      (let [result (layout/hpack items target)]
        (is (= target (:extent result)))
        (is (= {:direction :natural :order nil :ratio 0.0
                :badness 0 :residual 0.0 :diagnostics []}
               (:glue-set result)))
        (is (empty? (:diagnostics result)))))
    (let [result (layout/hpack [[:glue 3.000003 0 0 1.000001 0]] 2.000002)]
      (is (= 2.000002 (:extent result)))
      (is (= {:direction :shrink :order 0 :ratio 1.0
              :badness 100 :residual 0.0 :diagnostics []}
             (:glue-set result)))
      (is (empty? (:diagnostics result))))))


(deftest large-shrink-preserves-rigid-extents
  (let [horizontal (layout/hpack [[:glue 999999999.999998 0 0 1 :fil]
                                  [:box :b 0.000002 1 0]] 0.000001499999)
        vertical (layout/vpack [[:glue 999999985.0 0 0 1 :fil]
                                [:box :a 10 12 3]] 15.000001499999)]
    (is (= 0.000001 (:extent horizontal)))
    (is (= 0.000002 (:extent (last (:placements horizontal)))))
    (is (= 15.000001 (:extent vertical)))
    (is (= 15.0 (:extent (last (:placements vertical)))))
    (is (= 3.0 (:depth vertical)))))


(deftest vertical-baseline-boundaries
  (let [result (layout/vpack [[:glue 999999984.0 0 0 0 0]
                              [:glue 0.00000006 0 0 0 0]
                              [:box :a 10 0.00000051 1]] nil)]
    (is (= 999999984.000001 (:height result)))
    (is (= 1.0 (:depth result))))
  (let [result (layout/vpack [[:glue 3 1 0 0 0] [:penalty 2 :forced false]] 5)]
    (is (= 5.0 (:height result) (:extent result)))
    (is (= 0.0 (:depth result)))))


(deftest canonical-zero
  (doseq [pack [layout/hpack layout/vpack]]
    (let [result (pack [[:box :a -0.0 -0.0 -0.0]
                        [:glue -0.0 -0.0 0 -0.0 0]] -0.0)
          zeros (concat (map result [:extent :natural :height :depth :width :residual])
                        (map (first (:placements result)) [:offset :extent :x :y]))]
      (is (empty? (:diagnostics result)))
      (is (every? #(= ##Inf (/ 1.0 (double %))) zeros)))))


(deftest penalty-safe-integer-range
  (let [result (layout/hpack [[:penalty 0 -9007199254740992 false]
                              [:penalty 0 -9007199254740991 false]
                              [:penalty 0 9007199254740991 false]
                              [:penalty 0 9007199254740992 false]] nil)]
    (is (= [:dao.gui.layout/invalid-penalty-cost :dao.gui.layout/invalid-penalty-cost]
           (diagnostic-types result)))
    (is (= [0 3] (mapv :index (:diagnostics result))))
    (is (= [1 2] (mapv :index (:placements result))))))


(deftest linear-packing-work
  (doseq [n [100 1000 4000]
          pack [layout/hpack layout/vpack]]
    (let [items (vec (take n (cycle [[:box :rigid 1 1 0]
                                    [:glue 0 1 0 0 0]
                                    [:penalty 0 :forbidden false]])))
          result (pack items n {:measure-work? true})]
      (is (= {:measured n :placed n} (:work result)))
      (is (= n (count (:placements result))))
      (is (== n (:extent result))))))
