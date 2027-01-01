(ns check-no-cart-dep
  "Static zero-`dao.star.cart*` dependency gate (Slice 0B1 / Gate 16).
   Runs under both Babashka (`bb -f src/dev/check_no_cart_dep.clj`) and JVM Clojure.

   Builds independent dependency graphs per target runtime (:clj, :cljs, :cljd, :jolt)
   across `src/`, `test/`, and `demo/`, fails closed on missing roots or unreadable
   source files, parses both `(ns ...)` and top-level `(require ...)` forms, and
   verifies zero direct or transitive dependency on `dao.star.cart*` from any
   Earth/Moon, `dao.star` (non-cart), `dao.gui`, `dao.postgraphics`,
   `yang.postgraphics`, `yang.html`, or `dao.html.router` namespace."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.tools.reader :as reader]
            [clojure.tools.reader.reader-types :as readers])
  (:import [java.io File]))


(def ^:private target-specs
  "Per-target reader feature sets and file extension precedence (highest first)."
  [{:target :clj  :features #{:clj}       :exts ["clj" "cljc"]}
   {:target :cljs :features #{:cljs}      :exts ["cljs" "cljc"]}
   {:target :cljd :features #{:cljd}      :exts ["cljd" "cljc"]}
   {:target :jolt :features #{:jolt :clj} :exts ["jolt" "cljc" "clj"]}])


(defn- file-extension
  [^File f]
  (let [n (.getName f)
        idx (.lastIndexOf n ".")]
    (when (pos? idx)
      (subs n (inc idx)))))


(defn- prefix-match?
  [ns-str prefix]
  (or (= ns-str prefix)
      (str/starts-with? ns-str (str prefix "."))))


(defn cart-namespace?
  "Matches `dao.star.cart`, dotted `dao.star.cart.*`, and hyphenated `dao.star.cart-*`."
  [ns-str]
  (or (= ns-str "dao.star.cart")
      (str/starts-with? ns-str "dao.star.cart.")
      (str/starts-with? ns-str "dao.star.cart-")))


(defn protected-namespace?
  [ns-str]
  (and (not (cart-namespace? ns-str))
       (or (= ns-str "datomworld.demo.earth-moon")
           (str/starts-with? ns-str "datomworld.demo.earth-moon.")
           (str/starts-with? ns-str "datomworld.demo.earth-moon-")
           (str/starts-with? ns-str "demo.earth-moon")
           (prefix-match? ns-str "dao.star")
           (prefix-match? ns-str "dao.gui")
           (prefix-match? ns-str "dao.postgraphics")
           (prefix-match? ns-str "yang.postgraphics")
           (prefix-match? ns-str "yang.html")
           (prefix-match? ns-str "dao.html.router"))))


(defn- libspec->namespaces
  "Extract required namespace strings from a single Clojure require/use libspec,
   handling symbols, quoted symbols, vectors [ns ...], and prefix lists
   (prefix [sub ...] ...)."
  [spec]
  (let [spec (if (and (seq? spec) (= 'quote (first spec)))
               (second spec)
               spec)]
    (cond
      (symbol? spec) [(str spec)]
      (vector? spec) (let [head (first spec)]
                       (if (symbol? head)
                         [(str head)]
                         []))
      (seq? spec)
      (let [[prefix & tail] spec]
        (if (symbol? prefix)
          (if (and (seq tail)
                   (every? #(or (symbol? %) (vector? %) (seq? %)) tail)
                   (not (keyword? (first tail))))
            (mapcat (fn [sub]
                      (let [sub-names (libspec->namespaces sub)]
                        (map #(str prefix "." %) sub-names)))
                    tail)
            [(str prefix)])
          []))
      :else [])))


(defn- ns-form->info
  "Extract {:ns string :requires #{string ...}} from an (ns ...) form."
  [form]
  (when (and (seq? form) (= 'ns (first form)) (symbol? (second form)))
    (let [ns-name (str (second form))
          clauses (drop 2 form)
          reqs (into #{}
                     (mapcat (fn [clause]
                               (when (and (seq? clause)
                                          (#{:require :require-macros :use :use-macros}
                                           (first clause)))
                                 (mapcat libspec->namespaces (rest clause)))))
                     clauses)]
      {:ns ns-name :requires reqs})))


(defn- top-level-require-namespaces
  "Extract required namespace strings from a top-level `(require ...)` or `(use ...)` form."
  [form]
  (when (and (seq? form) (#{'require 'require-macros 'use 'use-macros} (first form)))
    (into #{} (mapcat libspec->namespaces (rest form)))))


(defn- script-ns-name
  "Derive a deterministic synthetic namespace for a script file without `(ns ...)`."
  [^File root ^File file]
  (let [root-path (.toPath (.getCanonicalFile root))
        file-path (.toPath (.getCanonicalFile file))
        rel (str (.relativize root-path file-path))
        no-ext (str/replace rel #"\.[^.]+$" "")]
    (-> no-ext
        (str/replace #"[/\\]+" ".")
        (str/replace "_" "-"))))


(defn- reader-conditional-node?
  [x]
  (instance? clojure.lang.ReaderConditional x))


(defn- select-branch
  "Select the first matching [branch-val] from a ReaderConditional for `features`
   (preserving reader-conditional branch order, with :default as fallback).
   Returns [matched? value]."
  [rc features]
  (loop [pairs (partition 2 (:form rc))]
    (if-let [[k v] (first pairs)]
      (if (or (contains? features k) (= :default k))
        [true v]
        (recur (next pairs)))
      [false nil])))


(defn- expand-conds
  "Recursively expand preserved ReaderConditional nodes in `form` for `features`."
  [form features]
  (cond
    (reader-conditional-node? form)
    (let [[matched? val] (select-branch form features)]
      (if matched?
        (expand-conds val features)
        ::omit))

    (vector? form)
    (into []
          (mapcat (fn [item]
                    (if (and (reader-conditional-node? item) (:splicing? item))
                      (let [[matched? val] (select-branch item features)]
                        (if matched? (expand-conds val features) []))
                      (let [v (expand-conds item features)]
                        (if (= ::omit v) [] [v])))))
          form)

    (seq? form)
    (apply list
           (mapcat (fn [item]
                     (if (and (reader-conditional-node? item) (:splicing? item))
                       (let [[matched? val] (select-branch item features)]
                         (if matched? (expand-conds val features) []))
                       (let [v (expand-conds item features)]
                         (if (= ::omit v) [] [v]))))
                   form))

    :else form))


(def ^:private babashka?
  (boolean (System/getProperty "babashka.version")))


(defn- read-forms-from-file
  "Read all top-level forms from `file` with `:read-cond :preserve`, failing
   closed on any syntax/reader error. Uses Babashka's built-in `edamame.core`
   under Babashka (avoiding `tools.reader/*alias-map*` fn incompatibilities)
   and `clojure.tools.reader` on JVM Clojure."
  [^File file]
  (if babashka?
    (let [edamame-reader (requiring-resolve 'edamame.core/reader)
          normalize-opts (requiring-resolve 'edamame.core/normalize-opts)
          parse-next (requiring-resolve 'edamame.core/parse-next)
          rdr (edamame-reader (slurp file))
          opts (normalize-opts {:all true
                                :read-cond :preserve
                                :auto-resolve (fn [k] (if (= :current k) 'user k))
                                :readers (fn [_tag] identity)
                                :eof ::eof})]
      (loop [acc []]
        (let [form (parse-next rdr opts)]
          (if (= ::eof form)
            acc
            (recur (conj acc form))))))
    (with-open [input (io/reader file)]
      (let [rdr (readers/indexing-push-back-reader input)]
        (binding [*read-eval* false
                  reader/*alias-map* (fn [sym] sym)
                  reader/*default-data-reader-fn* (fn [_tag val] val)]
          (loop [acc []]
            (let [form (reader/read {:read-cond :preserve
                                     :eof ::eof}
                                    rdr)]
              (if (= ::eof form)
                acc
                (recur (conj acc form))))))))))


(defn- read-file-info
  "Read `(ns ...)` and top-level `(require ...)` forms for `file` under `features`.
   Parses with `:read-cond :preserve` so valid target-specific map literals in
   unrelated bodies do not falsely fail other targets, while still failing closed
   on any syntax/reader error. Evaluates `#?` and `#?@` with exact per-target
   feature precedence on `(ns ...)` and top-level `(require ...)` forms."
  [^File root ^File file features]
  (try
    (let [[ns-name reqs]
          (reduce (fn [[ns-name reqs] raw-form]
                    (let [forms (if (and (reader-conditional-node? raw-form) (:splicing? raw-form))
                                  (let [[matched? val] (select-branch raw-form features)]
                                    (if matched? (expand-conds val features) []))
                                  (let [v (if (reader-conditional-node? raw-form)
                                            (expand-conds raw-form features)
                                            raw-form)]
                                    (if (= ::omit v) [] [v])))]
                      (reduce (fn [[n r] form]
                                (cond
                                  (and (seq? form) (= 'ns (first form)))
                                  (let [expanded (expand-conds form features)
                                        info (ns-form->info expanded)]
                                    [(or (:ns info) n) (into r (:requires info))])

                                  (and (seq? form) (#{'require 'require-macros 'use 'use-macros} (first form)))
                                  (let [expanded (expand-conds form features)]
                                    [n (into r (top-level-require-namespaces expanded))])

                                  :else [n r]))
                              [ns-name reqs]
                              forms)))
                  [nil #{}]
                  (read-forms-from-file file))]
      (when (or ns-name (seq reqs))
        {:ns (or ns-name (script-ns-name root file))
         :requires reqs
         :file (.getPath file)}))
    (catch Exception e
      (throw (ex-info (str "Failed to parse source file " (.getPath file)
                           " for features " (pr-str features) ": " (.getMessage e))
                      {:file (.getPath file)
                       :features features}
                      e)))))


(defn- find-cart-path
  "BFS from `start-ns` in `graph` to any `dao.star.cart*` namespace.
   Returns the shortest dependency path vector or nil."
  [graph start-ns]
  (loop [queue (conj clojure.lang.PersistentQueue/EMPTY [start-ns])
         visited #{start-ns}]
    (when-let [path (peek queue)]
      (let [curr (peek path)
            neighbors (sort (get graph curr #{}))]
        (if-let [cart-hit (first (filter cart-namespace? neighbors))]
          (conj path cart-hit)
          (let [next-nodes (remove visited neighbors)
                next-queue (reduce (fn [q n] (conj q (conj path n)))
                                   (pop queue)
                                   next-nodes)
                next-visited (into visited next-nodes)]
            (recur next-queue next-visited)))))))


(defn- collect-source-files
  [^File root exts-set]
  (let [required-dirs [(io/file root "src") (io/file root "test")]
        optional-dirs [(io/file root "demo")]]
    (doseq [^File d required-dirs]
      (when-not (.isDirectory d)
        (throw (ex-info (str "Required source root missing: " (.getPath d))
                        {:missing-root (.getPath d)}))))
    (let [dirs (concat required-dirs (filter #(.isDirectory ^File %) optional-dirs))]
      (->> dirs
           (mapcat file-seq)
           (filter (fn [^File f]
                     (and (.isFile f)
                          (contains? exts-set (file-extension f)))))
           (map #(.getCanonicalFile ^File %))
           distinct
           (sort-by #(.getPath ^File %))))))


(defn- build-target-graph
  "Build an independent dependency graph for a single target runtime, respecting
   extension precedence so target-specific files override `.cljc` for the same ns."
  [^File root {:keys [features exts]}]
  (let [ext-rank (into {} (map-indexed (fn [idx ext] [ext idx]) exts))
        files (collect-source-files root (set exts))
        ;; Sort by extension precedence (most specific first) then path
        ordered (sort-by (fn [^File f] [(get ext-rank (file-extension f) 99) (.getPath f)]) files)]
    (reduce (fn [acc ^File file]
              (if-let [{:keys [ns requires]} (read-file-info root file features)]
                (let [rank (get ext-rank (file-extension file) 99)
                      existing (get acc ns)]
                  (cond
                    (nil? existing) (assoc acc ns {:rank rank :requires requires})
                    (= rank (:rank existing)) (update-in acc [ns :requires] into requires)
                    :else acc))
                acc))
            {}
            ordered)))


(defn check!
  [root-path]
  (let [root (.getCanonicalFile (io/file root-path))
        per-target
        (mapv (fn [{:keys [target] :as spec}]
                (let [raw-graph (build-target-graph root spec)
                      graph (into {} (map (fn [[k v]] [k (:requires v)])) raw-graph)
                      protected (->> (keys graph) (filter protected-namespace?) sort)
                      violations (into []
                                       (keep (fn [ns-name]
                                               (when-let [path (find-cart-path graph ns-name)]
                                                 {:target target :ns ns-name :path path})))
                                       protected)]
                  {:target target
                   :namespaces (count graph)
                   :protected (count protected)
                   :violations violations}))
              target-specs)
        all-violations (into [] (mapcat :violations) per-target)]
    (when (seq all-violations)
      (throw (ex-info
               (str/join "\n"
                         (concat
                           ["Zero-cart dependency check FAILED (dao.star.cart* dependency detected):"]
                           (map (fn [{:keys [target ns path]}]
                                  (str "  [" (name target) "] " ns " -> " (str/join " -> " path)))
                                all-violations)))
               {:violations all-violations})))
    {:targets per-target
     :namespaces (reduce + (map :namespaces per-target))
     :protected (reduce + (map :protected per-target))}))


(defn -main
  [& _args]
  (try
    (let [{:keys [targets]} (check! ".")]
      (println "No-cart dependency check OK:"
               (str/join ", "
                         (map (fn [{:keys [target namespaces protected]}]
                                (str (name target) "=" namespaces "ns/" protected "protected"))
                              targets))))
    (catch Exception e
      (binding [*out* *err*]
        (println (ex-message e)))
      (System/exit 1))))


(when (= *file* (System/getProperty "babashka.file"))
  (-main))
