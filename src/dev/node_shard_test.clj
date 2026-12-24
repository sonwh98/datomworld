(ns node-shard-test
  (:require [clojure.test :refer [deftest is run-tests]]
            [node-shard :as node]))

(deftest reconciles-corpus-and-namespace-groups
  (let [corpus node/corpus-ns
        heavy (set (map #(str corpus "/" %) (keys node/corpus-proxies)))
        residual (str corpus "/new-test")
        vm (mapv #(str "yin.vm.test-" %) (range 9))
        python (mapv #(str "yang.python.test-" %) (range 7))
        bundle (assoc (into {} (map (fn [n] [n [(str n "/test")]]))
                            (concat vm python))
                      corpus (conj heavy residual))
        selection {"yin.vm" vm "yang.python" python "uncovered" [corpus]}
        jobs (node/schedule selection bundle)
        grouped (remove :vars jobs)]
    (is (= 8 (count grouped)))
    (is (= (frequencies (concat vm python)) (frequencies (mapcat :nss grouped))))
    (is (= (frequencies (conj heavy residual)) (frequencies (mapcat :vars jobs))))
    (is (= 6 (count (filter #(heavy (first (:vars %))) jobs))))
    (is (= [residual] (:vars (first (filter #(= (str "uncovered." corpus ".residual")
                                                (:id %)) jobs)))))
    (is (thrown-with-msg? Exception #"Missing node corpus vars"
                          (node/schedule selection (update bundle corpus disj (first heavy)))))
    (is (thrown-with-msg? Exception #"does not reconcile"
                          (node/schedule (update selection "uncovered" conj (first vm)) bundle)))))

(when (= *file* (System/getProperty "babashka.file"))
  (let [{:keys [fail error]} (run-tests)]
    (System/exit (if (zero? (+ fail error)) 0 1))))
