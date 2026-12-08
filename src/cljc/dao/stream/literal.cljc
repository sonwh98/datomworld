(ns dao.stream.literal
  "Pure EDN reader and formatter for #dao/stream."
  (:require #?(:cljs [cljs.reader :as edn]
               :default [clojure.edn :as edn])
            [clojure.string :as str]
            [dao.host.bytes :as bytes]
            [dao.host.float :as host-float]
            [dao.jing.cbor :as cbor]))


(defn- invalid!
  [cause path]
  (throw (ex-info (str "Invalid #dao/stream payload: " cause " at " (pr-str path))
                  {::error :invalid-payload ::cause cause ::path path})))


(defn- qualified-key?
  [x]
  (and (keyword? x) (some? (namespace x))))


(defn- scalar-text
  [x]
  (cond
    (string? x)
    (str "\"" (str/escape x {\\ "\\\\" \" "\\\"" \newline "\\n"
                             \return "\\r" \tab "\\t" \backspace "\\b"
                             \formfeed "\\f"}) "\"")

    (nil? x) "nil"
    (or (keyword? x) (symbol? x) (boolean? x)) (str x)
    :else (pr-str x)))


(defn- encode!
  [x path]
  (try
    (cbor/encode x)
    (catch #?(:cljd Object :clj Exception :default :default) _
      (invalid! :non-inert path))))


(defn- validate-scalar!
  [x path]
  (when-not (or (nil? x) (boolean? x) (string? x) (keyword? x) (symbol? x)
                (and (number? x) (cbor/numeric? x)))
    (invalid! :non-inert path))
  (when (and (number? x) (cbor/float64? x) (not (host-float/finite? x)))
    (invalid! :non-inert path))
  (let [text (scalar-text x)
        ;; Programmatically created identifiers can contain reader syntax.
        _ (when (and (or (keyword? x) (symbol? x))
                     (or (str/starts-with? text "#")
                         (re-find #"[\s,\[\]{}()\";\\]" text)))
            (invalid! :non-inert path))
        encoded (encode! x path)
        reread (try
                 (edn/read-string (str "[" text "]"))
                 (catch #?(:cljd Object :clj Exception :default :default) _
                   (invalid! :non-inert path)))]
    (when-not (and (= [x] reread)
                   (bytes/equal? encoded (encode! (first reread) path)))
      (invalid! :non-inert path))))


(defn- check-meta!
  [x path]
  (when (some? (meta x))
    (invalid! :metadata path)))


(defn- validate-node!
  [x path]
  (check-meta! x path)
  (when (>= (count path) cbor/max-depth)
    (invalid! :non-inert path))
  (cond
    (record? x) (invalid! :non-inert path)
    (map? x) (doseq [[k v] x]
               (let [entry-path (conj path k)]
                 (check-meta! k entry-path)
                 (when-not (qualified-key? k)
                   (invalid! :invalid-key entry-path))
                 (validate-scalar! k entry-path)
                 (validate-node! v entry-path)))
    (or (vector? x) (list? x) (set? x))
    (doseq [[i member] (map-indexed vector x)]
      (validate-node! member (conj path i)))
    :else (validate-scalar! x path))
  ;; Check collection-level CBOR limits and canonical member collisions.
  (when (coll? x)
    (encode! x path)))


(defn- read-literal
  "Validate the EDN tag payload and return its wrapper."
  [payload]
  (check-meta! payload [])
  (cond
    (keyword? payload)
    (when-not (qualified-key? payload)
      (invalid! :unqualified-reference []))

    (map? payload) nil
    :else (invalid! :expected-keyword-or-qualified-map []))
  (validate-node! payload [])
  {::value payload})


(def readers
  "Explicit EDN tag reader table."
  {'dao/stream read-literal})


(defn stream-literal
  "Validate and wrap a stream reference or map payload."
  [payload]
  (read-literal payload))


(defn- payload
  "Validate a literal wrapper and return its payload."
  [lit]
  (when-not (and (map? lit) (not (record? lit))
                 (= 1 (count lit)) (contains? lit ::value))
    (invalid! :expected-keyword-or-qualified-map []))
  (check-meta! lit [])
  (::value (read-literal (::value lit))))


(defn stream-literal?
  "True when x is a single-key literal wrapper containing a valid payload."
  [x]
  (try
    (payload x)
    true
    (catch #?(:cljd Object :clj Exception :default :default) e
      (if (= :invalid-payload (::error (ex-data e)))
        false
        (throw e)))))


(defn classify
  "Classify a validated literal by the presence of stream envelope keys."
  [lit]
  (let [x (payload lit)]
    (cond
      (keyword? x) :keyword-ref
      (not (contains? x :dao.stream/type)) :extension-map
      (contains? x :dao.stream/identity) :descriptor
      :else :creation-spec)))


(defn partition-keys
  "Move top-level keys matching strip-namespaces or strip-keys to :stripped."
  [m {:keys [strip-namespaces strip-keys]}]
  (when-not (and (map? m) (not (record? m)))
    (invalid! :expected-keyword-or-qualified-map []))
  (reduce-kv (fn [parts k v]
               (let [part (if (or (contains? strip-namespaces (namespace k))
                                  (contains? strip-keys k))
                            :stripped
                            :envelope)]
                 (assoc-in parts [part k] v)))
             {:envelope {} :stripped {}}
             m))


(defn- compare-bytes
  [a b]
  (let [na (bytes/length a)
        nb (bytes/length b)
        limit (min na nb)]
    (loop [i 0]
      (if (= i limit)
        (compare na nb)
        (let [order (compare (bytes/get a i) (bytes/get b i))]
          (if (zero? order)
            (recur (inc i))
            order))))))


(defn- canonical-order
  [values]
  (->> values
       (map (fn [x] [(cbor/encode x) x]))
       (sort-by first compare-bytes)
       (map second)))


(defn- format-node
  [x]
  (cond
    (map? x) (str "{" (str/join " " (for [k (canonical-order (keys x))]
                                      (str (format-node k) " " (format-node (get x k))))) "}")
    (vector? x) (str "[" (str/join " " (map format-node x)) "]")
    (list? x) (str "(" (str/join " " (map format-node x)) ")")
    (set? x) (str "#{" (str/join " " (map format-node (canonical-order x))) "}")
    :else (scalar-text x)))


(defn pr-literal
  "Format a validated #dao/stream literal in canonical CBOR member order."
  [lit]
  (str "#dao/stream " (format-node (payload lit))))
