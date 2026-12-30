(ns yang.postgraphics.dependency-test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))


(defn- namespace-path
  [sym]
  (-> (str sym) (str/replace "." "/") (str/replace "-" "_")))


(defn- source-for
  [target sym]
  (let [path (namespace-path sym)
        source (case target :cljd "src/cljd" :cljs "src/cljs" :jolt "src/jolt" "src/clj")
        ext (name target)]
    (first (filter #(.isFile %) [(io/file source (str path "." ext))
                                 (io/file "src/cljc" (str path ".cljc"))]))))


(defn- requires
  [target file]
  (with-open [reader (java.io.PushbackReader. (io/reader file))]
    (let [[_ _ & clauses] (read {:read-cond :allow :features #{target}} reader)]
      (into #{}
            (comp (filter #(and (seq? %) (contains? #{:require :use} (first %))))
                  (mapcat rest)
                  (map #(if (vector? %) (first %) %))
                  (filter symbol?))
            clauses))))


(defn- graph
  [target roots]
  (loop [pending (seq roots) edges {}]
    (if-let [sym (first pending)]
      (if (contains? edges sym)
        (recur (next pending) edges)
        (let [deps (when-let [source (source-for target sym)] (requires target source))]
          (recur (concat (next pending) deps) (assoc edges sym deps))))
      edges)))


(defn- reachable
  [edges roots]
  (loop [pending (seq roots) seen #{}]
    (if-let [sym (first pending)]
      (if (contains? seen sym)
        (recur (next pending) seen)
        (recur (concat (next pending) (get edges sym)) (conj seen sym)))
      seen)))


(deftest device-source-import-closure
  (let [roots (into #{}
                    (comp (filter #(.isFile %))
                          (map #(.getName %))
                          (filter #(str/ends-with? % ".cljc"))
                          (map #(symbol (str "dao.nao.wgpu." (subs % 0 (- (count %) 5))))))
                    (file-seq (io/file "src/cljc/dao/nao/wgpu")))]
    (is (every? roots '[dao.nao.wgpu.command dao.nao.wgpu.boundary dao.nao.wgpu.mock
                        dao.nao.wgpu.ledger dao.nao.wgpu.word]))
    (doseq [target [:clj :cljs :cljd :jolt]]
      (testing (name target)
        (let [edges (graph target roots)]
          (is (empty? (filter #(re-find #"^(dao\.postgraphics|yang|dao\.gui|yin\.vm|dao\.nao\.(inference|vllm))(\.|$)" (str %))
                              (keys edges))))
          (doseq [root roots]
            (is (not (contains? (reachable edges (get edges root)) root)))))))))


(deftest sibling-isolation
  (doseq [target [:clj :cljs :cljd :jolt]
          root '[yang.postgraphics.interaction yang.postgraphics.a11y]]
    (is (empty? (filter #(re-find #"^(yang\.postgraphics\.wgpu|dao\.postgraphics|yin\.vm)(\.|$)" (str %))
                        (keys (graph target [root]))))))
  (doseq [target [:clj :cljs :cljd :jolt]
          root '[yang.postgraphics.software yang.postgraphics.shade]]
    (is (empty? (filter #(re-find #"^(yang\.postgraphics\.wgpu|dao\.nao\.wgpu\.(command|boundary|custodian|mock|native|web|ledger)|yin\.vm)(\.|$)" (str %))
                        (keys (graph target [root])))))))
