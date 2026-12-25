(ns dao.nao.wgpu.dependency-test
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


(defn- imports
  [target file]
  (with-open [reader (java.io.PushbackReader. (io/reader file))]
    (let [[_ _ & clauses] (read {:read-cond :allow :features #{target}} reader)]
      (into #{}
            (comp (filter #(and (seq? %) (= :import (first %))))
                  (mapcat rest)
                  (mapcat (fn [spec]
                            (cond
                              (symbol? spec) [(str spec)]
                              (or (seq? spec) (vector? spec))
                              (let [pkg (str (first spec))]
                                (cons pkg (map #(str pkg "." %) (rest spec))))
                              :else []))))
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


(defn- device-roots
  [source extension]
  (let [root (io/file source)
        prefix (.toPath root)]
    (into #{}
          (comp (filter #(.isFile %))
                (map #(str (.relativize prefix (.toPath %))))
                (filter #(str/ends-with? % extension))
                (map #(symbol (-> (subs % 0 (- (count %) (count extension)))
                                  (str/replace #"[/\\]" ".")
                                  (str/replace "_" "-")))))
          (file-seq (io/file root "dao/nao/wgpu")))))


(deftest device-source-import-closure
  (let [portable (device-roots "src/cljc" ".cljc")
        browser (device-roots "src/cljs" ".cljs")
        jvm (device-roots "src/clj" ".clj")]
    (is (<= 5 (count portable)))
    (is (contains? browser 'dao.nao.wgpu.web))
    (is (contains? jvm 'dao.nao.wgpu.native))
    (is (contains? jvm 'dao.nao.wgpu.native-ffm))
    (is (contains? jvm 'dao.nao.wgpu.native-jna))
    (doseq [target [:clj :cljs :cljd :jolt]]
      (testing (name target)
        (let [roots (case target
                      :clj (into portable jvm)
                      :cljs (into portable browser)
                      portable)
              edges (graph target roots)]
          (is (empty? (filter #(re-find #"^(datomworld|dao\.postgraphics|yang|dao\.gui|yin\.vm|dao\.nao\.(inference|vllm))(\.|$)" (str %))
                              (keys edges))))
          (doseq [root roots]
            (is (not (contains? (reachable edges (get edges root)) root)))
            (when-let [source (source-for target root)]
              (is (empty? (filter #(re-find #"^(javax\.swing|java\.awt)(\.|$)" %)
                                  (imports target source)))
                  (str root " must not import Swing/AWT classes")))))))))
