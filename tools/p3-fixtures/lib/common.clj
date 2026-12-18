(ns tools.p3-fixtures.common
  "What the preparation and validation scripts share: where the fixtures live,
   EDN text that reads back to the very value it was written from, the §2.1
   numeric normalization and Jing addresses. Nothing here decodes a fixture."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [dao.jing :as jing])
  (:import [java.io File]
           [java.nio.file Files OpenOption Paths]))


(def safe-integer-max
  "2^53 - 1: the largest integer magnitude every host holds exactly."
  9007199254740991)


(def repo-root
  "The worktree root. Both entry scripts are run from it."
  (System/getProperty "user.dir"))


(def tool-dir "tools/p3-fixtures")
(def fixture-dir "test/fixtures/postgraphics/v11/p3")
(def gltf-dir (str fixture-dir "/gltf"))
(def video-dir (str fixture-dir "/video"))


(def ^:dynamic *key-order*
  "Keys that render first, in this order, when they are present."
  [])


(def ^:dynamic *width*
  "Longest rendered line before a collection breaks over several lines."
  110)


(def ^:dynamic *flat-keys*
  "Keys whose value renders on one line whatever its length."
  #{})


;; ---------------------------------------------------------------------------
;; Files
;; ---------------------------------------------------------------------------

(defn absolute
  "A repo-relative path as an absolute path."
  [rel]
  (.getAbsolutePath (File. repo-root rel)))


(defn read-bytes
  "The bytes of a repo-relative file. A plain read, no loader."
  ^bytes [rel]
  (Files/readAllBytes (Paths/get (absolute rel) (make-array String 0))))


(defn write-bytes!
  "Replace rel with bs, creating its directories."
  [rel ^bytes bs]
  (let [f (File. repo-root rel)]
    (.mkdirs (.getParentFile f))
    (Files/write (.toPath f) bs (make-array OpenOption 0))
    rel))


(defn delete-dir!
  "Remove a repo-relative directory tree, when it exists."
  [rel]
  (let [root (File. repo-root rel)]
    (when (.isDirectory root)
      (doseq [^File f (reverse (file-seq root))]
        (.delete f)))))


(defn read-edn
  "The one value of a repo-relative EDN file, read with clojure.edn."
  [rel]
  (edn/read-string (slurp (absolute rel))))


;; ---------------------------------------------------------------------------
;; Numeric hygiene (v11 §2.1: normalize before encoding graphics values)
;; ---------------------------------------------------------------------------

(defn- refuse-number
  [x]
  (throw (ex-info "value carries a number that cannot be a fixture value"
                  {:number x :class (class x)})))


(defn normalize
  "v with every integral double replaced by the equal exact integer, every
   negative zero by zero, and every other finite nonintegral double kept in
   binary64. Refuses nonfinite values, rationals, floats of other widths and
   integers beyond the safe magnitude. The result is a fixed point of the
   §2.1 normalization, so its Jing address is the address an admitted World
   derives from it."
  [v]
  (letfn [(number!
            [x]
            (cond
              (instance? Double x)
              (let [d ^double x]
                (when-not (Double/isFinite d) (refuse-number x))
                (if (== d (Math/rint d))
                  (do (when (> (Math/abs d) (double safe-integer-max)) (refuse-number x))
                      (.longValue d))
                  x))

              (instance? clojure.lang.BigInt x)
              (do (when (> (.bitLength (.bigIntegerValue ^clojure.lang.BigInt x)) 53)
                    (refuse-number x))
                  x)

              (integer? x)
              (do (when (> (Math/abs (long x)) safe-integer-max) (refuse-number x))
                  x)

              :else (refuse-number x)))
          (walk
            [x]
            (cond
              (or (number? x) (ratio? x)) (number! x)
              (vector? x) (mapv walk x)
              (map? x) (let [result (reduce-kv (fn [m k value]
                                                 (assoc m (walk k) (walk value)))
                                               (empty x)
                                               x)]
                         (when (not= (count result) (count x))
                           (throw (ex-info "normalization merged map keys" {:value x})))
                         result)
              (set? x) (let [result (set (map walk x))]
                         (when (not= (count result) (count x))
                           (throw (ex-info "normalization merged set elements" {:value x})))
                         result)
              (sequential? x) (throw (ex-info "lists are not fixture values" {:value x}))
              (instance? clojure.lang.Keyword x) x
              (or (nil? x) (boolean? x) (string? x)) x
              :else (throw (ex-info "value is not EDN data"
                                    {:value x :class (class x)}))))]
    (walk v)))


;; ---------------------------------------------------------------------------
;; Jing addresses
;; ---------------------------------------------------------------------------

(defn bytes-address
  "The Jing address of a binary fixture: its bytes as one Jing byte string,
   so `(dao.jing/segment-matches? address bs)` verifies the file in place and
   `materialize!` would store it under the same address."
  [^bytes bs]
  (jing/segment-key bs))


(defn value-address
  "The Jing address of an EDN fixture: `dao.jing/canonical-bytes` under
   BLAKE3-256, through the closed registry."
  [v]
  (jing/segment-key v))


(defn digest
  "The bare 64-hex BLAKE3 digest of the canonical bytes of v."
  [v]
  (jing/segment-digest (value-address v)))


;; ---------------------------------------------------------------------------
;; EDN text
;; ---------------------------------------------------------------------------

(defn- collection?
  [x]
  (or (map? x) (vector? x) (set? x) (sequential? x)))


(defn- rank
  [k]
  (let [i (.indexOf ^clojure.lang.PersistentVector *key-order* k)]
    (if (neg? i) [1 (str k)] [0 i])))


(defn- ordered-map
  "The entries of a map in *key-order*, then by key name."
  [x]
  (sort-by (fn [[k _]] (rank k)) x))


(defn- flat
  "One line."
  [x]
  (cond
    (map? x) (str "{"
                  (str/join " " (map (fn [[k v]] (str (flat k) " " (flat v)))
                                     (ordered-map x)))
                  "}")
    (vector? x) (str "[" (str/join " " (map flat x)) "]")
    (set? x) (str "#{" (str/join " " (sort (map flat x))) "}")
    :else (pr-str x)))


(defn- spaces
  [n]
  (apply str (repeat n " ")))


(defn- wrap-scalars
  "A long vector of scalars: the items fill each line up to the width."
  [xs col pad]
  (let [rows (reduce (fn [rows item]
                       (let [text (flat item)
                             last-row (peek rows)
                             used (reduce + (map (fn [s] (inc (count s))) last-row))]
                         (if (and last-row
                                  (<= (+ (inc col) used (count text)) *width*))
                           (conj (pop rows) (conj last-row text))
                           (conj rows [text]))))
                     [] xs)
        row (fn [r] (str/join " " r))]
    (str "[" (row (first rows))
         (when (next rows)
           (str "\n"
                (str/join "" (map (fn [r] (str pad (row r) "\n"))
                                  (butlast (rest rows))))
                pad (row (peek rows))))
         "]")))


(defn- emit
  [x col]
  (let [line (flat x)]
    (if (or (not (collection? x))
            (<= (+ col (count line)) *width*)
            (and (map? x) (some *flat-keys* (keys x))))
      line
      (let [pad (spaces (inc col))
            ;; the first item shares the delimiter's line; the rest sit one
            ;; space past the delimiter
            block (fn [open close items]
                    (str open (first items)
                         (str/join "" (map #(str "\n" pad %) (rest items)))
                         close))]
        (cond
          (map? x)
          (block "{" "}"
                 (map (fn [[k v]]
                        (let [key-text (emit k (inc col))
                              value-col (+ (inc col) (count key-text) 1)]
                          (str key-text " " (emit v value-col))))
                      (ordered-map x)))

          (vector? x)
          (if (every? (complement collection?) x)
            (wrap-scalars x col pad)
            (block "[" "]" (map (fn [item] (emit item (inc col))) x)))

          (set? x)
          (block "#{" "}"
                 (map (fn [item] (emit item (inc col))) (sort-by flat x)))

          :else (throw (ex-info "lists are not fixture values" {:value x})))))))


(defn render
  "EDN text for value: deterministic (maps in *key-order*, then by key name;
   sets sorted), broken over lines at *width*, every continuation line
   indented one space past its opening delimiter. value is normalized first,
   so the text reads back to an equal value with an equal Jing address."
  [value]
  (let [v (normalize value)
        text (emit v 0)
        read-back (edn/read-string text)]
    (when-not (= (value-address v) (value-address read-back))
      (throw (ex-info "rendered EDN does not read back to its value"
                      {:text (subs text 0 (min 400 (count text)))})))
    (str text "\n")))


(defn header
  "The leading comment block of a generated EDN file."
  [lines]
  (str (str/join "\n" (map #(str ";; " %) lines)) "\n\n"))


(defn write-edn!
  "Replace rel with value as EDN under a comment header. Answers rel."
  ([rel value]
   (write-edn! rel nil value))
  ([rel lines value]
   (let [f (File. repo-root rel)]
     (.mkdirs (.getParentFile f))
     (spit f (str (header lines) (render value)))
     rel)))


;; ---------------------------------------------------------------------------
;; The preparation tool's own revision
;; ---------------------------------------------------------------------------

(defn tool-files
  "The tool's source files, repo-relative and sorted."
  []
  (->> (file-seq (File. repo-root tool-dir))
       (filter #(.isFile ^File %))
       (map #(.toString (.relativize (.toPath (File. repo-root)) (.toPath ^File %))))
       (filter #(re-matches #".*\.(clj|cljc)$" %))
       sort
       vec))


(defn tool-inventory
  "[path address] for every tool source file."
  []
  (mapv (fn [rel] [rel (bytes-address (read-bytes rel))]) (tool-files)))


(defn tool-revision
  "The Jing address of the tool's whole source inventory. It changes when
   any tool file changes."
  []
  (value-address {:tool tool-dir :files (tool-inventory)}))
