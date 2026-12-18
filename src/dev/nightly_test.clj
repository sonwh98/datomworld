(ns nightly-test
  (:require [clojure.test :refer [deftest is run-tests]]
            [babashka.fs :as fs]
            [clojure.string :as str]))

(load-file (str (fs/parent (fs/absolutize *file*)) "/nightly.clj"))

(deftest cadence-plans
  (let [n 'yang.php.antlr.e2e-test
        fixture (symbol (str n) "phpt-bug40261-stress-test")
        corpus (mapv #(symbol (str n) (str "permutation-corpus-full-shard-" %)) (range 1 5))
        other 'another-test/new-slow-test
        discovered (sort (concat corpus [fixture other]))
        plans #'nightly/slow-plans]
    (doseq [configured [#{n} #{}]]
      (let [{:keys [nightly weekly]} (plans discovered configured)
            php-jobs (filter #(= (str n) (:ns %)) nightly)]
        (is (= [(str fixture)] (:vars (first weekly))))
        (is (= (set (map str corpus)) (set (mapcat :vars php-jobs))))
        (is (= (if (seq configured) 4 1) (count php-jobs)))
        (is (= [(str other)] (mapcat :manifest-vars (remove (set php-jobs) nightly))))))
    (is (thrown? Exception (plans corpus #{})))))

(deftest receipt-gate
  (let [fixture "Zend/tests/bug40261.phpt"
        gate #'nightly/fixture-passed?
        prefix (str "php-src slow stress " fixture ": ")
        summary "\nRan 1 tests containing 2 assertions.\n0 failures, 0 errors.\n"
        pass (str prefix "1 entries; pass 1 unsupported 0 fail 0" summary)]
    (is (gate fixture 0 pass))
    (is (not (gate fixture 1 pass)))
    (is (not (gate fixture 0 summary)))
    (is (not (gate fixture 0 (str prefix "1 entries; pass 0 unsupported 1 fail 0" summary))))
    (is (not (gate fixture 0 (str/replace pass "0 failures" "1 failures"))))))

(when (= *file* (System/getProperty "babashka.file"))
  (let [{:keys [fail error]} (run-tests)]
    (System/exit (if (zero? (+ fail error)) 0 1))))
