(ns cljs-sharded-test
  "Self-tests for the compile-once/run-many Node lane runner. Run with
   bb -cp src/dev -m cljs-sharded-test."
  (:require [clojure.test :refer [deftest is testing run-tests]]
            [cljs-sharded :as sharded]))


(defn row
  "Synthetic shard row for the reconcile gate."
  [shard & {:keys [exit tests assertions failures errors executed guard other]}]
  {:shard shard :exit (or exit 0) :tests tests :assertions assertions
   :failures (or failures 0) :errors (or errors 0)
   :guard-skips (or guard 0) :other-skips (or other 0)
   :executed (or executed [])})


(deftest arg-parsing
  (is (= 8 (:workers (sharded/parse-args []))))
  (is (= 3 (:workers (sharded/parse-args ["--workers" "3"]))))
  (is (:list? (sharded/parse-args ["--list"])))
  (is (:list? (sharded/parse-args ["--workers" "2" "--list"])))
  (is (thrown-with-msg? Exception #"positive integer"
        (sharded/parse-args ["--workers" "0"])))
  (is (thrown-with-msg? Exception #"positive integer"
        (sharded/parse-args ["--workers" "x"])))
  (is (thrown-with-msg? Exception #"unknown option"
        (sharded/parse-args ["--bogus"]))))


(deftest whole-namespace-partition
  (let [nses '[a-test b-test c-test d-test e-test]]
    (testing "K = min(workers, inventory); round-robin keeps every ns whole"
      (let [shards (sharded/partition-whole-nses nses 2)]
        (is (= 2 (count shards)))
        (is (= ['(a-test c-test e-test) '(b-test d-test)]
               (mapv second shards))))
      (let [shards (sharded/partition-whole-nses nses 3)]
        (is (= ['(a-test d-test) '(b-test e-test) '(c-test)]
               (mapv second shards))))
      (let [shards (sharded/partition-whole-nses nses 8)]
        (is (= 5 (count shards)))
        (is (= nses (mapcat second shards)))))
    (testing "plan coverage against the inventory"
      (is (= {:inventory 5 :covered 5 :uncovered [] :unexpected [] :duplicates []}
             (sharded/coverage nses (sharded/partition-whole-nses nses 2))))
      (is (= '[a-test]
             (:duplicates (sharded/coverage nses [[0 '[a-test a-test]]]))))
      (is (= '[b-test c-test d-test e-test]
             (:uncovered (sharded/coverage nses [[0 '[a-test]]]))))
      (is (= '[x-test]
             (:unexpected (sharded/coverage nses [[0 '[a-test x-test]]])))))))


(deftest summary-parsing
  (is (= {:tests 12 :assertions 34 :failures 0 :errors 0}
         (sharded/node-summary "Ran 12 tests containing 34 assertions.\n0 failures, 0 errors.\n")))
  ;; the LAST complete summary wins
  (is (= {:tests 2 :assertions 2 :failures 1 :errors 0}
         (sharded/node-summary
           "Testing a-test\nRan 1 tests containing 1 assertions.\n0 failures, 0 errors.\nRan 2 tests containing 2 assertions.\n1 failures, 0 errors.\n")))
  (is (nil? (sharded/node-summary "Ran 2 tests containing 2 assertions.\n1 failures, 0 errors")))
  (is (nil? (sharded/node-summary "garbage")))
  (is (= '["yin.repl.store-test" "yin.vm.macro-test"]
         (sharded/executed-nses
           "foo\nTesting yin.repl.store-test\nTesting yin.vm.macro-test\nbar\n")))
  (is (= {:guard-skips 1 :other-skips 1}
         (sharded/skip-counts
           "SKIP slow test an-empty-export (set DATOM_SLOW_TESTS=1 to run)\nSKIP dart peer absent; R5 pair tests skip\n"))))


(deftest reconcile-gate
  (let [nses '[a-test b-test c-test]
        rows [(row "shard-0" :tests 10 :assertions 20 :executed '[a-test])
              (row "shard-1" :tests 8 :assertions 12 :executed '[b-test c-test])]
        r (with-redefs [sharded/serial-baseline {:tests 18 :assertions 32}]
            (sharded/reconcile nses rows))]
    (is (:pass? r))
    (is (= 18 (:tests r)))
    (is (= 32 (:assertions r))))
  (testing "count parity mismatch fails"
    (let [r (with-redefs [sharded/serial-baseline {:tests 19 :assertions 32}]
              (sharded/reconcile '[a-test]
                                 [(row "s" :tests 18 :assertions 32 :executed '[a-test])]))]
      (is (not (:pass? r)))
      (is (= -1 (:delta-tests r)))))
  (testing "missing summary fails"
    (let [r (with-redefs [sharded/serial-baseline {:tests 1 :assertions 1}]
              (sharded/reconcile '[a-test] [(row "s" :executed '[a-test])]))]
      (is (= ["s"] (:missing-summaries r)))
      (is (not (:pass? r)))))
  (testing "nonzero child exit fails"
    (let [r (with-redefs [sharded/serial-baseline {:tests 1 :assertions 1}]
              (sharded/reconcile '[a-test]
                                 [(row "s" :exit 1 :tests 1 :assertions 1 :executed '[a-test])]))]
      (is (= ["s"] (:nonzero-exits r)))
      (is (not (:pass? r)))))
  (testing "reported failure/error fails even with exit 0"
    (let [r (with-redefs [sharded/serial-baseline {:tests 1 :assertions 1}]
              (sharded/reconcile '[a-test]
                                 [(row "s" :tests 1 :assertions 1 :failures 1 :executed '[a-test])]))]
      (is (= 1 (:failures r)))
      (is (not (:pass? r)))))
  (testing "namespace coverage violations fail"
    (let [dup (with-redefs [sharded/serial-baseline {:tests 1 :assertions 1}]
                (sharded/reconcile '[a-test]
                                   [(row "s" :tests 1 :assertions 1 :executed '[a-test a-test])]))
          miss (with-redefs [sharded/serial-baseline {:tests 1 :assertions 1}]
                 (sharded/reconcile '[a-test b-test]
                                    [(row "s" :tests 1 :assertions 1 :executed '[a-test])]))
          extra (with-redefs [sharded/serial-baseline {:tests 1 :assertions 1}]
                  (sharded/reconcile '[a-test]
                                     [(row "s" :tests 1 :assertions 1 :executed '[a-test b-test])]))]
      (is (= '[a-test] (:dupes dup)))
      (is (= '[b-test] (:notrun miss)))
      (is (= '[b-test] (:extra extra)))
      (is (not-any? :pass? [dup miss extra])))))


(defn -main
  [& _]
  (let [{:keys [fail error]} (run-tests 'cljs-sharded-test)]
    (System/exit (if (zero? (+ fail error)) 0 1))))
