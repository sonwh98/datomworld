(ns dao.postgraphics.constructed-audit-test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]))

(deftest signed-command-builders-use-constructor
  (doseq [file (file-seq (io/file "src"))
          :when (and (.isFile file) (re-find #"\.clj[csd]?$" (.getName file)))]
    (let [source (slurp file)
          matcher (re-matcher #"\{:op\s+:(?:scissor|draw-indexed)\b" source)]
      (while (.find matcher)
        (let [prefix (subs source (max 0 (- (.start matcher) 120)) (.start matcher))]
          (is (re-find #"\(constructed/checked-record\s+:[\w./-]+\s*$" prefix)
              (str "raw signed command builder in " (str/replace (str file) "\\" "/")
                   " at offset " (.start matcher))))))))
