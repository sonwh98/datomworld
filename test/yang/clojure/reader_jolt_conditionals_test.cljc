(ns yang.clojure.reader-jolt-conditionals-test
  (:require [clojure.test :refer [deftest is]]
            [yang.clojure :as yang]))


(deftest conditional-host-selection
  (let [source "#?(:jolt :native :clj :jvm :default :other)"]
    (is (= [#?(:jolt :native :clj :jvm :default :other)] (yang/read-forms source)))
    (is (= [:native] (yang/read-forms source {:features #{:jolt :clj}})))
    (is (= [:jvm] (yang/read-forms source {:features #{:clj}})))
    (is (= [:other] (yang/read-forms source {:features #{}}))))
  (is (= [:first nil false]
         (yang/read-forms "#?(:clj :first :jolt :second) #?(:jolt nil) #?(:default false)"
                          {:features #{:jolt :clj}}))))


(deftest conditional-collections
  (is (= '[[a b c] {:k 1} "yes"]
         (yang/read-forms "[a #?@(:jolt [b c]) #?(:cljs d)] {#?@(:jolt [:k 1])}
                           #?(:jolt #?(:clj \"yes\")) #?(:cljs :ignored)"
                          {:features #{:jolt :clj}})))
  (doseq [source ["#?@(:default [1])" "#?(:jolt)" "#?(bad 1)" "[#?@(:default 1)]"]]
    (is (thrown? #?(:cljs js/Error :default Exception) (yang/read-forms source)))))
