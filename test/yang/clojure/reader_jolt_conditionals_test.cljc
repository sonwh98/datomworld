(ns yang.clojure.reader-jolt-conditionals-test
  (:require [clojure.test :refer [deftest is]]
            [yang.clojure :as yang]))


#?(:cljd
   (defn- reader-refusal
     [source opts]
     (try
       (yang/read-forms source opts)
       ::unexpected-success
       (catch Object e
         (ex-data e)))))


(deftest conditional-host-selection
  #?(:cljd
     (doseq [opts [nil {:features #{:jolt :clj}} {:features #{:clj}} {:features #{}}]]
       (is (= {:yang.clojure/reader :unavailable-on-cljd}
              (reader-refusal "#?(:jolt :native :clj :jvm :default :other)" opts))))
     :default
     (do
       (let [source "#?(:jolt :native :clj :jvm :default :other)"]
         (is (= [#?(:jolt :native :clj :jvm :default :other)] (yang/read-forms source)))
         (is (= [:native] (yang/read-forms source {:features #{:jolt :clj}})))
         (is (= [:jvm] (yang/read-forms source {:features #{:clj}})))
         (is (= [:other] (yang/read-forms source {:features #{}}))))
       (is (= [:first nil false]
              (yang/read-forms "#?(:clj :first :jolt :second) #?(:jolt nil) #?(:default false)"
                               {:features #{:jolt :clj}}))))))


(deftest conditional-collections
  #?(:cljd
     (doseq [source ["[a #?@(:jolt [b c])]" "#?@(:default [1])" "#?(:jolt)" "#?(bad 1)" "[#?@(:default 1)]"]]
       (is (= {:yang.clojure/reader :unavailable-on-cljd}
              (reader-refusal source {:features #{:jolt :clj}}))))
     :default
     (do
       (is (= '[[a b c] {:k 1} "yes"]
              (yang/read-forms "[a #?@(:jolt [b c]) #?(:cljs d)] {#?@(:jolt [:k 1])}
                           #?(:jolt #?(:clj \"yes\")) #?(:cljs :ignored)"
                               {:features #{:jolt :clj}})))
       (doseq [source ["#?@(:default [1])" "#?(:jolt)" "#?(bad 1)" "[#?@(:default 1)]"]]
         (is (thrown? #?(:cljs js/Error :default Exception) (yang/read-forms source)))))))


(deftest quoted-collection-literals
  (doseq [value ['[a b c] '{:k 1} '[[a b c] {:k 1}]]]
    (is (= {:type :literal :value value}
           (yang/compile (list 'quote value))))))


(deftest evaluated-vector-form
  (is (= '{:type :application, :operator {:type :variable, :name conj},
           :operands [{:type :literal, :value []}
                      {:type :application, :operator {:type :variable, :name conj},
                       :operands [{:type :literal, :value []}
                                  {:type :variable, :name a}
                                  {:type :variable, :name b}
                                  {:type :variable, :name c}],
                       :yang/call-site 1}
                      {:type :literal, :value {:k 1}}],
           :tail? true, :yang/call-site 1}
         (yang/compile '[[a b c] {:k 1}]))))
